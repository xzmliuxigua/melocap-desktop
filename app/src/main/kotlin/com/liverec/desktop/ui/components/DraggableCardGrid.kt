package com.liverec.desktop.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.ui.theme.AppleColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 筛选视图下把可见卡片的新顺序映射回全量 ID 列表：
 * 仅就地替换可见条目原本占据的下标位置，隐藏条目的相对位置绝对不被打乱。
 */
internal fun <K> applyVisibleSubsetOrder(allIds: List<K>, reorderedVisibleIds: List<K>): List<K> {
    if (reorderedVisibleIds.size <= 1) return allIds
    val visibleSet = reorderedVisibleIds.toSet()
    val slotIndices = ArrayList<Int>(reorderedVisibleIds.size)
    for (i in allIds.indices) {
        if (allIds[i] in visibleSet) slotIndices += i
    }
    if (slotIndices.size != reorderedVisibleIds.size) {
        val extras = allIds.filter { it !in visibleSet }
        return reorderedVisibleIds + extras
    }
    val out = allIds.toMutableList()
    for (pos in slotIndices.indices) {
        out[slotIndices[pos]] = reorderedVisibleIds[pos]
    }
    return out
}

/**
 * 在筛选子集中将 [fromVisibleIndex] 拖到 [toVisibleIndex] 后，映射回完整 ID 列表。
 */
internal fun reorderIdsByVisibleSubset(
    allIds: List<String>,
    visibleIds: List<String>,
    fromVisibleIndex: Int,
    toVisibleIndex: Int,
): List<String> {
    if (visibleIds.size <= 1 ||
        fromVisibleIndex !in visibleIds.indices ||
        toVisibleIndex !in visibleIds.indices ||
        fromVisibleIndex == toVisibleIndex
    ) {
        return allIds
    }
    val moved = visibleIds.toMutableList()
    val item = moved.removeAt(fromVisibleIndex)
    moved.add(toVisibleIndex, item)
    return applyVisibleSubsetOrder(allIds, moved)
}

/**
 * 判断浮起卡片中心是否进入除当前项外其他卡片的滞回内部区，防止边界来回抖动换位。
 */
internal fun findGridSwapTargetIndex(
    overlayCenter: Offset,
    itemBounds: Map<Any, Rect>,
    visibleKeys: List<Any>,
    currentIndex: Int,
    hysteresisFraction: Float = 0.12f,
): Int? {
    val fraction = hysteresisFraction.coerceIn(0f, 0.4f)
    for (index in visibleKeys.indices) {
        if (index == currentIndex) continue
        val rect = itemBounds[visibleKeys[index]] ?: continue
        if (rect.width <= 1f || rect.height <= 1f) continue
        val insetX = rect.width * fraction
        val insetY = rect.height * fraction
        if (
            overlayCenter.x in (rect.left + insetX)..(rect.right - insetX) &&
            overlayCenter.y in (rect.top + insetY)..(rect.bottom - insetY)
        ) {
            return index
        }
    }
    return null
}

/**
 * 接近视口上下边缘时计算每帧平滑自动滚动偏移（像素）。
 */
internal fun computeAutoScrollDeltaPx(
    pointerY: Float,
    viewportHeight: Float,
    edgeZonePx: Float,
    maxSpeedPxPerFrame: Float,
): Float {
    if (viewportHeight <= 0f || edgeZonePx <= 0f || maxSpeedPxPerFrame <= 0f) return 0f
    return when {
        pointerY < edgeZonePx -> {
            val t = ((edgeZonePx - pointerY) / edgeZonePx).coerceIn(0f, 1f)
            -maxSpeedPxPerFrame * t
        }
        pointerY > viewportHeight - edgeZonePx -> {
            val t = ((pointerY - (viewportHeight - edgeZonePx)) / edgeZonePx).coerceIn(0f, 1f)
            maxSpeedPxPerFrame * t
        }
        else -> 0f
    }
}

internal fun <T, K> orderItemsByKeys(
    items: List<T>,
    keyOf: (T) -> K,
    orderedKeys: List<K>,
): List<T> {
    if (items.isEmpty() || orderedKeys.isEmpty()) return items
    val byKey = items.associateBy(keyOf)
    val used = HashSet<K>(items.size)
    val result = ArrayList<T>(items.size)
    for (k in orderedKeys) {
        val found = byKey[k] ?: continue
        if (used.add(k)) result += found
    }
    for (item in items) {
        if (used.add(keyOf(item))) result += item
    }
    return result
}

private val DragSettleSpring = spring<Offset>(
    dampingRatio = 0.88f,
    stiffness = 580f,
)

private val DragScaleSpring = spring<Float>(
    dampingRatio = 0.78f,
    stiffness = 520f,
)

private val DragTiltSpring = spring<Float>(
    dampingRatio = 0.82f,
    stiffness = 460f,
)

@Stable
internal class DraggableCardGridState<K : Any>(
    private val gridState: LazyGridState,
    private val scope: CoroutineScope,
) {
    var containerPositionInRoot: Offset = Offset.Zero
    var viewportSize: IntSize = IntSize.Zero
    val itemBounds = LinkedHashMap<K, Rect>()

    var draggedKey by mutableStateOf<K?>(null)
        private set
    var settlingKey by mutableStateOf<K?>(null)
        private set
    var originalOrderKeys by mutableStateOf<List<K>>(emptyList())
        private set
    var workingOrderKeys by mutableStateOf<List<K>>(emptyList())
        private set
    var settlingOrderKeys by mutableStateOf<List<K>?>(null)
        private set
    var cancelToken by mutableStateOf(0)
        private set

    var overlaySize by mutableStateOf(Size.Zero)
        private set
    var grabOffsetInCard by mutableStateOf(Offset.Zero)
        private set
    var lastPointerInContainer by mutableStateOf(Offset.Zero)
        private set

    val overlayTopLeftAnim = Animatable(Offset.Zero, Offset.VectorConverter)
    val liftScaleAnim = Animatable(1f)
    val liftElevationAnim = Animatable(0f)
    val tiltDegAnim = Animatable(0f)

    private var motionEnabled = true
    private var settleJob: Job? = null
    private var tiltResetJob: Job? = null
    private var autoScrollJob: Job? = null
    private var previousPointerX = 0f
    private var cooldownKey: K? = null
    private var cooldownOriginRect: Rect? = null

    val isDragging: Boolean get() = draggedKey != null
    val hasActiveOverlay: Boolean get() = draggedKey != null || settlingKey != null

    fun setMotionEnabled(enabled: Boolean) {
        motionEnabled = enabled
    }

    fun updateItemBounds(key: K, rect: Rect) {
        itemBounds[key] = rect
    }

    fun removeStaleBounds(validKeys: Set<K>) {
        if (itemBounds.isEmpty()) return
        val iterator = itemBounds.keys.iterator()
        while (iterator.hasNext()) {
            if (iterator.next() !in validKeys) iterator.remove()
        }
    }

    /** 拖拽过程中若上游列表发生异步增删，及时对账可见键集合，被移除则主动取消拖拽。 */
    fun reconcileVisibleKeys(currentKeys: List<K>) {
        val activeKey = draggedKey ?: return
        val currentSet = currentKeys.toHashSet()
        if (activeKey !in currentSet) {
            cancelDrag()
            return
        }
        val workingSet = workingOrderKeys.toHashSet()
        val nextWorking = workingOrderKeys.filter { it in currentSet } +
            currentKeys.filter { it !in workingSet }
        val originalSet = originalOrderKeys.toHashSet()
        val nextOriginal = originalOrderKeys.filter { it in currentSet } +
            currentKeys.filter { it !in originalSet }
        if (nextWorking != workingOrderKeys) workingOrderKeys = nextWorking
        if (nextOriginal != originalOrderKeys) originalOrderKeys = nextOriginal
    }

    fun findHitKey(pointerInContainer: Offset, visibleKeys: List<K>): K? {
        for (key in visibleKeys) {
            val rect = itemBounds[key] ?: continue
            if (rect.contains(pointerInContainer)) return key
        }
        return null
    }

    fun startDrag(
        key: K,
        pointerInContainer: Offset,
        visibleKeys: List<K>,
        edgeZonePx: Float,
        maxAutoScrollPxPerFrame: Float,
    ) {
        val startRect = itemBounds[key] ?: return
        settleJob?.cancel()
        settleJob = null
        settlingKey = null
        settlingOrderKeys = null

        draggedKey = key
        originalOrderKeys = visibleKeys
        workingOrderKeys = visibleKeys
        cooldownKey = null
        cooldownOriginRect = null
        overlaySize = startRect.size
        grabOffsetInCard = pointerInContainer - startRect.topLeft
        lastPointerInContainer = pointerInContainer
        previousPointerX = pointerInContainer.x

        val initialTopLeft = pointerInContainer - grabOffsetInCard
        scope.launch {
            overlayTopLeftAnim.snapTo(initialTopLeft)
            tiltDegAnim.snapTo(0f)
            if (motionEnabled) {
                launch { liftScaleAnim.animateTo(1.03f, DragScaleSpring) }
                launch { liftElevationAnim.animateTo(1f, DragScaleSpring) }
            } else {
                liftScaleAnim.snapTo(1f)
                liftElevationAnim.snapTo(1f)
            }
        }
        startAutoScrollLoop(edgeZonePx, maxAutoScrollPxPerFrame)
    }

    fun updatePointer(pointerInContainer: Offset) {
        val activeKey = draggedKey ?: return
        val dx = pointerInContainer.x - previousPointerX
        previousPointerX = pointerInContainer.x
        lastPointerInContainer = pointerInContainer

        val topLeft = pointerInContainer - grabOffsetInCard
        val center = topLeft + Offset(overlaySize.width * 0.5f, overlaySize.height * 0.5f)
        scope.launch {
            overlayTopLeftAnim.snapTo(topLeft)
            if (motionEnabled) {
                val targetTilt = (dx * 0.14f).coerceIn(-2.2f, 2.2f)
                if (kotlin.math.abs(targetTilt) > 0.08f) {
                    tiltDegAnim.snapTo(targetTilt)
                    tiltResetJob?.cancel()
                    tiltResetJob = scope.launch {
                        withFrameNanos { }
                        withFrameNanos { }
                        tiltDegAnim.animateTo(0f, DragTiltSpring)
                    }
                }
            } else {
                tiltDegAnim.snapTo(0f)
            }
        }
        checkAndApplySwap(activeKey, center)
    }

    private fun checkAndApplySwap(activeKey: K, overlayCenter: Offset) {
        val currentOrder = workingOrderKeys
        val currentIndex = currentOrder.indexOf(activeKey)
        if (currentIndex < 0) return

        // 解锁换位保护：指针已移出原目标槽位，或被挤走的卡片已滑离原槽位中心，即可再次换回
        val locked = cooldownKey
        val originRect = cooldownOriginRect
        if (locked != null && originRect != null) {
            val lockedNow = itemBounds[locked]
            if (!originRect.contains(overlayCenter) || lockedNow == null || !originRect.contains(lockedNow.center)) {
                cooldownKey = null
                cooldownOriginRect = null
            }
        }

        val activeCooldown = cooldownKey
        val searchableKeys: List<Any> = if (activeCooldown == null) {
            currentOrder
        } else {
            currentOrder.map { if (it == activeCooldown) "__locked_placeholder__" else it }
        }
        @Suppress("UNCHECKED_CAST")
        val targetIndex = findGridSwapTargetIndex(
            overlayCenter = overlayCenter,
            itemBounds = itemBounds as Map<Any, Rect>,
            visibleKeys = searchableKeys,
            currentIndex = currentIndex,
        ) ?: return
        val displacedKey = currentOrder[targetIndex]
        val displacedRect = itemBounds[displacedKey]
        val firstVisIdx = gridState.firstVisibleItemIndex
        val firstVisOffset = gridState.firstVisibleItemScrollOffset
        val next = currentOrder.toMutableList()
        next.removeAt(currentIndex)
        next.add(targetIndex, activeKey)
        workingOrderKeys = next
        cooldownKey = displacedKey
        cooldownOriginRect = displacedRect
        // 避免拖离/换入下标 0 时 Compose LazyVerticalGrid 跟随原首项键跳动滚动位置
        if ((currentIndex == 0 || targetIndex == 0) && firstVisIdx == 0 && firstVisOffset == 0) {
            scope.launch {
                gridState.scrollToItem(0, 0)
            }
        }
    }

    private fun startAutoScrollLoop(edgeZonePx: Float, maxSpeedPxPerFrame: Float) {
        autoScrollJob?.cancel()
        autoScrollJob = scope.launch {
            while (isActive && draggedKey != null) {
                withFrameNanos { }
                val active = draggedKey ?: break
                val vpHeight = viewportSize.height.toFloat()
                val delta = computeAutoScrollDeltaPx(
                    pointerY = lastPointerInContainer.y,
                    viewportHeight = vpHeight,
                    edgeZonePx = edgeZonePx,
                    maxSpeedPxPerFrame = maxSpeedPxPerFrame,
                )
                if (kotlin.math.abs(delta) > 0.5f) {
                    val consumed = gridState.scrollBy(delta)
                    if (kotlin.math.abs(consumed) > 0.2f) {
                        val center = (lastPointerInContainer - grabOffsetInCard) +
                            Offset(overlaySize.width * 0.5f, overlaySize.height * 0.5f)
                        checkAndApplySwap(active, center)
                    }
                }
            }
        }
    }

    fun finishDrag(onCommit: (List<K>) -> Unit) {
        val activeKey = draggedKey ?: return
        autoScrollJob?.cancel()
        autoScrollJob = null
        tiltResetJob?.cancel()
        tiltResetJob = null

        val committedOrder = workingOrderKeys.toList()
        val changed = committedOrder != originalOrderKeys
        draggedKey = null
        settlingKey = activeKey
        settlingOrderKeys = committedOrder
        if (changed) {
            onCommit(committedOrder)
        }
        launchSettleAnimation(activeKey)
    }

    fun cancelDrag() {
        val activeKey = draggedKey ?: return
        autoScrollJob?.cancel()
        autoScrollJob = null
        tiltResetJob?.cancel()
        tiltResetJob = null

        val restoredOrder = originalOrderKeys.toList()
        draggedKey = null
        cancelToken += 1
        workingOrderKeys = restoredOrder
        settlingKey = activeKey
        settlingOrderKeys = restoredOrder
        launchSettleAnimation(activeKey)
    }

    private fun launchSettleAnimation(activeKey: K) {
        settleJob?.cancel()
        settleJob = scope.launch {
            // 等待 1 帧让网格槽位完成重排定位，再精确落位至目标卡位左上角
            withFrameNanos { }
            val targetTopLeft = itemBounds[activeKey]?.topLeft ?: overlayTopLeftAnim.value
            if (motionEnabled) {
                val moveJob = launch { overlayTopLeftAnim.animateTo(targetTopLeft, DragSettleSpring) }
                val scaleJob = launch { liftScaleAnim.animateTo(1f, DragScaleSpring) }
                val elevJob = launch { liftElevationAnim.animateTo(0f, DragScaleSpring) }
                val tiltJob = launch { tiltDegAnim.animateTo(0f, DragTiltSpring) }
                moveJob.join()
                scaleJob.join()
                elevJob.join()
                tiltJob.join()
            } else {
                overlayTopLeftAnim.snapTo(targetTopLeft)
                liftScaleAnim.snapTo(1f)
                liftElevationAnim.snapTo(0f)
                tiltDegAnim.snapTo(0f)
            }
            settlingKey = null
            settlingOrderKeys = null
        }
    }
}

/**
 * 卡片角落极轻 6 点拖拽握柄提示：悬停卡片时柔和浮现，提示支持左键拖拽换位。
 */
@Composable
internal fun CardDragGripBadge(
    visible: Boolean,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = AppMotion.QuickDurationMs, easing = AppMotion.EaseOutFluid),
        label = "card_drag_grip_alpha",
    )
    if (alpha <= 0.01f) return
    val isDark = AppleColors.isDark
    val dotColor = if (isDark) {
        Color.White.copy(alpha = 0.72f)
    } else {
        accentColor.copy(alpha = 0.72f)
    }
    Canvas(
        modifier = modifier
            .size(width = 16.dp, height = 20.dp)
            .graphicsLayer { this.alpha = alpha }
            .padding(2.dp),
    ) {
        val radius = 1.4.dp.toPx()
        val cols = 2
        val rows = 3
        val stepX = size.width / (cols + 1)
        val stepY = size.height / (rows + 1)
        for (c in 0 until cols) {
            for (r in 0 until rows) {
                drawCircle(
                    color = dotColor,
                    radius = radius,
                    center = Offset(stepX * (c + 1), stepY * (r + 1)),
                )
            }
        }
    }
}

/**
 * 支持鼠标左键拖放换位、弹簧让位、磁吸虚线占位槽、悬空浮起影效及边缘自动滚动的桌面卡片网格。
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun <T, K : Any> DraggableCardGrid(
    items: List<T>,
    key: (T) -> K,
    columns: Int,
    gridState: LazyGridState,
    onReorderCommit: (List<K>) -> Unit,
    itemBorderColor: (T) -> Color,
    modifier: Modifier = Modifier,
    contentType: (T) -> Any? = { null },
    contentPadding: PaddingValues = PaddingValues(end = 10.dp, bottom = 12.dp),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(12.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(12.dp),
    dragEnabled: Boolean = true,
    allowMotion: Boolean = true,
    animatePlacement: Boolean = true,
    cardCornerRadius: Dp = 18.dp,
    showScrollbar: Boolean = true,
    itemContent: @Composable (item: T, isDraggingPlaceholder: Boolean, isDragOverlay: Boolean, dragActive: Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dragState = remember(gridState) { DraggableCardGridState<K>(gridState, scope) }
    val latestItems by rememberUpdatedState(items)
    val latestKeyOf by rememberUpdatedState(key)
    val latestCommit by rememberUpdatedState(onReorderCommit)
    val latestDragEnabled by rememberUpdatedState(dragEnabled)

    LaunchedEffect(allowMotion) {
        dragState.setMotionEnabled(allowMotion)
    }
    LaunchedEffect(items) {
        dragState.reconcileVisibleKeys(items.map(latestKeyOf))
    }

    val activeOrder: List<K>? = when {
        dragState.draggedKey != null -> dragState.workingOrderKeys
        dragState.settlingKey != null -> dragState.settlingOrderKeys
        else -> null
    }
    val displayItems = remember(items, activeOrder) {
        if (activeOrder == null) items else orderItemsByKeys(items, key, activeOrder)
    }
    val visibleKeys = remember(displayItems) { displayItems.map(key) }

    LaunchedEffect(visibleKeys) {
        dragState.removeStaleBounds(visibleKeys.toHashSet())
    }

    // 窗口失焦时取消未完成的拖拽，避免卡在悬浮状态
    val windowInfo = LocalWindowInfo.current
    LaunchedEffect(windowInfo.isWindowFocused) {
        if (!windowInfo.isWindowFocused && dragState.isDragging) {
            dragState.cancelDrag()
        }
    }

    // 组件退出组合时清理活跃拖拽
    DisposableEffect(Unit) {
        onDispose {
            if (dragState.isDragging) dragState.cancelDrag()
        }
    }

    val dragSlopPx = with(density) { 10.dp.toPx() }
    val edgeZonePx = with(density) { 56.dp.toPx() }
    val maxAutoScrollPxPerFrame = with(density) { 14.dp.toPx() }
    val isDark = AppleColors.isDark
    val isWindowResizing = LocalIsWindowResizing.current
    val effectiveItemMotion = allowMotion && !isWindowResizing
    val effectivePlacementMotion = effectiveItemMotion && animatePlacement
    val gridFocusRequester = remember { FocusRequester() }

    Box(
        modifier = modifier
            .onGloballyPositioned { coords ->
                dragState.containerPositionInRoot = coords.positionInRoot()
                dragState.viewportSize = coords.size
            }
            .onPreviewKeyEvent { keyEvent ->
                if (dragState.isDragging && keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.Escape) {
                    dragState.cancelDrag()
                    true
                } else {
                    false
                }
            }
            .focusRequester(gridFocusRequester)
            .focusable()
            .pointerInput(dragSlopPx, edgeZonePx, maxAutoScrollPxPerFrame) {
                var activePointerId: PointerId? = null
                var pressPosition = Offset.Zero
                var candidateKey: K? = null
                var gestureCancelToken = 0

                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        when (event.type) {
                            PointerEventType.Press -> {
                                if (!latestDragEnabled) continue
                                val currentItems = latestItems
                                if (currentItems.size <= 1) continue
                                if (!event.buttons.isPrimaryPressed || event.changes.size != 1 || event.keyboardModifiers.isAltPressed) {
                                    continue
                                }
                                val change = event.changes.first()
                                if (change.isConsumed) continue
                                val keysNow = (dragState.settlingOrderKeys?.let { orderItemsByKeys(currentItems, latestKeyOf, it) } ?: currentItems).map(latestKeyOf)
                                val hitKey = dragState.findHitKey(change.position, keysNow)
                                if (hitKey != null) {
                                    activePointerId = change.id
                                    pressPosition = change.position
                                    candidateKey = hitKey
                                    gestureCancelToken = dragState.cancelToken
                                }
                            }
                            PointerEventType.Move, PointerEventType.Enter -> {
                                val ptrId = activePointerId ?: continue
                                val change = event.changes.firstOrNull { it.id == ptrId } ?: continue
                                if (!event.buttons.isPrimaryPressed) {
                                    if (dragState.isDragging) {
                                        change.consume()
                                        dragState.reconcileVisibleKeys(latestItems.map(latestKeyOf))
                                        dragState.finishDrag(latestCommit)
                                    } else if (dragState.cancelToken != gestureCancelToken) {
                                        change.consume()
                                    }
                                    activePointerId = null
                                    candidateKey = null
                                    continue
                                }
                                if (dragState.isDragging) {
                                    change.consume()
                                    dragState.reconcileVisibleKeys(latestItems.map(latestKeyOf))
                                    dragState.updatePointer(change.position)
                                } else {
                                    if (dragState.cancelToken != gestureCancelToken) {
                                        change.consume()
                                        candidateKey = null
                                        continue
                                    }
                                    val candidate = candidateKey ?: continue
                                    if ((change.position - pressPosition).getDistance() > dragSlopPx) {
                                        val keysNow = (dragState.settlingOrderKeys?.let { orderItemsByKeys(latestItems, latestKeyOf, it) } ?: latestItems).map(latestKeyOf)
                                        if (candidate in keysNow) {
                                            change.consume()
                                            dragState.startDrag(
                                                key = candidate,
                                                pointerInContainer = change.position,
                                                visibleKeys = keysNow,
                                                edgeZonePx = edgeZonePx,
                                                maxAutoScrollPxPerFrame = maxAutoScrollPxPerFrame,
                                            )
                                            runCatching { gridFocusRequester.requestFocus() }
                                        } else {
                                            activePointerId = null
                                            candidateKey = null
                                        }
                                    }
                                }
                            }
                            PointerEventType.Release -> {
                                val ptrId = activePointerId
                                if (ptrId != null) {
                                    val change = event.changes.firstOrNull { it.id == ptrId }
                                    if (dragState.isDragging) {
                                        change?.consume()
                                        dragState.reconcileVisibleKeys(latestItems.map(latestKeyOf))
                                        dragState.finishDrag(latestCommit)
                                    } else if (dragState.cancelToken != gestureCancelToken) {
                                        change?.consume()
                                    }
                                    activePointerId = null
                                    candidateKey = null
                                }
                            }
                            else -> Unit
                        }
                    }
                }
            },
    ) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = gridState,
            modifier = Modifier
                .fillMaxSize()
                .desktopSmoothWheelScroll(gridState),
            contentPadding = contentPadding,
            horizontalArrangement = horizontalArrangement,
            verticalArrangement = verticalArrangement,
        ) {
            items(
                items = displayItems,
                key = key,
                contentType = contentType,
            ) { item ->
                val itemKey = key(item)
                val isDraggedPlaceholder = dragState.draggedKey == itemKey
                val isSettlingHidden = dragState.settlingKey == itemKey
                val accent = itemBorderColor(item)
                val itemModifier = Modifier
                    .animateItem(
                        // 禁用网格项默认淡入，避免保活切页或列表重挂载时全部卡片首帧透明度归零闪黑
                        fadeInSpec = null,
                        placementSpec = if (effectivePlacementMotion) AppMotion.PlacementSpring else null,
                        fadeOutSpec = if (effectiveItemMotion) tween(AppMotion.QuickDurationMs) else null,
                    )
                    .onGloballyPositioned { coords ->
                        val relTopLeft = coords.positionInRoot() - dragState.containerPositionInRoot
                        val rect = Rect(
                            relTopLeft,
                            Size(coords.size.width.toFloat(), coords.size.height.toFloat()),
                        )
                        dragState.updateItemBounds(itemKey, rect)
                    }

                Box(modifier = itemModifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                alpha = if (isDraggedPlaceholder || isSettlingHidden) 0f else 1f
                            },
                    ) {
                        itemContent(
                            item,
                            isDraggedPlaceholder,
                            false,
                            dragState.hasActiveOverlay,
                        )
                    }
                    if (isDraggedPlaceholder) {
                        MagneticDropSlotPlaceholder(
                            accentColor = accent,
                            cornerRadius = cardCornerRadius,
                            isDark = isDark,
                            modifier = Modifier.matchParentSize(),
                        )
                    }
                }
            }
        }

        if (showScrollbar) {
            AppVerticalScrollbar(
                gridState = gridState,
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 2.dp),
            )
        }

        // 顶层浮起卡片叠层
        val overlayKey = dragState.draggedKey ?: dragState.settlingKey
        val overlayItem = if (overlayKey != null) {
            displayItems.firstOrNull { key(it) == overlayKey }
        } else {
            null
        }
        if (overlayItem != null && dragState.overlaySize.width > 1f && dragState.overlaySize.height > 1f) {
            val accent = itemBorderColor(overlayItem)
            val cardShape = RoundedCornerShape(cardCornerRadius)
            val widthDp = with(density) { dragState.overlaySize.width.toDp() }
            val heightDp = with(density) { dragState.overlaySize.height.toDp() }
            val ambientShadow = if (isDark) Color.Black else Color(0xFF141826)
            val spotShadow = if (isDark) Color.Black else accent
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .width(widthDp)
                        .height(heightDp)
                        .graphicsLayer {
                            val topLeft = dragState.overlayTopLeftAnim.value
                            val lift = dragState.liftElevationAnim.value
                            translationX = topLeft.x
                            translationY = topLeft.y
                            scaleX = dragState.liftScaleAnim.value
                            scaleY = dragState.liftScaleAnim.value
                            rotationZ = dragState.tiltDegAnim.value
                            transformOrigin = TransformOrigin.Center
                            shadowElevation = (if (isDark) 22.dp else 18.dp).toPx() * lift
                            shape = cardShape
                            clip = false
                            ambientShadowColor = ambientShadow.copy(alpha = (if (isDark) 0.65f else 0.24f) * lift)
                            spotShadowColor = spotShadow.copy(alpha = (if (isDark) 0.55f else 0.30f) * lift)
                        },
                ) {
                    itemContent(overlayItem, false, true, true)
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .border(
                                width = 1.6.dp,
                                color = accent.copy(alpha = (0.85f * dragState.liftElevationAnim.value).coerceIn(0f, 1f)),
                                shape = cardShape,
                            ),
                    )
                }
            }
        }
    }
}

@Composable
private fun MagneticDropSlotPlaceholder(
    accentColor: Color,
    cornerRadius: Dp,
    isDark: Boolean,
    modifier: Modifier = Modifier,
) {
    val alpha by animateFloatAsState(
        targetValue = 1f,
        animationSpec = tween(durationMillis = AppMotion.QuickDurationMs, easing = AppMotion.EaseOutFluid),
        label = "drag_placeholder_alpha",
    )
    Canvas(modifier = modifier.graphicsLayer { this.alpha = alpha }) {
        val radiusPx = cornerRadius.toPx()
        val corner = CornerRadius(radiusPx, radiusPx)
        drawRoundRect(
            color = accentColor.copy(alpha = if (isDark) 0.10f else 0.08f),
            cornerRadius = corner,
        )
        val strokeWidth = 1.5.dp.toPx()
        val inset = strokeWidth * 0.5f
        drawRoundRect(
            color = accentColor.copy(alpha = if (isDark) 0.65f else 0.55f),
            topLeft = Offset(inset, inset),
            size = Size(
                (size.width - strokeWidth).coerceAtLeast(1f),
                (size.height - strokeWidth).coerceAtLeast(1f),
            ),
            cornerRadius = CornerRadius((radiusPx - inset).coerceAtLeast(1f)),
            style = Stroke(
                width = strokeWidth,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx()), 0f),
            ),
        )
    }
}
