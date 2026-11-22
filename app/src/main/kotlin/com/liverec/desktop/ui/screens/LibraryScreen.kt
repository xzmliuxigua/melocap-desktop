package com.liverec.desktop.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.onClick as accessibilityClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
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
import com.liverec.desktop.ui.*
import com.liverec.desktop.ui.components.DesktopPageHeader
import com.liverec.desktop.ui.components.StudioSummary
import com.liverec.desktop.ui.components.MediaViewSelector
import com.liverec.desktop.ui.components.MediaLoadPanel
import com.liverec.desktop.ui.components.MediaListItem
import com.liverec.desktop.ui.components.MediaThumbnailPlaceholder
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppSearchField
import com.liverec.desktop.ui.components.AppToastHost
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.DanmakuInspectorDialog
import com.liverec.desktop.ui.components.DesktopEmptyState
import com.liverec.desktop.ui.components.DesktopFilterPill
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.PlatformBadge
import com.liverec.desktop.ui.components.StatusBadgePill
import com.liverec.desktop.ui.components.StreamerAvatar
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.ui.components.isDrillForwardTransition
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
    var scanning by remember { mutableStateOf(false) }
    var scanError by remember { mutableStateOf<Throwable?>(null) }
    var viewMode by remember { mutableStateOf(MediaViewMode.Grid) }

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
    var snackbarMessage by remember { mutableStateOf<String?>(null) }

    val directory by RoomDirectory.entries.collectAsState()
    val activeSessions by RecordingController.sessions.collectAsState()
    val config by MonitorHost.store.config.collectAsState()
    val ffmpegPath by produceState(initialValue = config.ffmpegPath, key1 = config.ffmpegPath) {
        value = withContext(Dispatchers.IO) { FFmpegEngine.resolveFfmpegPath(config.ffmpegPath) }
    }

    suspend fun reload() {
        if (scanning) return
        scanning = true
        scanError = null
        try {
            val fresh = withContext(Dispatchers.IO) {
                requireReadableMediaDirectory(RecordingStorage.root())
                RecordingStorage.sessions()
            }
            sessions = fresh
            loaded = true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            scanError = failure
        } finally {
            scanning = false
        }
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

    val visibleSessions = remember(sessions, platform, searchQuery, directory) {
        val byPlatform = filterSessionsByPlatform(sessions, platform)
        if (searchQuery.isBlank()) byPlatform else byPlatform.filter { s ->
            val labels = roomLabelsOf(s, directory)
            labels.main.contains(searchQuery, ignoreCase = true) ||
                labels.sub.contains(searchQuery, ignoreCase = true) ||
                s.roomId.contains(searchQuery, ignoreCase = true)
        }
    }
    val groups = remember(visibleSessions) { groupSessions(visibleSessions) }
    val allGroups = remember(sessions) { groupSessions(sessions) }
    val openGroup = resolveVisibleMediaRoom(openRoomKey, groups)
    val contentState = mediaLoadState(loaded && !(scanning && sessions.isEmpty()), scanError,
        visibleSessions.size, searchQuery.ifBlank { if (platform != null) "平台筛选" else "" })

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
    // 扫盘未完成时保留选择，扫盘完成后即使整个媒体库为空也要清除旧选择。
    LaunchedEffect(openRoomKey, allGroups, loaded, scanError, scanning) {
        val resolvedKey = resolveOpenRoomKey(openRoomKey, allGroups, loaded && scanError == null && !scanning)
        if (resolvedKey != openRoomKey) openRoomKey = resolvedKey
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // ---------------- 顶部操作栏 ----------------
        DesktopPageHeader("录播媒体库", null, null, actions = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DesktopSecondaryButton(
                    onClick = {
                        coroutineScope.launch {
                            val recovered = withContext(Dispatchers.IO) { RecordingStorage.recoverOrphans() }
                            snackbarMessage = if (recovered > 0) "成功抢救恢复 $recovered 个异常残留分段" else "自检完成，未发现残留异常分段"
                            refreshTrigger++
                        }
                    },
                ) {
                    Icon(Icons.Default.Healing, contentDescription = null, modifier = Modifier.size(15.dp), tint = AppleColors.LabelSecondary)
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("修复分段")
                }
                DesktopSecondaryButton(
                    onClick = { DesktopUtils.openDirectory(RecordingStorage.root()) },
                ) {
                    Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(15.dp), tint = AppleColors.LabelSecondary)
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("录制目录")
                }
                AppTooltip("刷新录播库") {
                    IconButton(
                        onClick = { refreshTrigger++ },
                        modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "刷新", tint = AppleColors.LabelSecondary)
                    }
                }
            }
        })
        StudioSummary(listOf("主播" to "${roomCountTotal(sessions)} 位", "录播" to "${sessions.size} 场",
            "落盘占用" to Format.formatBytes(totalOccupiedBytes)) + if (scanning) listOf("扫描" to "刷新中") else emptyList())

        // ---------------- 平台标签 + 搜索 ----------------
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppSearchField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = "搜索主播、房间号或标题…",
                shape = AppDimens.RadiusPill,
                modifier = Modifier.width(240.dp),
            )

            if (openRoomKey != null) MediaViewSelector(viewMode) { viewMode = it }

            // 只有一项（「全部」）时不画：一个按下去什么都不变的按钮只会让人以为筛选坏了
            if (tabs.size > 1) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    tabs.forEach { tab ->
                        val selected = tab.platform == platform
                        DesktopFilterPill(
                            selected = selected,
                            onClick = { selectedPlatformKey = tab.platform?.key },
                            label = "${tab.label} ${tab.count}",
                        )
                    }
                }
            }
        }

        // ---------------- 两级内容（相册式空间推拉钻取过渡） ----------------
        when {
            contentState != MediaLoadState.Ready -> MediaLoadPanel(contentState, "录播", scanError,
                modifier = Modifier.fillMaxWidth().weight(1f), onRetry = { refreshTrigger++ },
                onClear = { searchQuery = ""; selectedPlatformKey = null })

            else -> AnimatedContent(
                targetState = openGroup,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentKey = { it?.key },
                transitionSpec = {
                    AppMotion.drillTransitionSpec(
                        isForward = isDrillForwardTransition(initialState != null, targetState != null),
                    )
                },
                label = "library_drill_transition",
            ) { group ->
                if (group == null) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        LazyColumn(
                            state = roomListState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(end = 10.dp, bottom = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(groups, key = { it.key }) { g ->
                                val isLive = activeSessions.any { it.key == g.key || it.key == "${g.platformKey}:${g.roomId}" }
                                val isKeepForever = streamers.any { s ->
                                    s.platform.key == g.platformKey && s.roomId == g.roomId && s.keepForever
                                }
                                Box(
                                    modifier = Modifier.animateItem(
                                        fadeInSpec = tween(AppMotion.PageEnterMs),
                                        placementSpec = AppMotion.PlacementSpring,
                                        fadeOutSpec = tween(AppMotion.QuickDurationMs),
                                    ),
                                ) {
                                    RoomGroupRow(
                                        group = g,
                                        directory = directory,
                                        isLive = isLive,
                                        isKeepForever = isKeepForever,
                                        onClick = { openRoomKey = g.key },
                                        onInspectLatestDanmaku = {
                                            g.sessions.maxByOrNull { it.startedAtMillis }?.let {
                                                inspectingDanmakuSession = it
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        AppVerticalScrollbar(
                            listState = roomListState,
                            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 2.dp),
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        RoomBackBar(group = group, directory = directory, onBack = { openRoomKey = null })
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            RoomSessionsGrid(
                                group = group,
                                directory = directory,
                                ffmpegPath = ffmpegPath,
                                onPlay = { summary ->
                                    coroutineScope.launch {
                                        val req = withContext(Dispatchers.IO) { playbackRequestOf(summary) }
                                        onRequestPlay(req)
                                    }
                                },
                                onOpenDetail = { detailPath = it },
                                onInspectDanmaku = { inspectingDanmakuSession = it },
                                state = sessionGridState,
                                viewMode = viewMode,
                                modifier = Modifier.fillMaxSize(),
                            )
                            AppVerticalScrollbar(
                                gridState = sessionGridState,
                                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 2.dp),
                            )
                        }
                    }
                }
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
                    coroutineScope.launch {
                        val req = withContext(Dispatchers.IO) { playbackRequestOf(target) }
                        detailPath = null
                        onRequestPlay(req)
                    }
                },
                onOpenFolder = { DesktopUtils.openDirectory(target.dir) },
                onInspectDanmaku = { inspectingDanmakuSession = target },
                onOpenClipDialog = {
                    coroutineScope.launch {
                        val req = withContext(Dispatchers.IO) { playbackRequestOf(target).copy(isClipping = true) }
                        detailPath = null
                        onRequestPlay(req)
                    }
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

    AppToastHost(
        message = snackbarMessage,
        onDismiss = { snackbarMessage = null },
        modifier = Modifier.align(Alignment.BottomCenter),
    )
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

/**
 * 第一级的房间行。点了进第二级。
 *
 * 刻意**不是**一张 Card：这一级里每个房间只有三行字，一行一张卡
 * 会把整页变成一摊卡片，而卡片本身又没携带任何信息。
 */
@Composable
internal fun RoomGroupRow(
    group: RoomGroup,
    directory: Map<String, RoomDirectory.Entry>,
    isLive: Boolean,
    isKeepForever: Boolean = false,
    onClick: () -> Unit,
    onInspectLatestDanmaku: () -> Unit,
) {
    val labels = roomLabelsOf(
        platformKey = group.platformKey,
        roomId = group.roomId,
        displayName = null,
        directory = directory,
    )
    val platform = PlatformId.fromKey(group.platformKey)
    val latestSession = remember(group) { group.sessions.maxByOrNull { it.startedAtMillis } }
    val latestHasDanmaku by produceState(initialValue = false, key1 = latestSession?.dir?.absolutePath) {
        value = withContext(Dispatchers.IO) {
            val dir = latestSession?.dir ?: return@withContext false
            File(dir, "danmaku.jsonl").exists() || RecordingStorage.danmakuAssIn(dir).exists()
        }
    }

    val rowInteraction = remember { MutableInteractionSource() }
    val rowHovered by rowInteraction.collectIsHoveredAsState()
    val rowBorderColor by animateColorAsState(
        targetValue = when {
            isLive -> AppleColors.SystemRed.copy(alpha = if (rowHovered) 0.8f else 0.6f)
            rowHovered -> AppleColors.HairlineBorderLight
            else -> AppleColors.HairlineBorder
        },
        animationSpec = tween(140),
        label = "room_row_border",
    )

    ContextMenuArea(
        items = {
            listOfNotNull(
                ContextMenuItem("查看该主播录播") { onClick() },
                if (latestHasDanmaku) ContextMenuItem("检视最新场次弹幕波形") { onInspectLatestDanmaku() } else null,
            )
        },
    ) {
        Card(
        modifier = Modifier
            .fillMaxWidth()
            .desktopPressScale(rowInteraction, targetScale = 0.99f)
            .border(0.8.dp, rowBorderColor, AppDimens.RadiusCard)
            .pointerHoverIcon(PointerIcon.Hand),
        shape = AppDimens.RadiusCard,
        colors = CardDefaults.cardColors(containerColor = AppleColors.CardBackground),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(interactionSource = rowInteraction, indication = null, role = Role.Button, onClick = onClick)
                .clearAndSetSemantics {
                    val identity = "${labels.main} · ${platform?.displayName ?: group.platformKey} · 房间 ${group.roomId} · ${group.count} 场录播"
                    contentDescription = identity
                    this[androidx.compose.ui.semantics.SemanticsProperties.Text] = listOf(androidx.compose.ui.text.AnnotatedString(identity))
                    role = Role.Button
                    accessibilityClick { onClick(); true }
                }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StreamerAvatar(
                name = labels.main,
                platformKey = group.platformKey,
                roomId = group.roomId,
                size = 46.dp,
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
                                fontSize = 11.sp,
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
                    text = labels.sub,
                    fontSize = 12.sp,
                    color = AppleColors.LabelSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = Format.formatBytes(group.occupiedBytes),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = AppleColors.LabelPrimary,
                    style = TabularNumberStyle,
                    maxLines = 1,
                )
                Text(
                    text = roomGroupRecentLine(group),
                    fontSize = 11.sp,
                    color = AppleColors.LabelTertiary,
                    style = TabularNumberStyle,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = "查看详情",
                tint = AppleColors.LabelTertiary,
                modifier = Modifier.size(18.dp),
            )
        }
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
            DesktopSecondaryButton(
                onClick = onBack,
                contentPadding = PaddingValues(horizontal = 10.dp),
                modifier = Modifier.height(30.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(14.dp), tint = AppleColors.LabelPrimary)
                Spacer(Modifier.width(4.dp))
                Text("返回房间列表", fontSize = 12.sp)
            }
            Spacer(Modifier.width(14.dp))
            StreamerAvatar(
                name = labels.main,
                platformKey = group.platformKey,
                roomId = group.roomId,
                size = 36.dp,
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
    ffmpegPath: String,
    onPlay: (SessionSummary) -> Unit,
    onOpenDetail: (String) -> Unit,
    onInspectDanmaku: (SessionSummary) -> Unit,
    state: LazyGridState,
    viewMode: MediaViewMode,
    modifier: Modifier = Modifier,
) {
    val zone = remember { TimeZone.getDefault() }
    val days = remember(group.sessions) { groupSessionsByDay(group.sessions, zone) }
    // 「今天/昨天」是相对**现在**算的。它不该随重组跳：进这一级的时候取一次就够。
    val now = remember(group.key) { System.currentTimeMillis() }
    // 预览图和时长按场次缓存在这一层：格子滚出屏幕之后 Compose 会丢掉它的状态，
    // 没有这份缓存的话滚回来要重读一遍
    val mediaCache = remember(group.key, ffmpegPath) { mutableStateMapOf<String, SessionMedia>() }
    val thumbnailRetries = remember(group.key) { mutableStateMapOf<String, Int>() }
    val streamers by MonitorHost.streamers.collectAsState()
    val isKeepForever = streamers.any { it.platform.key == group.platformKey && it.roomId == group.roomId && it.keepForever }

    LazyVerticalGrid(
        state = state,
        modifier = modifier,
        columns = if (viewMode == MediaViewMode.List) GridCells.Fixed(1) else GridCells.Adaptive(minSize = 310.dp),
        contentPadding = PaddingValues(end = 10.dp, bottom = 10.dp),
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
                val retry = thumbnailRetries[path] ?: 0
                val media by produceState<SessionMedia?>(
                    initialValue = mediaCache[path], key1 = path, key2 = ffmpegPath, key3 = retry,
                ) {
                    value = null
                    try {
                        value = mediaCache[path] ?: loadSessionMedia(summary, ffmpegPath, retry > 0).also { mediaCache[path] = it }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        value = SessionMedia(null, summary.meta?.durationMillis ?: 0L)
                    }
                }
                Box(
                    modifier = Modifier.animateItem(
                        fadeInSpec = tween(AppMotion.PageEnterMs),
                        placementSpec = AppMotion.PlacementSpring,
                        fadeOutSpec = tween(AppMotion.QuickDurationMs),
                    ),
                ) {
                    SessionGridCard(
                        summary = summary,
                        media = media,
                        directory = directory,
                        isKeepForever = isKeepForever,
                        onPlay = { onPlay(summary) },
                        onOpenDetail = { onOpenDetail(path) },
                        onInspectDanmaku = { onInspectDanmaku(summary) },
                        compact = viewMode == MediaViewMode.List,
                        onRetryThumbnail = {
                            mediaCache.remove(path)
                            thumbnailRetries[path] = retry + 1
                        },
                    )
                }
            }
        }
    }
}

/** 一场录制的预览图与时长。读盘贵，所以按场次缓存。 */
private data class SessionMedia(val thumbnail: File?, val durationMillis: Long, val thumbnailVersion: Long = thumbnail?.lastModified() ?: 0L)

private suspend fun loadSessionMedia(summary: SessionSummary, ffmpegPath: String, forceThumbnail: Boolean = false): SessionMedia = withContext(Dispatchers.IO) {
    val cover = RecordingStorage.coverJpgIn(summary.dir)
    val thumbnail = when {
        !forceThumbnail && cover.exists() && cover.length() > 0L -> cover
        else -> {
            val video = RecordingStorage.bestVideoIn(summary.dir)
                ?: RecordingStorage.segments(summary.dir).firstOrNull()
            if (video != null && FFmpegEngine.extractCover(video, cover, ffmpegBin = ffmpegPath)) cover else null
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
                MediaProbe.probe(video, ffmpegPath).durationMillis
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
    isKeepForever: Boolean = false,
    onPlay: () -> Unit,
    onOpenDetail: () -> Unit,
    onInspectDanmaku: () -> Unit,
    compact: Boolean,
    onRetryThumbnail: () -> Unit,
) {
    val labels = roomLabelsOf(summary, directory)
    val zone = remember { TimeZone.getDefault() }

    var coverBitmap by remember(media) { mutableStateOf<ImageBitmap?>(null) }
    var coverLoading by remember(media) { mutableStateOf(media?.thumbnail != null) }
    LaunchedEffect(media) {
        val file = media?.thumbnail
        coverBitmap = if (file != null) {
            withContext(Dispatchers.IO) { com.liverec.desktop.ui.components.ThumbnailCache.load(file) }
        } else null
        coverLoading = false
    }

    val hasDanmaku by produceState(initialValue = false, key1 = summary.dir.absolutePath) {
        value = withContext(Dispatchers.IO) {
            File(summary.dir, "danmaku.jsonl").exists() || RecordingStorage.danmakuAssIn(summary.dir).exists()
        }
    }

    val cardInteraction = remember { MutableInteractionSource() }
    val cardHovered by cardInteraction.collectIsHoveredAsState()
    val cardBorderColor by animateColorAsState(
        targetValue = if (cardHovered) AppleColors.Accent.copy(alpha = 0.5f) else AppleColors.HairlineBorder,
        animationSpec = tween(140),
        label = "session_card_border",
    )

    ContextMenuArea(
        items = {
            listOfNotNull(
                if (summary.hasVideo) ContextMenuItem("播放该场录播") { onPlay() } else null,
                ContextMenuItem("查看详情与导出") { onOpenDetail() },
                if (hasDanmaku) ContextMenuItem("检视弹幕波形") { onInspectDanmaku() } else null,
            )
        },
    ) {
        if (compact) {
            MediaListItem(labels.main, summary.meta?.roomTitle?.takeIf { it.isNotBlank() } ?: labels.sub,
                "${sessionTimeText(summary.startedAtMillis, zone)} · ${durationBadge(media?.durationMillis ?: 0L)} · ${Format.formatBytes(summary.occupiedBytes)}",
                coverBitmap, media == null || coverLoading, onPlay, onOpenDetail, onRetryThumbnail,
                playable = summary.hasVideo)
        } else Card(
            modifier = Modifier
                .fillMaxWidth()
                .desktopPressScale(cardInteraction, targetScale = 0.985f)
                .clip(AppDimens.RadiusCard)
                .hoverable(cardInteraction)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(interactionSource = cardInteraction, indication = null, onClick = onOpenDetail)
                .border(0.8.dp, cardBorderColor, AppDimens.RadiusCard),
            shape = AppDimens.RadiusCard,
            colors = CardDefaults.cardColors(containerColor = AppleColors.CardBackground),
        ) {
            Column {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .background(AppleColors.SurfaceElevated),
                ) {
                    val bm = coverBitmap
                    if (bm != null) {
                        Image(
                            bitmap = bm,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                        // 仅在有真实封面图时绘制底部渐变遮罩，避免空占位图出现生硬黑带
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .align(Alignment.BottomCenter)
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f)),
                                    ),
                                ),
                        )
                    } else {
                        MediaThumbnailPlaceholder(media == null || coverLoading, onRetryThumbnail, Modifier.fillMaxSize())
                    }

                    // 时长徽标：有图时用半透明黑底白字，无图时用柔和卡片底避免在浅色模式下突兀
                    Text(
                        text = durationBadge(media?.durationMillis ?: 0L),
                        fontSize = 11.sp,
                        color = if (bm != null) Color.White else AppleColors.LabelPrimary,
                        style = TabularNumberStyle,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (bm != null) Color.Black.copy(alpha = 0.6f) else AppleColors.CardBackground)
                            .then(
                                if (bm == null) Modifier.border(0.7.dp, AppleColors.HairlineBorder, RoundedCornerShape(5.dp)) else Modifier,
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )

                    Text(
                        text = "查看详情",
                        fontSize = 11.sp,
                        color = if (bm != null) Color.White else AppleColors.LabelSecondary,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (bm != null) Color.Black.copy(alpha = 0.56f) else AppleColors.CardBackground)
                            .then(
                                if (bm == null) Modifier.border(0.7.dp, AppleColors.HairlineBorder, RoundedCornerShape(5.dp)) else Modifier,
                            )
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
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = cardHovered,
                        enter = fadeIn(tween(AppMotion.QuickDurationMs)),
                        exit = fadeOut(tween(AppMotion.QuickDurationMs)),
                        modifier = Modifier.align(Alignment.Center),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.56f))
                                .border(1.dp, Color.White.copy(alpha = 0.3f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = "查看详情与导出",
                                tint = Color.White,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                }

                Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = labels.main,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                            color = AppleColors.LabelPrimary,
                        )
                        Text(
                            text = sessionTimeText(summary.startedAtMillis, zone),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = AppleColors.LabelSecondary,
                            maxLines = 1,
                            style = TabularNumberStyle,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(AppleColors.SurfaceElevated)
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                    Text(
                        text = summary.meta?.roomTitle?.takeIf { it.isNotBlank() } ?: labels.sub,
                        fontSize = 11.5.sp,
                        color = AppleColors.LabelSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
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
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        color = Color.White,
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(background)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** 时长徽标。读不出来时**不写 `0:00`**（那是句假话），也不留空。 */
private fun durationBadge(durationMillis: Long): String =
    if (durationMillis > 0L) Format.formatClock(durationMillis) else "时长未知"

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
    onDelete: () -> Unit,
) {
    var subtitleOpen by remember { mutableStateOf(false) }
    if (subtitleOpen) com.liverec.desktop.ui.components.SubtitleDialog(
        playbackRequestOf(summary).files, summary.dir, onDismiss = { subtitleOpen = false })
    var highlightsOpen by remember { mutableStateOf(false) }
    if (highlightsOpen) {
        com.liverec.desktop.ui.components.HighlightAnalysisDialog(
            playbackRequestOf(summary).files, summary.dir, onDismiss = { highlightsOpen = false })
    }
    val labels = roomLabelsOf(summary, directory)
    val platform = PlatformId.fromKey(summary.platformKey) ?: PlatformId.BILIBILI
    val streamers by MonitorHost.streamers.collectAsState()
    val hasDanmaku by produceState(initialValue = false, key1 = summary.dir.absolutePath) {
        value = withContext(Dispatchers.IO) {
            File(summary.dir, "danmaku.jsonl").exists() || RecordingStorage.danmakuAssIn(summary.dir).exists()
        }
    }
    val existingClips by produceState(initialValue = emptyList<File>(), key1 = summary.dir.absolutePath) {
        value = withContext(Dispatchers.IO) {
            RecordingStorage.clipsIn(summary.dir)
        }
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

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                DetailRow("开始时间", Format.formatTimestamp(summary.startedAtMillis))
                DetailRow("分段数", "${summary.segmentCount} 个")
                DetailRow("录制大小", Format.formatBytes(summary.totalBytes))
                DetailRow("目录占用", Format.formatBytes(summary.occupiedBytes))
                val isKeepForever = streamers.any {
                    it.platform.key == summary.platformKey && it.roomId == summary.roomId && it.keepForever
                }
                if (isKeepForever) {
                    DetailRow("自动清理保护", "永久保留（豁免容量与时长自动清理）")
                }
                if (summary.hasMp4) DetailRow("MP4", Format.formatBytes(summary.mp4Bytes))
                if (summary.hasMkv) DetailRow("MKV 软字幕", Format.formatBytes(summary.mkvBytes))
                if (summary.hasDanmakuMp4) DetailRow("硬压制 MP4", Format.formatBytes(summary.danmakuMp4Bytes))
                if (existingClips.isNotEmpty()) DetailRow("高光切片", "${existingClips.size} 个")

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

                    if (hasDanmaku) DetailAction("检视弹幕", Icons.Default.Timeline, onInspectDanmaku)
                    DetailAction("无损转 MP4", Icons.Default.Movie, onRemuxMp4)
                    DetailAction("MKV 软字幕", Icons.Default.Subtitles, onRemuxMkv)
                    DetailAction("弹幕硬压制", Icons.Default.LocalFireDepartment, onBurnDanmaku)
                    DetailAction("语音字幕", Icons.Default.Subtitles, { subtitleOpen = true })
                    LibraryAiHighlightsAction { highlightsOpen = true }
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
    DesktopSecondaryButton(
        onClick = onClick,
        enabled = enabled,
        danger = danger,
        contentPadding = PaddingValues(horizontal = 10.dp),
        modifier = Modifier.height(32.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(13.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(label, fontSize = 11.5.sp)
    }
}

@Composable
internal fun LibraryAiHighlightsAction(onClick: () -> Unit) {
    val availability = com.liverec.desktop.analysis.AiHighlightsAvailability
    DetailAction(availability.actionLabel, Icons.Default.AutoAwesome,
        { if (availability.enabled) onClick() }, enabled = availability.enabled)
}
