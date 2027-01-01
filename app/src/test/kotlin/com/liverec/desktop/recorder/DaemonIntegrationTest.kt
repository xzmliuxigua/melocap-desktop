package com.liverec.desktop.recorder

import com.liverec.desktop.core.Http
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.danmaku.GiftMeta
import com.liverec.desktop.data.Credentials
import com.liverec.desktop.data.LiveTriggerMode
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SEGMENT_NEVER
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class DaemonIntegrationTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var recRoot: File
    private var previousRecRoot: File? = null
    private lateinit var stateFile: File
    private lateinit var logFile: File
    private lateinit var flvServer: ServerSocket
    private val flvRunning = AtomicBoolean(true)

    @Before
    fun setUp() {
        previousRecRoot = RecordingStorage.customRootDirectoryForTest()
        recRoot = temp.newFolder("recordings")
        stateFile = File(temp.root, "daemon.json")
        logFile = File(temp.root, "daemon.log")
        DaemonRuntime.stateFileOverrideForTest = stateFile
        DaemonRuntime.logFileOverrideForTest = logFile
        DaemonRuntime.disableDiscoveryForTest = false
        RecordingStorage.setRootDirectory(recRoot)
        RecordingController.resetShutdownForTest()
        startSyntheticFlvServer()
    }

    @After
    fun tearDown() {
        flvRunning.set(false)
        runCatching { flvServer.close() }
        runCatching { DaemonRuntime.shutdown() }
        RecordingController.removeSessionForTest("bilibili:888")
        DaemonRuntime.stateFileOverrideForTest = null
        DaemonRuntime.logFileOverrideForTest = null
        DaemonRuntime.javaExeOverrideForTest = null
        DaemonRuntime.daemonJarOverrideForTest = null
        DaemonRuntime.disableDiscoveryForTest = false
        Credentials.inMemoryOverrideProvider = null
        RecordingController.resetShutdownForTest()
        RecordingController.setRecordingBackendModeProviderForTest { MonitorConfig.RECORDING_BACKEND_AUTO }
        RecordingStorage.setRootDirectoryForTest(previousRecRoot)
    }

    private fun startSyntheticFlvServer() {
        flvServer = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        thread(isDaemon = true, name = "it-flv-emitter") {
            while (flvRunning.get() && !flvServer.isClosed) {
                val sock = try { flvServer.accept() } catch (_: Exception) { break }
                thread(isDaemon = true, name = "it-flv-conn") {
                    runCatching {
                        sock.use { s ->
                            val out = BufferedOutputStream(s.getOutputStream(), 16 * 1024)
                            out.write("HTTP/1.1 200 OK\r\nContent-Type: video/x-flv\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                            Flv.writeFileHeader(out)
                            Flv.writeTag(out, FlvTag(Flv.TAG_VIDEO, 0L, byteArrayOf(0x17, 0x00, 0x00, 0x00, 0x00, 0x01, 0x64, 0x00, 0x1F)), 0L)
                            Flv.writeTag(out, FlvTag(Flv.TAG_AUDIO, 0L, byteArrayOf(0xAF.toByte(), 0x00, 0x12, 0x10)), 0L)
                            var ts = 0L
                            var frame = 0
                            while (flvRunning.get()) {
                                val isKey = (frame % 15 == 0)
                                val videoData = ByteArray(1024)
                                videoData[0] = if (isKey) 0x17 else 0x27
                                videoData[1] = 0x01
                                Flv.writeTag(out, FlvTag(Flv.TAG_VIDEO, ts, videoData), ts)
                                Flv.writeTag(out, FlvTag(Flv.TAG_AUDIO, ts, byteArrayOf(0xAF.toByte(), 0x01, 0x21, 0x00)), ts)
                                out.flush()
                                frame++
                                ts += 66L
                                Thread.sleep(20L)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun requireDaemonBuilt() {
        val pair = DaemonRuntime.discoverLaunchPair()
        assertNotNull("Expected built daemon jar/runtime (run :daemon-headless:daemonFatJar or :daemon-headless:buildDaemonRuntime first)", pair)
    }

    @Test
    fun detachShuttingDownBlocksStopAndReattachRestoresSessionAndDisarmsCookies() = runBlocking {
        requireDaemonBuilt()
        val conn = checkNotNull(DaemonRuntime.ensureStarted(recRoot))

        // 1. 通过真实轻后台启动会话并写入待导出的综合弹幕
        val sessionDir = File(recRoot, "bilibili_888/session_it").apply { mkdirs() }
        val dmStore = DanmakuStore.open(sessionDir)
        dmStore.append(DanmakuItem(300L, "太稳了", "观众1", 11L, DanmakuKind.CHAT))
        dmStore.append(DanmakuItem(800L, "太稳了", "观众2", 12L, DanmakuKind.CHAT))
        dmStore.append(DanmakuItem(1_200L, "挂机测试SC", "大佬", 13L, DanmakuKind.SUPER_CHAT, price = 50, holdMillis = 60_000L))
        dmStore.append(
            DanmakuItem(
                1_600L, "飞船×1", "金主", 14L, DanmakuKind.GIFT, price = 199,
                gift = GiftMeta("bilibili", 88, "飞船", 1, "gold", 199_000),
            ),
        )
        dmStore.finish()

        val backend = DaemonRecordingBackend.forNewSession(
            connection = conn,
            sessionId = "it-session-888",
            relayKey = "bilibili:888",
            platform = PlatformId.BILIBILI,
            roomId = "888",
            streamerId = "s-888",
            displayName = "挂机测试",
            sessionDir = sessionDir,
            quality = 0,
            qualityLabel = "原画",
            roomTitle = "测试标题",
            anchorName = "挂机测试",
            automatic = true,
            segmentMinutes = SEGMENT_NEVER, // 必须归一化成 0 下发
            recordDanmaku = true,
            recordDanmakuGift = true,
            minGiftPriceRmb = 1,
            recordDanmakuSuperChat = true,
            filterDuplicateDanmaku = true,
            danmakuStyle = com.liverec.desktop.data.DanmakuStyleConfig(),
            danmakuFilter = com.liverec.desktop.data.DanmakuFilterConfig(),
            ffmpegPath = null,
            recordingRoot = recRoot,
            initialStream = StreamInfo("http://127.0.0.1:${flvServer.localPort}/live.flv", StreamFormat.FLV),
        )
        val recSession = RecordingSession(
            key = "bilibili:888",
            platform = PlatformId.BILIBILI,
            roomInput = "888",
            roomId = "888",
            streamerId = "s-888",
            displayName = "挂机测试",
            phase = Phase.RECORDING,
            sessionDir = sessionDir,
            recordingId = "it-session-888",
        )
        RecordingController.upsertSessionForTest(recSession)
        val stopCalls = AtomicInteger(0)
        val fakeGuardBackend = object : RecordingBackend {
            override val stats: StateFlow<RecorderStats> = MutableStateFlow(RecorderStats(running = true))
            override var onSegmentClosed: ((File, Long) -> Unit)? = null
            override var onFinishing: (() -> Unit)? = null
            override val supportsDetach: Boolean = true
            override fun currentTimelineMillis() = 0L
            override fun currentOutputDurationMillis() = 0L
            override fun isSplitPending() = false
            override fun segmentDurations() = emptyList<Pair<String, Long>>()
            override fun updateSegmentMillis(newSegmentMillis: Long) = Unit
            override fun requestSegmentSplit() = SplitSegmentSubmission(SplitSegmentRequestStatus.UNSUPPORTED)
            override fun cancelPendingSplitAsTimedOut(expected: CompletableDeferred<SplitSegmentOutcome>) = false
            override suspend fun run() = Unit
            override fun stop() { stopCalls.incrementAndGet() }
        }
        val fakeGuardJob = kotlinx.coroutines.Job()
        RecordingController.attachBackendForTest("bilibili:888", fakeGuardBackend, job = fakeGuardJob)
        try {
            // 验证 detachShuttingDown 阻止 stop()
            assertTrue(RecordingController.beginDetachShutdown())
            RecordingController.stop("bilibili:888")
            assertEquals("detachShuttingDown must block stop on detachable sessions", 0, stopCalls.get())
        } finally {
            fakeGuardJob.cancel()
            RecordingController.removeSessionForTest("bilibili:888")
            RecordingController.resetShutdownForTest()
        }

        // 验证真实后台会话启动 & detach
        val startRes = DaemonRuntime.startSession(
            conn,
            JSONObject()
                .put("sessionId", "it-session-888")
                .put("relayKey", "bilibili:888")
                .put("platform", "bilibili")
                .put("roomId", "888")
                .put("displayName", "挂机测试")
                .put("sessionDir", sessionDir.absolutePath)
                .put("recordingRoot", recRoot.absolutePath)
                .put("segmentMinutes", 0)
                .put("enableDanmakuClient", false)
                .put("filterDuplicateDanmaku", true)
                .put(
                    "initialStream",
                    JSONObject()
                        .put("url", "http://127.0.0.1:${flvServer.localPort}/live.flv")
                        .put("format", "FLV"),
                ),
        )
        assertTrue("Expected daemon start success: ${startRes.exceptionOrNull()}", startRes.isSuccess)
        val dataDeadline = System.currentTimeMillis() + 5_000L
        var hasRecordedData = false
        while (System.currentTimeMillis() < dataDeadline) {
            val active = DaemonRuntime.querySessions(conn)?.firstOrNull { it.sessionId == "it-session-888" }
            if (active != null && active.outputDurationMillis > 0L && active.bytesTotal > 0L) {
                hasRecordedData = true
                break
            }
            Thread.sleep(50L)
        }
        assertTrue("Expected daemon session to record non-empty data before stop", hasRecordedData)

        // 验证关注名单与 Cookie 同步、脱敏与保留
        Credentials.inMemoryOverrideProvider = { p -> if (p == PlatformId.BILIBILI) "SESSDATA=handoff_secret" else null }
        val streamer = Streamer(
            id = "s-888",
            platform = PlatformId.BILIBILI,
            roomInput = "888",
            roomId = "888",
            displayName = "挂机测试",
            enabled = true,
            liveMode = LiveTriggerMode.FULL_RECORD,
            segmentMinutes = SEGMENT_NEVER,
        )
        val cfg = MonitorConfig(
            monitoringEnabled = true,
            segmentMinutes = SEGMENT_NEVER,
            recordingRootPath = recRoot.absolutePath,
            filterDuplicateDanmaku = true,
        )
        assertTrue(RecordingController.handoffHeadlessMonitorIfEligible(listOf(streamer), cfg))
        val remoteCfg = checkNotNull(DaemonRuntime.getMonitorConfig(conn))
        assertEquals(0, remoteCfg.getInt("segmentMinutes")) // SEGMENT_NEVER -> 0
        assertEquals("***", remoteCfg.getJSONObject("cookies").getString("bilibili"))
        assertFalse(remoteCfg.toString().contains("handoff_secret"))

        // 模拟重开桌面端：先 restoreFromDaemonOnStartup() 恢复会话 + disarm 清 Cookie
        val restore = RecordingController.restoreFromDaemonOnStartup()
        assertFalse(restore.queryFailed)
        assertEquals(1, restore.restoredCount)
        assertTrue(restore.disarmedMonitor)
        assertTrue(RecordingController.isRecording("bilibili:888"))
        assertTrue(RecordingController.activeSessionPaths().any { File(it).canonicalPath == sessionDir.canonicalPath })

        val afterDisarmCfg = checkNotNull(DaemonRuntime.getMonitorConfig(conn))
        assertFalse(afterDisarmCfg.getBoolean("monitoringEnabled"))
        assertFalse(afterDisarmCfg.getJSONObject("cookies").has("bilibili"))

        // 停录并核验 session.json 契约与综合 danmaku.ass
        assertTrue(DaemonRuntime.stopSession(conn, "it-session-888"))
        val waitDeadline = System.currentTimeMillis() + 6_000L
        while (System.currentTimeMillis() < waitDeadline && DaemonRuntime.querySessions(conn)?.isNotEmpty() == true) {
            Thread.sleep(100L)
        }
        val metaJson = JSONObject(File(sessionDir, SessionMetaStore.FILE_NAME).readText(Charsets.UTF_8))
        val segs = metaJson.getJSONArray("segments")
        assertTrue(segs.length() >= 1)
        assertTrue(segs.getJSONObject(0).has("name"))
        assertFalse(segs.getJSONObject(0).has("file"))
        assertTrue(metaJson.getLong("videoDurationMillis") > 0L)

        val ass = File(sessionDir, "danmaku.ass").readText(Charsets.UTF_8)
        assertTrue("ASS should fold duplicates", ass.contains("太稳了 (x2)"))
        assertTrue("ASS should contain SC", ass.contains("挂机测试SC"))
        assertTrue("ASS should contain gift banner", ass.contains("飞船"))

        // 再验证 0 会话场景：区分 Attached(emptyList) vs QueryFailed
        val emptyProbe = DaemonRuntime.probeExistingDaemon()
        assertTrue(emptyProbe is DaemonProbeResult.Attached && emptyProbe.sessions.isEmpty())

        // 验证关闭 discovery 后自动回退（hasAvailableRuntime = false）
        DaemonRuntime.disableDiscoveryForTest = true
        assertFalse(DaemonRuntime.hasAvailableRuntime())
    }

    @Test
    fun probeReportsQueryFailedWhenHealthPortUnreachableWithLivePid() {
        val myPid = ProcessHandle.current().pid()
        val deadPort = 1 // 极小保留端口几乎不可能提供 /health
        stateFile.writeText(
            JSONObject()
                .put("host", "127.0.0.1")
                .put("port", deadPort)
                .put("pid", myPid)
                .put("token", "0123456789abcdef0123456789abcdef")
                .put("startedAtMillis", System.currentTimeMillis())
                .put("protocolVersion", 1)
                .toString(),
        )
        val probe = DaemonRuntime.probeExistingDaemon()
        assertTrue("Expected QueryFailed when PID is alive but /health fails, got $probe", probe is DaemonProbeResult.QueryFailed)
    }
}
