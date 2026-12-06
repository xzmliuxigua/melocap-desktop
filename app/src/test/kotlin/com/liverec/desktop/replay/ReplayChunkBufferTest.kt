package com.liverec.desktop.replay

import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.platform.StreamNotAvailableException
import com.liverec.desktop.recorder.Flv
import com.liverec.desktop.recorder.FlvReader
import com.liverec.desktop.recorder.FlvRecorder
import com.liverec.desktop.recorder.FlvTag
import com.liverec.desktop.recorder.FlvTagSink
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.buffer
import okio.source
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger

class ReplayChunkBufferTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `first decodable GOP is immediately available and each disk chunk starts at a zero DTS keyframe`() {
        val dir = temp.newFolder()
        val buffer = ReplayChunkBuffer(dir, 10_000L, targetChunkMillis = 1_000L)
        buffer.feed(avcConfig(1), 0)
        buffer.feed(inter(), 50)
        assertNull(buffer.captureSnapshot())

        buffer.feed(key(), 100)
        buffer.feed(inter(), 900)
        val early = checkNotNull(buffer.captureSnapshot())
        assertTrue(early.pinnedFiles.isEmpty())
        assertEquals(100L, early.sliceStartOutTs)
        assertEquals(900L, early.sliceEndOutTs)
        assertEquals(10_100L, early.sliceStartWallMillis)

        buffer.feed(inter(), 1_200) // 已过目标时长，但不能从此帧切块
        assertTrue(dir.listFiles().orEmpty().isEmpty())
        buffer.feed(key(), 1_400)
        buffer.feed(inter(), 1_550)
        val snapshot = checkNotNull(buffer.captureSnapshot())
        try {
            assertEquals(1, snapshot.pinnedFiles.size)
            assertEquals(1, snapshot.memoryTailChunks.size)
            val diskTags = readTags(snapshot.pinnedFiles.single())
            assertTrue(diskTags.first().isVideoConfig)
            assertTrue(diskTags[1].isKeyframe)
            assertEquals(listOf(0L, 0L, 800L, 1_100L), diskTags.map { it.timestamp })
            val tailTags = readTail(snapshot.memoryTailChunks.single())
            assertTrue(tailTags[1].isKeyframe)
            assertEquals(listOf(0L, 0L, 150L), tailTags.map { it.timestamp })
            assertEquals(listOf(0L, 800L), early.memoryTailChunks.single().tags.map { it.second })
            assertEquals(1_450L, snapshot.durationMillis)
            assertEquals(2, buffer.snapshotStats().chunkCount)
            assertEquals(snapshot.pinnedFiles.single().length() + 76L, buffer.snapshotStats().bufferBytes)
            assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
        } finally {
            early.release()
            snapshot.release()
            buffer.close(1_550)
        }
    }

    @Test
    fun `pinned durations follow exact adjacent GOP boundaries rather than the last stored frame`() {
        val buffer = ReplayChunkBuffer(temp.newFolder(), 10_000L, targetChunkMillis = 1_000L)
        buffer.feed(key(), 100L)
        buffer.feed(inter(), 1_100L)
        buffer.feed(key(), 1_400L)
        buffer.feed(inter(), 2_500L)
        buffer.feed(key(), 2_801L)
        buffer.feed(inter(), 2_921L)
        val snapshot = checkNotNull(buffer.captureSnapshot())
        try {
            assertEquals(2, snapshot.pinnedFiles.size)
            assertEquals(snapshot.pinnedFiles.size, snapshot.pinnedChunkDurationsMillis.size)
            assertEquals(listOf(1_300L, 1_401L), snapshot.pinnedChunkDurationsMillis)
            assertEquals(listOf(1_000L, 1_100L), snapshot.pinnedFiles.map { readTags(it).last().timestamp })
            val tail = snapshot.memoryTailChunks.single()
            assertEquals(120L, tail.endOutTs - tail.startOutTs)
            assertEquals(snapshot.durationMillis, snapshot.pinnedChunkDurationsMillis.sum() + tail.endOutTs - tail.startOutTs)
        } finally {
            snapshot.release()
            buffer.close(2_921L)
        }
    }

    @Test
    fun `snapshots can read the flushing GOP and the new tail while disk IO is blocked`() {
        val ioStarted = CountDownLatch(1)
        val resumeIo = CountDownLatch(1)
        val dir = object : File(temp.newFolder().path) {
            override fun toPath(): Path {
                ioStarted.countDown()
                check(resumeIo.await(10, SECONDS)) { "测试未放行刷盘" }
                return super.toPath()
            }
        }
        val buffer = ReplayChunkBuffer(dir, 10_000, targetChunkMillis = 1_000)
        val threads = Executors.newFixedThreadPool(2)
        try {
            buffer.feed(key(), 0)
            buffer.feed(inter(), 800)
            val writer = threads.submit<Long> { buffer.feed(key(), 1_000) }
            assertTrue(ioStarted.await(5, SECONDS))
            val snapshot = threads.submit<ReplaySnapshot> { checkNotNull(buffer.captureSnapshot()) }.get(5, SECONDS)
            try {
                assertTrue(snapshot.pinnedFiles.isEmpty())
                assertEquals(listOf(0L, 1_000L), snapshot.memoryTailChunks.map { it.startOutTs })
                assertEquals(1_000L, snapshot.sliceEndOutTs)
                resumeIo.countDown()
                writer.get(5, SECONDS)
                val after = checkNotNull(buffer.captureSnapshot())
                try {
                    assertEquals(1, after.pinnedFiles.size)
                    assertEquals(1, after.memoryTailChunks.size)
                    assertEquals(listOf(0L, 800L), readTail(snapshot.memoryTailChunks.first()).map { it.timestamp })
                } finally {
                    after.release()
                }
            } finally {
                snapshot.release()
            }
        } finally {
            resumeIo.countDown()
            buffer.close(1_000)
            threads.shutdown()
            assertTrue(threads.awaitTermination(5, SECONDS))
        }
    }

    @Test
    fun `a window inside a GOP starts at that GOP rather than the next keyframe`() {
        val buffer = ReplayChunkBuffer(temp.newFolder(), 10_000, targetChunkMillis = 1_000)
        buffer.feed(avcConfig(1), 0)
        for (ts in listOf(0L, 1_000L, 2_000L, 3_000L)) buffer.feed(key(), ts)
        val snapshot = checkNotNull(buffer.captureSnapshot(1_500))
        try {
            assertEquals(1_000L, snapshot.sliceStartOutTs)
            assertEquals(3_000L, snapshot.sliceEndOutTs)
            assertEquals(2, snapshot.pinnedFiles.size)
        } finally {
            snapshot.release()
            buffer.close(3_000)
        }
    }

    @Test
    fun `time eviction drops only chunks strictly outside the window and margin`() {
        val dir = temp.newFolder()
        val buffer = ReplayChunkBuffer(dir, 20_000, targetChunkMillis = 1_000)
        for (ts in 0L..8_000L step 1_000L) buffer.feed(key(), ts)
        buffer.updateLimits(windowMillis = 1_000, maxBufferBytes = 0)
        assertEquals(7, dir.listFiles().orEmpty().size) // end=2s 刚好在余量边界
        val snapshot = checkNotNull(buffer.captureSnapshot())
        try {
            assertEquals(7_000L, snapshot.sliceStartOutTs)
            assertEquals(1_000L, snapshot.durationMillis)
            assertEquals(8, buffer.snapshotStats().chunkCount)
        } finally {
            snapshot.release()
            buffer.close(8_000)
        }
        assertTrue(dir.listFiles().orEmpty().isEmpty())
        assertFalse(buffer.snapshotStats().hasContent)
        assertNull(buffer.captureSnapshot())
    }

    @Test
    fun `byte eviction retains newest disk chunk and waits for every pin even across close`() {
        val dir = temp.newFolder()
        val buffer = ReplayChunkBuffer(dir, 20_000, targetChunkMillis = 1_000)
        for (ts in 0L..3_000L step 1_000L) buffer.feed(key(), ts)
        val first = checkNotNull(buffer.captureSnapshot())
        val second = checkNotNull(buffer.captureSnapshot())
        assertEquals(3, first.pinnedFiles.size)
        buffer.updateLimits(windowMillis = 20_000, maxBufferBytes = 1)
        val latest = checkNotNull(buffer.captureSnapshot())
        assertEquals(listOf(first.pinnedFiles.last()), latest.pinnedFiles)
        first.release()
        first.release()
        assertTrue(second.pinnedFiles.all { it.isFile })
        buffer.close(3_000)
        assertTrue(second.pinnedFiles.all { it.isFile })
        second.release()
        assertEquals(latest.pinnedFiles, dir.listFiles().orEmpty().toList())
        latest.release()
        latest.release()
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `changed decoder headers cut at the next GOP and snapshots keep only matching contiguous chunks`() {
        val buffer = ReplayChunkBuffer(temp.newFolder(), 20_000, targetChunkMillis = 1_000)
        buffer.feed(avcConfig(1), 0)
        buffer.feed(aacConfig(1), 0)
        buffer.feed(key(), 0)
        val original = checkNotNull(buffer.captureSnapshot())
        buffer.feed(avcConfig(1), 100) // 同样字节的新数组不触发切块
        buffer.feed(key(), 200)
        assertEquals(1, buffer.snapshotStats().chunkCount)

        buffer.feed(avcConfig(2), 250)
        buffer.feed(inter(), 300) // 不可把新配置的非关键帧写入旧块
        buffer.feed(key(), 400)
        val changedVideo = checkNotNull(buffer.captureSnapshot())
        try {
            assertEquals(400L, changedVideo.sliceStartOutTs)
            assertEquals(1, changedVideo.memoryTailChunks.size)
            assertTrue(changedVideo.pinnedFiles.isEmpty())
            assertFalse(original.memoryTailChunks.single().codecSignature == changedVideo.memoryTailChunks.single().codecSignature)
            assertArrayEquals(avcConfig(1).data, readTail(original.memoryTailChunks.single()).first().data)
            assertArrayEquals(avcConfig(2).data, readTail(changedVideo.memoryTailChunks.single()).first().data)
            buffer.feed(aacConfig(2), 450)
            buffer.feed(key(), 500)
            buffer.feed(key(), 1_500)
            val changedAudio = checkNotNull(buffer.captureSnapshot())
            try {
                assertEquals(500L, changedAudio.sliceStartOutTs)
                assertEquals(1, changedAudio.pinnedFiles.size)
                assertArrayEquals(aacConfig(2).data, readTags(changedAudio.pinnedFiles.single())[1].data)
            } finally {
                changedAudio.release()
            }
        } finally {
            original.release()
            changedVideo.release()
            buffer.close(1_500)
        }
    }

    @Test
    fun `returning to an earlier codec cannot skip an incompatible middle chunk`() {
        val buffer = ReplayChunkBuffer(temp.newFolder(), 20_000, targetChunkMillis = 1_000)
        try {
            buffer.feed(avcConfig(1), 0)
            buffer.feed(key(), 0)
            buffer.feed(avcConfig(2), 100)
            buffer.feed(key(), 200)
            buffer.feed(avcConfig(1), 300)
            buffer.feed(key(), 400)
            buffer.feed(key(), 1_400)
            val snapshot = checkNotNull(buffer.captureSnapshot())
            try {
                assertEquals(400L, snapshot.sliceStartOutTs)
                assertEquals(1, snapshot.pinnedFiles.size)
                assertEquals(1, snapshot.memoryTailChunks.size)
                assertArrayEquals(avcConfig(1).data, readTags(snapshot.pinnedFiles.single()).first().data)
            } finally {
                snapshot.release()
            }
        } finally {
            buffer.close(1_400)
        }
    }

    @Test
    fun `stream reset rotates even when decoder headers are unchanged`() {
        val dir = temp.newFolder()
        val buffer = ReplayChunkBuffer(dir, 10_000)
        buffer.feed(avcConfig(1), 0)
        buffer.feed(key(), 0)
        buffer.onStreamReset("测试重置")
        buffer.feed(inter(), 20)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
        buffer.feed(key(), 40)
        val snapshot = checkNotNull(buffer.captureSnapshot())
        try {
            assertEquals(2, buffer.snapshotStats().chunkCount)
            assertEquals(40L, snapshot.memoryTailChunks.single().startOutTs)
            assertEquals(2, readTags(dir.listFiles().orEmpty().single()).size)
        } finally {
            snapshot.release()
            buffer.close(40)
        }
    }

    @Test
    fun `a long GOP cannot grow memory indefinitely and recovery still begins at a keyframe`() {
        val buffer = ReplayChunkBuffer(temp.newFolder(), 10_000)
        buffer.feed(key(), 0)
        val largeInter = FlvTag(Flv.TAG_VIDEO, 0, ByteArray(12 * 1024 * 1024).apply { this[0] = 0x27; this[1] = 1 })
        for (ts in 1L..5L) buffer.feed(largeInter, ts)
        assertTrue(buffer.snapshotStats().bufferBytes <= 32L * 1024 * 1024)
        buffer.feed(key(), 50)
        val snapshot = checkNotNull(buffer.captureSnapshot())
        try {
            assertEquals(1, snapshot.pinnedFiles.size)
            assertTrue(snapshot.memoryTailChunks.single().tags.first().first.isKeyframe)
        } finally {
            snapshot.release()
            buffer.close(50)
        }
    }

    @Test
    fun `enhanced FLV chunks keep their FourCC configuration and skip sequence headers as GOP starts`() {
        val buffer = ReplayChunkBuffer(temp.newFolder(), 10_000, targetChunkMillis = 1_000)
        val header = enhanced(Flv.TAG_VIDEO, 0x90, "hvc1")
        buffer.feed(header, 0)
        assertNull(buffer.captureSnapshot())
        buffer.feed(enhanced(Flv.TAG_VIDEO, 0x93, "hvc1"), 100)
        buffer.feed(enhanced(Flv.TAG_VIDEO, 0xA1, "hvc1"), 1_200)
        buffer.feed(enhanced(Flv.TAG_VIDEO, 0x91, "hvc1"), 1_300)
        val snapshot = checkNotNull(buffer.captureSnapshot())
        try {
            val tags = readTags(snapshot.pinnedFiles.single())
            assertArrayEquals(header.data, tags[0].data)
            assertTrue(tags[1].isKeyframe)
            assertEquals(0L, tags[1].timestamp)
            assertTrue(snapshot.hasVideo)
            assertFalse(snapshot.audioOnly)
        } finally {
            snapshot.release()
            buffer.close(1_300)
        }
    }

    @Test
    fun `enhanced audio only stream starts and rotates on media packets without a video keyframe`() {
        val buffer = ReplayChunkBuffer(temp.newFolder(), 10_000, targetChunkMillis = 1_000)
        val header = enhanced(Flv.TAG_AUDIO, 0x90, "Opus")
        val packet = enhanced(Flv.TAG_AUDIO, 0x91, "Opus")
        buffer.feed(header, 0)
        assertNull(buffer.captureSnapshot())
        buffer.feed(packet, 50)
        buffer.feed(packet, 1_050)
        val snapshot = checkNotNull(buffer.captureSnapshot())
        try {
            assertTrue(snapshot.audioOnly)
            assertFalse(buffer.snapshotStats().seenVideo)
            val tags = readTags(snapshot.pinnedFiles.single())
            assertArrayEquals(header.data, tags.first().data)
            assertArrayEquals(packet.data, tags.last().data)
            assertEquals(listOf(0L, 0L), tags.map { it.timestamp })
        } finally {
            snapshot.release()
            buffer.close(1_050)
        }
    }

    @Test
    fun `recorder sink receives sanitized metadata and monotonic times on jumps and reconnect without opening segments`() = runBlocking {
        val amf = byteArrayOf(2, 0, 10) + "onMetaData".toByteArray() + byteArrayOf(3, 0, 8) +
            "duration".toByteArray() + byteArrayOf(0, 0x40, 0x24, 0, 0, 0, 0, 0, 0, 0, 0, 9)
        val script = FlvTag(Flv.TAG_SCRIPT, 0L, amf)
        val bodies = ArrayDeque(listOf(
            flvBytes(script to 100L, key() to 140L, inter() to 130L, key() to 60_000L),
            flvBytes(key() to 8L, inter() to 18L),
        ))
        var connections = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(bodies.removeFirst().toResponseBody()).build()
        }.build()
        val timestamps = mutableListOf<Long>()
        val resetsAt = mutableListOf<Int>()
        var finalTs: Long? = null
        val sink = object : FlvTagSink {
            override fun onTag(tag: FlvTag, outTs: Long, wallClockMillis: Long): Long {
                if (tag.isScript) assertArrayEquals(ByteArray(8), tag.data.copyOfRange(25, 33))
                assertTrue(wallClockMillis > 0L)
                timestamps += outTs
                return 10L
            }
            override fun onStreamReset(reason: String) { resetsAt += timestamps.size }
            override fun close(finalOutTs: Long) { finalTs = finalOutTs }
        }
        val session = File(temp.root, "must-not-create")
        val recorder = FlvRecorder(session, resolve = {
            if (connections++ < 2) StreamInfo("http://localhost/live.flv", StreamFormat.FLV)
            else throw StreamNotAvailableException("测试结束")
        }, client = client, tagSink = sink)
        recorder.run()
        assertEquals(listOf(0L, 40L, 40L, 41L, 42L, 52L), timestamps)
        assertEquals(listOf(3, 4), resetsAt)
        assertEquals(52L, finalTs)
        assertEquals(60L, recorder.stats.value.bytesTotal)
        assertEquals(52L, recorder.stats.value.outputDurationMillis)
        assertEquals(0, recorder.stats.value.segmentsOpened)
        assertFalse(recorder.stats.value.running)
        assertFalse(session.exists())
    }

    @Test
    fun `pinned capture protects pre-roll and post-roll chunks from window and byte eviction without duplicates`() {
        val dir = temp.newFolder()
        val buffer = ReplayChunkBuffer(dir, windowMillis = 3_000L, targetChunkMillis = 1_000L)
        buffer.feed(avcConfig(1), 0L)
        for (ts in 0L..5_000L step 1_000L) buffer.feed(key(), ts)

        val capture = checkNotNull(buffer.beginPinnedCapture(preRollMillis = 2_000L))
        assertEquals(3_000L, capture.startOutTs)
        assertFalse(capture.isSealed)

        // 同时收紧字节上限与推进远超窗口+余量的续录时长，触发主环淘汰。
        buffer.updateLimits(windowMillis = 2_000L, maxBufferBytes = 1L)
        for (ts in 6_000L..13_000L step 1_000L) buffer.feed(key(), ts)

        val normal = checkNotNull(buffer.captureSnapshot())
        val pinned = checkNotNull(buffer.finishPinnedCapture(capture))
        assertNull("同一句柄不可重复 finish", buffer.finishPinnedCapture(capture))
        try {
            assertTrue("主环普通快照应已被淘汰缩短", normal.sliceStartOutTs > 3_000L)
            assertEquals(3_000L, pinned.sliceStartOutTs)
            assertEquals(13_000L, pinned.sliceEndOutTs)
            assertEquals(10_000L, pinned.durationMillis)
            assertEquals(10, pinned.pinnedFiles.size)
            assertEquals("磁盘块不得重复纳入", pinned.pinnedFiles.size, pinned.pinnedFiles.distinct().size)
            assertEquals(1, pinned.memoryTailChunks.size)
            assertEquals(13_000L, pinned.memoryTailChunks.single().startOutTs)
            assertTrue(pinned.pinnedFiles.all { it.isFile && readTags(it).size >= 2 })
        } finally {
            normal.release()
            pinned.release()
            buffer.close(13_000L)
        }
        assertTrue("释放 Pin 并关闭后磁盘临时文件应彻底回收", dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `pinned capture seals automatically on codec switch and excludes incompatible or post-switch chunks`() {
        val dir = temp.newFolder()
        val buffer = ReplayChunkBuffer(dir, windowMillis = 20_000L, targetChunkMillis = 1_000L)
        buffer.feed(avcConfig(1), 0L)
        for (ts in listOf(0L, 1_000L, 2_000L)) buffer.feed(key(), ts)

        val capture = checkNotNull(buffer.beginPinnedCapture(preRollMillis = 5_000L))
        assertFalse(capture.isSealed)

        // 切换编码头并在下一关键帧开新块：新块不同签名立即触发 seal，但旧块 2s 仍完整保留。
        buffer.feed(avcConfig(2), 2_500L)
        buffer.feed(key(), 3_000L)
        assertTrue(capture.isSealed)

        // 即使后续又切回 avcConfig(1)，也不得跨过异构块拼接。
        buffer.feed(avcConfig(1), 3_500L)
        buffer.feed(key(), 4_000L)
        buffer.feed(key(), 5_000L)

        val snapshot = checkNotNull(buffer.finishPinnedCapture(capture))
        try {
            assertEquals(0L, snapshot.sliceStartOutTs)
            assertEquals(2_000L, snapshot.sliceEndOutTs)
            assertEquals(3, snapshot.pinnedFiles.size)
            assertTrue(snapshot.memoryTailChunks.isEmpty())
            for (file in snapshot.pinnedFiles) {
                assertArrayEquals(avcConfig(1).data, readTags(file).first().data)
            }
        } finally {
            snapshot.release()
            buffer.close(5_000L)
        }
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `pinned capture seals on stream reset and close while cancelPinnedCapture is idempotent and cleans up`() {
        val dir = temp.newFolder()
        val buffer = ReplayChunkBuffer(dir, windowMillis = 20_000L, targetChunkMillis = 1_000L)
        buffer.feed(avcConfig(1), 0L)
        for (ts in 0L..4_000L step 1_000L) buffer.feed(key(), ts)

        val capKeep = checkNotNull(buffer.beginPinnedCapture(preRollMillis = 3_000L))
        val capCancel = checkNotNull(buffer.beginPinnedCapture(preRollMillis = 3_000L))
        assertFalse(capKeep.isSealed)

        buffer.onStreamReset("测试重连")
        assertTrue(capKeep.isSealed)
        assertTrue(capCancel.isSealed)

        // 重连后的新分片不得混入已封口采集。
        buffer.feed(key(), 5_000L)
        buffer.updateLimits(windowMillis = 20_000L, maxBufferBytes = 1L)

        buffer.cancelPinnedCapture(capCancel)
        buffer.cancelPinnedCapture(capCancel)
        assertNull(buffer.finishPinnedCapture(capCancel))

        // 关闭缓冲区不应提前删掉未完成 capKeep 锁住的磁盘文件。
        buffer.close(5_000L)
        assertTrue(dir.listFiles().orEmpty().isNotEmpty())

        val rescued = checkNotNull(buffer.finishPinnedCapture(capKeep))
        try {
            assertEquals(1_000L, rescued.sliceStartOutTs)
            assertEquals(4_000L, rescued.sliceEndOutTs)
            assertTrue(rescued.pinnedFiles.all { it.isFile })
        } finally {
            rescued.release()
        }
        assertTrue("释放全部 Pin 后残留磁盘块必须删除", dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `pinned capture started during active disk flush includes flushing chunk exactly once`() {
        val ioStarted = CountDownLatch(1)
        val resumeIo = CountDownLatch(1)
        val dir = object : File(temp.newFolder().path) {
            override fun toPath(): Path {
                ioStarted.countDown()
                check(resumeIo.await(10, SECONDS)) { "测试未放行刷盘" }
                return super.toPath()
            }
        }
        val buffer = ReplayChunkBuffer(dir, 10_000L, targetChunkMillis = 1_000L)
        val threads = Executors.newFixedThreadPool(2)
        try {
            buffer.feed(key(), 0L)
            buffer.feed(inter(), 800L)
            val writer = threads.submit<Long> { buffer.feed(key(), 1_000L) }
            assertTrue(ioStarted.await(5, SECONDS))

            val capture = threads.submit<ReplayChunkBuffer.PinnedCapture> {
                checkNotNull(buffer.beginPinnedCapture(preRollMillis = 5_000L))
            }.get(5, SECONDS)
            assertEquals(0L, capture.startOutTs)

            resumeIo.countDown()
            writer.get(5, SECONDS)
            buffer.feed(key(), 2_000L)

            val snap = checkNotNull(buffer.finishPinnedCapture(capture))
            try {
                assertEquals(0L, snap.sliceStartOutTs)
                assertEquals(2_000L, snap.sliceEndOutTs)
                assertEquals(2, snap.pinnedFiles.size)
                assertEquals(2, snap.pinnedFiles.distinct().size)
                assertEquals(1, snap.memoryTailChunks.size)
                assertEquals(2_000L, snap.memoryTailChunks.single().startOutTs)
            } finally {
                snap.release()
            }
        } finally {
            resumeIo.countDown()
            buffer.close(2_000L)
            threads.shutdown()
            assertTrue(threads.awaitTermination(5, SECONDS))
        }
    }

    @Test
    fun `pinned capture seals on streamEpoch change even when codec signature stays identical`() {
        // 场景一：onStreamReset 在 beginPinnedCapture 之前置位 pendingEpochReset，后续重连编码头未变但 epoch 递增。
        val dir1 = temp.newFolder()
        val buffer1 = ReplayChunkBuffer(dir1, windowMillis = 20_000L, targetChunkMillis = 1_000L)
        buffer1.feed(avcConfig(1), 0L)
        buffer1.feed(key(), 0L)
        buffer1.feed(key(), 1_000L)
        buffer1.feed(key(), 2_000L)
        buffer1.onStreamReset("重连前复位")

        val cap1 = checkNotNull(buffer1.beginPinnedCapture(preRollMillis = 5_000L))
        assertFalse(cap1.isSealed)

        // 重连后下发相同编码头与关键帧，新块进入新 epoch -> 必须立刻封口并排除新 epoch 分片。
        buffer1.feed(avcConfig(1), 2_500L)
        buffer1.feed(key(), 3_000L)
        assertTrue("相同编码头跨 streamEpoch 必须触发封口", cap1.isSealed)
        buffer1.feed(key(), 4_000L)
        buffer1.feed(key(), 5_000L)

        val snap1 = checkNotNull(buffer1.finishPinnedCapture(cap1))
        try {
            assertEquals(0L, snap1.sliceStartOutTs)
            assertEquals(2_000L, snap1.sliceEndOutTs)
            assertEquals(3, snap1.pinnedFiles.size)
            assertTrue(snap1.memoryTailChunks.isEmpty())
        } finally {
            snap1.release()
            buffer1.close(5_000L)
        }
        assertTrue(dir1.listFiles().orEmpty().isEmpty())

        // 场景二：解码头先切为 2 再在关键帧前切回 1，签名未变但 streamEpoch 递增，同样须在边界封口；
        // 且新开启的 PinnedCapture 不得向前跨越 epoch 边界回捞旧段。
        val dir2 = temp.newFolder()
        val buffer2 = ReplayChunkBuffer(dir2, windowMillis = 20_000L, targetChunkMillis = 1_000L)
        buffer2.feed(avcConfig(1), 0L)
        buffer2.feed(key(), 0L)
        buffer2.feed(key(), 1_000L)
        val cap2 = checkNotNull(buffer2.beginPinnedCapture(preRollMillis = 5_000L))

        buffer2.feed(avcConfig(2), 1_200L)
        buffer2.feed(avcConfig(1), 1_400L)
        buffer2.feed(key(), 2_000L)
        assertTrue(cap2.isSealed)
        buffer2.feed(key(), 3_000L)

        val capAfterEpoch = checkNotNull(buffer2.beginPinnedCapture(preRollMillis = 10_000L))
        assertEquals("新 epoch 开启的 Pin 不得回捞旧 epoch 分片", 2_000L, capAfterEpoch.startOutTs)

        val snap2 = checkNotNull(buffer2.finishPinnedCapture(cap2))
        val snapAfter = checkNotNull(buffer2.finishPinnedCapture(capAfterEpoch))
        try {
            assertEquals(0L, snap2.sliceStartOutTs)
            assertEquals(1_000L, snap2.sliceEndOutTs)
            assertEquals(2, snap2.pinnedFiles.size)
            assertTrue(snap2.memoryTailChunks.isEmpty())

            assertEquals(2_000L, snapAfter.sliceStartOutTs)
            assertEquals(3_000L, snapAfter.sliceEndOutTs)
            assertEquals(1, snapAfter.pinnedFiles.size)
            assertEquals(1, snapAfter.memoryTailChunks.size)
        } finally {
            snap2.release()
            snapAfter.release()
            buffer2.close(3_000L)
        }
        assertTrue(dir2.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `disk flush IOException seals pinned capture before missing chunk without bridging a gap`() {
        val realDir = temp.newFolder()
        val blockingFile = temp.newFile("flush-io-blocker")
        val flushAttempt = AtomicInteger(0)
        val failingDir = object : File(realDir.path) {
            override fun toPath(): Path =
                if (flushAttempt.incrementAndGet() == 2) blockingFile.toPath() else realDir.toPath()
        }
        val buffer = ReplayChunkBuffer(failingDir, windowMillis = 20_000L, targetChunkMillis = 1_000L)
        buffer.feed(avcConfig(1), 0L)
        buffer.feed(key(), 0L)
        buffer.feed(inter(), 500L)
        buffer.feed(key(), 1_000L) // 第 1 次刷盘成功：chunk 0 (0..1s) 落盘，chunk 1 (1s) 活跃。

        val capture = checkNotNull(buffer.beginPinnedCapture(preRollMillis = 10_000L))
        assertEquals(0L, capture.startOutTs)
        assertFalse(capture.isSealed)

        buffer.feed(inter(), 1_500L)
        var threwIo = false
        try {
            buffer.feed(key(), 2_000L) // 第 2 次刷盘（chunk 1）触发 IOException 丢块。
        } catch (_: IOException) {
            threwIo = true
        }
        assertTrue("第 2 次刷盘应抛出 IOException", threwIo)
        assertTrue("缺块后 PinnedCapture 必须立刻封口", capture.isSealed)

        // 后续刷盘恢复正常（chunk 2/3 成功落盘），也不得越过缺失的 chunk 1 继续拼接。
        buffer.feed(key(), 3_000L)
        buffer.feed(key(), 4_000L)

        val snap = checkNotNull(buffer.finishPinnedCapture(capture))
        try {
            assertEquals(0L, snap.sliceStartOutTs)
            assertEquals(1_000L, snap.sliceEndOutTs)
            assertEquals("只能保留缺块之前的 chunk 0，绝不跨洞拼入 chunk 2/3", 1, snap.pinnedFiles.size)
            assertTrue(snap.memoryTailChunks.isEmpty())
        } finally {
            snap.release()
            buffer.close(4_000L)
        }
        assertTrue(realDir.listFiles().orEmpty().isEmpty())
    }

    private fun ReplayChunkBuffer.feed(tag: FlvTag, ts: Long) = onTag(tag, ts, 10_000L + ts)

    private fun avcConfig(marker: Byte) = FlvTag(Flv.TAG_VIDEO, 0, byteArrayOf(0x17, 0, 0, 0, 0, marker))
    private fun aacConfig(marker: Byte) = FlvTag(Flv.TAG_AUDIO, 0, byteArrayOf(0xAF.toByte(), 0, marker))
    private fun key() = FlvTag(Flv.TAG_VIDEO, 0, byteArrayOf(0x17, 1, 0, 0, 0, 0x65))
    private fun inter() = FlvTag(Flv.TAG_VIDEO, 0, byteArrayOf(0x27, 1, 0, 0, 0, 0x41))
    private fun enhanced(type: Int, header: Int, fourcc: String) =
        FlvTag(type, 0, byteArrayOf(header.toByte()) + fourcc.toByteArray(Charsets.US_ASCII) + byteArrayOf(1))

    private fun readTail(chunk: MemoryTailChunk): List<FlvTag> = temp.newFile().let {
        chunk.writeFlvTo(it)
        readTags(it)
    }

    private fun readTags(file: File): List<FlvTag> = file.source().buffer().use { source ->
        val reader = FlvReader(source)
        reader.readFileHeader()
        generateSequence { reader.readTag() }.toList()
    }

    private fun flvBytes(vararg tags: Pair<FlvTag, Long>): ByteArray = ByteArrayOutputStream().apply {
        Flv.writeFileHeader(this)
        tags.forEach { (tag, timestamp) -> Flv.writeTag(this, tag, timestamp) }
    }.toByteArray()
}
