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
        assertEquals("VA", cleanInspect.streamOrder)
        assertEquals(5_500L, cleanInspect.durationMillis)
        assertEquals(5_500L, Flv.probeFlvDurationMillis(clean))

        val audioFirst = File(temp.root, "audio_first.flv")
        audioFirst.outputStream().use { out ->
            Flv.writeFileHeader(out)
            Flv.writeTag(out, FlvTag(Flv.TAG_AUDIO, 0L, aacSeqHeader(0x12)), 0L)
            Flv.writeTag(out, FlvTag(Flv.TAG_VIDEO, 0L, avcSeqHeader(0x4D)), 0L)
            Flv.writeTag(out, FlvTag(Flv.TAG_AUDIO, 100L, aacFrame()), 100L)
            Flv.writeTag(out, FlvTag(Flv.TAG_VIDEO, 120L, avcKeyFrame()), 120L)
        }
        val audioFirstInspect = checkNotNull(Flv.inspectFlvFile(audioFirst))
        assertEquals("AV", audioFirstInspect.streamOrder)

        // Enhanced FLV command packet (frameType == 5, packetType == 0) 绝不能被误判为视频序列头
        val enhancedCommand = FlvTag(
            Flv.TAG_VIDEO,
            0L,
            byteArrayOf(0xD0.toByte(), 'h'.code.toByte(), 'v'.code.toByte(), 'c'.code.toByte(), '1'.code.toByte()),
        )
        assertFalse(enhancedCommand.isVideoConfig)
        val enhancedSeqStart = FlvTag(
            Flv.TAG_VIDEO,
            0L,
            byteArrayOf(0x90.toByte(), 'h'.code.toByte(), 'v'.code.toByte(), 'c'.code.toByte(), '1'.code.toByte()),
        )
        assertTrue(enhancedSeqStart.isVideoConfig)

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
            for (i in 1..140) {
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

    @Test(timeout = 60_000L)
    fun `real FFmpeg remux losslessly normalizes swapped audio-video stream order without decode errors`() = runBlocking {
        val ffmpeg = locateLocalFfmpeg() ?: return@runBlocking
        val sessionDir = temp.newFolder("swapped-stream-order-session")
        val seg0 = File(sessionDir, "seg_000.flv")
        val seg1 = File(sessionDir, "seg_001.flv")

        // seg_000: stream 0 = audio, stream 1 = video（25fps 整 40ms 帧步长，消除 FLV 1ms 时基舍入噪点）
        assertTrue(
            runFfmpeg(
                ffmpeg,
                "-y", "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=2",
                "-f", "lavfi", "-i", "testsrc2=size=640x360:rate=25:duration=2",
                "-map", "0:a", "-map", "1:v",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-ar", "48000", "-ac", "2",
                "-f", "flv", seg0.absolutePath,
            ),
        )
        // seg_001: stream 0 = video, stream 1 = audio
        assertTrue(
            runFfmpeg(
                ffmpeg,
                "-y", "-f", "lavfi", "-i", "testsrc2=size=640x360:rate=25:duration=2",
                "-f", "lavfi", "-i", "sine=frequency=880:sample_rate=48000:duration=2",
                "-map", "0:v", "-map", "1:a",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-ar", "48000", "-ac", "2",
                "-f", "flv", seg1.absolutePath,
            ),
        )

        val compat = RemuxWorker.inspectSegmentsForRemux(listOf(seg0, seg1), ffmpeg)
        assertTrue("编码参数一致时应保持无损拼接", compat.canCopyConcat)
        assertTrue("流序号倒置必须触发无损流序号归一化", compat.needsStreamOrderNormalize)

        val outputMp4 = RemuxWorker.remuxToMp4(sessionDir, ffmpegBin = ffmpeg)
        assertNotNull("流序号倒置分段应无损归一化并成功输出 MP4", outputMp4)
        val info = MediaProbe.probe(outputMp4!!, ffmpeg)
        assertTrue(info.hasVideo && info.hasAudio)
        assertTrue("总时长应覆盖两段（约 4s），实际=${info.durationMillis}ms", info.durationMillis in 3_600L..4_600L)

        // 验证全文件零解码错误（旧版此处会报 missing picture / channel element is not allocated）
        val decodeProc = ProcessBuilder(listOf(ffmpeg, "-v", "error", "-i", outputMp4.absolutePath, "-f", "null", "-"))
            .redirectErrorStream(true)
            .start()
        val decodeErr = decodeProc.inputStream.bufferedReader().readText().trim()
        assertTrue(decodeProc.waitFor(30, TimeUnit.SECONDS) && decodeProc.exitValue() == 0)
        assertEquals("合并后的 MP4 解码必须零报错，实际 stderr=$decodeErr", "", decodeErr)
    }

    @Test
    fun `FlvRecorder waits beyond 25 leading audio frames and cleanly rotates if video arrives after audio start`() = runBlocking {
        // 场景 1：前 40 条音频帧后才到达视频序列头与关键帧 -> 单段视频优先，不误切纯音频首段
        val delayedVideoBytes = ByteArrayOutputStream().apply {
            Flv.writeFileHeader(this)
            Flv.writeTag(this, FlvTag(Flv.TAG_AUDIO, 0L, aacSeqHeader(0x12)), 0L)
            for (i in 1..40) {
                Flv.writeTag(this, FlvTag(Flv.TAG_AUDIO, i * 20L, aacFrame()), i * 20L)
            }
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 820L, avcSeqHeader(0x4D)), 820L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 840L, avcKeyFrame()), 840L)
            Flv.writeTag(this, FlvTag(Flv.TAG_AUDIO, 860L, aacFrame()), 860L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 880L, avcInterFrame()), 880L)
        }.toByteArray()

        val client1 = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(delayedVideoBytes.toResponseBody()).build()
        }.build()
        val dir1 = temp.newFolder("delayed-video-session")
        val calls1 = AtomicInteger()
        FlvRecorder(
            sessionDir = dir1,
            resolve = {
                if (calls1.getAndIncrement() > 0) throw StreamNotAvailableException("done")
                StreamInfo(url = "http://localhost/delayed.flv", format = StreamFormat.FLV)
            },
            client = client1,
        ).run()
        val segs1 = RecordingStorage.segments(dir1)
        assertEquals(1, segs1.size)
        val insp1 = checkNotNull(Flv.inspectFlvFile(segs1.single()))
        assertEquals("VA", insp1.streamOrder)

        // 场景 2：超过 120 条音频帧先开了纯音频段，随后视频序列头抵达 -> 自动无损切出新段隔离
        val lateVideoAfterOpenBytes = ByteArrayOutputStream().apply {
            Flv.writeFileHeader(this)
            Flv.writeTag(this, FlvTag(Flv.TAG_AUDIO, 0L, aacSeqHeader(0x12)), 0L)
            for (i in 1..140) {
                Flv.writeTag(this, FlvTag(Flv.TAG_AUDIO, i * 20L, aacFrame()), i * 20L)
            }
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 2_820L, avcSeqHeader(0x4D)), 2_820L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 2_840L, avcKeyFrame()), 2_840L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 2_880L, avcInterFrame()), 2_880L)
        }.toByteArray()

        val client2 = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(lateVideoAfterOpenBytes.toResponseBody()).build()
        }.build()
        val dir2 = temp.newFolder("late-video-rotate-session")
        val calls2 = AtomicInteger()
        FlvRecorder(
            sessionDir = dir2,
            resolve = {
                if (calls2.getAndIncrement() > 0) throw StreamNotAvailableException("done")
                StreamInfo(url = "http://localhost/late.flv", format = StreamFormat.FLV)
            },
            client = client2,
        ).run()
        val segs2 = RecordingStorage.segments(dir2)
        assertEquals("纯音频开段后才收到视频头应切出 2 个独立分段", 2, segs2.size)
        val insp2a = checkNotNull(Flv.inspectFlvFile(segs2[0]))
        val insp2b = checkNotNull(Flv.inspectFlvFile(segs2[1]))
        assertTrue(!insp2a.hasVideo && insp2a.hasAudio)
        assertTrue(insp2b.hasVideo)
        assertEquals("VA", insp2b.streamOrder)
    }

    @Test(timeout = 30_000L)
    fun `RemuxWorker aborts cleanly when non-empty segment fails probe instead of fabricating black video`() = runBlocking {
        val ffmpeg = locateLocalFfmpeg() ?: return@runBlocking
        val sessionDir = temp.newFolder("probe-fail-session")
        val seg0 = File(sessionDir, "seg_000.flv")
        val seg1 = File(sessionDir, "seg_001.flv")
        assertTrue(
            runFfmpeg(
                ffmpeg,
                "-y", "-f", "lavfi", "-i", "testsrc2=size=640x360:rate=30:duration=1",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=1",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-ar", "48000", "-ac", "2",
                "-f", "flv", seg0.absolutePath,
            ),
        )
        // 非空但损坏/无法被 ffprobe 解析的伪造分段
        seg1.writeBytes(ByteArray(2048) { 0x5A })

        val compat = RemuxWorker.inspectSegmentsForRemux(listOf(seg0, seg1), ffmpeg)
        assertNotNull("非空分段探测失败必须标明 probeFailedReason", compat.probeFailedReason)
        assertFalse(compat.canCopyConcat)

        val result = RemuxWorker.remuxToMp4(sessionDir, ffmpegBin = ffmpeg)
        assertEquals("探测失败时必须中止合并，绝不产出黑屏静音 MP4", null, result)
        assertFalse(File(sessionDir, RecordingStorage.MP4_NAME).exists())
        assertTrue(seg0.isFile && seg1.isFile)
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
