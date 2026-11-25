package com.liverec.desktop.ui.components

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

/**
 * 桌面端动效规范中心：
 * - 严格遵守「短周期 + 无过冲弹簧」原则，兼顾 Fluent 2 与 macOS 干脆利落的微交互触感
 * - 全部基于事件状态触发有限插值，空闲期零无限渲染循环
 */
object AppMotion {
    const val QuickDurationMs = 120
    const val PageEnterMs = 170
    const val PageExitMs = 95
    const val DrillMs = 210

    val PressSpring: FiniteAnimationSpec<Float> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessHigh,
    )

    val ControlSpring: FiniteAnimationSpec<Dp> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMedium,
    )

    val ExpandSpring: FiniteAnimationSpec<IntSize> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessLow,
    )

    val PlacementSpring: FiniteAnimationSpec<IntOffset> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow,
    )

    val ProgressSpring: FiniteAnimationSpec<Float> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessLow,
    )

    fun pageTransitionSpec(): ContentTransform =
        (fadeIn(tween(PageEnterMs, easing = FastOutSlowInEasing)) +
            slideInVertically(tween(PageEnterMs, easing = FastOutSlowInEasing)) {
                (it * 0.012f).toInt().coerceAtMost(14)
            }) togetherWith
            fadeOut(tween(PageExitMs, easing = LinearOutSlowInEasing))

    fun tabFadeSpec(): ContentTransform =
        fadeIn(tween(140, easing = FastOutSlowInEasing)) togetherWith
            fadeOut(tween(80, easing = LinearOutSlowInEasing))

    fun drillTransitionSpec(isForward: Boolean): ContentTransform = if (isForward) {
        (slideInHorizontally(tween(DrillMs, easing = FastOutSlowInEasing)) { it / 6 } +
            fadeIn(tween(PageEnterMs, easing = FastOutSlowInEasing))) togetherWith
            (slideOutHorizontally(tween(DrillMs, easing = FastOutSlowInEasing)) { -it / 6 } +
                fadeOut(tween(PageExitMs, easing = LinearOutSlowInEasing)))
    } else {
        (slideInHorizontally(tween(DrillMs, easing = FastOutSlowInEasing)) { -it / 6 } +
            fadeIn(tween(PageEnterMs, easing = FastOutSlowInEasing))) togetherWith
            (slideOutHorizontally(tween(DrillMs, easing = FastOutSlowInEasing)) { it / 6 } +
                fadeOut(tween(PageExitMs, easing = LinearOutSlowInEasing)))
    }
}

/**
 * 桌面按键微缩效果：仅在按下瞬间做 0.97x 轻量缩放，静止期保持零图层开销。
 */
@Composable
fun Modifier.desktopPressScale(
    interactionSource: InteractionSource,
    enabled: Boolean = true,
    targetScale: Float = 0.97f,
): Modifier {
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (enabled && isPressed) targetScale else 1f,
        animationSpec = AppMotion.PressSpring,
        label = "desktop_press_scale",
    )
    return if (scale == 1f) {
        this
    } else {
        this.graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
    }
}

/**
 * 分段控件与下拉框下标安全钳制，防止列表空或历史配置缺失时出现负偏移或越界。
 */
fun resolveSegmentedIndex(size: Int, rawIndex: Int): Int =
    if (size <= 0) 0 else rawIndex.coerceIn(0, size - 1)

/**
 * 判断媒体库等两级浏览视图是否为前推钻取切换。
 */
fun isDrillForwardTransition(fromOpen: Boolean, toOpen: Boolean): Boolean =
    !fromOpen && toOpen

/** Empty option lists and disabled controls must not open an unusable menu. */
fun canOpenDropdown(options: List<*>, enabled: Boolean): Boolean =
    enabled && options.isNotEmpty()
