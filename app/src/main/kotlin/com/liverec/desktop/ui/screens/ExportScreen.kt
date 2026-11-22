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
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.export.exportDayLabel
import com.liverec.desktop.export.exportDaysOf
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.ui.AvatarTones
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.avatarChipOf
import com.liverec.desktop.ui.components.AppSearchField
import com.liverec.desktop.ui.components.DesktopPageHeader
import com.liverec.desktop.ui.components.StudioSummary
import com.liverec.desktop.ui.components.MediaViewSelector
import com.liverec.desktop.ui.components.MediaLoadPanel
import com.liverec.desktop.ui.components.MediaListItem
import com.liverec.desktop.ui.components.MediaThumbnailPlaceholder
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.DesktopEmptyState
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.ui.player.PlaybackRequest
import com.liverec.desktop.ui.sessionTimeText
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
    var refreshTrigger by remember { mutableIntStateOf(0) }
    var items by remember { mutableStateOf<List<ExportLibrary.Item>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var scanError by remember { mutableStateOf<Throwable?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var viewMode by remember { mutableStateOf(MediaViewMode.Grid) }
    val gridState = rememberLazyGridState()
    val zone = remember { TimeZone.getDefault() }
    // 预览图和时长按文件缓存。挂上 refreshTrigger 后点击刷新可重新探测更新后的文件。
    val mediaCache = remember(refreshTrigger) { mutableStateMapOf<String, ExportMedia>() }

    LaunchedEffect(refreshTrigger) {
        scanning = true
        scanError = null
        try {
            items = withContext(Dispatchers.IO) {
                requireReadableMediaDirectory(ExportLibrary.root())
                ExportLibrary.items()
            }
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

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        DesktopPageHeader("导出作品", null, null, actions = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DesktopSecondaryButton(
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
            }
        })
        StudioSummary(listOf("作品" to "${items.size} 个", "占用" to Format.formatBytes(totalBytes)) +
            if (searchQuery.isNotBlank()) listOf("匹配" to "${visibleItems.size} 个") else emptyList())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            AppSearchField(searchQuery, { searchQuery = it }, placeholder = "搜索作品、文件名…", modifier = Modifier.weight(1f))
            MediaViewSelector(viewMode) { viewMode = it }
        }

        if (contentState != MediaLoadState.Ready) {
            MediaLoadPanel(contentState, "作品", scanError, Modifier.fillMaxWidth().weight(1f),
                onRetry = { refreshTrigger++ }, onClear = { searchQuery = "" })
        } else {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyVerticalGrid(
                    state = gridState,
                    modifier = Modifier.fillMaxSize(),
                    columns = if (viewMode == MediaViewMode.List) GridCells.Fixed(1) else GridCells.Adaptive(minSize = 310.dp),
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
                                    refreshTrigger = refreshTrigger,
                                    mediaCache = mediaCache,
                                    compact = viewMode == MediaViewMode.List,
                                    onPlay = { onRequestPlay(playbackRequestOf(item, zone)) },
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
    refreshTrigger: Int,
    mediaCache: MutableMap<String, ExportMedia>,
    compact: Boolean,
    onPlay: () -> Unit,
) {
    val path = item.file.absolutePath
    var retry by remember(path) { mutableIntStateOf(0) }
    val onRetryThumbnail: () -> Unit = { mediaCache.remove(path); retry++ }
    val media by produceState<ExportMedia?>(
        initialValue = mediaCache[path], key1 = path, key2 = refreshTrigger, key3 = ffmpegPath to retry,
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
                ContextMenuItem("在文件夹中显示") { DesktopUtils.openDirectory(item.file.parentFile) },
            )
        },
    ) {
        if (compact) {
            val openFolder: () -> Unit = { DesktopUtils.openDirectory(item.file.parentFile) }
            MediaListItem(item.label.ifBlank { item.file.nameWithoutExtension }, item.file.name,
                "${sessionTimeText(item.atMillis, zone)} · ${durationBadgeOf(media?.durationMillis ?: 0L)} · ${Format.formatBytes(item.sizeBytes)}",
                coverBitmap, media == null || coverLoading, onPlay, openFolder, onRetryThumbnail,
                playable = item.isPlayable, detailLabel = "文件夹", onActivate = { if (item.isPlayable) onPlay() else openFolder() })
        } else Card(
            modifier = Modifier
                .fillMaxWidth()
                .desktopPressScale(cardInteraction, enabled = item.isPlayable, targetScale = 0.985f)
                .clip(AppDimens.RadiusCard)
                .hoverable(cardInteraction)
                .then(if (item.isPlayable) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                .clickable(
                    interactionSource = cardInteraction,
                    indication = null,
                    enabled = item.isPlayable,
                    onClick = onPlay,
                )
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

                    if (!item.isPlayable) {
                        Text(
                            text = "⚠ 空文件",
                            fontSize = 11.sp,
                            color = Color.White,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(6.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(AppleColors.SystemRed.copy(alpha = 0.85f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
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
                            text = item.label.ifBlank { "未命名成片" },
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
                    Text(
                        text = item.originName ?: Format.formatBytes(item.sizeBytes),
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

/** 时长徽标。读不出来时**不写 `0:00`**（那是句假话），也不留空。 */
private fun durationBadgeOf(durationMillis: Long): String =
    if (durationMillis > 0L) Format.formatClock(durationMillis) else "时长未知"
