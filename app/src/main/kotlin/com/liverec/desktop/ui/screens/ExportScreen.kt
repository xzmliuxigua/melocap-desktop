package com.liverec.desktop.ui.screens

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
import androidx.compose.ui.graphics.toComposeImageBitmap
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
import com.liverec.desktop.ui.components.SubtitleDialog
import com.liverec.desktop.ui.components.appleCardSurface
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.ui.components.desktopSmoothWheelScroll
import com.liverec.desktop.ui.player.PlaybackRequest
import com.liverec.desktop.ui.player.VideoPropertiesDialog
import com.liverec.desktop.ui.sessionTimeText
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage
import java.io.File
import java.util.TimeZone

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
    val config by MonitorHost.config.collectAsState()
    val ffmpegPath = remember(config.ffmpegPath) {
        FFmpegEngine.resolveFfmpegPath(config.ffmpegPath)
    }
    val coroutineScope = rememberCoroutineScope()
    val subtitleJobs by SubtitleService.jobs.collectAsState()
    val exportJobs by EditingExportController.jobs.collectAsState()
    val runningExportJobs = remember(exportJobs) { exportJobs.filter { it.phase == ExportPhase.RUNNING } }
    val exportRevision by ExportLibrary.revision.collectAsState()
    var refreshTrigger by remember { mutableIntStateOf(0) }
    var subtitleRevision by remember { mutableIntStateOf(0) }
    val initialRootKey = remember { ExportLibrary.root().absolutePath }
    val cachedItems = remember(initialRootKey) { MediaScreenCache.exportItemsByRoot[initialRootKey] }
    var items by remember { mutableStateOf(cachedItems.orEmpty()) }
    var loaded by remember { mutableStateOf(cachedItems != null) }
    var scanning by remember { mutableStateOf(false) }
    var scanError by remember { mutableStateOf<Throwable?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var viewMode by remember { mutableStateOf(MediaViewMode.Grid) }
    var subtitleTarget by remember { mutableStateOf<ExportLibrary.Item?>(null) }
    var propertiesTarget by remember { mutableStateOf<ExportLibrary.Item?>(null) }
    var deleteTarget by remember { mutableStateOf<ExportLibrary.Item?>(null) }
    var snackbarMessage by remember { mutableStateOf<String?>(null) }
    val gridState = rememberLazyGridState()
    val zone = remember { TimeZone.getDefault() }
    // 手动刷新、作品库修订和回放归档通知都使列表与预览缓存失效。
    val mediaCache = remember(refreshTrigger, exportRevision) { mutableStateMapOf<String, ExportMedia>() }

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
                title = "导出作品",
                subtitle = "${items.size} 个 · ${Format.formatBytes(totalBytes)}" +
                    if (searchQuery.isNotBlank()) " · 匹配 ${visibleItems.size} 个" else "",
                actions = {
                    DesktopGhostButton(
                        onClick = { DesktopUtils.openDirectory(ExportLibrary.root()) },
                    ) {
                        Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(15.dp), tint = AppleColors.LabelSecondary)
                        Spacer(Modifier.width(5.dp))
                        Text("导出目录")
                    }
                    AppTooltip(text = "刷新") {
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
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                AppSearchField(searchQuery, { searchQuery = it }, placeholder = "搜索作品、文件名…", modifier = Modifier.weight(1f))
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
                                    text = "正在导出",
                                    color = AppleColors.Accent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(AppDimens.RadiusPill)
                                        .background(AppleColors.AccentSoft)
                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                                Text(
                                    text = job.projectName.ifBlank { "剪辑成片" },
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AppleColors.LabelPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = "${job.message?.takeIf { it.isNotBlank() } ?: "处理中…"} · $pct%",
                                    style = TabularNumberStyle,
                                    fontSize = 11.5.sp,
                                    color = AppleColors.LabelSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                DesktopGhostButton(
                                    onClick = { onNavRequested?.invoke(NavItem.CONVERSION) },
                                    modifier = Modifier.height(26.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                ) {
                                    Text("查看队列", fontSize = 11.sp)
                                }
                                DesktopGhostButton(
                                    onClick = { EditingExportController.cancel(job.id) },
                                    danger = true,
                                    modifier = Modifier.height(26.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                ) {
                                    Text("取消", fontSize = 11.sp)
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

            if (contentState != MediaLoadState.Ready) {
                MediaLoadPanel(contentState, "作品", scanError, Modifier.fillMaxWidth().weight(1f),
                    onRetry = { refreshTrigger++ }, onClear = { searchQuery = "" })
            } else {
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    LazyVerticalGrid(
                        state = gridState,
                        modifier = Modifier.fillMaxSize().desktopSmoothWheelScroll(gridState),
                        columns = if (viewMode == MediaViewMode.List) GridCells.Fixed(1) else GridCells.Adaptive(minSize = 350.dp),
                        contentPadding = PaddingValues(end = 10.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        days.forEach { day ->
                            item(
                                key = "day-${day.dayStartMillis}",
                                span = { GridItemSpan(maxLineSpan) },
                            ) {
                                Text(
                                    text = exportDayLabel(day.dayStartMillis, now, zone),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = AppleColors.LabelPrimary,
                                    modifier = Modifier.padding(top = 6.dp),
                                )
                            }
                            items(day.items, key = { it.file.absolutePath }) { item ->
                                val itemKey = remember(item.file.absolutePath) {
                                    runCatching { item.file.canonicalPath }.getOrElse { item.file.absolutePath }
                                }
                                val subJob = subtitleJobs[itemKey]
                                val hasSub by produceState(
                                    initialValue = false,
                                    key1 = itemKey,
                                    key2 = subtitleRevision to exportRevision,
                                    key3 = subJob?.busy to refreshTrigger,
                                ) {
                                    value = withContext(Dispatchers.IO) { ExportLibrary.hasSubtitle(item) }
                                }
                                Box(
                                    modifier = Modifier.animateItem(
                                        fadeInSpec = tween(AppMotion.PageEnterMs),
                                        placementSpec = AppMotion.PlacementSpring,
                                        fadeOutSpec = tween(AppMotion.QuickDurationMs),
                                    ),
                                ) {
                                    ExportGridCard(
                                        item = item,
                                        zone = zone,
                                        ffmpegPath = ffmpegPath,
                                        refreshKey = "$refreshTrigger:$exportRevision:${item.file.lastModified()}:${item.sizeBytes}",
                                        mediaCache = mediaCache,
                                        compact = viewMode == MediaViewMode.List,
                                        hasSubtitle = hasSub,
                                        subtitleJob = subJob,
                                        onPlay = { onRequestPlay(playbackRequestOf(item, zone)) },
                                        onQuickClip = { onRequestPlay(playbackRequestOf(item, zone).copy(isClipping = true)) },
                                        onSubtitles = { subtitleTarget = item },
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

        subtitleTarget?.let { target ->
            SubtitleDialog(
                files = listOf(target.file),
                sessionDir = null,
                onDismiss = { subtitleTarget = null },
                onChanged = { subtitleRevision++ },
            )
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
                title = "确认删除导出作品",
                message = "确定要删除以下导出文件及关联同名字幕吗？\n\n文件：${target.file.name}\n大小：${Format.formatBytes(target.sizeBytes)}\n\n此操作不可撤销。",
                confirmText = "删除",
                danger = true,
                onConfirm = {
                    coroutineScope.launch {
                        val outcome = withContext(Dispatchers.IO) { ExportLibrary.deleteItem(target) }
                        deleteTarget = null
                        if (outcome.deleted) {
                            mediaCache.remove(target.file.absolutePath)
                            refreshTrigger++
                            snackbarMessage = "已删除 ${target.file.name}（释放 ${Format.formatBytes(outcome.freedBytes)}）"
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

/** 一条作品的预览图与时长。读盘贵，按文件缓存。 */
private data class ExportMedia(val thumbnail: File?, val durationMillis: Long, val thumbnailVersion: Long = thumbnail?.lastModified() ?: 0L)

private suspend fun loadExportMedia(
    item: ExportLibrary.Item,
    ffmpegPath: String,
    forceThumbnail: Boolean = false,
): ExportMedia = withContext(Dispatchers.IO) {
    // 缩略图落在系统临时目录，不污染导出目录：那一页只该有 .mp4
    val cacheDir = File(System.getProperty("java.io.tmpdir") ?: ".", "liverec-export-thumbs").apply { mkdirs() }
    val thumb = File(cacheDir, item.file.nameWithoutExtension + ".jpg")

    val thumbnail = when {
        !forceThumbnail && thumb.exists() && thumb.length() > 0L && thumb.lastModified() >= item.file.lastModified() -> thumb
        else -> if (FFmpegEngine.extractCover(item.file, thumb, ffmpegBin = ffmpegPath)) thumb else null
    }

    val duration = runCatching {
        MediaProbe.probe(item.file, ffmpegPath).durationMillis
    }.getOrDefault(0L)

    ExportMedia(thumbnail, duration)
}

private fun playbackRequestOf(item: ExportLibrary.Item, zone: TimeZone): PlaybackRequest {
    val time = sessionTimeText(item.atMillis, zone)
    val title = item.label.ifBlank { item.originName ?: "导出作品" }
    return PlaybackRequest(
        files = listOf(item.file),
        sessionDir = null,
        title = title,
        subtitle = "$time · ${Format.formatBytes(item.sizeBytes)}",
    )
}

@Composable
private fun ExportGridCard(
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
    onSubtitles: () -> Unit,
    onProperties: () -> Unit,
    onOpenExternal: () -> Unit,
    onDelete: () -> Unit,
) {
    val path = item.file.absolutePath
    val isReplay = ExportLibrary.isReplayItem(item)
    val displayLabel = if (isReplay) {
        if (item.label == "回放") "未知主播" else item.label.removeSuffix("_回放").ifBlank { "未知主播" }
    } else item.label
    val hasDanmaku by produceState(initialValue = false, key1 = path, key2 = refreshKey) {
        value = withContext(Dispatchers.IO) { ExportLibrary.hasDanmaku(item) }
    }
    val itemDetails = buildList {
        if (isReplay) add("即时回放")
        if (hasDanmaku) add("含弹幕")
    }
    var retry by remember(path) { mutableIntStateOf(0) }
    val onRetryThumbnail: () -> Unit = { mediaCache.remove(path); retry++ }
    val media by produceState<ExportMedia?>(
        initialValue = mediaCache[path], key1 = path, key2 = refreshKey, key3 = ffmpegPath to retry,
    ) {
        value = null
        try {
            value = mediaCache[path] ?: loadExportMedia(item, ffmpegPath, retry > 0).also { mediaCache[path] = it }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            value = ExportMedia(null, 0L)
        }
    }

    var coverBitmap by remember(media) { mutableStateOf<ImageBitmap?>(null) }
    var coverLoading by remember(media) { mutableStateOf(media?.thumbnail != null) }
    LaunchedEffect(media) {
        val file = media?.thumbnail
        coverBitmap = if (file != null) {
            withContext(Dispatchers.IO) { com.liverec.desktop.ui.components.ThumbnailCache.load(file) }
        } else null
        coverLoading = false
    }

    val cardInteraction = remember { MutableInteractionSource() }
    val cardHovered by cardInteraction.collectIsHoveredAsState()
    val cardBorderColor by animateColorAsState(
        targetValue = if (cardHovered && item.isPlayable) AppleColors.Accent.copy(alpha = 0.5f) else AppleColors.HairlineBorder,
        animationSpec = tween(140),
        label = "export_card_border",
    )

    ContextMenuArea(
        items = {
            listOfNotNull(
                if (item.isPlayable) ContextMenuItem("播放") { onPlay() } else null,
                if (item.isPlayable) ContextMenuItem("快速切片") { onQuickClip() } else null,
                if (item.isPlayable) ContextMenuItem("用外部播放器打开") { onOpenExternal() } else null,
                if (item.isPlayable) ContextMenuItem(if (hasSubtitle) "查看/更新语音字幕" else "生成语音字幕") { onSubtitles() } else null,
                ContextMenuItem("视频属性") { onProperties() },
                ContextMenuItem("在文件夹中显示") { DesktopUtils.openDirectory(item.file.parentFile) },
                ContextMenuItem("删除作品") { onDelete() },
            )
        },
    ) {
        if (compact) {
            val openFolder: () -> Unit = { DesktopUtils.openDirectory(item.file.parentFile) }
            MediaListItem(displayLabel.ifBlank { item.file.nameWithoutExtension }, item.file.name,
                buildList {
                    addAll(itemDetails)
                    add(sessionTimeText(item.atMillis, zone))
                    add(durationBadgeOf(media?.durationMillis ?: 0L))
                    add(Format.formatBytes(item.sizeBytes))
                    if (hasSubtitle) add("CC")
                }.joinToString(" · "),
                coverBitmap, media == null || coverLoading, onPlay, openFolder, onRetryThumbnail,
                playable = item.isPlayable, detailLabel = "文件夹", onActivate = { if (item.isPlayable) onPlay() else openFolder() })
        } else Box(
            modifier = Modifier
                .fillMaxWidth()
                .desktopPressScale(cardInteraction, enabled = item.isPlayable, targetScale = 0.985f)
                .appleCardSurface(AppDimens.RadiusCard)
                .hoverable(cardInteraction)
                .then(if (item.isPlayable) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                .clickable(
                    interactionSource = cardInteraction,
                    indication = null,
                    enabled = item.isPlayable,
                    onClick = onPlay,
                )
                .then(
                    if (cardHovered && item.isPlayable) {
                        Modifier.border(1.0.dp, cardBorderColor, AppDimens.RadiusCard)
                    } else {
                        Modifier
                    },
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

                    Text(
                        text = durationBadgeOf(media?.durationMillis ?: 0L),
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

                    Row(
                        Modifier.align(Alignment.TopStart).padding(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        itemDetails.forEach { detail ->
                            Text(
                                text = detail,
                                fontSize = 11.sp,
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
                                text = "⚠ 空文件",
                                fontSize = 11.sp,
                                color = Color.White,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(AppleColors.SystemRed.copy(alpha = 0.85f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        if (subtitleJob?.busy == true) {
                            Text(
                                text = "字幕 ${(subtitleJob.progress * 100).toInt()}%",
                                fontSize = 11.sp,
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
                                fontSize = 11.sp,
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
                                contentDescription = "播放",
                                tint = Color.White,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                }

                Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = displayLabel.ifBlank { "未命名成片" },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                            color = AppleColors.LabelPrimary,
                        )
                        Text(
                            text = sessionTimeText(item.atMillis, zone),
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = item.originName ?: Format.formatBytes(item.sizeBytes),
                            style = LocalTextStyle.current.merge(TabularNumberStyle),
                            fontSize = 11.5.sp,
                            color = AppleColors.LabelSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (item.isPlayable) {
                                AppTooltip(if (hasSubtitle) "查看/更新语音字幕" else "语音字幕识别") {
                                    IconButton(onClick = onSubtitles, modifier = Modifier.size(26.dp)) {
                                        Icon(
                                            imageVector = Icons.Default.Subtitles,
                                            contentDescription = "语音字幕",
                                            tint = if (hasSubtitle) AppleColors.Accent else AppleColors.LabelSecondary,
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                }
                                AppTooltip("用外部播放器打开") {
                                    IconButton(onClick = onOpenExternal, modifier = Modifier.size(26.dp)) {
                                        Icon(
                                            imageVector = Icons.Default.PlayCircle,
                                            contentDescription = "外部播放器",
                                            tint = AppleColors.LabelSecondary,
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                }
                            }
                            AppTooltip("视频属性") {
                                IconButton(onClick = onProperties, modifier = Modifier.size(26.dp)) {
                                    Icon(
                                        imageVector = Icons.Default.Info,
                                        contentDescription = "视频属性",
                                        tint = AppleColors.LabelSecondary,
                                        modifier = Modifier.size(15.dp),
                                    )
                                }
                            }
                            AppTooltip("删除作品") {
                                IconButton(onClick = onDelete, modifier = Modifier.size(26.dp)) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = "删除作品",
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
private fun durationBadgeOf(durationMillis: Long): String =
    if (durationMillis > 0L) Format.formatClock(durationMillis) else "时长未知"
