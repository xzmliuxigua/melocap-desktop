package com.liverec.desktop.ui

import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import com.liverec.desktop.data.LiveTriggerMode
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RoomStatus
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecorderStats
import com.liverec.desktop.recorder.RecordingSession
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.recorder.SessionSummary
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.libraryStringsFor
import com.liverec.desktop.ui.i18n.monitorStringsFor
import com.liverec.desktop.ui.screens.LibraryWorkbench
import com.liverec.desktop.ui.screens.MediaScreenCache
import com.liverec.desktop.ui.screens.MonitorRoomAction
import com.liverec.desktop.ui.screens.MonitorRoomDetail
import com.liverec.desktop.ui.screens.MonitorRowModel
import com.liverec.desktop.ui.screens.MonitorUiStatus
import com.liverec.desktop.ui.screens.MonitorWorkbench
import com.liverec.desktop.ui.screens.SessionDetailSheet
import com.liverec.desktop.ui.screens.monitorActions
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.swing.SwingUtilities

class ManualSplitAndLibraryStatusUiTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun SemanticsNode.allText(): String =
        config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text }

    private fun SemanticsNode.hasTextSegment(segment: String): Boolean =
        config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == segment }

    private fun SemanticsNode.subtree(): List<SemanticsNode> =
        listOf(this) + children.flatMap { it.subtree() }

    @Test
    fun `monitor workbench and room detail expose split action, invoke callback, and lock button while pending`() {
        val now = 1_795_510_000_000L
        val streamer = Streamer(
            id = "s_rec",
            platform = PlatformId.BILIBILI,
            roomInput = "23197314",
            roomId = "23197314",
            displayName = "FeiTianJu",
            enabled = true,
            liveMode = LiveTriggerMode.FULL_RECORD,
        )
        val status = RoomStatus(
            streamerId = streamer.id,
            phase = MonitorPhase.RECORDING,
            lastCheckAtMillis = now,
        )
        val idleSplitSession = RecordingSession(
            key = streamer.sessionKey,
            platform = PlatformId.BILIBILI,
            roomInput = "23197314",
            roomId = "23197314",
            streamerId = streamer.id,
            displayName = streamer.displayName,
            phase = Phase.RECORDING,
            startedAtMillis = now - 60_000L,
            stats = RecorderStats(running = true, outputDurationMillis = 60_000L, bytesTotal = 12_000_000L, kbps = 4_200),
            splitPending = false,
        )
        val rowModel = MonitorRowModel(streamer, status, MonitorUiStatus.Recording, true, streamer.displayName)
        assertTrue(
            "录制中右键菜单应包含 SplitSegment",
            MonitorRoomAction.SplitSegment in monitorActions(rowModel),
        )

        val splitCalls = mutableListOf<String>()
        var scene: TypographyScene? = null
        try {
            SwingUtilities.invokeAndWait {
                scene = TypographyScene(IntSize(1080, 680), 1f) {
                    LiveRecDesktopTheme(isDark = true, language = AppLanguage.ZH_CN) {
                        Surface(color = AppleColors.WindowBackground) {
                            MonitorWorkbench(
                                streamers = listOf(streamer),
                                statuses = mapOf(streamer.id to status),
                                activeSessions = listOf(idleSplitSession),
                                directory = emptyMap(),
                                config = MonitorConfig(),
                                isMonitoring = true,
                                allowRecordingPulse = false,
                                onAdd = {},
                                onBatchCheck = {},
                                onManualRecord = {},
                                onSniffer = {},
                                onToggleScheduling = {},
                                onRoomAction = { _, _ -> },
                                onOpenSettings = {},
                                onSplitSegment = { splitCalls += it.recordingId },
                            )
                        }
                    }
                }
                repeat(3) { scene!!.render() }
                val splitBtn = scene!!.semanticsNodes().single {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "monitor-split:${streamer.id}"
                }
                assertFalse(
                    "常态切段按钮必须可点击",
                    splitBtn.config.getOrNull(SemanticsProperties.Disabled) != null,
                )
                splitBtn.config[SemanticsActions.OnClick].action?.invoke()
            }
            assertEquals(listOf(idleSplitSession.recordingId), splitCalls)
        } finally {
            SwingUtilities.invokeAndWait { scene?.close() }
        }

        // pending 态：卡片按钮禁用且检视栏显示“等待关键帧切段…”
        val pendingSession = idleSplitSession.copy(splitPending = true)
        val ms = monitorStringsFor(AppLanguage.ZH_CN)
        var detailScene: TypographyScene? = null
        try {
            SwingUtilities.invokeAndWait {
                detailScene = TypographyScene(IntSize(420, 720), 1f) {
                    LiveRecDesktopTheme(isDark = false, language = AppLanguage.ZH_CN) {
                        Surface(color = AppleColors.WindowBackground) {
                            MonitorRoomDetail(
                                row = rowModel,
                                directory = emptyMap(),
                                session = pendingSession,
                                onAction = {},
                                onClose = null,
                                onSplitSegment = { splitCalls += it.recordingId },
                            )
                        }
                    }
                }
                repeat(3) { detailScene!!.render() }
                val detailSplit = detailScene!!.semanticsNodes().single {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "monitor-detail-split:${streamer.id}"
                }
                assertTrue(
                    "等待关键帧切段期间检视栏按钮必须禁用防重",
                    detailSplit.config.getOrNull(SemanticsProperties.Disabled) != null,
                )
                assertTrue(
                    "等待关键帧期间检视栏按钮应显示等待文案",
                    detailSplit.subtree().any { it.allText().contains(ms.splitSegmentPendingLabel) },
                )
            }
        } finally {
            SwingUtilities.invokeAndWait { detailScene?.close() }
        }
    }

    @Test
    fun `library distinguishes active recording session from historical incomplete session of the same streamer`() {
        val prevRoot = RecordingStorage.root()
        val fakeRoot = temp.newFolder("lib_recording_vs_incomplete")
        val now = 1_795_510_000_000L
        val activeDir = File(fakeRoot, "bilibili_23197314/20261215_200000").apply { mkdirs() }
        val brokenDir = File(fakeRoot, "bilibili_23197314/20261214_200000").apply { mkdirs() }

        // 两个场次目录下都有已封口 .flv 和未封口 .part，所以 summary.incomplete 均为 true
        File(activeDir, "seg_000.flv").writeBytes(ByteArray(2048))
        File(activeDir, "seg_001.flv.part").writeBytes(ByteArray(1024))
        File(brokenDir, "seg_000.flv").writeBytes(ByteArray(2048))
        File(brokenDir, "seg_001.flv.part").writeBytes(ByteArray(1024))

        SessionMetaStore.write(
            activeDir,
            SessionMeta(PlatformId.BILIBILI, "23197314", now - 600_000L, roomTitle = "LiveActiveSession", displayName = "FeiTianJu", videoDurationMillis = 600_000L),
        )
        SessionMetaStore.write(
            brokenDir,
            SessionMeta(PlatformId.BILIBILI, "23197314", now - 86_400_000L, roomTitle = "OldBrokenSession", displayName = "FeiTianJu", videoDurationMillis = 600_000L),
        )

        val ls = libraryStringsFor(AppLanguage.ZH_CN)
        MediaScreenCache.librarySessionsByRoot.clear()
        RecordingStorage.setRootDirectory(fakeRoot)
        try {
            var scene: TypographyScene? = null
            try {
                SwingUtilities.invokeAndWait {
                    scene = TypographyScene(IntSize(1080, 720), 1f) {
                        LiveRecDesktopTheme(isDark = true, language = AppLanguage.ZH_CN) {
                            Surface(color = AppleColors.WindowBackground) {
                                LibraryWorkbench(
                                    config = MonitorConfig(),
                                    activeSessionKeys = setOf("bilibili:23197314"),
                                    activeRecordingPaths = setOf(activeDir.absolutePath),
                                    allowMotion = false,
                                    resolveRoomAvatars = false,
                                )
                            }
                        }
                    }
                }
                var loaded = false
                val deadline = System.nanoTime() + 6_000_000_000L
                do {
                    SwingUtilities.invokeAndWait {
                        scene!!.render()
                        loaded = scene!!.semanticsNodes().any {
                            it.config.getOrNull(SemanticsProperties.TestTag) == "library-room-card:bilibili:23197314"
                        }
                    }
                    if (loaded) break
                    Thread.sleep(20)
                } while (System.nanoTime() < deadline)
                assertTrue("主播房间卡片必须加载", loaded)

                SwingUtilities.invokeAndWait {
                    val roomCard = scene!!.semanticsNodes().single {
                        it.config.getOrNull(SemanticsProperties.TestTag) == "library-room-card:bilibili:23197314"
                    }
                    roomCard.subtree().firstNotNullOf { it.config.getOrNull(SemanticsActions.OnClick) }.action?.invoke()
                    repeat(5) { scene!!.render() }

                    val nodes = scene!!.semanticsNodes()
                    val activeCard = nodes.first { it.hasTextSegment("LiveActiveSession") }
                    val brokenCard = nodes.first { it.hasTextSegment("OldBrokenSession") }
                    assertTrue("正在录制的场次卡片应显示「正在录制」徽章", activeCard.hasTextSegment(ls.badgeRecordingNow))
                    assertFalse("正在录制的场次卡片不得误标「⚠ 有问题」", activeCard.hasTextSegment(ls.badgeIncomplete))
                    assertTrue("同主播历史异常场次必须保留「⚠ 有问题」徽章", brokenCard.hasTextSegment(ls.badgeIncomplete))
                    assertFalse("历史异常场次不得显示「正在录制」徽章", brokenCard.hasTextSegment(ls.badgeRecordingNow))
                }
            } finally {
                SwingUtilities.invokeAndWait { scene?.close() }
            }

            // 详情浮层校验：isRecording=true 隐藏残留告警并展示正在录制胶囊；isRecording=false 保留残留告警
            val activeSummary = SessionSummary(
                dir = activeDir,
                platformKey = "bilibili",
                roomId = "23197314",
                startedAtMillis = now - 600_000L,
                lastModifiedMillis = now,
                segmentCount = 1,
                totalBytes = 2048L,
                occupiedBytes = 3072L,
                incomplete = true,
            )
            var detailLive: TypographyScene? = null
            var detailBroken: TypographyScene? = null
            try {
                SwingUtilities.invokeAndWait {
                    detailLive = TypographyScene(IntSize(960, 760), 1f) {
                        LiveRecDesktopTheme(isDark = true, language = AppLanguage.ZH_CN) {
                            SessionDetailSheet(
                                summary = activeSummary,
                                directory = emptyMap(),
                                isRecording = true,
                                allowMotion = false,
                                onDismiss = {},
                                onPlay = {},
                                onOpenFolder = {},
                                onInspectDanmaku = {},
                                onOpenClipDialog = {},
                                onRemuxMp4 = {},
                                onRemuxMkv = {},
                                onBurnDanmaku = {},
                                onOpenProperties = {},
                                onOpenExternal = {},
                                onDelete = {},
                            )
                        }
                    }
                    repeat(3) { detailLive!!.render() }
                    val liveTexts = detailLive!!.semanticsNodes().map { it.allText() }
                    assertTrue("录制中详情页应展示正在录制胶囊", liveTexts.any { it.contains(ls.pillRecordingNowFull) })
                    assertFalse("录制中详情页不得误报残留分段告警", liveTexts.any { it.contains(ls.pillIncompleteFull) })
                    val liveNodes = detailLive!!.semanticsNodes()
                    val remuxMp4Btn = liveNodes.first { it.hasTextSegment(ls.actionRemuxMp4) }
                    val remuxMkvBtn = liveNodes.first { it.hasTextSegment(ls.actionRemuxMkv) }
                    val burnBtn = liveNodes.first { it.hasTextSegment(ls.actionBurnDanmaku) }
                    val clipBtn = liveNodes.first { it.hasTextSegment(ls.actionHighlightClip) }
                    assertTrue("录制中详情页「转为 MP4」应禁用防误导", remuxMp4Btn.config.getOrNull(SemanticsProperties.Disabled) != null)
                    assertTrue("录制中详情页「封装 MKV」应禁用防误导", remuxMkvBtn.config.getOrNull(SemanticsProperties.Disabled) != null)
                    assertTrue("录制中详情页「弹幕压制」应禁用防误导", burnBtn.config.getOrNull(SemanticsProperties.Disabled) != null)
                    assertFalse("录制中详情页「精彩切片」应保持可用", clipBtn.config.getOrNull(SemanticsProperties.Disabled) != null)

                    detailBroken = TypographyScene(IntSize(960, 760), 1f) {
                        LiveRecDesktopTheme(isDark = true, language = AppLanguage.ZH_CN) {
                            SessionDetailSheet(
                                summary = activeSummary.copy(dir = brokenDir),
                                directory = emptyMap(),
                                isRecording = false,
                                allowMotion = false,
                                onDismiss = {},
                                onPlay = {},
                                onOpenFolder = {},
                                onInspectDanmaku = {},
                                onOpenClipDialog = {},
                                onRemuxMp4 = {},
                                onRemuxMkv = {},
                                onBurnDanmaku = {},
                                onOpenProperties = {},
                                onOpenExternal = {},
                                onDelete = {},
                            )
                        }
                    }
                    repeat(3) { detailBroken!!.render() }
                    val brokenTexts = detailBroken!!.semanticsNodes().map { it.allText() }
                    assertTrue("历史异常场次详情页必须保留残留分段告警", brokenTexts.any { it.contains(ls.pillIncompleteFull) })
                    assertFalse("历史异常场次详情页不得显示正在录制胶囊", brokenTexts.any { it.contains(ls.pillRecordingNowFull) })
                }
            } finally {
                SwingUtilities.invokeAndWait {
                    detailLive?.close()
                    detailBroken?.close()
                }
            }
        } finally {
            MediaScreenCache.librarySessionsByRoot.clear()
            RecordingStorage.setRootDirectory(prevRoot)
        }
    }
}
