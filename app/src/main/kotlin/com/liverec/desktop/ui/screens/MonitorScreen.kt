package com.liverec.desktop.ui.screens

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.DesktopUtils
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
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.NavItem
import com.liverec.desktop.ui.components.*
import com.liverec.desktop.ui.onNavRequested
import com.liverec.desktop.ui.roomLabelsOf
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import com.sun.jna.Function
import com.sun.jna.NativeLibrary
import com.sun.jna.Platform
import com.sun.jna.ptr.IntByReference
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

internal enum class MonitorRoomAction(val label: String) {
    Open("在浏览器中打开直播间"), Copy("复制直播间链接"), Check("立即检测开播"),
    Start("立即录制"), Stop("停止录制"), Pause("设为「仅检测提醒（不自动录）」"),
    Resume("设为「开播自动录制」"), Edit("编辑主播配置"), Remove("删除此主播"),
}

@Composable
fun MonitorScreen() {
    val streamers by MonitorHost.streamers.collectAsState()
    val isMonitoring by MonitorHost.running.collectAsState()
    val statuses by MonitorHost.statuses.collectAsState()
    val sessions by RecordingController.sessions.collectAsState()
    val directory by RoomDirectory.entries.collectAsState()
    val config by MonitorHost.config.collectAsState()

    var showAddDialog by remember { mutableStateOf(false) }
    var showManualRecordDialog by remember { mutableStateOf(false) }
    var showSnifferDialog by remember { mutableStateOf(false) }
    var editingStreamer by remember { mutableStateOf<Streamer?>(null) }
    var streamerToDelete by remember { mutableStateOf<Streamer?>(null) }
    var feedback by remember { mutableStateOf<FeedbackMessage?>(null) }

    Box(Modifier.fillMaxSize()) {
        MonitorWorkbench(
            streamers = streamers,
            statuses = statuses,
            activeSessions = sessions,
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
            onSniffer = { showSnifferDialog = true },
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
                    MonitorRoomAction.Start -> RecordingController.start(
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
                    MonitorRoomAction.Stop, MonitorRoomAction.Pause -> MonitorHost.pauseAutoRecord(streamer.id)
                    MonitorRoomAction.Resume -> MonitorHost.resumeAutoRecord(streamer.id)
                    MonitorRoomAction.Edit -> editingStreamer = streamer
                    MonitorRoomAction.Remove -> streamerToDelete = streamer
                }
            },
            onOpenSettings = { onNavRequested?.invoke(NavItem.SETTINGS) },
        )

        if (showAddDialog) AddStreamerDialog(onDismissRequest = { showAddDialog = false })
        if (showManualRecordDialog) {
            ManualRecordDialog(
                onDismissRequest = { showManualRecordDialog = false },
                onStarted = { feedback = FeedbackMessage(DesktopFeedbackTone.Info, it) },
            )
        }
        if (showSnifferDialog) ResourceSnifferDialog(onDismissRequest = { showSnifferDialog = false })

        editingStreamer?.let { streamer ->
            EditStreamerDialog(streamer = streamer, onDismissRequest = { editingStreamer = null })
        }
        streamerToDelete?.let { streamer ->
            AlertDialog(
                onDismissRequest = { streamerToDelete = null },
                title = { Text("确认移除主播", fontWeight = FontWeight.Bold) },
                text = { Text("确定要从监控列表中移除「${streamer.label}」吗？", color = AppleColors.LabelSecondary) },
                confirmButton = {
                    Button(
                        onClick = {
                            MonitorHost.removeStreamer(streamer.id)
                            streamerToDelete = null
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = StatusColors.Error),
                        shape = AppDimens.RadiusControl,
                    ) { Text("删除") }
                },
                dismissButton = { TextButton(onClick = { streamerToDelete = null }) { Text("取消") } },
                containerColor = AppleColors.CardBackground,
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
    get() = this == MonitorPhase.RECORDING || this == MonitorPhase.WATCH_ONLY || this == MonitorPhase.QUEUED

private val MonitorRowModel.isLive: Boolean
    get() = activeRecording || roomStatus.phase.isLive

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
) {
    var query by remember { mutableStateOf("") }
    var platformFilter by remember { mutableStateOf<PlatformId?>(null) }
    var statusFilter by remember { mutableStateOf(monitorStatusFilters.first()) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var overlay by remember { mutableStateOf<MonitorOverlay?>(null) }
    var restoreFocusTo by remember { mutableStateOf<MonitorOverlay?>(null) }
    val listState = rememberLazyListState()
    val attentionFocus = remember { FocusRequester() }

    val sessionsByKey = remember(activeSessions) { activeSessions.associateBy { it.key } }
    val sessionKeys = sessionsByKey.keys
    val directoryText = remember(streamers, directory, query, statuses) {
        monitorDirectoryTextByStreamerId(streamers, directory, nowMillis = System.currentTimeMillis())
    }
    val rows = remember(streamers, statuses, sessionKeys, directoryText) {
        stableMonitorRows(streamers, statuses, sessionKeys, directoryText)
    }
    val visibleRows = remember(rows, query, platformFilter, statusFilter) {
        val scope = if (statusFilter.liveOnly) rows.filter { it.isLive } else rows
        filterMonitorRows(scope, query, platformFilter, statusFilter.status)
    }
    fun sessionFor(row: MonitorRowModel): RecordingSession? =
        sessionsByKey[row.streamer.sessionKey] ?: sessionsByKey[row.streamer.legacyMonitorSessionKey]

    val attention = remember(rows) {
        rows.filter { it.uiStatus in monitorAttentionStatuses }
    }
    val overlayRoomId = (overlay as? MonitorOverlay.Room)?.streamerId
    val overlayRow = rows.firstOrNull { it.streamer.id == overlayRoomId }
    val selectedRow = rows.firstOrNull { it.streamer.id == selectedId }
    fun dismissOverlay() {
        restoreFocusTo = overlay
        overlay = null
    }
    LaunchedEffect(overlayRoomId, overlayRow != null) {
        if (overlayRoomId != null && overlayRow == null) dismissOverlay()
    }
    val restoreRoomId = (restoreFocusTo as? MonitorOverlay.Room)?.streamerId
    val restoreIndex = if (restoreRoomId != null) visibleRows.indexOfFirst { it.streamer.id == restoreRoomId } else -1
    LaunchedEffect(restoreFocusTo, restoreIndex) {
        if (restoreFocusTo == null) return@LaunchedEffect
        if (restoreIndex < 0) {
            // The room could have been removed or filtered out by a phase update while the dialog was open.
            withFrameNanos { }
            attentionFocus.requestFocus()
            restoreFocusTo = null
        } else if (listState.layoutInfo.visibleItemsInfo.none { it.key == restoreRoomId }) {
            listState.scrollToItem(restoreIndex)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().padding(24.dp)) {
        val wide = maxWidth >= 1000.dp
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DesktopPageHeader(title = "主播监控", description = null, breadcrumb = null, actions = {
                MonitorButton("批量检测", onBatchCheck)
                MonitorButton("手动录制", onManualRecord)
                MonitorButton("嗅探下载", onSniffer)
                DesktopSecondaryButton(
                    onClick = onToggleScheduling,
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    modifier = if (isMonitoring) {
                        Modifier.border(0.9.dp, AppleColors.Accent.copy(alpha = 0.45f), AppDimens.RadiusControl)
                    } else Modifier,
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (isMonitoring) AppleColors.Accent else AppleColors.LabelTertiary),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (isMonitoring) "暂停调度" else "启动调度",
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        fontWeight = if (isMonitoring) FontWeight.Medium else FontWeight.Normal,
                        color = if (isMonitoring) AppleColors.Accent else AppleColors.LabelPrimary,
                        maxLines = 1,
                    )
                }
                Button(
                    onClick = onAdd,
                    modifier = Modifier.height(32.dp),
                    shape = AppDimens.RadiusControl,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                ) { Text("添加主播", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
            })
            StudioSummary(listOf(
                "主播" to "${streamers.size} 位",
                "直播中" to "${rows.count { it.isLive }} 路",
                "录制中" to "${activeSessions.size} 路",
                "待录制" to "${statuses.values.count { it.phase == MonitorPhase.QUEUED }} 路",
                "录制并发" to if (config.maxConcurrentRecordings == 0) "无限制" else "${config.maxConcurrentRecordings} 路",
            ))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                AppSearchField(query, { query = it }, "搜索主播、房间号、标题…", Modifier.weight(1f))
                DesktopDropdown(listOf(null) + PlatformId.entries, platformFilter,
                    { "平台：${it?.displayName ?: "全部"}" }, { platformFilter = it }, Modifier.width(122.dp))
                DesktopDropdown(monitorStatusFilters, statusFilter,
                    { "状态：${it.label}" }, { statusFilter = it }, Modifier.width(174.dp))
                MonitorButton(
                    label = "需要关注 ${attention.size}",
                    onClick = { if (wide) selectedId = null else overlay = MonitorOverlay.Attention },
                    modifier = Modifier.focusRequester(attentionFocus).testTag("monitor-attention")
                        .then(
                            if (attention.isNotEmpty()) {
                                Modifier.border(0.9.dp, StatusColors.Queued.copy(alpha = 0.55f), AppDimens.RadiusControl)
                            } else Modifier,
                        ),
                )
            }

            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (visibleRows.isEmpty()) {
                    val emptyConfig = streamers.isEmpty()
                    DesktopStatePanel(
                        state = DesktopContentState.Empty(
                            Icons.Default.LiveTv,
                            if (emptyConfig) "尚未添加任何监控主播" else "没有符合条件的主播",
                            if (emptyConfig) "添加需要检测开播或自动录制的直播间。" else "试试清除搜索或重置平台和状态筛选。",
                        ),
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        action = if (emptyConfig) null else {
                            {
                                MonitorButton("清除筛选", {
                                    query = ""
                                    platformFilter = null
                                    statusFilter = monitorStatusFilters.first()
                                })
                            }
                        },
                    )
                } else {
                    Column(
                        Modifier.weight(1f).fillMaxHeight()
                            .clip(AppDimens.RadiusCard)
                            .background(AppleColors.CardBackground)
                            .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
                    ) {
                        MonitorRowColumns(
                            modifier = Modifier.background(AppleColors.SurfaceElevated).padding(end = 8.dp),
                            identity = { MonitorColumnLabel("主播 / 平台") },
                            status = { MonitorColumnLabel("状态 / 诊断") },
                            duration = { MonitorColumnLabel("已录时长") },
                            writes = { MonitorColumnLabel("码率 / 写入量") },
                            actions = { MonitorColumnLabel("操作") },
                        )
                        HorizontalDivider(color = AppleColors.HairlineBorder)
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                state = listState,
                                contentPadding = PaddingValues(end = 8.dp, bottom = 4.dp),
                            ) {
                                items(visibleRows, key = { it.streamer.id }) { row ->
                                    MacStreamerCard(
                                        row, directory, sessionFor(row), allowRecordingPulse,
                                        selected = wide && row.streamer.id == selectedRow?.streamer?.id,
                                        restoreFocus = restoreRoomId == row.streamer.id,
                                        onFocusRestored = { restoreFocusTo = null },
                                        onDetails = {
                                            if (wide) selectedId = row.streamer.id else overlay = MonitorOverlay.Room(row.streamer.id)
                                        },
                                        onAction = { onRoomAction(row.streamer, it) },
                                    )
                                    HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.55f), thickness = 0.7.dp)
                                }
                            }
                            AppVerticalScrollbar(listState, modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                        }
                    }
                }
                if (wide) {
                    val panelModifier = Modifier.width(252.dp).fillMaxHeight()
                        .clip(AppDimens.RadiusCard)
                        .background(AppleColors.CardBackground)
                        .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard)
                    if (selectedRow == null) {
                        MonitorContextPanel(rows, attention, config, onRoomAction, onOpenSettings, panelModifier)
                    } else {
                        key(selectedRow.streamer.id) {
                            MonitorRoomDetail(selectedRow, directory, sessionFor(selectedRow), { onRoomAction(selectedRow.streamer, it) },
                                onClose = { selectedId = null }, modifier = panelModifier)
                        }
                    }
                }
            }
        }
        when (overlay) {
            MonitorOverlay.Attention -> MonitorDetailDialog("运行概况", ::dismissOverlay) {
                MonitorContextPanel(rows, attention, config, onRoomAction, onOpenSettings, Modifier.fillMaxWidth().weight(1f))
            }
            is MonitorOverlay.Room -> if (overlayRow != null) {
                MonitorDetailDialog("主播详情", ::dismissOverlay) {
                    MonitorRoomDetail(overlayRow, directory, sessionFor(overlayRow), { onRoomAction(overlayRow.streamer, it) },
                        onClose = null, modifier = Modifier.fillMaxWidth().weight(1f))
                }
            }
            null -> Unit
        }
    }
}

@Composable
private fun MonitorColumnLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = AppleColors.LabelSecondary)
}

@Composable
private fun MonitorRowColumns(
    modifier: Modifier,
    identity: @Composable () -> Unit,
    status: @Composable () -> Unit,
    duration: @Composable () -> Unit,
    writes: @Composable () -> Unit,
    actions: @Composable () -> Unit,
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.weight(1.12f)) { identity() }
        Box(Modifier.weight(1f)) { status() }
        Box(Modifier.width(76.dp)) { duration() }
        Box(Modifier.width(90.dp)) { writes() }
        Box(Modifier.width(176.dp), contentAlignment = Alignment.CenterEnd) { actions() }
    }
}

@Composable
private fun MacStreamerCard(
    row: MonitorRowModel,
    directory: Map<String, RoomDirectory.Entry>,
    session: RecordingSession?,
    allowRecordingPulse: Boolean,
    selected: Boolean,
    restoreFocus: Boolean,
    onFocusRestored: () -> Unit,
    onDetails: () -> Unit,
    onAction: (MonitorRoomAction) -> Unit,
) {
    val streamer = row.streamer
    val label = roomLabelsOf(streamer.platform.key, streamer.roomId, streamer.recordName, directory).main
    val entry = directory[streamer.sessionKey]
    val status = row.presentedStatus()
    val telemetry = monitorTelemetry(session)
    val trigger = remember(streamer.id) { FocusRequester() }
    LaunchedEffect(restoreFocus) {
        if (restoreFocus) {
            withFrameNanos { }
            trigger.requestFocus()
            onFocusRestored()
        }
    }
    val rowInteraction = remember { MutableInteractionSource() }
    val rowHovered by rowInteraction.collectIsHoveredAsState()
    ContextMenuArea(items = { monitorActions(row).map { action -> ContextMenuItem(action.label) { onAction(action) } } }) {
        MonitorRowColumns(
            modifier = Modifier.testTag("monitor-row:${streamer.id}")
                .hoverable(rowInteraction)
                .background(
                    when {
                        selected -> AppleColors.Accent.copy(alpha = 0.10f)
                        rowHovered -> AppleColors.SurfaceHover.copy(alpha = 0.45f)
                        else -> AppleColors.CardBackground
                    },
                ),
            identity = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Directory population remains with the monitor; painting a row need not resolve another room.
                    val avatar = entry?.avatarUrl?.takeIf { it.isNotBlank() && !entry.isStale(System.currentTimeMillis()) }
                    StreamerAvatar(label, size = 28.dp, platformKey = streamer.platform.key.takeIf { avatar != null },
                        roomId = streamer.roomId.takeIf { avatar != null }, avatarUrl = avatar)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        AppTooltip(label) {
                            Text(label, color = AppleColors.LabelPrimary, style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                            PlatformBadge(streamer.platform)
                            Text(streamer.roomId, color = AppleColors.LabelSecondary, fontSize = 11.sp,
                                style = TabularNumberStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        entry?.title?.takeIf { it.isNotBlank() && it != label }?.let { title ->
                            Text(title, color = AppleColors.LabelSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            },
            status = {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (session?.phase == Phase.RECORDING) {
                        StatusBadgePill(status.label, StatusColors.Recording, isPulsing = allowRecordingPulse,
                            modifier = Modifier.testTag("monitor-pulse:${streamer.id}"))
                    } else {
                        DesktopStatusBadge(status.copy(detail = null))
                    }
                    val diagnosis = listOfNotNull(telemetry.connectionMessage, status.detail?.takeUnless { it == status.label })
                        .joinToString(" · ").replace('\n', '·')
                    if (diagnosis.isNotEmpty()) {
                        Text(diagnosis, fontSize = 11.sp, style = TabularNumberStyle,
                            color = AppleColors.LabelSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            },
            duration = { MonitorMetric(telemetry.duration ?: "—") },
            writes = {
                Column {
                    telemetry.bitrate?.let { MonitorMetric(it) }
                    telemetry.size?.let { MonitorMetric(it) }
                    if (telemetry.bitrate == null && telemetry.size == null) MonitorMetric("—")
                }
            },
            actions = {
                val (actionLabel, action) = when {
                    row.activeRecording -> "停止录制" to MonitorRoomAction.Stop
                    row.uiStatus == MonitorUiStatus.Backoff || row.uiStatus == MonitorUiStatus.Dead -> "重新检测" to MonitorRoomAction.Check
                    row.uiStatus == MonitorUiStatus.WatchOnly -> "立即录制" to MonitorRoomAction.Start
                    !streamer.autoRecord && !row.roomStatus.phase.isLive -> "设为自动录" to MonitorRoomAction.Resume
                    !streamer.autoRecord -> "立即录制" to MonitorRoomAction.Start
                    row.uiStatus == MonitorUiStatus.Recording -> "检测" to MonitorRoomAction.Check
                    else -> "手动开录" to MonitorRoomAction.Start
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    MonitorButton("详情", onDetails, Modifier.focusRequester(trigger).testTag("monitor-details:${streamer.id}"))
                    MonitorButton(actionLabel, { onAction(action) }, danger = action == MonitorRoomAction.Stop)
                    MonitorMoreActions(row, onAction, Modifier.testTag("monitor-more:${streamer.id}"))
                }
            },
        )
    }
}

private fun monitorActions(row: MonitorRowModel): List<MonitorRoomAction> = listOf(
    MonitorRoomAction.Open, MonitorRoomAction.Copy, MonitorRoomAction.Check,
    if (row.activeRecording) MonitorRoomAction.Stop else MonitorRoomAction.Start,
    if (row.streamer.autoRecord) MonitorRoomAction.Pause else MonitorRoomAction.Resume,
    MonitorRoomAction.Edit, MonitorRoomAction.Remove,
)

@Composable
internal fun MonitorMoreActions(row: MonitorRowModel, onAction: (MonitorRoomAction) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box {
        MonitorButton("更多", { open = true }, modifier)
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            monitorActions(row).forEach { action ->
                DropdownMenuItem(text = { Text(action.label) }, onClick = { open = false; onAction(action) })
            }
        }
    }
}

@Composable
internal fun MonitorButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, danger: Boolean = false) {
    var focused by remember { mutableStateOf(false) }
    DesktopSecondaryButton(
        onClick = onClick,
        modifier = modifier.onFocusChanged { focused = it.isFocused }
            .then(if (focused) Modifier.border(2.dp, AppleColors.Accent, AppDimens.RadiusControl) else Modifier),
        danger = danger,
        contentPadding = PaddingValues(horizontal = 8.dp),
    ) { Text(label, style = TabularNumberStyle, fontSize = 12.sp, lineHeight = 18.sp, maxLines = 1) }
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
    Text(value, fontSize = 12.sp, color = AppleColors.LabelPrimary, style = TabularNumberStyle)
}

data class StreamerBadge(
    val text: String,
    val active: Boolean = false,
    val isProtected: Boolean = false,
)

internal fun streamerBadgesOf(streamer: Streamer): List<StreamerBadge> = buildList {
    if (streamer.keepForever) {
        add(StreamerBadge("永久保留", active = true, isProtected = true))
    }
    val autoText = if (streamer.autoRecord) "自动录制" else "仅检测提醒"
    add(StreamerBadge(autoText, active = streamer.autoRecord))

    val segText = if (streamer.segmentMinutes == SEGMENT_INHERIT) "分段:默认" else "${streamer.segmentMinutes}m分段"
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
internal fun compactDisplayBadgesOf(streamer: Streamer): List<StreamerBadge> {
    val allDefault = streamer.autoRecord &&
        !streamer.keepForever &&
        streamer.segmentMinutes == SEGMENT_INHERIT &&
        streamer.recordDanmaku == DANMAKU_INHERIT &&
        streamer.recordDanmakuGift == INHERIT_SWITCH &&
        streamer.recordDanmakuSuperChat == INHERIT_SWITCH &&
        streamer.autoConvertToMp4 == INHERIT_SWITCH
    if (allDefault) {
        return listOf(StreamerBadge("自动录 · 默认策略", active = true))
    }
    return streamerBadgesOf(streamer).filter { badge ->
        badge.text != "分段:默认" && badge.text != "弹幕:默认"
    }
}
