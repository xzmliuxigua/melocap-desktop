package com.liverec.desktop.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.danmaku.DanmakuClients
import com.liverec.desktop.data.LiveTriggerMode
import com.liverec.desktop.data.MultiViewLayout
import com.liverec.desktop.data.MultiViewQualityPreset
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.monitor.RoomStatus
import com.liverec.desktop.multiview.MultiViewController
import com.liverec.desktop.multiview.MultiViewTilePhase
import com.liverec.desktop.multiview.MultiViewTileSnapshot
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.recorder.RecordingSession
import com.liverec.desktop.recorder.RoomOverrides
import com.liverec.desktop.recorder.SplitSegmentOutcome
import com.liverec.desktop.recorder.SplitSegmentRequestStatus
import com.liverec.desktop.replay.ReplayController
import com.liverec.desktop.replay.ReplayPhase
import com.liverec.desktop.replay.ReplaySaveEvent
import com.liverec.desktop.replay.ReplaySession
import com.liverec.desktop.ui.Format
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
import kotlinx.coroutines.launch
import kotlin.math.min
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MultiViewScreen(
    isPopoutWindow: Boolean = false,
    hostVisible: Boolean = true,
    onDockToMain: () -> Unit = { MultiViewController.setPoppedOut(false) },
) {
    val language = LocalAppLanguage.current
    val mvState by MultiViewController.state.collectAsState()
    val streamers by MonitorHost.streamers.collectAsState()
    val statuses by MonitorHost.statuses.collectAsState()
    val recSessions by RecordingController.sessions.collectAsState()
    val replaySessions by ReplayController.sessions.collectAsState()
    val directory by RoomDirectory.entries.collectAsState()
    val scope = rememberCoroutineScope()

    var drawerOpen by remember { mutableStateOf(false) }
    var pickerSlotIndex by remember { mutableStateOf<Int?>(null) }
    var feedback by remember { mutableStateOf<FeedbackMessage?>(null) }
    val rootFocusRequester = remember { FocusRequester() }

    if (!isPopoutWindow) {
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
                feedback = when (event) {
                    is ReplaySaveEvent.Saved -> FeedbackMessage(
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
                    is ReplaySaveEvent.Failed -> FeedbackMessage(DesktopFeedbackTone.Error, event.reason)
                }
            }
        }
    }

    LaunchedEffect(mvState.focusedSlotIndex) {
        if (mvState.focusedSlotIndex != null) {
            runCatching { rootFocusRequester.requestFocus() }
        }
    }

    val streamerById = remember(streamers) { streamers.associateBy { it.id } }
    val recByKey = remember(recSessions) { recSessions.associateBy { it.key } }
    val replayByKey = remember(replaySessions) { replaySessions.associateBy { it.key } }

    val liveCount = remember(streamers, statuses) {
        streamers.count { s -> isMonitorLivePhase(statuses[s.id]?.phase) }
    }

    fun findRecSession(s: Streamer): RecordingSession? =
        recByKey[s.sessionKey] ?: recByKey[s.legacyMonitorSessionKey]

    fun findReplaySession(s: Streamer): ReplaySession? =
        replayByKey[s.sessionKey] ?: replayByKey[s.legacyMonitorSessionKey]

    fun toggleRecord(s: Streamer) {
        val activeRec = findRecSession(s)
        if (activeRec != null && activeRec.phase != Phase.IDLE) {
            if (activeRec.phase == Phase.PREPARING) {
                RecordingController.stop(s.sessionKey)
                RecordingController.stop(s.legacyMonitorSessionKey)
                feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.format(language, "已停止录制：{0}", s.label))
                return
            }
            if (s.liveMode == LiveTriggerMode.FULL_RECORD) {
                MonitorHost.pauseAutoRecord(s.id)
            } else {
                RecordingController.stop(s.sessionKey)
            }
            RecordingController.stop(s.legacyMonitorSessionKey)
            feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.format(language, "已停止录制：{0}", s.label))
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
            displayName = s.label,
            quality = s.quality,
            perRoomSegmentMinutes = s.segmentMinutes,
            perRoomRecordDanmaku = s.recordDanmaku,
            overrides = RoomOverrides.of(s),
        )
        if (started) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.format(language, "已启动录制：{0}", s.label))
        }
    }

    fun addLiveMarker(s: Streamer) {
        val session = findRecSession(s)
        if (session == null || session.phase != Phase.RECORDING) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(language, "当前未在录制中，无法打点"))
            return
        }
        val deferred = RecordingController.submitAddLiveMarker(session, label = null)
        if (deferred == null) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(language, "录制刚启动，请稍候再打点"))
            return
        }
        scope.launch {
            val result = runCatching { deferred.await() }.getOrNull()
            feedback = if (result != null) {
                FeedbackMessage(
                    DesktopFeedbackTone.Success,
                    I18nCatalog.format(language, "已记录高能打点：{0}", Format.formatClock(result.marker.positionMillis)),
                )
            } else {
                FeedbackMessage(
                    DesktopFeedbackTone.Warning,
                    I18nCatalog.tr(language, "打点未成功，请稍后重试"),
                )
            }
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
                        is SplitSegmentOutcome.Completed -> feedback = FeedbackMessage(
                            DesktopFeedbackTone.Success,
                            I18nCatalog.format(language, "已切出新分段，可到媒体库立即剪辑：{0}", outcome.file.name),
                        )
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

    if (!isPopoutWindow && mvState.poppedOut) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(AppleColors.WindowBackground),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .appleCardSurface(AppDimens.RadiusCard)
                    .padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.OpenInNew,
                    contentDescription = null,
                    tint = AppleColors.Accent,
                    modifier = Modifier.size(32.dp),
                )
                Text(
                    text = tr("监控室已在独立窗口中运行"),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                )
                Text(
                    text = tr("主窗口已自动暂停重复解码，关闭独立窗口或点击下方按钮即可召回主界面。"),
                    fontSize = 12.5.sp,
                    color = AppleColors.LabelSecondary,
                )
                DesktopPrimaryButton(onClick = { MultiViewController.setPoppedOut(false) }) {
                    Icon(Icons.Default.CallReceived, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(tr("召回到主窗口"))
                }
            }
        }
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AppleColors.WindowBackground)
            .focusRequester(rootFocusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape && mvState.focusedSlotIndex != null) {
                    MultiViewController.clearFocusSlot()
                    true
                } else {
                    false
                }
            },
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            MultiViewToolbar(
                layout = mvState.layout,
                qualityPreset = mvState.qualityPreset,
                autoFillLive = mvState.autoFillLive,
                soloMode = mvState.soloMode,
                globalMuted = mvState.globalMuted,
                liveCount = liveCount,
                drawerOpen = drawerOpen,
                isPopoutWindow = isPopoutWindow,
                focusedSlotIndex = mvState.focusedSlotIndex,
                onSelectLayout = MultiViewController::setLayout,
                onSelectQuality = MultiViewController::setQualityPreset,
                onFillLive = {
                    val added = MultiViewController.fillLiveStreamers()
                    feedback = if (added > 0) {
                        FeedbackMessage(
                            DesktopFeedbackTone.Success,
                            I18nCatalog.format(language, "已填入 {0} 位在播主播", added),
                        )
                    } else {
                        FeedbackMessage(
                            DesktopFeedbackTone.Info,
                            I18nCatalog.tr(language, "没有更多可填入空位的在播主播"),
                        )
                    }
                },
                onToggleAutoFill = { MultiViewController.setAutoFillLive(!mvState.autoFillLive) },
                onSetSoloMode = MultiViewController::setSoloMode,
                onToggleGlobalMute = MultiViewController::toggleGlobalMute,
                onToggleDrawer = { drawerOpen = !drawerOpen },
                onClearAll = MultiViewController::clearAllSlots,
                onTogglePopout = {
                    if (isPopoutWindow) onDockToMain() else MultiViewController.setPoppedOut(true)
                },
                onExitFocus = MultiViewController::clearFocusSlot,
            )

            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(Color.Black)
                        .padding(6.dp),
                ) {
                    val focusedIdx = mvState.focusedSlotIndex
                    if (focusedIdx != null && focusedIdx in mvState.tiles.indices) {
                        val tile = mvState.tiles[focusedIdx]
                        val s = tile.streamerId?.let { streamerById[it] }
                        MultiViewTileCell(
                            tile = tile,
                            streamer = s,
                            recSession = s?.let(::findRecSession),
                            replaySession = s?.let(::findReplaySession),
                            avatarUrl = s?.let { directory[it.sessionKey]?.avatarUrl },
                            slotCount = mvState.layout.slotCount,
                            isFocused = true,
                            onPickStreamer = { pickerSlotIndex = focusedIdx },
                            onSelectAudio = { MultiViewController.selectAudioSlot(focusedIdx) },
                            onVolumeChange = { MultiViewController.setSlotVolume(focusedIdx, it, persist = false) },
                            onVolumeCommit = { MultiViewController.commitSlotVolume() },
                            onToggleFocus = { MultiViewController.clearFocusSlot() },
                            onPromoteToHero = { MultiViewController.swapSlots(focusedIdx, 0) },
                            onToggleDanmaku = { MultiViewController.toggleSlotDanmaku(focusedIdx) },
                            onRefresh = { MultiViewController.refreshSlot(focusedIdx) },
                            onRemove = { MultiViewController.assignSlot(focusedIdx, null) },
                            onToggleRecord = { s?.let(::toggleRecord) },
                            onAddMarker = { s?.let(::addLiveMarker) },
                            onSplitSegment = { s?.let(::splitSegmentNow) },
                            onSaveReplay = { s?.let(::saveReplayNow) },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        MultiViewGrid(
                            layout = mvState.layout,
                            modifier = Modifier.fillMaxSize(),
                        ) { slotIdx, modifier ->
                            val tile = mvState.tiles.getOrNull(slotIdx) ?: MultiViewTileSnapshot(slotIndex = slotIdx)
                            val s = tile.streamerId?.let { streamerById[it] }
                            MultiViewTileCell(
                                tile = tile,
                                streamer = s,
                                recSession = s?.let(::findRecSession),
                                replaySession = s?.let(::findReplaySession),
                                avatarUrl = s?.let { directory[it.sessionKey]?.avatarUrl },
                                slotCount = mvState.layout.slotCount,
                                isFocused = false,
                                onPickStreamer = { pickerSlotIndex = slotIdx },
                                onSelectAudio = { MultiViewController.selectAudioSlot(slotIdx) },
                                onVolumeChange = { MultiViewController.setSlotVolume(slotIdx, it, persist = false) },
                                onVolumeCommit = { MultiViewController.commitSlotVolume() },
                                onToggleFocus = { MultiViewController.toggleFocusSlot(slotIdx) },
                                onPromoteToHero = { MultiViewController.swapSlots(slotIdx, 0) },
                                onToggleDanmaku = { MultiViewController.toggleSlotDanmaku(slotIdx) },
                                onRefresh = { MultiViewController.refreshSlot(slotIdx) },
                                onRemove = { MultiViewController.assignSlot(slotIdx, null) },
                                onToggleRecord = { s?.let(::toggleRecord) },
                                onAddMarker = { s?.let(::addLiveMarker) },
                                onSplitSegment = { s?.let(::splitSegmentNow) },
                                onSaveReplay = { s?.let(::saveReplayNow) },
                                modifier = modifier,
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = drawerOpen) {
                    MultiViewStreamerDrawer(
                        streamers = streamers,
                        statuses = statuses,
                        assignedSlotById = remember(mvState.tiles) {
                            mvState.tiles.mapNotNull { t -> t.streamerId?.let { it to t.slotIndex } }.toMap()
                        },
                        onSelectStreamer = { streamer ->
                            val assigned = MultiViewController.assignFirstAvailableSlot(streamer.id)
                            if (assigned == null) {
                                feedback = FeedbackMessage(
                                    DesktopFeedbackTone.Warning,
                                    I18nCatalog.tr(language, "当前布局所有格位已满，请先切换更大布局或清出一个格位"),
                                )
                            } else {
                                feedback = FeedbackMessage(
                                    DesktopFeedbackTone.Success,
                                    I18nCatalog.format(language, "已将 {0} 放入第 {1} 格", streamer.label, assigned + 1),
                                )
                            }
                        },
                        onClose = { drawerOpen = false },
                    )
                }
            }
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
            currentStreamerId = mvState.tiles.getOrNull(targetSlot)?.streamerId,
            onSelect = { sid ->
                MultiViewController.assignSlot(targetSlot, sid)
                pickerSlotIndex = null
            },
            onDismiss = { pickerSlotIndex = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MultiViewToolbar(
    layout: MultiViewLayout,
    qualityPreset: MultiViewQualityPreset,
    autoFillLive: Boolean,
    soloMode: Boolean,
    globalMuted: Boolean,
    liveCount: Int,
    drawerOpen: Boolean,
    isPopoutWindow: Boolean,
    focusedSlotIndex: Int?,
    onSelectLayout: (MultiViewLayout) -> Unit,
    onSelectQuality: (MultiViewQualityPreset) -> Unit,
    onFillLive: () -> Unit,
    onToggleAutoFill: () -> Unit,
    onSetSoloMode: (Boolean) -> Unit,
    onToggleGlobalMute: () -> Unit,
    onToggleDrawer: () -> Unit,
    onClearAll: () -> Unit,
    onTogglePopout: () -> Unit,
    onExitFocus: () -> Unit,
) {
    val language = LocalAppLanguage.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(AppleColors.SidebarBackground)
            .border(0.8.dp, AppleColors.HairlineBorder)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FlowRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (focusedSlotIndex != null) {
                DesktopPrimaryButton(
                    onClick = onExitFocus,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Icon(Icons.Default.FullscreenExit, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(tr("退出聚焦 (Esc)"), fontSize = 12.sp)
                }
            }

            // 布局切换胶囊
            Row(
                modifier = Modifier
                    .clip(AppDimens.RadiusControl)
                    .background(AppleColors.SurfaceElevated)
                    .border(0.7.dp, AppleColors.HairlineBorder, AppDimens.RadiusControl)
                    .padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                MultiViewLayout.entries.forEach { preset ->
                    val selected = preset == layout && focusedSlotIndex == null
                    val label = when (preset) {
                        MultiViewLayout.SINGLE -> "1"
                        MultiViewLayout.DUAL -> "1×2"
                        MultiViewLayout.ONE_PLUS_TWO -> "1+2"
                        MultiViewLayout.GRID_2X2 -> "2×2"
                        MultiViewLayout.ONE_PLUS_FIVE -> "1+5"
                        MultiViewLayout.GRID_3X3 -> "3×3"
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (selected) AppleColors.Accent else Color.Transparent)
                            .clickable {
                                if (focusedSlotIndex != null) onExitFocus()
                                onSelectLayout(preset)
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            style = TabularNumberStyle,
                            color = if (selected) Color.White else AppleColors.LabelSecondary,
                        )
                    }
                }
            }

            // 画质减负档位
            DesktopDropdown(
                options = MultiViewQualityPreset.entries,
                selected = qualityPreset,
                labelFor = { preset ->
                    when (preset) {
                        MultiViewQualityPreset.ECO -> I18nCatalog.tr(language, "省资源")
                        MultiViewQualityPreset.BALANCED -> I18nCatalog.tr(language, "均衡画质")
                        MultiViewQualityPreset.HIGH -> I18nCatalog.tr(language, "高清画质")
                    }
                },
                onSelect = onSelectQuality,
                modifier = Modifier.width(106.dp),
            )

            DesktopSecondaryButton(
                onClick = onFillLive,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(5.dp))
                Text(tr("填充在播 ({0})", liveCount), fontSize = 12.sp)
            }

            DesktopFilterPill(
                label = tr("自动补入"),
                selected = autoFillLive,
                onClick = onToggleAutoFill,
            )

            DesktopFilterPill(
                label = if (soloMode) tr("单路发声") else tr("多路混听"),
                selected = !soloMode,
                onClick = { onSetSoloMode(!soloMode) },
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppTooltip(if (globalMuted) tr("取消全局静音") else tr("全局静音")) {
                IconButton(onClick = onToggleGlobalMute, modifier = Modifier.size(30.dp)) {
                    Icon(
                        imageVector = if (globalMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                        contentDescription = null,
                        tint = if (globalMuted) AppleColors.DangerText else AppleColors.LabelPrimary,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
            AppTooltip(tr("清空全部格位")) {
                IconButton(onClick = onClearAll, modifier = Modifier.size(30.dp)) {
                    Icon(
                        imageVector = Icons.Outlined.ClearAll,
                        contentDescription = null,
                        tint = AppleColors.LabelSecondary,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
            AppTooltip(tr("在播主播列表")) {
                IconButton(onClick = onToggleDrawer, modifier = Modifier.size(30.dp)) {
                    Icon(
                        imageVector = Icons.Default.ViewSidebar,
                        contentDescription = null,
                        tint = if (drawerOpen) AppleColors.Accent else AppleColors.LabelPrimary,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
            AppTooltip(if (isPopoutWindow) tr("召回到主窗口") else tr("在独立窗口中打开")) {
                IconButton(onClick = onTogglePopout, modifier = Modifier.size(30.dp)) {
                    Icon(
                        imageVector = if (isPopoutWindow) Icons.Default.CallReceived else Icons.Outlined.OpenInNew,
                        contentDescription = null,
                        tint = AppleColors.LabelPrimary,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun MultiViewGrid(
    layout: MultiViewLayout,
    modifier: Modifier = Modifier,
    tileContent: @Composable (slotIndex: Int, Modifier) -> Unit,
) {
    val gap = 6.dp
    when (layout) {
        MultiViewLayout.SINGLE -> {
            tileContent(0, modifier)
        }
        MultiViewLayout.DUAL -> {
            Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(gap)) {
                tileContent(0, Modifier.weight(1f).fillMaxHeight())
                tileContent(1, Modifier.weight(1f).fillMaxHeight())
            }
        }
        MultiViewLayout.ONE_PLUS_TWO -> {
            Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(gap)) {
                tileContent(0, Modifier.weight(2f).fillMaxHeight())
                Column(modifier = Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gap)) {
                    tileContent(1, Modifier.weight(1f).fillMaxWidth())
                    tileContent(2, Modifier.weight(1f).fillMaxWidth())
                }
            }
        }
        MultiViewLayout.GRID_2X2 -> {
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(gap)) {
                Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    tileContent(0, Modifier.weight(1f).fillMaxHeight())
                    tileContent(1, Modifier.weight(1f).fillMaxHeight())
                }
                Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    tileContent(2, Modifier.weight(1f).fillMaxHeight())
                    tileContent(3, Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
        MultiViewLayout.ONE_PLUS_FIVE -> {
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(gap)) {
                Row(modifier = Modifier.weight(2f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    tileContent(0, Modifier.weight(2f).fillMaxHeight())
                    Column(modifier = Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gap)) {
                        tileContent(1, Modifier.weight(1f).fillMaxWidth())
                        tileContent(2, Modifier.weight(1f).fillMaxWidth())
                    }
                }
                Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    tileContent(3, Modifier.weight(1f).fillMaxHeight())
                    tileContent(4, Modifier.weight(1f).fillMaxHeight())
                    tileContent(5, Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
        MultiViewLayout.GRID_3X3 -> {
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(gap)) {
                for (r in 0 until 3) {
                    Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        for (c in 0 until 3) {
                            tileContent(r * 3 + c, Modifier.weight(1f).fillMaxHeight())
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MultiViewTileCell(
    tile: MultiViewTileSnapshot,
    streamer: Streamer?,
    recSession: RecordingSession?,
    replaySession: ReplaySession?,
    avatarUrl: String?,
    slotCount: Int,
    isFocused: Boolean,
    onPickStreamer: () -> Unit,
    onSelectAudio: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onVolumeCommit: () -> Unit,
    onToggleFocus: () -> Unit,
    onPromoteToHero: () -> Unit,
    onToggleDanmaku: () -> Unit,
    onRefresh: () -> Unit,
    onRemove: () -> Unit,
    onToggleRecord: () -> Unit,
    onAddMarker: () -> Unit,
    onSplitSegment: () -> Unit,
    onSaveReplay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val language = LocalAppLanguage.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val isRecording = recSession != null && recSession.phase == Phase.RECORDING
    val isRecordingActive = recSession != null && recSession.phase != Phase.IDLE
    val isReplaying = replaySession != null && replaySession.phase == ReplayPhase.BUFFERING
    val danmakuSupported = streamer != null && DanmakuClients.supports(streamer.platform)

    val borderColor = when {
        isRecording -> StatusColors.Recording.copy(alpha = 0.85f)
        tile.audioEnabled -> AppleColors.Accent
        hovered -> Color.White.copy(alpha = 0.35f)
        else -> Color.White.copy(alpha = 0.12f)
    }
    val borderWidth = if (tile.audioEnabled || isRecording) 1.5.dp else 0.8.dp
    val shape = RoundedCornerShape(8.dp)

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
                    if (tile.slotIndex > 0 && slotCount > 1) {
                        add(ContextMenuItem(I18nCatalog.tr(language, "移至主画面（第 1 格）")) { onPromoteToHero() })
                    }
                    add(ContextMenuItem(I18nCatalog.tr(language, "更换该格主播")) { onPickStreamer() })
                    if (danmakuSupported) {
                        add(
                            ContextMenuItem(
                                if (tile.danmakuEnabled) I18nCatalog.tr(language, "关闭实时弹幕") else I18nCatalog.tr(language, "开启实时弹幕"),
                            ) { onToggleDanmaku() },
                        )
                    }
                    add(ContextMenuItem(I18nCatalog.tr(language, "刷新直播流")) { onRefresh() })
                    add(ContextMenuItem(I18nCatalog.tr(language, "移出格位")) { onRemove() })
                }
            }
        },
    ) {
        Box(
            modifier = modifier
                .clip(shape)
                .background(Color.Black)
                .border(borderWidth, borderColor, shape)
                .hoverable(interaction)
                .combinedClickable(
                    onClick = { if (streamer == null) onPickStreamer() else onSelectAudio() },
                    onDoubleClick = { if (streamer != null) onToggleFocus() },
                ),
        ) {
            if (streamer == null) {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = if (hovered) 0.16f else 0.08f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.78f),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Text(
                        text = tr("第 {0} 格 · 点击添加主播", tile.slotIndex + 1),
                        fontSize = 12.sp,
                        color = Color.White.copy(alpha = 0.62f),
                    )
                }
            } else {
                // 视频画布（零重组直绘）
                if (tile.phase == MultiViewTilePhase.PLAYING) {
                    LiveVideoCanvas(
                        frameState = MultiViewController.frameStateFor(tile.slotIndex),
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    TilePlaceholderContent(
                        tile = tile,
                        streamer = streamer,
                        avatarUrl = avatarUrl,
                        onRefresh = onRefresh,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }

                // 顶部信息条（始终轻显主播名与录制/声音状态，悬停时展示换格与移出按钮）
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent),
                            ),
                        )
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(PlatformBrand.colorOf(streamer.platform)),
                    )
                    Text(
                        text = streamer.label,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isRecording) {
                        val clock = Format.formatClock(recSession!!.stats.outputDurationMillis)
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(StatusColors.Recording.copy(alpha = 0.88f))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text("REC $clock", fontSize = 10.sp, fontWeight = FontWeight.Bold, style = TabularNumberStyle, color = Color.White)
                        }
                    } else if (isReplaying) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(StatusColors.Info.copy(alpha = 0.85f))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        ) {
                            Text(tr("回放中"), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        }
                    }
                    if (tile.audioEnabled) {
                        Icon(
                            imageVector = Icons.Default.VolumeUp,
                            contentDescription = null,
                            tint = AppleColors.Accent,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    if (hovered) {
                        if (tile.slotIndex > 0 && slotCount > 1 && !isFocused) {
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

                // 轻量实时弹幕浮层（默认关，最多 4 条半透明短句）
                if (tile.danmakuEnabled && tile.recentDanmaku.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 8.dp, end = 8.dp, bottom = if (hovered) 42.dp else 8.dp)
                            .widthIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        tile.recentDanmaku.forEach { dm ->
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(
                                        if (dm.isSuperChat) StatusColors.Recording.copy(alpha = 0.8f) else Color.Black.copy(alpha = 0.56f),
                                    )
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (dm.user.isNotEmpty()) {
                                    Text(
                                        text = "${dm.user}:",
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = StatusColors.Info,
                                        maxLines = 1,
                                    )
                                }
                                Text(
                                    text = dm.text,
                                    fontSize = 10.5.sp,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                // 底部悬停切片佬工具条
                AnimatedVisibility(
                    visible = hovered,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f)),
                                ),
                            )
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        TileHudIconButton(
                            icon = if (tile.audioEnabled) Icons.Default.VolumeUp else Icons.Default.VolumeOff,
                            tooltip = if (tile.audioEnabled) tr("声音已开（点击切换）") else tr("切换声音到此格"),
                            tint = if (tile.audioEnabled) AppleColors.Accent else Color.White,
                            onClick = onSelectAudio,
                        )
                        Slider(
                            value = tile.volume,
                            onValueChange = onVolumeChange,
                            onValueChangeFinished = onVolumeCommit,
                            modifier = Modifier.width(64.dp).height(20.dp),
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = AppleColors.Accent,
                                inactiveTrackColor = Color.White.copy(alpha = 0.25f),
                            ),
                        )

                        Spacer(Modifier.weight(1f))

                        // 一键录制 / 停录
                        TileHudIconButton(
                            icon = if (isRecordingActive) Icons.Default.StopCircle else Icons.Default.FiberManualRecord,
                            tooltip = if (isRecordingActive) tr("停止录制") else tr("立即开录"),
                            tint = if (isRecordingActive) StatusColors.Recording else Color.White,
                            onClick = onToggleRecord,
                        )
                        // 打高能点
                        if (isRecording) {
                            TileHudIconButton(
                                icon = Icons.Default.Flag,
                                tooltip = tr("记录高能打点"),
                                tint = StatusColors.Queued,
                                onClick = onAddMarker,
                            )
                            // 不断流切分段
                            TileHudIconButton(
                                icon = Icons.Default.ContentCut,
                                tooltip = if (recSession?.splitPending == true) tr("正在等待关键帧切段…") else tr("不断流切分段"),
                                tint = if (recSession?.splitPending == true) AppleColors.Accent else Color.White,
                                onClick = onSplitSegment,
                            )
                        }
                        // 保存即时回放
                        if (isReplaying) {
                            TileHudIconButton(
                                icon = Icons.Default.Replay,
                                tooltip = tr("立即保存即时回放"),
                                tint = StatusColors.Info,
                                onClick = onSaveReplay,
                            )
                        }
                        // 轻量实时弹幕
                        if (danmakuSupported) {
                            TileHudIconButton(
                                icon = Icons.Default.ChatBubbleOutline,
                                tooltip = if (tile.danmakuEnabled) tr("关闭实时弹幕") else tr("开启实时弹幕"),
                                tint = if (tile.danmakuEnabled) AppleColors.Accent else Color.White,
                                onClick = onToggleDanmaku,
                            )
                        }
                        // 聚焦放大 / 还原
                        TileHudIconButton(
                            icon = if (isFocused) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                            tooltip = if (isFocused) tr("退出单格聚焦") else tr("单格放大聚焦"),
                            onClick = onToggleFocus,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TilePlaceholderContent(
    tile: MultiViewTileSnapshot,
    streamer: Streamer,
    avatarUrl: String?,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (tile.phase) {
            MultiViewTilePhase.AUDIO_ONLY -> {
                StreamerAvatar(
                    name = streamer.label,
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
                    name = streamer.label,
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
                DesktopGhostButton(onClick = onRefresh) {
                    Text(tr("重试"), fontSize = 11.5.sp, color = Color.White)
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
                .size(26.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.Black.copy(alpha = 0.42f))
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
 * 零重组视频帧绘制画布：仅在 Canvas 绘制期读取 `frameState.value`，避免多格 24fps 引发 Compose 树重组。
 */
@Composable
private fun LiveVideoCanvas(
    frameState: State<ImageBitmap?>,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val bmp = frameState.value ?: return@Canvas
        val cw = size.width
        val ch = size.height
        if (cw <= 1f || ch <= 1f || bmp.width <= 0 || bmp.height <= 0) return@Canvas
        val scale = min(cw / bmp.width.toFloat(), ch / bmp.height.toFloat())
        val dw = (bmp.width * scale).roundToInt().coerceAtLeast(1)
        val dh = (bmp.height * scale).roundToInt().coerceAtLeast(1)
        val ox = ((cw - dw) / 2f).roundToInt()
        val oy = ((ch - dh) / 2f).roundToInt()
        drawImage(
            image = bmp,
            dstOffset = IntOffset(ox, oy),
            dstSize = IntSize(dw, dh),
            filterQuality = FilterQuality.Low,
        )
    }
}

@Composable
private fun MultiViewStreamerDrawer(
    streamers: List<Streamer>,
    statuses: Map<String, RoomStatus>,
    assignedSlotById: Map<String, Int>,
    onSelectStreamer: (Streamer) -> Unit,
    onClose: () -> Unit,
) {
    val ms = LocalAppStrings.current.monitor
    var query by remember { mutableStateOf("") }
    val filtered = remember(streamers, statuses, query, ms) {
        val q = query.trim().lowercase()
        streamers
            .filter { s ->
                q.isEmpty() ||
                    s.label.lowercase().contains(q) ||
                    s.roomId.lowercase().contains(q) ||
                    (ms.platformNames[s.platform] ?: s.platform.displayName).lowercase().contains(q) ||
                    s.platform.displayName.lowercase().contains(q)
            }
            .sortedByDescending { s -> isMonitorLivePhase(statuses[s.id]?.phase) }
    }
    Column(
        modifier = Modifier
            .width(248.dp)
            .fillMaxHeight()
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
            Text(
                text = tr("主播上墙"),
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppleColors.LabelPrimary,
            )
            AppTooltip(tr("关闭")) {
                IconButton(onClick = onClose, modifier = Modifier.size(26.dp)) {
                    Icon(Icons.Default.Close, contentDescription = tr("关闭"), modifier = Modifier.size(15.dp))
                }
            }
        }
        AppSearchField(
            value = query,
            onValueChange = { query = it },
            placeholder = tr("搜索主播…"),
            modifier = Modifier.fillMaxWidth(),
        )
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(filtered, key = { it.id }) { s ->
                val isLive = isMonitorLivePhase(statuses[s.id]?.phase)
                val assignedSlot = assignedSlotById[s.id]
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(AppDimens.RadiusControl)
                        .background(
                            if (assignedSlot != null) AppleColors.AccentSoft else AppleColors.SurfaceElevated.copy(alpha = 0.6f),
                        )
                        .clickable { onSelectStreamer(s) }
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (isLive) StatusColors.Live else AppleColors.LabelTertiary.copy(alpha = 0.45f)),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = s.label,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = AppleColors.LabelPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${ms.platformNames[s.platform] ?: s.platform.displayName} · ${s.roomId}",
                            fontSize = 10.5.sp,
                            color = AppleColors.LabelSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (assignedSlot != null) {
                        Text(
                            text = tr("第 {0} 格", assignedSlot + 1),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppleColors.Accent,
                            style = TabularNumberStyle,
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
    currentStreamerId: String?,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val ms = LocalAppStrings.current.monitor
    var query by remember { mutableStateOf("") }
    val filtered = remember(streamers, statuses, query, ms) {
        val q = query.trim().lowercase()
        streamers
            .filter { s ->
                q.isEmpty() ||
                    s.label.lowercase().contains(q) ||
                    s.roomId.lowercase().contains(q) ||
                    (ms.platformNames[s.platform] ?: s.platform.displayName).lowercase().contains(q) ||
                    s.platform.displayName.lowercase().contains(q)
            }
            .sortedByDescending { s -> isMonitorLivePhase(statuses[s.id]?.phase) }
    }
    DesktopModalDialog(
        onDismissRequest = onDismiss,
        title = tr("选择第 {0} 格主播", slotIndex + 1),
        width = 440.dp,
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
                modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(filtered, key = { it.id }) { s ->
                    val isLive = isMonitorLivePhase(statuses[s.id]?.phase)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(AppDimens.RadiusControl)
                            .background(
                                if (s.id == currentStreamerId) AppleColors.AccentSoft else AppleColors.SurfaceElevated,
                            )
                            .clickable { onSelect(s.id) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (isLive) StatusColors.Live else AppleColors.LabelTertiary.copy(alpha = 0.45f)),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = s.label,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = AppleColors.LabelPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${ms.platformNames[s.platform] ?: s.platform.displayName} · ${s.roomId}",
                                fontSize = 11.sp,
                                color = AppleColors.LabelSecondary,
                            )
                        }
                        if (isLive) {
                            Text(
                                text = tr("直播中"),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = StatusColors.Live,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun isMonitorLivePhase(phase: MonitorPhase?): Boolean =
    phase == MonitorPhase.RECORDING ||
        phase == MonitorPhase.REPLAY_BUFFERING ||
        phase == MonitorPhase.WATCH_ONLY ||
        phase == MonitorPhase.QUEUED
