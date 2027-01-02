package com.liverec.desktop.ui.screens
import com.liverec.desktop.data.localizedTitle

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ViewSidebar
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.RadioButtonChecked
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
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
import com.liverec.desktop.recorder.SplitSegmentOutcome
import com.liverec.desktop.recorder.SplitSegmentRequestStatus
import com.liverec.desktop.replay.ReplayController
import com.liverec.desktop.replay.ReplayPhase
import com.liverec.desktop.replay.ReplaySession
import com.liverec.desktop.replay.selectHotkeyTarget
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.NavItem
import com.liverec.desktop.ui.components.*
import com.liverec.desktop.ui.guide.GuideAnchorId
import com.liverec.desktop.ui.guide.guideAnchor
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.i18n.MonitorStrings
import com.liverec.desktop.ui.i18n.monitorStringsFor
import com.liverec.desktop.ui.onNavRequested
import com.liverec.desktop.ui.onOpenLibraryRoomRequested
import com.liverec.desktop.ui.player.PlaybackRequest
import com.liverec.desktop.ui.roomLabelsOf
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.PlatformBrand
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

internal enum class MonitorRoomAction(val label: String) {
    Open("在浏览器中打开直播间"), Copy("复制直播间链接"), Check("立即检测开播"),
    Start("立即录制"), Stop("停止录制"), SplitSegment("立即切段"), Mark("打点记标签"),
    SkipLive("跳过本场直播"), CancelSkip("恢复本场录制"),
    Pause("设为「仅检测提醒（不自动录）」"),
    Resume("设为「开播自动录制」"), Edit("编辑主播配置"), Remove("删除此主播"),
    SaveReplay("保存即时回放"), ForwardCaptureReplay("前瞻抓拍（续录）"), StartReplay("开启即时回放"), StopReplay("停止回放缓冲"),
    ToggleReplayPin("设为/取消热键目标"), SetModeReplay("设为「开播即时回放」"),
    OpenSavedReplay("打开最近保存的回放"), OpenLibrary("前往录播媒体库"), OpenInMultiView("在监控室观看");

    fun localizedLabel(ms: MonitorStrings): String = when (this) {
        Open -> ms.roomActionOpen
        Copy -> ms.roomActionCopy
        Check -> ms.roomActionCheck
        Start -> ms.roomActionStart
        Stop -> ms.roomActionStop
        SplitSegment -> ms.roomActionSplitSegment
        Mark -> ms.roomActionMark
        SkipLive -> ms.roomActionSkipLive
        CancelSkip -> ms.roomActionCancelSkip
        Pause -> ms.roomActionSetWatchOnly
        Resume -> ms.roomActionSetAutoRecord
        Edit -> ms.roomActionEdit
        Remove -> ms.roomActionRemove
        SaveReplay -> ms.roomActionSaveReplay
        ForwardCaptureReplay -> ms.roomActionForwardCapture
        StartReplay -> ms.roomActionStartReplay
        StopReplay -> ms.roomActionStopReplay
        ToggleReplayPin -> ms.roomActionPinReplay
        SetModeReplay -> ms.roomActionSetReplayMode
        OpenSavedReplay -> ms.roomActionOpenSavedReplay
        OpenLibrary -> ms.roomActionOpenLibrary
        OpenInMultiView -> ms.roomActionOpenInMultiView
    }
}

@Composable
fun MonitorScreen(
    onRequestPlay: ((PlaybackRequest) -> Unit)? = null,
    hotkeyStatusFlow: StateFlow<HotkeyStatus>? = null,
    viewState: MutableState<MediaViewMode> = remember { mutableStateOf(MediaViewMode.Grid) },
    showcasePreview: Boolean = false,
) {
    if (showcasePreview) {
        com.liverec.desktop.ui.ShowcaseMonitorScreen(
            onRequestPlay = onRequestPlay,
            hotkeyStatusFlow = hotkeyStatusFlow,
            viewState = viewState,
        )
        return
    }
    val ms = LocalAppStrings.current.monitor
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

    val tabActive = LocalTabActive.current
    var showAddDialog by remember { mutableStateOf(false) }
    var showManualRecordDialog by remember { mutableStateOf(false) }
    var showSnifferDialog by remember { mutableStateOf(false) }
    var snifferInitialTab by remember { mutableStateOf(SnifferDialogTab.WEB_PAGE) }
    var editingStreamer by remember { mutableStateOf<Streamer?>(null) }
    var streamerToDelete by remember { mutableStateOf<Streamer?>(null) }
    var feedback by remember { mutableStateOf<FeedbackMessage?>(null) }

    // 切离保活页签时收起窗口级模态弹窗，防止跨页悬浮
    LaunchedEffect(tabActive) {
        if (!tabActive) {
            showAddDialog = false
            showManualRecordDialog = false
            showSnifferDialog = false
            editingStreamer = null
            streamerToDelete = null
        }
    }

    fun <T : Any> showMarkerResult(
        request: kotlinx.coroutines.Deferred<T?>?,
        action: String,
        success: (T) -> FeedbackMessage,
    ) {
        if (request == null) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, ms.markerRecordingStopped(action))
            return
        }
        coroutineScope.launch {
            try {
                val result = request.await()
                feedback = result?.let(success)
                    ?: FeedbackMessage(DesktopFeedbackTone.Warning, ms.markerNotFound(action))
            } catch (_: java.io.IOException) {
                feedback = FeedbackMessage(DesktopFeedbackTone.Warning, ms.markerIoFailed(action))
            }
        }
    }

    fun handleAddMarker(session: RecordingSession) {
        if (session.sessionDir == null) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Info, ms.markerRecordingInit)
            return
        }
        showMarkerResult(RecordingController.submitAddLiveMarker(session), ms.actionAdd) { result ->
            FeedbackMessage(
                DesktopFeedbackTone.Success,
                ms.markerAdded(Format.formatClock(result.marker.positionMillis), result.totalCount),
            )
        }
    }

    fun handleRenameMarker(session: RecordingSession, markerId: String, newLabel: String) {
        showMarkerResult(RecordingController.submitRenameLiveMarker(session, markerId, newLabel), ms.actionUpdate) { updated ->
            FeedbackMessage(DesktopFeedbackTone.Success, ms.markerRenamed(updated.label))
        }
    }

    val latestMs by rememberUpdatedState(ms)

    fun handleRemoveMarker(session: RecordingSession, markerId: String) {
        showMarkerResult(RecordingController.submitRemoveLiveMarker(session, markerId), ms.actionDelete) { removed ->
            FeedbackMessage(DesktopFeedbackTone.Info, ms.markerRemoved(Format.formatClock(removed.positionMillis)))
        }
    }

    fun handleSplitSegment(session: RecordingSession) {
        val submission = RecordingController.submitSplitSegment(session)
        when (submission.status) {
            SplitSegmentRequestStatus.QUEUED -> {
                feedback = FeedbackMessage(DesktopFeedbackTone.Info, latestMs.splitSegmentQueued)
                val completion = submission.completion ?: return
                coroutineScope.launch {
                    when (val outcome = completion.await()) {
                        is SplitSegmentOutcome.Completed -> {
                            feedback = FeedbackMessage(
                                DesktopFeedbackTone.Success,
                                latestMs.splitSegmentCompleted(outcome.file.name, Format.formatClock(outcome.durationMillis)),
                            )
                        }
                        SplitSegmentOutcome.TimedOut -> {
                            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, latestMs.splitSegmentTimedOut)
                        }
                        SplitSegmentOutcome.Cancelled -> {
                            feedback = FeedbackMessage(DesktopFeedbackTone.Info, latestMs.splitSegmentCancelled)
                        }
                    }
                }
            }
            SplitSegmentRequestStatus.ALREADY_PENDING -> {
                feedback = FeedbackMessage(DesktopFeedbackTone.Info, latestMs.splitSegmentAlreadyPending)
            }
            SplitSegmentRequestStatus.NOT_READY -> {
                feedback = FeedbackMessage(DesktopFeedbackTone.Warning, latestMs.splitSegmentNotReady)
            }
            SplitSegmentRequestStatus.NOT_RECORDING,
            SplitSegmentRequestStatus.UNSUPPORTED -> {
                feedback = FeedbackMessage(DesktopFeedbackTone.Warning, latestMs.splitSegmentNotRecording)
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        MonitorWorkbench(
            viewState = viewState,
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
                    feedback = FeedbackMessage(DesktopFeedbackTone.Info, ms.batchCheckEmpty)
                } else {
                    streamers.forEach { MonitorHost.checkNow(it.id) }
                    feedback = FeedbackMessage(DesktopFeedbackTone.Info, ms.batchCheckTriggered(streamers.size))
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
                    MonitorRoomAction.OpenInMultiView -> {
                        com.liverec.desktop.multiview.MultiViewController.assignFirstAvailableSlot(streamer.id)
                        com.liverec.desktop.ui.onOpenMultiViewRequested?.invoke()
                    }
                    MonitorRoomAction.Copy -> {
                        try {
                            val url = webUrlOf(streamer.platform, streamer.roomId)
                            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(url), null)
                            feedback = FeedbackMessage(DesktopFeedbackTone.Success, ms.copyUrlSuccess(streamer.label))
                        } catch (_: Exception) {
                            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, ms.copyUrlFailed)
                        }
                    }
                    MonitorRoomAction.Check -> MonitorHost.checkNow(streamer.id)
                    MonitorRoomAction.Start -> {
                        val replay = ReplayController.session(streamer.sessionKey)
                        if (replay != null || MonitorHost.statuses.value[streamer.id]?.phase == MonitorPhase.REPLAY_BUFFERING) {
                            val text = if (replay?.phase == ReplayPhase.STOPPING) {
                                ms.replayStoppingWaitRecord
                            } else {
                                ms.stopReplayBeforeRecord
                            }
                            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, text)
                        } else {
                            val started = RecordingController.start(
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
                            if (started) {
                                MonitorHost.cancelSkipCurrentLive(streamer.id, triggerCheck = false)
                            }
                        }
                    }
                    MonitorRoomAction.Stop -> {
                        if (streamer.liveMode == LiveTriggerMode.FULL_RECORD) {
                            MonitorHost.skipCurrentLive(streamer.id)
                            feedback = FeedbackMessage(
                                DesktopFeedbackTone.Info,
                                ms.recordStoppedAndSkipped(streamer.label),
                            )
                        } else {
                            RecordingController.stop(streamer.sessionKey)
                            if (streamer.legacyMonitorSessionKey != streamer.sessionKey) {
                                RecordingController.stop(streamer.legacyMonitorSessionKey)
                            }
                        }
                    }
                    MonitorRoomAction.SkipLive -> {
                        MonitorHost.skipCurrentLive(streamer.id)
                        feedback = FeedbackMessage(
                            DesktopFeedbackTone.Info,
                            ms.skippedCurrentLiveToast(streamer.label),
                        )
                    }
                    MonitorRoomAction.CancelSkip -> {
                        MonitorHost.cancelSkipCurrentLive(streamer.id, triggerCheck = true)
                        feedback = FeedbackMessage(
                            DesktopFeedbackTone.Success,
                            ms.resumedCurrentLiveToast(streamer.label),
                        )
                    }
                    // 打点与切段由卡片或检视器绑定当前 RecordingSession 提交，不按房间回查另一场录制。
                    MonitorRoomAction.Mark,
                    MonitorRoomAction.SplitSegment -> Unit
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
                                ms.stopRecordBeforeReplay,
                            )
                            replay != null || phase == MonitorPhase.REPLAY_BUFFERING -> FeedbackMessage(
                                DesktopFeedbackTone.Info,
                                if (replay?.phase == ReplayPhase.STOPPING) ms.replayStoppingWait else ms.replayAlreadyActive,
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
                            ) -> {
                                if (streamer.liveMode == LiveTriggerMode.INSTANT_REPLAY) {
                                    MonitorHost.cancelSkipCurrentLive(streamer.id, triggerCheck = false)
                                }
                                FeedbackMessage(DesktopFeedbackTone.Info, ms.replayStarting(streamer.label))
                            }
                            else -> FeedbackMessage(DesktopFeedbackTone.Warning, ms.replayStartFailed)
                        }
                    }
                    MonitorRoomAction.StopReplay -> {
                        val replay = ReplayController.session(streamer.sessionKey)
                        val scheduled = MonitorHost.statuses.value[streamer.id]?.phase == MonitorPhase.REPLAY_BUFFERING
                        val liveMode = MonitorHost.streamers.value.firstOrNull { it.id == streamer.id }?.liveMode
                        when {
                            replay?.phase == ReplayPhase.STOPPING -> Unit
                            liveMode == LiveTriggerMode.INSTANT_REPLAY && (replay?.automatic ?: scheduled) -> {
                                MonitorHost.skipCurrentLive(streamer.id)
                                feedback = FeedbackMessage(
                                    DesktopFeedbackTone.Info,
                                    ms.replayStoppedAndSkipped(streamer.label),
                                )
                            }
                            replay != null -> {
                                ReplayController.stop(streamer.sessionKey)
                                feedback = FeedbackMessage(DesktopFeedbackTone.Info, ms.replayStopping(streamer.label))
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
                            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, ms.replayFileMissing)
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
            onSplitSegment = ::handleSplitSegment,
            onReplayTargetSelected = ReplayController::setSelectedTarget,
            onReorderStreamers = MonitorHost::reorderStreamers,
        )

        if (tabActive) {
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
                                subtitle = ms.snifferPlaybackSubtitle,
                            ),
                        )
                    } else {
                        DesktopUtils.openFile(file)
                    }
                },
                onStartChannelsRecord = { streamUrl, customName ->
                    val roomId = com.liverec.desktop.platform.channels.ChannelsPlatform.urlToRoomId(streamUrl)
                    val label = customName?.takeIf { it.isNotBlank() } ?: ms.channelsDefaultLabel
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
                        FeedbackMessage(DesktopFeedbackTone.Success, ms.channelsRecordStarted(label))
                    } else {
                        FeedbackMessage(DesktopFeedbackTone.Warning, ms.channelsAlreadyRecording)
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
                title = ms.removeStreamerTitle,
                message = ms.removeStreamerMessage(streamer.label),
                confirmText = ms.removeConfirmText,
                danger = true,
                onConfirm = {
                    MonitorHost.removeStreamer(streamer.id)
                    streamerToDelete = null
                },
            )
        }
        }
        AppFeedbackToastHost(
            feedback = feedback,
            onDismiss = { feedback = null },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

private sealed interface MonitorOverlay {
    data object Attention : MonitorOverlay
    data class Room(val streamerId: String) : MonitorOverlay
}

private enum class MonitorFilterKind { ALL, LIVE, RECORDING, REPLAY }

private val MonitorPhase.isLive: Boolean
    get() = this == MonitorPhase.RECORDING || this == MonitorPhase.REPLAY_BUFFERING ||
        this == MonitorPhase.WATCH_ONLY || this == MonitorPhase.QUEUED || this == MonitorPhase.SKIPPED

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
    onSplitSegment: (RecordingSession) -> Unit = {},
    replaySessions: List<ReplaySession> = emptyList(),
    pinnedReplayKey: String? = null,
    hotkeyStatus: HotkeyStatus? = null,
    onReplayTargetSelected: (String?) -> Unit = {},
    onReorderStreamers: (List<String>) -> Unit = {},
    viewState: MutableState<MediaViewMode> = remember { mutableStateOf(MediaViewMode.Grid) },
) {
    val ms = LocalAppStrings.current.monitor
    var viewMode by viewState
    var filterKind by remember { mutableStateOf(MonitorFilterKind.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var showInspector by remember { mutableStateOf(false) }
    var inspectorPinnedOverview by remember { mutableStateOf(false) }
    var overlay by remember { mutableStateOf<MonitorOverlay?>(null) }
    var restoreFocusTo by remember { mutableStateOf<MonitorOverlay?>(null) }
    val gridState = rememberLazyGridState()
    val attentionFocus = remember { FocusRequester() }
    val addFocus = remember { FocusRequester() }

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
    val visibleRows = remember(rows, filterKind, searchQuery, bufferingReplayKeys) {
        val scope = when (filterKind) {
            MonitorFilterKind.ALL -> rows
            MonitorFilterKind.LIVE -> rows.filter { it.isLive }
            MonitorFilterKind.RECORDING -> rows.filter { it.uiStatus == MonitorUiStatus.Recording }
            MonitorFilterKind.REPLAY -> rows.filter {
                it.uiStatus == MonitorUiStatus.ReplayBuffering &&
                    (it.streamer.sessionKey in bufferingReplayKeys || it.streamer.legacyMonitorSessionKey in bufferingReplayKeys)
            }
        }
        filterMonitorRows(scope, query = searchQuery, platform = null, status = null)
    }

    val attention = remember(rows) {
        rows.filter { it.uiStatus in monitorAttentionStatuses }
    }
    val overlayRoomId = (overlay as? MonitorOverlay.Room)?.streamerId
    val overlayRow = rows.firstOrNull { it.streamer.id == overlayRoomId }
    val selectedRow = rows.firstOrNull { it.streamer.id == selectedId }
    LaunchedEffect(selectedId, selectedRow != null) {
        if (selectedId != null && selectedRow == null) {
            selectedId = null
            if (!inspectorPinnedOverview) showInspector = false
        }
    }
    val selectedReplayKey = (overlayRow ?: selectedRow)?.streamer?.sessionKey
    LaunchedEffect(selectedReplayKey) {
        onReplayTargetSelected(selectedReplayKey)
    }
    val hotkeyTargetKey = remember(replaySessions, pinnedReplayKey, selectedReplayKey) {
        selectHotkeyTarget(replaySessions, pinnedReplayKey, selectedReplayKey)?.key
    }
    val hotkeyLabel = (hotkeyStatus as? HotkeyStatus.Registered)?.spec?.displayText
    val onViewChange = remember(viewState) { { next: MediaViewMode -> viewState.value = next } }
    val onSelectFilter = remember { { next: MonitorFilterKind -> filterKind = next } }
    val onSearchQueryChange = remember { { next: String -> searchQuery = next } }
    val onClearFilters = remember {
        {
            filterKind = MonitorFilterKind.ALL
            searchQuery = ""
        }
    }
    val onToggleInspector = remember {
        {
            if (showInspector) {
                showInspector = false
                selectedId = null
                inspectorPinnedOverview = false
            } else {
                inspectorPinnedOverview = true
                showInspector = true
            }
        }
    }
    val onAutoHideInspectorWhenNarrow = remember {
        {
            if (!inspectorPinnedOverview) {
                showInspector = false
            }
        }
    }
    val onOpenAttention = remember {
        { isWide: Boolean ->
            selectedId = null
            if (isWide) {
                inspectorPinnedOverview = true
                showInspector = true
            } else {
                overlay = MonitorOverlay.Attention
            }
        }
    }
    val onOpenRoom = remember {
        { id: String, isWide: Boolean ->
            selectedId = id
            if (isWide) showInspector = true else overlay = MonitorOverlay.Room(id)
        }
    }
    val onCloseInspectorDetail = remember {
        {
            val closingId = selectedId
            selectedId = null
            if (!inspectorPinnedOverview) {
                showInspector = false
                if (closingId != null) {
                    restoreFocusTo = MonitorOverlay.Room(closingId)
                }
            }
        }
    }
    val onDismissOverlay = remember {
        {
            restoreFocusTo = overlay
            if (overlay is MonitorOverlay.Room) selectedId = null
            overlay = null
        }
    }
    val onRestoreFocusCleared = remember { { restoreFocusTo = null } }
    LaunchedEffect(overlayRoomId, overlayRow != null) {
        if (overlayRoomId != null && overlayRow == null) onDismissOverlay()
    }
    val restoreRoomId = (restoreFocusTo as? MonitorOverlay.Room)?.streamerId
    val restoreIndex = if (restoreRoomId != null) visibleRows.indexOfFirst { it.streamer.id == restoreRoomId } else -1
    val compact = viewMode == MediaViewMode.List

    // 离散断点跳过边界：窗口连续拉伸且停留在同一宽窄/列数分桶内时，仅执行此薄包装，正文完整跳过重组。
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= wideThreshold
        val settledReservedEndDp = if (wide && showInspector) 252.8.dp else 0.dp
        val settledGridWidth = maxWidth - 48.dp - settledReservedEndDp
        val colCount = when {
            compact || settledGridWidth < 516.dp -> 1
            settledGridWidth >= 1230.dp -> (settledGridWidth / 410.dp).toInt()
            else -> 2
        }
        MonitorWorkbenchBody(
            wide = wide,
            colCount = colCount,
            compact = compact,
            ms = ms,
            streamers = streamers,
            statuses = statuses,
            activeSessions = activeSessions,
            directory = directory,
            config = config,
            isMonitoring = isMonitoring,
            allowRecordingPulse = allowRecordingPulse,
            rows = rows,
            visibleRows = visibleRows,
            attention = attention,
            sessionsByKey = sessionsByKey,
            replaySessionsByKey = replaySessionsByKey,
            bufferingReplayKeys = bufferingReplayKeys,
            viewMode = viewMode,
            filterKind = filterKind,
            searchQuery = searchQuery,
            selectedId = selectedId,
            showInspector = showInspector,
            overlay = overlay,
            overlayRow = overlayRow,
            restoreFocusTo = restoreFocusTo,
            restoreRoomId = restoreRoomId,
            restoreIndex = restoreIndex,
            hotkeyTargetKey = hotkeyTargetKey,
            hotkeyLabel = hotkeyLabel,
            pinnedReplayKey = pinnedReplayKey,
            gridState = gridState,
            attentionFocus = attentionFocus,
            addFocus = addFocus,
            onAdd = onAdd,
            onBatchCheck = onBatchCheck,
            onManualRecord = onManualRecord,
            onSniffer = onSniffer,
            onToggleScheduling = onToggleScheduling,
            onRoomAction = onRoomAction,
            onOpenSettings = onOpenSettings,
            onAddMarker = onAddMarker,
            onRenameMarker = onRenameMarker,
            onRemoveMarker = onRemoveMarker,
            onSplitSegment = onSplitSegment,
            onReorderStreamers = onReorderStreamers,
            onViewChange = onViewChange,
            onSelectFilter = onSelectFilter,
            onSearchQueryChange = onSearchQueryChange,
            onClearFilters = onClearFilters,
            onToggleInspector = onToggleInspector,
            onAutoHideInspectorWhenNarrow = onAutoHideInspectorWhenNarrow,
            onOpenAttention = onOpenAttention,
            onOpenRoom = onOpenRoom,
            onCloseInspectorDetail = onCloseInspectorDetail,
            onDismissOverlay = onDismissOverlay,
            onRestoreFocusCleared = onRestoreFocusCleared,
        )
    }
}

@Composable
private fun MonitorWorkbenchBody(
    wide: Boolean,
    colCount: Int,
    compact: Boolean,
    ms: MonitorStrings,
    streamers: List<Streamer>,
    statuses: Map<String, RoomStatus>,
    activeSessions: List<RecordingSession>,
    directory: Map<String, RoomDirectory.Entry>,
    config: MonitorConfig,
    isMonitoring: Boolean,
    allowRecordingPulse: Boolean,
    rows: List<MonitorRowModel>,
    visibleRows: List<MonitorRowModel>,
    attention: List<MonitorRowModel>,
    sessionsByKey: Map<String, RecordingSession>,
    replaySessionsByKey: Map<String, ReplaySession>,
    bufferingReplayKeys: Set<String>,
    viewMode: MediaViewMode,
    filterKind: MonitorFilterKind,
    searchQuery: String,
    selectedId: String?,
    showInspector: Boolean,
    overlay: MonitorOverlay?,
    overlayRow: MonitorRowModel?,
    restoreFocusTo: MonitorOverlay?,
    restoreRoomId: String?,
    restoreIndex: Int,
    hotkeyTargetKey: String?,
    hotkeyLabel: String?,
    pinnedReplayKey: String?,
    gridState: LazyGridState,
    attentionFocus: FocusRequester,
    addFocus: FocusRequester,
    onAdd: () -> Unit,
    onBatchCheck: () -> Unit,
    onManualRecord: () -> Unit,
    onSniffer: () -> Unit,
    onToggleScheduling: () -> Unit,
    onRoomAction: (Streamer, MonitorRoomAction) -> Unit,
    onOpenSettings: () -> Unit,
    onAddMarker: (RecordingSession) -> Unit,
    onRenameMarker: (RecordingSession, String, String) -> Unit,
    onRemoveMarker: (RecordingSession, String) -> Unit,
    onSplitSegment: (RecordingSession) -> Unit,
    onReorderStreamers: (List<String>) -> Unit,
    onViewChange: (MediaViewMode) -> Unit,
    onSelectFilter: (MonitorFilterKind) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onClearFilters: () -> Unit,
    onToggleInspector: () -> Unit,
    onAutoHideInspectorWhenNarrow: () -> Unit,
    onOpenAttention: (Boolean) -> Unit,
    onOpenRoom: (String, Boolean) -> Unit,
    onCloseInspectorDetail: () -> Unit,
    onDismissOverlay: () -> Unit,
    onRestoreFocusCleared: () -> Unit,
) {
    fun sessionFor(row: MonitorRowModel): RecordingSession? =
        sessionsByKey[row.streamer.sessionKey] ?: sessionsByKey[row.streamer.legacyMonitorSessionKey]
    fun replayFor(row: MonitorRowModel): ReplaySession? =
        replaySessionsByKey[row.streamer.sessionKey]?.takeUnless { row.activeRecording && it.phase == ReplayPhase.STOPPING }

    val wbTabActive = LocalTabActive.current
    LaunchedEffect(restoreFocusTo, restoreIndex, streamers.isEmpty(), wbTabActive) {
        if (!wbTabActive || restoreFocusTo == null) return@LaunchedEffect
        if (restoreIndex < 0) {
            // The room could have been removed or filtered out by a phase update while the dialog was open.
            withFrameNanos { }
            if (streamers.isEmpty()) addFocus.requestFocus() else attentionFocus.requestFocus()
            onRestoreFocusCleared()
        } else if (gridState.layoutInfo.visibleItemsInfo.none { it.key == restoreRoomId }) {
            gridState.scrollToItem(restoreIndex)
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            DesktopTopBar(
                title = ms.topBarTitle,
                subtitle = ms.topBarStreamerCount(streamers.size),
                actions = {
                    AppTooltip(
                        if (isMonitoring) ms.schedulingToggleToPauseTooltip else ms.schedulingToggleToStartTooltip,
                    ) {
                        DesktopTonalButton(
                            onClick = onToggleScheduling,
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier.guideAnchor(GuideAnchorId.MONITOR_SCHEDULING_TOGGLE),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (isMonitoring) AppleColors.SystemGreen else AppleColors.LabelTertiary),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (isMonitoring) ms.schedulingActive else ms.schedulingPaused,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Medium,
                                color = AppleColors.LabelPrimary,
                                maxLines = 1,
                            )
                        }
                    }
                    MonitorToolsDropdown(
                        ms = ms,
                        onBatchCheck = onBatchCheck,
                        onManualRecord = onManualRecord,
                        onSniffer = onSniffer,
                        modifier = Modifier.guideAnchor(GuideAnchorId.MONITOR_TOOLS_MENU),
                    )
                    if (wide) {
                        AppTooltip(if (showInspector) ms.inspectorHideTooltip else ms.inspectorShowTooltip) {
                            DesktopGhostButton(
                                onClick = onToggleInspector,
                                hoverWash = true,
                                modifier = Modifier.guideAnchor(GuideAnchorId.MONITOR_INSPECTOR_TOGGLE),
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Outlined.ViewSidebar,
                                    contentDescription = ms.inspectorToggleDesc,
                                    tint = if (showInspector) AppleColors.Accent else AppleColors.LabelSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                    if (streamers.isNotEmpty()) AddRoomButton(onAdd, Modifier.guideAnchor(GuideAnchorId.MONITOR_ADD_STREAMER))
                },
            )

            val inspectorTargetVisible = wide && showInspector
            val inspectorPanelWidth = 252.dp
            val inspectorTotalSlotWidth = 252.8.dp
            val inspectorShadowWidth = 14.dp
            val isWindowResizing = LocalIsWindowResizing.current
            LaunchedEffect(wide) {
                if (!wide) {
                    onAutoHideInspectorWhenNarrow()
                }
            }
            // 收起动画期间用无订阅引用同步冻结最近展示的抽屉 ID，零额外重组且避免 selectedId 置空后闪切总览面板。
            val lastDrawerTargetRef = remember { object { var id: String? = selectedId } }
            if (inspectorTargetVisible) {
                lastDrawerTargetRef.id = selectedId
            }

            // 临界阻尼弹簧驱动抽屉进度，仅在 Layout / drawBehind 阶段读取，实现零每帧重组与快速打断无缝衔接
            val drawerAnim = remember { Animatable(if (inspectorTargetVisible) 1f else 0f) }
            LaunchedEffect(inspectorTargetVisible, isWindowResizing) {
                val target = if (inspectorTargetVisible) 1f else 0f
                if (isWindowResizing) {
                    drawerAnim.snapTo(target)
                } else {
                    drawerAnim.animateTo(
                        targetValue = target,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = if (inspectorTargetVisible) 620f else 780f,
                            visibilityThreshold = 0.002f,
                        ),
                    )
                }
            }
            val inspectorTargetVisibleState = rememberUpdatedState(inspectorTargetVisible)
            val drawerMounted by remember(wide, drawerAnim) {
                derivedStateOf { wide && (inspectorTargetVisibleState.value || drawerAnim.value > 0.002f) }
            }
            val isDrawerAnimating by remember(wide, drawerAnim) {
                derivedStateOf {
                    if (!wide) {
                        false
                    } else {
                        val target = if (inspectorTargetVisibleState.value) 1f else 0f
                        drawerAnim.isRunning || kotlin.math.abs(drawerAnim.value - target) > 0.002f
                    }
                }
            }
            val drawerProgressProvider = remember(drawerAnim) { { drawerAnim.value } }
            var drawerWasVisible by remember { mutableStateOf(inspectorTargetVisible) }
            SideEffect { drawerWasVisible = inspectorTargetVisible }

            val liveCount = remember(rows) { rows.count { it.isLive } }
            val recordingCount = remember(activeSessions) {
                activeSessions.count { it.phase == Phase.RECORDING || it.phase == Phase.PREPARING }
            }
            val queuedCount = remember(statuses) { statuses.values.count { it.phase == MonitorPhase.QUEUED } }
            val currentWide by rememberUpdatedState(wide)
            val currentStreamers by rememberUpdatedState(streamers)
            val currentOnReorderStreamers by rememberUpdatedState(onReorderStreamers)
            val currentOnRoomAction by rememberUpdatedState(onRoomAction)
            val currentOnAddMarker by rememberUpdatedState(onAddMarker)
            val currentOnSplitSegment by rememberUpdatedState(onSplitSegment)
            val currentOnOpenRoom by rememberUpdatedState(onOpenRoom)
            val currentOnOpenAttention by rememberUpdatedState(onOpenAttention)
            val onAttentionClick = remember { { currentOnOpenAttention(currentWide) } }

            MonitorSplitDrawerLayout(
                wide = wide,
                drawerSlotWidth = inspectorTotalSlotWidth,
                drawerShadowWidth = inspectorShadowWidth,
                drawerProgressProvider = drawerProgressProvider,
                showDrawer = drawerMounted,
                modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds(),
                mainContent = {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 24.dp, end = 24.dp, top = 12.dp)
                            .guideAnchor(GuideAnchorId.MONITOR_CONTENT_AREA),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (streamers.isNotEmpty()) MonitorFilterSearchBar(
                            totalCount = streamers.size,
                            liveCount = liveCount,
                            recordingCount = recordingCount,
                            replayCount = bufferingReplayKeys.size,
                            queuedCount = queuedCount,
                            attentionCount = attention.size,
                            maxConcurrentRecordings = config.maxConcurrentRecordings,
                            selectedFilter = filterKind,
                            searchQuery = searchQuery,
                            allowRecordingPulse = allowRecordingPulse,
                            attentionFocus = attentionFocus,
                            viewMode = viewMode,
                            onViewChange = onViewChange,
                            onSelectFilter = onSelectFilter,
                            onSearchQueryChange = onSearchQueryChange,
                            onAttentionClick = onAttentionClick,
                            ms = ms,
                            wide = wide,
                            drawerSlotWidth = inspectorTotalSlotWidth,
                            drawerProgressProvider = drawerProgressProvider,
                        )

                        if (visibleRows.isEmpty()) {
                            val emptyConfig = streamers.isEmpty()
                            DesktopStatePanel(
                                state = DesktopContentState.Empty(
                                    if (emptyConfig) Icons.Default.LiveTv else Icons.Outlined.Radar,
                                    if (emptyConfig) ms.emptyNoStreamersTitle else ms.emptyNoMatchesTitle,
                                    if (emptyConfig) ms.emptyNoStreamersBody else ms.emptyNoMatchesBody,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .padding(bottom = 18.dp)
                                    .appleCardSurface(AppDimens.RadiusCard),
                                action = if (emptyConfig) {
                                    {
                                        AddRoomButton(
                                            onAdd,
                                            Modifier
                                                .focusRequester(addFocus)
                                                .height(36.dp)
                                                .guideAnchor(GuideAnchorId.MONITOR_ADD_STREAMER),
                                        )
                                    }
                                } else {
                                    { MonitorButton(ms.clearFiltersLabel, onClearFilters, tonal = true) }
                                },
                            )
                        } else {
                            val isDark = AppleColors.isDark
                            val gridKey = remember { { row: MonitorRowModel -> row.streamer.id } }
                            val gridBorderColor = remember(isDark) {
                                { row: MonitorRowModel -> PlatformBrand.accentBarOf(row.streamer.platform, isDark) }
                            }
                            val gridOnReorder = remember {
                                { reorderedVisibleIds: List<String> ->
                                    val nextAllIds = applyVisibleSubsetOrder(
                                        allIds = currentStreamers.map { it.id },
                                        reorderedVisibleIds = reorderedVisibleIds,
                                    )
                                    currentOnReorderStreamers(nextAllIds)
                                }
                            }
                            DraggableCardGrid(
                                items = visibleRows,
                                key = gridKey,
                                columns = colCount,
                                gridState = gridState,
                                verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 14.dp),
                                cardCornerRadius = if (compact) 10.dp else AppDimens.RoomCardRadius,
                                contentPadding = PaddingValues(start = 4.dp, top = 6.dp, end = 12.dp, bottom = 22.dp),
                                dragEnabled = visibleRows.size > 1,
                                allowMotion = allowRecordingPulse,
                                animatePlacement = !isDrawerAnimating,
                                itemBorderColor = gridBorderColor,
                                onReorderCommit = gridOnReorder,
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                            ) { row, isPlaceholder, isDragOverlay, dragActive ->
                                val streamer = row.streamer
                                val replay = replayFor(row)
                                val cardLabel = remember(streamer.platform.key, streamer.roomId, streamer.recordName, directory) {
                                    roomLabelsOf(
                                        streamer.platform.key,
                                        streamer.roomId,
                                        streamer.recordName,
                                        directory,
                                    ).main
                                }
                                val activeSession = sessionFor(row)
                                val currentActiveSession by rememberUpdatedState(activeSession)
                                val currentStreamer by rememberUpdatedState(streamer)
                                val onCardDetails = remember(streamer.id) {
                                    { currentOnOpenRoom(streamer.id, currentWide) }
                                }
                                val onCardAction = remember<(MonitorRoomAction) -> Unit>(streamer.id) {
                                    { action ->
                                        when (action) {
                                            MonitorRoomAction.Mark -> currentActiveSession?.let(currentOnAddMarker)
                                            MonitorRoomAction.SplitSegment -> currentActiveSession?.let(currentOnSplitSegment)
                                            else -> currentOnRoomAction(currentStreamer, action)
                                        }
                                    }
                                }
                                PlatformPassCard(
                                    compact = compact,
                                    row = row,
                                    label = cardLabel,
                                    entry = directory[streamer.sessionKey],
                                    session = activeSession,
                                    allowMotion = allowRecordingPulse,
                                    selected = wide && showInspector && streamer.id == selectedId,
                                    restoreFocus = restoreRoomId == streamer.id,
                                    onFocusRestored = onRestoreFocusCleared,
                                    onDetails = onCardDetails,
                                    onAction = onCardAction,
                                    replaySession = replay,
                                    isHotkeyTarget = streamer.sessionKey == hotkeyTargetKey,
                                    hotkeyLabel = hotkeyLabel,
                                    isReplayPinned = streamer.sessionKey == pinnedReplayKey,
                                    isDragOverlay = isDragOverlay,
                                    suppressHover = dragActive || isPlaceholder,
                                    showDragHint = visibleRows.size > 1,
                                    markOverlay = if (activeSession != null && activeSession.phase == Phase.RECORDING) {
                                        {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            ) {
                                                LiveCardSplitButton(
                                                    pending = activeSession.splitPending,
                                                    onClick = { onSplitSegment(activeSession) },
                                                    modifier = if (isDragOverlay) {
                                                        Modifier
                                                    } else {
                                                        Modifier.testTag("monitor-split:${streamer.id}")
                                                    },
                                                )
                                                LiveCardMarkPill(
                                                    markerCount = activeSession.markers.size,
                                                    allowMotion = allowRecordingPulse,
                                                    onClick = { onAddMarker(activeSession) },
                                                    modifier = if (isDragOverlay) {
                                                        Modifier
                                                    } else {
                                                        Modifier.testTag("monitor-mark:${streamer.id}")
                                                    },
                                                )
                                            }
                                        }
                                    } else {
                                        null
                                    },
                                )
                            }
                        }
                    }
                },
                drawerContent = {
                    val isDarkDrawer = AppleColors.isDark
                    val shadowBrush = remember(isDarkDrawer) {
                        Brush.horizontalGradient(
                            0f to Color.Transparent,
                            0.62f to Color.Black.copy(alpha = if (isDarkDrawer) 0.04f else 0.018f),
                            1f to Color.Black.copy(alpha = if (isDarkDrawer) 0.16f else 0.065f),
                        )
                    }
                    Row(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .width(inspectorShadowWidth)
                                .fillMaxHeight()
                                .drawBehind {
                                    val p = drawerProgressProvider().coerceIn(0f, 1f)
                                    if (p > 0.002f) {
                                        drawRect(brush = shadowBrush, alpha = p)
                                    }
                                },
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxHeight()
                                .focusProperties { canFocus = inspectorTargetVisible }
                                .pointerInput(inspectorTargetVisible) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            if (inspectorTargetVisible) {
                                                // 展开停靠状态：让内部按钮先处理，仅兜底吞掉面板空白处防止穿透至底层
                                                val event = awaitPointerEvent(PointerEventPass.Main)
                                                event.changes.forEach { change ->
                                                    if (!change.isConsumed) change.consume()
                                                }
                                            } else {
                                                // 收起滑出期间：在 Initial 通道直接拦截全部点击，杜绝误触退场中的主播操作按钮
                                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                                event.changes.forEach { it.consume() }
                                            }
                                        }
                                    }
                                },
                        ) {
                            Box(Modifier.width(0.8.dp).fillMaxHeight().background(AppleColors.HairlineBorder))
                            val panelModifier = Modifier.width(inspectorPanelWidth).fillMaxHeight().background(AppleColors.SidebarBackground)
                            AnimatedContent(
                                targetState = if (inspectorTargetVisible) selectedId else lastDrawerTargetRef.id,
                                transitionSpec = {
                                    if (isWindowResizing || !drawerWasVisible) {
                                        androidx.compose.animation.EnterTransition.None togetherWith
                                            androidx.compose.animation.ExitTransition.None
                                    } else when {
                                        initialState == null && targetState != null -> {
                                            (slideInHorizontally(
                                                animationSpec = tween(175, easing = AppMotion.EaseOutFluid),
                                                initialOffsetX = { 12 },
                                            ) + fadeIn(tween(145, delayMillis = 20, easing = AppMotion.EaseOutFluid))) togetherWith
                                                (slideOutHorizontally(
                                                    animationSpec = tween(130, easing = AppMotion.EaseOutFluid),
                                                    targetOffsetX = { -8 },
                                                ) + fadeOut(tween(80, easing = AppMotion.EaseOutFluid)))
                                        }
                                        initialState != null && targetState == null -> {
                                            (slideInHorizontally(
                                                animationSpec = tween(175, easing = AppMotion.EaseOutFluid),
                                                initialOffsetX = { -12 },
                                            ) + fadeIn(tween(145, delayMillis = 20, easing = AppMotion.EaseOutFluid))) togetherWith
                                                (slideOutHorizontally(
                                                    animationSpec = tween(150, easing = AppMotion.EaseOutFluid),
                                                    targetOffsetX = { 12 },
                                                ) + fadeOut(tween(85, easing = AppMotion.EaseOutFluid)))
                                        }
                                        else -> {
                                            fadeIn(tween(130, delayMillis = 15, easing = AppMotion.EaseOutFluid)) togetherWith
                                                fadeOut(tween(80, easing = AppMotion.EaseOutFluid))
                                        }
                                    }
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
                                        onClose = onCloseInspectorDetail,
                                        modifier = panelModifier,
                                        onAddMarker = onAddMarker,
                                        onRenameMarker = onRenameMarker,
                                        onRemoveMarker = onRemoveMarker,
                                        onSplitSegment = onSplitSegment,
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
                },
            )
        }
        when (overlay) {
            MonitorOverlay.Attention -> MonitorDetailDialog(ms.overviewTitle, onDismissOverlay) {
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
                MonitorDetailDialog(ms.detailDialogTitle, onDismissOverlay) {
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
                        onSplitSegment = onSplitSegment,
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
private fun MonitorSplitDrawerLayout(
    wide: Boolean,
    drawerSlotWidth: Dp,
    drawerShadowWidth: Dp,
    drawerProgressProvider: () -> Float,
    showDrawer: Boolean,
    mainContent: @Composable () -> Unit,
    drawerContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Layout(
        modifier = modifier,
        content = {
            Box { mainContent() }
            if (showDrawer) {
                Box { drawerContent() }
            }
        },
    ) { measurables, constraints ->
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val p = if (wide) drawerProgressProvider().coerceIn(0f, 1f) else 0f
        val slotPx = drawerSlotWidth.roundToPx().coerceAtMost(w)
        val shadowPx = drawerShadowWidth.roundToPx()
        val reservedEndPx = (slotPx * p).roundToInt().coerceIn(0, slotPx)
        val mainWidth = (w - reservedEndPx).coerceAtLeast(0)

        val mainPlaceable = measurables[0].measure(Constraints.fixed(mainWidth, h))
        val drawerPlaceable = measurables.getOrNull(1)?.measure(Constraints.fixed(slotPx + shadowPx, h))

        layout(w, h) {
            mainPlaceable.placeRelative(0, 0)
            drawerPlaceable?.placeRelative(w - shadowPx - reservedEndPx, 0)
        }
    }
}

@Composable
private fun MonitorToolsDropdown(
    ms: MonitorStrings,
    onBatchCheck: () -> Unit,
    onManualRecord: () -> Unit,
    onSniffer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val isDark = AppleColors.isDark
    val menuItems = remember(ms, onBatchCheck, onManualRecord, onSniffer) {
        listOf(
            Triple(Icons.Outlined.Radar, ms.batchCheckLabel, onBatchCheck),
            Triple(Icons.Outlined.RadioButtonChecked, ms.manualRecordLabel, onManualRecord),
            Triple(Icons.Outlined.Download, ms.snifferLabel, onSniffer),
        )
    }
    Box(modifier = modifier) {
        DesktopGhostButton(
            onClick = { expanded = true },
            hoverWash = true,
            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Build,
                contentDescription = null,
                tint = if (expanded) AppleColors.Accent else AppleColors.LabelSecondary,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = ms.toolsMenuLabel,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            Spacer(Modifier.width(3.dp))
            Icon(
                imageVector = Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                tint = if (expanded) AppleColors.Accent else AppleColors.LabelSecondary,
                modifier = Modifier.size(14.dp),
            )
        }
        val menuShape = RoundedCornerShape(12.dp)
        val menuBorder = if (isDark) Color.White.copy(alpha = 0.13f) else AppleColors.HairlineBorderLight
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = menuShape,
            containerColor = AppleColors.PopoverSurface,
            tonalElevation = 0.dp,
            shadowElevation = if (isDark) 16.dp else 10.dp,
            border = BorderStroke(0.8.dp, menuBorder),
            modifier = Modifier.widthIn(min = 160.dp),
        ) {
            menuItems.forEach { (icon, label, action) ->
                MonitorToolsMenuItem(
                    icon = icon,
                    label = label,
                    onClick = {
                        expanded = false
                        action()
                    },
                )
            }
        }
    }
}

@Composable
private fun MonitorToolsMenuItem(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    val interaction = remember(label) { MutableInteractionSource() }
    val itemShape = RoundedCornerShape(8.dp)
    DropdownMenuItem(
        modifier = Modifier
            .height(34.dp)
            .padding(horizontal = 4.dp, vertical = 1.dp)
            .clip(itemShape)
            .cursorRevealGlass(
                shape = itemShape,
                fillPeakAlpha = if (AppleColors.isDark) 0.11f else 0.06f,
                borderPeakAlpha = if (AppleColors.isDark) 0.44f else 0.32f,
                minRadiusDp = 48.dp,
                maxRadiusDp = 96.dp,
            )
            .pointerHoverIcon(PointerIcon.Hand),
        interactionSource = interaction,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
        text = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = AppleColors.LabelSecondary,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = label,
                    fontFamily = DesktopFontFamily,
                    fontSize = 12.5.sp,
                    color = AppleColors.LabelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        onClick = onClick,
    )
}

@Composable
private fun AddRoomButton(onAdd: () -> Unit, modifier: Modifier = Modifier) {
    DesktopPrimaryButton(onClick = onAdd, modifier = modifier) {
        Icon(Icons.Default.Add, null, Modifier.size(16.dp))
        Spacer(Modifier.width(5.dp))
        Text(LocalAppStrings.current.monitor.addStreamerLabel, maxLines = 1)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonitorFilterSearchBar(
    totalCount: Int,
    liveCount: Int,
    recordingCount: Int,
    replayCount: Int,
    queuedCount: Int,
    attentionCount: Int,
    maxConcurrentRecordings: Int,
    selectedFilter: MonitorFilterKind,
    searchQuery: String,
    allowRecordingPulse: Boolean,
    attentionFocus: FocusRequester,
    viewMode: MediaViewMode,
    onViewChange: (MediaViewMode) -> Unit,
    onSelectFilter: (MonitorFilterKind) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onAttentionClick: () -> Unit,
    ms: MonitorStrings,
    wide: Boolean = false,
    drawerSlotWidth: Dp = 0.dp,
    drawerProgressProvider: () -> Float = { 0f },
) {
    Layout(modifier = Modifier.fillMaxWidth(), content = {
        DockScope(preset = DockPreset.FilterBar) { filterDock ->
        FlowRow(
            modifier = Modifier.dockPointerTrack(filterDock),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MonitorToolbarPill(
                selected = selectedFilter == MonitorFilterKind.ALL,
                label = ms.filterAllLabel(totalCount),
                onClick = { onSelectFilter(MonitorFilterKind.ALL) },
            )
            MonitorToolbarPill(
                selected = selectedFilter == MonitorFilterKind.LIVE,
                label = ms.filterLiveLabel(liveCount, queuedCount),
                onClick = {
                    onSelectFilter(
                        if (selectedFilter == MonitorFilterKind.LIVE) MonitorFilterKind.ALL else MonitorFilterKind.LIVE,
                    )
                },
                leading = {
                    Box(Modifier.size(5.5.dp).clip(CircleShape).background(AppleColors.SystemGreen))
                },
            )
            AppTooltip(ms.concurrencyTooltipFormat(maxConcurrentRecordings)) {
                MonitorToolbarPill(
                    selected = selectedFilter == MonitorFilterKind.RECORDING,
                    label = ms.filterRecordingLabel(recordingCount),
                    accentColor = AppleColors.DangerText,
                    accentBg = StatusColors.RecordingBg,
                    onClick = {
                        onSelectFilter(
                            if (selectedFilter == MonitorFilterKind.RECORDING) {
                                MonitorFilterKind.ALL
                            } else {
                                MonitorFilterKind.RECORDING
                            },
                        )
                    },
                    modifier = Modifier.testTag("monitor-kpi-recording"),
                    leading = {
                        val isWindowResizing = LocalIsWindowResizing.current
                        PulsingDot(
                            color = StatusColors.Recording,
                            size = 5.5.dp,
                            pulsing = recordingCount > 0 && allowRecordingPulse && !isWindowResizing,
                        )
                    },
                )
            }
            AppTooltip(ms.filterReplayTooltip) {
                MonitorToolbarPill(
                    selected = selectedFilter == MonitorFilterKind.REPLAY,
                    label = ms.filterReplayLabel(replayCount),
                    accentColor = AppleColors.InfoText,
                    accentBg = StatusColors.InfoBg,
                    onClick = {
                        onSelectFilter(
                            if (selectedFilter == MonitorFilterKind.REPLAY) {
                                MonitorFilterKind.ALL
                            } else {
                                MonitorFilterKind.REPLAY
                            },
                        )
                    },
                    modifier = Modifier.testTag("monitor-kpi-replay"),
                    leading = {
                        val isWindowResizing = LocalIsWindowResizing.current
                        PulsingDot(
                            color = StatusColors.Info,
                            size = 5.5.dp,
                            pulsing = replayCount > 0 && allowRecordingPulse && !isWindowResizing,
                        )
                    },
                )
            }
        }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MonitorToolbarPill(
                selected = false,
                filter = false,
                label = if (attentionCount == 0) ms.attentionIdleLabel else ms.attentionCountLabel(attentionCount),
                textColorOverride = if (attentionCount > 0) AppleColors.WarningText else null,
                onClick = onAttentionClick,
                modifier = Modifier
                    .focusRequester(attentionFocus)
                    .testTag("monitor-attention"),
                leading = {
                    Box(
                        Modifier
                            .size(5.5.dp)
                            .clip(CircleShape)
                            .background(if (attentionCount > 0) StatusColors.Queued else AppleColors.SystemGreen),
                    )
                },
            )
            AppSearchField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = ms.searchPlaceholder,
                modifier = Modifier.weight(1f),
            )
            CompactViewSelector(viewMode, onViewChange)
        }
    }) { children, constraints ->
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val gapPx = 12.dp.roundToPx()
        val minToolsPx = 342.dp.roundToPx()
        val maxToolsPx = 414.dp.roundToPx()
        val rowGapPx = 8.dp.roundToPx()
        val p = if (wide) drawerProgressProvider().coerceIn(0f, 1f) else 0f
        val slotPx = if (wide) drawerSlotWidth.roundToPx() else 0
        val reservedEndPx = (slotPx * p).roundToInt().coerceIn(0, slotPx)
        val closedWidth = width + reservedEndPx
        val openWidth = (closedWidth - slotPx).coerceAtLeast(0)

        val filters = children[0].measure(loose)
        val stackedClosed = (closedWidth - filters.width - gapPx) < minToolsPx
        val stackedOpen = (openWidth - filters.width - gapPx) < minToolsPx

        if (!wide || slotPx <= 0 || stackedClosed == stackedOpen || p <= 0.001f || p >= 0.999f) {
            val remaining = width - filters.width - gapPx
            val stacked = remaining < minToolsPx
            val toolsWidth = if (stacked) width else minOf(remaining, maxToolsPx)
            val tools = children[1].measure(loose.copy(minWidth = toolsWidth, maxWidth = toolsWidth))
            val height = if (stacked) filters.height + rowGapPx + tools.height else maxOf(filters.height, tools.height)
            layout(width, height) {
                filters.placeRelative(0, if (stacked) 0 else (height - filters.height) / 2)
                tools.placeRelative(width - tools.width, if (stacked) height - tools.height else (height - tools.height) / 2)
            }
        } else {
            // 在 0..0.55 区间内完成栏高从单行到双行的完整展开，确保 tools 淡入阶段（p >= 0.55）零外溢、零压边。
            val heightT = (p / 0.55f).coerceIn(0f, 1f)
            if (p <= 0.30f) {
                val outT = (p / 0.30f).coerceIn(0f, 1f)
                val toolsMinW = minOf(200.dp.roundToPx(), width)
                val toolsWidth = minOf((width - filters.width - gapPx).coerceAtLeast(0), maxToolsPx)
                    .coerceAtLeast(toolsMinW)
                val tools = children[1].measure(loose.copy(minWidth = toolsWidth, maxWidth = toolsWidth))
                val height0 = maxOf(filters.height, tools.height)
                val height1 = filters.height + rowGapPx + tools.height
                val height = (height0 + (height1 - height0) * heightT).roundToInt()
                val shiftY = 4.dp.toPx() * outT
                layout(width, height) {
                    filters.placeRelative(0, (height0 - filters.height) / 2)
                    tools.placeRelativeWithLayer(
                        x = width - tools.width,
                        y = (height0 - tools.height) / 2,
                    ) {
                        alpha = 1f - outT
                        translationY = shiftY
                    }
                }
            } else if (p < 0.55f) {
                val tools = children[1].measure(loose.copy(minWidth = width, maxWidth = width))
                val height0 = maxOf(filters.height, tools.height)
                val height1 = filters.height + rowGapPx + tools.height
                val height = (height0 + (height1 - height0) * heightT).roundToInt()
                layout(width, height) {
                    filters.placeRelative(0, ((height0 - filters.height) / 2).coerceAtLeast(0))
                    tools.placeRelativeWithLayer(
                        x = 0,
                        y = (height - tools.height).coerceAtLeast(filters.height),
                    ) {
                        alpha = 0f
                    }
                }
            } else {
                val inT = ((p - 0.55f) / 0.40f).coerceIn(0f, 1f)
                val tools = children[1].measure(loose.copy(minWidth = width, maxWidth = width))
                val height0 = maxOf(filters.height, tools.height)
                val height1 = filters.height + rowGapPx + tools.height
                val height = height1
                val toolsY = (height - tools.height).coerceAtLeast(filters.height + rowGapPx)
                val shiftY = -4.dp.toPx() * (1f - inT)
                layout(width, height) {
                    filters.placeRelative(0, ((height0 - filters.height) / 2 * (1f - inT)).roundToInt())
                    tools.placeRelativeWithLayer(
                        x = 0,
                        y = toolsY,
                    ) {
                        alpha = inT
                        translationY = shiftY
                    }
                }
            }
        }
    }
}

@Composable
private fun MonitorToolbarPill(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = AppleColors.Accent,
    accentBg: Color = AppleColors.AccentSoft,
    textColorOverride: Color? = null,
    filter: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }

    val bg by animateColorAsState(
        targetValue = if (selected) accentBg else Color.Transparent,
        animationSpec = AppMotion.quickTween(),
        label = "monitor_pill_bg",
    )
    val border by animateColorAsState(
        targetValue = when {
            focused -> AppleColors.Accent.copy(alpha = 0.65f)
            selected -> accentColor.copy(alpha = 0.42f)
            else -> Color.Transparent
        },
        animationSpec = AppMotion.quickTween(),
        label = "monitor_pill_border",
    )
    val textColor by animateColorAsState(
        targetValue = when {
            textColorOverride != null -> textColorOverride
            selected -> accentColor
            hovered -> AppleColors.LabelPrimary
            else -> AppleColors.LabelSecondary
        },
        animationSpec = AppMotion.quickTween(),
        label = "monitor_pill_text",
    )

    Row(
        modifier = modifier
            .height(32.dp)
            .onFocusChanged { focused = it.isFocused }
            .desktopFluidScale(
                interaction,
                hoverScale = 1.05f,
                pressScale = 0.96f,
                dockScaleCap = 1.065f,
            )
            .clip(AppDimens.RadiusControl)
            .background(bg)
            .cursorRevealGlass(
                shape = AppDimens.RadiusControl,
                tintColor = if (selected) accentColor else null,
                fillPeakAlpha = if (AppleColors.isDark) 0.12f else 0.068f,
                borderPeakAlpha = if (AppleColors.isDark) 0.56f else 0.40f,
                minRadiusDp = 42.dp,
                maxRadiusDp = 74.dp,
                radiusFactor = 0.56f,
            )
            .border(if (focused) 1.5.dp else 0.8.dp, border, AppDimens.RadiusControl)
            .semantics { if (filter) this.selected = selected }
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = if (filter) Role.Tab else Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (leading != null) {
            leading()
        }
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            style = TabularNumberStyle,
            color = textColor,
            maxLines = 1,
            softWrap = false,
        )
    }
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
    add(MonitorRoomAction.OpenInMultiView)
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
            add(MonitorRoomAction.SplitSegment)
            add(MonitorRoomAction.Mark)
            add(MonitorRoomAction.Stop)
        }
        row.uiStatus == MonitorUiStatus.ReplayBuffering -> add(MonitorRoomAction.StopReplay)
        row.uiStatus == MonitorUiStatus.Skipped -> {
            add(MonitorRoomAction.CancelSkip)
            add(MonitorRoomAction.Start)
            if (row.canStartReplay(replaySession)) add(MonitorRoomAction.StartReplay)
        }
        else -> {
            add(MonitorRoomAction.Start)
            if (row.canStartReplay(replaySession)) add(MonitorRoomAction.StartReplay)
        }
    }
    if (row.streamer.liveMode != LiveTriggerMode.WATCH_ONLY &&
        row.uiStatus != MonitorUiStatus.Skipped &&
        (row.activeRecording || row.activeReplay ||
            row.uiStatus == MonitorUiStatus.Recording ||
            row.uiStatus == MonitorUiStatus.ReplayBuffering ||
            row.uiStatus == MonitorUiStatus.Queued)
    ) {
        add(MonitorRoomAction.SkipLive)
    }
    if (replaySession?.phase == ReplayPhase.BUFFERING || isReplayPinned) add(MonitorRoomAction.ToggleReplayPin)
    addAll(monitorLiveModeActions(row.streamer))
    add(MonitorRoomAction.Edit)
    add(MonitorRoomAction.Remove)
}

internal fun canForwardCaptureReplay(replaySession: ReplaySession): Boolean =
    replaySession.phase == ReplayPhase.BUFFERING && !replaySession.manualCapturing

internal fun monitorActionLabel(
    action: MonitorRoomAction,
    replaySession: ReplaySession?,
    isReplayPinned: Boolean,
    ms: MonitorStrings = monitorStringsFor(AppLanguage.ZH_CN),
): String = when (action) {
    MonitorRoomAction.SaveReplay -> replaySession?.let {
        ms.replaySaveRecentLabel(formatLocalizedReplayDuration(it.targetWindowSeconds, ms))
    } ?: action.localizedLabel(ms)
    MonitorRoomAction.ToggleReplayPin -> if (isReplayPinned) ms.roomActionUnpinReplay else ms.roomActionPinReplay
    else -> action.localizedLabel(ms)
}

@Composable
private fun LiveCardSplitButton(
    pending: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ms = LocalAppStrings.current.monitor
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pillShape = RoundedCornerShape(8.dp)
    val ink = if (pending) AppleColors.Accent else AppleColors.LabelPrimary
    val bg by animateColorAsState(
        targetValue = when {
            pending -> AppleColors.AccentSoft
            hovered -> AppleColors.AccentSoft
            else -> AppleColors.CardBackground.copy(alpha = 0.92f)
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "card_split_bg",
    )
    val border by animateColorAsState(
        targetValue = when {
            pending -> AppleColors.Accent.copy(alpha = 0.72f)
            hovered -> AppleColors.Accent
            else -> AppleColors.HairlineBorder
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "card_split_border",
    )
    AppTooltip(if (pending) ms.splitSegmentPendingLabel else ms.splitSegmentTooltip) {
        Box(
            modifier = modifier
                .size(24.dp)
                .semantics {
                    contentDescription = if (pending) ms.splitSegmentPendingLabel else ms.roomActionSplitSegment
                }
                .desktopFluidScale(interaction, enabled = !pending, hoverScale = 1.14f, pressScale = 0.92f)
                .clip(pillShape)
                .background(bg)
                .border(0.8.dp, border, pillShape)
                .hoverable(interaction)
                .then(if (pending) Modifier else Modifier.pointerHoverIcon(PointerIcon.Hand))
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = !pending,
                    role = Role.Button,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (pending) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 1.6.dp,
                    color = AppleColors.Accent,
                )
            } else {
                Icon(
                    imageVector = Icons.Default.ContentCut,
                    contentDescription = ms.roomActionSplitSegment,
                    tint = if (hovered) AppleColors.Accent else ink,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
    }
}

@Composable
private fun LiveCardMarkPill(
    markerCount: Int,
    allowMotion: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ms = LocalAppStrings.current.monitor
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var donePulseNonce by remember { mutableIntStateOf(0) }
    var showDoneFeedback by remember { mutableStateOf(false) }
    if (allowMotion) {
        LaunchedEffect(donePulseNonce) {
            if (donePulseNonce > 0) {
                showDoneFeedback = true
                delay(600L)
                showDoneFeedback = false
            }
        }
    } else if (showDoneFeedback) {
        showDoneFeedback = false
    }
    val pillShape = RoundedCornerShape(8.dp)
    val accentInk = if (showDoneFeedback) AppleColors.SuccessText else AppleColors.Accent
    val bg by animateColorAsState(
        targetValue = when {
            showDoneFeedback -> AppleColors.AccentSoft
            hovered -> AppleColors.AccentSoft
            else -> AppleColors.CardBackground.copy(alpha = 0.92f)
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "card_mark_bg",
    )
    val border by animateColorAsState(
        targetValue = when {
            showDoneFeedback -> AppleColors.SystemGreen.copy(alpha = 0.65f)
            hovered -> AppleColors.Accent
            else -> AppleColors.Accent.copy(alpha = 0.48f)
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "card_mark_border",
    )
    val pillLabel = when {
        showDoneFeedback -> ms.markPillDone
        markerCount > 0 -> ms.markPillCount(markerCount)
        else -> ms.markPillLabel
    }
    AppTooltip(ms.markPillTooltip) {
        Row(
            modifier = modifier
                .height(24.dp)
                .desktopFluidScale(interaction, hoverScale = 1.08f, pressScale = 0.93f)
                .clip(pillShape)
                .background(bg)
                .border(0.8.dp, border, pillShape)
                .hoverable(interaction)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = {
                        if (allowMotion) donePulseNonce++
                        onClick()
                    },
                )
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = if (showDoneFeedback) Icons.Default.Check else Icons.Default.BookmarkAdd,
                contentDescription = if (showDoneFeedback) ms.markPillDone else ms.markPillLabel,
                tint = accentInk,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = pillLabel,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                style = TabularNumberStyle,
                color = accentInk,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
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
        Text(
            text = label,
            style = TabularNumberStyle,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    when {
        ghost -> DesktopGhostButton(onClick = onClick, modifier = buttonModifier, danger = danger, contentPadding = padding, content = labelText)
        tonal -> DesktopTonalButton(onClick = onClick, modifier = buttonModifier, danger = danger, contentPadding = padding, content = labelText)
        else -> DesktopSecondaryButton(onClick = onClick, modifier = buttonModifier, danger = danger, contentPadding = padding, content = labelText)
    }
}

internal data class MonitorTelemetry(val duration: String?, val bitrate: String?, val size: String?, val connectionMessage: String?)

internal fun monitorTelemetry(
    session: RecordingSession?,
    ms: MonitorStrings = monitorStringsFor(AppLanguage.ZH_CN),
): MonitorTelemetry {
    val stats = session?.stats
    if (session == null || stats == null) return MonitorTelemetry(null, null, null, null)
    if (session.phase == Phase.PREPARING && stats.outputDurationMillis <= 0L) {
        return MonitorTelemetry(null, null, null, ms.telemetryConnecting)
    }
    if (session.phase == Phase.RECORDING && stats.reconnecting) {
        return MonitorTelemetry(
            Format.formatClock(stats.outputDurationMillis),
            null,
            stats.bytesTotal.takeIf { it > 0L }?.let(Format::formatBytes),
            ms.telemetryReconnecting(stats.reconnectAttempt.coerceAtLeast(1)),
        )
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
    val isInheritedDefault: Boolean = false,
)

internal fun streamerBadgesOf(
    streamer: Streamer,
    includeLiveMode: Boolean = true,
    ms: MonitorStrings = monitorStringsFor(AppLanguage.ZH_CN),
): List<StreamerBadge> = buildList {
    if (streamer.keepForever) {
        add(StreamerBadge(ms.badgeKeepForever, active = true, isProtected = true))
    }
    if (includeLiveMode) {
        val badge = when {
            streamer.isInstantReplay -> StreamerBadge(streamer.liveMode.localizedTitle(ms), active = true)
            streamer.autoRecord -> StreamerBadge(ms.badgeAutoRecord, active = true)
            else -> StreamerBadge(ms.badgeWatchOnly)
        }
        add(badge)
    }

    when (streamer.segmentMinutes) {
        SEGMENT_INHERIT -> add(StreamerBadge(ms.badgeSegInherit, active = false, isInheritedDefault = true))
        SEGMENT_NEVER -> add(StreamerBadge(ms.badgeSegNever, active = false))
        else -> add(StreamerBadge(ms.badgeSegMinutes(streamer.segmentMinutes), active = false))
    }

    when (streamer.recordDanmaku) {
        DANMAKU_ON -> add(StreamerBadge(ms.badgeDanmakuOn, active = true))
        DANMAKU_OFF -> add(StreamerBadge(ms.badgeDanmakuOff, active = false))
        else -> add(StreamerBadge(ms.badgeDanmakuInherit, active = false, isInheritedDefault = true))
    }

    if (streamer.recordDanmakuGift == SWITCH_OFF) {
        add(StreamerBadge(ms.badgeGiftOff, active = false))
    } else if (streamer.recordDanmakuGift == SWITCH_ON) {
        add(StreamerBadge(ms.badgeGiftOn, active = true))
    }

    if (streamer.recordDanmakuSuperChat == SWITCH_OFF) {
        add(StreamerBadge(ms.badgeScOff, active = false))
    } else if (streamer.recordDanmakuSuperChat == SWITCH_ON) {
        add(StreamerBadge(ms.badgeScOn, active = true))
    }

    if (streamer.autoConvertToMp4 == SWITCH_ON) {
        add(StreamerBadge(ms.badgeAutoMp4On, active = true))
    } else if (streamer.autoConvertToMp4 == SWITCH_OFF) {
        add(StreamerBadge(ms.badgeAutoMp4Off, active = false))
    }
}

/** Keep every user override visible without repeating inherited defaults. */
internal fun compactDisplayBadgesOf(
    streamer: Streamer,
    includeLiveMode: Boolean = true,
    ms: MonitorStrings = monitorStringsFor(AppLanguage.ZH_CN),
): List<StreamerBadge> {
    val allDefault = streamer.autoRecord && !streamer.isInstantReplay &&
        !streamer.keepForever &&
        streamer.segmentMinutes == SEGMENT_INHERIT &&
        streamer.recordDanmaku == DANMAKU_INHERIT &&
        streamer.recordDanmakuGift == INHERIT_SWITCH &&
        streamer.recordDanmakuSuperChat == INHERIT_SWITCH &&
        streamer.autoConvertToMp4 == INHERIT_SWITCH
    if (allDefault) {
        return if (includeLiveMode) listOf(StreamerBadge(ms.badgeAllDefault, active = true)) else emptyList()
    }
    return streamerBadgesOf(streamer, includeLiveMode, ms).filter { !it.isInheritedDefault }
}
