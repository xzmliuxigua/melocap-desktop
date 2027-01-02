package com.liverec.desktop.sniffer

import com.liverec.desktop.ui.components.localizeSnifferSortMode
import com.liverec.desktop.ui.components.resolveSnifferEffectiveSize
import com.liverec.desktop.ui.i18n.AppLanguage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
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
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageOutputStream
import kotlin.concurrent.thread

class SnifferSortAndOptimizationTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun sampleResource(
        id: String,
        kind: SnifferResourceKind = SnifferResourceKind.IMAGE,
        size: Long = -1L,
        badge: String = "PNG",
        url: String = "https://cdn.example.com/$id.png",
        capturedAt: Long = 1_000L,
    ) = CapturedResource(
        id = id,
        url = url,
        host = "cdn.example.com",
        kind = kind,
        formatBadge = badge,
        extension = "png",
        contentType = if (kind == SnifferResourceKind.LIVE) "application/vnd.apple.mpegurl" else "image/png",
        contentLength = size,
        suggestedFilename = "$id.png",
        capturedAtMillis = capturedAt,
    )

    @Test
    fun `sortResources supports DEFAULT, SIZE_DESC and SIZE_ASC with unknown sizes and LIVE streams sunk to bottom`() {
        val live = sampleResource("live", kind = SnifferResourceKind.LIVE, size = 999_999L, badge = "HLS", url = "https://live.example.com/a.m3u8")
        val unknown = sampleResource("unknown", kind = SnifferResourceKind.VIDEO, size = -1L, badge = "MP4")
        val zero = sampleResource("zero", kind = SnifferResourceKind.IMAGE, size = 0L, badge = "PNG")
        val small = sampleResource("small", kind = SnifferResourceKind.IMAGE, size = 30_000L, badge = "PNG")
        val mediumA = sampleResource("mediumA", kind = SnifferResourceKind.AUDIO, size = 200_000L, badge = "MP3")
        val mediumB = sampleResource("mediumB", kind = SnifferResourceKind.FILE, size = 200_000L, badge = "PDF")
        val large = sampleResource("large", kind = SnifferResourceKind.VIDEO, size = 5_000_000L, badge = "MP4")

        val input = listOf(live, unknown, small, mediumA, large, zero, mediumB)

        // DEFAULT 保持原顺序
        assertEquals(
            listOf("live", "unknown", "small", "mediumA", "large", "zero", "mediumB"),
            SnifferClassifier.sortResources(input, SnifferSortMode.DEFAULT).map { it.id },
        )

        // SIZE_DESC：已知非直播从大到小（同大小保序） -> 未知大小 -> 直播流
        assertEquals(
            listOf("large", "mediumA", "mediumB", "small", "unknown", "zero", "live"),
            SnifferClassifier.sortResources(input, SnifferSortMode.SIZE_DESC).map { it.id },
        )

        // SIZE_ASC：已知非直播从小到大（未知大小绝不排在最前） -> 未知大小 -> 直播流
        assertEquals(
            listOf("small", "mediumA", "mediumB", "large", "unknown", "zero", "live"),
            SnifferClassifier.sortResources(input, SnifferSortMode.SIZE_ASC).map { it.id },
        )
    }

    @Test
    fun `resolveSnifferEffectiveSize falls back to completed download size and always returns -1 for LIVE`() {
        val unknownVideo = sampleResource("v1", kind = SnifferResourceKind.VIDEO, size = -1L, badge = "MP4")
        val liveStream = sampleResource("l1", kind = SnifferResourceKind.LIVE, size = 4096L, badge = "HLS")
        val outFile = temp.newFile("done.mp4").apply { writeBytes(ByteArray(12_345)) }

        val completedTask = SnifferDownloadTask(
            id = "t1",
            resource = unknownVideo,
            outputDir = outFile.parentFile,
            targetFileName = outFile.name,
            phase = SnifferDownloadPhase.COMPLETED,
            downloadedBytes = 12_345L,
            totalBytes = 12_345L,
            outputFile = outFile,
        )
        assertEquals(12_345L, resolveSnifferEffectiveSize(unknownVideo, completedTask))
        assertEquals(-1L, resolveSnifferEffectiveSize(liveStream, completedTask))

        val unknownList = listOf(
            sampleResource("small", kind = SnifferResourceKind.IMAGE, size = 5_000L),
            unknownVideo,
        )
        val sorted = SnifferClassifier.sortResources(unknownList, SnifferSortMode.SIZE_DESC) { res ->
            resolveSnifferEffectiveSize(res, if (res.id == "v1") completedTask else null)
        }
        assertEquals(listOf("v1", "small"), sorted.map { it.id })
    }

    @Test
    fun `insertWithCap evicts oldest images first to protect videos and deduplicates HLS variant with live capture`() {
        var list = emptyList<CapturedResource>()
        val mainVideo = sampleResource("main-video", kind = SnifferResourceKind.VIDEO, size = 50_000_000L, badge = "1080P·合流")
        list = SnifferClassifier.insertWithCap(list, mainVideo, maxCount = 4) { a, b -> a.mergeWebCapture(b) }
        for (i in 1..5) {
            val img = sampleResource("img-$i", kind = SnifferResourceKind.IMAGE, size = 80_000L)
            list = SnifferClassifier.insertWithCap(list, img, maxCount = 4) { a, b -> a.mergeWebCapture(b) }
        }
        assertEquals(4, list.size)
        assertTrue("图片瀑布流不得挤掉主视频：$list", list.any { it.id == "main-video" })
        assertFalse("最旧图片应被优先淘汰", list.any { it.id == "img-1" || it.id == "img-2" })

        // 满额全为非图片资源时，新到 IMAGE 不得挤掉已有视频
        val fullVideos = listOf(
            sampleResource("v1", kind = SnifferResourceKind.VIDEO, size = 10_000_000L, badge = "MP4"),
            sampleResource("v2", kind = SnifferResourceKind.VIDEO, size = 20_000_000L, badge = "MP4"),
        )
        val afterIncomingImage = SnifferClassifier.insertWithCap(
            fullVideos,
            sampleResource("late-img", kind = SnifferResourceKind.IMAGE, size = 50_000L),
            maxCount = 2,
        ) { a, b -> a.mergeWebCapture(b) }
        assertEquals(listOf("v1", "v2"), afterIncomingImage.map { it.id })

        // ABR HLS 场景：同路径不同 query 的变体与播放切换合并后，dedupKey 必须始终保持唯一（绝不引发 LazyColumn 崩溃）
        val variant1080 = sampleResource(
            id = "v1080",
            kind = SnifferResourceKind.LIVE,
            size = -1L,
            badge = "1080P·HLS",
            url = "https://cdn.example.com/live/play.m3u8?q=1080",
        ).copy(qualityHeight = 1080, bandwidth = 4_000_000L)
        val raw720 = sampleResource(
            id = "r720",
            kind = SnifferResourceKind.LIVE,
            size = 380L,
            badge = "HLS",
            url = "https://cdn.example.com/live/play.m3u8?q=720",
        )
        val raw1080 = sampleResource(
            id = "r1080",
            kind = SnifferResourceKind.LIVE,
            size = 420L,
            badge = "HLS",
            url = "https://cdn.example.com/live/play.m3u8?q=1080",
        )
        var abrList = SnifferClassifier.insertWithCap(emptyList(), variant1080, maxCount = 10) { a, b -> a.mergeWebCapture(b) }
        abrList = SnifferClassifier.insertWithCap(abrList, raw720, maxCount = 10) { a, b -> a.mergeWebCapture(b) }
        abrList = SnifferClassifier.insertWithCap(abrList, raw1080, maxCount = 10) { a, b -> a.mergeWebCapture(b) }
        abrList = SnifferClassifier.insertWithCap(abrList, variant1080, maxCount = 10) { a, b -> a.mergeWebCapture(b) }
        assertEquals(
            "ABR HLS 合并后 dedupKey 必须严格唯一：$abrList",
            abrList.size,
            abrList.map { it.dedupKey }.toSet().size,
        )
        assertTrue(abrList.all { it.contentLength == -1L })

        // 同 URL 的 HLS 播放捕获与多码率变体应合并去重，且不保留几百字节清单文本长度
        val rawHls = sampleResource(
            id = "raw-hls",
            kind = SnifferResourceKind.LIVE,
            size = 512L,
            badge = "HLS",
            url = "https://cdn.example.com/live/hd.m3u8?token=abc",
        )
        val variantHls = sampleResource(
            id = "variant-hls",
            kind = SnifferResourceKind.LIVE,
            size = -1L,
            badge = "1080P·HLS",
            url = "https://cdn.example.com/live/hd.m3u8?token=abc",
        ).copy(qualityHeight = 1080, bandwidth = 4_000_000L)
        var hlsList = SnifferClassifier.insertWithCap(emptyList(), rawHls, maxCount = 10) { a, b -> a.mergeWebCapture(b) }
        hlsList = SnifferClassifier.insertWithCap(hlsList, variantHls, maxCount = 10) { a, b -> a.mergeWebCapture(b) }
        assertEquals(1, hlsList.size)
        assertEquals("1080P·HLS", hlsList.single().formatBadge)
        assertEquals(-1L, hlsList.single().contentLength)
    }

    @Test
    fun `mergeProxyCapture keeps larger full size instead of letting smaller 206 chunk overwrite it`() {
        val full = sampleResource("vid", kind = SnifferResourceKind.VIDEO, size = 10_000_000L, badge = "MP4")
        val partialChunk = full.copy(id = "vid-2", contentLength = 65_536L)
        val merged = full.mergeProxyCapture(partialChunk)
        assertEquals(10_000_000L, merged.contentLength)
        assertEquals("vid", merged.id)
    }

    @Test
    fun `Bilibili and Xiaohongshu zero sizes normalize to unknown and Bilibili audio gets estimated size`() {
        val biliDashJson = JSONObject().put(
            "data",
            JSONObject().put(
                "dash",
                JSONObject()
                    .put("duration", 100)
                    .put(
                        "video",
                        JSONArray().put(
                            JSONObject()
                                .put("id", 80)
                                .put("height", 1080)
                                .put("bandwidth", 2_000_000)
                                .put("codecs", "avc1")
                                .put("base_url", "https://cdn.example/v80.m4s"),
                        ),
                    )
                    .put(
                        "audio",
                        JSONArray().put(
                            JSONObject()
                                .put("id", 30280)
                                .put("bandwidth", 160_000)
                                .put("codecs", "mp4a")
                                .put("base_url", "https://cdn.example/a30280.m4s"),
                        ),
                    ),
            ),
        ).toString()
        val biliResult = WebPageDashExtractor.parseBilibiliPlayInfoJson(
            biliDashJson, "https://www.bilibili.com/video/BV1x", "测试", "TestUA",
        )
        val audio = biliResult.resources.single { it.kind == SnifferResourceKind.AUDIO }
        assertEquals(2_000_000L, audio.contentLength)
        assertEquals(160_000L, audio.bandwidth)

        // size=0 不应被归一化为 0L 导致被体积过滤器误藏
        val durlZero = """{"data":{"quality":80,"durl":[{"url":"https://cdn.example/v.flv","size":0}]}}"""
        val durlRes = WebPageDashExtractor.parseBilibiliPlayInfoJson(
            durlZero, "https://www.bilibili.com/video/BV1x", "测试", "TestUA",
        ).resources.single()
        assertEquals(-1L, durlRes.contentLength)
        assertTrue(SnifferClassifier.matchesFilter(durlRes, null, SnifferSizeFilter.MB_1, ""))

        val xhsZero = JSONObject()
            .put("href", "https://www.xiaohongshu.com/explore/1")
            .put("title", "笔记")
            .put(
                "xiaohongshuStreams",
                JSONArray().put(
                    JSONObject().put(
                        "h264",
                        JSONArray().put(
                            JSONObject()
                                .put("height", 1080)
                                .put("size", 0)
                                .put("masterUrl", "https://cdn.example/xhs.mp4"),
                        ),
                    ),
                ),
            )
        val xhsRes = WebPageDashExtractor.parseStructuredMedia(xhsZero, "https://www.xiaohongshu.com/explore/1", "TestUA")
            .resources.single()
        assertEquals(-1L, xhsRes.contentLength)
        assertTrue(SnifferClassifier.matchesFilter(xhsRes, null, SnifferSizeFilter.MB_1, ""))
    }

    @Test(timeout = 10_000)
    fun `SnifferSizeProber falls back from 200-without-CL to Range GET, skips Range on 404, and sums companion audio`() = runBlocking {
        val requests = CopyOnWriteArrayList<String>()
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val worker = thread(isDaemon = true, name = "sniffer-size-prober-test") {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                runCatching {
                    sock.use { s ->
                        s.soTimeout = 3_000
                        val reader = s.inputStream.bufferedReader(Charsets.ISO_8859_1)
                        val reqLine = reader.readLine() ?: return@use
                        val parts = reqLine.split(' ')
                        val method = parts[0]
                        val path = parts[1]
                        var range: String? = null
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Range:", ignoreCase = true)) {
                                range = line.substringAfter(':').trim()
                            }
                        }
                        requests.add("$method $path${range?.let { " [$it]" }.orEmpty()}")
                        val resp = when {
                            path == "/head-ok.mp4" && method == "HEAD" ->
                                "HTTP/1.1 200 OK\r\nContent-Length: 409600\r\nConnection: close\r\n\r\n"
                            path == "/no-cl.mp4" && method == "HEAD" ->
                                "HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nConnection: close\r\n\r\n"
                            path == "/no-cl.mp4" && method == "GET" && range == "bytes=0-0" ->
                                "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 0-0/1048576\r\nContent-Length: 1\r\nConnection: close\r\n\r\nx"
                            path == "/audio.m4a" && method == "HEAD" ->
                                "HTTP/1.1 200 OK\r\nContent-Length: 204800\r\nConnection: close\r\n\r\n"
                            path == "/gone.mp4" ->
                                "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            else ->
                                "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        }
                        s.outputStream.write(resp.toByteArray(Charsets.ISO_8859_1))
                        s.outputStream.flush()
                    }
                }
            }
        }

        try {
            val port = server.localPort
            val prober = SnifferSizeProber(allowLoopbackForTest = true)

            assertEquals(409_600L, prober.probeContentLength(SnifferRequestContext("http://127.0.0.1:$port/head-ok.mp4")))
            assertEquals(1_048_576L, prober.probeContentLength(SnifferRequestContext("http://127.0.0.1:$port/no-cl.mp4")))
            assertEquals(-1L, prober.probeContentLength(SnifferRequestContext("http://127.0.0.1:$port/gone.mp4")))
            assertFalse("404 不应再补发 Range GET", requests.any { it.startsWith("GET /gone.mp4") })

            val dash = sampleResource(
                id = "dash",
                kind = SnifferResourceKind.VIDEO,
                size = -1L,
                badge = "1080P·合流",
                url = "http://127.0.0.1:$port/no-cl.mp4",
            ).copy(companionAudioUrl = "http://127.0.0.1:$port/audio.m4a")
            assertEquals(1_048_576L + 204_800L, prober.probeResourceSize(dash))

            // SnifferDownloadManager.probeUrl 也在 HEAD 200 缺 Content-Length 时回退 Range GET
            val manager = SnifferDownloadManager(defaultBaseDirProvider = { temp.newFolder("probe-dl") })
            val (probed, _) = manager.probeUrl("http://127.0.0.1:$port/no-cl.mp4")
            assertNotNull(probed)
            assertEquals(1_048_576L, probed!!.contentLength)

            // 协调器正常回写，且 reset 后可取消旧批次并允许新代际重探同一 URL
            val resolved = CopyOnWriteArrayList<Pair<String, Long>>()
            val gen = AtomicLong(1L)
            val probeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val coordinator = SnifferSizeProbeCoordinator(
                    scope = probeScope,
                    prober = prober,
                    currentGeneration = { gen.get() },
                    isShuttingDown = { false },
                    onSizeResolved = { k, bytes -> resolved.add(k to bytes) },
                )
                val target = sampleResource("p1", SnifferResourceKind.VIDEO, -1L, "MP4", "http://127.0.0.1:$port/head-ok.mp4")
                coordinator.enqueueIfNeeded(target, generation = 1L)
                coordinator.enqueueIfNeeded(target, generation = 1L) // 去重
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4)
                while (resolved.isEmpty() && System.nanoTime() < deadline) delay(20L)
                assertEquals(listOf(target.dedupKey to 409_600L), resolved.toList())

                // 模拟清空/重抓：代际前进并 reset 后，过期代际结果被丢弃且同一 URL 可重新触发探测
                resolved.clear()
                gen.incrementAndGet()
                coordinator.reset()
                coordinator.enqueueIfNeeded(target, generation = 1L) // 过期代际不应回写
                delay(150L)
                assertTrue("过期代际探测不得回写：$resolved", resolved.isEmpty())

                coordinator.reset()
                coordinator.enqueueIfNeeded(target, generation = 2L) // 新代际允许重新探测
                val deadline2 = System.nanoTime() + TimeUnit.SECONDS.toNanos(4)
                while (resolved.isEmpty() && System.nanoTime() < deadline2) delay(20L)
                assertEquals(listOf(target.dedupKey to 409_600L), resolved.toList())
            } finally {
                probeScope.cancel()
            }
        } finally {
            runCatching { server.close() }
            worker.join(2_000)
        }
    }

    @Test(timeout = 10_000)
    fun `WebPageCookieCache prefetches same-origin URLs in one batch and coalesces concurrent single lookups`() = runBlocking {
        val batchCalls = AtomicInteger(0)
        val singleCalls = AtomicInteger(0)
        val releaseSingle = CompletableDeferred<Unit>()
        val cache = WebPageCookieCache(isSessionActive = { true }) { _, _ ->
            singleCalls.incrementAndGet()
            releaseSingle.await()
            JSONArray().put(
                JSONObject().put("name", "sid").put("value", "coalesced").put("path", "/").put("expires", -1.0),
            )
        }

        val urls = listOf(
            "https://img.example.com/a/1.jpg",
            "https://img.example.com/a/2.jpg",
            "https://img.example.com/b/3.jpg",
        )
        cache.prefetch("s1", urls) { _, chunk ->
            batchCalls.incrementAndGet()
            assertEquals(3, chunk.size)
            JSONArray()
                .put(JSONObject().put("name", "a").put("value", "1").put("path", "/a").put("expires", -1.0))
                .put(JSONObject().put("name", "b").put("value", "2").put("path", "/b").put("expires", -1.0))
        }
        assertEquals(1, batchCalls.get())
        assertEquals("a=1", cache.header("s1", "https://img.example.com/a/1.jpg"))
        assertEquals("a=1", cache.header("s1", "https://img.example.com/a/2.jpg"))
        assertEquals("b=2", cache.header("s1", "https://img.example.com/b/3.jpg"))
        assertEquals(0, singleCalls.get())

        // 并发查询同一未缓存 URL 仅触发一次底层 fetchCookies
        val jobs = List(5) {
            async { cache.header("s1", "https://other.example.com/file.mp4") }
        }
        delay(50L)
        releaseSingle.complete(Unit)
        val results = jobs.awaitAll()
        assertEquals(List(5) { "sid=coalesced" }, results)
        assertEquals(1, singleCalls.get())

        // 领跑协程被单独取消时，等待中的同源协程必须自动重试而非误返 null
        val ownerStarted = CompletableDeferred<Unit>()
        val retryCalls = AtomicInteger(0)
        val retryCache = WebPageCookieCache(isSessionActive = { true }) { _, _ ->
            if (retryCalls.incrementAndGet() == 1) {
                ownerStarted.complete(Unit)
                delay(10_000L)
            }
            JSONArray().put(
                JSONObject().put("name", "sid").put("value", "recovered").put("path", "/").put("expires", -1.0),
            )
        }
        val leadJob = async { retryCache.header("s1", "https://retry.example.com/a.mp4") }
        ownerStarted.await()
        val waiterJob = async { retryCache.header("s1", "https://retry.example.com/a.mp4") }
        delay(40L)
        leadJob.cancel()
        assertEquals("sid=recovered", waiterJob.await())
        assertEquals(2, retryCalls.get())
    }

    @Test(timeout = 10_000)
    fun `SnifferDashMuxer downloads video and companion audio tracks concurrently`() = runBlocking {
        Assume.assumeTrue(
            "Fake FFmpeg batch file requires Windows",
            System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true),
        )
        val ffmpegDir = temp.newFolder("dash-parallel-ffmpeg")
        val bat = File(ffmpegDir, "ffmpeg.bat")
        val script = """
            @echo off
            setlocal EnableExtensions EnableDelayedExpansion
            set "LAST="
            for %%A in (%*) do set "LAST=%%~A"
            echo PARALLEL_MUX_OK > "!LAST!"
        """.trimIndent()
        bat.writeText((script + "\n").replace("\n", "\r\n"), Charsets.US_ASCII)

        val bothStarted = CountDownLatch(2)
        fun fakeStream(url: String, payload: ByteArray): Response {
            bothStarted.countDown()
            assertTrue("音视频轨道应并发开启下载而非串行等待", bothStarted.await(3, TimeUnit.SECONDS))
            val req = Request.Builder().url(url).build()
            return Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Length", payload.size.toString())
                .body(payload.toResponseBody())
                .build()
        }

        val outDir = temp.newFolder("dash-parallel-out")
        val res = sampleResource("dash-par", SnifferResourceKind.VIDEO, -1L, "1080P·合流", "https://cdn.example/v.m4s")
            .copy(extension = "mp4", suggestedFilename = "parallel.mp4", companionAudioUrl = "https://cdn.example/a.m4a")
        val task = SnifferDownloadTask(
            id = "task-par",
            resource = res,
            outputDir = outDir,
            targetFileName = "parallel.mp4",
        )
        val output = SnifferDashMuxer.executeDashMuxDownload(
            task = task,
            ffmpegBin = bat.absolutePath,
            openVideoStream = { fakeStream("https://cdn.example/v.m4s", ByteArray(4096) { 1 }) },
            openAudioStream = { fakeStream("https://cdn.example/a.m4a", ByteArray(2048) { 2 }) },
            onProgress = { _, _, _ -> },
            onProcessStarted = {},
            onProcessEnded = {},
            isCancelled = { false },
        )
        assertTrue(output.isFile)
        assertEquals("PARALLEL_MUX_OK", output.readText().trim())
    }

    @Test(timeout = 10_000)
    fun `SnifferImageRepository loadThumbnail reports exact decoded byteSize via callback`() = runBlocking {
        val img = BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB)
        val baos = ByteArrayOutputStream()
        MemoryCacheImageOutputStream(baos).use { assertTrue(ImageIO.write(img, "png", it)) }
        val pngBytes = baos.toByteArray()

        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val worker = thread(isDaemon = true, name = "sniffer-thumb-size-test") {
            runCatching {
                server.accept().use { sock ->
                    val reader = sock.inputStream.bufferedReader(Charsets.ISO_8859_1)
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val out = sock.outputStream
                    out.write(
                        "HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: ${pngBytes.size}\r\nConnection: close\r\n\r\n"
                            .toByteArray(Charsets.ISO_8859_1),
                    )
                    out.write(pngBytes)
                    out.flush()
                }
            }
        }
        try {
            val repo = SnifferImageRepository(
                cacheDir = temp.newFolder("img-cache"),
                httpClient = OkHttpClient(),
                allowLoopbackForTest = true,
            )
            val res = sampleResource(
                id = "thumb-size",
                kind = SnifferResourceKind.IMAGE,
                size = -1L,
                url = "http://127.0.0.1:${server.localPort}/pic.png",
            )
            var reportedSize = -1L
            val bitmap = repo.loadThumbnail(res, onSizeResolved = { reportedSize = it })
            assertNotNull(bitmap)
            assertEquals(pngBytes.size.toLong(), reportedSize)
        } finally {
            runCatching { server.close() }
            worker.join(2_000)
        }
    }

    @Test
    fun `all SnifferSortMode labels localize cleanly across all 9 languages`() {
        for (lang in AppLanguage.entries) {
            for (mode in SnifferSortMode.entries) {
                val label = localizeSnifferSortMode(lang, mode)
                assertTrue("Empty label for $lang / $mode", label.isNotBlank())
                if (lang != AppLanguage.ZH_CN && lang != AppLanguage.ZH_TW) {
                    assertFalse("Unexpected Chinese fallback for $lang / $mode: $label", label == mode.label)
                }
            }
        }
    }
}
