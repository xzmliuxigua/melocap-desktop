package com.liverec.desktop.sniffer

import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertPathValidator
import java.security.cert.CertificateFactory
import java.security.cert.PKIXParameters
import java.security.cert.TrustAnchor
import java.security.cert.X509Certificate
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

class ChannelsSnifferTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun trustManagerFor(caCert: X509Certificate): Pair<SSLContext, X509TrustManager> {
        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("ca", caCert)
        }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(ks)
        }
        val tm = tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
        val ctx = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(tm), null)
        }
        return ctx to tm
    }

    @Test
    fun `LocalCaAuthority generates valid X509v3 CA and PKIX-verified leaf cert with SAN and reloads stably`() {
        val dir = temp.newFolder("ca-store")
        val ca = LocalCaAuthority(dir)
        val rootCert = ca.caCertificate()
        assertTrue("CA 证书文件应落盘", ca.caCertFile().isFile)
        assertTrue("CA basicConstraints 应 >= 0", rootCert.basicConstraints >= 0)
        assertTrue("CA KeyUsage 应包含 keyCertSign", rootCert.keyUsage[5])
        assertTrue("CA KeyUsage 应包含 cRLSign", rootCert.keyUsage[6])

        val (leafCert, _) = ca.issueLeafCert("liveplay.myqcloud.com")
        assertEquals("叶证书不能是 CA", -1, leafCert.basicConstraints)
        assertTrue("叶证书 EKU 应包含 serverAuth", leafCert.extendedKeyUsage.orEmpty().contains("1.3.6.1.5.5.7.3.1"))
        val sans = leafCert.subjectAlternativeNames.orEmpty().map { it.toList() }
        assertTrue("叶证书 SAN 应包含 liveplay.myqcloud.com，实际：$sans", sans.any { it.size >= 2 && it[0] == 2 && it[1] == "liveplay.myqcloud.com" })

        // 使用 JDK 严格 PKIX 校验证书链
        val cf = CertificateFactory.getInstance("X.509")
        val certPath = cf.generateCertPath(listOf(leafCert))
        val params = PKIXParameters(setOf(TrustAnchor(rootCert, null))).apply {
            isRevocationEnabled = false
        }
        CertPathValidator.getInstance("PKIX").validate(certPath, params)

        // 重新从磁盘加载应复用同一份根证书
        val reloaded = LocalCaAuthority(dir)
        assertEquals(LocalCaAuthority.sha256Hex(rootCert), LocalCaAuthority.sha256Hex(reloaded.caCertificate()))
    }

    @Test
    fun `ChannelsStreamFilter matches WeChat live CDN hosts and strictly excludes IM and sensitive domains`() {
        assertTrue(ChannelsStreamFilter.shouldMitmHost("finder.video.qq.com"))
        assertTrue(ChannelsStreamFilter.shouldMitmHost("liveplay.myqcloud.com"))
        assertTrue(ChannelsStreamFilter.shouldMitmHost("12345.tlivecdn.com"))
        assertTrue(ChannelsStreamFilter.shouldMitmHost("channels.weixin.qq.com"))
        assertTrue(ChannelsStreamFilter.shouldMitmHost("node1.ovscdns.com"))

        // 微信核心通信/登录/支付与敏感域名无论普通还是扩大模式都绝不解密
        val neverMitm = listOf(
            "login.weixin.qq.com",
            "szshort.weixin.qq.com",
            "long.weixin.qq.com",
            "pay.weixin.qq.com",
            "github.com",
            "www.google.com",
            "alipay.com",
            "127.0.0.1",
            "localhost",
        )
        neverMitm.forEach { host ->
            assertFalse("普通模式不应拦截 $host", ChannelsStreamFilter.shouldMitmHost(host, broadMode = false))
            assertFalse("扩大模式也不应拦截 $host", ChannelsStreamFilter.shouldMitmHost(host, broadMode = true))
        }

        // 扩大模式才包含第三方非腾讯直播 CDN
        assertFalse(ChannelsStreamFilter.shouldMitmHost("live.alicdn.com", broadMode = false))
        assertTrue(ChannelsStreamFilter.shouldMitmHost("live.alicdn.com", broadMode = true))

        // 流媒体分类校验
        assertEquals(
            CapturedStreamFormat.FLV,
            ChannelsStreamFilter.classifyCapturedStream("https://liveplay.myqcloud.com/finder/abc.flv?txSecret=1", 200, "video/x-flv"),
        )
        assertEquals(
            CapturedStreamFormat.FLV,
            ChannelsStreamFilter.classifyCapturedStream("https://live.video.qq.com/finder/stream?fmt=flv", 200, "application/octet-stream"),
        )
        assertEquals(
            CapturedStreamFormat.M3U8,
            ChannelsStreamFilter.classifyCapturedStream("https://finder.video.qq.com/live/index.m3u8?token=x", 200, "application/vnd.apple.mpegurl"),
        )
        assertNull(ChannelsStreamFilter.classifyCapturedStream("https://finder.video.qq.com/seg_01.ts", 200, "video/mp2t"))
        assertNull(ChannelsStreamFilter.classifyCapturedStream("https://finder.video.qq.com/cover.jpg", 200, "image/jpeg"))
        assertNull(ChannelsStreamFilter.classifyCapturedStream("https://liveplay.myqcloud.com/finder/abc.flv", 403, "text/html"))
    }

    @Test
    fun `ChannelsSnifferProxy captures HTTPS FLV stream over real TLS MITM and streams bytes intact`() {
        val proxyCa = LocalCaAuthority(temp.newFolder("proxy-ca"))
        val originCa = LocalCaAuthority(temp.newFolder("origin-ca"))
        val flvPayload = ("FLV\u0001\u0005\u0000\u0000\u0000\u0009" + "demo-wechat-channels-stream-chunk-".repeat(32)).toByteArray(Charsets.ISO_8859_1)

        val originServer = (originCa.sslContextForHost("liveplay.myqcloud.com")
            .serverSocketFactory
            .createServerSocket(0, 8, InetAddress.getByName("127.0.0.1")) as SSLServerSocket)
        val originPort = originServer.localPort
        val serverThread = Thread {
            runCatching {
                originServer.accept().use { sock ->
                    val input = sock.inputStream.bufferedReader(Charsets.ISO_8859_1)
                    while (true) {
                        val line = input.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val out = sock.outputStream
                    out.write(
                        ("HTTP/1.1 200 OK\r\nContent-Type: video/x-flv\r\nConnection: close\r\n\r\n")
                            .toByteArray(Charsets.ISO_8859_1),
                    )
                    out.write(flvPayload)
                    out.flush()
                }
            }
        }.apply { isDaemon = true; start() }

        val captured = CopyOnWriteArrayList<CapturedStream>()
        val capturedLatch = CountDownLatch(1)
        val (upstreamCtx, _) = trustManagerFor(originCa.caCertificate())
        val proxy = ChannelsSnifferProxy(
            caAuthority = proxyCa,
            upstreamSocketFactory = { _, port -> Socket("127.0.0.1", port) },
            upstreamSslSocketFactory = upstreamCtx.socketFactory,
            onCaptured = {
                captured.add(it)
                capturedLatch.countDown()
            },
        )
        val proxyPort = proxy.start()

        try {
            val (clientCtx, clientTm) = trustManagerFor(proxyCa.caCertificate())
            val client = OkHttpClient.Builder()
                .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxyPort)))
                .sslSocketFactory(clientCtx.socketFactory, clientTm)
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()

            val targetUrl = "https://liveplay.myqcloud.com:$originPort/finder/demo_live.flv?txSecret=abc123&txTime=66000000"
            val req = Request.Builder()
                .url(targetUrl)
                .header("Referer", "https://channels.weixin.qq.com/")
                .build()

            client.newCall(req).execute().use { resp ->
                assertEquals(200, resp.code)
                val bodyBytes = resp.body!!.bytes()
                assertArrayEquals("透传给客户端的 FLV 字节流必须完全一致", flvPayload, bodyBytes)
            }

            assertTrue("应在收到响应头时立刻触发抓流回调", capturedLatch.await(3, TimeUnit.SECONDS))
            val hit = captured.first()
            assertEquals(CapturedStreamFormat.FLV, hit.format)
            assertEquals("liveplay.myqcloud.com", hit.host)
            assertEquals(targetUrl, hit.url)
            assertEquals("video/x-flv", hit.contentType)
            assertEquals("https://channels.weixin.qq.com/", hit.referer)
        } finally {
            proxy.stop()
            runCatching { originServer.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun `ChannelsSnifferProxy tunnels non-allowlisted HTTPS domain transparently without MITM`() {
        val proxyCa = LocalCaAuthority(temp.newFolder("proxy-ca-2"))
        val originCa = LocalCaAuthority(temp.newFolder("origin-ca-2"))

        val originServer = (originCa.sslContextForHost("github.com")
            .serverSocketFactory
            .createServerSocket(0, 8, InetAddress.getByName("127.0.0.1")) as SSLServerSocket)
        val originPort = originServer.localPort
        val serverThread = Thread {
            runCatching {
                originServer.accept().use { sock ->
                    val input = sock.inputStream.bufferedReader(Charsets.ISO_8859_1)
                    while (true) {
                        val line = input.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val out = sock.outputStream
                    out.write(
                        ("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 11\r\nConnection: close\r\n\r\nPASSTHROUGH")
                            .toByteArray(Charsets.ISO_8859_1),
                    )
                    out.flush()
                }
            }
        }.apply { isDaemon = true; start() }

        val captured = CopyOnWriteArrayList<CapturedStream>()
        val proxy = ChannelsSnifferProxy(
            caAuthority = proxyCa,
            upstreamSocketFactory = { _, port -> Socket("127.0.0.1", port) },
            onCaptured = { captured.add(it) },
        )
        val proxyPort = proxy.start()

        try {
            // 客户端只信任源站证书，完全不信任 proxyCa：若代理误解密将直接 TLS 握手失败
            val (clientCtx, clientTm) = trustManagerFor(originCa.caCertificate())
            val client = OkHttpClient.Builder()
                .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxyPort)))
                .sslSocketFactory(clientCtx.socketFactory, clientTm)
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()

            val req = Request.Builder().url("https://github.com:$originPort/private/test.flv").build()
            client.newCall(req).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("PASSTHROUGH", resp.body!!.string())
            }
            assertTrue("非目标域名应纯 TCP 透传，不得触发捕获", captured.isEmpty())
        } finally {
            proxy.stop()
            runCatching { originServer.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun `WindowsSystemProxyManager parses upstream proxy, handles bypass rules, and restores backup on crash recovery`() {
        val simple = WindowsSystemProxyManager.parseUpstream(
            ProxySnapshot(true, "127.0.0.1:7900", "localhost;192.168.*;<local>;*.corp.local"),
            selfPort = 45678,
        )
        assertNotNull(simple)
        assertEquals("127.0.0.1", simple!!.host)
        assertEquals(7900, simple.port)
        assertTrue(simple.shouldBypass("localhost"))
        assertTrue(simple.shouldBypass("127.0.0.1"))
        assertTrue(simple.shouldBypass("intranet"))
        assertTrue(simple.shouldBypass("192.168.1.55"))
        assertTrue(simple.shouldBypass("git.corp.local"))
        assertFalse(simple.shouldBypass("liveplay.myqcloud.com"))

        val mapped = WindowsSystemProxyManager.parseUpstream(
            ProxySnapshot(true, "http=127.0.0.1:7890;https=127.0.0.1:7891", null),
            selfPort = 45678,
        )
        assertEquals("127.0.0.1", mapped?.host)
        assertEquals(7891, mapped?.port)

        // 自环排除
        assertNull(
            WindowsSystemProxyManager.parseUpstream(ProxySnapshot(true, "127.0.0.1:45678", null), selfPort = 45678),
        )
        assertNull(
            WindowsSystemProxyManager.parseUpstream(ProxySnapshot(false, "127.0.0.1:7900", null), selfPort = 45678),
        )

        // 模拟启用监听 -> 二次重启切换端口 -> 进程强杀崩溃 -> 重启后新实例自动恢复原始代理
        var currentReg = ProxySnapshot(enabled = true, server = "127.0.0.1:7900", overrideList = "localhost;192.168.*")
        val fakeBackend = object : SystemProxyBackend {
            override fun readSnapshot(): ProxySnapshot = currentReg
            override fun applySnapshot(snapshot: ProxySnapshot) {
                currentReg = snapshot
            }
        }
        val backupFile = File(temp.newFolder("proxy-backup"), "backup.json")
        val manager1 = WindowsSystemProxyManager(backupFile = backupFile, backend = fakeBackend)

        val upstream1 = manager1.enableLocalProxy(45678)
        assertEquals("127.0.0.1:7900", upstream1?.displayAddress)
        assertEquals("127.0.0.1:45678", currentReg.server)
        assertTrue(backupFile.isFile)

        // 监听期间切模式重绑端口，原始快照与上游代理不能被覆盖为旧监听端口
        val upstream2 = manager1.enableLocalProxy(45679)
        assertEquals("127.0.0.1:7900", upstream2?.displayAddress)
        assertEquals("127.0.0.1:7900", manager1.peekOriginalSnapshot().server)
        assertEquals("127.0.0.1:45679", currentReg.server)

        // 模拟崩溃后新实例启动恢复
        val managerAfterCrash = WindowsSystemProxyManager(backupFile = backupFile, backend = fakeBackend)
        assertTrue(managerAfterCrash.restoreBackupIfPresent())
        assertEquals(ProxySnapshot(enabled = true, server = "127.0.0.1:7900", overrideList = "localhost;192.168.*"), currentReg)
        assertFalse("恢复完成后备份文件应清理", backupFile.exists())
        assertFalse("无残留备份时重复调用应为无操作", managerAfterCrash.restoreBackupIfPresent())

        // 模拟备份文件损坏且当前注册表残留本机回环死代理时，应强制关闭系统代理兜底防断网
        currentReg = ProxySnapshot(enabled = true, server = "127.0.0.1:45679", overrideList = "localhost;<local>")
        backupFile.writeText("{corrupted-json", Charsets.UTF_8)
        assertTrue(managerAfterCrash.restoreBackupIfPresent())
        assertFalse("备份损坏且检测到回环代理时应关闭系统代理", currentReg.enabled)
        assertNull("备份损坏清理后 server 应清空", currentReg.server)
        assertFalse(backupFile.exists())
    }

    @Test
    fun `ChannelsSnifferProxy rejects upstream TLS certificate with mismatched hostname`() {
        val proxyCa = LocalCaAuthority(temp.newFolder("proxy-ca-mismatch"))
        val originCa = LocalCaAuthority(temp.newFolder("origin-ca-mismatch"))

        // 源站声称自己是 evil.example.com，但客户端请求的是 liveplay.myqcloud.com
        val originServer = (originCa.sslContextForHost("evil.example.com")
            .serverSocketFactory
            .createServerSocket(0, 8, InetAddress.getByName("127.0.0.1")) as SSLServerSocket)
        val originPort = originServer.localPort
        val serverThread = Thread {
            runCatching {
                originServer.accept().use { sock ->
                    runCatching { sock.inputStream.read() }
                }
            }
        }.apply { isDaemon = true; start() }

        val captured = CopyOnWriteArrayList<CapturedStream>()
        val (upstreamCtx, _) = trustManagerFor(originCa.caCertificate())
        val proxy = ChannelsSnifferProxy(
            caAuthority = proxyCa,
            upstreamSocketFactory = { _, port -> Socket("127.0.0.1", port) },
            upstreamSslSocketFactory = upstreamCtx.socketFactory,
            onCaptured = { captured.add(it) },
        )
        val proxyPort = proxy.start()

        try {
            val (clientCtx, clientTm) = trustManagerFor(proxyCa.caCertificate())
            val client = OkHttpClient.Builder()
                .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxyPort)))
                .sslSocketFactory(clientCtx.socketFactory, clientTm)
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()

            val req = Request.Builder()
                .url("https://liveplay.myqcloud.com:$originPort/finder/spoofed.flv")
                .build()
            val failed = runCatching { client.newCall(req).execute().use { it.code } }.isFailure
            assertTrue("上游证书域名不匹配时代理必须拒绝转发（开启 HTTPS 主机名校验）", failed)
            assertTrue("被拒绝的上游连接不得触发抓流捕获", captured.isEmpty())
        } finally {
            proxy.stop()
            runCatching { originServer.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun `ChannelsSnifferProxy in ALL_MEDIA scope captures HTTPS PNG image with Cookie and thumbnail bytes`() {
        val proxyCa = LocalCaAuthority(temp.newFolder("proxy-ca-img"))
        val originCa = LocalCaAuthority(temp.newFolder("origin-ca-img"))

        // 用 Skia 生成一张真实的 256x256 PNG（>1KB，确保通过像素埋点过滤并可缩放到 <=128px）
        val pngBytes = org.jetbrains.skia.Surface.makeRasterN32Premul(256, 256).use { surface ->
            val paint = org.jetbrains.skia.Paint().apply { color = 0xFF34C759.toInt() }
            surface.canvas.drawRect(org.jetbrains.skia.Rect.makeWH(256f, 256f), paint)
            val accent = org.jetbrains.skia.Paint().apply { color = 0xFF0A84FF.toInt() }
            for (i in 0 until 64) {
                surface.canvas.drawCircle((i * 19 % 256).toFloat(), (i * 37 % 256).toFloat(), 14f, accent)
            }
            surface.makeImageSnapshot().use { img ->
                img.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes
            }
        }
        assertTrue("生成的测试 PNG 应大于 1KB", pngBytes.size >= 1024)

        val originServer = (originCa.sslContextForHost("images.example.com")
            .serverSocketFactory
            .createServerSocket(0, 8, InetAddress.getByName("127.0.0.1")) as SSLServerSocket)
        val originPort = originServer.localPort
        val serverThread = Thread {
            runCatching {
                originServer.accept().use { sock ->
                    val input = sock.inputStream.bufferedReader(Charsets.ISO_8859_1)
                    while (true) {
                        val line = input.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val out = sock.outputStream
                    // 同时验证 103 Early Hints 临时响应头透传不中断后续 200 OK 响应
                    out.write(
                        ("HTTP/1.1 103 Early Hints\r\nLink: </style.css>; rel=preload; as=style\r\n\r\n" +
                            "HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: ${pngBytes.size}\r\nConnection: close\r\n\r\n")
                            .toByteArray(Charsets.ISO_8859_1),
                    )
                    out.write(pngBytes)
                    out.flush()
                }
            }
        }.apply { isDaemon = true; start() }

        val captured = CopyOnWriteArrayList<Pair<CapturedResource, ByteArray?>>()
        val capturedLatch = CountDownLatch(1)
        val (upstreamCtx, _) = trustManagerFor(originCa.caCertificate())
        val proxy = ChannelsSnifferProxy(
            caAuthority = proxyCa,
            captureScope = SnifferCaptureScope.ALL_MEDIA,
            upstreamSocketFactory = { _, port -> Socket("127.0.0.1", port) },
            upstreamSslSocketFactory = upstreamCtx.socketFactory,
            onResourceCaptured = { res, preview ->
                captured.add(res to preview)
                capturedLatch.countDown()
            },
        )
        val proxyPort = proxy.start()

        try {
            val (clientCtx, clientTm) = trustManagerFor(proxyCa.caCertificate())
            val client = OkHttpClient.Builder()
                .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxyPort)))
                .sslSocketFactory(clientCtx.socketFactory, clientTm)
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()

            val targetUrl = "https://images.example.com:$originPort/assets/hero_banner.png"
            val req = Request.Builder()
                .url(targetUrl)
                .header("Referer", "https://example.com/gallery")
                .header("Cookie", "sid=secret_cookie_123")
                .build()

            client.newCall(req).execute().use { resp ->
                assertEquals(200, resp.code)
                assertArrayEquals(pngBytes, resp.body!!.bytes())
            }

            assertTrue("应在图片响应转发完成后触发带内联缩略图字节的捕获回调", capturedLatch.await(3, TimeUnit.SECONDS))
            val (hit, preview) = captured.first()
            assertEquals(SnifferResourceKind.IMAGE, hit.kind)
            assertEquals("PNG", hit.formatBadge)
            assertEquals("hero_banner.png", hit.suggestedFilename)
            assertEquals(pngBytes.size.toLong(), hit.contentLength)
            assertEquals("https://example.com/gallery", hit.referer)
            assertEquals("sid=secret_cookie_123", hit.cookieHeader)
            assertNotNull("小于 2MB 的图片应直接附带内联预览字节（零二次请求）", preview)
            assertArrayEquals(pngBytes, preview)

            val thumb = ChannelsSnifferService.decodeThumbnailBitmap(preview!!)
            assertNotNull("缩略图应能正常解码", thumb)
            assertEquals(128, thumb!!.width)
            assertEquals(128, thumb.height)
        } finally {
            proxy.stop()
            runCatching { originServer.close() }
            serverThread.join(1000)
        }
    }
}
