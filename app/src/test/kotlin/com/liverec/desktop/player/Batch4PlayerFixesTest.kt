package com.liverec.desktop.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Locale

class Batch4PlayerFixesTest {

    @Test
    fun `scaleAudioMillis 按倍速换算有效时长并拦截非正输入`() {
        assertEquals(0L, AudioOutput.scaleAudioMillis(0L, 48_000, 1.0f))
        assertEquals(0L, AudioOutput.scaleAudioMillis(-10L, 48_000, 1.0f))
        assertEquals(0L, AudioOutput.scaleAudioMillis(48_000L, 0, 1.0f))
        assertEquals(0L, AudioOutput.scaleAudioMillis(48_000L, 48_000, 0f))

        assertEquals(2_000L, AudioOutput.scaleAudioMillis(48_000L, 48_000, 2.0f))
        assertEquals(1_500L, AudioOutput.scaleAudioMillis(48_000L, 48_000, 1.5f))
    }

    @Test
    fun `buildAtempoChain 与 buildFfmpegArgs 在逗号小数区域下仍输出点号参数`() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("", AudioOutput.buildAtempoChain(0f))
            assertEquals("", AudioOutput.buildAtempoChain(1.0f))
            assertEquals("atempo=2.0,atempo=2.0000", AudioOutput.buildAtempoChain(4.0f))
            assertEquals("atempo=0.5,atempo=0.5000", AudioOutput.buildAtempoChain(0.25f))
            assertEquals("atempo=1.2500", AudioOutput.buildAtempoChain(1.25f))

            val args = AudioOutput.buildFfmpegArgs(
                ffmpegPath = "ffmpeg",
                file = File("sample.flv"),
                startMillis = 3_500L,
                speed = 1.5f,
                sampleRate = 48_000,
                channels = 2,
            )
            assertTrue("期望包含带小数点的 -ss 秒数: $args", args.contains("3.500"))
            assertTrue("期望包含带小数点的 atempo 参数: $args", args.contains("atempo=1.5000"))
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun `resolveFps 过滤异常伪帧率并在缺失时回退到 30fps`() {
        assertEquals(29.97, MediaProbe.resolveFps("1000/1", "30000/1001"), 0.01)
        assertEquals(30.0, MediaProbe.resolveFps("1000/1", "0/0"), 0.001)
        assertEquals(60.0, MediaProbe.resolveFps("60/1", "30/1"), 0.001)
        assertEquals(30.0, MediaProbe.resolveFps(null, null), 0.001)
    }

    @Test
    fun `resolveFfprobe 优先定位同目录兄弟可执行文件`() {
        val tempDir = Files.createTempDirectory("ffprobe-resolve-test").toFile()
        try {
            val ffmpeg = File(tempDir, "ffmpeg.exe").apply { writeText("") }
            assertEquals("ffprobe", MediaProbe.resolveFfprobe(ffmpeg.absolutePath))

            val siblingNoExt = File(tempDir, "ffprobe").apply { writeText("") }
            assertEquals(siblingNoExt.absolutePath, MediaProbe.resolveFfprobe(ffmpeg.absolutePath))

            val siblingExe = File(tempDir, "ffprobe.exe").apply { writeText("") }
            assertEquals(siblingExe.absolutePath, MediaProbe.resolveFfprobe(ffmpeg.absolutePath))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `FfmpegVideoSource 对零宽高或像素字节溢出输入安全跳过解码`() {
        val zeroWidthInfo = MediaInfo(
            width = 0,
            height = 720,
            fps = 30.0,
            durationMillis = 1_000L,
            hasVideo = true,
            hasAudio = true,
            videoCodec = "h264",
            audioCodec = "aac",
        )
        val zeroSource = FfmpegVideoSource("ffmpeg", File("missing.flv"), zeroWidthInfo)
        assertEquals(0, zeroSource.frameBytes)
        zeroSource.start(0L)
        zeroSource.stop()

        val overflowInfo = zeroWidthInfo.copy(width = Int.MAX_VALUE / 2, height = 2)
        val overflowSource = FfmpegVideoSource("ffmpeg", File("missing.flv"), overflowInfo)
        assertEquals(0, overflowSource.frameBytes)
        overflowSource.start(0L)
        overflowSource.stop()
    }

    @Test
    fun `PlaybackController 空列表直接失败且未就绪时 seekTo 安全记录位置`() {
        val emptyController = PlaybackController("ffmpeg", emptyList())
        try {
            emptyController.open()
            assertEquals(PlaybackPhase.FAILED, emptyController.state.value.phase)
            assertNotNull(emptyController.state.value.error)
        } finally {
            emptyController.close()
        }

        val dummyController = PlaybackController("ffmpeg", listOf(File("nonexistent.flv")))
        try {
            dummyController.seekTo(5_000L)
            assertEquals(5_000L, dummyController.state.value.positionMillis)
        } finally {
            dummyController.close()
        }
    }
}
