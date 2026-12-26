package com.liverec.desktop.platform

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import com.liverec.desktop.core.LogSecrets
import com.liverec.desktop.data.normalizeCookie
import com.liverec.desktop.data.sanitizeHttpCookieHeader
import com.liverec.desktop.platform.bilibili.BilibiliQrLogin
import com.liverec.desktop.platform.bilibili.asQrLoginClient
import com.liverec.desktop.platform.douyu.DouyuQrLogin
import com.liverec.desktop.platform.huya.HuyaQrLogin
import com.liverec.desktop.platform.kuaishou.KuaishouQrLogin
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.components.PlatformAccountsSection
import com.liverec.desktop.ui.components.QualityProbe
import com.liverec.desktop.ui.components.qualityLabelTierRank
import com.liverec.desktop.ui.components.qualityProbeText
import com.liverec.desktop.ui.components.shouldSuggestLoginForDowngrade
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.SwingUtilities

class MultiPlatformQrLoginTest {

    // 1x1 合法 PNG 字节，用于测试虎牙/快手图片型二维码
    private val samplePngBytes: ByteArray = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
        0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
        0x08, 0x02, 0x00, 0x00, 0x00, 0x90.toByte(), 0x77, 0x53, 0xDE.toByte(),
        0x00, 0x00, 0x00, 0x0C, 0x49, 0x44, 0x41, 0x54,
        0x08, 0xD7.toByte(), 0x63, 0xF8.toByte(), 0xCF.toByte(), 0xC0.toByte(), 0x00, 0x00, 0x03, 0x01, 0x01, 0x00,
        0x18, 0xDD.toByte(), 0x8D.toByte(), 0xB0.toByte(),
        0x00, 0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44,
        0xAE.toByte(), 0x42, 0x60, 0x82.toByte(),
    )

    private inline fun <T> withMockServer(
        configure: (HttpServer, String) -> Unit,
        block: (baseUrl: String, client: OkHttpClient) -> T,
    ): T {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val executor = Executors.newCachedThreadPool()
        server.executor = executor
        val baseUrl = "http://127.0.0.1:${server.address.port}"
        configure(server, baseUrl)
        server.start()
        val client = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .build()
        return try {
            block(baseUrl, client)
        } finally {
            server.stop(0)
            executor.shutdownNow()
            client.dispatcher.executorService.shutdownNow()
            client.connectionPool.evictAll()
        }
    }

    private fun HttpExchange.respondText(
        status: Int,
        body: String,
        contentType: String = "application/json; charset=utf-8",
        headers: List<Pair<String, String>> = emptyList(),
    ) {
        responseHeaders.add("Content-Type", contentType)
        for ((k, v) in headers) {
            responseHeaders.add(k, v)
        }
        val bytes = body.toByteArray(Charsets.UTF_8)
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    private fun HttpExchange.respondBytes(
        status: Int,
        bytes: ByteArray,
        contentType: String,
        headers: List<Pair<String, String>> = emptyList(),
    ) {
        responseHeaders.add("Content-Type", contentType)
        for ((k, v) in headers) {
            responseHeaders.add(k, v)
        }
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    private fun parseFormBody(body: String): Map<String, String> =
        body.split('&')
            .filter { it.contains('=') }
            .associate { pair ->
                val idx = pair.indexOf('=')
                URLDecoder.decode(pair.substring(0, idx), "UTF-8") to
                    URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
            }

    // ───────────────────────── 1. 斗鱼扫码全链路（含 dy_did 预取与合入） ─────────────────────────

    @Test
    fun douyuQrLoginPrefetchesDidAndMergesCookiesAcrossRedirects() = runBlocking {
        val expectedDid = "96175bca16587a9a409c0a2700021701"
        val pollStep = AtomicInteger(0)
        var capturedGenForm: Map<String, String> = emptyMap()
        var capturedGenReferer: String? = null
        var capturedGenCookie: String? = null

        withMockServer(
            configure = { server, baseUrl ->
                server.createContext("/lapi/did/api/get") { ex ->
                    ex.respondText(
                        200,
                        """cb({"error":0,"msg":"ok","data":{"did":"$expectedDid"}})""",
                        contentType = "application/javascript; charset=utf-8",
                    )
                }
                server.createContext("/scan/generateCode") { ex ->
                    capturedGenReferer = ex.requestHeaders.getFirst("Referer")
                    capturedGenCookie = ex.requestHeaders.getFirst("Cookie")
                    capturedGenForm = parseFormBody(ex.requestBody.bufferedReader().readText())
                    ex.respondText(
                        200,
                        """{"error":0,"data":{"expire":300,"url":"https://m.douyu.com/topic/scan-login?scan_code=dy_code_99","code":"dy_code_99"}}""",
                    )
                }
                server.createContext("/japi/scan/auth") { ex ->
                    val step = pollStep.getAndIncrement()
                    when (step) {
                        0 -> ex.respondText(200, """{"error":-2,"msg":"waiting"}""")
                        1 -> ex.respondText(200, """{"error":1,"msg":"scanned"}""")
                        2 -> ex.respondText(200, """{"error":-1,"msg":"expired"}""")
                        else -> ex.respondText(
                            200,
                            """{"error":0,"data":{"url":"$baseUrl/confirm/hop1"}}""",
                            headers = listOf("Set-Cookie" to "acf_biz=1; Path=/"),
                        )
                    }
                }
                server.createContext("/confirm/hop1") { ex ->
                    ex.responseHeaders.add("Location", "$baseUrl/confirm/hop2")
                    ex.responseHeaders.add("Set-Cookie", "acf_auth=auth_val_12345678; Path=/")
                    ex.responseHeaders.add("Set-Cookie", "acf_uid=888888; Path=/")
                    ex.sendResponseHeaders(302, -1)
                    ex.close()
                }
                server.createContext("/confirm/hop2") { ex ->
                    ex.respondText(
                        200,
                        "ok",
                        contentType = "text/plain",
                        headers = listOf(
                            "Set-Cookie" to "acf_ltkid=99001122; Path=/",
                            "Set-Cookie" to "acf_stk=stk_secret_987654; Path=/",
                            "Set-Cookie" to "acf_username=dy_user_1; Path=/",
                            "Set-Cookie" to "acf_nickname=DouyuTester; Path=/",
                        ),
                    )
                }
            },
        ) { baseUrl, client ->
            val login = DouyuQrLogin(
                client = client,
                didUrl = "$baseUrl/lapi/did/api/get?client_id=1&callback=cb",
                generateUrl = "$baseUrl/scan/generateCode",
                pollUrl = "$baseUrl/japi/scan/auth",
            )
            assertEquals(PlatformId.DOUYU, login.platform)

            val ticket = login.generate()
            assertEquals("dy_code_99", ticket.sessionKey)
            assertEquals(expectedDid, ticket.context["dy_did"])
            assertTrue(ticket.payload is QrPayload.Text)
            assertEquals(
                "https://m.douyu.com/topic/scan-login?scan_code=dy_code_99",
                (ticket.payload as QrPayload.Text).content,
            )
            assertEquals("1", capturedGenForm["client_id"])
            assertEquals("https://passport.douyu.com/", capturedGenReferer)
            assertTrue(capturedGenCookie.orEmpty().contains("dy_did=$expectedDid"))

            assertEquals(QrPollState.Waiting, login.poll(ticket).state)
            assertEquals(QrPollState.Scanned, login.poll(ticket).state)
            assertEquals(QrPollState.Expired, login.poll(ticket).state)

            val confirmed = login.poll(ticket)
            assertEquals(QrPollState.Confirmed, confirmed.state)
            val cookie = confirmed.cookie
            assertNotNull("Douyu confirmed cookie must not be null", cookie)
            val pairs = parseCookieHeaderPairs(cookie)
            assertEquals("auth_val_12345678", pairs["acf_auth"])
            assertEquals("888888", pairs["acf_uid"])
            assertEquals("99001122", pairs["acf_ltkid"])
            assertEquals("stk_secret_987654", pairs["acf_stk"])
            assertEquals("dy_user_1", pairs["acf_username"])
            assertEquals("DouyuTester", pairs["acf_nickname"])
            assertEquals("1", pairs["acf_biz"])
            assertEquals(expectedDid, pairs["dy_did"])
        }
    }

    // ───────────────────────── 2. 快手长轮询状态机、超时容错与协程即时取消 ─────────────────────────

    @Test
    fun kuaishouQrLoginFullStateMachineTimeoutToleranceAndImageFallback() = runBlocking {
        val scanCalls = AtomicInteger(0)
        val acceptCalls = AtomicInteger(0)
        var capturedCallbackForm: Map<String, String> = emptyMap()
        var capturedStsQuery: String? = null

        withMockServer(
            configure = { server, _ ->
                server.createContext("/rest/c/infra/ks/qr/start") { ex ->
                    ex.respondText(
                        200,
                        """{"result":1,"qrUrl":"http://qr.kuaishou.com/l/abc123","qrLoginToken":"ks_tok_1","qrLoginSignature":"ks_sig_1"}""",
                        headers = listOf("Set-Cookie" to "did=web_did_1234567890; Path=/"),
                    )
                }
                server.createContext("/rest/c/infra/ks/qr/start_img_only") { ex ->
                    val b64 = Base64.getEncoder().encodeToString(samplePngBytes)
                    ex.respondText(
                        200,
                        """{"result":1,"qrUrl":"","imageData":"$b64","qrLoginToken":"ks_tok_img","qrLoginSignature":"ks_sig_img"}""",
                    )
                }
                server.createContext("/rest/c/infra/ks/qr/scanResult") { ex ->
                    val call = scanCalls.getAndIncrement()
                    if (call == 0) {
                        // 首次触发读超时，验证温和返回 Waiting 而不抛异常
                        try {
                            Thread.sleep(700)
                        } catch (_: InterruptedException) {
                            return@createContext
                        }
                        runCatching { ex.respondText(200, """{"result":707}""") }
                    } else {
                        ex.respondText(200, """{"result":1}""")
                    }
                }
                server.createContext("/rest/c/infra/ks/qr/acceptResult") { ex ->
                    val call = acceptCalls.getAndIncrement()
                    if (call == 0) {
                        // 等待手机确认超时，保持 Scanned
                        try {
                            Thread.sleep(700)
                        } catch (_: InterruptedException) {
                            return@createContext
                        }
                        runCatching { ex.respondText(200, """{"result":707}""") }
                    } else {
                        ex.respondText(200, """{"result":1,"qrToken":"ks_qr_token_xyz"}""")
                    }
                }
                server.createContext("/pass/kuaishou/login/qr/callback") { ex ->
                    capturedCallbackForm = parseFormBody(ex.requestBody.bufferedReader().readText())
                    ex.respondText(
                        200,
                        """{"result":1,"kuaishou.live.web.at":"ks_at_99887766","passToken":"ks_pass_token_123456","userId":"42424242"}""",
                    )
                }
                server.createContext("/rest/infra/sts") { ex ->
                    capturedStsQuery = ex.requestURI.rawQuery
                    ex.respondText(
                        200,
                        """{"result":1}""",
                        headers = listOf(
                            "Set-Cookie" to "kuaishou.live.web_st=ks_web_st_abcdef123456; Path=/",
                            "Set-Cookie" to "kuaishou.live.web_ph=ks_web_ph_fedcba654321; Path=/",
                        ),
                    )
                }
            },
        ) { baseUrl, client ->
            val login = KuaishouQrLogin(
                client = client,
                startUrl = "$baseUrl/rest/c/infra/ks/qr/start",
                scanResultUrl = "$baseUrl/rest/c/infra/ks/qr/scanResult",
                acceptResultUrl = "$baseUrl/rest/c/infra/ks/qr/acceptResult",
                callbackUrl = "$baseUrl/pass/kuaishou/login/qr/callback",
                stsUrl = "$baseUrl/rest/infra/sts",
                longPollReadTimeoutMillis = 250L,
            )
            assertEquals(PlatformId.KUAISHOU, login.platform)
            assertEquals(500L, login.pollIntervalMillis)

            val ticket = login.generate()
            assertEquals("ks_tok_1", ticket.sessionKey)
            assertEquals("http://qr.kuaishou.com/l/abc123", (ticket.payload as QrPayload.Text).content)
            assertEquals("scan", ticket.context["stage"])
            assertEquals("web_did_1234567890", ticket.context["did"])

            // 1. scanResult 超时 -> 温和 Waiting
            assertEquals(QrPollState.Waiting, login.poll(ticket).state)
            // 2. scanResult 成功 -> Scanned 并切至 accept 阶段
            assertEquals(QrPollState.Scanned, login.poll(ticket).state)
            // 3. acceptResult 超时 -> 保持 Scanned
            assertEquals(QrPollState.Scanned, login.poll(ticket).state)
            // 4. acceptResult 成功 -> callback -> sts -> Confirmed + 完整 Cookie
            val confirmed = login.poll(ticket)
            assertEquals(QrPollState.Confirmed, confirmed.state)
            assertEquals("ks_qr_token_xyz", capturedCallbackForm["qrToken"])
            assertEquals("kuaishou.live.web", capturedCallbackForm["sid"])
            assertTrue(capturedStsQuery.orEmpty().contains("authToken=ks_at_99887766"))
            assertTrue(capturedStsQuery.orEmpty().contains("sid=kuaishou.live.web"))

            val pairs = parseCookieHeaderPairs(confirmed.cookie)
            assertEquals("ks_web_st_abcdef123456", pairs["kuaishou.live.web_st"])
            assertEquals("ks_web_ph_fedcba654321", pairs["kuaishou.live.web_ph"])
            assertEquals("42424242", pairs["userId"])
            assertEquals("ks_pass_token_123456", pairs["passToken"])
            assertEquals("web_did_1234567890", pairs["did"])

            // 验证 qrUrl 为空时回退解码 imageData Base64
            val imgFallbackLogin = KuaishouQrLogin(
                client = client,
                startUrl = "$baseUrl/rest/c/infra/ks/qr/start_img_only",
                scanResultUrl = "$baseUrl/rest/c/infra/ks/qr/scanResult",
                acceptResultUrl = "$baseUrl/rest/c/infra/ks/qr/acceptResult",
                callbackUrl = "$baseUrl/pass/kuaishou/login/qr/callback",
                stsUrl = "$baseUrl/rest/infra/sts",
                longPollReadTimeoutMillis = 250L,
            )
            val imgTicket = imgFallbackLogin.generate()
            assertTrue(imgTicket.payload is QrPayload.ImageBytes)
            assertArrayEquals(samplePngBytes, (imgTicket.payload as QrPayload.ImageBytes).bytes)
        }
    }

    @Test
    fun kuaishouLongPollCancelsImmediatelyWhenCoroutineIsCancelled() = runBlocking {
        val requestArrived = CountDownLatch(1)
        val releaseServer = CountDownLatch(1)

        withMockServer(
            configure = { server, _ ->
                server.createContext("/rest/c/infra/ks/qr/start") { ex ->
                    ex.respondText(
                        200,
                        """{"result":1,"qrUrl":"http://qr.kuaishou.com/l/cancel","qrLoginToken":"ks_cancel_tok","qrLoginSignature":"ks_cancel_sig"}""",
                    )
                }
                server.createContext("/rest/c/infra/ks/qr/scanResult") { ex ->
                    requestArrived.countDown()
                    releaseServer.await(15, TimeUnit.SECONDS)
                    runCatching { ex.respondText(200, """{"result":707}""") }
                }
            },
        ) { baseUrl, client ->
            val login = KuaishouQrLogin(
                client = client,
                startUrl = "$baseUrl/rest/c/infra/ks/qr/start",
                scanResultUrl = "$baseUrl/rest/c/infra/ks/qr/scanResult",
                acceptResultUrl = "$baseUrl/rest/c/infra/ks/qr/acceptResult",
                callbackUrl = "$baseUrl/pass/kuaishou/login/qr/callback",
                stsUrl = "$baseUrl/rest/infra/sts",
                longPollReadTimeoutMillis = 75_000L,
            )
            val ticket = login.generate()

            var caughtCancellation = false
            val job = launch(Dispatchers.Default) {
                try {
                    login.poll(ticket)
                } catch (e: CancellationException) {
                    caughtCancellation = true
                    throw e
                }
            }

            assertTrue("Long-poll request did not reach mock server in time", requestArrived.await(5, TimeUnit.SECONDS))
            val startedCancelAt = System.nanoTime()
            job.cancel()
            job.join()
            val cancelElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedCancelAt)
            releaseServer.countDown()

            assertTrue("Expected CancellationException to propagate", caughtCancellation)
            assertTrue(
                "Long-poll should cancel immediately via call.cancel(), took ${cancelElapsedMs}ms",
                cancelElapsedMs < 1_500L,
            )
        }
    }

    @Test
    fun kuaishouQrLoginMapsExpiredAndCancelledCodes() = runBlocking {
        val codeStep = AtomicInteger(0)
        withMockServer(
            configure = { server, _ ->
                server.createContext("/start") { ex ->
                    ex.respondText(
                        200,
                        """{"result":1,"qrUrl":"http://qr.kuaishou.com/l/err","qrLoginToken":"ks_err_tok","qrLoginSignature":"ks_err_sig"}""",
                    )
                }
                server.createContext("/scan") { ex ->
                    when (codeStep.getAndIncrement()) {
                        0 -> ex.respondText(200, """{"result":707,"error_msg":"已过期"}""")
                        1 -> ex.respondText(200, """{"result":100400002,"error_msg":"二维码失效"}""")
                        else -> ex.respondText(200, """{"result":100400004,"error_msg":"用户取消"}""")
                    }
                }
            },
        ) { baseUrl, client ->
            val login = KuaishouQrLogin(
                client = client,
                startUrl = "$baseUrl/start",
                scanResultUrl = "$baseUrl/scan",
                acceptResultUrl = "$baseUrl/accept",
                callbackUrl = "$baseUrl/callback",
                stsUrl = "$baseUrl/sts",
                longPollReadTimeoutMillis = 5_000L,
            )
            val t1 = login.generate()
            assertEquals(QrPollState.Expired, login.poll(t1).state)
            val t2 = login.generate()
            assertEquals(QrPollState.Expired, login.poll(t2).state)
            val t3 = login.generate()
            val cancelled = login.poll(t3).state
            assertTrue(cancelled is QrPollState.Failed)
            assertEquals(100400004, (cancelled as QrPollState.Failed).code)
        }
    }

    // ───────────────────────── 3. 虎牙 PNG ImageBytes 与 stage 0/1/2/过期 ─────────────────────────

    @Test
    fun huyaQrLoginFetchesPngAndHandlesStagesWithSessionCookie() = runBlocking {
        val pollStep = AtomicInteger(0)
        var capturedQrIdRequest: JSONObject? = null
        var capturedImgQuery: String? = null
        var capturedPollCookie: String? = null
        var capturedPollRequest: JSONObject? = null

        withMockServer(
            configure = { server, _ ->
                server.createContext("/qrLgn/getQrId") { ex ->
                    capturedQrIdRequest = JSONObject(ex.requestBody.bufferedReader().readText())
                    ex.respondText(
                        200,
                        """{"uri":70002,"returnCode":0,"data":{"qrId":"huya_qr_id_001"}}""",
                        headers = listOf("Set-Cookie" to "web_qrlogin_confirm_id=confirm-uuid-99; Path=/"),
                    )
                }
                server.createContext("/qrLgn/getQrImg") { ex ->
                    capturedImgQuery = ex.requestURI.rawQuery
                    ex.respondBytes(200, samplePngBytes, "image/png")
                }
                server.createContext("/qrLgn/tryQrLogin") { ex ->
                    capturedPollCookie = ex.requestHeaders.getFirst("Cookie")
                    capturedPollRequest = JSONObject(ex.requestBody.bufferedReader().readText())
                    when (pollStep.getAndIncrement()) {
                        0 -> ex.respondText(200, """{"uri":70004,"returnCode":0,"data":{"stage":0}}""")
                        1 -> ex.respondText(200, """{"uri":70004,"returnCode":0,"data":{"stage":1}}""")
                        2 -> ex.respondText(200, """{"uri":70004,"returnCode":0,"data":{"stage":3}}""")
                        3 -> ex.respondText(200, """{"uri":70004,"returnCode":10101,"description":"二维码已过期"}""")
                        else -> ex.respondText(
                            200,
                            """{"uri":70004,"returnCode":0,"data":{"stage":2,"uid":"123456789","udb_n":"huya_user_1"}}""",
                            headers = listOf(
                                "Set-Cookie" to "yyuid=123456789; Path=/",
                                "Set-Cookie" to "udb_uid=123456789; Path=/",
                                "Set-Cookie" to "udb_biztoken=huya_biz_token_abcdef; Path=/",
                                "Set-Cookie" to "udb_oar=huya_oar_123456; Path=/",
                                "Set-Cookie" to "udb_passdata=huya_passdata_xyz789; Path=/",
                            ),
                        )
                    }
                }
            },
        ) { baseUrl, client ->
            val login = HuyaQrLogin(
                client = client,
                getQrIdUrl = "$baseUrl/qrLgn/getQrId",
                getQrImgUrl = "$baseUrl/qrLgn/getQrImg",
                tryQrLoginUrl = "$baseUrl/qrLgn/tryQrLogin",
            )
            assertEquals(PlatformId.HUYA, login.platform)

            val ticket = login.generate()
            assertEquals("huya_qr_id_001", ticket.sessionKey)
            assertTrue(ticket.payload is QrPayload.ImageBytes)
            assertArrayEquals(samplePngBytes, (ticket.payload as QrPayload.ImageBytes).bytes)
            assertEquals("70001", capturedQrIdRequest?.optString("uri"))
            assertEquals("5002", capturedQrIdRequest?.optString("appId"))
            assertEquals("3", capturedQrIdRequest?.optString("byPass"))
            assertEquals("2052", capturedQrIdRequest?.optString("lcid"))
            assertTrue(capturedImgQuery.orEmpty().contains("k=huya_qr_id_001"))
            assertTrue(capturedImgQuery.orEmpty().contains("appId=5002"))

            assertEquals(QrPollState.Waiting, login.poll(ticket).state)
            assertTrue(capturedPollCookie.orEmpty().contains("web_qrlogin_confirm_id=confirm-uuid-99"))
            assertEquals("70003", capturedPollRequest?.optString("uri"))
            assertEquals("huya_qr_id_001", capturedPollRequest?.optJSONObject("data")?.optString("qrId"))
            assertEquals("1", capturedPollRequest?.optJSONObject("data")?.optString("remember"))

            assertEquals(QrPollState.Scanned, login.poll(ticket).state)
            assertEquals(QrPollState.Expired, login.poll(ticket).state)
            assertEquals(QrPollState.Expired, login.poll(ticket).state)

            val confirmed = login.poll(ticket)
            assertEquals(QrPollState.Confirmed, confirmed.state)
            val pairs = parseCookieHeaderPairs(confirmed.cookie)
            assertEquals("123456789", pairs["yyuid"])
            assertEquals("123456789", pairs["udb_uid"])
            assertEquals("huya_biz_token_abcdef", pairs["udb_biztoken"])
            assertEquals("huya_oar_123456", pairs["udb_oar"])
            assertEquals("huya_passdata_xyz789", pairs["udb_passdata"])
            assertEquals("huya_user_1", pairs["udb_n"])
            assertFalse(
                "Temporary web_qrlogin_confirm_id should not pollute saved Huya cookie",
                pairs.containsKey("web_qrlogin_confirm_id"),
            )
        }
    }

    @Test
    fun huyaQrLoginPrefersSetCookieOverChineseNicknameAndSanitizesCookiesForOkHttp() = runBlocking {
        withMockServer(
            configure = { server, _ ->
                server.createContext("/qrLgn/getQrId") { ex ->
                    ex.respondText(200, """{"uri":70002,"returnCode":0,"data":{"qrId":"huya_cn_001"}}""")
                }
                server.createContext("/qrLgn/getQrImg") { ex ->
                    ex.respondBytes(200, samplePngBytes, "image/png")
                }
                server.createContext("/qrLgn/tryQrLogin") { ex ->
                    ex.respondText(
                        200,
                        """{"uri":70004,"returnCode":0,"data":{"stage":2,"uid":"123","nickName":"虎牙中文昵称","udb_n":"虎牙中文账号"}}""",
                        headers = listOf(
                            "Set-Cookie" to "yyuid=123; Path=/",
                            "Set-Cookie" to "udb_biztoken=biz_tok_ok; Path=/",
                            "Set-Cookie" to "udb_n=server_ascii_user; Path=/",
                        ),
                    )
                }
            },
        ) { baseUrl, client ->
            val login = HuyaQrLogin(
                client = client,
                getQrIdUrl = "$baseUrl/qrLgn/getQrId",
                getQrImgUrl = "$baseUrl/qrLgn/getQrImg",
                tryQrLoginUrl = "$baseUrl/qrLgn/tryQrLogin",
            )
            val ticket = login.generate()
            val confirmed = login.poll(ticket)
            assertEquals(QrPollState.Confirmed, confirmed.state)
            val cookie = confirmed.cookie!!
            // 服务端 Set-Cookie 优先，不被 body 中的中文覆盖
            val pairs = parseCookieHeaderPairs(cookie)
            assertEquals("server_ascii_user", pairs["udb_n"])
            // 必须可直接作为 OkHttp Header 值（零非 ASCII / 零换行）
            okhttp3.Request.Builder().url("https://www.huya.com/").header("Cookie", cookie).build()
        }

        // 多行 + 中文手动粘贴 Cookie 必须清洗编码并可安全传入 OkHttp Header
        val dirtyPasted = "acf_auth=abc123;\r\n acf_nickname=斗鱼测试\n; dy_did=96175bca16587a9a409c0a2700021701"
        val cleaned = normalizeCookie(PlatformId.DOUYU, dirtyPasted)
        assertNotNull(cleaned)
        assertFalse(cleaned!!.contains('\r'))
        assertFalse(cleaned.contains('\n'))
        assertTrue(cleaned.all { it.code in 0x20..0x7E || it == '\t' })
        okhttp3.Request.Builder().url("https://www.douyu.com/").header("Cookie", cleaned).build()
        assertEquals("SESSDATA=raw_token_123", normalizeCookie(PlatformId.BILIBILI, " raw_token_123\r\n "))
        assertNotNull(sanitizeHttpCookieHeader("a=1"))
    }

    @Test
    fun kuaishouStsHttpErrorDoesNotLeakAuthTokenInExceptionOrLogs() = runBlocking {
        val secretAuthToken = "ks_secret_auth_token_99887766"
        withMockServer(
            configure = { server, _ ->
                server.createContext("/start") { ex ->
                    ex.respondText(
                        200,
                        """{"result":1,"qrUrl":"http://qr.kuaishou.com/l/sec","qrLoginToken":"ks_sec_tok","qrLoginSignature":"ks_sec_sig"}""",
                    )
                }
                server.createContext("/scan") { ex -> ex.respondText(200, """{"result":1}""") }
                server.createContext("/accept") { ex -> ex.respondText(200, """{"result":1,"qrToken":"qt_1"}""") }
                server.createContext("/callback") { ex ->
                    ex.respondText(
                        200,
                        """{"result":1,"kuaishou.live.web.at":"$secretAuthToken","passToken":"pt_1","userId":null}""",
                    )
                }
                server.createContext("/sts") { ex -> ex.respondText(502, "bad gateway") }
            },
        ) { baseUrl, client ->
            val login = KuaishouQrLogin(
                client = client,
                startUrl = "$baseUrl/start",
                scanResultUrl = "$baseUrl/scan",
                acceptResultUrl = "$baseUrl/accept",
                callbackUrl = "$baseUrl/callback",
                stsUrl = "$baseUrl/sts",
                longPollReadTimeoutMillis = 5_000L,
            )
            val ticket = login.generate()
            assertEquals(QrPollState.Scanned, login.poll(ticket).state)
            var thrown: Throwable? = null
            try {
                login.poll(ticket)
            } catch (e: Throwable) {
                thrown = e
            }
            assertNotNull(thrown)
            val msg = thrown!!.message.orEmpty()
            assertFalse("authToken must NEVER appear in exception message: $msg", secretAuthToken in msg)
            assertTrue("LogSecrets should find zero secret markers in exception message: $msg", LogSecrets.findMarkers(msg).isEmpty())
        }
    }

    // ───────────────────────── 4. B站 QrLoginClient 适配器与既有 API 兼容 ─────────────────────────

    @Test
    fun bilibiliQrLoginAdapterPreservesLegacyApiAndConformsToQrLoginClient() = runBlocking {
        val pollStep = AtomicInteger(0)
        withMockServer(
            configure = { server, _ ->
                server.createContext("/generate") { ex ->
                    ex.respondText(
                        200,
                        """{"code":0,"data":{"qrcode_key":"bili_key_42","url":"https://passport.bilibili.com/h5-app/passport/login/scan?qrcode_key=bili_key_42"}}""",
                    )
                }
                server.createContext("/poll") { ex ->
                    when (pollStep.getAndIncrement()) {
                        0 -> ex.respondText(200, """{"code":0,"data":{"code":86101,"message":"未扫码"}}""")
                        1 -> ex.respondText(200, """{"code":0,"data":{"code":86090,"message":"已扫码"}}""")
                        2 -> ex.respondText(200, """{"code":0,"data":{"code":86038,"message":"已过期"}}""")
                        else -> ex.respondText(
                            200,
                            """{"code":0,"data":{"code":0,"message":""}}""",
                            headers = listOf("Set-Cookie" to "SESSDATA=bili_sess_987654321; Path=/; HttpOnly"),
                        )
                    }
                }
            },
        ) { baseUrl, client ->
            val legacy = BilibiliQrLogin(
                client = client,
                generateUrl = "$baseUrl/generate",
                pollUrl = "$baseUrl/poll",
            )
            // 既有公开接口兼容
            val legacyTicket = legacy.generate()
            assertEquals("bili_key_42", legacyTicket.key)

            // 统一适配器
            val adapted: QrLoginClient = legacy.asQrLoginClient()
            assertEquals(PlatformId.BILIBILI, adapted.platform)
            assertEquals(2_000L, adapted.pollIntervalMillis)

            val ticket = adapted.generate()
            assertEquals("bili_key_42", ticket.sessionKey)
            assertTrue(ticket.payload is QrPayload.Text)
            assertEquals(QrPollState.Waiting, adapted.poll(ticket).state)
            assertEquals(QrPollState.Scanned, adapted.poll(ticket).state)
            assertEquals(QrPollState.Expired, adapted.poll(ticket).state)
            val confirmed = adapted.poll(ticket)
            assertEquals(QrPollState.Confirmed, confirmed.state)
            assertEquals("SESSDATA=bili_sess_987654321", confirmed.cookie)
        }
    }

    // ───────────────────────── 5. PlatformAuthRegistry 单一事实源 ─────────────────────────

    @Test
    fun platformAuthRegistryDefinesExactOrderAndCapabilities() {
        assertEquals(
            listOf(
                PlatformId.BILIBILI,
                PlatformId.DOUYU,
                PlatformId.KUAISHOU,
                PlatformId.HUYA,
                PlatformId.DOUYIN,
                PlatformId.XIAOHONGSHU,
            ),
            PlatformAuthRegistry.entries.map { it.platform },
        )
        assertEquals(
            setOf(PlatformId.BILIBILI, PlatformId.DOUYU, PlatformId.KUAISHOU, PlatformId.HUYA),
            PlatformAuthRegistry.qrSupportedPlatforms,
        )
        assertEquals(
            setOf(PlatformId.DOUYIN, PlatformId.XIAOHONGSHU),
            PlatformAuthRegistry.browserLoginSupportedPlatforms,
        )
        assertEquals(
            setOf(
                PlatformId.BILIBILI,
                PlatformId.DOUYU,
                PlatformId.KUAISHOU,
                PlatformId.HUYA,
                PlatformId.DOUYIN,
                PlatformId.XIAOHONGSHU,
            ),
            PlatformAuthRegistry.interactiveQrSupportedPlatforms,
        )
        assertEquals(
            setOf(PlatformId.BILIBILI, PlatformId.DOUYU, PlatformId.KUAISHOU, PlatformId.DOUYIN),
            PlatformAuthRegistry.qualityUnlockPlatforms,
        )
        assertFalse(PlatformAuthRegistry.specOf(PlatformId.DOUYIN)!!.supportsQrLogin)
        assertFalse(PlatformAuthRegistry.specOf(PlatformId.XIAOHONGSHU)!!.supportsQrLogin)
        assertTrue(PlatformAuthRegistry.specOf(PlatformId.DOUYIN)!!.supportsBrowserLogin)
        assertTrue(PlatformAuthRegistry.specOf(PlatformId.XIAOHONGSHU)!!.supportsBrowserLogin)
        assertTrue(PlatformAuthRegistry.specOf(PlatformId.DOUYIN)!!.supportsInteractiveQrLogin)
        assertTrue(PlatformAuthRegistry.specOf(PlatformId.XIAOHONGSHU)!!.supportsInteractiveQrLogin)
        PlatformAuthRegistry.entries.forEach { spec ->
            assertTrue(spec.supportsManualCookie)
            assertTrue(spec.webLoginUrl.startsWith("https://"))
        }
    }

    // ───────────────────────── 6. LogSecrets 全平台敏感字段脱敏 ─────────────────────────

    @Test
    fun logSecretsDetectsAllNewPlatformCookiesWithoutFalsePositives() {
        val sensitiveSamples = listOf(
            "acf_auth=abc123456789" to "acf_auth",
            "acf_ltkid=12345678" to "acf_ltkid",
            "acf_stk=stk_secret_val" to "acf_stk",
            "dy_did=96175bca16587a9a409c0a2700021701" to "dy_did",
            "passToken=ks_pass_12345678" to "passToken",
            "kuaishou.live.web_st=ks_web_st_12345678" to "web_st",
            "kuaishou.live.web_ph=ks_web_ph_12345678" to "web_ph",
            "udb_passdata=huya_passdata_123456" to "udb_passdata",
            "udb_biztoken=huya_biztoken_123456" to "udb_biztoken",
            "udb_oar=huya_oar_123456" to "udb_oar",
            "web_session=xhs_session_12345678" to "web_session",
            "sessionid=dy_session_12345678" to "sessionid",
            "sessionid_ss=dy_session_ss_12345678" to "sessionid_ss",
            "sid_tt=dy_sid_tt_12345678" to "sid_tt",
        )
        for ((sample, expectedMarker) in sensitiveSamples) {
            val markers = LogSecrets.findMarkers("debug log: $sample")
            assertTrue(
                "Expected marker '$expectedMarker' for '$sample', got $markers",
                expectedMarker in markers,
            )
        }

        // 不误报说明性中文日志
        assertTrue(LogSecrets.findMarkers("acf_auth 未设置，使用匿名拉流").isEmpty())
        assertTrue(LogSecrets.findMarkers("web_session 已过期，请重新配置").isEmpty())
        assertTrue(LogSecrets.findMarkers("dy_did: 无").isEmpty())
    }

    // ───────────────────────── 7. QualityProbe 斗鱼 4M 降档与高码率蓝光分级 ─────────────────────────

    @Test
    fun qualityProbeDistinguishesHighBitrateBlueRayAndSuggestsLoginForDouyu4MCap() {
        assertEquals(60, qualityLabelTierRank("原画"))
        assertEquals(55, qualityLabelTierRank("蓝光20M"))
        assertEquals(55, qualityLabelTierRank("蓝光10M"))
        assertEquals(55, qualityLabelTierRank("蓝光8M"))
        assertEquals(50, qualityLabelTierRank("蓝光4M"))
        assertEquals(50, qualityLabelTierRank("蓝光"))
        assertEquals(40, qualityLabelTierRank("超清"))

        val expectedHint = "当前未登录，可前往系统设置登录账号以解锁更高画质"

        // 斗鱼未登录，自动档实测仅拿到 蓝光4M -> 触发未登录提示
        val douyuAuto4M = qualityProbeText(
            requested = QUALITY_AUTO,
            requestedLabel = "自动（最高可用）",
            probe = QualityProbe.Ok("蓝光4M"),
            language = AppLanguage.ZH_CN,
            platform = PlatformId.DOUYU,
            hasLoginCookie = false,
        )
        assertTrue("Expected login hint for Douyu auto 4M cap: $douyuAuto4M", expectedHint in douyuAuto4M)

        // 斗鱼未登录，自动档拿到 蓝光8M 或 原画 -> 不提示未登录
        assertFalse(
            shouldSuggestLoginForDowngrade(PlatformId.DOUYU, false, QUALITY_AUTO, "自动（最高可用）", "蓝光8M"),
        )
        assertFalse(
            shouldSuggestLoginForDowngrade(PlatformId.DOUYU, false, QUALITY_AUTO, "自动（最高可用）", "原画"),
        )

        // 斗鱼未登录，手选 蓝光10M / 蓝光8M 实得 蓝光4M -> 触发未登录提示
        val douyuExplicit10MTo4M = qualityProbeText(
            requested = 0,
            requestedLabel = "蓝光10M",
            probe = QualityProbe.Ok("蓝光4M"),
            language = AppLanguage.ZH_CN,
            platform = PlatformId.DOUYU,
            hasLoginCookie = false,
        )
        assertTrue("Expected login hint for Douyu 10M->4M: $douyuExplicit10MTo4M", expectedHint in douyuExplicit10MTo4M)

        // 斗鱼未登录，手选 蓝光4M 实得 蓝光4M -> 已满足所选，不提示未登录
        assertFalse(
            shouldSuggestLoginForDowngrade(PlatformId.DOUYU, false, 4, "蓝光4M", "蓝光4M"),
        )

        // 斗鱼已登录，实得 蓝光4M -> 不提示未登录
        assertFalse(
            shouldSuggestLoginForDowngrade(PlatformId.DOUYU, true, QUALITY_AUTO, "自动（最高可用）", "蓝光4M"),
        )
    }

    // ───────────────────────── 8. PlatformAccountsSection UI 与多语言烟测 ─────────────────────────

    @Test
    fun platformAccountsSectionRendersAllSixPlatformsCleanlyInChineseAndEnglish() {
        val hanRegex = Regex("""[\u4e00-\u9fff]""")
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(820, 1200), 1f) {
                LiveRecDesktopTheme(isDark = true, language = AppLanguage.ZH_CN) {
                    PlatformAccountsSection(
                        credentialRevision = 0,
                        onSnackbar = {},
                        onError = {},
                    )
                }
            }.use { scene ->
                scene.render()
                val tags = scene.semanticsNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }.toSet()
                for (spec in PlatformAuthRegistry.entries) {
                    assertTrue(
                        "Expected account row tag for ${spec.platform.key}",
                        "platform-account-row-${spec.platform.key}" in tags,
                    )
                }
            }

            TypographyScene(IntSize(820, 1200), 1f) {
                LiveRecDesktopTheme(isDark = false, language = AppLanguage.EN) {
                    PlatformAccountsSection(
                        credentialRevision = 0,
                        onSnackbar = {},
                        onError = {},
                    )
                }
            }.use { scene ->
                scene.render()
                val texts = scene.semanticsNodes()
                    .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
                    .map { it.text }
                assertTrue("Expected localized English copy", texts.any { it.contains("QR", ignoreCase = true) })
                assertFalse("Unexpected Chinese text leaked in EN PlatformAccountsSection: $texts", texts.any { hanRegex.containsMatchIn(it) })
            }
        }
    }
}
