package com.liverec.desktop.ui.screens

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.runtime.rememberCoroutineScope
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
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.export.exportDayLabel
import com.liverec.desktop.export.exportDaysOf
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.translate.SubtitleBridge
import com.liverec.desktop.translate.SubtitleJob
import com.liverec.desktop.ui.AvatarTones
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.avatarChipOf
import com.liverec.desktop.ui.components.SubtitleTranslateDialog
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
@Composable
fun ExportScreen(onRequestPlay: (PlaybackRequest) -> Unit = {}) {
    var refreshTrigger by remember { mutableIntStateOf(0) }
    var items by remember { mutableStateOf<List<ExportLibrary.Item>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    val gridState = rememberLazyGridState()
    val zone = remember { TimeZone.getDefault() }
    // 预览图和时长按文件缓存。放在页面这一层而不是卡片里：
    // 格子滚出屏幕之后 Compose 会丢掉卡片自己的状态，没有这份缓存的话滚回来要重读一遍
    val mediaCache = remember { mutableStateMapOf<String, ExportMedia>() }
    val scope = rememberCoroutineScope()
    // 字幕任务的进度直接订阅全局状态：用户可能切到别的页面去，回来时
    // 进度不能从头开始。这份状态在 SubtitleBridge 里，不属于本页面。
    val subtitleJobs by SubtitleBridge.running.collectAsState()
    var translatingFile by remember { mutableStateOf<File?>(null) }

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
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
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

            Spacer(Modifier.weight(1f))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { DesktopUtils.openDirectory(ExportLibrary.root()) },
                    shape = AppDimens.RadiusControl,
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = AppleColors.CardBackground),
                    border = androidx.compose.foundation.BorderStroke(0.8.dp, AppleColors.HairlineBorder),
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(15.dp), tint = AppleColors.LabelSecondary)
                    Spacer(Modifier.width(5.dp))
                    Text("导出目录", fontSize = 12.sp, color = AppleColors.LabelPrimary)
                }
                IconButton(onClick = { refreshTrigger++ }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.Refresh, contentDescription = "刷新", tint = AppleColors.LabelSecondary)
                }
            }
        }

        if (loaded && items.isEmpty()) {
            EmptyExportHint()
        } else {
            LazyVerticalGrid(
                state = gridState,
                modifier = Modifier.fillMaxSize(),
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
                            text = exportDayLabel(day.dayStartMillis, now, zone),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppleColors.LabelPrimary,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    items(day.items, key = { it.file.absolutePath }) { item ->
                        ExportGridCard(
                            item = item,
                            zone = zone,
                            mediaCache = mediaCache,
                            job = subtitleJobs[SubtitleBridge.jobKey(item.file)],
                            onPlay = { onRequestPlay(playbackRequestOf(item, zone)) },
                            onTranslate = { translatingFile = item.file },
                        )
                    }
                }
            }
        }
    }

    translatingFile?.let { video ->
        SubtitleTranslateDialog(
            video = video,
            onDismiss = { translatingFile = null },
            onConfirm = { burn ->
                translatingFile = null
                scope.launch { SubtitleBridge.launch(video, burn = burn) }
            },
        )
    }
}

/**
 * 卡片封面上的字幕任务浮层。
 *
 * 画在封面上而不是另起一个任务列表：用户在这一格里右键点了「生成字幕」，
 * 进度就该出现在这一格，而不是让他去别处找。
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

@Composable
private fun EmptyExportHint() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Default.MovieFilter,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = AppleColors.LabelTertiary,
            )
            Spacer(Modifier.height(12.dp))
            Text("还没有导出作品", fontSize = 15.sp, color = AppleColors.LabelPrimary, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            Text(
                "在媒体库里切一段高光，或在剪辑专区导出一条成片，就会出现在这里",
                fontSize = 12.sp,
                color = AppleColors.LabelSecondary,
            )
        }
    }
}

/** 一条作品的预览图与时长。读盘贵，按文件缓存。 */
private data class ExportMedia(val thumbnail: File?, val durationMillis: Long)

private suspend fun loadExportMedia(item: ExportLibrary.Item): ExportMedia = withContext(Dispatchers.IO) {
    // 缩略图落在系统临时目录，不污染导出目录：那一页只该有 .mp4
    val cacheDir = File(System.getProperty("java.io.tmpdir") ?: ".", "liverec-export-thumbs").apply { mkdirs() }
    val thumb = File(cacheDir, item.file.nameWithoutExtension + ".jpg")

    val thumbnail = when {
        thumb.exists() && thumb.length() > 0L && thumb.lastModified() >= item.file.lastModified() -> thumb
        else -> if (FFmpegEngine.extractCover(item.file, thumb)) thumb else null
    }

    val duration = runCatching {
        MediaProbe.probe(item.file, FFmpegEngine.resolveFfmpegPath()).durationMillis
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
    mediaCache: MutableMap<String, ExportMedia>,
    job: SubtitleJob?,
    onPlay: () -> Unit,
    onTranslate: () -> Unit,
) {
    val path = item.file.absolutePath
    val media by produceState<ExportMedia?>(initialValue = mediaCache[path], key1 = path) {
        value = mediaCache[path] ?: loadExportMedia(item).also { mediaCache[path] = it }
    }

    var coverBitmap by remember(media?.thumbnail?.path) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(media?.thumbnail?.path) {
        val file = media?.thumbnail
        coverBitmap = if (file != null) {
            withContext(Dispatchers.IO) {
                runCatching { SkiaImage.makeFromEncoded(file.readBytes()).toComposeImageBitmap() }.getOrNull()
            }
        } else null
    }

    ContextMenuArea(
        items = {
            listOfNotNull(
                ContextMenuItem("播放") { onPlay() },
                ContextMenuItem("生成翻译字幕") { onTranslate() },
                ContextMenuItem("在文件夹中显示") { DesktopUtils.openDirectory(item.file.parentFile) },
                // 已经有 .srt 时给一个直接开的入口，省得用户去资源管理器里翻
                SubtitleBridge.srtFor(item.file).takeIf { it.isFile }?.let { srt ->
                    ContextMenuItem("在文本编辑器中打开字幕") {
                        runCatching { java.awt.Desktop.getDesktop().open(srt) }
                    }
                },
            )
        },
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .clip(AppDimens.RadiusCard)
                .clickable(onClick = onPlay)
                .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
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

                    Text(
                        text = durationBadgeOf(media?.durationMillis ?: 0L),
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

                    if (!item.isPlayable) {
                        Text(
                            text = "⚠ 空文件",
                            fontSize = 9.sp,
                            color = Color.White,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(6.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color(0xCCB3261E))
                                .padding(horizontal = 5.dp, vertical = 2.dp),
                        )
                    }

                    // 字幕任务进度盖在封面上：直接看见“这一格正在跑”，
                    // 不用去别处找任务列表。
                    job?.let { SubtitleJobOverlay(it) }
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
                        fontSize = 11.sp,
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
