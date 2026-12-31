package com.liverec.desktop.ui.guide

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.DesktopGhostButton
import com.liverec.desktop.ui.components.DesktopPrimaryButton
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.LocalModalBlurTracker
import com.liverec.desktop.ui.components.LocalWindowChromeActions
import com.liverec.desktop.ui.components.LocalWindowDragScope
import com.liverec.desktop.ui.components.WindowCaptionButtons
import com.liverec.desktop.ui.components.WindowDragHandleArea
import com.liverec.desktop.ui.components.animateHoverWash
import com.liverec.desktop.ui.components.rememberRecordingPulseAllowed
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

internal data class CoachmarkPlacementResult(
    val cardTopLeft: Offset,
    val resolvedPlacement: CoachmarkPlacement,
    val pointerAnchorOffset: Offset?,
)

/**
 * 计算浮层引导气泡卡在当前视口内的最佳摆放坐标与朝向指针锚点。
 *
 * - 优先按 [preferred] 尝试（AUTO 顺序：下 → 上 → 右 → 左 → 居中）；
 * - 任何情况下都严格钳制在 `[marginPx, viewport - cardSize - marginPx]` 内，杜绝小窗口裁切。
 */
internal fun computeCoachmarkPlacement(
    viewportSize: Size,
    cardSize: Size,
    targetRect: Rect?,
    preferred: CoachmarkPlacement,
    marginPx: Float,
    gapPx: Float,
): CoachmarkPlacementResult {
    val safeW = viewportSize.width.coerceAtLeast(cardSize.width + marginPx * 2f)
    val safeH = viewportSize.height.coerceAtLeast(cardSize.height + marginPx * 2f)
    val maxX = (safeW - cardSize.width - marginPx).coerceAtLeast(marginPx)
    val maxY = (safeH - cardSize.height - marginPx).coerceAtLeast(marginPx)

    val centerPos = Offset(
        x = ((viewportSize.width - cardSize.width) * 0.5f).coerceIn(marginPx, maxX),
        y = ((viewportSize.height - cardSize.height) * 0.5f).coerceIn(marginPx, maxY),
    )
    if (targetRect == null || targetRect.width <= 1f || targetRect.height <= 1f || preferred == CoachmarkPlacement.CENTER) {
        return CoachmarkPlacementResult(centerPos, CoachmarkPlacement.CENTER, null)
    }

    val candidates = when (preferred) {
        CoachmarkPlacement.AUTO -> listOf(
            CoachmarkPlacement.BOTTOM,
            CoachmarkPlacement.TOP,
            CoachmarkPlacement.END,
            CoachmarkPlacement.START,
            CoachmarkPlacement.CENTER,
        )
        CoachmarkPlacement.BOTTOM -> listOf(
            CoachmarkPlacement.BOTTOM,
            CoachmarkPlacement.TOP,
            CoachmarkPlacement.END,
            CoachmarkPlacement.START,
            CoachmarkPlacement.CENTER,
        )
        CoachmarkPlacement.TOP -> listOf(
            CoachmarkPlacement.TOP,
            CoachmarkPlacement.BOTTOM,
            CoachmarkPlacement.END,
            CoachmarkPlacement.START,
            CoachmarkPlacement.CENTER,
        )
        CoachmarkPlacement.END -> listOf(
            CoachmarkPlacement.END,
            CoachmarkPlacement.START,
            CoachmarkPlacement.BOTTOM,
            CoachmarkPlacement.TOP,
            CoachmarkPlacement.CENTER,
        )
        CoachmarkPlacement.START -> listOf(
            CoachmarkPlacement.START,
            CoachmarkPlacement.END,
            CoachmarkPlacement.BOTTOM,
            CoachmarkPlacement.TOP,
            CoachmarkPlacement.CENTER,
        )
        CoachmarkPlacement.CENTER -> listOf(CoachmarkPlacement.CENTER)
    }

    fun fits(placement: CoachmarkPlacement): Boolean = when (placement) {
        CoachmarkPlacement.BOTTOM -> viewportSize.height - targetRect.bottom >= cardSize.height + gapPx + marginPx
        CoachmarkPlacement.TOP -> targetRect.top >= cardSize.height + gapPx + marginPx
        CoachmarkPlacement.END -> viewportSize.width - targetRect.right >= cardSize.width + gapPx + marginPx
        CoachmarkPlacement.START -> targetRect.left >= cardSize.width + gapPx + marginPx
        CoachmarkPlacement.CENTER -> true
        CoachmarkPlacement.AUTO -> false
    }

    val chosen = candidates.firstOrNull(::fits) ?: CoachmarkPlacement.CENTER
    if (chosen == CoachmarkPlacement.CENTER) {
        return CoachmarkPlacementResult(centerPos, CoachmarkPlacement.CENTER, null)
    }

    val pointerInset = 24f.coerceAtMost(minOf(cardSize.width, cardSize.height) * 0.35f)
    val rawPos = when (chosen) {
        CoachmarkPlacement.BOTTOM -> Offset(
            x = (targetRect.center.x - cardSize.width * 0.5f).coerceIn(marginPx, maxX),
            y = (targetRect.bottom + gapPx).coerceIn(marginPx, maxY),
        )
        CoachmarkPlacement.TOP -> Offset(
            x = (targetRect.center.x - cardSize.width * 0.5f).coerceIn(marginPx, maxX),
            y = (targetRect.top - gapPx - cardSize.height).coerceIn(marginPx, maxY),
        )
        CoachmarkPlacement.END -> Offset(
            x = (targetRect.right + gapPx).coerceIn(marginPx, maxX),
            y = (targetRect.center.y - cardSize.height * 0.5f).coerceIn(marginPx, maxY),
        )
        CoachmarkPlacement.START -> Offset(
            x = (targetRect.left - gapPx - cardSize.width).coerceIn(marginPx, maxX),
            y = (targetRect.center.y - cardSize.height * 0.5f).coerceIn(marginPx, maxY),
        )
        else -> centerPos
    }

    val pointerOffset = when (chosen) {
        CoachmarkPlacement.BOTTOM -> Offset(
            x = (targetRect.center.x - rawPos.x).coerceIn(pointerInset, (cardSize.width - pointerInset).coerceAtLeast(pointerInset)),
            y = 0f,
        )
        CoachmarkPlacement.TOP -> Offset(
            x = (targetRect.center.x - rawPos.x).coerceIn(pointerInset, (cardSize.width - pointerInset).coerceAtLeast(pointerInset)),
            y = cardSize.height,
        )
        CoachmarkPlacement.END -> Offset(
            x = 0f,
            y = (targetRect.center.y - rawPos.y).coerceIn(pointerInset, (cardSize.height - pointerInset).coerceAtLeast(pointerInset)),
        )
        CoachmarkPlacement.START -> Offset(
            x = cardSize.width,
            y = (targetRect.center.y - rawPos.y).coerceIn(pointerInset, (cardSize.height - pointerInset).coerceAtLeast(pointerInset)),
        )
        else -> null
    }

    return CoachmarkPlacementResult(
        cardTopLeft = rawPos,
        resolvedPlacement = chosen,
        pointerAnchorOffset = pointerOffset,
    )
}

@Composable
fun GuideOverlayHost(
    controller: GuideController,
    registry: GuideAnchorRegistry,
    modifier: Modifier = Modifier,
) {
    val activeTour = controller.activeTour
    val isActive = activeTour != null

    SideEffect {
        registry.activeTourRunning = isActive
    }

    // 保留退场期间的展示快照，确保跳过/完成播放 150ms 对称淡缩退场而不是突然消失
    var presentedTour by remember { mutableStateOf<GuideTour?>(activeTour) }
    var presentedStepIndex by remember { mutableStateOf(controller.stepIndex) }
    var presentedDirection by remember { mutableStateOf(controller.stepDirection) }
    var presentedSource by remember { mutableStateOf(controller.startSource) }
    var mounted by remember { mutableStateOf(isActive) }
    var isExiting by remember { mutableStateOf(false) }

    if (activeTour != null) {
        presentedTour = activeTour
        presentedStepIndex = controller.stepIndex
        presentedDirection = controller.stepDirection
        presentedSource = controller.startSource
        mounted = true
        isExiting = false
    } else if (mounted && !isExiting) {
        isExiting = true
    }

    val allowMotion = rememberRecordingPulseAllowed()
    LaunchedEffect(isExiting, allowMotion) {
        if (!isExiting) return@LaunchedEffect
        delay(if (allowMotion) EXIT_DURATION_MS.toLong() + 20L else 0L)
        if (controller.activeTour == null) {
            mounted = false
            isExiting = false
            presentedTour = null
        }
    }

    val tour = presentedTour
    if (!mounted || tour == null) return

    val step = tour.steps.getOrNull(presentedStepIndex) ?: return

    // 激活期间告知主壳阻断全局 Ctrl+1..8 切页与阶段 2 预热，避免焦点冲突
    val blurTracker = LocalModalBlurTracker.current
    DisposableEffect(blurTracker) {
        blurTracker.enter()
        onDispose { blurTracker.exit() }
    }

    val density = LocalDensity.current
    val language = LocalAppLanguage.current
    val isDark = AppleColors.isDark
    val accent = AppleColors.Accent
    val popoverBg = AppleColors.PopoverSurface
    val chromeActions = LocalWindowChromeActions.current
    val dragScope = LocalWindowDragScope.current
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(tour.id, step.id, isExiting) {
        if (!isExiting) {
            withFrameNanos { }
            withFrameNanos { }
            runCatching { focusRequester.requestFocus() }
        }
    }

    val spotlightPadPx = with(density) { 8.dp.toPx() }
    val spotlightCornerPx = with(density) { 12.dp.toPx() }
    val marginPx = with(density) { 18.dp.toPx() }
    val gapPx = with(density) { 16.dp.toPx() }
    val entryExpandPx = with(density) { 22.dp.toPx() }
    val rippleMaxExpandPx = with(density) { 14.dp.toPx() }
    val pointerHalfPx = with(density) { 7.dp.toPx() }

    // 退场/入场全局透明与缩放（不使用 scale(0)，起始 0.95f）
    val overlayAlpha = remember { Animatable(0f) }
    val cardScale = remember { Animatable(if (allowMotion) 0.95f else 1f) }

    LaunchedEffect(isExiting, allowMotion) {
        if (isExiting) {
            if (allowMotion) {
                coroutineScope {
                    launch { overlayAlpha.animateTo(0f, tween(EXIT_DURATION_MS, easing = AppMotion.EaseOutFluid)) }
                    launch { cardScale.animateTo(0.96f, tween(EXIT_DURATION_MS, easing = AppMotion.EaseOutFluid)) }
                }
            } else {
                overlayAlpha.snapTo(0f)
                cardScale.snapTo(1f)
            }
        } else {
            if (allowMotion) {
                coroutineScope {
                    launch { overlayAlpha.animateTo(1f, tween(ENTER_DURATION_MS, easing = AppMotion.EaseOutFluid)) }
                    launch { cardScale.animateTo(1f, spring(dampingRatio = 0.85f, stiffness = 360f)) }
                }
            } else {
                overlayAlpha.snapTo(1f)
                cardScale.snapTo(1f)
            }
        }
    }

    // 呼吸脉冲：仅在引导激活且允许动效时挂载，且只在 Canvas draw 阶段读取值（零重组）
    val breathProgress = if (allowMotion && !isExiting) {
        val infiniteTransition = rememberInfiniteTransition(label = "guide_spotlight_breath")
        infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "guide_breath_value",
        )
    } else {
        null
    }

    val spotLeft = remember { Animatable(0f) }
    val spotTop = remember { Animatable(0f) }
    val spotRight = remember { Animatable(0f) }
    val spotBottom = remember { Animatable(0f) }
    val spotAlpha = remember { Animatable(0f) }
    val arrivalRipple = remember { Animatable(1f) }
    val cardX = remember { Animatable(0f) }
    val cardY = remember { Animatable(0f) }
    var hasInitializedSpotlight by remember { mutableStateOf(false) }
    var hasInitializedCardPos by remember { mutableStateOf(false) }
    var lastSettledStepId by remember { mutableStateOf<String?>(null) }

    var cardSize by remember { mutableStateOf(IntSize(with(density) { 356.dp.roundToPx() }, with(density) { 210.dp.roundToPx() })) }
    var resolvedTargetRect by remember { mutableStateOf<Rect?>(null) }
    var isStepTransitioning by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || isExiting) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.Escape -> {
                        controller.dismiss()
                        true
                    }
                    Key.DirectionRight -> {
                        controller.next()
                        true
                    }
                    Key.DirectionLeft -> {
                        controller.previous()
                        true
                    }
                    Key.Tab -> true
                    else -> false
                }
            }
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || isExiting) return@onKeyEvent false
                when (event.key) {
                    Key.Enter, Key.NumPadEnter -> {
                        controller.next()
                        true
                    }
                    else -> false
                }
            }
            .testTag("guide-overlay-root"),
    ) {
        val viewportPx = with(density) { Size(maxWidth.toPx(), maxHeight.toPx()) }
        val anchorId = step.targetAnchor
        val fallbackAnchorId = step.fallbackAnchor

        fun resolveAnchorBounds(): Rect? =
            anchorId?.let { registry.currentBounds(it) }
                ?: fallbackAnchorId?.let { registry.currentBounds(it) }

        fun clampAnchorRect(raw: Rect?): Rect? = raw?.let { r ->
            val l = (r.left - spotlightPadPx).coerceAtLeast(4f)
            val t = (r.top - spotlightPadPx).coerceAtLeast(4f)
            val ri = (r.right + spotlightPadPx).coerceAtMost((viewportPx.width - 4f).coerceAtLeast(l + 8f))
            val bo = (r.bottom + spotlightPadPx).coerceAtMost((viewportPx.height - 4f).coerceAtLeast(t + 8f))
            if (ri - l >= 12f && bo - t >= 12f) Rect(l, t, ri, bo) else null
        }

        // 1) 步骤切换动画：与实时坐标追踪解耦，确保滚动/侧栏动画绝不取消抵达光环或重复触发整层重组
        LaunchedEffect(step.id, anchorId, fallbackAnchorId, allowMotion) {
            if (isExiting) return@LaunchedEffect
            isStepTransitioning = true
            var rippleCompleted = false
            try {
                val stepChanged = lastSettledStepId != step.id
                if (stepChanged) {
                    withFrameNanos { }
                    withFrameNanos { }
                    val expectedScrollAnchor = step.destination.scrollToAnchor
                    if (expectedScrollAnchor != null) {
                        var waited = 0
                        while (registry.scrollRequest?.anchorId == expectedScrollAnchor && waited < 18) {
                            delay(25L)
                            waited++
                        }
                        withFrameNanos { }
                    }
                }
                var clamped = clampAnchorRect(resolveAnchorBounds())
                if (stepChanged && clamped == null && (anchorId != null || fallbackAnchorId != null)) {
                    var retries = 0
                    while (clamped == null && retries < 8) {
                        delay(35L)
                        clamped = clampAnchorRect(resolveAnchorBounds())
                        retries++
                    }
                }
                resolvedTargetRect = clamped
                lastSettledStepId = step.id

                if (clamped == null) {
                    rippleCompleted = true
                    arrivalRipple.snapTo(1f)
                    if (allowMotion) {
                        spotAlpha.animateTo(0f, tween(160, easing = AppMotion.EaseOutFluid))
                    } else {
                        spotAlpha.snapTo(0f)
                    }
                    return@LaunchedEffect
                }

                if (!hasInitializedSpotlight) {
                    hasInitializedSpotlight = true
                    if (allowMotion) {
                        spotLeft.snapTo((clamped.left - entryExpandPx).coerceAtLeast(0f))
                        spotTop.snapTo((clamped.top - entryExpandPx).coerceAtLeast(0f))
                        spotRight.snapTo((clamped.right + entryExpandPx).coerceAtMost(viewportPx.width))
                        spotBottom.snapTo((clamped.bottom + entryExpandPx).coerceAtMost(viewportPx.height))
                        spotAlpha.snapTo(0f)
                        coroutineScope {
                            launch { spotAlpha.animateTo(1f, tween(180, easing = AppMotion.EaseOutFluid)) }
                            launch { spotLeft.animateTo(clamped.left, SpotEntrySpring) }
                            launch { spotTop.animateTo(clamped.top, SpotEntrySpring) }
                            launch { spotRight.animateTo(clamped.right, SpotEntrySpring) }
                            launch { spotBottom.animateTo(clamped.bottom, SpotEntrySpring) }
                        }
                        arrivalRipple.snapTo(0f)
                        arrivalRipple.animateTo(1f, tween(RIPPLE_DURATION_MS, easing = AppMotion.EaseOutFluid))
                        rippleCompleted = true
                    } else {
                        spotLeft.snapTo(clamped.left)
                        spotTop.snapTo(clamped.top)
                        spotRight.snapTo(clamped.right)
                        spotBottom.snapTo(clamped.bottom)
                        spotAlpha.snapTo(1f)
                        arrivalRipple.snapTo(1f)
                        rippleCompleted = true
                    }
                } else {
                    if (allowMotion) {
                        coroutineScope {
                            launch { spotAlpha.animateTo(1f, tween(150, easing = AppMotion.EaseOutFluid)) }
                            launch { spotLeft.animateTo(clamped.left, SpotMorphSpring) }
                            launch { spotTop.animateTo(clamped.top, SpotMorphSpring) }
                            launch { spotRight.animateTo(clamped.right, SpotMorphSpring) }
                            launch { spotBottom.animateTo(clamped.bottom, SpotMorphSpring) }
                        }
                        if (stepChanged) {
                            arrivalRipple.snapTo(0f)
                            arrivalRipple.animateTo(1f, tween(RIPPLE_DURATION_MS, easing = AppMotion.EaseOutFluid))
                        }
                        rippleCompleted = true
                    } else {
                        spotLeft.snapTo(clamped.left)
                        spotTop.snapTo(clamped.top)
                        spotRight.snapTo(clamped.right)
                        spotBottom.snapTo(clamped.bottom)
                        spotAlpha.snapTo(1f)
                        arrivalRipple.snapTo(1f)
                        rippleCompleted = true
                    }
                }
            } finally {
                isStepTransitioning = false
                if (!rippleCompleted && arrivalRipple.value < 1f) {
                    runCatching { arrivalRipple.snapTo(1f) }
                }
            }
        }

        // 2) 实时坐标追踪：不读取 boundsRevision 于组合阶段，滚动/缩放时轻量 snap 紧跟真实目标
        LaunchedEffect(step.id, anchorId, fallbackAnchorId, viewportPx) {
            if (isExiting || (anchorId == null && fallbackAnchorId == null)) return@LaunchedEffect
            snapshotFlow {
                registry.boundsRevision
                Triple(isStepTransitioning, lastSettledStepId, resolveAnchorBounds())
            }.collect { (transitioning, settledId, raw) ->
                if (transitioning || settledId != step.id) return@collect
                val clamped = clampAnchorRect(raw)
                resolvedTargetRect = clamped
                if (clamped != null) {
                    if (!hasInitializedSpotlight) {
                        hasInitializedSpotlight = true
                    }
                    spotLeft.snapTo(clamped.left)
                    spotTop.snapTo(clamped.top)
                    spotRight.snapTo(clamped.right)
                    spotBottom.snapTo(clamped.bottom)
                    if (spotAlpha.value < 1f) spotAlpha.snapTo(1f)
                } else if (spotAlpha.value > 0f) {
                    spotAlpha.snapTo(0f)
                }
            }
        }

        val placement = remember(viewportPx, cardSize, resolvedTargetRect, step.preferredPlacement, marginPx, gapPx) {
            computeCoachmarkPlacement(
                viewportSize = viewportPx,
                cardSize = Size(cardSize.width.toFloat(), cardSize.height.toFloat()),
                targetRect = resolvedTargetRect,
                preferred = step.preferredPlacement,
                marginPx = marginPx,
                gapPx = gapPx,
            )
        }

        LaunchedEffect(placement.cardTopLeft, allowMotion) {
            val target = placement.cardTopLeft
            if (!hasInitializedCardPos || !allowMotion) {
                hasInitializedCardPos = true
                cardX.snapTo(target.x)
                cardY.snapTo(target.y)
            } else {
                coroutineScope {
                    launch { cardX.animateTo(target.x, CardChaseSpring) }
                    launch { cardY.animateTo(target.y, CardChaseSpring) }
                }
            }
        }

        // 全屏聚光灯遮罩：吞掉底层误触点击（退场 150ms 内持续拦截，防止连点透传），零离屏缓冲
        val maskPath = remember { Path() }
        val scrimColorBase = Color.Black.copy(alpha = if (isDark) 0.66f else 0.44f)
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            event.changes.forEach { if (!it.isConsumed) it.consume() }
                        }
                    }
                },
        ) {
            val a = overlayAlpha.value.coerceIn(0f, 1f)
            if (a <= 0.005f) return@Canvas
            val sa = spotAlpha.value.coerceIn(0f, 1f) * a
            val scrim = scrimColorBase.copy(alpha = scrimColorBase.alpha * a)

            val l = spotLeft.value
            val t = spotTop.value
            val r = spotRight.value
            val b = spotBottom.value
            val validHole = sa > 0.01f && r - l > 6f && b - t > 6f

            if (validHole) {
                maskPath.reset()
                maskPath.addRoundRect(
                    RoundRect(
                        left = l,
                        top = t,
                        right = r,
                        bottom = b,
                        cornerRadius = CornerRadius(spotlightCornerPx, spotlightCornerPx),
                    ),
                )
                clipPath(path = maskPath, clipOp = ClipOp.Difference) {
                    drawRect(scrim)
                }

                val breath = breathProgress?.value ?: 0.5f
                val corner = CornerRadius(spotlightCornerPx, spotlightCornerPx)

                // 外层柔光晕
                drawRoundRect(
                    color = accent.copy(alpha = (0.12f + 0.09f * breath) * sa),
                    topLeft = Offset(l - 2.dp.toPx(), t - 2.dp.toPx()),
                    size = Size((r - l) + 4.dp.toPx(), (b - t) + 4.dp.toPx()),
                    cornerRadius = CornerRadius(spotlightCornerPx + 2.dp.toPx(), spotlightCornerPx + 2.dp.toPx()),
                    style = Stroke(width = 5.dp.toPx()),
                )

                // 抵达瞬态光学扩散环
                val rp = arrivalRipple.value
                if (allowMotion && rp in 0.01f..0.99f) {
                    val expand = rippleMaxExpandPx * rp
                    val rippleAlpha = (1f - rp) * (1f - rp) * 0.44f * sa
                    drawRoundRect(
                        color = accent.copy(alpha = rippleAlpha),
                        topLeft = Offset(l - expand, t - expand),
                        size = Size((r - l) + expand * 2f, (b - t) + expand * 2f),
                        cornerRadius = CornerRadius(spotlightCornerPx + expand * 0.6f, spotlightCornerPx + expand * 0.6f),
                        style = Stroke(width = 1.6.dp.toPx()),
                    )
                }

                // 清晰主强调描边
                drawRoundRect(
                    color = accent.copy(alpha = (0.82f + 0.18f * breath) * sa),
                    topLeft = Offset(l, t),
                    size = Size(r - l, b - t),
                    cornerRadius = corner,
                    style = Stroke(width = 1.7.dp.toPx()),
                )

                // 极细内侧受光发丝边
                drawRoundRect(
                    color = Color.White.copy(alpha = (if (isDark) 0.24f else 0.55f) * sa),
                    topLeft = Offset(l + 0.9.dp.toPx(), t + 0.9.dp.toPx()),
                    size = Size((r - l) - 1.8.dp.toPx(), (b - t) - 1.8.dp.toPx()),
                    cornerRadius = CornerRadius((spotlightCornerPx - 1.dp.toPx()).coerceAtLeast(2f), (spotlightCornerPx - 1.dp.toPx()).coerceAtLeast(2f)),
                    style = Stroke(width = 0.75.dp.toPx()),
                )
            } else {
                drawRect(scrim)
            }
        }

        // 保留右上角窗控按键可操作性（与 DesktopModalDialog 对齐）
        if (chromeActions != null || dragScope != null) {
            val endPad = if (chromeActions?.isMaximized == true) 6.dp else 14.dp
            WindowDragHandleArea(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(56.dp),
                onDoubleClick = chromeActions?.onToggleMaximize,
            ) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(end = endPad),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    WindowCaptionButtons(onDarkSurface = true)
                }
            }
        }

        // 浮层引导气泡卡
        val isFirstStep = presentedStepIndex <= 0
        val isLastStep = presentedStepIndex >= tour.steps.lastIndex
        val totalSteps = tour.steps.size
        val cardShape = RoundedCornerShape(AppDimens.ModalRadius)
        val borderColor = if (isDark) Color.White.copy(alpha = 0.16f) else AppleColors.HairlineBorderLight
        val pointerOffset = placement.pointerAnchorOffset
        val pointerPlacement = placement.resolvedPlacement

        Box(
            modifier = Modifier
                .widthIn(min = 310.dp, max = 382.dp)
                .onSizeChanged { newSize ->
                    if (newSize.width > 0 && newSize.height > 0 &&
                        (abs(newSize.width - cardSize.width) > 1 || abs(newSize.height - cardSize.height) > 1)
                    ) {
                        cardSize = newSize
                    }
                }
                .graphicsLayer {
                    translationX = cardX.value
                    translationY = cardY.value
                    val s = cardScale.value
                    scaleX = s
                    scaleY = s
                    alpha = overlayAlpha.value.coerceIn(0f, 1f)
                }
                .testTag("guide-coachmark-card"),
        ) {
            // 朝向高亮目标的小菱形指针（绘制期读取 spotAlpha 与卡片追赶距离，飞行中途隐藏、落位即贴合）
            if (pointerOffset != null && pointerPlacement != CoachmarkPlacement.CENTER) {
                val notchPath = remember { Path() }
                Canvas(modifier = Modifier.matchParentSize()) {
                    val sa = spotAlpha.value.coerceIn(0f, 1f)
                    val dx = abs(cardX.value - placement.cardTopLeft.x)
                    val dy = abs(cardY.value - placement.cardTopLeft.y)
                    val settleFactor = (1f - (dx + dy) / 28f).coerceIn(0f, 1f)
                    val alpha = sa * settleFactor
                    if (alpha <= 0.05f) return@Canvas
                    val px = pointerOffset.x
                    val py = pointerOffset.y
                    notchPath.reset()
                    notchPath.moveTo(px, py - pointerHalfPx)
                    notchPath.lineTo(px + pointerHalfPx, py)
                    notchPath.lineTo(px, py + pointerHalfPx)
                    notchPath.lineTo(px - pointerHalfPx, py)
                    notchPath.close()
                    drawPath(notchPath, color = popoverBg.copy(alpha = popoverBg.alpha * alpha))
                    drawPath(notchPath, color = borderColor.copy(alpha = borderColor.alpha * alpha), style = Stroke(width = 0.85.dp.toPx()))
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .shadow(
                        elevation = if (isDark) 24.dp else 16.dp,
                        shape = cardShape,
                        ambientColor = Color.Black.copy(alpha = if (isDark) 0.55f else 0.14f),
                        spotColor = Color.Black.copy(alpha = if (isDark) 0.65f else 0.18f),
                    )
                    .clip(cardShape)
                    .background(popoverBg)
                    .border(
                        width = 0.9.dp,
                        brush = Brush.verticalGradient(
                            0f to if (isDark) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.95f),
                            1f to if (isDark) Color.White.copy(alpha = 0.07f) else AppleColors.HairlineBorderLight,
                        ),
                        shape = cardShape,
                    )
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 顶部：剧目徽章 + 步骤数字 + 关闭按钮
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = I18nCatalog.tr(language, tour.titleKey),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppleColors.Accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .clip(RoundedCornerShape(6.dp))
                            .background(AppleColors.AccentSoft)
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                    Text(
                        text = "${presentedStepIndex + 1} / $totalSteps",
                        style = TabularNumberStyle,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = AppleColors.LabelTertiary,
                    )
                    Spacer(Modifier.weight(1f))
                    val closeInteraction = remember { MutableInteractionSource() }
                    val closeHovered by closeInteraction.collectIsHoveredAsState()
                    AppTooltip(text = tr("退出引导")) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(animateHoverWash(hovered = closeHovered))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(
                                    interactionSource = closeInteraction,
                                    indication = null,
                                    role = Role.Button,
                                    enabled = !isExiting,
                                ) { controller.dismiss() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = tr("退出引导"),
                                tint = if (closeHovered) AppleColors.LabelPrimary else AppleColors.LabelTertiary,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }

                // 中部：方向微滑入正文（带平滑高度过渡）
                val slideEnterPx = with(density) { 14.dp.roundToPx() }
                val slideExitPx = with(density) { 10.dp.roundToPx() }
                AnimatedContent(
                    targetState = step,
                    transitionSpec = {
                        if (!allowMotion) {
                            EnterTransition.None togetherWith ExitTransition.None
                        } else {
                            val dir = if (presentedDirection >= 0) 1 else -1
                            (fadeIn(tween(180, easing = AppMotion.EaseOutFluid)) +
                                slideInHorizontally(tween(190, easing = AppMotion.EaseOutFluid)) { slideEnterPx * dir }) togetherWith
                                (fadeOut(tween(95, easing = AppMotion.EaseOutFluid)) +
                                    slideOutHorizontally(tween(110, easing = AppMotion.EaseOutFluid)) { -slideExitPx * dir })
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (allowMotion) Modifier.animateContentSize(AppMotion.ExpandSpring) else Modifier),
                    label = "guide_step_content",
                ) { activeStep ->
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = I18nCatalog.tr(language, activeStep.titleKey),
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppleColors.LabelPrimary,
                        )
                        Text(
                            text = I18nCatalog.tr(language, activeStep.descriptionKey),
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                            color = AppleColors.LabelSecondary,
                        )
                        activeStep.tipKey?.let { tip ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(AppleColors.SubPanelBackground)
                                    .border(0.7.dp, AppleColors.HairlineBorder.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Lightbulb,
                                    contentDescription = null,
                                    tint = AppleColors.Accent,
                                    modifier = Modifier.padding(top = 2.dp).size(14.dp),
                                )
                                Text(
                                    text = I18nCatalog.tr(language, tip),
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    color = AppleColors.LabelSecondary,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }

                // 可点击的弹性胶囊进度指示轨（支持直接跳到任意步骤）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(0.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    repeat(totalSteps) { index ->
                        val selected = index == presentedStepIndex
                        val passed = index < presentedStepIndex
                        val dotWidth by animateDpAsState(
                            targetValue = if (selected) 22.dp else 6.dp,
                            animationSpec = if (allowMotion) AppMotion.ControlSpring else snap(),
                            label = "guide_dot_w_$index",
                        )
                        val dotColor by animateColorAsState(
                            targetValue = when {
                                selected -> AppleColors.Accent
                                passed -> AppleColors.Accent.copy(alpha = 0.45f)
                                else -> AppleColors.HairlineBorderLight.copy(alpha = if (isDark) 0.55f else 0.85f)
                            },
                            animationSpec = if (allowMotion) AppMotion.quickTween(160) else snap(),
                            label = "guide_dot_c_$index",
                        )
                        val targetStepTitle = I18nCatalog.tr(language, tour.steps[index].titleKey)
                        AppTooltip(text = tr("第 {0} 步：{1}", index + 1, targetStepTitle)) {
                            Box(
                                modifier = Modifier
                                    .widthIn(min = 20.dp)
                                    .heightIn(min = 24.dp)
                                    .then(
                                        if (!isExiting && !selected) Modifier.pointerHoverIcon(PointerIcon.Hand)
                                        else Modifier,
                                    )
                                    .clickable(
                                        enabled = !isExiting && !selected,
                                        role = Role.Button,
                                    ) { controller.jumpToStep(index) }
                                    .padding(horizontal = 4.dp, vertical = 9.dp)
                                    .testTag("guide-step-dot-$index"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(dotWidth)
                                        .height(6.dp)
                                        .clip(CircleShape)
                                        .background(dotColor),
                                )
                            }
                        }
                    }
                }

                // 底部动作条：左跳过/返回引导中心，右步进主按钮（每块仅 1 个主按钮）
                val returnToHubOnFinish = isLastStep &&
                    !tour.isAutoOverview &&
                    presentedSource != GuideStartSource.AUTO_FIRST_LAUNCH &&
                    presentedSource != GuideStartSource.EMPTY_STATE
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DesktopGhostButton(
                        enabled = !isExiting,
                        onClick = {
                            if (returnToHubOnFinish) {
                                controller.finish(returnToHub = true)
                            } else {
                                controller.dismiss()
                            }
                        },
                        hoverWash = true,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.testTag("guide-skip-action"),
                    ) {
                        Text(
                            text = when {
                                returnToHubOnFinish -> tr("返回引导中心")
                                tour.isAutoOverview -> tr("跳过引导")
                                else -> tr("退出引导")
                            },
                            fontSize = 12.sp,
                            color = AppleColors.LabelSecondary,
                            maxLines = 1,
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (!isFirstStep) {
                            DesktopSecondaryButton(
                                enabled = !isExiting,
                                onClick = { controller.previous() },
                                contentPadding = PaddingValues(horizontal = 12.dp),
                                modifier = Modifier.height(32.dp).testTag("guide-prev-action"),
                            ) {
                                Text(tr("上一步"), fontSize = 12.sp, maxLines = 1)
                            }
                        }
                        DesktopPrimaryButton(
                            enabled = !isExiting,
                            onClick = { controller.next() },
                            contentPadding = PaddingValues(horizontal = 14.dp),
                            modifier = Modifier.height(32.dp).testTag("guide-primary-action"),
                        ) {
                            Text(
                                text = if (isLastStep) tr("完成引导") else tr("下一步"),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

private const val ENTER_DURATION_MS = 220
private const val EXIT_DURATION_MS = 150
private const val RIPPLE_DURATION_MS = 460

private val SpotEntrySpring = spring<Float>(dampingRatio = 0.84f, stiffness = 360f)
private val SpotMorphSpring = spring<Float>(dampingRatio = 0.86f, stiffness = 320f)
private val CardChaseSpring = spring<Float>(dampingRatio = 0.88f, stiffness = 340f)
