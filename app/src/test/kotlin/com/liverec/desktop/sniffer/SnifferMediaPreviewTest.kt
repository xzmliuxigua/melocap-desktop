package com.liverec.desktop.sniffer

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import com.liverec.desktop.player.MediaInput
import com.liverec.desktop.player.PlaybackPhase
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.components.SnifferMediaPreviewDialog
import com.liverec.desktop.ui.components.clampLightboxIndex
import com.liverec.desktop.ui.components.clampLightboxZoom
import com.liverec.desktop.ui.components.computeLightboxFitScale
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URI
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities
import kotlin.concurrent.thread

class SnifferMediaPreviewTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun `本地非空文件优先直连且不启动远程网关，缺失或空文件回退至远程网关`() {
        val resource = sampleResource(
            url = "https://cdn.example.invalid/video/demo.mp4",
            kind = SnifferResourceKind.VIDEO,
        )

        val localFile = tempFolder.newFile("saved.mp4").apply {
            writeBytes(ByteArray(256) { it.toByte() })
        }
        SnifferPreviewSession.open(resource, localFile = localFile, ffmpegPath = "ffmpeg").use { session ->
            assertTrue(session.isUsingLocalFile)
            assertEquals(localFile, session.localFile)
            assertEquals(MediaInput.LocalFile(localFile), session.mediaInput)
        }

        val emptyFile = tempFolder.newFile("empty.mp4")
        val missingFile = File(tempFolder.root, "missing.mp4")
        for (candidate in listOf<File?>(null, emptyFile, missingFile)) {
            SnifferPreviewSession.open(resource, localFile = candidate, ffmpegPath = "ffmpeg").use { session ->
                assertFalse("无效本地文件不应走本地路径：$candidate", session.isUsingLocalFile)
                assertNull(session.localFile)
                val input = session.mediaInput as MediaInput.RemoteSingle
                assertTrue(input.url.startsWith("http://127.0.0.1:"))
                assertFalse(input.isLive)
            }
        }

        assertTrue(SnifferPreviewSession.isMediaPreviewable(SnifferResourceKind.VIDEO))
        assertTrue(SnifferPreviewSession.isMediaPreviewable(SnifferResourceKind.AUDIO))
        assertTrue(SnifferPreviewSession.isMediaPreviewable(SnifferResourceKind.LIVE))
        assertFalse(SnifferPreviewSession.isMediaPreviewable(SnifferResourceKind.IMAGE))
        assertFalse(SnifferPreviewSession.isMediaPreviewable(SnifferResourceKind.FILE))
    }

    @Test
    fun `远程单路媒体隔离原始地址与凭据并正确透传直播标记，关闭后释放网关端口`() {
        val vod = sampleResource(
            url = "https://cdn.example.invalid/private/clip.mp4?token=vod_secret_sig",
            kind = SnifferResourceKind.VIDEO,
            cookieHeader = "SESSDATA=top_secret_cookie",
        )
        val vodLocalUrl: String
        SnifferPreviewSession.open(vod, ffmpegPath = "ffmpeg").use { session ->
            val input = session.mediaInput as MediaInput.RemoteSingle
            vodLocalUrl = input.url
            assertTrue(input.url.startsWith("http://127.0.0.1:"))
            assertFalse(input.isLive)
            assertEquals(vod.suggestedFilename, input.displayName)
            assertFalse(input.url.contains("SESSDATA"))
            assertFalse(input.url.contains("top_secret_cookie"))
            assertFalse(input.url.contains("vod_secret_sig"))
            assertFalse(input.url.contains("cdn.example.invalid"))
        }

        // 关闭后网关监听套接字已释放，无法再建连
        val uri = URI(vodLocalUrl)
        val stillListening = try {
            Socket().use { s ->
                s.connect(InetSocketAddress(uri.host, uri.port), 500)
                true
            }
        } catch (_: IOException) {
            false
        }
        assertFalse("会话关闭后媒体网关端口仍处于监听状态", stillListening)

        val live = sampleResource(
            url = "https://live.example.invalid/room/stream.flv",
            kind = SnifferResourceKind.LIVE,
            formatBadge = "HTTP-FLV",
            extension = "flv",
            suggestedFilename = "测试直播流.mp4",
        )
        SnifferPreviewSession.open(live, ffmpegPath = "ffmpeg").use { session ->
            val input = session.mediaInput as MediaInput.RemoteSingle
            assertTrue(input.url.startsWith("http://127.0.0.1:"))
            assertTrue(input.isLive)
        }
    }

    @Test(timeout = 30_000L)
    fun `远程单路经回环网关真实探测播放并在关闭后零残留子进程`() = runBlocking {
        val ffmpeg = requireFfmpeg()
        LoopbackMediaServer(mapOf("/clip.mp4" to sampleMp4Bytes)).use { server ->
            val before = playerProcesses()
            val resource = sampleResource(
                url = server.url("/clip.mp4?token=upstream_only_token"),
                kind = SnifferResourceKind.VIDEO,
                cookieHeader = "SESSDATA=preview_cookie_secret",
            )
            val session = SnifferPreviewSession.open(
                resource = resource,
                ffmpegPath = ffmpeg,
                allowLoopbackUpstreamForTest = true,
            )
            try {
                val input = session.mediaInput as MediaInput.RemoteSingle
                assertTrue(input.url.startsWith("http://127.0.0.1:"))
                assertFalse(input.url.contains("SESSDATA"))
                assertFalse(input.url.contains("upstream_only_token"))

                session.start(autoPlay = true)
                val playing = withTimeout(15_000L) {
                    session.state.first {
                        (it.isPlaying && it.positionMillis >= 200L) || it.phase == PlaybackPhase.FAILED
                    }
                }
                assertTrue("预期进入播放态，实际错误：${playing.error}", playing.isPlaying)
                assertNotNull("视频预览应已输出首帧", session.frame.value)
                assertTrue(
                    "上游应通过网关收到同源内存 Cookie",
                    server.receivedCookies.any { it.contains("SESSDATA=preview_cookie_secret") },
                )
            } finally {
                session.close()
            }

            assertNull("关闭后应清空当前帧引用", session.frame.value)
            assertEquals("关闭后不应残留 FFmpeg 或 ffprobe 子进程", emptySet<Long>(), playerProcesses() - before)
        }
    }

    @Test
    fun `远程 DASH 双轨分配两条独立回环网关地址且不泄露任何 Cookie，重复关闭幂等`() {
        val dashResource = sampleResource(
            url = "https://upos.example.invalid/upgcxcode/video_30080.m4s?auth=video_sig",
            kind = SnifferResourceKind.VIDEO,
            formatBadge = "DASH·合流",
            extension = "m4s",
            suggestedFilename = "双轨测试视频.mp4",
            cookieHeader = "SESSDATA=secret",
            companionAudioUrl = "https://upos.example.invalid/upgcxcode/audio_30280.m4s?auth=audio_sig",
            companionAudioCookieHeader = "audio=tok",
        )

        val session = SnifferPreviewSession.open(
            resource = dashResource,
            ffmpegPath = "ffmpeg",
            allowLoopbackUpstreamForTest = true,
        )
        try {
            val input = session.mediaInput as MediaInput.RemoteDash
            assertTrue(input.videoUrl.startsWith("http://127.0.0.1:"))
            assertTrue(input.audioUrl.startsWith("http://127.0.0.1:"))
            assertNotEquals("音视频双轨必须拥有独立的网关入口地址", input.videoUrl, input.audioUrl)
            assertEquals(dashResource.suggestedFilename, input.displayName)
            assertFalse(input.isLive)

            for (url in listOf(input.videoUrl, input.audioUrl)) {
                assertFalse(url.contains("SESSDATA"))
                assertFalse(url.contains("secret"))
                assertFalse(url.contains("audio=tok"))
                assertFalse(url.contains("video_sig"))
                assertFalse(url.contains("audio_sig"))
            }
        } finally {
            session.close()
        }

        // 幂等关闭及关闭后的 start/retry 不应抛异常或重启播放
        session.close()
        session.start(autoPlay = true)
        session.retry()
        assertEquals(PlaybackPhase.IDLE, session.state.value.phase)
    }

    @Test(timeout = 15_000L)
    fun `打开并关闭预览会话不会取消或影响下载管理器中的活跃任务`() {
        val sharedSnapshotBefore = SnifferDownloadManager.shared.tasks.value
        LoopbackMediaServer(mapOf("/slow.mp4" to null)).use { server ->
            val downloadDir = tempFolder.newFolder("sniffer-downloads")
            val downloadManager = SnifferDownloadManager(
                defaultBaseDirProvider = { downloadDir },
            )
            try {
                val dlResource = sampleResource(
                    url = server.url("/slow.mp4"),
                    kind = SnifferResourceKind.VIDEO,
                    suggestedFilename = "后台下载任务.mp4",
                )
                val taskId = downloadManager.enqueue(dlResource)
                assertTrue("后台下载任务未连接到本地测试服务", server.sawStall.await(3, TimeUnit.SECONDS))

                val previewResource = sampleResource(
                    url = "https://cdn.example.invalid/preview.mp4",
                    kind = SnifferResourceKind.VIDEO,
                )
                SnifferPreviewSession.open(previewResource, ffmpegPath = "ffmpeg").use {
                    // 仅打开并关闭预览会话，验证完全隔离
                }

                val taskAfter = downloadManager.tasks.value.firstOrNull { it.id == taskId }
                assertNotNull("下载任务不应被预览关闭移除", taskAfter)
                assertTrue(
                    "下载任务应保持活跃，实际状态：${taskAfter?.phase}",
                    taskAfter?.phase == SnifferDownloadPhase.QUEUED || taskAfter?.phase == SnifferDownloadPhase.RUNNING,
                )
                assertEquals(sharedSnapshotBefore, SnifferDownloadManager.shared.tasks.value)
            } finally {
                downloadManager.cancelAll()
            }
        }
    }

    @Test
    fun `friendlyPreviewError 准确映射错误分类且绝不回显原始 URL 或 Cookie`() {
        val raw401 = "HTTP 401 https://secret.example.invalid/v.mp4?token=abc123 Cookie: SESSDATA=xyz"
        val mapped401 = SnifferPreviewSession.friendlyPreviewError(raw401, isLive = false)
        assertEquals("链接已过期或需要登录态，可点「弹窗登录并重抓」后再试", mapped401)
        assertFalse(mapped401.contains("secret.example"))
        assertFalse(mapped401.contains("abc123"))
        assertFalse(mapped401.contains("SESSDATA"))

        assertEquals(
            "链接已过期或需要登录态，可点「弹窗登录并重抓」后再试",
            SnifferPreviewSession.friendlyPreviewError("403 Forbidden", isLive = true),
        )
        assertEquals(
            "目标媒体资源已失效（404），请重新抓取网页",
            SnifferPreviewSession.friendlyPreviewError("upstream returned 404", isLive = false),
        )
        assertEquals(
            "媒体连接超时，请检查网络后点「重试」",
            SnifferPreviewSession.friendlyPreviewError("SocketTimeoutException: read timeout", isLive = false),
        )
        assertEquals(
            "媒体连接超时，请检查网络后点「重试」",
            SnifferPreviewSession.friendlyPreviewError("连接超时", isLive = true),
        )
        assertEquals(
            "直播流连接失败或已下播，可点「重试」或直接存为 MP4",
            SnifferPreviewSession.friendlyPreviewError("EOF", isLive = true),
        )
        assertEquals(
            "预览加载失败，可点「重试」或先下载到本地播放",
            SnifferPreviewSession.friendlyPreviewError(null, isLive = false),
        )
    }

    @Test
    fun `灯箱允许低于百分之二十五的大图继续缩小至适应比例`() {
        assertEquals(0.1305f, clampLightboxZoom(0.15f * 0.87f, minZoom = 0.12f), 0.0001f)
        assertEquals(0.12f, clampLightboxZoom(0.09f, minZoom = 0.12f), 0.0001f)
    }

    @Test
    fun `灯箱缩放不指定下限时仍限制在百分之二十五到百分之六百`() {
        assertEquals(0.25f, clampLightboxZoom(-5f), 0.0001f)
        assertEquals(0.25f, clampLightboxZoom(0f), 0.0001f)
        assertEquals(0.25f, clampLightboxZoom(0.1f), 0.0001f)
        assertEquals(1.5f, clampLightboxZoom(1.5f), 0.0001f)
        assertEquals(6.0f, clampLightboxZoom(12f), 0.0001f)
        assertEquals(6.0f, clampLightboxZoom(Float.POSITIVE_INFINITY), 0.0001f)
        assertEquals(0.25f, clampLightboxZoom(Float.NEGATIVE_INFINITY), 0.0001f)
        assertEquals(1.0f, clampLightboxZoom(Float.NaN), 0.0001f)
    }

    @Test
    fun `媒体预览在 980x640 下为控制栏保留完整高度`() {
        val resource = sampleResource(
            url = "https://cdn.example.invalid/clip.mp4",
            kind = SnifferResourceKind.VIDEO,
            suggestedFilename = "嗅探测试视频片段".repeat(24) + ".mp4",
        )
        // 使用非空本地占位文件，不访问网络，也不等待探测或解码结果。
        val local = tempFolder.newFile("preview.mp4").apply { writeText("invalid media fixture") }
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(980, 640), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    SnifferMediaPreviewDialog(
                        resource = resource,
                        localFile = local,
                        onDismissRequest = {},
                        onCopyUrl = {},
                        onDownload = {},
                    )
                }
            }.use { scene ->
                scene.render()
                val nodes = scene.semanticsNodes()
                fun textNode(label: String) = nodes.first { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.startsWith(label) } == true
                }
                fun iconNode(label: String) = nodes.first { node ->
                    node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
                }
                val volume = nodes.single { it.config.getOrNull(SemanticsActions.SetProgress) != null }
                val footerTop = textNode("关闭预览").boundsInRoot.top
                val controls = listOf(
                    textNode("当前流未报告总时长"),
                    iconNode("播放（Space）"),
                    textNode("已试看 "),
                    textNode("1.0×"),
                    iconNode("静音（M）"),
                    volume,
                )
                for (control in controls) {
                    val bounds = control.boundsInRoot
                    assertTrue("控件被裁切：${control.config}，$bounds", bounds.height >= 12f &&
                        bounds.width > 0f && bounds.left >= 0f && bounds.right <= 980f &&
                        bounds.top >= 0f && bounds.bottom <= footerTop && footerTop < 640f)
                }
                assertTrue("应保留音量滑块的 24dp 高度", volume.boundsInRoot.height >= 23f)
            }
        }
    }

    @Test
    fun `图片灯箱索引和适应比例正确处理边界值`() {
        // clampLightboxIndex
        assertEquals(0, clampLightboxIndex(0, 0))
        assertEquals(0, clampLightboxIndex(5, 0))
        assertEquals(0, clampLightboxIndex(-2, -3))
        assertEquals(0, clampLightboxIndex(-1, 4))
        assertEquals(2, clampLightboxIndex(2, 4))
        assertEquals(3, clampLightboxIndex(99, 4))

        // computeLightboxFitScale
        assertEquals(1.0f, computeLightboxFitScale(0f, 600f, 1000, 800), 0.0001f)
        assertEquals(1.0f, computeLightboxFitScale(800f, -10f, 1000, 800), 0.0001f)
        assertEquals(1.0f, computeLightboxFitScale(800f, 600f, 0, 800), 0.0001f)
        assertEquals(1.0f, computeLightboxFitScale(800f, 600f, 1000, -5), 0.0001f)
        assertEquals(1.0f, computeLightboxFitScale(Float.NaN, 600f, 1000, 800), 0.0001f)
        assertEquals(1.0f, computeLightboxFitScale(Float.POSITIVE_INFINITY, 600f, 1000, 800), 0.0001f)
        assertEquals(0.5f, computeLightboxFitScale(1000f, 800f, 2000, 1000), 0.0001f)
        assertEquals(0.4f, computeLightboxFitScale(1000f, 800f, 1000, 2000), 0.0001f)
        assertEquals(1.0f, computeLightboxFitScale(1000f, 800f, 400, 300), 0.0001f)
    }

    private fun sampleResource(
        url: String,
        kind: SnifferResourceKind,
        formatBadge: String = "MP4",
        extension: String = "mp4",
        suggestedFilename: String = "嗅探测试媒体.mp4",
        cookieHeader: String? = null,
        companionAudioUrl: String? = null,
        companionAudioCookieHeader: String? = null,
    ): CapturedResource = CapturedResource(
        id = "res-test-1",
        url = url,
        host = runCatching { URI(url).host.orEmpty() }.getOrDefault("example.invalid"),
        kind = kind,
        formatBadge = formatBadge,
        extension = extension,
        contentType = if (kind == SnifferResourceKind.AUDIO) "audio/mp4" else "video/mp4",
        contentLength = 1024L,
        suggestedFilename = suggestedFilename,
        cookieHeader = cookieHeader,
        companionAudioUrl = companionAudioUrl,
        companionAudioCookieHeader = companionAudioCookieHeader,
    )

    private class LoopbackMediaServer(private val routes: Map<String, ByteArray?>) : AutoCloseable {
        private val server = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
        private val activeSockets = CopyOnWriteArrayList<Socket>()
        private val workerThreads = CopyOnWriteArrayList<Thread>()
        val receivedCookies = CopyOnWriteArrayList<String>()
        val sawStall = CountDownLatch(1)

        private val acceptThread = thread(name = "test-preview-loopback-accept", isDaemon = true) {
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (_: SocketException) {
                    break
                } catch (_: IOException) {
                    break
                }
                activeSockets.add(socket)
                val worker = thread(name = "test-preview-loopback-worker", isDaemon = true) {
                    try {
                        socket.use { serve(it) }
                    } catch (_: IOException) {
                        // 客户端主动关闭或测试收尾中断
                    } finally {
                        activeSockets.remove(socket)
                    }
                }
                workerThreads.add(worker)
            }
        }

        fun url(path: String): String = "http://127.0.0.1:${server.localPort}$path"

        private fun serve(socket: Socket) {
            socket.soTimeout = 10_000
            val reader = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) return
            val method = parts[0]
            val path = parts[1].substringBefore('?')

            var rangeHeader: String? = null
            while (true) {
                val line = reader.readLine()?.takeIf { it.isNotEmpty() } ?: break
                val colon = line.indexOf(':')
                if (colon <= 0) continue
                val name = line.substring(0, colon).trim().lowercase(Locale.ROOT)
                val value = line.substring(colon + 1).trim()
                if (name == "range") rangeHeader = value
                if (name == "cookie") receivedCookies.add(value)
            }

            val output = socket.getOutputStream()
            if (!routes.containsKey(path)) {
                output.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                output.flush()
                return
            }

            val body = routes[path]
            if (body == null) {
                sawStall.countDown()
                runCatching { reader.read() }
                return
            }

            val parsedRange = parseByteRange(rangeHeader, body.size)
            if (rangeHeader != null && parsedRange == null) {
                output.write(
                    ("HTTP/1.1 416 Range Not Satisfiable\r\n" +
                        "Content-Range: bytes */${body.size}\r\n" +
                        "Content-Length: 0\r\nConnection: close\r\n\r\n").toByteArray(),
                )
                output.flush()
                return
            }

            val start = parsedRange?.first ?: 0
            val end = parsedRange?.second ?: (body.size - 1)
            val length = end - start + 1
            val header = if (parsedRange != null) {
                "HTTP/1.1 206 Partial Content\r\n" +
                    "Content-Range: bytes $start-$end/${body.size}\r\n" +
                    "Content-Length: $length\r\n"
            } else {
                "HTTP/1.1 200 OK\r\n" +
                    "Content-Length: ${body.size}\r\n"
            }
            output.write(
                (header + "Content-Type: video/mp4\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n")
                    .toByteArray(Charsets.ISO_8859_1),
            )
            if (method != "HEAD") {
                output.write(body, start, length)
            }
            output.flush()
        }

        private fun parseByteRange(header: String?, totalSize: Int): Pair<Int, Int>? {
            if (header == null || totalSize <= 0) return null
            if (!header.startsWith("bytes=", ignoreCase = true)) return null
            val spec = header.substringAfter('=').substringBefore(',').trim()
            val dash = spec.indexOf('-')
            if (dash < 0) return null
            val start = spec.substring(0, dash).trim().toIntOrNull() ?: return null
            val endPart = spec.substring(dash + 1).trim()
            val end = if (endPart.isEmpty()) totalSize - 1 else (endPart.toIntOrNull() ?: return null)
            if (start < 0 || start >= totalSize || end < start) return null
            return start to minOf(end, totalSize - 1)
        }

        override fun close() {
            runCatching { server.close() }
            activeSockets.forEach { runCatching { it.close() } }
            activeSockets.clear()
            acceptThread.join(2_000L)
            workerThreads.forEach { runCatching { it.join(1_000L) } }
            workerThreads.clear()
        }
    }

    companion object {
        private val resolvedFfmpeg: String? by lazy {
            val candidate = FFmpegEngine.resolveFfmpegPath("")
            val ffprobe = FFmpegEngine.resolveFfprobePath(candidate)
            if (isExecutableHealthy(candidate) && isExecutableHealthy(ffprobe)) candidate else null
        }

        private fun requireFfmpeg(): String {
            val bin = resolvedFfmpeg
            assumeTrue("未找到可用的 FFmpeg 与 ffprobe，跳过实时预览集成测试", bin != null)
            return requireNotNull(bin)
        }

        private fun isExecutableHealthy(executable: String): Boolean {
            val proc = try {
                ProcessBuilder(executable, "-version")
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
            } catch (_: IOException) {
                return false
            }
            return try {
                proc.waitFor(3, TimeUnit.SECONDS) && proc.exitValue() == 0
            } finally {
                if (proc.isAlive) proc.destroyForcibly().waitFor(2, TimeUnit.SECONDS)
            }
        }

        private val sampleMp4Bytes: ByteArray by lazy {
            val ffmpeg = requireFfmpeg()
            val proc = ProcessBuilder(
                ffmpeg, "-v", "error", "-nostdin",
                "-f", "lavfi", "-i", "testsrc2=size=160x90:rate=20",
                "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo",
                "-c:v", "mpeg4", "-threads:v", "1", "-q:v", "5", "-g", "20",
                "-c:a", "aac",
                "-movflags", "+empty_moov+frag_keyframe+default_base_moof",
                "-f", "mp4",
                "-t", "4",
                "pipe:1",
            ).redirectError(ProcessBuilder.Redirect.INHERIT).start()
            val drain = FutureTask { proc.inputStream.use { it.readBytes() } }
            thread(isDaemon = true, name = "test-preview-fixture") { drain.run() }
            try {
                assertTrue("生成预览测试 MP4 超时", proc.waitFor(10, TimeUnit.SECONDS))
                assertEquals("生成预览测试 MP4 失败", 0, proc.exitValue())
                drain.get(2, TimeUnit.SECONDS).also { assertTrue(it.isNotEmpty()) }
            } finally {
                if (proc.isAlive) proc.destroyForcibly().waitFor(2, TimeUnit.SECONDS)
            }
        }

        private fun playerProcesses(): Set<Long> = ProcessHandle.current().descendants().use { descendants ->
            descendants.filter {
                File(it.info().command().orElse("")).nameWithoutExtension.lowercase(Locale.ROOT) in setOf("ffmpeg", "ffprobe")
            }.map { it.pid() }.toList().toSet()
        }
    }
}
