package com.liverec.desktop.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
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
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.ui.components.AddStreamerDialog
import com.liverec.desktop.ui.components.EditStreamerDialog
import com.liverec.desktop.ui.components.PlatformBadge
import com.liverec.desktop.ui.components.PulsingDot
import com.liverec.desktop.ui.components.StatusBadgePill
import com.liverec.desktop.ui.roomLabelsOf
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.AppDimens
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

    var showAddDialog by remember { mutableStateOf(false) }
    var showManualRecordDialog by remember { mutableStateOf(false) }
    var editingStreamer by remember { mutableStateOf<Streamer?>(null) }
    var streamerToDelete by remember { mutableStateOf<Streamer?>(null) }

    var searchQuery by remember { mutableStateOf("") }
    var selectedPlatformFilter by remember { mutableStateOf<PlatformId?>(null) }
    var selectedStatusFilter by remember { mutableStateOf(StreamerStatusFilter.ALL) }
    var snackbarMessage by remember { mutableStateOf<String?>(null) }

    val liveCount = remember(streamers, statuses) {
        streamers.count { s ->
            val phase = statuses[s.id]?.phase
            phase == MonitorPhase.RECORDING || phase == MonitorPhase.WATCH_ONLY || phase == MonitorPhase.QUEUED
        }
    }
    val recordingCount = activeSessions.size

    val filteredStreamers = remember(streamers, selectedPlatformFilter, selectedStatusFilter, searchQuery, statuses, activeSessions) {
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
                (RoomDirectory.titleOf(s.sessionKey)?.contains(searchQuery, ignoreCase = true) == true)

            matchPlatform && matchStatus && matchQuery
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 顶部工具栏 (macOS Toolbar 风格)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = "主播监控中心",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppleColors.LabelPrimary,
                    letterSpacing = (-0.3).sp,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "共监控 ${streamers.size} 位主播",
                        fontSize = 13.sp,
                        color = Color(0xFF4A4B50),
                        fontWeight = FontWeight.Medium,
                        style = TabularNumberStyle,
                    )
                    Text(text = "•", color = AppleColors.LabelTertiary)
                    Text(
                        text = "直播中 $liveCount",
                        fontSize = 13.sp,
                        color = if (liveCount > 0) AppleColors.SystemGreen else Color(0xFF4A4B50),
                        fontWeight = if (liveCount > 0) FontWeight.Bold else FontWeight.Normal,
                        style = TabularNumberStyle,
                    )
                    Text(text = "•", color = AppleColors.LabelTertiary)
                    Text(
                        text = "录制中 $recordingCount",
                        fontSize = 13.sp,
                        color = if (recordingCount > 0) AppleColors.SystemRed else Color(0xFF4A4B50),
                        fontWeight = if (recordingCount > 0) FontWeight.Bold else FontWeight.Normal,
                        style = TabularNumberStyle,
                    )
                }
            }

            Spacer(modifier = Modifier.weight(1f))
        }

        // 操作按钮单独占一行。
        //
        // 之前它和标题块挤在同一个 Row 里靠 Spacer(weight(1f)) 顶开，右侧按钮组拿到的
        // 是「标题块之后剩下的宽度」。Windows 150% 缩放下那个余量不够，Compose 会静默
        // 把超出部分裁掉（不报错、也不换行），表现是「按钮凭空消失了」—— 而且只在
        // 低分辨率 + 高 DPI 的组合下复现。独立成行之后按钮组总是拿到整行宽度。
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
                // 一键全检
                OutlinedButton(
                    onClick = {
                        if (streamers.isEmpty()) {
                            snackbarMessage = "当前尚未添加任何主播"
                        } else {
                            streamers.forEach { s -> MonitorHost.checkNow(s.id) }
                            snackbarMessage = "已触发全部 ${streamers.size} 位主播即时开播检测"
                        }
                    },
                    shape = AppDimens.RadiusControl,
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = AppleColors.CardBackground),
                    border = androidx.compose.foundation.BorderStroke(0.8.dp, AppleColors.HairlineBorder),
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Icon(imageVector = Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp), tint = AppleColors.LabelSecondary)
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("一键全检", fontSize = 12.sp, color = AppleColors.LabelPrimary)
                }

                // 手动录制：不需要先添加到监控列表
                OutlinedButton(
                    onClick = { showManualRecordDialog = true },
                    shape = AppDimens.RadiusControl,
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = AppleColors.CardBackground),
                    border = androidx.compose.foundation.BorderStroke(0.8.dp, AppleColors.HairlineBorder),
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Icon(imageVector = Icons.Default.FiberManualRecord, contentDescription = null, modifier = Modifier.size(15.dp), tint = AppleColors.LabelSecondary)
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("手动录制", fontSize = 12.sp, color = AppleColors.LabelPrimary)
                }

                // 开启/暂停监控
                Button(
                    onClick = {
                        if (isMonitoring) MonitorHost.stop() else MonitorHost.start()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isMonitoring) AppleColors.SurfaceElevated else AppleColors.SystemGreen,
                        contentColor = if (isMonitoring) AppleColors.LabelPrimary else Color.White,
                    ),
                    shape = AppDimens.RadiusControl,
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Icon(
                        imageVector = if (isMonitoring) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(if (isMonitoring) "暂停调度" else "启动调度", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }

                // 添加主播
                Button(
                    onClick = { showAddDialog = true },
                    shape = AppDimens.RadiusControl,
                    colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemGreen),
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                ) {
                    Icon(imageVector = Icons.Default.Add, contentDescription = null, modifier = Modifier.size(15.dp), tint = Color.White)
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("添加主播", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
        }

        // 筛选工具栏第 1 行：搜索胶囊与状态分段选择器
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 搜索胶囊
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("搜索主播、房间号或标题…", fontSize = 12.sp, color = AppleColors.LabelTertiary) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(15.dp), tint = AppleColors.LabelSecondary) },
                trailingIcon = {
                    if (searchQuery.isNotBlank()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Clear, contentDescription = "清除", modifier = Modifier.size(14.dp), tint = AppleColors.LabelSecondary)
                        }
                    }
                },
                singleLine = true,
                shape = AppDimens.RadiusPill,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = AppleColors.SurfaceElevated,
                    unfocusedContainerColor = AppleColors.SurfaceElevated,
                    focusedBorderColor = AppleColors.SystemGreen,
                    unfocusedBorderColor = AppleColors.HairlineBorder,
                    focusedTextColor = AppleColors.LabelPrimary,
                    unfocusedTextColor = AppleColors.LabelPrimary,
                ),
                modifier = Modifier.width(260.dp).height(38.dp),
            )

            // 状态分段选择器 (Segmented Capsule)
            Row(
                modifier = Modifier
                    .clip(AppDimens.RadiusPill)
                    .background(AppleColors.SurfaceElevated)
                    .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusPill)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                StreamerStatusFilter.entries.forEach { filter ->
                    val isSel = selectedStatusFilter == filter
                    Box(
                        modifier = Modifier
                            .clip(AppDimens.RadiusPill)
                            .background(if (isSel) AppleColors.CardBackground else Color.Transparent)
                            .clickable { selectedStatusFilter = filter }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = filter.label,
                            fontSize = 11.sp,
                            fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                            color = if (isSel) AppleColors.LabelPrimary else AppleColors.LabelSecondary,
                        )
                    }
                }
            }
        }

        // 筛选工具栏第 2 行：全平台标签 (独立整行 FlowRow，绝无裁切挤压)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            FilterChip(
                selected = selectedPlatformFilter == null,
                onClick = { selectedPlatformFilter = null },
                label = { Text("全部 (${streamers.size})", fontSize = 11.sp) },
                shape = AppDimens.RadiusPill,
            )
            PlatformId.entries.forEach { p ->
                val count = streamers.count { it.platform == p }
                FilterChip(
                    selected = selectedPlatformFilter == p,
                    onClick = { selectedPlatformFilter = if (selectedPlatformFilter == p) null else p },
                    label = { Text("${p.displayName} ($count)", fontSize = 11.sp) },
                    shape = AppDimens.RadiusPill,
                )
            }
        }

        // 主播卡片网格 (macOS Widgets 风格，纯白磨砂卡片)
        val watchOnlyLiveStreamers = remember(streamers, statuses, activeSessions) {
            streamers.filter { s ->
                !s.autoRecord && statuses[s.id]?.phase == MonitorPhase.WATCH_ONLY &&
                    activeSessions.none { it.key == "${s.platform.name}:${s.roomId}" || it.key == s.sessionKey }
            }
        }

        if (watchOnlyLiveStreamers.isNotEmpty()) {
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
                                        )
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemGreen),
                                    shape = AppDimens.RadiusControl,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.height(26.dp),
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
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(AppDimens.RadiusCard)
                    .background(AppleColors.CardBackground)
                    .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.LiveTv,
                        contentDescription = null,
                        modifier = Modifier.size(46.dp),
                        tint = AppleColors.LabelTertiary,
                    )
                    Text(
                        text = if (streamers.isEmpty()) "尚未添加任何监控主播" else "没有符合条件的主播",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = AppleColors.LabelPrimary,
                    )
                    if (streamers.isEmpty()) {
                        Button(
                            onClick = { showAddDialog = true },
                            shape = AppDimens.RadiusControl,
                            colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemGreen),
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(15.dp), tint = Color.White)
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("添加首位主播", color = Color.White)
                        }
                    } else {
                        Text(
                            text = "请清除搜索关键词或切换上方平台分类",
                            fontSize = 12.sp,
                            color = AppleColors.LabelSecondary,
                        )
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 380.dp),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 16.dp),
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

                    MacStreamerCard(
                        streamer = streamer,
                        status = status,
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
                            )
                        },
                        onPauseMonitor = { MonitorHost.pauseAutoRecord(streamer.id) },
                        onResumeMonitor = { MonitorHost.resumeAutoRecord(streamer.id) },
                        onCopyLink = {
                            val webUrl = when (streamer.platform) {
                                PlatformId.BILIBILI -> "https://live.bilibili.com/${streamer.roomId}"
                                PlatformId.DOUYIN -> "https://live.douyin.com/${streamer.roomId}"
                                PlatformId.HUYA -> "https://www.huya.com/${streamer.roomId}"
                                PlatformId.DOUYU -> "https://www.douyu.com/${streamer.roomId}"
                                PlatformId.KUAISHOU -> "https://live.kuaishou.com/u/${streamer.roomId}"
                            }
                            try {
                                Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(webUrl), null)
                                snackbarMessage = "已复制 ${streamer.displayName.ifBlank { streamer.roomId }} 的直播间网址"
                            } catch (_: Exception) {}
                        },
                    )
                }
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

    snackbarMessage?.let { msg ->
        LaunchedEffect(msg) {
            kotlinx.coroutines.delay(3000)
            snackbarMessage = null
        }
        Snackbar(
            modifier = Modifier.padding(16.dp),
            action = {
                TextButton(onClick = { snackbarMessage = null }) { Text("关闭", color = AppleColors.SystemGreen) }
            },
            containerColor = AppleColors.CardBackground,
            contentColor = AppleColors.LabelPrimary,
        ) {
            Text(msg)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MacStreamerCard(
    streamer: Streamer,
    status: RoomStatus?,
    isLiving: Boolean,
    isRecording: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onStartRecord: () -> Unit,
    onPauseMonitor: () -> Unit,
    onResumeMonitor: () -> Unit,
    onCopyLink: () -> Unit,
) {
    val liveTitle = RoomDirectory.titleOf(streamer.sessionKey) ?: status?.note?.takeIf { it.isNotBlank() }
    val avatarUrl = RoomDirectory.avatarUrlOf(streamer.sessionKey)

    // 与录播媒体库共用同一套四级回退：备注名 > 主播名 > 房间标题 > 房间号。
    // 两页各写一套的话，同一个主播在两页会叫两个名字
    val directory by RoomDirectory.entries.collectAsState()
    val labels = roomLabelsOf(
        platformKey = streamer.platform.key,
        roomId = streamer.roomId,
        displayName = streamer.displayName.takeIf { it.isNotBlank() },
        directory = directory,
    )

    var avatarBitmap by remember(streamer.sessionKey, avatarUrl) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(streamer.sessionKey, avatarUrl) {
        avatarBitmap = AvatarCache.getOrFetch(streamer.sessionKey, avatarUrl)
    }

    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val targetBorderColor = when {
        isRecording -> AppleColors.SystemRed.copy(alpha = 0.85f)
        isLiving -> AppleColors.SystemGreen.copy(alpha = 0.75f)
        isHovered -> AppleColors.HairlineBorderLight
        else -> AppleColors.HairlineBorder
    }
    val animatedBorderColor by animateColorAsState(targetBorderColor, animationSpec = tween(140), label = "streamer_card_border")
    val borderWidth = if (isRecording || isLiving || isHovered) 1.dp else 0.8.dp

    val cardBorder = Modifier.border(borderWidth, animatedBorderColor, AppDimens.RadiusCard)

    val webUrl = when (streamer.platform) {
        PlatformId.BILIBILI -> "https://live.bilibili.com/${streamer.roomId}"
        PlatformId.DOUYIN -> "https://live.douyin.com/${streamer.roomId}"
        PlatformId.HUYA -> "https://www.huya.com/${streamer.roomId}"
        PlatformId.DOUYU -> "https://www.douyu.com/${streamer.roomId}"
        PlatformId.KUAISHOU -> "https://live.kuaishou.com/u/${streamer.roomId}"
    }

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
                .hoverable(interactionSource = interactionSource)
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
                        // 圆形头像与状态发光环
                        val avatarBorder = when {
                            isRecording -> Modifier.border(1.5.dp, AppleColors.SystemRed, CircleShape)
                            isLiving -> Modifier.border(1.5.dp, AppleColors.SystemGreen, CircleShape)
                            else -> Modifier.border(0.8.dp, AppleColors.HairlineBorder, CircleShape)
                        }

                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .then(avatarBorder)
                                .clip(CircleShape)
                                .background(AppleColors.SurfaceElevated),
                            contentAlignment = Alignment.Center,
                        ) {
                            val bm = avatarBitmap
                            if (bm != null) {
                                Image(
                                    bitmap = bm,
                                    contentDescription = null,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                )
                            } else {
                                PlatformBadge(streamer.platform)
                            }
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
                                )
                                if (avatarBitmap != null) {
                                    PlatformBadge(streamer.platform)
                                }
                            }
                            Text(
                                text = labels.sub,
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
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF6E6E73),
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

                // 偏好配置胶囊行 (高对比度清爽浅底)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val segText = if (streamer.segmentMinutes == SEGMENT_INHERIT) "分段:默认" else "${streamer.segmentMinutes}m分段"
                    val danmakuText = when (streamer.recordDanmaku) {
                        DANMAKU_ON -> "弹幕:开"
                        DANMAKU_OFF -> "弹幕:关"
                        else -> "弹幕:默认"
                    }
                    val autoText = if (streamer.autoRecord) "自动录制" else "仅检测提醒"

                    MacTagBadge(text = autoText, active = streamer.autoRecord)
                    MacTagBadge(text = segText, active = false)
                    MacTagBadge(text = danmakuText, active = false)
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                // 底部操作区 (统一 28dp 高度，带精致浅底外框)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        // 浏览器打开
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(AppDimens.RadiusControl)
                                .background(AppleColors.SurfaceElevated)
                                .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusControl)
                                .clickable { DesktopUtils.openUrl(webUrl) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.OpenInBrowser,
                                contentDescription = "在浏览器中打开",
                                tint = AppleColors.LabelSecondary,
                                modifier = Modifier.size(15.dp),
                            )
                        }

                        // 配置
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(AppDimens.RadiusControl)
                                .background(AppleColors.SurfaceElevated)
                                .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusControl)
                                .clickable { onEdit() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = "配置",
                                tint = AppleColors.LabelSecondary,
                                modifier = Modifier.size(15.dp),
                            )
                        }

                        // 删除 (浅灰底，悬停/警示红)
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(AppDimens.RadiusControl)
                                .background(AppleColors.SurfaceElevated)
                                .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusControl)
                                .clickable { onDelete() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = "删除",
                                tint = AppleColors.LabelSecondary,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }

                    if (isRecording) {
                        Button(
                            onClick = onPauseMonitor,
                            colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemRed),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            shape = AppDimens.RadiusControl,
                            modifier = Modifier.height(28.dp),
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(13.dp), tint = Color.White)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("停止录制", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    } else if (!streamer.autoRecord) {
                        // 设为了「仅检测提醒」：若正在直播，直接给醒目的绿色「立即录制」按钮
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = { MonitorHost.checkNow(streamer.id) },
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                shape = AppDimens.RadiusControl,
                                colors = ButtonDefaults.outlinedButtonColors(containerColor = AppleColors.CardBackground),
                                border = androidx.compose.foundation.BorderStroke(0.8.dp, AppleColors.HairlineBorder),
                                modifier = Modifier.height(28.dp),
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = "检测", modifier = Modifier.size(12.dp), tint = AppleColors.LabelSecondary)
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("检测", fontSize = 11.sp, color = AppleColors.LabelPrimary)
                            }
                            if (isLiving) {
                                Button(
                                    onClick = onStartRecord,
                                    colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemGreen),
                                    contentPadding = PaddingValues(horizontal = 10.dp),
                                    shape = AppDimens.RadiusControl,
                                    modifier = Modifier.height(28.dp),
                                ) {
                                    Icon(Icons.Default.FiberManualRecord, contentDescription = null, modifier = Modifier.size(10.dp), tint = Color.White)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("立即录制", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                }
                            } else {
                                OutlinedButton(
                                    onClick = onResumeMonitor,
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                    shape = AppDimens.RadiusControl,
                                    colors = ButtonDefaults.outlinedButtonColors(containerColor = AppleColors.CardBackground),
                                    border = androidx.compose.foundation.BorderStroke(0.8.dp, AppleColors.HairlineBorder),
                                    modifier = Modifier.height(28.dp),
                                ) {
                                    Text("设为自动录", fontSize = 11.sp, color = AppleColors.LabelSecondary)
                                }
                            }
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = { MonitorHost.checkNow(streamer.id) },
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                shape = AppDimens.RadiusControl,
                                colors = ButtonDefaults.outlinedButtonColors(containerColor = AppleColors.CardBackground),
                                border = androidx.compose.foundation.BorderStroke(0.8.dp, AppleColors.HairlineBorder),
                                modifier = Modifier.height(28.dp),
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = "检测", modifier = Modifier.size(12.dp), tint = AppleColors.LabelSecondary)
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("检测", fontSize = 11.sp, color = AppleColors.LabelPrimary)
                            }
                            OutlinedButton(
                                onClick = onStartRecord,
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                shape = AppDimens.RadiusControl,
                                colors = ButtonDefaults.outlinedButtonColors(containerColor = AppleColors.CardBackground),
                                border = androidx.compose.foundation.BorderStroke(0.8.dp, AppleColors.HairlineBorder),
                                modifier = Modifier.height(28.dp),
                            ) {
                                Text("手动开录", fontSize = 11.sp, color = AppleColors.LabelPrimary)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MacTagBadge(text: String, active: Boolean) {
    Box(
        modifier = Modifier
            .clip(AppDimens.RadiusPill)
            .background(
                if (active) Color(0xFFE8F8EE)
                else Color(0xFFF0F0F4),
            )
            .border(
                0.8.dp,
                if (active) AppleColors.SystemGreen.copy(alpha = 0.35f) else Color(0xFFE0E0E6),
                AppDimens.RadiusPill,
            )
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            fontSize = 10.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            color = if (active) Color(0xFF135A28) else Color(0xFF3A3B40),
        )
    }
}
