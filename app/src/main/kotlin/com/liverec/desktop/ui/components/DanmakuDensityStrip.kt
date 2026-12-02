package com.liverec.desktop.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.danmaku.DEFAULT_MAX_DENSITY_BUCKETS
import com.liverec.desktop.danmaku.DensityBucket
import com.liverec.desktop.danmaku.densityBucketsFor
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors
import java.util.Locale

/**
 * 弹幕密度条：一排竖条，高度正比于该时段的弹幕条数。
 *
 * 为什么是自己算分桶而不接受现成桶列表：桶宽必须跟着**实际渲染宽度**走。
 * 同一场 3 小时录播，在 200dp 的小窗里和 1600dp 的全屏里，能分的桶数相差 8 倍。
 * 若由调用方预先算好，窗口一拉就得重算，而重算需要重读整个弹幕文件。
 *
 * 缩放模式下通过 [viewportStartFraction]..[viewportEndFraction] 只对当前视口时间窗做
 * 二分切片与局部高精分桶，既避免超宽画布触发 Compose 尺寸限制，也让放大后的波峰细节清晰可辨。
 *
 * @param timestamps 弹幕时间戳（毫秒，已是当前轨的时间基准）
 * @param totalMillis 轨道总时长
 * @param playheadMillis 当前播放位置，传 null 不画播放头
 * @param onSeek 点击某个时间点。传 null 则整条不可点击
 * @param viewportStartFraction 可见窗口起点占总时长的比例（0..1），默认 0f 表示整场
 * @param viewportEndFraction 可见窗口终点占总时长的比例（0..1），默认 1f 表示整场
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
) {
    if (timestamps.isEmpty() || totalMillis <= 0L) return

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
        if (buckets.isEmpty() && !isWindowed) return@BoxWithConstraints

        val density = LocalDensity.current
        val measurer = rememberTextMeasurer()
        var hoverBucket by remember { mutableStateOf<DensityBucket?>(null) }
        var hoverX by remember { mutableStateOf(0f) }

        val currentOnSeek by rememberUpdatedState(onSeek)
        val currentBuckets by rememberUpdatedState(buckets)
        val currentWindowStartMs by rememberUpdatedState(windowStartMs)
        val currentWindowEndMs by rememberUpdatedState(windowEndMs)

        val barColor = if (onDarkSurface) EditorColors.Accent else AppleColors.SystemBlue
        val peakColor = AppleColors.SystemRed
        val playheadColor = if (onDarkSurface) Color.White else AppleColors.LabelPrimary
        val tooltipBg = if (onDarkSurface) Color(0xE6181B22) else AppleColors.CardBackground.copy(alpha = 0.96f)
        val tooltipTextColor = if (onDarkSurface) Color.White else AppleColors.LabelPrimary
        val tooltipStyle = TextStyle(
            fontFamily = DesktopFontFamily,
            fontSize = 10.sp,
            color = tooltipTextColor,
        )

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerHoverIcon(if (onSeek != null) PointerIcon.Hand else PointerIcon.Default)
                .pointerInput(totalMillis) {
                    detectTapGestures { offset ->
                        val seek = currentOnSeek ?: return@detectTapGestures
                        if (size.width <= 0) return@detectTapGestures
                        val fraction = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        val wStart = currentWindowStartMs
                        val wSpan = (currentWindowEndMs - wStart).coerceAtLeast(0L)
                        val targetMs = (wStart + (fraction.toDouble() * wSpan.toDouble()).toLong())
                            .coerceIn(0L, totalMillis)
                        seek(targetMs)
                    }
                }
                .pointerInput(totalMillis) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val pos = event.changes.firstOrNull()?.position
                            if (event.type == PointerEventType.Exit || pos == null || size.width <= 0) {
                                hoverBucket = null
                            } else {
                                val fraction = (pos.x / size.width.toFloat()).coerceIn(0f, 1f)
                                val wStart = currentWindowStartMs
                                val wSpan = (currentWindowEndMs - wStart).coerceAtLeast(0L)
                                val ms = wStart + (fraction.toDouble() * wSpan.toDouble()).toLong()
                                val latestBuckets = currentBuckets
                                hoverBucket = latestBuckets.firstOrNull { ms >= it.startMillis && ms < it.endMillis }
                                    ?: latestBuckets.lastOrNull()
                                hoverX = pos.x
                            }
                        }
                    }
                },
        ) {
            val gap = 1f
            val usableHeight = (size.height - with(density) { 14.dp.toPx() }).coerceAtLeast(4f)

            if (buckets.isNotEmpty()) {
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
            }

            playheadMillis?.let { ms ->
                if (ms in windowStartMs..windowEndMs) {
                    val x = (((ms - windowStartMs).toDouble() / windowDurationMs.toDouble()) * size.width)
                        .toFloat()
                        .coerceIn(0f, size.width)
                    drawLine(
                        color = playheadColor.copy(alpha = 0.9f),
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = 1.5f,
                    )
                }
            }

            hoverBucket?.let { bucket ->
                val label = "${formatClock(bucket.startMillis)} · ${bucket.count} 条"
                val layout = measurer.measure(label, tooltipStyle)
                val padding = 6f
                val boxW = layout.size.width + padding * 2
                val boxH = layout.size.height + padding
                val left = (hoverX - boxW / 2).coerceIn(0f, (size.width - boxW).coerceAtLeast(0f))
                val top = 1f
                drawRect(
                    color = tooltipBg,
                    topLeft = Offset(left, top),
                    size = Size(boxW, boxH),
                )
                drawText(layout, topLeft = Offset(left + padding, top + padding / 2))
            }
        }
    }
}

private fun isSortedNonDecreasing(list: List<Long>): Boolean {
    for (i in 1 until list.size) {
        if (list[i] < list[i - 1]) return false
    }
    return true
}

private fun lowerBound(sorted: List<Long>, target: Long): Int {
    var lo = 0
    var hi = sorted.size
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
        lowerBound(sortedTimestamps, windowEndMs)
    }
    if (fromIdx >= toIdx) return emptyList()

    val wanted = (viewportPx / 2).coerceAtLeast(24).coerceIn(1, DEFAULT_MAX_DENSITY_BUCKETS)
    val bucketMillis = (windowDurationMs / wanted).coerceAtLeast(1_000L)
    val bucketCount = ((windowDurationMs + bucketMillis - 1) / bucketMillis)
        .coerceAtMost(DEFAULT_MAX_DENSITY_BUCKETS.toLong())
        .toInt()
        .coerceAtLeast(1)

    val counts = IntArray(bucketCount)
    for (i in fromIdx until toIdx) {
        val rel = (sortedTimestamps[i] - windowStartMs).coerceAtLeast(0L)
        val idx = (rel / bucketMillis).coerceIn(0L, bucketCount - 1L).toInt()
        counts[idx]++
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
