package com.liverec.desktop.ui.editing

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.liverec.desktop.ui.theme.EditorColors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** 鼠标拖拽框选矩形状态（内容坐标系像素）。 */
internal data class MarqueeSelectionRect(
    val startX: Float,
    val startY: Float,
    val currentX: Float,
    val currentY: Float,
) {
    val left: Float get() = min(startX, currentX)
    val right: Float get() = max(startX, currentX)
    val top: Float get() = min(startY, currentY)
    val bottom: Float get() = max(startY, currentY)
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val isDragSignificant: Boolean get() = abs(currentX - startX) >= 6f || abs(currentY - startY) >= 6f
}

/** 计算与水平框选范围 `[leftPx, rightPx]` 相交的主轨片段 ID 集合。 */
internal fun computeMarqueeIntersectedIds(
    segmentIdsAndSpansPx: List<Pair<String, ClosedFloatingPointRange<Float>>>,
    leftPx: Float,
    rightPx: Float,
): Set<String> {
    if (segmentIdsAndSpansPx.isEmpty()) return emptySet()
    val lo = min(leftPx, rightPx)
    val hi = max(leftPx, rightPx)
    val out = LinkedHashSet<String>()
    for ((id, span) in segmentIdsAndSpansPx) {
        if (span.endInclusive >= lo && span.start <= hi) {
            out += id
        }
    }
    return out
}

/** 渲染 FCP / 剪映风格半透明框选矩形（纯 Canvas 绘制，零布局重组开销）。 */
@Composable
internal fun TimelineMarqueeOverlay(
    rect: MarqueeSelectionRect?,
    modifier: Modifier = Modifier,
) {
    if (rect == null || !rect.isDragSignificant) return
    val accent = EditorColors.Accent
    Canvas(modifier = modifier.fillMaxSize()) {
        val left = rect.left.coerceIn(0f, size.width)
        val top = rect.top.coerceIn(0f, size.height)
        val right = rect.right.coerceIn(0f, size.width)
        val bottom = rect.bottom.coerceIn(0f, size.height)
        val w = (right - left).coerceAtLeast(1f)
        val h = (bottom - top).coerceAtLeast(1f)
        val radius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
        drawRoundRect(
            color = accent.copy(alpha = 0.16f),
            topLeft = Offset(left, top),
            size = Size(w, h),
            cornerRadius = radius,
        )
        drawRoundRect(
            color = accent.copy(alpha = 0.82f),
            topLeft = Offset(left, top),
            size = Size(w, h),
            cornerRadius = radius,
            style = Stroke(width = 1.dp.toPx()),
        )
    }
}
