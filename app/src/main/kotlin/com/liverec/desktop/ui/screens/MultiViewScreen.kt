package com.liverec.desktop.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.ViewSidebar
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.danmaku.DanmakuClients
import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.LiveTriggerMode
import com.liverec.desktop.data.MarkerSource
import com.liverec.desktop.data.MultiViewLayout
import com.liverec.desktop.data.MultiViewQualityPreset
import com.liverec.desktop.data.MultiViewScaleMode
import com.liverec.desktop.data.MultiViewScenePreset
import com.liverec.desktop.data.MultiViewTileVisualTransform
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.editing.EditingStorage
import com.liverec.desktop.editing.importExternalMedia
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.monitor.RoomStatus
import com.liverec.desktop.multiview.MultiViewAssignAction
import com.liverec.desktop.multiview.MultiViewClearSnapshot
import com.liverec.desktop.multiview.MultiViewController
import com.liverec.desktop.multiview.MultiViewSnapshot
import com.liverec.desktop.multiview.MultiViewStreamHealth
import com.liverec.desktop.multiview.MultiViewTilePhase
import com.liverec.desktop.multiview.MultiViewTileSnapshot
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.webUrlOf
import com.liverec.desktop.player.ManagedSkiaFrame
import com.liverec.desktop.player.drawManagedSkiaFrame
import com.liverec.desktop.recorder.LiveFlvRelayHub
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.recorder.RecordingSession
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.recorder.RoomOverrides
import com.liverec.desktop.recorder.SplitSegmentOutcome
import com.liverec.desktop.recorder.SplitSegmentRequestStatus
import com.liverec.desktop.replay.ReplayController
import com.liverec.desktop.replay.ReplayPhase
import com.liverec.desktop.replay.ReplaySaveEvent
import com.liverec.desktop.replay.ReplaySession
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.editing.DanmakuControlPopover
import com.liverec.desktop.ui.guide.GuideAnchorId
import com.liverec.desktop.ui.guide.guideAnchor
import com.liverec.desktop.ui.player.PlaybackRequest
import com.liverec.desktop.ui.roomLabelsOf
import com.liverec.desktop.ui.components.*
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.PlatformBrand
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun MultiViewScreen(
    isPopoutWindow: Boolean = false,
    isPipWindow: Boolean = false,
    hostVisible: Boolean = true,
    isFullscreen: Boolean = false,
    onToggleFullscreen: (() -> Unit)? = null,
    onDockToMain: () -> Unit = { MultiViewController.setPoppedOut(false) },
    onRequestPlay: ((PlaybackRequest) -> Unit)? = null,
    onOpenEditor: ((String) -> Unit)? = null,
) {
    val language = LocalAppLanguage.current
    val mvState by MultiViewController.state.collectAsState()
    val streamersFlow: kotlinx.coroutines.flow.StateFlow<List<Streamer>> = remember(multiViewTestStreamersOverride) {
        multiViewTestStreamersOverride ?: multiViewStreamersFlow()
    }
    val statusesFlow: kotlinx.coroutines.flow.StateFlow<Map<String, RoomStatus>> = remember(multiViewTestStatusesOverride) {
        multiViewTestStatusesOverride ?: MonitorHost.statuses
    }
    val streamers by streamersFlow.collectAsState()
    val statuses by statusesFlow.collectAsState()
    // 根部彻底脱离 4Hz 码率刷新：仅订阅相变/重连/切段标志的去重摘要，常规录制期间监控室零全树重组
    val recSummaryByKey by remember {
        RecordingController.sessions
            .map { list ->
                list.associate {
                    it.key to TileRecSummary(
                        sessionKey = it.key,
                        phase = it.phase,
                        reconnecting = it.stats.reconnecting,
                        splitPending = it.splitPending,
                    )
                }
            }
            .distinctUntilChanged()
    }.collectAsState(initial = emptyMap())
    val replaySummaryByKey by remember {
        ReplayController.sessions
            .map { list ->
                list.associate {
                    it.key to TileReplaySummary(
                        sessionKey = it.key,
                        phase = it.phase,
                        manualCapturing = it.manualCapturing,
                        surgeCapturing = it.surgeCapturing,
                    )
                }
            }
            .distinctUntilChanged()
    }.collectAsState(initial = emptyMap())
    val directory by RoomDirectory.entries.collectAsState()
    val danmakuStyle by remember {
        runCatching {
            MonitorHost.store.config.map { it.danmakuStyle }.distinctUntilChanged()
        }.getOrNull() ?: MutableStateFlow(DanmakuStyleConfig())
    }.collectAsState(initial = MonitorHost.currentConfigOrNull()?.danmakuStyle ?: DanmakuStyleConfig())
    val globalDanmakuFilter by remember {
        runCatching {
            MonitorHost.store.config.map { it.danmakuFilter }.distinctUntilChanged()
        }.getOrNull() ?: MutableStateFlow(DanmakuFilterConfig())
    }.collectAsState(initial = MonitorHost.currentConfigOrNull()?.danmakuFilter ?: DanmakuFilterConfig())
    // 监控室播放期间保持抽屉/选人迷你卡片为轻量静止态，避免 180Hz 离屏 saveLayer 与视频上传争抢渲染线程
    val allowMotion = false
    val scope = rememberCoroutineScope()

    val modalBlurTracker = LocalModalBlurTracker.current
    var drawerOpen by remember { mutableStateOf(false) }
    var drawerTab by remember { mutableStateOf(0) }
    var pickerSlotIndex by remember { mutableStateOf<Int?>(null) }
    var showSaveSceneDialog by remember { mutableStateOf(false) }
    var showShortcutsDialog by remember { mutableStateOf(false) }
    var showGlobalHotkeysDialog by remember { mutableStateOf(false) }
    var danmakuPopoverOpen by remember { mutableStateOf(false) }
    var markerDialogTarget by remember { mutableStateOf<QuickMarkerDialogTarget?>(null) }
    var scenesMenuOpen by remember { mutableStateOf(false) }
    var autoMenuOpen by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<FeedbackMessage?>(null) }
    val baseDanmakuStyle = mvState.danmakuStyleOverride ?: danmakuStyle
    val effectiveDanmakuDisplayMode = mvState.danmakuDisplayModeOverride ?: baseDanmakuStyle.displayMode
    val roomDanmakuStyle = remember(baseDanmakuStyle, effectiveDanmakuDisplayMode) {
        if (baseDanmakuStyle.displayMode == effectiveDanmakuDisplayMode) {
            baseDanmakuStyle
        } else {
            baseDanmakuStyle.copy(displayMode = effectiveDanmakuDisplayMode)
        }
    }
    val roomDanmakuFilter = remember(globalDanmakuFilter, mvState.danmakuFilterOverride) {
        mvState.danmakuFilterOverride ?: globalDanmakuFilter
    }
    val onToggleDanmakuDisplayMode: () -> Unit = {
        val nextMode = if (effectiveDanmakuDisplayMode == DanmakuDisplayMode.CHAT_STREAM) {
            DanmakuDisplayMode.SCROLLING
        } else {
            DanmakuDisplayMode.CHAT_STREAM
        }
        // 监控室独立切换弹幕模式，不再反向篡改主播放器与录播压制的全局默认模式
        MultiViewController.setDanmakuDisplayModeOverride(nextMode)
        val modeLabel = if (nextMode == DanmakuDisplayMode.CHAT_STREAM) {
            I18nCatalog.tr(language, "右侧聊天流")
        } else {
            I18nCatalog.tr(language, "传统滚动")
        }
        feedback = FeedbackMessage(
            DesktopFeedbackTone.Info,
            I18nCatalog.format(language, "监控室弹幕模式已切换：{0}", modeLabel),
        )
    }
    var pendingClipBanner by remember { mutableStateOf<MultiViewClipBanner?>(null) }
    var pendingClearUndo by remember { mutableStateOf<MultiViewClearSnapshot?>(null) }
    var snapshotFlashSlot by remember { mutableStateOf<Int?>(null) }
    var fullscreenBarRevealed by remember { mutableStateOf(false) }
    var pointerInTopTrigger by remember { mutableStateOf(false) }
    var pointerInTopBar by remember { mutableStateOf(false) }
    val rootFocusRequester = remember { FocusRequester() }

    LaunchedEffect(snapshotFlashSlot) {
        if (snapshotFlashSlot != null) {
            delay(150L)
            snapshotFlashSlot = null
        }
    }

    LaunchedEffect(pendingClipBanner) {
        if (pendingClipBanner != null) {
            delay(10_000L)
            pendingClipBanner = null
        }
    }

    LaunchedEffect(pendingClearUndo) {
        if (pendingClearUndo != null) {
            delay(4_000L)
            pendingClearUndo = null
        }
    }

    // 鼠标拖拽换格 & 从右侧抽屉拖放上墙状态
    val slotBounds = remember { mutableStateMapOf<Int, Rect>() }
    var draggingFromSlot by remember { mutableStateOf<Int?>(null) }
    var draggingDrawerStreamer by remember { mutableStateOf<Pair<Streamer, String>?>(null) }
    var drawerDragPointerPos by remember { mutableStateOf<Offset?>(null) }
    var dragHoverSlot by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(mvState.layout, mvState.focusedSlotIndex) {
        draggingFromSlot = null
        draggingDrawerStreamer = null
        drawerDragPointerPos = null
        dragHoverSlot = null
    }

    // 真全屏或画中画状态切换时重置顶栏展开与悬停标志，杜绝重进全屏顶栏卡死或 PiP 隐藏弹幕浮层锁死快捷键
    LaunchedEffect(isFullscreen, isPipWindow) {
        fullscreenBarRevealed = false
        pointerInTopTrigger = false
        pointerInTopBar = false
        scenesMenuOpen = false
        autoMenuOpen = false
        if (isPipWindow) {
            danmakuPopoverOpen = false
        }
    }
    val holdTopBarOpen = scenesMenuOpen || autoMenuOpen || danmakuPopoverOpen || showSaveSceneDialog || showShortcutsDialog || showGlobalHotkeysDialog || markerDialogTarget != null || pickerSlotIndex != null
    LaunchedEffect(isFullscreen, pointerInTopTrigger, pointerInTopBar, holdTopBarOpen) {
        if (!isFullscreen) {
            fullscreenBarRevealed = false
        } else if (pointerInTopTrigger || pointerInTopBar || holdTopBarOpen) {
            fullscreenBarRevealed = true
        } else {
            delay(320L)
            fullscreenBarRevealed = false
        }
    }

    // 滚轮音量瞬态浮层（slotIndex to percent）
    var wheelVolumeHud by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(wheelVolumeHud) {
        if (wheelVolumeHud != null) {
            delay(1_000L)
            wheelVolumeHud = null
        }
    }

    if (!isPopoutWindow && !isPipWindow) {
        LaunchedEffect(hostVisible) {
            MultiViewController.setScreenVisible(hostVisible)
        }
        DisposableEffect(Unit) {
            onDispose { MultiViewController.setScreenVisible(false) }
        }
    } else {
        LaunchedEffect(Unit) { MultiViewController.ensureStarted() }
        LaunchedEffect(Unit) {
            ReplayController.saveEvents.collect { event ->
                when (event) {
                    is ReplaySaveEvent.Saved -> {
                        val onWall = MultiViewController.state.value.tiles.any { t ->
                            val sid = t.streamerId ?: return@any false
                            event.streamerId != null && sid == event.streamerId
                        }
                        // 在墙主播已由底部 MultiViewClipActionBar 展示完整操作条，避免重复弹出双通知
                        if (!onWall) {
                            feedback = FeedbackMessage(
                                DesktopFeedbackTone.Success,
                                I18nCatalog.format(
                                    language,
                                    "{0} · 最近 {1} · {2}{3}",
                                    event.label,
                                    Format.formatDuration(event.durationMillis, language),
                                    Format.formatBytes(event.sizeBytes),
                                    "",
                                ),
                            )
                        }
                    }
                    is ReplaySaveEvent.Failed -> {
                        feedback = FeedbackMessage(DesktopFeedbackTone.Error, event.reason)
                    }
                }
            }
        }
    }

    // 推转拉统一 VSync 采样泵：去除 12ms 全局跨格延迟门控，新帧直接对齐下一次屏幕 VSync（180Hz 下抖动 <= 2.8ms），
    // 多格同时到帧自动合批为单次渲染，无新帧时挂起零空转。
    val shouldPumpFrames = hostVisible && mvState.active && (isPopoutWindow || isPipWindow || (!mvState.poppedOut && !mvState.pipMode))
    LaunchedEffect(shouldPumpFrames) {
        if (!shouldPumpFrames) return@LaunchedEffect
        val registration = MultiViewController.registerUiFramePump()
        try {
            while (isActive) {
                if (!MultiViewController.hasPendingMediaUpdates()) {
                    MultiViewController.awaitFrameSignal()
                }
                withFrameNanos {
                    MultiViewController.syncStagedMediaToUi()
                }
            }
        } finally {
            registration.close()
        }
    }

    LaunchedEffect(
        mvState.focusedSlotIndex,
        isFullscreen,
        drawerOpen,
        pickerSlotIndex,
        showSaveSceneDialog,
        showShortcutsDialog,
        showGlobalHotkeysDialog,
        danmakuPopoverOpen,
        markerDialogTarget,
        hostVisible,
    ) {
        if (hostVisible && !drawerOpen && pickerSlotIndex == null && !showSaveSceneDialog && !showShortcutsDialog && !showGlobalHotkeysDialog && !danmakuPopoverOpen && markerDialogTarget == null) {
            runCatching { rootFocusRequester.requestFocus() }
        }
    }

    val streamerById = remember(streamers) { streamers.associateBy { it.id } }
    val wallSessionKeys = remember(mvState.tiles, streamerById) {
        buildSet {
            mvState.tiles.forEach { t ->
                val st = t.streamerId?.let { streamerById[it] } ?: return@forEach
                add(st.sessionKey)
                add(st.legacyMonitorSessionKey)
            }
        }
    }
    val liveStateByStreamerId = remember(streamers, recSummaryByKey, replaySummaryByKey) {
        streamers.associate { s ->
            val rec = recSummaryByKey[s.sessionKey] ?: recSummaryByKey[s.legacyMonitorSessionKey]
            val rep = replaySummaryByKey[s.sessionKey] ?: replaySummaryByKey[s.legacyMonitorSessionKey]
            s.id to MiniPassLiveState(
                recPhase = rec?.phase,
                recReconnecting = rec?.reconnecting == true,
                replayPhase = rep?.phase,
                replayManualCapturing = rep?.manualCapturing == true,
            )
        }
    }

    val liveCount = remember(streamers, statuses, liveStateByStreamerId) {
        streamers.count { s ->
            liveStateByStreamerId[s.id]?.isLiveActive == true || isMonitorLivePhase(statuses[s.id]?.phase)
        }
    }

    fun findRecSummary(s: Streamer): TileRecSummary? =
        recSummaryByKey[s.sessionKey] ?: recSummaryByKey[s.legacyMonitorSessionKey]

    fun findReplaySummary(s: Streamer): TileReplaySummary? =
        replaySummaryByKey[s.sessionKey] ?: replaySummaryByKey[s.legacyMonitorSessionKey]

    fun findRecSession(s: Streamer): RecordingSession? =
        RecordingController.sessions.value.firstOrNull {
            it.key == s.sessionKey || it.key == s.legacyMonitorSessionKey
        }

    fun findReplaySession(s: Streamer): ReplaySession? =
        ReplayController.sessions.value.firstOrNull {
            it.key == s.sessionKey || it.key == s.legacyMonitorSessionKey
        }

    fun displayNameOf(s: Streamer): String =
        roomLabelsOf(s.platform.key, s.roomId, s.recordName, directory).main

    fun toggleRecord(s: Streamer) {
        val label = displayNameOf(s)
        val activeRec = findRecSession(s)
        if (activeRec != null && activeRec.phase != Phase.IDLE) {
            if (s.liveMode == LiveTriggerMode.FULL_RECORD) {
                MonitorHost.skipCurrentLive(s.id)
                feedback = FeedbackMessage(
                    DesktopFeedbackTone.Info,
                    I18nCatalog.format(language, "已停止并跳过本场：{0}（下次开播自动录）", label),
                )
            } else {
                RecordingController.stop(s.sessionKey)
                RecordingController.stop(s.legacyMonitorSessionKey)
                feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.format(language, "已停止录制：{0}", label))
            }
            return
        }
        val activeReplay = findReplaySession(s)
        if (activeReplay != null || statuses[s.id]?.phase == MonitorPhase.REPLAY_BUFFERING) {
            feedback = FeedbackMessage(
                DesktopFeedbackTone.Warning,
                I18nCatalog.tr(language, "该主播正在即时回放缓冲中，请先停止回放缓冲再开启完整录制"),
            )
            return
        }
        val started = RecordingController.start(
            platform = s.platform,
            roomInput = s.roomId,
            key = s.sessionKey,
            streamerId = s.id,
            displayName = s.recordName,
            quality = s.quality,
            perRoomSegmentMinutes = s.segmentMinutes,
            perRoomRecordDanmaku = s.recordDanmaku,
            overrides = RoomOverrides.of(s),
        )
        if (started) {
            MonitorHost.cancelSkipCurrentLive(s.id, triggerCheck = false)
            feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.format(language, "已启动录制：{0}", label))
        }
    }

    fun submitSingleLiveMarker(s: Streamer, label: String?) {
        val session = findRecSession(s)
        if (session == null || session.phase != Phase.RECORDING) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(language, "当前未在录制中，无法打点"))
            return
        }
        val deferred = RecordingController.submitAddLiveMarker(session, label = label, source = MarkerSource.LIVE)
        if (deferred == null) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(language, "录制刚启动，请稍候再打点"))
            return
        }
        scope.launch {
            val result = runCatching { deferred.await() }.getOrNull()
            feedback = if (result != null) {
                val tagSuffix = label?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                FeedbackMessage(
                    DesktopFeedbackTone.Success,
                    I18nCatalog.format(language, "已记录高能打点：{0}", Format.formatClock(result.marker.positionMillis) + tagSuffix),
                )
            } else {
                FeedbackMessage(
                    DesktopFeedbackTone.Warning,
                    I18nCatalog.tr(language, "打点未成功，请稍后重试"),
                )
            }
        }
    }

    fun addLiveMarker(s: Streamer) {
        val session = findRecSession(s)
        if (session == null || session.phase != Phase.RECORDING) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(language, "当前未在录制中，无法打点"))
            return
        }
        markerDialogTarget = QuickMarkerDialogTarget(
            streamer = s,
            title = displayNameOf(s),
            isWallSync = false,
            wallRecCount = 1,
        )
    }

    fun activeWallRecordingSessions(): List<RecordingSession> {
        val wallStreamers = mvState.tiles.mapNotNull { it.streamerId?.let { id -> streamerById[id] } }.distinctBy { it.id }
        return wallStreamers.mapNotNull { st ->
            findRecSession(st)?.takeIf { it.phase == Phase.RECORDING }
        }.distinctBy { it.key }
    }

    fun openWallSyncMarkerDialog() {
        val recs = activeWallRecordingSessions()
        if (recs.isEmpty()) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(language, "当前监控墙没有正在录制中的主播"))
            return
        }
        markerDialogTarget = QuickMarkerDialogTarget(
            streamer = null,
            title = "",
            isWallSync = true,
            wallRecCount = recs.size,
        )
    }

    fun submitWallSyncMarker(label: String?) {
        val recs = activeWallRecordingSessions()
        if (recs.isEmpty()) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(language, "当前监控墙没有正在录制中的主播"))
            return
        }
        val deferreds = recs.mapNotNull { RecordingController.submitAddLiveMarker(it, label = label, source = MarkerSource.LIVE) }
        if (deferreds.isEmpty()) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(language, "录制刚启动，请稍候再同步打点"))
            return
        }
        scope.launch {
            var okCount = 0
            for (d in deferreds) {
                if (runCatching { d.await() }.getOrNull() != null) okCount++
            }
            val tagText = label?.takeIf { it.isNotBlank() }?.let { "「$it」" }.orEmpty()
            feedback = if (okCount > 0) {
                FeedbackMessage(
                    DesktopFeedbackTone.Success,
                    I18nCatalog.format(language, "已为 {0} 路录制同步写入高能打点{1}", okCount, tagText),
                )
            } else {
                FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(language, "同步打点未成功，请稍后重试"))
            }
        }
    }

    fun splitAllWallSegments() {
        val recs = activeWallRecordingSessions()
        if (recs.isEmpty()) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(language, "当前监控墙没有正在录制中的主播"))
            return
        }
        var queued = 0
        for (rec in recs) {
            val res = RecordingController.submitSplitSegment(rec)
            if (res.status == SplitSegmentRequestStatus.QUEUED) queued++
        }
        feedback = if (queued > 0) {
            FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.format(language, "已向 {0} 路录制同步请求不断流切分段…", queued))
        } else {
            FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(language, "当前录制均在等待切段或暂无可切数据"))
        }
    }

    fun saveAllWallReplays() {
        val wallStreamers = mvState.tiles.mapNotNull { it.streamerId?.let { id -> streamerById[id] } }.distinctBy { it.id }
        val replays = wallStreamers.mapNotNull { st ->
            findReplaySession(st)?.takeIf { it.phase == ReplayPhase.BUFFERING }
        }.distinctBy { it.key }
        if (replays.isEmpty()) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(language, "当前监控墙没有开启即时回放缓冲的主播"))
            return
        }
        replays.forEach { ReplayController.saveReplay(it.key, viaHotkey = false) }
        feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.format(language, "已向 {0} 路即时回放同步触发保存", replays.size))
    }

    fun openStreamInExternalPlayer(s: Streamer, tile: MultiViewTileSnapshot) {
        val title = displayNameOf(s)
        feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.format(language, "正在准备外部播放器直播流：{0}…", title))
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val cfg = MonitorHost.currentConfigOrNull()
                val localStream = LiveFlvRelayHub.resolveLocalStream(s.sessionKey, "${s.platform.name}:${s.roomId}")
                if (localStream != null && tile.streamQualityOverride == null) {
                    DesktopUtils.playStreamUrl(
                        url = localStream.url,
                        headers = emptyMap(),
                        title = title,
                        customPlayerPath = cfg?.customPlayerPath,
                    )
                } else {
                    runCatching {
                        val stream = Platforms.get(s.platform).resolveStream(s.roomId, tile.streamQualityOverride)
                        DesktopUtils.playStreamUrl(
                            url = stream.url,
                            headers = stream.headers,
                            title = title,
                            customPlayerPath = cfg?.customPlayerPath,
                        )
                    }.getOrElse { err ->
                        DesktopUtils.ExternalStreamLaunchResult(
                            launched = false,
                            playerName = null,
                            message = err.message ?: "解析直播流地址失败",
                        )
                    }
                }
            }
            feedback = FeedbackMessage(
                tone = if (result.launched) DesktopFeedbackTone.Success else DesktopFeedbackTone.Warning,
                text = result.message,
            )
        }
    }

    fun openClipInPlayer(banner: MultiViewClipBanner) {
        val play = onRequestPlay
        if (play != null) {
            play(
                PlaybackRequest(
                    files = listOf(banner.file),
                    sessionDir = banner.sessionDir,
                    title = banner.title,
                ),
            )
            pendingClipBanner = null
        } else {
            scope.launch(Dispatchers.IO) {
                val cfg = MonitorHost.currentConfigOrNull()
                DesktopUtils.playVideoWithDanmaku(
                    videoFile = banner.file,
                    assFile = banner.assFile?.takeIf { it.isFile && it.length() > 0L },
                    customPlayerPath = cfg?.customPlayerPath,
                    autoLoadDanmaku = cfg?.autoLoadDanmaku ?: true,
                )
            }
            pendingClipBanner = null
        }
    }

    fun openClipInExternalPlayer(banner: MultiViewClipBanner) {
        scope.launch(Dispatchers.IO) {
            val cfg = MonitorHost.currentConfigOrNull()
            DesktopUtils.playVideoWithDanmaku(
                videoFile = banner.file,
                assFile = banner.assFile?.takeIf { it.isFile && it.length() > 0L },
                customPlayerPath = cfg?.customPlayerPath,
                autoLoadDanmaku = cfg?.autoLoadDanmaku ?: true,
            )
        }
        pendingClipBanner = null
    }

    fun openClipInEditor(banner: MultiViewClipBanner) {
        val openEditor = onOpenEditor ?: return
        pendingClipBanner = null
        scope.launch {
            val projectId = withContext(Dispatchers.IO) {
                runCatching {
                    val now = System.currentTimeMillis()
                    val store = EditingStorage.projects()
                    val createdId = store.create(banner.title, now) ?: return@runCatching null
                    val existing = store.read(createdId) ?: ClipProject(name = banner.title, createdAtMillis = now, updatedAtMillis = now)
                    val durationMs = banner.durationMillis.coerceAtLeast(1_000L)
                    val clipSource = if (banner.preferSessionSource && banner.sessionDir != null) {
                        RecordingStorage.relativePathOf(RecordingStorage.root(), banner.sessionDir)
                            ?.let(ClipSource::session)
                    } else {
                        null
                    } ?: run {
                        val projectDir = store.dirOf(createdId)
                        val imported = importExternalMedia(projectDir, banner.file.name, now) {
                            runCatching { banner.file.inputStream() }.getOrNull()
                        } ?: return@runCatching null
                        ClipSource.file("media/${imported.name}")
                    }
                    val seg = ClipSegment.Video(
                        source = clipSource,
                        range = ClipRange(0L, durationMs),
                    )
                    val ok = store.write(
                        createdId,
                        existing.copy(segments = listOf(seg), updatedAtMillis = System.currentTimeMillis()),
                    )
                    if (ok) createdId else null
                }.getOrNull()
            }
            if (projectId != null) {
                feedback = FeedbackMessage(
                    DesktopFeedbackTone.Success,
                    I18nCatalog.format(language, "已创建剪辑草稿：{0}", banner.title),
                )
                openEditor(projectId)
            } else {
                feedback = FeedbackMessage(
                    DesktopFeedbackTone.Error,
                    I18nCatalog.tr(language, "创建剪辑草稿失败，请稍后重试"),
                )
            }
        }
    }

    val latestStreamerById by rememberUpdatedState(streamerById)
    val latestLanguage by rememberUpdatedState(language)
    LaunchedEffect(hostVisible) {
        if (!hostVisible) return@LaunchedEffect
        ReplayController.saveEvents.collect { ev ->
            if (ev is ReplaySaveEvent.Saved) {
                val map = latestStreamerById
                val onWall = MultiViewController.state.value.tiles.any { t ->
                    val sid = t.streamerId ?: return@any false
                    if (ev.streamerId != null && sid == ev.streamerId) return@any true
                    val st = map[sid] ?: return@any false
                    st.sessionKey == ev.sessionKey || st.legacyMonitorSessionKey == ev.sessionKey
                }
                if (onWall) {
                    pendingClipBanner = MultiViewClipBanner(
                        message = I18nCatalog.format(latestLanguage, "已保存回放：{0}", ev.file.name),
                        title = ev.label,
                        file = ev.file,
                        sessionDir = ev.sessionDir,
                        assFile = ev.assFile,
                        durationMillis = ev.durationMillis,
                        preferSessionSource = true,
                    )
                }
            }
        }
    }

    fun toggleReplayBuffer(s: Streamer) {
        val label = displayNameOf(s)
        val activeReplay = findReplaySession(s)
        if (activeReplay != null) {
            if (s.liveMode == LiveTriggerMode.INSTANT_REPLAY && activeReplay.automatic) {
                MonitorHost.skipCurrentLive(s.id)
                feedback = FeedbackMessage(
                    DesktopFeedbackTone.Info,
                    I18nCatalog.format(language, "已停止并跳过本场回放：{0}（下次开播自动开启）", label),
                )
            } else {
                ReplayController.stop(activeReplay.key)
                feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.format(language, "已停止即时回放：{0}", label))
            }
            return
        }
        val activeRec = findRecSession(s)
        if (activeRec != null && activeRec.phase != Phase.IDLE) {
            feedback = FeedbackMessage(
                DesktopFeedbackTone.Warning,
                I18nCatalog.tr(language, "该主播正在完整录制中，请先停止录制再开启即时回放"),
            )
            return
        }
        val started = ReplayController.start(
            platform = s.platform,
            roomInput = s.roomId,
            key = s.sessionKey,
            streamerId = s.id,
            displayName = s.recordName,
            quality = s.quality,
            perRoomReplayDurationSeconds = s.replayDurationSeconds,
            perRoomRecordDanmaku = s.recordDanmaku,
            overrides = RoomOverrides.of(s),
        )
        if (started) {
            if (s.liveMode == LiveTriggerMode.INSTANT_REPLAY) {
                MonitorHost.cancelSkipCurrentLive(s.id, triggerCheck = false)
            }
            ReplayController.setSelectedTarget(s.sessionKey)
            feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.format(language, "已开启即时回放：{0}", label))
        }
    }

    fun startForwardCapture(s: Streamer) {
        val replay = findReplaySession(s)
        if (replay == null || replay.phase != ReplayPhase.BUFFERING) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(language, "该主播未开启即时回放缓冲"))
            return
        }
        if (ReplayController.startManualForwardCapture(replay.key, viaHotkey = false)) {
            feedback = FeedbackMessage(
                DesktopFeedbackTone.Success,
                I18nCatalog.format(language, "已开始前瞻抓拍：{0}", displayNameOf(s)),
            )
        }
    }

    fun openStreamerInBrowser(s: Streamer) {
        val url = webUrlOf(s.platform, s.roomId)
        if (url.isNotBlank()) {
            DesktopUtils.openUrl(url)
        }
    }

    fun splitSegmentNow(s: Streamer) {
        val session = findRecSession(s)
        if (session == null || session.phase != Phase.RECORDING) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(language, "当前未在录制中"))
            return
        }
        val sub = RecordingController.submitSplitSegment(session)
        when (sub.status) {
            SplitSegmentRequestStatus.QUEUED -> {
                feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(language, "已请求不断流切分段，等待关键帧封口…"))
                scope.launch {
                    val outcome = sub.completion?.await()
                    when (outcome) {
                        is SplitSegmentOutcome.Completed -> {
                            pendingClipBanner = MultiViewClipBanner(
                                message = I18nCatalog.format(language, "已切出新分段，可到媒体库立即剪辑：{0}", outcome.file.name),
                                title = displayNameOf(s),
                                file = outcome.file,
                                sessionDir = session.sessionDir,
                                assFile = null,
                                durationMillis = outcome.durationMillis,
                                preferSessionSource = false,
                            )
                        }
                        SplitSegmentOutcome.TimedOut -> feedback = FeedbackMessage(
                            DesktopFeedbackTone.Warning,
                            I18nCatalog.tr(language, "等待关键帧超时，已自动取消本次切段请求"),
                        )
                        else -> Unit
                    }
                }
            }
            SplitSegmentRequestStatus.ALREADY_PENDING -> feedback = FeedbackMessage(
                DesktopFeedbackTone.Info,
                I18nCatalog.tr(language, "正在等待关键帧封口，请稍候"),
            )
            else -> feedback = FeedbackMessage(
                DesktopFeedbackTone.Warning,
                I18nCatalog.tr(language, "当前尚无足够录制数据，暂不可切段"),
            )
        }
    }

    fun saveReplayNow(s: Streamer) {
        val replay = findReplaySession(s)
        if (replay == null || replay.phase != ReplayPhase.BUFFERING) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(language, "该主播未开启即时回放缓冲"))
            return
        }
        ReplayController.saveReplay(replay.key, viaHotkey = false)
    }

    fun activeControlSlotIndex(): Int =
        mvState.focusedSlotIndex ?: mvState.selectedSlotIndex.coerceIn(0, (mvState.layout.slotCount - 1).coerceAtLeast(0))

    fun activeControlStreamer(): Streamer? {
        val targetSlot = activeControlSlotIndex()
        val sid = mvState.tiles.getOrNull(targetSlot)?.streamerId ?: return null
        return streamerById[sid]
    }

    fun captureSlotSnapshot(slotIndex: Int) {
        val tile = mvState.tiles.getOrNull(slotIndex)
        val sid = tile?.streamerId
        val streamer = sid?.let { streamerById[it] }
        val frame = MultiViewController.frameStateFor(slotIndex).value
        if (tile == null || streamer == null || tile.phase != MultiViewTilePhase.PLAYING || frame == null) {
            feedback = FeedbackMessage(
                DesktopFeedbackTone.Warning,
                I18nCatalog.tr(language, "当前格位暂无可抓拍的播放画面"),
            )
            return
        }
        // 在 UI 线程通过引用计数安全读取该单帧像素，常规播放全程零 SkBitmap 额外拷贝
        val awtImage = frame.toAwtImageOrNull()
        if (awtImage == null) {
            feedback = FeedbackMessage(
                DesktopFeedbackTone.Error,
                I18nCatalog.tr(language, "抓拍失败：无法读取当前画面"),
            )
            return
        }
        val shownName = displayNameOf(streamer)
        val rootPath = MonitorHost.currentConfigOrNull()?.recordingRootPath
        snapshotFlashSlot = slotIndex
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    MultiViewSnapshot.captureAndCopy(
                        image = awtImage,
                        streamerName = shownName,
                        recordingRootPath = rootPath,
                        copyToClipboard = true,
                    )
                }
            }
            result.onSuccess { res ->
                feedback = FeedbackMessage(
                    DesktopFeedbackTone.Success,
                    if (res.copiedToClipboard) {
                        I18nCatalog.format(language, "已截图并复制到剪贴板：{0}", res.file.name)
                    } else {
                        I18nCatalog.format(language, "已保存截图：{0}", res.file.name)
                    },
                )
            }.onFailure { err ->
                feedback = FeedbackMessage(
                    DesktopFeedbackTone.Error,
                    I18nCatalog.format(language, "截图保存失败：{0}", err.message ?: ""),
                )
            }
        }
    }

    fun openSnapshotFolder() {
        val rootPath = MonitorHost.currentConfigOrNull()?.recordingRootPath
        scope.launch(Dispatchers.IO) {
            val dir = MultiViewSnapshot.resolveScreenshotsDirectory(rootPath)
            DesktopUtils.openDirectory(dir, createIfMissing = true)
        }
    }

    fun toggleSlotPauseWithToast(slotIndex: Int) {
        val pausedNow = MultiViewController.toggleSlotPaused(slotIndex) ?: return
        val sid = mvState.tiles.getOrNull(slotIndex)?.streamerId
        val name = sid?.let { streamerById[it] }?.let(::displayNameOf) ?: "${slotIndex + 1}"
        feedback = FeedbackMessage(
            DesktopFeedbackTone.Info,
            if (pausedNow) {
                I18nCatalog.format(language, "已暂停省流：{0}", name)
            } else {
                I18nCatalog.format(language, "已恢复画面：{0}", name)
            },
        )
    }

    if (!isPopoutWindow && !isPipWindow && (mvState.poppedOut || mvState.pipMode)) {
        val inPip = mvState.pipMode
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(AppleColors.WindowBackground),
        ) {
            DesktopTopBar(
                title = LocalAppStrings.current.navMultiView,
                subtitle = if (inPip) tr("监控室正在极简画中画中运行") else tr("监控室已在独立窗口中运行"),
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 440.dp)
                        .appleCardSurface(AppDimens.RadiusCard)
                        .padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = if (inPip) Icons.Outlined.PictureInPictureAlt else Icons.AutoMirrored.Outlined.OpenInNew,
                        contentDescription = null,
                        tint = AppleColors.Accent,
                        modifier = Modifier.size(32.dp),
                    )
                    Text(
                        text = if (inPip) tr("监控室正在极简画中画中运行") else tr("监控室已在独立窗口中运行"),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppleColors.LabelPrimary,
                    )
                    Text(
                        text = if (mvState.pipClickThrough) {
                            tr("当前画中画已开启鼠标穿透。可点击下方按钮、系统托盘菜单或全局热键随时恢复交互。")
                        } else {
                            tr("主窗口已自动暂停重复解码，关闭外部窗口或点击下方按钮即可召回主界面。")
                        },
                        fontSize = 12.5.sp,
                        color = AppleColors.LabelSecondary,
                    )
                    if (mvState.pipClickThrough) {
                        DesktopPrimaryButton(onClick = { MultiViewController.setPipClickThrough(false) }) {
                            Icon(Icons.Default.LockOpen, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr("关闭鼠标穿透"))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (inPip) {
                            DesktopSecondaryButton(onClick = { MultiViewController.setPoppedOut(true) }) {
                                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(tr("展开为独立窗口"))
                            }
                        }
                        DesktopPrimaryButton(
                            onClick = {
                                if (inPip) MultiViewController.setPipMode(false)
                                else MultiViewController.setPoppedOut(false)
                            },
                        ) {
                            Icon(Icons.AutoMirrored.Filled.CallReceived, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr("召回到主窗口"))
                        }
                    }
                }
            }
        }
        return
    }

    val hasModalOpen = pickerSlotIndex != null ||
        showSaveSceneDialog ||
        showShortcutsDialog ||
        showGlobalHotkeysDialog ||
        danmakuPopoverOpen ||
        markerDialogTarget != null ||
        scenesMenuOpen ||
        autoMenuOpen ||
        modalBlurTracker.activeCount > 0
    val allowSingleKeyShortcuts = hostVisible && !drawerOpen && !hasModalOpen
    val pipHoverInteraction = remember { MutableInteractionSource() }
    val pipHovered by pipHoverInteraction.collectIsHoveredAsState()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .then(if (isPipWindow) Modifier.hoverable(pipHoverInteraction) else Modifier)
            .focusRequester(rootFocusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (!hostVisible || hasModalOpen) return@onPreviewKeyEvent false
                if (event.key == Key.F11 && onToggleFullscreen != null) {
                    onToggleFullscreen()
                    return@onPreviewKeyEvent true
                }
                if (!allowSingleKeyShortcuts) return@onPreviewKeyEvent false
                if (event.key == Key.Escape) {
                    if (mvState.focusedSlotIndex != null) {
                        MultiViewController.clearFocusSlot()
                        return@onPreviewKeyEvent true
                    }
                    if (isFullscreen && onToggleFullscreen != null) {
                        onToggleFullscreen()
                        return@onPreviewKeyEvent true
                    }
                    return@onPreviewKeyEvent false
                }
                if (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) {
                    return@onPreviewKeyEvent false
                }
                val digitSlot = when (event.key) {
                    Key.One, Key.NumPad1 -> 0
                    Key.Two, Key.NumPad2 -> 1
                    Key.Three, Key.NumPad3 -> 2
                    Key.Four, Key.NumPad4 -> 3
                    Key.Five, Key.NumPad5 -> 4
                    Key.Six, Key.NumPad6 -> 5
                    Key.Seven, Key.NumPad7 -> 6
                    Key.Eight, Key.NumPad8 -> 7
                    Key.Nine, Key.NumPad9 -> 8
                    else -> -1
                }
                if (digitSlot in 0 until mvState.layout.slotCount) {
                    MultiViewController.focusOrSelectDigitSlot(digitSlot)
                    return@onPreviewKeyEvent true
                }
                when (event.key) {
                    Key.M, Key.Spacebar -> {
                        MultiViewController.toggleGlobalMute()
                        true
                    }
                    Key.Tab -> {
                        val boundSlots = mvState.tiles.filter { !it.streamerId.isNullOrBlank() }.map { it.slotIndex }
                        if (boundSlots.size >= 2) {
                            val cur = activeControlSlotIndex()
                            val curPos = boundSlots.indexOf(cur)
                            val delta = if (event.isShiftPressed) -1 else 1
                            val nextIdx = boundSlots[(curPos + delta + boundSlots.size) % boundSlots.size]
                            MultiViewController.focusOrSelectDigitSlot(nextIdx)
                            true
                        } else {
                            false
                        }
                    }
                    Key.F -> {
                        val target = activeControlSlotIndex()
                        if (mvState.tiles.getOrNull(target)?.streamerId != null) {
                            MultiViewController.toggleFocusSlot(target)
                            true
                        } else {
                            false
                        }
                    }
                    Key.D -> {
                        if (event.isShiftPressed) {
                            onToggleDanmakuDisplayMode()
                            true
                        } else {
                            val target = activeControlSlotIndex()
                            if (mvState.tiles.getOrNull(target)?.streamerId != null) {
                                MultiViewController.toggleSlotDanmaku(target)
                                true
                            } else {
                                false
                            }
                        }
                    }
                    Key.R -> {
                        activeControlStreamer()?.let { toggleRecord(it); true } ?: false
                    }
                    Key.B -> {
                        activeControlStreamer()?.let { addLiveMarker(it); true } ?: false
                    }
                    Key.K -> {
                        activeControlStreamer()?.let { splitSegmentNow(it); true } ?: false
                    }
                    Key.E -> {
                        activeControlStreamer()?.let { saveReplayNow(it); true } ?: false
                    }
                    Key.S -> {
                        val target = activeControlSlotIndex()
                        if (mvState.tiles.getOrNull(target)?.streamerId != null) {
                            captureSlotSnapshot(target)
                            true
                        } else {
                            false
                        }
                    }
                    Key.P -> {
                        val target = activeControlSlotIndex()
                        if (mvState.tiles.getOrNull(target)?.streamerId != null) {
                            toggleSlotPauseWithToast(target)
                            true
                        } else {
                            false
                        }
                    }
                    Key.I -> {
                        val next = !mvState.showStreamHealthHud
                        MultiViewController.setShowStreamHealthHud(next)
                        feedback = FeedbackMessage(
                            DesktopFeedbackTone.Info,
                            if (next) I18nCatalog.tr(language, "已开启流健康遥测浮层") else I18nCatalog.tr(language, "已关闭流健康遥测浮层"),
                        )
                        true
                    }
                    Key.L -> {
                        val target = activeControlSlotIndex()
                        if (MultiViewController.triggerSlotCatchUp(target)) {
                            feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(language, "正在平滑追齐最新直播…"))
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            }
            .onKeyEvent { event ->
                // 冒泡阶段兜底：侧栏抽屉打开时先让搜索框/输入法消费 Esc，未消费再收起抽屉
                if (event.type == KeyEventType.KeyDown &&
                    event.key == Key.Escape &&
                    hostVisible &&
                    !hasModalOpen &&
                    drawerOpen
                ) {
                    drawerOpen = false
                    true
                } else {
                    false
                }
            },
    ) {
        val showToolbar = !isPipWindow && (!isFullscreen || fullscreenBarRevealed)

        Column(modifier = Modifier.fillMaxSize()) {
            if (!isFullscreen && !isPipWindow) {
                Box(modifier = Modifier.fillMaxWidth().guideAnchor(GuideAnchorId.MULTIVIEW_TOP_BAR)) {
                BroadcastToolbar(
                    mvState = mvState,
                    liveCount = liveCount,
                    wallSessionKeys = wallSessionKeys,
                    drawerOpen = drawerOpen,
                    scenesMenuOpen = scenesMenuOpen,
                    onScenesMenuOpenChange = { scenesMenuOpen = it },
                    autoMenuOpen = autoMenuOpen,
                    onAutoMenuOpenChange = { autoMenuOpen = it },
                    danmakuPopoverOpen = danmakuPopoverOpen,
                    onDanmakuPopoverOpenChange = { danmakuPopoverOpen = it },
                    roomDanmakuStyle = roomDanmakuStyle,
                    roomDanmakuFilter = roomDanmakuFilter,
                    onDanmakuStyleChange = MultiViewController::setDanmakuStyleOverride,
                    onDanmakuFilterChange = MultiViewController::setDanmakuFilterOverride,
                    isPopoutWindow = isPopoutWindow,
                    isFullscreen = false,
                    onSelectLayout = MultiViewController::setLayout,
                    onSelectQuality = MultiViewController::setQualityPreset,
                    onToggleScaleMode = {
                        val next = if (mvState.scaleMode == MultiViewScaleMode.FIT) MultiViewScaleMode.COVER else MultiViewScaleMode.FIT
                        MultiViewController.setScaleMode(next)
                    },
                    onToggleDirectorCut = { MultiViewController.setDirectorCutMode(!mvState.directorCutMode) },
                    danmakuDisplayMode = effectiveDanmakuDisplayMode,
                    onToggleDanmakuDisplayMode = onToggleDanmakuDisplayMode,
                    onSetAllDanmaku = { enabled ->
                        MultiViewController.setAllSlotsDanmaku(enabled)
                        feedback = FeedbackMessage(
                            DesktopFeedbackTone.Info,
                            if (enabled) I18nCatalog.tr(language, "已开启全部格位弹幕") else I18nCatalog.tr(language, "已关闭全部格位弹幕"),
                        )
                    },
                    onArrangeFreeform = {
                        MultiViewController.arrangeFreeformGrid()
                        feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(language, "已整齐排列所有自由窗口"))
                    },
                    onFillLive = {
                        val added = MultiViewController.fillLiveStreamers()
                        feedback = if (added > 0) {
                            FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.format(language, "已填入 {0} 位在播主播", added))
                        } else {
                            FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(language, "没有更多可填入空位的在播主播"))
                        }
                    },
                    onToggleAutoFill = { MultiViewController.setAutoFillLive(!mvState.autoFillLive) },
                    onToggleAutoReplaceOffline = { MultiViewController.setAutoReplaceOffline(!mvState.autoReplaceOffline) },
                    onToggleAutoFocusOnSurge = { MultiViewController.setAutoFocusOnSurge(!mvState.autoFocusOnSurge) },
                    onToggleAutoPeakMark = { MultiViewController.setAutoPeakMarkOnSurge(!mvState.autoPeakMarkOnSurge) },
                    onToggleAutoCatchUp = { MultiViewController.setAutoCatchUpLatency(!mvState.autoCatchUpLatency) },
                    onToggleStreamHealthHud = { MultiViewController.setShowStreamHealthHud(!mvState.showStreamHealthHud) },
                    onToggleAudioNormalize = {
                        val next = !mvState.audioNormalizeEnabled
                        MultiViewController.setAudioNormalizeEnabled(next)
                        feedback = FeedbackMessage(
                            DesktopFeedbackTone.Info,
                            if (next) I18nCatalog.tr(language, "已开启响度均衡（防爆音）") else I18nCatalog.tr(language, "已关闭响度均衡"),
                        )
                    },
                    onToggleMultiListenDucking = {
                        val next = !mvState.multiListenDuckingEnabled
                        MultiViewController.setMultiListenDucking(next)
                        feedback = FeedbackMessage(
                            DesktopFeedbackTone.Info,
                            if (next) I18nCatalog.tr(language, "已开启混听自动压低副格音量") else I18nCatalog.tr(language, "已关闭混听自动降音"),
                        )
                    },
                    onWallSyncMarker = ::openWallSyncMarkerDialog,
                    onWallSyncSplit = ::splitAllWallSegments,
                    onWallSyncReplay = ::saveAllWallReplays,
                    onOpenGlobalHotkeys = { showGlobalHotkeysDialog = true },
                    onEnterPip = { MultiViewController.setPipMode(true) },
                    onSetAllPaused = { paused ->
                        MultiViewController.setAllSlotsPaused(paused)
                        feedback = FeedbackMessage(
                            DesktopFeedbackTone.Info,
                            if (paused) I18nCatalog.tr(language, "已暂停全部格位画面省流") else I18nCatalog.tr(language, "已恢复全部格位画面"),
                        )
                    },
                    onOpenShortcuts = { showShortcutsDialog = true },
                    onOpenSnapshots = ::openSnapshotFolder,
                    onSetSoloMode = MultiViewController::setSoloMode,
                    onToggleGlobalMute = MultiViewController::toggleGlobalMute,
                    onToggleDrawer = { drawerOpen = !drawerOpen },
                    onClearAll = {
                        val snap = MultiViewController.clearAllSlotsWithUndo()
                        if (snap != null) {
                            pendingClearUndo = snap
                        }
                    },
                    onOpenSaveScene = { showSaveSceneDialog = true },
                    onApplyScene = { scene ->
                        if (MultiViewController.applyScene(scene.id)) {
                            feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.format(language, "已切换场景：{0}", scene.name))
                        }
                    },
                    onDeleteScene = MultiViewController::deleteScene,
                    onToggleAlwaysOnTop = { MultiViewController.setPopoutAlwaysOnTop(!mvState.popoutAlwaysOnTop) },
                    onToggleFullscreen = onToggleFullscreen,
                    onTogglePopout = {
                        if (isPopoutWindow) onDockToMain() else MultiViewController.setPoppedOut(true)
                    },
                    onExitFocus = MultiViewController::clearFocusSlot,
                )
                }
            }

            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val nowForAvatar = remember(directory) { System.currentTimeMillis() }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(Color(0xFF07090D))
                        .padding(if (isPipWindow) 2.dp else if (isFullscreen) 4.dp else 6.dp)
                        .guideAnchor(GuideAnchorId.MULTIVIEW_CANVAS),
                ) {
                    val focusedIdx = mvState.focusedSlotIndex
                    AnimatedMultiViewCanvas(
                        layout = mvState.layout,
                        tiles = mvState.tiles,
                        focusedSlotIndex = focusedIdx,
                        splitRatios = mvState.gridSplitRatios,
                        freeformRects = mvState.freeformRects,
                        onSplitRatioChange = MultiViewController::setGridSplitRatio,
                        onSplitRatioReset = MultiViewController::resetGridSplitRatio,
                        onFreeformRectChange = MultiViewController::updateFreeformRect,
                        onFreeformBringToFront = MultiViewController::bringFreeformSlotToFront,
                        modifier = Modifier.fillMaxSize(),
                    ) { slotIdx, tile, isFreeformWindow, freeformMoveModifier ->
                        val s = tile.streamerId?.let { streamerById[it] }
                        val isFocusedTile = focusedIdx == slotIdx
                        val tileDanmakuStyle = remember(roomDanmakuStyle, tile.danmakuDisplayModeOverride) {
                            val overrideMode = tile.danmakuDisplayModeOverride
                            if (overrideMode == null || overrideMode == roomDanmakuStyle.displayMode) {
                                roomDanmakuStyle
                            } else {
                                roomDanmakuStyle.copy(displayMode = overrideMode)
                            }
                        }
                        val roomTitle = s?.let {
                            directory[it.sessionKey]
                                ?.takeUnless { e -> e.isStale(nowForAvatar) }
                                ?.title
                                ?.takeIf(String::isNotBlank)
                        }
                        val isDrawerDropTarget = draggingDrawerStreamer != null && dragHoverSlot == slotIdx
                        MultiViewTileCell(
                            tile = tile,
                            streamer = s,
                            displayName = s?.let(::displayNameOf).orEmpty(),
                            roomTitle = roomTitle,
                            recSummary = s?.let(::findRecSummary),
                            replaySummary = s?.let(::findReplaySummary),
                            avatarUrl = s?.let {
                                directory[it.sessionKey]
                                    ?.takeUnless { e -> e.isStale(nowForAvatar) }
                                    ?.avatarUrl
                            },
                            slotCount = mvState.layout.slotCount,
                            isFocused = isFocusedTile,
                            isSelected = mvState.selectedSlotIndex == slotIdx && !mvState.soloMode,
                            isFreeformWindow = isFreeformWindow,
                            freeformMoveModifier = freeformMoveModifier,
                            directorCutEnabled = !isFocusedTile && mvState.directorCutMode && mvState.layout.supportsDirectorCut,
                            showStreamHealthHud = mvState.showStreamHealthHud,
                            snapshotFlash = snapshotFlashSlot == slotIdx,
                            isDraggingSource = !isFreeformWindow && draggingFromSlot == slotIdx,
                            isDragTarget = isDrawerDropTarget || (!isFreeformWindow && draggingFromSlot != null && draggingFromSlot != slotIdx && dragHoverSlot == slotIdx),
                            dragTargetLabel = if (isDrawerDropTarget) {
                                tr("松开上墙至第 {0} 格", slotIdx + 1)
                            } else {
                                tr("松开互换至第 {0} 格", slotIdx + 1)
                            },
                            wheelVolumePercent = wheelVolumeHud?.takeIf { it.first == slotIdx }?.second,
                            onBoundsChanged = { slotBounds[slotIdx] = it },
                            onDragStart = {
                                if (!isFreeformWindow && s != null) {
                                    draggingFromSlot = slotIdx
                                    dragHoverSlot = null
                                }
                            },
                            onDragPosition = { rootPos ->
                                if (!isFreeformWindow) {
                                    val hit = slotBounds.entries.firstOrNull { (idx, rect) ->
                                        idx in 0 until mvState.layout.slotCount && rect.contains(rootPos)
                                    }?.key
                                    dragHoverSlot = if (hit != draggingFromSlot) hit else null
                                }
                            },
                            onDragFinish = {
                                if (!isFreeformWindow) {
                                    val from = draggingFromSlot
                                    val to = dragHoverSlot
                                    draggingFromSlot = null
                                    dragHoverSlot = null
                                    if (from != null && to != null && from != to) {
                                        MultiViewController.swapSlots(from, to)
                                    }
                                }
                            },
                            onDragCancel = {
                                draggingFromSlot = null
                                dragHoverSlot = null
                            },
                            onWheelVolumeDelta = { delta ->
                                MultiViewController.adjustSlotVolumeBy(slotIdx, delta, unmuteOnRaise = delta > 0f)?.let { next ->
                                    wheelVolumeHud = slotIdx to (next * 100f).roundToInt()
                                }
                            },
                            onPickStreamer = { pickerSlotIndex = slotIdx },
                            onSelectAudio = {
                                if (isFreeformWindow) MultiViewController.bringFreeformSlotToFront(slotIdx)
                                MultiViewController.selectAudioSlot(slotIdx)
                            },
                            onVolumeChange = { MultiViewController.setSlotVolume(slotIdx, it, persist = false) },
                            onVolumeCommit = { MultiViewController.commitSlotVolume() },
                            onToggleScaleMode = { MultiViewController.toggleSlotScaleMode(slotIdx) },
                            onCatchUpLatency = {
                                if (MultiViewController.triggerSlotCatchUp(slotIdx)) {
                                    feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(language, "正在平滑追齐最新直播…"))
                                }
                            },
                            onSwitchNextLine = {
                                MultiViewController.switchSlotNextLine(slotIdx)
                                feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(language, "正在切换至下一条直播线路…"))
                            },
                            onRotate90 = { MultiViewController.rotateSlot90(slotIdx) },
                            onToggleMirror = { MultiViewController.toggleSlotMirror(slotIdx) },
                            onCycleZoom = {
                                val nextZoom = MultiViewController.cycleSlotZoom(slotIdx)
                                if (nextZoom != null) {
                                    feedback = FeedbackMessage(
                                        DesktopFeedbackTone.Info,
                                        if (nextZoom <= 1.01f) I18nCatalog.tr(language, "已恢复原始缩放 (1.0×)")
                                        else I18nCatalog.format(language, "画面局部放大：{0}×", String.format(java.util.Locale.ROOT, "%.1f", nextZoom)),
                                    )
                                }
                            },
                            onToggleNightDim = { MultiViewController.toggleSlotNightDim(slotIdx) },
                            onResetVisualTransform = { MultiViewController.resetSlotVisualTransform(slotIdx) },
                            onSelectQualityPresetOverride = { preset ->
                                MultiViewController.setSlotQualityPresetOverride(slotIdx, preset)
                                val labelText = when (preset) {
                                    null -> I18nCatalog.tr(language, "跟随全局")
                                    MultiViewQualityPreset.ECO -> I18nCatalog.tr(language, "省资源")
                                    MultiViewQualityPreset.BALANCED -> I18nCatalog.tr(language, "均衡画质")
                                    MultiViewQualityPreset.HIGH -> I18nCatalog.tr(language, "高清画质")
                                }
                                feedback = FeedbackMessage(
                                    DesktopFeedbackTone.Info,
                                    I18nCatalog.format(language, "第 {0} 格性能画质：{1}", slotIdx + 1, labelText),
                                )
                            },
                            onSelectStreamQualityOverride = { qCode, qLabel ->
                                MultiViewController.setSlotStreamQualityOverride(slotIdx, qCode)
                                feedback = FeedbackMessage(
                                    DesktopFeedbackTone.Info,
                                    I18nCatalog.format(language, "第 {0} 格直播清晰度：{1}", slotIdx + 1, qLabel),
                                )
                            },
                            onTogglePause = { toggleSlotPauseWithToast(slotIdx) },
                            onSnapshot = { captureSlotSnapshot(slotIdx) },
                            onOpenSnapshotFolder = ::openSnapshotFolder,
                            onToggleFocus = {
                                if (isFocusedTile) MultiViewController.clearFocusSlot()
                                else MultiViewController.toggleFocusSlot(slotIdx)
                            },
                            onPromoteToHero = { MultiViewController.promoteSlotToHeroAndListen(slotIdx) },
                            onToggleDanmaku = { MultiViewController.toggleSlotDanmaku(slotIdx) },
                            danmakuStyle = tileDanmakuStyle,
                            onToggleDanmakuDisplayMode = {
                                val nextTileMode = if (tileDanmakuStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM) {
                                    DanmakuDisplayMode.SCROLLING
                                } else {
                                    DanmakuDisplayMode.CHAT_STREAM
                                }
                                MultiViewController.setSlotDanmakuDisplayModeOverride(slotIdx, nextTileMode)
                                val modeLabel = if (nextTileMode == DanmakuDisplayMode.CHAT_STREAM) {
                                    I18nCatalog.tr(language, "右侧聊天流")
                                } else {
                                    I18nCatalog.tr(language, "传统滚动")
                                }
                                feedback = FeedbackMessage(
                                    DesktopFeedbackTone.Info,
                                    I18nCatalog.format(language, "第 {0} 格弹幕模式：{1}", slotIdx + 1, modeLabel),
                                )
                            },
                            onRefresh = { MultiViewController.refreshSlot(slotIdx) },
                            onRemove = { MultiViewController.assignSlot(slotIdx, null) },
                            onToggleRecord = { s?.let(::toggleRecord) },
                            onAddMarker = { s?.let(::addLiveMarker) },
                            onSplitSegment = { s?.let(::splitSegmentNow) },
                            onToggleReplay = { s?.let(::toggleReplayBuffer) },
                            onSaveReplay = { s?.let(::saveReplayNow) },
                            onForwardCapture = { s?.let(::startForwardCapture) },
                            onOpenInBrowser = { s?.let(::openStreamerInBrowser) },
                            onOpenStreamExternal = { s?.let { openStreamInExternalPlayer(it, tile) } },
                            onOpenDanmakuStyle = if (isPipWindow) null else ({ danmakuPopoverOpen = true }),
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                AnimatedVisibility(
                    visible = drawerOpen && !isPipWindow,
                    enter = slideInHorizontally(tween(220, easing = AppMotion.EaseDrawer)) { it / 2 } +
                        fadeIn(tween(160, easing = AppMotion.EaseOutFluid)),
                    exit = slideOutHorizontally(tween(150, easing = AppMotion.EaseOutFluid)) { it / 2 } +
                        fadeOut(tween(120, easing = AppMotion.EaseOutFluid)),
                ) {
                    MultiViewStreamerDrawer(
                        streamers = streamers,
                        statuses = statuses,
                        directory = directory,
                        liveStateByStreamerId = liveStateByStreamerId,
                        allowMotion = allowMotion,
                        activeTab = drawerTab,
                        onSelectTab = { drawerTab = it },
                        alertKeywords = mvState.alertKeywords,
                        onUpdateAlertKeywords = MultiViewController::setAlertKeywords,
                        onJumpToSlot = { slotIdx ->
                            MultiViewController.focusOrSelectDigitSlot(slotIdx)
                        },
                        onOpenDanmakuStyle = { danmakuPopoverOpen = true },
                        onClearWallChat = MultiViewController::clearWallChatMessages,
                        assignedSlotById = remember(mvState.tiles) {
                            mvState.tiles.mapNotNull { t -> t.streamerId?.let { it to t.slotIndex } }.toMap()
                        },
                        onSelectStreamer = { streamer ->
                            val result = MultiViewController.assignFirstAvailableSlot(streamer.id)
                            if (result != null) {
                                val name = displayNameOf(streamer)
                                val msg = when (result.action) {
                                    MultiViewAssignAction.PROMOTED_EXISTING ->
                                        I18nCatalog.format(language, "已将 {0} 切至主画面", name)
                                    MultiViewAssignAction.SWITCHED_EXISTING ->
                                        I18nCatalog.format(language, "已切换至 {0}（第 {1} 格）", name, result.slotIndex + 1)
                                    MultiViewAssignAction.FILLED_EMPTY ->
                                        I18nCatalog.format(language, "已将 {0} 放入第 {1} 格", name, result.slotIndex + 1)
                                    MultiViewAssignAction.REPLACED_CURRENT ->
                                        I18nCatalog.format(language, "已切换第 {1} 格为 {0}", name, result.slotIndex + 1)
                                }
                                feedback = FeedbackMessage(DesktopFeedbackTone.Success, msg)
                            }
                        },
                        onStartDragStreamer = { streamer, label, rootPos ->
                            draggingDrawerStreamer = streamer to label
                            drawerDragPointerPos = rootPos
                            dragHoverSlot = slotBounds.entries.firstOrNull { (idx, rect) ->
                                idx in 0 until mvState.layout.slotCount && rect.contains(rootPos)
                            }?.key
                        },
                        onDragStreamerPosition = { rootPos ->
                            drawerDragPointerPos = rootPos
                            dragHoverSlot = slotBounds.entries.firstOrNull { (idx, rect) ->
                                idx in 0 until mvState.layout.slotCount && rect.contains(rootPos)
                            }?.key
                        },
                        onDropStreamer = {
                            val dropped = draggingDrawerStreamer
                            val targetSlot = dragHoverSlot
                            draggingDrawerStreamer = null
                            drawerDragPointerPos = null
                            dragHoverSlot = null
                            if (dropped != null && targetSlot != null) {
                                MultiViewController.assignSlot(targetSlot, dropped.first.id)
                                feedback = FeedbackMessage(
                                    DesktopFeedbackTone.Success,
                                    I18nCatalog.format(language, "已将 {0} 放入第 {1} 格", dropped.second, targetSlot + 1),
                                )
                            }
                        },
                        onCancelDragStreamer = {
                            draggingDrawerStreamer = null
                            drawerDragPointerPos = null
                            dragHoverSlot = null
                        },
                        onClose = { drawerOpen = false },
                    )
                }
            }
        }

        // 极简悬浮画中画（PiP）无边框边缘缩放与悬停微控胶囊
        if (isPipWindow) {
            val pipWin = LocalWindowDragScope.current?.window
            PipWindowEdgeResizer(
                window = pipWin,
                onBoundsCommitted = MultiViewController::savePipBounds,
            )
            PipFloatingControlBar(
                visible = pipHovered && !mvState.pipClickThrough,
                globalMuted = mvState.globalMuted,
                opacity = mvState.pipOpacity,
                clickThrough = mvState.pipClickThrough,
                clickThroughHotkey = if (mvState.hotkeysEnabled) mvState.hotkeyClickThrough else "",
                window = pipWin,
                onToggleMute = MultiViewController::toggleGlobalMute,
                onNextAudio = { MultiViewController.cycleNextAudioSlot() },
                onCycleOpacity = {
                    val nextAlpha = when {
                        mvState.pipOpacity > 0.90f -> 0.85f
                        mvState.pipOpacity > 0.72f -> 0.65f
                        mvState.pipOpacity > 0.52f -> 0.45f
                        else -> 1.0f
                    }
                    MultiViewController.setPipOpacity(nextAlpha)
                },
                onToggleClickThrough = { MultiViewController.setPipClickThrough(!mvState.pipClickThrough) },
                onExpandToPopout = { MultiViewController.setPoppedOut(true) },
                onDockToMain = onDockToMain,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 6.dp),
            )
        }

        // 真全屏沉浸模式下：仅在顶栏收起时启用顶部 12dp 触发条，防抖动并锁定菜单/弹窗打开期不收起
        if (isFullscreen && !isPipWindow) {
            if (!fullscreenBarRevealed) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(12.dp)
                        .onPointerEvent(PointerEventType.Enter) { pointerInTopTrigger = true }
                        .onPointerEvent(PointerEventType.Exit) { pointerInTopTrigger = false },
                )
            }
            AnimatedVisibility(
                visible = showToolbar,
                enter = slideInVertically { -it } + fadeIn(),
                exit = slideOutVertically { -it } + fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .onPointerEvent(PointerEventType.Enter) { pointerInTopBar = true }
                    .onPointerEvent(PointerEventType.Exit) {
                        pointerInTopBar = false
                        pointerInTopTrigger = false
                    },
            ) {
                BroadcastToolbar(
                    mvState = mvState,
                    liveCount = liveCount,
                    wallSessionKeys = wallSessionKeys,
                    drawerOpen = drawerOpen,
                    scenesMenuOpen = scenesMenuOpen,
                    onScenesMenuOpenChange = { scenesMenuOpen = it },
                    autoMenuOpen = autoMenuOpen,
                    onAutoMenuOpenChange = { autoMenuOpen = it },
                    danmakuPopoverOpen = danmakuPopoverOpen,
                    onDanmakuPopoverOpenChange = { danmakuPopoverOpen = it },
                    roomDanmakuStyle = roomDanmakuStyle,
                    roomDanmakuFilter = roomDanmakuFilter,
                    onDanmakuStyleChange = MultiViewController::setDanmakuStyleOverride,
                    onDanmakuFilterChange = MultiViewController::setDanmakuFilterOverride,
                    isPopoutWindow = isPopoutWindow,
                    isFullscreen = true,
                    onSelectLayout = MultiViewController::setLayout,
                    onSelectQuality = MultiViewController::setQualityPreset,
                    onToggleScaleMode = {
                        val next = if (mvState.scaleMode == MultiViewScaleMode.FIT) MultiViewScaleMode.COVER else MultiViewScaleMode.FIT
                        MultiViewController.setScaleMode(next)
                    },
                    onToggleDirectorCut = { MultiViewController.setDirectorCutMode(!mvState.directorCutMode) },
                    danmakuDisplayMode = effectiveDanmakuDisplayMode,
                    onToggleDanmakuDisplayMode = onToggleDanmakuDisplayMode,
                    onSetAllDanmaku = { enabled ->
                        MultiViewController.setAllSlotsDanmaku(enabled)
                        feedback = FeedbackMessage(
                            DesktopFeedbackTone.Info,
                            if (enabled) I18nCatalog.tr(language, "已开启全部格位弹幕") else I18nCatalog.tr(language, "已关闭全部格位弹幕"),
                        )
                    },
                    onArrangeFreeform = {
                        MultiViewController.arrangeFreeformGrid()
                        feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(language, "已整齐排列所有自由窗口"))
                    },
                    onFillLive = {
                        val added = MultiViewController.fillLiveStreamers()
                        feedback = if (added > 0) {
                            FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.format(language, "已填入 {0} 位在播主播", added))
                        } else {
                            FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(language, "没有更多可填入空位的在播主播"))
                        }
                    },
                    onToggleAutoFill = { MultiViewController.setAutoFillLive(!mvState.autoFillLive) },
                    onToggleAutoReplaceOffline = { MultiViewController.setAutoReplaceOffline(!mvState.autoReplaceOffline) },
                    onToggleAutoFocusOnSurge = { MultiViewController.setAutoFocusOnSurge(!mvState.autoFocusOnSurge) },
                    onToggleAutoPeakMark = { MultiViewController.setAutoPeakMarkOnSurge(!mvState.autoPeakMarkOnSurge) },
                    onToggleAutoCatchUp = { MultiViewController.setAutoCatchUpLatency(!mvState.autoCatchUpLatency) },
                    onToggleStreamHealthHud = { MultiViewController.setShowStreamHealthHud(!mvState.showStreamHealthHud) },
                    onToggleAudioNormalize = {
                        val next = !mvState.audioNormalizeEnabled
                        MultiViewController.setAudioNormalizeEnabled(next)
                        feedback = FeedbackMessage(
                            DesktopFeedbackTone.Info,
                            if (next) I18nCatalog.tr(language, "已开启响度均衡（防爆音）") else I18nCatalog.tr(language, "已关闭响度均衡"),
                        )
                    },
                    onToggleMultiListenDucking = {
                        val next = !mvState.multiListenDuckingEnabled
                        MultiViewController.setMultiListenDucking(next)
                        feedback = FeedbackMessage(
                            DesktopFeedbackTone.Info,
                            if (next) I18nCatalog.tr(language, "已开启混听自动压低副格音量") else I18nCatalog.tr(language, "已关闭混听自动降音"),
                        )
                    },
                    onWallSyncMarker = ::openWallSyncMarkerDialog,
                    onWallSyncSplit = ::splitAllWallSegments,
                    onWallSyncReplay = ::saveAllWallReplays,
                    onOpenGlobalHotkeys = { showGlobalHotkeysDialog = true },
                    onEnterPip = { MultiViewController.setPipMode(true) },
                    onSetAllPaused = { paused ->
                        MultiViewController.setAllSlotsPaused(paused)
                        feedback = FeedbackMessage(
                            DesktopFeedbackTone.Info,
                            if (paused) I18nCatalog.tr(language, "已暂停全部格位画面省流") else I18nCatalog.tr(language, "已恢复全部格位画面"),
                        )
                    },
                    onOpenShortcuts = { showShortcutsDialog = true },
                    onOpenSnapshots = ::openSnapshotFolder,
                    onSetSoloMode = MultiViewController::setSoloMode,
                    onToggleGlobalMute = MultiViewController::toggleGlobalMute,
                    onToggleDrawer = { drawerOpen = !drawerOpen },
                    onClearAll = {
                        val snap = MultiViewController.clearAllSlotsWithUndo()
                        if (snap != null) {
                            pendingClearUndo = snap
                        }
                    },
                    onOpenSaveScene = { showSaveSceneDialog = true },
                    onApplyScene = { scene ->
                        if (MultiViewController.applyScene(scene.id)) {
                            feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.format(language, "已切换场景：{0}", scene.name))
                        }
                    },
                    onDeleteScene = MultiViewController::deleteScene,
                    onToggleAlwaysOnTop = { MultiViewController.setPopoutAlwaysOnTop(!mvState.popoutAlwaysOnTop) },
                    onToggleFullscreen = onToggleFullscreen,
                    onTogglePopout = {
                        if (isPopoutWindow) onDockToMain() else MultiViewController.setPoppedOut(true)
                    },
                    onExitFocus = MultiViewController::clearFocusSlot,
                )
            }
        }

        // 抽屉拖放上墙悬浮跟随预览卡
        val draggedItem = draggingDrawerStreamer
        val dragPos = drawerDragPointerPos
        if (draggedItem != null && dragPos != null) {
            Row(
                modifier = Modifier
                    .offset { IntOffset((dragPos.x - 64f).roundToInt(), (dragPos.y - 20f).roundToInt()) }
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xE611161F))
                    .border(1.dp, AppleColors.Accent, RoundedCornerShape(999.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(PlatformBrand.colorOf(draggedItem.first.platform)),
                )
                Text(
                    text = draggedItem.second,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                )
            }
        }

        // 清空全部格位 4 秒防手滑撤销胶囊
        pendingClearUndo?.let { snap ->
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = if (feedback != null || pendingClipBanner != null) 66.dp else 16.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(AppleColors.CardBackground.copy(alpha = 0.96f))
                    .border(0.8.dp, AppleColors.HairlineBorderLight, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = tr("已清空监控室格位"),
                    fontSize = 12.sp,
                    color = AppleColors.LabelPrimary,
                )
                ToolbarCompactChip(
                    text = tr("撤销"),
                    icon = Icons.AutoMirrored.Filled.Undo,
                    active = true,
                    onClick = {
                        MultiViewController.restoreClearedSlots(snap)
                        pendingClearUndo = null
                    },
                )
            }
        }

        pendingClipBanner?.let { banner ->
            MultiViewClipActionBar(
                banner = banner,
                canPlayInApp = onRequestPlay != null,
                canOpenEditor = onOpenEditor != null,
                onPlay = { openClipInPlayer(banner) },
                onOpenEditor = { openClipInEditor(banner) },
                onOpenExternal = { openClipInExternalPlayer(banner) },
                onDismiss = { pendingClipBanner = null },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp)
                    .padding(bottom = if (feedback != null) 66.dp else 16.dp),
            )
        }

        AppFeedbackToastHost(
            feedback = feedback,
            onDismiss = { feedback = null },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
        )
    }

    pickerSlotIndex?.let { targetSlot ->
        MultiViewStreamerPickerDialog(
            slotIndex = targetSlot,
            streamers = streamers,
            statuses = statuses,
            directory = directory,
            liveStateByStreamerId = liveStateByStreamerId,
            allowMotion = allowMotion,
            currentStreamerId = mvState.tiles.getOrNull(targetSlot)?.streamerId,
            onSelect = { sid ->
                MultiViewController.assignSlot(targetSlot, sid)
                pickerSlotIndex = null
            },
            onDismiss = { pickerSlotIndex = null },
        )
    }

    if (showSaveSceneDialog) {
        SaveSceneDialog(
            onSave = { name ->
                val saved = MultiViewController.saveScene(name)
                showSaveSceneDialog = false
                if (saved != null) {
                    feedback = FeedbackMessage(
                        DesktopFeedbackTone.Success,
                        I18nCatalog.format(language, "已保存场景：{0}", saved.name),
                    )
                }
            },
            onDismiss = { showSaveSceneDialog = false },
        )
    }

    if (showShortcutsDialog) {
        MultiViewShortcutsDialog(
            onDismiss = { showShortcutsDialog = false },
        )
    }

    markerDialogTarget?.let { target ->
        MultiViewQuickMarkerDialog(
            targetTitle = target.title,
            isWallSync = target.isWallSync,
            wallRecordingCount = target.wallRecCount,
            onSubmit = { label ->
                markerDialogTarget = null
                if (target.isWallSync) {
                    submitWallSyncMarker(label)
                } else {
                    target.streamer?.let { submitSingleLiveMarker(it, label) }
                }
            },
            onDismiss = { markerDialogTarget = null },
        )
    }

    if (showGlobalHotkeysDialog) {
        MultiViewGlobalHotkeysDialog(
            mvState = mvState,
            onSave = { enabled, mute, nextAudio, marker, snapshot, clickThrough ->
                MultiViewController.setMultiViewHotkeys(
                    enabled = enabled,
                    mute = mute,
                    nextAudio = nextAudio,
                    marker = marker,
                    snapshot = snapshot,
                    clickThrough = clickThrough,
                )
                feedback = FeedbackMessage(
                    DesktopFeedbackTone.Success,
                    if (enabled) I18nCatalog.tr(language, "已保存并应用监控室全局热键") else I18nCatalog.tr(language, "已停用监控室全局热键"),
                )
            },
            onDismiss = { showGlobalHotkeysDialog = false },
        )
    }
}

@Composable
private fun BroadcastToolbar(
    mvState: com.liverec.desktop.multiview.MultiViewUiState,
    liveCount: Int,
    wallSessionKeys: Set<String>,
    drawerOpen: Boolean,
    scenesMenuOpen: Boolean,
    onScenesMenuOpenChange: (Boolean) -> Unit,
    autoMenuOpen: Boolean,
    onAutoMenuOpenChange: (Boolean) -> Unit,
    danmakuPopoverOpen: Boolean,
    onDanmakuPopoverOpenChange: (Boolean) -> Unit,
    roomDanmakuStyle: DanmakuStyleConfig,
    roomDanmakuFilter: DanmakuFilterConfig,
    onDanmakuStyleChange: (DanmakuStyleConfig) -> Unit,
    onDanmakuFilterChange: (DanmakuFilterConfig) -> Unit,
    isPopoutWindow: Boolean,
    isFullscreen: Boolean,
    onSelectLayout: (MultiViewLayout) -> Unit,
    onSelectQuality: (MultiViewQualityPreset) -> Unit,
    onToggleScaleMode: () -> Unit,
    onToggleDirectorCut: () -> Unit,
    danmakuDisplayMode: DanmakuDisplayMode,
    onToggleDanmakuDisplayMode: () -> Unit,
    onSetAllDanmaku: (Boolean) -> Unit,
    onArrangeFreeform: () -> Unit,
    onFillLive: () -> Unit,
    onToggleAutoFill: () -> Unit,
    onToggleAutoReplaceOffline: () -> Unit,
    onToggleAutoFocusOnSurge: () -> Unit,
    onToggleAutoPeakMark: () -> Unit,
    onToggleAutoCatchUp: () -> Unit,
    onToggleStreamHealthHud: () -> Unit,
    onToggleAudioNormalize: () -> Unit,
    onToggleMultiListenDucking: () -> Unit,
    onWallSyncMarker: () -> Unit,
    onWallSyncSplit: () -> Unit,
    onWallSyncReplay: () -> Unit,
    onOpenGlobalHotkeys: () -> Unit,
    onEnterPip: () -> Unit,
    onSetAllPaused: (Boolean) -> Unit,
    onOpenShortcuts: () -> Unit,
    onOpenSnapshots: () -> Unit,
    onSetSoloMode: (Boolean) -> Unit,
    onToggleGlobalMute: () -> Unit,
    onToggleDrawer: () -> Unit,
    onClearAll: () -> Unit,
    onOpenSaveScene: () -> Unit,
    onApplyScene: (MultiViewScenePreset) -> Unit,
    onDeleteScene: (String) -> Unit,
    onToggleAlwaysOnTop: () -> Unit,
    onToggleFullscreen: (() -> Unit)?,
    onTogglePopout: () -> Unit,
    onExitFocus: () -> Unit,
) {
    val language = LocalAppLanguage.current
    val showTitleDragBar = !isPopoutWindow && !isFullscreen
    val chromeActions = if (showTitleDragBar) LocalWindowChromeActions.current else null
    val titleEndPadding = when {
        chromeActions == null -> 10.dp
        chromeActions.isMaximized -> 6.dp
        else -> 14.dp
    }
    val controlsHeight = if (showTitleDragBar) 40.dp else 42.dp
    val assignedCount = remember(mvState.tiles) { mvState.tiles.count { !it.streamerId.isNullOrBlank() } }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(AppleColors.SidebarBackground.copy(alpha = if (isFullscreen) 0.94f else 1f)),
    ) {
        // 主窗口非全屏模式：顶部 56dp 专属标题拖动条（与侧栏及全站 DesktopTopBar 严格齐平，彻底消除 18dp 台阶错位）。
        if (showTitleDragBar) {
            val titleBarBg = if (AppleColors.isDark) AppleColors.SidebarBackground else Color(0xFFFAFBFD)
            WindowDragHandleArea(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .background(titleBarBg)
                    .testTag("multiview-window-drag-bar"),
                onDoubleClick = chromeActions?.onToggleMaximize,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 24.dp, end = titleEndPadding),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = tr("多画面监控室"),
                            fontSize = 18.sp,
                            lineHeight = 26.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppleColors.LabelPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Box(
                            modifier = Modifier
                                .width(1.5.dp)
                                .height(12.dp)
                                .clip(CircleShape)
                                .background(AppleColors.HairlineBorderLight),
                        )
                        Text(
                            text = "$assignedCount/${mvState.layout.slotCount}",
                            fontSize = 12.sp,
                            style = TabularNumberStyle,
                            color = AppleColors.LabelTertiary,
                            maxLines = 1,
                        )
                        MultiViewRecordingThroughputBadge(wallSessionKeys = wallSessionKeys)
                    }
                    Spacer(Modifier.weight(1f))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(modifier = Modifier.guideAnchor(GuideAnchorId.MULTIVIEW_POPOUT_BUTTON)) {
                            ToolbarIconAction(
                                icon = Icons.AutoMirrored.Outlined.OpenInNew,
                                tooltip = tr("在独立窗口中打开"),
                                tint = AppleColors.LabelPrimary,
                                onClick = onTogglePopout,
                            )
                        }
                        ToolbarIconAction(
                            icon = Icons.Outlined.PictureInPictureAlt,
                            tooltip = tr("极简悬浮画中画 (PiP)"),
                            tint = AppleColors.LabelSecondary,
                            onClick = onEnterPip,
                        )
                        if (chromeActions != null) {
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 2.dp)
                                    .width(0.8.dp)
                                    .height(15.dp)
                                    .background(AppleColors.HairlineBorderLight.copy(alpha = 0.55f)),
                            )
                            WindowCaptionButtons()
                        }
                    }
                }
            }
            HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.82f), thickness = 0.7.dp)
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(controlsHeight)
                .testTag("multiview-controls-bar"),
        ) {
            val compactLeft = maxWidth < 840.dp
            val showShortcutIcon = maxWidth >= 720.dp
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // 左侧监控控制区：去边框降噪的演播室工具条，窄窗自动折为图标胶囊防裁切
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val leftScroll = rememberScrollState()
                    Row(
                        modifier = Modifier
                            .horizontalScroll(leftScroll, enabled = leftScroll.maxValue > 0),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                    if (mvState.focusedSlotIndex != null) {
                        if (compactLeft) {
                            ToolbarCompactIconButton(
                                icon = Icons.Default.FullscreenExit,
                                tooltip = tr("退出聚焦 (Esc)"),
                                active = true,
                                onClick = onExitFocus,
                            )
                        } else {
                            ToolbarCompactChip(
                                text = tr("退出聚焦 (Esc)"),
                                icon = Icons.Default.FullscreenExit,
                                active = true,
                                onClick = onExitFocus,
                            )
                        }
                    }

                    // 图形化微缩布局切换组（8 种网格/竖屏联排 + 自由窗口模式，Dock 波浪放大）
                    DockScope(preset = DockPreset.CompactToolbar) { layoutDock ->
                    Row(
                        modifier = Modifier
                            .guideAnchor(GuideAnchorId.MULTIVIEW_LAYOUT_PICKER)
                            .clip(RoundedCornerShape(7.dp))
                            .background(AppleColors.SubPanelBackground)
                            .border(0.6.dp, AppleColors.HairlineBorder.copy(alpha = 0.7f), RoundedCornerShape(7.dp))
                            .padding(2.dp)
                            .dockPointerTrack(layoutDock),
                        horizontalArrangement = Arrangement.spacedBy(1.5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MultiViewLayout.entries.forEach { preset ->
                            val selected = preset == mvState.layout && mvState.focusedSlotIndex == null
                            val presetInteraction = remember(preset) { MutableInteractionSource() }
                            val presetHovered by presetInteraction.collectIsHoveredAsState()
                            val presetBg by animateColorAsState(
                                targetValue = when {
                                    selected -> AppleColors.Accent
                                    presetHovered -> AppleColors.SurfaceHover
                                    else -> Color.Transparent
                                },
                                animationSpec = AppMotion.quickTween(),
                                label = "mv_layout_bg_${preset.name}",
                            )
                            val tip = when (preset) {
                                MultiViewLayout.SINGLE -> "1"
                                MultiViewLayout.DUAL -> "1×2"
                                MultiViewLayout.ONE_PLUS_TWO -> "1+2"
                                MultiViewLayout.GRID_2X2 -> "2×2"
                                MultiViewLayout.ONE_PLUS_FIVE -> "1+5"
                                MultiViewLayout.GRID_3X3 -> "3×3"
                                MultiViewLayout.STRIP_1X3 -> tr("竖屏 3 联（1×3）")
                                MultiViewLayout.STRIP_1X4 -> tr("竖屏 4 联（1×4）")
                                MultiViewLayout.FREEFORM -> tr("自由窗口（任意拖动与调节大小）")
                            }
                            AppTooltip(tip) {
                                Box(
                                    modifier = Modifier
                                        .size(width = 22.dp, height = 22.dp)
                                        .desktopFluidScale(
                                            presetInteraction,
                                            hoverScale = 1.14f,
                                            pressScale = 0.92f,
                                            liftDp = 0.dp,
                                            dockScaleCap = 1.16f,
                                        )
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(presetBg)
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable(
                                            interactionSource = presetInteraction,
                                            indication = null,
                                            role = Role.Tab,
                                        ) {
                                            if (mvState.focusedSlotIndex != null) onExitFocus()
                                            onSelectLayout(preset)
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    LayoutMiniGlyph(
                                        layout = preset,
                                        color = if (selected) Color.White else if (presetHovered) AppleColors.LabelPrimary else AppleColors.LabelSecondary,
                                        modifier = Modifier.size(14.5.dp, 10.5.dp),
                                    )
                                }
                            }
                        }
                    }
                    }

                    if (mvState.layout == MultiViewLayout.FREEFORM) {
                        ToolbarCompactIconButton(
                            icon = Icons.Outlined.AutoAwesomeMosaic,
                            tooltip = tr("一键整齐排列自由窗口"),
                            active = false,
                            onClick = onArrangeFreeform,
                        )
                    }

                    ToolbarHairlineSeparator()

                    // 场景预设下拉
                    Box(modifier = Modifier.guideAnchor(GuideAnchorId.MULTIVIEW_SCENES_BUTTON)) {
                        if (compactLeft) {
                            ToolbarCompactIconButton(
                                icon = Icons.Outlined.Bookmarks,
                                tooltip = tr("场景"),
                                active = scenesMenuOpen,
                                onClick = { onScenesMenuOpenChange(true) },
                            )
                        } else {
                            ToolbarCompactChip(
                                text = tr("场景"),
                                icon = Icons.Outlined.Bookmarks,
                                active = scenesMenuOpen,
                                onClick = { onScenesMenuOpenChange(true) },
                            )
                        }
                        DropdownMenu(
                            expanded = scenesMenuOpen,
                            onDismissRequest = { onScenesMenuOpenChange(false) },
                        ) {
                            DropdownMenuItem(
                                text = { Text(tr("保存当前场景…"), fontSize = 12.5.sp, fontWeight = FontWeight.Medium) },
                                leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                onClick = {
                                    onScenesMenuOpenChange(false)
                                    onOpenSaveScene()
                                },
                            )
                            if (mvState.scenes.isNotEmpty()) {
                                HorizontalDivider(color = AppleColors.HairlineBorder)
                                mvState.scenes.forEach { sc ->
                                    DropdownMenuItem(
                                        text = {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Text(sc.name, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                                                IconButton(
                                                    onClick = { onDeleteScene(sc.id) },
                                                    modifier = Modifier.size(20.dp),
                                                ) {
                                                    Icon(
                                                        Icons.Default.DeleteOutline,
                                                        contentDescription = tr("删除"),
                                                        tint = AppleColors.LabelTertiary,
                                                        modifier = Modifier.size(14.dp),
                                                    )
                                                }
                                            }
                                        },
                                        onClick = {
                                            onScenesMenuOpenChange(false)
                                            onApplyScene(sc)
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // 画质减负档位（循环切换紧凑胶囊，窄屏自动折叠为图标按钮）
                    Row(
                        modifier = Modifier.guideAnchor(GuideAnchorId.MULTIVIEW_QUALITY_SCALE_GROUP),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                    val qualityLabel = when (mvState.qualityPreset) {
                        MultiViewQualityPreset.ECO -> I18nCatalog.tr(language, "省资源")
                        MultiViewQualityPreset.BALANCED -> I18nCatalog.tr(language, "均衡")
                        MultiViewQualityPreset.HIGH -> I18nCatalog.tr(language, "高清")
                    }
                    val qualityTip = tr("点击切换全局画质档位（省资源 / 均衡 / 高清；单个窗口可单独调整）")
                    val onCycleQuality: () -> Unit = {
                        val next = when (mvState.qualityPreset) {
                            MultiViewQualityPreset.ECO -> MultiViewQualityPreset.BALANCED
                            MultiViewQualityPreset.BALANCED -> MultiViewQualityPreset.HIGH
                            MultiViewQualityPreset.HIGH -> MultiViewQualityPreset.ECO
                        }
                        onSelectQuality(next)
                    }
                    if (compactLeft) {
                        ToolbarCompactIconButton(
                            icon = Icons.Outlined.HighQuality,
                            tooltip = "$qualityLabel · $qualityTip",
                            active = mvState.qualityPreset == MultiViewQualityPreset.HIGH,
                            onClick = onCycleQuality,
                        )
                    } else {
                        AppTooltip(qualityTip) {
                            ToolbarCompactChip(
                                text = qualityLabel,
                                icon = Icons.Outlined.HighQuality,
                                active = mvState.qualityPreset == MultiViewQualityPreset.HIGH,
                                onClick = onCycleQuality,
                            )
                        }
                    }

                    // 全局适应/裁切铺满切换（消除竖屏黑边；使用独立词条避免与播放器拉伸词条语义冲突）
                    val isCover = mvState.scaleMode == MultiViewScaleMode.COVER
                    val scaleTip = if (isCover) tr("当前铺满裁切，点击切回完整适应") else tr("当前完整适应，点击铺满消除竖屏黑边")
                    if (compactLeft) {
                        ToolbarCompactIconButton(
                            icon = if (isCover) Icons.Default.CropFree else Icons.Default.AspectRatio,
                            tooltip = scaleTip,
                            active = isCover,
                            onClick = onToggleScaleMode,
                        )
                    } else {
                        AppTooltip(scaleTip) {
                            ToolbarCompactChip(
                                text = if (isCover) tr("铺满") else tr("适应"),
                                icon = if (isCover) Icons.Default.CropFree else Icons.Default.AspectRatio,
                                active = isCover,
                                onClick = onToggleScaleMode,
                            )
                        }
                    }

                    val isChatStreamMode = danmakuDisplayMode == DanmakuDisplayMode.CHAT_STREAM
                    val danmakuModeLabel = if (isChatStreamMode) tr("聊天流") else tr("滚动弹幕")
                    val danmakuModeTip = tr("点击切换监控室弹幕模式（传统滚动 / 右侧聊天流，独立于录播压制设置）")
                    val danmakuModeIcon = if (isChatStreamMode) Icons.AutoMirrored.Filled.ViewSidebar else Icons.Outlined.Subtitles
                    if (compactLeft) {
                        ToolbarCompactIconButton(
                            icon = danmakuModeIcon,
                            tooltip = "$danmakuModeLabel · $danmakuModeTip",
                            active = isChatStreamMode,
                            onClick = onToggleDanmakuDisplayMode,
                        )
                    } else {
                        AppTooltip(danmakuModeTip) {
                            ToolbarCompactChip(
                                text = danmakuModeLabel,
                                icon = danmakuModeIcon,
                                active = isChatStreamMode,
                                onClick = onToggleDanmakuDisplayMode,
                            )
                        }
                    }

                    val fillLabel = tr("填充在播 ({0})", liveCount)
                    if (compactLeft) {
                        ToolbarCompactIconButton(
                            icon = Icons.Default.AutoFixHigh,
                            tooltip = fillLabel,
                            active = false,
                            onClick = onFillLive,
                        )
                    } else {
                        ToolbarCompactChip(
                            text = fillLabel,
                            icon = Icons.Default.AutoFixHigh,
                            active = false,
                            onClick = onFillLive,
                        )
                    }

                    // 1+2 / 1+5 导播切台模式：点小格直切主画面并切声（单画面与自由窗口无固定副屏不显示）
                    if (mvState.layout.supportsDirectorCut) {
                        val cutTip = tr("导播切台模式：点小格直接切上主画面并切声")
                        if (compactLeft) {
                            ToolbarCompactIconButton(
                                icon = Icons.Default.SwapHorizontalCircle,
                                tooltip = cutTip,
                                active = mvState.directorCutMode,
                                onClick = onToggleDirectorCut,
                            )
                        } else {
                            AppTooltip(cutTip) {
                                ToolbarCompactChip(
                                    text = tr("切台"),
                                    icon = Icons.Default.SwapHorizontalCircle,
                                    active = mvState.directorCutMode,
                                    onClick = onToggleDirectorCut,
                                )
                            }
                        }
                    }
                    }

                    // 自动上墙策略与监控室增强菜单
                    val autoActive = mvState.autoFillLive ||
                        mvState.autoReplaceOffline ||
                        mvState.autoFocusOnSurge ||
                        mvState.autoPeakMarkOnSurge ||
                        mvState.autoCatchUpLatency ||
                        mvState.showStreamHealthHud ||
                        mvState.audioNormalizeEnabled ||
                        mvState.multiListenDuckingEnabled
                    val autoTip = tr("自动补入与下播替换设置")
                    Box(modifier = Modifier.guideAnchor(GuideAnchorId.MULTIVIEW_AUTO_MENU)) {
                        if (compactLeft) {
                            ToolbarCompactIconButton(
                                icon = Icons.Default.Autorenew,
                                tooltip = autoTip,
                                active = autoActive,
                                onClick = { onAutoMenuOpenChange(true) },
                            )
                        } else {
                            AppTooltip(autoTip) {
                                ToolbarCompactChip(
                                    text = tr("自动"),
                                    icon = Icons.Default.Autorenew,
                                    active = autoActive,
                                    onClick = { onAutoMenuOpenChange(true) },
                                )
                            }
                        }
                        DanmakuControlPopover(
                            expanded = danmakuPopoverOpen,
                            onDismissRequest = { onDanmakuPopoverOpenChange(false) },
                            style = roomDanmakuStyle,
                            filter = roomDanmakuFilter,
                            onStyleChange = onDanmakuStyleChange,
                            onFilterChange = onDanmakuFilterChange,
                            subtitle = tr("仅作用于监控室实时弹幕，不影响主播放器与录播压制"),
                            useDarkTheme = AppleColors.isDark,
                        )
                        DropdownMenu(
                            expanded = autoMenuOpen,
                            onDismissRequest = { onAutoMenuOpenChange(false) },
                        ) {
                            DropdownMenuItem(
                                text = { Text(tr("空位自动补入在播主播"), fontSize = 12.5.sp) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (mvState.autoFillLive) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                        contentDescription = null,
                                        tint = if (mvState.autoFillLive) AppleColors.Accent else AppleColors.LabelSecondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                onClick = { onToggleAutoFill() },
                            )
                            DropdownMenuItem(
                                text = { Text(tr("下播 25 秒自动替换其他在播"), fontSize = 12.5.sp) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (mvState.autoReplaceOffline) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                        contentDescription = null,
                                        tint = if (mvState.autoReplaceOffline) AppleColors.Accent else AppleColors.LabelSecondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                onClick = { onToggleAutoReplaceOffline() },
                            )
                            DropdownMenuItem(
                                text = { Text(tr("高能爆发自动切声 / 切主屏"), fontSize = 12.5.sp) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (mvState.autoFocusOnSurge) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                        contentDescription = null,
                                        tint = if (mvState.autoFocusOnSurge) AppleColors.Accent else AppleColors.LabelSecondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                onClick = { onToggleAutoFocusOnSurge() },
                            )
                            DropdownMenuItem(
                                text = { Text(tr("高能爆发自动写入录制标记"), fontSize = 12.5.sp) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (mvState.autoPeakMarkOnSurge) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                        contentDescription = null,
                                        tint = if (mvState.autoPeakMarkOnSurge) AppleColors.Accent else AppleColors.LabelSecondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                onClick = { onToggleAutoPeakMark() },
                            )
                            DropdownMenuItem(
                                text = { Text(tr("自动防延迟漂移（平滑追齐直播）"), fontSize = 12.5.sp) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (mvState.autoCatchUpLatency) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                        contentDescription = null,
                                        tint = if (mvState.autoCatchUpLatency) AppleColors.Accent else AppleColors.LabelSecondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                onClick = { onToggleAutoCatchUp() },
                            )
                            HorizontalDivider(color = AppleColors.HairlineBorder)
                            DropdownMenuItem(
                                text = { Text(tr("全墙同步高能打点…"), fontSize = 12.5.sp) },
                                leadingIcon = { Icon(Icons.Default.Flag, contentDescription = null, tint = StatusColors.Queued, modifier = Modifier.size(16.dp)) },
                                onClick = {
                                    onAutoMenuOpenChange(false)
                                    onWallSyncMarker()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(tr("全墙同步切分段"), fontSize = 12.5.sp) },
                                leadingIcon = { Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                onClick = {
                                    onAutoMenuOpenChange(false)
                                    onWallSyncSplit()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(tr("全墙同步保存即时回放"), fontSize = 12.5.sp) },
                                leadingIcon = { Icon(Icons.Default.Replay, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                onClick = {
                                    onAutoMenuOpenChange(false)
                                    onWallSyncReplay()
                                },
                            )
                            HorizontalDivider(color = AppleColors.HairlineBorder)
                            DropdownMenuItem(
                                text = { Text(tr("显示流健康遥测浮层 (I)"), fontSize = 12.5.sp) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (mvState.showStreamHealthHud) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                        contentDescription = null,
                                        tint = if (mvState.showStreamHealthHud) AppleColors.Accent else AppleColors.LabelSecondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                onClick = { onToggleStreamHealthHud() },
                            )
                            DropdownMenuItem(
                                text = { Text(tr("响度均衡（防爆音）"), fontSize = 12.5.sp) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (mvState.audioNormalizeEnabled) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                        contentDescription = null,
                                        tint = if (mvState.audioNormalizeEnabled) AppleColors.Accent else AppleColors.LabelSecondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                onClick = { onToggleAudioNormalize() },
                            )
                            DropdownMenuItem(
                                text = { Text(tr("混听自动压低副格音量 (25%)"), fontSize = 12.5.sp) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (mvState.multiListenDuckingEnabled) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                        contentDescription = null,
                                        tint = if (mvState.multiListenDuckingEnabled) AppleColors.Accent else AppleColors.LabelSecondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                onClick = { onToggleMultiListenDucking() },
                            )
                            DropdownMenuItem(
                                text = { Text(tr("监控室弹幕样式与屏蔽…"), fontSize = 12.5.sp) },
                                leadingIcon = { Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                onClick = {
                                    onAutoMenuOpenChange(false)
                                    onDanmakuPopoverOpenChange(true)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(tr("全部格位开启弹幕"), fontSize = 12.5.sp) },
                                leadingIcon = { Icon(Icons.Outlined.Subtitles, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                onClick = {
                                    onAutoMenuOpenChange(false)
                                    onSetAllDanmaku(true)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(tr("全部格位关闭弹幕"), fontSize = 12.5.sp) },
                                leadingIcon = { Icon(Icons.Outlined.SubtitlesOff, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                onClick = {
                                    onAutoMenuOpenChange(false)
                                    onSetAllDanmaku(false)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(tr("全部暂停省流"), fontSize = 12.5.sp) },
                                leadingIcon = { Icon(Icons.Default.PauseCircleOutline, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                onClick = {
                                    onAutoMenuOpenChange(false)
                                    onSetAllPaused(true)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(tr("全部恢复画面"), fontSize = 12.5.sp) },
                                leadingIcon = { Icon(Icons.Default.PlayCircleOutline, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                onClick = {
                                    onAutoMenuOpenChange(false)
                                    onSetAllPaused(false)
                                },
                            )
                            HorizontalDivider(color = AppleColors.HairlineBorder)
                            DropdownMenuItem(
                                text = { Text(tr("极简悬浮画中画 (PiP)"), fontSize = 12.5.sp) },
                                leadingIcon = { Icon(Icons.Outlined.PictureInPictureAlt, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                onClick = {
                                    onAutoMenuOpenChange(false)
                                    onEnterPip()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(tr("全局热键设置…"), fontSize = 12.5.sp) },
                                leadingIcon = { Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                onClick = {
                                    onAutoMenuOpenChange(false)
                                    onOpenGlobalHotkeys()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(tr("打开截图文件夹"), fontSize = 12.5.sp) },
                                leadingIcon = { Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                onClick = {
                                    onAutoMenuOpenChange(false)
                                    onOpenSnapshots()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(tr("快捷键速查"), fontSize = 12.5.sp) },
                                leadingIcon = { Icon(Icons.Outlined.Keyboard, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                onClick = {
                                    onAutoMenuOpenChange(false)
                                    onOpenShortcuts()
                                },
                            )
                        }
                    }
                    }
                }

                // 右侧音频与窗口控制集群（固定贴右，窄窗下亦永不裁切，接入 Dock 波浪放大）
                DockScope(preset = DockPreset.CompactToolbar) { rightControlsDock ->
                Row(
                    modifier = Modifier
                        .guideAnchor(GuideAnchorId.MULTIVIEW_AUDIO_CONTROLS)
                        .dockPointerTrack(rightControlsDock),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    ToolbarHairlineSeparator()
                    ToolbarCompactChip(
                        text = if (mvState.soloMode) tr("单路发声") else tr("多路混听"),
                        icon = null,
                        active = !mvState.soloMode,
                        onClick = { onSetSoloMode(!mvState.soloMode) },
                    )

                    ToolbarIconAction(
                        icon = if (mvState.globalMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        tooltip = if (mvState.globalMuted) tr("取消全局静音") else tr("全局静音"),
                        tint = if (mvState.globalMuted) AppleColors.DangerText else AppleColors.LabelPrimary,
                        onClick = onToggleGlobalMute,
                    )
                    ToolbarIconAction(
                        icon = Icons.Outlined.ClearAll,
                        tooltip = tr("清空全部格位"),
                        tint = AppleColors.LabelSecondary,
                        onClick = onClearAll,
                    )
                    ToolbarIconAction(
                        icon = Icons.AutoMirrored.Filled.ViewSidebar,
                        tooltip = tr("在播主播列表"),
                        tint = if (drawerOpen) AppleColors.Accent else AppleColors.LabelPrimary,
                        onClick = onToggleDrawer,
                    )
                    if (showShortcutIcon) {
                        ToolbarIconAction(
                            icon = Icons.Outlined.Keyboard,
                            tooltip = tr("快捷键速查"),
                            tint = AppleColors.LabelSecondary,
                            onClick = onOpenShortcuts,
                        )
                    }
                    if (isPopoutWindow) {
                        ToolbarIconAction(
                            icon = Icons.Outlined.PictureInPictureAlt,
                            tooltip = tr("切换为极简悬浮画中画 (PiP)"),
                            tint = AppleColors.LabelSecondary,
                            onClick = onEnterPip,
                        )
                        ToolbarIconAction(
                            icon = Icons.Default.PushPin,
                            tooltip = if (mvState.popoutAlwaysOnTop) tr("取消窗口置顶") else tr("窗口置顶"),
                            tint = if (mvState.popoutAlwaysOnTop) AppleColors.Accent else AppleColors.LabelSecondary,
                            onClick = onToggleAlwaysOnTop,
                        )
                        if (onToggleFullscreen != null) {
                            ToolbarIconAction(
                                icon = if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                tooltip = if (isFullscreen) tr("退出全屏 (F11)") else tr("真全屏监控 (F11)"),
                                tint = if (isFullscreen) AppleColors.Accent else AppleColors.LabelPrimary,
                                onClick = onToggleFullscreen,
                            )
                        }
                    }
                    if (!showTitleDragBar) {
                        ToolbarIconAction(
                            icon = if (isPopoutWindow) Icons.AutoMirrored.Filled.CallReceived else Icons.AutoMirrored.Outlined.OpenInNew,
                            tooltip = if (isPopoutWindow) tr("召回到主窗口") else tr("在独立窗口中打开"),
                            tint = AppleColors.LabelPrimary,
                            onClick = onTogglePopout,
                        )
                    }
                }
                }
            }
        }
        HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.7f), thickness = 0.7.dp)
    }
}

@Composable
private fun ToolbarHairlineSeparator() {
    Box(
        modifier = Modifier
            .padding(horizontal = 2.dp)
            .width(0.8.dp)
            .height(14.dp)
            .background(AppleColors.HairlineBorderLight.copy(alpha = 0.45f)),
    )
}

@Composable
private fun ToolbarCompactChip(
    text: String,
    icon: ImageVector?,
    active: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(
        targetValue = if (active) AppleColors.AccentSoft else Color.Transparent,
        animationSpec = AppMotion.quickTween(),
        label = "mv_chip_bg",
    )
    val chipShape = RoundedCornerShape(6.dp)
    Row(
        modifier = Modifier
            .height(26.dp)
            .desktopFluidScale(
                interaction,
                hoverScale = 1.05f,
                pressScale = 0.95f,
                dockScaleCap = 1.07f,
            )
            .clip(chipShape)
            .background(bg)
            .cursorRevealGlass(
                shape = chipShape,
                tintColor = if (active) AppleColors.Accent else null,
                fillPeakAlpha = if (AppleColors.isDark) 0.13f else 0.07f,
                borderPeakAlpha = if (AppleColors.isDark) 0.54f else 0.40f,
                minRadiusDp = 38.dp,
                maxRadiusDp = 66.dp,
            )
            .then(
                if (active) {
                    Modifier.border(0.6.dp, AppleColors.Accent.copy(alpha = 0.45f), chipShape)
                } else {
                    Modifier
                },
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (active) AppleColors.Accent else if (hovered) AppleColors.LabelPrimary else AppleColors.LabelSecondary,
                modifier = Modifier.size(13.dp),
            )
        }
        Text(
            text = text,
            fontSize = 11.5.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            color = if (active) AppleColors.Accent else AppleColors.LabelPrimary,
            style = TabularNumberStyle,
            maxLines = 1,
        )
    }
}

@Composable
private fun ToolbarCompactIconButton(
    icon: ImageVector,
    tooltip: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        targetValue = if (active) AppleColors.AccentSoft else Color.Transparent,
        animationSpec = AppMotion.quickTween(),
        label = "mv_compact_icon_bg",
    )
    val iconShape = RoundedCornerShape(6.dp)
    AppTooltip(tooltip) {
        Box(
            modifier = Modifier
                .size(width = 27.dp, height = 26.dp)
                .desktopFluidScale(
                    interaction,
                    hoverScale = 1.13f,
                    pressScale = 0.92f,
                    dockScaleCap = 1.16f,
                )
                .clip(iconShape)
                .background(bg)
                .cursorRevealGlass(
                    shape = iconShape,
                    tintColor = if (active) AppleColors.Accent else null,
                    fillPeakAlpha = if (AppleColors.isDark) 0.14f else 0.08f,
                    borderPeakAlpha = if (AppleColors.isDark) 0.54f else 0.40f,
                    minRadiusDp = 28.dp,
                    maxRadiusDp = 38.dp,
                )
                .then(
                    if (active) {
                        Modifier.border(0.6.dp, AppleColors.Accent.copy(alpha = 0.45f), iconShape)
                    } else {
                        Modifier
                    },
                )
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = tooltip,
                tint = if (active) AppleColors.Accent else AppleColors.LabelPrimary,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
private fun ToolbarIconAction(
    icon: ImageVector,
    tooltip: String,
    tint: Color,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val actionShape = RoundedCornerShape(7.dp)
    AppTooltip(tooltip) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .desktopFluidScale(
                    interaction,
                    hoverScale = 1.15f,
                    pressScale = 0.92f,
                    dockScaleCap = 1.18f,
                )
                .clip(actionShape)
                .cursorRevealGlass(
                    shape = actionShape,
                    fillPeakAlpha = if (AppleColors.isDark) 0.14f else 0.08f,
                    borderPeakAlpha = if (AppleColors.isDark) 0.54f else 0.40f,
                    minRadiusDp = 28.dp,
                    maxRadiusDp = 38.dp,
                )
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(imageVector = icon, contentDescription = tooltip, tint = tint, modifier = Modifier.size(16.dp))
        }
    }
}

/**
 * 图形化微缩布局图标（15x11dp 纯矢量矩形块，含 6 种网格 + 自由窗口叠层图标）。
 */
@Composable
private fun LayoutMiniGlyph(
    layout: MultiViewLayout,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val g = 1.4.dp.toPx()
        val r = CornerRadius(1.2.dp.toPx())
        val w = size.width
        val h = size.height
        fun cell(x: Float, y: Float, cw: Float, ch: Float, alpha: Float = 1f) {
            drawRoundRect(color = color.copy(alpha = alpha), topLeft = Offset(x, y), size = Size(cw, ch), cornerRadius = r)
        }
        when (layout) {
            MultiViewLayout.SINGLE -> cell(0f, 0f, w, h)
            MultiViewLayout.DUAL -> {
                val cw = (w - g) / 2f
                cell(0f, 0f, cw, h)
                cell(cw + g, 0f, cw, h)
            }
            MultiViewLayout.ONE_PLUS_TWO -> {
                val leftW = (w - g) * 0.64f
                val rightW = w - g - leftW
                val sh = (h - g) / 2f
                cell(0f, 0f, leftW, h)
                cell(leftW + g, 0f, rightW, sh)
                cell(leftW + g, sh + g, rightW, sh)
            }
            MultiViewLayout.GRID_2X2 -> {
                val cw = (w - g) / 2f
                val ch = (h - g) / 2f
                cell(0f, 0f, cw, ch); cell(cw + g, 0f, cw, ch)
                cell(0f, ch + g, cw, ch); cell(cw + g, ch + g, cw, ch)
            }
            MultiViewLayout.ONE_PLUS_FIVE -> {
                val topH = (h - g) * 0.64f
                val botH = h - g - topH
                val heroW = (w - g) * 0.64f
                val sideW = w - g - heroW
                val sideH = (topH - g) / 2f
                cell(0f, 0f, heroW, topH)
                cell(heroW + g, 0f, sideW, sideH)
                cell(heroW + g, sideH + g, sideW, sideH)
                val bw = (w - g * 2f) / 3f
                for (i in 0..2) cell(i * (bw + g), topH + g, bw, botH)
            }
            MultiViewLayout.GRID_3X3 -> {
                val cw = (w - g * 2f) / 3f
                val ch = (h - g * 2f) / 3f
                for (row in 0..2) {
                    for (col in 0..2) {
                        cell(col * (cw + g), row * (ch + g), cw, ch)
                    }
                }
            }
            MultiViewLayout.STRIP_1X3 -> {
                val cw = (w - g * 2f) / 3f
                for (col in 0..2) cell(col * (cw + g), 0f, cw, h)
            }
            MultiViewLayout.STRIP_1X4 -> {
                val cw = (w - g * 3f) / 4f
                for (col in 0..3) cell(col * (cw + g), 0f, cw, h)
            }
            MultiViewLayout.FREEFORM -> {
                // 叠层自由窗口图标：后窗柔和半透 + 前窗清晰置顶
                cell(0f, 0f, w * 0.62f, h * 0.66f, alpha = 0.55f)
                cell(w * 0.34f, h * 0.30f, w * 0.66f, h * 0.70f, alpha = 1f)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
private fun MultiViewTileCell(
    tile: MultiViewTileSnapshot,
    streamer: Streamer?,
    displayName: String,
    roomTitle: String?,
    recSummary: TileRecSummary?,
    replaySummary: TileReplaySummary?,
    avatarUrl: String?,
    slotCount: Int,
    isFocused: Boolean,
    isSelected: Boolean,
    isFreeformWindow: Boolean,
    freeformMoveModifier: Modifier,
    directorCutEnabled: Boolean,
    showStreamHealthHud: Boolean,
    snapshotFlash: Boolean,
    isDraggingSource: Boolean,
    isDragTarget: Boolean,
    dragTargetLabel: String,
    wheelVolumePercent: Int?,
    onBoundsChanged: (Rect) -> Unit,
    onDragStart: () -> Unit,
    onDragPosition: (Offset) -> Unit,
    onDragFinish: () -> Unit,
    onDragCancel: () -> Unit,
    onWheelVolumeDelta: (Float) -> Unit,
    onPickStreamer: () -> Unit,
    onSelectAudio: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onVolumeCommit: () -> Unit,
    onToggleScaleMode: () -> Unit,
    onCatchUpLatency: () -> Unit,
    onSwitchNextLine: () -> Unit,
    onRotate90: () -> Unit,
    onToggleMirror: () -> Unit,
    onCycleZoom: () -> Unit,
    onToggleNightDim: () -> Unit,
    onResetVisualTransform: () -> Unit,
    onSelectQualityPresetOverride: (MultiViewQualityPreset?) -> Unit,
    onSelectStreamQualityOverride: (Int?, String) -> Unit,
    onTogglePause: () -> Unit,
    onSnapshot: () -> Unit,
    onOpenSnapshotFolder: () -> Unit,
    onToggleFocus: () -> Unit,
    onPromoteToHero: () -> Unit,
    onToggleDanmaku: () -> Unit,
    danmakuStyle: DanmakuStyleConfig,
    onToggleDanmakuDisplayMode: () -> Unit,
    onRefresh: () -> Unit,
    onRemove: () -> Unit,
    onToggleRecord: () -> Unit,
    onAddMarker: () -> Unit,
    onSplitSegment: () -> Unit,
    onToggleReplay: () -> Unit,
    onSaveReplay: () -> Unit,
    onForwardCapture: () -> Unit,
    onOpenInBrowser: () -> Unit,
    onOpenStreamExternal: () -> Unit,
    onOpenDanmakuStyle: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val language = LocalAppLanguage.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var qualityMenuOpen by remember(tile.slotIndex, tile.streamerId) { mutableStateOf(false) }
    val showChrome = hovered || qualityMenuOpen
    val isRecording = recSummary != null && recSummary.phase == Phase.RECORDING
    val isRecordingActive = recSummary != null && recSummary.phase != Phase.IDLE
    val isReplaying = replaySummary != null && replaySummary.phase == ReplayPhase.BUFFERING
    val isSurgeHot = tile.danmakuSurgeActive || replaySummary?.surgeCapturing == true
    val danmakuSupported = streamer != null && DanmakuClients.supports(streamer.platform)
    val hasCustomQuality = tile.qualityPresetOverride != null || tile.streamQualityOverride != null
    var myBounds by remember { mutableStateOf(Rect.Zero) }

    val targetBorderColor = when {
        isDragTarget -> AppleColors.Accent
        isSurgeHot -> StatusColors.Queued
        isRecording -> StatusColors.Recording.copy(alpha = 0.88f)
        tile.audioEnabled -> AppleColors.Accent.copy(alpha = 0.82f)
        isSelected -> Color.White.copy(alpha = 0.44f)
        showChrome -> Color.White.copy(alpha = 0.24f)
        else -> Color.White.copy(alpha = 0.085f)
    }
    val borderColor by animateColorAsState(
        targetValue = targetBorderColor,
        animationSpec = tween(160, easing = AppMotion.EaseOutFluid),
        label = "tile_border_color",
    )
    val borderWidth = when {
        isDragTarget || isSurgeHot -> 2.dp
        isRecording || tile.audioEnabled -> 1.4.dp
        isSelected || showChrome -> 1.dp
        else -> 0.75.dp
    }
    val shape = RoundedCornerShape(8.dp)

    // 必须把来自父容器的 modifier 放在最外层直接子节点 Box 上，
    // 保证 ContextMenuArea 不会截断外部布局约束与测试语义边界。
    Box(
        modifier = modifier.testTag("multiview-tile-${tile.slotIndex}"),
    ) {
        ContextMenuArea(
            items = {
                if (streamer == null) {
                    listOf(ContextMenuItem(I18nCatalog.tr(language, "选择主播上墙")) { onPickStreamer() })
                } else {
                    buildList {
                        add(ContextMenuItem(I18nCatalog.tr(language, "设为发声格")) { onSelectAudio() })
                        add(
                            ContextMenuItem(
                                if (isFocused) I18nCatalog.tr(language, "退出单格聚焦") else I18nCatalog.tr(language, "单格放大聚焦"),
                            ) { onToggleFocus() },
                        )
                        add(
                            ContextMenuItem(
                                if (isRecordingActive) I18nCatalog.tr(language, "停止录制") else I18nCatalog.tr(language, "立即开录"),
                            ) { onToggleRecord() },
                        )
                        if (isRecording) {
                            add(ContextMenuItem(I18nCatalog.tr(language, "记录高能打点")) { onAddMarker() })
                            add(ContextMenuItem(I18nCatalog.tr(language, "不断流切分段")) { onSplitSegment() })
                        }
                        add(ContextMenuItem(I18nCatalog.tr(language, "独立画质与清晰度设置…")) { qualityMenuOpen = true })
                        if (tile.phase == MultiViewTilePhase.PLAYING) {
                            add(ContextMenuItem(I18nCatalog.tr(language, "无感追齐最新直播 (L)")) { onCatchUpLatency() })
                        }
                        if (tile.candidateLineCount > 1) {
                            add(
                                ContextMenuItem(
                                    I18nCatalog.format(
                                        language,
                                        "切换备用线路（当前 {0}/{1}）",
                                        tile.activeLineIndex + 1,
                                        tile.candidateLineCount,
                                    ),
                                ) { onSwitchNextLine() },
                            )
                        }
                        add(
                            ContextMenuItem(
                                if (tile.scaleMode == MultiViewScaleMode.COVER) {
                                    I18nCatalog.tr(language, "画面切换为完整适应")
                                } else {
                                    I18nCatalog.tr(language, "画面铺满裁切（去黑边）")
                                },
                            ) { onToggleScaleMode() },
                        )
                        val vt = tile.visualTransform
                        add(
                            ContextMenuItem(
                                I18nCatalog.format(language, "旋转画面 90°（当前 {0}°）", vt.rotationDegrees),
                            ) { onRotate90() },
                        )
                        add(
                            ContextMenuItem(
                                if (vt.mirrored) I18nCatalog.tr(language, "关闭水平镜像") else I18nCatalog.tr(language, "开启水平镜像"),
                            ) { onToggleMirror() },
                        )
                        add(
                            ContextMenuItem(
                                I18nCatalog.format(
                                    language,
                                    "局部放大（当前 {0}×）",
                                    String.format(java.util.Locale.ROOT, "%.1f", vt.zoom),
                                ),
                            ) { onCycleZoom() },
                        )
                        add(
                            ContextMenuItem(
                                if (vt.nightDimmed) I18nCatalog.tr(language, "关闭暗光护眼") else I18nCatalog.tr(language, "开启暗光护眼"),
                            ) { onToggleNightDim() },
                        )
                        if (!vt.isDefault) {
                            add(ContextMenuItem(I18nCatalog.tr(language, "复原画面增强")) { onResetVisualTransform() })
                        }
                        if (tile.phase == MultiViewTilePhase.PLAYING) {
                            add(ContextMenuItem(I18nCatalog.tr(language, "截图并复制剪贴板")) { onSnapshot() })
                        }
                        add(ContextMenuItem(I18nCatalog.tr(language, "打开截图文件夹")) { onOpenSnapshotFolder() })
                        add(
                            ContextMenuItem(
                                if (tile.paused) I18nCatalog.tr(language, "恢复画面") else I18nCatalog.tr(language, "暂停画面省流"),
                            ) { onTogglePause() },
                        )
                        if (tile.slotIndex > 0 && slotCount > 1 && !isFreeformWindow) {
                            add(ContextMenuItem(I18nCatalog.tr(language, "移至主画面（第 1 格）")) { onPromoteToHero() })
                        }
                        add(ContextMenuItem(I18nCatalog.tr(language, "更换该格主播")) { onPickStreamer() })
                        if (danmakuSupported) {
                            add(
                                ContextMenuItem(
                                    if (tile.danmakuEnabled) I18nCatalog.tr(language, "关闭实时弹幕") else I18nCatalog.tr(language, "开启实时弹幕"),
                                ) { onToggleDanmaku() },
                            )
                            val targetModeLabel = if (danmakuStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM) {
                                I18nCatalog.tr(language, "传统滚动")
                            } else {
                                I18nCatalog.tr(language, "右侧聊天流")
                            }
                            add(
                                ContextMenuItem(
                                    I18nCatalog.format(language, "本格弹幕模式：{0}", targetModeLabel),
                                ) { onToggleDanmakuDisplayMode() },
                            )
                            if (onOpenDanmakuStyle != null) {
                                add(
                                    ContextMenuItem(I18nCatalog.tr(language, "监控室弹幕样式与屏蔽…")) { onOpenDanmakuStyle() },
                                )
                            }
                        }
                        if (!isRecordingActive) {
                            add(
                                ContextMenuItem(
                                    if (isReplaying) I18nCatalog.tr(language, "停止即时回放缓冲") else I18nCatalog.tr(language, "开启即时回放缓冲"),
                                ) { onToggleReplay() },
                            )
                        }
                        if (isReplaying) {
                            add(ContextMenuItem(I18nCatalog.tr(language, "立即保存即时回放")) { onSaveReplay() })
                            add(ContextMenuItem(I18nCatalog.tr(language, "前瞻抓拍（保前+续录）")) { onForwardCapture() })
                        }
                        add(ContextMenuItem(I18nCatalog.tr(language, "用外部播放器打开直播流")) { onOpenStreamExternal() })
                        add(ContextMenuItem(I18nCatalog.tr(language, "在浏览器中打开直播间")) { onOpenInBrowser() })
                        add(ContextMenuItem(I18nCatalog.tr(language, "刷新直播流")) { onRefresh() })
                        add(ContextMenuItem(I18nCatalog.tr(language, "移出格位")) { onRemove() })
                    }
                }
            },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { coords ->
                        val rect = coords.boundsInRoot()
                        myBounds = rect
                        onBoundsChanged(rect)
                    }
                    .alpha(if (isDraggingSource) 0.52f else 1f)
                    .clip(shape)
                    .background(if (streamer == null) Color(0xFF0C0F15) else Color(0xFF05070A))
                    .border(borderWidth, borderColor, shape)
                    .hoverable(interaction)
                    .onPointerEvent(PointerEventType.Scroll) { ev ->
                        if (streamer != null) {
                            val dy = ev.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                            if (dy != 0f) {
                                onWheelVolumeDelta(if (dy < 0f) 0.05f else -0.05f)
                            }
                        }
                    }
                    .then(
                        if (isFreeformWindow) {
                            freeformMoveModifier
                        } else {
                            Modifier.pointerInput(tile.slotIndex, streamer != null, isFocused, slotCount) {
                                if (streamer == null || isFocused || slotCount <= 1) return@pointerInput
                                try {
                                    detectDragGestures(
                                        onDragStart = { onDragStart() },
                                        onDrag = { change, _ ->
                                            change.consume()
                                            onDragPosition(myBounds.topLeft + change.position)
                                        },
                                        onDragEnd = { onDragFinish() },
                                        onDragCancel = { onDragCancel() },
                                    )
                                } finally {
                                    onDragCancel()
                                }
                            }
                        },
                    )
                    .combinedClickable(
                        onClick = {
                            when {
                                streamer == null -> onPickStreamer()
                                !isFocused && directorCutEnabled && tile.slotIndex > 0 -> onPromoteToHero()
                                tile.paused -> onTogglePause()
                                else -> onSelectAudio()
                            }
                        },
                        onDoubleClick = { if (streamer != null) onToggleFocus() },
                    ),
            ) {
            if (streamer == null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(9.dp),
                ) {
                    Text(
                        text = "${tile.slotIndex + 1}",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        style = TabularNumberStyle,
                        color = Color.White.copy(alpha = if (hovered) 0.55f else 0.28f),
                    )
                }
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val ringBg by animateColorAsState(
                        targetValue = if (hovered) AppleColors.Accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.04f),
                        animationSpec = tween(140, easing = AppMotion.EaseOutFluid),
                        label = "empty_slot_ring",
                    )
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(ringBg)
                            .border(
                                0.8.dp,
                                if (hovered) AppleColors.Accent.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.12f),
                                CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            tint = if (hovered) AppleColors.Accent else Color.White.copy(alpha = 0.58f),
                            modifier = Modifier.size(17.dp),
                        )
                    }
                    Text(
                        text = tr("第 {0} 格 · 点击添加主播", tile.slotIndex + 1),
                        fontSize = 11.sp,
                        color = Color.White.copy(alpha = if (hovered) 0.72f else 0.38f),
                    )
                }
            } else {
                // 视频画布（零重组 + 双引擎一致画面增强变换）
                if (tile.phase == MultiViewTilePhase.PLAYING) {
                    LiveVideoCanvas(
                        frameState = MultiViewController.frameStateFor(tile.slotIndex),
                        visualTransform = tile.visualTransform,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    TilePlaceholderContent(
                        tile = tile,
                        streamer = streamer,
                        displayName = displayName,
                        avatarUrl = avatarUrl,
                        onRefresh = onRefresh,
                        onSwitchNextLine = onSwitchNextLine,
                        onResume = onTogglePause,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }

                // 顶部极简演播室名牌条：非悬停时保持克制清透，仅留核心状态；次级徽标与操作按钮悬停平滑淡显
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.Black.copy(alpha = if (showChrome) 0.72f else 0.42f),
                                    Color.Transparent,
                                ),
                            ),
                        )
                        .padding(horizontal = 8.dp, vertical = 5.5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (slotCount > 1) {
                        Text(
                            text = "${tile.slotIndex + 1}",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            style = TabularNumberStyle,
                            color = Color.White.copy(alpha = if (showChrome) 0.72f else 0.45f),
                        )
                    }
                    if (directorCutEnabled && tile.slotIndex == 0 && !isFocused) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(AppleColors.Accent.copy(alpha = 0.88f))
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                        ) {
                            Text(
                                text = "PGM",
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(5.5.dp)
                            .clip(CircleShape)
                            .background(PlatformBrand.colorOf(streamer.platform)),
                    )
                    Text(
                        text = displayName.ifBlank { streamer.label },
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White.copy(alpha = 0.94f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (showChrome && !roomTitle.isNullOrBlank() && myBounds.width >= 380f) {
                        Text(
                            text = "· $roomTitle",
                            fontSize = 10.5.sp,
                            color = Color.White.copy(alpha = 0.56f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 180.dp),
                        )
                    }
                    // 画质独立微标：悬停或已设置独立画质时可见，点击直接展开本窗口画质菜单
                    val shownQuality = tile.qualityLabel?.takeIf { it.isNotBlank() && tile.phase == MultiViewTilePhase.PLAYING }
                    val qualityBadgeText = shownQuality ?: if (hasCustomQuality) {
                        when (tile.effectiveQualityPreset) {
                            MultiViewQualityPreset.ECO -> tr("省资源")
                            MultiViewQualityPreset.BALANCED -> tr("均衡")
                            MultiViewQualityPreset.HIGH -> tr("高清")
                        }
                    } else {
                        null
                    }
                    if (qualityBadgeText != null && (showChrome || hasCustomQuality)) {
                        Box {
                            AppTooltip(tr("点击调整本窗口独立画质与清晰度")) {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(
                                            if (hasCustomQuality) AppleColors.Accent.copy(alpha = 0.24f)
                                            else Color.White.copy(alpha = 0.12f),
                                        )
                                        .border(
                                            0.5.dp,
                                            if (hasCustomQuality) AppleColors.Accent.copy(alpha = 0.55f)
                                            else Color.White.copy(alpha = 0.12f),
                                            RoundedCornerShape(4.dp),
                                        )
                                        .clickable { qualityMenuOpen = true }
                                        .padding(horizontal = 4.5.dp, vertical = 1.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Text(
                                        text = qualityBadgeText,
                                        fontSize = 9.5.sp,
                                        fontWeight = if (hasCustomQuality) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (hasCustomQuality) AppleColors.Accent else Color.White.copy(alpha = 0.86f),
                                        maxLines = 1,
                                    )
                                }
                            }
                            TileQualityDropdownMenu(
                                expanded = qualityMenuOpen,
                                onDismissRequest = { qualityMenuOpen = false },
                                streamer = streamer,
                                tile = tile,
                                onSelectPreset = { preset ->
                                    qualityMenuOpen = false
                                    onSelectQualityPresetOverride(preset)
                                },
                                onSelectStreamQuality = { code, label ->
                                    qualityMenuOpen = false
                                    onSelectStreamQualityOverride(code, label)
                                },
                            )
                        }
                    } else if (qualityMenuOpen) {
                        // 右键或底栏触发但无顶部角标时的锚点菜单
                        Box {
                            TileQualityDropdownMenu(
                                expanded = qualityMenuOpen,
                                onDismissRequest = { qualityMenuOpen = false },
                                streamer = streamer,
                                tile = tile,
                                onSelectPreset = { preset ->
                                    qualityMenuOpen = false
                                    onSelectQualityPresetOverride(preset)
                                },
                                onSelectStreamQuality = { code, label ->
                                    qualityMenuOpen = false
                                    onSelectStreamQualityOverride(code, label)
                                },
                            )
                        }
                    }
                    if (tile.isLocalRelay && showChrome) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(AppleColors.Accent.copy(alpha = 0.22f))
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                        ) {
                            Text(
                                text = tr("同源"),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppleColors.Accent,
                                maxLines = 1,
                            )
                        }
                    }
                    if (tile.danmakuSurgeActive && tile.danmakuSurgeRatio >= 1.5f) {
                        val ratioText = String.format(java.util.Locale.ROOT, "%.1f", tile.danmakuSurgeRatio)
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(StatusColors.Queued.copy(alpha = 0.90f))
                                .padding(horizontal = 4.5.dp, vertical = 1.dp),
                        ) {
                            Text(
                                text = "🔥 ${ratioText}×",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                style = TabularNumberStyle,
                                color = Color.White,
                                maxLines = 1,
                            )
                        }
                    }
                    if (tile.paused) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(StatusColors.Queued.copy(alpha = 0.85f))
                                .padding(horizontal = 4.5.dp, vertical = 1.dp),
                        ) {
                            Text(
                                text = tr("已休眠"),
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                maxLines = 1,
                            )
                        }
                    }
                    val activeRecSummary = recSummary?.takeIf { it.phase == Phase.RECORDING }
                    val activeReplaySummary = replaySummary?.takeIf { it.phase == ReplayPhase.BUFFERING }
                    if (activeRecSummary != null) {
                        TileRecordingClockBadge(sessionKey = activeRecSummary.sessionKey)
                    } else if (activeReplaySummary != null) {
                        TileReplayBadge(sessionKey = activeReplaySummary.sessionKey)
                    }
                    if (tile.audioEnabled) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = null,
                            tint = AppleColors.Accent,
                            modifier = Modifier.size(12.5.dp),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    AnimatedVisibility(
                        visible = showChrome,
                        enter = fadeIn(tween(130, easing = AppMotion.EaseOutFluid)),
                        exit = fadeOut(tween(100, easing = AppMotion.EaseOutFluid)),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            if (tile.slotIndex > 0 && slotCount > 1 && !isFocused && !isFreeformWindow) {
                                TileHudIconButton(
                                    icon = Icons.Default.NorthWest,
                                    tooltip = tr("移至主画面（第 1 格）"),
                                    onClick = onPromoteToHero,
                                )
                            }
                            TileHudIconButton(
                                icon = Icons.Default.SwapHoriz,
                                tooltip = tr("更换该格主播"),
                                onClick = onPickStreamer,
                            )
                            TileHudIconButton(
                                icon = Icons.Default.Refresh,
                                tooltip = tr("刷新直播流"),
                                onClick = onRefresh,
                            )
                            TileHudIconButton(
                                icon = Icons.Default.Close,
                                tooltip = tr("移出格位"),
                                onClick = onRemove,
                            )
                        }
                    }
                }

                // 叶子级流健康遥测浮层（右上角，仅开启 HUD 时渲染，1Hz 更新零父树重组）
                if (showStreamHealthHud && (tile.phase == MultiViewTilePhase.PLAYING || tile.phase == MultiViewTilePhase.AUDIO_ONLY)) {
                    TileStreamHealthHud(
                        healthState = MultiViewController.healthStateFor(tile.slotIndex),
                        isLocalRelay = tile.isLocalRelay,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = if (showChrome) 32.dp else 28.dp, end = 8.dp),
                    )
                }

                // 叶子级关键词雷达命中高亮边框与提醒角标（零父树重组）
                TileKeywordAlertOverlay(
                    slotIndex = tile.slotIndex,
                    modifier = Modifier.fillMaxSize(),
                )

                // 左下角实时 VU 音频电平光条（libmpv + FFmpeg 双引擎均实时跳动；无声时自动静隐不留死黑条）
                if (tile.phase == MultiViewTilePhase.PLAYING || tile.phase == MultiViewTilePhase.AUDIO_ONLY) {
                    LiveVuMeterBar(
                        levelState = MultiViewController.audioLevelStateFor(tile.slotIndex),
                        audible = tile.audioEnabled,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 8.dp, bottom = if (showChrome) 42.dp else 8.dp)
                            .width(42.dp)
                            .height(3.5.dp),
                    )
                }

                // 双模式实时弹幕浮层（独立叶子 State 订阅，切格换位不断流且精确适配 FIT / COVER 画幅）
                if (tile.danmakuEnabled) {
                    val density = LocalDensity.current
                    MultiViewLiveDanmakuOverlay(
                        slotIndex = tile.slotIndex,
                        streamerId = tile.streamerId,
                        sessionPlatform = streamer?.platform,
                        danmakuStyle = danmakuStyle,
                        scaleMode = tile.scaleMode,
                        topHudInsetPx = with(density) { 30.dp.toPx() },
                        bottomHudInsetPx = with(density) { (if (showChrome) 46.dp else 14.dp).toPx() },
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                // 滚轮音量瞬态提示胶囊
                if (wheelVolumePercent != null) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0xD90D1016))
                            .border(0.7.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(999.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = if (wheelVolumePercent == 0) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = if (!tile.audioEnabled && wheelVolumePercent > 0) {
                                tr("已静音 · {0}%", wheelVolumePercent)
                            } else {
                                "$wheelVolumePercent%"
                            },
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TabularNumberStyle,
                            color = Color.White,
                        )
                    }
                }

                // 底部磨砂悬浮胶囊控制条（分组清晰 + 流畅滑入淡出）
                val tileWidthDp = with(LocalDensity.current) { myBounds.width.toDp() }
                val compactHoverBar = myBounds.width > 0f && tileWidthDp < 340.dp
                AnimatedVisibility(
                    visible = showChrome,
                    enter = fadeIn(tween(145, easing = AppMotion.EaseOutFluid)) +
                        slideInVertically(tween(155, easing = AppMotion.EaseOutFluid)) { 8 },
                    exit = fadeOut(tween(110, easing = AppMotion.EaseOutFluid)) +
                        slideOutVertically(tween(110, easing = AppMotion.EaseOutFluid)) { 6 },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0xDC0D1016))
                            .border(0.7.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(999.dp))
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = if (compactHoverBar) 6.dp else 9.dp, vertical = 3.5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (compactHoverBar) 2.dp else 3.5.dp),
                    ) {
                        TileHudIconButton(
                            icon = if (tile.audioEnabled) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                            tooltip = if (tile.audioEnabled) tr("声音已开（点击切换）") else tr("切换声音到此格"),
                            tint = if (tile.audioEnabled) AppleColors.Accent else Color.White,
                            onClick = onSelectAudio,
                        )
                        if (!compactHoverBar) {
                            Box(
                                modifier = Modifier
                                    .pointerInput(Unit) {
                                        detectDragGestures(
                                            onDrag = { change, _ -> change.consume() },
                                        )
                                    },
                            ) {
                                DesktopSlider(
                                    value = tile.volume,
                                    onValueChange = onVolumeChange,
                                    onValueChangeFinished = onVolumeCommit,
                                    modifier = Modifier.width(62.dp).height(20.dp),
                                    activeTrackColor = AppleColors.Accent,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.25f),
                                )
                            }
                        }

                        TileDockSeparator()

                        TileHudIconButton(
                            icon = if (isRecordingActive) Icons.Default.StopCircle else Icons.Default.FiberManualRecord,
                            tooltip = if (isRecordingActive) tr("停止录制 (R)") else tr("立即开录 (R)"),
                            tint = if (isRecordingActive) StatusColors.Recording else Color.White,
                            onClick = onToggleRecord,
                        )
                        if (isRecording) {
                            TileHudIconButton(
                                icon = Icons.Default.Flag,
                                tooltip = tr("记录高能打点 (B)"),
                                tint = StatusColors.Queued,
                                onClick = onAddMarker,
                            )
                            TileHudIconButton(
                                icon = Icons.Default.ContentCut,
                                tooltip = if (recSummary?.splitPending == true) tr("正在等待关键帧切段…") else tr("不断流切分段 (K)"),
                                tint = if (recSummary?.splitPending == true) AppleColors.Accent else Color.White,
                                onClick = onSplitSegment,
                            )
                        }
                        if (isReplaying) {
                            TileHudIconButton(
                                icon = Icons.Default.Replay,
                                tooltip = tr("立即保存即时回放 (E)"),
                                tint = StatusColors.Info,
                                onClick = onSaveReplay,
                            )
                            TileHudIconButton(
                                icon = Icons.Default.FastForward,
                                tooltip = tr("前瞻抓拍（保前+续录）"),
                                tint = StatusColors.Queued,
                                onClick = onForwardCapture,
                            )
                        }

                        TileDockSeparator()

                        TileHudIconButton(
                            icon = Icons.Outlined.HighQuality,
                            tooltip = tr("本窗口独立画质与清晰度"),
                            tint = if (hasCustomQuality) AppleColors.Accent else Color.White,
                            onClick = { qualityMenuOpen = true },
                        )
                        if (tile.phase == MultiViewTilePhase.PLAYING) {
                            TileHudIconButton(
                                icon = Icons.Outlined.PhotoCamera,
                                tooltip = tr("截图并复制剪贴板 (S)"),
                                tint = Color.White,
                                onClick = onSnapshot,
                            )
                        }
                        TileHudIconButton(
                            icon = if (tile.paused) Icons.Default.PlayArrow else Icons.Default.Pause,
                            tooltip = if (tile.paused) tr("恢复画面 (P)") else tr("暂停画面省流 (P)"),
                            tint = if (tile.paused) StatusColors.Queued else Color.White,
                            onClick = onTogglePause,
                        )
                        TileHudIconButton(
                            icon = if (tile.scaleMode == MultiViewScaleMode.COVER) Icons.Default.CropFree else Icons.Default.AspectRatio,
                            tooltip = if (tile.scaleMode == MultiViewScaleMode.COVER) tr("画面切换为完整适应") else tr("画面铺满裁切（去黑边）"),
                            tint = if (tile.scaleMode == MultiViewScaleMode.COVER) AppleColors.Accent else Color.White,
                            onClick = onToggleScaleMode,
                        )
                        if (danmakuSupported) {
                            TileHudIconButton(
                                icon = Icons.Default.ChatBubbleOutline,
                                tooltip = if (tile.danmakuEnabled) tr("关闭实时弹幕 (D)") else tr("开启实时弹幕 (D)"),
                                tint = if (tile.danmakuEnabled) AppleColors.Accent else Color.White,
                                onClick = onToggleDanmaku,
                            )
                            if (tile.danmakuEnabled) {
                                val isChatStream = danmakuStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM
                                TileHudIconButton(
                                    icon = if (isChatStream) Icons.AutoMirrored.Filled.ViewSidebar else Icons.Outlined.Subtitles,
                                    tooltip = tr(
                                        "本格弹幕模式：{0}",
                                        if (isChatStream) tr("传统滚动") else tr("右侧聊天流"),
                                    ),
                                    tint = Color.White,
                                    onClick = onToggleDanmakuDisplayMode,
                                )
                            }
                        }

                        TileDockSeparator()

                        TileHudIconButton(
                            icon = if (isFocused) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                            tooltip = if (isFocused) tr("退出单格聚焦 (F)") else tr("单格放大聚焦 (F)"),
                            onClick = onToggleFocus,
                        )
                    }
                }
            }

            // 自由窗口右下角极简缩放手柄视觉提示（仅悬停显露，不遮画面）
            if (isFreeformWindow && showChrome) {
                Canvas(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .size(10.dp),
                ) {
                    val strokeColor = Color.White.copy(alpha = 0.45f)
                    val sw = 1.2.dp.toPx()
                    drawLine(strokeColor, Offset(size.width * 0.25f, size.height), Offset(size.width, size.height * 0.25f), sw)
                    drawLine(strokeColor, Offset(size.width * 0.62f, size.height), Offset(size.width, size.height * 0.62f), sw)
                }
            }

            // 快门截图柔和闪光反馈
            AnimatedVisibility(
                visible = snapshotFlash,
                enter = fadeIn(tween(70)),
                exit = fadeOut(tween(150, easing = AppMotion.EaseOutFluid)),
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.White.copy(alpha = 0.24f)),
                )
            }

            // 拖拽换格 / 抽屉拖放上墙目标高亮提示
            if (isDragTarget) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(AppleColors.Accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = dragTargetLabel,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0xD90D1016))
                            .border(0.7.dp, AppleColors.Accent.copy(alpha = 0.6f), RoundedCornerShape(999.dp))
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                    )
                }
            }
            }
        }
    }
}

@Composable
private fun TileDockSeparator() {
    Box(
        modifier = Modifier
            .padding(horizontal = 1.dp)
            .width(0.8.dp)
            .height(12.dp)
            .background(Color.White.copy(alpha = 0.14f)),
    )
}

/**
 * 单格独立画质与上游直播清晰度下拉菜单：
 * - 上半区控制该窗口独立的渲染性能档位（省资源 / 均衡 / 高清 / 跟随全局，libmpv 热更新无需断开重连）；
 * - 下半区按该主播所在平台动态列出真实上游清晰度选项（原画 / 蓝光 / 超清 / 高清…），可随时切回「自动 / 跟随同源」。
 */
@Composable
private fun TileQualityDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    streamer: Streamer,
    tile: MultiViewTileSnapshot,
    onSelectPreset: (MultiViewQualityPreset?) -> Unit,
    onSelectStreamQuality: (Int?, String) -> Unit,
) {
    val language = LocalAppLanguage.current
    val platformQualities = remember(streamer.platform) {
        Platforms.get(streamer.platform).qualityOptions.filter { it.code != QUALITY_AUTO }
    }
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
    ) {
        Text(
            text = tr("窗口渲染画质（本格独立）"),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = AppleColors.LabelTertiary,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )
        val presetChoices: List<Pair<MultiViewQualityPreset?, String>> = listOf(
            null to I18nCatalog.tr(language, "跟随全局档位"),
            MultiViewQualityPreset.ECO to I18nCatalog.tr(language, "省资源（低负载）"),
            MultiViewQualityPreset.BALANCED to I18nCatalog.tr(language, "均衡画质"),
            MultiViewQualityPreset.HIGH to I18nCatalog.tr(language, "高清画质（60fps）"),
        )
        presetChoices.forEach { (preset, label) ->
            val checked = tile.qualityPresetOverride == preset
            DropdownMenuItem(
                text = {
                    Text(
                        text = label,
                        fontSize = 12.5.sp,
                        fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (checked) AppleColors.Accent else AppleColors.LabelPrimary,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = if (checked) Icons.Default.Check else Icons.Outlined.HighQuality,
                        contentDescription = null,
                        tint = if (checked) AppleColors.Accent else AppleColors.LabelTertiary,
                        modifier = Modifier.size(15.dp),
                    )
                },
                onClick = { onSelectPreset(preset) },
            )
        }
        if (platformQualities.isNotEmpty()) {
            HorizontalDivider(color = AppleColors.HairlineBorder, modifier = Modifier.padding(vertical = 2.dp))
            Text(
                text = tr("直播源清晰度（{0}）", streamer.platform.displayName),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppleColors.LabelTertiary,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
            val autoChecked = tile.streamQualityOverride == null
            val autoLabel = I18nCatalog.tr(language, "自动 / 跟随录制同源")
            DropdownMenuItem(
                text = {
                    Text(
                        text = autoLabel,
                        fontSize = 12.5.sp,
                        fontWeight = if (autoChecked) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (autoChecked) AppleColors.Accent else AppleColors.LabelPrimary,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = if (autoChecked) Icons.Default.Check else Icons.Default.Autorenew,
                        contentDescription = null,
                        tint = if (autoChecked) AppleColors.Accent else AppleColors.LabelTertiary,
                        modifier = Modifier.size(15.dp),
                    )
                },
                onClick = { onSelectStreamQuality(null, autoLabel) },
            )
            platformQualities.forEach { opt ->
                val checked = tile.streamQualityOverride == opt.code
                DropdownMenuItem(
                    text = {
                        Text(
                            text = opt.label,
                            fontSize = 12.5.sp,
                            fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (checked) AppleColors.Accent else AppleColors.LabelPrimary,
                        )
                    },
                    leadingIcon = {
                        if (checked) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                tint = AppleColors.Accent,
                                modifier = Modifier.size(15.dp),
                            )
                        } else {
                            Spacer(Modifier.size(15.dp))
                        }
                    },
                    onClick = { onSelectStreamQuality(opt.code, opt.label) },
                )
            }
        }
    }
}

/**
 * 零重组实时 VU 音频电平光条：纯 Canvas 绘制，libmpv 与 FFmpeg 双引擎均实时跳动；
 * 静音/无信号时完全静隐，不再在画面左下角留下突兀死黑块。
 */
@Composable
private fun LiveVuMeterBar(
    levelState: FloatState,
    audible: Boolean,
    modifier: Modifier = Modifier,
) {
    val lowColor = StatusColors.Live
    val midColor = StatusColors.Queued
    val peakColor = StatusColors.Recording
    Canvas(modifier = modifier) {
        val level = levelState.floatValue.coerceIn(0f, 1f)
        if (level <= 0.015f) return@Canvas
        val r = CornerRadius(size.height / 2f)
        drawRoundRect(color = Color.Black.copy(alpha = 0.42f), cornerRadius = r)
        val fillW = (size.width * level).coerceAtLeast(size.height)
        val alpha = if (audible) 0.94f else 0.52f
        val barColor = when {
            level > 0.82f -> peakColor
            level > 0.55f -> midColor
            else -> lowColor
        }
        drawRoundRect(
            color = barColor.copy(alpha = alpha),
            size = Size(fillW, size.height),
            cornerRadius = r,
        )
    }
}

@Composable
private fun TileStreamHealthHud(
    healthState: State<MultiViewStreamHealth?>,
    isLocalRelay: Boolean,
    modifier: Modifier = Modifier,
) {
    val h = healthState.value ?: return
    val cacheColor = when {
        h.catchUpActive -> AppleColors.Accent
        h.cacheDurationSec >= 3.8f -> StatusColors.Queued
        else -> Color.White.copy(alpha = 0.85f)
    }
    val parts = buildList {
        if (h.fps >= 1f) add("${h.fps.roundToInt()}fps")
        add(String.format(java.util.Locale.ROOT, "%.1fs", h.cacheDurationSec))
        if (h.bitrateKbps >= 100) {
            add(String.format(java.util.Locale.ROOT, "%.1fM", h.bitrateKbps / 1000f))
        }
        if (h.hwdec.isNotEmpty()) add("HW")
        if (isLocalRelay) add("同源")
        if (h.catchUpActive) add(String.format(java.util.Locale.ROOT, "追帧%.2f×", h.speed))
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(5.dp))
            .background(Color(0xB8090C11))
            .border(0.5.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(5.dp))
            .padding(horizontal = 6.dp, vertical = 2.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = parts.joinToString(" · "),
            fontSize = 9.5.sp,
            style = TabularNumberStyle,
            color = cacheColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun TilePlaceholderContent(
    tile: MultiViewTileSnapshot,
    streamer: Streamer,
    displayName: String,
    avatarUrl: String?,
    onRefresh: () -> Unit,
    onSwitchNextLine: () -> Unit,
    onResume: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shownName = displayName.ifBlank { streamer.label }
    Column(
        modifier = modifier.padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (tile.phase) {
            MultiViewTilePhase.PAUSED -> {
                StreamerAvatar(
                    name = shownName,
                    size = 44.dp,
                    platformKey = streamer.platform.key,
                    roomId = streamer.roomId,
                    avatarUrl = avatarUrl,
                )
                Text(
                    text = tr("已暂停省流（0 流量 / 0 CPU）"),
                    fontSize = 11.5.sp,
                    color = Color.White.copy(alpha = 0.72f),
                )
                DesktopGhostButton(onClick = onResume) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(tr("恢复画面"), fontSize = 11.5.sp, color = Color.White)
                }
            }
            MultiViewTilePhase.AUDIO_ONLY -> {
                StreamerAvatar(
                    name = shownName,
                    size = 48.dp,
                    platformKey = streamer.platform.key,
                    roomId = streamer.roomId,
                    avatarUrl = avatarUrl,
                )
                Text(
                    text = tr("纯音频直播监听中"),
                    fontSize = 12.sp,
                    color = Color.White.copy(alpha = 0.82f),
                )
            }
            MultiViewTilePhase.CONNECTING, MultiViewTilePhase.RECONNECTING -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.dp,
                    color = AppleColors.Accent,
                )
                Text(
                    text = if (tile.phase == MultiViewTilePhase.RECONNECTING) {
                        tr("断流重连中（第 {0} 次）…", tile.reconnectAttempt.coerceAtLeast(1))
                    } else {
                        tr("正在连接直播流…")
                    },
                    fontSize = 11.5.sp,
                    color = Color.White.copy(alpha = 0.72f),
                )
            }
            MultiViewTilePhase.OFFLINE -> {
                StreamerAvatar(
                    name = shownName,
                    size = 42.dp,
                    platformKey = streamer.platform.key,
                    roomId = streamer.roomId,
                    avatarUrl = avatarUrl,
                )
                Text(
                    text = tr("未开播，开播后自动恢复画面"),
                    fontSize = 11.5.sp,
                    color = Color.White.copy(alpha = 0.56f),
                )
            }
            MultiViewTilePhase.ERROR -> {
                Icon(
                    imageVector = Icons.Default.WarningAmber,
                    contentDescription = null,
                    tint = AppleColors.WarningText,
                    modifier = Modifier.size(22.dp),
                )
                Text(
                    text = tile.statusMessage ?: tr("直播流连接失败"),
                    fontSize = 11.5.sp,
                    color = Color.White.copy(alpha = 0.72f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesktopGhostButton(onClick = onRefresh) {
                        Text(tr("重试"), fontSize = 11.5.sp, color = Color.White)
                    }
                    if (tile.candidateLineCount > 1) {
                        DesktopGhostButton(onClick = onSwitchNextLine) {
                            Text(tr("切换线路"), fontSize = 11.5.sp, color = AppleColors.Accent)
                        }
                    }
                }
            }
            else -> Unit
        }
    }
}

@Composable
private fun TileHudIconButton(
    icon: ImageVector,
    tooltip: String,
    tint: Color = Color.White,
    onClick: () -> Unit,
) {
    AppTooltip(tooltip) {
        Box(
            modifier = Modifier
                .size(25.dp)
                .clip(CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = tooltip,
                tint = tint,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

/**
 * 叶子级录制时长与码率健康微标：仅按整秒与 0.1Mbps 粒度订阅单条录制会话，彻底避免 4Hz 码率更新波及整个监控室重组。
 */
@Composable
private fun TileRecordingClockBadge(sessionKey: String) {
    val initialState = remember(sessionKey) {
        val s = RecordingController.sessions.value.firstOrNull { it.key == sessionKey }
        if (s != null) {
            Triple(
                s.stats.outputDurationMillis / 1000L,
                (s.stats.kbps / 100.0).roundToInt(),
                s.stats.reconnecting,
            )
        } else {
            Triple(-1L, 0, false)
        }
    }
    val badgeState by remember(sessionKey) {
        RecordingController.sessions
            .map { list ->
                val s = list.firstOrNull { it.key == sessionKey }
                if (s != null) {
                    Triple(
                        s.stats.outputDurationMillis / 1000L,
                        (s.stats.kbps / 100.0).roundToInt(), // 0.1 Mbps 粒度
                        s.stats.reconnecting,
                    )
                } else {
                    Triple(-1L, 0, false)
                }
            }
            .distinctUntilChanged()
    }.collectAsState(initial = initialState)
    val (elapsedSec, tenthsMbps, reconnecting) = badgeState
    if (elapsedSec < 0L) return
    val clock = Format.formatClock(elapsedSec * 1000L)
    val label = when {
        reconnecting -> tr("重连中")
        tenthsMbps >= 10 -> "REC $clock · ${tenthsMbps / 10}.${tenthsMbps % 10}M"
        else -> "REC $clock"
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background((if (reconnecting) StatusColors.Queued else StatusColors.Recording).copy(alpha = 0.92f))
            .padding(horizontal = 5.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, style = TabularNumberStyle, color = Color.White, maxLines = 1)
    }
}

/**
 * 叶子级即时回放缓冲与自动/前瞻抓拍微标（1Hz 局部刷新，零全页重组）。
 */
@Composable
private fun TileReplayBadge(sessionKey: String) {
    val initialBadge = remember(sessionKey) {
        val s = ReplayController.sessions.value.firstOrNull { it.key == sessionKey }
        if (s != null) {
            ReplayBadgeSnapshot(
                bufferedSeconds = s.bufferedMillis / 1000L,
                surgeCapturing = s.surgeCapturing,
                surgeElapsedSeconds = s.surgeCaptureElapsedSeconds,
                manualCapturing = s.manualCapturing,
                manualElapsedSeconds = s.manualCaptureElapsedSeconds,
                manualTargetSeconds = s.manualCaptureTargetSeconds,
            )
        } else {
            ReplayBadgeSnapshot()
        }
    }
    val replayBadge by remember(sessionKey) {
        ReplayController.sessions
            .map { list ->
                val s = list.firstOrNull { it.key == sessionKey }
                if (s != null) {
                    ReplayBadgeSnapshot(
                        bufferedSeconds = s.bufferedMillis / 1000L,
                        surgeCapturing = s.surgeCapturing,
                        surgeElapsedSeconds = s.surgeCaptureElapsedSeconds,
                        manualCapturing = s.manualCapturing,
                        manualElapsedSeconds = s.manualCaptureElapsedSeconds,
                        manualTargetSeconds = s.manualCaptureTargetSeconds,
                    )
                } else {
                    ReplayBadgeSnapshot()
                }
            }
            .distinctUntilChanged()
    }.collectAsState(initial = initialBadge)

    val text = when {
        replayBadge.surgeCapturing -> "🔥 " + tr("抓拍 +{0}s", replayBadge.surgeElapsedSeconds)
        replayBadge.manualCapturing -> tr("抓拍 {0}/{1}s", replayBadge.manualElapsedSeconds, replayBadge.manualTargetSeconds.coerceAtLeast(1))
        replayBadge.bufferedSeconds > 0L -> tr("回放 {0}", Format.formatClock(replayBadge.bufferedSeconds * 1000L))
        else -> tr("回放中")
    }
    val bgColor = when {
        replayBadge.surgeCapturing || replayBadge.manualCapturing -> StatusColors.Queued.copy(alpha = 0.92f)
        else -> StatusColors.Info.copy(alpha = 0.88f)
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(bgColor)
            .padding(horizontal = 5.dp, vertical = 1.dp),
    ) {
        Text(text, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, style = TabularNumberStyle, color = Color.White, maxLines = 1)
    }
}

@Composable
private fun MultiViewClipActionBar(
    banner: MultiViewClipBanner,
    canPlayInApp: Boolean,
    canOpenEditor: Boolean,
    onPlay: () -> Unit,
    onOpenEditor: () -> Unit,
    onOpenExternal: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(AppleColors.CardBackground.copy(alpha = 0.96f))
            .border(0.8.dp, AppleColors.Accent.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Default.CheckCircle,
            contentDescription = null,
            tint = AppleColors.Accent,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = banner.message,
            fontSize = 12.sp,
            color = AppleColors.LabelPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false).widthIn(max = 320.dp),
        )
        if (canPlayInApp) {
            ToolbarCompactChip(
                text = tr("立即播放"),
                icon = Icons.Default.PlayArrow,
                active = true,
                onClick = onPlay,
            )
        }
        if (canOpenEditor) {
            ToolbarCompactChip(
                text = tr("进剪辑专区"),
                icon = Icons.Default.ContentCut,
                active = false,
                onClick = onOpenEditor,
            )
        }
        ToolbarCompactChip(
            text = tr("外部播放器"),
            icon = Icons.AutoMirrored.Outlined.OpenInNew,
            active = !canPlayInApp,
            onClick = onOpenExternal,
        )
        IconButton(
            onClick = onDismiss,
            modifier = Modifier.size(22.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = tr("关闭"),
                tint = AppleColors.LabelSecondary,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

/**
 * 零双拷贝、零重组、无 Mipmap 重建的视频帧直绘画布：
 * 仅在 Canvas 绘制期通过 [ManagedSkiaFrame] 引用计数安全直绘 `nativeCanvas`（`SamplingMode.LINEAR`）。
 */
@Composable
private fun LiveVideoCanvas(
    frameState: State<ManagedSkiaFrame?>,
    visualTransform: MultiViewTileVisualTransform = MultiViewTileVisualTransform(),
    modifier: Modifier = Modifier,
) {
    val cleanVt = remember(visualTransform) { visualTransform.sanitized() }
    val transformModifier = if (cleanVt.isDefault) {
        modifier
    } else {
        modifier.graphicsLayer {
            rotationZ = cleanVt.rotationDegrees.toFloat()
            scaleX = cleanVt.zoom * if (cleanVt.mirrored) -1f else 1f
            scaleY = cleanVt.zoom
            alpha = if (cleanVt.nightDimmed) 0.72f else 1f
        }
    }
    Box(modifier = modifier) {
        Canvas(modifier = transformModifier.fillMaxSize()) {
            val frame = frameState.value ?: return@Canvas
            val cw = size.width
            val ch = size.height
            if (cw <= 1f || ch <= 1f || frame.width <= 0 || frame.height <= 0) return@Canvas
            val swapAxes = cleanVt.rotationDegrees == 90 || cleanVt.rotationDegrees == 270
            val effFw = if (swapAxes) frame.height.toFloat() else frame.width.toFloat()
            val effFh = if (swapAxes) frame.width.toFloat() else frame.height.toFloat()
            val scale = min(cw / effFw, ch / effFh)
            val dw = (frame.width * scale).coerceAtLeast(1f)
            val dh = (frame.height * scale).coerceAtLeast(1f)
            val ox = (cw - dw) / 2f
            val oy = (ch - dh) / 2f
            drawManagedSkiaFrame(
                frame = frame,
                dstLeft = ox,
                dstTop = oy,
                dstWidth = dw,
                dstHeight = dh,
            )
        }
        if (cleanVt.nightDimmed) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x2E1A1106)),
            )
        }
    }
}

@Composable
private fun SaveSceneDialog(
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var sceneName by remember { mutableStateOf("") }
    DesktopModalDialog(
        onDismissRequest = onDismiss,
        title = tr("保存监控室场景"),
        width = 380.dp,
        confirmButton = {
            DesktopPrimaryButton(
                enabled = sceneName.trim().isNotEmpty(),
                onClick = { onSave(sceneName.trim()) },
            ) { Text(tr("保存")) }
        },
        dismissButton = {
            DesktopSecondaryButton(onClick = onDismiss) { Text(tr("取消")) }
        },
    ) {
        DesktopTextField(
            value = sceneName,
            onValueChange = { sceneName = it.take(32) },
            label = tr("场景名称"),
            placeholder = tr("例如：晚间 DD / 比赛 4 屏"),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun MultiViewShortcutsDialog(
    onDismiss: () -> Unit,
) {
    val items = listOf(
        "1 ~ 9" to tr("切换对应格位发声（聚焦态直切聚焦格，支持小键盘）"),
        "Tab / Shift+Tab" to tr("顺切 / 逆切当前操控格位"),
        "M / Space" to tr("全局静音 / 取消静音"),
        "F" to tr("单格放大聚焦 / 退出聚焦"),
        "D / Shift+D" to tr("开关当前格弹幕 / 切换滚动与聊天流"),
        "S" to tr("当前格高清截图并复制剪贴板"),
        "P" to tr("当前格暂停省流 / 恢复画面"),
        "R" to tr("当前格立即开录 / 停止录制"),
        "B / K / E" to tr("高能打点 / 不断流切段 / 保存即时回放"),
        "I / L" to tr("开关流健康遥测 / 无感追齐最新直播"),
        "F11" to tr("副屏进入 / 退出真全屏"),
        "Esc" to tr("退出聚焦、全屏或收起侧栏"),
    )
    DesktopModalDialog(
        onDismissRequest = onDismiss,
        title = tr("监控室快捷键速查"),
        width = 400.dp,
        confirmButton = {
            DesktopPrimaryButton(onClick = onDismiss) { Text(tr("知道了")) }
        },
        dismissButton = null,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items.forEach { (keyText, desc) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = desc,
                        fontSize = 12.5.sp,
                        color = AppleColors.LabelPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(AppleColors.SurfaceElevated)
                            .border(0.7.dp, AppleColors.HairlineBorder, RoundedCornerShape(5.dp))
                            .padding(horizontal = 8.dp, vertical = 2.5.dp),
                    ) {
                        Text(
                            text = keyText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TabularNumberStyle,
                            color = AppleColors.Accent,
                        )
                    }
                }
            }
        }
    }
}

private fun filterAndSortMultiViewStreamers(
    streamers: List<Streamer>,
    statuses: Map<String, RoomStatus>,
    directory: Map<String, RoomDirectory.Entry>,
    liveStateByStreamerId: Map<String, MiniPassLiveState>,
    query: String,
    platformNames: Map<com.liverec.desktop.platform.PlatformId, String>,
): List<Pair<Streamer, String>> {
    val q = query.trim().lowercase()
    return streamers
        .map { s -> s to roomLabelsOf(s.platform.key, s.roomId, s.recordName, directory).main }
        .filter { (s, shown) ->
            if (q.isEmpty()) return@filter true
            val entry = directory[s.sessionKey]
            shown.lowercase().contains(q) ||
                (entry?.anchorName?.lowercase()?.contains(q) == true) ||
                (entry?.title?.lowercase()?.contains(q) == true) ||
                s.label.lowercase().contains(q) ||
                s.roomId.lowercase().contains(q) ||
                (platformNames[s.platform] ?: s.platform.displayName).lowercase().contains(q) ||
                s.platform.displayName.lowercase().contains(q)
        }
        .sortedByDescending { (s, _) ->
            liveStateByStreamerId[s.id]?.isLiveActive == true || isMonitorLivePhase(statuses[s.id]?.phase)
        }
}

@Composable
private fun MultiViewStreamerDrawer(
    streamers: List<Streamer>,
    statuses: Map<String, RoomStatus>,
    directory: Map<String, RoomDirectory.Entry>,
    liveStateByStreamerId: Map<String, MiniPassLiveState>,
    allowMotion: Boolean,
    activeTab: Int,
    onSelectTab: (Int) -> Unit,
    alertKeywords: List<String>,
    onUpdateAlertKeywords: (List<String>) -> Unit,
    onJumpToSlot: (Int) -> Unit,
    onOpenDanmakuStyle: () -> Unit,
    onClearWallChat: () -> Unit,
    assignedSlotById: Map<String, Int>,
    onSelectStreamer: (Streamer) -> Unit,
    onStartDragStreamer: (Streamer, String, Offset) -> Unit,
    onDragStreamerPosition: (Offset) -> Unit,
    onDropStreamer: () -> Unit,
    onCancelDragStreamer: () -> Unit,
    onClose: () -> Unit,
) {
    val ms = LocalAppStrings.current.monitor
    var query by remember { mutableStateOf("") }
    var liveOnly by remember { mutableStateOf(false) }
    val filtered = remember(streamers, statuses, directory, liveStateByStreamerId, query, liveOnly, ms) {
        val base = filterAndSortMultiViewStreamers(
            streamers = streamers,
            statuses = statuses,
            directory = directory,
            liveStateByStreamerId = liveStateByStreamerId,
            query = query,
            platformNames = ms.platformNames,
        )
        if (!liveOnly) base
        else base.filter { (s, _) ->
            liveStateByStreamerId[s.id]?.isLiveActive == true || isMonitorLivePhase(statuses[s.id]?.phase)
        }
    }
    Column(
        modifier = Modifier
            .width(304.dp)
            .fillMaxHeight()
            .testTag("multiview-drawer")
            .background(AppleColors.SidebarBackground)
            .border(0.8.dp, AppleColors.HairlineBorder)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(7.dp))
                    .background(AppleColors.SubPanelBackground)
                    .border(0.6.dp, AppleColors.HairlineBorder.copy(alpha = 0.7f), RoundedCornerShape(7.dp))
                    .padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(if (activeTab == 0) AppleColors.Accent else Color.Transparent)
                        .clickable { onSelectTab(0) }
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = tr("主播上墙"),
                        fontSize = 11.5.sp,
                        fontWeight = if (activeTab == 0) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (activeTab == 0) Color.White else AppleColors.LabelSecondary,
                    )
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(if (activeTab == 1) AppleColors.Accent else Color.Transparent)
                        .clickable { onSelectTab(1) }
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = tr("聚合弹幕"),
                        fontSize = 11.5.sp,
                        fontWeight = if (activeTab == 1) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (activeTab == 1) Color.White else AppleColors.LabelSecondary,
                    )
                    if (alertKeywords.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(5.5.dp)
                                .clip(CircleShape)
                                .background(if (activeTab == 1) Color.White else StatusColors.Queued),
                        )
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (activeTab == 0) {
                    ToolbarCompactChip(
                        text = tr("仅看在播"),
                        icon = null,
                        active = liveOnly,
                        onClick = { liveOnly = !liveOnly },
                    )
                }
                AppTooltip(tr("关闭")) {
                    IconButton(onClick = onClose, modifier = Modifier.size(26.dp)) {
                        Icon(Icons.Default.Close, contentDescription = tr("关闭"), modifier = Modifier.size(15.dp))
                    }
                }
            }
        }
        if (activeTab == 1) {
            MultiViewWallChatTab(
                alertKeywords = alertKeywords,
                onUpdateKeywords = onUpdateAlertKeywords,
                onJumpToSlot = onJumpToSlot,
                onOpenDanmakuStyle = onOpenDanmakuStyle,
                onClearMessages = onClearWallChat,
            )
        } else {
            AppSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = tr("搜索主播…（可拖卡片直接上墙）"),
                modifier = Modifier.fillMaxWidth().testTag("multiview-drawer-search"),
            )
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filtered, key = { it.first.id }) { (s, shownName) ->
                    val assignedSlot = assignedSlotById[s.id]
                    var cardBounds by remember { mutableStateOf(Rect.Zero) }
                    Box(
                        modifier = Modifier
                            .onGloballyPositioned { cardBounds = it.boundsInRoot() }
                            .pointerInput(s.id, shownName) {
                                detectDragGestures(
                                    onDragStart = { offset ->
                                        onStartDragStreamer(s, shownName, cardBounds.topLeft + offset)
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        onDragStreamerPosition(cardBounds.topLeft + change.position)
                                    },
                                    onDragEnd = { onDropStreamer() },
                                    onDragCancel = { onCancelDragStreamer() },
                                )
                            },
                    ) {
                        MiniPlatformPassCard(
                            streamer = s,
                            label = shownName,
                            entry = directory[s.sessionKey],
                            roomStatus = statuses[s.id],
                            liveState = liveStateByStreamerId[s.id] ?: MiniPassLiveState(),
                            selected = assignedSlot != null,
                            trailingBadge = assignedSlot?.let { tr("第 {0} 格", it + 1) },
                            allowMotion = allowMotion,
                            onClick = { onSelectStreamer(s) },
                            modifier = Modifier.testTag("multiview-drawer-card:${s.id}"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MultiViewStreamerPickerDialog(
    slotIndex: Int,
    streamers: List<Streamer>,
    statuses: Map<String, RoomStatus>,
    directory: Map<String, RoomDirectory.Entry>,
    liveStateByStreamerId: Map<String, MiniPassLiveState>,
    allowMotion: Boolean,
    currentStreamerId: String?,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val ms = LocalAppStrings.current.monitor
    var query by remember { mutableStateOf("") }
    val filtered = remember(streamers, statuses, directory, liveStateByStreamerId, query, ms) {
        filterAndSortMultiViewStreamers(
            streamers = streamers,
            statuses = statuses,
            directory = directory,
            liveStateByStreamerId = liveStateByStreamerId,
            query = query,
            platformNames = ms.platformNames,
        )
    }
    DesktopModalDialog(
        onDismissRequest = onDismiss,
        title = tr("选择第 {0} 格主播", slotIndex + 1),
        width = 480.dp,
        confirmButton = {
            if (currentStreamerId != null) {
                DesktopGhostButton(onClick = { onSelect(null) }, danger = true) {
                    Text(tr("清空该格"))
                }
            }
        },
        dismissButton = {
            DesktopSecondaryButton(onClick = onDismiss) { Text(tr("取消")) }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AppSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = tr("搜索主播…"),
                modifier = Modifier.fillMaxWidth(),
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                contentPadding = PaddingValues(horizontal = 3.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filtered, key = { it.first.id }) { (s, shownName) ->
                    MiniPlatformPassCard(
                        streamer = s,
                        label = shownName,
                        entry = directory[s.sessionKey],
                        roomStatus = statuses[s.id],
                        liveState = liveStateByStreamerId[s.id] ?: MiniPassLiveState(),
                        selected = s.id == currentStreamerId,
                        trailingBadge = if (s.id == currentStreamerId) tr("第 {0} 格", slotIndex + 1) else null,
                        allowMotion = allowMotion,
                        onClick = { onSelect(s.id) },
                        modifier = Modifier.testTag("multiview-picker-card:${s.id}"),
                    )
                }
            }
        }
    }
}

private data class QuickMarkerDialogTarget(
    val streamer: Streamer?,
    val title: String,
    val isWallSync: Boolean,
    val wallRecCount: Int,
)

private data class ReplayBadgeSnapshot(
    val bufferedSeconds: Long = 0L,
    val surgeCapturing: Boolean = false,
    val surgeElapsedSeconds: Int = 0,
    val manualCapturing: Boolean = false,
    val manualElapsedSeconds: Int = 0,
    val manualTargetSeconds: Int = 0,
)

private data class MultiViewClipBanner(
    val message: String,
    val title: String,
    val file: java.io.File,
    val sessionDir: java.io.File?,
    val assFile: java.io.File?,
    val durationMillis: Long,
    val preferSessionSource: Boolean,
)

private data class TileRecSummary(
    val sessionKey: String,
    val phase: Phase,
    val reconnecting: Boolean,
    val splitPending: Boolean,
)

private data class TileReplaySummary(
    val sessionKey: String,
    val phase: ReplayPhase,
    val manualCapturing: Boolean,
    val surgeCapturing: Boolean,
)

private val EmptyStreamersFlow: kotlinx.coroutines.flow.StateFlow<List<Streamer>> =
    kotlinx.coroutines.flow.MutableStateFlow<List<Streamer>>(emptyList())

@Volatile
internal var multiViewTestStreamersOverride: kotlinx.coroutines.flow.StateFlow<List<Streamer>>? = null
@Volatile
internal var multiViewTestStatusesOverride: kotlinx.coroutines.flow.StateFlow<Map<String, RoomStatus>>? = null

/** MonitorHost 尚未 init（无头 UI 单测）时回退到空列表，避免整屏崩溃。 */
private fun multiViewStreamersFlow(): kotlinx.coroutines.flow.StateFlow<List<Streamer>> =
    if (MonitorHost.currentConfigOrNull() != null) MonitorHost.streamers else EmptyStreamersFlow

private fun isMonitorLivePhase(phase: MonitorPhase?): Boolean =
    phase == MonitorPhase.RECORDING ||
        phase == MonitorPhase.REPLAY_BUFFERING ||
        phase == MonitorPhase.WATCH_ONLY ||
        phase == MonitorPhase.QUEUED ||
        phase == MonitorPhase.SKIPPED
