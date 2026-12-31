package com.liverec.desktop.recorder

import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.platform.StreamNotAvailableException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class EnhancedFlvAndRecorderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `FlvTag supports Enhanced FLV video and audio sequence headers and keyframes`() {
        // Enhanced FLV SequenceStart: IsExHeader=1, FrameType=1, PacketType=0 => 0x90 + 4-byte FourCC + payload
        val exVideoSeq = FlvTag(Flv.TAG_VIDEO, 0L, byteArrayOf(0x90.toByte(), 'h'.code.toByte(), 'v'.code.toByte(), 'c'.code.toByte(), '1'.code.toByte(), 0x01))
        assertTrue(exVideoSeq.isVideoConfig)
        assertFalse(exVideoSeq.isKeyframe)

        // Enhanced FLV CodedFrames IDR: IsExHeader=1, FrameType=1, PacketType=1 => 0x91
        val exIdr = FlvTag(Flv.TAG_VIDEO, 0L, byteArrayOf(0x91.toByte(), 'h'.code.toByte(), 'v'.code.toByte(), 'c'.code.toByte(), '1'.code.toByte(), 0x42))
        assertTrue(exIdr.isKeyframe)
        assertFalse(exIdr.isVideoConfig)

        // Enhanced FLV CodedFramesX IDR: IsExHeader=1, FrameType=1, PacketType=3 => 0x93
        val exIdrX = FlvTag(Flv.TAG_VIDEO, 40L, byteArrayOf(0x93.toByte(), 'a'.code.toByte(), 'v'.code.toByte(), '0'.code.toByte(), '1'.code.toByte(), 0x11))
        assertTrue(exIdrX.isKeyframe)

        // Enhanced FLV Inter frame: IsExHeader=1, FrameType=2, PacketType=1 => 0xA1
        val exInter = FlvTag(Flv.TAG_VIDEO, 80L, byteArrayOf(0xA1.toByte(), 'h'.code.toByte(), 'v'.code.toByte(), 'c'.code.toByte(), '1'.code.toByte(), 0x22))
        assertFalse(exInter.isKeyframe)
        assertFalse(exInter.isVideoConfig)

        // Enhanced FLV Audio SequenceStart: SoundFormat=9, PacketType=0 => 0x90 + FourCC
        val exAudioSeq = FlvTag(Flv.TAG_AUDIO, 0L, byteArrayOf(0x90.toByte(), 'O'.code.toByte(), 'p'.code.toByte(), 'u'.code.toByte(), 's'.code.toByte()))
        assertTrue(exAudioSeq.isAudioConfig)
    }

    @Test
    fun `FlvRecorder resets baseline on backward timestamp jump and records contiguous segment spans`() = runBlocking {
        val avcSeq = byteArrayOf(0x17, 0x00, 0x00, 0x00, 0x00)
        val avcKey = byteArrayOf(0x17, 0x01, 0x00, 0x00, 0x00, 0x65)
        val avcInter = byteArrayOf(0x27, 0x01, 0x00, 0x00, 0x00, 0x41)

        val flvBytes = ByteArrayOutputStream().apply {
            Flv.writeFileHeader(this)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 0L, avcSeq), 0L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 0L, avcKey), 0L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 1_100L, avcInter), 1_100L)
            // 下个关键帧触发分段切割，首段跨度应严格对齐到 1_200ms
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 1_200L, avcKey), 1_200L)
            // 正常步进至 18_000ms（单步 < 15s 不触发跳变），随后向后大幅回退回 100ms 并再推进 1_000ms
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 10_000L, avcInter), 10_000L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 18_000L, avcInter), 18_000L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 100L, avcKey), 100L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 1_100L, avcInter), 1_100L)
        }.toByteArray()

        val server = ServerSocket(0)
        val port = server.localPort
        val serverThread = thread(isDaemon = true) {
            runCatching {
                server.accept().use { sock ->
                    val reader = sock.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val out = sock.getOutputStream()
                    val header = "HTTP/1.1 200 OK\r\nContent-Type: video/x-flv\r\nContent-Length: ${flvBytes.size}\r\nConnection: close\r\n\r\n"
                    out.write(header.toByteArray(Charsets.US_ASCII))
                    out.write(flvBytes)
                    out.flush()
                }
            }
        }

        try {
            val sessionDir = tempFolder.newFolder("rec_session")
            val calls = AtomicInteger(0)
            val recorder = FlvRecorder(
                sessionDir = sessionDir,
                resolve = {
                    if (calls.getAndIncrement() == 0) {
                        StreamInfo(
                            url = "http://127.0.0.1:$port/live.flv",
                            format = StreamFormat.FLV,
                        )
                    } else {
                        throw StreamNotAvailableException("测试结束")
                    }
                },
                segmentMillis = 1_000L,
            )

            recorder.run()
            serverThread.join(3_000)

            val durations = recorder.segmentDurations()
            assertTrue("至少应产出两个分段：$durations", durations.size >= 2)
            assertEquals("首段时长必须精确衔接下段 IDR 时间点", 1_200L, durations[0].second)
            // 回退前已达 18_000L，回退后再推 1_000ms 应单调超过 18_500L（不会卡死在回退前）
            assertTrue(
                "回退跳变后全局输出时间轴必须继续前进：${recorder.stats.value.outputDurationMillis}",
                recorder.stats.value.outputDurationMillis >= 18_500L,
            )
            val segFiles = RecordingStorage.segments(sessionDir)
            assertEquals(durations.size, segFiles.size)
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun `recoverOrphans skips excluded active session directories`() {
        val rootDir = tempFolder.newFolder("orphan_excl")
        val activeDir = File(rootDir, "bilibili_100/20261114_100000").apply { mkdirs() }
        val stalePart = File(activeDir, "seg_000.flv.part")
        FileOutputStream(stalePart).use { it.write(ByteArray(256) { 0x11 }) }
        stalePart.setLastModified(System.currentTimeMillis() - 120_000L)

        val rescued = RecordingStorage.recoverOrphans(
            rootDir = rootDir,
            minAgeMillis = 1_000L,
            excludedSessionDirs = setOf(activeDir.absolutePath),
            migrateLegacy = false,
        )
        assertEquals(0, rescued)
        assertTrue("活跃会话目录里的 .part 不得被误抢救", stalePart.exists())
        assertFalse(File(activeDir, "seg_000.flv").exists())
    }

    @Test
    fun `FlvRecorder throttles high-frequency tag stats while keeping final snapshot and timeline exact`() = runBlocking {
        val avcSeq = byteArrayOf(0x17, 0x00, 0x00, 0x00, 0x00)
        val avcKey = byteArrayOf(0x17, 0x01, 0x00, 0x00, 0x00, 0x65)
        val avcInter = byteArrayOf(0x27, 0x01, 0x00, 0x00, 0x00, 0x41)
        val tagCount = 240
        val flvBytes = ByteArrayOutputStream().apply {
            Flv.writeFileHeader(this)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 0L, avcSeq), 0L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 0L, avcKey), 0L)
            for (i in 1..tagCount) {
                Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, i * 40L, avcInter), i * 40L)
            }
        }.toByteArray()

        val server = ServerSocket(0)
        val port = server.localPort
        val serverThread = thread(isDaemon = true) {
            runCatching {
                server.accept().use { sock ->
                    val reader = sock.getInputStream().bufferedReader()
                    while (!reader.readLine().isNullOrEmpty()) Unit
                    val out = sock.getOutputStream()
                    out.write(
                        ("HTTP/1.1 200 OK\r\nContent-Type: video/x-flv\r\nContent-Length: ${flvBytes.size}\r\nConnection: close\r\n\r\n")
                            .toByteArray(Charsets.US_ASCII),
                    )
                    out.write(flvBytes)
                    out.flush()
                }
            }
        }

        try {
            val sessionDir = tempFolder.newFolder("rec_throttle")
            val calls = AtomicInteger(0)
            val recorder = FlvRecorder(
                sessionDir = sessionDir,
                resolve = {
                    if (calls.getAndIncrement() == 0) {
                        StreamInfo("http://127.0.0.1:$port/live.flv", StreamFormat.FLV)
                    } else {
                        throw StreamNotAvailableException("end")
                    }
                },
            )
            val emittedCount = AtomicInteger(0)
            val collector = launch {
                recorder.stats.collect { emittedCount.incrementAndGet() }
            }
            recorder.run()
            collector.cancel()
            serverThread.join(3_000)

            val expectedTs = tagCount * 40L
            assertEquals(expectedTs, recorder.currentTimelineMillis())
            assertEquals(expectedTs, recorder.currentOutputDurationMillis())
            assertEquals(expectedTs, recorder.stats.value.outputDurationMillis)
            assertEquals(expectedTs, recorder.stats.value.markerPositionMillis)
            assertFalse(recorder.stats.value.running)
            assertEquals(1, recorder.stats.value.segmentsFinished)
            assertTrue("240 条高频 tag 不应逐条推送 stats，实际推送=${emittedCount.get()}", emittedCount.get() < 40)
        } finally {
            runCatching { server.close() }
        }
    }
}
