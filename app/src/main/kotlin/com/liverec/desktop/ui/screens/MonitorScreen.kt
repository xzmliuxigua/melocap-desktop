package com.liverec.desktop.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.automirrored.outlined.ViewSidebar
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.RadioButtonChecked
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.core.HotkeyStatus
import com.liverec.desktop.data.*
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.monitor.RoomStatus
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.webUrlOf
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.recorder.RecordingSession
import com.liverec.desktop.recorder.RoomOverrides
import com.liverec.desktop.replay.ReplayController
import com.liverec.desktop.replay.ReplayPhase
import com.liverec.desktop.replay.ReplaySession
import com.liverec.desktop.replay.selectHotkeyTarget
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.NavItem
import com.liverec.desktop.ui.components.*
import com.liverec.desktop.ui.onNavRequested
import com.liverec.desktop.ui.onOpenLibraryRoomRequested
import com.liverec.desktop.ui.player.PlaybackRequest
import com.liverec.desktop.ui.roomLabelsOf
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.PlatformBrand
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import com.sun.jna.Function
import com.sun.jna.NativeLibrary
import com.sun.jna.Platform
import com.sun.jna.ptr.IntByReference
import kotlinx.coroutines.launch
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import kotlinx.coroutines.flow.StateFlow

internal enum class MonitorRoomAction(val label: String) {
    Open("在浏览器中打开直播间"), Copy("复制直播间链接"), Check("立即检测开播"),
    Start("立即录制"), Stop("停止录制"), Mark("打点记标签"), Pause("设为「仅检测提醒（不自动录）」"),
    Resume("设为「开播自动录制」"), Edit("编辑主播配置"), Remove("删除此主播"),
    SaveReplay("保存即时回放"), ForwardCaptureReplay("前瞻抓拍（续录）"), StartReplay("开启即时回放"), StopReplay("停止回放缓冲"),
    ToggleReplayPin("设为/取消热键目标"), SetModeReplay("设为「开播即时回放」"),
    OpenSavedReplay("打开最近保存的回放"), OpenLibrary("前往录播媒体库"),
}

@Composable
fun MonitorScreen(
    onRequestPlay: ((PlaybackRequest) -> Unit)? = null,
    hotkeyStatusFlow: StateFlow<HotkeyStatus>? = null,
) {
    val streamers by MonitorHost.streamers.collectAsState()
    val isMonitoring by MonitorHost.running.collectAsState()
    val statuses by MonitorHost.statuses.collectAsState()
    val sessions by RecordingController.sessions.collectAsState()
    val replaySessions by ReplayController.sessions.collectAsState()
    val pinnedReplayKey by ReplayController.pinnedTargetKey.collectAsState()
    val directory by RoomDirectory.entries.collectAsState()
    val config by MonitorHost.config.collectAsState()
    val hotkeyStatus = hotkeyStatusFlow?.collectAsState()?.value
    val coroutineScope = rememberCoroutineScope()

    var showAddDialog by remember { mutableStateOf(false) }
    var showManualRecordDialog by remember { mutableStateOf(false) }
    var showSnifferDialog by remember { mutableStateOf(false) }
    var snifferInitialTab by remember { mutableStateOf(SnifferDialogTab.WEB_PAGE) }
    var editingStreamer by remember { mutableStateOf<Streamer?>(null) }
    var streamerToDelete by remember { mutableStateOf<Streamer?>(null) }
    var feedback by remember { mutableStateOf<FeedbackMessage?>(null) }

    fun <T : Any> showMarkerResult(
        request: kotlinx.coroutines.Deferred<T?>?,
        action: String,
        success: (T) -> FeedbackMessage,
    ) {
        if (request == null) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, "录制已停止接收标签，未能${action}标签")
            return
        }
        coroutineScope.launch {
            try {
                val result = request.await()
                feedback = result?.let(success) ?: FeedbackMessage(DesktopFeedbackTone.Warning, "标签已不存在，未能${action}")
            } catch (_: java.io.IOException) {
                feedback = FeedbackMessage(DesktopFeedbackTone.Warning, "标签${action}失败，请检查录制目录和标签文件")
            }
        }
    }

    fun handleAddMarker(session: RecordingSession) {
        if (session.sessionDir == null) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Info, "录制正在初始化，请稍候打点")
            return
        }
        showMarkerResult(RecordingController.submitAddLiveMarker(session), "添加") { result ->
            FeedbackMessage(
                DesktopFeedbackTone.Success,
                "已标记 ${Format.formatClock(result.marker.positionMillis)}（共 ${result.totalCount} 个标签）",
            )
        }
    }

    fun handleRenameMarker(session: RecordingSession, markerId: String, newLabel: String) {
        showMarkerResult(RecordingController.submitRenameLiveMarker(session, markerId, newLabel), "更新") { updated ->
            FeedbackMessage(DesktopFeedbackTone.Success, "已更新标签「${updated.label}」")
        }
    }

    fun handleRemoveMarker(session: RecordingSession, markerId: String) {
        showMarkerResult(RecordingController.submitRemoveLiveMarker(session, markerId), "删除") { removed ->
            FeedbackMessage(DesktopFeedbackTone.Info, "已删除 ${Format.formatClock(removed.positionMillis)} 的标签")
        }
    }

    Box(Modifier.fillMaxSize()) {
        MonitorWorkbench(
            streamers = streamers,
            statuses = statuses,
            activeSessions = sessions,
            replaySessions = replaySessions,
            pinnedReplayKey = pinnedReplayKey,
            hotkeyStatus = hotkeyStatus,
            directory = directory,
            config = config,
            isMonitoring = isMonitoring,
            allowRecordingPulse = rememberRecordingPulseAllowed(),
            onAdd = { showAddDialog = true },
            onBatchCheck = {
                if (streamers.isEmpty()) {
                    feedback = FeedbackMessage(DesktopFeedbackTone.Info, "当前尚未添加任何主播")
                } else {
                    streamers.forEach { MonitorHost.checkNow(it.id) }
                    feedback = FeedbackMessage(DesktopFeedbackTone.Info, "已触发全部 ${streamers.size} 位主播即时开播检测")
                }
            },
            onManualRecord = { showManualRecordDialog = true },
            onSniffer = {
                snifferInitialTab = SnifferDialogTab.WEB_PAGE
                showSnifferDialog = true
            },
            onToggleScheduling = { if (isMonitoring) MonitorHost.stop() else MonitorHost.start() },
            onRoomAction = { streamer, action ->
                when (action) {
                    MonitorRoomAction.Open -> DesktopUtils.openUrl(webUrlOf(streamer.platform, streamer.roomId))
                    MonitorRoomAction.Copy -> {
                        try {
                            val url = webUrlOf(streamer.platform, streamer.roomId)
                            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(url), null)
                            feedback = FeedbackMessage(DesktopFeedbackTone.Success, "已复制 ${streamer.label} 的直播间网址")
                        } catch (_: Exception) {
                            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, "未能复制直播间链接，请重试")
                        }
                    }
                    MonitorRoomAction.Check -> MonitorHost.checkNow(streamer.id)
                    MonitorRoomAction.Start -> {
                        val replay = ReplayController.session(streamer.sessionKey)
                        if (replay != null || MonitorHost.statuses.value[streamer.id]?.phase == MonitorPhase.REPLAY_BUFFERING) {
                            val text = if (replay?.phase == ReplayPhase.STOPPING) "回放缓冲正在收尾，请稍后再开始录制"
                            else "请先停止该主播的回放缓冲，再开始完整录制"
                            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, text)
                        } else {
                            RecordingController.start(
                                platform = streamer.platform,
                                roomInput = streamer.roomId,
                                key = streamer.sessionKey,
                                streamerId = streamer.id,
                                displayName = streamer.label,
                                quality = streamer.quality,
                                perRoomSegmentMinutes = streamer.segmentMinutes,
                                perRoomRecordDanmaku = streamer.recordDanmaku,
                                overrides = RoomOverrides.of(streamer),
                            )
                        }
                    }
                    MonitorRoomAction.Stop -> {
                        if (streamer.liveMode == LiveTriggerMode.FULL_RECORD) {
                            MonitorHost.pauseAutoRecord(streamer.id)
                        } else {
                            RecordingController.stop(streamer.sessionKey)
                        }
                        if (streamer.legacyMonitorSessionKey != streamer.sessionKey) {
                            RecordingController.stop(streamer.legacyMonitorSessionKey)
                        }
                    }
                    // 打点由卡片或检视器绑定当前 RecordingSession 提交，不按房间回查另一场录制。
                    MonitorRoomAction.Mark -> Unit
                    MonitorRoomAction.Pause -> MonitorHost.setLiveMode(streamer.id, LiveTriggerMode.WATCH_ONLY)
                    MonitorRoomAction.Resume -> MonitorHost.setLiveMode(streamer.id, LiveTriggerMode.FULL_RECORD)
                    MonitorRoomAction.SaveReplay -> ReplayController.saveReplay(streamer.sessionKey, viaHotkey = false)
                    MonitorRoomAction.ForwardCaptureReplay -> ReplayController.startManualForwardCapture(
                        streamer.sessionKey,
                        viaHotkey = false,
                    )
                    MonitorRoomAction.StartReplay -> {
                        val recording = RecordingController.session(streamer.sessionKey)
                            ?: RecordingController.session(streamer.legacyMonitorSessionKey)
                        val phase = MonitorHost.statuses.value[streamer.id]?.phase
                        val replay = ReplayController.session(streamer.sessionKey)
                        feedback = when {
                            recording != null || phase == MonitorPhase.RECORDING -> FeedbackMessage(
                                DesktopFeedbackTone.Warning,
                                "该主播正在完整录制中，请先停止录制后再开启即时回放",
                            )
                            replay != null || phase == MonitorPhase.REPLAY_BUFFERING -> FeedbackMessage(
                                DesktopFeedbackTone.Info,
                                if (replay?.phase == ReplayPhase.STOPPING) "回放缓冲正在收尾，请稍后再试" else "该主播已在准备或进行回放缓冲",
                            )
                            ReplayController.start(
                                platform = streamer.platform,
                                roomInput = streamer.roomId,
                                key = streamer.sessionKey,
                                streamerId = streamer.id,
                                displayName = streamer.recordName,
                                automatic = false,
                                quality = streamer.quality,
                                perRoomReplayDurationSeconds = streamer.replayDurationSeconds,
                                perRoomRecordDanmaku = streamer.recordDanmaku,
                                overrides = RoomOverrides.of(streamer),
                            ) -> FeedbackMessage(DesktopFeedbackTone.Info, "正在为「${streamer.label}」开启即时回放")
                            else -> FeedbackMessage(DesktopFeedbackTone.Warning, "暂时无法开启即时回放，请稍后再试")
                        }
                    }
                    MonitorRoomAction.StopReplay -> {
                        val replay = ReplayController.session(streamer.sessionKey)
                        val scheduled = MonitorHost.statuses.value[streamer.id]?.phase == MonitorPhase.REPLAY_BUFFERING
                        val liveMode = MonitorHost.streamers.value.firstOrNull { it.id == streamer.id }?.liveMode
                        when {
                            replay?.phase == ReplayPhase.STOPPING -> Unit
                            liveMode == LiveTriggerMode.INSTANT_REPLAY && (replay?.automatic ?: scheduled) -> {
                                MonitorHost.setLiveMode(streamer.id, LiveTriggerMode.WATCH_ONLY)
                                feedback = FeedbackMessage(DesktopFeedbackTone.Info, "已切换为仅检测提醒，不再自动开启回放缓冲")
                            }
                            replay != null -> {
                                ReplayController.stop(streamer.sessionKey)
                                feedback = FeedbackMessage(DesktopFeedbackTone.Info, "正在停止「${streamer.label}」的回放缓冲")
                            }
                            else -> Unit
                        }
                    }
                    MonitorRoomAction.ToggleReplayPin -> ReplayController.togglePinnedTarget(streamer.sessionKey)
                    MonitorRoomAction.SetModeReplay -> MonitorHost.setLiveMode(streamer.id, LiveTriggerMode.INSTANT_REPLAY)
                    MonitorRoomAction.OpenSavedReplay -> {
                        val replay = ReplayController.session(streamer.sessionKey)
                        val file = replay?.lastSavedFile
                        if (file?.isFile == true) {
                            val play = onRequestPlay
                            if (play != null) {
                                play(
                                    PlaybackRequest(
                                        files = listOf(file),
                                        sessionDir = replay?.lastSavedSessionDir?.takeIf { it.isDirectory },
                                        title = streamer.label,
                                        subtitle = streamer.platform.key,
                                    ),
                                )
                            } else {
                                DesktopUtils.openFile(file)
                            }
                        } else {
                            feedback = FeedbackMessage(
                                DesktopFeedbackTone.Warning,
                                "找不到最近保存的回放文件，请到「录播媒体库」查看",
                            )
                        }
                    }
                    MonitorRoomAction.OpenLibrary -> {
                        val targetKey = ReplayController.session(streamer.sessionKey)?.roomId
                            ?.takeIf { it.isNotBlank() }
                            ?.let { "${streamer.platform.key}:$it" }
                            ?: "${streamer.platform.key}:${streamer.roomId}"
                        onOpenLibraryRoomRequested?.invoke(targetKey) ?: onNavRequested?.invoke(NavItem.LIBRARY)
                    }
                    MonitorRoomAction.Edit -> editingStreamer = streamer
                    MonitorRoomAction.Remove -> streamerToDelete = streamer
                }
            },
            onOpenSettings = { onNavRequested?.invoke(NavItem.SETTINGS) },
            wideThreshold = 820.dp,
            onAddMarker = ::handleAddMarker,
            onRenameMarker = ::handleRenameMarker,
            onRemoveMarker = ::handleRemoveMarker,
            onReplayTargetSelected = ReplayController::setSelectedTarget,
            onReorderStreamers = MonitorHost::reorderStreamers,
        )

        if (showAddDialog) AddStreamerDialog(onDismissRequest = { showAddDialog = false })
        if (showManualRecordDialog) {
            ManualRecordDialog(
                onDismissRequest = { showManualRecordDialog = false },
                onStarted = { feedback = FeedbackMessage(DesktopFeedbackTone.Info, it) },
                onOpenChannelsSniffer = {
                    showManualRecordDialog = false
                    snifferInitialTab = SnifferDialogTab.LIVE_SNIFFER
                    showSnifferDialog = true
                },
            )
        }
        if (showSnifferDialog) {
            ResourceSnifferDialog(
                initialTab = snifferInitialTab,
                onDismissRequest = { showSnifferDialog = false },
                onPlayDownloaded = { file ->
                    val play = onRequestPlay
                    if (play != null) {
                        play(
                            PlaybackRequest(
                                files = listOf(file),
                                sessionDir = null,
                                title = file.nameWithoutExtension.ifBlank { file.name },
                                subtitle = "嗅探下载文件",
                            ),
                        )
                    } else {
                        DesktopUtils.openFile(file)
                    }
                },
                onStartChannelsRecord = { streamUrl, customName ->
                    val roomId = com.liverec.desktop.platform.channels.ChannelsPlatform.urlToRoomId(streamUrl)
                    val label = customName?.takeIf { it.isNotBlank() } ?: "视频号直播"
                    val started = RecordingController.start(
                        platform = PlatformId.CHANNELS,
                        roomInput = roomId,
                        key = "${PlatformId.CHANNELS.key}:$roomId",
                        streamerId = null,
                        displayName = label,
                        automatic = false,
                        quality = com.liverec.desktop.platform.QUALITY_AUTO,
                    )
                    feedback = if (started) {
                        FeedbackMessage(DesktopFeedbackTone.Success, "已开始录制「$label」（已自动恢复系统代理）")
                    } else {
                        FeedbackMessage(DesktopFeedbackTone.Warning, "该视频号直播流已在录制中")
                    }
                },
            )
        }

        editingStreamer?.let { streamer ->
            EditStreamerDialog(streamer = streamer, onDismissRequest = { editingStreamer = null })
        }
        streamerToDelete?.let { streamer ->
            DesktopConfirmDialog(
                onDismissRequest = { streamerToDelete = null },
                title = "确认移除主播",
                message = "确定要从监控列表中移除「${streamer.label}」吗？",
                confirmText = "删除",
                danger = true,
                onConfirm = {
                    MonitorHost.removeStreamer(streamer.id)
                    streamerToDelete = null
                },
            )
        }
        AppFeedbackToastHost(
            feedback = feedback,
            onDismiss = { feedback = null },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
private fun rememberRecordingPulseAllowed(): Boolean {
    val appScale = rememberCoroutineScope().coroutineContext[MotionDurationScale]
    // Refresh the read-only Windows preference when the user returns from system settings.
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val systemAllowsAnimation = remember(windowFocused) {
        if (!Platform.isWindows()) true else runCatching {
            val enabled = IntByReference()
            val getParameters = NativeLibrary.getInstance("user32").getFunction("SystemParametersInfoW", Function.ALT_CONVENTION)
            val success = getParameters.invokeInt(arrayOf(0x1042 /* SPI_GETCLIENTAREAANIMATION */, 0, enabled, 0))
            success == 0 || enabled.value != 0
        }.getOrDefault(true)
    }
    return systemAllowsAnimation && (appScale?.scaleFactor ?: 1f) > 0f
}

private sealed interface MonitorOverlay {
    data object Attention : MonitorOverlay
    data class Room(val streamerId: String) : MonitorOverlay
}

private data class MonitorStatusFilter(val label: String, val status: MonitorUiStatus? = null, val liveOnly: Boolean = false)
private val monitorStatusFilters = listOf(MonitorStatusFilter("全部"), MonitorStatusFilter("直播中（全部）", liveOnly = true)) +
    MonitorUiStatus.entries.map { MonitorStatusFilter(if (it == MonitorUiStatus.Recording) "录制（含准备）" else it.label, it) }

private val MonitorPhase.isLive: Boolean
    get() = this == MonitorPhase.RECORDING || this == MonitorPhase.REPLAY_BUFFERING ||
        this == MonitorPhase.WATCH_ONLY || this == MonitorPhase.QUEUED

private val MonitorRowModel.isLive: Boolean
    get() = activeRecording || activeReplay || roomStatus.phase.isLive

internal val MonitorRowModel.isLiveRoom: Boolean
    get() = isLive

/** Operational view. The shell above owns all controller calls and dialog side effects. */
@Composable
internal fun MonitorWorkbench(
    streamers: List<Streamer>,
    statuses: Map<String, RoomStatus>,
    activeSessions: List<RecordingSession>,
    directory: Map<String, RoomDirectory.Entry>,
    config: MonitorConfig,
    isMonitoring: Boolean,
    allowRecordingPulse: Boolean,
    onAdd: () -> Unit,
    onBatchCheck: () -> Unit,
    onManualRecord: () -> Unit,
    onSniffer: () -> Unit,
    onToggleScheduling: () -> Unit,
    onRoomAction: (Streamer, MonitorRoomAction) -> Unit,
    onOpenSettings: () -> Unit,
    wideThreshold: androidx.compose.ui.unit.Dp = 1000.dp,
    onAddMarker: (RecordingSession) -> Unit = {},
    onRenameMarker: (RecordingSession, String, String) -> Unit = { _, _, _ -> },
    onRemoveMarker: (RecordingSession, String) -> Unit = { _, _ -> },
    replaySessions: List<ReplaySession> = emptyList(),
    pinnedReplayKey: String? = null,
    hotkeyStatus: HotkeyStatus? = null,
    onReplayTargetSelected: (String?) -> Unit = {},
    onReorderStreamers: (List<String>) -> Unit = {},
) {
    var statusFilter by remember { mutableStateOf(monitorStatusFilters.first()) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var showInspector by remember { mutableStateOf(true) }
    var overlay by remember { mutableStateOf<MonitorOverlay?>(null) }
    var restoreFocusTo by remember { mutableStateOf<MonitorOverlay?>(null) }
    val gridState = rememberLazyGridState()
    val attentionFocus = remember { FocusRequester() }

    val sessionsByKey = remember(activeSessions) { activeSessions.associateBy { it.key } }
    val sessionKeys = sessionsByKey.keys
    val replaySessionsByKey = remember(replaySessions) { replaySessions.associateBy { it.key } }
    // 停止后可以继续保存已捕获的快照，但该会话不再计入缓冲。
    val replayByKey = remember(replaySessionsByKey) { replaySessionsByKey.filterValues { it.phase != ReplayPhase.STOPPING } }
    val bufferingReplayKeys = remember(replayByKey) { replayByKey.filterValues { it.phase == ReplayPhase.BUFFERING }.keys }
    val directoryText = remember(streamers, directory, statuses) {
        monitorDirectoryTextByStreamerId(streamers, directory, nowMillis = System.currentTimeMillis())
    }
    val rows = remember(streamers, statuses, sessionKeys, directoryText, replayByKey.keys) {
        stableMonitorRows(streamers, statuses, sessionKeys, directoryText, activeReplayKeys = replayByKey.keys)
    }
    val visibleRows = remember(rows, statusFilter, bufferingReplayKeys) {
        val scope = when {
            statusFilter.liveOnly -> rows.filter { it.isLive }
            statusFilter.status == MonitorUiStatus.ReplayBuffering -> rows.filter { it.streamer.sessionKey in bufferingReplayKeys }
            else -> rows
        }
        filterMonitorRows(scope, query = "", platform = null, status = statusFilter.status)
    }
    fun sessionFor(row: MonitorRowModel): RecordingSession? =
        sessionsByKey[row.streamer.sessionKey] ?: sessionsByKey[row.streamer.legacyMonitorSessionKey]
    fun replayFor(row: MonitorRowModel): ReplaySession? =
        replaySessionsByKey[row.streamer.sessionKey]?.takeUnless { row.activeRecording && it.phase == ReplayPhase.STOPPING }

    val attention = remember(rows) {
        rows.filter { it.uiStatus in monitorAttentionStatuses }
    }
    val overlayRoomId = (overlay as? MonitorOverlay.Room)?.streamerId
    val overlayRow = rows.firstOrNull { it.streamer.id == overlayRoomId }
    val selectedRow = rows.firstOrNull { it.streamer.id == selectedId }
    val selectedReplayKey = (overlayRow ?: selectedRow)?.streamer?.sessionKey
    LaunchedEffect(selectedReplayKey) {
        onReplayTargetSelected(selectedReplayKey)
    }
    val hotkeyTargetKey = remember(replaySessions, pinnedReplayKey, selectedReplayKey) {
        selectHotkeyTarget(replaySessions, pinnedReplayKey, selectedReplayKey)?.key
    }
    val hotkeyLabel = (hotkeyStatus as? HotkeyStatus.Registered)?.spec?.displayText
    fun openRoom(id: String, wide: Boolean) {
        selectedId = id
        if (wide) showInspector = true else overlay = MonitorOverlay.Room(id)
    }
    fun dismissOverlay() {
        restoreFocusTo = overlay
        overlay = null
    }
    LaunchedEffect(overlayRoomId, overlayRow != null) {
        if (overlayRoomId != null && overlayRow == null) dismissOverlay()
    }
    val restoreRoomId = (restoreFocusTo as? MonitorOverlay.Room)?.streamerId
    val restoreIndex = if (restoreRoomId != null) visibleRows.indexOfFirst { it.streamer.id == restoreRoomId } else -1

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= wideThreshold
        LaunchedEffect(restoreFocusTo, restoreIndex) {
            if (restoreFocusTo == null) return@LaunchedEffect
            if (restoreIndex < 0) {
                // The room could have been removed or filtered out by a phase update while the dialog was open.
                withFrameNanos { }
                attentionFocus.requestFocus()
                restoreFocusTo = null
            } else if (gridState.layoutInfo.visibleItemsInfo.none { it.key == restoreRoomId }) {
                gridState.scrollToItem(restoreIndex)
            }
        }
        Column(Modifier.fillMaxSize()) {
            DesktopTopBar(
                title = "主播监控",
                subtitle = "${streamers.size} 位主播 · ${if (isMonitoring) "自动调度中" else "调度已暂停"}",
                actions = {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(AppleColors.SurfaceElevated.copy(alpha = 0.55f))
                            .border(0.6.dp, AppleColors.HairlineBorder, RoundedCornerShape(10.dp))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        DesktopGhostButton(
                            onClick = onBatchCheck,
                            contentPadding = PaddingValues(horizontal = 7.dp, vertical = 0.dp),
                        ) {
                            Icon(Icons.Outlined.Radar, null, Modifier.size(14.dp), tint = AppleColors.LabelTertiary)
                            Spacer(Modifier.width(4.dp))
                            Text("批量检测", fontSize = 12.sp, maxLines = 1)
                        }
                        DesktopGhostButton(
                            onClick = onManualRecord,
                            contentPadding = PaddingValues(horizontal = 7.dp, vertical = 0.dp),
                        ) {
                            Icon(Icons.Outlined.RadioButtonChecked, null, Modifier.size(14.dp), tint = AppleColors.LabelTertiary)
                            Spacer(Modifier.width(4.dp))
                            Text("手动录制", fontSize = 12.sp, maxLines = 1)
                        }
                        DesktopGhostButton(
                            onClick = onSniffer,
                            contentPadding = PaddingValues(horizontal = 7.dp, vertical = 0.dp),
                        ) {
                            Icon(Icons.Outlined.Download, null, Modifier.size(14.dp), tint = AppleColors.LabelTertiary)
                            Spacer(Modifier.width(4.dp))
                            Text("嗅探下载", fontSize = 12.sp, maxLines = 1)
                        }
                    }
                    DesktopTonalButton(
                        onClick = onToggleScheduling,
                        contentPadding = PaddingValues(horizontal = 10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (isMonitoring) AppleColors.SystemGreen else AppleColors.LabelTertiary),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (isMonitoring) "暂停调度" else "启动调度",
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Medium,
                            color = AppleColors.LabelPrimary,
                            maxLines = 1,
                        )
                    }
                    if (wide) {
                        AppTooltip(if (showInspector) "收起右侧检视栏" else "展开右侧检视栏") {
                            DesktopGhostButton(onClick = { showInspector = !showInspector }) {
                                Icon(
                                    Icons.AutoMirrored.Outlined.ViewSidebar,
                                    contentDescription = "切换检视栏",
                                    tint = if (showInspector) AppleColors.Accent else AppleColors.LabelSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                    DesktopPrimaryButton(onClick = onAdd) {
                        Icon(Icons.Default.Add, null, Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("添加主播", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                },
            )

            Row(Modifier.weight(1f).fillMaxWidth()) {
                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight().padding(horizontal = 24.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (visibleRows.isEmpty()) {
                        val emptyConfig = streamers.isEmpty()
                        DesktopStatePanel(
                            state = DesktopContentState.Empty(
                                Icons.Default.LiveTv,
                                if (emptyConfig) "尚未添加任何监控主播" else "没有符合条件的主播",
                                if (emptyConfig) "添加需要检测开播或自动录制的直播间。" else "试试点击左下角状态栏切换查看全部主播。",
                            ),
                            modifier = Modifier.weight(1f).fillMaxWidth()
                                .appleCardSurface(AppDimens.RadiusCard),
                            action = if (emptyConfig) null else {
                                {
                                    MonitorButton("清除筛选", {
                                        statusFilter = monitorStatusFilters.first()
                                    }, tonal = true)
                                }
                            },
                        )
                    } else {
                        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                            val colCount = if (maxWidth >= 560.dp) 2 else 1
                            val isDark = AppleColors.isDark
                            DraggableCardGrid(
                                items = visibleRows,
                                key = { it.streamer.id },
                                columns = colCount,
                                gridState = gridState,
                                dragEnabled = visibleRows.size > 1,
                                allowMotion = allowRecordingPulse,
                                itemBorderColor = { row -> PlatformBrand.accentBarOf(row.streamer.platform, isDark) },
                                onReorderCommit = { reorderedVisibleIds ->
                                    val nextAllIds = applyVisibleSubsetOrder(
                                        allIds = streamers.map { it.id },
                                        reorderedVisibleIds = reorderedVisibleIds,
                                    )
                                    onReorderStreamers(nextAllIds)
                                },
                                modifier = Modifier.fillMaxSize(),
                            ) { row, isPlaceholder, isDragOverlay, dragActive ->
                                val streamer = row.streamer
                                val replay = replayFor(row)
                                val cardLabel = roomLabelsOf(
                                    streamer.platform.key,
                                    streamer.roomId,
                                    streamer.recordName,
                                    directory,
                                ).main
                                val activeSession = sessionFor(row)
                                Box(modifier = Modifier.fillMaxWidth()) {
                                    PlatformPassCard(
                                        row = row,
                                        label = cardLabel,
                                        entry = directory[streamer.sessionKey],
                                        session = activeSession,
                                        allowMotion = allowRecordingPulse,
                                        selected = wide && showInspector && streamer.id == selectedId,
                                        restoreFocus = restoreRoomId == streamer.id,
                                        onFocusRestored = { restoreFocusTo = null },
                                        onDetails = { openRoom(streamer.id, wide) },
                                        onAction = { action ->
                                            if (action == MonitorRoomAction.Mark) {
                                                activeSession?.let(onAddMarker)
                                            } else {
                                                onRoomAction(streamer, action)
                                            }
                                        },
                                        replaySession = replay,
                                        isHotkeyTarget = streamer.sessionKey == hotkeyTargetKey,
                                        hotkeyLabel = hotkeyLabel,
                                        isReplayPinned = streamer.sessionKey == pinnedReplayKey,
                                        isDragOverlay = isDragOverlay,
                                        suppressHover = dragActive || isPlaceholder,
                                        showDragHint = visibleRows.size > 1,
                                    )
                                    if (activeSession != null && activeSession.phase == Phase.RECORDING) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(top = 9.dp, end = 12.dp),
                                        ) {
                                            LiveCardMarkPill(
                                                markerCount = activeSession.markers.size,
                                                onClick = { onAddMarker(activeSession) },
                                                modifier = if (isDragOverlay) {
                                                    Modifier
                                                } else {
                                                    Modifier.testTag("monitor-mark:${streamer.id}")
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    MonitorBottomStatusDock(
                        totalCount = streamers.size,
                        liveCount = rows.count { it.isLive },
                        recordingCount = activeSessions.count { it.phase == Phase.RECORDING || it.phase == Phase.PREPARING },
                        replayCount = bufferingReplayKeys.size,
                        queuedCount = statuses.values.count { it.phase == MonitorPhase.QUEUED },
                        attentionCount = attention.size,
                        concurrencyLabel = if (config.maxConcurrentRecordings == 0) "不限并发" else "上限 ${config.maxConcurrentRecordings} 路",
                        statusFilter = statusFilter,
                        allowRecordingPulse = allowRecordingPulse,
                        attentionFocus = attentionFocus,
                        onSelectFilter = { statusFilter = it },
                        onAttentionClick = {
                            selectedId = null
                            if (wide) {
                                showInspector = true
                            } else {
                                overlay = MonitorOverlay.Attention
                            }
                        },
                    )
                }

                AnimatedVisibility(
                    visible = wide && showInspector,
                    enter = expandHorizontally(
                        expandFrom = Alignment.End,
                        animationSpec = tween(AppMotion.DrillEnterMs, easing = AppMotion.EaseDrawer),
                    ) + fadeIn(tween(AppMotion.TabEnterMs, easing = AppMotion.EaseOutFluid)),
                    exit = shrinkHorizontally(
                        shrinkTowards = Alignment.End,
                        animationSpec = tween(AppMotion.DrillExitMs, easing = AppMotion.EaseDrawer),
                    ) + fadeOut(tween(AppMotion.PageExitMs, easing = AppMotion.EaseOutFluid)),
                ) {
                    Row(Modifier.fillMaxHeight()) {
                        Box(Modifier.width(0.8.dp).fillMaxHeight().background(AppleColors.HairlineBorder))
                        val panelModifier = Modifier.width(264.dp).fillMaxHeight().background(AppleColors.SidebarBackground)
                        AnimatedContent(
                            targetState = selectedRow?.streamer?.id,
                            transitionSpec = {
                                (slideInHorizontally(
                                    animationSpec = tween(AppMotion.PageEnterMs, easing = AppMotion.EaseOutFluid),
                                    initialOffsetX = { (it * 0.12f).toInt().coerceAtLeast(18) },
                                ) + fadeIn(tween(AppMotion.TabEnterMs, easing = AppMotion.EaseOutFluid)) +
                                    androidx.compose.animation.scaleIn(
                                        tween(AppMotion.PageEnterMs, easing = AppMotion.EaseOutFluid),
                                        initialScale = 0.988f,
                                    )) togetherWith
                                    (slideOutHorizontally(
                                        animationSpec = tween(AppMotion.PageExitMs, easing = AppMotion.EaseOutFluid),
                                        targetOffsetX = { -(it * 0.08f).toInt().coerceAtLeast(12) },
                                    ) + fadeOut(tween(AppMotion.TabExitMs, easing = AppMotion.EaseOutFluid)))
                            },
                            label = "monitor_inspector_switch",
                        ) { targetStreamerId ->
                            val inspectorRow = targetStreamerId?.let { id -> rows.firstOrNull { it.streamer.id == id } }
                            if (inspectorRow == null) {
                                MonitorContextPanel(
                                    rows = rows,
                                    attention = attention,
                                    config = config,
                                    onRoomAction = onRoomAction,
                                    onOpenSettings = onOpenSettings,
                                    modifier = panelModifier,
                                    isMonitoring = isMonitoring,
                                    onToggleScheduling = onToggleScheduling,
                                    activeSessions = activeSessions,
                                    onAddMarker = onAddMarker,
                                    onRenameMarker = onRenameMarker,
                                    onRemoveMarker = onRemoveMarker,
                                )
                            } else {
                                val streamer = inspectorRow.streamer
                                MonitorRoomDetail(
                                    row = inspectorRow,
                                    directory = directory,
                                    session = sessionFor(inspectorRow),
                                    onAction = { onRoomAction(streamer, it) },
                                    onClose = { selectedId = null },
                                    modifier = panelModifier,
                                    onAddMarker = onAddMarker,
                                    onRenameMarker = onRenameMarker,
                                    onRemoveMarker = onRemoveMarker,
                                    config = config,
                                    replaySession = replayFor(inspectorRow),
                                    isHotkeyTarget = streamer.sessionKey == hotkeyTargetKey,
                                    hotkeyLabel = hotkeyLabel,
                                    isReplayPinned = streamer.sessionKey == pinnedReplayKey,
                                    allowReplayPulse = allowRecordingPulse,
                                )
                            }
                        }
                    }
                }
            }
        }
        when (overlay) {
            MonitorOverlay.Attention -> MonitorDetailDialog("运行概况", ::dismissOverlay) {
                MonitorContextPanel(
                    rows, attention, config, onRoomAction, onOpenSettings,
                    Modifier.fillMaxWidth().weight(1f),
                    activeSessions = activeSessions,
                    onAddMarker = onAddMarker,
                    onRenameMarker = onRenameMarker,
                    onRemoveMarker = onRemoveMarker,
                )
            }
            is MonitorOverlay.Room -> if (overlayRow != null) {
                val streamer = overlayRow.streamer
                MonitorDetailDialog("主播详情", ::dismissOverlay) {
                    MonitorRoomDetail(
                        row = overlayRow,
                        directory = directory,
                        session = sessionFor(overlayRow),
                        onAction = { onRoomAction(streamer, it) },
                        onClose = null,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        onAddMarker = onAddMarker,
                        onRenameMarker = onRenameMarker,
                        onRemoveMarker = onRemoveMarker,
                        config = config,
                        replaySession = replayFor(overlayRow),
                        isHotkeyTarget = streamer.sessionKey == hotkeyTargetKey,
                        hotkeyLabel = hotkeyLabel,
                        isReplayPinned = streamer.sessionKey == pinnedReplayKey,
                        allowReplayPulse = allowRecordingPulse,
                    )
                }
            }
            null -> Unit
        }
    }
}

@Composable
private fun MonitorBottomStatusDock(
    totalCount: Int,
    liveCount: Int,
    recordingCount: Int,
    replayCount: Int,
    queuedCount: Int,
    attentionCount: Int,
    concurrencyLabel: String,
    statusFilter: MonitorStatusFilter,
    allowRecordingPulse: Boolean,
    attentionFocus: FocusRequester,
    onSelectFilter: (MonitorStatusFilter) -> Unit,
    onAttentionClick: () -> Unit,
) {
    val allFilter = monitorStatusFilters.first()
    val liveFilter = monitorStatusFilters[1]
    val recFilter = monitorStatusFilters.first { it.status == MonitorUiStatus.Recording }
    val replayFilter = monitorStatusFilters.first { it.status == MonitorUiStatus.ReplayBuffering }
    val dockShape = RoundedCornerShape(12.dp)

    WindowDragHandleArea(modifier = Modifier.fillMaxWidth()) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Row(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .horizontalScroll(rememberScrollState())
                .let { mod ->
                    if (!AppleColors.isDark) {
                        mod.shadow(
                            elevation = 1.5.dp,
                            shape = dockShape,
                            ambientColor = Color.Black.copy(alpha = 0.05f),
                            spotColor = Color.Black.copy(alpha = 0.08f),
                        )
                    } else mod
                }
                .clip(dockShape)
                .background(AppleColors.CardBackground)
                .border(0.8.dp, AppleColors.HairlineBorder, dockShape)
                .padding(3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            MonitorDockSegment(
                selected = statusFilter == allFilter,
                selectedBg = AppleColors.SurfaceElevated,
                onClick = { onSelectFilter(allFilter) },
            ) {
                Text("监控", fontSize = 11.5.sp, color = AppleColors.LabelSecondary, maxLines = 1)
                Text(
                    "$totalCount 位",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = TabularNumberStyle,
                    color = AppleColors.LabelPrimary,
                    maxLines = 1,
                )
            }

            MonitorDockDivider()

            MonitorDockSegment(
                selected = statusFilter == recFilter,
                selectedBg = StatusColors.RecordingBg,
                onClick = { onSelectFilter(if (statusFilter == recFilter) allFilter else recFilter) },
                modifier = Modifier.testTag("monitor-kpi-recording"),
            ) {
                PulsingDot(color = StatusColors.Recording, size = 5.dp, pulsing = recordingCount > 0 && allowRecordingPulse)
                Text("录制中", fontSize = 11.5.sp, color = if (recordingCount > 0) AppleColors.DangerText else AppleColors.LabelSecondary, maxLines = 1)
                Text(
                    "$recordingCount 路",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = TabularNumberStyle,
                    color = if (recordingCount > 0) AppleColors.DangerText else AppleColors.LabelPrimary,
                    maxLines = 1,
                )
                Text("· $concurrencyLabel", fontSize = 11.sp, style = TabularNumberStyle, color = AppleColors.LabelTertiary, maxLines = 1)
            }

            MonitorDockDivider()

            AppTooltip("筛选回放缓冲中") {
                MonitorDockSegment(
                    selected = statusFilter == replayFilter,
                    selectedBg = StatusColors.InfoBg,
                    onClick = { onSelectFilter(if (statusFilter == replayFilter) allFilter else replayFilter) },
                    modifier = Modifier.testTag("monitor-kpi-replay"),
                ) {
                    PulsingDot(color = StatusColors.Info, size = 5.dp, pulsing = replayCount > 0 && allowRecordingPulse)
                    Text(
                        "回放缓冲 $replayCount 路",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        style = TabularNumberStyle,
                        color = AppleColors.LabelPrimary,
                        maxLines = 1,
                    )
                }
            }

            MonitorDockDivider()

            MonitorDockSegment(
                selected = statusFilter == liveFilter,
                selectedBg = AppleColors.AccentSoft,
                onClick = { onSelectFilter(if (statusFilter == liveFilter) allFilter else liveFilter) },
            ) {
                Box(Modifier.size(5.5.dp).clip(CircleShape).background(AppleColors.SystemGreen))
                Text(
                    "在线 $liveCount · 排队 $queuedCount",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    style = TabularNumberStyle,
                    color = if (statusFilter == liveFilter) AppleColors.Accent else AppleColors.LabelPrimary,
                    maxLines = 1,
                )
            }

            MonitorDockDivider()

            MonitorDockSegment(
                selected = false,
                selectedBg = StatusColors.QueuedBg,
                onClick = onAttentionClick,
                modifier = Modifier.focusRequester(attentionFocus).testTag("monitor-attention"),
            ) {
                if (attentionCount > 0) {
                    Box(Modifier.size(5.5.dp).clip(CircleShape).background(StatusColors.Queued))
                } else {
                    Box(Modifier.size(5.5.dp).clip(CircleShape).background(AppleColors.SystemGreen))
                }
                Text(
                    text = if (attentionCount == 0) "运行正常" else "需关注 $attentionCount",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    style = TabularNumberStyle,
                    color = if (attentionCount > 0) AppleColors.WarningText else AppleColors.LabelSecondary,
                    maxLines = 1,
                )
            }
        }
        }
    }
}

@Composable
private fun MonitorDockDivider() {
    Box(
        modifier = Modifier
            .width(0.7.dp)
            .height(14.dp)
            .background(AppleColors.HairlineBorder.copy(alpha = 0.75f)),
    )
}

@Composable
private fun MonitorDockSegment(
    selected: Boolean,
    selectedBg: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val segShape = RoundedCornerShape(9.dp)
    val hoverWash = com.liverec.desktop.ui.components.animateHoverWash(hovered = !selected && hovered)
    val bg = if (selected) selectedBg else hoverWash
    Row(
        modifier = modifier
            .height(27.dp)
            .desktopPressScale(interaction, targetScale = 0.97f)
            .clip(segShape)
            .background(bg)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        content = content,
    )
}

internal fun MonitorRowModel.canStartReplay(replaySession: ReplaySession?): Boolean =
    replaySession == null && !activeRecording && !activeReplay &&
        uiStatus != MonitorUiStatus.Recording && uiStatus != MonitorUiStatus.ReplayBuffering

internal fun monitorLiveModeActions(streamer: Streamer): List<MonitorRoomAction> = buildList {
    if (streamer.liveMode != LiveTriggerMode.FULL_RECORD) add(MonitorRoomAction.Resume)
    if (streamer.liveMode != LiveTriggerMode.INSTANT_REPLAY) add(MonitorRoomAction.SetModeReplay)
    if (streamer.liveMode != LiveTriggerMode.WATCH_ONLY) add(MonitorRoomAction.Pause)
}

internal fun monitorActions(
    row: MonitorRowModel,
    replaySession: ReplaySession? = null,
    isReplayPinned: Boolean = false,
): List<MonitorRoomAction> = buildList {
    add(MonitorRoomAction.Open)
    add(MonitorRoomAction.Copy)
    add(MonitorRoomAction.Check)
    when {
        replaySession != null -> {
            if (replaySession.canSaveFromUi) add(MonitorRoomAction.SaveReplay)
            if (canForwardCaptureReplay(replaySession)) {
                add(MonitorRoomAction.ForwardCaptureReplay)
            }
            if (replaySession.phase != ReplayPhase.STOPPING) add(MonitorRoomAction.StopReplay)
        }
        row.activeRecording -> {
            add(MonitorRoomAction.Mark)
            add(MonitorRoomAction.Stop)
        }
        row.uiStatus == MonitorUiStatus.ReplayBuffering -> add(MonitorRoomAction.StopReplay)
        else -> {
            add(MonitorRoomAction.Start)
            if (row.canStartReplay(replaySession)) add(MonitorRoomAction.StartReplay)
        }
    }
    if (replaySession?.phase == ReplayPhase.BUFFERING || isReplayPinned) add(MonitorRoomAction.ToggleReplayPin)
    addAll(monitorLiveModeActions(row.streamer))
    add(MonitorRoomAction.Edit)
    add(MonitorRoomAction.Remove)
}

internal fun canForwardCaptureReplay(replaySession: ReplaySession): Boolean =
    replaySession.phase == ReplayPhase.BUFFERING && !replaySession.manualCapturing

internal fun monitorActionLabel(action: MonitorRoomAction, replaySession: ReplaySession?, isReplayPinned: Boolean): String =
    when (action) {
        MonitorRoomAction.SaveReplay -> replaySession?.let { "保存最近 ${formatReplayDurationLabel(it.targetWindowSeconds)}回放" } ?: action.label
        MonitorRoomAction.ToggleReplayPin -> if (isReplayPinned) "取消热键目标" else "设为热键目标"
        else -> action.label
    }

@Composable
private fun LiveCardMarkPill(
    markerCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pillShape = RoundedCornerShape(8.dp)
    val bg by animateColorAsState(
        targetValue = if (hovered) AppleColors.AccentSoft else AppleColors.CardBackground.copy(alpha = 0.92f),
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "card_mark_bg",
    )
    val border by animateColorAsState(
        targetValue = if (hovered) AppleColors.Accent else AppleColors.Accent.copy(alpha = 0.48f),
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "card_mark_border",
    )
    AppTooltip("一键打点标记当前录制进度") {
        Row(
            modifier = modifier
                .height(24.dp)
                .desktopPressScale(interaction, targetScale = 0.94f)
                .clip(pillShape)
                .background(bg)
                .border(0.8.dp, border, pillShape)
                .hoverable(interaction)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = Icons.Default.BookmarkAdd,
                contentDescription = "打点",
                tint = AppleColors.Accent,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = if (markerCount > 0) "打点 · $markerCount" else "打点",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                style = TabularNumberStyle,
                color = AppleColors.Accent,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun MonitorButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
    ghost: Boolean = false,
    tonal: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    val focusColor = if (danger) AppleColors.SystemRed.copy(alpha = 0.50f) else AppleColors.Accent.copy(alpha = 0.55f)
    val buttonModifier = modifier
        .onFocusChanged { focused = it.isFocused }
        .then(if (focused) Modifier.border(1.2.dp, focusColor, AppDimens.RadiusControl) else Modifier)
    val padding = PaddingValues(horizontal = 7.dp)
    val labelText: @Composable RowScope.() -> Unit = {
        Text(label, style = TabularNumberStyle, fontSize = 12.sp, lineHeight = 18.sp, maxLines = 1)
    }
    when {
        ghost -> DesktopGhostButton(onClick = onClick, modifier = buttonModifier, danger = danger, contentPadding = padding, content = labelText)
        tonal -> DesktopTonalButton(onClick = onClick, modifier = buttonModifier, danger = danger, contentPadding = padding, content = labelText)
        else -> DesktopSecondaryButton(onClick = onClick, modifier = buttonModifier, danger = danger, contentPadding = padding, content = labelText)
    }
}

internal data class MonitorTelemetry(val duration: String?, val bitrate: String?, val size: String?, val connectionMessage: String?)

internal fun monitorTelemetry(session: RecordingSession?): MonitorTelemetry {
    val stats = session?.stats
    if (session == null || stats == null) return MonitorTelemetry(null, null, null, null)
    if (session.phase == Phase.PREPARING && stats.outputDurationMillis <= 0L) {
        return MonitorTelemetry(null, null, null, "正在连接直播流…")
    }
    return MonitorTelemetry(
        Format.formatClock(stats.outputDurationMillis),
        stats.kbps.takeIf { it > 0 }?.let { "$it kbps" },
        stats.bytesTotal.takeIf { it > 0 }?.let(Format::formatBytes),
        null,
    )
}

@Composable
internal fun MonitorMetric(value: String) {
    // 固定 16sp 行高且不折行：窄卡里的遥测行不会被撑高或折成两行
    Text(
        value,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = AppleColors.LabelPrimary,
        style = TabularNumberStyle,
        maxLines = 1,
        softWrap = false,
    )
}

data class StreamerBadge(
    val text: String,
    val active: Boolean = false,
    val isProtected: Boolean = false,
)

internal fun streamerBadgesOf(streamer: Streamer, includeLiveMode: Boolean = true): List<StreamerBadge> = buildList {
    if (streamer.keepForever) {
        add(StreamerBadge("永久保留", active = true, isProtected = true))
    }
    if (includeLiveMode) {
        val badge = when {
            streamer.isInstantReplay -> StreamerBadge(LiveTriggerMode.INSTANT_REPLAY.displayName, active = true)
            streamer.autoRecord -> StreamerBadge("自动录制", active = true)
            else -> StreamerBadge("仅检测提醒")
        }
        add(badge)
    }

    val segText = when (streamer.segmentMinutes) {
        SEGMENT_INHERIT -> "分段:默认"
        SEGMENT_NEVER -> "不切割"
        else -> "${streamer.segmentMinutes}m分段"
    }
    add(StreamerBadge(segText, active = false))

    val danmakuText = when (streamer.recordDanmaku) {
        DANMAKU_ON -> "弹幕:开"
        DANMAKU_OFF -> "弹幕:关"
        else -> "弹幕:默认"
    }
    add(StreamerBadge(danmakuText, active = streamer.recordDanmaku == DANMAKU_ON))

    if (streamer.recordDanmakuGift == SWITCH_OFF) {
        add(StreamerBadge("不录礼物", active = false))
    } else if (streamer.recordDanmakuGift == SWITCH_ON) {
        add(StreamerBadge("录礼物", active = true))
    }

    if (streamer.recordDanmakuSuperChat == SWITCH_OFF) {
        add(StreamerBadge("不录SC", active = false))
    } else if (streamer.recordDanmakuSuperChat == SWITCH_ON) {
        add(StreamerBadge("录SC", active = true))
    }

    if (streamer.autoConvertToMp4 == SWITCH_ON) {
        add(StreamerBadge("自动转MP4", active = true))
    } else if (streamer.autoConvertToMp4 == SWITCH_OFF) {
        add(StreamerBadge("不转MP4", active = false))
    }
}

/** Keep every user override visible without repeating inherited defaults. */
internal fun compactDisplayBadgesOf(streamer: Streamer, includeLiveMode: Boolean = true): List<StreamerBadge> {
    val allDefault = streamer.autoRecord && !streamer.isInstantReplay &&
        !streamer.keepForever &&
        streamer.segmentMinutes == SEGMENT_INHERIT &&
        streamer.recordDanmaku == DANMAKU_INHERIT &&
        streamer.recordDanmakuGift == INHERIT_SWITCH &&
        streamer.recordDanmakuSuperChat == INHERIT_SWITCH &&
        streamer.autoConvertToMp4 == INHERIT_SWITCH
    if (allDefault) {
        return if (includeLiveMode) listOf(StreamerBadge("自动录 · 默认策略", active = true)) else emptyList()
    }
    return streamerBadgesOf(streamer, includeLiveMode).filter { badge ->
        badge.text != "分段:默认" && badge.text != "弹幕:默认"
    }
}
