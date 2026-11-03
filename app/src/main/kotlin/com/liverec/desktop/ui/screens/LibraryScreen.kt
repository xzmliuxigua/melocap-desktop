package com.liverec.desktop.ui.screens

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.data.PlaybackHistoryStore
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.postprocess.ConversionController
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.recorder.SessionSummary
import com.liverec.desktop.translate.AutoSubtitleService
import com.liverec.desktop.translate.SubtitleBridge
import com.liverec.desktop.translate.SubtitleJob
import com.liverec.desktop.ui.*
import com.liverec.desktop.ui.components.DanmakuInspectorDialog
import com.liverec.desktop.ui.components.PlatformBadge
import com.liverec.desktop.ui.components.StatusBadgePill
import com.liverec.desktop.ui.components.StreamerAvatar
import com.liverec.desktop.ui.components.SubtitleTranslateDialog
import com.liverec.desktop.ui.player.PlaybackRequest
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage
import java.io.File
import java.util.TimeZone

/**
 * 录播媒体库。
 *
 * 结构与移动端 `FilesScreen` 一致：**平台筛选 → 房间列表 → 该房间按天分组的两列网格**。
 *
 * 为什么不再是一个扁平列表：用户原话是「按主播将录播分类，**点进去**才能看这个主播的所有录播」，
 * 以及「每一天，不同的一天要隔离开，就像相册那样」、「搞成一排两个的」。
 *
 * 分组与排序规则全在 `ui/FileGroups.kt` / `ui/SessionDays.kt` / `ui/PlatformFilter.kt`，
 * 那三个文件是纯函数、有测试；这里只管「当前在哪一级」。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(onRequestPlay: (PlaybackRequest) -> Unit = {}) {
    val coroutineScope = rememberCoroutineScope()
    var refreshTrigger by remember { mutableIntStateOf(0) }
    var sessions by remember { mutableStateOf<List<SessionSummary>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }

    // 第一级选中的平台（null = 全部）与打开的房间。
    // 存 key 而不是 `RoomGroup` 对象：重新扫盘会造出全新的一批对象，
    // 存对象的话第二级会永远停在进房那一刻的快照上
    var selectedPlatformKey by remember { mutableStateOf<String?>(null) }
    var openRoomKey by remember { mutableStateOf<String?>(null) }

    // 两级列表的滚动位置。上一级是主播列表（LazyColumn），
    // 下一级是房间里的录播网格（LazyVerticalGrid）。
    // 存在这一层而不是各自的子 composable 里：两级会互相切换，
    // 放在子组件里的话切走一次就重置了。
    val roomListState = rememberLazyListState()
    val sessionGridState = rememberLazyGridState()

    var searchQuery by remember { mutableStateOf("") }
    var sessionToDelete by remember { mutableStateOf<SessionSummary?>(null) }
    var inspectingDanmakuSession by remember { mutableStateOf<SessionSummary?>(null) }
    var clippingSession by remember { mutableStateOf<SessionSummary?>(null) }
    var detailPath by remember { mutableStateOf<String?>(null) }
    var translatingSession by remember { mutableStateOf<SessionSummary?>(null) }
    var snackbarMessage by remember { mutableStateOf<String?>(null) }

    val directory by RoomDirectory.entries.collectAsState()
    val activeSessions by RecordingController.sessions.collectAsState()

    suspend fun reload() {
        sessions = withContext(Dispatchers.IO) { RecordingStorage.sessions() }
        loaded = true
    }

    LaunchedEffect(refreshTrigger) { reload() }

    // 仅在有活跃录制流时温和轮询（15秒一次），无录制时不频繁扫盘，彻底消除卡顿
    LaunchedEffect(activeSessions.isNotEmpty()) {
        if (activeSessions.isNotEmpty()) {
            while (true) {
                kotlinx.coroutines.delay(15_000)
                reload()
            }
        }
    }

    val totalOccupiedBytes = remember(sessions) { sessions.sumOf { it.occupiedBytes } }
    val streamers by MonitorHost.streamers.collectAsState()

    // 平台标签。计数是**主播数**（= 第一级画出来的行数），不是场次数
    val tabs = remember(sessions) {
        platformTabsOf(counts = roomCountsOf(sessions), totalCount = roomCountTotal(sessions))
    }
    val selectedPlatform = selectedPlatformKey?.let { PlatformId.fromKey(it) }
    // 筛到一个已经没有场次的平台时自动落回「全部」
    val platform = resolveSelectedPlatform(tabs, selectedPlatform)
    LaunchedEffect(platform) {
        if (platform != selectedPlatform) selectedPlatformKey = platform?.key
    }

    val visibleSessions = remember(sessions, platform, searchQuery) {
        val byPlatform = filterSessionsByPlatform(sessions, platform)
        if (searchQuery.isBlank()) byPlatform else byPlatform.filter { s ->
            val labels = roomLabelsOf(s, directory)
            labels.main.contains(searchQuery, ignoreCase = true) ||
                labels.sub.contains(searchQuery, ignoreCase = true) ||
                s.roomId.contains(searchQuery, ignoreCase = true)
        }
    }
    val groups = remember(visibleSessions) { groupSessions(visibleSessions) }
    val openGroup = openRoomKey?.let { key -> groups.firstOrNull { it.key == key } }

    // 进的是另一个房间时，网格回到顶部。不重置的话，从 A 房间（滚到很深）
    // 返回列表再进 B 房间，会停在上一个房间滚到的那个位置。
    // 从播放器返回同一房间不算「换房间」，位置保留 —— 那正是本次要修的体验。
    LaunchedEffect(openRoomKey) {
        if (openRoomKey != null) sessionGridState.scrollToItem(0)
    }

    // 异步补齐库中所有主播的真实网络头像与资料
    LaunchedEffect(groups) {
        withContext(Dispatchers.IO) {
            groups.forEach { g ->
                if (RoomDirectory.avatarUrlOf(g.key) == null) {
                    runCatching { RoomDirectory.resolve(g.platformKey, g.roomId) }
                }
            }
        }
    }

    // 第二级里把最后一场删掉之后这个房间就没了 —— 自动退回第一级。
    // `sessions.isNotEmpty()` 不能省：刚进来时扫盘还没回来，这一帧会被误判成「房间没了」
    LaunchedEffect(openRoomKey, openGroup, sessions) {
        if (openRoomKey != null && openGroup == null && sessions.isNotEmpty()) openRoomKey = null
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // ---------------- 顶部操作栏 ----------------
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text(
                    text = "录播媒体库",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppleColors.LabelPrimary,
                    letterSpacing = (-0.3).sp,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "${roomCountTotal(sessions)} 位主播 · ${sessions.size} 场",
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
                OutlinedButton(
                    onClick = {
                        coroutineScope.launch {
                            val recovered = withContext(Dispatchers.IO) { RecordingStorage.recoverOrphans() }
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
                    Icon(Icons.Default.Healing, contentDescription = null, modifier = Modifier.size(15.dp), tint = AppleColors.LabelSecondary)
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("修复分段", fontSize = 12.sp, color = AppleColors.LabelPrimary)
                }
                OutlinedButton(
                    onClick = { DesktopUtils.openDirectory(RecordingStorage.root()) },
                    shape = AppDimens.RadiusControl,
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = AppleColors.CardBackground),
                    border = androidx.compose.foundation.BorderStroke(0.8.dp, AppleColors.HairlineBorder),
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(15.dp), tint = AppleColors.LabelSecondary)
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("录制目录", fontSize = 12.sp, color = AppleColors.LabelPrimary)
                }
                IconButton(onClick = { refreshTrigger++ }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.Refresh, contentDescription = "刷新", tint = AppleColors.LabelSecondary)
                }
            }
        }

        // ---------------- 平台标签 + 搜索 ----------------
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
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
                modifier = Modifier.width(240.dp).height(38.dp),
            )

            // 只有一项（「全部」）时不画：一个按下去什么都不变的按钮只会让人以为筛选坏了
            if (tabs.size > 1) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    tabs.forEach { tab ->
                        val selected = tab.platform == platform
                        FilterChip(
                            selected = selected,
                            onClick = { selectedPlatformKey = tab.platform?.key },
                            label = { Text("${tab.label} ${tab.count}", fontSize = 11.sp) },
                            shape = AppDimens.RadiusPill,
                        )
                    }
                }
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }
        }

        // ---------------- 两级内容 ----------------
        when {
            !loaded -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = AppleColors.SystemGreen, strokeWidth = 2.dp)
            }

            sessions.isEmpty() -> EmptyHint("还没有录到任何文件", "去「主播监控」页添加直播间，开启录制。")

            groups.isEmpty() -> EmptyHint("未匹配到相关录播", "换个关键词，或点上面的「全部」。")

            openGroup == null -> LazyColumn(
                state = roomListState,
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(groups, key = { it.key }) { group ->
                    val isLive = activeSessions.any { it.key == group.key || it.key == "${group.platformKey}:${group.roomId}" }
                    val isKeepForever = MonitorHost.store.streamers.value.any { s ->
                        s.platform.key == group.platformKey && s.roomId == group.roomId && s.keepForever
                    }
                    RoomGroupRow(
                        group = group,
                        directory = directory,
                        isLive = isLive,
                        isKeepForever = isKeepForever,
                        onClick = { openRoomKey = group.key },
                    )
                }
            }

            else -> {
                RoomBackBar(group = openGroup, directory = directory, onBack = { openRoomKey = null })
                RoomSessionsGrid(
                    group = openGroup,
                    directory = directory,
                    onPlay = onRequestPlay,
                    onOpenDetail = { detailPath = it },
                    onTriggerTranslate = { translatingSession = it },
                    state = sessionGridState,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        if (groups.isNotEmpty()) {
            Text(
                text = "存放位置：${RecordingStorage.root().absolutePath}",
                fontSize = 11.sp,
                color = AppleColors.LabelTertiary,
                style = TabularNumberStyle,
            )
        }
    }

    // ---------------- 弹层 ----------------
    detailPath?.let { path ->
        val target = sessions.firstOrNull { it.dir.absolutePath == path }
        if (target != null) {
            SessionDetailSheet(
                summary = target,
                directory = directory,
                onDismiss = { detailPath = null },
                onPlay = {
                    detailPath = null
                    onRequestPlay(playbackRequestOf(target))
                },
                onOpenFolder = { DesktopUtils.openDirectory(target.dir) },
                onInspectDanmaku = { inspectingDanmakuSession = target },
                onOpenClipDialog = {
                    detailPath = null
                    onRequestPlay(playbackRequestOf(target).copy(isClipping = true))
                },
                onRemuxMp4 = {
                    ConversionController.enqueueRemuxMp4(target.dir)
                    snackbarMessage = "已加入 MP4 无损转封装队列"
                },
                onRemuxMkv = {
                    ConversionController.enqueueRemuxMkv(target.dir)
                    snackbarMessage = "已加入 MKV 软字幕封装队列"
                },
                onBurnDanmaku = {
                    ConversionController.enqueueBurnDanmaku(target.dir)
                    snackbarMessage = "已加入弹幕硬压制转码队列"
                },
                onTriggerSubtitles = {
                    detailPath = null
                    translatingSession = target
                },
                onDelete = {
                    detailPath = null
                    sessionToDelete = target
                },
            )
        }
    }

    inspectingDanmakuSession?.let { session ->
        DanmakuInspectorDialog(sessionDir = session.dir, onDismissRequest = { inspectingDanmakuSession = null })
    }

    translatingSession?.let { summary ->
        val video = RecordingStorage.bestVideoIn(summary.dir) ?: RecordingStorage.segments(summary.dir).firstOrNull()
        if (video == null) {
            translatingSession = null
        } else {
            SubtitleTranslateDialog(
                video = video,
                onDismiss = { translatingSession = null },
                onConfirm = { burn ->
                    translatingSession = null
                    val cfg = MonitorHost.config.value
                    coroutineScope.launch {
                        SubtitleBridge.launch(
                            video = video,
                            burn = burn,
                            mode = "source",
                            asrEngine = cfg.subtitleEngine,
                            asrOnly = true,
                            language = cfg.subtitleSourceLanguage,
                        )
                    }
                },
            )
        }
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
                            withContext(Dispatchers.IO) { summary.dir.deleteRecursively() }
                            sessionToDelete = null
                            refreshTrigger++
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemRed),
                    shape = AppDimens.RadiusControl,
                ) { Text("彻底删除", color = Color.White) }
            },
            dismissButton = {
                TextButton(onClick = { sessionToDelete = null }) { Text("取消", color = AppleColors.LabelSecondary) }
            },
            containerColor = AppleColors.CardBackground,
        )
    }

    snackbarMessage?.let { msg ->
        LaunchedEffect(msg) {
            kotlinx.coroutines.delay(3_000)
            snackbarMessage = null
        }
        Snackbar(
            modifier = Modifier.padding(16.dp),
            action = { TextButton(onClick = { snackbarMessage = null }) { Text("关闭", color = AppleColors.SystemGreen) } },
            containerColor = AppleColors.CardBackground,
            contentColor = AppleColors.LabelPrimary,
        ) { Text(msg) }
    }
}

/** 把一场录制包成播放请求（续播位置也一并算）。 */
private fun playbackRequestOf(summary: SessionSummary): PlaybackRequest {
    val best = RecordingStorage.bestVideoIn(summary.dir)
    val playlist = if (best != null && best.extension.lowercase() in setOf("mp4", "mkv")) {
        listOf(best)
    } else {
        RecordingStorage.segments(summary.dir).ifEmpty { listOfNotNull(best) }
    }
    val history = PlaybackHistoryStore.get(summary.dir)
    val resumeAt = history?.takeIf { !it.isFinished && it.positionMs > 5_000L }?.positionMs ?: 0L
    return PlaybackRequest(
        files = playlist,
        sessionDir = summary.dir,
        title = summary.meta?.label ?: summary.roomId,
        subtitle = summary.platformKey,
        startAtMillis = resumeAt,
    )
}

@Composable
private fun ColumnScope.EmptyHint(title: String, body: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f)
            .clip(AppDimens.RadiusCard)
            .background(AppleColors.CardBackground.copy(alpha = 0.5f))
            .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.VideoLibrary, contentDescription = null, modifier = Modifier.size(46.dp), tint = AppleColors.LabelTertiary)
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = AppleColors.LabelPrimary)
            Text(body, fontSize = 12.sp, color = AppleColors.LabelSecondary)
        }
    }
}

/**
 * 第一级的房间行。点了进第二级。
 *
 * 刻意**不是**一张 Card：这一级里每个房间只有三行字，一行一张卡
 * 会把整页变成一摊卡片，而卡片本身又没携带任何信息。
 */
@Composable
private fun RoomGroupRow(
    group: RoomGroup,
    directory: Map<String, RoomDirectory.Entry>,
    isLive: Boolean,
    isKeepForever: Boolean = false,
    onClick: () -> Unit,
) {
    val labels = roomLabelsOf(
        platformKey = group.platformKey,
        roomId = group.roomId,
        displayName = null,
        directory = directory,
    )
    val platform = PlatformId.fromKey(group.platformKey)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                0.8.dp,
                if (isLive) AppleColors.SystemRed.copy(alpha = 0.6f) else AppleColors.HairlineBorder,
                AppDimens.RadiusCard,
            ),
        shape = AppDimens.RadiusCard,
        colors = CardDefaults.cardColors(containerColor = AppleColors.CardBackground),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StreamerAvatar(
                name = labels.main,
                platformKey = group.platformKey,
                roomId = group.roomId,
                size = 46.dp,
                platform = platform,
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = labels.main,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                        color = AppleColors.LabelPrimary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(AppDimens.RadiusPill)
                            .background(AppleColors.SurfaceElevated)
                            .border(0.6.dp, AppleColors.HairlineBorder, AppDimens.RadiusPill)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = roomGroupBadge(group),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppleColors.LabelSecondary,
                            style = TabularNumberStyle,
                        )
                    }
                    if (isKeepForever) {
                        Spacer(Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .clip(AppDimens.RadiusPill)
                                .background(AppleColors.SystemTeal.copy(alpha = 0.15f))
                                .border(0.6.dp, AppleColors.SystemTeal.copy(alpha = 0.4f), AppDimens.RadiusPill)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "永久保留",
                                fontSize = 10.sp,
                                color = AppleColors.SystemTeal,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                    if (isLive) {
                        Spacer(Modifier.width(8.dp))
                        StatusBadgePill(text = "正在录制", color = AppleColors.SystemRed, isPulsing = true)
                    }
                }
                Text(
                    text = "${labels.sub} · ${Format.formatBytes(group.occupiedBytes)}",
                    fontSize = 12.sp,
                    color = AppleColors.LabelSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = roomGroupRecentLine(group),
                    fontSize = 11.sp,
                    color = AppleColors.LabelTertiary,
                    maxLines = 1,
                    style = TabularNumberStyle,
                )
            }
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = "查看详情",
                tint = AppleColors.LabelTertiary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/**
 * 第二级顶上的返回条：返回按钮 + 这个房间是谁。
 *
 * 名字要重复一遍（第一级已经显示过）：进到第二级之后，屏幕上只剩一场场录制，
 * 这是唯一还能说明「我在哪个房间」的地方。
 */
@Composable
private fun RoomBackBar(
    group: RoomGroup,
    directory: Map<String, RoomDirectory.Entry>,
    onBack: () -> Unit,
) {
    val labels = roomLabelsOf(
        platformKey = group.platformKey,
        roomId = group.roomId,
        displayName = null,
        directory = directory,
    )
    val platform = PlatformId.fromKey(group.platformKey)
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
        shape = AppDimens.RadiusCard,
        colors = CardDefaults.cardColors(containerColor = AppleColors.CardBackground),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = onBack,
                shape = AppDimens.RadiusControl,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.height(30.dp),
                border = androidx.compose.foundation.BorderStroke(0.8.dp, AppleColors.HairlineBorder),
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(14.dp), tint = AppleColors.LabelPrimary)
                Spacer(Modifier.width(4.dp))
                Text("返回房间列表", fontSize = 11.sp, color = AppleColors.LabelPrimary)
            }
            Spacer(Modifier.width(14.dp))
            StreamerAvatar(
                name = labels.main,
                platformKey = group.platformKey,
                roomId = group.roomId,
                size = 36.dp,
                platform = platform,
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = labels.main,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                        color = AppleColors.LabelPrimary,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(roomGroupBadge(group), fontSize = 11.sp, color = AppleColors.LabelSecondary, style = TabularNumberStyle)
                }
                Text(
                    text = "${labels.sub} · ${Format.formatBytes(group.occupiedBytes)}",
                    fontSize = 11.sp,
                    color = AppleColors.LabelSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * 第二级：一屏两格 + 按天分开。
 *
 * 天标题和格子必须在**同一个** LazyVerticalGrid 里，靠 `span` 让标题占满整行。
 * 写成「一天一个 LazyVerticalGrid、外面套 LazyColumn」是不行的：
 * 同方向的滚动容器不能嵌套（外面的量不到里面的高度，运行时直接崩）。
 */
@Composable
private fun RoomSessionsGrid(
    group: RoomGroup,
    directory: Map<String, RoomDirectory.Entry>,
    onPlay: (PlaybackRequest) -> Unit,
    onOpenDetail: (String) -> Unit,
    onTriggerTranslate: (SessionSummary) -> Unit,
    state: LazyGridState,
    modifier: Modifier = Modifier,
) {
    val zone = remember { TimeZone.getDefault() }
    val days = remember(group.sessions) { groupSessionsByDay(group.sessions, zone) }
    // 「今天/昨天」是相对**现在**算的。它不该随重组跳：进这一级的时候取一次就够。
    val now = remember(group.key) { System.currentTimeMillis() }
    // 预览图和时长按场次缓存在这一层：格子滚出屏幕之后 Compose 会丢掉它的状态，
    // 没有这份缓存的话滚回来要重读一遍
    val mediaCache = remember(group.key) { mutableStateMapOf<String, SessionMedia>() }
    val subtitleJobs by SubtitleBridge.running.collectAsState()
    val streamers by MonitorHost.streamers.collectAsState()
    val isKeepForever = streamers.any { it.platform.key == group.platformKey && it.roomId == group.roomId && it.keepForever }

    LazyVerticalGrid(
        state = state,
        modifier = modifier,
        columns = GridCells.Fixed(2),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        days.forEach { day ->
            item(
                key = "day-${day.dayStartMillis}",
                span = { GridItemSpan(maxLineSpan) },
            ) {
                Text(
                    text = dayLabel(day.dayStartMillis, now, zone),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppleColors.LabelPrimary,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            items(day.sessions, key = { it.dir.absolutePath }) { summary ->
                val path = summary.dir.absolutePath
                val media by produceState<SessionMedia?>(
                    initialValue = mediaCache[path],
                    key1 = path,
                ) {
                    value = mediaCache[path] ?: loadSessionMedia(summary).also { mediaCache[path] = it }
                }
                val video = RecordingStorage.bestVideoIn(summary.dir)
                SessionGridCard(
                    summary = summary,
                    media = media,
                    directory = directory,
                    job = video?.let { subtitleJobs[SubtitleBridge.jobKey(it)] },
                    isKeepForever = isKeepForever,
                    onPlay = { onPlay(playbackRequestOf(summary)) },
                    onOpenDetail = { onOpenDetail(path) },
                    onTranslate = video?.let { v -> { onTriggerTranslate(summary) } },
                )
            }
        }
    }
}

/** 一场录制的预览图与时长。读盘贵，所以按场次缓存。 */
private data class SessionMedia(val thumbnail: File?, val durationMillis: Long)

private suspend fun loadSessionMedia(summary: SessionSummary): SessionMedia = withContext(Dispatchers.IO) {
    val cover = RecordingStorage.coverJpgIn(summary.dir)
    val thumbnail = when {
        cover.exists() && cover.length() > 0L -> cover
        else -> {
            val video = RecordingStorage.bestVideoIn(summary.dir)
                ?: RecordingStorage.segments(summary.dir).firstOrNull()
            if (video != null && FFmpegEngine.extractCover(video, cover)) cover else null
        }
    }

    // 时长优先用 session.json 里的（录完时写的，不用读盘）；
    // 没有就用 ffprobe 量一遍（直播 FLV 容器不带时长，靠数包反推）
    var duration = summary.meta?.durationMillis ?: 0L
    if (duration <= 0L) {
        val video = RecordingStorage.bestVideoIn(summary.dir)
            ?: RecordingStorage.segments(summary.dir).firstOrNull()
        if (video != null) {
            duration = runCatching {
                MediaProbe.probe(video, FFmpegEngine.resolveFfmpegPath()).durationMillis
            }.getOrDefault(0L)
        }
    }
    SessionMedia(thumbnail = thumbnail, durationMillis = duration)
}

/**
 * 第二级的一格：**预览图当主体**，一排两个。
 *
 * 时间在这一格上的含义不是「主播名」，是「几点录的」——
 * 所以它紧跟在名字右边，用红色。时长压在右下角。
 */
@Composable
private fun SessionGridCard(
    summary: SessionSummary,
    media: SessionMedia?,
    directory: Map<String, RoomDirectory.Entry>,
    job: SubtitleJob?,
    isKeepForever: Boolean = false,
    onPlay: () -> Unit,
    onOpenDetail: () -> Unit,
    onTranslate: (() -> Unit)?,
) {
    val labels = roomLabelsOf(summary, directory)
    val zone = remember { TimeZone.getDefault() }

    var coverBitmap by remember(media?.thumbnail?.path) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(media?.thumbnail?.path) {
        val file = media?.thumbnail
        coverBitmap = if (file != null) {
            withContext(Dispatchers.IO) {
                runCatching { SkiaImage.makeFromEncoded(file.readBytes()).toComposeImageBitmap() }.getOrNull()
            }
        } else null
    }

    val hasDanmaku = remember(summary) { File(summary.dir, "danmaku.jsonl").exists() || RecordingStorage.danmakuAssIn(summary.dir).exists() }

    ContextMenuArea(
        items = {
            listOfNotNull(
                ContextMenuItem("播放该场录播") { onPlay() },
                ContextMenuItem("查看详情与导出") { onOpenDetail() },
                if (hasDanmaku) ContextMenuItem("检视弹幕波形") { onOpenDetail() } else null,
                // 只有已经有成片（mp4/mkv）时才给这个入口：翻译流水线吃的是
                // 单个视频文件，而一场录播可能是好几个 .flv 分段。
                onTranslate?.let { ContextMenuItem("生成翻译字幕") { it() } },
            )
        },
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .clip(AppDimens.RadiusCard)
                .clickable(onClick = onOpenDetail)
                .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
            shape = AppDimens.RadiusCard,
            colors = CardDefaults.cardColors(containerColor = AppleColors.CardBackground),
        ) {
            Column {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .background(AppleColors.SurfaceElevated)
                        .clickable(onClick = onOpenDetail),
                ) {
                    val bm = coverBitmap
                    if (bm != null) {
                        Image(
                            bitmap = bm,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        // 拍不出来时退回**名字首字色块** —— 和头像同一套色，
                        // 所以一屏里认得出「哪个格子是谁的」，而不是一堆灰色方块
                        val chip = avatarChipOf(labels.main)
                        Box(
                            Modifier.fillMaxSize().background(AvatarTones[chip.toneIndex].copy(alpha = 0.35f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                Modifier.size(44.dp).clip(CircleShape).background(AvatarTones[chip.toneIndex]),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = chip.glyph,
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 20.sp,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    // 时长压在右下角。底下垫一层半透明黑：预览图什么颜色都可能有。
                    Text(
                        text = durationBadge(media?.durationMillis ?: 0L),
                        fontSize = 10.sp,
                        color = Color.White,
                        style = TabularNumberStyle,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.Black.copy(alpha = 0.6f))
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                    )

                    // 属性的标。和卡片本身分两个点击区：点卡片是「我要拿它干什么」，
                    // 点这个是「这个文件到底是什么」
                    Text(
                        text = "属性",
                        fontSize = 10.sp,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.Black.copy(alpha = 0.6f))
                            .clickable(onClick = onOpenDetail)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )

                    // 状态徽标
                    Row(
                        Modifier.align(Alignment.TopStart).padding(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (isKeepForever) GridBadge("永久保留", AppleColors.SystemTeal.copy(alpha = 0.85f))
                        if (summary.incomplete) GridBadge("⚠ 有问题", AppleColors.SystemRed.copy(alpha = 0.85f))
                        if (summary.hasMp4) GridBadge("MP4", AppleColors.SystemGreen.copy(alpha = 0.85f))
                        val cardSrt = File(summary.dir, "session.srt").exists() || File(summary.dir, AutoSubtitleService.FILE_NAME).exists()
                        if (job != null && !job.finished) {
                            GridBadge("生成字幕中 ${(job.fraction * 100).toInt()}%", AppleColors.SystemOrange.copy(alpha = 0.85f))
                        } else if (cardSrt) {
                            GridBadge("已生成字幕", AppleColors.SystemIndigo.copy(alpha = 0.85f))
                        }
                    }

                    // 字幕任务浮层。和导出作品页同一套呈现：进度就贴在这一格上，
                    // 用户不必去别处找「我刚才点的那条跑到哪了」。
                    job?.let { SubtitleJobOverlay(it) }
                }

                Column(Modifier.padding(horizontal = 9.dp, vertical = 7.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = labels.main,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            // 名字先让位：时间在它右边，而时间是这一格上更该看见的那个
                            modifier = Modifier.weight(1f, fill = false),
                            color = AppleColors.LabelPrimary,
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = sessionTimeText(summary.startedAtMillis, zone),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppleColors.SystemRed,
                            maxLines = 1,
                            style = TabularNumberStyle,
                        )
                    }
                    Text(
                        text = summary.meta?.roomTitle?.takeIf { it.isNotBlank() } ?: labels.sub,
                        fontSize = 11.sp,
                        color = AppleColors.LabelSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable(onClick = onOpenDetail),
                    )
                }
            }
        }
    }
}

@Composable
private fun GridBadge(text: String, background: Color) {
    Text(
        text = text,
        fontSize = 9.sp,
        color = Color.White,
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(background)
            .padding(horizontal = 5.dp, vertical = 2.dp),
    )
}

/** 时长徽标。读不出来时**不写 `0:00`**（那是句假话），也不留空。 */
private fun durationBadge(durationMillis: Long): String =
    if (durationMillis > 0L) Format.formatClock(durationMillis) else "时长未知"

/**
 * 卡片封面上的字幕任务浮层。和导出作品页同一套。
 */
@Composable
private fun BoxScope.SubtitleJobOverlay(job: SubtitleJob) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = if (job.finished) {
                    if (job.outcome?.ok == true) "✓ ${job.stage}" else "✕ ${job.outcome?.error ?: job.stage}"
                } else {
                    job.stage
                },
                fontSize = 11.sp,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp),
            )
            if (!job.finished) {
                LinearProgressIndicator(
                    progress = { job.fraction },
                    modifier = Modifier.width(120.dp).height(3.dp),
                    color = Color.White,
                    trackColor = Color.White.copy(alpha = 0.25f),
                )
                if (job.segments > 0) {
                    Text(
                        text = "已翻译 ${job.segments} 句",
                        fontSize = 10.sp,
                        color = Color.White.copy(alpha = 0.75f),
                        style = TabularNumberStyle,
                    )
                }
            }
        }
    }
}

/**
 * 点开一格之后的详情与操作弹层。
 *
 * 与移动端 `SessionDetailDialog` 对齐：一屏上只回答「这是哪一场、录了多久、有没有问题」，
 * 「要拿它干什么」全部收在这里。七个操作一个都不能丢。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SessionDetailSheet(
    summary: SessionSummary,
    directory: Map<String, RoomDirectory.Entry>,
    onDismiss: () -> Unit,
    onPlay: () -> Unit,
    onOpenFolder: () -> Unit,
    onInspectDanmaku: () -> Unit,
    onOpenClipDialog: () -> Unit,
    onRemuxMp4: () -> Unit,
    onRemuxMkv: () -> Unit,
    onBurnDanmaku: () -> Unit,
    onTriggerSubtitles: () -> Unit,
    onDelete: () -> Unit,
) {
    val labels = roomLabelsOf(summary, directory)
    val platform = PlatformId.fromKey(summary.platformKey) ?: PlatformId.BILIBILI
    val hasDanmaku = remember(summary) { File(summary.dir, "danmaku.jsonl").exists() || RecordingStorage.danmakuAssIn(summary.dir).exists() }
    val existingClips = remember(summary) { RecordingStorage.clipsIn(summary.dir) }

    val targetVideo = remember(summary) {
        RecordingStorage.bestVideoIn(summary.dir) ?: RecordingStorage.segments(summary.dir).firstOrNull()
    }
    val subtitleJobs by SubtitleBridge.running.collectAsState()
    val activeJob = targetVideo?.let { subtitleJobs[SubtitleBridge.jobKey(it)] }
    val hasSrt = remember(summary, targetVideo) {
        File(summary.dir, "session.srt").takeIf { it.isFile && it.length() > 0 } != null ||
            File(summary.dir, AutoSubtitleService.FILE_NAME).takeIf { it.isFile && it.length() > 0 } != null ||
            (targetVideo != null && File(targetVideo.parentFile, targetVideo.nameWithoutExtension + ".srt").exists())
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PlatformBadge(platform)
                Spacer(Modifier.width(8.dp))
                Text(labels.main, color = AppleColors.LabelPrimary, fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(labels.sub, fontSize = 12.sp, color = AppleColors.LabelSecondary)

                if (!summary.meta?.roomTitle.isNullOrBlank()) {
                    Text(summary.meta!!.roomTitle!!, fontSize = 12.sp, color = AppleColors.LabelPrimary)
                }

                // 置顶字幕状态与快捷生成卡片
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(AppDimens.RadiusControl)
                        .background(AppleColors.SurfaceElevated)
                        .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusControl)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = when {
                                activeJob != null && !activeJob.finished -> "正在生成字幕 (${(activeJob.fraction * 100).toInt()}%)"
                                hasSrt -> "✓ 字幕已生成 (session.srt)"
                                else -> "AI 语音字幕未生成"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = when {
                                activeJob != null && !activeJob.finished -> AppleColors.SystemBlue
                                hasSrt -> AppleColors.SystemGreen
                                else -> AppleColors.LabelSecondary
                            },
                        )
                        if (activeJob != null && !activeJob.finished) {
                            Text(
                                text = activeJob.stage,
                                fontSize = 11.sp,
                                color = AppleColors.LabelTertiary,
                                style = TabularNumberStyle,
                            )
                        }
                    }
                    if (activeJob == null || activeJob.finished) {
                        OutlinedButton(
                            onClick = onTriggerSubtitles,
                            shape = AppDimens.RadiusPill,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.height(28.dp),
                        ) {
                            Text(if (hasSrt) "重新生成" else "生成字幕", fontSize = 11.sp)
                        }
                    }
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                DetailRow("开始时间", Format.formatTimestamp(summary.startedAtMillis))
                DetailRow("分段数", "${summary.segmentCount} 个")
                DetailRow("录制大小", Format.formatBytes(summary.totalBytes))
                DetailRow("目录占用", Format.formatBytes(summary.occupiedBytes))
                val isKeepForever = MonitorHost.store.streamers.value.any {
                    it.platform.key == summary.platformKey && it.roomId == summary.roomId && it.keepForever
                }
                if (isKeepForever) {
                    DetailRow("自动清理保护", "永久保留（豁免容量与时长自动清理）")
                }
                if (summary.hasMp4) DetailRow("MP4", Format.formatBytes(summary.mp4Bytes))
                if (summary.hasMkv) DetailRow("MKV 软字幕", Format.formatBytes(summary.mkvBytes))
                if (summary.hasDanmakuMp4) DetailRow("硬压制 MP4", Format.formatBytes(summary.danmakuMp4Bytes))
                if (existingClips.isNotEmpty()) DetailRow("高光切片", "${existingClips.size} 个")

                when {
                    activeJob != null && !activeJob.finished -> {
                        DetailRow("AI 语音字幕", "正在生成 (${(activeJob.fraction * 100).toInt()}%) - ${activeJob.stage}")
                    }
                    hasSrt -> {
                        DetailRow("AI 语音字幕", "已生成 (session.srt)")
                    }
                    else -> {
                        DetailRow("AI 语音字幕", "未生成")
                    }
                }

                if (summary.incomplete) {
                    Text("⚠ 含残留分段，末尾可能有几秒缺失", fontSize = 11.sp, color = AppleColors.SystemRed)
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = onPlay,
                        shape = AppDimens.RadiusControl,
                        colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemGreen),
                        contentPadding = PaddingValues(horizontal = 14.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(14.dp), tint = Color.White)
                        Spacer(Modifier.width(4.dp))
                        Text("播放", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                    DetailAction("目录", Icons.Default.FolderOpen, onOpenFolder)

                    when {
                        activeJob != null && !activeJob.finished -> {
                            DetailAction("生成中 ${(activeJob.fraction * 100).toInt()}%", Icons.Default.HourglassTop, onClick = {}, enabled = false)
                        }
                        hasSrt -> {
                            DetailAction("已生成字幕", Icons.Default.Subtitles, onTriggerSubtitles)
                        }
                        else -> {
                            DetailAction("生成字幕", Icons.Default.Subtitles, onTriggerSubtitles)
                        }
                    }

                    if (hasDanmaku) DetailAction("检视弹幕", Icons.Default.Timeline, onInspectDanmaku)
                    DetailAction("无损转 MP4", Icons.Default.Movie, onRemuxMp4)
                    DetailAction("MKV 软字幕", Icons.Default.Subtitles, onRemuxMkv)
                    DetailAction("弹幕硬压制", Icons.Default.LocalFireDepartment, onBurnDanmaku)
                    DetailAction("高光切片", Icons.Default.ContentCut, onOpenClipDialog)
                    DetailAction("删除本场", Icons.Default.DeleteOutline, onDelete, danger = true)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭", color = AppleColors.LabelSecondary) }
        },
        containerColor = AppleColors.CardBackground,
    )
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 11.sp, color = AppleColors.LabelSecondary)
        Text(value, fontSize = 11.sp, color = AppleColors.LabelPrimary, style = TabularNumberStyle)
    }
}

@Composable
private fun DetailAction(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    danger: Boolean = false,
    enabled: Boolean = true,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = AppDimens.RadiusControl,
        colors = ButtonDefaults.outlinedButtonColors(containerColor = AppleColors.CardBackground),
        border = androidx.compose.foundation.BorderStroke(0.8.dp, AppleColors.HairlineBorder),
        contentPadding = PaddingValues(horizontal = 10.dp),
        modifier = Modifier.height(32.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(13.dp),
            tint = if (danger) AppleColors.SystemRed else AppleColors.LabelSecondary,
        )
        Spacer(Modifier.width(4.dp))
        Text(label, fontSize = 11.sp, color = if (danger) AppleColors.SystemRed else AppleColors.LabelPrimary)
    }
}
