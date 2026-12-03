package com.liverec.desktop.player

import com.liverec.desktop.sniffer.CapturedResource
import com.liverec.desktop.sniffer.SnifferPreviewSession
import com.liverec.desktop.sniffer.SnifferResourceKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.sound.sampled.SourceDataLine
import kotlin.concurrent.thread

class RemoteMediaInputPlaybackTest {
    @Test
    fun `DASH 的视频和音频分别连接各自的 URL 并使用相同的起点`() {
        val input = MediaInput.RemoteDash("https://example.invalid/picture", "https://example.invalid/sound")
        val video = FfmpegVideoSource.buildFfmpegArgs("ffmpeg", input, 1_250L, port = 12345)
        val audio = AudioOutput.buildFfmpegArgs("ffmpeg", input, 1_250L, 1f, 48_000, 2)
        assertRemoteInput(video, "https://example.invalid/picture", "1.250")
        assertRemoteInput(audio, "https://example.invalid/sound", "1.250")
    }

    @Test
    fun `HTTP 直播不传 seek 而本地输入仍使用原有参数`() {
        val live = MediaInput.RemoteSingle("http://example.invalid/live.flv", isLive = true)
        val video = FfmpegVideoSource.buildFfmpegArgs("ffmpeg", live, 1_250L, port = 12345)
        val audio = AudioOutput.buildFfmpegArgs("ffmpeg", live, 1_250L, 1f, 48_000, 2)
        assertRemoteInput(video, "http://example.invalid/live.flv", null)
        assertRemoteInput(audio, "http://example.invalid/live.flv", null)
        assertTrue(video.indexOf("-reconnect_streamed") in 0 until video.indexOf("-i"))

        val local = File("sample.mp4")
        val localArgs = AudioOutput.buildFfmpegArgs("ffmpeg", local, 1_250L, 1f, 48_000, 2)
        assertEquals(local.absolutePath, localArgs[localArgs.indexOf("-i") + 1])
        assertEquals("1.250", localArgs[localArgs.indexOf("-ss") + 1])
        assertFalse("-rw_timeout" in localArgs)
        assertTrue(MediaInput.RemoteSingle("https://example.invalid/MUSIC.M4A?key=file.mp4").isAudioOnlyHint)
    }

    @Test
    fun `清理子进程环境时移除所有大小写代理变量并保留普通变量`() {
        val environment = linkedMapOf(
            "PATH" to "C:/tools",
            "JAVA_HOME" to "E:/jdk",
            "http_proxy" to "http://proxy.invalid:8080",
            "HTTP_PROXY" to "http://upper-proxy.invalid:8080",
            "https_proxy" to "http://proxy.invalid:8080",
            "HTTPS_PROXY" to "http://upper-proxy.invalid:8080",
            "all_proxy" to "socks5://proxy.invalid:1080",
            "ALL_PROXY" to "socks5://upper-proxy.invalid:1080",
        )

        stripProxyEnvironment(environment)

        assertEquals(mapOf("PATH" to "C:/tools", "JAVA_HOME" to "E:/jdk"), environment)
    }

    @Test(timeout = 30_000L)
    fun `预览准备期间提前播放后手动暂停不会被自动播放任务重新启动`() {
        val ffmpeg = requireFfmpeg()
        val allowProbeResponse = CountDownLatch(1)
        LoopbackMediaServer(fixtures()) {
            check(allowProbeResponse.await(5, TimeUnit.SECONDS)) { "等待放行探测响应超时" }
        }.use { server ->
            val resource = CapturedResource(
                id = "early-play-pause",
                url = server.url("/movie.mp4"),
                host = "127.0.0.1",
                kind = SnifferResourceKind.VIDEO,
                formatBadge = "MP4",
                extension = "mp4",
                contentType = "video/mp4",
                suggestedFilename = "early-play-pause.mp4",
            )
            SnifferPreviewSession.open(
                resource = resource,
                ffmpegPath = ffmpeg,
                allowLoopbackUpstreamForTest = true,
            ).use { session ->
                try {
                    session.start(autoPlay = true)
                    assertEquals(PlaybackPhase.PREPARING, session.state.value.phase)
                    session.controller.play()
                } finally {
                    allowProbeResponse.countDown()
                }
                val playing = runBlocking {
                    withTimeout(10_000L) {
                        session.state.first {
                            (it.isPlaying && it.positionMillis >= 200L) || it.phase == PlaybackPhase.FAILED
                        }
                    }
                }
                assertTrue("预览未能进入播放态：${playing.error}", playing.isPlaying)

                session.controller.pause()
                val restarted = runBlocking {
                    withTimeoutOrNull(500L) { session.state.first { it.phase != PlaybackPhase.PAUSED } }
                }
                assertNull("手动暂停后预览被重新启动", restarted)
            }
        }
    }

    @Test
    fun `音频启动后变为不可用时系统时钟从音频位置重新计时`() {
        // 只替换声卡，使用真实的 AudioOutput 可用性与位置计算，不依赖测试机是否装有声卡。
        val lineOpen = AtomicBoolean(true)
        val line = Proxy.newProxyInstance(
            SourceDataLine::class.java.classLoader,
            arrayOf(SourceDataLine::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "isOpen" -> lineOpen.get()
                "getLongFramePosition" -> 15_600L // 48 kHz 下已播放 325 ms
                "stop", "flush", "close" -> null
                else -> error("意外的声卡调用：${method.name}")
            }
        } as SourceDataLine
        val audio = AudioOutput("unused-ffmpeg", File("unused.mp4"))
        setPrivateField(audio, "line", line)

        PlaybackController("unused-ffmpeg", emptyList()).use { controller ->
            setPrivateField(controller, "audio", audio)
            setPrivateField(controller, "segmentStarts", longArrayOf(10_000L))
            setPrivateField(controller, "clockBaseMediaMillis", 10_000L)
            setPrivateField(controller, "streamStartGlobalMillis", 10_000L)
            setPrivateField(controller, "clockStartNanos", System.nanoTime() - TimeUnit.SECONDS.toNanos(2))
            val position = controller.javaClass.getDeclaredMethod("currentPositionMillis").apply { isAccessible = true }

            assertEquals(10_325L, position.invoke(controller) as Long)
            lineOpen.set(false)

            val rebased = position.invoke(controller) as Long
            assertTrue("音频不可用后跳到了过期墙钟：$rebased", rebased in 10_325L..10_575L)
            assertEquals(10_325L, controller.clockBaseMediaMillis)
            assertEquals(10_000L, controller.streamStartGlobalMillis)

            // 模拟墙钟前进一秒：再次读位置不能重置基准。
            setPrivateField(controller, "clockStartNanos", System.nanoTime() - TimeUnit.SECONDS.toNanos(1))
            assertTrue("回退时钟未继续推进", (position.invoke(controller) as Long) >= 11_325L)
        }
    }

    @Test(timeout = 15_000L)
    fun `ffprobe 在 HTTP 不发响应时遵守调用方超时并断开连接`() {
        val ffmpeg = requireFfmpeg()
        LoopbackMediaServer(mapOf("/stall" to null)).use { server ->
            val before = playerProcesses()
            val start = System.nanoTime()
            val info = MediaProbe.probeInput(ffmpeg, MediaInput.RemoteSingle(server.url("/stall")), 1_000L)
            val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
            assertEquals(MediaInfo.EMPTY, info)
            assertTrue("请求没有连到测试服务器", server.sawStall.await(1, TimeUnit.SECONDS))
            assertTrue("超过调用方超时太多：${elapsed}ms", elapsed in 700L..3_500L)
            assertTrue("ffprobe 没有断开 HTTP 连接", server.stallDisconnected.await(2, TimeUnit.SECONDS))
            assertEquals(emptySet<Long>(), playerProcesses() - before)
        }
    }

    @Test(timeout = 30_000L)
    fun `真实 HTTP MP4 可探测音视频且 M4A 保留音频时长`() {
        val ffmpeg = requireFfmpeg()
        LoopbackMediaServer(fixtures()).use { server ->
            val muxed = MediaProbe.probeInput(ffmpeg, MediaInput.RemoteSingle(server.url("/movie.mp4")))
            assertEquals(160, muxed.width)
            assertEquals(90, muxed.height)
            assertEquals(20.0, muxed.fps, 0.01)
            assertTrue(muxed.hasVideo && muxed.hasAudio)
            assertEquals("mpeg4", muxed.videoCodec)
            assertEquals("aac", muxed.audioCodec)
            assertTrue(muxed.durationMillis in 5_900L..6_100L)

            val audio = MediaProbe.probeInput(ffmpeg, MediaInput.RemoteSingle(server.url("/audio.m4a")))
            assertFalse(audio.hasVideo)
            assertTrue(audio.hasAudio)
            assertEquals(0, audio.width)
            assertEquals(0, audio.height)
            assertTrue(audio.durationMillis in 5_900L..6_100L)
        }
    }

    @Test(timeout = 30_000L)
    fun `DASH 验证独立音轨并在视频无时长时使用音轨时长`() {
        val ffmpeg = requireFfmpeg()
        LoopbackMediaServer(fixtures()).use { server ->
            val rawVideoUrl = server.url("/raw.m4v")
            val raw = MediaProbe.probeInput(ffmpeg, MediaInput.RemoteSingle(rawVideoUrl))
            assertTrue(raw.hasVideo)
            assertEquals("远程视频不能通过数包估时长", 0L, raw.durationMillis)

            val input = MediaInput.RemoteDash(rawVideoUrl, server.url("/audio.m4a"))
            val dash = MediaProbe.probeInput(ffmpeg, input)
            assertTrue(dash.hasVideo && dash.hasAudio)
            assertEquals(160, dash.width)
            assertEquals(90, dash.height)
            assertEquals("aac", dash.audioCodec)
            assertEquals(48_000, dash.audioSampleRate)
            assertTrue(dash.durationMillis in 5_900L..6_100L)
            assertFalse(MediaProbe.probeInput(ffmpeg, input.copy(audioUrl = server.url("/missing"))).hasAudio)
        }
    }

    @Test(timeout = 30_000L)
    fun `播放器从 HTTP MP4 输出视频并在关闭时回收进程`() {
        val ffmpeg = requireFfmpeg()
        LoopbackMediaServer(fixtures()).use { server ->
            val before = playerProcesses()
            val controller = PlaybackController.forMediaInput(ffmpeg, MediaInput.RemoteSingle(server.url("/movie.mp4")))
            try {
                controller.open()
                assertTrue(controller.awaitReady().canSeek)
                controller.play()
                controller.awaitPosition(300L)
                assertNotNull(controller.frame.value)
                assertTrue(server.requests("/movie.mp4") >= 2)
            } finally {
                controller.close()
            }
            assertNull(controller.frame.value)
            assertEquals(emptySet<Long>(), playerProcesses() - before)
        }
    }

    @Test(timeout = 30_000L)
    fun `播放器播放 DASH 两路并在 seek 时重启两路请求`() {
        val ffmpeg = requireFfmpeg()
        LoopbackMediaServer(fixtures()).use { server ->
            val before = playerProcesses()
            val input = MediaInput.RemoteDash(server.url("/video.mp4"), server.url("/audio.m4a"))
            val controller = PlaybackController.forMediaInput(ffmpeg, input)
            try {
                controller.open()
                assertTrue(controller.awaitReady().media.hasAudio)
                val probedAudio = server.requests("/audio.m4a")
                controller.play()
                controller.awaitPosition(300L)
                assertNotNull(controller.frame.value)
                assertTrue("只探测了音轨，未解码播放", server.requests("/audio.m4a") > probedAudio)
                val playingVideo = server.requests("/video.mp4")
                val playingAudio = server.requests("/audio.m4a")
                controller.seekTo(2_000L)
                controller.awaitPosition(2_300L)
                assertTrue("seek 未重启视频请求", server.requests("/video.mp4") > playingVideo)
                assertTrue("seek 未重启音频请求", server.requests("/audio.m4a") > playingAudio)
            } finally {
                controller.close()
            }
            assertEquals(emptySet<Long>(), playerProcesses() - before)
        }
    }

    @Test(timeout = 30_000L)
    fun `纯音频没有画面仍推进进度并能暂停后定位`() {
        val ffmpeg = requireFfmpeg()
        LoopbackMediaServer(fixtures()).use { server ->
            val controller = PlaybackController.forMediaInput(ffmpeg, MediaInput.RemoteSingle(server.url("/audio.m4a")))
            try {
                controller.open()
                val ready = controller.awaitReady()
                assertTrue(ready.isAudioOnly && ready.canSeek)
                controller.play()
                controller.awaitPosition(250L)
                controller.pause()
                controller.seekTo(2_000L)
                assertEquals(2_000L, controller.awaitReady().positionMillis)
                controller.play()
                controller.awaitPosition(2_250L)
                assertNull(controller.frame.value)
            } finally {
                controller.close()
            }
        }
    }

    @Test(timeout = 30_000L)
    fun `直播和无时长远程视频都会忽略定位请求`() {
        val ffmpeg = requireFfmpeg()
        LoopbackMediaServer(fixtures()).use { server ->
            val inputs = listOf(
                MediaInput.RemoteSingle(server.url("/movie.mp4"), isLive = true),
                MediaInput.RemoteSingle(server.url("/raw.m4v")),
            )
            for (input in inputs) {
                val controller = PlaybackController.forMediaInput(ffmpeg, input)
                try {
                    controller.open(startAtMillis = 2_000L)
                    val ready = controller.awaitReady()
                    assertEquals(input.isLive, ready.isLive)
                    assertFalse(ready.canSeek)
                    assertEquals(0L, ready.positionMillis)
                    controller.seekTo(4_000L)
                    assertEquals(0L, controller.state.value.positionMillis)
                } finally {
                    controller.close()
                }
            }
        }
    }

    @Test(timeout = 15_000L)
    fun `打开远程媒体不阻塞调用方且关闭会取消正在等待的 ffprobe`() {
        val ffmpeg = requireFfmpeg()
        LoopbackMediaServer(mapOf("/stall" to null)).use { server ->
            val before = playerProcesses()
            val controller = PlaybackController.forMediaInput(ffmpeg, MediaInput.RemoteSingle(server.url("/stall")))
            try {
                val start = System.nanoTime()
                controller.open()
                assertTrue("open 阻塞了调用方", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 1_500L)
                assertTrue(server.sawStall.await(3, TimeUnit.SECONDS))
                assertTrue("未观察到 ffprobe 子进程", (playerProcesses() - before).isNotEmpty())
            } finally {
                controller.close()
            }
            assertTrue("取消未断开 HTTP 连接", server.stallDisconnected.await(2, TimeUnit.SECONDS))
            assertEquals(emptySet<Long>(), playerProcesses() - before)
        }
    }

    @Test(timeout = 30_000L)
    fun `关闭会终止仍在等待 HTTP 视频响应的解码器`() {
        val ffmpeg = requireFfmpeg()
        LoopbackMediaServer(fixtures()).use { server ->
            val before = playerProcesses()
            val controller = PlaybackController.forMediaInput(ffmpeg, MediaInput.RemoteSingle(server.url("/video.mp4")))
            try {
                controller.open()
                controller.awaitReady()
                server.stallRequestsTo("/video.mp4")
                controller.play()
                assertTrue("解码器未发出 HTTP 请求", server.sawStall.await(3, TimeUnit.SECONDS))
                assertTrue("未观察到 FFmpeg 子进程", (playerProcesses() - before).isNotEmpty())
            } finally {
                controller.close()
            }
            assertTrue("关闭未断开视频连接", server.stallDisconnected.await(2, TimeUnit.SECONDS))
            assertEquals(emptySet<Long>(), playerProcesses() - before)
        }
    }

    private fun setPrivateField(target: Any, name: String, value: Any) {
        target.javaClass.getDeclaredField(name).apply {
            isAccessible = true
            set(target, value)
        }
    }

    private fun assertRemoteInput(args: List<String>, location: String, seek: String?) {
        val inputIndex = args.indexOf("-i")
        val timeoutIndex = args.indexOf("-rw_timeout")
        assertTrue("读写超时必须是输入参数", timeoutIndex in 0 until inputIndex)
        assertEquals("10000000", args[timeoutIndex + 1])
        assertEquals(location, args[inputIndex + 1])
        val seekIndex = args.indexOf("-ss")
        if (seek == null) {
            assertEquals(-1, seekIndex)
        } else {
            assertTrue(seekIndex in 0 until inputIndex)
            assertEquals(seek, args[seekIndex + 1])
        }
    }

    private fun PlaybackController.awaitReady(): PlayerState = runBlocking {
        val ready = withTimeout(10_000L) { state.first { it.phase == PlaybackPhase.PAUSED || it.phase == PlaybackPhase.FAILED } }
        assertEquals(ready.error, PlaybackPhase.PAUSED, ready.phase)
        ready
    }

    private fun PlaybackController.awaitPosition(minimum: Long) = runBlocking {
        val playing = withTimeout(8_000L) {
            state.first { (it.isPlaying && it.positionMillis >= minimum) || it.phase == PlaybackPhase.FAILED }
        }
        assertTrue(playing.error, playing.isPlaying)
    }

    private class LoopbackMediaServer(
        private val routes: Map<String, ByteArray?>,
        private val beforeResponse: () -> Unit = {},
    ) : AutoCloseable {
        private val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        private val active = AtomicReference<Socket?>()
        private val stalledPath = AtomicReference<String?>()
        private val counts = ConcurrentHashMap<String, AtomicInteger>()
        val sawStall = CountDownLatch(1)
        val stallDisconnected = CountDownLatch(1)
        private val worker = thread(name = "test-loopback-media", isDaemon = true) {
            while (!server.isClosed) {
                val connection = try {
                    server.accept()
                } catch (e: SocketException) {
                    if (!server.isClosed) throw e
                    break
                }
                connection.use { socket ->
                    active.set(socket)
                    try {
                        if (!server.isClosed) serve(socket)
                    } catch (_: SocketException) {
                        // FFmpeg 可以在拿到足够的元数据后提前关连接。
                    } finally {
                        active.set(null)
                    }
                }
            }
        }

        fun url(path: String) = "http://127.0.0.1:${server.localPort}$path"
        fun requests(path: String): Int = counts[path]?.get() ?: 0
        fun stallRequestsTo(path: String) = stalledPath.set(path)

        private fun serve(socket: Socket) {
            socket.soTimeout = 12_000
            val request = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            val path = request.readLine()?.split(' ')?.getOrNull(1) ?: return
            var range: Int? = null
            while (true) {
                val header = request.readLine()?.takeIf { it.isNotEmpty() } ?: break
                if (header.startsWith("Range: bytes=", ignoreCase = true)) {
                    range = header.substringAfter('=').substringBefore('-').toIntOrNull()
                }
            }
            counts.computeIfAbsent(path) { AtomicInteger() }.incrementAndGet()
            beforeResponse()
            val stalled = path == stalledPath.get()
            val body = if (stalled) null else routes[path]
            val response = socket.getOutputStream()
            if (body == null) {
                if (stalled || routes.containsKey(path)) {
                    sawStall.countDown()
                    try {
                        if (request.read() == -1) stallDisconnected.countDown()
                    } catch (_: SocketException) {
                        if (!server.isClosed) stallDisconnected.countDown()
                    }
                } else {
                    response.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                }
                return
            }
            val start = range ?: 0
            val header = when {
                start >= body.size -> "HTTP/1.1 416 Range Not Satisfiable\r\n" +
                    "Content-Range: bytes */${body.size}\r\nContent-Length: 0\r\n"
                range != null -> "HTTP/1.1 206 Partial Content\r\n" +
                    "Content-Range: bytes $start-${body.lastIndex}/${body.size}\r\nContent-Length: ${body.size - start}\r\n"
                else -> "HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\n"
            }
            response.write((header + "Accept-Ranges: bytes\r\nConnection: close\r\n\r\n").toByteArray())
            if (start < body.size) response.write(body, start, body.size - start)
        }

        override fun close() {
            server.close()
            active.get()?.close()
            worker.join(2_000L)
            check(!worker.isAlive) { "回环测试服务仍在运行" }
        }
    }

    companion object {
        private val ffmpegPath: String? by lazy {
            listOf("C:/ffmpeg/ffmpeg-8.1.2-essentials_build/bin/ffmpeg.exe", "C:/ffmpeg/bin/ffmpeg.exe", "ffmpeg")
                .firstOrNull { works(it) && works(MediaProbe.resolveFfprobe(it)) }
        }

        private fun requireFfmpeg(): String {
            val executable = ffmpegPath
            assumeTrue("未找到 FFmpeg 和 ffprobe", executable != null)
            return requireNotNull(executable)
        }

        private fun works(executable: String): Boolean {
            val process = try {
                ProcessBuilder(executable, "-version")
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start()
            } catch (_: IOException) {
                return false
            }
            try {
                return process.waitFor(3, TimeUnit.SECONDS) && process.exitValue() == 0
            } finally {
                if (process.isAlive) process.destroyForcibly().waitFor(2, TimeUnit.SECONDS)
            }
        }

        // 夹具全程走管道，测试不依赖用户录像，也不产生临时媒体文件。
        private val samples: Map<String, ByteArray> by lazy {
            val videoInput = listOf("-f", "lavfi", "-i", "testsrc2=size=160x90:rate=20")
            val audioInput = listOf("-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo")
            val video = listOf("-c:v", "mpeg4", "-threads:v", "1", "-q:v", "5", "-g", "20")
            val audio = listOf("-c:a", "aac")
            val fragmentedMp4 = listOf("-movflags", "+empty_moov+frag_keyframe+default_base_moof", "-f", "mp4")
            mapOf(
                "/movie.mp4" to generate(videoInput + audioInput + video + audio + fragmentedMp4),
                "/video.mp4" to generate(videoInput + video + fragmentedMp4),
                "/audio.m4a" to generate(audioInput + audio + fragmentedMp4),
                "/raw.m4v" to generate(videoInput + video + listOf("-f", "m4v")),
            )
        }

        private fun fixtures() = samples

        private fun generate(args: List<String>): ByteArray {
            val process = ProcessBuilder(
                listOf(requireFfmpeg(), "-v", "error", "-nostdin") + args + listOf("-t", "6", "pipe:1"),
            ).redirectError(ProcessBuilder.Redirect.INHERIT).start()
            val drain = FutureTask { process.inputStream.use { it.readBytes() } }
            thread(isDaemon = true, name = "test-ffmpeg-fixture") { drain.run() }
            try {
                assertTrue("生成 FFmpeg 夹具超时", process.waitFor(10, TimeUnit.SECONDS))
                assertEquals("生成 FFmpeg 夹具失败", 0, process.exitValue())
                return drain.get(2, TimeUnit.SECONDS).also { assertTrue(it.isNotEmpty()) }
            } finally {
                if (process.isAlive) process.destroyForcibly().waitFor(2, TimeUnit.SECONDS)
            }
        }

        private fun playerProcesses(): Set<Long> = ProcessHandle.current().descendants().use { descendants ->
            descendants.filter {
                File(it.info().command().orElse("")).nameWithoutExtension.lowercase() in setOf("ffmpeg", "ffprobe")
            }.map { it.pid() }.toList().toSet()
        }
    }
}
