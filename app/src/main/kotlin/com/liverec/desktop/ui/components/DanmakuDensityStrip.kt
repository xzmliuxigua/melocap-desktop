package com.liverec.desktop.ui.components
import com.liverec.desktop.danmaku.tierColorsFor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.areAnyPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.danmaku.DEFAULT_MAX_DENSITY_BUCKETS
import com.liverec.desktop.danmaku.DensityBucket
import com.liverec.desktop.danmaku.GiftBannerLogic
import com.liverec.desktop.danmaku.GiftHighlightMarker
import com.liverec.desktop.danmaku.densityBucketsFor
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 弹幕密度条：桶宽随实际渲染宽度变化，礼物标记始终使用事件的真实毫秒位置。
 *
 * 缩放模式下通过 [viewportStartFraction]..[viewportEndFraction] 只对当前视口时间窗做
 * 二分切片与局部高精分桶，既避免超宽画布触发 Compose 尺寸限制，也让放大后的波峰细节清晰可辨。
 * 礼物标记的绘制、悬浮与点击命中共用同一个视口坐标系。
 *
 * @param timestamps 弹幕时间戳（毫秒，已是当前轨的时间基准）
 * @param totalMillis 轨道总时长
 * @param playheadMillis 当前播放位置，传 null 不画播放头
 * @param onSeek 点击某个时间点。传 null 则不执行普通定位
 * @param viewportStartFraction 可见窗口起点占总时长的比例（0..1），默认 0f 表示整场
 * @param viewportEndFraction 可见窗口终点占总时长的比例（0..1），默认 1f 表示整场
 * @param onGiftMarkerClip 右键礼物标记预填高光区间，由调用方确认后才导出
 * @param playheadMillisProvider 可选高频播放头提供器；传入时仅播放头独立 Canvas 读取，避免每帧重组整个波形条
 */
@Composable
fun DanmakuDensityStrip(
    timestamps: List<Long>,
    totalMillis: Long,
    modifier: Modifier = Modifier,
    height: Dp = 44.dp,
    playheadMillis: Long? = null,
    onSeek: ((Long) -> Unit)? = null,
    onDarkSurface: Boolean = false,
    viewportStartFraction: Float = 0f,
    viewportEndFraction: Float = 1f,
    giftMarkers: List<GiftHighlightMarker> = emptyList(),
    onGiftMarkerClick: ((GiftHighlightMarker) -> Unit)? = null,
    onGiftMarkerClip: ((GiftHighlightMarker) -> Unit)? = null,
    playheadMillisProvider: (() -> Long?)? = null,
    visibleWidthPx: Int? = null,
    visibleLeftInStripProvider: (() -> Float)? = null,
) {
    if ((timestamps.isEmpty() && giftMarkers.isEmpty()) || totalMillis <= 0L) return

    val startFrac = viewportStartFraction.coerceIn(0f, 1f)
    val endFrac = viewportEndFraction.coerceIn(startFrac, 1f)
    val isWindowed = startFrac > 0.0001f || endFrac < 0.9999f

    val sortedTimestamps = remember(timestamps, isWindowed) {
        if (!isWindowed || isSortedNonDecreasing(timestamps)) timestamps else timestamps.sorted()
    }

    val windowStartMs = if (isWindowed) {
        (startFrac.toDouble() * totalMillis.toDouble()).toLong().coerceIn(0L, totalMillis)
    } else {
        0L
    }
    val windowEndMs = if (isWindowed) {
        (endFrac.toDouble() * totalMillis.toDouble()).toLong().coerceIn(windowStartMs, totalMillis)
    } else {
        totalMillis
    }
    val windowDurationMs = (windowEndMs - windowStartMs).coerceAtLeast(1L)

    val latestPlayheadMillis by rememberUpdatedState(playheadMillis)
    val fallbackPlayheadProvider = remember { { latestPlayheadMillis } }
    val effectivePlayheadProvider: () -> Long? = playheadMillisProvider ?: fallbackPlayheadProvider

    BoxWithConstraints(modifier = modifier.fillMaxWidth().height(height)) {
        val widthPx = constraints.maxWidth
        val buckets = remember(sortedTimestamps, totalMillis, widthPx, isWindowed, windowStartMs, windowEndMs) {
            if (!isWindowed) {
                densityBucketsFor(sortedTimestamps, totalMillis, widthPx)
            } else {
                windowedDensityBuckets(
                    sortedTimestamps = sortedTimestamps,
                    totalMillis = totalMillis,
                    windowStartMs = windowStartMs,
                    windowEndMs = windowEndMs,
                    viewportPx = widthPx,
                )
            }
        }
        val visibleMarkers = remember(giftMarkers, windowStartMs, windowEndMs) {
            giftMarkers.filter { it.atMillis in windowStartMs..windowEndMs }
        }
        if (buckets.isEmpty() && visibleMarkers.isEmpty() && !isWindowed) return@BoxWithConstraints

        val density = LocalDensity.current
        val markerTolerancePx = with(density) { 10.dp.toPx() }
        val markerRadiusPx = with(density) { 3.dp.toPx() }

        val barColor = if (onDarkSurface) EditorColors.Accent else AppleColors.SystemBlue
        val peakColor = AppleColors.SystemRed
        val markerColor = remember { GiftBannerLogic.tierColorsFor(priceYuan = 50.0, guardLevel = 0).accentBg }
        val playheadColor = if (onDarkSurface) Color.White else AppleColors.LabelPrimary
        val tooltipBg = if (onDarkSurface) Color(0xE6181B22) else AppleColors.CardBackground.copy(alpha = 0.96f)
        val tooltipTextColor = if (onDarkSurface) Color.White else AppleColors.LabelPrimary

        Box(modifier = Modifier.fillMaxSize()) {
            // ---- 层 1：静态柱状图 + 礼物高光标记（独立叶子组件，结构性隔离 hover 状态与播放头）----
            StaticDanmakuDensityLayer(
                buckets = buckets,
                visibleMarkers = visibleMarkers,
                windowStartMs = windowStartMs,
                windowEndMs = windowEndMs,
                windowDurationMs = windowDurationMs,
                barColor = barColor,
                peakColor = peakColor,
                markerColor = markerColor,
                markerRadiusPx = markerRadiusPx,
            )

            // ---- 层 2：高频动态播放头（独立叶子 Canvas，仅绘制期读 playheadProvider，零重组）----
            DanmakuDensityPlayheadLayer(
                playheadProvider = effectivePlayheadProvider,
                windowStartMs = windowStartMs,
                windowEndMs = windowEndMs,
                playheadColor = playheadColor,
            )

            // ---- 层 3：指针交互、右键菜单与悬浮气泡（hoverX 仅在此子树内变化，不触发层 1/2 重组与重烘焙）----
            DanmakuDensityInteractionLayer(
                buckets = buckets,
                visibleMarkers = visibleMarkers,
                totalMillis = totalMillis,
                widthPx = widthPx,
                windowStartMs = windowStartMs,
                windowEndMs = windowEndMs,
                markerTolerancePx = markerTolerancePx,
                markerRadiusPx = markerRadiusPx,
                markerColor = markerColor,
                tooltipBg = tooltipBg,
                tooltipTextColor = tooltipTextColor,
                onSeek = onSeek,
                onGiftMarkerClick = onGiftMarkerClick,
                onGiftMarkerClip = onGiftMarkerClip,
                visibleWidthPx = visibleWidthPx,
                visibleLeftInStripProvider = visibleLeftInStripProvider,
            )
        }
    }
}

@Composable
private fun StaticDanmakuDensityLayer(
    buckets: List<DensityBucket>,
    visibleMarkers: List<GiftHighlightMarker>,
    windowStartMs: Long,
    windowEndMs: Long,
    windowDurationMs: Long,
    barColor: Color,
    peakColor: Color,
    markerColor: Color,
    markerRadiusPx: Float,
) {
    Spacer(
        modifier = Modifier
            .fillMaxSize()
            .drawWithCache {
                val wPx = size.width.roundToInt()
                val hPx = size.height.roundToInt()
                val usableHeight = (size.height - 14.dp.toPx()).coerceAtLeast(4f)
                val markerStrokePx = 1.dp.toPx()
                val radius = markerRadiusPx.coerceAtMost(size.height / 2f)

                val bakedBitmap = if (wPx in 1..8192 && hPx in 1..1024) {
                    bakeDensityLayerBitmap(
                        widthPx = wPx,
                        heightPx = hPx,
                        canvasWidth = size.width,
                        canvasHeight = size.height,
                        usableHeight = usableHeight,
                        buckets = buckets,
                        visibleMarkers = visibleMarkers,
                        windowStartMs = windowStartMs,
                        windowEndMs = windowEndMs,
                        windowDurationMs = windowDurationMs,
                        barColor = barColor,
                        peakColor = peakColor,
                        markerColor = markerColor,
                        markerRadiusPx = radius,
                        markerStrokePx = markerStrokePx,
                    )
                } else {
                    null
                }

                val fallbackDiamondPath = if (bakedBitmap == null && visibleMarkers.isNotEmpty()) {
                    Path().apply {
                        visibleMarkers.forEach { marker ->
                            val x = densityTimeToPixel(marker.atMillis, size.width, windowStartMs, windowEndMs)
                            moveTo(x, 0f)
                            lineTo(x + radius, radius)
                            lineTo(x, radius * 2f)
                            lineTo(x - radius, radius)
                            close()
                        }
                    }
                } else {
                    null
                }

                onDrawBehind {
                    if (bakedBitmap != null) {
                        drawImage(
                            image = bakedBitmap,
                            dstOffset = IntOffset.Zero,
                            dstSize = IntSize(wPx, hPx),
                            filterQuality = FilterQuality.None,
                        )
                    } else {
                        val gap = 1f
                        buckets.forEach { bucket ->
                            if (bucket.count == 0) return@forEach
                            val (x0, x1) = bucketPixelRange(bucket, windowStartMs, windowDurationMs, size.width)
                            val drawW = (x1 - x0 - gap).coerceAtLeast(1f)
                            val h = (bucket.ratio * usableHeight).coerceAtLeast(2f)
                            drawRect(
                                color = if (bucket.ratio >= 0.75f) peakColor else barColor.copy(alpha = 0.35f + bucket.ratio * 0.65f),
                                topLeft = Offset(x0, size.height - h),
                                size = Size(drawW, h),
                            )
                        }
                        visibleMarkers.forEach { marker ->
                            val x = densityTimeToPixel(marker.atMillis, size.width, windowStartMs, windowEndMs)
                            drawLine(
                                color = markerColor,
                                start = Offset(x, radius * 2f),
                                end = Offset(x, size.height),
                                strokeWidth = markerStrokePx,
                            )
                        }
                        fallbackDiamondPath?.let { path ->
                            drawPath(path = path, color = markerColor)
                        }
                    }
                }
            },
    )
}

@Composable
private fun DanmakuDensityPlayheadLayer(
    playheadProvider: () -> Long?,
    windowStartMs: Long,
    windowEndMs: Long,
    playheadColor: Color,
) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val ms = playheadProvider() ?: return@Canvas
        if (ms in windowStartMs..windowEndMs) {
            val x = densityTimeToPixel(ms, size.width, windowStartMs, windowEndMs)
            drawLine(
                color = playheadColor.copy(alpha = 0.9f),
                start = Offset(x, 0f),
                end = Offset(x, size.height),
                strokeWidth = 1.5f,
            )
        }
    }
}

@Composable
private fun DanmakuDensityInteractionLayer(
    buckets: List<DensityBucket>,
    visibleMarkers: List<GiftHighlightMarker>,
    totalMillis: Long,
    widthPx: Int,
    windowStartMs: Long,
    windowEndMs: Long,
    markerTolerancePx: Float,
    markerRadiusPx: Float,
    markerColor: Color,
    tooltipBg: Color,
    tooltipTextColor: Color,
    onSeek: ((Long) -> Unit)?,
    onGiftMarkerClick: ((GiftHighlightMarker) -> Unit)?,
    onGiftMarkerClip: ((GiftHighlightMarker) -> Unit)?,
    visibleWidthPx: Int? = null,
    visibleLeftInStripProvider: (() -> Float)? = null,
) {
    val measurer = rememberTextMeasurer()
    // 只在绘制阶段与右键懒求值中读取 hoverXState.value，避免鼠标左右移动引发整层重组及 ContextMenuArea 刷新。
    val hoverXState = remember { mutableStateOf<Float?>(null) }

    val currentBuckets by rememberUpdatedState(buckets)
    val currentWidthPx by rememberUpdatedState(widthPx)
    val currentMarkerTolerancePx by rememberUpdatedState(markerTolerancePx)
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentOnGiftMarkerClick by rememberUpdatedState(onGiftMarkerClick)
    val currentOnGiftMarkerClip by rememberUpdatedState(onGiftMarkerClip)
    val currentVisibleMarkers by rememberUpdatedState(visibleMarkers)
    val currentWindowStartMs by rememberUpdatedState(windowStartMs)
    val currentWindowEndMs by rememberUpdatedState(windowEndMs)
    val currentVisibleWidthPx by rememberUpdatedState(visibleWidthPx)
    val currentVisibleLeftProvider by rememberUpdatedState(visibleLeftInStripProvider)

    val tooltipStyle = remember(tooltipTextColor) {
        TextStyle(
            fontFamily = DesktopFontFamily,
            fontSize = 10.sp,
            color = tooltipTextColor,
        )
    }
    val language = LocalAppLanguage.current
    val currentLanguage by rememberUpdatedState(language)
    val tooltipBoundsWidthPx = if (visibleWidthPx != null) minOf(visibleWidthPx, widthPx) else widthPx
    val textLayoutCache = remember(tooltipBoundsWidthPx, tooltipStyle, measurer) {
        object : LinkedHashMap<String, TextLayoutResult>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TextLayoutResult>?): Boolean =
                size > 64
        }
    }
    val contextMenuItemsProvider = remember(hoverXState) {
        {
            val hx = hoverXState.value
            val clip = currentOnGiftMarkerClip
            if (hx != null && clip != null && currentWidthPx > 0) {
                val marker = giftMarkerAtPixel(
                    currentVisibleMarkers, hx, currentWidthPx.toFloat(),
                    currentWindowStartMs, currentWindowEndMs, currentMarkerTolerancePx,
                )
                if (marker != null) {
                    listOf(ContextMenuItem(I18nCatalog.tr(currentLanguage, "按此切高光")) { clip(marker) })
                } else {
                    emptyList()
                }
            } else {
                emptyList()
            }
        }
    }

    ContextMenuArea(items = contextMenuItemsProvider) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerHoverIcon(if (onSeek != null || onGiftMarkerClick != null || onGiftMarkerClip != null) PointerIcon.Hand else PointerIcon.Default)
                .pointerInput(totalMillis, markerTolerancePx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val isPrimary = down.type != PointerType.Mouse ||
                            (!currentEvent.buttons.isSecondaryPressed &&
                                !currentEvent.buttons.isTertiaryPressed &&
                                (currentEvent.buttons.isPrimaryPressed || !currentEvent.buttons.areAnyPressed))
                        if (!isPrimary) return@awaitEachGesture
                        val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                        if (size.width <= 0) return@awaitEachGesture
                        val offset = up.position
                        val wStart = currentWindowStartMs
                        val wEnd = currentWindowEndMs
                        val marker = giftMarkerAtPixel(
                            currentVisibleMarkers, offset.x, size.width.toFloat(), wStart, wEnd, markerTolerancePx,
                        )
                        val onMarkerClick = currentOnGiftMarkerClick
                        if (marker != null && onMarkerClick != null) {
                            onMarkerClick(marker)
                        } else {
                            currentOnSeek?.invoke(
                                densityTimeAtPixel(offset.x, size.width.toFloat(), wStart, wEnd),
                            )
                        }
                    }
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            // 在右键菜单处理 Press 之前更新位置，右键和悬浮使用相同命中逻辑；仅响应相关事件避免滚轮频闪。
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            when (event.type) {
                                PointerEventType.Exit,
                                PointerEventType.Scroll,
                                -> {
                                    if (hoverXState.value != null) hoverXState.value = null
                                }
                                PointerEventType.Enter,
                                PointerEventType.Move,
                                PointerEventType.Press,
                                PointerEventType.Release,
                                -> {
                                    val pos = event.changes.firstOrNull()?.position
                                    val nextX = if (pos == null || size.width <= 0 ||
                                        pos.x < 0f || pos.x > size.width.toFloat() ||
                                        pos.y < 0f || pos.y > size.height.toFloat()
                                    ) {
                                        null
                                    } else {
                                        pos.x
                                    }
                                    if (hoverXState.value != nextX) hoverXState.value = nextX
                                }
                                else -> Unit
                            }
                        }
                    }
                },
        ) {
            // 常驻 Canvas，悬停状态仅在绘制阶段读取，彻底避免鼠标划过时节点反复挂卸载与频闪
            Canvas(modifier = Modifier.fillMaxSize()) {
                val hx = hoverXState.value ?: return@Canvas
                if (size.width <= 0f || size.height <= 0f) return@Canvas
                val wStart = currentWindowStartMs
                val wEnd = currentWindowEndMs
                val hoverMillis = densityTimeAtPixel(hx, size.width, wStart, wEnd)
                val hoverBucket = bucketAtMillis(currentBuckets, hoverMillis)
                val hoverMarker = giftMarkerAtPixel(
                    currentVisibleMarkers, hx, size.width, wStart, wEnd, currentMarkerTolerancePx,
                )
                hoverMarker?.let { marker ->
                    val x = densityTimeToPixel(marker.atMillis, size.width, wStart, wEnd)
                    val radius = markerRadiusPx.coerceAtMost(size.height / 2f)
                    drawLine(
                        color = markerColor,
                        start = Offset(x, radius * 2f),
                        end = Offset(x, size.height),
                        strokeWidth = 2.dp.toPx(),
                    )
                }
                val lang = currentLanguage
                val label = if (hoverMarker != null) {
                    val base = I18nCatalog.format(
                        lang,
                        "{0} · {1}\n{2} · 点击定位",
                        formatClock(hoverMarker.atMillis),
                        hoverMarker.title,
                        hoverMarker.subtitle,
                    )
                    if (currentOnGiftMarkerClip != null) I18nCatalog.format(lang, "{0} · 右键切高光", base) else base
                } else {
                    hoverBucket?.let { I18nCatalog.format(lang, "{0} · {1} 条", formatClock(it.startMillis), it.count) }
                } ?: return@Canvas

                val boundsW = if (currentVisibleWidthPx != null) minOf(currentVisibleWidthPx!!, size.width.toInt()) else size.width.toInt()
                if (boundsW <= 12) return@Canvas
                val padding = 6f
                val maxLines = if (size.height < 34.dp.toPx()) 2 else 3
                val cacheKey = "$boundsW|$maxLines|$label"
                val layout = textLayoutCache[cacheKey] ?: measurer.measure(
                    label,
                    tooltipStyle,
                    overflow = TextOverflow.Ellipsis,
                    maxLines = maxLines,
                    constraints = Constraints(maxWidth = (boundsW - padding * 2).toInt().coerceAtLeast(1)),
                ).also { textLayoutCache[cacheKey] = it }

                val boxW = layout.size.width + padding * 2f
                val boxH = (layout.size.height + padding).coerceAtMost(size.height)
                val visLeft = currentVisibleLeftProvider?.invoke()?.coerceIn(0f, size.width) ?: 0f
                val visWidth = currentVisibleWidthPx?.toFloat() ?: size.width
                val visRight = (visLeft + visWidth).coerceIn(visLeft, size.width)
                val left = (hx - boxW / 2f).coerceIn(visLeft, (visRight - boxW).coerceAtLeast(visLeft))
                val top = 1f.coerceAtMost((size.height - boxH).coerceAtLeast(0f))
                drawRect(
                    color = tooltipBg,
                    topLeft = Offset(left, top),
                    size = Size(boxW, boxH),
                )
                drawText(layout, topLeft = Offset(left + padding, top + padding / 2f))
            }
        }
    }
}

private fun bakeDensityLayerBitmap(
    widthPx: Int,
    heightPx: Int,
    canvasWidth: Float,
    canvasHeight: Float,
    usableHeight: Float,
    buckets: List<DensityBucket>,
    visibleMarkers: List<GiftHighlightMarker>,
    windowStartMs: Long,
    windowEndMs: Long,
    windowDurationMs: Long,
    barColor: Color,
    peakColor: Color,
    markerColor: Color,
    markerRadiusPx: Float,
    markerStrokePx: Float,
): ImageBitmap {
    val bitmap = ImageBitmap(widthPx, heightPx)
    val canvas = ComposeCanvas(bitmap)
    val paint = Paint().apply { isAntiAlias = false }
    val gap = 1f
    for (bucket in buckets) {
        if (bucket.count == 0) continue
        val (x0, x1) = bucketPixelRange(bucket, windowStartMs, windowDurationMs, canvasWidth)
        val drawW = (x1 - x0 - gap).coerceAtLeast(1f)
        val h = (bucket.ratio * usableHeight).coerceAtLeast(2f)
        paint.color = if (bucket.ratio >= 0.75f) peakColor else barColor.copy(alpha = 0.35f + bucket.ratio * 0.65f)
        canvas.drawRect(Rect(x0, canvasHeight - h, x0 + drawW, canvasHeight), paint)
    }

    if (visibleMarkers.isNotEmpty()) {
        val linePaint = Paint().apply {
            isAntiAlias = true
            color = markerColor
            style = PaintingStyle.Stroke
            strokeWidth = markerStrokePx
        }
        val fillPaint = Paint().apply {
            isAntiAlias = true
            color = markerColor
            style = PaintingStyle.Fill
        }
        val diamonds = Path()
        for (marker in visibleMarkers) {
            val x = densityTimeToPixel(marker.atMillis, canvasWidth, windowStartMs, windowEndMs)
            canvas.drawLine(Offset(x, markerRadiusPx * 2f), Offset(x, canvasHeight), linePaint)
            diamonds.moveTo(x, 0f)
            diamonds.lineTo(x + markerRadiusPx, markerRadiusPx)
            diamonds.lineTo(x, markerRadiusPx * 2f)
            diamonds.lineTo(x - markerRadiusPx, markerRadiusPx)
            diamonds.close()
        }
        canvas.drawPath(diamonds, fillPaint)
    }
    return bitmap
}

/** O(log B) 二分查找命中时间戳的桶，替代悬浮时的 O(B) 线性扫描。 */
private fun bucketAtMillis(buckets: List<DensityBucket>, millis: Long): DensityBucket? {
    if (buckets.isEmpty()) return null
    var lo = 0
    var hi = buckets.lastIndex
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        val b = buckets[mid]
        when {
            millis < b.startMillis -> hi = mid - 1
            millis >= b.endMillis -> lo = mid + 1
            else -> return b
        }
    }
    return buckets.lastOrNull()
}

/** 绘制与标记命中共用视口映射，不把缩放后的坐标误当成整场比例。 */
private fun densityTimeToPixel(
    millis: Long,
    canvasWidthPx: Float,
    windowStartMs: Long,
    windowEndMs: Long,
): Float = (((millis - windowStartMs).toDouble() / (windowEndMs - windowStartMs).coerceAtLeast(1L).toDouble()) * canvasWidthPx)
    .toFloat()
    .coerceIn(0f, canvasWidthPx.coerceAtLeast(0f))

private fun densityTimeAtPixel(
    x: Float,
    canvasWidthPx: Float,
    windowStartMs: Long,
    windowEndMs: Long,
): Long {
    if (canvasWidthPx <= 0f) return windowStartMs
    val fraction = (x / canvasWidthPx).coerceIn(0f, 1f)
    val span = (windowEndMs - windowStartMs).coerceAtLeast(0L)
    return (windowStartMs + (fraction.toDouble() * span.toDouble()).toLong())
        .coerceIn(windowStartMs, windowEndMs)
}

private fun giftMarkerAtPixel(
    visibleMarkers: List<GiftHighlightMarker>,
    x: Float,
    canvasWidthPx: Float,
    windowStartMs: Long,
    windowEndMs: Long,
    tolerancePx: Float,
): GiftHighlightMarker? {
    if (canvasWidthPx <= 0f) return null
    return visibleMarkers.minByOrNull {
        abs(densityTimeToPixel(it.atMillis, canvasWidthPx, windowStartMs, windowEndMs) - x)
    }?.takeIf {
        abs(densityTimeToPixel(it.atMillis, canvasWidthPx, windowStartMs, windowEndMs) - x) <= tolerancePx
    }
}

private fun isSortedNonDecreasing(list: List<Long>): Boolean {
    for (i in 1 until list.size) {
        if (list[i] < list[i - 1]) return false
    }
    return true
}

private fun lowerBound(sorted: List<Long>, target: Long): Int =
    lowerBoundRange(sorted, 0, sorted.size, target)

private fun lowerBoundRange(sorted: List<Long>, fromIndex: Int, toIndex: Int, target: Long): Int {
    var lo = fromIndex
    var hi = toIndex
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (sorted[mid] < target) lo = mid + 1 else hi = mid
    }
    return lo
}

/** 对 `[windowStartMs, windowEndMs)`（触达总末尾时含 `totalMillis`）时间窗做 O(log N) 二分切片与局部高精分桶。 */
internal fun windowedDensityBuckets(
    sortedTimestamps: List<Long>,
    totalMillis: Long,
    windowStartMs: Long,
    windowEndMs: Long,
    viewportPx: Int,
): List<DensityBucket> {
    if (sortedTimestamps.isEmpty() || totalMillis <= 0L || viewportPx <= 0) return emptyList()
    val windowDurationMs = (windowEndMs - windowStartMs).coerceAtLeast(0L)
    if (windowDurationMs <= 0L) return emptyList()

    val fromIdx = lowerBound(sortedTimestamps, windowStartMs)
    val toIdx = if (windowEndMs >= totalMillis) {
        sortedTimestamps.size
    } else {
        lowerBoundRange(sortedTimestamps, fromIdx, sortedTimestamps.size, windowEndMs)
    }
    if (fromIdx >= toIdx) return emptyList()

    val wanted = (viewportPx / 2).coerceAtLeast(24).coerceIn(1, DEFAULT_MAX_DENSITY_BUCKETS)
    val bucketMillis = (windowDurationMs / wanted).coerceAtLeast(1_000L)
    val bucketCount = ((windowDurationMs + bucketMillis - 1) / bucketMillis)
        .coerceAtMost(DEFAULT_MAX_DENSITY_BUCKETS.toLong())
        .toInt()
        .coerceAtLeast(1)

    val counts = IntArray(bucketCount)
    val sliceSize = toIdx - fromIdx
    if (sliceSize <= bucketCount * 4) {
        // 稀疏窗口直接单遍遍历极少数命中元素
        for (i in fromIdx until toIdx) {
            val rel = (sortedTimestamps[i] - windowStartMs).coerceAtLeast(0L)
            val idx = (rel / bucketMillis).coerceIn(0L, bucketCount - 1L).toInt()
            counts[idx]++
        }
    } else {
        // 密集窗口利用已排序特性做单调推进二分定位各桶边界，O(B log N) 彻底消除海量弹幕全量扫描与 64 位除法
        var cursor = fromIdx
        for (b in 0 until bucketCount - 1) {
            if (cursor >= toIdx) break
            val nextBoundary = windowStartMs + (b + 1).toLong() * bucketMillis
            val nextIdx = lowerBoundRange(sortedTimestamps, cursor, toIdx, nextBoundary)
            counts[b] = nextIdx - cursor
            cursor = nextIdx
        }
        counts[bucketCount - 1] = toIdx - cursor
    }

    val localMax = counts.maxOrNull() ?: 0
    if (localMax <= 0) return emptyList()

    // 局部窗口放大到冷清区间时，用全场均值的 2 倍兜底分母，避免 1 条弹幕被误染成红色高能波峰
    val globalAvgPerBucket = sortedTimestamps.size.toDouble() * bucketMillis.toDouble() / totalMillis.toDouble()
    val denom = maxOf(localMax.toDouble(), globalAvgPerBucket * 2.0, 1.0).toFloat()

    return counts.mapIndexed { index, count ->
        val start = windowStartMs + index * bucketMillis
        val end = (windowStartMs + (index + 1) * bucketMillis).coerceAtMost(windowEndMs)
        DensityBucket(
            startMillis = start,
            endMillis = end,
            count = count,
            ratio = (count.toFloat() / denom).coerceIn(0f, 1f),
        )
    }
}

/** 按桶真实时间区间 `[startMillis, endMillis]` 线性映射画布起止像素，与标尺及点击 seek 保持同一坐标系。 */
internal fun bucketPixelRange(
    bucket: DensityBucket,
    windowStartMs: Long,
    windowDurationMs: Long,
    canvasWidthPx: Float,
): Pair<Float, Float> {
    if (windowDurationMs <= 0L || canvasWidthPx <= 0f) return 0f to 0f
    val denom = windowDurationMs.toDouble()
    val x0 = (((bucket.startMillis - windowStartMs).toDouble() / denom) * canvasWidthPx)
        .toFloat()
        .coerceIn(0f, canvasWidthPx)
    val x1 = (((bucket.endMillis - windowStartMs).toDouble() / denom) * canvasWidthPx)
        .toFloat()
        .coerceIn(x0, canvasWidthPx)
    return x0 to x1
}

/** 把毫秒转成 `H:MM:SS` 或 `MM:SS`。 */
internal fun formatClock(millis: Long): String {
    val total = (millis / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.ROOT, "%02d:%02d", m, s)
}
