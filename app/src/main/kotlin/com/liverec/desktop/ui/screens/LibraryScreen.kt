package com.liverec.desktop.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Healing
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick as accessibilityClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.data.MonitorConfig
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
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.softCardShadow
import com.liverec.desktop.ui.components.AvatarPaletteCache
import com.liverec.desktop.ui.components.CardDragGripBadge
import com.liverec.desktop.ui.components.DanmakuInspectorDialog
import com.liverec.desktop.ui.components.DesktopConfirmDialog
import com.liverec.desktop.ui.components.DesktopDropdown
import com.liverec.desktop.ui.components.DesktopFeedbackTone
import com.liverec.desktop.ui.components.DesktopFilterPill
import com.liverec.desktop.ui.components.DesktopGhostButton
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.DesktopTopBar
import com.liverec.desktop.ui.components.DockPreset
import com.liverec.desktop.ui.components.DockScope
import com.liverec.desktop.ui.components.DraggableCardGrid
import com.liverec.desktop.ui.components.FeedbackMessage
import com.liverec.desktop.ui.components.dockPointerTrack
import com.liverec.desktop.ui.components.LocalCard3dEffectsEnabled
import com.liverec.desktop.ui.components.LocalCardAmbientAnimating
import com.liverec.desktop.ui.components.LocalIsWindowResizing
import com.liverec.desktop.ui.components.LocalTabActive
import com.liverec.desktop.ui.components.MediaListItem
import com.liverec.desktop.ui.components.MediaLoadKind
import com.liverec.desktop.ui.components.MediaLoadPanel
import com.liverec.desktop.ui.components.MediaThumbnailPlaceholder
import com.liverec.desktop.ui.components.MediaViewSelector
import com.liverec.desktop.ui.components.PassAvatarBleed
import com.liverec.desktop.ui.components.PlatformBadge
import com.liverec.desktop.ui.components.PlatformBrandMotif
import com.liverec.desktop.ui.components.StatusBadgePill
import com.liverec.desktop.ui.components.SubtitleDialog
import com.liverec.desktop.ui.components.ThumbnailCache
import com.liverec.desktop.ui.components.VideoDurationBadge
import com.liverec.desktop.ui.components.ambientPhaseOffsetOf
import com.liverec.desktop.ui.components.appleCardSurface
import com.liverec.desktop.ui.components.applyVisibleSubsetOrder
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.ui.components.desktopSmoothWheelScroll
import com.liverec.desktop.ui.components.drawAmbientCrystalMotion
import com.liverec.desktop.ui.components.isDrillForwardTransition
import com.liverec.desktop.ui.components.luminous3dCard
import com.liverec.desktop.ui.components.pastelLightCardTint
import com.liverec.desktop.ui.components.rememberCardAmbientPhase
import com.liverec.desktop.ui.components.roomCardBackdrop
import com.liverec.desktop.ui.components.rememberRecordingPulseAllowed
import com.liverec.desktop.ui.components.rememberStreamerAvatarVisual
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.guide.GuideAnchorId
import com.liverec.desktop.ui.guide.guideAnchor
import com.liverec.desktop.ui.i18n.LibraryStrings
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.player.PlaybackRequest
import com.liverec.desktop.ui.player.VideoPropertiesDialog
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DarkAppColors
import com.liverec.desktop.ui.theme.PlatformBrand
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

private data class PendingBilibiliUploadTarget(
    val session: SessionSummary,
    val files: List<File>,
    val metadata: com.liverec.desktop.upload.BilibiliUploadMetadata,
    val totalBytes: Long,
)

private val libraryMediaLoadSemaphore = Semaphore(3)

internal enum class LibrarySessionSort {
    RECENT,
    DURATION,
    SIZE,
}

/**
 * 录播媒体库。
 *
 * 两级结构：**主播分组 → 该房间的录播场次**。
 * 保留一级主播融合通票视觉语言，二级整合顶栏返回、排序/搜索、多选批量处置与精细弹出详情卡片。
 */
@Composable
fun LibraryScreen(
    onRequestPlay: (PlaybackRequest) -> Unit = {},
    targetRoomKey: String? = null,
    targetRoomNonce: Int = 0,
    onTargetRoomConsumed: () -> Unit = {},
    onOpenSubtitleSettings: (() -> Unit)? = null,
    onStartPlayerDemoGuide: (() -> Unit)? = null,
) {
    val config by MonitorHost.store.config.collectAsState()
    val keepForeverRoomKeys by remember {
        MonitorHost.streamers
            .map { list ->
                list.asSequence()
                    .filter { it.keepForever }
                    .mapTo(HashSet()) { "${it.platform.key}:${it.roomId}" } as Set<String>
            }
            .distinctUntilChanged()
    }.collectAsState(initial = emptySet())
    val activeSessionKeys by remember {
        RecordingController.sessions
            .map { list -> list.mapTo(HashSet(list.size)) { it.key } as Set<String> }
            .distinctUntilChanged()
    }.collectAsState(initial = emptySet())
    val activeRecordingPaths by remember {
        RecordingController.sessions
            .map { list -> list.mapNotNullTo(HashSet(list.size)) { it.sessionDir?.absolutePath } as Set<String> }
            .distinctUntilChanged()
            .map { paths ->
                paths.mapTo(HashSet(paths.size)) { RecordingStorage.normalizePathKey(it) } as Set<String>
            }
            .flowOn(Dispatchers.IO)
    }.collectAsState(initial = emptySet())
    val directory by RoomDirectory.entries.collectAsState()
    val allowMotion = rememberRecordingPulseAllowed()

    LibraryWorkbench(
        config = config,
        keepForeverRoomKeys = keepForeverRoomKeys,
        activeSessionKeys = activeSessionKeys,
        activeRecordingPaths = activeRecordingPaths,
        directory = directory,
        allowMotion = allowMotion,
        onUpdateRoomOrder = { nextOrder ->
            MonitorHost.store.updateConfig { it.copy(libraryRoomOrder = nextOrder) }
        },
        onRequestPlay = onRequestPlay,
        targetRoomKey = targetRoomKey,
        targetRoomNonce = targetRoomNonce,
        onTargetRoomConsumed = onTargetRoomConsumed,
        onOpenSubtitleSettings = onOpenSubtitleSettings,
        onStartPlayerDemoGuide = onStartPlayerDemoGuide,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LibraryWorkbench(
    config: MonitorConfig = MonitorConfig(),
    keepForeverRoomKeys: Set<String> = emptySet(),
    activeSessionKeys: Set<String> = emptySet(),
    activeRecordingPaths: Set<String> = emptySet(),
    directory: Map<String, RoomDirectory.Entry> = emptyMap(),
    allowMotion: Boolean = true,
    resolveRoomAvatars: Boolean = true,
    onUpdateRoomOrder: (List<String>) -> Unit = {},
    onRequestPlay: (PlaybackRequest) -> Unit = {},
    targetRoomKey: String? = null,
    targetRoomNonce: Int = 0,
    onTargetRoomConsumed: () -> Unit = {},
    onOpenSubtitleSettings: (() -> Unit)? = null,
    onStartPlayerDemoGuide: (() -> Unit)? = null,
) {
    val strings = LocalAppStrings.current
    val ls = strings.library
    val tabActive = LocalTabActive.current
    val isWindowResizing = LocalIsWindowResizing.current
    val normalizedActiveRecordingPaths = remember(activeRecordingPaths) {
        if (activeRecordingPaths.isEmpty()) {
            emptySet()
        } else {
            activeRecordingPaths.mapTo(HashSet(activeRecordingPaths.size)) { RecordingStorage.normalizePathKey(it) }
        }
    }
    fun isSessionRecording(dir: File): Boolean =
        normalizedActiveRecordingPaths.isNotEmpty() &&
            RecordingStorage.normalizePathKey(dir) in normalizedActiveRecordingPaths

    val coroutineScope = rememberCoroutineScope()
    val reloadMutex = remember { Mutex() }
    var refreshTrigger by remember { mutableIntStateOf(0) }
    val storageRevision by RecordingStorage.revision.collectAsState()
    val initialRootKey = remember(storageRevision) { RecordingStorage.root().absolutePath }
    val cachedSessions = remember(initialRootKey) { MediaScreenCache.librarySessionsByRoot[initialRootKey] }
    var sessions by remember(initialRootKey) { mutableStateOf(cachedSessions.orEmpty()) }
    var loaded by remember(initialRootKey) { mutableStateOf(cachedSessions != null) }
    var scanning by remember { mutableStateOf(false) }
    var scanError by remember(initialRootKey) { mutableStateOf<Throwable?>(null) }
    var handledRefreshTrigger by remember(initialRootKey) { mutableIntStateOf(0) }
    val latestTabActive by rememberUpdatedState(tabActive)
    var viewMode by remember { mutableStateOf(MediaViewMode.Grid) }
    var sortMode by remember { mutableStateOf(LibrarySessionSort.RECENT) }

    var selectedPlatformKey by remember { mutableStateOf<String?>(null) }
    var openRoomKey by remember { mutableStateOf<String?>(null) }
    var pendingTargetRoomKey by remember { mutableStateOf<String?>(null) }

    // 提升至进程级 MediaScreenCache 按根目录保留：首帧同步命中已预热 FFmpeg 路径，避免初值翻转引发整屏卡片二次重探
    val initialFfmpegPath = remember(config.ffmpegPath) {
        FFmpegEngine.peekCachedFfmpegPath(config.ffmpegPath) ?: config.ffmpegPath
    }
    val ffmpegPath by produceState(initialValue = initialFfmpegPath, key1 = config.ffmpegPath) {
        value = withContext(Dispatchers.IO) { FFmpegEngine.resolveFfmpegPath(config.ffmpegPath) }
    }
    val mediaCache = remember(initialRootKey) { MediaScreenCache.libraryMediaCacheFor(initialRootKey) }
    var mediaDurationRevision by remember(initialRootKey) { mutableIntStateOf(0) }
    val durationResolveSignal = remember(initialRootKey) {
        MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    }
    val latestSortMode by rememberUpdatedState(sortMode)
    LaunchedEffect(durationResolveSignal) {
        durationResolveSignal.collect {
            if (latestSortMode != LibrarySessionSort.DURATION) return@collect
            // 120ms 合批防抖：避免一屏 8~12 张卡并发解析完时长时连环重排 10 次
            delay(120L)
            if (latestSortMode == LibrarySessionSort.DURATION) {
                mediaDurationRevision++
            }
        }
    }
    val onMediaDurationResolved = remember(durationResolveSignal) {
        {
            if (latestSortMode == LibrarySessionSort.DURATION) {
                durationResolveSignal.tryEmit(Unit)
            }
            Unit
        }
    }

    val roomGridState = rememberLazyGridState()
    val sessionGridState = rememberLazyGridState()

    var searchQuery by remember { mutableStateOf("") }
    var debouncedQuery by remember { mutableStateOf("") }
    LaunchedEffect(searchQuery) {
        if (searchQuery.isBlank()) {
            debouncedQuery = ""
        } else {
            delay(150L)
            debouncedQuery = searchQuery
        }
    }

    var selectionMode by remember { mutableStateOf(false) }
    var selectedSessionPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var batchDeleteConfirming by remember { mutableStateOf<List<SessionSummary>?>(null) }
    var batchDeleting by remember { mutableStateOf(false) }

    var sessionToDelete by remember { mutableStateOf<SessionSummary?>(null) }
    var burnOptionsDialog by remember { mutableStateOf<BurnDanmakuDialogState?>(null) }
    var inspectingDanmakuSession by remember { mutableStateOf<SessionSummary?>(null) }
    var propertiesDialogTarget by remember { mutableStateOf<Pair<SessionSummary, List<File>>?>(null) }
    var subtitleDialogTarget by remember { mutableStateOf<Pair<SessionSummary, List<File>>?>(null) }
    var uploadBilibiliTarget by remember { mutableStateOf<PendingBilibiliUploadTarget?>(null) }

    var detailPath by remember { mutableStateOf<String?>(null) }
    var detailVisible by remember { mutableStateOf(false) }
    var lastOpenedCardPath by remember { mutableStateOf<String?>(null) }
    val sessionFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    fun focusRequesterFor(path: String): FocusRequester =
        sessionFocusRequesters.getOrPut(path) { FocusRequester() }

    var feedback by remember { mutableStateOf<FeedbackMessage?>(null) }

    fun dismissDetailAnimated(immediate: Boolean = false) {
        if (immediate || !allowMotion) {
            detailVisible = false
            detailPath = null
        } else {
            detailVisible = false
            coroutineScope.launch {
                delay(AppMotion.ModalFadeMs.toLong())
                if (!detailVisible) {
                    detailPath = null
                }
            }
        }
    }

    fun openDetailFor(path: String) {
        lastOpenedCardPath = path
        detailPath = path
        detailVisible = true
    }

    fun launchPlayback(dismissDetailFirst: Boolean = false, buildRequest: () -> PlaybackRequest) {
        coroutineScope.launch {
            val req = withContext(Dispatchers.IO) { buildRequest() }
            if (req.files.isEmpty()) {
                feedback = FeedbackMessage(DesktopFeedbackTone.Warning, ls.toastNoPlayableVideo)
            } else {
                if (dismissDetailFirst) dismissDetailAnimated(immediate = true)
                onRequestPlay(req)
            }
        }
    }

    fun openPropertiesAsync(summary: SessionSummary) {
        coroutineScope.launch {
            val files = withContext(Dispatchers.IO) { playbackRequestOf(summary).files }
            if (latestTabActive) propertiesDialogTarget = summary to files
        }
    }

    fun openSubtitlesAsync(summary: SessionSummary) {
        coroutineScope.launch {
            val files = withContext(Dispatchers.IO) { playbackRequestOf(summary).files }
            if (latestTabActive) subtitleDialogTarget = summary to files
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
        strings = ls,
    ) ?: when {
        EditingExportController.isSessionBusy(dir) -> ls.deleteBusyExporting
        com.liverec.desktop.upload.BilibiliUploadController.isSessionBusy(dir) -> ls.deleteBusyGeneric
        else -> null
    }

    fun requestDeleteSession(summary: SessionSummary) {
        coroutineScope.launch {
            val blocked = withContext(Dispatchers.IO) {
                try {
                    deleteBlockReasonFor(summary.dir)
                } catch (failure: IOException) {
                    AppLog.w("LibraryScreen", "无法检查录制场次占用：${summary.dir.name}", failure)
                    ls.deleteCheckPermissionError
                }
            }
            if (!latestTabActive) return@launch
            if (blocked != null) {
                feedback = FeedbackMessage(DesktopFeedbackTone.Warning, blocked)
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
            if (latestTabActive) burnOptionsDialog = BurnDanmakuDialogState(summary, counts)
        }
    }

    val markerRevision by SessionMarkerStore.revision.collectAsState()

    // 按需异步构建每场打点标签检索索引：仅用户输入搜索词时才读取各场 markers.json，杜绝切回媒体库空搜时扫描数百文件
    var markerSearchIndex by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var markerIndexKey by remember { mutableStateOf<Pair<List<SessionSummary>, Long>?>(null) }
    val searchActive = debouncedQuery.isNotBlank()
    LaunchedEffect(sessions, markerRevision, searchActive) {
        if (!searchActive) return@LaunchedEffect
        val snapshot = sessions
        val desiredKey = snapshot to markerRevision
        if (markerIndexKey == desiredKey) return@LaunchedEffect
        if (snapshot.isEmpty()) {
            markerSearchIndex = emptyMap()
            markerIndexKey = desiredKey
        } else {
            markerSearchIndex = withContext(Dispatchers.IO) {
                buildMap(snapshot.size) {
                    snapshot.forEach { s ->
                        val labelsText = SessionMarkerStore.read(s.dir)
                            .takeIf { it.isNotEmpty() }
                            ?.joinToString(" ") { it.label }
                        if (!labelsText.isNullOrBlank()) {
                            put(s.dir.absolutePath, labelsText)
                        }
                    }
                }
            }
            markerIndexKey = desiredKey
        }
    }

    // 供「一级/二级搜索」筛选后或转换变化时追踪当前页活跃任务目录，并在任务结束时自动刷新列表
    val convertTasks by ConversionController.tasks.collectAsState()
    val convertingPhaseByCanonicalPath by remember {
        derivedStateOf {
            buildMap {
                convertTasks.forEach { task ->
                    if (task.phase == ConvertPhase.QUEUED || task.phase == ConvertPhase.RUNNING) {
                        val key = safeCanonicalPath(task.sessionDir)
                        if (this[key] != ConvertPhase.RUNNING) {
                            put(key, task.phase)
                        }
                    }
                }
            }
        }
    }
    var previousConvertingPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(convertingPhaseByCanonicalPath) {
        val current = convertingPhaseByCanonicalPath.keys
        if ((previousConvertingPaths - current).isNotEmpty()) {
            refreshTrigger++
        }
        previousConvertingPaths = current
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
            val revAtStart = RecordingStorage.revision.value
            val (scannedRootPath, fresh) = withContext(Dispatchers.IO) {
                val root = RecordingStorage.root()
                requireReadableMediaDirectory(root, ls)
                val list = RecordingStorage.sessions(root)
                currentCoroutineContext().ensureActive()
                val rootPath = root.absolutePath
                if (RecordingStorage.root().absolutePath == rootPath) {
                    MediaScreenCache.putLibrarySessions(rootPath, list, revAtStart)
                }
                rootPath to list
            }
            if (scannedRootPath == RecordingStorage.root().absolutePath) {
                sessions = fresh
                loaded = true
            }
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
        debouncedQuery = ""
        selectionMode = false
        selectedSessionPaths = emptySet()
        detailVisible = false
        detailPath = null
        lastOpenedCardPath = null
        sessionToDelete = null
        batchDeleteConfirming = null
        burnOptionsDialog = null
        inspectingDanmakuSession = null
        propertiesDialogTarget = null
        subtitleDialogTarget = null
        uploadBilibiliTarget = null
        pendingTargetRoomKey = target
        openRoomKey = target
        refreshTrigger++
        onTargetRoomConsumed()
    }

    LaunchedEffect(sessions) {
        val livePaths = sessions.mapTo(HashSet()) { it.dir.absolutePath }
        mediaCache.keys.retainAll(livePaths)
    }

    LaunchedEffect(detailPath, loaded, sessions) {
        val path = detailPath ?: return@LaunchedEffect
        if (loaded && sessions.none { it.dir.absolutePath == path }) {
            detailVisible = false
            detailPath = null
            lastOpenedCardPath = null
        }
    }

    LaunchedEffect(refreshTrigger, storageRevision, tabActive, initialRootKey) {
        if (!tabActive) return@LaunchedEffect
        val rootPath = RecordingStorage.root().absolutePath
        val manualRefresh = refreshTrigger != handledRefreshTrigger
        val cacheFresh = !manualRefresh &&
            loaded &&
            MediaScreenCache.isLibraryCacheFresh(rootPath, storageRevision)
        if (!cacheFresh) {
            handledRefreshTrigger = refreshTrigger
            reload(force = true)
        }
    }

    LaunchedEffect(tabActive, initialRootKey, activeSessionKeys.isNotEmpty() || normalizedActiveRecordingPaths.isNotEmpty()) {
        if (tabActive && (activeSessionKeys.isNotEmpty() || normalizedActiveRecordingPaths.isNotEmpty())) {
            while (true) {
                delay(15_000)
                reload()
            }
        }
    }

    // 切离保活页时收起本页临时弹窗，防止窗口级 Dialog 跨页悬浮在新页签上方
    LaunchedEffect(tabActive) {
        if (!tabActive) {
            detailVisible = false
            detailPath = null
            sessionToDelete = null
            batchDeleteConfirming = null
            burnOptionsDialog = null
            inspectingDanmakuSession = null
            propertiesDialogTarget = null
            subtitleDialogTarget = null
            uploadBilibiliTarget = null
        }
    }

    val totalOccupiedBytes = remember(sessions) { sessions.sumOf { it.occupiedBytes } }

    val tabs = remember(sessions, ls) {
        platformTabsOf(
            counts = roomCountsOf(sessions),
            totalCount = roomCountTotal(sessions),
            allLabel = ls.platformFilterAll,
            platformLabel = { ls.platformNames[it] ?: it.displayName },
        )
    }
    val selectedPlatform = selectedPlatformKey?.let { PlatformId.fromKey(it) }
    val platform = resolveSelectedPlatform(tabs, selectedPlatform)
    LaunchedEffect(platform) {
        if (platform != selectedPlatform) selectedPlatformKey = platform?.key
    }

    val visibleSessions = remember(sessions, platform, debouncedQuery, directory, markerSearchIndex, ls) {
        val byPlatform = filterSessionsByPlatform(sessions, platform)
        val trimmed = debouncedQuery.trim()
        if (trimmed.isEmpty()) byPlatform else byPlatform.filter { s ->
            val labels = roomLabelsOf(s, directory, ls)
            labels.main.contains(trimmed, ignoreCase = true) ||
                labels.sub.contains(trimmed, ignoreCase = true) ||
                s.roomId.contains(trimmed, ignoreCase = true) ||
                (s.meta?.roomTitle?.contains(trimmed, ignoreCase = true) == true) ||
                s.dir.name.contains(trimmed, ignoreCase = true) ||
                (markerSearchIndex[s.dir.absolutePath]?.contains(trimmed, ignoreCase = true) == true)
        }
    }
    val rawAllGroups = remember(sessions) { groupSessions(sessions) }
    val rawGroups = remember(visibleSessions, rawAllGroups, platform, debouncedQuery) {
        if (platform == null && debouncedQuery.isBlank()) rawAllGroups else groupSessions(visibleSessions)
    }
    val groups = remember(rawGroups, config.libraryRoomOrder) {
        applyRoomGroupOrder(rawGroups, config.libraryRoomOrder)
    }
    val allGroups = remember(rawAllGroups, config.libraryRoomOrder) {
        applyRoomGroupOrder(rawAllGroups, config.libraryRoomOrder)
    }
    val openGroup = resolveVisibleMediaRoom(openRoomKey, groups)
    val contentState = mediaLoadState(
        loaded && !(scanning && sessions.isEmpty()),
        scanError,
        visibleSessions.size,
        debouncedQuery.ifBlank { if (platform != null) "filter" else "" },
    )

    val hasBlockingOverlay = detailPath != null ||
        sessionToDelete != null ||
        batchDeleteConfirming != null ||
        burnOptionsDialog != null ||
        inspectingDanmakuSession != null ||
        propertiesDialogTarget != null ||
        subtitleDialogTarget != null ||
        uploadBilibiliTarget != null

    // 切换主播房间时回到顶部并清理多选状态；同时把键盘焦点引回工作台以便 Esc 返回
    val workbenchFocusRequester = remember { FocusRequester() }
    var hadBlockingOverlay by remember { mutableStateOf(false) }
    LaunchedEffect(hasBlockingOverlay, tabActive) {
        if (!tabActive) return@LaunchedEffect
        if (hasBlockingOverlay) {
            hadBlockingOverlay = true
        } else if (hadBlockingOverlay) {
            hadBlockingOverlay = false
            val returnPath = lastOpenedCardPath
            lastOpenedCardPath = null
            withFrameNanos { }
            val requester = returnPath?.let { sessionFocusRequesters[it] }
            val cardFocused = requester != null && runCatching { requester.requestFocus() }.isSuccess
            if (!cardFocused) {
                runCatching { workbenchFocusRequester.requestFocus() }
            }
        }
    }
    LaunchedEffect(openRoomKey, tabActive) {
        selectionMode = false
        selectedSessionPaths = emptySet()
        sessionFocusRequesters.clear()
        if (openRoomKey != null) {
            sessionGridState.scrollToItem(0)
            if (tabActive) {
                withFrameNanos { }
                runCatching { workbenchFocusRequester.requestFocus() }
            }
        }
    }
    LaunchedEffect(debouncedQuery, sortMode) {
        if (openRoomKey != null) {
            sessionGridState.scrollToItem(0)
        }
    }
    LaunchedEffect(selectionMode, tabActive) {
        if (tabActive && !selectionMode && openGroup != null && !hasBlockingOverlay) {
            withFrameNanos { }
            runCatching { workbenchFocusRequester.requestFocus() }
        }
    }

    // 多选集合保持在当前可见场次子集内
    LaunchedEffect(openGroup?.sessions) {
        val valid = openGroup?.sessions?.mapTo(HashSet()) { it.dir.absolutePath } ?: emptySet()
        selectedSessionPaths = selectedSessionPaths.intersect(valid)
    }

    // 异步补齐库中所有主播的真实网络头像与资料（仅前台活跃时触发，阶段 2 后台预热零网络请求）
    LaunchedEffect(groups, resolveRoomAvatars, tabActive) {
        if (!resolveRoomAvatars || !tabActive) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            groups.forEach { g ->
                if (RoomDirectory.avatarUrlOf(g.key) == null) {
                    runCatching { RoomDirectory.resolve(g.platformKey, g.roomId) }
                }
            }
        }
    }

    // 第二级里把最后一场删掉之后自动退回第一级
    LaunchedEffect(openRoomKey, allGroups, loaded, scanError, scanning, pendingTargetRoomKey) {
        if (pendingTargetRoomKey == null) {
            val resolvedKey = resolveOpenRoomKey(openRoomKey, allGroups, loaded && scanError == null && !scanning)
            if (resolvedKey != openRoomKey) openRoomKey = resolvedKey
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(workbenchFocusRequester)
            .focusable()
            .onKeyEvent { event ->
                if (!hasBlockingOverlay &&
                    event.type == KeyEventType.KeyDown &&
                    event.key == Key.Escape
                ) {
                    when {
                        selectionMode -> {
                            selectionMode = false
                            selectedSessionPaths = emptySet()
                            true
                        }
                        openGroup != null -> {
                            openRoomKey = null
                            true
                        }
                        else -> false
                    }
                } else {
                    false
                }
            },
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // ---------------- 统一桌面顶栏（二级自动切为带返回的房间顶栏） ----------------
            val openLabels = openGroup?.let { g ->
                g.sessions.firstOrNull()?.let { roomLabelsOf(it, directory, ls) }
                    ?: roomLabelsOf(g.platformKey, g.roomId, null, directory, ls)
            }
            val openPlatformName = openGroup?.let { g ->
                PlatformId.fromKey(g.platformKey)?.let { ls.platformNames[it] ?: it.displayName } ?: g.platformKey
            }
            DesktopTopBar(
                modifier = Modifier.guideAnchor(GuideAnchorId.LIBRARY_TOP_BAR),
                title = openLabels?.main ?: strings.navLibrary,
                subtitle = if (openGroup != null && openPlatformName != null && openLabels != null) {
                    ls.roomTopbarSubtitle(
                        openPlatformName,
                        openLabels.sub,
                        roomGroupBadge(openGroup, ls),
                        Format.formatBytes(openGroup.occupiedBytes),
                    )
                } else {
                    ls.topbarSubtitle(
                        roomCountTotal(sessions),
                        sessions.size,
                        Format.formatBytes(totalOccupiedBytes),
                        scanning,
                    )
                },
                onBack = if (openGroup != null) {
                    {
                        selectionMode = false
                        selectedSessionPaths = emptySet()
                        openRoomKey = null
                    }
                } else null,
                actions = {
                    AppTooltip(ls.recoverTooltip) {
                        DesktopGhostButton(
                            hoverWash = true,
                            modifier = Modifier.guideAnchor(GuideAnchorId.LIBRARY_RECOVER_ORPHANS),
                            onClick = {
                                coroutineScope.launch {
                                    val recovered = withContext(Dispatchers.IO) {
                                        RecordingStorage.recoverOrphans(
                                            excludedSessionDirs = RecordingController.activeSessionPaths(),
                                            migrateLegacy = false,
                                        )
                                    }
                                    feedback = if (recovered > 0) {
                                        FeedbackMessage(DesktopFeedbackTone.Success, ls.recoverResultFound(recovered))
                                    } else {
                                        FeedbackMessage(DesktopFeedbackTone.Info, ls.recoverResultClean)
                                    }
                                    refreshTrigger++
                                }
                            },
                        ) {
                            Icon(Icons.Default.Healing, contentDescription = null, modifier = Modifier.size(15.dp), tint = AppleColors.LabelSecondary)
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(ls.actionRecoverSegments, maxLines = 1)
                        }
                    }
                    AppTooltip(ls.recordingsFolderTooltip(initialRootKey)) {
                        DesktopGhostButton(
                            hoverWash = true,
                            onClick = { coroutineScope.launch(Dispatchers.IO) { DesktopUtils.openDirectory(RecordingStorage.root()) } },
                        ) {
                            Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(15.dp), tint = AppleColors.LabelSecondary)
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(ls.actionRecordingsFolder, maxLines = 1)
                        }
                    }
                    AppTooltip(ls.actionRefreshTooltip) {
                        IconButton(
                            onClick = {
                                mediaCache.clear()
                                refreshTrigger++
                            },
                            modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = ls.actionRefresh, tint = AppleColors.LabelSecondary)
                        }
                    }
                },
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 14.dp)
                    .guideAnchor(GuideAnchorId.LIBRARY_CONTENT_AREA),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // ---------------- 搜索栏 + 按层级自动切换的控制条 ----------------
                FlowRow(
                    modifier = Modifier.fillMaxWidth().guideAnchor(GuideAnchorId.LIBRARY_SEARCH_BAR),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppSearchField(
                        value = searchQuery,
                        onValueChange = {
                            searchQuery = it
                            if (it.isBlank()) debouncedQuery = ""
                        },
                        placeholder = ls.searchPlaceholder,
                        shape = AppDimens.RadiusPill,
                        modifier = Modifier.width(240.dp).align(Alignment.CenterVertically),
                    )

                    if (openGroup != null) {
                        Box(Modifier.align(Alignment.CenterVertically)) {
                            MediaViewSelector(viewMode) { viewMode = it }
                        }
                        DesktopDropdown(
                            options = LibrarySessionSort.entries,
                            selected = sortMode,
                            labelFor = {
                                when (it) {
                                    LibrarySessionSort.RECENT -> ls.sortRecent
                                    LibrarySessionSort.DURATION -> ls.sortDuration
                                    LibrarySessionSort.SIZE -> ls.sortSize
                                }
                            },
                            onSelect = { sortMode = it },
                            modifier = Modifier.widthIn(min = 112.dp, max = 148.dp).align(Alignment.CenterVertically),
                        )
                        Box(Modifier.align(Alignment.CenterVertically)) {
                            DesktopFilterPill(
                                selected = selectionMode,
                                onClick = {
                                    selectionMode = !selectionMode
                                    if (!selectionMode) selectedSessionPaths = emptySet()
                                },
                                label = if (selectionMode) ls.multiSelectDone else ls.multiSelectEnter,
                            )
                        }
                    } else if (tabs.size > 1) {
                        // 一级才显示平台筛选条，进入二级主播房间后彻底收起避免错点跳回
                        DockScope(preset = DockPreset.FilterBar) { platformDock ->
                            FlowRow(
                                modifier = Modifier
                                    .align(Alignment.CenterVertically)
                                    .dockPointerTrack(platformDock),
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
                }

                // ---------------- 二级多选批量操作条 ----------------
                AnimatedVisibility(
                    visible = openGroup != null && selectionMode && contentState == MediaLoadState.Ready,
                    enter = expandVertically(tween(AppMotion.QuickDurationMs)) + fadeIn(tween(AppMotion.QuickDurationMs)),
                    exit = shrinkVertically(tween(AppMotion.QuickDurationMs)) + fadeOut(tween(AppMotion.QuickDurationMs)),
                ) {
                    val roomSessions = openGroup?.sessions.orEmpty()
                    val selectedItems = remember(roomSessions, selectedSessionPaths) {
                        roomSessions.filter { it.dir.absolutePath in selectedSessionPaths }
                    }
                    val remuxTargets = remember(selectedItems, normalizedActiveRecordingPaths) {
                        selectedItems.filter { it.segmentCount > 0 && !isSessionRecording(it.dir) }
                    }
                    val selectedBytes = remember(selectedItems) { selectedItems.sumOf { it.occupiedBytes } }
                    val allSelected = roomSessions.isNotEmpty() && selectedItems.size == roomSessions.size

                    DockScope(preset = DockPreset.CompactToolbar) { bulkDock ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(AppDimens.RadiusControl)
                            .background(AppleColors.SubPanelBackground)
                            .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusControl)
                            .dockPointerTrack(bulkDock)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DesktopGhostButton(
                            hoverWash = true,
                            enabled = !batchDeleting,
                            onClick = {
                                selectedSessionPaths = if (allSelected) {
                                    emptySet()
                                } else {
                                    roomSessions.mapTo(HashSet()) { it.dir.absolutePath }
                                }
                            },
                        ) {
                            Text(if (allSelected) ls.multiSelectClear else ls.multiSelectAll, fontSize = 12.sp)
                        }
                        Text(
                            text = if (selectedItems.isEmpty()) ls.multiSelectCount(0)
                            else "${ls.multiSelectCount(selectedItems.size)} · ${Format.formatBytes(selectedBytes)}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            style = TabularNumberStyle,
                            color = AppleColors.LabelSecondary,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        DesktopSecondaryButton(
                            onClick = {
                                if (batchDeleting || remuxTargets.isEmpty()) return@DesktopSecondaryButton
                                remuxTargets.forEach { ConversionController.enqueueRemuxMp4(it.dir) }
                                feedback = FeedbackMessage(DesktopFeedbackTone.Success, ls.multiSelectRemuxQueued(remuxTargets.size))
                                selectionMode = false
                                selectedSessionPaths = emptySet()
                            },
                            enabled = !batchDeleting && remuxTargets.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                        ) {
                            Icon(Icons.Default.Movie, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(ls.multiSelectRemuxMp4, fontSize = 12.sp)
                        }
                        DesktopSecondaryButton(
                            onClick = {
                                if (!batchDeleting && selectedItems.isNotEmpty()) {
                                    batchDeleteConfirming = selectedItems
                                }
                            },
                            enabled = !batchDeleting && selectedItems.isNotEmpty(),
                            danger = true,
                            contentPadding = PaddingValues(horizontal = 10.dp),
                        ) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(ls.multiSelectDelete, fontSize = 12.sp)
                        }
                    }
                    }
                }

                // ---------------- 两级内容与状态平滑过渡 ----------------
                AnimatedContent(
                    targetState = contentState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    transitionSpec = {
                        if (isWindowResizing || !allowMotion) {
                            EnterTransition.None togetherWith ExitTransition.None
                        } else {
                            fadeIn(AppMotion.quickTween(160)) togetherWith fadeOut(AppMotion.quickExitTween(100))
                        }
                    },
                    label = "library_load_state",
                ) { state ->
                    if (state != MediaLoadState.Ready) {
                        MediaLoadPanel(
                            state = state,
                            kind = "录播",
                            error = scanError,
                            modifier = Modifier.fillMaxSize(),
                            onRetry = { refreshTrigger++ },
                            onClear = {
                                searchQuery = ""
                                debouncedQuery = ""
                                selectedPlatformKey = null
                            },
                            loadKind = MediaLoadKind.LIBRARY,
                            emptyAction = {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    DesktopSecondaryButton(
                                        onClick = { onNavRequested?.invoke(NavItem.MONITOR) },
                                    ) {
                                        Text(ls.actionGoToMonitor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (onStartPlayerDemoGuide != null) {
                                        DesktopSecondaryButton(
                                            onClick = onStartPlayerDemoGuide,
                                            modifier = Modifier.testTag("library-empty-demo-player-guide"),
                                        ) {
                                            Text(tr("体验示例录像（播放器引导）"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            },
                        )
                    } else {
                        val onOpenRoom = remember { { key: String -> openRoomKey = key } }
                        val onInspectRoomLatestDanmaku = remember {
                            { targetGroup: RoomGroup ->
                                targetGroup.sessions.maxByOrNull { it.startedAtMillis }?.let {
                                    inspectingDanmakuSession = it
                                }
                                Unit
                            }
                        }
                        val onResetRoomOrder = remember(onUpdateRoomOrder) {
                            { onUpdateRoomOrder(emptyList()) }
                        }
                        val canResetRoomOrder = config.libraryRoomOrder.isNotEmpty()
                        AnimatedContent(
                            targetState = openGroup,
                            modifier = Modifier.fillMaxSize(),
                            contentKey = { it?.key },
                            transitionSpec = {
                                if (isWindowResizing || !allowMotion) {
                                    EnterTransition.None togetherWith ExitTransition.None
                                } else {
                                    AppMotion.drillTransitionSpec(
                                        isForward = isDrillForwardTransition(initialState != null, targetState != null),
                                    )
                                }
                            },
                            label = "library_drill_transition",
                        ) { group ->
                            if (group == null) {
                                // 离散列数跳过边界：同列数分桶内拉伸窗口时仅计算 columns，完整跳过整网格重组。
                                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                                    val columns = if (maxWidth < 560.dp) 1 else maxOf(2, (maxWidth / 410.dp).toInt())
                                    LibraryRoomGroupsGrid(
                                        columns = columns,
                                        groups = groups,
                                        allGroups = allGroups,
                                        roomGridState = roomGridState,
                                        directory = directory,
                                        activeSessionKeys = activeSessionKeys,
                                        normalizedActiveRecordingPaths = normalizedActiveRecordingPaths,
                                        keepForeverRoomKeys = keepForeverRoomKeys,
                                        allowMotion = allowMotion,
                                        canResetOrder = canResetRoomOrder,
                                        onOpenRoom = onOpenRoom,
                                        onInspectLatestDanmaku = onInspectRoomLatestDanmaku,
                                        onUpdateRoomOrder = onUpdateRoomOrder,
                                        onResetOrder = onResetRoomOrder,
                                    )
                                }
                            } else {
                                Box(modifier = Modifier.fillMaxSize()) {
                                    RoomSessionsGrid(
                                        group = group,
                                        directory = directory,
                                        ffmpegPath = ffmpegPath,
                                        mediaCache = mediaCache,
                                        mediaDurationRevision = mediaDurationRevision,
                                        onMediaDurationResolved = onMediaDurationResolved,
                                        markerRevision = markerRevision,
                                        isKeepForever = "${group.platformKey}:${group.roomId}" in keepForeverRoomKeys,
                                        activeRecordingPaths = normalizedActiveRecordingPaths,
                                        sortMode = sortMode,
                                        selectionMode = selectionMode,
                                        selectedSessionPaths = selectedSessionPaths,
                                        convertingPhaseByCanonicalPath = convertingPhaseByCanonicalPath,
                                        allowMotion = allowMotion,
                                        onToggleSelect = { path ->
                                            if (!batchDeleting) {
                                                selectedSessionPaths = if (path in selectedSessionPaths) {
                                                    selectedSessionPaths - path
                                                } else {
                                                    selectedSessionPaths + path
                                                }
                                            }
                                        },
                                        focusRequesterFor = ::focusRequesterFor,
                                        onPlay = { summary -> launchPlayback { playbackRequestOf(summary) } },
                                        onPlayAt = { summary, marker -> launchPlayback { playbackRequestOf(summary, marker) } },
                                        onOpenDetail = { openDetailFor(it) },
                                        onOpenClipDialog = { summary -> launchPlayback { playbackRequestOf(summary, isClipping = true) } },
                                        onOpenFolder = { summary ->
                                            coroutineScope.launch(Dispatchers.IO) { DesktopUtils.openDirectory(summary.dir) }
                                        },
                                        onRemuxMp4 = { summary ->
                                            if (isSessionRecording(summary.dir)) {
                                                feedback = FeedbackMessage(DesktopFeedbackTone.Warning, ls.pillRecordingNowFull)
                                            } else {
                                                ConversionController.enqueueRemuxMp4(summary.dir)
                                                feedback = FeedbackMessage(DesktopFeedbackTone.Success, ls.toastRemuxMp4Queued)
                                            }
                                        },
                                        onUploadBilibili = { summary ->
                                            if (isSessionRecording(summary.dir)) {
                                                feedback = FeedbackMessage(DesktopFeedbackTone.Warning, ls.pillRecordingNowFull)
                                            } else {
                                                coroutineScope.launch {
                                                    val prepared = withContext(Dispatchers.IO) {
                                                        val files = com.liverec.desktop.upload.BilibiliUploadController
                                                            .pickUploadFilesForSession(summary.dir)
                                                        if (files.isEmpty()) {
                                                            null
                                                        } else {
                                                            val meta = com.liverec.desktop.upload.BilibiliUploadController
                                                                .buildSessionMetadata(summary.dir)
                                                            PendingBilibiliUploadTarget(
                                                                session = summary,
                                                                files = files,
                                                                metadata = meta,
                                                                totalBytes = files.sumOf { it.length() },
                                                            )
                                                        }
                                                    }
                                                    if (!latestTabActive) return@launch
                                                    if (prepared == null) {
                                                        feedback = FeedbackMessage(DesktopFeedbackTone.Warning, ls.toastNoPlayableVideo)
                                                    } else {
                                                        uploadBilibiliTarget = prepared
                                                    }
                                                }
                                            }
                                        },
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
                                                if (!launched) {
                                                    feedback = FeedbackMessage(DesktopFeedbackTone.Warning, ls.toastNoPlayableVideo)
                                                }
                                            }
                                        },
                                        onDelete = { requestDeleteSession(it) },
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
            }
        }

        // ---------------- 详情浮层（支持流畅入退场动画、分段单播与键盘焦点退回） ----------------
        detailPath?.let { path ->
            val target = sessions.firstOrNull { it.dir.absolutePath == path }
            if (target != null) {
                val isTargetKeepForever = "${target.platformKey}:${target.roomId}" in keepForeverRoomKeys
                val isTargetRecording = isSessionRecording(target.dir)
                SessionDetailSheet(
                    summary = target,
                    directory = directory,
                    isKeepForever = isTargetKeepForever,
                    isRecording = isTargetRecording,
                    visible = detailVisible,
                    allowMotion = allowMotion && !isWindowResizing,
                    onRefreshLibrary = { refreshTrigger++ },
                    onOpenSubtitleSettings = onOpenSubtitleSettings,
                    externalChildOverlayOpen = inspectingDanmakuSession != null ||
                        burnOptionsDialog != null ||
                        propertiesDialogTarget != null ||
                        subtitleDialogTarget != null ||
                        sessionToDelete != null ||
                        batchDeleteConfirming != null,
                    onDismiss = { dismissDetailAnimated(immediate = false) },
                    onPlay = { launchPlayback(dismissDetailFirst = true) { playbackRequestOf(target) } },
                    onPlaySegment = { segmentFile ->
                        launchPlayback(dismissDetailFirst = true) { playbackRequestOfSegment(target, segmentFile) }
                    },
                    onPlayAt = { marker ->
                        launchPlayback(dismissDetailFirst = true) { playbackRequestOf(target, marker) }
                    },
                    onOpenFolder = { coroutineScope.launch(Dispatchers.IO) { DesktopUtils.openDirectory(target.dir) } },
                    onInspectDanmaku = { inspectingDanmakuSession = target },
                    onOpenClipDialog = {
                        launchPlayback(dismissDetailFirst = true) { playbackRequestOf(target, isClipping = true) }
                    },
                    onRemuxMp4 = {
                        if (isSessionRecording(target.dir)) {
                            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, ls.pillRecordingNowFull)
                        } else {
                            ConversionController.enqueueRemuxMp4(target.dir)
                            feedback = FeedbackMessage(DesktopFeedbackTone.Success, ls.toastRemuxMp4Queued)
                        }
                    },
                    onRemuxMkv = {
                        if (isSessionRecording(target.dir)) {
                            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, ls.pillRecordingNowFull)
                        } else {
                            ConversionController.enqueueRemuxMkv(target.dir)
                            feedback = FeedbackMessage(DesktopFeedbackTone.Success, ls.toastRemuxMkvQueued)
                        }
                    },
                    onBurnDanmaku = {
                        if (isSessionRecording(target.dir)) {
                            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, ls.pillRecordingNowFull)
                        } else {
                            requestBurnOptions(target)
                        }
                    },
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
                            if (!launched) {
                                feedback = FeedbackMessage(DesktopFeedbackTone.Warning, ls.toastNoPlayableVideo)
                            }
                        }
                    },
                    onDelete = {
                        dismissDetailAnimated(immediate = true)
                        requestDeleteSession(target)
                    },
                )
            }
        }

        if (tabActive) {
        inspectingDanmakuSession?.let { session ->
            DanmakuInspectorDialog(
                sessionDir = session.dir,
                onDismissRequest = { inspectingDanmakuSession = null },
                onLocateAt = { sourceAtMillis ->
                    launchPlayback {
                        val playback = playbackRequestOf(session)
                        val timing = resolveInspectorPlaybackTiming(
                            primaryFile = playback.files.firstOrNull(),
                            sourceFocusMs = sourceAtMillis,
                            fallbackDurationMs = session.meta?.videoDurationMillis ?: 0L,
                        )
                        playback.copy(startAtMillis = timing.focusMillis)
                    }
                },
                onClipGiftRange = { sourceStartMs, sourceEndMs, sourceFocusMs ->
                    launchPlayback {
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
                },
            )
        }

        burnOptionsDialog?.let { state ->
            BurnDanmakuOptionsDialog(
                counts = state.counts,
                onDismiss = { burnOptionsDialog = null },
                onStart = { options ->
                    val effectiveMode = options.displayMode ?: config.danmakuStyle.displayMode
                    val styleSnapshot = config.danmakuStyle.copy(
                        displayMode = effectiveMode,
                        chatShowGifts = if (effectiveMode == com.liverec.desktop.data.DanmakuDisplayMode.CHAT_STREAM) {
                            options.includeGiftBanners
                        } else {
                            config.danmakuStyle.chatShowGifts
                        },
                    ).sanitized()
                    ConversionController.enqueue(
                        state.summary.dir,
                        ConvertMode.BURN_DANMAKU,
                        burnOptions = options,
                        styleSnapshot = styleSnapshot,
                    )
                    burnOptionsDialog = null
                    feedback = FeedbackMessage(DesktopFeedbackTone.Success, ls.toastBurnDanmakuQueued)
                },
            )
        }

        propertiesDialogTarget?.let { (session, files) ->
            val labels = roomLabelsOf(session, directory, ls)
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
                onOpenSubtitleSettings = onOpenSubtitleSettings,
            )
        }

        uploadBilibiliTarget?.let { target ->
            val uploadLang = LocalAppLanguage.current
            com.liverec.desktop.ui.components.BilibiliUploadDialog(
                files = target.files,
                initialMetadata = target.metadata,
                sessionDir = target.session.dir,
                precomputedTotalBytes = target.totalBytes,
                onDismissRequest = { uploadBilibiliTarget = null },
                onSubmitted = {
                    feedback = FeedbackMessage(
                        DesktopFeedbackTone.Success,
                        I18nCatalog.tr(uploadLang, "已加入 B 站投稿队列，可在转码队列查看进度"),
                    )
                },
            )
        }

        sessionToDelete?.let { summary ->
            DesktopConfirmDialog(
                onDismissRequest = { sessionToDelete = null },
                title = ls.deleteDialogTitle,
                message = ls.deleteDialogMessage(summary.dir.name, Format.formatBytes(summary.occupiedBytes)),
                confirmText = ls.deleteDialogConfirm,
                danger = true,
                onConfirm = {
                    sessionToDelete = null
                    coroutineScope.launch {
                        val blocked = withContext(Dispatchers.IO) {
                            deleteSessionWithLease(summary.dir, ls) { deleteBlockReasonFor(summary.dir) }
                        }
                        if (blocked == null) {
                            val path = summary.dir.absolutePath
                            mediaCache.remove(path)
                            sessionFocusRequesters.remove(path)
                            ThumbnailCache.invalidate(RecordingStorage.coverJpgIn(summary.dir).absolutePath)
                            RecordingStorage.notifyChanged()
                            refreshTrigger++
                        } else {
                            feedback = FeedbackMessage(DesktopFeedbackTone.Error, blocked)
                        }
                    }
                },
            )
        }

        batchDeleteConfirming?.let { targets ->
            val totalSize = targets.sumOf { it.occupiedBytes }
            DesktopConfirmDialog(
                onDismissRequest = { batchDeleteConfirming = null },
                title = ls.multiSelectDeleteTitle,
                message = ls.multiSelectDeleteMessage(targets.size, Format.formatBytes(totalSize)),
                confirmText = ls.deleteDialogConfirm,
                danger = true,
                onConfirm = {
                    if (batchDeleting) return@DesktopConfirmDialog
                    batchDeleteConfirming = null
                    batchDeleting = true
                    coroutineScope.launch {
                        try {
                            var deleted = 0
                            var blocked = 0
                            val deletedDirs = withContext(Dispatchers.IO) {
                                buildList {
                                    targets.forEach { summary ->
                                        val err = deleteSessionWithLease(summary.dir, ls) { deleteBlockReasonFor(summary.dir) }
                                        if (err == null) {
                                            deleted++
                                            add(summary.dir)
                                        } else {
                                            blocked++
                                        }
                                    }
                                }
                            }
                            deletedDirs.forEach { dir ->
                                val p = dir.absolutePath
                                mediaCache.remove(p)
                                sessionFocusRequesters.remove(p)
                                ThumbnailCache.invalidate(RecordingStorage.coverJpgIn(dir).absolutePath)
                            }
                            if (deletedDirs.isNotEmpty()) {
                                RecordingStorage.notifyChanged()
                            }
                            selectionMode = false
                            selectedSessionPaths = emptySet()
                            refreshTrigger++
                            feedback = FeedbackMessage(
                                tone = if (blocked > 0) DesktopFeedbackTone.Warning else DesktopFeedbackTone.Success,
                                text = ls.multiSelectDeleteSummary(deleted, blocked),
                            )
                        } finally {
                            batchDeleting = false
                        }
                    }
                },
            )
        }
        }

        AppFeedbackToastHost(
            feedback = feedback,
            onDismiss = { feedback = null },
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

internal fun playbackRequestOfSegment(
    summary: SessionSummary,
    segmentFile: File,
): PlaybackRequest = PlaybackRequest(
    files = listOf(segmentFile),
    sessionDir = summary.dir,
    title = "${summary.meta?.label ?: summary.roomId} · ${segmentFile.nameWithoutExtension}",
    subtitle = summary.platformKey,
    startAtMillis = 0L,
    sourceAlreadyBurned = RecordingStorage.isBurnedVideo(segmentFile),
)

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

internal val LibraryRoomCardHeight = 148.dp
private val LibraryRoomCardShape = RoundedCornerShape(AppDimens.RoomCardRadius)

/**
 * 第一级的主播融合通票双列卡（保留高定融合视觉与水印品牌层，强化窄窗自适应与浅色对比度）。
 */
@Composable
private fun LibraryRoomGroupsGrid(
    columns: Int,
    groups: List<RoomGroup>,
    allGroups: List<RoomGroup>,
    roomGridState: LazyGridState,
    directory: Map<String, RoomDirectory.Entry>,
    activeSessionKeys: Set<String>,
    normalizedActiveRecordingPaths: Set<String>,
    keepForeverRoomKeys: Set<String>,
    allowMotion: Boolean,
    canResetOrder: Boolean,
    onOpenRoom: (String) -> Unit,
    onInspectLatestDanmaku: (RoomGroup) -> Unit,
    onUpdateRoomOrder: (List<String>) -> Unit,
    onResetOrder: () -> Unit,
) {
    val isDark = AppleColors.isDark
    val fallbackBorderAccent = AppleColors.Accent
    DraggableCardGrid(
        items = groups,
        key = { it.key },
        columns = columns,
        gridState = roomGridState,
        cardCornerRadius = AppDimens.RoomCardRadius,
        contentType = { "room_group_card" },
        dragEnabled = groups.size > 1,
        allowMotion = allowMotion,
        itemBorderColor = { g ->
            PlatformId.fromKey(g.platformKey)?.let { PlatformBrand.accentBarOf(it, isDark) }
                ?: fallbackBorderAccent
        },
        onReorderCommit = { reorderedVisibleKeys ->
            val nextOrder = applyVisibleSubsetOrder(
                allIds = allGroups.map { it.key },
                reorderedVisibleIds = reorderedVisibleKeys,
            )
            onUpdateRoomOrder(nextOrder)
        },
        modifier = Modifier.fillMaxSize(),
    ) { g, isPlaceholder, isDragOverlay, dragActive ->
        val roomPairKey = "${g.platformKey}:${g.roomId}"
        val isLive = g.key in activeSessionKeys ||
            roomPairKey in activeSessionKeys ||
            (normalizedActiveRecordingPaths.isNotEmpty() &&
                g.sessions.any { RecordingStorage.normalizePathKey(it.dir) in normalizedActiveRecordingPaths })
        val isKeepForever = roomPairKey in keepForeverRoomKeys
        RoomGroupRow(
            group = g,
            directory = directory,
            isLive = isLive,
            isKeepForever = isKeepForever,
            allowMotion = allowMotion,
            onClick = { onOpenRoom(g.key) },
            onInspectLatestDanmaku = { onInspectLatestDanmaku(g) },
            isDragOverlay = isDragOverlay,
            suppressHover = dragActive || isPlaceholder,
            showDragHint = groups.size > 1,
            canResetOrder = canResetOrder,
            onResetOrder = onResetOrder,
        )
    }
}

private val LibraryRoomHoverSpring = spring<Float>(dampingRatio = 0.74f, stiffness = 290f)

/**
 * 录播主播卡绘制期悬停状态容器：
 * 仅在 `graphicsLayer` 与 `drawWithCache` 绘制阶段读取，鼠标划过全程 0 组合期重组。
 */
private class LibraryRoomCardHoverState {
    val hoverAlpha = Animatable(0f)
    var pointerX by mutableFloatStateOf(0f)
    var pointerY by mutableFloatStateOf(0f)
    var widthPx: Float = 1f
    var heightPx: Float = 1f

    fun normX(): Float = if (widthPx > 1f) ((pointerX / widthPx) * 2f - 1f).coerceIn(-1f, 1f) else 0f
    fun normY(): Float = if (heightPx > 1f) ((pointerY / heightPx) * 2f - 1f).coerceIn(-1f, 1f) else 0f
}

private fun computeLibraryRoomCardSplitPx(
    cardWidthPx: Int,
    density: Density,
    isDark: Boolean,
): Pair<Int, Int> = with(density) {
    val maxWidthDp = cardWidthPx.toDp()
    val avatarWidthDp = (maxWidthDp * 0.42f)
        .coerceIn(104.dp, 190.dp)
        .coerceAtMost((maxWidthDp - 232.dp).coerceAtLeast(76.dp))
    val avatarBleedWidthDp = if (isDark) {
        (avatarWidthDp + 56.dp).coerceAtMost(maxWidthDp * 0.72f)
    } else {
        (avatarWidthDp + 10.dp).coerceAtMost(maxWidthDp * 0.62f)
    }
    avatarWidthDp.roundToPx() to avatarBleedWidthDp.roundToPx()
}

@OptIn(ExperimentalLayoutApi::class)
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
    val ls = LocalAppStrings.current.library
    val latestSession = remember(group) { group.sessions.maxByOrNull { it.startedAtMillis } }
    val labels = latestSession?.let { roomLabelsOf(it, directory, ls) }
        ?: roomLabelsOf(
            platformKey = group.platformKey,
            roomId = group.roomId,
            displayName = null,
            directory = directory,
            strings = ls,
        )
    val platformOrNull = PlatformId.fromKey(group.platformKey)
    val entry = directory[group.key] ?: directory["${group.platformKey}:${group.roomId}"]
    val isDark = AppleColors.isDark
    val platformAccent = platformOrNull?.let { PlatformBrand.accentBarOf(it, isDark) } ?: AppleColors.Accent
    val platformSecondary = platformOrNull?.let { PlatformBrand.secondaryAccentOf(it, isDark) }
    val platformWord = platformOrNull?.let { PlatformBrand.brandWordOf(it) } ?: group.platformKey.uppercase()

    val latestTitle = latestSession?.meta?.roomTitle?.takeIf { it.isNotBlank() && it != labels.main }
    // 单次目录枚举已在 SessionSummary 带出 hasDanmaku，彻底免除首页房间卡 22 条额外磁盘协程
    val latestHasDanmaku = latestSession?.hasDanmaku == true

    val rowTabActive = LocalTabActive.current
    val avatarUrl = if (rowTabActive) {
        entry?.avatarUrl?.takeIf { it.isNotBlank() && !entry.isStale(System.currentTimeMillis()) }
    } else {
        null
    }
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

    val isWindowResizing = LocalIsWindowResizing.current
    val card3dEffectsEnabled = LocalCard3dEffectsEnabled.current
    val ambientAnimating = LocalCardAmbientAnimating.current
    val hoverMotionEnabled = allowMotion && card3dEffectsEnabled && !suppressHover && !isWindowResizing
    val ambientPhase = rememberCardAmbientPhase(enabled = hoverMotionEnabled)
    val ambientOffset = remember(group.key) { ambientPhaseOffsetOf(group.key) }
    val hoverState = remember { LibraryRoomCardHoverState() }
    var pointerHovered by remember { mutableStateOf(false) }

    val rowInteraction = remember { MutableInteractionSource() }
    val platformDisplay = platformOrNull?.let { ls.platformNames[it] ?: it.displayName } ?: group.platformKey
    // 浅色模式提高青绿徽标墨色深度以保障 4.5:1 可读对比
    val keepForeverInk = if (isDark) AppleColors.SystemTeal else lerp(AppleColors.SystemTeal, AppleColors.LabelPrimary, 0.56f)
    val endColor = platformSecondary ?: platformAccent

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(LibraryRoomCardHeight)
            .then(if (isDragOverlay) Modifier else Modifier.testTag("library-room-card:${group.key}")),
    ) {
        val cardContent: @Composable () -> Unit = {
            val cardModifier = Modifier
                .fillMaxSize()
                .pointerInput(hoverMotionEnabled, showDragHint, suppressHover, isWindowResizing) {
                    if (!hoverMotionEnabled) {
                        hoverState.hoverAlpha.snapTo(0f)
                        pointerHovered = false
                        return@pointerInput
                    }
                    coroutineScope {
                        var isHovered = false
                        var alphaJob: Job? = null
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                when (event.type) {
                                    PointerEventType.Enter, PointerEventType.Move -> {
                                        event.changes.firstOrNull()?.position?.let { pos ->
                                            hoverState.pointerX = pos.x
                                            hoverState.pointerY = pos.y
                                            if (!isHovered) {
                                                isHovered = true
                                                pointerHovered = true
                                                alphaJob?.cancel()
                                                alphaJob = launch {
                                                    hoverState.hoverAlpha.animateTo(1f, LibraryRoomHoverSpring)
                                                }
                                            }
                                        }
                                    }
                                    PointerEventType.Exit -> {
                                        if (isHovered) {
                                            isHovered = false
                                            pointerHovered = false
                                            alphaJob?.cancel()
                                            alphaJob = launch {
                                                hoverState.hoverAlpha.animateTo(0f, LibraryRoomHoverSpring)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                .then(
                    if (hoverMotionEnabled) {
                        Modifier.graphicsLayer {
                            val hover = hoverState.hoverAlpha.value
                            if (hover > 0.002f) {
                                rotationX = -hoverState.normY() * 7.5f * hover
                                rotationY = hoverState.normX() * 9.5f * hover
                                translationY = -hover * 5.dp.toPx()
                                scaleX = 1f + 0.022f * hover
                                scaleY = 1f + 0.022f * hover
                                cameraDistance = 8.5f * density
                            }
                        }
                    } else {
                        Modifier
                    },
                )
                .let { mod ->
                    if (isWindowResizing) {
                        mod
                    } else {
                            val haloColor = if (isLive) AppleColors.SystemRed else platformAccent
                            if (isDark) {
                                val darkGlow = lerp(haloColor, avatarColor, 0.25f)
                                mod.softCardShadow(
                                    shape = LibraryRoomCardShape,
                                    ambientColor = darkGlow.copy(alpha = if (isLive) 0.46f else 0.30f),
                                    ambientBlur = 14.dp,
                                    ambientOffsetY = 5.5.dp,
                                    contactColor = Color.Black.copy(alpha = 0.76f),
                                    contactBlur = 5.2.dp,
                                    contactOffsetY = 5.0.dp,
                                )
                            } else {
                                val shadowAccent = lerp(Color(0xFF1E293B), haloColor, 0.56f)
                                mod.softCardShadow(
                                    shape = LibraryRoomCardShape,
                                    ambientColor = shadowAccent.copy(alpha = if (isLive) 0.28f else 0.19f),
                                    ambientBlur = 13.dp,
                                    ambientOffsetY = 7.0.dp,
                                    contactColor = lerp(Color(0xFF0F172A), haloColor, 0.22f).copy(alpha = 0.15f),
                                    contactBlur = 2.6.dp,
                                    contactOffsetY = 2.6.dp,
                                )
                            }
                    }
                }
                .clip(LibraryRoomCardShape)
                .background(AppleColors.CardBackground)
                .border(
                    width = if (isLive) 1.35.dp else 1.05.dp,
                    brush = if (isDark) {
                        val lead = if (isLive) lerp(Color.White, AppleColors.SystemRed, 0.55f).copy(alpha = 0.82f)
                        else lerp(Color.White, avatarColor, 0.38f).copy(alpha = 0.46f)
                        val tail = if (isLive) AppleColors.SystemRed.copy(alpha = 0.68f)
                        else (platformSecondary ?: platformAccent).copy(alpha = 0.54f)
                        Brush.linearGradient(
                            0.0f to lead,
                            0.45f to lerp(avatarColor, platformAccent, 0.52f).copy(alpha = if (isLive) 0.56f else 0.30f),
                            1.0f to tail,
                        )
                    } else {
                        val edgeAccent = if (isLive) AppleColors.SystemRed else platformAccent
                        val topEdge = if (isLive) AppleColors.SystemRed.copy(alpha = 0.72f)
                        else lerp(Color.White, edgeAccent, 0.28f).copy(alpha = 0.92f)
                        val bottomEdge = if (isLive) AppleColors.SystemRed.copy(alpha = 0.62f)
                        else lerp(Color(0xFFC2D0E3), platformSecondary ?: edgeAccent, 0.42f)
                        Brush.linearGradient(
                            0.0f to topEdge,
                            0.55f to lerp(topEdge, bottomEdge, 0.5f),
                            1.0f to bottomEdge,
                        )
                    },
                    shape = LibraryRoomCardShape,
                )
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(interactionSource = rowInteraction, indication = null, role = Role.Button, onClick = onClick)
                .then(
                    if (isDragOverlay) {
                        Modifier
                    } else {
                        Modifier.clearAndSetSemantics {
                            val identity = ls.roomCardIdentity(labels.main, platformDisplay, group.roomId, group.count)
                            contentDescription = identity
                            this[androidx.compose.ui.semantics.SemanticsProperties.Text] = listOf(androidx.compose.ui.text.AnnotatedString(identity))
                            role = Role.Button
                            accessibilityClick { onClick(); true }
                        }
                    },
                )

            // 布局期计算头像分栏，零逐卡 BoxWithConstraints Subcomposition；拉伸期切至轻量单层绘制，停稳即恢复完整 3D 质感。
            Layout(
                modifier = cardModifier,
                content = {
                    Layout(
                        content = {
                            Spacer(
                                modifier = Modifier.drawWithCache {
                                    if (isWindowResizing) {
                                        val tone = if (isDark) avatarColor else pastelLightCardTint(avatarColor, endColor)
                                        val bridge = lerp(tone, endColor, 0.48f)
                                        val baseBrush = if (isDark) {
                                            Brush.linearGradient(
                                                0f to tone.copy(alpha = 0.36f),
                                                0.34f to tone.copy(alpha = 0.26f),
                                                0.56f to bridge.copy(alpha = 0.22f),
                                                0.80f to endColor.copy(alpha = 0.25f),
                                                1f to platformAccent.copy(alpha = 0.34f),
                                                start = Offset(0f, size.height * 0.15f),
                                                end = Offset(size.width, size.height * 0.85f),
                                            )
                                        } else {
                                            Brush.linearGradient(
                                                0f to tone.copy(alpha = 0.20f),
                                                0.36f to tone.copy(alpha = 0.15f),
                                                0.60f to bridge.copy(alpha = 0.13f),
                                                0.82f to endColor.copy(alpha = 0.15f),
                                                1f to platformAccent.copy(alpha = 0.20f),
                                                start = Offset(0f, size.height * 0.10f),
                                                end = Offset(size.width, size.height * 0.88f),
                                            )
                                        }
                                        onDrawBehind { drawRect(brush = baseBrush) }
                                    } else {
                                        val (avatarWidthPx, _) = computeLibraryRoomCardSplitPx(size.width.roundToInt(), this, isDark)
                                        val backdrop = roomCardBackdrop(size, avatarWidthPx.toFloat(), avatarColor, platformAccent, endColor, isDark)
                                        val spotRadius = 230.dp.toPx()
                                        onDrawBehind {
                                            for (brush in backdrop) drawRect(brush = brush)
                                            val hover = if (hoverMotionEnabled) hoverState.hoverAlpha.value else 0f
                                            if (hover > 0.01f) {
                                                drawRect(
                                                    brush = Brush.radialGradient(
                                                        colors = listOf(
                                                            endColor.copy(alpha = (if (isDark) 0.22f else 0.14f) * hover),
                                                            Color.Transparent,
                                                        ),
                                                        center = Offset(hoverState.pointerX, hoverState.pointerY),
                                                        radius = spotRadius,
                                                    ),
                                                )
                                            }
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
                                focalWidth = null,
                                platformAccent = endColor,
                                cleanLightSurface = true,
                            )

                            Box(contentAlignment = Alignment.BottomEnd) {
                                Row(
                                    modifier = Modifier
                                        .padding(end = 14.dp, bottom = 34.dp)
                                        .then(
                                            if (isWindowResizing) {
                                                Modifier
                                            } else {
                                                Modifier.graphicsLayer {
                                                    val hover = if (hoverMotionEnabled) hoverState.hoverAlpha.value else 0f
                                                    alpha = 0.76f + hover * 0.24f
                                                }
                                            },
                                        ),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (platformOrNull != null) {
                                        PlatformBrandMotif(
                                            platform = platformOrNull,
                                            color = platformAccent,
                                            secondaryColor = platformSecondary,
                                            size = 21.dp,
                                            alpha = if (isDark) 0.14f else 0.11f,
                                        )
                                    }
                                    Text(
                                        text = platformWord,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontFamily = if (platformOrNull == PlatformId.MISSEVAN) FontFamily.Serif else MaterialTheme.typography.titleMedium.fontFamily,
                                        fontStyle = if (platformOrNull == PlatformId.HUYA || platformOrNull == PlatformId.MISSEVAN) FontStyle.Italic else FontStyle.Normal,
                                        color = platformAccent.copy(alpha = 0.09f),
                                        maxLines = 1,
                                    )
                                }
                            }

                            Spacer(
                                modifier = Modifier.drawWithCache {
                                    if (isWindowResizing) {
                                        return@drawWithCache onDrawBehind {}
                                    }
                                    val cornerPx = AppDimens.RoomCardRadius.toPx()
                                    val outerBorderPx = (if (isLive) 1.35.dp else 1.05.dp).toPx()
                                    val rimStroke = Stroke(width = 1.1.dp.toPx())
                                    val rimInset = outerBorderPx + rimStroke.width * 0.5f
                                    val innerSize = androidx.compose.ui.geometry.Size(
                                        (size.width - rimInset * 2f).coerceAtLeast(1f),
                                        (size.height - rimInset * 2f).coerceAtLeast(1f),
                                    )
                                    val innerRadius = CornerRadius((cornerPx - rimInset).coerceAtLeast(1f), (cornerPx - rimInset).coerceAtLeast(1f))
                                    val rimBrush = Brush.linearGradient(
                                        0.00f to Color.White.copy(alpha = if (isDark) 0.42f else 0.90f),
                                        0.35f to lerp(Color.White, platformAccent, 0.30f).copy(alpha = if (isDark) 0.24f else 0.45f),
                                        0.62f to Color.Transparent,
                                        1.00f to endColor.copy(alpha = if (isDark) 0.30f else 0.22f),
                                        start = Offset(size.width * 0.15f, 0f),
                                        end = Offset(size.width * 0.85f, size.height),
                                    )
                                    val staticGlassSheen = Brush.linearGradient(
                                        0.00f to Color.Transparent,
                                        0.34f to Color.Transparent,
                                        0.48f to Color.White.copy(alpha = if (isDark) 0.085f else 0.28f),
                                        0.56f to lerp(Color.White, platformAccent, 0.35f).copy(alpha = if (isDark) 0.065f else 0.12f),
                                        0.68f to Color.Transparent,
                                        0.84f to endColor.copy(alpha = if (isDark) 0.07f else 0.06f),
                                        1.00f to Color.Transparent,
                                        start = Offset(size.width * 0.24f, 0f),
                                        end = Offset(size.width * 1.02f, size.height),
                                    )
                                    val bottomThickness = Brush.verticalGradient(
                                        0.0f to Color.Transparent,
                                        0.82f to Color.Transparent,
                                        0.96f to if (isDark) Color.Black.copy(alpha = 0.42f) else lerp(Color(0xFF0F172A), platformAccent, 0.30f).copy(alpha = 0.10f),
                                        1.0f to if (isDark) Color.Black.copy(alpha = 0.60f) else lerp(Color(0xFF0F172A), platformAccent, 0.35f).copy(alpha = 0.16f),
                                    )
                                    val rimY = rimInset
                                    val bandL = size.width * 0.24f
                                    val bandR = (size.width - cornerPx * 0.6f).coerceAtLeast(bandL + 24f)
                                    val topRibbon = Brush.horizontalGradient(
                                        0.00f to Color.Transparent,
                                        0.22f to Color.White.copy(alpha = if (isDark) 0.16f else 0.44f),
                                        0.56f to Color.White.copy(alpha = if (isDark) 0.82f else 0.96f),
                                        0.80f to lerp(Color.White, platformAccent, 0.32f).copy(alpha = if (isDark) 0.52f else 0.64f),
                                        1.00f to Color.Transparent,
                                        startX = bandL,
                                        endX = bandR,
                                    )
                                    val starX = (size.width - cornerPx * 1.15f).coerceAtLeast(size.width * 0.84f)
                                    val starY = rimY + 0.6.dp.toPx()
                                    val starCoreR = 4.0.dp.toPx()
                                    val starArmH = 9.dp.toPx()
                                    val starArmV = 5.dp.toPx()
                                    val starCoreBrush = Brush.radialGradient(
                                        0.0f to Color.White.copy(alpha = if (isDark) 0.96f else 0.98f),
                                        0.45f to lerp(Color.White, platformAccent, 0.40f).copy(alpha = if (isDark) 0.42f else 0.34f),
                                        1.0f to Color.Transparent,
                                        center = Offset(starX, starY),
                                        radius = starCoreR,
                                    )
                                    val glowStroke = Stroke(width = (if (isDark) 2.0.dp else 1.65.dp).toPx())
                                    val auraStroke = Stroke(width = (if (isDark) 4.4.dp else 3.4.dp).toPx())
                                    val glowInset = outerBorderPx + glowStroke.width * 0.5f
                                    val glowTopLeft = Offset(glowInset, glowInset)
                                    val glowSize = androidx.compose.ui.geometry.Size(
                                        (size.width - glowInset * 2f).coerceAtLeast(1f),
                                        (size.height - glowInset * 2f).coerceAtLeast(1f),
                                    )
                                    val glowRadius = CornerRadius((cornerPx - glowInset).coerceAtLeast(1f), (cornerPx - glowInset).coerceAtLeast(1f))
                                    val sheenRadius = 215.dp.toPx()
                                    onDrawBehind {
                                        drawRect(brush = staticGlassSheen)
                                        drawRect(brush = bottomThickness)
                                        drawRoundRect(
                                            brush = rimBrush,
                                            topLeft = Offset(rimInset, rimInset),
                                            size = innerSize,
                                            cornerRadius = innerRadius,
                                            style = rimStroke,
                                        )
                                        drawLine(
                                            brush = topRibbon,
                                            start = Offset(bandL, rimY),
                                            end = Offset(bandR, rimY),
                                            strokeWidth = 1.5.dp.toPx(),
                                            cap = StrokeCap.Round,
                                        )
                                        val hover = if (hoverMotionEnabled) hoverState.hoverAlpha.value else 0f
                                        if (hoverMotionEnabled && (ambientAnimating?.value != false)) {
                                            drawAmbientCrystalMotion(
                                                rawPhase = ambientPhase.value,
                                                phaseOffset = ambientOffset,
                                                idleWeight = (1f - hover).coerceIn(0f, 1f),
                                                isDark = isDark,
                                                primary = platformAccent,
                                                secondary = endColor,
                                                rimTopLeft = glowTopLeft,
                                                rimSize = glowSize,
                                                rimCornerRadius = glowRadius,
                                                rimStroke = glowStroke,
                                                auraStroke = auraStroke,
                                                bevelStartX = bandL,
                                                bevelEndX = bandR,
                                                bevelY = rimY,
                                                starCenter = Offset(starX, starY),
                                                starCoreR = starCoreR,
                                                starArmH = starArmH,
                                                starArmV = starArmV,
                                                starStrokePx = 1.05.dp.toPx(),
                                            )
                                        } else {
                                            drawCircle(brush = starCoreBrush, radius = starCoreR, center = Offset(starX, starY))
                                            drawLine(
                                                brush = Brush.horizontalGradient(
                                                    0f to Color.Transparent,
                                                    0.5f to Color.White.copy(alpha = if (isDark) 0.88f else 0.94f),
                                                    1f to Color.Transparent,
                                                    startX = starX - starArmH,
                                                    endX = starX + starArmH,
                                                ),
                                                start = Offset(starX - starArmH, starY),
                                                end = Offset(starX + starArmH, starY),
                                                strokeWidth = 1.05.dp.toPx(),
                                                cap = StrokeCap.Round,
                                            )
                                            drawLine(
                                                brush = Brush.verticalGradient(
                                                    0f to Color.Transparent,
                                                    0.5f to Color.White.copy(alpha = if (isDark) 0.72f else 0.80f),
                                                    1f to Color.Transparent,
                                                    startY = starY - starArmV * 0.5f,
                                                    endY = starY + starArmV,
                                                ),
                                                start = Offset(starX, starY - starArmV * 0.5f),
                                                end = Offset(starX, starY + starArmV),
                                                strokeWidth = 0.85.dp.toPx(),
                                                cap = StrokeCap.Round,
                                            )
                                        }
                                        if (hover > 0.01f) {
                                            val cursor = Offset(hoverState.pointerX, hoverState.pointerY)
                                            val nx = hoverState.normX()
                                            val ny = hoverState.normY()
                                            val shift = nx * size.width * 0.28f + ny * size.height * 0.12f
                                            drawRect(
                                                brush = Brush.linearGradient(
                                                    0.00f to Color.Transparent,
                                                    0.28f to avatarColor.copy(alpha = (if (isDark) 0.13f else 0.08f) * hover),
                                                    0.46f to Color.White.copy(alpha = (if (isDark) 0.22f else 0.42f) * hover),
                                                    0.62f to endColor.copy(alpha = (if (isDark) 0.18f else 0.11f) * hover),
                                                    1.00f to Color.Transparent,
                                                    start = Offset(size.width * 0.18f + shift, 0f),
                                                    end = Offset(size.width * 0.86f + shift, size.height),
                                                ),
                                            )
                                            val sheenColor = if (isDark) Color.White.copy(alpha = 0.24f * hover) else Color.White.copy(alpha = 0.46f * hover)
                                            val haloColor = platformAccent.copy(alpha = (if (isDark) 0.26f else 0.12f) * hover)
                                            drawRect(
                                                brush = Brush.radialGradient(
                                                    0.0f to sheenColor,
                                                    0.38f to haloColor,
                                                    1.0f to Color.Transparent,
                                                    center = cursor,
                                                    radius = sheenRadius,
                                                ),
                                            )
                                            drawRoundRect(
                                                brush = Brush.radialGradient(
                                                    0.0f to lerp(Color.White, platformAccent, 0.35f).copy(alpha = (if (isDark) 0.44f else 0.28f) * hover),
                                                    0.55f to endColor.copy(alpha = (if (isDark) 0.24f else 0.14f) * hover),
                                                    1.0f to Color.Transparent,
                                                    center = cursor,
                                                    radius = sheenRadius,
                                                ),
                                                topLeft = glowTopLeft,
                                                size = glowSize,
                                                cornerRadius = glowRadius,
                                                style = auraStroke,
                                            )
                                            drawRoundRect(
                                                brush = Brush.radialGradient(
                                                    0.0f to Color.White.copy(alpha = (if (isDark) 0.96f else 0.90f) * hover),
                                                    0.28f to avatarColor.copy(alpha = (if (isDark) 0.95f else 0.72f) * hover),
                                                    0.60f to endColor.copy(alpha = (if (isDark) 0.92f else 0.48f) * hover),
                                                    1.0f to Color.Transparent,
                                                    center = cursor,
                                                    radius = sheenRadius,
                                                ),
                                                topLeft = glowTopLeft,
                                                size = glowSize,
                                                cornerRadius = glowRadius,
                                                style = glowStroke,
                                            )
                                            // 对齐主播卡：悬停时沿玻璃顶沿滑动的细长流光高光条
                                            val trackSpan = 56.dp.toPx()
                                            val trackX = hoverState.pointerX.coerceIn(cornerPx, (size.width - cornerPx).coerceAtLeast(cornerPx))
                                            val tStart = (trackX - trackSpan).coerceAtLeast(cornerPx * 0.5f)
                                            val tEnd = (trackX + trackSpan).coerceAtMost(size.width - cornerPx * 0.5f)
                                            if (tEnd > tStart + 4f) {
                                                drawLine(
                                                    brush = Brush.horizontalGradient(
                                                        0.0f to Color.Transparent,
                                                        0.35f to lerp(Color.White, platformAccent, 0.30f).copy(alpha = 0.55f * hover),
                                                        0.50f to Color.White.copy(alpha = 0.96f * hover),
                                                        0.65f to lerp(Color.White, endColor, 0.30f).copy(alpha = 0.55f * hover),
                                                        1.0f to Color.Transparent,
                                                        startX = tStart,
                                                        endX = tEnd,
                                                    ),
                                                    start = Offset(tStart, rimY),
                                                    end = Offset(tEnd, rimY),
                                                    strokeWidth = 2.0.dp.toPx(),
                                                    cap = StrokeCap.Round,
                                                )
                                            }
                                        }
                                    }
                                },
                            )
                        },
                    ) { bgMeasurables, bgConstraints ->
                        val w = bgConstraints.maxWidth
                        val h = bgConstraints.maxHeight
                        val (avatarW, bleedW) = computeLibraryRoomCardSplitPx(w, this, isDark)
                        val avatarTargetW = if (avatarVisual.bitmap == null) avatarW else bleedW
                        val fullConstraints = Constraints.fixed(w, h)
                        val bgAtmosphere = bgMeasurables[0].measure(fullConstraints)
                        val avatarBleed = bgMeasurables[1].measure(Constraints.fixed(avatarTargetW.coerceIn(0, w), h))
                        val watermark = bgMeasurables[2].measure(fullConstraints)
                        val glassOverlay = bgMeasurables[3].measure(fullConstraints)
                        layout(w, h) {
                            bgAtmosphere.placeRelative(0, 0)
                            avatarBleed.placeRelative(0, 0)
                            watermark.placeRelative(0, 0)
                            glassOverlay.placeRelative(0, 0)
                        }
                    }

                    // 前景内容区：顶行改为 FlowRow 防止窄窗和多语言标签挤压溢出
                    Column(
                        modifier = Modifier
                            .padding(end = 14.dp, top = 12.dp, bottom = 11.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Box(Modifier.width(3.dp).height(13.dp).align(Alignment.CenterVertically).clip(CircleShape).background(platformAccent))
                            if (platformOrNull != null) {
                                Box(Modifier.align(Alignment.CenterVertically)) {
                                    PlatformBadge(platformOrNull)
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterVertically)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(AppleColors.SurfaceElevated)
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                ) {
                                    Text(group.platformKey, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = AppleColors.LabelSecondary)
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterVertically)
                                    .clip(AppDimens.RadiusPill)
                                    .background(AppleColors.SurfaceElevated.copy(alpha = if (isDark) 0.72f else 0.85f))
                                    .border(0.6.dp, AppleColors.HairlineBorder, AppDimens.RadiusPill)
                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    text = roomGroupBadge(group, ls),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AppleColors.LabelSecondary,
                                    style = TabularNumberStyle,
                                    maxLines = 1,
                                )
                            }
                            if (isKeepForever) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterVertically)
                                        .clip(AppDimens.RadiusPill)
                                        .background(AppleColors.SystemTeal.copy(alpha = if (isDark) 0.14f else 0.16f))
                                        .border(0.6.dp, keepForeverInk.copy(alpha = 0.42f), AppDimens.RadiusPill)
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        text = ls.badgeKeepForever,
                                        fontSize = 11.5.sp,
                                        color = keepForeverInk,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                    )
                                }
                            }
                            if (isLive) {
                                Box(Modifier.align(Alignment.CenterVertically)) {
                                    StatusBadgePill(
                                        text = ls.badgeRecordingNow,
                                        color = AppleColors.SystemRed,
                                        isPulsing = allowMotion && !isWindowResizing,
                                    )
                                }
                            }
                        }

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

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = roomGroupRecentLine(group, ls),
                                fontSize = 11.5.sp,
                                color = if (isDark) AppleColors.LabelTertiary else AppleColors.LabelSecondary,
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
                                    contentDescription = ls.cardViewDetailsDesc,
                                    tint = AppleColors.LabelTertiary,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                    }
                },
            ) { measurables, constraints ->
                val cardW = constraints.maxWidth
                val cardH = constraints.maxHeight
                val (avatarWidthPx, _) = computeLibraryRoomCardSplitPx(cardW, this, isDark)
                hoverState.widthPx = cardW.toFloat().coerceAtLeast(1f)
                hoverState.heightPx = cardH.toFloat().coerceAtLeast(1f)
                val rightStartX = (avatarWidthPx + 8.dp.roundToPx()).coerceIn(0, cardW)
                val bgPlaceable = measurables[0].measure(Constraints.fixed(cardW, cardH))
                val fgPlaceable = measurables[1].measure(Constraints.fixed((cardW - rightStartX).coerceAtLeast(0), cardH))
                layout(cardW, cardH) {
                    bgPlaceable.placeRelative(0, 0)
                    fgPlaceable.placeRelative(rightStartX, 0)
                }
            }
        }
        if (isDragOverlay) {
            cardContent()
        } else {
            ContextMenuArea(
                items = {
                    listOfNotNull(
                        ContextMenuItem(ls.menuViewRoomRecordings) { onClick() },
                        if (latestHasDanmaku) ContextMenuItem(ls.menuInspectLatestDanmaku) { onInspectLatestDanmaku() } else null,
                        if (canResetOrder) ContextMenuItem(ls.menuResetRoomOrder) { onResetOrder() } else null,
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

@Composable
private fun RoomSessionsGrid(
    group: RoomGroup,
    directory: Map<String, RoomDirectory.Entry>,
    ffmpegPath: String,
    mediaCache: MutableMap<String, SessionMedia>,
    mediaDurationRevision: Int,
    onMediaDurationResolved: () -> Unit,
    markerRevision: Long,
    isKeepForever: Boolean,
    activeRecordingPaths: Set<String> = emptySet(),
    sortMode: LibrarySessionSort,
    selectionMode: Boolean,
    selectedSessionPaths: Set<String>,
    convertingPhaseByCanonicalPath: Map<String, ConvertPhase>,
    allowMotion: Boolean,
    onToggleSelect: (String) -> Unit,
    focusRequesterFor: (String) -> FocusRequester,
    onPlay: (SessionSummary) -> Unit,
    onPlayAt: (SessionSummary, SessionMarker) -> Unit,
    onOpenDetail: (String) -> Unit,
    onOpenClipDialog: (SessionSummary) -> Unit,
    onOpenFolder: (SessionSummary) -> Unit,
    onRemuxMp4: (SessionSummary) -> Unit,
    onUploadBilibili: (SessionSummary) -> Unit = {},
    onInspectDanmaku: (SessionSummary) -> Unit,
    onOpenProperties: (SessionSummary) -> Unit,
    onOpenSubtitles: (SessionSummary) -> Unit,
    onOpenExternal: (SessionSummary) -> Unit,
    onDelete: (SessionSummary) -> Unit,
    state: LazyGridState,
    viewMode: MediaViewMode,
    modifier: Modifier = Modifier,
) {
    val ls = LocalAppStrings.current.library
    val zone = remember { TimeZone.getDefault() }
    val days = remember(group.sessions) { groupSessionsByDay(group.sessions, zone) }
    val durationSortRevision = if (sortMode == LibrarySessionSort.DURATION) mediaDurationRevision else 0
    val sortedFlat = remember(group.sessions, sortMode, durationSortRevision) {
        when (sortMode) {
            LibrarySessionSort.RECENT -> group.sessions
            LibrarySessionSort.DURATION -> group.sessions.sortedByDescending { s ->
                mediaCache[s.dir.absolutePath]?.durationMillis ?: s.meta?.durationMillis ?: 0L
            }
            LibrarySessionSort.SIZE -> group.sessions.sortedByDescending { it.occupiedBytes }
        }
    }
    LaunchedEffect(group.key, group.sessions, sortMode, ffmpegPath) {
        if (sortMode != LibrarySessionSort.DURATION) return@LaunchedEffect
        val pending = group.sessions.filter { s ->
            val known = mediaCache[s.dir.absolutePath]?.durationMillis ?: s.meta?.durationMillis ?: 0L
            known <= 0L
        }
        if (pending.isEmpty()) return@LaunchedEffect
        for (s in pending) {
            val loadedMedia = loadSessionMedia(s, ffmpegPath, forceThumbnail = false)
            val path = s.dir.absolutePath
            val prevDuration = mediaCache.put(path, loadedMedia)?.durationMillis ?: 0L
            if (loadedMedia.durationMillis > 0L && loadedMedia.durationMillis != prevDuration) {
                onMediaDurationResolved()
            }
        }
    }
    val now = remember(group.key) { System.currentTimeMillis() }
    val isWindowResizing = LocalIsWindowResizing.current

    val renderSessionCard: @Composable (SessionSummary, MediaViewMode) -> Unit = { summary, currentViewMode ->
        val path = summary.dir.absolutePath
        SessionGridCard(
            summary = summary,
            ffmpegPath = ffmpegPath,
            mediaCache = mediaCache,
            onMediaDurationResolved = onMediaDurationResolved,
            directory = directory,
            markerRevision = markerRevision,
            isKeepForever = isKeepForever,
            isRecording = activeRecordingPaths.isNotEmpty() &&
                RecordingStorage.normalizePathKey(summary.dir) in activeRecordingPaths,
            selectionMode = selectionMode,
            selected = path in selectedSessionPaths,
            convertPhase = if (convertingPhaseByCanonicalPath.isEmpty()) {
                null
            } else {
                convertingPhaseByCanonicalPath[safeCanonicalPath(summary.dir)]
            },
            allowMotion = allowMotion && !isWindowResizing,
            focusRequester = focusRequesterFor(path),
            onToggleSelect = { onToggleSelect(path) },
            onPlay = { onPlay(summary) },
            onPlayAt = { marker -> onPlayAt(summary, marker) },
            onOpenDetail = { onOpenDetail(path) },
            onOpenClipDialog = { onOpenClipDialog(summary) },
            onOpenFolder = { onOpenFolder(summary) },
            onRemuxMp4 = { onRemuxMp4(summary) },
            onUploadBilibili = { onUploadBilibili(summary) },
            onInspectDanmaku = { onInspectDanmaku(summary) },
            onOpenProperties = { onOpenProperties(summary) },
            onOpenSubtitles = { onOpenSubtitles(summary) },
            onOpenExternal = { onOpenExternal(summary) },
            onDelete = { onDelete(summary) },
            compact = currentViewMode == MediaViewMode.List,
        )
    }

    // 离散列数跳过边界：同列数分桶内拉伸窗口时仅计算 columns，完整跳过场次网格重组。
    BoxWithConstraints(modifier = modifier) {
        val columns = when {
            viewMode == MediaViewMode.List -> 1
            maxWidth >= 900.dp -> (maxWidth / 300.dp).toInt()
            maxWidth >= 560.dp -> 2
            else -> 1
        }
        RoomSessionsGridBody(
            columns = columns,
            viewMode = viewMode,
            sortMode = sortMode,
            days = days,
            sortedFlat = sortedFlat,
            now = now,
            zone = zone,
            ls = ls,
            state = state,
            allowMotion = allowMotion,
            isWindowResizing = isWindowResizing,
            renderSessionCard = renderSessionCard,
        )
    }
}

@Composable
private fun RoomSessionsGridBody(
    columns: Int,
    viewMode: MediaViewMode,
    sortMode: LibrarySessionSort,
    days: List<SessionDay>,
    sortedFlat: List<SessionSummary>,
    now: Long,
    zone: TimeZone,
    ls: LibraryStrings,
    state: LazyGridState,
    allowMotion: Boolean,
    isWindowResizing: Boolean,
    renderSessionCard: @Composable (SessionSummary, MediaViewMode) -> Unit,
) {
    val gridCells = remember(columns) { GridCells.Fixed(columns) }
    AnimatedContent(
        targetState = viewMode,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            if (isWindowResizing || !allowMotion) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                AppMotion.tabFadeSpec()
            }
        },
        label = "library_view_mode",
    ) { currentViewMode ->
        LazyVerticalGrid(
            state = state,
            modifier = Modifier.fillMaxSize().desktopSmoothWheelScroll(state),
            columns = gridCells,
            contentPadding = PaddingValues(end = 10.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (sortMode == LibrarySessionSort.RECENT) {
                days.forEach { day ->
                    item(
                        key = "day-${day.dayStartMillis}",
                        span = { GridItemSpan(maxLineSpan) },
                        contentType = "day_header",
                    ) {
                        Text(
                            text = dayLabel(day.dayStartMillis, now, zone, ls),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppleColors.LabelPrimary,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    items(
                        items = day.sessions,
                        key = { it.dir.absolutePath },
                        contentType = { if (currentViewMode == MediaViewMode.List) "session_list_item" else "session_grid_card" },
                    ) { summary ->
                        Box(
                            modifier = Modifier.animateItem(
                                fadeInSpec = null,
                                placementSpec = if (isWindowResizing || !allowMotion) null else AppMotion.PlacementSpring,
                                fadeOutSpec = if (isWindowResizing || !allowMotion) null else tween(AppMotion.QuickDurationMs),
                            ),
                        ) {
                            renderSessionCard(summary, currentViewMode)
                        }
                    }
                }
            } else {
                items(
                    items = sortedFlat,
                    key = { it.dir.absolutePath },
                    contentType = { if (currentViewMode == MediaViewMode.List) "session_list_item" else "session_grid_card" },
                ) { summary ->
                    Box(
                        modifier = Modifier.animateItem(
                            fadeInSpec = null,
                            placementSpec = if (isWindowResizing || !allowMotion) null else AppMotion.PlacementSpring,
                            fadeOutSpec = if (isWindowResizing || !allowMotion) null else tween(AppMotion.QuickDurationMs),
                        ),
                    ) {
                        renderSessionCard(summary, currentViewMode)
                    }
                }
            }
        }
    }
}

private fun SessionSummary.mediaStamp(ffmpegPath: String): SessionMediaStamp =
    SessionMediaStamp(
        lastModifiedMillis = lastModifiedMillis,
        occupiedBytes = occupiedBytes,
        segmentCount = segmentCount,
        metaDurationMillis = meta?.durationMillis ?: 0L,
        hadFfmpeg = ffmpegPath.isNotBlank(),
        existingCoverPath = existingCoverFile?.absolutePath,
        existingCoverLastModifiedMillis = existingCoverLastModifiedMillis,
        hasDanmaku = hasDanmaku,
    )

private suspend fun loadSessionMedia(summary: SessionSummary, ffmpegPath: String, forceThumbnail: Boolean = false): SessionMedia =
    libraryMediaLoadSemaphore.withPermit {
        withContext(Dispatchers.IO) {
            val cover = RecordingStorage.coverJpgIn(summary.dir)
            val thumbnail = when {
                !forceThumbnail && cover.exists() && cover.length() > 0L -> cover
                ffmpegPath.isBlank() -> null
                else -> {
                    ThumbnailCache.invalidate(cover.absolutePath)
                    val video = RecordingStorage.bestVideoIn(summary.dir)
                        ?: RecordingStorage.segments(summary.dir).firstOrNull()
                    if (video != null && FFmpegEngine.extractCover(video, cover, ffmpegBin = ffmpegPath)) cover else null
                }
            }

            var duration = summary.meta?.durationMillis ?: 0L
            if (duration <= 0L && ffmpegPath.isNotBlank()) {
                val video = RecordingStorage.bestVideoIn(summary.dir)
                    ?: RecordingStorage.segments(summary.dir).firstOrNull()
                if (video != null) {
                    duration = runCatching {
                        MediaProbe.probe(video, ffmpegPath).durationMillis
                    }.getOrDefault(0L)
                }
            }
            val hasDanmaku = File(summary.dir, "danmaku.jsonl").exists() ||
                RecordingStorage.danmakuAssIn(summary.dir).exists()
            SessionMedia(
                thumbnail = thumbnail,
                durationMillis = duration,
                thumbnailVersion = thumbnail?.lastModified() ?: 0L,
                stamp = summary.mediaStamp(ffmpegPath),
                hasDanmaku = hasDanmaku,
            )
        }
    }

/**
 * 第二级的一格：点击卡片弹出 [SessionDetailSheet] 详情浮层，同时在卡片上清晰呈现开播标题、体积与关键状态。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SessionGridCard(
    summary: SessionSummary,
    ffmpegPath: String,
    mediaCache: MutableMap<String, SessionMedia>,
    onMediaDurationResolved: () -> Unit = {},
    directory: Map<String, RoomDirectory.Entry>,
    markerRevision: Long = 0L,
    isKeepForever: Boolean = false,
    isRecording: Boolean = false,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    convertPhase: ConvertPhase? = null,
    allowMotion: Boolean = true,
    focusRequester: FocusRequester = remember { FocusRequester() },
    onToggleSelect: () -> Unit = {},
    onPlay: () -> Unit,
    onPlayAt: (SessionMarker) -> Unit = { onPlay() },
    onOpenDetail: () -> Unit,
    onOpenClipDialog: () -> Unit = {},
    onOpenFolder: () -> Unit = {},
    onRemuxMp4: () -> Unit = {},
    onUploadBilibili: () -> Unit = {},
    onInspectDanmaku: () -> Unit,
    onOpenProperties: () -> Unit,
    onOpenSubtitles: () -> Unit,
    onOpenExternal: () -> Unit,
    onDelete: () -> Unit = {},
    compact: Boolean,
) {
    val ls = LocalAppStrings.current.library
    val uploadMenuLabel = I18nCatalog.tr(LocalAppLanguage.current, "投稿到 B 站")
    val isDark = AppleColors.isDark
    val path = summary.dir.absolutePath
    val labels = roomLabelsOf(summary, directory, ls)
    val zone = remember { TimeZone.getDefault() }

    var retry by remember(path) { mutableIntStateOf(0) }
    val targetStamp = summary.mediaStamp(ffmpegPath)
    val fastSummaryMedia = remember(
        path,
        targetStamp,
        summary.existingCoverFile,
        summary.existingCoverLastModifiedMillis,
        summary.hasDanmaku,
    ) {
        val existingCover = summary.existingCoverFile
        val metaDuration = summary.meta?.durationMillis ?: 0L
        if (existingCover != null && metaDuration > 0L) {
            SessionMedia(
                thumbnail = existingCover,
                durationMillis = metaDuration,
                thumbnailVersion = summary.existingCoverLastModifiedMillis,
                stamp = targetStamp,
                hasDanmaku = summary.hasDanmaku,
            )
        } else {
            null
        }
    }
    val cachedMedia = mediaCache[path] ?: fastSummaryMedia
    val cacheFresh = retry == 0 && cachedMedia != null && (
        cachedMedia.stamp == targetStamp ||
            (cachedMedia.stamp != null &&
                cachedMedia.stamp.copy(hadFfmpeg = targetStamp.hadFfmpeg) == targetStamp &&
                ((cachedMedia.thumbnail != null && cachedMedia.durationMillis > 0L) || ffmpegPath.isBlank()))
    )
    val onRetryThumbnail: () -> Unit = {
        (mediaCache.remove(path) ?: cachedMedia)?.thumbnail?.let { ThumbnailCache.invalidate(it.absolutePath) }
        retry++
    }
    val media by produceState<SessionMedia?>(
        initialValue = cachedMedia,
        key1 = path,
        key2 = targetStamp,
        key3 = retry,
    ) {
        if (cacheFresh) {
            value = cachedMedia
            return@produceState
        }
        if (retry > 0) value = null
        try {
            val loaded = loadSessionMedia(summary, ffmpegPath, retry > 0)
            val prevDuration = mediaCache.put(path, loaded)?.durationMillis ?: 0L
            if (loaded.durationMillis > 0L && loaded.durationMillis != prevDuration) {
                onMediaDurationResolved()
            }
            value = loaded
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            value = SessionMedia(null, summary.meta?.durationMillis ?: 0L, stamp = targetStamp)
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

    val hasDanmaku = media?.hasDanmaku ?: false
    val markers by produceState(
        initialValue = emptyList<SessionMarker>(),
        key1 = path,
        key2 = markerRevision,
    ) {
        value = withContext(Dispatchers.IO) {
            SessionMarkerStore.read(summary.dir)
        }
    }

    val cardInteraction = remember { MutableInteractionSource() }
    val cardHovered by cardInteraction.collectIsHoveredAsState()
    val coverScale by animateFloatAsState(
        targetValue = if (allowMotion && cardHovered && coverBitmap != null) 1.022f else 1f,
        animationSpec = AppMotion.quickTween(180),
        label = "session_cover_scale",
    )

    val durationText = durationBadge(media?.durationMillis ?: 0L, ls)
    val sessionTitle = summary.meta?.roomTitle?.takeIf { it.isNotBlank() } ?: labels.sub

    ContextMenuArea(
        items = {
            listOfNotNull(
                if (summary.hasVideo) ContextMenuItem(ls.menuPlaySession) { onPlay() } else null,
                if (summary.hasVideo) ContextMenuItem(ls.menuOpenExternal) { onOpenExternal() } else null,
                ContextMenuItem(ls.menuOpenDetail) { onOpenDetail() },
                if (summary.hasVideo) ContextMenuItem(ls.menuClipHighlight) { onOpenClipDialog() } else null,
                ContextMenuItem(ls.menuOpenFolder) { onOpenFolder() },
                if (!isRecording && summary.segmentCount > 0) ContextMenuItem(ls.menuRemuxMp4) { onRemuxMp4() } else null,
                if (!isRecording && summary.hasVideo) ContextMenuItem(uploadMenuLabel) { onUploadBilibili() } else null,
                ContextMenuItem(ls.menuProperties) { onOpenProperties() },
                ContextMenuItem(ls.menuSubtitles) { onOpenSubtitles() },
                if (hasDanmaku) ContextMenuItem(ls.menuInspectDanmaku) { onInspectDanmaku() } else null,
                ContextMenuItem(ls.menuDeleteSession) { onDelete() },
            )
        },
    ) {
        if (compact) {
            val markerSuffix = if (markers.isNotEmpty()) ls.listMarkerSuffix(markers.size) else ""
            val segSuffix = if (summary.segmentCount > 1) " · ${ls.badgeSegments(summary.segmentCount)}" else ""
            val prefix = when {
                isRecording -> "${ls.badgeRecordingNow} · "
                summary.isInstantReplay -> "${ls.badgeInstantReplay} · "
                else -> ""
            }
            MediaListItem(
                title = sessionTitle,
                description = labels.sub,
                metadata = "$prefix${sessionTimeText(summary.startedAtMillis, zone)} · $durationText · ${Format.formatBytes(summary.occupiedBytes)}$segSuffix$markerSuffix",
                thumbnail = coverBitmap,
                thumbnailLoading = media == null || coverLoading,
                onPlay = onPlay,
                onDetail = onOpenDetail,
                onRetryThumbnail = onRetryThumbnail,
                playable = summary.hasVideo,
                detailLabel = ls.listItemDetail,
                onActivate = if (selectionMode) onToggleSelect else onOpenDetail,
                durationLabel = durationText,
                selectionMode = selectionMode,
                selected = selected,
                onToggleSelect = onToggleSelect,
                modifier = Modifier.focusRequester(focusRequester),
            )
        } else {
            val sessionPlatform = summary.meta?.platform
            val sessionAccent = sessionPlatform?.let { PlatformBrand.accentBarOf(it, isDark) }
                ?: if (isRecording) StatusColors.Recording else AppleColors.Accent
            val sessionSecondary = sessionPlatform?.let { PlatformBrand.secondaryAccentOf(it, isDark) }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .desktopPressScale(cardInteraction, targetScale = 0.985f)
                    .luminous3dCard(
                        shape = AppDimens.RadiusCard,
                        accentColor = sessionAccent,
                        secondaryAccent = sessionSecondary,
                        selected = selected,
                        allowMotion = allowMotion,
                        ambientSeed = summary.dir.absolutePath,
                    )
                    .hoverable(cardInteraction)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(
                        interactionSource = cardInteraction,
                        indication = null,
                        onClick = if (selectionMode) onToggleSelect else onOpenDetail,
                    ),
            ) {
                Column {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                            .background(AppleColors.SurfaceElevated),
                    ) {
                        val bm = coverBitmap
                        if (bm != null) {
                            Image(
                                bitmap = bm,
                                contentDescription = null,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        scaleX = coverScale
                                        scaleY = coverScale
                                    },
                                contentScale = ContentScale.Crop,
                            )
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

                        // 右下醒目时长
                        VideoDurationBadge(
                            text = durationText,
                            onImage = bm != null,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(9.dp),
                        )

                        // 左上状态徽章：FlowRow 自动折行，预留右上角详情/勾选安全区防碰撞
                        FlowRow(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(start = 7.dp, top = 7.dp, end = 82.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (summary.isInstantReplay) {
                                GridBadge(ls.badgeInstantReplay, StatusColors.Info, isDark)
                            }
                            if (isKeepForever) {
                                GridBadge(ls.badgeKeepForever, AppleColors.SystemTeal, isDark)
                            }
                            if (isRecording) {
                                AppTooltip(ls.recordingNowTooltip) {
                                    GridBadge(ls.badgeRecordingNow, StatusColors.Recording, isDark)
                                }
                            } else if (summary.incomplete) {
                                AppTooltip(ls.incompleteTooltip) {
                                    GridBadge(ls.badgeIncomplete, AppleColors.SystemRed, isDark)
                                }
                            }
                            if (summary.hasDanmakuMp4) {
                                GridBadge(ls.badgeBurned, AppleColors.SystemOrange, isDark)
                            } else if (summary.hasMkv) {
                                GridBadge(ls.badgeMkv, AppleColors.SystemIndigo, isDark)
                            } else if (summary.hasMp4) {
                                GridBadge(ls.badgeMp4, AppleColors.SystemGreen, isDark)
                            }
                            if (convertPhase == ConvertPhase.QUEUED) {
                                GridBadge(ls.taskQueueConverting, StatusColors.Info, isDark)
                            } else if (convertPhase == ConvertPhase.RUNNING) {
                                GridBadge(ls.taskRunningConverting, StatusColors.Info, isDark)
                            }
                            if (markers.isNotEmpty()) {
                                GridBadge(ls.badgeMarkersCount(markers.size), AppleColors.Accent, isDark)
                            }
                        }

                        // 右上角：多选模式显示勾选框，正常模式显示「查看详情」
                        if (selectionMode) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(7.dp),
                            ) {
                                AppTooltip(ls.selectionToggleTooltip) {
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(CircleShape)
                                            .background(if (selected) AppleColors.Accent else Color.Black.copy(alpha = 0.56f))
                                            .border(1.dp, Color.White.copy(alpha = 0.55f), CircleShape)
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .clickable { onToggleSelect() },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = if (selected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                            contentDescription = ls.selectionToggleTooltip,
                                            tint = if (selected && isDark) DarkAppColors.windowBackground else Color.White,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        } else {
                            Text(
                                text = ls.cardViewDetailsShort,
                                fontSize = 11.5.sp,
                                color = if (bm != null) Color.White else AppleColors.LabelPrimary,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(8.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(if (bm != null) Color.Black.copy(alpha = 0.58f) else AppleColors.CardBackground)
                                    .then(
                                        if (bm == null) Modifier.border(0.7.dp, AppleColors.HairlineBorder, RoundedCornerShape(5.dp)) else Modifier,
                                    )
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }

                        // 鼠标悬停呈现柔和详情呼出提示（不拦截点击，确保点卡片任意主体区域稳定弹出详情）
                        if (!selectionMode) {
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
                                        .border(1.dp, Color.White.copy(alpha = 0.30f), CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Info,
                                        contentDescription = ls.menuOpenDetail,
                                        tint = Color.White,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        }
                    }

                    // 卡片底栏信息：二级不再重复主播名，突出场次标题、录制时刻、占用空间与分段数
                    Column(
                        Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = sessionTitle,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                                color = AppleColors.LabelPrimary,
                            )
                            Text(
                                text = sessionTimeText(summary.startedAtMillis, zone),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppleColors.LabelSecondary,
                                maxLines = 1,
                                style = TabularNumberStyle,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(AppleColors.SurfaceElevated)
                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            val volumeSummary = buildString {
                                append(Format.formatBytes(summary.occupiedBytes))
                                if (summary.segmentCount > 1) {
                                    append(" · ").append(ls.badgeSegments(summary.segmentCount))
                                }
                            }
                            Text(
                                text = volumeSummary,
                                fontSize = 11.5.sp,
                                style = TabularNumberStyle,
                                color = AppleColors.LabelSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (markers.isNotEmpty()) {
                            val previewMarkers = remember(markers) { markers.take(2) }
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 1.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                previewMarkers.forEach { marker ->
                                    val clock = Format.formatClock(marker.positionMillis)
                                    AppTooltip(ls.markerJumpTooltip(clock, marker.label)) {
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
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                style = TabularNumberStyle,
                                                color = AppleColors.Accent,
                                                maxLines = 1,
                                            )
                                            Text(
                                                text = marker.label,
                                                fontSize = 11.5.sp,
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
                                        fontSize = 11.5.sp,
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
}

@Composable
private fun GridBadge(text: String, tone: Color, isDark: Boolean) {
    // 封面叠层使用深底高对比胶囊确保明暗底封面均满足清晰可读性
    val bg = lerp(tone, Color.Black, if (isDark) 0.44f else 0.50f).copy(alpha = 0.90f)
    Text(
        text = text,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.Medium,
        color = Color.White,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(bg)
            .border(0.6.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** 时长徽标。读不出来时显示未知而不写伪 0:00。 */
internal fun durationBadge(durationMillis: Long, strings: LibraryStrings? = null): String =
    if (durationMillis > 0L) Format.formatClock(durationMillis) else strings?.durationUnknown ?: "时长未知"

internal fun deleteSessionWithLease(
    sessionDir: File,
    strings: LibraryStrings? = null,
    recheck: () -> String?,
): String? {
    return try {
        val lease = MediaPathLeases.tryAcquire(MediaPathLeases.Kind.EXCLUSIVE, listOf(sessionDir))
            ?: return strings?.deleteBusyGeneric ?: "该场次正在使用中，请等待转换、导出或字幕任务完成后再删除"
        lease.use {
            recheck()?.let { return it }
            sessionDir.deleteRecursively()
            if (sessionDir.exists()) {
                strings?.deleteIncompleteError ?: "删除未完成，部分文件可能正被播放器或其他程序占用"
            } else null
        }
    } catch (failure: IOException) {
        AppLog.w("LibraryScreen", "删除录制场次失败：${sessionDir.name}", failure)
        strings?.deleteFailedError ?: "无法删除该场次，请检查录制目录权限后重试"
    }
}

// 兼容既有无 LibraryStrings 参数的旧单测调用签名
internal fun deleteSessionWithLease(sessionDir: File, recheck: () -> String?): String? =
    deleteSessionWithLease(sessionDir = sessionDir, strings = null, recheck = recheck)

internal fun sessionDeleteBlockReason(
    sessionDir: File,
    activeRecordingPaths: Set<String>,
    activeConvertDirs: Set<File>,
    subtitleBusy: Boolean,
    strings: LibraryStrings? = null,
): String? {
    val canonical = RecordingStorage.normalizePathKey(sessionDir)
    val activeCanonicalRecs = activeRecordingPaths.mapTo(mutableSetOf()) { p ->
        RecordingStorage.normalizePathKey(p)
    }
    if (canonical in activeCanonicalRecs) {
        return strings?.deleteBusyRecording ?: "该场次正在录制中，请先停止录制后再删除"
    }
    val isConverting = activeConvertDirs.any { d ->
        RecordingStorage.normalizePathKey(d) == canonical
    }
    if (isConverting) {
        return strings?.deleteBusyConverting ?: "该场次正在转封装或压制中，请先取消转换任务"
    }
    if (subtitleBusy) {
        return strings?.deleteBusySubtitle ?: "该场次正在生成字幕，请先取消字幕任务"
    }
    return null
}
