package com.liverec.desktop.recorder

import com.liverec.desktop.data.SEGMENT_NEVER
import com.liverec.desktop.data.resolveSegmentMillis
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.platform.StreamNotAvailableException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.buffer
import okio.source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class ManualSplitSegmentTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val avcSeq = byteArrayOf(0x17, 0x00, 0x00, 0x00, 0x00)
    private val avcKey = byteArrayOf(0x17, 0x01, 0x00, 0x00, 0x00, 0x65)
    private val avcInter = byteArrayOf(0x27, 0x01, 0x00, 0x00, 0x00, 0x41)

    private fun tagBytes(ts: Long, data: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, ts, data), ts)
    }.toByteArray()

    @Test
    fun `manual split works in SEGMENT_NEVER mode, aligns strictly to next IDR, and deduplicates repeat clicks`() = runBlocking {
        val allowNonIdr = CountDownLatch(1)
        val allowNextIdr = CountDownLatch(1)
        val allowFinish = CountDownLatch(1)
        val nonIdrSent = CountDownLatch(1)

        val server = ServerSocket(0)
        val port = server.localPort
        val serverThread = thread(isDaemon = true) {
            runCatching {
                server.accept().use { sock ->
                    val reader = sock.getInputStream().bufferedReader()
                    while (!reader.readLine().isNullOrEmpty()) Unit
                    val out = sock.getOutputStream()
                    out.write(
                        "HTTP/1.1 200 OK\r\nContent-Type: video/x-flv\r\nConnection: close\r\n\r\n"
                            .toByteArray(Charsets.US_ASCII),
                    )
                    Flv.writeFileHeader(out)
                    out.write(tagBytes(0L, avcSeq))
                    out.write(tagBytes(0L, avcKey))
                    out.write(tagBytes(500L, avcInter))
                    out.flush()

                    assertTrue(allowNonIdr.await(5, TimeUnit.SECONDS))
                    // 发送非关键帧：严禁提前在 Non-IDR 切段
                    out.write(tagBytes(1_000L, avcInter))
                    out.flush()
                    nonIdrSent.countDown()

                    assertTrue(allowNextIdr.await(5, TimeUnit.SECONDS))
                    // 发送下一个 IDR 关键帧：应在此处无损封口 seg_000.flv 并开 seg_001.flv.part
                    out.write(tagBytes(1_500L, avcKey))
                    out.write(tagBytes(2_100L, avcInter))
                    out.flush()

                    assertTrue(allowFinish.await(5, TimeUnit.SECONDS))
                }
            }
        }

        val sessionDir = tempFolder.newFolder("manual_split_never")
        val closedFiles = mutableListOf<Pair<File, Long>>()
        val calls = AtomicInteger(0)
        val recorder = FlvRecorder(
            sessionDir = sessionDir,
            resolve = {
                if (calls.getAndIncrement() == 0) {
                    StreamInfo(url = "http://127.0.0.1:$port/live.flv", format = StreamFormat.FLV)
                } else {
                    throw StreamNotAvailableException("测试结束")
                }
            },
            segmentMillis = resolveSegmentMillis(SEGMENT_NEVER),
        )
        recorder.onSegmentClosed = { file, offset ->
            synchronized(closedFiles) { closedFiles += file to offset }
        }

        // 未启动录制时必须拒绝
        assertEquals(SplitSegmentRequestStatus.NOT_RECORDING, recorder.requestSegmentSplit().status)

        val job = launch(Dispatchers.IO) { recorder.run() }
        try {
            // 等待首段真正写入媒体帧
            withTimeout(5_000L) {
                while (recorder.currentOutputDurationMillis() < 500L) {
                    delay(15)
                }
            }

            // 第一次手动切段排队，第二次立即连点返回 ALREADY_PENDING
            val first = recorder.requestSegmentSplit()
            assertEquals(SplitSegmentRequestStatus.QUEUED, first.status)
            assertNotNull(first.completion)
            assertTrue(recorder.isSplitPending())

            val second = recorder.requestSegmentSplit()
            assertEquals(SplitSegmentRequestStatus.ALREADY_PENDING, second.status)

            // 放行非关键帧：必须仍然等待 IDR，不提前生成 seg_000.flv
            allowNonIdr.countDown()
            assertTrue(nonIdrSent.await(5, TimeUnit.SECONDS))
            withTimeout(5_000L) {
                while (recorder.currentOutputDurationMillis() < 1_000L) {
                    delay(15)
                }
            }
            assertTrue("Non-IDR 不得提前切段", recorder.isSplitPending())
            assertFalse("Non-IDR 后 seg_000.flv 不应出现", File(sessionDir, "seg_000.flv").exists())

            // 放行下一个 IDR：无损封口 seg_000.flv 且不断流继续写 seg_001.flv.part
            allowNextIdr.countDown()
            val outcome = withTimeout(5_000L) { first.completion!!.await() }
            assertTrue("期望手动切段成功落盘：$outcome", outcome is SplitSegmentOutcome.Completed)
            val completed = outcome as SplitSegmentOutcome.Completed
            assertEquals("seg_000.flv", completed.file.name)
            assertEquals(1_500L, completed.durationMillis)
            assertTrue("封口分段应立即存在磁盘", completed.file.isFile)
            assertFalse("切段完成后 pending 标志必须清零", recorder.isSplitPending())
            assertTrue("录制应持续不断流并开启第二段", File(sessionDir, "seg_001.flv.part").isFile)

            // 结束录制，收尾第二段
            allowFinish.countDown()
            withTimeout(5_000L) { job.join() }
            serverThread.join(3_000)

            val segFiles = RecordingStorage.segments(sessionDir)
            assertEquals(listOf("seg_000.flv", "seg_001.flv"), segFiles.map { it.name })
            assertEquals(2, synchronized(closedFiles) { closedFiles.size })
            assertEquals(0L, synchronized(closedFiles) { closedFiles[0].second })
            assertEquals(1_500L, synchronized(closedFiles) { closedFiles[1].second })

            // 直接解析第二段 seg_001.flv，核验序列头已重写、首媒体帧为 IDR 且 dts 严格归零
            val seg1Tags = mutableListOf<FlvTag>()
            segFiles[1].source().buffer().use { src ->
                val reader = FlvReader(src)
                reader.readFileHeader()
                while (true) {
                    val tag = reader.readTag() ?: break
                    seg1Tags += tag
                }
            }
            assertTrue("seg_001.flv 首条必须重写序列头", seg1Tags.firstOrNull()?.isVideoConfig == true)
            val firstMedia = seg1Tags.firstOrNull { !it.isVideoConfig && !it.isAudioConfig && !it.isScript }
            assertNotNull("seg_001.flv 必须含实际视频帧", firstMedia)
            assertTrue("seg_001.flv 首媒体帧必须为关键帧（GOP 对齐）", firstMedia!!.isKeyframe)
            assertEquals("seg_001.flv 首帧时间戳必须严格归零 (dts = 0)", 0L, firstMedia.timestamp)
        } finally {
            allowNonIdr.countDown()
            allowNextIdr.countDown()
            allowFinish.countDown()
            recorder.stop()
            job.cancel()
            runCatching { server.close() }
        }
    }

    @Test
    fun `manual split rejects NOT_READY before first media frame and resolves cleanly when stream stops early`() = runBlocking {
        val allowFirstMedia = CountDownLatch(1)
        val allowClose = CountDownLatch(1)
        val server = ServerSocket(0)
        val port = server.localPort
        val serverThread = thread(isDaemon = true) {
            runCatching {
                server.accept().use { sock ->
                    val reader = sock.getInputStream().bufferedReader()
                    while (!reader.readLine().isNullOrEmpty()) Unit
                    val out = sock.getOutputStream()
                    out.write(
                        "HTTP/1.1 200 OK\r\nContent-Type: video/x-flv\r\nConnection: close\r\n\r\n"
                            .toByteArray(Charsets.US_ASCII),
                    )
                    Flv.writeFileHeader(out)
                    // 仅发序列头（无真实视频帧）
                    out.write(tagBytes(0L, avcSeq))
                    out.flush()

                    assertTrue(allowFirstMedia.await(5, TimeUnit.SECONDS))
                    out.write(tagBytes(0L, avcKey))
                    out.write(tagBytes(400L, avcInter))
                    out.flush()

                    assertTrue(allowClose.await(5, TimeUnit.SECONDS))
                }
            }
        }

        val sessionDir = tempFolder.newFolder("manual_split_early_stop")
        val calls = AtomicInteger(0)
        val recorder = FlvRecorder(
            sessionDir = sessionDir,
            resolve = {
                if (calls.getAndIncrement() == 0) {
                    StreamInfo(url = "http://127.0.0.1:$port/live.flv", format = StreamFormat.FLV)
                } else {
                    throw StreamNotAvailableException("流结束")
                }
            },
            segmentMillis = resolveSegmentMillis(SEGMENT_NEVER),
        )

        val job = launch(Dispatchers.IO) { recorder.run() }
        try {
            withTimeout(5_000L) {
                while (recorder.stats.value.firstTagAtMillis <= 0L) delay(15)
            }
            assertEquals(SplitSegmentRequestStatus.NOT_READY, recorder.requestSegmentSplit().status)

            allowFirstMedia.countDown()
            withTimeout(5_000L) {
                while (recorder.currentOutputDurationMillis() < 400L) delay(15)
            }

            val submission = recorder.requestSegmentSplit()
            assertEquals(SplitSegmentRequestStatus.QUEUED, submission.status)
            assertTrue(recorder.isSplitPending())

            // 不再发第二个 IDR，直接结束流：pending 必须正常结束不悬挂
            allowClose.countDown()
            val outcome = withTimeout(5_000L) { submission.completion!!.await() }
            assertTrue("早停时已有内容应封口并完成：$outcome", outcome is SplitSegmentOutcome.Completed)
            withTimeout(5_000L) { job.join() }
            serverThread.join(3_000)
            assertFalse(recorder.isSplitPending())
            assertEquals(SplitSegmentRequestStatus.NOT_RECORDING, recorder.requestSegmentSplit().status)
        } finally {
            allowFirstMedia.countDown()
            allowClose.countDown()
            recorder.stop()
            job.cancel()
            runCatching { server.close() }
        }
    }

    @Test
    fun `RecordingController submitSplitSegment toggles splitPending and triggers RecordingStorage revision`() = runBlocking {
        val allowNextIdr = CountDownLatch(1)
        val allowClose = CountDownLatch(1)
        val server = ServerSocket(0)
        val port = server.localPort
        val serverThread = thread(isDaemon = true) {
            runCatching {
                server.accept().use { sock ->
                    val reader = sock.getInputStream().bufferedReader()
                    while (!reader.readLine().isNullOrEmpty()) Unit
                    val out = sock.getOutputStream()
                    out.write(
                        "HTTP/1.1 200 OK\r\nContent-Type: video/x-flv\r\nConnection: close\r\n\r\n"
                            .toByteArray(Charsets.US_ASCII),
                    )
                    Flv.writeFileHeader(out)
                    out.write(tagBytes(0L, avcSeq))
                    out.write(tagBytes(0L, avcKey))
                    out.write(tagBytes(300L, avcInter))
                    out.flush()

                    assertTrue(allowNextIdr.await(5, TimeUnit.SECONDS))
                    out.write(tagBytes(1_000L, avcKey))
                    out.write(tagBytes(1_300L, avcInter))
                    out.flush()

                    assertTrue(allowClose.await(5, TimeUnit.SECONDS))
                }
            }
        }

        val sessionDir = tempFolder.newFolder("ctrl_split_session")
        val key = "bilibili:split_test_room"
        val calls = AtomicInteger(0)
        val recorder = FlvRecorder(
            sessionDir = sessionDir,
            resolve = {
                if (calls.getAndIncrement() == 0) {
                    StreamInfo(url = "http://127.0.0.1:$port/live.flv", format = StreamFormat.FLV)
                } else {
                    throw StreamNotAvailableException("测试结束")
                }
            },
            segmentMillis = resolveSegmentMillis(SEGMENT_NEVER),
        )
        val revisionBefore = RecordingStorage.revision.value
        val seenClosed = AtomicReference<File?>(null)
        recorder.onSegmentClosed = { file, _ ->
            seenClosed.set(file)
            RecordingStorage.notifyChanged()
        }

        val session = RecordingSession(
            key = key,
            platform = PlatformId.BILIBILI,
            roomInput = "split_test_room",
            roomId = "split_test_room",
            phase = Phase.RECORDING,
            sessionDir = sessionDir,
        )
        RecordingController.resetShutdownForTest()
        RecordingController.upsertSessionForTest(session)
        RecordingController.attachRecorderForTest(key, recorder)

        val job = launch(Dispatchers.IO) { recorder.run() }
        try {
            withTimeout(5_000L) {
                while (recorder.currentOutputDurationMillis() < 300L) delay(15)
            }

            val submission = RecordingController.submitSplitSegment(session)
            assertEquals(SplitSegmentRequestStatus.QUEUED, submission.status)
            assertTrue("提交切段后会话 splitPending 必须立即变为 true", RecordingController.session(key)?.splitPending == true)

            allowNextIdr.countDown()
            val outcome = withTimeout(5_000L) { submission.completion!!.await() }
            assertTrue(outcome is SplitSegmentOutcome.Completed)
            withTimeout(5_000L) {
                while (RecordingController.session(key)?.splitPending == true) delay(10)
            }
            assertFalse("切段落盘后会话 splitPending 必须清零", RecordingController.session(key)?.splitPending == true)
            assertNotNull(seenClosed.get())
            assertTrue("切段落盘后 RecordingStorage.revision 必须递增", RecordingStorage.revision.value > revisionBefore)

            allowClose.countDown()
            withTimeout(5_000L) { job.join() }
            serverThread.join(3_000)
        } finally {
            allowNextIdr.countDown()
            allowClose.countDown()
            recorder.stop()
            job.cancel()
            RecordingController.removeSessionForTest(key)
            runCatching { server.close() }
        }
    }

    @Test
    fun `recoverOrphans normalizes excluded active paths and bumps revision only when recovering`() {
        val rootDir = tempFolder.newFolder("recover_norm_root")
        val activeDir = File(rootDir, "bilibili_777/20261215_120000").apply { mkdirs() }
        val crashedDir = File(rootDir, "bilibili_777/20261214_120000").apply { mkdirs() }

        val activePart = File(activeDir, "seg_001.flv.part")
        val crashedPart = File(crashedDir, "seg_000.flv.part")
        FileOutputStream(activePart).use { it.write(ByteArray(512) { 0x22 }) }
        FileOutputStream(crashedPart).use { it.write(ByteArray(512) { 0x33 }) }
        val oldTs = System.currentTimeMillis() - 180_000L
        activePart.setLastModified(oldTs)
        crashedPart.setLastModified(oldTs)

        // 传入带相对跳转 `..` 与大小写差异的活跃路径，仍必须精确排除活跃目录
        val weirdActivePath = File(activeDir, "../${activeDir.name}").absolutePath.let {
            if (File.separatorChar == '\\') it.uppercase() else it
        }
        val revBefore = RecordingStorage.revision.value
        val recovered = RecordingStorage.recoverOrphans(
            rootDir = rootDir,
            minAgeMillis = 1_000L,
            excludedSessionDirs = setOf(weirdActivePath),
            migrateLegacy = false,
        )

        assertEquals(1, recovered)
        assertTrue("活跃录制目录的 .part 不得被修复分段破坏", activePart.exists())
        assertFalse(File(activeDir, "seg_001.flv").exists())
        assertFalse("历史崩溃目录的 .part 应被正常救回", crashedPart.exists())
        assertTrue(File(crashedDir, "seg_000.flv").exists())
        assertTrue("救回残留后应触发 RecordingStorage.revision 递增", RecordingStorage.revision.value > revBefore)
    }

    @Test(timeout = 20_000L)
    fun `FFmpeg TS pipe watchdog terminates hung process and exposes reconnecting state`() = runBlocking {
        // 用系统自带的可执行程序模拟挂死且永不输出数据的 FFmpeg 子进程（ping 127.0.0.1 -n 30 > nul）
        val fakeFfmpeg = File(tempFolder.root, "hung_ffmpeg.bat").apply {
            writeText("@echo off\r\nping -n 30 127.0.0.1 >nul\r\n")
        }
        val sessionDir = tempFolder.newFolder("hung_pipe_session")
        val calls = AtomicInteger(0)
        val sawReconnecting = java.util.concurrent.atomic.AtomicBoolean(false)
        val sawAttempt = AtomicInteger(0)

        val recorder = FlvRecorder(
            sessionDir = sessionDir,
            resolve = {
                if (calls.getAndIncrement() == 0) {
                    StreamInfo(url = "http://127.0.0.1:9/live.m3u8", format = StreamFormat.TS)
                } else {
                    throw StreamNotAvailableException("重连收尾")
                }
            },
            ffmpegBinProvider = { fakeFfmpeg.absolutePath },
            pipeIdleTimeoutMillis = 400L,
        )

        val watcher = launch(Dispatchers.Default) {
            recorder.stats.collect { st ->
                if (st.reconnecting) {
                    sawReconnecting.set(true)
                    sawAttempt.set(st.reconnectAttempt)
                }
            }
        }
        val startMs = System.currentTimeMillis()
        try {
            withTimeout(12_000L) { recorder.run() }
        } finally {
            watcher.cancel()
        }
        val elapsed = System.currentTimeMillis() - startMs

        assertTrue("看门狗应在数秒内强制中止挂死子进程并进入重连（实际耗时 ${elapsed}ms）", elapsed < 8_000L)
        assertTrue("看门狗中止后应触发下一次 resolve 重连尝试", calls.get() >= 2)
        assertTrue("重连退避期间 RecorderStats.reconnecting 必须为 true", sawReconnecting.get())
        assertTrue("重连次数 reconnectAttempt 必须 >= 1", sawAttempt.get() >= 1)
        assertFalse("录制完全结束后 reconnecting 必须归零", recorder.stats.value.reconnecting)
    }

    @Test(timeout = 15_000L)
    fun `manual split times out cleanly when stream stalls without new keyframes and allows retry`() = runBlocking {
        val allowSecondIdr = CountDownLatch(1)
        val allowClose = CountDownLatch(1)
        val server = ServerSocket(0)
        val port = server.localPort
        val serverThread = thread(isDaemon = true) {
            runCatching {
                server.accept().use { sock ->
                    val reader = sock.getInputStream().bufferedReader()
                    while (!reader.readLine().isNullOrEmpty()) Unit
                    val out = sock.getOutputStream()
                    out.write(
                        "HTTP/1.1 200 OK\r\nContent-Type: video/x-flv\r\nConnection: close\r\n\r\n"
                            .toByteArray(Charsets.US_ASCII),
                    )
                    Flv.writeFileHeader(out)
                    out.write(tagBytes(0L, avcSeq))
                    out.write(tagBytes(0L, avcKey))
                    out.write(tagBytes(500L, avcInter))
                    out.flush()

                    // 故意停顿模拟卡流，等超时发生后再恢复推关键帧
                    assertTrue(allowSecondIdr.await(10, TimeUnit.SECONDS))
                    out.write(tagBytes(1_200L, avcKey))
                    out.write(tagBytes(1_700L, avcInter))
                    out.flush()

                    assertTrue(allowClose.await(5, TimeUnit.SECONDS))
                }
            }
        }

        val sessionDir = tempFolder.newFolder("split_timeout_session")
        val calls = AtomicInteger(0)
        val recorder = FlvRecorder(
            sessionDir = sessionDir,
            resolve = {
                if (calls.getAndIncrement() == 0) {
                    StreamInfo(url = "http://127.0.0.1:$port/live.flv", format = StreamFormat.FLV)
                } else {
                    throw StreamNotAvailableException("结束")
                }
            },
            segmentMillis = resolveSegmentMillis(SEGMENT_NEVER),
        )
        val key = "test:split_timeout_${System.nanoTime()}"
        val session = RecordingSession(
            key = key,
            platform = PlatformId.BILIBILI,
            roomInput = "1001",
            roomId = "1001",
            phase = Phase.RECORDING,
            sessionDir = sessionDir,
            recordingId = "rec-timeout-1",
        )
        RecordingController.resetShutdownForTest()
        RecordingController.upsertSessionForTest(session)
        RecordingController.attachRecorderForTest(key, recorder)
        val job = launch(Dispatchers.IO) { recorder.run() }
        try {
            withTimeout(5_000L) {
                while (recorder.currentOutputDurationMillis() < 500L) delay(15)
            }

            // 1. 发起带 250ms 超时的切段：期间无新关键帧，应自动 TimedOut 并清除 splitPending
            val timedOutSub = RecordingController.submitSplitSegment(session, timeoutMillis = 250L)
            assertEquals(SplitSegmentRequestStatus.QUEUED, timedOutSub.status)
            assertTrue(recorder.isSplitPending())
            val firstOutcome = withTimeout(3_000L) { timedOutSub.completion!!.await() }
            assertEquals(SplitSegmentOutcome.TimedOut, firstOutcome)
            assertFalse("超时后 recorder pending 标志必须清零", recorder.isSplitPending())
            assertFalse("超时后 session.splitPending 必须清零", RecordingController.session(key)?.splitPending == true)

            // 2. 流恢复后再次发起切段，应正常切出 seg_000.flv
            val retrySub = RecordingController.submitSplitSegment(session, timeoutMillis = 5_000L)
            assertEquals(SplitSegmentRequestStatus.QUEUED, retrySub.status)
            allowSecondIdr.countDown()
            val secondOutcome = withTimeout(5_000L) { retrySub.completion!!.await() }
            assertTrue("恢复后再次切段应成功完成：$secondOutcome", secondOutcome is SplitSegmentOutcome.Completed)

            allowClose.countDown()
            withTimeout(5_000L) { job.join() }
            serverThread.join(3_000)
        } finally {
            allowSecondIdr.countDown()
            allowClose.countDown()
            recorder.stop()
            job.cancel()
            RecordingController.removeSessionForTest(key)
            runCatching { server.close() }
        }
    }

    @Test
    fun `monitorTelemetry surfaces reconnecting state cleanly across all 9 languages`() {
        val reconnectingSession = RecordingSession(
            key = "bilibili:999",
            platform = PlatformId.BILIBILI,
            roomInput = "999",
            roomId = "999",
            phase = Phase.RECORDING,
            stats = RecorderStats(
                running = true,
                outputDurationMillis = 125_000L,
                bytesTotal = 5_242_880L,
                kbps = 0,
                reconnecting = true,
                reconnectAttempt = 2,
            ),
        )
        for (lang in com.liverec.desktop.ui.i18n.AppLanguage.entries) {
            val ms = com.liverec.desktop.ui.i18n.monitorStringsFor(lang)
            val tel = com.liverec.desktop.ui.screens.monitorTelemetry(reconnectingSession, ms)
            assertEquals("00:02:05", tel.duration)
            assertEquals(null, tel.bitrate)
            assertNotNull(tel.size)
            assertEquals(ms.telemetryReconnecting(2), tel.connectionMessage)
            assertTrue(ms.statusReconnecting.isNotBlank())
            assertTrue(ms.splitSegmentTimedOut.isNotBlank())
        }
    }
}
