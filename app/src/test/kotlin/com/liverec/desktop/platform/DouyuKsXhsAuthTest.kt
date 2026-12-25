package com.liverec.desktop.platform

import com.liverec.desktop.platform.douyin.DOUYIN_REFERER
import com.liverec.desktop.platform.douyin.DOUYIN_UA
import com.liverec.desktop.platform.douyin.DouyinPlatform
import com.liverec.desktop.platform.douyin.DouyinRealOriginBackoff
import com.liverec.desktop.platform.douyin.DouyinRoomCache
import com.liverec.desktop.platform.douyin.DouyinSession
import com.liverec.desktop.platform.douyin.DouyinTtwidRefreshCooldown
import com.liverec.desktop.platform.douyin.REAL_ORIGIN_PROBE_MAX_BYTES
import com.liverec.desktop.platform.douyin.REAL_ORIGIN_PROBE_TIMEOUT_MILLIS
import com.liverec.desktop.platform.douyin.RealOriginProbeResult
import com.liverec.desktop.platform.douyin.hasDouyinLoginSessionCookie
import com.liverec.desktop.platform.douyu.DOUYU_PLAY_VER
import com.liverec.desktop.platform.douyu.DOUYU_QUALITY_LADDER
import com.liverec.desktop.platform.douyu.DOUYU_REFERER
import com.liverec.desktop.platform.douyu.DOUYU_UA
import com.liverec.desktop.platform.douyu.DouyuCdnNode
import com.liverec.desktop.platform.douyu.DouyuMultiRate
import com.liverec.desktop.platform.douyu.DouyuPlatform
import com.liverec.desktop.platform.douyu.DouyuPlayResult
import com.liverec.desktop.platform.douyu.MAX_ENC_TIME
import com.liverec.desktop.platform.douyu.douyuAuth
import com.liverec.desktop.platform.douyu.douyuQualityLabel
import com.liverec.desktop.platform.douyu.extractDouyuDid
import com.liverec.desktop.platform.douyu.isDouyuAnonymousDowngrade
import com.liverec.desktop.platform.douyu.isDouyuScdn
import com.liverec.desktop.platform.douyu.parseEncryption
import com.liverec.desktop.platform.douyu.parsePlayResponse
import com.liverec.desktop.platform.douyu.patchDouyuWsExpireUrl
import com.liverec.desktop.platform.douyu.pickPreferredNonScdnCdns
import com.liverec.desktop.platform.kuaishou.KuaishouCooldown
import com.liverec.desktop.platform.kuaishou.KuaishouPlatform
import com.liverec.desktop.platform.kuaishou.KuaishouRoomCache
import com.liverec.desktop.platform.xiaohongshu.XiaohongshuPlatform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okhttp3.FormBody
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

class DouyuKsXhsAuthTest {

    @Before
    fun resetCachesBefore() {
        KuaishouCooldown.clear()
        KuaishouRoomCache.clear()
        DouyinRoomCache.clear()
        DouyinSession.clear()
        DouyinTtwidRefreshCooldown.clear()
        DouyinRealOriginBackoff.clear()
    }

    @After
    fun resetCachesAfter() {
        KuaishouCooldown.clear()
        KuaishouRoomCache.clear()
        DouyinRoomCache.clear()
        DouyinSession.clear()
        DouyinTtwidRefreshCooldown.clear()
        DouyinRealOriginBackoff.clear()
    }

    private fun mockClient(handler: (Request) -> Response): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain -> handler(chain.request()) })
            .build()

    private fun textResponse(
        request: Request,
        code: Int,
        body: String,
        contentType: String = "application/json; charset=utf-8",
        headers: Map<String, String> = emptyMap(),
    ): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("HTTP $code")
        .apply {
            for ((k, v) in headers) header(k, v)
        }
        .body(body.toResponseBody(contentType.toMediaType()))
        .build()

    private fun formParams(request: Request): Map<String, String> {
        val body = request.body as? FormBody ?: return emptyMap()
        return buildMap {
            for (i in 0 until body.size) {
                put(body.name(i), body.value(i))
            }
        }
    }

    private fun douyuEncryptionJson(encTime: Int = 1000): String =
        JSONObject().put(
            "data",
            JSONObject()
                .put("key", "secret_key_01")
                .put("rand_str", "rand_abc")
                .put("enc_time", encTime)
                .put("is_special", 0)
                .put("enc_data", "enc_payload_xyz")
                .put("expire_at", 1_900_000_000L),
        ).toString()

    private fun douyuPlayJson(
        rtmpUrl: String = "https://hw1a.douyucdn.cn/live",
        rtmpLive: String = "100rPCLP.flv?wsAuth=sig123&token=tok456",
        rate: Int = 0,
        rtmpCdn: String = "hw-h5",
        streamStatus: Int = 1,
        multirates: List<DouyuMultiRate> = listOf(
            DouyuMultiRate("原画2K60", 0, 20231, 1),
            DouyuMultiRate("蓝光8M", 8, 8000, 1),
            DouyuMultiRate("蓝光4M", 4, 4000, 1),
            DouyuMultiRate("超清", 3, 2000, 0),
        ),
        cdns: List<DouyuCdnNode> = listOf(
            DouyuCdnNode("hw-h5", "线路7"),
            DouyuCdnNode("ws-h5", "线路1"),
        ),
    ): String {
        val ratesArray = JSONArray()
        for (m in multirates) {
            ratesArray.put(
                JSONObject()
                    .put("name", m.name)
                    .put("rate", m.rate)
                    .put("bit", m.bit)
                    .put("highBit", m.highBit),
            )
        }
        val cdnsArray = JSONArray()
        for (c in cdns) {
            cdnsArray.put(JSONObject().put("cdn", c.cdn).put("name", c.name))
        }
        return JSONObject()
            .put("error", 0)
            .put("msg", "ok")
            .put(
                "data",
                JSONObject()
                    .put("rtmp_url", rtmpUrl)
                    .put("rtmp_live", rtmpLive)
                    .put("rate", rate)
                    .put("rtmp_cdn", rtmpCdn)
                    .put("streamStatus", streamStatus)
                    .put("multirates", ratesArray)
                    .put("cdnsWithName", cdnsArray),
            )
            .toString()
    }

    private fun newDouyinPlatform(
        client: OkHttpClient,
        cookieProvider: () -> String?,
    ): DouyinPlatform = DouyinPlatform(
        client = client,
        nowMillis = { 100_000L },
        cookieProvider = cookieProvider,
        realOriginProbeTimeoutMillis = REAL_ORIGIN_PROBE_TIMEOUT_MILLIS,
        realOriginProbeMaxBytes = REAL_ORIGIN_PROBE_MAX_BYTES,
        realOriginProber = { _, _, _, _, _ -> RealOriginProbeResult.Failure("not-used") },
    )

    // ───────────────────────── 1. 斗鱼：dy_did / Cookie / CDN 零 Cookie / MAX_ENC_TIME ─────────────────────────

    @Test
    fun douyuExtractsDidCaseInsensitivelyAndRelaxesMaxEncTimeTo4096() {
        assertEquals("10000000000000000000000000001501", extractDouyuDid("acf_auth=abc; dy_did=10000000000000000000000000001501; acf_uid=42"))
        assertEquals("AbCdEf0123456789", extractDouyuDid("foo=1; DY_DID=AbCdEf0123456789"))
        assertEquals("quoted_did_99", extractDouyuDid("other_dy_did=wrong; Dy_Did=\"quoted_did_99\""))
        assertNull(extractDouyuDid("dy_did=; acf_auth=abc"))
        assertNull(extractDouyuDid("acf_auth=abc; acf_uid=42"))
        assertNull(extractDouyuDid("   "))
        assertNull(extractDouyuDid(null))

        assertEquals(4096, MAX_ENC_TIME)
        assertNotNull(parseEncryption(douyuEncryptionJson(encTime = 1000)))
        assertNotNull(parseEncryption(douyuEncryptionJson(encTime = 1001)))
        assertNotNull(parseEncryption(douyuEncryptionJson(encTime = 4096)))
        assertNull(parseEncryption(douyuEncryptionJson(encTime = 4097)))
        assertNull(parseEncryption(douyuEncryptionJson(encTime = -1)))

        assertEquals("原画", DOUYU_QUALITY_LADDER.first { it.code == 0 }.label)
        assertEquals("原画", douyuQualityLabel(0))
    }

    @Test
    fun douyuSendsCookieAndSameDyDidToEncryptionAndPlayWhileStrippingCookieFromCdnHeaders() = runTest {
        val secretCookie = "acf_auth=SECRET_DOUYU_AUTH; acf_uid=88888; Dy_Did=deadbeef00112233445566778899aabb"
        val capturedRequests = mutableListOf<Request>()

        val platform = DouyuPlatform(
            client = mockClient { req ->
                capturedRequests += req
                when {
                    req.url.encodedPath.endsWith("/getEncryption") -> textResponse(
                        req,
                        200,
                        douyuEncryptionJson(encTime = 1000),
                        headers = mapOf("Date" to "Fri, 25 Dec 2026 12:00:00 GMT"),
                    )
                    req.url.encodedPath.endsWith("/getH5PlayV1/63136") -> textResponse(
                        req,
                        200,
                        douyuPlayJson(
                            rtmpUrl = "https://hw1a.douyucdn.cn/live",
                            rtmpLive = "63136_origin.flv?wsAuth=ok",
                            rate = 0,
                            rtmpCdn = "hw-h5",
                        ),
                    )
                    else -> error("Unexpected URL: ${req.url}")
                }
            },
            cookieProvider = { secretCookie },
        )

        val stream = platform.resolveStream("63136", quality = null)

        assertEquals(2, capturedRequests.size)
        val encReq = capturedRequests[0]
        val playReq = capturedRequests[1]

        // getEncryption 和 getH5PlayV1 必须同时携带 Cookie 与同一个 dy_did
        assertEquals("deadbeef00112233445566778899aabb", encReq.url.queryParameter("did"))
        assertEquals(secretCookie, encReq.header("Cookie"))
        assertEquals(DOUYU_REFERER, encReq.header("Referer"))

        val form = formParams(playReq)
        assertEquals("deadbeef00112233445566778899aabb", form["did"])
        assertEquals(secretCookie, playReq.header("Cookie"))
        assertEquals(DOUYU_REFERER, playReq.header("Referer"))

        // 表单必填参数补齐校验
        assertEquals("0", form["rate"])
        assertEquals("0", form["iar"])
        assertEquals("0", form["ive"])
        assertEquals("0", form["hevc"])
        assertEquals(DOUYU_PLAY_VER, form["ver"])
        assertEquals("0", form["fa"])
        assertEquals("0", form["sov"])
        assertEquals("enc_payload_xyz", form["enc_data"])

        // 验证签名与 enc_time=1000 一致
        val expectedAuth = douyuAuth(
            randStr = "rand_abc",
            key = "secret_key_01",
            encTime = 1000,
            isSpecial = 0,
            rid = "63136",
            tt = form["tt"]!!.toLong(),
        )
        assertEquals(expectedAuth, form["auth"])

        // 真实画质名称来自 multirates
        assertEquals("原画2K60", stream.qualityLabel)
        assertEquals("https://hw1a.douyucdn.cn/live/63136_origin.flv?wsAuth=ok", stream.url)

        // CDN 拉流头严禁携带 Cookie，且包含 Referer + User-Agent
        assertTrue(stream.headers.keys.none { it.equals("Cookie", ignoreCase = true) })
        assertTrue(stream.headers.values.none { it.contains("SECRET_DOUYU_AUTH") })
        assertEquals(DOUYU_REFERER, stream.headers["Referer"])
        assertEquals(DOUYU_UA, stream.headers["User-Agent"])
    }

    // ───────────────────────── 2. 斗鱼：multirates / cdnsWithName / scdn 避让 / 匿名网宿 &expire=0 ─────────────────────────

    @Test
    fun douyuParsesMultiratesCdnsStreamStatusAndSwitchesAwayFromScdn() = runTest {
        val rawPlay = douyuPlayJson(
            rtmpUrl = "https://scdn1.douyucdn.cn/live",
            rtmpLive = "100_scdn.flv?auth=abc",
            rate = 8,
            rtmpCdn = "scdncth5",
            streamStatus = 1,
            cdns = listOf(
                DouyuCdnNode("scdncth5", "备用"),
                DouyuCdnNode("ali-h5", "阿里"),
                DouyuCdnNode("tct-h5", "腾讯"),
                DouyuCdnNode("ws-h5", "网宿"),
                DouyuCdnNode("hw-h5", "华为"),
            ),
        )
        val parsed = parsePlayResponse(rawPlay)
        assertTrue(parsed is DouyuPlayResult.Ok)
        val ok = (parsed as DouyuPlayResult.Ok).stream
        assertEquals("scdncth5", ok.rtmpCdn)
        assertEquals(1, ok.streamStatus)
        assertEquals(4, ok.multirates.size)
        assertEquals("原画2K60", ok.multirates[0].name)
        assertEquals(20231, ok.multirates[0].bit)
        assertEquals(1, ok.multirates[0].highBit)
        assertEquals(5, ok.cdnsWithName.size)
        assertTrue(isDouyuScdn(ok.rtmpCdn))
        assertEquals(listOf("hw-h5", "ws-h5", "tct-h5", "ali-h5"), pickPreferredNonScdnCdns(ok.cdnsWithName))
        assertEquals("蓝光8M", douyuQualityLabel(8, ok.multirates))

        val playForms = mutableListOf<Map<String, String>>()
        val platform = DouyuPlatform(
            client = mockClient { req ->
                when {
                    req.url.encodedPath.endsWith("/getEncryption") -> textResponse(
                        req,
                        200,
                        douyuEncryptionJson(encTime = 5),
                        headers = mapOf("Date" to "Fri, 25 Dec 2026 12:00:00 GMT"),
                    )
                    req.url.encodedPath.endsWith("/getH5PlayV1/100") -> {
                        val f = formParams(req)
                        playForms += f
                        if (f["cdn"] == null) {
                            textResponse(req, 200, rawPlay)
                        } else {
                            textResponse(
                                req,
                                200,
                                douyuPlayJson(
                                    rtmpUrl = "https://hw1a.douyucdn.cn/live",
                                    rtmpLive = "100_hw.flv?auth=def",
                                    rate = 0,
                                    rtmpCdn = f["cdn"]!!,
                                    multirates = listOf(DouyuMultiRate("原画1080P60", 0, 10187, 1)),
                                ),
                            )
                        }
                    }
                    else -> error("Unexpected URL: ${req.url}")
                }
            },
            cookieProvider = { "acf_auth=tok; dy_did=11223344556677889900aabbccddeeff" },
        )

        val stream = platform.resolveStream("100", quality = QUALITY_AUTO)
        assertEquals(2, playForms.size)
        assertNull(playForms[0]["cdn"])
        assertEquals("hw-h5", playForms[1]["cdn"])
        // 重取必须复用同一组签名与 did
        assertEquals(playForms[0]["auth"], playForms[1]["auth"])
        assertEquals(playForms[0]["enc_data"], playForms[1]["enc_data"])
        assertEquals(playForms[0]["tt"], playForms[1]["tt"])
        assertEquals(playForms[0]["did"], playForms[1]["did"])

        assertEquals("https://hw1a.douyucdn.cn/live/100_hw.flv?auth=def", stream.url)
        assertEquals("原画1080P60", stream.qualityLabel)
    }

    @Test
    fun douyuAppendsExpireZeroForAnonymousWangsuWithoutBreakingSignatureAndDetectsDowngrade() = runTest {
        val rawWsUrl = "https://ws1a.douyucdn.cn/live/100_4000.flv?wsAuth=0d910d5339eba&token=web-h5-0-100&expire=300&fcdn=ws"
        val patched = patchDouyuWsExpireUrl(rawWsUrl, rtmpCdn = "ws-h5", hasCookie = false)
        assertEquals("$rawWsUrl&expire=0", patched)
        // 必须保留原 wsAuth 与 expire=300 不做删改
        assertTrue(patched.contains("wsAuth=0d910d5339eba"))
        assertTrue(patched.contains("expire=300"))
        assertTrue(patched.endsWith("&expire=0"))
        // 幂等性：已含 expire=0 不重复追加
        assertEquals(patched, patchDouyuWsExpireUrl(patched, rtmpCdn = "ws-h5", hasCookie = false))

        // 匿名 ws-h5 无 expire=300 也追加 &expire=0
        val noExpireWs = "https://ws1a.douyucdn.cn/live/100_4000.flv?wsAuth=abc&fcdn=ws"
        assertEquals("$noExpireWs&expire=0", patchDouyuWsExpireUrl(noExpireWs, rtmpCdn = "ws-h5", hasCookie = false))

        // 已登录且非 expire=300 的 hw-h5 保持原样
        val hwUrl = "https://hw1a.douyucdn.cn/live/100.flv?txSecret=xyz&txTime=6789"
        assertEquals(hwUrl, patchDouyuWsExpireUrl(hwUrl, rtmpCdn = "hw-h5", hasCookie = true))

        // 匿名降档检测
        val rates = listOf(
            DouyuMultiRate("原画1080P60", 0, 10109, 1),
            DouyuMultiRate("蓝光4M", 4, 4000, 1),
        )
        assertTrue(isDouyuAnonymousDowngrade(requestedRate = 0, actualRate = 4, multirates = rates, hasCookie = false))
        assertFalse(isDouyuAnonymousDowngrade(requestedRate = 0, actualRate = 4, multirates = rates, hasCookie = true))
        assertFalse(isDouyuAnonymousDowngrade(requestedRate = 0, actualRate = 0, multirates = rates, hasCookie = false))

        // 端到端匿名取流：无 Cookie 时请求不带 Cookie、返回蓝光4M 且 URL 末尾追加 &expire=0
        val requests = mutableListOf<Request>()
        val anonPlatform = DouyuPlatform(
            client = mockClient { req ->
                requests += req
                when {
                    req.url.encodedPath.endsWith("/getEncryption") -> textResponse(
                        req,
                        200,
                        douyuEncryptionJson(encTime = 3),
                        headers = mapOf("Date" to "Fri, 25 Dec 2026 12:00:00 GMT"),
                    )
                    req.url.encodedPath.endsWith("/getH5PlayV1/100") -> textResponse(
                        req,
                        200,
                        douyuPlayJson(
                            rtmpUrl = "https://ws1a.douyucdn.cn/live",
                            rtmpLive = "100_4000.flv?wsAuth=sig&expire=300&fcdn=ws",
                            rate = 4,
                            rtmpCdn = "ws-h5",
                            multirates = rates,
                        ),
                    )
                    else -> error("Unexpected URL: ${req.url}")
                }
            },
            cookieProvider = { null },
        )

        val stream = anonPlatform.resolveStream("100", quality = null)
        assertTrue(requests.all { it.header("Cookie") == null })
        assertEquals("蓝光4M", stream.qualityLabel)
        assertEquals(
            "https://ws1a.douyucdn.cn/live/100_4000.flv?wsAuth=sig&expire=300&fcdn=ws&expire=0",
            stream.url,
        )
    }

    // ───────────────────────── 3. 斗鱼 verifyCredential() 分支 ─────────────────────────

    @Test
    fun douyuVerifyCredentialCoversNotSetValidNotLoggedInFailedAndCancellation() = runTest {
        val notSet = DouyuPlatform(mockClient { error("should not call network") }, cookieProvider = { null })
        assertEquals(CredentialCheck.NotSet, notSet.verifyCredential())

        val validCookie = "acf_auth=ok_auth; acf_nickname=%E6%96%97%E9%B1%BC%E7%94%A8%E6%88%B7; dy_did=1234567890abcdef"
        var capturedVerifyCookie: String? = null
        val valid = DouyuPlatform(
            client = mockClient { req ->
                capturedVerifyCookie = req.header("Cookie")
                textResponse(req, 200, """{"error":0,"data":{"total":3,"list":[]}}""")
            },
            cookieProvider = { validCookie },
        )
        val validCheck = valid.verifyCredential()
        assertEquals(validCookie, capturedVerifyCookie)
        // 缺少 error 与 code 字段的异构 JSON 必须归类为 Failed，不得误判为 NotLoggedIn
        assertTrue(
            com.liverec.desktop.platform.douyu.parseDouyuVerifyResponse("""{"unexpected":"gateway"}""", validCookie) is CredentialCheck.Failed,
        )
        assertTrue(validCheck is CredentialCheck.Valid)
        assertEquals("斗鱼用户", (validCheck as CredentialCheck.Valid).who)
        assertNull(validCheck.note)

        // 有效登录但缺少 dy_did 时附带清晰 note 提醒
        val missingDid = DouyuPlatform(
            client = mockClient { req -> textResponse(req, 200, """{"error":0,"data":{"nickname":"大鱼"}}""") },
            cookieProvider = { "acf_auth=ok_auth" },
        )
        val missingDidCheck = missingDid.verifyCredential() as CredentialCheck.Valid
        assertEquals("大鱼", missingDidCheck.who)
        assertNotNull(missingDidCheck.note)
        assertTrue(missingDidCheck.note!!.contains("dy_did"))

        // 失效 Cookie 返回 NotLoggedIn
        val expired = DouyuPlatform(
            client = mockClient { req ->
                textResponse(req, 200, """{"code":-1,"error":-1,"msg":"用户未登陆或token已过期"}""")
            },
            cookieProvider = { "acf_auth=expired" },
        )
        assertEquals(CredentialCheck.NotLoggedIn, expired.verifyCredential())

        // 网络异常返回 Failed
        val netErr = DouyuPlatform(
            client = mockClient { throw IOException("timeout") },
            cookieProvider = { "acf_auth=abc" },
        )
        assertTrue(netErr.verifyCredential() is CredentialCheck.Failed)

        // 必须放行 CancellationException
        val cancelled = DouyuPlatform(
            client = mockClient { throw CancellationException("cancelled") },
            cookieProvider = { "acf_auth=abc" },
        )
        var caughtCancel = false
        try {
            cancelled.verifyCredential()
        } catch (_: CancellationException) {
            caughtCancel = true
        }
        assertTrue(caughtCancel)
    }

    // ───────────────────────── 4. 快手：Cookie 透传 + CDN 零 Cookie + verifyCredential() ─────────────────────────

    @Test
    fun kuaishouPassesCookieToPageFetchStripsFromCdnAndVerifiesCredential() = runTest {
        val ksCookie = "kuaishou.live.web_st=SECRET_KS_ST; kuaishou.live.web_ph=SECRET_PH; userId=998877; did=web_123"
        val liveStream = JSONObject(
            """
            {
              "id": "ks_stream_1",
              "playUrls": {
                "h264": {
                  "adaptationSet": {
                    "representation": [
                      {"level": 130, "url": "https://cdn.ks.test/live_130.flv", "bitrate": 8000, "hidden": false, "name": "蓝光 质臻"}
                    ]
                  }
                }
              }
            }
            """.trimIndent(),
        )
        val play = JSONObject()
            .put("isLiving", true)
            .put("author", JSONObject().put("id", "ks_auth_room").put("name", "快手主播A"))
            .put("liveStream", liveStream)
        val html = "<html><script>window.__INITIAL_STATE__=${
            JSONObject().put("liveroom", JSONObject().put("playList", JSONArray().put(play)))
        };</script></html>"

        var pageCookie: String? = null
        val ks = KuaishouPlatform(
            client = mockClient { req ->
                when {
                    req.url.encodedPath.startsWith("/u/") -> {
                        pageCookie = req.header("Cookie")
                        textResponse(req, 200, html, contentType = "text/html; charset=utf-8")
                    }
                    else -> error("Unexpected URL: ${req.url}")
                }
            },
            cookieProvider = { ksCookie },
        )

        val stream = ks.resolveStream("ks_auth_room", null)
        assertEquals(ksCookie, pageCookie)
        assertEquals("https://cdn.ks.test/live_130.flv", stream.url)
        assertTrue(stream.headers.keys.none { it.equals("Cookie", ignoreCase = true) })
        assertTrue(stream.headers.values.none { it.contains("SECRET_KS_ST") })

        // verifyCredential: NotSet
        val ksNotSet = KuaishouPlatform(mockClient { error("should not call") }, cookieProvider = { null })
        assertEquals(CredentialCheck.NotSet, ksNotSet.verifyCredential())

        // verifyCredential: Valid
        var ksVerifyCookie: String? = null
        val ksValid = KuaishouPlatform(
            client = mockClient { req ->
                ksVerifyCookie = req.header("Cookie")
                assertEquals("POST", req.method)
                textResponse(
                    req,
                    200,
                    """{"data":{"ownerInfo":{"id":"998877","name":"快手测试号"},"kshellBalance":{"result":1}}}""",
                )
            },
            cookieProvider = { ksCookie },
        )
        val ksValidRes = ksValid.verifyCredential()
        assertEquals(ksCookie, ksVerifyCookie)
        assertEquals(CredentialCheck.Valid(who = "快手测试号"), ksValidRes)

        // verifyCredential: NotLoggedIn（实盘 6001 响应形态）
        val ksExpired = KuaishouPlatform(
            client = mockClient { req ->
                textResponse(
                    req,
                    200,
                    """{"data":{"ownerInfo":{"constellation":"","cityName":"","privacy":false},"kshellBalance":{"result":6001,"error_msg":"当前登录失效，请重新登录。"}}}""",
                )
            },
            cookieProvider = { ksCookie },
        )
        assertEquals(CredentialCheck.NotLoggedIn, ksExpired.verifyCredential())

        // verifyCredential: CancellationException 放行
        val ksCancelled = KuaishouPlatform(
            client = mockClient { throw CancellationException("cancel") },
            cookieProvider = { ksCookie },
        )
        var ksCaughtCancel = false
        try {
            ksCancelled.verifyCredential()
        } catch (_: CancellationException) {
            ksCaughtCancel = true
        }
        assertTrue(ksCaughtCancel)
    }

    // ───────────────────────── 5. 小红书：Cookie 透传 + CDN 零 Cookie + verifyCredential() ─────────────────────────

    @Test
    fun xiaohongshuPassesCookieToPageFetchStripsFromCdnAndVerifiesCredential() = runTest {
        val xhsCookie = "web_session=SECRET_XHS_SESSION_01; a1=abc123; gid=def456"
        val roomInfo = JSONObject()
            .put("roomId", "570521202845697753")
            .put("roomTitle", "小红书测试房")
            .put("status", 2)
            .put("pullConfig", """{"h264":[{"master_url":"https://cdn.xhs.test/origin.flv","quality_type_name":"原画"}]}""")
        val html = "<html><script>window.__INITIAL_STATE__=${
            JSONObject().put(
                "liveStream",
                JSONObject()
                    .put("pageStatus", "success")
                    .put(
                        "roomData",
                        JSONObject()
                            .put("hostInfo", JSONObject().put("nickName", "小红书主播A"))
                            .put("roomInfo", roomInfo),
                    ),
            )
        };</script></html>"

        var pageCookie: String? = null
        val xhs = XiaohongshuPlatform(
            client = mockClient { req ->
                pageCookie = req.header("Cookie")
                textResponse(req, 200, html, contentType = "text/html; charset=utf-8")
            },
            cookieProvider = { xhsCookie },
        )

        val stream = xhs.resolveStream("570521202845697753", null)
        assertEquals(xhsCookie, pageCookie)
        assertEquals("https://cdn.xhs.test/origin.flv", stream.url)
        assertTrue(stream.headers.keys.none { it.equals("Cookie", ignoreCase = true) })
        assertTrue(stream.headers.values.none { it.contains("SECRET_XHS_SESSION_01") })

        // verifyCredential: NotSet
        val xhsNotSet = XiaohongshuPlatform(mockClient { error("should not call") }, cookieProvider = { null })
        assertEquals(CredentialCheck.NotSet, xhsNotSet.verifyCredential())

        // verifyCredential: 缺 web_session 直接判定 NotLoggedIn
        val xhsNoSession = XiaohongshuPlatform(
            mockClient { error("should not call network when web_session missing") },
            cookieProvider = { "a1=only_anon; gid=123" },
        )
        assertEquals(CredentialCheck.NotLoggedIn, xhsNoSession.verifyCredential())

        // verifyCredential: API 200 返回真实昵称 -> Valid
        val xhsValidApi = XiaohongshuPlatform(
            client = mockClient { req ->
                assertEquals(xhsCookie, req.header("Cookie"))
                textResponse(req, 200, """{"code":0,"success":true,"data":{"guest":false,"nickname":"小红书用户"}}""")
            },
            cookieProvider = { xhsCookie },
        )
        assertEquals(CredentialCheck.Valid(who = "小红书用户"), xhsValidApi.verifyCredential())

        // verifyCredential: API 返回 guest=true -> NotLoggedIn
        val xhsGuest = XiaohongshuPlatform(
            client = mockClient { req ->
                textResponse(req, 200, """{"code":0,"success":true,"data":{"guest":true}}""")
            },
            cookieProvider = { xhsCookie },
        )
        assertEquals(CredentialCheck.NotLoggedIn, xhsGuest.verifyCredential())

        // verifyCredential: edith 406 缺前端签名时凭 web_session 回报 Valid 并带说明 note
        val xhs406 = XiaohongshuPlatform(
            client = mockClient { req -> textResponse(req, 406, """{"code":-1,"success":false}""") },
            cookieProvider = { xhsCookie },
        )
        val xhs406Res = xhs406.verifyCredential()
        assertTrue(xhs406Res is CredentialCheck.Valid)
        assertTrue((xhs406Res as CredentialCheck.Valid).note!!.contains("web_session"))

        // verifyCredential: CancellationException 放行
        val xhsCancelled = XiaohongshuPlatform(
            client = mockClient { throw CancellationException("cancel") },
            cookieProvider = { xhsCookie },
        )
        var xhsCaughtCancel = false
        try {
            xhsCancelled.verifyCredential()
        } catch (_: CancellationException) {
            xhsCaughtCancel = true
        }
        assertTrue(xhsCaughtCancel)
    }

    // ───────────────────────── 6. 抖音：房间带 Cookie + CDN 零 Cookie + verifyCredential() ─────────────────────────

    @Test
    fun douyinPassesCookieToRoomApiStripsFromCdnAndVerifiesCredential() = runTest {
        val dyCookie = "sessionid=SECRET_DY_SESSION; ttwid=1%7Cmock_douyin_ttwid_123456"
        assertTrue(hasDouyinLoginSessionCookie(dyCookie))
        assertTrue(hasDouyinLoginSessionCookie("sid_tt=abc123"))
        assertTrue(hasDouyinLoginSessionCookie("sessionid_ss=xyz789"))
        assertFalse(hasDouyinLoginSessionCookie("ttwid=1%7Conly_anonymous_ttwid_123"))

        val reflowJson = JSONObject().put(
            "data",
            JSONObject().put(
                "room",
                JSONObject()
                    .put("id_str", "7450123456789011111")
                    .put("status", 2)
                    .put("title", "抖音测试房")
                    .put("owner", JSONObject().put("nickname", "抖音主播"))
                    .put(
                        "stream_url",
                        JSONObject().put(
                            "flv_pull_url",
                            JSONObject().put("ORIGIN", "https://pull.douyincdn.com/stage/stream-1.flv?expire=1900000000"),
                        ),
                    ),
            ),
        ).toString()

        var roomApiCookie: String? = null
        val douyinRoom = newDouyinPlatform(
            client = mockClient { req ->
                roomApiCookie = req.header("Cookie")
                textResponse(req, 200, reflowJson)
            },
            cookieProvider = { dyCookie },
        )
        val stream = douyinRoom.resolveStream("room:7450123456789011111", null)
        assertEquals(dyCookie, roomApiCookie)
        assertEquals(DOUYIN_UA, stream.headers["User-Agent"])
        assertEquals(DOUYIN_REFERER, stream.headers["Referer"])
        assertTrue(stream.headers.keys.none { it.equals("Cookie", ignoreCase = true) })
        assertTrue(stream.headers.values.none { it.contains("SECRET_DY_SESSION") })

        // verifyCredential: NotSet
        val dyNotSet = newDouyinPlatform(mockClient { error("should not call") }, cookieProvider = { null })
        assertEquals(CredentialCheck.NotSet, dyNotSet.verifyCredential())

        // verifyCredential: 仅含匿名 ttwid 无登录会话 -> NotLoggedIn（不误判有效）
        val dyAnonOnly = newDouyinPlatform(
            mockClient { error("should not hit network when only anonymous ttwid present") },
            cookieProvider = { "ttwid=1%7Conly_anonymous_ttwid_123456" },
        )
        assertEquals(CredentialCheck.NotLoggedIn, dyAnonOnly.verifyCredential())

        // verifyCredential: 含 sessionid 且接口返回 status_code=0 -> Valid(who)
        var dyVerifyCookie: String? = null
        val dyValid = newDouyinPlatform(
            client = mockClient { req ->
                dyVerifyCookie = req.header("Cookie")
                assertTrue(req.url.encodedPath.contains("/webcast/user/me"))
                textResponse(req, 200, """{"status_code":0,"data":{"id_str":"10001","nickname":"抖音登录用户"}}""")
            },
            cookieProvider = { dyCookie },
        )
        assertEquals(CredentialCheck.Valid(who = "抖音登录用户"), dyValid.verifyCredential())
        assertEquals(dyCookie, dyVerifyCookie)

        // verifyCredential: 接口返回 status_code=20003 -> NotLoggedIn
        val dyExpired = newDouyinPlatform(
            client = mockClient { req ->
                textResponse(
                    req,
                    200,
                    """{"data":{"message":"User doesn't login","prompts":"请登录后进入直播间"},"status_code":20003}""",
                )
            },
            cookieProvider = { dyCookie },
        )
        assertEquals(CredentialCheck.NotLoggedIn, dyExpired.verifyCredential())

        // verifyCredential: CancellationException 放行
        val dyCancelled = newDouyinPlatform(
            client = mockClient { throw CancellationException("cancel") },
            cookieProvider = { dyCookie },
        )
        var dyCaughtCancel = false
        try {
            dyCancelled.verifyCredential()
        } catch (_: CancellationException) {
            dyCaughtCancel = true
        }
        assertTrue(dyCaughtCancel)
    }
}
