package com.liverec.desktop.platform

import com.liverec.desktop.platform.bilibili.RoomInitResult
import com.liverec.desktop.platform.bilibili.StreamCandidate
import com.liverec.desktop.platform.bilibili.parseBilibiliLiveDigits
import com.liverec.desktop.platform.bilibili.parseBilibiliRoomInit
import com.liverec.desktop.platform.bilibili.parseSpaceMid
import com.liverec.desktop.platform.bilibili.pickBestCandidate
import com.liverec.desktop.platform.bilibili.selectBilibiliStream
import com.liverec.desktop.platform.bilibili.streamCandidatesIn
import com.liverec.desktop.platform.bilibili.vipNote
import com.liverec.desktop.platform.channels.ChannelsPlatform
import com.liverec.desktop.platform.douyin.DOUYIN_QUALITY_LEVELS
import com.liverec.desktop.platform.douyin.DouyinRoom
import com.liverec.desktop.platform.douyin.DouyinRoomCache
import com.liverec.desktop.platform.douyin.parseSsrRoom
import com.liverec.desktop.platform.douyin.pickDouyinStream
import com.liverec.desktop.platform.douyin.resolveDouyinRoomId
import com.liverec.desktop.platform.douyu.DouyuPlatform
import com.liverec.desktop.platform.huya.HuyaPlatform
import com.liverec.desktop.platform.huya.parseBareRoomId
import com.liverec.desktop.platform.kuaishou.KuaishouCooldown
import com.liverec.desktop.platform.kuaishou.KuaishouPlatform
import com.liverec.desktop.platform.kuaishou.KuaishouRepresentation
import com.liverec.desktop.platform.kuaishou.KuaishouRoom
import com.liverec.desktop.platform.kuaishou.KuaishouRoomCache
import com.liverec.desktop.platform.kuaishou.extractRepresentations
import com.liverec.desktop.platform.kuaishou.pickKuaishouRepresentation
import com.liverec.desktop.platform.kuaishou.sanitizeJsLiterals
import com.liverec.desktop.platform.xiaohongshu.XiaohongshuPlatform
import com.liverec.desktop.platform.xiaohongshu.extractXhsInitialState
import com.liverec.desktop.platform.xiaohongshu.extractXhsShortUrl
import com.liverec.desktop.platform.xiaohongshu.parseXhsPageStream
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class Batch3PlatformFixesTest {

    private fun mockClient(handler: (Request) -> Response): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain -> handler(chain.request()) })
            .build()

    private fun textResponse(
        request: Request,
        code: Int,
        body: String,
        contentType: String = "application/json",
    ): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("HTTP $code")
        .body(body.toResponseBody(contentType.toMediaType()))
        .build()

    @Test
    fun webUrlOfBuildsValidUrlsForXiaohongshuAndChannels() {
        assertEquals(
            "https://www.xiaohongshu.com/livestream/569912345",
            webUrlOf(PlatformId.XIAOHONGSHU, "569912345"),
        )
        assertEquals(
            "https://xhslink.com/o/abc123",
            webUrlOf(PlatformId.XIAOHONGSHU, "https://xhslink.com/o/abc123"),
        )

        val rawUrl = "https://pull.example.com/live/stream.flv?txSecret=abc"
        val encoded = ChannelsPlatform.urlToRoomId(rawUrl)
        assertEquals(rawUrl, webUrlOf(PlatformId.CHANNELS, encoded))
    }

    @Test
    fun bilibiliHandlesVipObjectCodeClassificationQualityCapUrlFallbackAndShortIds() {
        val vipJson = JSONObject("""{"vipStatus":1,"vip_label":{"text":"年度大会员"}}""")
        assertEquals("年度大会员", vipNote(vipJson))
        val emptyVip = JSONObject("""{"vipStatus":1,"vip_label":{}}""")
        assertEquals("大会员", vipNote(emptyVip))

        assertTrue(parseBilibiliRoomInit(JSONObject("""{"code":60004,"message":"no room"}"""), "999") is RoomInitResult.Unavailable)
        assertTrue(parseBilibiliRoomInit(JSONObject("""{"code":-412,"message":"blocked"}"""), "999") is RoomInitResult.RateLimited)
        assertTrue(parseBilibiliRoomInit(JSONObject("""{"code":-352,"message":"risk"}"""), "999") is RoomInitResult.RateLimited)
        assertTrue(parseBilibiliRoomInit(JSONObject("""{"code":19002003,"message":"busy"}"""), "999") is RoomInitResult.Failed)

        val candidates = listOf(
            StreamCandidate("http://a/1", "蓝光", 400, "avc"),
            StreamCandidate("http://a/2", "原画", 10000, "avc"),
        )
        assertEquals(400, pickBestCandidate(candidates, { true }, requestedQn = 400)?.achievedQn)
        assertEquals(10000, pickBestCandidate(candidates, { true })?.achievedQn)

        val streams = JSONArray(
            """
            [
              {
                "protocol_name": "http_stream",
                "format": [{
                  "format_name": "flv",
                  "codec": [{
                    "codec_name": "avc",
                    "current_qn": 10000,
                    "base_url": "/live/room.flv",
                    "url_info": [
                      {"host": "", "extra": "bad=1"},
                      {"host": "https://cdn2.example.com", "extra": "ok=1"}
                    ]
                  }]
                }]
              }
            ]
            """.trimIndent(),
        )
        val parsed = streamCandidatesIn(streams, "http_stream", "flv")
        assertEquals(1, parsed.size)
        assertEquals("https://cdn2.example.com/live/room.flv?ok=1", parsed.single().url)

        assertEquals("6", parseBilibiliLiveDigits("https://live.bilibili.com/6?from=search"))
        assertEquals("77", parseBilibiliLiveDigits("77"))
        assertNull(parseBilibiliLiveDigits("0"))
        assertEquals("12", parseSpaceMid("https://space.bilibili.com/12"))

        // B站纯 fmp4 直播间（跳过 FFmpeg→FLV 不兼容的 av1，回落 avc/hevc 并走 StreamFormat.TS 管道）
        val fmp4OnlyStreams = JSONArray(
            """
            [
              {
                "protocol_name": "http_hls",
                "format": [{
                  "format_name": "fmp4",
                  "codec": [
                    {"codec_name": "avc", "current_qn": 250, "base_url": "/live/avc.m3u8", "url_info": [{"host": "https://cdn.example.com", "extra": "a=1"}]},
                    {"codec_name": "hevc", "current_qn": 250, "base_url": "/live/hevc.m3u8", "url_info": [{"host": "https://cdn.example.com", "extra": "h=1"}]},
                    {"codec_name": "av1", "current_qn": 400, "base_url": "/live/av1.m3u8", "url_info": [{"host": "https://cdn.example.com", "extra": "v=1"}]}
                  ]
                }]
              }
            ]
            """.trimIndent(),
        )
        val pickedFmp4 = selectBilibiliStream(fmp4OnlyStreams, { true })
        assertNotNull(pickedFmp4)
        assertEquals(StreamFormat.TS, pickedFmp4!!.first)
        assertEquals("avc", pickedFmp4.second.codecName)
        assertEquals(250, pickedFmp4.second.achievedQn)

        val fmp4HevcHighStreams = JSONArray(
            """
            [
              {
                "protocol_name": "http_hls",
                "format": [{
                  "format_name": "fmp4",
                  "codec": [
                    {"codec_name": "avc", "current_qn": 400, "base_url": "/live/avc.m3u8", "url_info": [{"host": "https://cdn.example.com", "extra": ""}]},
                    {"codec_name": "hevc", "current_qn": 10000, "base_url": "/live/hevc.m3u8", "url_info": [{"host": "https://cdn.example.com", "extra": ""}]}
                  ]
                }]
              }
            ]
            """.trimIndent(),
        )
        val pickedHevc = selectBilibiliStream(fmp4HevcHighStreams, { true })
        assertEquals(StreamFormat.TS, pickedHevc?.first)
        assertEquals("hevc", pickedHevc?.second?.codecName)
        assertEquals(10000, pickedHevc?.second?.achievedQn)

        val av1OnlyStreams = JSONArray(
            """
            [
              {
                "protocol_name": "http_hls",
                "format": [{
                  "format_name": "fmp4",
                  "codec": [
                    {"codec_name": "av1", "current_qn": 400, "base_url": "/live/av1.m3u8", "url_info": [{"host": "https://cdn.example.com", "extra": ""}]}
                  ]
                }]
              }
            ]
            """.trimIndent(),
        )
        assertNull(selectBilibiliStream(av1OnlyStreams, { true }))

        val flvAndFmp4Streams = JSONArray(streams.toString()).apply {
            put(fmp4OnlyStreams.getJSONObject(0))
        }
        val preferFlv = selectBilibiliStream(flvAndFmp4Streams, { true })
        assertEquals(StreamFormat.FLV, preferFlv?.first)
    }

    @Test
    fun douyinCacheAndParseSupportOriginQualityMultiHopAndOfflineRoomStore() {
        DouyinRoomCache.clear()
        try {
            val room = DouyinRoom(
                roomId = "7001234567890123456",
                status = 2,
                title = "直播间",
                nickname = "主播",
                webRid = "123456",
                flvPullUrl = mapOf("ORIGIN" to "http://flv/origin.flv", "FULL_HD1" to "http://flv/hd.flv"),
                hlsPullUrlMap = emptyMap(),
            )
            DouyinRoomCache.store("web:123456", room, 1_000L)
            assertSame(room, DouyinRoomCache.lookup("web:123456", 2_000L, forStream = false))
            assertSame(room, DouyinRoomCache.lookup("web:123456", 2_500L, forStream = true))
            // Second forStream lookup within TTL evicts stale entry
            assertNull(DouyinRoomCache.lookup("web:123456", 3_000L, forStream = true))
        } finally {
            DouyinRoomCache.clear()
        }

        assertEquals(5, DOUYIN_QUALITY_LEVELS["ORIGIN"])
        val picked = pickDouyinStream(
            mapOf("FULL_HD1" to "http://f/hd.flv", "ORIGIN" to "http://f/origin.flv"),
            emptyMap(),
            requested = null,
        )
        assertEquals("ORIGIN", picked?.key)

        val direct = resolveDouyinRoomId(
            "https://v.douyin.com/abcDEF/",
            locationOf = { url ->
                when (url) {
                    "https://v.douyin.com/abcDEF/" -> "https://tracking.douyin.com/hop1"
                    "https://tracking.douyin.com/hop1" -> "https://live.douyin.com/654321"
                    else -> null
                }
            },
            landingOf = { null },
        )
        assertEquals("web:654321", direct)

        val offlineSsr = """
            <script>self.__pace_f.push([1,"a:{\"state\":{\"roomStore\":{\"roomInfo\":{\"room\":{\"id_str\":\"1112223334445556667\",\"status\":4,\"title\":\"下播了\",\"owner\":{\"nickname\":\"A\",\"web_rid\":\"987654\"}}}}}}"]);</script>
        """.trimIndent()
        val parsedOffline = parseSsrRoom(offlineSsr)
        assertNotNull(parsedOffline)
        assertFalse(parsedOffline!!.isLiving)
        assertEquals("987654", parsedOffline.webRid)
    }

    @Test
    fun huyaTreats429AsTransientIoAndFixesUnsignedRatioAndBareUrlIds() = runTest {
        assertEquals("888888", parseBareRoomId("https://www.huya.com/888888?from=test"))

        val client429 = mockClient { req -> textResponse(req, 429, "rate limited") }
        val huya429 = HuyaPlatform(client429)
        var caught429: Throwable? = null
        try {
            huya429.resolveStream("888888", null)
        } catch (t: Throwable) {
            caught429 = t
        }
        assertTrue(caught429 is IOException)
        assertFalse(caught429 is StreamNotAvailableException)

        val client404 = mockClient { req -> textResponse(req, 404, "not found") }
        val huya404 = HuyaPlatform(client404)
        var caught404: Throwable? = null
        try {
            huya404.resolveStream("888888", null)
        } catch (t: Throwable) {
            caught404 = t
        }
        assertTrue(caught404 is StreamNotAvailableException)

        val liveJson = """
            {
              "status": 200,
              "data": {
                "liveStatus": "ON",
                "profileInfo": {"uid": 10001},
                "liveData": {"nick": "虎牙主播", "roomName": "标题"},
                "stream": {
                  "flv": {
                    "multiLine": [
                      {"cdnType": "TX", "webPriorityRate": 10, "url": "http://cdn.huya.com/live/abc.flv"}
                    ],
                    "rateArray": [
                      {"iBitRate": 4000, "sDisplayName": "蓝光4M"}
                    ]
                  }
                }
              }
            }
        """.trimIndent()
        val huyaOk = HuyaPlatform(mockClient { req -> textResponse(req, 200, liveJson) })
        val stream = huyaOk.resolveStream("888888", 4000)
        assertEquals("http://cdn.huya.com/live/abc.flv?ratio=4000", stream.url)
        assertEquals("蓝光4M", stream.qualityLabel)
    }

    @Test
    fun douyuTreatsNonJsonBetardAsFailureAndJsonErrorAsUnavailable() = runTest {
        val htmlWaf = DouyuPlatform(mockClient { req -> textResponse(req, 200, "<html>challenge</html>", "text/html") })
        assertTrue(htmlWaf.checkLive("999") is LiveState.Failure)

        val noRoom = DouyuPlatform(mockClient { req -> textResponse(req, 200, """{"error":1,"data":{}}""") })
        assertTrue(noRoom.checkLive("999") is LiveState.Unavailable)
    }

    @Test
    fun kuaishouCooldownIsolatesRoomsCacheEvictsStreamRetriesAndSanitizesJs() = runTest {
        KuaishouCooldown.clear()
        KuaishouRoomCache.clear()
        try {
            KuaishouCooldown.record(10_000L, "roomA")
            assertTrue(KuaishouCooldown.remainingMillis(11_000L, "roomA") > 0L)
            assertEquals(0L, KuaishouCooldown.remainingMillis(11_000L, "roomB"))
            KuaishouCooldown.clear("roomB")
            assertTrue(KuaishouCooldown.remainingMillis(11_000L, "roomA") > 0L)

            val repHidden = KuaishouRepresentation(level = 4, url = "http://hidden", bitrate = 8000, hidden = true)
            val repVisible = KuaishouRepresentation(level = 3, url = "http://visible", bitrate = 4000, hidden = false)
            assertEquals(repVisible, pickKuaishouRepresentation(listOf(repHidden, repVisible), null))

            val hevcJson = JSONObject(
                """{"playUrls":{"hevc":{"adaptationSet":{"representation":[{"level":2,"url":"http://hevc.flv","bitrate":2000}]}}}}""",
            )
            assertEquals("http://hevc.flv", extractRepresentations(hevcJson).single().url)

            val dirtyJs = """{'k':"keep:undefined",'n':-Infinity,'p':Infinity,'u':undefined,'x':'say "hi\''}"""
            val cleanJson = JSONObject(sanitizeJsLiterals(dirtyJs))
            assertEquals("keep:undefined", cleanJson.getString("k"))
            assertTrue(cleanJson.isNull("n"))
            assertTrue(cleanJson.isNull("p"))
            assertTrue(cleanJson.isNull("u"))
            assertEquals("say \"hi'", cleanJson.getString("x"))

            var fetches = 0
            val ks = KuaishouPlatform(
                mockClient { req ->
                    fetches++
                    if (fetches == 1) {
                        textResponse(req, 200, "<html>not ks state</html>", "text/html")
                    } else {
                        textResponse(req, 429, "limit")
                    }
                },
            )
            // First checkLive returns Unrecognized -> must NOT populate KuaishouRoomCache
            assertTrue(ks.checkLive("ksRoom1") is LiveState.Failure)
            assertNull(KuaishouRoomCache.lookup("ksRoom1", System.currentTimeMillis()))

            // Second resolveStream hits 429 -> must record per-room cooldown
            var ex: Throwable? = null
            try {
                ks.resolveStream("ksRoom1", null)
            } catch (t: Throwable) {
                ex = t
            }
            assertTrue(ex is HttpStatusException)
            assertTrue(KuaishouCooldown.remainingMillis(System.currentTimeMillis(), "ksRoom1") > 0L)
        } finally {
            KuaishouCooldown.clear()
            KuaishouRoomCache.clear()
        }
    }

    @Test
    fun xiaohongshuExtractsShortUrlSanitizesBalancedStateAndClassifiesResponses() = runTest {
        assertEquals(
            "https://xhslink.com/o/AbC123",
            extractXhsShortUrl("快来看直播！ xhslink.com/o/AbC123，复制打开小红书"),
        )

        val stateHtml = """
            <script>window.__INITIAL_STATE__={"liveStream":{"pageStatus":"success","note":"}</script> undefined","extra":undefined,"roomData":{"roomInfo":{"roomId":"778899","roomTitle":"标题","pullConfig":"{\"h264\":[{\"master_url\":\"http://xhs.flv\"}]}"},"hostInfo":{"nickName":"小红书主播"}}}};</script>
        """.trimIndent()
        val parsedState = extractXhsInitialState(stateHtml)
        assertNotNull(parsedState)
        val stream = parseXhsPageStream(stateHtml, "https://xhslink.com/o/AbC123")
        assertNotNull(stream)
        assertEquals("https://www.xiaohongshu.com/livestream/778899", stream!!.headers["Referer"])

        val xhsNorm = XiaohongshuPlatform(
            mockClient { req ->
                val redirected = req.newBuilder()
                    .url("https://www.xiaohongshu.com/livestream/778899?xsec_token=SECRET_TOK")
                    .build()
                textResponse(redirected, 200, "ok", "text/html")
            },
        )
        assertEquals(
            "https://xhslink.com/o/AbC123",
            xhsNorm.normalizeRoomId("快看直播 https://xhslink.com/o/AbC123，打开App"),
        )

        val xhsWaf = XiaohongshuPlatform(mockClient { req -> textResponse(req, 200, "<html>waf</html>", "text/html") })
        assertTrue(xhsWaf.checkLive("778899") is LiveState.Failure)

        val xhs429 = XiaohongshuPlatform(mockClient { req -> textResponse(req, 429, "limit") })
        assertTrue(xhs429.checkLive("778899") is LiveState.RateLimited)

        val offlineHtml = """<script>window.__INITIAL_STATE__={"liveStream":{"pageStatus":"error"}};</script>"""
        val xhsOffline = XiaohongshuPlatform(mockClient { req -> textResponse(req, 200, offlineHtml, "text/html") })
        assertEquals(LiveState.Offline, xhsOffline.checkLive("778899"))
    }

    @Test
    fun channelsFallsBackFrom405HeadToGetRangeAndHandles429() = runTest {
        val channels = ChannelsPlatform(
            mockClient { req ->
                when (req.method) {
                    "HEAD" -> textResponse(req, 405, "method not allowed")
                    "GET" -> textResponse(req, 206, "ok")
                    else -> textResponse(req, 500, "unexpected")
                }
            },
        )
        val encoded = ChannelsPlatform.urlToRoomId("HTTP://example.com/live/stream.flv")
        assertTrue(channels.checkLive(encoded) is LiveState.Living)

        val channels429 = ChannelsPlatform(mockClient { req -> textResponse(req, 429, "limit") })
        assertTrue(channels429.checkLive(encoded) is LiveState.RateLimited)
    }
}
