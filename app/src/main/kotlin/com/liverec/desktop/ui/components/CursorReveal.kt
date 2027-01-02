package com.liverec.desktop.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max

/**
 * 局部追光淡入弹簧：指尖划入时瞬态响应，极短微收尾零拖泥带水。
 */
internal val CursorRevealEnterSpring = spring<Float>(
    dampingRatio = 0.84f,
    stiffness = 540f,
)

/**
 * 计算鼠标局部受光衰减权重（0..1），用于测试与邻近边框高光计算；
 * 严格 C¹ 连续且对 NaN/Inf/非正半径安全归零。
 */
internal fun computeRevealFalloff(
    distancePx: Float,
    radiusPx: Float,
): Float {
    if (!distancePx.isFinite() || !radiusPx.isFinite() || radiusPx <= 0f) return 0f
    if (distancePx <= 0f) return 1f
    if (distancePx >= radiusPx) return 0f
    val t = (distancePx / radiusPx).coerceIn(0f, 1f)
    return 0.5f * (1f + cos(PI.toFloat() * t))
}

/**
 * 按控件尺寸自适应计算局部聚光半径：
 * 小图标紧致聚焦，中长按钮/导航行仅照亮鼠标周边一小片，大卡片自然铺展为柔和玻璃光池，
 * 从根本上杜绝「整框铺成一片灰」。
 */
internal fun resolveEffectiveRevealRadius(
    widthPx: Float,
    heightPx: Float,
    minRadiusPx: Float,
    maxRadiusPx: Float,
    factor: Float = 0.46f,
): Float {
    if (!widthPx.isFinite() || !heightPx.isFinite() || widthPx <= 0f || heightPx <= 0f) {
        return minRadiusPx.coerceAtLeast(1f)
    }
    val span = max(widthPx, heightPx)
    val lo = minRadiusPx.coerceAtLeast(1f)
    val hi = maxRadiusPx.coerceAtLeast(lo)
    return (span * factor).coerceIn(lo, hi)
}

/**
 * 在 [Outline] 内部绘制零溢出的径向高光描边（均匀圆角自动内缩半个线宽，边缘锐利不发虚）。
 */
internal fun DrawScope.drawInsetRevealBorder(
    outline: Outline,
    brush: Brush,
    strokeWidthPx: Float,
    strokeStyle: Stroke = Stroke(width = strokeWidthPx),
    uniformPath: Path? = null,
) {
    when (outline) {
        is Outline.Rounded -> {
            val rr = outline.roundRect
            val uniform = rr.topLeftCornerRadius == rr.topRightCornerRadius &&
                rr.topLeftCornerRadius == rr.bottomRightCornerRadius &&
                rr.topLeftCornerRadius == rr.bottomLeftCornerRadius
            if (uniform) {
                val inset = strokeWidthPx * 0.5f
                val w = (rr.width - strokeWidthPx).coerceAtLeast(1f)
                val h = (rr.height - strokeWidthPx).coerceAtLeast(1f)
                val r = (rr.topLeftCornerRadius.x - inset).coerceAtLeast(0f)
                drawRoundRect(
                    brush = brush,
                    topLeft = Offset(rr.left + inset, rr.top + inset),
                    size = Size(w, h),
                    cornerRadius = CornerRadius(r, r),
                    style = strokeStyle,
                )
            } else if (uniformPath != null) {
                drawPath(path = uniformPath, brush = brush, style = strokeStyle)
            } else {
                drawOutline(outline = outline, brush = brush, style = strokeStyle)
            }
        }
        is Outline.Rectangle -> {
            val inset = strokeWidthPx * 0.5f
            drawRect(
                brush = brush,
                topLeft = Offset(inset, inset),
                size = Size(
                    (outline.rect.width - strokeWidthPx).coerceAtLeast(1f),
                    (outline.rect.height - strokeWidthPx).coerceAtLeast(1f),
                ),
                style = strokeStyle,
            )
        }
        is Outline.Generic -> {
            drawOutline(outline = outline, brush = brush, style = strokeStyle)
        }
    }
}

private class CursorRevealState {
    val alpha = Animatable(0f)
    var pointerX by mutableFloatStateOf(0f)
    var pointerY by mutableFloatStateOf(0f)
    var hovered: Boolean = false
}

/**
 * 苹果液态玻璃 / Fluent Reveal 鼠标局部追光修饰器：
 * - **零整框变灰**：静止态 100% 干净；悬停时只在鼠标周围渲染柔和径向光斑 + 靠近鼠标那一段圆角边框的锐利受光高光；
 * - **零 Compose 重组**：PointerEventPass.Initial 只读采样指针，仅在绘制期读取 Animatable 与坐标，不拦截点击/滚动/拖拽；
 * - **自适应双主题光学**：深色模式呈清透晶白微光 + 主题色折射；浅色模式呈冷调珍珠微光 + 主题色细边，杜绝脏灰或白底看不见；
 * - 自动遵守系统「减弱动效」、窗口缩放/拖拽冻结及失焦干净归零。
 */
fun Modifier.cursorRevealGlass(
    shape: Shape = AppDimens.RadiusControl,
    enabled: Boolean = true,
    tintColor: Color? = null,
    isDarkOverride: Boolean? = null,
    fillPeakAlpha: Float? = null,
    borderPeakAlpha: Float? = null,
    borderWidth: Dp = 1.dp,
    radiusDp: Dp? = null,
    minRadiusDp: Dp = 46.dp,
    maxRadiusDp: Dp = 148.dp,
    radiusFactor: Float = 0.46f,
    drawSurfaceUnderContent: Boolean = true,
    drawTopEdgeCatch: Boolean = false,
    accentRimMix: Float = 0.36f,
    surfaceColorOverride: Color? = null,
    borderColorOverride: Color? = null,
): Modifier = composed {
    val isDark = isDarkOverride ?: AppleColors.isDark
    val accent = tintColor ?: AppleColors.Accent
    val isResizing = LocalIsWindowResizing.current
    val isDragging = LocalIsWindowDragging.current
    val motionAllowed = rememberRecordingPulseAllowed()
    val hasRealWindow = LocalWindowDragScope.current != null
    val windowFocused = !hasRealWindow || LocalWindowInfo.current.isWindowFocused
    val active = enabled && motionAllowed && !isResizing && !isDragging && windowFocused

    val state = remember { CursorRevealState() }

    LaunchedEffect(active) {
        if (!active) {
            state.hovered = false
            state.alpha.snapTo(0f)
        }
    }

    val resolvedSurfaceColor = surfaceColorOverride ?: if (isDark) {
        lerp(Color.White, accent, 0.24f)
    } else {
        lerp(Color(0xFF334155), accent, 0.58f)
    }
    val resolvedSurfacePeak = fillPeakAlpha ?: if (isDark) 0.115f else 0.068f
    val resolvedBorderColor = borderColorOverride ?: if (isDark) {
        lerp(Color.White, accent, accentRimMix)
    } else {
        lerp(Color(0xFF475569), accent, accentRimMix.coerceAtLeast(0.50f))
    }
    val resolvedBorderPeak = borderPeakAlpha ?: if (isDark) 0.52f else 0.36f
    val resolvedBorderMid = resolvedBorderColor.copy(alpha = resolvedBorderPeak * 0.42f)
    val resolvedSurfaceMid = resolvedSurfaceColor.copy(alpha = resolvedSurfacePeak * 0.38f)

    this
        .pointerInput(active) {
            if (!active) {
                state.hovered = false
                state.alpha.snapTo(0f)
                return@pointerInput
            }
            coroutineScope {
                var job: Job? = null
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        when (event.type) {
                            PointerEventType.Enter, PointerEventType.Move -> {
                                event.changes.firstOrNull()?.position?.let { pos ->
                                    if (!pos.x.isFinite() || !pos.y.isFinite()) return@let
                                    state.pointerX = pos.x
                                    state.pointerY = pos.y
                                    if (!state.hovered) {
                                        state.hovered = true
                                        job?.cancel()
                                        job = launch {
                                            state.alpha.animateTo(1f, CursorRevealEnterSpring)
                                        }
                                    }
                                }
                            }
                            PointerEventType.Exit -> {
                                if (state.hovered) {
                                    state.hovered = false
                                    job?.cancel()
                                    job = launch {
                                        state.alpha.animateTo(0f, tween(210, easing = AppMotion.EaseOutFluid))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val outlinePath = (outline as? Outline.Rounded)?.let { rr ->
                val uniform = rr.roundRect.topLeftCornerRadius == rr.roundRect.topRightCornerRadius &&
                    rr.roundRect.topLeftCornerRadius == rr.roundRect.bottomRightCornerRadius &&
                    rr.roundRect.topLeftCornerRadius == rr.roundRect.bottomLeftCornerRadius
                if (!uniform) Path().apply { addRoundRect(rr.roundRect) } else null
            }
            val effectiveRadius = radiusDp?.toPx() ?: resolveEffectiveRevealRadius(
                widthPx = size.width,
                heightPx = size.height,
                minRadiusPx = minRadiusDp.toPx(),
                maxRadiusPx = maxRadiusDp.toPx(),
                factor = radiusFactor,
            )
            val rimRadius = (effectiveRadius * 1.15f).coerceAtLeast(36.dp.toPx())
            val strokeWidthPx = borderWidth.toPx().coerceAtLeast(0.75f)
            val borderStroke = Stroke(width = strokeWidthPx)
            val rimPeakColor = if (isDark) Color.White else lerp(Color.White, resolvedBorderColor, 0.52f)
            val rimPeakAlpha = (resolvedBorderPeak * 1.08f).coerceAtMost(0.95f)
            val catchPeakColor = if (isDark) Color.White else lerp(Color.White, accent, 0.25f)
            val catchPeakAlpha = if (isDark) 0.72f else 0.90f
            val catchStrokeWidthPx = (if (isDark) 1.35.dp else 1.25.dp).toPx()
            val catchSpanPx = (effectiveRadius * 0.65f).coerceAtLeast(24.dp.toPx())
            val topCatchY = strokeWidthPx * 0.55f + 0.35.dp.toPx()

            onDrawWithContent {
                val g = if (active) state.alpha.value else 0f
                val ptr = Offset(state.pointerX, state.pointerY)
                if (g > 0.004f && drawSurfaceUnderContent && resolvedSurfacePeak > 0.001f) {
                    drawOutline(
                        outline = outline,
                        brush = Brush.radialGradient(
                            0.00f to resolvedSurfaceColor.copy(alpha = resolvedSurfacePeak * g),
                            0.46f to resolvedSurfaceMid.copy(alpha = resolvedSurfaceMid.alpha * g),
                            1.00f to Color.Transparent,
                            center = ptr,
                            radius = effectiveRadius,
                        ),
                    )
                }
                drawContent()
                if (g > 0.004f && !drawSurfaceUnderContent && resolvedSurfacePeak > 0.001f) {
                    drawOutline(
                        outline = outline,
                        brush = Brush.radialGradient(
                            0.00f to resolvedSurfaceColor.copy(alpha = resolvedSurfacePeak * g),
                            0.46f to resolvedSurfaceMid.copy(alpha = resolvedSurfaceMid.alpha * g),
                            1.00f to Color.Transparent,
                            center = ptr,
                            radius = effectiveRadius,
                        ),
                    )
                }
                if (g > 0.004f && resolvedBorderPeak > 0.001f) {
                    drawInsetRevealBorder(
                        outline = outline,
                        brush = Brush.radialGradient(
                            0.00f to rimPeakColor.copy(alpha = rimPeakAlpha * g),
                            0.35f to resolvedBorderColor.copy(alpha = resolvedBorderPeak * g),
                            0.68f to resolvedBorderMid.copy(alpha = resolvedBorderMid.alpha * g),
                            1.00f to Color.Transparent,
                            center = ptr,
                            radius = rimRadius,
                        ),
                        strokeWidthPx = strokeWidthPx,
                        strokeStyle = borderStroke,
                        uniformPath = outlinePath,
                    )
                }
                if (g > 0.004f && drawTopEdgeCatch && size.width > 24f) {
                    val cornerPad = 10.dp.toPx().coerceAtMost(size.width * 0.25f)
                    val cx = state.pointerX.coerceIn(cornerPad, (size.width - cornerPad).coerceAtLeast(cornerPad))
                    val x0 = (cx - catchSpanPx).coerceAtLeast(cornerPad * 0.4f)
                    val x1 = (cx + catchSpanPx).coerceAtMost(size.width - cornerPad * 0.4f)
                    if (x1 > x0 + 4f) {
                        drawLine(
                            brush = Brush.horizontalGradient(
                                0.0f to Color.Transparent,
                                0.5f to catchPeakColor.copy(alpha = catchPeakAlpha * g),
                                1.0f to Color.Transparent,
                                startX = x0,
                                endX = x1,
                            ),
                            start = Offset(x0, topCatchY),
                            end = Offset(x1, topCatchY),
                            strokeWidth = catchStrokeWidthPx,
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
        }
}
