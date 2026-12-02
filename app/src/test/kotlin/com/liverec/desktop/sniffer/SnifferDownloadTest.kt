package com.liverec.desktop.sniffer

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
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
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class SnifferDownloadTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `SnifferClassifier classifies all resource kinds, filters noise, and guards sensitive hosts`() {
        // 1. 全类型分类
        val flv = SnifferClassifier.classify("https://liveplay.myqcloud.com/finder/123.flv?sign=a", 200, "video/x-flv")
        assertEquals(ResourceClassification(SnifferResourceKind.LIVE, "HTTP-FLV", "flv"), flv)

        val hls = SnifferClassifier.classify("https://cdn.example.com/live/master.m3u8", 200, "application/vnd.apple.mpegurl")
        assertEquals(ResourceClassification(SnifferResourceKind.LIVE, "HLS", "m3u8"), hls)

        val mp4 = SnifferClassifier.classify("https://media.example.com/clips/vlog.mp4", 200, "video/mp4", contentLength = 5_000_000L)
        assertEquals(ResourceClassification(SnifferResourceKind.VIDEO, "MP4", "mp4"), mp4)

        val mp3 = SnifferClassifier.classify("https://music.example.com/track/song.mp3", 200, "audio/mpeg", contentLength = 3_200_000L)
        assertEquals(ResourceClassification(SnifferResourceKind.AUDIO, "MP3", "mp3"), mp3)

        val png = SnifferClassifier.classify("https://img.example.com/photo/poster.png", 200, "image/png", contentLength = 65_536L)
        assertEquals(ResourceClassification(SnifferResourceKind.IMAGE, "PNG", "png"), png)

        val pdf = SnifferClassifier.classify(
            url = "https://docs.example.com/download?id=42",
            statusCode = 200,
            contentType = "application/pdf",
            contentDisposition = "attachment; filename*=UTF-8''%E6%B5%8B%E8%AF%95%E6%8A%A5%E5%91%8A.pdf",
            contentLength = 128_000L,
        )
        assertEquals(ResourceClassification(SnifferResourceKind.FILE, "PDF", "pdf"), pdf)

        // 2. 噪点拦截（切片、前端脚本、SVG/ICO、小于 1KB 的像素埋点）
        assertNull(SnifferClassifier.classify("https://cdn.example.com/seg_01.ts", 200, "video/mp2t", contentLength = 100_000L))
        assertNull(SnifferClassifier.classify("https://cdn.example.com/app.js", 200, "application/javascript", contentLength = 50_000L))
        assertNull(SnifferClassifier.classify("https://cdn.example.com/logo.svg", 200, "image/svg+xml", contentLength = 8_000L))
        assertNull(SnifferClassifier.classify("https://cdn.example.com/favicon.ico", 200, "image/x-icon", contentLength = 4_096L))
        assertNull(SnifferClassifier.classify("https://cdn.example.com/pixel.gif", 200, "image/gif", contentLength = 43L))

        // 3. 仅视频号直播模式下只保留直播流
        assertNotNull(SnifferClassifier.classify("https://liveplay.myqcloud.com/a.flv", 200, "video/x-flv", scope = SnifferCaptureScope.CHANNELS_ONLY))
        assertNull(SnifferClassifier.classify("https://img.example.com/a.png", 200, "image/png", contentLength = 50_000L, scope = SnifferCaptureScope.CHANNELS_ONLY))
        assertNull(SnifferClassifier.classify("https://docs.example.com/a.pdf", 200, "application/pdf", contentLength = 50_000L, scope = SnifferCaptureScope.CHANNELS_ONLY))

        // 4. 全网资源模式依然硬跳过网银、支付、微信登录/聊天与核心开发平台
        assertTrue(SnifferClassifier.shouldMitmHost("images.example.com", SnifferCaptureScope.ALL_MEDIA))
        assertTrue(SnifferClassifier.shouldMitmHost("video.weibo.com", SnifferCaptureScope.ALL_MEDIA))
        val sensitiveHosts = listOf(
            "login.weixin.qq.com",
            "szshort.weixin.qq.com",
            "long.weixin.qq.com",
            "pay.weixin.qq.com",
            "alipay.com",
            "alipay.com.",
            "tenpay.com",
            "login.example.com",
            "auth.company.org",
            "icbc.com.cn",
            "ebank.spdb.com.cn",
            "bank.example.com",
            "github.com",
            "google.com",
            "apple.com",
            "microsoft.com",
            "router.local",
            "localhost",
            "localhost.",
            "127.0.0.1",
        )
        sensitiveHosts.forEach { host ->
            assertFalse("全网模式下绝不能解密敏感域名：$host", SnifferClassifier.shouldMitmHost(host, SnifferCaptureScope.ALL_MEDIA))
        }
        // bodyless 204 不应触发捕获
        assertNull(SnifferClassifier.classify("https://img.example.com/a.png", 204, "image/png", contentLength = 4096L))
    }

    @Test
    fun `SnifferClassifier derives safe UTF-8 filenames, guards Windows reserved names, and redacts cookies in toString`() {
        val pdfClass = ResourceClassification(SnifferResourceKind.FILE, "PDF", "pdf")
        val utf8Name = SnifferClassifier.deriveFilename(
            url = "https://docs.example.com/dl?id=1",
            contentDisposition = "attachment; filename*=UTF-8''%E8%A5%BF%E7%93%9C+C%2B%2B%E6%89%8B%E5%86%8C.pdf",
            classification = pdfClass,
        )
        assertEquals("西瓜+C++手册.pdf", utf8Name)

        // Windows 保留设备名必须加下划线前缀防落盘失败
        val conName = SnifferClassifier.deriveFilename("https://cdn.example.com/CON.pdf", null, pdfClass)
        assertEquals("_CON.pdf", conName)
        val comName = SnifferClassifier.deriveFilename("https://cdn.example.com/COM1.part.pdf", null, pdfClass)
        assertEquals("_COM1.part.pdf", comName)
        val (splitBase, splitExt) = SnifferDownloadManager.splitBaseAndDotExt("nul.png", "png")
        assertEquals("_nul", splitBase)
        assertEquals(".png", splitExt)

        // 路径穿越字符必须被清理，绝不包含斜杠或反斜杠
        val safeTraversal = SnifferClassifier.deriveFilename(
            url = "https://cdn.example.com/dl",
            contentDisposition = "attachment; filename=\"../../etc/passwd.pdf\"",
            classification = pdfClass,
        )
        assertFalse(safeTraversal.contains('/'))
        assertFalse(safeTraversal.contains('\\'))
        assertTrue(safeTraversal.endsWith(".pdf"))

        // 通用文件名自动生成中文时间戳名
        val liveClass = ResourceClassification(SnifferResourceKind.LIVE, "HTTP-FLV", "flv")
        val genericLive = SnifferClassifier.deriveFilename("https://live.example.com/index.flv", null, liveClass, timestampMillis = 1700000000000L)
        assertTrue(genericLive.startsWith("直播录制_") && genericLive.endsWith(".mp4"))

        // 体积筛选规则：过滤小图，但不隐藏直播流（contentLength = -1），且 toString 绝不泄露 Cookie
        val tinyImg = CapturedResource("1", "https://img.example.com/icon.png", "img.example.com", SnifferResourceKind.IMAGE, "PNG", "png", "image/png", 5 * 1024L, "icon.png", cookieHeader = "secret=12345")
        assertFalse("toString 必须脱敏 Cookie", tinyImg.toString().contains("secret=12345"))
        assertTrue(tinyImg.toString().contains("<redacted>"))
        val bigImg = CapturedResource("2", "https://img.example.com/hero.png", "img.example.com", SnifferResourceKind.IMAGE, "PNG", "png", "image/png", 80 * 1024L, "hero.png")
        val live = CapturedResource("3", "https://live.example.com/stream.flv", "live.example.com", SnifferResourceKind.LIVE, "HTTP-FLV", "flv", "video/x-flv", -1L, "直播录制.mp4")

        assertFalse(SnifferClassifier.matchesFilter(tinyImg, null, SnifferSizeFilter.KB_20, ""))
        assertTrue(SnifferClassifier.matchesFilter(bigImg, null, SnifferSizeFilter.KB_20, ""))
        assertTrue(SnifferClassifier.matchesFilter(live, null, SnifferSizeFilter.MB_1, ""))
        assertTrue(SnifferClassifier.matchesFilter(bigImg, SnifferResourceKind.IMAGE, SnifferSizeFilter.KB_20, "hero"))
        assertFalse(SnifferClassifier.matchesFilter(bigImg, SnifferResourceKind.VIDEO, SnifferSizeFilter.ANY, ""))
    }

    @Test
    fun `SnifferDownloadManager downloads HTTP resource with anti-hotlink headers and unique collision naming`() = runBlocking {
        val payload = ByteArray(48 * 1024) { (it % 251).toByte() }
        val seenHeaders = CopyOnWriteArrayList<Map<String, String>>()

        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val serverThread = Thread {
            repeat(2) {
                runCatching {
                    server.accept().use { sock ->
                        val reader = sock.inputStream.bufferedReader(Charsets.ISO_8859_1)
                        val headers = LinkedHashMap<String, String>()
                        reader.readLine() // request line
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            val idx = line.indexOf(':')
                            if (idx > 0) {
                                headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                            }
                        }
                        seenHeaders.add(headers)
                        val out = sock.outputStream
                        out.write(
                            ("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n")
                                .toByteArray(Charsets.ISO_8859_1),
                        )
                        out.write(payload)
                        out.flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        val outRoot = temp.newFolder("sniffer-out")
        val manager = SnifferDownloadManager(
            httpClient = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).build(),
            defaultBaseDirProvider = { outRoot },
            maxConcurrent = 2,
        )

        try {
            val res = CapturedResource(
                id = "img-1",
                url = "http://127.0.0.1:${server.localPort}/gallery/poster.png",
                host = "127.0.0.1",
                kind = SnifferResourceKind.IMAGE,
                formatBadge = "PNG",
                extension = "png",
                contentType = "image/png",
                contentLength = payload.size.toLong(),
                suggestedFilename = "poster.png",
                referer = "https://gallery.example.com/album/1",
                userAgent = "MeloCapTestUA/1.0",
                cookieHeader = "token=secret_mem_only",
            )

            // 第一次下载 -> 图片/poster.png
            val id1 = manager.enqueue(res)
            val task1 = awaitFinished(manager, id1)
            assertEquals(SnifferDownloadPhase.COMPLETED, task1.phase)
            assertNotNull(task1.outputFile)
            assertEquals("poster.png", task1.outputFile!!.name)
            assertEquals("图片", task1.outputFile!!.parentFile.name)
            assertArrayEquals(payload, task1.outputFile!!.readBytes())

            // 第二次下载同名文件 -> 自动重命名为 poster_2.png 不覆盖原文件
            val id2 = manager.enqueue(res.copy(id = "img-2"))
            val task2 = awaitFinished(manager, id2)
            assertEquals(SnifferDownloadPhase.COMPLETED, task2.phase)
            assertEquals("poster_2.png", task2.outputFile!!.name)
            assertTrue(task1.outputFile!!.isFile)
            assertArrayEquals(payload, task2.outputFile!!.readBytes())

            // 验证防盗链请求头与内存 Cookie 均被正确携带
            assertTrue(seenHeaders.isNotEmpty())
            val firstReqHeaders = seenHeaders.first()
            assertEquals("https://gallery.example.com/album/1", firstReqHeaders["referer"])
            assertEquals("MeloCapTestUA/1.0", firstReqHeaders["user-agent"])
            assertEquals("token=secret_mem_only", firstReqHeaders["cookie"])
        } finally {
            manager.cancelAll()
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun `SnifferDownloadManager probeUrl falls back from 405 HEAD to Range GET and rejects 404`() = runBlocking {
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val serverThread = Thread {
            repeat(3) {
                runCatching {
                    server.accept().use { sock ->
                        val reader = sock.inputStream.bufferedReader(Charsets.ISO_8859_1)
                        val reqLine = reader.readLine().orEmpty()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val out = sock.outputStream
                        val resp = when {
                            reqLine.startsWith("HEAD /file.pdf") ->
                                "HTTP/1.1 405 Method Not Allowed\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            reqLine.startsWith("GET /file.pdf") ->
                                "HTTP/1.1 206 Partial Content\r\nContent-Type: application/pdf\r\nContent-Range: bytes 0-0/1048576\r\nContent-Disposition: attachment; filename=\"manual.pdf\"\r\nContent-Length: 1\r\nConnection: close\r\n\r\n%"
                            else ->
                                "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        }
                        out.write(resp.toByteArray(Charsets.ISO_8859_1))
                        out.flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        val manager = SnifferDownloadManager(
            httpClient = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).build(),
            defaultBaseDirProvider = { temp.newFolder("probe-out") },
        )

        try {
            val (probed, msg) = manager.probeUrl("http://127.0.0.1:${server.localPort}/file.pdf")
            assertNotNull("HEAD 405 后应自动回退 Range GET 并成功探测：$msg", probed)
            assertEquals(SnifferResourceKind.FILE, probed!!.kind)
            assertEquals("PDF", probed.formatBadge)
            assertEquals("manual.pdf", probed.suggestedFilename)
            assertEquals(1_048_576L, probed.contentLength)

            val (missing, errMsg) = manager.probeUrl("http://127.0.0.1:${server.localPort}/missing.mp4")
            assertNull(missing)
            assertTrue("404 应返回明确错误提示：$errMsg", errMsg.contains("404"))
        } finally {
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun `SnifferDownloadManager cancel aborts in-flight HTTP download and cleans tmp file`() = runBlocking {
        val startedLatch = CountDownLatch(1)
        val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val serverThread = Thread {
            runCatching {
                server.accept().use { sock ->
                    val reader = sock.inputStream.bufferedReader(Charsets.ISO_8859_1)
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val out = sock.outputStream
                    out.write(
                        ("HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nContent-Length: 10485760\r\nConnection: close\r\n\r\n")
                            .toByteArray(Charsets.ISO_8859_1),
                    )
                    out.write(ByteArray(4096))
                    out.flush()
                    startedLatch.countDown()
                    Thread.sleep(10_000L)
                }
            }
        }.apply { isDaemon = true; start() }

        val outRoot = temp.newFolder("cancel-out")
        val manager = SnifferDownloadManager(
            httpClient = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build(),
            defaultBaseDirProvider = { outRoot },
        )

        try {
            val res = CapturedResource(
                id = "slow-1",
                url = "http://127.0.0.1:${server.localPort}/big.mp4",
                host = "127.0.0.1",
                kind = SnifferResourceKind.VIDEO,
                formatBadge = "MP4",
                extension = "mp4",
                contentType = "video/mp4",
                contentLength = 10_485_760L,
                suggestedFilename = "big.mp4",
            )
            val id = manager.enqueue(res)
            assertTrue("应开始接收服务端响应数据", startedLatch.await(3, TimeUnit.SECONDS))
            delay(150L)
            manager.cancel(id)

            val finished = awaitFinished(manager, id)
            assertEquals(SnifferDownloadPhase.CANCELLED, finished.phase)

            // 稍等 finally 清理临时文件
            delay(200L)
            val leftoverTmp = outRoot.walkTopDown().filter { it.isFile && it.name.endsWith(".tmp") }.toList()
            assertTrue("取消下载后不得残留 .tmp 临时文件，实际：$leftoverTmp", leftoverTmp.isEmpty())
        } finally {
            manager.cancelAll()
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun `buildFfmpegLiveArgs sanitizes headers and uses fragmented mp4 for safe stop`() {
        val args = SnifferDownloadManager.buildFfmpegLiveArgs(
            targetUrl = "https://liveplay.myqcloud.com/finder/test.flv",
            outputPath = "D:/sniffer/.tmp.mp4.tmp",
            referer = "https://channels.weixin.qq.com/\r\nX-Injected: evil\u0000中文",
            userAgent = "TestUA\nLine2",
        )
        val headersIdx = args.indexOf("-headers")
        assertTrue("应生成 -headers 参数", headersIdx >= 0)
        val headerVal = args[headersIdx + 1]
        assertTrue(headerVal.contains("Referer: https://channels.weixin.qq.com/X-Injected: evil\r\n"))
        assertTrue(headerVal.contains("User-Agent: TestUALine2\r\n"))
        assertFalse("不应注入独立新头行", headerVal.contains("\r\nX-Injected:"))
        assertFalse("不应保留 NUL 或非 ASCII 字节", headerVal.contains('\u0000') || headerVal.contains('中'))
        assertTrue(args.contains("-c") && args.contains("copy"))
        assertTrue(args.contains("-f") && args.contains("mp4"))
        assertTrue(args.contains("+frag_keyframe+empty_moov+default_base_moof"))
    }

    @Test
    fun `SnifferDownloadManager strips Cookie on cross-origin redirect and preserves active tasks on trim`() = runBlocking {
        val targetHeaders = AtomicReference<Map<String, String>>(emptyMap())
        val payload = "REDIRECTED-PAYLOAD-OK".toByteArray(Charsets.UTF_8)

        val cdnServer = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val originServer = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val cdnThread = Thread {
            runCatching {
                cdnServer.accept().use { sock ->
                    val reader = sock.inputStream.bufferedReader(Charsets.ISO_8859_1)
                    val headers = LinkedHashMap<String, String>()
                    reader.readLine()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        val idx = line.indexOf(':')
                        if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                    }
                    targetHeaders.set(headers)
                    sock.outputStream.write(
                        ("HTTP/1.1 200 OK\r\nContent-Type: application/pdf\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n")
                            .toByteArray(Charsets.ISO_8859_1),
                    )
                    sock.outputStream.write(payload)
                    sock.outputStream.flush()
                }
            }
        }.apply { isDaemon = true; start() }

        val originThread = Thread {
            runCatching {
                originServer.accept().use { sock ->
                    val reader = sock.inputStream.bufferedReader(Charsets.ISO_8859_1)
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val loc = "http://127.0.0.1:${cdnServer.localPort}/cdn/doc.pdf"
                    sock.outputStream.write(
                        ("HTTP/1.1 302 Found\r\nLocation: $loc\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                            .toByteArray(Charsets.ISO_8859_1),
                    )
                    sock.outputStream.flush()
                }
            }
        }.apply { isDaemon = true; start() }

        val outRoot = temp.newFolder("redirect-out")
        val manager = SnifferDownloadManager(
            httpClient = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).build(),
            defaultBaseDirProvider = { outRoot },
        )
        try {
            val res = CapturedResource(
                id = "redir-1",
                url = "http://127.0.0.1:${originServer.localPort}/start.pdf",
                host = "127.0.0.1",
                kind = SnifferResourceKind.FILE,
                formatBadge = "PDF",
                extension = "pdf",
                contentType = "application/pdf",
                contentLength = payload.size.toLong(),
                suggestedFilename = "doc.pdf",
                cookieHeader = "session=super_secret_cookie",
            )
            val id = manager.enqueue(res)
            val finished = awaitFinished(manager, id)
            assertEquals(SnifferDownloadPhase.COMPLETED, finished.phase)
            assertArrayEquals(payload, finished.outputFile!!.readBytes())
            assertNull("跨源（不同端口）302 重定向必须剥离 Cookie 头", targetHeaders.get()["cookie"])

            // 历史裁剪不能淘汰仍在排队/下载中的活跃任务
            val dummyRes = res.copy(id = "r")
            val existing = (1..5).map { i ->
                SnifferDownloadTask("done-$i", dummyRes, outRoot, "d$i.pdf", phase = SnifferDownloadPhase.COMPLETED)
            } + SnifferDownloadTask("live-running", dummyRes, outRoot, "live.mp4", phase = SnifferDownloadPhase.RUNNING)
            val trimmed = SnifferDownloadManager.appendAndTrimTasks(
                existing = existing,
                newTask = SnifferDownloadTask("new-q", dummyRes, outRoot, "new.pdf", phase = SnifferDownloadPhase.QUEUED),
                maxFinished = 2,
            )
            assertTrue("活跃 RUNNING 任务绝不能被历史上限裁剪淘汰", trimmed.any { it.id == "live-running" })
            assertTrue("新 QUEUED 任务必须保留", trimmed.any { it.id == "new-q" })
            assertEquals("已完成历史应裁剪至 maxFinished=2", 2, trimmed.count { it.phase == SnifferDownloadPhase.COMPLETED })
        } finally {
            manager.cancelAll()
            runCatching { originServer.close() }
            runCatching { cdnServer.close() }
            originThread.join(1000)
            cdnThread.join(1000)
        }
    }

    private suspend fun awaitFinished(manager: SnifferDownloadManager, taskId: String): SnifferDownloadTask {
        val deadline = System.currentTimeMillis() + 8_000L
        val last = AtomicReference<SnifferDownloadTask?>()
        while (System.currentTimeMillis() < deadline) {
            val t = manager.tasks.value.firstOrNull { it.id == taskId }
            last.set(t)
            if (t != null && t.phase !in setOf(SnifferDownloadPhase.QUEUED, SnifferDownloadPhase.RUNNING)) {
                return t
            }
            delay(40L)
        }
        throw AssertionError("下载任务超时未结束：${last.get()}")
    }
}
