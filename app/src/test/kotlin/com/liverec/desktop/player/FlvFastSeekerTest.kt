package com.liverec.desktop.player

import com.liverec.desktop.editing.ExportSlice
import com.liverec.desktop.recorder.Flv
import com.liverec.desktop.recorder.FlvReader
import com.liverec.desktop.recorder.FlvTag
import com.liverec.desktop.recorder.SegmentWriter
import com.liverec.desktop.ui.editing.PreviewPlayer
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.buffer
import okio.source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FlvFastSeekerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val ffmpeg = findFfmpeg()

    private fun findFfmpeg(): String? {
        val candidates = listOf(
            "C:/ffmpeg/ffmpeg-8.1.2-essentials_build/bin/ffmpeg.exe",
            "C:/ffmpeg/bin/ffmpeg.exe",
        )
        return candidates.firstOrNull { File(it).isFile }
    }

    @Before
    fun clearCache() {
        FlvFastSeeker.clearCacheForTest()
    }

    private fun writeAmf0String(out: ByteArrayOutputStream, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        out.write(0x02)
        out.write((bytes.size ushr 8) and 0xFF)
        out.write(bytes.size and 0xFF)
        out.write(bytes)
    }

    private fun writeAmf0PropertyName(out: ByteArrayOutputStream, name: String) {
        val bytes = name.toByteArray(Charsets.UTF_8)
        out.write((bytes.size ushr 8) and 0xFF)
        out.write(bytes.size and 0xFF)
        out.write(bytes)
    }

    private fun writeAmf0StrictNumberArray(out: ByteArrayOutputStream, values: List<Double>) {
        out.write(0x0A)
        val count = values.size
        out.write((count ushr 24) and 0xFF)
        out.write((count ushr 16) and 0xFF)
        out.write((count ushr 8) and 0xFF)
        out.write(count and 0xFF)
        for (v in values) {
            val bits = java.lang.Double.doubleToRawLongBits(v)
            out.write(0x00)
            for (shift in 56 downTo 0 step 8) {
                out.write(((bits ushr shift) and 0xFF).toInt())
            }
        }
    }

    private fun buildOnMetaDataTag(withKeyframes: Boolean): FlvTag {
        val out = ByteArrayOutputStream()
        writeAmf0String(out, "onMetaData")
        out.write(0x08) // ECMA Array
        val count = if (withKeyframes) 2 else 1
        out.write(byteArrayOf(0, 0, 0, count.toByte()))
        writeAmf0PropertyName(out, "duration")
        out.write(0x00)
        out.write(ByteArray(8))
        if (withKeyframes) {
            writeAmf0PropertyName(out, "keyframes")
            out.write(0x03) // Object
            writeAmf0PropertyName(out, "times")
            writeAmf0StrictNumberArray(out, listOf(0.0, 2.0, 4.0))
            writeAmf0PropertyName(out, "filepositions")
            writeAmf0StrictNumberArray(out, listOf(100.0, 50_000.0, 100_000.0))
            out.write(byteArrayOf(0x00, 0x00, 0x09))
        }
        out.write(byteArrayOf(0x00, 0x00, 0x09))
        return FlvTag(Flv.TAG_SCRIPT, 0L, out.toByteArray())
    }

    /**
     * 合成一段无 `keyframes` 索引的 60 秒 FLV（每 2 秒一个关键帧，帧体积足够大以触发真实二分迭代）。
     * 返回 `(file, keyframeOffsetsByTsMs)`。
     */
    private fun writeSyntheticUnindexedFlv(
        durationMs: Long = 60_000L,
        gopMs: Long = 2_000L,
        nonMonotonicRangeMs: LongRange? = null,
        repeatConfigAtMs: Long? = null,
        repeatConfigTsMs: Long = 0L,
        repeatConfigMutated: Boolean = false,
    ): Pair<File, Map<Long, Long>> {
        val part = File(tmp.root, "synthetic_${System.nanoTime()}.flv.part")
        val final = File(tmp.root, part.name.removeSuffix(".part"))
        val writer = SegmentWriter(part, final)
        val kfOffsets = LinkedHashMap<Long, Long>()

        val videoCfg = FlvTag(Flv.TAG_VIDEO, 0L, byteArrayOf(0x17, 0x00, 0x00, 0x00, 0x00, 0x01, 0x64, 0x00, 0x1F))
        val altVideoCfg = FlvTag(Flv.TAG_VIDEO, 0L, byteArrayOf(0x17, 0x00, 0x00, 0x00, 0x00, 0x01, 0x4D, 0x00, 0x28))
        val audioCfg = FlvTag(Flv.TAG_AUDIO, 0L, byteArrayOf(0xAF.toByte(), 0x00, 0x11, 0x90.toByte()))
        writer.writeTag(videoCfg, 0L)
        writer.writeTag(audioCfg, 0L)

        // 每帧 12KB，60s @10fps ≈ 7.2MB，足以触发多轮 256KB 二分收敛
        val kfBody = ByteArray(12 * 1024) { 0x55 }.also {
            it[0] = 0x17
            it[1] = 0x01
            it[2] = 0x00
            it[3] = 0x00
            it[4] = 0x00
        }
        val interBody = ByteArray(12 * 1024) { 0x33 }.also {
            it[0] = 0x27
            it[1] = 0x01
            it[2] = 0x00
            it[3] = 0x00
            it[4] = 0x00
        }
        val audioBody = ByteArray(256) { 0x11 }.also {
            it[0] = 0xAF.toByte()
            it[1] = 0x01
        }

        var ts = 0L
        while (ts <= durationMs) {
            if (repeatConfigAtMs != null && ts == repeatConfigAtMs) {
                val cfgToWrite = if (repeatConfigMutated) altVideoCfg else videoCfg
                writer.writeTag(cfgToWrite, repeatConfigTsMs)
            }
            val emitTs = if (nonMonotonicRangeMs != null && ts in nonMonotonicRangeMs) 100L else ts
            val isKf = ts % gopMs == 0L
            if (isKf) {
                kfOffsets[emitTs] = writer.bytes
                writer.writeTag(FlvTag(Flv.TAG_VIDEO, emitTs, kfBody), emitTs)
            } else {
                writer.writeTag(FlvTag(Flv.TAG_VIDEO, emitTs, interBody), emitTs)
            }
            writer.writeTag(FlvTag(Flv.TAG_AUDIO, emitTs, audioBody), emitTs)
            ts += 100L
        }
        val completed = checkNotNull(writer.finish())
        return completed to kfOffsets
    }

    private fun stripMetadataAndWriteUnindexedFlv(srcFlv: File, dstFlv: File) {
        val part = File(dstFlv.parentFile, dstFlv.name + ".part")
        val writer = SegmentWriter(part, dstFlv)
        srcFlv.source().buffer().use { source ->
            val reader = FlvReader(source)
            reader.readFileHeader()
            while (true) {
                val tag = reader.readTag() ?: break
                if (tag.isScript) continue
                writer.writeTag(tag, tag.timestamp)
            }
        }
        checkNotNull(writer.finish())
    }

    private fun generateRealUnindexedFlv(durationSec: Int = 12): File {
        val raw = File(tmp.root, "raw_${durationSec}s.flv")
        val stripped = File(tmp.root, "unindexed_${durationSec}s.flv")
        val args = listOf(
            ffmpeg!!, "-y", "-v", "error", "-nostdin", "-hide_banner",
            "-f", "lavfi", "-i", "testsrc=duration=$durationSec:size=320x180:rate=25",
            "-f", "lavfi", "-i", "sine=frequency=440:duration=$durationSec:sample_rate=48000",
            "-c:v", "libx264", "-preset", "ultrafast", "-g", "50", "-keyint_min", "50", "-pix_fmt", "yuv420p",
            "-c:a", "aac", "-b:a", "64k", "-ac", "2",
            "-f", "flv", raw.absolutePath,
        )
        val p = ProcessBuilder(args).redirectErrorStream(true).start()
        val output = p.inputStream.bufferedReader(Charsets.UTF_8).readText()
        assertTrue("ffmpeg 生成测试样本超时", p.waitFor(30, TimeUnit.SECONDS))
        assertEquals("ffmpeg 生成样本失败：$output", 0, p.exitValue())
        stripMetadataAndWriteUnindexedFlv(raw, stripped)
        return stripped
    }

    @Test
    fun `locate 对无索引大 FLV 精确二分回溯到目标前最近关键帧并缓存复用`() {
        val (flv, kfOffsets) = writeSyntheticUnindexedFlv(durationMs = 60_000L, gopMs = 2_000L)

        // 小于阈值直接跳过
        assertNull(FlvFastSeeker.locate(flv, startMillis = 1_000L))

        val targets = listOf(
            10_500L to 10_000L,
            30_000L to 30_000L,
            55_700L to 54_000L,
        )
        for ((reqMs, expectedKfTs) in targets) {
            val plan = FlvFastSeeker.locate(flv, startMillis = reqMs)
            assertNotNull("target=${reqMs}ms 应成功命中二分关键帧", plan)
            assertEquals("target=${reqMs}ms 偏移应精确匹配关键帧 $expectedKfTs", kfOffsets[expectedKfTs], plan!!.keyframeOffset)
            assertEquals(expectedKfTs, plan.rebaseTimestampMs)
            assertEquals(reqMs - expectedKfTs, plan.deltaMillis)
            assertNotNull(plan.videoConfigTag)
            assertNotNull(plan.audioConfigTag)
        }

        // 二次命中仍返回一致计划
        val cached = FlvFastSeeker.locate(flv, startMillis = 31_200L)
        assertNotNull(cached)
        assertEquals(kfOffsets[30_000L], cached!!.keyframeOffset)
        assertEquals(1_200L, cached.deltaMillis)
    }

    @Test
    fun `hasAmf0KeyframesTable 正确识别带索引 FLV 并跳过快速喂流`() {
        val withKf = buildOnMetaDataTag(withKeyframes = true)
        val withoutKf = buildOnMetaDataTag(withKeyframes = false)
        assertTrue(FlvFastSeeker.hasAmf0KeyframesTable(withKf.data))
        assertFalse(FlvFastSeeker.hasAmf0KeyframesTable(withoutKf.data))

        // 写一份含 keyframes 的 FLV，locate 必须返回 null 交由 FFmpeg 原生索引直跳
        val part = File(tmp.root, "indexed.flv.part")
        val final = File(tmp.root, "indexed.flv")
        val writer = SegmentWriter(part, final)
        writer.writeTag(withKf, 0L)
        writer.writeTag(FlvTag(Flv.TAG_VIDEO, 0L, byteArrayOf(0x17, 0x00, 0x00, 0x00, 0x00)), 0L)
        writer.writeTag(FlvTag(Flv.TAG_VIDEO, 0L, byteArrayOf(0x17, 0x01, 0x00, 0x00, 0x00)), 0L)
        writer.writeTag(FlvTag(Flv.TAG_VIDEO, 10_000L, byteArrayOf(0x17, 0x01, 0x00, 0x00, 0x00)), 10_000L)
        val indexedFile = checkNotNull(writer.finish())
        assertNull(FlvFastSeeker.locate(indexedFile, startMillis = 5_000L))
    }

    @Test
    fun `时间戳大段非单调 FLV 自动检测并永久回退返回 null`() {
        val (flv, _) = writeSyntheticUnindexedFlv(durationMs = 60_000L, gopMs = 2_000L, nonMonotonicRangeMs = 20_000L..45_000L)
        assertNull("大段时间戳回退必须触发非单调保护并返回 null", FlvFastSeeker.locate(flv, startMillis = 30_000L))
        assertNull("触发禁用后后续定位应持续安全回退", FlvFastSeeker.locate(flv, startMillis = 10_000L))
    }

    @Test
    fun `段内重复相同配置头 ts=0 不误伤定位，变更后的 SPS_PPS 自动安全回退`() {
        val (sameCfgFlv, kfOffsets) = writeSyntheticUnindexedFlv(
            durationMs = 60_000L,
            gopMs = 2_000L,
            repeatConfigAtMs = 30_000L,
            repeatConfigTsMs = 0L,
            repeatConfigMutated = false,
        )
        val okPlan = FlvFastSeeker.locate(sameCfgFlv, startMillis = 30_500L)
        assertNotNull("相同 SPS/PPS 且 ts=0 的配置头不应误触发非单调禁用", okPlan)
        assertEquals(kfOffsets[30_000L], okPlan!!.keyframeOffset)

        val (changedCfgFlv, _) = writeSyntheticUnindexedFlv(
            durationMs = 60_000L,
            gopMs = 2_000L,
            repeatConfigAtMs = 30_000L,
            repeatConfigTsMs = 30_000L,
            repeatConfigMutated = true,
        )
        assertNull("段内 SPS/PPS 发生变化时必须安全回退返回 null", FlvFastSeeker.locate(changedCfgFlv, startMillis = 30_500L))
    }

    @Test
    fun `startFeeder 输出合法 FLV 头、零时刻序列头与归零后的单调时间戳流`() {
        val (flv, _) = writeSyntheticUnindexedFlv(durationMs = 20_000L, gopMs = 2_000L)
        val plan = checkNotNull(FlvFastSeeker.locate(flv, startMillis = 12_500L))

        val pipeIn = java.io.PipedInputStream(512 * 1024)
        val pipeOut = java.io.PipedOutputStream(pipeIn)
        val session = FlvFastSeeker.startFeeder(plan, pipeOut, threadName = "test-flv-feed")
        try {
            pipeIn.source().buffer().use { src ->
                val reader = FlvReader(src)
                reader.readFileHeader()
                assertTrue(reader.headerHasVideo)

                val firstTag = checkNotNull(reader.readTag())
                assertTrue("首条 tag 应为视频序列头", firstTag.isVideoConfig)
                assertEquals(0L, firstTag.timestamp)

                val secondTag = checkNotNull(reader.readTag())
                assertTrue("次条 tag 应为音频序列头", secondTag.isAudioConfig)
                assertEquals(0L, secondTag.timestamp)

                val firstMedia = checkNotNull(reader.readTag())
                assertTrue("序列头后首条媒体 tag 应为关键帧", firstMedia.isKeyframe)
                assertEquals("关键帧时间戳应归零", 0L, firstMedia.timestamp)

                var prevTs = 0L
                var count = 1
                while (count < 20) {
                    val tag = runCatching { reader.readTag() }.getOrNull() ?: break
                    assertTrue("重基准时间戳不应倒退：$prevTs -> ${tag.timestamp}", tag.timestamp >= prevTs)
                    prevTs = tag.timestamp
                    count++
                }
                assertTrue("应连续输出多条媒体 tag，实际=$count", count >= 10)
            }
        } finally {
            session.close()
        }
    }

    @Test
    fun `真实 FFmpeg 通过 FlvFastSeeker 准确解出无索引 FLV 后半段画面与声音且 PreviewPlayer 单调推进`() {
        assumeTrue("缺少本地 ffmpeg 可执行文件", ffmpeg != null)
        val flv = generateRealUnindexedFlv(durationSec = 12)
        val info = MediaProbe.probe(flv, ffmpeg!!)
        assertTrue(info.hasVideo && info.hasAudio)
        assertEquals(320, info.width)
        assertEquals(180, info.height)

        val seekMs = 8_500L
        val plan = FlvFastSeeker.locate(flv, seekMs, requireVideoKeyframe = true)
        assertNotNull("真实无索引 FLV 应成功生成二分定位计划", plan)

        // 1. 单帧快寻模式
        val fastSingle = FfmpegVideoSource(ffmpeg, flv, info, poolSize = 1, singleFrame = true, maxWidth = 320, fastSeek = true)
        try {
            fastSingle.start(seekMs, precomputedFlvPlan = plan)
            val frame = fastSingle.readFrame()
            assertNotNull("FLV 快速单帧应解出画面", frame)
            assertEquals(320 * 180 * 4, frame!!.size)
        } finally {
            fastSingle.stop()
        }

        // 2. 单帧精确模式
        val accurateSingle = FfmpegVideoSource(ffmpeg, flv, info, poolSize = 1, singleFrame = true, maxWidth = 320, fastSeek = false)
        try {
            accurateSingle.start(seekMs, precomputedFlvPlan = plan)
            val frame = accurateSingle.readFrame()
            assertNotNull("FLV 精确单帧应解出画面", frame)
            assertEquals(320 * 180 * 4, frame!!.size)
        } finally {
            accurateSingle.stop()
        }

        // 3. 连续视频流模式
        val streamSrc = FfmpegVideoSource(ffmpeg, flv, info, poolSize = 2, maxWidth = 320)
        try {
            streamSrc.start(seekMs, precomputedFlvPlan = plan)
            var count = 0
            while (count < 5) {
                val frame = streamSrc.readFrame() ?: break
                assertEquals(320 * 180 * 4, frame.size)
                count++
            }
            assertTrue("FLV 连续流应至少解出 5 帧，实际=$count", count >= 5)
        } finally {
            streamSrc.stop()
        }

        // 4. 音频 PCM 管道模式（直接验证 FFmpeg 参数与 pipe:0 产出 PCM）
        val audioArgs = AudioOutput.buildFfmpegArgs(
            ffmpegPath = ffmpeg,
            file = flv,
            startMillis = seekMs,
            speed = 1f,
            sampleRate = 48_000,
            channels = 2,
            flvSeekPlan = plan,
        )
        val audioProc = ProcessBuilder(audioArgs).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val feed = FlvFastSeeker.startFeeder(plan!!, audioProc.outputStream, threadName = "test-audio-feed")
        try {
            val pcmBuf = ByteArray(16_384)
            var totalRead = 0
            while (totalRead < 8_192) {
                val n = audioProc.inputStream.read(pcmBuf, totalRead, pcmBuf.size - totalRead)
                if (n <= 0) break
                totalRead += n
            }
            assertTrue("FLV 快速定位音频管道应产出有效 PCM 采样，实际=${totalRead}B", totalRead >= 4_096)
        } finally {
            feed.markClosed()
            audioProc.terminatePlayerProcess()
            feed.close()
        }

        // 5. PreviewPlayer 端到端播放：出帧且播放位置单调不回拨
        runBlocking {
            val player = PreviewPlayer(ffmpeg)
            try {
                player.setSlices(listOf(ExportSlice(flv, inMillis = 0L, outMillis = 12_000L, atMillis = 0L)), 12_000L)
                player.seekTo(seekMs)
                val observedPositions = mutableListOf<Long>()
                val collector = launch {
                    player.positionMillis.collect { pos ->
                        if (pos > 0L) observedPositions += pos
                    }
                }
                player.play()
                val firstFrame = withTimeout(5_000L) {
                    player.frame.first { it != null }
                }
                assertNotNull(firstFrame)
                delay(700L)
                collector.cancel()

                assertTrue("应采集到多个推进中的播放位置", observedPositions.isNotEmpty())
                var prev = seekMs
                for (pos in observedPositions) {
                    assertTrue("播放位置绝不应向后回拨：prev=$prev, cur=$pos", pos >= prev)
                    prev = pos
                }
                assertTrue("播放位置应从 $seekMs 明显向前推进，实际末值=$prev", prev >= seekMs + 300L)
            } finally {
                player.release()
            }
        }
    }
}
