package com.liverec.desktop.ui.components

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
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
 * - 统一采用高曲率流体减速贝塞尔曲线（EaseOutFluid / EaseDrawer）与柔顺弹簧，
 *   消除机械线性感，赋予页面切换、钻取层级、弹窗浮现与控件反馈丝滑连贯的物理曲线感；
 * - 全部基于事件状态触发有限插值，空闲期零无限渲染循环。
 */
object AppMotion {
    const val QuickDurationMs = 140
    const val PageEnterMs = 280
    const val PageExitMs = 160
    const val TabEnterMs = 250
    const val TabExitMs = 135
    const val DrillEnterMs = 320
    const val DrillExitMs = 210
    const val ModalFadeMs = 220
    const val ThemeRevealDurationMs = 860
    const val ThemeReducedFadeMs = 220

    /** 流体强减速曲线（Emil Kowalski / Apple UI 黄金曲线）：起势利落、尾段修长柔润。 */
    val EaseOutFluid: Easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

    /** 雕塑感 S 型缓动曲线：适合平面内平滑推拉与形态过渡。 */
    val EaseInOutFluid: Easing = CubicBezierEasing(0.77f, 0f, 0.175f, 1f)

    /** iOS / macOS 抽屉与层级推拉曲线：极具张力的弧度起势与绒面减速落地。 */
    val EaseDrawer: Easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

    /** 主题晨曦破晓 / 暮色收拢扩散缓动：丝滑有机起势 + 悠长绒面减速收尾，适合整窗级创意空间转场。 */
    val ThemeRevealEasing: Easing = CubicBezierEasing(0.42f, 0f, 0.16f, 1f)

    val PressSpring: FiniteAnimationSpec<Float> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessHigh,
    )

    val ControlSpring: FiniteAnimationSpec<Dp> = spring(
        dampingRatio = 0.86f,
        stiffness = 420f,
    )

    val NavIndicatorSpring: FiniteAnimationSpec<Float> = spring(
        dampingRatio = 0.88f,
        stiffness = 460f,
    )

    val ModalScaleSpring: FiniteAnimationSpec<Float> = spring(
        dampingRatio = 0.85f,
        stiffness = 380f,
    )

    val ModalOffsetSpring: FiniteAnimationSpec<Dp> = spring(
        dampingRatio = 0.86f,
        stiffness = 360f,
    )

    val ExpandSpring: FiniteAnimationSpec<IntSize> = spring(
        dampingRatio = 0.88f,
        stiffness = 340f,
    )

    val PlacementSpring: FiniteAnimationSpec<IntOffset> = spring(
        dampingRatio = 0.88f,
        stiffness = 360f,
    )

    val ProgressSpring: FiniteAnimationSpec<Float> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessLow,
    )

    /**
     * 主工作区页面切换：支持按侧边栏上下方向（[direction] >= 0 向下切页上浮，[direction] < 0 向上切页下浮）
     * 配合微景深缩放与高曲率 `EaseOutFluid` 曲线，与左侧滑动选中胶囊形成空间联动。
     */
    fun pageTransitionSpec(direction: Int = 1): ContentTransform {
        val sign = if (direction >= 0) 1 else -1
        return (fadeIn(tween(PageEnterMs, easing = EaseOutFluid)) +
            slideInVertically(tween(PageEnterMs, easing = EaseOutFluid)) { height ->
                val dist = (height * 0.022f).toInt().coerceIn(14, 24)
                dist * sign
            } +
            scaleIn(
                animationSpec = tween(PageEnterMs, easing = EaseOutFluid),
                initialScale = 0.988f,
            )) togetherWith
            (fadeOut(tween(PageExitMs, easing = EaseOutFluid)) +
                slideOutVertically(tween(PageExitMs, easing = EaseOutFluid)) { height ->
                    val dist = (height * 0.014f).toInt().coerceIn(8, 14)
                    -dist * sign
                } +
                scaleOut(
                    animationSpec = tween(PageExitMs, easing = EaseOutFluid),
                    targetScale = 0.992f,
                ))
    }

    /**
     * 页内标签切换：带方向感的微距水平滑入与轻微景深绽放，消除生硬淡切。
     */
    fun tabFadeSpec(direction: Int = 0): ContentTransform {
        if (direction == 0) {
            return (fadeIn(tween(TabEnterMs, easing = EaseOutFluid)) +
                scaleIn(tween(TabEnterMs, easing = EaseOutFluid), initialScale = 0.992f)) togetherWith
                fadeOut(tween(TabExitMs, easing = EaseOutFluid))
        }
        val sign = if (direction > 0) 1 else -1
        return (fadeIn(tween(TabEnterMs, easing = EaseOutFluid)) +
            slideInHorizontally(tween(TabEnterMs, easing = EaseOutFluid)) { width ->
                (width * 0.028f).toInt().coerceIn(16, 28) * sign
            } +
            scaleIn(tween(TabEnterMs, easing = EaseOutFluid), initialScale = 0.992f)) togetherWith
            (fadeOut(tween(TabExitMs, easing = EaseOutFluid)) +
                slideOutHorizontally(tween(TabExitMs, easing = EaseOutFluid)) { width ->
                    -(width * 0.016f).toInt().coerceIn(10, 16) * sign
                })
    }

    /**
     * 两级页面空间推拉钻取（录播媒体库主播→场次、设置/关于→空间用量）：
     * 采用 Apple `EaseDrawer` 弧度曲线 + 景深微缩视差，前推与返回对称呼应。
     */
    fun drillTransitionSpec(isForward: Boolean): ContentTransform = if (isForward) {
        (slideInHorizontally(tween(DrillEnterMs, easing = EaseDrawer)) { (it * 0.14f).toInt().coerceAtLeast(36) } +
            fadeIn(tween(PageEnterMs, easing = EaseOutFluid)) +
            scaleIn(tween(DrillEnterMs, easing = EaseDrawer), initialScale = 0.985f)) togetherWith
            (slideOutHorizontally(tween(DrillExitMs, easing = EaseDrawer)) { -(it * 0.07f).toInt().coerceAtLeast(18) } +
                fadeOut(tween(PageExitMs, easing = EaseOutFluid)) +
                scaleOut(tween(DrillExitMs, easing = EaseDrawer), targetScale = 0.978f))
    } else {
        (slideInHorizontally(tween(DrillEnterMs, easing = EaseDrawer)) { -(it * 0.07f).toInt().coerceAtLeast(18) } +
            fadeIn(tween(PageEnterMs, easing = EaseOutFluid)) +
            scaleIn(tween(DrillEnterMs, easing = EaseDrawer), initialScale = 0.978f)) togetherWith
            (slideOutHorizontally(tween(DrillExitMs, easing = EaseDrawer)) { (it * 0.14f).toInt().coerceAtLeast(36) } +
                fadeOut(tween(PageExitMs, easing = EaseOutFluid)) +
                scaleOut(tween(DrillExitMs, easing = EaseDrawer), targetScale = 0.985f))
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
