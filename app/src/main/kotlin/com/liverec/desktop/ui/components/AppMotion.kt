package com.liverec.desktop.ui.components

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.sun.jna.Function
import com.sun.jna.NativeLibrary
import com.sun.jna.Platform
import com.sun.jna.ptr.IntByReference

/**
 * 桌面端动效规范中心：
 * - 统一采用高曲率流体减速贝塞尔曲线（EaseOutFluid / EaseDrawer）与柔顺弹簧，
 *   消除机械线性感，赋予页面切换、钻取层级、弹窗浮现与控件反馈丝滑连贯的物理曲线感；
 * - 全部基于事件状态触发有限插值，空闲期零无限渲染循环。
 */
object AppMotion {
    const val QuickDurationMs = 140
    const val PageEnterMs = 210
    const val PageExitMs = 90
    const val TabEnterMs = 190
    const val TabExitMs = 85
    const val DrillEnterMs = 220
    const val DrillExitMs = 130
    const val ModalFadeMs = 190
    const val ThemeRevealDurationMs = 500
    const val ThemeReducedFadeMs = 200

    /** 流体强减速曲线（Emil Kowalski / Apple UI 黄金曲线）：起势利落、尾段修长柔润。 */
    val EaseOutFluid: Easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

    /** 雕塑感 S 型缓动曲线：适合平面内平滑推拉与形态过渡。 */
    val EaseInOutFluid: Easing = CubicBezierEasing(0.77f, 0f, 0.175f, 1f)

    /** iOS / macOS 抽屉与层级推拉曲线：极具张力的弧度起势与绒面减速落地。 */
    val EaseDrawer: Easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

    /** 主题光学扩散/收拢缓动：柔和舒展起势、顺滑线性穿越主视野、安静绒面收尾，消除闪切突兀感。 */
    val ThemeRevealEasing: Easing = CubicBezierEasing(0.32f, 0.08f, 0.22f, 1f)

    fun <T> quickTween(durationMs: Int = 120): TweenSpec<T> =
        tween(durationMillis = durationMs, easing = EaseOutFluid)

    fun <T> quickExitTween(durationMs: Int = 90): TweenSpec<T> =
        tween(durationMillis = durationMs, easing = EaseOutFluid)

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
     * 主工作区页面切换：与左侧滑块垂直方向联动；快退 + 错峰顺滑微移进入，禁用整页缩放以保字体锐利。
     */
    fun pageTransitionSpec(direction: Int = 1): ContentTransform {
        val sign = if (direction >= 0) 1 else -1
        return (fadeIn(tween(PageEnterMs - 30, delayMillis = 30, easing = EaseOutFluid)) +
            slideInVertically(tween(PageEnterMs, delayMillis = 15, easing = EaseOutFluid)) { 12 * sign }) togetherWith
            (fadeOut(tween(PageExitMs, easing = EaseOutFluid)) +
                slideOutVertically(tween(PageExitMs + 20, easing = EaseOutFluid)) { -6 * sign })
    }

    /**
     * 页内标签切换：轻快错峰淡入与微距方向滑入，零整页缩放抖动。
     */
    fun tabFadeSpec(direction: Int = 0): ContentTransform {
        if (direction == 0) {
            return fadeIn(tween(165, delayMillis = 25, easing = EaseOutFluid)) togetherWith
                fadeOut(tween(TabExitMs, easing = EaseOutFluid))
        }
        val sign = if (direction > 0) 1 else -1
        return (fadeIn(tween(165, delayMillis = 25, easing = EaseOutFluid)) +
            slideInHorizontally(tween(TabEnterMs, delayMillis = 15, easing = EaseOutFluid)) { 14 * sign }) togetherWith
            (fadeOut(tween(TabExitMs, easing = EaseOutFluid)) +
                slideOutHorizontally(tween(TabExitMs + 15, easing = EaseOutFluid)) { -8 * sign })
    }

    /**
     * 两级页面空间推拉钻取（录播媒体库主播→场次、设置/关于→空间用量、剪辑台推拉）：
     * 采用 Apple `EaseDrawer` 弧度曲线平推，去掉整屏缩放避免高分屏小字发虚。
     */
    fun drillTransitionSpec(isForward: Boolean): ContentTransform = if (isForward) {
        (slideInHorizontally(tween(DrillEnterMs, easing = EaseDrawer)) { (it * 0.08f).toInt().coerceIn(24, 48) } +
            fadeIn(tween(195, delayMillis = 20, easing = EaseOutFluid))) togetherWith
            (slideOutHorizontally(tween(DrillExitMs, easing = EaseDrawer)) { -(it * 0.045f).toInt().coerceIn(14, 28) } +
                fadeOut(tween(110, easing = EaseOutFluid)))
    } else {
        (slideInHorizontally(tween(DrillEnterMs, easing = EaseDrawer)) { -(it * 0.045f).toInt().coerceIn(14, 28) } +
            fadeIn(tween(195, delayMillis = 20, easing = EaseOutFluid))) togetherWith
            (slideOutHorizontally(tween(DrillExitMs, easing = EaseDrawer)) { (it * 0.08f).toInt().coerceIn(24, 48) } +
                fadeOut(tween(110, easing = EaseOutFluid)))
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
    val scaleState = animateFloatAsState(
        targetValue = if (enabled && isPressed) targetScale else 1f,
        animationSpec = AppMotion.PressSpring,
        label = "desktop_press_scale",
    )
    // 仅在绘制期读取 State，消除按压/松手动画期间触发整颗按钮子树重组与图层挂卸闪烁
    return this.graphicsLayer {
        val s = scaleState.value
        scaleX = s
        scaleY = s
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

/** 读取 Windows 客户区动效与当前协程动画倍率，统一用于遵守系统「减弱动效」开关。 */
@Composable
fun rememberRecordingPulseAllowed(): Boolean {
    val appScale = rememberCoroutineScope().coroutineContext[MotionDurationScale]
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val systemAllowsAnimation = remember(windowFocused) {
        if (!Platform.isWindows()) true else runCatching {
            val enabled = IntByReference()
            val getParameters = NativeLibrary.getInstance("user32").getFunction("SystemParametersInfoW", Function.ALT_CONVENTION)
            val success = getParameters.invokeInt(arrayOf(0x1042 /* SPI_GETCLIENTAREAANIMATION */, 0, enabled, 0))
            success == 0 || enabled.value != 0
        }.getOrDefault(true)
    }
    return systemAllowsAnimation && (appScale?.scaleFactor ?: 1f) > 0f
}
