package com.liverec.desktop.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * 播放内核的端到端测试：真的拉起 ffmpeg 去解一段录制文件。
 *
 * ## 为什么要 assumeTrue 而不是直接跑
 *
 * 这个测试依赖两样机器上的东西：ffmpeg 可执行文件、一段真实录制产物。
 * 换台机器就没有了。用 `Assume` 跳过而不是失败，是为了让 CI/别人的环境
 * 仍然能跑完其余测试，但本机（有样本）必须真的验证。
 *
 * ## 它到底验证了什么
 *
 * 1. ffprobe 能读出宽高与帧率 —— 决定画面能不能按正确比例显示；
 * 2. `-ss` 之后能读到帧 —— 决定 seek 能不能用；
 * 3. 解出的帧字节数严格等于 `宽 × 高 × 4` —— 决定画面会不会花屏
 *    （错一个字节，整幅图就斜着错位）。
 */
class PlayerKernelTest {

    private val ffmpeg = findFfmpeg()
    private val sample = File(
        System.getProperty("user.home") ?: ".",
        "LiveRecRecordings/bilibili_23197314/20261014_225750/seg_000.flv",
    )

    private fun findFfmpeg(): String? {
        val candidates = listOf(
            "C:/ffmpeg/ffmpeg-8.1.2-essentials_build/bin/ffmpeg.exe",
            "C:/ffmpeg/bin/ffmpeg.exe",
            "ffmpeg",
        )
        return candidates.firstOrNull { path ->
            if (path == "ffmpeg") false else File(path).exists()
        }
    }

    @Test
    fun `ffprobe 能读出真实录制的宽高与帧率`() {
        assumeTrue("没有 ffmpeg 可执行文件", ffmpeg != null)
        assumeTrue("没有测试样本", sample.exists())

        val info = MediaProbe.probe(sample, ffmpeg!!)
        assertEquals(1280, info.width)
        assertEquals(720, info.height)
        assertTrue("帧率应大于 0，实际 ${info.fps}", info.fps > 0.0)
        assertTrue("应该识别出视频流", info.hasVideo)
        assertTrue("应该识别出音频流", info.hasAudio)
        assertEquals("h264", info.videoCodec)
    }

    @Test
    fun `从头解码能读到帧，且每帧字节数精确匹配`() {
        assumeTrue("没有 ffmpeg 可执行文件", ffmpeg != null)
        assumeTrue("没有测试样本", sample.exists())

        val info = MediaProbe.probe(sample, ffmpeg!!)
        val source = FfmpegVideoSource(ffmpeg, sample, info)
        try {
            source.start(0L)
            val frame = source.readFrame()
            assertTrue("首帧不应为空", frame != null)
            assertEquals(1280 * 720 * 4, frame!!.size)

            var count = 1
            while (count < 10) {
                val next = source.readFrame() ?: break
                assertEquals(1280 * 720 * 4, next.size)
                count++
            }
            assertTrue("至少应解出 10 帧，实际 $count", count >= 10)
        } finally {
            source.stop()
        }
    }

    @Test
    fun `seek 到中途仍能拿到完整帧`() {
        assumeTrue("没有 ffmpeg 可执行文件", ffmpeg != null)
        assumeTrue("没有测试样本", sample.exists())

        val info = MediaProbe.probe(sample, ffmpeg!!)
        val source = FfmpegVideoSource(ffmpeg, sample, info)
        try {
            source.start(3_000L)
            val frame = source.readFrame()
            assertTrue("seek 后首帧不应为空", frame != null)
            assertEquals(1280 * 720 * 4, frame!!.size)
        } finally {
            source.stop()
        }
    }

    @Test
    fun `stop 之后读帧立刻返回 null，不会卡死`() {
        assumeTrue("没有 ffmpeg 可执行文件", ffmpeg != null)
        assumeTrue("没有测试样本", sample.exists())

        val info = MediaProbe.probe(sample, ffmpeg!!)
        val source = FfmpegVideoSource(ffmpeg, sample, info)
        source.start(0L)
        source.readFrame()
        source.stop()

        val started = System.currentTimeMillis()
        val after = source.readFrame()
        val cost = System.currentTimeMillis() - started
        assertEquals(null, after)
        assertTrue("stop 后 readFrame 应立即返回，实际耗时 ${cost}ms", cost < 1_000L)
    }
}
