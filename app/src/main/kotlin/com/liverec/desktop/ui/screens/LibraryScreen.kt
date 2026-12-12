package com.liverec.desktop.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick as accessibilityClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.data.MarkerMutationResult
import com.liverec.desktop.data.MarkerSource
import com.liverec.desktop.data.PlaybackHistoryStore
import com.liverec.desktop.data.SessionMarker
import com.liverec.desktop.data.SessionMarkerStore
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.danmaku.GiftMarkers
import com.liverec.desktop.danmaku.isGiftBannerEvent
import com.liverec.desktop.danmaku.isScrollingDanmaku
import com.liverec.desktop.editing.EditingExportController
import com.liverec.desktop.export.MediaPathLeases
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.player.PlaybackMarkerTarget
import com.liverec.desktop.postprocess.ConversionController
import com.liverec.desktop.postprocess.ConvertPhase
import com.liverec.desktop.postprocess.ConvertMode
import com.liverec.desktop.postprocess.DanmakuBurnOptions
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.postprocess.MediaTimelineSpan
import com.liverec.desktop.postprocess.SessionMediaTimeline
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.recorder.SessionSummary
import com.liverec.desktop.translate.SubtitleService
import com.liverec.desktop.ui.*
import com.liverec.desktop.ui.components.AppFeedbackToastHost
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppSearchField
import com.liverec.desktop.ui.components.AppToastHost
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.AvatarPaletteCache
import com.liverec.desktop.ui.components.CardDragGripBadge
import com.liverec.desktop.ui.components.DanmakuInspectorDialog
import com.liverec.desktop.ui.components.DesktopConfirmDialog
import com.liverec.desktop.ui.components.DesktopEmptyState
import com.liverec.desktop.ui.components.DesktopFeedbackTone
import com.liverec.desktop.ui.components.DesktopFilterPill
import com.liverec.desktop.ui.components.DesktopGhostButton
import com.liverec.desktop.ui.components.DesktopPageHeader
import com.liverec.desktop.ui.components.DesktopPrimaryButton
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.DesktopTonalButton
import com.liverec.desktop.ui.components.DesktopTopBar
import com.liverec.desktop.ui.components.DraggableCardGrid
import com.liverec.desktop.ui.components.FeedbackMessage
import com.liverec.desktop.ui.components.LocalIsWindowResizing
import com.liverec.desktop.ui.components.MediaListItem
import com.liverec.desktop.ui.components.MediaLoadPanel
import com.liverec.desktop.ui.components.MediaThumbnailPlaceholder
import com.liverec.desktop.ui.components.MediaViewSelector
import com.liverec.desktop.ui.components.PassAvatarBleed
import com.liverec.desktop.ui.components.PlatformBadge
import com.liverec.desktop.ui.components.PlatformBrandMotif
import com.liverec.desktop.ui.components.StatusBadgePill
import com.liverec.desktop.ui.components.StreamerAvatar
import com.liverec.desktop.ui.components.StudioSummary
import com.liverec.desktop.ui.components.SubtitleDialog
import com.liverec.desktop.ui.components.ThumbnailCache
import com.liverec.desktop.ui.components.VideoDurationBadge
import com.liverec.desktop.ui.components.appleCardSurface
import com.liverec.desktop.ui.components.applyVisibleSubsetOrder
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.ui.components.desktopSmoothWheelScroll
import com.liverec.desktop.ui.components.isDrillForwardTransition
import com.liverec.desktop.ui.components.rememberStreamerAvatarVisual
import com.liverec.desktop.ui.player.PlaybackRequest
import com.liverec.desktop.ui.player.VideoPropertiesDialog
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.PlatformBrand
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.jetbrains.skia.FilterBlurMode
import org.jetbrains.skia.MaskFilter
import org.jetbrains.skia.Paint as SkiaPaint
import org.jetbrains.skia.RRect
import java.io.File
import java.io.IOException
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

private val libraryMediaLoadSemaphore = Semaphore(3)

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
fun LibraryScreen(
    onRequestPlay: (PlaybackRequest) -> Unit = {},
    targetRoomKey: String? = null,
    targetRoomNonce: Int = 0,
    onTargetRoomConsumed: () -> Unit = {},
) {
    val coroutineScope = rememberCoroutineScope()
    val reloadMutex = remember { Mutex() }
    var refreshTrigger by remember { mutableIntStateOf(0) }
    val initialRootKey = remember { RecordingStorage.root().absolutePath }
    val storageRevision by RecordingStorage.revision.collectAsState()
    val cachedSessions = remember(initialRootKey) { MediaScreenCache.librarySessionsByRoot[initialRootKey] }
    var sessions by remember { mutableStateOf(cachedSessions.orEmpty()) }
    var loaded by remember { mutableStateOf(cachedSessions != null) }
    var scanning by remember { mutableStateOf(false) }
    var scanError by remember { mutableStateOf<Throwable?>(null) }
    var viewMode by remember { mutableStateOf(MediaViewMode.Grid) }

    // 第一级选中的平台（null = 全部）与打开的房间。
    // 存 key 而不是 `RoomGroup` 对象：重新扫盘会造出全新的一批对象，
    // 存对象的话第二级会永远停在进房那一刻的快照上
    var selectedPlatformKey by remember { mutableStateOf<String?>(null) }
    var openRoomKey by remember { mutableStateOf<String?>(null) }
    var pendingTargetRoomKey by remember { mutableStateOf<String?>(null) }

    // 两级列表的滚动位置。第一级是主播两列卡片网格，
    // 第二级是房间里的按天分组录播网格（均使用 LazyVerticalGrid）。
    // 存在这一层而不是各自的子 composable 里：两级会互相切换，
    // 放在子组件里的话切走一次就重置了。
    val roomGridState = rememberLazyGridState()
    val sessionGridState = rememberLazyGridState()

    var searchQuery by remember { mutableStateOf("") }
    var sessionToDelete by remember { mutableStateOf<SessionSummary?>(null) }
    var burnOptionsDialog by remember { mutableStateOf<BurnDanmakuDialogState?>(null) }
    var inspectingDanmakuSession by remember { mutableStateOf<SessionSummary?>(null) }
    var propertiesDialogTarget by remember { mutableStateOf<Pair<SessionSummary, List<File>>?>(null) }
    var subtitleDialogTarget by remember { mutableStateOf<Pair<SessionSummary, List<File>>?>(null) }
    var detailPath by remember { mutableStateOf<String?>(null) }
    var snackbarMessage by remember { mutableStateOf<String?>(null) }

    fun openPropertiesAsync(summary: SessionSummary) {
        coroutineScope.launch {
            val files = withContext(Dispatchers.IO) { playbackRequestOf(summary).files }
            propertiesDialogTarget = summary to files
        }
    }

    fun openSubtitlesAsync(summary: SessionSummary) {
        coroutineScope.launch {
            val files = withContext(Dispatchers.IO) { playbackRequestOf(summary).files }
            subtitleDialogTarget = summary to files
        }
    }

    fun deleteBlockReasonFor(dir: File): String? = sessionDeleteBlockReason(
        sessionDir = dir,
        activeRecordingPaths = RecordingController.activeSessionPaths(),
        activeConvertDirs = ConversionController.tasks.value
            .filter { it.phase == ConvertPhase.QUEUED || it.phase == ConvertPhase.RUNNING }
            .map { it.sessionDir }
            .toSet(),
        subtitleBusy = SubtitleService.queue.isBusy(dir),
    ) ?: if (EditingExportController.isSessionBusy(dir)) "该场次正在用于导出，请先取消导出任务" else null

    fun requestDeleteSession(summary: SessionSummary) {
        coroutineScope.launch {
            val blocked = withContext(Dispatchers.IO) {
                try {
                    deleteBlockReasonFor(summary.dir)
                } catch (failure: IOException) {
                    AppLog.w("LibraryScreen", "无法检查录制场次占用：${summary.dir.name}", failure)
                    "无法检查该场次的占用，请检查录制目录权限后重试"
                }
            }
            if (blocked != null) {
                snackbarMessage = blocked
            } else {
                sessionToDelete = summary
            }
        }
    }

    fun requestBurnOptions(summary: SessionSummary) {
        coroutineScope.launch {
            val counts = withContext(Dispatchers.IO) {
                val platform = SessionMetaStore.read(summary.dir)?.platform
                val items = DanmakuStore.read(summary.dir)
                BurnDanmakuLayerCounts(
                    normal = items.count { it.isScrollingDanmaku(platform) },
                    gifts = items.count { it.kind != DanmakuKind.SUPER_CHAT && it.isGiftBannerEvent(platform) },
                    superChat = items.count { it.kind == DanmakuKind.SUPER_CHAT },
                )
            }
            burnOptionsDialog = BurnDanmakuDialogState(summary, counts)
        }
    }

    val directory by RoomDirectory.entries.collectAsState()
    // 派生活跃录制房间键集合并去重，避免后台录制字节/时长更新每秒触发整页媒体库重组
    val activeSessionKeys by remember {
        RecordingController.sessions
            .map { list -> list.mapTo(HashSet(list.size)) { it.key } as Set<String> }
            .distinctUntilChanged()
    }.collectAsState(initial = emptySet())
    val markerRevision by SessionMarkerStore.revision.collectAsState()
    val config by MonitorHost.store.config.collectAsState()
    val ffmpegPath by produceState(initialValue = config.ffmpegPath, key1 = config.ffmpegPath) {
        value = withContext(Dispatchers.IO) { FFmpegEngine.resolveFfmpegPath(config.ffmpegPath) }
    }

    suspend fun reload(force: Boolean = false) {
        val acquired = if (force) {
            reloadMutex.lock()
            true
        } else {
            reloadMutex.tryLock()
        }
        if (!acquired) return

        val targetRoomAtStart = pendingTargetRoomKey
        var scanFinished = false
        scanning = true
        scanError = null
        try {
            val fresh = withContext(Dispatchers.IO) {
                val root = RecordingStorage.root()
                requireReadableMediaDirectory(root)
                val list = RecordingStorage.sessions()
                MediaScreenCache.librarySessionsByRoot[root.absolutePath] = list
                list
            }
            sessions = fresh
            loaded = true
            scanFinished = true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            scanError = failure
            scanFinished = true
        } finally {
            if (scanFinished && targetRoomAtStart != null && pendingTargetRoomKey == targetRoomAtStart) {
                pendingTargetRoomKey = null
            }
            scanning = false
            reloadMutex.unlock()
        }
    }

    LaunchedEffect(targetRoomKey, targetRoomNonce) {
        val target = targetRoomKey?.takeIf { targetRoomNonce > 0 } ?: return@LaunchedEffect
        selectedPlatformKey = null
        searchQuery = ""
        pendingTargetRoomKey = target
        openRoomKey = target
        refreshTrigger++
        onTargetRoomConsumed()
    }

    LaunchedEffect(refreshTrigger, storageRevision) { reload(force = true) }

    // 仅在有活跃录制流时温和轮询（15秒一次），无录制时不频繁扫盘，彻底消除卡顿
    LaunchedEffect(activeSessionKeys.isNotEmpty()) {
        if (activeSessionKeys.isNotEmpty()) {
            while (true) {
                kotlinx.coroutines.delay(15_000)
                reload()
            }
        }
    }

    val totalOccupiedBytes = remember(sessions) { sessions.sumOf { it.occupiedBytes } }
    val keepForeverRoomKeys by remember {
        MonitorHost.streamers
            .map { list ->
                list.asSequence()
                    .filter { it.keepForever }
                    .mapTo(HashSet()) { "${it.platform.key}:${it.roomId}" } as Set<String>
            }
            .distinctUntilChanged()
    }.collectAsState(initial = emptySet())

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
    val rawGroups = remember(visibleSessions) { groupSessions(visibleSessions) }
    val rawAllGroups = remember(sessions) { groupSessions(sessions) }
    val groups = remember(rawGroups, config.libraryRoomOrder) {
        applyRoomGroupOrder(rawGroups, config.libraryRoomOrder)
    }
    val allGroups = remember(rawAllGroups, config.libraryRoomOrder) {
        applyRoomGroupOrder(rawAllGroups, config.libraryRoomOrder)
    }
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
    LaunchedEffect(openRoomKey, allGroups, loaded, scanError, scanning, pendingTargetRoomKey) {
        if (pendingTargetRoomKey == null) {
            val resolvedKey = resolveOpenRoomKey(openRoomKey, allGroups, loaded && scanError == null && !scanning)
            if (resolvedKey != openRoomKey) openRoomKey = resolvedKey
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier.fillMaxSize(),
    ) {
        // ---------------- 顶部操作栏 ----------------
        DesktopTopBar(
            title = "录播媒体库",
            subtitle = "${roomCountTotal(sessions)} 位主播 · ${sessions.size} 场 · ${Format.formatBytes(totalOccupiedBytes)}" +
                if (scanning) " · 刷新中" else "",
            actions = {
                DesktopGhostButton(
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
                DesktopGhostButton(
                    onClick = { coroutineScope.launch(Dispatchers.IO) { DesktopUtils.openDirectory(RecordingStorage.root()) } },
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
            },
        )

        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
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
                    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        val columns = if (maxWidth >= 560.dp) 2 else 1
                        val isDark = AppleColors.isDark
                        val fallbackBorderAccent = AppleColors.Accent
                        DraggableCardGrid(
                            items = groups,
                            key = { it.key },
                            columns = columns,
                            gridState = roomGridState,
                            contentType = { "room_group_card" },
                            dragEnabled = groups.size > 1,
                            itemBorderColor = { g ->
                                PlatformId.fromKey(g.platformKey)?.let { PlatformBrand.accentBarOf(it, isDark) }
                                    ?: fallbackBorderAccent
                            },
                            onReorderCommit = { reorderedVisibleKeys ->
                                val nextOrder = applyVisibleSubsetOrder(
                                    allIds = allGroups.map { it.key },
                                    reorderedVisibleIds = reorderedVisibleKeys,
                                )
                                MonitorHost.store.updateConfig { it.copy(libraryRoomOrder = nextOrder) }
                            },
                            modifier = Modifier.fillMaxSize(),
                        ) { g, isPlaceholder, isDragOverlay, dragActive ->
                            val roomPairKey = "${g.platformKey}:${g.roomId}"
                            val isLive = g.key in activeSessionKeys || roomPairKey in activeSessionKeys
                            val isKeepForever = roomPairKey in keepForeverRoomKeys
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
                                isDragOverlay = isDragOverlay,
                                suppressHover = dragActive || isPlaceholder,
                                showDragHint = groups.size > 1,
                                canResetOrder = config.libraryRoomOrder.isNotEmpty(),
                                onResetOrder = {
                                    MonitorHost.store.updateConfig { it.copy(libraryRoomOrder = emptyList()) }
                                },
                            )
                        }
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
                                markerRevision = markerRevision,
                                isKeepForever = "${group.platformKey}:${group.roomId}" in keepForeverRoomKeys,
                                onPlay = { summary ->
                                    coroutineScope.launch {
                                        val req = withContext(Dispatchers.IO) { playbackRequestOf(summary) }
                                        onRequestPlay(req)
                                    }
                                },
                                onPlayAt = { summary, marker ->
                                    coroutineScope.launch {
                                        val req = withContext(Dispatchers.IO) { playbackRequestOf(summary, marker) }
                                        onRequestPlay(req)
                                    }
                                },
                                onOpenDetail = { detailPath = it },
                                onInspectDanmaku = { inspectingDanmakuSession = it },
                                onOpenProperties = { openPropertiesAsync(it) },
                                onOpenSubtitles = { openSubtitlesAsync(it) },
                                onOpenExternal = { summary ->
                                    coroutineScope.launch {
                                        val launched = withContext(Dispatchers.IO) {
                                            val video = RecordingStorage.bestVideoIn(summary.dir)
                                                ?: RecordingStorage.segments(summary.dir).firstOrNull()
                                                ?: return@withContext false
                                            val ass = RecordingStorage.danmakuAssIn(summary.dir).takeIf { it.isFile }
                                            DesktopUtils.playVideoWithDanmaku(
                                                videoFile = video,
                                                assFile = externalPlayerAssFor(video, ass),
                                                customPlayerPath = config.customPlayerPath,
                                                autoLoadDanmaku = config.autoLoadDanmaku,
                                            )
                                            true
                                        }
                                        if (!launched) snackbarMessage = "未找到可播放的视频文件"
                                    }
                                },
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
    }

    // ---------------- 弹层 ----------------
    detailPath?.let { path ->
        val target = sessions.firstOrNull { it.dir.absolutePath == path }
        if (target != null) {
            val isTargetKeepForever = "${target.platformKey}:${target.roomId}" in keepForeverRoomKeys
            SessionDetailSheet(
                summary = target,
                directory = directory,
                isKeepForever = isTargetKeepForever,
                onDismiss = { detailPath = null },
                onPlay = {
                    coroutineScope.launch {
                        val req = withContext(Dispatchers.IO) { playbackRequestOf(target) }
                        detailPath = null
                        onRequestPlay(req)
                    }
                },
                onPlayAt = { marker ->
                    coroutineScope.launch {
                        val req = withContext(Dispatchers.IO) { playbackRequestOf(target, marker) }
                        detailPath = null
                        onRequestPlay(req)
                    }
                },
                onOpenFolder = { coroutineScope.launch(Dispatchers.IO) { DesktopUtils.openDirectory(target.dir) } },
                onInspectDanmaku = { inspectingDanmakuSession = target },
                onOpenClipDialog = {
                    coroutineScope.launch {
                        val req = withContext(Dispatchers.IO) { playbackRequestOf(target, isClipping = true) }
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
                onBurnDanmaku = { requestBurnOptions(target) },
                onOpenProperties = { openPropertiesAsync(target) },
                onOpenExternal = {
                    coroutineScope.launch {
                        val launched = withContext(Dispatchers.IO) {
                            val video = RecordingStorage.bestVideoIn(target.dir)
                                ?: RecordingStorage.segments(target.dir).firstOrNull()
                                ?: return@withContext false
                            val ass = RecordingStorage.danmakuAssIn(target.dir).takeIf { it.isFile }
                            DesktopUtils.playVideoWithDanmaku(
                                videoFile = video,
                                assFile = externalPlayerAssFor(video, ass),
                                customPlayerPath = config.customPlayerPath,
                                autoLoadDanmaku = config.autoLoadDanmaku,
                            )
                            true
                        }
                        if (!launched) snackbarMessage = "未找到可播放的视频文件"
                    }
                },
                onDelete = {
                    detailPath = null
                    requestDeleteSession(target)
                },
            )
        }
    }

    inspectingDanmakuSession?.let { session ->
        DanmakuInspectorDialog(
            sessionDir = session.dir,
            onDismissRequest = { inspectingDanmakuSession = null },
            onLocateAt = { sourceAtMillis ->
                coroutineScope.launch {
                    val request = withContext(Dispatchers.IO) {
                        val playback = playbackRequestOf(session)
                        val timing = resolveInspectorPlaybackTiming(
                            primaryFile = playback.files.firstOrNull(),
                            sourceFocusMs = sourceAtMillis,
                            fallbackDurationMs = session.meta?.videoDurationMillis ?: 0L,
                        )
                        playback.copy(startAtMillis = timing.focusMillis)
                    }
                    onRequestPlay(request)
                }
            },
            onClipGiftRange = { sourceStartMs, sourceEndMs, sourceFocusMs ->
                coroutineScope.launch {
                    val request = withContext(Dispatchers.IO) {
                        val playback = playbackRequestOf(session, isClipping = true)
                        val timing = resolveInspectorPlaybackTiming(
                            primaryFile = playback.files.firstOrNull(),
                            sourceFocusMs = sourceFocusMs,
                            sourceStartMs = sourceStartMs,
                            sourceEndMs = sourceEndMs,
                            fallbackDurationMs = session.meta?.videoDurationMillis ?: 0L,
                        )
                        playback.copy(
                            startAtMillis = timing.focusMillis,
                            initialClipStartMs = timing.clipStartMillis,
                            initialClipEndMs = timing.clipEndMillis,
                        )
                    }
                    onRequestPlay(request)
                }
            },
        )
    }

    burnOptionsDialog?.let { state ->
        BurnDanmakuOptionsDialog(
            counts = state.counts,
            onDismiss = { burnOptionsDialog = null },
            onStart = { options ->
                ConversionController.enqueue(
                    state.summary.dir,
                    ConvertMode.BURN_DANMAKU,
                    burnOptions = options,
                )
                burnOptionsDialog = null
                snackbarMessage = "已加入弹幕硬压制转码队列"
            },
        )
    }

    propertiesDialogTarget?.let { (session, files) ->
        val labels = roomLabelsOf(session, directory)
        VideoPropertiesDialog(
            title = labels.main,
            files = files,
            sessionDir = session.dir,
            ffmpegPath = ffmpegPath,
            onDismiss = { propertiesDialogTarget = null },
        )
    }

    subtitleDialogTarget?.let { (session, files) ->
        SubtitleDialog(
            files = files,
            sessionDir = session.dir,
            onDismiss = { subtitleDialogTarget = null },
            onChanged = { refreshTrigger++ },
        )
    }

    sessionToDelete?.let { summary ->
        DesktopConfirmDialog(
            onDismissRequest = { sessionToDelete = null },
            title = "确认删除录播文件",
            message = "确定要彻底删除该场录制文件吗？\n\n目录：${summary.dir.name}\n占用容量：${Format.formatBytes(summary.occupiedBytes)}\n\n此操作将删除所有分段 FLV、MP4、弹幕字幕文件，无法撤销。",
            confirmText = "彻底删除",
            danger = true,
            onConfirm = {
                sessionToDelete = null
                coroutineScope.launch {
                    val blocked = withContext(Dispatchers.IO) {
                        deleteSessionWithLease(summary.dir) { deleteBlockReasonFor(summary.dir) }
                    }
                    if (blocked == null) refreshTrigger++ else snackbarMessage = blocked
                }
            },
        )
    }

    AppToastHost(
        message = snackbarMessage,
        onDismiss = { snackbarMessage = null },
        modifier = Modifier.align(Alignment.BottomCenter),
    )
    }
}

/** 标签保留原录制时间供播放器映射；切片优先选择未烧录弹幕的源。 */
internal fun playbackRequestOf(
    summary: SessionSummary,
    marker: SessionMarker? = null,
    isClipping: Boolean = false,
    focusAtMillis: Long? = null,
    clipStartMs: Long? = null,
    clipEndMs: Long? = null,
): PlaybackRequest {
    val best = RecordingStorage.bestVideoIn(summary.dir)
    val files = if (isClipping) {
        RecordingStorage.cleanVideoIn(summary.dir)?.let(::listOf)
            ?: RecordingStorage.segments(summary.dir).ifEmpty { listOfNotNull(best) }
    } else {
        if (best != null && best.extension.lowercase() in setOf("mp4", "mkv")) {
            listOf(best)
        } else {
            RecordingStorage.segments(summary.dir).ifEmpty { listOfNotNull(best) }
        }
    }
    val startAt = if (marker == null) {
        PlaybackHistoryStore.get(summary.dir)
            ?.takeIf { !it.isFinished && it.positionMs > 5_000L }?.positionMs ?: 0L
    } else {
        0L
    }
    return PlaybackRequest(
        files = files,
        sessionDir = summary.dir,
        title = summary.meta?.label ?: summary.roomId,
        subtitle = summary.platformKey,
        startAtMillis = focusAtMillis ?: startAt,
        initialMarker = marker?.let { PlaybackMarkerTarget(it.id, it.positionMillis) },
        isClipping = isClipping,
        initialClipStartMs = clipStartMs,
        initialClipEndMs = clipEndMs,
        sourceAlreadyBurned = files.any(RecordingStorage::isBurnedVideo),
    )
}

/** 不给已压入视频像素的成片重复挂载外部 ASS。 */
internal fun externalPlayerAssFor(video: File, candidateAss: File?): File? =
    if (RecordingStorage.isBurnedVideo(video)) null else candidateAss

internal data class InspectorPlaybackTiming(
    val focusMillis: Long,
    val clipStartMillis: Long?,
    val clipEndMillis: Long?,
    val durationMillis: Long,
)

/**
 * 将弹幕检视器返回的场次源时间映射到本次播放目标的媒体时间。
 * 没有有效 sidecar 时保留传入坐标，由原有播放器逻辑负责处理。
 */
internal fun resolveInspectorPlaybackTiming(
    primaryFile: File?,
    sourceFocusMs: Long,
    sourceStartMs: Long? = null,
    sourceEndMs: Long? = null,
    fallbackDurationMs: Long = 0L,
): InspectorPlaybackTiming {
    val unchanged = InspectorPlaybackTiming(
        focusMillis = sourceFocusMs,
        clipStartMillis = sourceStartMs,
        clipEndMillis = sourceEndMs,
        durationMillis = fallbackDurationMs.coerceAtLeast(0L),
    )
    val timeline = primaryFile?.let(SessionMediaTimeline::read) ?: return unchanged
    val spans = timeline.spans
        .filter { it.sourceDurationMillis > 0L && it.mediaDurationMillis > 0L }
        .sortedBy { it.sourceStartMillis }
    if (spans.isEmpty()) return unchanged

    val duration = timeline.mediaEndMillis.coerceAtLeast(0L)
    val mappedFocus = mapInspectorSourceTimeToMedia(sourceFocusMs, spans).coerceIn(0L, duration)
    val mappedStart = sourceStartMs?.let { mapInspectorSourceTimeToMedia(it, spans).coerceIn(0L, duration) }
    val mappedEnd = sourceEndMs?.let { mapInspectorSourceTimeToMedia(it, spans).coerceIn(0L, duration) }

    if (sourceStartMs != null && sourceEndMs != null) {
        val (safeStart, safeEnd) = GiftMarkers.clampClipRange(
            centerStartMs = mappedStart ?: mappedFocus,
            centerEndMs = mappedEnd ?: mappedFocus,
            durationMillis = duration,
            preRollMs = 0L,
            postRollMs = 0L,
        )
        return InspectorPlaybackTiming(mappedFocus, safeStart, safeEnd, duration)
    }
    return InspectorPlaybackTiming(mappedFocus, mappedStart, mappedEnd, duration)
}

/** 与 SessionMediaTimeline.mapDanmakuToMedia 使用相同的线性位移公式；空洞取最近保留段边界。 */
private fun mapInspectorSourceTimeToMedia(
    sourceMillis: Long,
    orderedSpans: List<MediaTimelineSpan>,
): Long {
    val source = sourceMillis.coerceAtLeast(0L)
    val containing = orderedSpans.firstOrNull {
        source >= it.sourceStartMillis && source < it.sourceEndMillis
    }
    if (containing != null) {
        return (containing.mediaStartMillis + (source - containing.sourceStartMillis))
            .coerceAtMost(containing.mediaEndMillis)
    }

    val before = orderedSpans.lastOrNull { source >= it.sourceEndMillis }
    val after = orderedSpans.firstOrNull { source < it.sourceStartMillis }
    return when {
        before == null -> after?.mediaStartMillis ?: 0L
        after == null -> before.mediaEndMillis
        source - before.sourceEndMillis <= after.sourceStartMillis - source -> before.mediaEndMillis
        else -> after.mediaStartMillis
    }
}

private data class BurnDanmakuLayerCounts(
    val normal: Int,
    val gifts: Int,
    val superChat: Int,
)

private data class BurnDanmakuDialogState(
    val summary: SessionSummary,
    val counts: BurnDanmakuLayerCounts,
)

@Composable
private fun BurnDanmakuOptionsDialog(
    counts: BurnDanmakuLayerCounts,
    onDismiss: () -> Unit,
    onStart: (DanmakuBurnOptions) -> Unit,
) {
    var includeNormal by remember(counts) { mutableStateOf(counts.normal > 0) }
    var includeGiftBanners by remember(counts) { mutableStateOf(counts.gifts > 0) }
    var includeSuperChat by remember(counts) { mutableStateOf(counts.superChat > 0) }
    val canStart = (includeNormal && counts.normal > 0) ||
        (includeGiftBanners && counts.gifts > 0) ||
        (includeSuperChat && counts.superChat > 0)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择弹幕压制图层", color = AppleColors.LabelPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("选择要烧录进整场视频的内容。仅本场存在的图层可选。", color = AppleColors.LabelSecondary)
                BurnDanmakuOptionRow("普通滚动弹幕（含 B站表情包）", counts.normal, includeNormal, { includeNormal = it })
                BurnDanmakuOptionRow("礼物与大航海横幅（右下角渐变横幅，含静态图标）", counts.gifts, includeGiftBanners, { includeGiftBanners = it })
                BurnDanmakuOptionRow("醒目留言 SC（左下角渐变卡片）", counts.superChat, includeSuperChat, { includeSuperChat = it })
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onStart(DanmakuBurnOptions(includeNormal, includeGiftBanners, includeSuperChat))
                },
                enabled = canStart,
                colors = ButtonDefaults.buttonColors(containerColor = AppleColors.Accent),
                shape = AppDimens.RadiusControl,
            ) { Text("开始压制") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = AppleColors.LabelSecondary) }
        },
        containerColor = AppleColors.CardBackground,
    )
}

@Composable
private fun BurnDanmakuOptionRow(
    label: String,
    count: Int,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val available = count > 0
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange, enabled = available)
        Text(
            text = "$label（$count 条）",
            color = if (available) AppleColors.LabelPrimary else AppleColors.LabelTertiary,
            fontSize = 12.sp,
        )
    }
}

internal val LibraryRoomCardHeight = 148.dp
private val LibraryRoomCardShape = RoundedCornerShape(18.dp)

/**
 * 第一级的主播融合通票双列卡（与监控页统一设计语言）。点了进第二级。
 */
@Composable
internal fun RoomGroupRow(
    group: RoomGroup,
    directory: Map<String, RoomDirectory.Entry>,
    isLive: Boolean,
    isKeepForever: Boolean = false,
    onClick: () -> Unit,
    onInspectLatestDanmaku: () -> Unit,
    modifier: Modifier = Modifier,
    allowMotion: Boolean = true,
    allowDiskAvatarLookup: Boolean = true,
    previewBitmap: ImageBitmap? = null,
    isDragOverlay: Boolean = false,
    suppressHover: Boolean = false,
    showDragHint: Boolean = false,
    canResetOrder: Boolean = false,
    onResetOrder: () -> Unit = {},
) {
    val labels = roomLabelsOf(
        platformKey = group.platformKey,
        roomId = group.roomId,
        displayName = null,
        directory = directory,
    )
    val platformOrNull = PlatformId.fromKey(group.platformKey)
    val entry = directory[group.key] ?: directory["${group.platformKey}:${group.roomId}"]
    val isDark = AppleColors.isDark
    val platformAccent = platformOrNull?.let { PlatformBrand.accentBarOf(it, isDark) } ?: AppleColors.Accent
    val platformSecondary = platformOrNull?.let { PlatformBrand.secondaryAccentOf(it, isDark) }
    val platformWord = platformOrNull?.let { PlatformBrand.brandWordOf(it) } ?: group.platformKey.uppercase()

    val latestSession = remember(group) { group.sessions.maxByOrNull { it.startedAtMillis } }
    val latestTitle = latestSession?.meta?.roomTitle?.takeIf { it.isNotBlank() && it != labels.main }
    val latestHasDanmaku by produceState(initialValue = false, key1 = latestSession?.dir?.absolutePath) {
        value = withContext(Dispatchers.IO) {
            val dir = latestSession?.dir ?: return@withContext false
            File(dir, "danmaku.jsonl").exists() || RecordingStorage.danmakuAssIn(dir).exists()
        }
    }

    val avatarUrl = entry?.avatarUrl?.takeIf { it.isNotBlank() && !entry.isStale(System.currentTimeMillis()) }
    val baseVisual = rememberStreamerAvatarVisual(
        name = labels.main,
        platformKey = group.platformKey,
        roomId = group.roomId,
        avatarUrl = avatarUrl,
        allowDiskLookup = allowDiskAvatarLookup && previewBitmap == null,
    )
    val avatarVisual = remember(baseVisual, previewBitmap, group.key) {
        if (previewBitmap != null) {
            baseVisual.copy(
                bitmap = previewBitmap,
                dominantColor = AvatarPaletteCache.dominantColorOf(
                    "library:${group.key}",
                    previewBitmap,
                    baseVisual.dominantColor,
                ),
            )
        } else {
            baseVisual
        }
    }
    val avatarColor = avatarVisual.dominantColor

    // 指针悬停位置与过渡透明度完全下沉到绘制期/graphicsLayer 读取，鼠标移动 0 组合期重组
    val hoverMotionEnabled = allowMotion && !suppressHover
    var pointerHovered by remember { mutableStateOf(false) }
    val pointerPosState = remember { mutableStateOf(Offset.Zero) }
    val hoverAlphaState = animateFloatAsState(
        targetValue = if (pointerHovered && hoverMotionEnabled) 1f else 0f,
        animationSpec = tween(durationMillis = 160, easing = AppMotion.EaseOutFluid),
        label = "lib_pass_hover",
    )

    val rowInteraction = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(LibraryRoomCardHeight)
            .then(if (isDragOverlay) Modifier else Modifier.testTag("library-room-card:${group.key}")),
    ) {
        val cardContent: @Composable () -> Unit = {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(hoverMotionEnabled) {
                        if (!hoverMotionEnabled) {
                            pointerHovered = false
                            return@pointerInput
                        }
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                when (event.type) {
                                    PointerEventType.Enter, PointerEventType.Move -> {
                                        event.changes.firstOrNull()?.position?.let { pos ->
                                            if (!pointerHovered) pointerHovered = true
                                            pointerPosState.value = pos
                                        }
                                    }
                                    PointerEventType.Exit -> pointerHovered = false
                                }
                            }
                        }
                    }
                    .graphicsLayer {
                        val hover = if (hoverMotionEnabled) hoverAlphaState.value else 0f
                        if (hover > 0.002f) {
                            translationY = -hover * 2.dp.toPx()
                        }
                    }
                    .let { mod ->
                        if (!isDark) {
                            mod.shadow(
                                elevation = 2.dp,
                                shape = LibraryRoomCardShape,
                                ambientColor = avatarColor.copy(alpha = 0.09f),
                                spotColor = platformAccent.copy(alpha = 0.11f),
                            )
                        } else mod
                    }
                    .clip(LibraryRoomCardShape)
                    .background(AppleColors.CardBackground)
                    .border(
                        width = if (isLive) 1.0.dp else 0.8.dp,
                        color = if (isLive) AppleColors.SystemRed.copy(alpha = 0.42f) else AppleColors.HairlineBorder,
                        shape = LibraryRoomCardShape,
                    )
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(interactionSource = rowInteraction, indication = null, role = Role.Button, onClick = onClick)
                    .then(
                        if (isDragOverlay) {
                            Modifier
                        } else {
                            Modifier.clearAndSetSemantics {
                                val identity = "${labels.main} · ${platformOrNull?.displayName ?: group.platformKey} · 房间 ${group.roomId} · ${group.count} 场录播"
                                contentDescription = identity
                                this[androidx.compose.ui.semantics.SemanticsProperties.Text] = listOf(androidx.compose.ui.text.AnnotatedString(identity))
                                role = Role.Button
                                accessibilityClick { onClick(); true }
                            }
                        },
                    ),
            ) {
                val avatarWidth = (maxWidth * 0.42f)
                    .coerceIn(104.dp, 190.dp)
                    .coerceAtMost((maxWidth - 232.dp).coerceAtLeast(76.dp))
                val avatarBleedWidth = (avatarWidth + 56.dp).coerceAtMost(maxWidth * 0.72f)
                val endColor = platformSecondary ?: platformAccent

                // 1. 静态融合背景层（drawWithCache 缓存渐变画笔，0 每帧分配）+ 绘制期指针追光
                Spacer(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithCache {
                            val baseLinear = Brush.linearGradient(
                                0.00f to avatarColor.copy(alpha = if (isDark) 0.30f else 0.17f),
                                0.36f to avatarColor.copy(alpha = if (isDark) 0.26f else 0.15f),
                                0.56f to lerp(avatarColor, endColor, 0.45f).copy(alpha = if (isDark) 0.20f else 0.115f),
                                0.78f to endColor.copy(alpha = if (isDark) 0.18f else 0.095f),
                                1.00f to platformAccent.copy(alpha = if (isDark) 0.22f else 0.12f),
                                start = Offset(0f, 0f),
                                end = Offset(size.width, size.height * 0.32f),
                            )
                            val bridgeRadial = Brush.radialGradient(
                                0.00f to avatarColor.copy(alpha = if (isDark) 0.18f else 0.11f),
                                0.52f to lerp(avatarColor, endColor, 0.50f).copy(alpha = if (isDark) 0.08f else 0.05f),
                                1.00f to Color.Transparent,
                                center = Offset(avatarWidth.toPx() * 0.92f, size.height * 0.50f),
                                radius = (size.width * 0.46f).coerceAtLeast(1f),
                            )
                            val spotRadius = 230.dp.toPx()
                            onDrawBehind {
                                drawRect(brush = baseLinear)
                                drawRect(brush = bridgeRadial)
                                val hover = hoverAlphaState.value
                                if (hover > 0.01f) {
                                    val cursor = pointerPosState.value
                                    drawRect(
                                        brush = Brush.radialGradient(
                                            colors = listOf(
                                                endColor.copy(alpha = (if (isDark) 0.20f else 0.14f) * hover),
                                                Color.Transparent,
                                            ),
                                            center = cursor,
                                            radius = spotRadius,
                                        ),
                                    )
                                }
                            }
                        },
                )

                PassAvatarBleed(
                    visual = avatarVisual,
                    isDark = isDark,
                    glowAlpha = 0f,
                    normX = 0f,
                    normY = 0f,
                    splitMode = true,
                    focalWidth = avatarWidth,
                    platformAccent = endColor,
                    modifier = Modifier.align(Alignment.CenterStart).width(avatarBleedWidth).fillMaxHeight(),
                )

                Row(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 14.dp, bottom = 34.dp)
                        .graphicsLayer {
                            alpha = 0.76f + hoverAlphaState.value * 0.24f
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (platformOrNull != null) {
                        PlatformBrandMotif(
                            platform = platformOrNull,
                            color = platformAccent,
                            secondaryColor = platformSecondary,
                            size = 26.dp,
                            alpha = if (isDark) 0.20f else 0.13f,
                        )
                    }
                    Text(
                        text = platformWord,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = if (platformOrNull == PlatformId.MISSEVAN) FontFamily.Serif else MaterialTheme.typography.titleMedium.fontFamily,
                        fontStyle = if (platformOrNull == PlatformId.HUYA || platformOrNull == PlatformId.MISSEVAN) FontStyle.Italic else FontStyle.Normal,
                        color = platformAccent.copy(alpha = if (isDark) 0.16f else 0.10f),
                        maxLines = 1,
                    )
                }

                // 顶缘高光 + 绘制期悬停柔光面与流光描边
                Spacer(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithCache {
                            val cornerPx = 18.dp.toPx()
                            val corner = CornerRadius(cornerPx, cornerPx)
                            val rimBrush = Brush.verticalGradient(
                                0.0f to Color.White.copy(alpha = if (isDark) 0.14f else 0.72f),
                                0.38f to Color.Transparent,
                            )
                            val rimStroke = Stroke(width = 1.dp.toPx())
                            val glowStroke = Stroke(width = 1.5.dp.toPx())
                            val sheenRadius = 190.dp.toPx()
                            onDrawBehind {
                                drawRoundRect(
                                    brush = rimBrush,
                                    cornerRadius = corner,
                                    style = rimStroke,
                                )
                                val hover = hoverAlphaState.value
                                if (hover > 0.01f) {
                                    val cursor = pointerPosState.value
                                    val sheenColor = if (isDark) Color.White.copy(alpha = 0.11f * hover) else Color.White.copy(alpha = 0.38f * hover)
                                    val haloColor = platformAccent.copy(alpha = (if (isDark) 0.15f else 0.09f) * hover)
                                    drawRect(
                                        brush = Brush.radialGradient(
                                            0.0f to sheenColor,
                                            0.42f to haloColor,
                                            1.0f to Color.Transparent,
                                            center = cursor,
                                            radius = sheenRadius,
                                        ),
                                    )
                                    drawRoundRect(
                                        brush = Brush.radialGradient(
                                            0.0f to Color.White.copy(alpha = (if (isDark) 0.80f else 0.90f) * hover),
                                            0.28f to avatarColor.copy(alpha = 0.92f * hover),
                                            0.60f to endColor.copy(alpha = 0.88f * hover),
                                            1.0f to Color.Transparent,
                                            center = cursor,
                                            radius = sheenRadius,
                                        ),
                                        cornerRadius = corner,
                                        style = glowStroke,
                                    )
                                }
                            }
                        },
                )

                // 2. 前景三段式内容区（左侧留给融合头像）
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = avatarWidth + 8.dp, end = 14.dp, top = 12.dp, bottom = 11.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    // 顶行：平台色条 + 平台角标 + 场次胶囊 + 可选状态徽标
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(Modifier.width(3.dp).height(13.dp).clip(CircleShape).background(platformAccent))
                        if (platformOrNull != null) {
                            PlatformBadge(platformOrNull)
                        } else {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(AppleColors.SurfaceElevated)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Text(group.platformKey, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = AppleColors.LabelSecondary)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .clip(AppDimens.RadiusPill)
                                .background(AppleColors.SurfaceElevated.copy(alpha = if (isDark) 0.72f else 0.85f))
                                .border(0.6.dp, AppleColors.HairlineBorder, AppDimens.RadiusPill)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = roomGroupBadge(group),
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppleColors.LabelSecondary,
                                style = TabularNumberStyle,
                                maxLines = 1,
                            )
                        }
                        if (isKeepForever) {
                            Box(
                                modifier = Modifier
                                    .clip(AppDimens.RadiusPill)
                                    .background(AppleColors.SystemTeal.copy(alpha = 0.14f))
                                    .border(0.6.dp, AppleColors.SystemTeal.copy(alpha = 0.36f), AppDimens.RadiusPill)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    text = "永久保留",
                                    fontSize = 10.5.sp,
                                    color = AppleColors.SystemTeal,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                )
                            }
                        }
                        if (isLive) {
                            StatusBadgePill(text = "正在录制", color = AppleColors.SystemRed, isPulsing = allowMotion)
                        }
                    }

                    // 中段：主播名 + 最新场次标题/副标题
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = labels.main,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppleColors.LabelPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = latestTitle ?: labels.sub,
                            fontSize = 11.5.sp,
                            color = AppleColors.LabelSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    // 底栏：最近场次时间/总时长 + 总占用 + 右箭头
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = roomGroupRecentLine(group),
                                fontSize = 11.sp,
                                color = AppleColors.LabelTertiary,
                                style = TabularNumberStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = Format.formatBytes(group.occupiedBytes),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AppleColors.LabelPrimary,
                                    style = TabularNumberStyle,
                                    maxLines = 1,
                                )
                                Icon(
                                    imageVector = Icons.Default.ChevronRight,
                                    contentDescription = "查看详情",
                                    tint = AppleColors.LabelTertiary,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        if (isDragOverlay) {
            cardContent()
        } else {
            ContextMenuArea(
                items = {
                    listOfNotNull(
                        ContextMenuItem("查看该主播录播") { onClick() },
                        if (latestHasDanmaku) ContextMenuItem("检视最新场次弹幕波形") { onInspectLatestDanmaku() } else null,
                        if (canResetOrder) ContextMenuItem("恢复按最近录制排序") { onResetOrder() } else null,
                    )
                },
            ) {
                cardContent()
            }
            if (showDragHint) {
                CardDragGripBadge(
                    visible = pointerHovered && hoverMotionEnabled,
                    accentColor = platformAccent,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 8.dp, top = 8.dp),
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
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .appleCardSurface(AppDimens.RadiusCard),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DesktopTonalButton(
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
    markerRevision: Long,
    isKeepForever: Boolean,
    onPlay: (SessionSummary) -> Unit,
    onPlayAt: (SessionSummary, SessionMarker) -> Unit,
    onOpenDetail: (String) -> Unit,
    onInspectDanmaku: (SessionSummary) -> Unit,
    onOpenProperties: (SessionSummary) -> Unit,
    onOpenSubtitles: (SessionSummary) -> Unit,
    onOpenExternal: (SessionSummary) -> Unit,
    state: LazyGridState,
    viewMode: MediaViewMode,
    modifier: Modifier = Modifier,
) {
    val zone = remember { TimeZone.getDefault() }
    val days = remember(group.sessions) { groupSessionsByDay(group.sessions, zone) }
    // 「今天/昨天」是相对**现在**算的。它不该随重组跳：进这一级的时候取一次就够。
    val now = remember(group.key) { System.currentTimeMillis() }
    // 非快照线程安全缓存：滚回屏幕时单卡独立命中，彻底消除 SnapshotStateMap 扇出 O(N²) 重组与先闪白一次
    val mediaCache = remember(group.key, ffmpegPath) { ConcurrentHashMap<String, SessionMedia>() }
    val isWindowResizing = LocalIsWindowResizing.current

    LazyVerticalGrid(
        state = state,
        modifier = modifier.desktopSmoothWheelScroll(state),
        columns = if (viewMode == MediaViewMode.List) GridCells.Fixed(1) else GridCells.Adaptive(minSize = 350.dp),
        contentPadding = PaddingValues(end = 10.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        days.forEach { day ->
            item(
                key = "day-${day.dayStartMillis}",
                span = { GridItemSpan(maxLineSpan) },
                contentType = "day_header",
            ) {
                Text(
                    text = dayLabel(day.dayStartMillis, now, zone),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppleColors.LabelPrimary,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            items(
                items = day.sessions,
                key = { it.dir.absolutePath },
                contentType = { if (viewMode == MediaViewMode.List) "session_list_item" else "session_grid_card" },
            ) { summary ->
                val path = summary.dir.absolutePath
                Box(
                    modifier = Modifier.animateItem(
                        fadeInSpec = if (isWindowResizing) null else tween(AppMotion.PageEnterMs),
                        placementSpec = if (isWindowResizing) null else AppMotion.PlacementSpring,
                        fadeOutSpec = if (isWindowResizing) null else tween(AppMotion.QuickDurationMs),
                    ),
                ) {
                    SessionGridCard(
                        summary = summary,
                        ffmpegPath = ffmpegPath,
                        mediaCache = mediaCache,
                        directory = directory,
                        markerRevision = markerRevision,
                        isKeepForever = isKeepForever,
                        onPlay = { onPlay(summary) },
                        onPlayAt = { marker -> onPlayAt(summary, marker) },
                        onOpenDetail = { onOpenDetail(path) },
                        onInspectDanmaku = { onInspectDanmaku(summary) },
                        onOpenProperties = { onOpenProperties(summary) },
                        onOpenSubtitles = { onOpenSubtitles(summary) },
                        onOpenExternal = { onOpenExternal(summary) },
                        compact = viewMode == MediaViewMode.List,
                    )
                }
            }
        }
    }
}

/** 一场录制的预览图与时长。读盘贵，所以按场次缓存；thumbnailVersion 在 IO 线程快照。 */
private data class SessionMedia(val thumbnail: File?, val durationMillis: Long, val thumbnailVersion: Long = 0L)

private suspend fun loadSessionMedia(summary: SessionSummary, ffmpegPath: String, forceThumbnail: Boolean = false): SessionMedia =
    libraryMediaLoadSemaphore.withPermit {
        withContext(Dispatchers.IO) {
            val cover = RecordingStorage.coverJpgIn(summary.dir)
            val thumbnail = when {
                !forceThumbnail && cover.exists() && cover.length() > 0L -> cover
                else -> {
                    // 无论手动重试还是封面缺失自动重抽，都先让内存缓存失效，避免旧封面被 peek 复用
                    ThumbnailCache.invalidate(cover.absolutePath)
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
            SessionMedia(
                thumbnail = thumbnail,
                durationMillis = duration,
                thumbnailVersion = thumbnail?.lastModified() ?: 0L,
            )
        }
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
    ffmpegPath: String,
    mediaCache: MutableMap<String, SessionMedia>,
    directory: Map<String, RoomDirectory.Entry>,
    markerRevision: Long = 0L,
    isKeepForever: Boolean = false,
    onPlay: () -> Unit,
    onPlayAt: (SessionMarker) -> Unit = { onPlay() },
    onOpenDetail: () -> Unit,
    onInspectDanmaku: () -> Unit,
    onOpenProperties: () -> Unit,
    onOpenSubtitles: () -> Unit,
    onOpenExternal: () -> Unit,
    compact: Boolean,
) {
    val path = summary.dir.absolutePath
    val labels = roomLabelsOf(summary, directory)
    val zone = remember { TimeZone.getDefault() }

    var retry by remember(path) { mutableIntStateOf(0) }
    val cachedMedia = mediaCache[path]
    val onRetryThumbnail: () -> Unit = {
        mediaCache.remove(path)?.thumbnail?.let { ThumbnailCache.invalidate(it.absolutePath) }
        retry++
    }
    val media by produceState<SessionMedia?>(
        initialValue = cachedMedia,
        key1 = path,
        key2 = ffmpegPath,
        key3 = retry,
    ) {
        if (retry == 0 && cachedMedia != null) {
            value = cachedMedia
            return@produceState
        }
        if (ffmpegPath.isBlank()) return@produceState
        if (retry > 0) value = null
        try {
            val loaded = loadSessionMedia(summary, ffmpegPath, retry > 0)
            mediaCache[path] = loaded
            value = loaded
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            value = SessionMedia(null, summary.meta?.durationMillis ?: 0L)
        }
    }

    val thumbPath = media?.thumbnail?.absolutePath
    val thumbVersion = media?.thumbnailVersion ?: 0L
    val peekedCover = remember(thumbPath, thumbVersion) {
        thumbPath?.let(ThumbnailCache::peek)
    }
    var loadedThumbKey by remember(path) { mutableStateOf<Pair<String, Long>?>(null) }
    var loadedCoverBitmap by remember(path) { mutableStateOf<ImageBitmap?>(peekedCover) }
    var coverLoading by remember(path, thumbPath, thumbVersion) {
        mutableStateOf(thumbPath != null && peekedCover == null)
    }
    LaunchedEffect(thumbPath, thumbVersion) {
        val file = media?.thumbnail
        if (file == null || thumbPath == null) {
            loadedCoverBitmap = null
            loadedThumbKey = null
            coverLoading = false
            return@LaunchedEffect
        }
        val key = thumbPath to thumbVersion
        // peek 只作首帧占位防闪白；后台仍走 load 按 (路径, 长度, 修改时间) 校验新鲜度，
        // 未变时直接命中内存 LRU，cover.jpg 被替换时自动刷新
        val memHit = ThumbnailCache.peek(thumbPath)
        if (memHit != null) {
            loadedCoverBitmap = memHit
            loadedThumbKey = key
            coverLoading = false
        } else {
            coverLoading = true
        }
        val decoded = withContext(Dispatchers.IO) { ThumbnailCache.load(file) }
        if (loadedCoverBitmap !== decoded) loadedCoverBitmap = decoded
        loadedThumbKey = key
        coverLoading = false
    }
    val coverBitmap = when {
        thumbPath == null -> null
        loadedThumbKey == (thumbPath to thumbVersion) -> loadedCoverBitmap
        else -> peekedCover ?: loadedCoverBitmap
    }

    val hasDanmaku by produceState(initialValue = false, key1 = summary.dir.absolutePath) {
        value = withContext(Dispatchers.IO) {
            File(summary.dir, "danmaku.jsonl").exists() || RecordingStorage.danmakuAssIn(summary.dir).exists()
        }
    }
    val markers by produceState(
        initialValue = emptyList<SessionMarker>(),
        key1 = summary.dir.absolutePath,
        key2 = markerRevision,
    ) {
        value = withContext(Dispatchers.IO) {
            SessionMarkerStore.read(summary.dir)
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
                if (summary.hasVideo) ContextMenuItem("用外部播放器打开") { onOpenExternal() } else null,
                ContextMenuItem("查看详情与导出") { onOpenDetail() },
                ContextMenuItem("视频属性") { onOpenProperties() },
                ContextMenuItem("语音字幕") { onOpenSubtitles() },
                if (hasDanmaku) ContextMenuItem("检视弹幕波形") { onInspectDanmaku() } else null,
            )
        },
    ) {
        if (compact) {
            val markerSuffix = if (markers.isNotEmpty()) " · ${markers.size} 个标签" else ""
            val durationText = durationBadge(media?.durationMillis ?: 0L)
            MediaListItem(labels.main, summary.meta?.roomTitle?.takeIf { it.isNotBlank() } ?: labels.sub,
                "${if (summary.isInstantReplay) "即时回放 · " else ""}${sessionTimeText(summary.startedAtMillis, zone)} · $durationText · ${Format.formatBytes(summary.occupiedBytes)}$markerSuffix",
                coverBitmap, media == null || coverLoading, onPlay, onOpenDetail, onRetryThumbnail,
                playable = summary.hasVideo, durationLabel = durationText)
        } else Box(
            modifier = Modifier
                .fillMaxWidth()
                .desktopPressScale(cardInteraction, targetScale = 0.985f)
                .appleCardSurface(AppDimens.RadiusCard)
                .hoverable(cardInteraction)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(interactionSource = cardInteraction, indication = null, onClick = onOpenDetail)
                .then(
                    if (cardHovered) Modifier.border(1.0.dp, cardBorderColor, AppDimens.RadiusCard) else Modifier,
                ),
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

                    // 醒目时长徽标
                    VideoDurationBadge(
                        text = durationBadge(media?.durationMillis ?: 0L),
                        onImage = bm != null,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(9.dp),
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
                        if (summary.isInstantReplay) GridBadge("即时回放", StatusColors.Info.copy(alpha = 0.90f))
                        if (isKeepForever) GridBadge("永久保留", AppleColors.SystemTeal.copy(alpha = 0.85f))
                        if (summary.incomplete) GridBadge("⚠ 有问题", AppleColors.SystemRed.copy(alpha = 0.85f))
                        if (summary.hasMp4) GridBadge("MP4", AppleColors.SystemGreen.copy(alpha = 0.85f))
                        if (markers.isNotEmpty()) GridBadge("${markers.size} 标签", AppleColors.Accent.copy(alpha = 0.90f))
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
                    if (markers.isNotEmpty()) {
                        val previewMarkers = remember(markers) { markers.take(2) }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            previewMarkers.forEach { marker ->
                                val clock = Format.formatClock(marker.positionMillis)
                                AppTooltip("点击从 $clock · ${marker.label} 开始播放") {
                                    Row(
                                        modifier = Modifier
                                            .weight(1f, fill = false)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(AppleColors.AccentSoft)
                                            .border(0.6.dp, AppleColors.Accent.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
                                            .then(if (summary.hasVideo) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                                            .clickable(enabled = summary.hasVideo) { onPlayAt(marker) }
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                            .testTag("session-card-marker:${marker.id}"),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = clock,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            style = TabularNumberStyle,
                                            color = AppleColors.Accent,
                                            maxLines = 1,
                                        )
                                        Text(
                                            text = marker.label,
                                            fontSize = 10.5.sp,
                                            color = AppleColors.LabelPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            if (markers.size > previewMarkers.size) {
                                Text(
                                    text = "+${markers.size - previewMarkers.size}",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    style = TabularNumberStyle,
                                    color = AppleColors.LabelTertiary,
                                    maxLines = 1,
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

private class SessionDetailShadowPaints private constructor(
    val primaryPaint: SkiaPaint,
    val primaryMask: MaskFilter,
    val accentPaint: SkiaPaint,
    val accentMask: MaskFilter,
) : RememberObserver {
    @Volatile
    var isClosed: Boolean = false
        private set

    override fun onRemembered() = Unit

    override fun onForgotten() {
        close()
    }

    override fun onAbandoned() {
        close()
    }

    fun close() {
        if (isClosed) return
        isClosed = true
        runCatching { primaryPaint.close() }
        runCatching { primaryMask.close() }
        runCatching { accentPaint.close() }
        runCatching { accentMask.close() }
    }

    companion object {
        fun create(
            primaryBlurPx: Float,
            primaryColorArgb: Int,
            accentBlurPx: Float,
            accentColorArgb: Int,
        ): SessionDetailShadowPaints {
            var primaryMask: MaskFilter? = null
            var primaryPaint: SkiaPaint? = null
            var accentMask: MaskFilter? = null
            var accentPaint: SkiaPaint? = null
            try {
                primaryMask = MaskFilter.makeBlur(FilterBlurMode.NORMAL, primaryBlurPx)
                primaryPaint = SkiaPaint().apply {
                    isAntiAlias = true
                    color = primaryColorArgb
                    maskFilter = primaryMask
                }
                accentMask = MaskFilter.makeBlur(FilterBlurMode.NORMAL, accentBlurPx)
                accentPaint = SkiaPaint().apply {
                    isAntiAlias = true
                    color = accentColorArgb
                    maskFilter = accentMask
                }
                return SessionDetailShadowPaints(primaryPaint, primaryMask, accentPaint, accentMask)
            } catch (t: Throwable) {
                runCatching { accentPaint?.close() }
                runCatching { accentMask?.close() }
                runCatching { primaryPaint?.close() }
                runCatching { primaryMask?.close() }
                throw t
            }
        }
    }
}

/**
 * 点开一格之后的通透玻璃浮层详情卡。
 *
 * 配合柔和半透明压暗遮罩与弥散阴影呈现悬浮层次（零全屏实时模糊）：
 * 顶部预览图 + 主播身份 + 4 栏紧凑元数据条 + 主动作区（播放 / 外部播放器 / 打开目录 / 删除）
 * + 「查看与剪辑」「转码与字幕」两组留白动作排布。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SessionDetailSheet(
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
    onOpenProperties: () -> Unit,
    onOpenExternal: () -> Unit,
    onDelete: () -> Unit,
    isKeepForever: Boolean = false,
    coverThumbnail: File? = null,
    previewBitmap: ImageBitmap? = null,
    hasDanmakuOverride: Boolean? = null,
    existingClipsOverride: Int? = null,
    allowMotion: Boolean = true,
    onPlayAt: ((SessionMarker) -> Unit)? = null,
    markersOverride: List<SessionMarker>? = null,
) {
    val detailCoroutineScope = rememberCoroutineScope()
    var subtitleFiles by remember(summary.dir.absolutePath) { mutableStateOf<List<File>?>(null) }
    subtitleFiles?.let { files ->
        com.liverec.desktop.ui.components.SubtitleDialog(
            files, summary.dir, onDismiss = { subtitleFiles = null })
    }
    var highlightsFiles by remember(summary.dir.absolutePath) { mutableStateOf<List<File>?>(null) }
    highlightsFiles?.let { files ->
        com.liverec.desktop.ui.components.HighlightAnalysisDialog(
            files, summary.dir, onDismiss = { highlightsFiles = null })
    }

    val isDark = AppleColors.isDark
    val labels = roomLabelsOf(summary, directory)
    val platformOrNull = PlatformId.fromKey(summary.platformKey)
    val platform = platformOrNull ?: PlatformId.BILIBILI
    val platformAccent = platformOrNull?.let { PlatformBrand.accentBarOf(it, isDark) } ?: AppleColors.Accent
    val dirEntry = directory[summary.dir.absolutePath] ?: directory["${summary.platformKey}:${summary.roomId}"]
    val avatarUrl = dirEntry?.avatarUrl?.takeIf { it.isNotBlank() && !dirEntry.isStale(System.currentTimeMillis()) }

    val hasDanmaku by produceState(initialValue = hasDanmakuOverride ?: false, key1 = summary.dir.absolutePath, key2 = hasDanmakuOverride) {
        value = hasDanmakuOverride ?: withContext(Dispatchers.IO) {
            File(summary.dir, "danmaku.jsonl").exists() || RecordingStorage.danmakuAssIn(summary.dir).exists()
        }
    }
    val existingClipsCount by produceState(initialValue = existingClipsOverride ?: 0, key1 = summary.dir.absolutePath, key2 = existingClipsOverride) {
        value = existingClipsOverride ?: withContext(Dispatchers.IO) {
            RecordingStorage.clipsIn(summary.dir).size
        }
    }
    var markerFeedback by remember(summary.dir) { mutableStateOf<FeedbackMessage?>(null) }
    fun persistMarker(action: String, success: String, block: () -> MarkerMutationResult) {
        val write = SessionMarkerStore.submit(summary.dir, block)
        detailCoroutineScope.launch {
            markerFeedback = try {
                if (write.await().target == null) FeedbackMessage(DesktopFeedbackTone.Error, "${action}失败：标签已不存在")
                else FeedbackMessage(DesktopFeedbackTone.Success, success)
            } catch (failure: IOException) {
                AppLog.w("LibraryScreen", "${action}标签失败：${summary.dir.name}", failure)
                FeedbackMessage(DesktopFeedbackTone.Error, "${action}标签失败：请检查录制目录和标签文件后重试")
            }
        }
    }
    val markerRevision by SessionMarkerStore.revision.collectAsState()
    val markers by produceState(
        initialValue = markersOverride ?: emptyList(),
        key1 = summary.dir.absolutePath,
        key2 = markerRevision,
        key3 = markersOverride,
    ) {
        value = markersOverride ?: withContext(Dispatchers.IO) {
            SessionMarkerStore.read(summary.dir)
        }
    }
    val initialCoverBitmap = remember(summary.dir.absolutePath, coverThumbnail?.absolutePath, previewBitmap) {
        previewBitmap ?: ThumbnailCache.peek((coverThumbnail ?: RecordingStorage.coverJpgIn(summary.dir)).absolutePath)
    }
    val coverBitmap by produceState<ImageBitmap?>(
        initialValue = initialCoverBitmap,
        key1 = summary.dir.absolutePath,
        key2 = coverThumbnail?.absolutePath,
        key3 = previewBitmap,
    ) {
        if (previewBitmap != null) {
            value = previewBitmap
            return@produceState
        }
        val targetFile = coverThumbnail ?: RecordingStorage.coverJpgIn(summary.dir)
        // peek 仅作首帧占位防闪白；后台仍调 load 按文件大小与修改时间校验新鲜度，封面被替换时自动刷新
        val memHit = ThumbnailCache.peek(targetFile.absolutePath)
        if (memHit != null) {
            value = memHit
        }
        val fresh = withContext(Dispatchers.IO) {
            targetFile.takeIf { it.isFile && it.length() > 0L }?.let(ThumbnailCache::load)
        }
        if (value !== fresh) {
            value = fresh
        }
    }

    var entered by remember(allowMotion) { mutableStateOf(!allowMotion) }
    LaunchedEffect(allowMotion) { entered = true }
    // 入场弹簧延后至 graphicsLayer 绘制阶段读取，避免入场每帧重组整张详情浮层
    val enterScaleState = animateFloatAsState(
        targetValue = if (!allowMotion || entered) 1f else 0.965f,
        animationSpec = AppMotion.ModalScaleSpring,
        label = "detail_sheet_scale",
    )
    val enterOffsetYState = animateDpAsState(
        targetValue = if (!allowMotion || entered) 0.dp else 12.dp,
        animationSpec = AppMotion.ModalOffsetSpring,
        label = "detail_sheet_offset_y",
    )
    val enterAlphaState = animateFloatAsState(
        targetValue = if (!allowMotion || entered) 1f else 0f,
        animationSpec = tween(durationMillis = AppMotion.ModalFadeMs, easing = AppMotion.EaseOutFluid),
        label = "detail_sheet_alpha",
    )

    val density = LocalDensity.current
    val shadowPaints = remember(isDark, platformAccent, density) {
        SessionDetailShadowPaints.create(
            primaryBlurPx = with(density) { 14.dp.toPx() },
            primaryColorArgb = Color.Black.copy(alpha = if (isDark) 0.56f else 0.20f).toArgb(),
            accentBlurPx = with(density) { 10.dp.toPx() },
            accentColorArgb = platformAccent.copy(alpha = if (isDark) 0.16f else 0.08f).toArgb(),
        )
    }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    val sheetShape = RoundedCornerShape(22.dp)
    val frostedBg = if (isDark) Color(0xEB1B1E28) else Color(0xF5FFFFFF)
    val insetBg = if (isDark) Color(0x6E242836) else Color(0xA6F2F4F9)
    val glassRimTop = if (isDark) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.92f)
    val glassRimBottom = if (isDark) Color.White.copy(alpha = 0.06f) else AppleColors.HairlineBorder
    val startedAtText = remember(summary.startedAtMillis) { Format.formatTimestamp(summary.startedAtMillis) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(focusRequester)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    onDismiss()
                    true
                } else false
            },
    ) {
        // 优雅半透明压暗遮罩层（点击空白即退出，零全屏实时模糊开销）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = enterAlphaState.value }
                .background(Color.Black.copy(alpha = if (isDark) 0.54f else 0.28f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )

        // 居中的通透玻璃浮层卡
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(24.dp)
                .widthIn(max = 580.dp)
                .heightIn(max = 680.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    val s = enterScaleState.value
                    scaleX = s
                    scaleY = s
                    translationY = enterOffsetYState.value.toPx()
                    alpha = enterAlphaState.value
                },
        ) {
            // Skia 多层弥散悬空投影（drawWithCache 缓存几何 + 复用 JNI Paint/MaskFilter，零每帧 JNI 分配）
            Spacer(
                modifier = Modifier
                    .matchParentSize()
                    .drawWithCache {
                        val rPx = 22.dp.toPx()
                        val rect = RRect.makeXYWH(0f, 0f, size.width, size.height, rPx)
                        val primaryOffsetY = 8.dp.toPx()
                        val accentOffsetY = 4.dp.toPx()
                        onDrawBehind {
                            if (shadowPaints.isClosed ||
                                shadowPaints.primaryPaint.isClosed ||
                                shadowPaints.accentPaint.isClosed
                            ) {
                                return@onDrawBehind
                            }
                            drawIntoCanvas { canvas ->
                                val skCanvas = canvas.nativeCanvas
                                skCanvas.save()
                                skCanvas.translate(0f, primaryOffsetY)
                                skCanvas.drawRRect(rect, shadowPaints.primaryPaint)
                                skCanvas.restore()

                                skCanvas.save()
                                skCanvas.translate(0f, accentOffsetY)
                                skCanvas.drawRRect(rect, shadowPaints.accentPaint)
                                skCanvas.restore()
                            }
                        }
                    },
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(sheetShape)
                    .background(frostedBg)
                    // 仅吞掉落在浮层空白处的未消费点击，防止穿透关闭底层遮罩，同时绝不干扰子按钮在 Final 阶段的点击判定
                    .pointerInput(Unit) {
                        detectTapGestures { }
                    }
                    .border(
                        width = 0.9.dp,
                        brush = Brush.verticalGradient(listOf(glassRimTop, glassRimBottom)),
                        shape = sheetShape,
                    ),
            ) {
                // 顶部环境氛围微光（drawWithCache 缓存渐变画笔）
                Spacer(
                    modifier = Modifier
                        .matchParentSize()
                        .drawWithCache {
                            val leftGlow = Brush.radialGradient(
                                colors = listOf(
                                    platformAccent.copy(alpha = if (isDark) 0.14f else 0.08f),
                                    Color.Transparent,
                                ),
                                center = Offset(size.width * 0.12f, 0f),
                                radius = (size.width * 0.72f).coerceAtLeast(1f),
                            )
                            val rightGlow = Brush.radialGradient(
                                colors = listOf(
                                    AppleColors.SystemGreen.copy(alpha = if (isDark) 0.09f else 0.05f),
                                    Color.Transparent,
                                ),
                                center = Offset(size.width * 0.88f, size.height * 0.10f),
                                radius = (size.width * 0.60f).coerceAtLeast(1f),
                            )
                            onDrawBehind {
                                drawRect(brush = leftGlow)
                                drawRect(brush = rightGlow)
                            }
                        },
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // 1. 头部：封面缩略图/头像 + 平台徽标 + 主播与场次标题 + 顶部右侧悬浮关闭按钮
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        val bm = coverBitmap
                        if (bm != null) {
                            Image(
                                bitmap = bm,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(width = 88.dp, height = 54.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .border(0.7.dp, AppleColors.HairlineBorder, RoundedCornerShape(11.dp)),
                            )
                        } else {
                            StreamerAvatar(
                                name = labels.main,
                                platformKey = summary.platformKey,
                                roomId = summary.roomId,
                                avatarUrl = avatarUrl,
                                size = 52.dp,
                                shape = RoundedCornerShape(13.dp),
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                PlatformBadge(platform)
                                Text(
                                    text = labels.main,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = AppleColors.LabelPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                summary.meta?.durationMillis?.takeIf { it > 0L }?.let { ms ->
                                    VideoDurationBadge(
                                        text = durationBadge(ms),
                                        onImage = false,
                                    )
                                }
                            }
                            Text(
                                text = summary.meta?.roomTitle?.takeIf { it.isNotBlank() } ?: labels.sub,
                                fontSize = 12.sp,
                                color = AppleColors.LabelSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        AppTooltip("关闭详情 (Esc)") {
                            val closeInteraction = remember { MutableInteractionSource() }
                            val closeHovered by closeInteraction.collectIsHoveredAsState()
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (closeHovered) {
                                            if (isDark) Color.White.copy(alpha = 0.15f) else Color.Black.copy(alpha = 0.10f)
                                        } else {
                                            if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.055f)
                                        },
                                    )
                                    .border(0.6.dp, AppleColors.HairlineBorder, CircleShape)
                                    .hoverable(closeInteraction)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable(
                                        interactionSource = closeInteraction,
                                        indication = null,
                                        role = Role.Button,
                                        onClick = onDismiss,
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "关闭",
                                    tint = AppleColors.LabelSecondary,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                    }

                    // 2. 4 栏内嵌紧凑元数据条
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(13.dp))
                            .background(insetBg)
                            .border(0.7.dp, AppleColors.HairlineBorder, RoundedCornerShape(13.dp))
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SessionStatColumn(
                            label = "开始时间",
                            value = startedAtText,
                            modifier = Modifier.weight(1.45f),
                        )
                        SessionStatDivider()
                        SessionStatColumn(
                            label = if (summary.isInstantReplay) "来源" else "分段",
                            value = if (summary.isInstantReplay) "即时回放" else "${summary.segmentCount} 段",
                            modifier = Modifier.weight(0.70f),
                        )
                        SessionStatDivider()
                        SessionStatColumn(
                            label = if (summary.totalBytes > 0L) "录制大小" else "媒体大小",
                            value = Format.formatBytes(
                                if (summary.totalBytes > 0L) summary.totalBytes
                                else summary.mp4Bytes.takeIf { it > 0L } ?: summary.occupiedBytes,
                            ),
                            modifier = Modifier.weight(0.92f),
                        )
                        SessionStatDivider()
                        SessionStatColumn(
                            label = "目录占用",
                            value = Format.formatBytes(summary.occupiedBytes),
                            modifier = Modifier.weight(0.92f),
                        )
                    }

                    // 3. 可选状态与衍生文件胶囊条（无多余项时不占空间）
                    val hasDerivedBadges = isKeepForever ||
                        summary.isInstantReplay ||
                        summary.hasMp4 ||
                        summary.hasMkv ||
                        summary.hasDanmakuMp4 ||
                        existingClipsCount > 0 ||
                        markers.isNotEmpty() ||
                        summary.incomplete
                    if (hasDerivedBadges) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (summary.isInstantReplay) SessionMetaPill("即时回放", StatusColors.Info)
                            if (isKeepForever) SessionMetaPill("永久保留", AppleColors.SystemTeal)
                            if (summary.hasMp4) SessionMetaPill("MP4 · ${Format.formatBytes(summary.mp4Bytes)}", AppleColors.Accent)
                            if (summary.hasMkv) SessionMetaPill("MKV 软字幕 · ${Format.formatBytes(summary.mkvBytes)}", AppleColors.SystemIndigo)
                            if (summary.hasDanmakuMp4) SessionMetaPill("硬压制 · ${Format.formatBytes(summary.danmakuMp4Bytes)}", AppleColors.SystemOrange)
                            if (existingClipsCount > 0) SessionMetaPill("高光切片 · $existingClipsCount 个", AppleColors.SystemBlue)
                            if (markers.isNotEmpty()) SessionMetaPill("打点标签 · ${markers.size} 个", AppleColors.Accent)
                            if (summary.incomplete) SessionMetaPill("含残留分段，末尾可能有几秒缺失", AppleColors.SystemRed)
                        }
                    }

                    // 4. 顶部主动作栏（明确视觉主次，删除动作靠右退让）
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DesktopPrimaryButton(
                            onClick = onPlay,
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            modifier = Modifier.height(35.dp),
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("播放", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                        if (summary.hasVideo) {
                            DesktopSecondaryButton(
                                onClick = onOpenExternal,
                                contentPadding = PaddingValues(horizontal = 12.dp),
                                modifier = Modifier.height(35.dp),
                            ) {
                                Icon(Icons.Default.PlayCircle, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("外部播放器", fontSize = 12.sp, maxLines = 1)
                            }
                        }
                        DesktopSecondaryButton(
                            onClick = onOpenFolder,
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            modifier = Modifier.height(35.dp),
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("打开目录", fontSize = 12.sp, maxLines = 1)
                        }
                        Spacer(Modifier.weight(1f))
                        DesktopGhostButton(
                            onClick = onDelete,
                            danger = true,
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier.height(35.dp),
                        ) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("删除本场", fontSize = 12.sp, maxLines = 1)
                        }
                    }

                    HorizontalDivider(
                        color = AppleColors.HairlineBorder.copy(alpha = 0.72f),
                        thickness = 0.7.dp,
                    )

                    if (markers.isNotEmpty()) {
                        Column(
                            modifier = Modifier.fillMaxWidth().testTag("session-detail-markers"),
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "打点标签 (${markers.size})",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    style = TabularNumberStyle,
                                    color = AppleColors.LabelTertiary,
                                )
                                Text(
                                    text = "点击标签直达对应时刻播放",
                                    fontSize = 10.5.sp,
                                    color = AppleColors.LabelTertiary,
                                )
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 176.dp)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(insetBg)
                                    .border(0.7.dp, AppleColors.HairlineBorder, RoundedCornerShape(13.dp))
                                    .verticalScroll(rememberScrollState())
                                    .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                markers.forEach { marker ->
                                    key(marker.id) {
                                        SessionMarkerDetailRow(
                                            marker = marker,
                                            playable = summary.hasVideo,
                                            editable = markersOverride == null,
                                            onPlayAt = {
                                                if (summary.hasVideo) onPlayAt?.invoke(marker) ?: onPlay()
                                            },
                                            onRename = { newLabel ->
                                                persistMarker("重命名", "已更新标签「$newLabel」") {
                                                    SessionMarkerStore.rename(summary.dir, marker.id, newLabel)
                                                }
                                            },
                                            onRemove = {
                                                persistMarker("删除", "已删除标签「${marker.label}」") {
                                                    SessionMarkerStore.remove(summary.dir, marker.id)
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        HorizontalDivider(
                            color = AppleColors.HairlineBorder.copy(alpha = 0.72f),
                            thickness = 0.7.dp,
                        )
                    }

                    // 5. 两组清晰归类的次级操作区（留白充裕、不再挤成一团）
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text(
                                text = "查看与剪辑",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppleColors.LabelTertiary,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (hasDanmaku) DetailAction("检视弹幕", Icons.Default.Timeline, onInspectDanmaku)
                                DetailAction("高光切片", Icons.Default.ContentCut, onOpenClipDialog)
                                DetailAction("视频属性", Icons.Default.Info, onOpenProperties)
                                LibraryAiHighlightsAction {
                                    detailCoroutineScope.launch {
                                        highlightsFiles = withContext(Dispatchers.IO) { playbackRequestOf(summary).files }
                                    }
                                }
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text(
                                text = "转码与字幕",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppleColors.LabelTertiary,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                DetailAction("无损转 MP4", Icons.Default.Movie, onRemuxMp4, enabled = summary.segmentCount > 0)
                                DetailAction("MKV 软字幕", Icons.Default.Subtitles, onRemuxMkv)
                                DetailAction("弹幕硬压制", Icons.Default.LocalFireDepartment, onBurnDanmaku)
                                DetailAction("语音字幕", Icons.Default.Subtitles, {
                                    detailCoroutineScope.launch {
                                        subtitleFiles = withContext(Dispatchers.IO) { playbackRequestOf(summary).files }
                                    }
                                })
                            }
                        }
                    }
                }
            }
        }
        AppFeedbackToastHost(
            feedback = markerFeedback,
            onDismiss = { markerFeedback = null },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
private fun SessionStatColumn(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = label,
            fontSize = 10.5.sp,
            color = AppleColors.LabelTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = value,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = AppleColors.LabelPrimary,
            style = TabularNumberStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun SessionStatDivider() {
    Box(
        modifier = Modifier
            .padding(horizontal = 10.dp)
            .width(0.7.dp)
            .height(24.dp)
            .background(AppleColors.HairlineBorder.copy(alpha = 0.8f)),
    )
}

@Composable
private fun SessionMetaPill(text: String, tint: Color) {
    Box(
        modifier = Modifier
            .clip(AppDimens.RadiusPill)
            .background(tint.copy(alpha = if (AppleColors.isDark) 0.16f else 0.10f))
            .border(0.6.dp, tint.copy(alpha = 0.35f), AppDimens.RadiusPill)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = tint,
            style = TabularNumberStyle,
            maxLines = 1,
        )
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
        contentPadding = PaddingValues(horizontal = 11.dp),
        modifier = Modifier.height(33.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(13.5.dp),
        )
        Spacer(Modifier.width(5.dp))
        Text(label, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
internal fun LibraryAiHighlightsAction(onClick: () -> Unit) {
    val availability = com.liverec.desktop.analysis.AiHighlightsAvailability
    DetailAction(availability.actionLabel, Icons.Default.AutoAwesome,
        { if (availability.enabled) onClick() }, enabled = availability.enabled)
}

internal fun deleteSessionWithLease(sessionDir: File, recheck: () -> String?): String? {
    return try {
        val lease = MediaPathLeases.tryAcquire(MediaPathLeases.Kind.EXCLUSIVE, listOf(sessionDir))
            ?: return "该场次正在使用中，请等待转换、导出或字幕任务完成后再删除"
        lease.use {
            recheck()?.let { return it }
            sessionDir.deleteRecursively()
            if (sessionDir.exists()) "删除未完成，部分文件可能正被播放器或其他程序占用" else null
        }
    } catch (failure: IOException) {
        AppLog.w("LibraryScreen", "删除录制场次失败：${sessionDir.name}", failure)
        "无法删除该场次，请检查录制目录权限后重试"
    }
}

internal fun sessionDeleteBlockReason(
    sessionDir: File,
    activeRecordingPaths: Set<String>,
    activeConvertDirs: Set<File>,
    subtitleBusy: Boolean,
): String? {
    val canonical = runCatching { sessionDir.canonicalPath }.getOrElse { sessionDir.absolutePath }
    val activeCanonicalRecs = activeRecordingPaths.mapTo(mutableSetOf()) { p ->
        runCatching { File(p).canonicalPath }.getOrElse { File(p).absolutePath }
    }
    if (canonical in activeCanonicalRecs) {
        return "该场次正在录制中，请先停止录制后再删除"
    }
    val isConverting = activeConvertDirs.any { d ->
        val dc = runCatching { d.canonicalPath }.getOrElse { d.absolutePath }
        dc == canonical
    }
    if (isConverting) {
        return "该场次正在转封装或压制中，请先取消转换任务"
    }
    if (subtitleBusy) {
        return "该场次正在生成字幕，请先取消字幕任务"
    }
    return null
}

@Composable
private fun SessionMarkerDetailRow(
    marker: SessionMarker,
    playable: Boolean,
    editable: Boolean,
    onPlayAt: () -> Unit,
    onRename: (String) -> Unit,
    onRemove: () -> Unit,
) {
    var editing by remember(marker.id) { mutableStateOf(false) }
    var draft by remember(marker.id, marker.label) { mutableStateOf(marker.label) }
    val focusRequester = remember(marker.id) { FocusRequester() }
    LaunchedEffect(editing) {
        if (editing) runCatching { focusRequester.requestFocus() }
    }

    val rowShape = RoundedCornerShape(9.dp)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val clock = Format.formatClock(marker.positionMillis)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(
                if (hovered && !editing) AppleColors.SurfaceHover.copy(alpha = 0.6f)
                else AppleColors.CardBackground.copy(alpha = 0.72f),
            )
            .border(0.6.dp, AppleColors.HairlineBorder.copy(alpha = 0.7f), rowShape)
            .hoverable(interaction)
            .then(
                if (!editing && playable) {
                    Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(
                        interactionSource = interaction,
                        indication = null,
                        onClick = onPlayAt,
                    )
                } else Modifier,
            )
            .padding(horizontal = 9.dp, vertical = 6.dp)
            .testTag("session-detail-marker:${marker.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = clock,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            style = TabularNumberStyle,
            color = AppleColors.Accent,
            modifier = Modifier
                .clip(RoundedCornerShape(5.dp))
                .background(AppleColors.AccentSoft)
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
        val (sourceLabel, sourceColor, sourceBg) = when (marker.source) {
            MarkerSource.LIVE -> Triple("直播", AppleColors.SuccessText, StatusColors.LiveBg)
            MarkerSource.PLAYBACK -> Triple("书签", StatusColors.Info, StatusColors.InfoBg)
            MarkerSource.AUTO_PEAK -> Triple("高能峰值", StatusColors.Queued, StatusColors.QueuedBg)
        }
        Text(
            text = sourceLabel,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            color = sourceColor,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(sourceBg)
                .padding(horizontal = 5.dp, vertical = 1.5.dp),
        )
        if (editing) {
            fun commit() {
                val trimmed = draft.trim()
                if (trimmed.isNotEmpty() && trimmed != marker.label) {
                    onRename(trimmed)
                } else {
                    draft = marker.label
                }
                editing = false
            }
            BasicTextField(
                value = draft,
                onValueChange = { draft = it },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { commit() }),
                textStyle = TextStyle(
                    fontFamily = DesktopFontFamily,
                    fontSize = 12.sp,
                    color = AppleColors.LabelPrimary,
                ),
                cursorBrush = SolidColor(AppleColors.Accent),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .clip(RoundedCornerShape(5.dp))
                    .background(AppleColors.CardBackground)
                    .border(0.8.dp, AppleColors.Accent.copy(alpha = 0.65f), RoundedCornerShape(5.dp))
                    .padding(horizontal = 7.dp, vertical = 3.dp)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown) {
                            when (event.key) {
                                Key.Enter -> { commit(); true }
                                Key.Escape -> { draft = marker.label; editing = false; true }
                                else -> false
                            }
                        } else false
                    },
            )
            AppTooltip("保存标签名") {
                Box(
                    modifier = Modifier.size(22.dp).clip(RoundedCornerShape(6.dp))
                        .pointerHoverIcon(PointerIcon.Hand).clickable { commit() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Check, contentDescription = "保存", tint = AppleColors.Accent, modifier = Modifier.size(13.dp))
                }
            }
            AppTooltip("取消编辑") {
                Box(
                    modifier = Modifier.size(22.dp).clip(RoundedCornerShape(6.dp))
                        .pointerHoverIcon(PointerIcon.Hand).clickable { draft = marker.label; editing = false },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Close, contentDescription = "取消", tint = AppleColors.LabelTertiary, modifier = Modifier.size(13.dp))
                }
            }
        } else {
            Text(
                text = marker.label,
                fontSize = 12.sp,
                color = AppleColors.LabelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (editable) {
                AppTooltip("修改标签名称") {
                    Box(
                        modifier = Modifier.size(22.dp).clip(RoundedCornerShape(6.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { draft = marker.label; editing = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = "重命名", tint = AppleColors.LabelSecondary, modifier = Modifier.size(12.dp))
                    }
                }
                AppTooltip("删除此标签") {
                    Box(
                        modifier = Modifier.size(22.dp).clip(RoundedCornerShape(6.dp))
                            .pointerHoverIcon(PointerIcon.Hand).clickable(onClick = onRemove),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "删除", tint = AppleColors.DangerText, modifier = Modifier.size(13.dp))
                    }
                }
            }
            if (playable) {
                AppTooltip("从 $clock 开始播放") {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "跳转播放",
                        tint = if (hovered) AppleColors.Accent else AppleColors.LabelTertiary,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
    }
}
