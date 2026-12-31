package com.liverec.desktop.recorder

import com.liverec.desktop.data.SEGMENT_INHERIT
import com.liverec.desktop.data.SEGMENT_NEVER
import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.platform.StreamNotAvailableException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class SegmentCuttingFixesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val avcSeq = byteArrayOf(0x17, 0x00, 0x00, 0x00, 0x00)
    private val avcKey = byteArrayOf(0x17, 0x01, 0x00, 0x00, 0x00, 0x65)
    private val avcInter = byteArrayOf(0x27, 0x01, 0x00, 0x00, 0x00, 0x41)
    private val videoCommand = byteArrayOf(0x57, 0x00) // FrameType == 5 (info/command)
    private val aacSeq = byteArrayOf(0xAF.toByte(), 0x00, 0x12, 0x10)
    private val aacRaw = byteArrayOf(0xAF.toByte(), 0x01, 0x21, 0x00)

    private fun startFlvServer(writeBody: (java.io.OutputStream) -> Unit): Pair<ServerSocket, Thread> {
        val server = ServerSocket(0)
        val t = thread(isDaemon = true) {
            runCatching {
                server.accept().use { sock ->
                    val reader = sock.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val out = sock.getOutputStream()
                    out.write(
                        ("HTTP/1.1 200 OK\r\nContent-Type: video/x-flv\r\nConnection: close\r\n\r\n")
                            .toByteArray(Charsets.US_ASCII),
                    )
                    out.flush()
                    writeBody(out)
                    out.flush()
                }
            }
        }
        return server to t
    }

    @Test
    fun `hot updating segmentMillis from never to 1s cuts active recording`() = runBlocking {
        val allowSecondHalf = AtomicBoolean(false)
        val (server, serverThread) = startFlvServer { out ->
            Flv.writeFileHeader(out)
            Flv.writeTag(out, FlvTag(Flv.TAG_VIDEO, 0L, avcSeq), 0L)
            Flv.writeTag(out, FlvTag(Flv.TAG_VIDEO, 0L, avcKey), 0L)
            Flv.writeTag(out, FlvTag(Flv.TAG_VIDEO, 1_200L, avcInter), 1_200L)
            out.flush()
            while (!allowSecondHalf.get()) Thread.sleep(20)
            // 热更新为 1s 后到来的第一个关键帧应立即触发切段（无需再多等一个 GOP）
            Flv.writeTag(out, FlvTag(Flv.TAG_VIDEO, 1_500L, avcKey), 1_500L)
            Flv.writeTag(out, FlvTag(Flv.TAG_VIDEO, 2_000L, avcInter), 2_000L)
        }
        try {
            val sessionDir = tempFolder.newFolder("hot_update_seg")
            val calls = AtomicInteger(0)
            val recorder = FlvRecorder(
                sessionDir = sessionDir,
                resolve = {
                    if (calls.getAndIncrement() == 0) {
                        StreamInfo("http://127.0.0.1:${server.localPort}/live.flv", StreamFormat.FLV)
                    } else {
                        throw StreamNotAvailableException("done")
                    }
                },
                segmentMillis = Long.MAX_VALUE,
            )
            val job = launch { recorder.run() }
            var waited = 0
            while (recorder.currentOutputDurationMillis() < 1_200L && waited < 100) {
                delay(20)
                waited++
            }
            assertTrue("应已写入超过 1.2s 数据（实际 ${recorder.currentOutputDurationMillis()}ms）", recorder.currentOutputDurationMillis() >= 1_200L)
            assertEquals("初始不切割时只有 1 个分段", 1, recorder.stats.value.segmentsOpened)

            // 录制中途热更新为 1s
            recorder.updateSegmentMillis(1_000L)
            allowSecondHalf.set(true)
            job.join()
            serverThread.join(3_000)

            assertTrue("热更新后应切出至少 2 个分段：${recorder.segmentDurations()}", recorder.segmentDurations().size >= 2)
        } finally {
            allowSecondHalf.set(true)
            runCatching { server.close() }
        }
    }

    @Test
    fun `RecordingController applySegmentConfigUpdate pushes global and per-room changes`() {
        val dir = tempFolder.newFolder("rc_seg_push")
        val recorder = FlvRecorder(
            sessionDir = dir,
            resolve = { throw StreamNotAvailableException("unused") },
            segmentMillis = Long.MAX_VALUE,
        )
        val key = "bilibili:999888"
        val field = FlvRecorder::class.java.getDeclaredField("segmentMillis").apply { isAccessible = true }
        try {
            RecordingController.attachRecorderForTest(
                key = key,
                recorder = recorder,
                streamerId = "streamer_999",
                initialPerRoomSegmentMinutes = SEGMENT_INHERIT,
            )
            RecordingController.applySegmentConfigUpdate(
                globalSegmentMinutes = 100,
                perRoomSegmentMinutesByKey = mapOf(key to SEGMENT_INHERIT),
                perRoomSegmentMinutesById = mapOf("streamer_999" to SEGMENT_INHERIT),
            )
            assertEquals(100L * 60_000L, field.getLong(recorder))

            RecordingController.applySegmentConfigUpdate(
                globalSegmentMinutes = 100,
                perRoomSegmentMinutesByKey = mapOf(key to SEGMENT_NEVER),
                perRoomSegmentMinutesById = mapOf("streamer_999" to SEGMENT_NEVER),
            )
            assertEquals(Long.MAX_VALUE, field.getLong(recorder))
        } finally {
            RecordingController.removeSessionForTest(key)
        }
    }

    @Test
    fun `raising segmentMillis disarms pendingRotate so subsequent keyframe stays in same segment`() = runBlocking {
        val allowSecondHalf = AtomicBoolean(false)
        val (server, serverThread) = startFlvServer { out ->
            Flv.writeFileHeader(out)
            Flv.writeTag(out, FlvTag(Flv.TAG_VIDEO, 0L, avcSeq), 0L)
            Flv.writeTag(out, FlvTag(Flv.TAG_VIDEO, 0L, avcKey), 0L)
            Flv.writeTag(out, FlvTag(Flv.TAG_VIDEO, 1_200L, avcInter), 1_200L)
            out.flush()
            while (!allowSecondHalf.get()) Thread.sleep(20)
            Flv.writeTag(out, FlvTag(Flv.TAG_VIDEO, 1_500L, avcKey), 1_500L)
            Flv.writeTag(out, FlvTag(Flv.TAG_VIDEO, 2_000L, avcInter), 2_000L)
        }
        try {
            val sessionDir = tempFolder.newFolder("raise_seg_disarms")
            val calls = AtomicInteger(0)
            val recorder = FlvRecorder(
                sessionDir = sessionDir,
                resolve = {
                    if (calls.getAndIncrement() == 0) {
                        StreamInfo("http://127.0.0.1:${server.localPort}/live.flv", StreamFormat.FLV)
                    } else {
                        throw StreamNotAvailableException("done")
                    }
                },
                segmentMillis = 1_000L,
            )
            val job = launch { recorder.run() }
            var waited = 0
            while (recorder.currentOutputDurationMillis() < 1_200L && waited < 100) {
                delay(20)
                waited++
            }
            assertTrue("应已写入超过 1.2s 数据并挂起切段", recorder.currentOutputDurationMillis() >= 1_200L)

            recorder.updateSegmentMillis(10_000L)
            allowSecondHalf.set(true)
            job.join()
            serverThread.join(3_000)

            assertEquals("调高分段阈值后不应再触发切段：${recorder.segmentDurations()}", 1, recorder.segmentDurations().size)
        } finally {
            allowSecondHalf.set(true)
            runCatching { server.close() }
        }
    }

    @Test
    fun `video command frame does not trap audio-only stream waiting for video keyframe`() = runBlocking {
        val cmdTag = FlvTag(Flv.TAG_VIDEO, 0L, videoCommand)
        assertTrue(cmdTag.isVideoCommandFrame)
        assertFalse(cmdTag.isVideoConfig)
        assertFalse(cmdTag.isVideoSequenceEnd)
        assertFalse(cmdTag.isVideoMediaFrame)

        val flvBytes = ByteArrayOutputStream().apply {
            Flv.writeFileHeader(this)
            Flv.writeTag(this, FlvTag(Flv.TAG_AUDIO, 0L, aacSeq), 0L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 0L, videoCommand), 0L)
            // 超过 HEADER_VIDEO_PROBE_TAGS (120) 条音频帧后，命令帧绝不能把 seenVideo 锁成 true
            for (i in 0..130) {
                val ts = i * 20L
                Flv.writeTag(this, FlvTag(Flv.TAG_AUDIO, ts, aacRaw), ts)
            }
            Flv.writeTag(this, FlvTag(Flv.TAG_AUDIO, 3_500L, aacRaw), 3_500L)
            Flv.writeTag(this, FlvTag(Flv.TAG_AUDIO, 4_200L, aacRaw), 4_200L)
        }.toByteArray()

        val (server, serverThread) = startFlvServer { out -> out.write(flvBytes) }
        try {
            val sessionDir = tempFolder.newFolder("audio_cmd_seg")
            val calls = AtomicInteger(0)
            val recorder = FlvRecorder(
                sessionDir = sessionDir,
                resolve = {
                    if (calls.getAndIncrement() == 0) {
                        StreamInfo("http://127.0.0.1:${server.localPort}/audio.flv", StreamFormat.FLV)
                    } else {
                        throw StreamNotAvailableException("done")
                    }
                },
                segmentMillis = 1_000L,
            )
            recorder.run()
            serverThread.join(3_000)

            assertTrue("带视频命令帧的纯音频流必须正常切段：${recorder.segmentDurations()}", recorder.segmentDurations().size >= 2)
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun `stream that drops video falls back to audio cut and waits for IDR before resuming video`() = runBlocking {
        val flvBytes = ByteArrayOutputStream().apply {
            Flv.writeFileHeader(this)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 0L, avcSeq), 0L)
            Flv.writeTag(this, FlvTag(Flv.TAG_AUDIO, 0L, aacSeq), 0L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 0L, avcKey), 0L)
            Flv.writeTag(this, FlvTag(Flv.TAG_AUDIO, 1_100L, aacRaw), 1_100L)
            // 超过 fallback 阈值仍无视频帧，下一音频帧必须安全切段而不是死等
            Flv.writeTag(this, FlvTag(Flv.TAG_AUDIO, 3_500L, aacRaw), 3_500L)
            // 音频切段后先到达 Non-IDR P帧（必须丢弃以保 GOP 对齐），随后才到达 IDR 关键帧
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 3_600L, avcInter), 3_600L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 3_800L, avcKey), 3_800L)
            Flv.writeTag(this, FlvTag(Flv.TAG_AUDIO, 4_000L, aacRaw), 4_000L)
        }.toByteArray()

        val (server, serverThread) = startFlvServer { out -> out.write(flvBytes) }
        try {
            val sessionDir = tempFolder.newFolder("video_drop_fallback")
            val calls = AtomicInteger(0)
            val recorder = FlvRecorder(
                sessionDir = sessionDir,
                resolve = {
                    if (calls.getAndIncrement() == 0) {
                        StreamInfo("http://127.0.0.1:${server.localPort}/drop.flv", StreamFormat.FLV)
                    } else {
                        throw StreamNotAvailableException("done")
                    }
                },
                segmentMillis = 1_000L,
            ).apply {
                videoAbsentFallbackMillis = 2_000L
            }
            recorder.run()
            serverThread.join(3_000)

            assertTrue("视频中断超过阈值后必须按音频安全切段：${recorder.segmentDurations()}", recorder.segmentDurations().size >= 2)
            val seg1 = RecordingStorage.segments(sessionDir).first { it.name == "seg_001.flv" }
            val reader = okio.Buffer().apply { write(seg1.readBytes()) }.let(::FlvReader)
            reader.readFileHeader()
            var firstVideoMedia: FlvTag? = null
            while (true) {
                val tag = reader.readTag() ?: break
                if (tag.isVideoMediaFrame) {
                    firstVideoMedia = tag
                    break
                }
            }
            assertTrue("seg_001 恢复写入的首个视频媒体帧必须是关键帧（严禁 Non-IDR 开头）", firstVideoMedia?.isKeyframe == true)
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun `non-zero timestamp metadata and command frames do not trigger spurious timestamp jump reset`() = runBlocking {
        val flvBytes = ByteArrayOutputStream().apply {
            Flv.writeFileHeader(this)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 90_000L, avcSeq), 90_000L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 80_000L, videoCommand), 80_000L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 0L, avcKey), 0L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 500L, avcInter), 500L)
            // 非零陈旧时间戳的重复视频序列头及命令帧（差异 > 15s）不应触发跳变重置
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 90_000L, avcSeq), 90_000L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 120_000L, videoCommand), 120_000L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 1_000L, avcInter), 1_000L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 1_500L, avcInter), 1_500L)
        }.toByteArray()

        val (server, serverThread) = startFlvServer { out -> out.write(flvBytes) }
        try {
            val sessionDir = tempFolder.newFolder("stale_meta_ts")
            val calls = AtomicInteger(0)
            val recorder = FlvRecorder(
                sessionDir = sessionDir,
                resolve = {
                    if (calls.getAndIncrement() == 0) {
                        StreamInfo("http://127.0.0.1:${server.localPort}/meta.flv", StreamFormat.FLV)
                    } else {
                        throw StreamNotAvailableException("done")
                    }
                },
                segmentMillis = 10_000L,
            )
            recorder.run()
            serverThread.join(3_000)

            assertEquals("陈旧元数据时间戳不能重置时间轴", 1_500L, recorder.stats.value.outputDurationMillis)
        } finally {
            runCatching { server.close() }
        }
    }
}
