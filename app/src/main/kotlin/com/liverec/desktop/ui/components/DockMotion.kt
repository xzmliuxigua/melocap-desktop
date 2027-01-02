package com.liverec.desktop.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.liverec.desktop.ui.theme.AppleColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow

/**
 * 全局 macOS Dock 丝滑波浪放大与流体弹簧交互引擎：
 * - 连续余弦波峰（Raised-Cosine Kernel）：按光标到各控件中心的距离实时分配 0..1 邻近权重，
 *   让目标项与相邻项形成自然连贯的波浪放大，消除生硬的 0/1 瞬跳；
 * - 单弹簧 GPU 零重组驱动：悬停波浪与按压压缩各自独立运行单级弹簧并在绘制层合乘，
 *   鼠标扫过导航栏或工具条时零二次滞后、零 Compose 重组、静止期零后台帧循环；
 * - 非侵入监听：容器通过 PointerEventPass.Initial 只读采样指针位置，绝不吞噬点击、滚轮与无边框拖拽；
 * - 自动遵守系统「减弱动效」、窗口缩放/拖拽冻结与失焦复位护栏。
 */
enum class DockAxis {
    Vertical,
    Horizontal,
}

@Stable
data class DockPreset(
    val axis: DockAxis,
    val radiusDp: Dp,
    val maxScale: Float,
    val iconBoostScale: Float = 1f,
    val maxLiftDp: Dp = 0.dp,
    val pressedScale: Float = 0.955f,
    val transformOrigin: TransformOrigin = TransformOrigin.Center,
    val shapingExponent: Float = 1.15f,
    val crossSlackDp: Dp = 6.dp,
) {
    companion object {
        /** 左侧导航栏（展开态 216dp）：整行克制微抬防选中胶囊膨胀，内部图标轻盈波浪绽放。 */
        val SidebarExpanded = DockPreset(
            axis = DockAxis.Vertical,
            radiusDp = 96.dp,
            maxScale = 1.016f,
            iconBoostScale = 1.10f,
            maxLiftDp = 0.8.dp,
            pressedScale = 0.98f,
            transformOrigin = TransformOrigin(0.18f, 0.5f),
            shapingExponent = 1.15f,
            crossSlackDp = 12.dp,
        )

        /** 左侧导航栏（收起态 70dp 图标轨）：纯正 macOS Dock 图标波浪放大。 */
        val SidebarCollapsed = DockPreset(
            axis = DockAxis.Vertical,
            radiusDp = 92.dp,
            maxScale = 1.11f,
            iconBoostScale = 1.14f,
            maxLiftDp = 0.dp,
            pressedScale = 0.94f,
            transformOrigin = TransformOrigin.Center,
            shapingExponent = 1.10f,
            crossSlackDp = 14.dp,
        )

        /** 播放器底部悬浮胶囊（上沿无裁切）：贴近苹果底部 Dock 向上浮起放大。 */
        val FloatingBottomBar = DockPreset(
            axis = DockAxis.Horizontal,
            radiusDp = 96.dp,
            maxScale = 1.24f,
            iconBoostScale = 1f,
            maxLiftDp = (-3.5).dp,
            pressedScale = 0.93f,
            transformOrigin = TransformOrigin(0.5f, 0.85f),
            shapingExponent = 1.12f,
            crossSlackDp = 12.dp,
        )

        /** 播放器顶部悬浮胶囊。 */
        val FloatingTopBar = DockPreset(
            axis = DockAxis.Horizontal,
            radiusDp = 88.dp,
            maxScale = 1.18f,
            iconBoostScale = 1f,
            maxLiftDp = 1.5.dp,
            pressedScale = 0.94f,
            transformOrigin = TransformOrigin(0.5f, 0.25f),
            shapingExponent = 1.15f,
            crossSlackDp = 12.dp,
        )

        /** 设置顶栏 / 检视标签条 / 抽屉页签条。 */
        val TabStrip = DockPreset(
            axis = DockAxis.Horizontal,
            radiusDp = 112.dp,
            maxScale = 1.055f,
            iconBoostScale = 1.08f,
            maxLiftDp = (-1.0).dp,
            pressedScale = 0.965f,
            transformOrigin = TransformOrigin.Center,
            shapingExponent = 1.18f,
            crossSlackDp = 8.dp,
        )

        /** 监控/媒体库筛选胶囊条、批量操作条（兼容多行 FlowRow 跨行隔离）。 */
        val FilterBar = DockPreset(
            axis = DockAxis.Horizontal,
            radiusDp = 108.dp,
            maxScale = 1.06f,
            iconBoostScale = 1.08f,
            maxLiftDp = (-1.4).dp,
            pressedScale = 0.96f,
            transformOrigin = TransformOrigin.Center,
            shapingExponent = 1.18f,
            crossSlackDp = 4.dp,
        )

        /** 紧凑工具栏（时间线、多屏布局、顶栏操作组、窗口控制按钮、视图切换器）。 */
        val CompactToolbar = DockPreset(
            axis = DockAxis.Horizontal,
            radiusDp = 78.dp,
            maxScale = 1.16f,
            iconBoostScale = 1f,
            maxLiftDp = (-1.2).dp,
            pressedScale = 0.94f,
            transformOrigin = TransformOrigin.Center,
            shapingExponent = 1.15f,
            crossSlackDp = 8.dp,
        )
    }
}

/**
 * 纯函数连续余弦波峰计算（C¹ 连续，无尖点跳变，非法参数安全归零）。
 */
internal fun computeDockInfluence(
    pointerAxisPx: Float,
    itemCenterAxisPx: Float,
    radiusPx: Float,
    shapingExponent: Float = 1.15f,
): Float {
    if (!pointerAxisPx.isFinite() || !itemCenterAxisPx.isFinite() || !radiusPx.isFinite() || radiusPx <= 0f) {
        return 0f
    }
    val dist = abs(pointerAxisPx - itemCenterAxisPx)
    if (dist >= radiusPx) return 0f
    val t = (dist / radiusPx).coerceIn(0f, 1f)
    val bell = 0.5f * (1f + cos(PI.toFloat() * t))
    return if (shapingExponent == 1f) bell else bell.pow(shapingExponent)
}

/**
 * 交叉轴柔和门控：单行/单列内部保持满分 1.0，多行 FlowRow 折行时自动隔离非当前行，避免跨行误放大。
 */
internal fun computeDockCrossAttenuation(
    pointerCrossPx: Float,
    itemCenterCrossPx: Float,
    itemCrossSpanPx: Float,
    slackPx: Float,
): Float {
    if (!pointerCrossPx.isFinite() || !itemCenterCrossPx.isFinite() || !itemCrossSpanPx.isFinite()) {
        return 0f
    }
    val halfSpan = max(itemCrossSpanPx * 0.5f, 10f)
    val dist = abs(pointerCrossPx - itemCenterCrossPx)
    if (dist <= halfSpan) return 1f
    val effectiveSlack = slackPx.coerceAtLeast(1f)
    if (dist >= halfSpan + effectiveSlack) return 0f
    val t = ((dist - halfSpan) / effectiveSlack).coerceIn(0f, 1f)
    return 0.5f * (1f + cos(PI.toFloat() * t))
}

/**
 * 计算合成缩放倍率：悬停波浪放大与按压回弹自然衔接，禁用或减弱动效时回退 1f。
 */
internal fun resolveDockScale(
    influence: Float,
    maxScale: Float,
    isPressed: Boolean,
    pressedScale: Float,
    enabled: Boolean,
    motionAllowed: Boolean,
): Float {
    if (!enabled || !motionAllowed) return 1f
    val clampedInfluence = influence.coerceIn(0f, 1f)
    val hoverScale = 1f + (maxScale - 1f) * clampedInfluence
    return if (isPressed) hoverScale * pressedScale else hoverScale
}

@Stable
internal class DockRegisteredItem(
    val key: Any,
) {
    var rootRect by mutableStateOf(Rect.Zero)
}

@Stable
class DockContainerState internal constructor(
    initialPreset: DockPreset,
) {
    var preset by mutableStateOf(initialPreset)
        internal set

    internal var containerOriginInRoot by mutableStateOf(Offset.Zero)
    internal var pointerInRoot by mutableStateOf<Offset?>(null)
    internal val items = mutableStateMapOf<Any, DockRegisteredItem>()

    internal fun registerItem(key: Any): DockRegisteredItem =
        items.getOrPut(key) { DockRegisteredItem(key) }

    internal fun unregisterItem(key: Any) {
        items.remove(key)
    }

    internal fun updatePointerLocal(localOffset: Offset?) {
        pointerInRoot = localOffset?.let { containerOriginInRoot + it }
    }

    internal fun clearPointer() {
        pointerInRoot = null
    }

    internal fun influenceFor(
        item: DockRegisteredItem,
        radiusPx: Float,
        crossSlackPx: Float,
    ): Float {
        val ptr = pointerInRoot ?: return 0f
        val rect = item.rootRect
        if (rect.width <= 0.5f || rect.height <= 0.5f) return 0f
        val center = rect.center
        return when (preset.axis) {
            DockAxis.Vertical -> {
                val cross = computeDockCrossAttenuation(
                    pointerCrossPx = ptr.x,
                    itemCenterCrossPx = center.x,
                    itemCrossSpanPx = rect.width,
                    slackPx = crossSlackPx,
                )
                if (cross <= 0.001f) 0f else {
                    computeDockInfluence(ptr.y, center.y, radiusPx, preset.shapingExponent) * cross
                }
            }
            DockAxis.Horizontal -> {
                val cross = computeDockCrossAttenuation(
                    pointerCrossPx = ptr.y,
                    itemCenterCrossPx = center.y,
                    itemCrossSpanPx = rect.height,
                    slackPx = crossSlackPx,
                )
                if (cross <= 0.001f) 0f else {
                    computeDockInfluence(ptr.x, center.x, radiusPx, preset.shapingExponent) * cross
                }
            }
        }
    }

    /** 查找当前直接命中的子项（用于驱动液态跟手柔光底片）。 */
    internal fun findHoveredItemLocalRect(): Pair<Any, Rect>? {
        val ptr = pointerInRoot ?: return null
        val origin = containerOriginInRoot
        var bestKey: Any? = null
        var bestRect: Rect? = null
        var bestDist = Float.MAX_VALUE
        for ((key, entry) in items) {
            val r = entry.rootRect
            if (r.width <= 0.5f || r.height <= 0.5f) continue
            if (ptr.x >= r.left - 2f && ptr.x <= r.right + 2f && ptr.y >= r.top - 2f && ptr.y <= r.bottom + 2f) {
                val c = r.center
                val dist = abs(ptr.x - c.x) + abs(ptr.y - c.y)
                if (dist < bestDist) {
                    bestDist = dist
                    bestKey = key
                    bestRect = Rect(
                        left = r.left - origin.x,
                        top = r.top - origin.y,
                        right = r.right - origin.x,
                        bottom = r.bottom - origin.y,
                    )
                }
            }
        }
        return if (bestKey != null && bestRect != null) bestKey to bestRect else null
    }
}

/** 当前容器作用域内的 Dock 状态，子控件会自动感知并无缝汇入邻近波浪。 */
val LocalDockContainerState = compositionLocalOf<DockContainerState?> { null }

/** 当前 Dock 项内部共享的实时波浪强度（只读 State，绘制期读取零重组），供内部图标做二段绽放。 */
internal val LocalDockItemInfluence = compositionLocalOf<State<Float>?> { null }

/** 当前 Dock 项内部共享的图标额外放大倍率上限。 */
internal val LocalDockItemIconBoost = compositionLocalOf { 1f }

@Composable
fun rememberDockContainerState(preset: DockPreset): DockContainerState {
    val state = remember { DockContainerState(preset) }
    state.preset = preset
    return state
}

/**
 * 将一组离散按钮/页签/导航项包裹为 macOS Dock 波浪感应容器。
 * 仅通过 PointerEventPass.Initial 只读跟踪指针，不拦截子控件点击或外层窗口拖动。
 */
@Composable
fun DockScope(
    preset: DockPreset,
    state: DockContainerState = rememberDockContainerState(preset),
    content: @Composable (DockContainerState) -> Unit,
) {
    val hasRealWindow = LocalWindowDragScope.current != null
    val windowFocused = !hasRealWindow || LocalWindowInfo.current.isWindowFocused
    val isResizing = LocalIsWindowResizing.current
    val isDragging = LocalIsWindowDragging.current
    val motionAllowed = rememberRecordingPulseAllowed()
    LaunchedEffect(windowFocused, isResizing, isDragging, motionAllowed) {
        if (!windowFocused || isResizing || isDragging || !motionAllowed) {
            state.clearPointer()
        }
    }
    CompositionLocalProvider(LocalDockContainerState provides state) {
        content(state)
    }
}

/**
 * 挂在 Dock 容器节点上的只读光标跟踪修饰符（与 [DockScope] 配套使用）。
 */
fun Modifier.dockPointerTrack(
    state: DockContainerState,
    enabled: Boolean = true,
): Modifier = composed {
    val hasRealWindow = LocalWindowDragScope.current != null
    val windowFocused = !hasRealWindow || LocalWindowInfo.current.isWindowFocused
    val isResizing = LocalIsWindowResizing.current
    val isDragging = LocalIsWindowDragging.current
    val motionAllowed = rememberRecordingPulseAllowed()
    val active = enabled && motionAllowed && !isResizing && !isDragging && windowFocused

    this
        .onGloballyPositioned { coords ->
            if (coords.isAttached) {
                state.containerOriginInRoot = coords.positionInRoot()
            }
        }
        .pointerInput(state, active) {
            if (!active) {
                state.clearPointer()
                return@pointerInput
            }
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    when (event.type) {
                        PointerEventType.Enter, PointerEventType.Move -> {
                            val pos = event.changes.firstOrNull()?.position
                            state.updatePointerLocal(pos)
                        }
                        PointerEventType.Exit -> {
                            state.clearPointer()
                        }
                    }
                }
            }
        }
}

/**
 * 连续液态玻璃近距追光（Fluent Reveal / Apple Liquid Glass）：
 * - 彻底取消整格实心铺灰胶囊，改为追踪实时光标坐标的柔和局部径向光斑 + 邻近边框高光；
 * - 光标移过某一项的边缘时，相邻项靠近鼠标的那一段边框也会柔和受光，像光线洒在磨砂玻璃上一样连贯自然。
 */
fun Modifier.drawDockHoverPill(
    state: DockContainerState,
    cornerRadius: Dp = 9.dp,
    fillColor: Color? = null,
    strokeColor: Color? = null,
    suppressedKey: Any? = null,
    suppressedAlphaMultiplier: Float = 0.42f,
    insetHorizontal: Dp = 0.dp,
    insetVertical: Dp = 0.dp,
): Modifier = composed {
    val isDark = AppleColors.isDark
    val accent = AppleColors.Accent
    val isResizing = LocalIsWindowResizing.current
    val motionAllowed = rememberRecordingPulseAllowed()
    val resolvedFill = fillColor ?: if (isDark) {
        lerp(Color.White, accent, 0.22f).copy(alpha = 0.135f)
    } else {
        lerp(Color(0xFF334155), accent, 0.56f).copy(alpha = 0.082f)
    }
    val resolvedStroke = strokeColor ?: if (isDark) {
        lerp(Color.White, accent, 0.36f).copy(alpha = 0.52f)
    } else {
        lerp(Color(0xFF475569), accent, 0.58f).copy(alpha = 0.38f)
    }

    val lightX = remember { Animatable(0f) }
    val lightY = remember { Animatable(0f) }
    val lightAlpha = remember { Animatable(0f) }
    var initialized by remember { mutableStateOf(false) }

    val suppressedState = remember { mutableStateOf(suppressedKey) }
    suppressedState.value = suppressedKey

    LaunchedEffect(state, isResizing, motionAllowed) {
        if (isResizing) {
            lightAlpha.snapTo(0f)
            return@LaunchedEffect
        }
        var alphaJob: Job? = null
        var posJob: Job? = null
        var lastTargetAlpha = 0f
        snapshotFlow {
            val ptr = state.pointerInRoot
            val localPtr = ptr?.let { it - state.containerOriginInRoot }
            localPtr to state.findHoveredItemLocalRect()?.first
        }.collect { (localPtr, hoveredKey) ->
            if (localPtr == null || !localPtr.x.isFinite() || !localPtr.y.isFinite()) {
                lastTargetAlpha = 0f
                alphaJob?.cancel()
                alphaJob = launch {
                    if (motionAllowed) {
                        lightAlpha.animateTo(0f, tween(200, easing = AppMotion.EaseOutFluid))
                    } else {
                        lightAlpha.snapTo(0f)
                    }
                }
            } else {
                val suppressedNow = suppressedState.value
                val targetAlpha = when {
                    suppressedNow != null && suppressedNow == hoveredKey ->
                        suppressedAlphaMultiplier.coerceIn(0.28f, 0.72f)
                    hoveredKey == null && lastTargetAlpha > 0f ->
                        // 光标划过相邻项之间的几像素缝隙时沿用上次亮度，避免在选中项边缘瞬间闪跳
                        lastTargetAlpha
                    else -> 1f
                }
                val wasHidden = !initialized || lightAlpha.value < 0.02f
                val alphaChanged = kotlin.math.abs(targetAlpha - lastTargetAlpha) > 0.001f
                lastTargetAlpha = targetAlpha
                if (wasHidden || !motionAllowed) {
                    initialized = true
                    posJob?.cancel()
                    lightX.snapTo(localPtr.x)
                    lightY.snapTo(localPtr.y)
                    alphaJob?.cancel()
                    alphaJob = launch {
                        if (motionAllowed) {
                            lightAlpha.animateTo(targetAlpha, CursorRevealEnterSpring)
                        } else {
                            lightAlpha.snapTo(targetAlpha)
                        }
                    }
                } else {
                    posJob?.cancel()
                    posJob = launch {
                        launch { lightX.animateTo(localPtr.x, AppMotion.DockHoverPillSpring) }
                        launch { lightY.animateTo(localPtr.y, AppMotion.DockHoverPillSpring) }
                    }
                    if (alphaChanged) {
                        alphaJob?.cancel()
                        alphaJob = launch {
                            lightAlpha.animateTo(targetAlpha, tween(140, easing = AppMotion.EaseOutFluid))
                        }
                    }
                }
            }
        }
    }

    this.drawWithCache {
        val spotRadius = (if (isDark) 82.dp else 76.dp).toPx()
        val rimRadius = (if (isDark) 96.dp else 90.dp).toPx()
        val insetH = insetHorizontal.toPx()
        val insetV = insetVertical.toPx()
        val cornerPx = cornerRadius.toPx()
        val borderStrokePx = 0.95.dp.toPx()
        val borderInset = borderStrokePx * 0.5f
        val innerCorner = (cornerPx - borderInset).coerceAtLeast(0f)
        val rr = CornerRadius(cornerPx, cornerPx)
        val innerRr = CornerRadius(innerCorner, innerCorner)
        val strokePeakColor = if (isDark) Color.White else lerp(Color.White, resolvedStroke, 0.54f)
        val strokePeakAlpha = (resolvedStroke.alpha * 1.1f).coerceAtMost(0.9f)
        val strokeStyle = Stroke(width = borderStrokePx)
        val reachLimitSq = (rimRadius + 4.dp.toPx()).let { it * it }

        onDrawBehind {
            val alpha = lightAlpha.value
            if (alpha <= 0.004f) return@onDrawBehind
            val origin = state.containerOriginInRoot
            val center = Offset(lightX.value, lightY.value)

            val fillBrush = Brush.radialGradient(
                0.00f to resolvedFill.copy(alpha = resolvedFill.alpha * alpha),
                0.48f to resolvedFill.copy(alpha = resolvedFill.alpha * 0.36f * alpha),
                1.00f to Color.Transparent,
                center = center,
                radius = spotRadius,
            )
            val strokeBrush = Brush.radialGradient(
                0.00f to strokePeakColor.copy(alpha = strokePeakAlpha * alpha),
                0.38f to resolvedStroke.copy(alpha = resolvedStroke.alpha * alpha),
                0.72f to resolvedStroke.copy(alpha = resolvedStroke.alpha * 0.34f * alpha),
                1.00f to Color.Transparent,
                center = center,
                radius = rimRadius,
            )

            for ((_, entry) in state.items) {
                val r = entry.rootRect
                if (r.width <= 0.5f || r.height <= 0.5f) continue
                val lx = r.left - origin.x + insetH
                val ly = r.top - origin.y + insetV
                val lw = (r.width - insetH * 2f).coerceAtLeast(0f)
                val lh = (r.height - insetV * 2f).coerceAtLeast(0f)
                if (lw <= 1f || lh <= 1f) continue
                // 快速剔除远离光斑半径的子项，仅对鼠标附近的项与相邻边绘制局部玻璃受光
                val nearX = center.x.coerceIn(lx, lx + lw)
                val nearY = center.y.coerceIn(ly, ly + lh)
                val dx = center.x - nearX
                val dy = center.y - nearY
                if (dx * dx + dy * dy > reachLimitSq) continue

                drawRoundRect(
                    brush = fillBrush,
                    topLeft = Offset(lx, ly),
                    size = Size(lw, lh),
                    cornerRadius = rr,
                )
                drawRoundRect(
                    brush = strokeBrush,
                    topLeft = Offset(lx + borderInset, ly + borderInset),
                    size = Size((lw - borderStrokePx).coerceAtLeast(1f), (lh - borderStrokePx).coerceAtLeast(1f)),
                    cornerRadius = innerRr,
                    style = strokeStyle,
                )
            }
        }
    }
}

/**
 * 内部图标二段放大修饰符：在 [DockItemWrapper] 内调用，
 * 让图标比文字底片更有灵动弹性，还原 macOS Dock 图标跃动感，且全程 GPU 零重组。
 */
fun Modifier.dockIconBloom(
    extraMaxScale: Float? = null,
    enabled: Boolean = true,
): Modifier = composed {
    val influenceState = LocalDockItemInfluence.current
    val defaultBoost = LocalDockItemIconBoost.current
    val motionAllowed = rememberRecordingPulseAllowed()
    val isResizing = LocalIsWindowResizing.current
    val targetBoost = extraMaxScale ?: defaultBoost
    if (influenceState == null || !enabled || !motionAllowed || isResizing || targetBoost <= 1.001f) {
        this
    } else {
        this.graphicsLayer {
            val inf = influenceState.value.coerceIn(0f, 1f)
            if (inf > 0.001f) {
                val s = 1f + (targetBoost - 1f) * inf
                scaleX = s
                scaleY = s
            }
        }
    }
}

/**
 * 为显式接入 Dock 波浪的容器项提供内部 [LocalDockItemInfluence]（让子图标可叠加二段放大），
 * 同时阻断内层按钮重复加入父级 Dock 容器以防双倍缩放。
 */
@Composable
fun DockItemWrapper(
    itemKey: Any,
    interactionSource: InteractionSource,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    scaleCap: Float? = null,
    iconBoostCap: Float? = null,
    liftDpOverride: Dp? = null,
    pressScaleOverride: Float? = null,
    originOverride: TransformOrigin? = null,
    content: @Composable (Modifier) -> Unit,
) {
    val container = LocalDockContainerState.current
    val motionAllowed = rememberRecordingPulseAllowed()
    val isResizing = LocalIsWindowResizing.current
    val isDragging = LocalIsWindowDragging.current
    val effectiveMotion = enabled && motionAllowed && !isResizing && !isDragging

    val density = LocalDensity.current
    val hoveredState = interactionSource.collectIsHoveredAsState()
    val pressedState = interactionSource.collectIsPressedAsState()

    val influenceAnim = remember { Animatable(0f) }

    val registered = remember(container, itemKey) {
        container?.registerItem(itemKey)
    }
    if (container != null) {
        DisposableEffect(container, itemKey) {
            onDispose { container.unregisterItem(itemKey) }
        }
    }

    val preset = container?.preset
    val maxScale = when {
        scaleCap != null -> scaleCap
        preset != null -> preset.maxScale
        else -> 1.045f
    }
    val iconBoost = when {
        iconBoostCap != null -> iconBoostCap
        preset != null -> preset.iconBoostScale
        else -> 1.08f
    }
    val liftDp = liftDpOverride ?: preset?.maxLiftDp ?: 0.dp
    val pressScale = pressScaleOverride ?: preset?.pressedScale ?: 0.96f
    val origin = originOverride ?: preset?.transformOrigin ?: TransformOrigin.Center

    val pressFactorState = animateFloatAsState(
        targetValue = if (effectiveMotion && pressedState.value) pressScale else 1f,
        animationSpec = AppMotion.FluidPressSpring,
        label = "dock_item_press",
    )

    // 单弹簧零重组驱动：显式取消前一次动画协程，高刷鼠标快速扫过零协程堆积。
    LaunchedEffect(container, registered, effectiveMotion, density) {
        if (!effectiveMotion) {
            influenceAnim.snapTo(0f)
            return@LaunchedEffect
        }
        var animJob: Job? = null
        var lastSent = -1f
        val flow = if (container != null && registered != null) {
            snapshotFlow {
                val radiusPx = with(density) { container.preset.radiusDp.toPx() }
                val slackPx = with(density) { container.preset.crossSlackDp.toPx() }
                val wave = container.influenceFor(registered, radiusPx, slackPx)
                if (hoveredState.value) max(wave, 0.92f) else wave
            }
        } else {
            snapshotFlow { if (hoveredState.value) 1f else 0f }
        }
        flow.collect { targetInf ->
            if (abs(targetInf - lastSent) < 0.002f && targetInf > 0.002f && targetInf < 0.998f) return@collect
            lastSent = targetInf
            val spec: AnimationSpec<Float> = if (targetInf >= influenceAnim.value) {
                AppMotion.DockScaleSpring
            } else {
                AppMotion.DockSettleSpring
            }
            animJob?.cancel()
            animJob = launch {
                influenceAnim.animateTo(targetInf, spec)
            }
        }
    }

    val axis = preset?.axis ?: DockAxis.Horizontal
    val itemModifier = modifier
        .then(
            if (registered != null) {
                Modifier.onGloballyPositioned { coords ->
                    if (coords.isAttached) {
                        val pos = coords.positionInRoot()
                        val next = Rect(
                            pos.x,
                            pos.y,
                            pos.x + coords.size.width.toFloat(),
                            pos.y + coords.size.height.toFloat(),
                        )
                        if (abs(registered.rootRect.left - next.left) > 0.5f ||
                            abs(registered.rootRect.top - next.top) > 0.5f ||
                            abs(registered.rootRect.width - next.width) > 0.5f ||
                            abs(registered.rootRect.height - next.height) > 0.5f
                        ) {
                            registered.rootRect = next
                        }
                    }
                }
            } else {
                Modifier
            },
        )
        .layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) {
                val z = if (effectiveMotion) influenceAnim.value * 4f else 0f
                placeable.placeRelative(0, 0, zIndex = z)
            }
        }
        .graphicsLayer {
            if (!effectiveMotion) return@graphicsLayer
            val inf = influenceAnim.value.coerceIn(0f, 1f)
            val pFactor = pressFactorState.value
            val s = (1f + (maxScale - 1f) * inf) * pFactor
            if (abs(s - 1f) > 0.0004f || inf > 0.001f) {
                transformOrigin = origin
                scaleX = s
                scaleY = s
                val pressDamp = if (pFactor < 0.995f) 0.35f else 1f
                val liftPx = liftDp.toPx() * inf * pressDamp
                if (abs(liftPx) > 0.02f) {
                    if (axis == DockAxis.Vertical) {
                        translationX = liftPx
                    } else {
                        translationY = liftPx
                    }
                }
            }
        }

    // 向子级透出当前项的波浪状态供图标二段绽放，同时清空 LocalDockContainerState 防止嵌套按钮重复注册放大。
    CompositionLocalProvider(
        LocalDockContainerState provides null,
        LocalDockItemInfluence provides influenceAnim.asState(),
        LocalDockItemIconBoost provides iconBoost,
    ) {
        content(itemModifier)
    }
}

/**
 * 全软件统一的苹果丝滑弹簧交互修饰符：
 * - 若位于 [DockScope] 内且 [joinDock] 为 true，自动汇入连续光标波浪放大，与相邻按钮形成 macOS Dock 涟漪；
 * - 若独立使用（表单按钮、弹窗按钮、筛选胶囊、列表行等），走零 snapshotFlow 的轻量快速路径，
 *   提供柔顺的悬停弹性微放大 + 按下回弹压缩；
 * - 全程在绘制层 graphicsLayer 内运行，单级弹簧零二次滞后、静止零消耗。
 */
fun Modifier.desktopFluidScale(
    interactionSource: InteractionSource,
    enabled: Boolean = true,
    hoverScale: Float = 1.04f,
    pressScale: Float = 0.965f,
    liftDp: Dp = 0.dp,
    joinDock: Boolean = true,
    dockScaleCap: Float? = null,
    dockOrigin: TransformOrigin? = null,
): Modifier = composed {
    val container = if (joinDock) LocalDockContainerState.current else null
    val motionAllowed = rememberRecordingPulseAllowed()
    val isResizing = LocalIsWindowResizing.current
    val isDragging = LocalIsWindowDragging.current
    val effectiveMotion = enabled && motionAllowed && !isResizing && !isDragging

    val hoveredState = interactionSource.collectIsHoveredAsState()
    val pressedState = interactionSource.collectIsPressedAsState()

    val pressFactorState = animateFloatAsState(
        targetValue = if (effectiveMotion && pressedState.value) pressScale else 1f,
        animationSpec = AppMotion.FluidPressSpring,
        label = "fluid_press_factor",
    )

    // 轻量快速路径：不处于 DockScope 内的独立控件免除 snapshotFlow 与坐标注册开销。
    if (container == null) {
        val hoverFactorState = animateFloatAsState(
            targetValue = if (effectiveMotion && hoveredState.value) 1f else 0f,
            animationSpec = if (hoveredState.value) AppMotion.FluidHoverSpring else AppMotion.DockSettleSpring,
            label = "fluid_hover_factor",
        )
        val origin = dockOrigin ?: TransformOrigin.Center
        return@composed this.graphicsLayer {
            if (!effectiveMotion) return@graphicsLayer
            val inf = hoverFactorState.value.coerceIn(0f, 1f)
            val pFactor = pressFactorState.value
            val s = (1f + (hoverScale - 1f) * inf) * pFactor
            if (abs(s - 1f) > 0.0004f || inf > 0.001f) {
                transformOrigin = origin
                scaleX = s
                scaleY = s
                val pressDamp = if (pFactor < 0.995f) 0.35f else 1f
                val liftPx = liftDp.toPx() * inf * pressDamp
                if (abs(liftPx) > 0.02f) {
                    translationY = liftPx
                }
            }
        }
    }

    val density = LocalDensity.current
    val itemKey = remember { Any() }
    val registered = remember(container, itemKey) {
        container.registerItem(itemKey)
    }
    DisposableEffect(container, itemKey) {
        onDispose { container.unregisterItem(itemKey) }
    }

    val preset = container.preset
    val resolvedHoverScale = if (dockScaleCap != null) {
        dockScaleCap
    } else {
        minOf(preset.maxScale, hoverScale.coerceAtLeast(1.06f))
    }
    val resolvedLiftDp = if (liftDp == 0.dp) preset.maxLiftDp else liftDp
    val resolvedOrigin = dockOrigin ?: preset.transformOrigin
    val axis = preset.axis

    val influenceAnim = remember { Animatable(0f) }

    LaunchedEffect(container, registered, effectiveMotion, density) {
        if (!effectiveMotion) {
            influenceAnim.snapTo(0f)
            return@LaunchedEffect
        }
        var animJob: Job? = null
        var lastSent = -1f
        snapshotFlow {
            val radiusPx = with(density) { container.preset.radiusDp.toPx() }
            val slackPx = with(density) { container.preset.crossSlackDp.toPx() }
            val wave = container.influenceFor(registered, radiusPx, slackPx)
            if (hoveredState.value) max(wave, 0.92f) else wave
        }.collect { target ->
            if (abs(target - lastSent) < 0.002f && target > 0.002f && target < 0.998f) return@collect
            lastSent = target
            val spec = if (target >= influenceAnim.value) AppMotion.FluidHoverSpring else AppMotion.DockSettleSpring
            animJob?.cancel()
            animJob = launch { influenceAnim.animateTo(target, spec) }
        }
    }

    this
        .onGloballyPositioned { coords ->
            if (coords.isAttached) {
                val pos = coords.positionInRoot()
                val next = Rect(
                    pos.x,
                    pos.y,
                    pos.x + coords.size.width.toFloat(),
                    pos.y + coords.size.height.toFloat(),
                )
                if (abs(registered.rootRect.left - next.left) > 0.5f ||
                    abs(registered.rootRect.top - next.top) > 0.5f ||
                    abs(registered.rootRect.width - next.width) > 0.5f ||
                    abs(registered.rootRect.height - next.height) > 0.5f
                ) {
                    registered.rootRect = next
                }
            }
        }
        .layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) {
                val z = if (effectiveMotion) influenceAnim.value * 4f else 0f
                placeable.placeRelative(0, 0, zIndex = z)
            }
        }
        .graphicsLayer {
            if (!effectiveMotion) return@graphicsLayer
            val inf = influenceAnim.value.coerceIn(0f, 1f)
            val pFactor = pressFactorState.value
            val s = (1f + (resolvedHoverScale - 1f) * inf) * pFactor
            if (abs(s - 1f) > 0.0004f || inf > 0.001f) {
                transformOrigin = resolvedOrigin
                scaleX = s
                scaleY = s
                val pressDamp = if (pFactor < 0.995f) 0.35f else 1f
                val liftPx = resolvedLiftDp.toPx() * inf * pressDamp
                if (abs(liftPx) > 0.02f) {
                    if (axis == DockAxis.Vertical) {
                        translationX = liftPx
                    } else {
                        translationY = liftPx
                    }
                }
            }
        }
}
