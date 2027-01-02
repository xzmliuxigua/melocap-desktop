package com.liverec.desktop.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.editing.EditingExportController
import com.liverec.desktop.editing.ExportPhase
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.export.exportDayLabel
import com.liverec.desktop.export.exportDaysOf
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.translate.SubtitleService
import com.liverec.desktop.translate.SubtitleTaskState
import com.liverec.desktop.ui.AvatarTones
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.NavItem
import com.liverec.desktop.ui.guide.GuideAnchorId
import com.liverec.desktop.ui.guide.guideAnchor
import com.liverec.desktop.ui.avatarChipOf
import com.liverec.desktop.ui.onNavRequested
import com.liverec.desktop.ui.components.AppSearchField
import com.liverec.desktop.ui.components.DesktopPageHeader
import com.liverec.desktop.ui.components.DesktopTopBar
import com.liverec.desktop.ui.components.StudioSummary
import com.liverec.desktop.ui.components.MediaViewSelector
import com.liverec.desktop.ui.components.MediaLoadPanel
import com.liverec.desktop.ui.components.MediaListItem
import com.liverec.desktop.ui.components.MediaThumbnailPlaceholder
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppToastHost
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.DesktopConfirmDialog
import com.liverec.desktop.ui.components.DesktopEmptyState
import com.liverec.desktop.ui.components.DesktopGhostButton
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.LocalIsWindowResizing
import com.liverec.desktop.ui.components.ThumbnailCache
import com.liverec.desktop.ui.components.VideoDurationBadge
import com.liverec.desktop.ui.components.appleCardSurface
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.ui.components.desktopSmoothWheelScroll
import com.liverec.desktop.ui.components.luminous3dCard
import com.liverec.desktop.ui.dayLabel
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.player.PlaybackRequest
import com.liverec.desktop.ui.player.VideoPropertiesDialog
import com.liverec.desktop.ui.sessionTimeText
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

private val exportMediaLoadSemaphore = Semaphore(3)

/**
 * 导出作品。
 *
 * 高光切片和剪辑成片汇到同一个目录，按**自然日**分组、一排两格 ——
 * 和录播媒体库第二级长得一样，因为用户要的就是「像相册那样」。
 *
 * 这一页不写盘、不删东西：它只是把 `ExportLibrary` 扫出来的结果画出来。
 * 归档（移动文件、改名字）发生在切片那一刻，见 `ExportLibrary.importClip`。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExportScreen(onRequestPlay: (PlaybackRequest) -> Unit = {}) {
    val language = LocalAppLanguage.current
    val libraryStrings = LocalAppStrings.current.library
    val config by MonitorHost.config.collectAsState()
    val initialFfmpegPath = remember(config.ffmpegPath) {
        FFmpegEngine.peekCachedFfmpegPath(config.ffmpegPath) ?: config.ffmpegPath
    }
    val ffmpegPath by produceState(initialValue = initialFfmpegPath, key1 = config.ffmpegPath) {
        value = withContext(Dispatchers.IO) { FFmpegEngine.resolveFfmpegPath(config.ffmpegPath) }
    }
    val coroutineScope = rememberCoroutineScope()
    val subtitleJobs by SubtitleService.jobs.collectAsState()
    val exportJobs by EditingExportController.jobs.collectAsState()
    val runningExportJobs = remember(exportJobs) { exportJobs.filter { it.phase == ExportPhase.RUNNING } }
    val exportRevision by ExportLibrary.revision.collectAsState()
    var refreshTrigger by remember { mutableIntStateOf(0) }
    val initialRootKey = remember { ExportLibrary.root().absolutePath }
    val cachedItems = remember(initialRootKey) { MediaScreenCache.exportItemsByRoot[initialRootKey] }
    var items by remember { mutableStateOf(cachedItems.orEmpty()) }
    var loaded by remember { mutableStateOf(cachedItems != null) }
    var scanning by remember { mutableStateOf(false) }
    var scanError by remember { mutableStateOf<Throwable?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var viewMode by remember { mutableStateOf(MediaViewMode.Grid) }
    var propertiesTarget by remember { mutableStateOf<ExportLibrary.Item?>(null) }
    var deleteTarget by remember { mutableStateOf<ExportLibrary.Item?>(null) }
    var snackbarMessage by remember { mutableStateOf<String?>(null) }
    val gridState = rememberLazyGridState()
    val zone = remember { TimeZone.getDefault() }
    // 非快照线程安全缓存：删除或刷新时保留未变动作品的探测结果，避免删 1 条清空全页缓存及 SnapshotStateMap 扇出重组。
    val mediaCache = remember(ffmpegPath) { ConcurrentHashMap<String, ExportMedia>() }

    LaunchedEffect(items) {
        val livePaths = items.mapTo(HashSet(items.size)) { it.file.absolutePath }
        mediaCache.keys.retainAll(livePaths)
    }

    LaunchedEffect(Unit) {
        ExportLibrary.updates.collect { refreshTrigger++ }
    }

    LaunchedEffect(refreshTrigger, exportRevision) {
        scanning = true
        scanError = null
        try {
            val (rootPath, fresh) = withContext(Dispatchers.IO) {
                val root = ExportLibrary.root()
                requireReadableMediaDirectory(root)
                root.absolutePath to ExportLibrary.items(root)
            }
            // 仅在协程仍活跃且为最新代次时写共享缓存，防止被取消的旧扫描回写脏列表
            MediaScreenCache.exportItemsByRoot[rootPath] = fresh
            items = fresh
            loaded = true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            scanError = failure
        } finally {
            scanning = false
        }
    }

    val visibleItems = remember(items, searchQuery) {
        val query = searchQuery.trim()
        if (query.isEmpty()) items else items.filter {
            it.label.contains(query, true) || it.file.name.contains(query, true) || it.originName?.contains(query, true) == true
        }
    }
    val contentState = mediaLoadState(loaded && !(scanning && items.isEmpty()), scanError, visibleItems.size, searchQuery)
    val days = remember(visibleItems, zone) { exportDaysOf(visibleItems, zone) }
    // 「今天/昨天」相对**现在**算。进页面时取一次就够，不该随重组跳
    val now = remember(refreshTrigger) { System.currentTimeMillis() }
    val totalBytes = remember(items) { items.sumOf { it.sizeBytes } }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            DesktopTopBar(
                title = tr("导出作品"),
                subtitle = tr("{0} 个 · {1}", items.size, Format.formatBytes(totalBytes)) +
                    if (searchQuery.isNotBlank()) tr(" · 匹配 {0} 个", visibleItems.size) else "",
                actions = {
                    DesktopGhostButton(
                        onClick = { coroutineScope.launch(Dispatchers.IO) { DesktopUtils.openDirectory(ExportLibrary.root()) } },
                        modifier = Modifier.guideAnchor(GuideAnchorId.EXPORT_OPEN_FOLDER),
                    ) {
                        Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(15.dp), tint = AppleColors.LabelSecondary)
                        Spacer(Modifier.width(5.dp))
                        Text(tr("导出目录"))
                    }
                    AppTooltip(text = tr("刷新")) {
                        IconButton(
                            onClick = { refreshTrigger++ },
                            modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = tr("刷新"), tint = AppleColors.LabelSecondary)
                        }
                    }
                },
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 16.dp)
                    .guideAnchor(GuideAnchorId.EXPORT_CONTENT_AREA),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
            Row(
                Modifier.fillMaxWidth().guideAnchor(GuideAnchorId.EXPORT_SEARCH_VIEW_BAR),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppSearchField(searchQuery, { searchQuery = it }, placeholder = tr("搜索作品、文件名…"), modifier = Modifier.weight(1f))
                MediaViewSelector(viewMode) { viewMode = it }
            }

            if (runningExportJobs.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .appleCardSurface(AppDimens.RadiusCard)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    runningExportJobs.forEach { job ->
                        val pct = (job.progress.coerceIn(0f, 1f) * 100).toInt()
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = tr("正在导出"),
                                    color = AppleColors.Accent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(AppDimens.RadiusPill)
                                        .background(AppleColors.AccentSoft)
                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                                Text(
                                    text = job.projectName.ifBlank { tr("剪辑成片") },
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AppleColors.LabelPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = "${job.message?.takeIf { it.isNotBlank() } ?: tr("处理中…")} · $pct%",
                                    style = TabularNumberStyle,
                                    fontSize = 12.sp,
                                    color = AppleColors.LabelSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                DesktopGhostButton(
                                    onClick = { onNavRequested?.invoke(NavItem.CONVERSION) },
                                    modifier = Modifier.height(26.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                ) {
                                    Text(tr("查看队列"), fontSize = 12.sp)
                                }
                                DesktopGhostButton(
                                    onClick = { EditingExportController.cancel(job.id) },
                                    danger = true,
                                    modifier = Modifier.height(26.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                ) {
                                    Text(tr("取消"), fontSize = 12.sp)
                                }
                            }
                            LinearProgressIndicator(
                                progress = { job.progress.coerceIn(0f, 1f) },
                                color = AppleColors.Accent,
                                trackColor = AppleColors.SurfaceElevated,
                                modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                            )
                        }
                    }
                }
            }

            val isWindowResizing = LocalIsWindowResizing.current
            AnimatedContent(
                targetState = contentState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                transitionSpec = {
                    if (isWindowResizing) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        fadeIn(AppMotion.quickTween(160)) togetherWith fadeOut(AppMotion.quickExitTween(95))
                    }
                },
                label = "export_load_state",
            ) { stateNow ->
            if (stateNow != MediaLoadState.Ready) {
                MediaLoadPanel(stateNow, "作品", scanError, Modifier.fillMaxSize(),
                    onRetry = { refreshTrigger++ }, onClear = { searchQuery = "" })
            } else {
                AnimatedContent(
                    targetState = viewMode,
                    modifier = Modifier.fillMaxSize(),
                    transitionSpec = {
                        if (isWindowResizing) {
                            EnterTransition.None togetherWith ExitTransition.None
                        } else {
                            AppMotion.tabFadeSpec()
                        }
                    },
                    label = "export_view_mode",
                ) { activeViewMode ->
                Box(modifier = Modifier.fillMaxSize()) {
                    LazyVerticalGrid(
                        state = gridState,
                        modifier = Modifier.fillMaxSize().desktopSmoothWheelScroll(gridState),
                        columns = if (activeViewMode == MediaViewMode.List) GridCells.Fixed(1) else GridCells.Adaptive(minSize = 350.dp),
                        contentPadding = PaddingValues(end = 10.dp, bottom = 12.dp),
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
                                    text = dayLabel(day.dayStartMillis, now, zone, libraryStrings),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = AppleColors.LabelPrimary,
                                    modifier = Modifier.padding(top = 6.dp),
                                )
                            }
                            items(
                                items = day.items,
                                key = { it.file.absolutePath },
                                contentType = { if (activeViewMode == MediaViewMode.List) "export_list_item" else "export_grid_card" },
                            ) { item ->
                                val itemKey = item.canonicalPath
                                val subJob = subtitleJobs[itemKey]
                                val fileStamp = "${item.lastModifiedMillis}:${item.sizeBytes}"
                                val hasSub by produceState(
                                    initialValue = false,
                                    key1 = itemKey,
                                    key2 = fileStamp,
                                    key3 = subJob?.busy to refreshTrigger,
                                ) {
                                    value = withContext(Dispatchers.IO) { ExportLibrary.hasSubtitle(item) }
                                }
                                Box(
                                    modifier = Modifier.animateItem(
                                        fadeInSpec = null,
                                        placementSpec = if (isWindowResizing) null else AppMotion.PlacementSpring,
                                        fadeOutSpec = if (isWindowResizing) null else tween(AppMotion.QuickDurationMs),
                                    ),
                                ) {
                                    ExportGridCard(
                                        item = item,
                                        zone = zone,
                                        ffmpegPath = ffmpegPath,
                                        refreshKey = fileStamp,
                                        mediaCache = mediaCache,
                                        compact = activeViewMode == MediaViewMode.List,
                                        hasSubtitle = hasSub,
                                        subtitleJob = subJob,
                                        onPlay = { onRequestPlay(playbackRequestOf(item, zone, language)) },
                                        onQuickClip = { onRequestPlay(playbackRequestOf(item, zone, language).copy(isClipping = true)) },
                                        onProperties = { propertiesTarget = item },
                                        onOpenExternal = {
                                            coroutineScope.launch {
                                                withContext(Dispatchers.IO) {
                                                    DesktopUtils.playVideoWithDanmaku(
                                                        videoFile = item.file,
                                                        assFile = ExportLibrary.assFileFor(item.file).takeIf { it.isFile && it.length() > 0L },
                                                        customPlayerPath = config.customPlayerPath,
                                                        autoLoadDanmaku = config.autoLoadDanmaku,
                                                    )
                                                }
                                            }
                                        },
                                        onUploadSubmitted = {
                                            snackbarMessage = I18nCatalog.tr(language, "已加入 B 站投稿队列，可在转码队列查看进度")
                                        },
                                        onDelete = { deleteTarget = item },
                                    )
                                }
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
            }
            }
        }

        propertiesTarget?.let { target ->
            VideoPropertiesDialog(
                title = target.label.ifBlank { target.originName ?: target.file.nameWithoutExtension },
                files = listOf(target.file),
                sessionDir = null,
                ffmpegPath = ffmpegPath,
                onDismiss = { propertiesTarget = null },
            )
        }

        deleteTarget?.let { target ->
            DesktopConfirmDialog(
                onDismissRequest = { deleteTarget = null },
                title = tr("确认删除导出作品"),
                message = tr(
                    "确定要删除以下导出文件及关联同名字幕吗？\n\n文件：{0}\n大小：{1}\n\n此操作不可撤销。",
                    target.file.name,
                    Format.formatBytes(target.sizeBytes),
                ),
                confirmText = tr("删除"),
                danger = true,
                onConfirm = {
                    coroutineScope.launch {
                        val outcome = withContext(Dispatchers.IO) { ExportLibrary.deleteItem(target) }
                        deleteTarget = null
                        if (outcome.deleted) {
                            mediaCache.remove(target.file.absolutePath)?.thumbnail?.let {
                                ThumbnailCache.invalidate(it.absolutePath)
                            }
                            snackbarMessage = I18nCatalog.format(
                                language,
                                "已删除 {0}（释放 {1}）",
                                target.file.name,
                                Format.formatBytes(outcome.freedBytes),
                            )
                        } else {
                            snackbarMessage = outcome.reason
                        }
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

/** 一条作品的预览图与时长。读盘贵，按文件缓存；所有文件属性均在 IO 线程快照。 */
internal data class ExportMedia(
    val thumbnail: File?,
    val durationMillis: Long,
    val thumbnailVersion: Long = 0L,
    val sourceSizeBytes: Long = -1L,
    val sourceLastModifiedMillis: Long = -1L,
)

private suspend fun loadExportMedia(
    item: ExportLibrary.Item,
    ffmpegPath: String,
    forceThumbnail: Boolean = false,
): ExportMedia = exportMediaLoadSemaphore.withPermit {
    withContext(Dispatchers.IO) {
        // 缩略图落在系统临时目录，不污染导出目录：那一页只该有 .mp4
        val cacheDir = File(System.getProperty("java.io.tmpdir") ?: ".", "liverec-export-thumbs").apply { mkdirs() }
        val thumb = File(cacheDir, item.file.nameWithoutExtension + ".jpg")

        val thumbnail = when {
            !forceThumbnail && thumb.exists() && thumb.length() > 0L && thumb.lastModified() >= item.lastModifiedMillis -> thumb
            else -> {
                // 无论是手动重试还是导出视频被覆盖后自动重抽，都先让内存缓存失效，避免旧封面被 peek 复用
                ThumbnailCache.invalidate(thumb.absolutePath)
                if (FFmpegEngine.extractCover(item.file, thumb, ffmpegBin = ffmpegPath)) thumb else null
            }
        }

        val duration = runCatching {
            MediaProbe.probe(item.file, ffmpegPath).durationMillis
        }.getOrDefault(0L)

        ExportMedia(
            thumbnail = thumbnail,
            durationMillis = duration,
            thumbnailVersion = thumbnail?.lastModified() ?: 0L,
            sourceSizeBytes = item.sizeBytes,
            sourceLastModifiedMillis = item.lastModifiedMillis,
        )
    }
}

internal fun playbackRequestOf(
    item: ExportLibrary.Item,
    zone: TimeZone = TimeZone.getDefault(),
    language: AppLanguage = AppLanguage.ZH_CN,
): PlaybackRequest {
    val time = sessionTimeText(item.atMillis, zone)
    val title = item.label.ifBlank { item.originName ?: I18nCatalog.tr(language, "导出作品") }
    return PlaybackRequest(
        files = listOf(item.file),
        sessionDir = null,
        title = title,
        subtitle = "$time · ${Format.formatBytes(item.sizeBytes)}",
        allowSubtitleTools = false,
    )
}

@Composable
internal fun ExportGridCard(
    item: ExportLibrary.Item,
    zone: TimeZone,
    ffmpegPath: String,
    refreshKey: String,
    mediaCache: MutableMap<String, ExportMedia>,
    compact: Boolean,
    hasSubtitle: Boolean,
    subtitleJob: SubtitleTaskState?,
    onPlay: () -> Unit,
    onQuickClip: () -> Unit = {},
    onProperties: () -> Unit,
    onOpenExternal: () -> Unit,
    onUploadSubmitted: () -> Unit = {},
    onDelete: () -> Unit,
) {
    val language = LocalAppLanguage.current
    val path = item.file.absolutePath
    val cardScope = rememberCoroutineScope()
    val isReplay = ExportLibrary.isReplayItem(item)
    val unknownStreamer = tr("未知主播")
    val displayLabel = if (isReplay) {
        if (item.label == "回放") unknownStreamer else item.label.removeSuffix("_回放").ifBlank { unknownStreamer }
    } else item.label
    val hasDanmaku by produceState(initialValue = false, key1 = path, key2 = refreshKey) {
        value = withContext(Dispatchers.IO) { ExportLibrary.hasDanmaku(item) }
    }
    val itemDetails = buildList {
        if (isReplay) add(tr("即时回放"))
        if (hasDanmaku) add(tr("含弹幕"))
    }
    var retry by remember(path) { mutableIntStateOf(0) }
    val cachedMedia = mediaCache[path]?.takeIf { cached ->
        (cached.sourceSizeBytes < 0L || cached.sourceSizeBytes == item.sizeBytes) &&
            (cached.sourceLastModifiedMillis < 0L || cached.sourceLastModifiedMillis == item.lastModifiedMillis)
    }
    val onRetryThumbnail: () -> Unit = {
        mediaCache.remove(path)?.thumbnail?.let { ThumbnailCache.invalidate(it.absolutePath) }
        retry++
    }
    val media by produceState<ExportMedia?>(
        initialValue = cachedMedia,
        key1 = path,
        key2 = refreshKey,
        key3 = ffmpegPath to retry,
    ) {
        if (retry == 0 && cachedMedia != null) {
            value = cachedMedia
            return@produceState
        }
        if (ffmpegPath.isBlank()) return@produceState
        if (retry > 0) value = null
        try {
            val loaded = loadExportMedia(item, ffmpegPath, retry > 0)
            mediaCache[path] = loaded
            value = loaded
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            value = ExportMedia(null, 0L, 0L, item.sizeBytes, item.lastModifiedMillis)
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
        // 未变时直接命中内存 LRU，封面被替换时自动刷新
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

    val openFolderAsync: () -> Unit = {
        cardScope.launch(Dispatchers.IO) { DesktopUtils.openDirectory(item.file.parentFile) }
    }

    val cardInteraction = remember { MutableInteractionSource() }
    val cardHovered by cardInteraction.collectIsHoveredAsState()
    val cardBorderColor by animateColorAsState(
        targetValue = if (cardHovered && item.isPlayable) AppleColors.Accent.copy(alpha = 0.5f) else AppleColors.HairlineBorder,
        animationSpec = tween(140),
        label = "export_card_border",
    )

    var showUploadDialog by remember(item.canonicalPath) { mutableStateOf(false) }
    if (showUploadDialog) {
        val uploadCfg = remember {
            MonitorHost.currentConfigOrNull()?.bilibiliUpload ?: com.liverec.desktop.data.BilibiliUploadConfig()
        }
        val safeExportSource = displayLabel.ifBlank { I18nCatalog.tr(language, "导出作品") }
        val initialMeta = remember(item.canonicalPath, uploadCfg, safeExportSource) {
            com.liverec.desktop.upload.BilibiliUploadMetadata(
                title = displayLabel.ifBlank { item.file.nameWithoutExtension }.take(80),
                copyright = uploadCfg.copyright,
                source = safeExportSource.take(200),
                tid = uploadCfg.tid,
                tags = uploadCfg.tags,
                desc = "",
                line = uploadCfg.line,
            )
        }
        com.liverec.desktop.ui.components.BilibiliUploadDialog(
            files = listOf(item.file),
            initialMetadata = initialMeta,
            sessionDir = null,
            precomputedTotalBytes = item.sizeBytes,
            onDismissRequest = { showUploadDialog = false },
            onSubmitted = { onUploadSubmitted() },
        )
    }

    ContextMenuArea(
        items = {
            listOfNotNull(
                if (item.isPlayable) ContextMenuItem(I18nCatalog.tr(language, "播放")) { onPlay() } else null,
                if (item.isPlayable) ContextMenuItem(I18nCatalog.tr(language, "快速切片")) { onQuickClip() } else null,
                if (item.isPlayable) ContextMenuItem(I18nCatalog.tr(language, "投稿到 B 站")) { showUploadDialog = true } else null,
                if (item.isPlayable) ContextMenuItem(I18nCatalog.tr(language, "用外部播放器打开")) { onOpenExternal() } else null,
                ContextMenuItem(I18nCatalog.tr(language, "视频属性")) { onProperties() },
                ContextMenuItem(I18nCatalog.tr(language, "在文件夹中显示")) { openFolderAsync() },
                ContextMenuItem(I18nCatalog.tr(language, "删除作品")) { onDelete() },
            )
        },
    ) {
        if (compact) {
            val durationText = durationBadgeOf(media?.durationMillis ?: 0L, language)
            MediaListItem(displayLabel.ifBlank { item.file.nameWithoutExtension }, item.file.name,
                buildList {
                    addAll(itemDetails)
                    add(sessionTimeText(item.atMillis, zone))
                    add(durationText)
                    add(Format.formatBytes(item.sizeBytes))
                    if (hasSubtitle) add("CC")
                }.joinToString(" · "),
                coverBitmap, media == null || coverLoading, onPlay, openFolderAsync, onRetryThumbnail,
                playable = item.isPlayable, detailLabel = tr("文件夹"), onActivate = { if (item.isPlayable) onPlay() else openFolderAsync() },
                durationLabel = durationText)
        } else Box(
            modifier = Modifier
                .fillMaxWidth()
                .desktopPressScale(cardInteraction, enabled = item.isPlayable, targetScale = 0.985f)
                .luminous3dCard(
                    shape = AppDimens.RadiusCard,
                    accentColor = if (isReplay) com.liverec.desktop.ui.theme.StatusColors.Info else AppleColors.Accent,
                    allowMotion = item.isPlayable,
                )
                .hoverable(cardInteraction)
                .then(if (item.isPlayable) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                .clickable(
                    interactionSource = cardInteraction,
                    indication = null,
                    enabled = item.isPlayable,
                    onClick = onPlay,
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

                    VideoDurationBadge(
                        text = durationBadgeOf(media?.durationMillis ?: 0L, language),
                        onImage = bm != null,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(9.dp),
                    )

                    Row(
                        Modifier.align(Alignment.TopStart).padding(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        itemDetails.forEach { detail ->
                            Text(
                                text = detail,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = AppleColors.LabelPrimary,
                                maxLines = 1,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(AppleColors.CardBackground)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        if (!item.isPlayable) {
                            Text(
                                text = tr("⚠ 空文件"),
                                fontSize = 12.sp,
                                color = Color.White,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(AppleColors.SystemRed.copy(alpha = 0.85f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        if (subtitleJob?.busy == true) {
                            Text(
                                text = tr("字幕 {0}%", (subtitleJob.progress * 100).toInt()),
                                fontSize = 12.sp,
                                color = Color.White,
                                style = TabularNumberStyle,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(AppleColors.Accent.copy(alpha = 0.9f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        } else if (hasSubtitle) {
                            Text(
                                text = "CC",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(AppleColors.Accent.copy(alpha = 0.9f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = cardHovered && item.isPlayable,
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
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = tr("播放"),
                                tint = Color.White,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                }

                Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = displayLabel.ifBlank { tr("未命名成片") },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                            color = AppleColors.LabelPrimary,
                        )
                        Text(
                            text = sessionTimeText(item.atMillis, zone),
                            fontSize = 12.sp,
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = item.originName ?: Format.formatBytes(item.sizeBytes),
                            style = LocalTextStyle.current.merge(TabularNumberStyle),
                            fontSize = 12.sp,
                            color = AppleColors.LabelSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (item.isPlayable) {
                                AppTooltip(tr("投稿到 B 站")) {
                                    IconButton(onClick = { showUploadDialog = true }, modifier = Modifier.size(26.dp)) {
                                        Icon(
                                            imageVector = Icons.Default.CloudUpload,
                                            contentDescription = tr("投稿到 B 站"),
                                            tint = AppleColors.LabelSecondary,
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                }
                                AppTooltip(tr("用外部播放器打开")) {
                                    IconButton(onClick = onOpenExternal, modifier = Modifier.size(26.dp)) {
                                        Icon(
                                            imageVector = Icons.Default.PlayCircle,
                                            contentDescription = tr("外部播放器"),
                                            tint = AppleColors.LabelSecondary,
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                }
                            }
                            AppTooltip(tr("视频属性")) {
                                IconButton(onClick = onProperties, modifier = Modifier.size(26.dp)) {
                                    Icon(
                                        imageVector = Icons.Default.Info,
                                        contentDescription = tr("视频属性"),
                                        tint = AppleColors.LabelSecondary,
                                        modifier = Modifier.size(15.dp),
                                    )
                                }
                            }
                            AppTooltip(tr("删除作品")) {
                                IconButton(onClick = onDelete, modifier = Modifier.size(26.dp)) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = tr("删除作品"),
                                        tint = AppleColors.SystemRed,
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
}

/** 时长徽标。读不出来时**不写 `0:00`**（那是句假话），也不留空。 */
private fun durationBadgeOf(durationMillis: Long, language: AppLanguage = AppLanguage.ZH_CN): String =
    if (durationMillis > 0L) Format.formatClock(durationMillis) else I18nCatalog.tr(language, "时长未知")
