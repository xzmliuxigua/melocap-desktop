package com.liverec.desktop.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.areAnyPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import kotlinx.coroutines.delay

/**
 * 全局悬停提示分组协调器（Emil Kowalski 瞬切原则）：
 * - 首次悬停延迟 420ms 防误触；
 * - 上一个提示关闭后 320ms 内移至相邻控件，0ms 立即显示且跳过淡入缩放动画。
 */
internal object TooltipGroupCoordinator {
    const val INITIAL_DELAY_MS = 420L
    const val INSTANT_WINDOW_MS = 320L

    @Volatile
    private var lastClosedAtMillis: Long = 0L

    @Volatile
    internal var clockMillis: () -> Long = { System.currentTimeMillis() }

    fun shouldOpenInstantly(nowMillis: Long = clockMillis()): Boolean {
        val closedAt = lastClosedAtMillis
        return closedAt > 0L && (nowMillis - closedAt) in 0L..INSTANT_WINDOW_MS
    }

    fun delayMillisForOpen(nowMillis: Long = clockMillis()): Long =
        if (shouldOpenInstantly(nowMillis)) 0L else INITIAL_DELAY_MS

    fun markClosed(nowMillis: Long = clockMillis()) {
        lastClosedAtMillis = nowMillis
    }

    internal fun resetForTest() {
        lastClosedAtMillis = 0L
        clockMillis = { System.currentTimeMillis() }
    }
}

private val LocalTooltipChildNotifier = staticCompositionLocalOf<((Boolean) -> Unit)?> { null }

/**
 * 桌面端通用悬浮提示包装器：
 * - 非聚焦轻量 Popup，永不抢焦点、不拦截点击、不破坏子组件无障碍语义；
 * - 统一消费主题浮层语义令牌，彻底告别默认紫灰气泡；
 * - 配合 [TooltipGroupCoordinator] 实现相邻工具栏图标 0ms 瞬切（含逆序滑过竞态保护）；
 * - 支持嵌套父子互斥（子控件触发时自动隐藏父级卡片提示）与四向智能防遮挡定位。
 */
@Composable
fun AppTooltip(
    text: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (text.isBlank()) {
        Box(modifier = modifier) { content() }
        return
    }

    var hovered by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    var openedInstantly by remember { mutableStateOf(false) }
    var activeChildCount by remember { mutableIntStateOf(0) }
    var overlappedAnchor by remember { mutableStateOf(false) }
    var placementOrigin by remember { mutableStateOf(TransformOrigin(0.5f, 0f)) }

    val parentNotify = LocalTooltipChildNotifier.current
    val currentParentNotify by rememberUpdatedState(parentNotify)
    val childIsActive = hovered || visible
    DisposableEffect(childIsActive) {
        if (childIsActive) {
            currentParentNotify?.invoke(true)
            onDispose { currentParentNotify?.invoke(false) }
        } else {
            onDispose {}
        }
    }

    val effectiveHovered = hovered && activeChildCount == 0
    val isWindowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(isWindowFocused) {
        if (!isWindowFocused) hovered = false
    }

    LaunchedEffect(effectiveHovered) {
        if (effectiveHovered) {
            val openDelay = TooltipGroupCoordinator.delayMillisForOpen()
            openedInstantly = openDelay == 0L
            if (openDelay > 0L) {
                delay(openDelay)
            }
            visible = true
        } else {
            if (visible && activeChildCount == 0 && !overlappedAnchor) {
                TooltipGroupCoordinator.markClosed()
            }
            visible = false
            overlappedAnchor = false
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (visible && !overlappedAnchor) {
                TooltipGroupCoordinator.markClosed()
            }
        }
    }

    val currentVisible by rememberUpdatedState(visible)
    val currentOverlapped by rememberUpdatedState(overlappedAnchor)
    val currentActiveChildren by rememberUpdatedState(activeChildCount)

    val density = LocalDensity.current
    val gapPx = with(density) { 6.dp.roundToPx() }
    val marginPx = with(density) { 8.dp.roundToPx() }
    val positionProvider = remember(gapPx, marginPx) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val maxX = (windowSize.width - popupContentSize.width - marginPx).coerceAtLeast(marginPx)
                val maxY = (windowSize.height - popupContentSize.height - marginPx).coerceAtLeast(marginPx)
                val centeredX = (anchorBounds.left + (anchorBounds.width - popupContentSize.width) / 2)
                    .coerceIn(marginPx, maxX)

                val belowY = anchorBounds.bottom + gapPx
                val aboveY = anchorBounds.top - popupContentSize.height - gapPx
                val fitsBelow = belowY + popupContentSize.height + marginPx <= windowSize.height
                val fitsAbove = aboveY >= marginPx

                if (fitsBelow) {
                    overlappedAnchor = false
                    placementOrigin = TransformOrigin(0.5f, 0f)
                    return IntOffset(centeredX, belowY.coerceIn(marginPx, maxY))
                }
                if (fitsAbove) {
                    overlappedAnchor = false
                    placementOrigin = TransformOrigin(0.5f, 1f)
                    return IntOffset(centeredX, aboveY.coerceIn(marginPx, maxY))
                }

                // 上下均容不下（例如紧贴边缘的高卡片）时，优先置于右侧或左侧完全避开指针所在区域
                val rightX = anchorBounds.right + gapPx
                val leftX = anchorBounds.left - popupContentSize.width - gapPx
                val centeredY = (anchorBounds.top + (anchorBounds.height - popupContentSize.height) / 2)
                    .coerceIn(marginPx, maxY)
                if (rightX + popupContentSize.width + marginPx <= windowSize.width) {
                    overlappedAnchor = false
                    placementOrigin = TransformOrigin(0f, 0.5f)
                    return IntOffset(rightX.coerceIn(marginPx, maxX), centeredY)
                }
                if (leftX >= marginPx) {
                    overlappedAnchor = false
                    placementOrigin = TransformOrigin(1f, 0.5f)
                    return IntOffset(leftX.coerceIn(marginPx, maxX), centeredY)
                }

                // 极端满屏组件兜底：标记为可能重叠锚点，禁止关闭后立刻 0ms 重开导致闪烁循环
                overlappedAnchor = true
                placementOrigin = TransformOrigin(0.5f, 0f)
                return IntOffset(centeredX, marginPx)
            }
        }
    }

    val childNotifier = remember {
        { active: Boolean ->
            activeChildCount = (activeChildCount + if (active) 1 else -1).coerceAtLeast(0)
        }
    }

    Box(
        modifier = modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    when (event.type) {
                        PointerEventType.Enter -> if (!event.buttons.areAnyPressed) hovered = true
                        PointerEventType.Move -> {
                            if (event.buttons.areAnyPressed) {
                                if (hovered) {
                                    hovered = false
                                    if (currentVisible && currentActiveChildren == 0 && !currentOverlapped) {
                                        TooltipGroupCoordinator.markClosed()
                                    }
                                }
                            } else if (!hovered) {
                                hovered = true
                            }
                        }
                        PointerEventType.Exit, PointerEventType.Press, PointerEventType.Scroll -> {
                            if (hovered) {
                                hovered = false
                                if (currentVisible && currentActiveChildren == 0 && !currentOverlapped) {
                                    TooltipGroupCoordinator.markClosed()
                                }
                            }
                        }
                    }
                }
            }
        },
    ) {
        CompositionLocalProvider(LocalTooltipChildNotifier provides childNotifier) {
            content()
        }

        if (visible && activeChildCount == 0) {
            val isDark = AppleColors.isDark
            var entered by remember(text, openedInstantly) { mutableStateOf(openedInstantly) }
            LaunchedEffect(text, openedInstantly) {
                if (!openedInstantly) entered = true
            }
            val progressState = animateFloatAsState(
                targetValue = if (entered) 1f else 0f,
                animationSpec = if (openedInstantly) {
                    tween(durationMillis = 0)
                } else {
                    tween(durationMillis = 115, easing = AppMotion.EaseOutFluid)
                },
                label = "tooltip_enter_progress",
            )
            val shape = RoundedCornerShape(8.dp)
            Popup(
                popupPositionProvider = positionProvider,
                properties = PopupProperties(
                    focusable = false,
                    dismissOnBackPress = false,
                    dismissOnClickOutside = false,
                ),
            ) {
                Box(
                    modifier = Modifier
                        .graphicsLayer {
                            val p = progressState.value
                            val s = 0.97f + 0.03f * p
                            alpha = p
                            scaleX = s
                            scaleY = s
                            transformOrigin = placementOrigin
                        }
                        .shadow(
                            elevation = if (isDark) 10.dp else 6.dp,
                            shape = shape,
                            ambientColor = Color.Black.copy(alpha = if (isDark) 0.28f else 0.08f),
                            spotColor = Color.Black.copy(alpha = if (isDark) 0.40f else 0.14f),
                        )
                        .clip(shape)
                        .background(AppleColors.PopoverSurface)
                        .border(0.8.dp, AppleColors.HairlineBorderLight, shape)
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = text,
                        fontFamily = DesktopFontFamily,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = AppleColors.LabelPrimary,
                    )
                }
            }
        }
    }
}
