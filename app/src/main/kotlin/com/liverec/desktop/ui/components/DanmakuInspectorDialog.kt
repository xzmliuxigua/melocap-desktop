package com.liverec.desktop.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.liverec.desktop.danmaku.DensityBucket
import com.liverec.desktop.danmaku.GiftSessionSummary
import com.liverec.desktop.danmaku.densityBuckets
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.danmaku.EmoteImages
import com.liverec.desktop.danmaku.GiftBannerLogic
import com.liverec.desktop.danmaku.GiftMarkers
import com.liverec.desktop.danmaku.Segment
import com.liverec.desktop.danmaku.isGiftBannerEvent
import com.liverec.desktop.danmaku.splitSegments
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private data class IndexedDanmaku(
    val index: Int,
    val item: DanmakuItem,
)

private data class InspectorStats(
    val totalCount: Int = 0,
    val uniqueUsers: Int = 0,
    val maxTimestampMs: Long = 0L,
    val topUsers: List<Map.Entry<String, Int>> = emptyList(),
    val minuteBuckets: List<DensityBucket> = emptyList(),
    val giftSummary: GiftSessionSummary = GiftSessionSummary(),
)

private data class FilteredInspectorState(
    val query: String = "",
    val kind: DanmakuKind? = null,
    val items: List<IndexedDanmaku> = emptyList(),
    val timestamps: List<Long> = emptyList(),
)

private fun filterInspectorItems(
    indexed: List<IndexedDanmaku>,
    query: String,
    kind: DanmakuKind?,
): FilteredInspectorState {
    if (query.isBlank() && kind == null) {
        return FilteredInspectorState(
            query = query,
            kind = null,
            items = indexed,
            timestamps = indexed.map { it.item.atMillis },
        )
    }
    val needle = query.trim()
    val matched = ArrayList<IndexedDanmaku>()
    val timestamps = ArrayList<Long>()
    for (entry in indexed) {
        val item = entry.item
        if (kind != null && item.kind != kind) continue
        if (needle.isNotEmpty() &&
            !item.text.contains(needle, ignoreCase = true) &&
            !item.user.contains(needle, ignoreCase = true) &&
            item.medalName?.contains(needle, ignoreCase = true) != true
        ) {
            continue
        }
        matched += entry
        timestamps += item.atMillis
    }
    return FilteredInspectorState(
        query = query,
        kind = kind,
        items = matched,
        timestamps = timestamps,
    )
}

/**
 * 定位和高光回调参数均使用录制场次的源时间毫秒；调用方需按实际播放文件的时间线 sidecar 映射。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DanmakuInspectorDialog(
    sessionDir: File,
    onDismissRequest: () -> Unit,
    onLocateAt: ((Long) -> Unit)? = null,
    onClipGiftRange: ((startMs: Long, endMs: Long, focusMs: Long) -> Unit)? = null,
) {
    val language = LocalAppLanguage.current
    val coroutineScope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var indexedDanmaku by remember(sessionDir) { mutableStateOf<List<IndexedDanmaku>>(emptyList()) }
    var stats by remember(sessionDir) { mutableStateOf(InspectorStats()) }
    var filteredState by remember(sessionDir) { mutableStateOf(FilteredInspectorState()) }
    var emoteBitmaps by remember(sessionDir) { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    var giftIconBitmaps by remember(sessionDir) { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    var sessionMeta by remember(sessionDir) { mutableStateOf<SessionMeta?>(null) }
    val sessionPlatform = sessionMeta?.platform
    val durationMillis = sessionMeta?.videoDurationMillis ?: 0L
    var searchQuery by remember { mutableStateOf("") }
    var debouncedQuery by remember { mutableStateOf("") }
    var selectedKindFilter by remember { mutableStateOf<DanmakuKind?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val listState = rememberLazyListState()
    var pendingScrollBucket by remember { mutableStateOf<DensityBucket?>(null) }

    LaunchedEffect(searchQuery) {
        if (searchQuery.isEmpty()) {
            debouncedQuery = ""
        } else {
            delay(150L)
            debouncedQuery = searchQuery
        }
    }

    // 异步读取场次元数据与弹幕，在后台线程单遍统计指标与分桶并渐进加载表情/礼物图标
    LaunchedEffect(sessionDir) {
        loading = true
        errorMessage = null
        val (loadedMeta, loadedItems, loadError) = withContext(Dispatchers.IO) {
            val meta = SessionMetaStore.read(sessionDir)
            if (DanmakuStore.hasDanmaku(sessionDir)) {
                try {
                    Triple(meta, DanmakuStore.read(sessionDir), null)
                } catch (e: Exception) {
                    Triple(meta, emptyList<DanmakuItem>(), I18nCatalog.format(language, "读取弹幕文件失败：{0}", e.message.orEmpty()))
                }
            } else {
                Triple(meta, emptyList<DanmakuItem>(), I18nCatalog.tr(language, "未在该场次目录找到 danmaku.jsonl 文件"))
            }
        }
        val platform = loadedMeta?.platform
        val currentQuery = debouncedQuery
        val currentKind = selectedKindFilter
        val (computedIndexed, computedStats, computedFiltered) = withContext(Dispatchers.Default) {
            val indexed = ArrayList<IndexedDanmaku>(loadedItems.size)
            val timestamps = ArrayList<Long>(loadedItems.size)
            val countsByUser = HashMap<String, Int>()
            var maxTs = 0L
            for (i in loadedItems.indices) {
                val item = loadedItems[i]
                indexed += IndexedDanmaku(i, item)
                timestamps += item.atMillis
                countsByUser[item.user] = (countsByUser[item.user] ?: 0) + 1
                if (item.atMillis > maxTs) maxTs = item.atMillis
            }
            val topUsers = countsByUser.entries.sortedByDescending { it.value }.take(5)
            val nextStats = InspectorStats(
                totalCount = loadedItems.size,
                uniqueUsers = countsByUser.size,
                maxTimestampMs = maxTs,
                topUsers = topUsers,
                minuteBuckets = buildInspectorDensityBuckets(timestamps),
                giftSummary = GiftMarkers.summarize(loadedItems, platform),
            )
            Triple(indexed, nextStats, filterInspectorItems(indexed, currentQuery, currentKind))
        }
        sessionMeta = loadedMeta
        indexedDanmaku = computedIndexed
        stats = computedStats
        filteredState = computedFiltered
        errorMessage = loadError
        loading = false

        if (loadedItems.any { it.emotes.isNotEmpty() }) {
            try {
                EmoteImages.preloadProgressive(loadedItems) { snapshot ->
                    emoteBitmaps = snapshot
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("DanmakuInspector", "加载弹幕表情失败：${e.message}")
            }
        }
        val giftIconUrls = GiftBannerLogic.iconUrlsOf(loadedItems, platform)
        if (giftIconUrls.isNotEmpty()) {
            try {
                EmoteImages.preloadProgressiveUrls(giftIconUrls) { snapshot ->
                    giftIconBitmaps = snapshot
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("DanmakuInspector", "加载礼物图标失败：${e.message}")
            }
        }
    }

    // 防抖后在后台线程池过滤弹幕，避免大列表阻塞 UI 线程
    LaunchedEffect(indexedDanmaku, debouncedQuery, selectedKindFilter, loading) {
        if (loading) return@LaunchedEffect
        val current = filteredState
        if (current.query == debouncedQuery &&
            current.kind == selectedKindFilter &&
            (debouncedQuery.isNotEmpty() || selectedKindFilter != null || current.items.size == indexedDanmaku.size)
        ) {
            return@LaunchedEffect
        }
        filteredState = withContext(Dispatchers.Default) {
            filterInspectorItems(indexedDanmaku, debouncedQuery, selectedKindFilter)
        }
    }

    val filteredDanmaku = filteredState.items

    LaunchedEffect(pendingScrollBucket, filteredState) {
        val bucket = pendingScrollBucket ?: return@LaunchedEffect
        if (filteredState.query.isNotEmpty() || filteredState.kind != null) return@LaunchedEffect
        val idx = findDanmakuIndexForBucket(filteredState.timestamps, bucket)
        if (idx >= 0) {
            listState.animateScrollToItem(idx)
        }
        pendingScrollBucket = null
    }

    // 统计指标（后台线程单遍计算结果）
    val totalCount = stats.totalCount
    val uniqueUsers = stats.uniqueUsers
    val maxTimestampMs = stats.maxTimestampMs
    val effectiveDurationMillis = durationMillis.takeIf { it > 0L } ?: maxTimestampMs
    val topUsers = stats.topUsers
    val minuteBuckets = stats.minuteBuckets
    val giftSummary = stats.giftSummary

    val blurTracker = LocalModalBlurTracker.current
    DisposableEffect(blurTracker) {
        blurTracker.enter()
        onDispose { blurTracker.exit() }
    }

    val isDark = AppleColors.isDark
    val modalShape = RoundedCornerShape(20.dp)
    val frostedBg = if (isDark) Color(0xF21B1E28) else Color(0xFAFFFFFF)
    val rimTop = if (isDark) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.95f)
    val rimBottom = if (isDark) Color.White.copy(alpha = 0.05f) else AppleColors.HairlineBorderLight

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.9f)
                .fillMaxHeight(0.9f)
                .shadow(
                    elevation = if (isDark) 28.dp else 22.dp,
                    shape = modalShape,
                    ambientColor = Color.Black.copy(alpha = if (isDark) 0.34f else 0.12f),
                    spotColor = Color.Black.copy(alpha = if (isDark) 0.45f else 0.18f),
                )
                .clip(modalShape)
                .drawWithCache {
                    val cornerPx = 20.dp.toPx()
                    val corner = CornerRadius(cornerPx, cornerPx)
                    val rimBrush = Brush.verticalGradient(listOf(rimTop, rimBottom))
                    val rimStroke = Stroke(width = 1.dp.toPx())
                    onDrawWithContent {
                        drawContent()
                        drawRoundRect(
                            brush = rimBrush,
                            cornerRadius = corner,
                            style = rimStroke,
                        )
                    }
                },
            color = frostedBg,
            tonalElevation = 0.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // 顶部标题与关闭
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Timeline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp),
                        )
                        Column {
                            Text(
                                text = tr("弹幕时光机与统计检视器"),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = tr("目录：{0}", sessionDir.name),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DesktopSecondaryButton(
                            onClick = { coroutineScope.launch(Dispatchers.IO) { DesktopUtils.openDirectory(sessionDir) } },
                            modifier = Modifier.height(32.dp),
                        ) {
                            Icon(imageVector = Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(tr("打开目录"), fontSize = 12.sp)
                        }
                        AppTooltip(text = tr("关闭")) {
                            IconButton(
                                onClick = onDismissRequest,
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(imageVector = Icons.Default.Close, contentDescription = tr("关闭"))
                            }
                        }
                    }
                }

                // 指标看板
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceAround,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatTile(tr("弹幕总数"), tr("{0} 条", totalCount), Icons.AutoMirrored.Filled.Chat)
                    VerticalDivider(modifier = Modifier.height(36.dp))
                    StatTile(tr("互动用户数"), tr("{0} 人", uniqueUsers), Icons.Default.People)
                    VerticalDivider(modifier = Modifier.height(36.dp))
                    StatTile(tr("录播覆盖时长"), Format.formatDuration(maxTimestampMs, language), Icons.Default.Schedule)
                    if (topUsers.isNotEmpty()) {
                        VerticalDivider(modifier = Modifier.height(36.dp))
                        Column(horizontalAlignment = Alignment.Start) {
                            Text(tr("发弹幕榜首"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                tr("{0} ({1}条)", topUsers.first().key, topUsers.first().value),
                                style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                if (giftSummary.hasAny) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.42f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GiftStat(tr("付费礼物"), GiftBannerLogic.formatYuan(giftSummary.paidGiftYuan).ifBlank { "¥0" }, tr("{0} 条", giftSummary.giftEventCount))
                        GiftStat(tr("大航海"), GiftBannerLogic.formatYuan(giftSummary.memberYuan).ifBlank { "¥0" }, tr("{0} 人次", giftSummary.memberCount))
                        GiftStat(tr("醒目留言 SC"), GiftBannerLogic.formatYuan(giftSummary.superChatYuan).ifBlank { "¥0" }, tr("{0} 条", giftSummary.superChatCount))
                    }
                }

                // 分钟级弹幕热度直方图
                if (minuteBuckets.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            val spanLabel = if (maxTimestampMs >= 120 * 60_000L) {
                                tr("共 {0} 段", minuteBuckets.size)
                            } else {
                                tr("每分钟")
                            }
                            Text(
                                tr("高能弹幕密度波形图 ({0})", spanLabel),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                tr("波峰表示全场互动名场面/打赏高峰"),
                                style = MaterialTheme.typography.labelSmall,
                                color = AppleColors.LabelSecondary,
                            )
                        }
                        val peakColor = MaterialTheme.colorScheme.error
                        val normalColor = MaterialTheme.colorScheme.primary
                        val latestFilteredState by rememberUpdatedState(filteredState)
                        val latestSearchQuery by rememberUpdatedState(searchQuery)
                        val latestSelectedKind by rememberUpdatedState(selectedKindFilter)
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .pointerInput(minuteBuckets) {
                                    detectTapGestures { offset ->
                                        val count = minuteBuckets.size
                                        if (count <= 0 || size.width <= 0) return@detectTapGestures
                                        val idx = ((offset.x / size.width.toFloat()) * count)
                                            .toInt()
                                            .coerceIn(0, count - 1)
                                        val bucket = minuteBuckets[idx]
                                        val directIndex = findDanmakuIndexForBucket(
                                            latestFilteredState.timestamps,
                                            bucket,
                                        )
                                        if (directIndex >= 0) {
                                            coroutineScope.launch {
                                                listState.animateScrollToItem(directIndex)
                                            }
                                        } else if (latestSearchQuery.isNotEmpty() || latestSelectedKind != null) {
                                            searchQuery = ""
                                            debouncedQuery = ""
                                            selectedKindFilter = null
                                            pendingScrollBucket = bucket
                                        }
                                    }
                                },
                        ) {
                            val count = minuteBuckets.size
                            if (count <= 0 || size.width <= 0f || size.height <= 0f) return@Canvas
                            val gapPx = 2.dp.toPx()
                            val totalGap = gapPx * (count - 1).coerceAtLeast(0)
                            val fitsGap = size.width > totalGap + count
                            val barWidth = if (fitsGap) {
                                (size.width - totalGap) / count
                            } else {
                                (size.width / count).coerceAtLeast(1f)
                            }
                            val step = if (fitsGap) barWidth + gapPx else size.width / count
                            val maxBarHeight = 40.dp.toPx().coerceAtMost(size.height)
                            val minBarHeight = 3.dp.toPx()
                            val cornerPx = 2.dp.toPx()
                            val corner = CornerRadius(cornerPx, cornerPx)
                            clipRect {
                                for (i in 0 until count) {
                                    val bucket = minuteBuckets[i]
                                    val barHeight = (bucket.ratio * maxBarHeight).coerceAtLeast(minBarHeight)
                                    val x = i * step
                                    val top = size.height - barHeight
                                    val color = if (bucket.ratio > 0.75f) {
                                        peakColor
                                    } else {
                                        normalColor.copy(alpha = (0.4f + bucket.ratio * 0.6f).coerceIn(0f, 1f))
                                    }
                                    drawRoundRect(
                                        color = color,
                                        topLeft = Offset(x, top),
                                        size = Size(barWidth, barHeight + cornerPx),
                                        cornerRadius = corner,
                                    )
                                }
                            }
                        }
                    }
                }

                // 筛选与搜索
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DesktopTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = tr("搜索弹幕内容、用户名或粉丝牌"),
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                                tint = AppleColors.LabelSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        trailingIcon = if (searchQuery.isNotEmpty()) {
                            {
                                AppTooltip(text = tr("清空搜索")) {
                                    IconButton(
                                        onClick = { searchQuery = "" },
                                        modifier = Modifier.size(24.dp).pointerHoverIcon(PointerIcon.Hand),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Clear,
                                            contentDescription = tr("清空"),
                                            tint = AppleColors.LabelSecondary,
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                }
                            }
                        } else {
                            null
                        },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        DesktopFilterPill(
                            selected = selectedKindFilter == null,
                            onClick = { selectedKindFilter = null },
                            label = tr("全部"),
                        )
                        DanmakuKind.entries.filter { it != DanmakuKind.OTHER }.forEach { kind ->
                            DesktopFilterPill(
                                selected = selectedKindFilter == kind,
                                onClick = { selectedKindFilter = if (selectedKindFilter == kind) null else kind },
                                label = kindLabel(kind, language),
                            )
                        }
                    }
                }

                // 弹幕列表区
                if (loading) {
                    Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else if (errorMessage != null) {
                    Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        Text(errorMessage ?: "", color = MaterialTheme.colorScheme.error)
                    }
                } else if (filteredDanmaku.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        Text(tr("未找到匹配的弹幕内容"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    Text(
                        tr("共匹配 {0} 条弹幕", filteredDanmaku.size),
                        style = MaterialTheme.typography.labelSmall.merge(TabularNumberStyle),
                        color = AppleColors.LabelSecondary,
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(8.dp)),
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(end = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            contentPadding = PaddingValues(8.dp),
                        ) {
                            items(filteredDanmaku, key = { it.index }) { entry ->
                                DanmakuRow(
                                    item = entry.item,
                                    emoteBitmaps = emoteBitmaps,
                                    giftIconBitmaps = giftIconBitmaps,
                                    sessionPlatform = sessionPlatform,
                                    effectiveDurationMillis = effectiveDurationMillis,
                                    onLocateAt = onLocateAt,
                                    onClipGiftRange = onClipGiftRange,
                                    onDismissRequest = onDismissRequest,
                                )
                            }
                        }
                        AppVerticalScrollbar(
                            listState = listState,
                            modifier = Modifier.align(Alignment.CenterEnd),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatTile(title: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
        Column {
            Text(text = title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.merge(TabularNumberStyle),
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun DanmakuRow(
    item: DanmakuItem,
    emoteBitmaps: Map<String, ImageBitmap>,
    giftIconBitmaps: Map<String, ImageBitmap>,
    sessionPlatform: PlatformId?,
    effectiveDurationMillis: Long,
    onLocateAt: ((Long) -> Unit)?,
    onClipGiftRange: ((Long, Long, Long) -> Unit)?,
    onDismissRequest: () -> Unit,
) {
    val giftEntry = remember(item, sessionPlatform) {
        if (item.isGiftBannerEvent(sessionPlatform)) GiftBannerLogic.buildBanners(listOf(item), sessionPlatform).firstOrNull() else null
    }
    val rawIconUrl = giftEntry?.iconUrl
    val normalizedIconUrl = remember(rawIconUrl) { rawIconUrl?.let(EmoteImages::normalizeGiftIconUrl) }
    val giftBitmap = normalizedIconUrl?.let(giftIconBitmaps::get)
    val canClip = item.isGiftBannerEvent(sessionPlatform) || item.kind == DanmakuKind.SUPER_CHAT

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp, horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = formatTimestamp(item.atMillis),
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = FontFamily.Monospace,
                fontFeatureSettings = "tnum",
            ),
            color = AppleColors.LabelSecondary,
            modifier = Modifier.width(68.dp),
        )

        if (!item.medalName.isNullOrBlank()) {
            Surface(shape = RoundedCornerShape(4.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                Text(
                    text = "${item.medalName} ${item.medalLevel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }

        Text(
            text = item.user,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
        )
        Text("：", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

        if (giftEntry != null) {
            if (giftBitmap != null) {
                Image(
                    bitmap = giftBitmap,
                    contentDescription = giftEntry.giftName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(20.dp).clip(RoundedCornerShape(5.dp)),
                )
            } else {
                Icon(
                    imageVector = if (giftEntry.kind == DanmakuKind.MEMBER) Icons.Default.WorkspacePremium else Icons.Default.CardGiftcard,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = if (giftEntry.kind == DanmakuKind.MEMBER) GiftBannerLogic.guardLabel(giftEntry.guardLevel) ?: giftEntry.giftName
                        else "${giftEntry.giftName} ×${giftEntry.count}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    giftEntry.blindBoxName?.let { blindBoxName ->
                        Surface(shape = RoundedCornerShape(4.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                            Text(
                                text = tr("盲盒：{0}", blindBoxName),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    val rawAmount = GiftBannerLogic.formatYuan(giftEntry.priceYuan, giftEntry.isSilver, giftEntry.guardLevel)
                    val amount = if (rawAmount == "免费") tr("免费") else rawAmount
                    if (amount.isNotBlank()) {
                        Surface(shape = RoundedCornerShape(4.dp), color = MaterialTheme.colorScheme.tertiaryContainer) {
                            Text(amount, style = MaterialTheme.typography.labelSmall.merge(TabularNumberStyle), color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp))
                        }
                    }
                    GiftBannerLogic.guardLabel(giftEntry.guardLevel)?.let { guardLabel ->
                        Surface(shape = RoundedCornerShape(4.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                            Text(tr(guardLabel), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp))
                        }
                    }
                }
            }
        } else {
            val bodyColor = if (item.kind == DanmakuKind.SUPER_CHAT) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
            val split = remember(item.text, item.emotes, emoteBitmaps) {
                if (item.emotes.isEmpty() || emoteBitmaps.isEmpty()) null
                else splitSegments(
                    text = item.text,
                    emotes = item.emotes,
                    emoteWidth = { spec -> emoteBitmaps[spec.url]?.let { EmoteImages.aspectRatio(it.width, it.height) } },
                    measure = { it.length.toFloat() },
                )
            }
            if (split == null || split.segments.none { it is Segment.Emote }) {
                Text(item.text, style = MaterialTheme.typography.bodyMedium, color = bodyColor, modifier = Modifier.weight(1f))
            } else {
                val emoteHeightSp = if (split.wholeCount > 0 && split.segments.size == 1) 28f else 20f
                val inlineContent = remember(split, emoteBitmaps, emoteHeightSp) {
                    buildMap<String, InlineTextContent> {
                        split.segments.forEachIndexed { idx, seg ->
                            if (seg is Segment.Emote) {
                                val bmp = emoteBitmaps[seg.url] ?: return@forEachIndexed
                                put("e_$idx", InlineTextContent(
                                    Placeholder((emoteHeightSp * seg.width.coerceIn(0.4f, 3.0f)).sp, emoteHeightSp.sp,
                                        placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter),
                                ) {
                                    Image(bitmap = bmp, contentDescription = seg.fallbackText, contentScale = ContentScale.Fit,
                                        filterQuality = FilterQuality.Medium, modifier = Modifier.fillMaxSize())
                                })
                            }
                        }
                    }
                }
                val annotated = remember(split, inlineContent) {
                    buildAnnotatedString {
                        split.segments.forEachIndexed { idx, seg ->
                            when (seg) {
                                is Segment.Text -> append(seg.text)
                                is Segment.Emote -> {
                                    val id = "e_$idx"
                                    if (id in inlineContent) appendInlineContent(id, seg.fallbackText) else append(seg.fallbackText)
                                }
                            }
                        }
                    }
                }
                Text(annotated, inlineContent = inlineContent, style = MaterialTheme.typography.bodyMedium,
                    color = bodyColor, modifier = Modifier.weight(1f))
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            if (onLocateAt != null) {
                AppTooltip(tr("定位到播放器")) {
                    TextButton(onClick = { onLocateAt(item.atMillis); onDismissRequest() }, contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp)) {
                        Icon(Icons.Default.LocationOn, contentDescription = null, modifier = Modifier.size(15.dp))
                        Text(tr("定位"), fontSize = 12.sp)
                    }
                }
            }
            if (onClipGiftRange != null && canClip) {
                AppTooltip(tr("以此事件为中心截取前 10 秒、后 20 秒")) {
                    TextButton(
                        onClick = {
                            val (clipStart, clipEnd) = GiftMarkers.clampClipRange(item.atMillis, item.atMillis, effectiveDurationMillis)
                            onClipGiftRange(clipStart, clipEnd, item.atMillis)
                            onDismissRequest()
                        },
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp),
                    ) {
                        Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(15.dp))
                        Text(tr("高光切片"), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun GiftStat(title: String, amount: String, detail: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(amount, style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle), color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold)
        Text(detail, style = MaterialTheme.typography.labelSmall.merge(TabularNumberStyle), color = AppleColors.LabelSecondary)
    }
}

internal fun buildInspectorDensityBuckets(
    timestamps: List<Long>,
    maxBuckets: Int = 120,
): List<DensityBucket> {
    if (timestamps.isEmpty()) return emptyList()
    val maxTimestampMs = (timestamps.maxOrNull() ?: 0L).coerceAtLeast(0L)
    val totalMinutes = ((maxTimestampMs / 60_000L) + 1L).coerceAtLeast(1L)
    val totalMillis = totalMinutes * 60_000L
    val targetCount = totalMinutes.coerceAtMost(maxBuckets.toLong()).toInt()
    return densityBuckets(
        timestamps = timestamps,
        totalMillis = totalMillis,
        targetBucketCount = targetCount,
        maxBuckets = maxBuckets,
    )
}

internal fun findDanmakuIndexForBucket(
    timestamps: List<Long>,
    bucket: DensityBucket,
): Int {
    val exact = timestamps.indexOfFirst { it >= bucket.startMillis && it < bucket.endMillis }
    if (exact >= 0) return exact
    return timestamps.indexOfFirst { it >= bucket.startMillis }
}

private fun kindLabel(kind: DanmakuKind, language: AppLanguage = AppLanguage.ZH_CN): String = when (kind) {
    DanmakuKind.CHAT -> I18nCatalog.tr(language, "普通聊天")
    DanmakuKind.GIFT -> I18nCatalog.tr(language, "礼物")
    DanmakuKind.SUPER_CHAT -> I18nCatalog.tr(language, "醒目留言")
    DanmakuKind.MEMBER -> I18nCatalog.tr(language, "大航海/舰长")
    DanmakuKind.OTHER -> I18nCatalog.tr(language, "其他")
}

private fun formatTimestamp(millis: Long): String {
    val totalSeconds = (millis / 1000).coerceAtLeast(0)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format(Locale.ROOT, "%02d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
    }
}
