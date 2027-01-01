package com.liverec.desktop.sniffer

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.IDN
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

class WebPageSnifferTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `validateWebPageUrl strictly allows http and https and rejects dangerous schemes and control chars`() {
        assertEquals("https://www.bilibili.com/video/BV1xx", WebPageSnifferEngine.validateWebPageUrl("  https://www.bilibili.com/video/BV1xx  "))
        assertEquals("http://127.0.0.1:8080/page.html?a=1", WebPageSnifferEngine.validateWebPageUrl("http://127.0.0.1:8080/page.html?a=1"))
        assertEquals("https://example.com/a", WebPageSnifferEngine.validateWebPageUrl("\u200Bhttps://example.com/a\uFEFF"))
        assertEquals(
            "https://${IDN.toASCII("中文.example.com")}/test",
            WebPageSnifferEngine.validateWebPageUrl("https://中文.example.com/test"),
        )

        val rejected = listOf(
            "",
            "   ",
            "file:///C:/Windows/win.ini",
            "chrome://settings",
            "edge://version",
            "javascript:alert(1)",
            "data:text/html,<h1>hi</h1>",
            "ftp://example.com/a.mp4",
            "https://user:pass@example.com/a",
            "https://example.com/a\r\nX-Inject: 1",
            "https://example.com/a\u0000b",
            "https:///no-host",
            "not a url",
        )
        rejected.forEach { bad ->
            assertNull("应拒绝危险或非法 URL: $bad", WebPageSnifferEngine.validateWebPageUrl(bad))
        }
    }

    @Test
    fun `extractFirstHttpUrl stops at Chinese punctuation in multiline share text`() {
        assertEquals(
            "https://www.bilibili.com/video/BV1xx",
            WebPageSnifferEngine.extractFirstHttpUrl("【视频】标题\nhttps://www.bilibili.com/video/BV1xx，快来围观！"),
        )
    }

    @Test
    fun `safeFallbackReferer omits downgrades and only sends the origin across origins`() {
        val document = "https://site.example.com/post/123?token=secret#frag"
        assertNull(WebPageSnifferEngine.safeFallbackReferer(document, "http://site.example.com/media.mp4"))
        assertEquals(
            "https://site.example.com/post/123?token=secret",
            WebPageSnifferEngine.safeFallbackReferer(document, "https://site.example.com/media.mp4"),
        )
        assertEquals(
            "https://site.example.com/",
            WebPageSnifferEngine.safeFallbackReferer(document, "https://cdn.example.com/media.mp4"),
        )
    }

    @Test
    fun `defaultBrowserProfileDir belongs to liverec and is outside the download root`() {
        val appRoot = File(System.getProperty("user.home"), ".liverec").canonicalFile.toPath()
        val downloadRoot = SnifferDownloadManager.defaultSnifferRoot().canonicalFile.toPath()
        val profile = WebPageSnifferEngine.defaultBrowserProfileDir().canonicalFile.toPath()

        assertTrue("浏览器配置应位于 $appRoot 内，实际：$profile", profile != appRoot && profile.startsWith(appRoot))
        assertFalse("浏览器配置不应位于下载目录 $downloadRoot 内", profile.startsWith(downloadRoot))
    }

    @Test
    fun `buildBrowserLaunchArgs locks CDP to loopback and a non-routable origin and never passes target url on CLI`() {
        val profile = temp.newFolder("browser-profile")
        val allowedOrigin = "http://sniffer-test.invalid"
        val headlessArgs = WebPageSnifferEngine.buildBrowserLaunchArgs(
            executablePath = "C:\\Edge\\msedge.exe",
            debugPort = 19222,
            allowedOrigin = allowedOrigin,
            profileDir = profile,
            showWindow = false,
        )
        assertTrue(headlessArgs.contains("--remote-debugging-port=19222"))
        assertTrue(headlessArgs.contains("--remote-debugging-address=127.0.0.1"))
        assertEquals(
            listOf("--remote-allow-origins=$allowedOrigin"),
            headlessArgs.filter { it.startsWith("--remote-allow-origins=") },
        )
        assertFalse("严禁放开 --remote-allow-origins=*", headlessArgs.any { it.contains("=*") })
        assertTrue(headlessArgs.contains("--disk-cache-size=33554432"))
        assertTrue(headlessArgs.contains("--headless=new"))
        assertTrue(headlessArgs.contains("--mute-audio"))
        assertFalse(headlessArgs.contains("--new-window"))
        assertEquals("始终以 about:blank 启动，禁止把外部 URL 拼到命令行", "about:blank", headlessArgs.last())

        val visibleArgs = WebPageSnifferEngine.buildBrowserLaunchArgs(
            executablePath = "C:\\Edge\\msedge.exe",
            debugPort = 19223,
            allowedOrigin = allowedOrigin,
            profileDir = profile,
            showWindow = true,
        )
        assertTrue(visibleArgs.contains("--new-window"))
        assertFalse(visibleArgs.contains("--headless=new"))
        assertEquals("about:blank", visibleArgs.last())
    }

    @Test
    fun `WebPageHtmlFallback extracts media from tags srcset relative paths and JSON while filtering noise`() {
        val html = """
            <!doctype html>
            <html>
            <head>
              <link rel="stylesheet" href="/static/app.css">
              <script src="/static/bundle.js"></script>
              <img src="/icons/logo.svg">
            </head>
            <body>
              <video src="/media/demo.mp4?token=1" poster="covers/poster.jpg"></video>
              <audio><source src="//cdn.example.com/audio/bgm.mp3"></audio>
              <img data-src="https://img.example.com/gallery/photo.webp?w=1200"
                   srcset="/thumbs/small.png 1x, /thumbs/large.png 2x">
              <a href="/docs/manual.pdf" download>下载手册</a>
              <script>
                window.__DATA__ = {"stream": "https:\/\/live.example.com\/room\/stream.m3u8?auth=abc"};
              </script>
            </body>
            </html>
        """.trimIndent()

        val items = WebPageHtmlFallback.toCapturedResources(
            pageUrl = "https://site.example.com/post/123",
            html = html,
            userAgent = "TestUA/1.0",
        )
        val urls = items.map { it.url }.toSet()

        assertTrue("应解析相对路径 MP4", urls.contains("https://site.example.com/media/demo.mp4?token=1"))
        assertTrue("应解析相对路径封面图", urls.contains("https://site.example.com/post/covers/poster.jpg"))
        assertTrue("应解析协议相对音频", urls.contains("https://cdn.example.com/audio/bgm.mp3"))
        assertTrue("应解析 data-src 懒加载图", urls.contains("https://img.example.com/gallery/photo.webp?w=1200"))
        assertTrue("应解析 srcset 大图", urls.contains("https://site.example.com/thumbs/large.png"))
        assertTrue("应解析 PDF 下载链接", urls.contains("https://site.example.com/docs/manual.pdf"))
        assertTrue("应解析脚本内反转义 m3u8", urls.contains("https://live.example.com/room/stream.m3u8?auth=abc"))

        assertFalse("不应混入 CSS", urls.any { it.endsWith(".css") })
        assertFalse("不应混入 JS", urls.any { it.endsWith(".js") })
        assertFalse("不应混入 SVG 图标", urls.any { it.endsWith(".svg") })
        for (item in items) {
            val expectedReferer = if (item.url.startsWith("https://site.example.com/")) {
                "https://site.example.com/post/123"
            } else {
                "https://site.example.com/"
            }
            assertEquals("Referer 与目标来源不符：${item.url}", expectedReferer, item.referer)
        }
    }

    @Test
    fun `parseSrcsetUrls preserves internal commas in CDN transformation paths`() {
        val small = "https://cdn.example.com/w_800,q_auto/a.jpg"
        val large = "https://cdn.example.com/w_1600,q_auto/b.jpg"
        assertEquals(listOf(small, large), WebPageHtmlFallback.parseSrcsetUrls("$small 1x, $large 2x"))
    }

    @Test
    fun `navigation links do not crowd out later video and escaped JSON media`() {
        val html = buildString {
            for (i in 1..250) {
                append("""<a href="/nav/$i">$i</a>""")
            }
            append("""<video src="/real.mp4"></video>""")
            append("""<script type="application/json">{"stream":"https:\/\/live.example.com\/stream.m3u8"}</script>""")
        }
        val urls = WebPageHtmlFallback.toCapturedResources("https://site.example.com/post/123", html, "TestUA")
            .map { it.url }
            .toSet()
        assertEquals(setOf("https://site.example.com/real.mp4", "https://live.example.com/stream.m3u8"), urls)
    }

    @Test(timeout = 2_000L)
    fun `WebPageHtmlFallback bounds matching time for repeated URL prefixes without media`() {
        val html = "http://".repeat(40_000)
        assertTrue(WebPageHtmlFallback.extractMediaUrlsFromHtml("https://site.example.com/", html).isEmpty())
    }

    @Test(timeout = 2_000L)
    fun `WebPageHtmlFallback linear scanner matches escaped and multi-dot URLs and resists adversarial inputs`() {
        val exact512Path = "x".repeat(512 - "cdn.example.com/".length)
        val over512Path = "x".repeat(513 - "cdn.example.com/".length)
        val sampleHtml = """
            {"a":"https:\/\/cdn.example.com\/v1\/clip.mp4?token=1\u0026exp=2"}
            {"b":"https:\u002f\u002fcdn.example.com\u002flive.m3u8?k=v"}
            {"c":"https://cdn.example.com/a.jpg/b.mp4?next=1"}
            {"d":"http://cdn.example.com\U002Fplain.mp4?"}
            {"e":"https://cdn.example.com/$exact512Path.mp4"}
            {"tooLong":"https://cdn.example.com/$over512Path.mp4"}
            {"emoji":"https://cdn.example.com/a😀b.mp4?q=😀"}
        """.trimIndent()
        val extracted = WebPageHtmlFallback.extractMediaUrlsFromHtml("https://site.example.com/", sampleHtml)
        assertEquals(
            listOf(
                "https://cdn.example.com/v1/clip.mp4?token=1&exp=2",
                "https://cdn.example.com/live.m3u8?k=v",
                "https://cdn.example.com/a.jpg/b.mp4?next=1",
                "http://cdn.example.com/plain.mp4?",
                "https://cdn.example.com/$exact512Path.mp4",
                "https://cdn.example.com/a😀b.mp4?q=😀",
            ),
            extracted,
        )
        assertTrue(WebPageHtmlFallback.extractMediaUrlsFromHtml("https://site.example.com/", "https:\\/\\/".repeat(40_000)).isEmpty())
        assertTrue(WebPageHtmlFallback.extractMediaUrlsFromHtml("https://site.example.com/", ".mp4".repeat(70_000)).isEmpty())
    }

    @Test
    fun `WebPageHtmlFallback short-circuits direct media url and fetches static HTML page cleanly`() {
        val pngBytes = makeValidPngBytes(256, 256)
        val htmlBody = """
            <html><body>
              <video src="/clip.mp4"></video>
              <img src="/hero.png">
              <a href="/notes.pdf">PDF</a>
            </body></html>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        withLocalHttpServer(
            routes = mapOf(
                "/direct.png" to StaticRoute("image/png", pngBytes),
                "/index.html" to StaticRoute("text/html; charset=utf-8", htmlBody),
            ),
        ) { port ->
            val client = OkHttpClient.Builder()
                .proxy(Proxy.NO_PROXY)
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()

            // 1. 直链图片应直接短路返回单个 IMAGE 资源
            val (directItems, directErr) = WebPageHtmlFallback.fetchStaticPageResources(
                pageUrl = "http://127.0.0.1:$port/direct.png",
                client = client,
                userAgent = "TestUA",
            )
            assertNull(directErr)
            assertEquals(1, directItems.size)
            assertEquals(SnifferResourceKind.IMAGE, directItems.first().kind)
            assertEquals(pngBytes.size.toLong(), directItems.first().contentLength)

            // 2. HTML 页面应提取其中的视频/图片/PDF，且无浏览器时引擎自动走静态回退
            val engine = WebPageSnifferEngine(
                browserDetector = { null },
                fallbackHttpClient = client,
            )
            val captured = CopyOnWriteArrayList<CapturedResource>()
            val summary = runBlocking {
                engine.sniffPage(
                    rawUrl = "http://127.0.0.1:$port/index.html",
                    showWindow = false,
                    onStatus = {},
                    onResourceCaptured = { res, _ -> captured.add(res) },
                )
            }
            assertTrue(summary.contains("静态解析完成"))
            assertTrue(captured.any { it.kind == SnifferResourceKind.VIDEO && it.url.endsWith("/clip.mp4") })
            assertTrue(captured.any { it.kind == SnifferResourceKind.IMAGE && it.url.endsWith("/hero.png") })
            assertTrue(captured.any { it.kind == SnifferResourceKind.FILE && it.url.endsWith("/notes.pdf") })
        }
    }

    @Test
    fun `headless CDP engine captures only target webpage media with inline thumbnail and memory cookie`() {
        val browser = WebPageSnifferEngine.detectChromiumBrowser()
        assumeNotNull("本机未安装 Edge/Chrome，跳过真实无头浏览器集成测试", browser)

        val pngBytes = makeValidPngBytes(256, 256)
        assertTrue("测试 PNG 体积应大于 1KB 过滤阈值", pngBytes.size > 2048)

        val fakeMp4Bytes = ByteArray(64 * 1024) { (it * 13 and 0xFF).toByte() }
        val fakeMp3Bytes = ByteArray(32 * 1024) { (it * 7 and 0xFF).toByte() }
        val fakePdfBytes = "%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n".toByteArray(Charsets.UTF_8) + ByteArray(4096)
        val tinyTrackerPng = makeValidPngBytes(1, 1)

        val pageHtml = """
            <!doctype html>
            <html>
            <head>
              <meta charset="utf-8">
              <script src="/app.js"></script>
              <style>body { height: 2600px; }</style>
            </head>
            <body>
              <h1>MeloCap Local Sniffer Test</h1>
              <img id="hero" src="/hero.png" width="256" height="256" />
              <img id="pixel" src="/pixel.png" width="1" height="1" />
              <video id="vid" src="/clip.mp4" preload="auto"></video>
              <audio id="aud" src="/track.mp3" preload="auto"></audio>
              <a id="doc" href="/report.pdf" download>下载 PDF</a>
              <img id="lazy" data-src="/lazy-banner.png" width="256" height="256" />
              <script>
                window.addEventListener('scroll', () => {
                  const lazy = document.getElementById('lazy');
                  if (lazy && !lazy.src) {
                    lazy.src = lazy.getAttribute('data-src');
                  }
                });
                fetch('/report.pdf').catch(() => {});
              </script>
            </body>
            </html>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        withLocalHttpServer(
            routes = mapOf(
                "/page.html" to StaticRoute(
                    contentType = "text/html; charset=utf-8",
                    body = pageHtml,
                    extraHeaders = listOf("Set-Cookie: web_sid=mem123; Path=/"),
                ),
                "/app.js" to StaticRoute("application/javascript", "console.log('ok');".toByteArray()),
                "/hero.png" to StaticRoute("image/png", pngBytes),
                "/lazy-banner.png" to StaticRoute("image/png", pngBytes),
                "/pixel.png" to StaticRoute("image/png", tinyTrackerPng),
                "/clip.mp4" to StaticRoute("video/mp4", fakeMp4Bytes),
                "/track.mp3" to StaticRoute("audio/mpeg", fakeMp3Bytes),
                "/report.pdf" to StaticRoute("application/pdf", fakePdfBytes),
            ),
        ) { port ->
            val engine = WebPageSnifferEngine(
                profileDirProvider = { temp.newFolder("cdp-profile") },
            )
            val captured = CopyOnWriteArrayList<Pair<CapturedResource, ByteArray?>>()
            val statuses = CopyOnWriteArrayList<String>()

            val summary = runBlocking {
                engine.sniffPage(
                    rawUrl = "http://127.0.0.1:$port/page.html",
                    showWindow = false,
                    onStatus = { statuses.add(it) },
                    onResourceCaptured = { res, thumb -> captured.add(res to thumb) },
                )
            }

            assertTrue("摘要应提示静默抓包完成，实际：$summary", summary.contains("单页静默抓包已完成"))
            assertTrue("应产生阶段性状态提示", statuses.isNotEmpty())

            val heroPair = captured.firstOrNull { it.first.url.endsWith("/hero.png") }
            assertNotNull("应抓到主图 /hero.png，实际捕获：${captured.map { it.first.url }}", heroPair)
            assertEquals(SnifferResourceKind.IMAGE, heroPair!!.first.kind)
            assertNotNull("主图应自带零二次请求缩略图字节", heroPair.second)
            val decodedBmp = ChannelsSnifferService.decodeThumbnailBitmap(heroPair.second!!)
            assertNotNull("缩略图字节应可被 Skia 正常解码", decodedBmp)
            assertTrue("主图应透传同源内存 Cookie，实际：${heroPair.first.cookieHeader}", heroPair.first.cookieHeader.orEmpty().contains("web_sid=mem123"))

            assertTrue("自动滚动应触发懒加载图 /lazy-banner.png", captured.any { it.first.url.endsWith("/lazy-banner.png") })
            assertTrue("应抓到视频 /clip.mp4", captured.any { it.first.kind == SnifferResourceKind.VIDEO && it.first.url.endsWith("/clip.mp4") })
            assertTrue("应抓到音频 /track.mp3", captured.any { it.first.kind == SnifferResourceKind.AUDIO && it.first.url.endsWith("/track.mp3") })
            assertTrue("应抓到文件 /report.pdf", captured.any { it.first.kind == SnifferResourceKind.FILE && it.first.url.endsWith("/report.pdf") })

            assertFalse("不应抓到 HTML 本身", captured.any { it.first.url.endsWith("/page.html") })
            assertFalse("不应抓到 JS 杂音", captured.any { it.first.url.endsWith("/app.js") })
            assertFalse("不应抓到 <1KB 像素埋点图", captured.any { it.first.url.endsWith("/pixel.png") })
        }
    }

    @Test
    fun `headless CDP engine captures a direct attachment without waiting for page load or saving the download`() {
        val browser = WebPageSnifferEngine.detectChromiumBrowser()
        assumeNotNull(browser)

        val profile = temp.newFolder("attachment-profile")
        val downloads = temp.newFolder("attachment-downloads")
        val defaultProfile = profile.resolve("Default")
        assertTrue(defaultProfile.mkdir())
        val downloadPrefs = JSONObject()
            .put("default_directory", downloads.canonicalPath)
            .put("directory_upgrade", true)
            .put("prompt_for_download", false)
        defaultProfile.resolve("Preferences").writeText(JSONObject().put("download", downloadPrefs).toString())

        val attachment = StaticRoute(
            contentType = "application/zip",
            body = ByteArray(8192),
            extraHeaders = listOf("Content-Disposition: attachment; filename=\"pack.zip\""),
        )
        withLocalHttpServer(routes = mapOf("/attachment" to attachment)) { port ->
            val url = "http://127.0.0.1:$port/attachment"
            val captured = CopyOnWriteArrayList<CapturedResource>()
            val engine = WebPageSnifferEngine(
                browserDetector = { browser },
                profileDirProvider = { profile },
            )
            val summary = runBlocking {
                withTimeout(14_000L) {
                    engine.sniffPage(
                        rawUrl = url,
                        showWindow = false,
                        onStatus = {},
                        onResourceCaptured = { res, _ -> captured.add(res) },
                    )
                }
            }

            assertFalse("附件应由 CDP 捕获，实际：$summary", summary.contains("静态解析完成"))
            val item = captured.single { it.url == url }
            assertEquals(SnifferResourceKind.FILE, item.kind)
            assertEquals("pack.zip", item.suggestedFilename)
            assertEquals("浏览器不应保存附件或临时下载文件", emptyList<String>(), downloads.list()?.toList())
        }
    }

    private data class StaticRoute(
        val contentType: String,
        val body: ByteArray,
        val extraHeaders: List<String> = emptyList(),
    )

    private fun makeValidPngBytes(width: Int, height: Int): ByteArray {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val r = ((x * 7 + y * 13) xor (x * y)) and 0xFF
                val g = ((x * 11 + y * 5) xor (x + y * 3)) and 0xFF
                val b = ((x * 3 + y * 17) xor (x * 5 - y)) and 0xFF
                img.setRGB(x, y, (r shl 16) or (g shl 8) or b)
            }
        }
        val baos = ByteArrayOutputStream()
        ImageIO.write(img, "png", baos)
        return baos.toByteArray()
    }

    private fun withLocalHttpServer(
        routes: Map<String, StaticRoute>,
        block: (port: Int) -> Unit,
    ) {
        val server = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
        val worker = Thread({
            while (!server.isClosed) {
                val sock = try {
                    server.accept()
                } catch (_: SocketException) {
                    break
                } catch (_: Exception) {
                    break
                }
                Thread {
                    sock.use { s ->
                        s.soTimeout = 3_000
                        val input = s.getInputStream().bufferedReader(Charsets.US_ASCII)
                        val requestLine = input.readLine() ?: return@use
                        // 消费完剩余请求头
                        while (true) {
                            val line = input.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val path = requestLine.split(' ').getOrNull(1)?.substringBefore('?').orEmpty()
                        val route = routes[path]
                        val out = s.getOutputStream()
                        if (route == null) {
                            val notFound = "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            out.write(notFound.toByteArray(Charsets.US_ASCII))
                            out.flush()
                            return@use
                        }
                        val headerSb = StringBuilder()
                        headerSb.append("HTTP/1.1 200 OK\r\n")
                        headerSb.append("Content-Type: ").append(route.contentType).append("\r\n")
                        headerSb.append("Content-Length: ").append(route.body.size).append("\r\n")
                        route.extraHeaders.forEach { h ->
                            headerSb.append(h).append("\r\n")
                        }
                        headerSb.append("Connection: close\r\n\r\n")
                        out.write(headerSb.toString().toByteArray(Charsets.US_ASCII))
                        out.write(route.body)
                        out.flush()
                    }
                }.apply {
                    isDaemon = true
                    start()
                }
            }
        }, "webpage-sniffer-test-http").apply {
            isDaemon = true
            start()
        }
        try {
            block(server.localPort)
        } finally {
            runCatching { server.close() }
            runCatching { worker.join(500L) }
        }
    }
}
