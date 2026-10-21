package com.liverec.desktop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.data.DANMAKU_INHERIT
import com.liverec.desktop.data.DANMAKU_OFF
import com.liverec.desktop.data.DANMAKU_ON
import com.liverec.desktop.data.SEGMENT_INHERIT
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.recorder.RecordingSession
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.components.DanmakuInspectorDialog
import com.liverec.desktop.ui.components.PlatformBadge
import com.liverec.desktop.ui.components.PulsingDot
import com.liverec.desktop.ui.components.StatusBadgePill
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen() {
    val coroutineScope = rememberCoroutineScope()
    val sessions by RecordingController.sessions.collectAsState()

    var manualPlatform by remember { mutableStateOf(PlatformId.BILIBILI) }
    var manualRoomInput by remember { mutableStateOf("") }
    var manualQuality by remember { mutableStateOf(QUALITY_AUTO) }
    var manualSegment by remember { mutableStateOf(SEGMENT_INHERIT) }
    var manualDanmaku by remember { mutableStateOf(DANMAKU_INHERIT) }
    var manualError by remember { mutableStateOf<String?>(null) }
    var platformExpanded by remember { mutableStateOf(false) }
    var qualityExpanded by remember { mutableStateOf(false) }
    var segmentExpanded by remember { mutableStateOf(false) }

    var showStopAllConfirm by remember { mutableStateOf(false) }
    var inspectingSessionDir by remember { mutableStateOf<File?>(null) }

    // 1 秒时钟脉冲，驱动大盘已录时长平滑递增
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(sessions.isNotEmpty()) {
        while (true) {
            delay(1000L)
            tick++
        }
    }

    val totalKbps = sessions.sumOf { it.stats.kbps }
    val totalBytes = sessions.sumOf { it.stats.bytesTotal }
    val totalSegments = sessions.sumOf { it.stats.segmentsFinished }

    val rootDir = remember { RecordingStorage.root() }
    val diskFreeBytes = remember(sessions, tick) { rootDir.usableSpace }
    val diskTotalBytes = remember { rootDir.totalSpace }
    val diskFreePercent = remember(diskFreeBytes, diskTotalBytes) {
        if (diskTotalBytes > 0) ((diskFreeBytes.toFloat() / diskTotalBytes) * 100).toInt() else 0
    }
    val isLowDisk = diskFreeBytes > 0 && diskFreeBytes < 10L * 1024 * 1024 * 1024

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 顶部大标题与控制
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "录制控制大盘",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppleColors.LabelPrimary,
                        letterSpacing = (-0.3).sp,
                    )
                    if (sessions.isNotEmpty()) {
                        StatusBadgePill(
                            text = "${sessions.size} 路录制中",
                            color = AppleColors.SystemRed,
                            isPulsing = true,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "实时视频流解析、GOP 关键帧切段与无损落盘监控",
                    fontSize = 13.sp,
                    color = AppleColors.LabelSecondary,
                )
            }

            if (sessions.isNotEmpty()) {
                Button(
                    onClick = { showStopAllConfirm = true },
                    colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemRed),
                    shape = AppDimens.RadiusControl,
                    modifier = Modifier.height(AppDimens.HeightControlMedium),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Stop,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("全部停止", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
        }

        // 苹果风格纯白磨砂指标磁贴 (2x2 弹性网格，左右均分，绝无截断)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MacMetricTile(
                    title = "活跃录制流",
                    value = "${sessions.size} 路",
                    icon = Icons.Default.Sensors,
                    color = if (sessions.isNotEmpty()) AppleColors.SystemRed else AppleColors.SystemGreen,
                    isPulsing = sessions.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                )
                MacMetricTile(
                    title = "实时写入速率",
                    value = if (totalKbps > 0) "${Format.formatBytes((totalKbps * 1024L) / 8L)}/s" else "0 KB/s",
                    icon = Icons.Default.Speed,
                    color = AppleColors.SystemGreen,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MacMetricTile(
                    title = "当前落盘总量",
                    value = Format.formatBytes(totalBytes),
                    icon = Icons.Default.Save,
                    color = AppleColors.SystemOrange,
                    modifier = Modifier.weight(1f),
                )
                MacMetricTile(
                    title = "已完结分段数",
                    value = "$totalSegments 个",
                    icon = Icons.Default.VideoLibrary,
                    color = AppleColors.SystemIndigo,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // 正在录制的活跃任务流 (核心业务突出位置，一目了然)
        if (sessions.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                sessions.forEach { session ->
                    MacSessionCard(
                        session = session,
                        onStop = { RecordingController.stop(session.key) },
                        onOpenFolder = { session.sessionDir?.let { DesktopUtils.openDirectory(it) } },
                        onInspectDanmaku = { session.sessionDir?.let { inspectingSessionDir = it } },
                    )
                }
            }
        }

        // 苹果风格纯白存储容量条 (System Information Storage Bar)
        MacStorageBar(
            freeBytes = diskFreeBytes,
            totalBytes = diskTotalBytes,
            freePercent = diskFreePercent,
            isLowDisk = isLowDisk,
        )

        // 快速开录卡片 (Safari 风格)
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
            shape = AppDimens.RadiusCard,
            colors = CardDefaults.cardColors(containerColor = AppleColors.CardBackground),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Default.Bolt, contentDescription = null, tint = AppleColors.SystemGreen, modifier = Modifier.size(18.dp))
                    Text("快速开录直播流", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = AppleColors.LabelPrimary)
                }

                // 输入框
                OutlinedTextField(
                    value = manualRoomInput,
                    onValueChange = { input ->
                        manualRoomInput = input
                        manualError = null
                        val lower = input.trim().lowercase()
                        when {
                            lower.contains("bilibili.com") || lower.contains("b23.tv") -> {
                                manualPlatform = PlatformId.BILIBILI
                                manualQuality = QUALITY_AUTO
                            }
                            lower.contains("douyin.com") || lower.contains("iesdouyin.com") -> {
                                manualPlatform = PlatformId.DOUYIN
                                manualQuality = QUALITY_AUTO
                            }
                            lower.contains("huya.com") -> {
                                manualPlatform = PlatformId.HUYA
                                manualQuality = QUALITY_AUTO
                            }
                            lower.contains("douyu.com") -> {
                                manualPlatform = PlatformId.DOUYU
                                manualQuality = QUALITY_AUTO
                            }
                            lower.contains("kuaishou.com") || lower.contains("gifshow.com") -> {
                                manualPlatform = PlatformId.KUAISHOU
                                manualQuality = QUALITY_AUTO
                            }
                        }
                    },
                    placeholder = {
                        Text(
                            "输入房间号或粘贴直播间网址，将自动识别平台…",
                            fontSize = 13.sp,
                            color = AppleColors.LabelTertiary,
                        )
                    },
                    leadingIcon = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(start = 10.dp),
                        ) {
                            PlatformBadge(manualPlatform)
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                    },
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (manualRoomInput.isNotBlank()) {
                                IconButton(onClick = { manualRoomInput = "" }) {
                                    Icon(
                                        Icons.Default.Clear,
                                        contentDescription = "清空",
                                        tint = AppleColors.LabelSecondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            } else {
                                IconButton(
                                    onClick = {
                                        try {
                                            val text = Toolkit.getDefaultToolkit().systemClipboard
                                                .getData(DataFlavor.stringFlavor) as? String
                                            if (!text.isNullOrBlank()) {
                                                manualRoomInput = text.trim()
                                            }
                                        } catch (_: Exception) {}
                                    },
                                ) {
                                    Icon(
                                        Icons.Default.ContentPaste,
                                        contentDescription = "粘贴",
                                        tint = AppleColors.LabelSecondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    },
                    singleLine = true,
                    shape = AppDimens.RadiusControl,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = AppleColors.SurfaceElevated,
                        unfocusedContainerColor = AppleColors.SurfaceElevated,
                        focusedBorderColor = AppleColors.SystemGreen,
                        unfocusedBorderColor = AppleColors.HairlineBorder,
                        focusedTextColor = AppleColors.LabelPrimary,
                        unfocusedTextColor = AppleColors.LabelPrimary,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                    isError = manualError != null,
                )

                // 第二行：macOS 工具条
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // 平台选择
                    ExposedDropdownMenuBox(
                        expanded = platformExpanded,
                        onExpandedChange = { platformExpanded = !platformExpanded },
                    ) {
                        OutlinedButton(
                            onClick = { platformExpanded = true },
                            shape = AppDimens.RadiusControl,
                            colors = ButtonDefaults.outlinedButtonColors(containerColor = AppleColors.CardBackground),
                            border = androidx.compose.foundation.BorderStroke(0.8.dp, AppleColors.HairlineBorder),
                            modifier = Modifier.height(34.dp).menuAnchor(MenuAnchorType.PrimaryNotEditable),
                            contentPadding = PaddingValues(horizontal = 12.dp),
                        ) {
                            Text(manualPlatform.displayName, fontSize = 12.sp, color = AppleColors.LabelPrimary)
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp), tint = AppleColors.LabelSecondary)
                        }
                        ExposedDropdownMenu(
                            expanded = platformExpanded,
                            onDismissRequest = { platformExpanded = false },
                            modifier = Modifier.background(AppleColors.CardBackground),
                        ) {
                            PlatformId.entries.forEach { p ->
                                DropdownMenuItem(
                                    leadingIcon = { PlatformBadge(p) },
                                    text = { Text(p.displayName, color = AppleColors.LabelPrimary) },
                                    onClick = {
                                        manualPlatform = p
                                        manualQuality = QUALITY_AUTO
                                        platformExpanded = false
                                    },
                                )
                            }
                        }
                    }

                    // 画质选择
                    val platformObj = Platforms.get(manualPlatform)
                    val qLabel = platformObj.qualityOptions.firstOrNull { it.code == manualQuality }?.label
                        ?: if (manualQuality == QUALITY_AUTO) "最高画质" else "档位 $manualQuality"
                    ExposedDropdownMenuBox(
                        expanded = qualityExpanded,
                        onExpandedChange = { qualityExpanded = !qualityExpanded },
                    ) {
                        OutlinedButton(
                            onClick = { qualityExpanded = true },
                            shape = AppDimens.RadiusControl,
                            colors = ButtonDefaults.outlinedButtonColors(containerColor = AppleColors.CardBackground),
                            border = androidx.compose.foundation.BorderStroke(0.8.dp, AppleColors.HairlineBorder),
                            modifier = Modifier.height(34.dp).menuAnchor(MenuAnchorType.PrimaryNotEditable),
                            contentPadding = PaddingValues(horizontal = 12.dp),
                        ) {
                            Text(qLabel, fontSize = 12.sp, color = AppleColors.LabelPrimary)
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp), tint = AppleColors.LabelSecondary)
                        }
                        ExposedDropdownMenu(
                            expanded = qualityExpanded,
                            onDismissRequest = { qualityExpanded = false },
                            modifier = Modifier.background(AppleColors.CardBackground),
                        ) {
                            DropdownMenuItem(
                                text = { Text("最高画质 (默认)", color = AppleColors.LabelPrimary) },
                                onClick = {
                                    manualQuality = QUALITY_AUTO
                                    qualityExpanded = false
                                },
                            )
                            platformObj.qualityOptions.forEach { opt ->
                                DropdownMenuItem(
                                    text = { Text(opt.label, color = AppleColors.LabelPrimary) },
                                    onClick = {
                                        manualQuality = opt.code
                                        qualityExpanded = false
                                    },
                                )
                            }
                        }
                    }

                    // 分段选择
                    val segLabel = if (manualSegment == SEGMENT_INHERIT) "默认分段(30m)" else "${manualSegment}分钟切段"
                    ExposedDropdownMenuBox(
                        expanded = segmentExpanded,
                        onExpandedChange = { segmentExpanded = !segmentExpanded },
                    ) {
                        OutlinedButton(
                            onClick = { segmentExpanded = true },
                            shape = AppDimens.RadiusControl,
                            colors = ButtonDefaults.outlinedButtonColors(containerColor = AppleColors.CardBackground),
                            border = androidx.compose.foundation.BorderStroke(0.8.dp, AppleColors.HairlineBorder),
                            modifier = Modifier.height(34.dp).menuAnchor(MenuAnchorType.PrimaryNotEditable),
                            contentPadding = PaddingValues(horizontal = 12.dp),
                        ) {
                            Text(segLabel, fontSize = 12.sp, color = AppleColors.LabelPrimary)
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp), tint = AppleColors.LabelSecondary)
                        }
                        ExposedDropdownMenu(
                            expanded = segmentExpanded,
                            onDismissRequest = { segmentExpanded = false },
                            modifier = Modifier.background(AppleColors.CardBackground),
                        ) {
                            DropdownMenuItem(
                                text = { Text("默认 (30分钟)", color = AppleColors.LabelPrimary) },
                                onClick = {
                                    manualSegment = SEGMENT_INHERIT
                                    segmentExpanded = false
                                },
                            )
                            listOf(10, 30, 60, 120).forEach { m ->
                                DropdownMenuItem(
                                    text = { Text("${m} 分钟", color = AppleColors.LabelPrimary) },
                                    onClick = {
                                        manualSegment = m
                                        segmentExpanded = false
                                    },
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    // 开始录制按钮
                    Button(
                        onClick = {
                            val trimmed = manualRoomInput.trim()
                            if (trimmed.isEmpty()) {
                                manualError = "请输入房间号或分享链接"
                                return@Button
                            }
                            manualError = null
                            coroutineScope.launch {
                                val p = Platforms.get(manualPlatform)
                                val normalized = p.normalizeRoomId(trimmed)
                                if (normalized == null) {
                                    manualError = "无法解析该房间号"
                                    return@launch
                                }

                                RecordingController.start(
                                    platform = manualPlatform,
                                    roomInput = trimmed,
                                    key = "${manualPlatform.key}:$normalized",
                                    displayName = null,
                                    quality = manualQuality,
                                    perRoomSegmentMinutes = manualSegment,
                                    perRoomRecordDanmaku = manualDanmaku,
                                )
                                manualRoomInput = ""
                            }
                        },
                        shape = AppDimens.RadiusControl,
                        colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemGreen),
                        modifier = Modifier.height(34.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                    ) {
                        PulsingDot(color = Color.White, size = 5.dp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("开始录制", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }

                if (manualError != null) {
                    Text(
                        text = manualError!!,
                        color = AppleColors.SystemRed,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }

    if (showStopAllConfirm) {
        AlertDialog(
            onDismissRequest = { showStopAllConfirm = false },
            title = { Text("停止全部录制任务", color = AppleColors.LabelPrimary, fontWeight = FontWeight.Bold) },
            text = { Text("确定要停止当前所有正在录制的直播流吗？各任务的分段文件将正常完成 IDR 帧截断与收尾落盘。", color = AppleColors.LabelSecondary) },
            confirmButton = {
                Button(
                    onClick = {
                        RecordingController.stopAll()
                        showStopAllConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemRed),
                    shape = AppDimens.RadiusControl,
                ) {
                    Text("全部停止", fontWeight = FontWeight.Bold, color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showStopAllConfirm = false }) {
                    Text("取消", color = AppleColors.LabelSecondary)
                }
            },
            containerColor = AppleColors.CardBackground,
        )
    }

    inspectingSessionDir?.let { dir ->
        DanmakuInspectorDialog(
            sessionDir = dir,
            onDismissRequest = { inspectingSessionDir = null },
        )
    }
}

@Composable
private fun MacMetricTile(
    title: String,
    value: String,
    icon: ImageVector,
    color: Color,
    isPulsing: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
        shape = AppDimens.RadiusCard,
        colors = CardDefaults.cardColors(containerColor = AppleColors.CardBackground),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(AppDimens.RadiusControl)
                        .background(color.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isPulsing) {
                        PulsingDot(color = color, size = 6.dp)
                    } else {
                        Icon(imageVector = icon, contentDescription = null, tint = color, modifier = Modifier.size(13.dp))
                    }
                }
                Text(
                    text = title,
                    fontSize = 11.sp,
                    color = AppleColors.LabelSecondary,
                    maxLines = 1,
                )
            }
            Text(
                text = value,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = AppleColors.LabelPrimary,
                style = TabularNumberStyle,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun MacStorageBar(
    freeBytes: Long,
    totalBytes: Long,
    freePercent: Int,
    isLowDisk: Boolean,
) {
    val barColor = when {
        isLowDisk -> AppleColors.SystemRed
        freePercent < 20 -> AppleColors.SystemOrange
        else -> AppleColors.SystemTeal
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
        shape = AppDimens.RadiusCard,
        colors = CardDefaults.cardColors(containerColor = AppleColors.CardBackground),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.width(190.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Storage,
                    contentDescription = null,
                    tint = barColor,
                    modifier = Modifier.size(18.dp),
                )
                Column {
                    Text(
                        text = "录制存储空间",
                        fontSize = 11.sp,
                        color = AppleColors.LabelSecondary,
                    )
                    Text(
                        text = "剩余 ${Format.formatBytes(freeBytes)} ($freePercent%)",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isLowDisk) AppleColors.SystemRed else AppleColors.LabelPrimary,
                        style = TabularNumberStyle,
                    )
                }
            }

            // 进度条
            val progress = if (totalBytes > 0) ((totalBytes - freeBytes).toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .weight(1f)
                    .height(5.dp)
                    .clip(CircleShape),
                color = barColor,
                trackColor = AppleColors.SurfaceElevated,
            )

            Text(
                text = "总量 ${Format.formatBytes(totalBytes)}",
                fontSize = 12.sp,
                color = AppleColors.LabelSecondary,
                style = TabularNumberStyle,
            )

            if (isLowDisk) {
                Text(
                    text = "空间低预警 (<10GB)",
                    fontSize = 11.sp,
                    color = AppleColors.SystemRed,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun MacSessionCard(
    session: RecordingSession,
    onStop: () -> Unit,
    onOpenFolder: () -> Unit,
    onInspectDanmaku: () -> Unit,
) {
    val stats = session.stats
    val phaseColor = when (session.phase) {
        Phase.RECORDING -> AppleColors.SystemRed
        Phase.PREPARING -> AppleColors.SystemOrange
        Phase.STOPPING -> AppleColors.SystemRed
        Phase.IDLE -> AppleColors.SystemGray
    }
    val phaseText = when (session.phase) {
        Phase.RECORDING -> "录制中"
        Phase.PREPARING -> "准备中"
        Phase.STOPPING -> "收尾中"
        Phase.IDLE -> "空闲"
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
        shape = AppDimens.RadiusCard,
        colors = CardDefaults.cardColors(containerColor = AppleColors.CardBackground),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 头部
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
                    PlatformBadge(session.platform)
                    Text(
                        text = session.label,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = AppleColors.LabelPrimary,
                    )
                    session.anchorName?.takeIf { it.isNotBlank() }?.let { anchor ->
                        Text(
                            text = "($anchor)",
                            fontSize = 12.sp,
                            color = AppleColors.LabelSecondary,
                        )
                    }
                }

                StatusBadgePill(
                    text = phaseText,
                    color = phaseColor,
                    isPulsing = session.phase == Phase.RECORDING,
                )
            }

            // 直播标题
            if (!session.title.isNullOrBlank()) {
                Text(
                    text = session.title,
                    fontSize = 12.sp,
                    color = AppleColors.LabelSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // 动态指标行 (5 列自适应平分宽度，绝无单项挤压溢出)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(AppDimens.RadiusControl)
                    .background(AppleColors.SurfaceElevated)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("实时写入速率", fontSize = 10.sp, color = AppleColors.LabelSecondary, maxLines = 1)
                    Text(
                        text = Format.formatBitrate(stats.kbps * 1000L),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppleColors.SystemGreen,
                        style = TabularNumberStyle,
                        maxLines = 1,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("已录时长", fontSize = 10.sp, color = AppleColors.LabelSecondary, maxLines = 1)
                    Text(
                        text = Format.formatClock(stats.outputDurationMillis),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppleColors.LabelPrimary,
                        style = TabularNumberStyle,
                        maxLines = 1,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("已写容量", fontSize = 10.sp, color = AppleColors.LabelSecondary, maxLines = 1)
                    Text(
                        text = Format.formatBytes(stats.bytesTotal),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppleColors.LabelPrimary,
                        style = TabularNumberStyle,
                        maxLines = 1,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("分段进度", fontSize = 10.sp, color = AppleColors.LabelSecondary, maxLines = 1)
                    Text(
                        text = "第 ${stats.segmentsOpened} 段",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppleColors.LabelPrimary,
                        style = TabularNumberStyle,
                        maxLines = 1,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("目标画质", fontSize = 10.sp, color = AppleColors.LabelSecondary, maxLines = 1)
                    Text(
                        text = session.qualityLabel ?: "最高画质",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppleColors.SystemBlue,
                        maxLines = 1,
                    )
                }
            }

            // 底部操作区
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = session.sessionDir?.name ?: "",
                    fontSize = 11.sp,
                    color = AppleColors.LabelSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onInspectDanmaku,
                        shape = AppDimens.RadiusControl,
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = AppleColors.CardBackground),
                        border = androidx.compose.foundation.BorderStroke(0.8.dp, AppleColors.HairlineBorder),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier.height(28.dp),
                    ) {
                        Icon(imageVector = Icons.AutoMirrored.Filled.Chat, contentDescription = null, modifier = Modifier.size(13.dp), tint = AppleColors.LabelSecondary)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("弹幕波形", fontSize = 11.sp, color = AppleColors.LabelPrimary)
                    }

                    OutlinedButton(
                        onClick = onOpenFolder,
                        shape = AppDimens.RadiusControl,
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = AppleColors.CardBackground),
                        border = androidx.compose.foundation.BorderStroke(0.8.dp, AppleColors.HairlineBorder),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier.height(28.dp),
                    ) {
                        Icon(imageVector = Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(13.dp), tint = AppleColors.LabelSecondary)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("打开目录", fontSize = 11.sp, color = AppleColors.LabelPrimary)
                    }

                    Button(
                        onClick = onStop,
                        colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemRed),
                        shape = AppDimens.RadiusControl,
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier.height(28.dp),
                    ) {
                        Icon(imageVector = Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(13.dp), tint = Color.White)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("停止录制", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
            }
        }
    }
}
