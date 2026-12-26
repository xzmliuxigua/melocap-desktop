package com.liverec.desktop.recorder

import com.liverec.desktop.player.MediaInfo
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.postprocess.ConversionController
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.postprocess.RemuxWorker
import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.platform.StreamNotAvailableException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class RemuxAndGreenScreenFixTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun avcSeqHeader(profileMarker: Byte): ByteArray =
        byteArrayOf(0x17, 0x00, 0x00, 0x00, 0x00, 0x01, profileMarker, 0x00, 0x1F)

    private fun avcSeqEnd(): ByteArray =
        byteArrayOf(0x17, 0x02, 0x00, 0x00, 0x00)

    private fun avcKeyFrame(marker: Byte = 0x65): ByteArray =
        byteArrayOf(0x17, 0x01, 0x00, 0x00, 0x00, marker)

    private fun avcInterFrame(marker: Byte = 0x41): ByteArray =
        byteArrayOf(0x27, 0x01, 0x00, 0x00, 0x00, marker)

    private fun aacSeqHeader(marker: Byte = 0x12): ByteArray =
        byteArrayOf(0xAF.toByte(), 0x00, marker, 0x10)

    private fun aacFrame(): ByteArray =
        byteArrayOf(0xAF.toByte(), 0x01, 0x21, 0x43)

    @Test
    fun `Flv inspectFlvFile detects intra-segment SPS change and probeFlvDurationMillis reads exact span`() {
        val clean = File(temp.root, "clean.flv")
        clean.outputStream().use { out ->
            Flv.writeFileHeader(out)
            Flv.writeTag(out, FlvTag(Flv.TAG_VIDEO, 0L, avcSeqHeader(0x4D)), 0L)
            Flv.writeTag(out, FlvTag(Flv.TAG_AUDIO, 0L, aacSeqHeader(0x12)), 0L)
            Flv.writeTag(out, FlvTag(Flv.TAG_VIDEO, 1_000L, avcKeyFrame()), 1_000L)
            Flv.writeTag(out, FlvTag(Flv.TAG_AUDIO, 1_020L, aacFrame()), 1_020L)
            Flv.writeTag(out, FlvTag(Flv.TAG_VIDEO, 6_500L, avcInterFrame()), 6_500L)
        }
        val cleanInspect = checkNotNull(Flv.inspectFlvFile(clean))
        assertEquals(1, cleanInspect.distinctVideoConfigs.size)
        assertEquals(1, cleanInspect.distinctAudioConfigs.size)
        assertTrue(cleanInspect.hasVideo)
        assertTrue(cleanInspect.hasAudio)
        assertEquals(5_500L, cleanInspect.durationMillis)
        assertEquals(5_500L, Flv.probeFlvDurationMillis(clean))

        val mixed = File(temp.root, "mixed.flv")
        mixed.outputStream().use { out ->
            Flv.writeFileHeader(out)
            Flv.writeTag(out, FlvTag(Flv.TAG_VIDEO, 0L, avcSeqHeader(0x4D)), 0L)
            Flv.writeTag(out, FlvTag(Flv.TAG_VIDEO, 100L, avcKeyFrame()), 100L)
            Flv.writeTag(out, FlvTag(Flv.TAG_VIDEO, 2_000L, avcSeqHeader(0x64)), 2_000L)
            Flv.writeTag(out, FlvTag(Flv.TAG_VIDEO, 2_100L, avcKeyFrame()), 2_100L)
        }
        val mixedInspect = checkNotNull(Flv.inspectFlvFile(mixed))
        assertEquals(2, mixedInspect.distinctVideoConfigs.size)
    }

    @Test
    fun `FlvRecorder rotates cleanly on mid-stream videoConfig change and drops sequence-end and orphan non-IDR`() = runBlocking {
        val bytes = ByteArrayOutputStream().apply {
            Flv.writeFileHeader(this)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 0L, avcSeqHeader(0x4D)), 0L)
            Flv.writeTag(this, FlvTag(Flv.TAG_AUDIO, 0L, aacSeqHeader(0x12)), 0L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 100L, avcKeyFrame(0x65)), 100L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 500L, avcInterFrame(0x41)), 500L)
            // 推流端切码率/分辨率：先发 sequence end，再发新的 SPS/PPS，中间夹杂一帧孤立非关键帧，然后发新关键帧
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 800L, avcSeqEnd()), 800L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 900L, avcSeqHeader(0x64)), 900L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 950L, avcInterFrame(0x42)), 950L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 1_000L, avcKeyFrame(0x66)), 1_000L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 1_400L, avcInterFrame(0x43)), 1_400L)
        }.toByteArray()

        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(bytes.toResponseBody())
                .build()
        }.build()

        val dir = temp.newFolder("config-change-session")
        val calls = AtomicInteger()
        val recorder = FlvRecorder(
            sessionDir = dir,
            resolve = {
                if (calls.getAndIncrement() > 0) throw StreamNotAvailableException("done")
                StreamInfo(url = "http://localhost/stream.flv", format = StreamFormat.FLV)
            },
            client = client,
        )

        withTimeout(8_000L) { recorder.run() }

        val segments = RecordingStorage.segments(dir)
        assertEquals("SPS/PPS 变更必须自动切为 2 个独立分段", 2, segments.size)

        val seg0 = checkNotNull(Flv.inspectFlvFile(segments[0]))
        val seg1 = checkNotNull(Flv.inspectFlvFile(segments[1]))
        assertEquals("分段 0 不应混入第二套 SPS/PPS", 1, seg0.distinctVideoConfigs.size)
        assertEquals("分段 1 不应混入两套 SPS/PPS", 1, seg1.distinctVideoConfigs.size)
        assertFalse(
            "两段应各自持有新旧两套不同的视频序列头",
            seg0.distinctVideoConfigs.first().contentEquals(seg1.distinctVideoConfigs.first()),
        )
    }

    @Test
    fun `ConversionController delete-source guard requires 90 percent total and intact video track`() {
        assertTrue(
            ConversionController.shouldDeleteSourceSegments(
                metaDurationMillis = 7_200_000L,
                outputExists = true,
                outputBytes = 500_000_000L,
                outputHasStream = true,
                outputDurationMillis = 7_100_000L,
                hasVideo = true,
                videoDurationMillis = 7_050_000L,
                audioDurationMillis = 7_100_000L,
            ),
        )

        // 2 小时直播但 MP4 仅剩 1 小时视频 + 2 小时音频（典型后半段绿屏/截断）-> 严禁删源！
        assertFalse(
            "视频轨明显短于音频轨时严禁删除原始 FLV 分段",
            ConversionController.shouldDeleteSourceSegments(
                metaDurationMillis = 7_200_000L,
                outputExists = true,
                outputBytes = 300_000_000L,
                outputHasStream = true,
                outputDurationMillis = 7_150_000L,
                hasVideo = true,
                videoDurationMillis = 3_600_000L,
                audioDurationMillis = 7_150_000L,
            ),
        )

        // 70% 总时长（以前 50% 会误删，现在 90% 拦截）
        assertFalse(
            "仅 70% 时长的转封装成品不应删除原始分段",
            ConversionController.shouldDeleteSourceSegments(
                metaDurationMillis = 7_200_000L,
                outputExists = true,
                outputBytes = 200_000_000L,
                outputHasStream = true,
                outputDurationMillis = 5_000_000L,
                hasVideo = true,
                videoDurationMillis = 5_000_000L,
                audioDurationMillis = 5_000_000L,
            ),
        )

        // isRemuxOutputHealthy 捕获容器总时长截断（含纯音频或 videoDurationMillis==0 场景）
        val truncatedAudioOnly = MediaInfo(
            width = 0,
            height = 0,
            fps = 0.0,
            durationMillis = 3_600_000L,
            hasVideo = false,
            hasAudio = true,
            videoCodec = "",
            audioCodec = "aac",
        )
        assertFalse(
            "纯音频流截断一半时健康校验必须判不通过",
            RemuxWorker.isRemuxOutputHealthy(truncatedAudioOnly, expectVideo = false, expectedTotalDurationMillis = 7_200_000L),
        )
    }

    @Test
    fun `audio-only FLV with 0x05 video flag in header still opens segment after fallback tags`() = runBlocking {
        val bytes = ByteArrayOutputStream().apply {
            // 默认 FLV 文件头带 0x05（音视频位均置 1），模拟纯音频 CDN 固定写 0x05
            Flv.writeFileHeader(this)
            Flv.writeTag(this, FlvTag(Flv.TAG_AUDIO, 0L, aacSeqHeader(0x12)), 0L)
            for (i in 1..40) {
                Flv.writeTag(this, FlvTag(Flv.TAG_AUDIO, i * 20L, aacFrame()), i * 20L)
            }
        }.toByteArray()

        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(bytes.toResponseBody())
                .build()
        }.build()

        val dir = temp.newFolder("audio-only-0x05-session")
        val calls = AtomicInteger()
        val recorder = FlvRecorder(
            sessionDir = dir,
            resolve = {
                if (calls.getAndIncrement() > 0) throw StreamNotAvailableException("done")
                StreamInfo(url = "http://localhost/audio.flv", format = StreamFormat.FLV)
            },
            client = client,
        )

        withTimeout(8_000L) { recorder.run() }

        val segments = RecordingStorage.segments(dir)
        assertEquals("纯音频流即使文件头带 0x05 视频位也必须正常开段落盘", 1, segments.size)
        assertTrue(segments.single().length() > 0L)
    }

    @Test(timeout = 60_000L)
    fun `real FFmpeg remux detects heterogeneous FLV resolutions and auto-reencodes full duration MP4`() = runBlocking {
        val ffmpeg = locateLocalFfmpeg() ?: return@runBlocking
        val sessionDir = temp.newFolder("hetero-flv-session")
        val seg0 = File(sessionDir, "seg_000.flv")
        val seg1 = File(sessionDir, "seg_001.flv")

        // 生成两段分辨率不同的真实 FLV（640x360 2s + 320x240 2s），复现直播中途切分辨率场景
        assertTrue(
            runFfmpeg(
                ffmpeg,
                "-y", "-f", "lavfi", "-i", "testsrc2=size=640x360:rate=30:duration=2",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=2",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-ar", "48000", "-ac", "2",
                "-f", "flv", seg0.absolutePath,
            ),
        )
        assertTrue(
            runFfmpeg(
                ffmpeg,
                "-y", "-f", "lavfi", "-i", "testsrc2=size=320x240:rate=30:duration=2",
                "-f", "lavfi", "-i", "sine=frequency=880:sample_rate=48000:duration=2",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-ar", "48000", "-ac", "2",
                "-f", "flv", seg1.absolutePath,
            ),
        )

        val compat = RemuxWorker.inspectSegmentsForRemux(listOf(seg0, seg1), ffmpeg)
        assertFalse("不同分辨率的 FLV 分段必须判定为不可直接 stream copy", compat.canCopyConcat)
        assertEquals(640, compat.targetWidth)
        assertEquals(360, compat.targetHeight)

        val outputMp4 = RemuxWorker.remuxToMp4(sessionDir, ffmpegBin = ffmpeg)
        assertNotNull("异构分段应自动回退归一化重编码并产出可用 MP4", outputMp4)
        assertTrue(outputMp4!!.isFile && outputMp4.length() > 0L)

        val info = MediaProbe.probe(outputMp4, ffmpeg)
        assertTrue("成品必须包含完整视频轨", info.hasVideo)
        assertTrue("成品必须包含完整音频轨", info.hasAudio)
        assertEquals(640, info.width)
        assertEquals(360, info.height)
        assertTrue(
            "成品总时长应覆盖全部两段（约 4s），实际=${info.durationMillis}ms",
            info.durationMillis in 3_600L..4_600L,
        )
        val effectiveVideoDur = info.videoDurationMillis.takeIf { it > 0L } ?: info.durationMillis
        assertTrue(
            "成品视频轨时长不能截断，实际=${effectiveVideoDur}ms",
            effectiveVideoDur in 3_600L..4_600L,
        )
    }

    private fun locateLocalFfmpeg(): String? {
        val candidates = listOf(
            File("LiveRecDesktop-1.0.0-windows-x64-20261120-fonts-exe-portable/ffmpeg.exe"),
            File("../LiveRecDesktop-1.0.0-windows-x64-20261120-fonts-exe-portable/ffmpeg.exe"),
            File(FFmpegEngine.resolveFfmpegPath()),
        )
        return candidates.firstOrNull { it.isFile }?.absolutePath
    }

    private fun runFfmpeg(ffmpeg: String, vararg args: String): Boolean {
        val proc = ProcessBuilder(listOf(ffmpeg) + args)
            .redirectErrorStream(true)
            .start()
        proc.inputStream.bufferedReader().readText()
        return proc.waitFor(30, TimeUnit.SECONDS) && proc.exitValue() == 0
    }
}
