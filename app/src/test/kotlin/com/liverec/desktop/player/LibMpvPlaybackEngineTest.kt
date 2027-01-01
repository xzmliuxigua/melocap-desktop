package com.liverec.desktop.player

import com.liverec.desktop.postprocess.FFmpegEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

class LibMpvPlaybackEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `computeMpvPlaybackRenderSize caps 4K60 to 1080p 4K30 to 1440p and never upscales`() {
        assertEquals(1920 to 1080, computeMpvPlaybackRenderSize(3840, 2160, 2560, 1440, 60.0))
        assertEquals(2560 to 1440, computeMpvPlaybackRenderSize(3840, 2160, 3840, 2160, 30.0))
        assertEquals(1280 to 720, computeMpvPlaybackRenderSize(1920, 1080, 1280, 720, 60.0))
        assertEquals(640 to 360, computeMpvPlaybackRenderSize(640, 360, 1920, 1080, 60.0))
        val (evenW, evenH) = computeMpvPlaybackRenderSize(1281, 721, 999, 555, 30.0)
        assertEquals(0, evenW and 1)
        assertEquals(0, evenH and 1)
        assertTrue(evenW >= 2 && evenH >= 2)
    }

    @Test(timeout = 30_000L)
    fun `PlaybackController uses in-process libmpv for local MP4 with zero-restart seek and speed control`() = runBlocking {
        assumeTrue("需要本机可用 libmpv-2.dll", LibMpvRuntime.isAvailable)
        val ffmpeg = FFmpegEngine.resolveFfmpegPath("")
        assumeTrue("需要本机可用 ffmpeg 生成测试样本", ffmpeg != "ffmpeg" && File(ffmpeg).isFile)

        val sample = tempFolder.newFile("libmpv-sample.mp4")
        generateSampleMp4(ffmpeg, sample, durationSeconds = 4)

        val controller = PlaybackController(ffmpeg, listOf(sample))
        try {
            controller.updateViewportSize(1280, 720)
            controller.open()
            val ready = withTimeout(10_000L) {
                controller.state.first { it.phase == PlaybackPhase.PAUSED || it.phase == PlaybackPhase.FAILED }
            }
            assertEquals(ready.error, PlaybackPhase.PAUSED, ready.phase)
            assertEquals(PlaybackEngineKind.LIBMPV, ready.playbackEngine)
            val firstFrame = withTimeout(3_000L) {
                controller.frame.first { it != null }
            }
            assertNotNull("初始暂停态必须输出首帧", firstFrame)

            val ffmpegBefore = activeFfmpegPids()
            controller.play()
            val advanced = withTimeout(8_000L) {
                controller.positionMillisFlow.first { it >= 300L }
            }
            assertTrue("libmpv 播放后进度必须推进，实际=${advanced}ms", advanced >= 300L)

            val seekStartNanos = System.nanoTime()
            controller.seekTo(2_200L)
            val afterSeek = withTimeout(5_000L) {
                controller.positionMillisFlow.first { it >= 2_100L }
            }
            val seekElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - seekStartNanos)
            assertTrue("seek 后位置应落到目标附近，实际=${afterSeek}ms", afterSeek >= 2_100L)
            assertTrue("同段 seek 应保持低延迟且不重启 ffmpeg（耗时=${seekElapsedMs}ms）", seekElapsedMs < 2_500L)

            controller.setSpeed(2.0f)
            assertEquals(2.0f, controller.state.value.speed, 0.001f)
            delay(150L)

            controller.pause()
            val pausedState = withTimeout(3_000L) {
                controller.state.first { it.phase == PlaybackPhase.PAUSED }
            }
            assertFalse(pausedState.isPlaying)

            val ffmpegAfter = activeFfmpegPids()
            assertEquals("libmpv 播放和 seek 不得启动新的 ffmpeg 解码子进程", emptySet<Long>(), ffmpegAfter - ffmpegBefore)
        } finally {
            controller.close()
        }
    }

    @Test(timeout = 30_000L)
    fun `PlaybackController falls back to FFmpeg when melocap disableLibmpv is true`() = runBlocking {
        val ffmpeg = FFmpegEngine.resolveFfmpegPath("")
        assumeTrue("需要本机可用 ffmpeg 生成测试样本", ffmpeg != "ffmpeg" && File(ffmpeg).isFile)

        val sample = tempFolder.newFile("libmpv-fallback-sample.mp4")
        generateSampleMp4(ffmpeg, sample, durationSeconds = 3)

        val previousProp = System.getProperty("melocap.disableLibmpv")
        System.setProperty("melocap.disableLibmpv", "true")
        LibMpvRuntime.resetForTest()
        val controller = PlaybackController(ffmpeg, listOf(sample))
        try {
            controller.open()
            val ready = withTimeout(10_000L) {
                controller.state.first { it.phase == PlaybackPhase.PAUSED || it.phase == PlaybackPhase.FAILED }
            }
            assertEquals(ready.error, PlaybackPhase.PAUSED, ready.phase)
            assertEquals(PlaybackEngineKind.FFMPEG_FALLBACK, ready.playbackEngine)
            val firstFrame = withTimeout(5_000L) {
                controller.frame.first { it != null }
            }
            assertNotNull("禁用 libmpv 回退 FFmpeg 时仍应输出首帧", firstFrame)

            controller.play()
            val advanced = withTimeout(8_000L) {
                controller.positionMillisFlow.first { it >= 250L }
            }
            assertTrue("回退 FFmpeg 播放后进度必须推进，实际=${advanced}ms", advanced >= 250L)

            controller.pause()
            val pausedState = withTimeout(3_000L) {
                controller.state.first { it.phase == PlaybackPhase.PAUSED }
            }
            assertFalse(pausedState.isPlaying)
        } finally {
            controller.close()
            if (previousProp == null) {
                System.clearProperty("melocap.disableLibmpv")
            } else {
                System.setProperty("melocap.disableLibmpv", previousProp)
            }
            LibMpvRuntime.resetForTest()
        }
    }

    @Test(timeout = 30_000L)
    fun `PlaybackController libmpv advances cleanly across two segments to ENDED`() = runBlocking {
        assumeTrue("需要本机可用 libmpv-2.dll", LibMpvRuntime.isAvailable)
        val ffmpeg = FFmpegEngine.resolveFfmpegPath("")
        assumeTrue("需要本机可用 ffmpeg 生成测试样本", ffmpeg != "ffmpeg" && File(ffmpeg).isFile)

        val seg1 = tempFolder.newFile("libmpv-seg1.mp4")
        val seg2 = tempFolder.newFile("libmpv-seg2.mp4")
        generateSampleMp4(ffmpeg, seg1, durationSeconds = 1)
        generateSampleMp4(ffmpeg, seg2, durationSeconds = 1)

        val controller = PlaybackController(ffmpeg, listOf(seg1, seg2))
        try {
            controller.open()
            val ready = withTimeout(10_000L) {
                controller.state.first { it.phase == PlaybackPhase.PAUSED || it.phase == PlaybackPhase.FAILED }
            }
            assertEquals(ready.error, PlaybackPhase.PAUSED, ready.phase)
            assertEquals(2, ready.segmentCount)

            controller.play()
            val reachedSecond = withTimeout(10_000L) {
                controller.state.first { it.segmentIndex == 1 || it.phase == PlaybackPhase.FAILED }
            }
            assertEquals("首段 EOF 后必须自动切到第 2 段", 1, reachedSecond.segmentIndex)

            val ended = withTimeout(10_000L) {
                controller.state.first { it.phase == PlaybackPhase.ENDED || it.phase == PlaybackPhase.FAILED }
            }
            assertEquals("两段播完后必须进入 ENDED 态，不得卡在 PLAYING", PlaybackPhase.ENDED, ended.phase)
        } finally {
            controller.close()
        }
    }

    @Test(timeout = 30_000L)
    fun `PlaybackController libmpv does not hang when seeking to EOF during playback or paused resume`() = runBlocking {
        assumeTrue("需要本机可用 libmpv-2.dll", LibMpvRuntime.isAvailable)
        val ffmpeg = FFmpegEngine.resolveFfmpegPath("")
        assumeTrue("需要本机可用 ffmpeg 生成测试样本", ffmpeg != "ffmpeg" && File(ffmpeg).isFile)

        val sample = tempFolder.newFile("libmpv-eof-seek.mp4")
        generateSampleMp4(ffmpeg, sample, durationSeconds = 3)

        val controller = PlaybackController(ffmpeg, listOf(sample))
        try {
            controller.open()
            val ready = withTimeout(10_000L) {
                controller.state.first { it.phase == PlaybackPhase.PAUSED || it.phase == PlaybackPhase.FAILED }
            }
            assertEquals(ready.error, PlaybackPhase.PAUSED, ready.phase)
            assertEquals(PlaybackEngineKind.LIBMPV, ready.playbackEngine)

            // 场景 1：播放中拖到末尾（落在 350ms seek 保护窗内触发 eof-reached=true），必须正常进 ENDED
            controller.play()
            withTimeout(5_000L) { controller.state.first { it.phase == PlaybackPhase.PLAYING } }
            controller.seekTo(ready.durationMillis)
            val endedAfterPlaySeek = withTimeout(8_000L) {
                controller.state.first { it.phase == PlaybackPhase.ENDED || it.phase == PlaybackPhase.FAILED }
            }
            assertEquals("播放中拖到文件尾必须进入 ENDED，不得卡死在 PLAYING", PlaybackPhase.ENDED, endedAfterPlaySeek.phase)

            // 场景 2：回到中段暂停 -> 暂停态拖到末尾 -> 等待 mpv 到尾 -> 再点播放，也必须正常进 ENDED
            controller.seekTo(1_000L)
            withTimeout(5_000L) { controller.state.first { it.phase == PlaybackPhase.PAUSED } }
            delay(200L)
            controller.seekTo(ready.durationMillis)
            delay(500L)
            controller.play()
            val endedAfterPausedResume = withTimeout(8_000L) {
                controller.state.first { it.phase == PlaybackPhase.ENDED || it.phase == PlaybackPhase.FAILED }
            }
            assertEquals("暂停态拖到文件尾再点播放必须进入 ENDED", PlaybackPhase.ENDED, endedAfterPausedResume.phase)
        } finally {
            controller.close()
        }
    }

    @Test(timeout = 30_000L)
    fun `PlaybackController libmpv corrects under-reported segment duration on EOF and loops AB near EOF`() = runBlocking {
        assumeTrue("需要本机可用 libmpv-2.dll", LibMpvRuntime.isAvailable)
        val ffmpeg = FFmpegEngine.resolveFfmpegPath("")
        assumeTrue("需要本机可用 ffmpeg 生成测试样本", ffmpeg != "ffmpeg" && File(ffmpeg).isFile)

        val seg1 = tempFolder.newFile("libmpv-short-meta-1.mp4")
        val seg2 = tempFolder.newFile("libmpv-short-meta-2.mp4")
        generateSampleMp4(ffmpeg, seg1, durationSeconds = 3)
        generateSampleMp4(ffmpeg, seg2, durationSeconds = 1)

        // 模拟直播 FLV 容器时长严重偏短（3s 段只报 1s）
        val controller = PlaybackController(ffmpeg, listOf(seg1, seg2)).apply {
            probeOverrideForTest = { input ->
                val real = MediaProbe.probeInput(ffmpeg, input)
                if ((input as? MediaInput.LocalFile)?.file == seg1) {
                    real.copy(durationMillis = 1_000L)
                } else {
                    real
                }
            }
        }
        try {
            controller.open()
            val ready = withTimeout(10_000L) {
                controller.state.first { it.phase == PlaybackPhase.PAUSED || it.phase == PlaybackPhase.FAILED }
            }
            assertEquals(ready.error, PlaybackPhase.PAUSED, ready.phase)
            assertTrue("初始总时长应反映偏短探测值（< 2500ms），实际=${ready.durationMillis}", ready.durationMillis < 2_500L)

            controller.play()
            val switched = withTimeout(12_000L) {
                controller.state.first { it.segmentIndex == 1 || it.phase == PlaybackPhase.FAILED }
            }
            assertEquals(1, switched.segmentIndex)
            assertTrue(
                "第 1 段 EOF 后应按实测时长修正总时长（> 3200ms），实际=${switched.durationMillis}",
                switched.durationMillis > 3_200L,
            )
            assertTrue(
                "切到第 2 段后全局位置不应回跳到 1000ms，实际=${controller.positionMillisFlow.value}",
                controller.positionMillisFlow.value >= 2_500L,
            )
        } finally {
            controller.close()
        }

        // A-B 循环终点紧贴文件尾时，EOF 必须触发回跳 A 而不是结束播放
        val abController = PlaybackController(ffmpeg, listOf(seg1))
        try {
            abController.open()
            val ready = withTimeout(10_000L) {
                abController.state.first { it.phase == PlaybackPhase.PAUSED || it.phase == PlaybackPhase.FAILED }
            }
            assertEquals(ready.error, PlaybackPhase.PAUSED, ready.phase)
            abController.seekTo(500L)
            delay(200L)
            abController.markAbRepeatStep() // 标 A ≈ 500ms
            abController.seekTo(ready.durationMillis)
            delay(200L)
            abController.markAbRepeatStep() // 标 B = durationMillis
            assertTrue("应激活 A-B 循环", abController.state.value.abRepeat.isActive)

            abController.seekTo((ready.durationMillis - 350L).coerceAtLeast(600L))
            abController.play()
            val loopedPos = withTimeout(8_000L) {
                abController.positionMillisFlow.first { it in 200L..1_400L }
            }
            assertTrue("B 点贴近文件尾时应回跳到 A 附近，实际=${loopedPos}ms", loopedPos <= 1_400L)
            assertEquals("A-B 循环回跳后仍应保持 PLAYING", PlaybackPhase.PLAYING, abController.state.value.phase)
        } finally {
            abController.close()
        }
    }

    @Test(timeout = 30_000L)
    fun `PlaybackController libmpv supports paused resize redraw, native frame stepping, and rapid segment cancel`() = runBlocking {
        assumeTrue("需要本机可用 libmpv-2.dll", LibMpvRuntime.isAvailable)
        val ffmpeg = FFmpegEngine.resolveFfmpegPath("")
        assumeTrue("需要本机可用 ffmpeg 生成测试样本", ffmpeg != "ffmpeg" && File(ffmpeg).isFile)

        val seg1 = tempFolder.newFile("libmpv-step-1.mp4")
        val seg2 = tempFolder.newFile("libmpv-step-2.mp4")
        generateSampleMp4(ffmpeg, seg1, durationSeconds = 3, width = 640, height = 360)
        generateSampleMp4(ffmpeg, seg2, durationSeconds = 2, width = 640, height = 360)

        val controller = PlaybackController(ffmpeg, listOf(seg1, seg2))
        try {
            controller.updateViewportSize(320, 180)
            controller.open()
            val ready = withTimeout(10_000L) {
                controller.state.first { it.phase == PlaybackPhase.PAUSED || it.phase == PlaybackPhase.FAILED }
            }
            assertEquals(ready.error, PlaybackPhase.PAUSED, ready.phase)
            val smallFrame = withTimeout(5_000L) { controller.frame.first { it != null } }!!
            assertEquals("小视口首帧应按 320x180 渲染", 320, smallFrame.width)

            // 暂停态放大视口：应主动重绘高清帧而不是停在旧小帧
            controller.updateViewportSize(640, 360)
            val resizedFrame = withTimeout(5_000L) {
                controller.frame.first { it != null && it.width == 640 && it.height == 360 }
            }
            assertNotNull("暂停态放大视口必须重绘 640x360 新帧", resizedFrame)

            // 原生逐帧步进：先跳到 1s，再向前/向后步进
            controller.seekTo(1_000L)
            delay(350L)
            val basePos = controller.positionMillisFlow.value
            controller.stepFrame(forward = true)
            val afterForward = withTimeout(5_000L) {
                controller.positionMillisFlow.first { it > basePos }
            }
            assertEquals(PlaybackPhase.PAUSED, controller.state.value.phase)
            assertTrue("向前步进 1 帧后时间戳必须前进（base=$basePos, after=$afterForward）", afterForward > basePos)

            controller.stepFrame(forward = false)
            val afterBackward = withTimeout(5_000L) {
                controller.positionMillisFlow.first { it < afterForward }
            }
            assertTrue("向后步进 1 帧后时间戳必须回退（prev=$afterForward, after=$afterBackward）", afterBackward < afterForward)

            // 快速跨段切换打断不得误判为失败回退 FFmpeg
            controller.seekTo(3_500L)
            controller.seekTo(500L)
            controller.seekTo(3_200L)
            val settled = withTimeout(10_000L) {
                controller.state.first { it.segmentIndex == 1 && it.phase == PlaybackPhase.PAUSED }
            }
            assertEquals("快速切段打断不得误触发 FFmpeg 回退", PlaybackEngineKind.LIBMPV, settled.playbackEngine)
        } finally {
            controller.close()
        }
    }

    @Test(timeout = 30_000L)
    fun `PlaybackController libmpv audio-only stepFrame pauses cleanly without desyncing playback state`() = runBlocking {
        assumeTrue("需要本机可用 libmpv-2.dll", LibMpvRuntime.isAvailable)
        val ffmpeg = FFmpegEngine.resolveFfmpegPath("")
        assumeTrue("需要本机可用 ffmpeg 生成测试样本", ffmpeg != "ffmpeg" && File(ffmpeg).isFile)

        val audioOnly = tempFolder.newFile("libmpv-audio-only.m4a")
        generateSampleAudioM4a(ffmpeg, audioOnly, durationSeconds = 4)

        val controller = PlaybackController(ffmpeg, listOf(audioOnly))
        try {
            controller.open()
            val ready = withTimeout(10_000L) {
                controller.state.first { it.phase == PlaybackPhase.PAUSED || it.phase == PlaybackPhase.FAILED }
            }
            assertEquals(ready.error, PlaybackPhase.PAUSED, ready.phase)
            assertTrue("应识别为纯音频文件", ready.isAudioOnly)
            assertEquals(PlaybackEngineKind.LIBMPV, ready.playbackEngine)

            controller.play()
            withTimeout(5_000L) { controller.positionMillisFlow.first { it >= 300L } }

            // 播放中对纯音频调用 stepFrame，必须同步切到 PAUSED 且冻结进度，随后点 play 可正常播到 ENDED
            controller.stepFrame(forward = true)
            val pausedState = withTimeout(3_000L) {
                controller.state.first { it.phase == PlaybackPhase.PAUSED }
            }
            assertEquals(PlaybackPhase.PAUSED, pausedState.phase)
            delay(350L)
            val pos1 = controller.positionMillisFlow.value
            delay(450L)
            val pos2 = controller.positionMillisFlow.value
            assertTrue("纯音频 stepFrame 后 libmpv 必须真正暂停（pos1=$pos1, pos2=$pos2）", kotlin.math.abs(pos2 - pos1) <= 100L)

            controller.seekTo(ready.durationMillis)
            delay(300L)
            controller.play()
            val ended = withTimeout(8_000L) {
                controller.state.first { it.phase == PlaybackPhase.ENDED || it.phase == PlaybackPhase.FAILED }
            }
            assertEquals("恢复播放后必须正常进入 ENDED", PlaybackPhase.ENDED, ended.phase)
        } finally {
            controller.close()
        }
    }

    private fun generateSampleAudioM4a(ffmpeg: String, output: File, durationSeconds: Int) {
        val process = ProcessBuilder(
            ffmpeg, "-y", "-hide_banner", "-v", "error",
            "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=$durationSeconds",
            "-c:a", "aac",
            output.absolutePath,
        ).redirectErrorStream(true).start()
        val stderr = process.inputStream.bufferedReader().readText()
        assertEquals("生成纯音频样本失败：$stderr", 0, process.waitFor())
    }

    private fun generateSampleMp4(
        ffmpeg: String,
        output: File,
        durationSeconds: Int,
        width: Int = 320,
        height: Int = 180,
    ) {
        val process = ProcessBuilder(
            ffmpeg, "-y", "-hide_banner", "-v", "error",
            "-f", "lavfi", "-i", "testsrc=size=${width}x${height}:rate=30:duration=$durationSeconds",
            "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=$durationSeconds",
            "-c:v", "libx264", "-pix_fmt", "yuv420p", "-g", "15",
            "-c:a", "aac", "-shortest",
            output.absolutePath,
        ).redirectErrorStream(true).start()
        val stderr = process.inputStream.bufferedReader().readText()
        assertEquals("生成样本失败：$stderr", 0, process.waitFor())
    }

    private fun activeFfmpegPids(): Set<Long> =
        ProcessHandle.allProcesses()
            .filter { proc ->
                val cmd = proc.info().command().orElse("").lowercase()
                cmd.endsWith("ffmpeg.exe") || cmd.endsWith("/ffmpeg") || cmd == "ffmpeg"
            }
            .map { it.pid() }
            .collect(java.util.stream.Collectors.toSet())
}
