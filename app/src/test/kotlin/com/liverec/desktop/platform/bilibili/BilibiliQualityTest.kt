package com.liverec.desktop.platform.bilibili

import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamNotAvailableException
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
import org.junit.Assert.assertTrue
import org.junit.Test

class BilibiliQualityTest {

    private fun mockClient(handler: (Request) -> Response): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain -> handler(chain.request()) })
            .build()

    private fun jsonResponse(request: Request, body: String, code: Int = 200): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("HTTP $code")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()

    private fun roomInitOk(realRoomId: Long = 223344L): String =
        """{"code":0,"message":"0","data":{"room_id":$realRoomId,"live_status":1}}"""

    private fun playInfoJson(streams: JSONArray, title: String = "测试直播间"): String =
        JSONObject()
            .put("code", 0)
            .put("message", "0")
            .put(
                "data",
                JSONObject()
                    .put("room_info", JSONObject().put("title", title))
                    .put(
                        "playurl_info",
                        JSONObject().put(
                            "playurl",
                            JSONObject().put("stream", streams),
                        ),
                    ),
            )
            .toString()

    private fun codecJson(
        codecName: String,
        currentQn: Int,
        baseUrl: String,
        host: String = "https://cdn.example.com",
        extra: String = "expires=3600",
        acceptQn: List<Int> = emptyList(),
        includeUrlInfo: Boolean = true,
    ): JSONObject = JSONObject().apply {
        put("codec_name", codecName)
        put("current_qn", currentQn)
        put("base_url", baseUrl)
        if (acceptQn.isNotEmpty()) {
            put("accept_qn", JSONArray(acceptQn))
        }
        val urlInfos = JSONArray()
        if (includeUrlInfo) {
            urlInfos.put(JSONObject().put("host", host).put("extra", extra))
        }
        put("url_info", urlInfos)
    }

    private fun streamEntry(
        protocolName: String,
        formatName: String,
        vararg codecs: JSONObject,
    ): JSONObject = JSONObject()
        .put("protocol_name", protocolName)
        .put(
            "format",
            JSONArray().put(
                JSONObject()
                    .put("format_name", formatName)
                    .put("codec", JSONArray(codecs.toList())),
            ),
        )

    @Test
    fun `auto quality queries qn 30000 and unlocks Dolby fMP4 over lower-qn FLV`() = runTest {
        val playInfoQns = mutableListOf<String?>()
        val streams = JSONArray()
            .put(
                streamEntry(
                    "http_stream",
                    "flv",
                    codecJson("avc", 10000, "/live/10000.flv", acceptQn = listOf(10000, 400, 250)),
                ),
            )
            .put(
                streamEntry(
                    "http_hls",
                    "fmp4",
                    codecJson(
                        "hevc",
                        30000,
                        "/live/dolby.m3u8",
                        acceptQn = listOf(30000, 25000, 20000, 15000, 10000),
                    ),
                ),
            )

        val platform = BilibiliPlatform(
            client = mockClient { req ->
                when {
                    req.url.encodedPath.endsWith("/room_init") -> jsonResponse(req, roomInitOk())
                    req.url.encodedPath.endsWith("/getRoomPlayInfo") -> {
                        playInfoQns += req.url.queryParameter("qn")
                        jsonResponse(req, playInfoJson(streams))
                    }
                    else -> error("Unexpected URL: ${req.url}")
                }
            },
            cookieProvider = { null },
        )

        val infoNull = platform.resolveStream("12345", null)
        assertEquals(listOf("30000"), playInfoQns)
        assertEquals(StreamFormat.TS, infoNull.format)
        assertEquals("杜比", infoNull.qualityLabel)
        assertEquals("https://cdn.example.com/live/dolby.m3u8?expires=3600", infoNull.url)

        playInfoQns.clear()
        val infoAutoSentinel = platform.resolveStream("12345", QUALITY_AUTO)
        assertEquals(listOf("30000"), playInfoQns)
        assertEquals("杜比", infoAutoSentinel.qualityLabel)
    }

    @Test
    fun `auto quality retries once with highest compatible accept_qn ignoring av1 accept_qn`() = runTest {
        val playInfoQns = mutableListOf<String?>()
        val firstStreams = JSONArray()
            .put(
                streamEntry(
                    "http_stream",
                    "flv",
                    codecJson("avc", 10000, "/live/10000.flv", acceptQn = listOf(10000, 400)),
                ),
            )
            .put(
                streamEntry(
                    "http_hls",
                    "fmp4",
                    codecJson("hevc", 10000, "/live/hevc_10000.m3u8", acceptQn = listOf(20000, 15000, 10000)),
                    // av1 advertises 30000/25000, but av1 is incompatible with FLV muxing and must be ignored
                    codecJson("av1", 10000, "/live/av1.m3u8", acceptQn = listOf(30000, 25000, 20000)),
                ),
            )
        val secondStreams = JSONArray()
            .put(
                streamEntry(
                    "http_stream",
                    "flv",
                    codecJson("avc", 10000, "/live/10000.flv", acceptQn = listOf(10000, 400)),
                ),
            )
            .put(
                streamEntry(
                    "http_hls",
                    "fmp4",
                    codecJson("hevc", 20000, "/live/hevc_4k.m3u8", acceptQn = listOf(20000, 15000, 10000)),
                ),
            )

        val platform = BilibiliPlatform(
            client = mockClient { req ->
                when {
                    req.url.encodedPath.endsWith("/room_init") -> jsonResponse(req, roomInitOk())
                    req.url.encodedPath.endsWith("/getRoomPlayInfo") -> {
                        val qn = req.url.queryParameter("qn")
                        playInfoQns += qn
                        when (qn) {
                            "30000" -> jsonResponse(req, playInfoJson(firstStreams))
                            "20000" -> jsonResponse(req, playInfoJson(secondStreams))
                            else -> error("Unexpected qn=$qn")
                        }
                    }
                    else -> error("Unexpected URL: ${req.url}")
                }
            },
            cookieProvider = { null },
        )

        val info = platform.resolveStream("12345", null)
        assertEquals(listOf("30000", "20000"), playInfoQns)
        assertEquals(StreamFormat.TS, info.format)
        assertEquals("4K", info.qualityLabel)
        assertEquals("https://cdn.example.com/live/hevc_4k.m3u8?expires=3600", info.url)
    }

    @Test
    fun `auto quality retries once to unlock 25000 even when initial fmp4 lacks url_info`() = runTest {
        val playInfoQns = mutableListOf<String?>()
        val firstStreams = JSONArray()
            .put(
                streamEntry(
                    "http_stream",
                    "flv",
                    codecJson("avc", 10000, "/live/10000.flv", acceptQn = listOf(10000, 400)),
                ),
            )
            .put(
                streamEntry(
                    "http_hls",
                    "fmp4",
                    codecJson(
                        "hevc",
                        0,
                        "",
                        acceptQn = listOf(25000, 15000, 10000),
                        includeUrlInfo = false,
                    ),
                ),
            )
        val secondStreams = JSONArray()
            .put(
                streamEntry(
                    "http_hls",
                    "fmp4",
                    codecJson("hevc", 25000, "/live/hdr_25000.m3u8", acceptQn = listOf(25000, 15000, 10000)),
                ),
            )

        val platform = BilibiliPlatform(
            client = mockClient { req ->
                when {
                    req.url.encodedPath.endsWith("/room_init") -> jsonResponse(req, roomInitOk())
                    req.url.encodedPath.endsWith("/getRoomPlayInfo") -> {
                        val qn = req.url.queryParameter("qn")
                        playInfoQns += qn
                        when (qn) {
                            "30000" -> jsonResponse(req, playInfoJson(firstStreams))
                            "25000" -> jsonResponse(req, playInfoJson(secondStreams))
                            else -> error("Unexpected qn=$qn")
                        }
                    }
                    else -> error("Unexpected URL: ${req.url}")
                }
            },
            cookieProvider = { null },
        )

        val info = platform.resolveStream("12345", null)
        assertEquals(listOf("30000", "25000"), playInfoQns)
        assertEquals(StreamFormat.TS, info.format)
        assertEquals(qnLabel(25000), info.qualityLabel)
        assertEquals("https://cdn.example.com/live/hdr_25000.m3u8?expires=3600", info.url)
    }

    @Test
    fun `auto quality keeps first selection if follow-up query fails or returns lower qn`() = runTest {
        val firstStreams = JSONArray()
            .put(
                streamEntry(
                    "http_stream",
                    "flv",
                    codecJson("avc", 10000, "/live/10000.flv", acceptQn = listOf(15000, 10000, 400)),
                ),
            )

        val retryFailsPlatform = BilibiliPlatform(
            client = mockClient { req ->
                when {
                    req.url.encodedPath.endsWith("/room_init") -> jsonResponse(req, roomInitOk())
                    req.url.encodedPath.endsWith("/getRoomPlayInfo") -> {
                        when (req.url.queryParameter("qn")) {
                            "30000" -> jsonResponse(req, playInfoJson(firstStreams))
                            "15000" -> jsonResponse(req, """{"code":500,"message":"busy"}""", code = 500)
                            else -> error("Unexpected qn")
                        }
                    }
                    else -> error("Unexpected URL: ${req.url}")
                }
            },
            cookieProvider = { null },
        )
        val fallbackOnError = retryFailsPlatform.resolveStream("12345", null)
        assertEquals(StreamFormat.FLV, fallbackOnError.format)
        assertEquals("原画", fallbackOnError.qualityLabel)

        val lowerSecondStreams = JSONArray()
            .put(
                streamEntry(
                    "http_stream",
                    "flv",
                    codecJson("avc", 400, "/live/400.flv", acceptQn = listOf(15000, 10000, 400)),
                ),
            )
        val retryWorsePlatform = BilibiliPlatform(
            client = mockClient { req ->
                when {
                    req.url.encodedPath.endsWith("/room_init") -> jsonResponse(req, roomInitOk())
                    req.url.encodedPath.endsWith("/getRoomPlayInfo") -> {
                        when (req.url.queryParameter("qn")) {
                            "30000" -> jsonResponse(req, playInfoJson(firstStreams))
                            "15000" -> jsonResponse(req, playInfoJson(lowerSecondStreams))
                            else -> error("Unexpected qn")
                        }
                    }
                    else -> error("Unexpected URL: ${req.url}")
                }
            },
            cookieProvider = { null },
        )
        val keptFirst = retryWorsePlatform.resolveStream("12345", null)
        assertEquals("原画", keptFirst.qualityLabel)
        assertEquals("https://cdn.example.com/live/10000.flv?expires=3600", keptFirst.url)
    }

    @Test
    fun `explicit quality stays within cap and gracefully downgrades to closest available qn`() = runTest {
        val exactQns = mutableListOf<String?>()
        val mixedStreams = JSONArray()
            .put(
                streamEntry(
                    "http_stream",
                    "flv",
                    codecJson("avc", 400, "/live/400.flv", acceptQn = listOf(30000, 10000, 400, 250)),
                ),
            )
            .put(
                streamEntry(
                    "http_hls",
                    "fmp4",
                    codecJson("hevc", 10000, "/live/10000.m3u8", acceptQn = listOf(30000, 10000, 400, 250)),
                ),
            )
        val exactPlatform = BilibiliPlatform(
            client = mockClient { req ->
                when {
                    req.url.encodedPath.endsWith("/room_init") -> jsonResponse(req, roomInitOk())
                    req.url.encodedPath.endsWith("/getRoomPlayInfo") -> {
                        exactQns += req.url.queryParameter("qn")
                        jsonResponse(req, playInfoJson(mixedStreams))
                    }
                    else -> error("Unexpected URL")
                }
            },
            cookieProvider = { null },
        )
        val explicit400 = exactPlatform.resolveStream("12345", 400)
        assertEquals(listOf("400"), exactQns)
        assertEquals(StreamFormat.FLV, explicit400.format)
        assertEquals("蓝光", explicit400.qualityLabel)

        // Explicit 15000 (2K) when room has [20000, 10000, 400]: first falls back to 400 -> retries 10000 (<= 15000), not 20000
        val downgradeQns = mutableListOf<String?>()
        val downgradeFirst = JSONArray().put(
            streamEntry(
                "http_stream",
                "flv",
                codecJson("avc", 400, "/live/400.flv", acceptQn = listOf(20000, 10000, 400)),
            ),
        )
        val downgradeSecond = JSONArray().put(
            streamEntry(
                "http_stream",
                "flv",
                codecJson("avc", 10000, "/live/10000.flv", acceptQn = listOf(20000, 10000, 400)),
            ),
        )
        val downgradePlatform = BilibiliPlatform(
            client = mockClient { req ->
                when {
                    req.url.encodedPath.endsWith("/room_init") -> jsonResponse(req, roomInitOk())
                    req.url.encodedPath.endsWith("/getRoomPlayInfo") -> {
                        val qn = req.url.queryParameter("qn")
                        downgradeQns += qn
                        when (qn) {
                            "15000" -> jsonResponse(req, playInfoJson(downgradeFirst))
                            "10000" -> jsonResponse(req, playInfoJson(downgradeSecond))
                            else -> error("Unexpected qn=$qn")
                        }
                    }
                    else -> error("Unexpected URL")
                }
            },
            cookieProvider = { null },
        )
        val downgraded = downgradePlatform.resolveStream("12345", 15000)
        assertEquals(listOf("15000", "10000"), downgradeQns)
        assertEquals("原画", downgraded.qualityLabel)
    }

    @Test
    fun `cross-tier selection lets high-qn fMP4 beat low-qn FLV and TS`() {
        val streams = JSONArray()
            .put(
                streamEntry(
                    "http_stream",
                    "flv",
                    codecJson("avc", 400, "/live/flv_400.flv"),
                ),
            )
            .put(
                streamEntry(
                    "http_hls",
                    "ts",
                    codecJson("avc", 10000, "/live/ts_10000.m3u8"),
                ),
            )
            .put(
                streamEntry(
                    "http_hls",
                    "fmp4",
                    codecJson("hevc", 20000, "/live/fmp4_4k.m3u8"),
                ),
            )

        val picked = selectBilibiliStream(streams, { true })
        assertNotNull(picked)
        assertEquals(StreamFormat.TS, picked!!.first)
        assertEquals(20000, picked.second.achievedQn)
        assertEquals("hevc", picked.second.codecName)
        assertEquals("4K", picked.second.label)
        assertEquals("https://cdn.example.com/live/fmp4_4k.m3u8?expires=3600", picked.second.url)
    }

    @Test
    fun `same achievedQn prefers flv over ts over fmp4 and avc over hevc`() {
        val allSameQn = JSONArray()
            .put(
                streamEntry(
                    "http_hls",
                    "fmp4",
                    codecJson("avc", 10000, "/live/fmp4_avc.m3u8"),
                    codecJson("hevc", 10000, "/live/fmp4_hevc.m3u8"),
                ),
            )
            .put(
                streamEntry(
                    "http_hls",
                    "ts",
                    codecJson("avc", 10000, "/live/ts_avc.m3u8"),
                ),
            )
            .put(
                streamEntry(
                    "http_stream",
                    "flv",
                    codecJson("hevc", 10000, "/live/flv_hevc.flv"),
                    codecJson("avc", 10000, "/live/flv_avc.flv"),
                ),
            )

        val pickedFlv = selectBilibiliStream(allSameQn, { true })
        assertNotNull(pickedFlv)
        assertEquals(StreamFormat.FLV, pickedFlv!!.first)
        assertEquals("avc", pickedFlv.second.codecName)
        assertEquals("https://cdn.example.com/live/flv_avc.flv?expires=3600", pickedFlv.second.url)

        val tsVsFmp4 = JSONArray()
            .put(streamEntry("http_hls", "fmp4", codecJson("avc", 10000, "/live/fmp4_avc.m3u8")))
            .put(streamEntry("http_hls", "ts", codecJson("avc", 10000, "/live/ts_avc.m3u8")))
        val pickedTs = selectBilibiliStream(tsVsFmp4, { true })
        assertEquals(StreamFormat.TS, pickedTs?.first)
        assertEquals("https://cdn.example.com/live/ts_avc.m3u8?expires=3600", pickedTs?.second?.url)

        val flvHevcVsFmp4Avc = JSONArray()
            .put(streamEntry("http_hls", "fmp4", codecJson("avc", 10000, "/live/fmp4_avc.m3u8")))
            .put(streamEntry("http_stream", "flv", codecJson("hevc", 10000, "/live/flv_hevc.flv")))
        val pickedFlvHevc = selectBilibiliStream(flvHevcVsFmp4Avc, { true })
        assertEquals(StreamFormat.FLV, pickedFlvHevc?.first)
        assertEquals("hevc", pickedFlvHevc?.second?.codecName)

        val fmp4AvcVsHevc = JSONArray()
            .put(
                streamEntry(
                    "http_hls",
                    "fmp4",
                    codecJson("hevc", 20000, "/live/fmp4_hevc.m3u8"),
                    codecJson("avc", 20000, "/live/fmp4_avc.m3u8"),
                ),
            )
        val pickedFmp4Avc = selectBilibiliStream(fmp4AvcVsHevc, { true })
        assertEquals(StreamFormat.TS, pickedFmp4Avc?.first)
        assertEquals("avc", pickedFmp4Avc?.second?.codecName)
    }

    @Test
    fun `filters out av1 across all tiers`() = runTest {
        val mixedWithAv1 = JSONArray()
            .put(streamEntry("http_stream", "flv", codecJson("av1", 30000, "/live/flv_av1.flv")))
            .put(streamEntry("http_hls", "ts", codecJson("av1", 30000, "/live/ts_av1.m3u8")))
            .put(
                streamEntry(
                    "http_hls",
                    "fmp4",
                    codecJson("av1", 30000, "/live/fmp4_av1.m3u8"),
                    codecJson("hevc", 15000, "/live/fmp4_2k.m3u8"),
                ),
            )
        val picked = selectBilibiliStream(mixedWithAv1, { true })
        assertNotNull(picked)
        assertEquals("hevc", picked!!.second.codecName)
        assertEquals(15000, picked.second.achievedQn)

        val onlyAv1 = JSONArray()
            .put(streamEntry("http_stream", "flv", codecJson("av1", 10000, "/live/flv_av1.flv")))
            .put(streamEntry("http_hls", "ts", codecJson("av1", 10000, "/live/ts_av1.m3u8")))
            .put(streamEntry("http_hls", "fmp4", codecJson("av1", 20000, "/live/fmp4_av1.m3u8")))
        assertNull(selectBilibiliStream(onlyAv1, { true }))

        val platform = BilibiliPlatform(
            client = mockClient { req ->
                when {
                    req.url.encodedPath.endsWith("/room_init") -> jsonResponse(req, roomInitOk())
                    req.url.encodedPath.endsWith("/getRoomPlayInfo") -> jsonResponse(req, playInfoJson(onlyAv1))
                    else -> error("Unexpected URL")
                }
            },
            cookieProvider = { null },
        )
        var thrown: Throwable? = null
        try {
            platform.resolveStream("12345", null)
        } catch (t: Throwable) {
            thrown = t
        }
        assertTrue("Expected StreamNotAvailableException, got $thrown", thrown is StreamNotAvailableException)
    }

    @Test
    fun `qualityOptions and qnLabel include 25000 consistently`() {
        val options = BilibiliPlatform(cookieProvider = { null }).qualityOptions
        val codes = options.map { it.code }
        assertTrue("qualityOptions must include 25000", 25000 in codes)
        assertEquals(
            listOf(QUALITY_AUTO, 30000, 25000, 20000, 15000, 10000, 400, 250, 150, 80),
            codes,
        )

        val label25000 = qnLabel(25000)
        assertTrue(label25000.isNotBlank())
        assertFalse(label25000.startsWith("qn="))
        assertEquals(label25000, options.first { it.code == 25000 }.label)

        // All concrete quality options must stay aligned with qnLabel for QualityProbe exact-match checks
        for (option in options.filter { it.code > 0 }) {
            assertEquals(qnLabel(option.code), option.label)
        }
    }

    @Test
    fun `streamHeaders strips Cookie while Bilibili API requests keep Cookie`() = runTest {
        val secretCookie = "SESSDATA=secret_token_998877; bili_jct=csrf_secret"
        val capturedApiRequests = mutableListOf<Request>()
        val streams = JSONArray().put(
            streamEntry(
                "http_stream",
                "flv",
                codecJson("avc", 10000, "/live/room.flv", acceptQn = listOf(10000, 400)),
            ),
        )

        val platform = BilibiliPlatform(
            client = mockClient { req ->
                capturedApiRequests += req
                when {
                    req.url.encodedPath.endsWith("/room_init") -> jsonResponse(req, roomInitOk())
                    req.url.encodedPath.endsWith("/getRoomPlayInfo") -> jsonResponse(req, playInfoJson(streams))
                    else -> error("Unexpected URL: ${req.url}")
                }
            },
            cookieProvider = { secretCookie },
        )

        val streamInfo = platform.resolveStream("12345", null)

        // API requests to api.live.bilibili.com must keep Cookie
        assertTrue("Expected at least room_init + getRoomPlayInfo requests", capturedApiRequests.size >= 2)
        for (req in capturedApiRequests) {
            assertEquals("api.live.bilibili.com", req.url.host)
            assertEquals(secretCookie, req.header("Cookie"))
        }

        // CDN stream headers (both direct method and StreamInfo.headers) must strip Cookie
        for (headers in listOf(platform.streamHeaders(), streamInfo.headers)) {
            assertTrue(
                "CDN headers must never contain Cookie",
                headers.keys.none { it.equals("Cookie", ignoreCase = true) },
            )
            assertTrue(
                "CDN header values must never leak SESSDATA",
                headers.values.none { it.contains("SESSDATA", ignoreCase = true) || it.contains("secret_token_998877") },
            )
            assertEquals("https://live.bilibili.com/", headers["Referer"])
            assertEquals("https://live.bilibili.com", headers["Origin"])
            assertFalse(headers["User-Agent"].isNullOrBlank())
        }
    }
}
