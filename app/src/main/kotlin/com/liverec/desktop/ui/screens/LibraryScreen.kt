package com.liverec.desktop.ui.screens

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.data.PlaybackHistoryStore
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.postprocess.ConversionController
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.recorder.SessionSummary
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.components.DanmakuInspectorDialog
import com.liverec.desktop.ui.components.PlatformBadge
import com.liverec.desktop.ui.components.QuickClipDialog
import com.liverec.desktop.ui.player.PlaybackRequest
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage
import java.io.File

enum class LibrarySortOrder(val label: String) {
    NEWEST("最新录制"),
    LARGEST("占用最大"),
    SEGMENTS("分段最多"),
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(onRequestPlay: (PlaybackRequest) -> Unit = {}) {
    val coroutineScope = rememberCoroutineScope()
    var refreshTrigger by remember { mutableIntStateOf(0) }
    var sessions by remember { mutableStateOf<List<SessionSummary>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    var selectedPlatformFilter by remember { mutableStateOf<PlatformId?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var sortOrder by remember { mutableStateOf(LibrarySortOrder.NEWEST) }
    var sortExpanded by remember { mutableStateOf(false) }

    var sessionToDelete by remember { mutableStateOf<SessionSummary?>(null) }
    var inspectingDanmakuSession by remember { mutableStateOf<SessionSummary?>(null) }
    var clippingSession by remember { mutableStateOf<SessionSummary?>(null) }
    var snackbarMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(refreshTrigger) {
        loading = true
        sessions = withContext(Dispatchers.IO) {
            RecordingStorage.sessions()
        }
        loading = false
    }

    val filteredSessions = remember(sessions, selectedPlatformFilter, searchQuery, sortOrder) {
        val list = sessions.filter { s ->
            val matchPlatform = selectedPlatformFilter == null || s.platformKey == selectedPlatformFilter?.key
            val matchQuery = searchQuery.isBlank() ||
                s.title.contains(searchQuery, ignoreCase = true) ||
                s.roomId.contains(searchQuery, ignoreCase = true) ||
                (s.meta?.label?.contains(searchQuery, ignoreCase = true) == true) ||
                (s.meta?.roomTitle?.contains(searchQuery, ignoreCase = true) == true)
            matchPlatform && matchQuery
        }

        when (sortOrder) {
            LibrarySortOrder.NEWEST -> list.sortedByDescending { it.startedAtMillis }
            LibrarySortOrder.LARGEST -> list.sortedByDescending { it.occupiedBytes }
            LibrarySortOrder.SEGMENTS -> list.sortedByDescending { it.segmentCount }
        }
    }

    val totalOccupiedBytes = remember(sessions) { sessions.sumOf { it.occupiedBytes } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 顶部操作栏
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = "录播媒体库",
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
                        text = "共收录 ${sessions.size} 场录播",
                        fontSize = 13.sp,
                        color = AppleColors.LabelSecondary,
                        style = TabularNumberStyle,
                    )
                    Text(text = "•", color = AppleColors.LabelTertiary)
                    Text(
                        text = "落盘占用：${Format.formatBytes(totalOccupiedBytes)}",
                        fontSize = 13.sp,
                        color = AppleColors.SystemGreen,
                        fontWeight = FontWeight.Bold,
                        style = TabularNumberStyle,
                    )
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // 修复残留分段
                OutlinedButton(
                    onClick = {
                        coroutineScope.launch {
                            val recovered = withContext(Dispatchers.IO) {
                                RecordingStorage.recoverOrphans()
                            }
                            snackbarMessage = if (recovered > 0) "成功抢救恢复 $recovered 个异常残留分段" else "自检完成，未发现残留异常分段"
                            refreshTrigger++
                        }
                    },
                    shape = AppDimens.RadiusControl,
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = AppleColors.CardBackground),
                    border = androidx.compose.foundation.BorderStroke(0.8.dp, AppleColors.HairlineBorder),
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Icon(imageVector = Icons.Default.Healing, contentDescription = null, modifier = Modifier.size(15.dp), tint = AppleColors.LabelSecondary)
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("修复分段", fontSize = 12.sp, color = AppleColors.LabelPrimary)
                }

                // 打开录制根目录
                OutlinedButton(
                    onClick = { DesktopUtils.openDirectory(RecordingStorage.root()) },
                    shape = AppDimens.RadiusControl,
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = AppleColors.CardBackground),
                    border = androidx.compose.foundation.BorderStroke(0.8.dp, AppleColors.HairlineBorder),
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Icon(imageVector = Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(15.dp), tint = AppleColors.LabelSecondary)
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("录制目录", fontSize = 12.sp, color = AppleColors.LabelPrimary)
                }

                // 刷新按钮
                IconButton(
                    onClick = { refreshTrigger++ },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(imageVector = Icons.Default.Refresh, contentDescription = "刷新", tint = AppleColors.LabelSecondary)
                }
            }
        }

        // 筛选、搜索与排序工具条
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("搜索主播、房间号或标题…", fontSize = 12.sp, color = AppleColors.LabelTertiary) },
                leadingIcon = { Icon(imageVector = Icons.Default.Search, contentDescription = null, modifier = Modifier.size(15.dp), tint = AppleColors.LabelSecondary) },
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
                modifier = Modifier.width(240.dp).height(38.dp),
            )

            // 平台筛选 Chips
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.weight(1f),
            ) {
                FilterChip(
                    selected = selectedPlatformFilter == null,
                    onClick = { selectedPlatformFilter = null },
                    label = { Text("全部", fontSize = 11.sp) },
                    shape = AppDimens.RadiusPill,
                )
                PlatformId.entries.forEach { p ->
                    val count = sessions.count { it.platformKey == p.key }
                    FilterChip(
                        selected = selectedPlatformFilter == p,
                        onClick = { selectedPlatformFilter = if (selectedPlatformFilter == p) null else p },
                        label = { Text("${p.displayName} ($count)", fontSize = 11.sp) },
                        shape = AppDimens.RadiusPill,
                    )
                }
            }

            // 排序下拉
            Box {
                OutlinedButton(
                    onClick = { sortExpanded = true },
                    shape = AppDimens.RadiusPill,
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = AppleColors.CardBackground),
                    border = androidx.compose.foundation.BorderStroke(0.8.dp, AppleColors.HairlineBorder),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = null, modifier = Modifier.size(14.dp), tint = AppleColors.LabelSecondary)
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(sortOrder.label, fontSize = 12.sp, color = AppleColors.LabelPrimary)
                    Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(14.dp), tint = AppleColors.LabelSecondary)
                }

                DropdownMenu(
                    expanded = sortExpanded,
                    onDismissRequest = { sortExpanded = false },
                    modifier = Modifier.background(AppleColors.CardBackground),
                ) {
                    LibrarySortOrder.entries.forEach { order ->
                        DropdownMenuItem(
                            text = { Text(order.label) },
                            onClick = {
                                sortOrder = order
                                sortExpanded = false
                            },
                        )
                    }
                }
            }
        }

        // 媒体库卡片列表
        if (loading) {
            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = AppleColors.SystemGreen, strokeWidth = 2.dp)
            }
        } else if (filteredSessions.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(AppDimens.RadiusCard)
                    .background(AppleColors.CardBackground.copy(alpha = 0.5f))
                    .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.VideoLibrary,
                        contentDescription = null,
                        modifier = Modifier.size(46.dp),
                        tint = AppleColors.LabelTertiary,
                    )
                    Text(
                        text = if (sessions.isEmpty()) "暂无任何录播文件" else "未匹配到相关录播",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = AppleColors.LabelPrimary,
                    )
                    Text(
                        text = "完成录制的主播场次会自动落盘在此处，可在此预览播放、查看弹幕波形或导出剪辑",
                        fontSize = 12.sp,
                        color = AppleColors.LabelSecondary,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(filteredSessions, key = { it.dir.absolutePath }) { summary ->
                    MacLibraryCard(
                        summary = summary,
                        onOpenFolder = { DesktopUtils.openDirectory(summary.dir) },
                        onPlay = {
                            val best = RecordingStorage.bestVideoIn(summary.dir)
                            val playlist = if (best != null && best.extension.lowercase() in setOf("mp4", "mkv")) {
                                listOf(best)
                            } else {
                                RecordingStorage.segments(summary.dir).ifEmpty { listOfNotNull(best) }
                            }
                            if (playlist.isEmpty()) {
                                DesktopUtils.openDirectory(summary.dir)
                            } else {
                                val history = PlaybackHistoryStore.get(summary.dir)
                                val resumeAt = history
                                    ?.takeIf { !it.isFinished && it.positionMs > 5_000L }
                                    ?.positionMs ?: 0L
                                onRequestPlay(
                                    PlaybackRequest(
                                        files = playlist,
                                        sessionDir = summary.dir,
                                        title = summary.meta?.label ?: summary.roomId,
                                        subtitle = summary.platformKey,
                                        startAtMillis = resumeAt,
                                    ),
                                )
                            }
                        },
                        onInspectDanmaku = { inspectingDanmakuSession = summary },
                        onOpenClipDialog = { clippingSession = summary },
                        onRemuxMp4 = {
                            ConversionController.enqueueRemuxMp4(summary.dir)
                            snackbarMessage = "已加入 MP4 无损转封装队列"
                        },
                        onRemuxMkv = {
                            ConversionController.enqueueRemuxMkv(summary.dir)
                            snackbarMessage = "已加入 MKV 软字幕封装队列"
                        },
                        onBurnDanmaku = {
                            ConversionController.enqueueBurnDanmaku(summary.dir)
                            snackbarMessage = "已加入弹幕硬压制转码队列"
                        },
                        onDelete = { sessionToDelete = summary },
                    )
                }
            }
        }
    }

    inspectingDanmakuSession?.let { session ->
        DanmakuInspectorDialog(
            sessionDir = session.dir,
            onDismissRequest = { inspectingDanmakuSession = null },
        )
    }

    clippingSession?.let { session ->
        QuickClipDialog(
            sessionSummary = session,
            onDismissRequest = { clippingSession = null },
            onClipGenerated = { refreshTrigger++ },
        )
    }

    sessionToDelete?.let { summary ->
        AlertDialog(
            onDismissRequest = { sessionToDelete = null },
            title = { Text("确认删除录播文件", color = AppleColors.LabelPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "确定要彻底删除该场录制文件吗？\n\n目录：${summary.dir.name}\n占用容量：${Format.formatBytes(summary.occupiedBytes)}\n\n此操作将删除所有分段 FLV、MP4、弹幕字幕文件，无法撤销。",
                    color = AppleColors.LabelSecondary,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        coroutineScope.launch {
                            withContext(Dispatchers.IO) {
                                summary.dir.deleteRecursively()
                            }
                            sessionToDelete = null
                            refreshTrigger++
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemRed),
                    shape = AppDimens.RadiusControl,
                ) {
                    Text("彻底删除", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { sessionToDelete = null }) {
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
private fun MacLibraryCard(
    summary: SessionSummary,
    onOpenFolder: () -> Unit,
    onPlay: () -> Unit,
    onInspectDanmaku: () -> Unit,
    onOpenClipDialog: () -> Unit,
    onRemuxMp4: () -> Unit,
    onRemuxMkv: () -> Unit,
    onBurnDanmaku: () -> Unit,
    onDelete: () -> Unit,
) {
    val platform = PlatformId.fromKey(summary.platformKey) ?: PlatformId.BILIBILI
    var menuExpanded by remember { mutableStateOf(false) }

    val hasAss = remember(summary) { RecordingStorage.danmakuAssIn(summary.dir).exists() }
    val hasDanmaku = remember(summary) { File(summary.dir, "danmaku.jsonl").exists() || hasAss }

    // 封面图异步抽帧加载
    var coverBitmap by remember(summary.dir) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(summary.dir) {
        withContext(Dispatchers.IO) {
            val coverFile = RecordingStorage.coverJpgIn(summary.dir)
            if (coverFile.exists() && coverFile.length() > 0) {
                runCatching {
                    coverBitmap = SkiaImage.makeFromEncoded(coverFile.readBytes()).toComposeImageBitmap()
                }
            } else {
                val videoFile = RecordingStorage.bestVideoIn(summary.dir)
                    ?: RecordingStorage.segments(summary.dir).firstOrNull()
                if (videoFile != null) {
                    val ok = FFmpegEngine.extractCover(videoFile, coverFile)
                    if (ok && coverFile.exists() && coverFile.length() > 0) {
                        runCatching {
                            coverBitmap = SkiaImage.makeFromEncoded(coverFile.readBytes()).toComposeImageBitmap()
                        }
                    }
                }
            }
        }
    }

    // 观看历史
    val historyRecords by PlaybackHistoryStore.records.collectAsState()
    val history = historyRecords[PlaybackHistoryStore.sessionKey(summary.dir)]

    ContextMenuArea(
        items = {
            listOf(
                ContextMenuItem("播放该场录播") { onPlay() },
                ContextMenuItem("在访达/资源管理器中打开") { onOpenFolder() },
                if (hasDanmaku) {
                    ContextMenuItem("检视弹幕波形") { onInspectDanmaku() }
                } else null,
                ContextMenuItem("无损转封装 MP4") { onRemuxMp4() },
                ContextMenuItem("软字幕封装 MKV") { onRemuxMkv() },
                ContextMenuItem("导出高光精彩切片") { onOpenClipDialog() },
                ContextMenuItem("彻底删除本场录播") { onDelete() },
            ).filterNotNull()
        },
    ) {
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
                    .padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.Top,
            ) {
                // 左侧 16:9 封面缩略图 (macOS Photos / Apple TV 风格)
                Box(
                    modifier = Modifier
                        .width(160.dp)
                        .height(90.dp)
                        .clip(AppDimens.RadiusControl)
                        .background(AppleColors.SurfaceElevated)
                        .clickable { onPlay() },
                    contentAlignment = Alignment.Center,
                ) {
                    val bm = coverBitmap
                    if (bm != null) {
                        Image(
                            bitmap = bm,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.22f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayCircle,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.9f),
                                modifier = Modifier.size(32.dp),
                            )
                        }
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayCircle,
                                contentDescription = null,
                                tint = AppleColors.SystemGreen.copy(alpha = 0.8f),
                                modifier = Modifier.size(30.dp),
                            )
                            Text(
                                text = "点击播放",
                                fontSize = 11.sp,
                                color = AppleColors.LabelSecondary,
                            )
                        }
                    }

                    // 续播进度条
                    if (history != null && !history.isFinished) {
                        LinearProgressIndicator(
                            progress = { history.progressRatio },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .align(Alignment.BottomCenter),
                            color = AppleColors.SystemGreen,
                            trackColor = Color.Black.copy(alpha = 0.5f),
                        )
                    }
                }

                // 右侧信息与操作区
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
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
                            PlatformBadge(platform)
                            Text(
                                text = summary.meta?.label ?: summary.title,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = AppleColors.LabelPrimary,
                            )
                            Text(
                                text = "• ${summary.roomId}",
                                fontSize = 11.sp,
                                color = AppleColors.LabelSecondary,
                                style = TabularNumberStyle,
                            )
                        }

                        Text(
                            text = Format.formatTimestamp(summary.startedAtMillis),
                            fontSize = 11.sp,
                            color = AppleColors.LabelTertiary,
                            style = TabularNumberStyle,
                        )
                    }

                    // 直播标题与上次播放进度
                    val liveTitle = summary.meta?.roomTitle
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!liveTitle.isNullOrBlank()) {
                            Text(
                                text = liveTitle,
                                fontSize = 12.sp,
                                color = AppleColors.LabelPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }

                        if (history != null && !history.isFinished) {
                            Text(
                                text = "上次看到 ${history.formattedProgress()} ⏩",
                                fontSize = 11.sp,
                                color = AppleColors.SystemGreen,
                                fontWeight = FontWeight.SemiBold,
                                style = TabularNumberStyle,
                            )
                        }
                    }

                    // 产物徽标胶囊 (FlowRow 弹性折行)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        MacPill(
                            text = "${summary.segmentCount} 个分段 (${Format.formatBytes(summary.totalBytes)})",
                            active = summary.segmentCount > 0,
                        )

                        if (summary.hasMp4) {
                            MacPill(text = "MP4: ${Format.formatBytes(summary.mp4Bytes)}", active = true, color = AppleColors.SystemGreen)
                        }

                        if (summary.hasMkv) {
                            MacPill(text = "MKV软字幕: ${Format.formatBytes(summary.mkvBytes)}", active = true, color = AppleColors.SystemIndigo)
                        }

                        if (summary.hasDanmakuMp4) {
                            MacPill(text = "硬压制MP4: ${Format.formatBytes(summary.danmakuMp4Bytes)}", active = true, color = AppleColors.SystemOrange)
                        }

                        if (hasAss) {
                            MacPill(text = "ASS独立字幕", active = true, color = Color(0xFFFF375F))
                        }

                        val existingClips = remember(summary) { RecordingStorage.clipsIn(summary.dir) }
                        if (existingClips.isNotEmpty()) {
                            MacPill(text = "${existingClips.size} 个高光切片", active = true, color = Color(0xFFBF5AF2))
                        }

                        if (summary.incomplete) {
                            MacPill(text = "含残留分段", active = true, color = AppleColors.SystemRed)
                        }
                    }

                    HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                    // 底部操作区 (统一 28dp 高度)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "总计占用 ${Format.formatBytes(summary.occupiedBytes)}",
                            fontSize = 11.sp,
                            color = AppleColors.LabelTertiary,
                            style = TabularNumberStyle,
                        )

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // 播放按钮 (Apple System Green)
                            Button(
                                onClick = onPlay,
                                contentPadding = PaddingValues(horizontal = 12.dp),
                                shape = AppDimens.RadiusControl,
                                colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemGreen),
                                modifier = Modifier.height(28.dp),
                            ) {
                                Icon(imageVector = Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(13.dp), tint = Color.White)
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    if (history != null && !history.isFinished) "继续播放" else "播放",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                )
                            }

                            // 检视弹幕
                            if (hasDanmaku) {
                                OutlinedButton(
                                    onClick = onInspectDanmaku,
                                    shape = AppDimens.RadiusControl,
                                    colors = ButtonDefaults.outlinedButtonColors(containerColor = AppleColors.CardBackground),
                                    border = androidx.compose.foundation.BorderStroke(0.8.dp, AppleColors.HairlineBorder),
                                    contentPadding = PaddingValues(horizontal = 10.dp),
                                    modifier = Modifier.height(28.dp),
                                ) {
                                    Icon(imageVector = Icons.Default.Timeline, contentDescription = null, modifier = Modifier.size(13.dp), tint = AppleColors.LabelSecondary)
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text("检视弹幕", fontSize = 11.sp, color = AppleColors.LabelPrimary)
                                }
                            }

                            // 打开目录
                            OutlinedButton(
                                onClick = onOpenFolder,
                                shape = AppDimens.RadiusControl,
                                colors = ButtonDefaults.outlinedButtonColors(containerColor = AppleColors.CardBackground),
                                border = androidx.compose.foundation.BorderStroke(0.8.dp, AppleColors.HairlineBorder),
                                contentPadding = PaddingValues(horizontal = 10.dp),
                                modifier = Modifier.height(28.dp),
                            ) {
                                Icon(imageVector = Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(13.dp), tint = AppleColors.LabelSecondary)
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("目录", fontSize = 11.sp, color = AppleColors.LabelPrimary)
                            }

                            // 格式导出下拉
                            Box {
                                OutlinedButton(
                                    onClick = { menuExpanded = true },
                                    shape = AppDimens.RadiusControl,
                                    colors = ButtonDefaults.outlinedButtonColors(containerColor = AppleColors.CardBackground),
                                    border = androidx.compose.foundation.BorderStroke(0.8.dp, AppleColors.HairlineBorder),
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                    modifier = Modifier.height(28.dp),
                                ) {
                                    Text("格式导出", fontSize = 11.sp, color = AppleColors.LabelPrimary)
                                    Icon(imageVector = Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(13.dp), tint = AppleColors.LabelSecondary)
                                }

                                DropdownMenu(
                                    expanded = menuExpanded,
                                    onDismissRequest = { menuExpanded = false },
                                    modifier = Modifier.background(AppleColors.CardBackground),
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("无损转封装 MP4 (秒级)") },
                                        leadingIcon = { Icon(Icons.Default.Movie, contentDescription = null) },
                                        onClick = {
                                            menuExpanded = false
                                            onRemuxMp4()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("软字幕封装 MKV (带弹幕轨道)") },
                                        leadingIcon = { Icon(Icons.Default.Subtitles, contentDescription = null) },
                                        onClick = {
                                            menuExpanded = false
                                            onRemuxMkv()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("弹幕硬压制 MP4 (GPU加速)") },
                                        leadingIcon = { Icon(Icons.Default.LocalFireDepartment, contentDescription = null) },
                                        onClick = {
                                            menuExpanded = false
                                            onBurnDanmaku()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("无损截取切片 (高光片段)") },
                                        leadingIcon = { Icon(Icons.Default.ContentCut, contentDescription = null) },
                                        onClick = {
                                            menuExpanded = false
                                            onOpenClipDialog()
                                        },
                                    )
                                }
                            }

                            // 删除按钮
                            IconButton(
                                onClick = onDelete,
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = "删除",
                                    tint = AppleColors.SystemRed.copy(alpha = 0.8f),
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MacPill(text: String, active: Boolean, color: Color = AppleColors.SystemGreen) {
    Box(
        modifier = Modifier
            .clip(AppDimens.RadiusPill)
            .background(if (active) color.copy(alpha = 0.12f) else AppleColors.SurfaceElevated)
            .border(0.6.dp, if (active) color.copy(alpha = 0.3f) else Color.Transparent, AppDimens.RadiusPill)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            fontSize = 10.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) color else AppleColors.LabelSecondary,
            style = TabularNumberStyle,
        )
    }
}
