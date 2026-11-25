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
 * @param timestamps 弹幕时间戳（毫秒，已是当前轨的时间基准）
 * @param totalMillis 轨道总时长
 * @param playheadMillis 当前播放位置，传 null 不画播放头
 * @param onSeek 点击某个时间点。传 null 则整条不可点击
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
) {
    if (timestamps.isEmpty() || totalMillis <= 0L) return

    BoxWithConstraints(modifier = modifier.fillMaxWidth().height(height)) {
        val widthPx = constraints.maxWidth
        val buckets = remember(timestamps, totalMillis, widthPx) {
            densityBucketsFor(timestamps, totalMillis, widthPx)
        }
        if (buckets.isEmpty()) return@BoxWithConstraints

        val density = LocalDensity.current
        val measurer = rememberTextMeasurer()
        var hoverBucket by remember { mutableStateOf<DensityBucket?>(null) }
        var hoverX by remember { mutableStateOf(0f) }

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
                .pointerInput(buckets, totalMillis, onSeek) {
                    detectTapGestures { offset ->
                        val fraction = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        onSeek?.invoke((fraction * totalMillis).toLong())
                    }
                }
                .pointerInput(buckets, totalMillis) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val pos = event.changes.firstOrNull()?.position
                            if (event.type == PointerEventType.Exit || pos == null) {
                                hoverBucket = null
                            } else {
                                val fraction = (pos.x / size.width.toFloat()).coerceIn(0f, 1f)
                                val ms = (fraction * totalMillis).toLong()
                                hoverBucket = buckets.firstOrNull { ms >= it.startMillis && ms < it.endMillis }
                                    ?: buckets.lastOrNull()
                                hoverX = pos.x
                            }
                        }
                    }
                },
        ) {
            val gap = 1f
            val barWidth = (size.width / buckets.size).coerceAtLeast(1f)
            val usableHeight = size.height - with(density) { 14.dp.toPx() }

            buckets.forEachIndexed { index, bucket ->
                if (bucket.count == 0) return@forEachIndexed
                val x = index * barWidth
                val h = (bucket.ratio * usableHeight).coerceAtLeast(2f)
                drawRect(
                    color = if (bucket.ratio >= 0.75f) peakColor else barColor.copy(alpha = 0.35f + bucket.ratio * 0.65f),
                    topLeft = Offset(x, size.height - h),
                    size = Size((barWidth - gap).coerceAtLeast(1f), h),
                )
            }

            playheadMillis?.let { ms ->
                val x = (ms.toFloat() / totalMillis * size.width).coerceIn(0f, size.width)
                drawLine(
                    color = playheadColor.copy(alpha = 0.9f),
                    start = Offset(x, 0f),
                    end = Offset(x, size.height),
                    strokeWidth = 1.5f,
                )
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

/** 把毫秒转成 `H:MM:SS` 或 `MM:SS`。 */
internal fun formatClock(millis: Long): String {
    val total = (millis / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.ROOT, "%02d:%02d", m, s)
}
