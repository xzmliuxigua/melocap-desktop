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
    val gridState = rememberLazyGridState()
    val zone = remember { TimeZone.getDefault() }
    // 预览图和时长按文件缓存。挂上 refreshTrigger 后点击刷新可重新探测更新后的文件。
    val mediaCache = remember(refreshTrigger) { mutableStateMapOf<String, ExportMedia>() }

    LaunchedEffect(refreshTrigger) {
        items = withContext(Dispatchers.IO) { ExportLibrary.items() }
        loaded = true
    }

    val days = remember(items, zone) { exportDaysOf(items, zone) }
    // 「今天/昨天」相对**现在**算。进页面时取一次就够，不该随重组跳
    val now = remember(refreshTrigger) { System.currentTimeMillis() }
    val totalBytes = remember(items) { items.sumOf { it.sizeBytes } }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        com.liverec.desktop.ui.components.StudioBreadcrumb("导出作品")
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column {
                Text(
                    text = "导出作品",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppleColors.LabelPrimary,
                    letterSpacing = (-0.3).sp,
                )
                Spacer(Modifier.height(2.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${items.size} 个作品",
                        fontSize = 13.sp,
                        color = AppleColors.LabelSecondary,
                        style = TabularNumberStyle,
                    )
                    if (totalBytes > 0L) {
                        Text(text = "•", color = AppleColors.LabelTertiary)
                        Text(
                            text = "占用：${Format.formatBytes(totalBytes)}",
                            fontSize = 13.sp,
                            color = AppleColors.SystemGreen,
                            fontWeight = FontWeight.Bold,
                            style = TabularNumberStyle,
                        )
                    }
                }
            }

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
        }

        if (loaded && items.isEmpty()) {
            DesktopEmptyState(
                icon = Icons.Default.MovieFilter,
                title = "还没有导出作品",
                subtitle = "在媒体库里切一段高光，或在剪辑专区导出一条成片，就会出现在这里",
                modifier = Modifier.weight(1f),
            )
        } else {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyVerticalGrid(
                    state = gridState,
                    modifier = Modifier.fillMaxSize(),
                    columns = GridCells.Adaptive(minSize = 310.dp),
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
private data class ExportMedia(val thumbnail: File?, val durationMillis: Long)

private suspend fun loadExportMedia(
    item: ExportLibrary.Item,
    ffmpegPath: String,
): ExportMedia = withContext(Dispatchers.IO) {
    // 缩略图落在系统临时目录，不污染导出目录：那一页只该有 .mp4
    val cacheDir = File(System.getProperty("java.io.tmpdir") ?: ".", "liverec-export-thumbs").apply { mkdirs() }
    val thumb = File(cacheDir, item.file.nameWithoutExtension + ".jpg")

    val thumbnail = when {
        thumb.exists() && thumb.length() > 0L && thumb.lastModified() >= item.file.lastModified() -> thumb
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
    onPlay: () -> Unit,
) {
    val path = item.file.absolutePath
    val media by produceState<ExportMedia?>(
        initialValue = mediaCache[path],
        key1 = path,
        key2 = refreshTrigger,
        key3 = ffmpegPath,
    ) {
        value = mediaCache[path] ?: loadExportMedia(item, ffmpegPath).also { mediaCache[path] = it }
    }

    var coverBitmap by remember(media?.thumbnail?.path) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(media?.thumbnail?.path) {
        val file = media?.thumbnail
        coverBitmap = if (file != null) {
            withContext(Dispatchers.IO) {
                com.liverec.desktop.ui.components.ThumbnailCache.load(file)
            }
        } else null
    }

    val cardInteraction = remember { MutableInteractionSource() }
    val cardHovered by cardInteraction.collectIsHoveredAsState()
    val cardBorderColor by animateColorAsState(
        targetValue = if (cardHovered && item.isPlayable) AppleColors.SystemGreen.copy(alpha = 0.45f) else AppleColors.HairlineBorder,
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
        Card(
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
                    } else {
                        // 拍不出来时退回名字首字色块 —— 和媒体库同一套色，一屏里认得出谁是谁
                        val chip = avatarChipOf(item.label.ifBlank { item.file.name })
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

                    // 底部渐变遮罩，保证高光封面上角标对比清晰
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .align(Alignment.BottomCenter)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.68f)),
                                ),
                            ),
                    )

                    Text(
                        text = durationBadgeOf(media?.durationMillis ?: 0L),
                        fontSize = 11.sp,
                        color = Color.White,
                        style = TabularNumberStyle,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.Black.copy(alpha = 0.56f))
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

                Column(Modifier.padding(horizontal = 9.dp, vertical = 7.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = item.label.ifBlank { "未命名成片" },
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
                            text = sessionTimeText(item.atMillis, zone),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppleColors.SystemRed,
                            maxLines = 1,
                            style = TabularNumberStyle,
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
