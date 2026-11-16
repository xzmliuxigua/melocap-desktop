package com.liverec.desktop.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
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
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.recorder.RecordingSession
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.components.AddStreamerDialog
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppSearchField
import com.liverec.desktop.ui.components.AppToastHost
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.DesktopEmptyState
import com.liverec.desktop.ui.components.DesktopFilterPill
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.DesktopSegmentedControl
import com.liverec.desktop.ui.components.EditStreamerDialog
import com.liverec.desktop.ui.components.PlatformBadge
import com.liverec.desktop.ui.components.PulsingDot
import com.liverec.desktop.ui.components.StatusBadgePill
import com.liverec.desktop.ui.components.StreamerAvatar
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.ui.roomLabelsOf
import com.liverec.desktop.ui.visibleLiveTitle
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

enum class StreamerStatusFilter(val label: String) {
    ALL("全部"),
    RECORDING("录制中"),
    LIVE("直播中"),
    OFFLINE("未开播"),
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MonitorScreen() {
    val streamers by MonitorHost.streamers.collectAsState()
    val isMonitoring by MonitorHost.running.collectAsState()
    val statuses by MonitorHost.statuses.collectAsState()
    val activeSessions by RecordingController.sessions.collectAsState()
    val directory by RoomDirectory.entries.collectAsState()

    var showAddDialog by remember { mutableStateOf(false) }
    var showManualRecordDialog by remember { mutableStateOf(false) }
    var showSnifferDialog by remember { mutableStateOf(false) }
    var editingStreamer by remember { mutableStateOf<Streamer?>(null) }
    var streamerToDelete by remember { mutableStateOf<Streamer?>(null) }

    var searchQuery by remember { mutableStateOf("") }
    var selectedPlatformFilter by remember { mutableStateOf<PlatformId?>(null) }
    var selectedStatusFilter by remember { mutableStateOf(StreamerStatusFilter.ALL) }
    var snackbarMessage by remember { mutableStateOf<String?>(null) }
    val gridState = rememberLazyGridState()

    val liveCount = remember(streamers, statuses) {
        streamers.count { s ->
            val phase = statuses[s.id]?.phase
            phase == MonitorPhase.RECORDING || phase == MonitorPhase.WATCH_ONLY || phase == MonitorPhase.QUEUED
        }
    }
    val recordingCount = activeSessions.size

    val filteredStreamers = remember(streamers, selectedPlatformFilter, selectedStatusFilter, searchQuery, statuses, activeSessions, directory) {
        streamers.filter { s ->
            val status = statuses[s.id]
            val phase = status?.phase
            val isLiving = phase == MonitorPhase.RECORDING || phase == MonitorPhase.WATCH_ONLY || phase == MonitorPhase.QUEUED
            val isRecording = activeSessions.any { it.key == "${s.platform.name}:${s.roomId}" || it.key == s.sessionKey }

            val matchPlatform = selectedPlatformFilter == null || s.platform == selectedPlatformFilter
            val matchStatus = when (selectedStatusFilter) {
                StreamerStatusFilter.ALL -> true
                StreamerStatusFilter.RECORDING -> isRecording
                StreamerStatusFilter.LIVE -> isLiving
                StreamerStatusFilter.OFFLINE -> !isLiving && !isRecording
            }
            val matchQuery = searchQuery.isBlank() ||
                s.displayName.contains(searchQuery, ignoreCase = true) ||
                s.roomId.contains(searchQuery, ignoreCase = true) ||
                (RoomDirectory.titleOf(s.sessionKey)?.contains(searchQuery, ignoreCase = true) == true) ||
                (RoomDirectory.anchorOf(s.sessionKey)?.contains(searchQuery, ignoreCase = true) == true)

            matchPlatform && matchStatus && matchQuery
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 顶部工具栏 (标题与统计 + 快捷操作按钮组同行)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column {
                Text(
                    text = "主播监控中心",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppleColors.LabelPrimary,
                    letterSpacing = (-0.4).sp,
                )
                Spacer(modifier = Modifier.height(3.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "共监控 ${streamers.size} 位",
                        fontSize = 12.sp,
                        color = AppleColors.LabelSecondary,
                        style = TabularNumberStyle,
                    )
                    if (liveCount > 0) {
                        Text(text = "•", color = AppleColors.LabelTertiary)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            PulsingDot(color = AppleColors.SystemGreen, size = 5.dp, pulsing = true)
                            Text(
                                text = "$liveCount 直播中",
                                fontSize = 12.sp,
                                color = AppleColors.SystemGreen,
                                fontWeight = FontWeight.SemiBold,
                                style = TabularNumberStyle,
                            )
                        }
                    }
                    if (recordingCount > 0) {
                        Text(text = "•", color = AppleColors.LabelTertiary)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            PulsingDot(color = AppleColors.SystemRed, size = 5.dp, pulsing = true)
                            Text(
                                text = "$recordingCount 录制中",
                                fontSize = 12.sp,
                                color = AppleColors.SystemRed,
                                fontWeight = FontWeight.SemiBold,
                                style = TabularNumberStyle,
                            )
                        }
                    }
                }
            }

            // 操作按钮组
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 一键全检
                DesktopSecondaryButton(
                    onClick = {
                        if (streamers.isEmpty()) {
                            snackbarMessage = "当前尚未添加任何主播"
                        } else {
                            streamers.forEach { s -> MonitorHost.checkNow(s.id) }
                            snackbarMessage = "已触发全部 ${streamers.size} 位主播即时开播检测"
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Icon(imageVector = Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp), tint = AppleColors.LabelSecondary)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("一键全检")
                }

                // 手动录制
                DesktopSecondaryButton(
                    onClick = { showManualRecordDialog = true },
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Icon(imageVector = Icons.Default.FiberManualRecord, contentDescription = null, modifier = Modifier.size(13.dp), tint = AppleColors.LabelSecondary)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("手动录制")
                }

                // 资源嗅探与下载
                DesktopSecondaryButton(
                    onClick = { showSnifferDialog = true },
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Icon(imageVector = Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(14.dp), tint = AppleColors.LabelSecondary)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("嗅探下载")
                }

                // 开启/暂停监控
                DesktopSecondaryButton(
                    onClick = {
                        if (isMonitoring) MonitorHost.stop() else MonitorHost.start()
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Icon(
                        imageVector = if (isMonitoring) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = if (isMonitoring) AppleColors.SystemGreen else AppleColors.LabelSecondary,
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        if (isMonitoring) "暂停调度" else "启动调度",
                        color = if (isMonitoring) AppleColors.SystemGreen else AppleColors.LabelPrimary,
                        fontWeight = FontWeight.Medium,
                    )
                }

                // 添加主播 (主 CTA 按钮)
                val addBtnInteraction = remember { MutableInteractionSource() }
                Button(
                    onClick = { showAddDialog = true },
                    interactionSource = addBtnInteraction,
                    shape = AppDimens.RadiusControl,
                    colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemGreen),
                    modifier = Modifier
                        .height(32.dp)
                        .desktopPressScale(addBtnInteraction)
                        .pointerHoverIcon(PointerIcon.Hand),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Icon(imageVector = Icons.Default.Add, contentDescription = null, modifier = Modifier.size(15.dp), tint = Color.White)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("添加主播", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
        }

        // 筛选工具栏：搜索、状态滑动分段与轻量平台胶囊
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppSearchField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = "搜索主播、房间号或标题…",
                modifier = Modifier.width(240.dp),
            )

            DesktopSegmentedControl(
                options = StreamerStatusFilter.entries,
                selected = selectedStatusFilter,
                labelFor = { it.label },
                onSelect = { selectedStatusFilter = it },
                slotWidth = 60.dp,
            )

            DesktopFilterPill(
                selected = selectedPlatformFilter == null,
                onClick = { selectedPlatformFilter = null },
                label = "全部 (${streamers.size})",
            )
            PlatformId.entries.forEach { p ->
                val count = streamers.count { it.platform == p }
                if (count > 0 || selectedPlatformFilter == p) {
                    DesktopFilterPill(
                        selected = selectedPlatformFilter == p,
                        onClick = { selectedPlatformFilter = if (selectedPlatformFilter == p) null else p },
                        label = "${p.displayName} ($count)",
                    )
                }
            }
        }

        // 主播卡片网格 (平滑横幅展开与网格重排动画)
        val watchOnlyLiveStreamers = remember(streamers, statuses, activeSessions) {
            streamers.filter { s ->
                !s.autoRecord && statuses[s.id]?.phase == MonitorPhase.WATCH_ONLY &&
                    activeSessions.none { it.key == "${s.platform.name}:${s.roomId}" || it.key == s.sessionKey }
            }
        }

        AnimatedVisibility(
            visible = watchOnlyLiveStreamers.isNotEmpty(),
            enter = expandVertically(AppMotion.ExpandSpring) + fadeIn(tween(AppMotion.PageEnterMs)),
            exit = shrinkVertically(AppMotion.ExpandSpring) + fadeOut(tween(AppMotion.QuickDurationMs)),
        ) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(0.8.dp, AppleColors.SystemOrange.copy(alpha = 0.6f), AppDimens.RadiusCard),
                shape = AppDimens.RadiusCard,
                colors = CardDefaults.cardColors(containerColor = AppleColors.SystemOrange.copy(alpha = 0.08f)),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    watchOnlyLiveStreamers.forEach { s ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                PulsingDot(color = AppleColors.SystemOrange, size = 8.dp, pulsing = true)
                                Text(
                                    text = "【开播提醒】${s.displayName.ifBlank { s.roomId }} 正在直播中（当前设为仅检测提醒）",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AppleColors.LabelPrimary,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        RecordingController.start(
                                            platform = s.platform,
                                            roomInput = s.roomId,
                                            key = s.sessionKey,
                                            streamerId = s.id,
                                            displayName = s.displayName.ifBlank { s.roomId },
                                            quality = s.quality,
                                            perRoomSegmentMinutes = s.segmentMinutes,
                                            perRoomRecordDanmaku = s.recordDanmaku,
                                            overrides = com.liverec.desktop.recorder.RoomOverrides.of(s),
                                        )
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemGreen),
                                    shape = AppDimens.RadiusControl,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.height(26.dp).pointerHoverIcon(PointerIcon.Hand),
                                ) {
                                    Icon(Icons.Default.FiberManualRecord, contentDescription = null, modifier = Modifier.size(10.dp), tint = Color.White)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("立即录制", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (filteredStreamers.isEmpty()) {
            DesktopEmptyState(
                icon = Icons.Default.LiveTv,
                title = if (streamers.isEmpty()) "尚未添加任何监控主播" else "没有符合条件的主播",
                subtitle = if (streamers.isEmpty()) "支持 B站、抖音、虎牙、斗鱼、快手、小红书等平台" else "请清除搜索关键词或切换上方平台分类",
                modifier = Modifier.weight(1f),
                action = if (streamers.isEmpty()) {
                    {
                        Button(
                            onClick = { showAddDialog = true },
                            shape = AppDimens.RadiusControl,
                            colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemGreen),
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(15.dp), tint = Color.White)
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("添加首位主播", color = Color.White)
                        }
                    }
                } else null,
            )
        } else {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(minSize = 320.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(end = 10.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(filteredStreamers, key = { it.id }) { streamer ->
                        val status = statuses[streamer.id]
                        val phase = status?.phase
                        val isLiving = phase == MonitorPhase.RECORDING || phase == MonitorPhase.WATCH_ONLY || phase == MonitorPhase.QUEUED
                        val sessionKey = "${streamer.platform.name}:${streamer.roomId}"
                        val activeSession = activeSessions.firstOrNull { it.key == sessionKey || it.key == streamer.sessionKey }
                        val isRecording = activeSession != null

                        Box(
                            modifier = Modifier.animateItem(
                                fadeInSpec = tween(AppMotion.PageEnterMs),
                                placementSpec = AppMotion.PlacementSpring,
                                fadeOutSpec = tween(AppMotion.QuickDurationMs),
                            ),
                        ) {
                            MacStreamerCard(
                                streamer = streamer,
                                status = status,
                                activeSession = activeSession,
                                isLiving = isLiving,
                                isRecording = isRecording,
                                onEdit = { editingStreamer = streamer },
                                onDelete = { streamerToDelete = streamer },
                                onStartRecord = {
                                    RecordingController.start(
                                        platform = streamer.platform,
                                        roomInput = streamer.roomId,
                                        key = streamer.sessionKey,
                                        streamerId = streamer.id,
                                        displayName = streamer.displayName.ifBlank { streamer.roomId },
                                        quality = streamer.quality,
                                        perRoomSegmentMinutes = streamer.segmentMinutes,
                                        perRoomRecordDanmaku = streamer.recordDanmaku,
                                        overrides = com.liverec.desktop.recorder.RoomOverrides.of(streamer),
                                    )
                                },
                                onPauseMonitor = { MonitorHost.pauseAutoRecord(streamer.id) },
                                onResumeMonitor = { MonitorHost.resumeAutoRecord(streamer.id) },
                                onCopyLink = {
                                    val webUrl = com.liverec.desktop.platform.webUrlOf(streamer.platform, streamer.roomId)
                                    try {
                                        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(webUrl), null)
                                        snackbarMessage = "已复制 ${streamer.displayName.ifBlank { streamer.roomId }} 的直播间网址"
                                    } catch (_: Exception) {}
                                },
                            )
                        }
                    }
                }
                AppVerticalScrollbar(
                    gridState = gridState,
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 2.dp),
                )
            }
        }
    }

    if (showAddDialog) {
        AddStreamerDialog(onDismissRequest = { showAddDialog = false })
    }

    if (showManualRecordDialog) {
        com.liverec.desktop.ui.components.ManualRecordDialog(
            onDismissRequest = { showManualRecordDialog = false },
            onStarted = { message -> snackbarMessage = message },
        )
    }

    if (showSnifferDialog) {
        com.liverec.desktop.ui.components.ResourceSnifferDialog(
            onDismissRequest = { showSnifferDialog = false },
        )
    }

    editingStreamer?.let { streamer ->
        EditStreamerDialog(
            streamer = streamer,
            onDismissRequest = { editingStreamer = null },
        )
    }

    streamerToDelete?.let { streamer ->
        AlertDialog(
            onDismissRequest = { streamerToDelete = null },
            title = { Text("确认移除主播", color = AppleColors.LabelPrimary, fontWeight = FontWeight.Bold) },
            text = { Text("确定要从监控列表中移除「${streamer.displayName.ifBlank { streamer.roomId }}」吗？", color = AppleColors.LabelSecondary) },
            confirmButton = {
                Button(
                    onClick = {
                        MonitorHost.removeStreamer(streamer.id)
                        streamerToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemRed),
                    shape = AppDimens.RadiusControl,
                ) {
                    Text("删除", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { streamerToDelete = null }) {
                    Text("取消", color = AppleColors.LabelSecondary)
                }
            },
            containerColor = AppleColors.CardBackground,
        )
    }

    AppToastHost(
        message = snackbarMessage,
        onDismiss = { snackbarMessage = null },
        modifier = Modifier.align(Alignment.BottomCenter),
    )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MacStreamerCard(
    streamer: Streamer,
    status: RoomStatus?,
    activeSession: RecordingSession?,
    isLiving: Boolean,
    isRecording: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onStartRecord: () -> Unit,
    onPauseMonitor: () -> Unit,
    onResumeMonitor: () -> Unit,
    onCopyLink: () -> Unit,
) {
    // 与录播媒体库共用同一套四级回退：备注名 > 主播名 > 房间标题 > 房间号。
    // 两页各写一套的话，同一个主播在两页会叫两个名字
    val directory by RoomDirectory.entries.collectAsState()
    val labels = roomLabelsOf(
        platformKey = streamer.platform.key,
        roomId = streamer.roomId,
        displayName = streamer.displayName.takeIf { it.isNotBlank() },
        directory = directory,
    )
    val liveTitle = visibleLiveTitle(
        RoomDirectory.titleOf(streamer.sessionKey) ?: status?.note,
        labels,
    )
    val avatarUrl = RoomDirectory.avatarUrlOf(streamer.sessionKey)

    val cardInteraction = remember { MutableInteractionSource() }
    val cardHovered by cardInteraction.collectIsHoveredAsState()
    val animatedBorderColor by animateColorAsState(
        targetValue = when {
            isRecording -> AppleColors.SystemRed.copy(alpha = if (cardHovered) 0.72f else 0.52f)
            isLiving -> AppleColors.SystemGreen.copy(alpha = if (cardHovered) 0.65f else 0.42f)
            cardHovered -> AppleColors.HairlineBorderLight
            else -> AppleColors.HairlineBorder
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "streamer_card_border",
    )
    val cardBorder = Modifier.border(
        if (isRecording || isLiving) 1.dp else 0.8.dp,
        animatedBorderColor,
        AppDimens.RadiusCard,
    )

    val webUrl = com.liverec.desktop.platform.webUrlOf(streamer.platform, streamer.roomId)

    ContextMenuArea(
        items = {
            listOf(
                ContextMenuItem("在浏览器中打开直播间") { DesktopUtils.openUrl(webUrl) },
                ContextMenuItem("复制直播间链接") { onCopyLink() },
                ContextMenuItem("立即检测开播") { MonitorHost.checkNow(streamer.id) },
                if (isRecording) {
                    ContextMenuItem("停止录制") { onPauseMonitor() }
                } else {
                    ContextMenuItem("立即录制") { onStartRecord() }
                },
                if (streamer.autoRecord) {
                    ContextMenuItem("设为「仅检测提醒（不自动录）」") { onPauseMonitor() }
                } else {
                    ContextMenuItem("设为「开播自动录制」") { onResumeMonitor() }
                },
                ContextMenuItem("编辑主播配置") { onEdit() },
                ContextMenuItem("删除此主播") { onDelete() },
            )
        },
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(AppMotion.ExpandSpring)
                .hoverable(cardInteraction)
                .then(cardBorder),
            shape = AppDimens.RadiusCard,
            colors = CardDefaults.cardColors(containerColor = AppleColors.CardBackground),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // 卡片头部
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        // 统一复用 StreamerAvatar，外层保留开播/录制状态环
                        val avatarBorder = when {
                            isRecording -> Modifier.border(1.5.dp, AppleColors.SystemRed, CircleShape)
                            isLiving -> Modifier.border(1.5.dp, AppleColors.SystemGreen, CircleShape)
                            else -> Modifier.border(0.8.dp, AppleColors.HairlineBorder, CircleShape)
                        }

                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .then(avatarBorder)
                                .padding(1.5.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            StreamerAvatar(
                                name = labels.main,
                                size = 40.dp,
                                platformKey = streamer.platform.key,
                                roomId = streamer.roomId,
                                avatarUrl = avatarUrl,
                            )
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = labels.main,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = AppleColors.LabelPrimary,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                PlatformBadge(streamer.platform)
                            }
                            Text(
                                text = labels.sub,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                fontSize = 11.sp,
                                color = AppleColors.LabelSecondary,
                                style = TabularNumberStyle,
                            )
                        }
                    }

                    // 状态徽标 (Apple Pill)
                    when {
                        isRecording -> {
                            StatusBadgePill(
                                text = "录制中",
                                color = AppleColors.SystemRed,
                                isPulsing = true,
                            )
                        }
                        isLiving -> {
                            if (streamer.autoRecord) {
                                StatusBadgePill(
                                    text = "直播中",
                                    color = AppleColors.SystemGreen,
                                    isPulsing = false,
                                )
                            } else {
                                StatusBadgePill(
                                    text = "直播中 · 仅提醒",
                                    color = AppleColors.SystemOrange,
                                    isPulsing = true,
                                )
                            }
                        }
                        else -> {
                            Text(
                                text = "未开播",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = AppleColors.LabelTertiary,
                            )
                        }
                    }
                }

                // 直播标题
                if (!liveTitle.isNullOrBlank()) {
                    Text(
                        text = liveTitle,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = AppleColors.LabelPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // 活跃录制实时遥测条 (时长 / 码率 / 写入体积)
                if (activeSession != null) {
                    val stats = activeSession.stats
                    val telemetryText = buildString {
                        if (activeSession.phase == Phase.PREPARING && stats.outputDurationMillis <= 0L) {
                            append("正在连接直播流…")
                        } else {
                            append(Format.formatClock(stats.outputDurationMillis))
                            if (stats.kbps > 0) {
                                append(" · ${stats.kbps} kbps")
                            }
                            if (stats.bytesTotal > 0L) {
                                append(" · ${Format.formatBytes(stats.bytesTotal)}")
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(AppDimens.RadiusControl)
                            .background(StatusColors.RecordingBg)
                            .border(0.6.dp, StatusColors.Recording.copy(alpha = 0.25f), AppDimens.RadiusControl)
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            PulsingDot(color = StatusColors.Recording, size = 5.dp, pulsing = true)
                            Text(
                                text = telemetryText,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = StatusColors.Recording,
                                style = TabularNumberStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        activeSession.qualityLabel?.takeIf { it.isNotBlank() }?.let { qLabel ->
                            Text(
                                text = qLabel,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = AppleColors.LabelSecondary,
                                style = TabularNumberStyle,
                            )
                        }
                    }
                }

                // 偏好配置胶囊行 (收敛纯继承默认标签，避免网格高度参差)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val badges = compactDisplayBadgesOf(streamer)
                    badges.forEach { badge ->
                        MacTagBadge(badge)
                    }
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                // 窄卡片操作区可换行，确保所有动作可达。
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CardIconAction(
                            tooltip = "在浏览器中打开",
                            icon = Icons.Default.OpenInBrowser,
                            onClick = { DesktopUtils.openUrl(webUrl) },
                        )
                        CardIconAction(
                            tooltip = "配置",
                            icon = Icons.Default.Settings,
                            onClick = onEdit,
                        )
                        CardIconAction(
                            tooltip = "删除",
                            icon = Icons.Default.DeleteOutline,
                            danger = true,
                            onClick = onDelete,
                        )
                    }

                    if (isRecording) {
                        Button(
                            onClick = onPauseMonitor,
                            colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemRed),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            shape = AppDimens.RadiusControl,
                            modifier = Modifier.height(28.dp).pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(13.dp), tint = Color.White)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("停止录制", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    } else if (!streamer.autoRecord) {
                        // 设为了「仅检测提醒」：若正在直播，直接给醒目的绿色「立即录制」按钮
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            DesktopSecondaryButton(
                                onClick = { MonitorHost.checkNow(streamer.id) },
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier.height(28.dp),
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = "检测", modifier = Modifier.size(12.dp), tint = AppleColors.LabelSecondary)
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("检测", fontSize = 11.sp)
                            }
                            if (isLiving) {
                                Button(
                                    onClick = onStartRecord,
                                    colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemGreen),
                                    contentPadding = PaddingValues(horizontal = 10.dp),
                                    shape = AppDimens.RadiusControl,
                                    modifier = Modifier.height(28.dp).pointerHoverIcon(PointerIcon.Hand),
                                ) {
                                    Icon(Icons.Default.FiberManualRecord, contentDescription = null, modifier = Modifier.size(10.dp), tint = Color.White)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("立即录制", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                }
                            } else {
                                DesktopSecondaryButton(
                                    onClick = onResumeMonitor,
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                    modifier = Modifier.height(28.dp),
                                ) {
                                    Text("设为自动录", fontSize = 11.sp, color = AppleColors.LabelSecondary)
                                }
                            }
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            DesktopSecondaryButton(
                                onClick = { MonitorHost.checkNow(streamer.id) },
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier.height(28.dp),
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = "检测", modifier = Modifier.size(12.dp), tint = AppleColors.LabelSecondary)
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("检测", fontSize = 11.sp)
                            }
                            DesktopSecondaryButton(
                                onClick = onStartRecord,
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier.height(28.dp),
                            ) {
                                Text("手动开录", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }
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

/**
 * 监控卡片界面使用的轻量摘要徽标：保留所有定制化规则，隐藏全继承时的重复「默认」噪声。
 */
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

@Composable
private fun MacTagBadge(badge: StreamerBadge) {
    val bg = when {
        badge.isProtected -> AppleColors.SystemTeal.copy(alpha = 0.12f)
        badge.active -> AppleColors.SystemGreen.copy(alpha = 0.12f)
        else -> AppleColors.SurfaceElevated
    }
    val border = when {
        badge.isProtected -> AppleColors.SystemTeal.copy(alpha = 0.35f)
        badge.active -> AppleColors.SystemGreen.copy(alpha = 0.35f)
        else -> AppleColors.HairlineBorder
    }
    val textCol = when {
        badge.isProtected -> AppleColors.SystemTeal
        badge.active -> AppleColors.SystemGreen
        else -> AppleColors.LabelSecondary
    }

    Box(
        modifier = Modifier
            .clip(AppDimens.RadiusPill)
            .background(bg)
            .border(0.6.dp, border, AppDimens.RadiusPill)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text = badge.text,
            fontSize = 11.sp,
            fontWeight = if (badge.active || badge.isProtected) FontWeight.SemiBold else FontWeight.Normal,
            color = textCol,
            style = TabularNumberStyle,
        )
    }
}

@Composable
private fun CardIconAction(
    tooltip: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val bg by animateColorAsState(
        targetValue = when {
            isHovered && danger -> StatusColors.RecordingBg
            isHovered -> AppleColors.SurfaceHover
            else -> AppleColors.SurfaceElevated
        },
        animationSpec = tween(120),
        label = "card_icon_bg",
    )
    val tint by animateColorAsState(
        targetValue = when {
            isHovered && danger -> AppleColors.SystemRed
            isHovered -> AppleColors.LabelPrimary
            else -> AppleColors.LabelSecondary
        },
        animationSpec = tween(120),
        label = "card_icon_tint",
    )
    AppTooltip(tooltip) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .desktopPressScale(interactionSource, targetScale = 0.92f)
                .clip(AppDimens.RadiusControl)
                .background(bg)
                .border(
                    0.8.dp,
                    if (isHovered && danger) AppleColors.SystemRed.copy(alpha = 0.45f) else AppleColors.HairlineBorder,
                    AppDimens.RadiusControl,
                )
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick,
                ),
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
