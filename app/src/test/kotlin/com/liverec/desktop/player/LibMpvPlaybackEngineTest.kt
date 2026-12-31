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

    private fun generateSampleMp4(ffmpeg: String, output: File, durationSeconds: Int) {
        val process = ProcessBuilder(
            ffmpeg, "-y", "-hide_banner", "-v", "error",
            "-f", "lavfi", "-i", "testsrc=size=320x180:rate=30:duration=$durationSeconds",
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
