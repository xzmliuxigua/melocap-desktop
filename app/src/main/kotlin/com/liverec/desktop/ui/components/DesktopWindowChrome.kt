package com.liverec.desktop.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.areAnyPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowScope
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.theme.AppleColors
import com.sun.jna.Platform
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Frame
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Rectangle
import java.awt.Window
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 一体化无边框窗口控制动作契约。
 * 在无头单测或未传入 Window 时为 null，界面自动退化为普通容器，不占用标题栏按键空间。
 */
@Stable
data class WindowChromeActions(
    val isMaximized: Boolean,
    val onMinimize: () -> Unit,
    val onToggleMaximize: () -> Unit,
    val onClose: () -> Unit,
    val minimizeToTrayOnClose: Boolean = false,
    val onRestoreToBounds: ((Rectangle) -> Unit)? = null,
)

val LocalWindowChromeActions = compositionLocalOf<WindowChromeActions?> { null }
val LocalWindowDragScope = staticCompositionLocalOf<WindowScope?> { null }
val LocalIsWindowResizing = compositionLocalOf { false }
val LocalIsWindowDragging = compositionLocalOf { false }

/**
 * 窗口交互冻结控制器：由 [WindowResizeFreezeHost] 统一提供给边缘缩放手柄与标题栏拖拽区，
 * 在指针按下瞬间（首帧尺寸变化之前）即进入冻结态，松手前绝不因短暂停顿而反复闪烁，
 * 同时兼容 Windows 原生 DWM 拖拽的自动回落检测。
 */
@Stable
class WindowInteractionController internal constructor(
    private val onBeginResize: () -> Unit,
    private val onEndResize: () -> Unit,
    private val onBeginDrag: (native: Boolean) -> Unit,
    private val onEndDrag: () -> Unit,
    private val onCancelNativeDrag: () -> Unit = {},
    private val onWindowMovedCallback: () -> Unit = {},
    internal val lastFloatingSizeProvider: () -> Dimension? = { null },
) {
    fun beginResize() = onBeginResize()
    fun endResize() = onEndResize()
    fun beginDrag() = onBeginDrag(false)
    internal fun beginNativeDrag() = onBeginDrag(true)
    fun endDrag() = onEndDrag()
    internal fun cancelNativeDrag() = onCancelNativeDrag()
    internal fun onWindowMoved() = onWindowMovedCallback()
}

val LocalWindowInteractionController = staticCompositionLocalOf<WindowInteractionController?> { null }

private class WindowInteractionTracker {
    var initialized = false
    var lastSize = IntSize.Zero
    var lastSizeChangeAtNs = 0L
    var activeResizeGestures = 0
    var sizeChangedDuringResizeGesture = false
    var resizeWatcherJob: Job? = null

    var activeDragGestures = 0
    var nativeDragActive = false
    var nativeDragStartedAtNs = 0L
    @Volatile
    var lastMoveAtNs = 0L
    var dragWatcherJob: Job? = null

    @Volatile
    var lastFloatingSize: Dimension? = null
}

private fun isWindowMaximized(window: Window): Boolean {
    val frame = window as? Frame ?: return false
    return (frame.extendedState and Frame.MAXIMIZED_BOTH) != 0
}

/**
 * 窗口交互冻结宿主：
 * - 首帧落位后，在边缘缩放手柄按住期间与尺寸连续变化期间广播 `LocalIsWindowResizing = true`；
 * - 显式手势按住边缘期间（即使光标静止超过 [settleDelayMs]）绝不提前回落，避免重型卡片反复重建；
 * - 同步跟踪标题栏 AWT/Win32 原生拖拽状态并向外广播 `LocalIsWindowDragging`，原生拖拽在
 *   `componentMoved` 静止且主鼠标按键抬起、离开系统移动循环后自动回落。
 */
@Composable
fun WindowResizeFreezeHost(
    modifier: Modifier = Modifier,
    settleDelayMs: Long = 130L,
    content: @Composable () -> Unit,
) {
    WindowResizeFreezeHostImpl(
        modifier = modifier,
        settleDelayMs = settleDelayMs,
        window = LocalWindowDragScope.current?.window,
        primaryButtonDownProvider = WindowsNativeWindowOps::isPrimaryMouseButtonDown,
        nativeMoveSizeProvider = WindowsNativeWindowOps::isInNativeMoveOrSize,
        content = content,
    )
}

@Composable
internal fun WindowResizeFreezeHostImpl(
    modifier: Modifier = Modifier,
    settleDelayMs: Long = 130L,
    window: Window? = null,
    primaryButtonDownProvider: () -> Boolean = WindowsNativeWindowOps::isPrimaryMouseButtonDown,
    nativeMoveSizeProvider: (Window?) -> Boolean = WindowsNativeWindowOps::isInNativeMoveOrSize,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val tracker = remember { WindowInteractionTracker() }
    val isResizingState = remember { mutableStateOf(false) }
    val isDraggingState = remember { mutableStateOf(false) }
    val latestSettleDelayMs by rememberUpdatedState(settleDelayMs)
    val latestWindow by rememberUpdatedState(window)
    val latestPrimaryButtonDown by rememberUpdatedState(primaryButtonDownProvider)
    val latestNativeMoveSize by rememberUpdatedState(nativeMoveSizeProvider)

    fun startResizeSettleWatcher() {
        if (tracker.resizeWatcherJob?.isActive == true) return
        tracker.resizeWatcherJob = scope.launch {
            while (isActive) {
                if (tracker.activeResizeGestures > 0) {
                    // 显式拖动边缘期间永不自动回落，等 endResize() 接管
                    break
                }
                val settleNs = latestSettleDelayMs.coerceAtLeast(1L) * 1_000_000L
                val elapsedNs = System.nanoTime() - tracker.lastSizeChangeAtNs
                val remainingMs = (settleNs - elapsedNs) / 1_000_000L
                if (remainingMs <= 0L) {
                    if (tracker.activeResizeGestures == 0) {
                        isResizingState.value = false
                    }
                    break
                }
                delay(remainingMs.coerceIn(12L, 40L))
            }
            tracker.resizeWatcherJob = null
        }
    }

    fun startNativeDragSettleWatcher() {
        tracker.dragWatcherJob?.cancel()
        tracker.dragWatcherJob = scope.launch {
            while (isActive && tracker.nativeDragActive) {
                delay(20L)
                val buttonDown = latestPrimaryButtonDown()
                val inMoveSize = latestNativeMoveSize(latestWindow)
                if (buttonDown || inMoveSize) {
                    continue
                }
                val nowNs = System.nanoTime()
                val sinceMoveMs = (nowNs - tracker.lastMoveAtNs) / 1_000_000L
                val sinceStartMs = (nowNs - tracker.nativeDragStartedAtNs) / 1_000_000L
                val dragSettleMs = latestSettleDelayMs.coerceIn(40L, 120L)
                if (sinceMoveMs >= dragSettleMs && sinceStartMs >= 35L) {
                    tracker.nativeDragActive = false
                    if (tracker.activeDragGestures == 0) {
                        isDraggingState.value = false
                    }
                    break
                }
            }
            tracker.dragWatcherJob = null
        }
    }

    val controller = remember(scope, tracker) {
        WindowInteractionController(
            onBeginResize = {
                if (tracker.activeResizeGestures == 0) {
                    tracker.sizeChangedDuringResizeGesture = false
                }
                tracker.activeResizeGestures++
                tracker.resizeWatcherJob?.cancel()
                tracker.resizeWatcherJob = null
                if (!isResizingState.value) {
                    isResizingState.value = true
                }
            },
            onEndResize = {
                tracker.activeResizeGestures = (tracker.activeResizeGestures - 1).coerceAtLeast(0)
                if (tracker.activeResizeGestures == 0) {
                    if (!tracker.sizeChangedDuringResizeGesture) {
                        tracker.resizeWatcherJob?.cancel()
                        tracker.resizeWatcherJob = null
                        isResizingState.value = false
                    } else {
                        val settleNs = latestSettleDelayMs.coerceAtLeast(1L) * 1_000_000L
                        val elapsedNs = System.nanoTime() - tracker.lastSizeChangeAtNs
                        if (elapsedNs >= settleNs) {
                            tracker.resizeWatcherJob?.cancel()
                            tracker.resizeWatcherJob = null
                            isResizingState.value = false
                        } else {
                            startResizeSettleWatcher()
                        }
                    }
                }
            },
            onBeginDrag = { isNative ->
                if (isNative) {
                    val now = System.nanoTime()
                    tracker.nativeDragActive = true
                    tracker.nativeDragStartedAtNs = now
                    tracker.lastMoveAtNs = now
                    if (!isDraggingState.value) {
                        isDraggingState.value = true
                    }
                    startNativeDragSettleWatcher()
                } else {
                    tracker.activeDragGestures++
                    if (!isDraggingState.value) {
                        isDraggingState.value = true
                    }
                }
            },
            onEndDrag = {
                tracker.activeDragGestures = (tracker.activeDragGestures - 1).coerceAtLeast(0)
                if (tracker.activeDragGestures == 0 && !tracker.nativeDragActive) {
                    isDraggingState.value = false
                }
            },
            onCancelNativeDrag = {
                tracker.nativeDragActive = false
                tracker.dragWatcherJob?.cancel()
                tracker.dragWatcherJob = null
                if (tracker.activeDragGestures == 0) {
                    isDraggingState.value = false
                }
            },
            onWindowMovedCallback = {
                tracker.lastMoveAtNs = System.nanoTime()
            },
            lastFloatingSizeProvider = {
                tracker.lastFloatingSize?.let { Dimension(it) }
            },
        )
    }

    DisposableEffect(window) {
        if (window != null) {
            if (!isWindowMaximized(window) && window.width >= 980 && window.height >= 640) {
                tracker.lastFloatingSize = Dimension(window.width, window.height)
            }
            val listener = object : ComponentAdapter() {
                override fun componentMoved(e: ComponentEvent?) {
                    tracker.lastMoveAtNs = System.nanoTime()
                }

                override fun componentResized(e: ComponentEvent?) {
                    if (!isWindowMaximized(window) && window.width >= 980 && window.height >= 640) {
                        tracker.lastFloatingSize = Dimension(window.width, window.height)
                    }
                }
            }
            window.addComponentListener(listener)
            onDispose {
                window.removeComponentListener(listener)
            }
        } else {
            onDispose { }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            tracker.resizeWatcherJob?.cancel()
            tracker.resizeWatcherJob = null
            tracker.dragWatcherJob?.cancel()
            tracker.dragWatcherJob = null
        }
    }

    Box(
        modifier = modifier.onSizeChanged { newSize ->
            if (newSize.width <= 0 || newSize.height <= 0) return@onSizeChanged
            if (!tracker.initialized) {
                tracker.initialized = true
                tracker.lastSize = newSize
                return@onSizeChanged
            }
            if (newSize == tracker.lastSize) return@onSizeChanged
            tracker.lastSize = newSize
            tracker.lastSizeChangeAtNs = System.nanoTime()
            if (tracker.activeResizeGestures > 0) {
                tracker.sizeChangedDuringResizeGesture = true
                if (!isResizingState.value) isResizingState.value = true
            } else {
                if (!isResizingState.value) isResizingState.value = true
                startResizeSettleWatcher()
            }
        },
    ) {
        WindowInteractionLocalsScope(
            controller = controller,
            isResizingState = isResizingState,
            isDraggingState = isDraggingState,
            content = content,
        )
    }
}

/**
 * 独立于宿主 `Box` 的轻量 Provider 作用域，直接透传 `content` 引用（避免每帧包裹新 lambda），
 * 使 `LocalIsWindowResizing` / `LocalIsWindowDragging` 切换时仅精准重组订阅它们的叶子组件。
 */
@Composable
private fun WindowInteractionLocalsScope(
    controller: WindowInteractionController,
    isResizingState: androidx.compose.runtime.State<Boolean>,
    isDraggingState: androidx.compose.runtime.State<Boolean>,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalWindowInteractionController provides controller,
        LocalIsWindowResizing provides isResizingState.value,
        LocalIsWindowDragging provides isDraggingState.value,
        content = content,
    )
}

private val DefaultScreenPointerProvider: () -> Point? = {
    runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()
}

internal fun shouldUseWindowsNativeDrag(
    window: Window,
    pointerScreenProvider: () -> Point?,
): Boolean = Platform.isWindows() &&
    window.isDisplayable &&
    pointerScreenProvider === DefaultScreenPointerProvider

/**
 * 可拖拽窗口顶栏容器（内置双击最大化/还原与最大化态拖离还原）：
 * - Windows 真实窗口优先通过 [WindowsNativeWindowOps.beginNativeDrag] 解除 `AWT-Windows`
 *   子画布捕获并移交 DWM 原生拖动循环，消除 Compose/Skiko 帧延迟；
 * - 非 Windows、未挂载窗口或单测注入自定义指针源时自动回退至帧合并 AWT `setLocation`，
 *   确保子按钮点击与双击最大化语义保持完全一致。
 */
@Composable
fun WindowDragHandleArea(
    modifier: Modifier = Modifier,
    onDoubleClick: (() -> Unit)? = null,
    pointerScreenProvider: () -> Point? = DefaultScreenPointerProvider,
    content: @Composable () -> Unit,
) {
    WindowDragHandleAreaImpl(
        modifier = modifier,
        onDoubleClick = onDoubleClick,
        pointerScreenProvider = pointerScreenProvider,
        nativeDragStarter = WindowsNativeWindowOps::beginNativeDrag,
        content = content,
    )
}

@Composable
internal fun WindowDragHandleAreaImpl(
    modifier: Modifier = Modifier,
    onDoubleClick: (() -> Unit)? = null,
    pointerScreenProvider: () -> Point? = DefaultScreenPointerProvider,
    nativeDragStarter: ((Window) -> Boolean)? = WindowsNativeWindowOps::beginNativeDrag,
    nativeDragEligible: ((Window, () -> Point?) -> Boolean) = ::shouldUseWindowsNativeDrag,
    content: @Composable () -> Unit,
) {
    val scope = LocalWindowDragScope.current
    if (scope == null) {
        Box(modifier = modifier) { content() }
        return
    }
    val chromeActions = LocalWindowChromeActions.current
    val interactionController = LocalWindowInteractionController.current
    val latestChromeActions by rememberUpdatedState(chromeActions)
    val latestInteractionController by rememberUpdatedState(interactionController)
    val latestOnDoubleClick by rememberUpdatedState(onDoubleClick)
    val latestMaximized by rememberUpdatedState(chromeActions?.isMaximized == true)
    val latestNativeDragStarter by rememberUpdatedState(nativeDragStarter)
    val latestNativeDragEligible by rememberUpdatedState(nativeDragEligible)
    // 拖拽阈值略大于系统 touchSlop，且放入 UpdatedState 避免跨不同 DPI 屏幕拖拽中途重启 pointerInput。
    val dragSlopPx = maxOf(LocalViewConfiguration.current.touchSlop, with(LocalDensity.current) { 8.dp.toPx() }) +
        with(LocalDensity.current) { 1.dp.toPx() }
    val latestDragSlopPx by rememberUpdatedState(dragSlopPx)
    val window = scope.window

    val dragModifier = Modifier.pointerInput(window, pointerScreenProvider) {
        coroutineScope {
            var pendingLocation: Point? = null
            var lastCommittedLocation: Point? = null
            var moveFlushJob: Job? = null

            fun commitLocation(nx: Int, ny: Int) {
                val last = lastCommittedLocation
                if (last != null && last.x == nx && last.y == ny) return
                window.setLocation(nx, ny)
                if (last == null) {
                    lastCommittedLocation = Point(nx, ny)
                } else {
                    last.setLocation(nx, ny)
                }
            }

            fun scheduleMove(nx: Int, ny: Int) {
                val last = lastCommittedLocation
                if (last != null && last.x == nx && last.y == ny) {
                    pendingLocation = null
                    return
                }
                val target = pendingLocation
                if (target == null) {
                    pendingLocation = Point(nx, ny)
                } else {
                    target.setLocation(nx, ny)
                }
                if (moveFlushJob?.isActive != true) {
                    moveFlushJob = launch {
                        while (true) {
                            withFrameNanos { }
                            val next = pendingLocation ?: break
                            pendingLocation = null
                            commitLocation(next.x, next.y)
                            if (pendingLocation == null) break
                        }
                    }
                }
            }

            fun flushAndStopMove() {
                moveFlushJob?.cancel()
                moveFlushJob = null
                val finalPos = pendingLocation
                pendingLocation = null
                if (finalPos != null) {
                    commitLocation(finalPos.x, finalPos.y)
                }
            }

            fun restoreFromMaximizedForDrag(pressScreen: Point, currentScreen: Point): Rectangle {
                val minW = window.minimumSize.width.coerceAtLeast(980)
                val minH = window.minimumSize.height.coerceAtLeast(640)
                val savedFloating = latestInteractionController?.lastFloatingSizeProvider()
                    ?: Dimension(maxOf(minW, 1160), maxOf(minH, 720))
                val maxBounds = window.bounds
                val workArea = WindowsNativeWindowOps.getScreenWorkAreaForPoint(window, currentScreen)
                val targetBounds = WindowsNativeWindowOps.computeRestoredBoundsForDrag(
                    maxBounds = maxBounds,
                    screenWorkArea = workArea,
                    pressScreen = pressScreen,
                    currentScreen = currentScreen,
                    floatingSize = savedFloating,
                    minSize = Dimension(minW, minH),
                )
                val actions = latestChromeActions
                if (actions?.onRestoreToBounds != null) {
                    actions.onRestoreToBounds.invoke(targetBounds)
                } else {
                    (window as? androidx.compose.ui.awt.ComposeWindow)?.placement = WindowPlacement.Floating
                    if (window !is androidx.compose.ui.awt.ComposeWindow && window is Frame) {
                        window.extendedState = window.extendedState and Frame.MAXIMIZED_BOTH.inv()
                    }
                    window.setBounds(targetBounds.x, targetBounds.y, targetBounds.width, targetBounds.height)
                    if (actions?.isMaximized == true) {
                        actions.onToggleMaximize.invoke()
                    }
                }
                return targetBounds
            }

            try {
                awaitPointerEventScope {
                    var lastUnconsumedReleaseAt = 0L
                    var lastReleaseScreen = Point(Int.MIN_VALUE, Int.MIN_VALUE)
                    var lastReleaseLocal = Offset.Zero
                    while (true) {
                        val down = awaitPointerEvent(PointerEventPass.Main)
                        if (down.type != PointerEventType.Press) continue
                        val buttons = down.buttons
                        val isPrimary = !buttons.isSecondaryPressed &&
                            !buttons.isTertiaryPressed &&
                            (buttons.isPrimaryPressed || !buttons.areAnyPressed)
                        if (!isPrimary || down.changes.any { it.isConsumed }) {
                            lastUnconsumedReleaseAt = 0L
                            continue
                        }
                        val pressLocal = down.changes.firstOrNull()?.position ?: Offset.Zero
                        val pressScreen = pointerScreenProvider()

                        var dragStarted = false
                        var childConsumed = false
                        var nativeDragHandedOff = false
                        var fallbackDragActive = false
                        var activeDragOrigin: Point? = null
                        var startWinLoc = window.location
                        lastCommittedLocation = Point(startWinLoc)
                        try {
                            while (true) {
                                val move = awaitPointerEvent(PointerEventPass.Main)
                                if (move.type == PointerEventType.Release || move.changes.none { it.pressed }) {
                                    if (move.changes.any { it.isConsumed }) {
                                        childConsumed = true
                                    }
                                    break
                                }
                                if (!dragStarted && move.changes.any { it.isConsumed }) {
                                    childConsumed = true
                                    break
                                }
                                if (!dragStarted) {
                                    val moveLocal = move.changes.firstOrNull()?.position ?: continue
                                    if ((moveLocal - pressLocal).getDistance() <= latestDragSlopPx) continue
                                    val origin = pressScreen
                                    if (origin == null) {
                                        lastUnconsumedReleaseAt = 0L
                                        lastReleaseScreen = Point(Int.MIN_VALUE, Int.MIN_VALUE)
                                        break
                                    }
                                    lastUnconsumedReleaseAt = 0L
                                    lastReleaseScreen = Point(Int.MIN_VALUE, Int.MIN_VALUE)

                                    val currentScreen = pointerScreenProvider() ?: origin
                                    if (latestMaximized) {
                                        val restored = restoreFromMaximizedForDrag(origin, currentScreen)
                                        startWinLoc = Point(restored.x, restored.y)
                                        lastCommittedLocation = Point(restored.x, restored.y)
                                        activeDragOrigin = currentScreen
                                    } else {
                                        activeDragOrigin = origin
                                    }

                                    val starter = latestNativeDragStarter
                                    val allowNative = starter != null &&
                                        latestNativeDragEligible(window, pointerScreenProvider)
                                    if (allowNative) {
                                        move.changes.forEach { it.consume() }
                                        latestInteractionController?.beginNativeDrag()
                                        val handedOff = starter.invoke(window)
                                        if (handedOff) {
                                            dragStarted = true
                                            nativeDragHandedOff = true
                                            // Windows 原生拖拽模态循环会消费 WM_LBUTTONUP，立即退出当前按压跟踪
                                            break
                                        }
                                        latestInteractionController?.cancelNativeDrag()
                                        if (!WindowsNativeWindowOps.isPrimaryMouseButtonDown()) {
                                            dragStarted = true
                                            break
                                        }
                                    }

                                    dragStarted = true
                                    fallbackDragActive = true
                                    latestInteractionController?.beginDrag()
                                }
                                val originScreen = activeDragOrigin ?: break
                                move.changes.forEach { it.consume() }
                                val currentScreen = pointerScreenProvider() ?: continue
                                scheduleMove(
                                    startWinLoc.x + (currentScreen.x - originScreen.x),
                                    startWinLoc.y + (currentScreen.y - originScreen.y),
                                )
                            }
                        } finally {
                            flushAndStopMove()
                            if (fallbackDragActive) {
                                latestInteractionController?.endDrag()
                            }
                        }

                        if (!dragStarted && !nativeDragHandedOff) {
                            if (childConsumed) {
                                lastUnconsumedReleaseAt = 0L
                                lastReleaseScreen = Point(Int.MIN_VALUE, Int.MIN_VALUE)
                            } else {
                                val now = System.currentTimeMillis()
                                val releaseScreen = pointerScreenProvider() ?: pressScreen
                                val withinTime = now - lastUnconsumedReleaseAt in 40L..450L
                                val withinLocal = (pressLocal - lastReleaseLocal).getDistance() <= 14f
                                val withinScreen = releaseScreen != null &&
                                    lastReleaseScreen.x != Int.MIN_VALUE &&
                                    abs(releaseScreen.x - lastReleaseScreen.x) < 12 &&
                                    abs(releaseScreen.y - lastReleaseScreen.y) < 12
                                val dblClick = latestOnDoubleClick
                                if (dblClick != null && withinTime && (withinScreen || withinLocal)) {
                                    lastUnconsumedReleaseAt = 0L
                                    lastReleaseScreen = Point(Int.MIN_VALUE, Int.MIN_VALUE)
                                    dblClick()
                                } else {
                                    lastUnconsumedReleaseAt = now
                                    lastReleaseLocal = pressLocal
                                    lastReleaseScreen = releaseScreen?.let(::Point) ?: Point(Int.MIN_VALUE, Int.MIN_VALUE)
                                }
                            }
                        }
                    }
                }
            } finally {
                moveFlushJob?.cancel()
            }
        }
    }

    Box(modifier = modifier.then(dragModifier)) {
        content()
    }
}

/**
 * 极简一体式窗口控制按钮组（最小化 / 最大化还原 / 关闭）。
 */
@Composable
fun WindowCaptionButtons(
    modifier: Modifier = Modifier,
    onDarkSurface: Boolean = false,
) {
    val actions = LocalWindowChromeActions.current ?: return
    val strings = LocalAppStrings.current
    DockScope(preset = DockPreset.CompactToolbar) { captionDock ->
    Row(
        modifier = modifier.dockPointerTrack(captionDock),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        CaptionButton(
            description = strings.windowMinimize,
            tooltip = strings.windowMinimize,
            danger = false,
            onDarkSurface = onDarkSurface,
            onClick = actions.onMinimize,
        ) { tint ->
            Canvas(Modifier.size(11.dp)) {
                val stroke = 1.35.dp.toPx()
                val y = size.height * 0.52f
                drawLine(
                    color = tint,
                    start = Offset(1.dp.toPx(), y),
                    end = Offset(size.width - 1.dp.toPx(), y),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
        }

        val maxDesc = if (actions.isMaximized) strings.windowRestore else strings.windowMaximize
        CaptionButton(
            description = maxDesc,
            tooltip = maxDesc,
            danger = false,
            onDarkSurface = onDarkSurface,
            onClick = actions.onToggleMaximize,
        ) { tint ->
            Canvas(Modifier.size(11.dp)) {
                val stroke = 1.25.dp.toPx()
                if (actions.isMaximized) {
                    val r = CornerRadius(1.8.dp.toPx(), 1.8.dp.toPx())
                    // 后台错位叠框 + 前景主框
                    drawRoundRect(
                        color = tint.copy(alpha = 0.72f),
                        topLeft = Offset(3.dp.toPx(), 1.dp.toPx()),
                        size = Size(7.dp.toPx(), 7.dp.toPx()),
                        cornerRadius = r,
                        style = Stroke(width = stroke),
                    )
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(1.dp.toPx(), 3.dp.toPx()),
                        size = Size(7.dp.toPx(), 7.dp.toPx()),
                        cornerRadius = r,
                        style = Stroke(width = stroke),
                    )
                } else {
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(1.2.dp.toPx(), 1.2.dp.toPx()),
                        size = Size(size.width - 2.4.dp.toPx(), size.height - 2.4.dp.toPx()),
                        cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                        style = Stroke(width = stroke),
                    )
                }
            }
        }

        CaptionButton(
            description = strings.windowClose,
            tooltip = if (actions.minimizeToTrayOnClose) strings.windowMinimizeToTray else strings.windowClose,
            danger = true,
            onDarkSurface = onDarkSurface,
            onClick = actions.onClose,
        ) { tint ->
            Canvas(Modifier.size(10.dp)) {
                val stroke = 1.4.dp.toPx()
                val pad = 1.dp.toPx()
                drawLine(
                    color = tint,
                    start = Offset(pad, pad),
                    end = Offset(size.width - pad, size.height - pad),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tint,
                    start = Offset(size.width - pad, pad),
                    end = Offset(pad, size.height - pad),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
    }
}

@Composable
private fun CaptionButton(
    description: String,
    tooltip: String,
    danger: Boolean,
    onDarkSurface: Boolean = false,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(7.dp)
    val bg = if (danger) {
        animateHoverWash(
            hovered = hovered,
            tint = AppleColors.SystemRed,
            tintAlpha = 0.88f,
        )
    } else {
        Color.Transparent
    }
    val tint = when {
        danger && hovered -> Color.White
        onDarkSurface -> if (hovered) Color.White else Color.White.copy(alpha = 0.78f)
        hovered -> AppleColors.LabelPrimary
        else -> AppleColors.LabelSecondary
    }
    AppTooltip(text = tooltip) {
        Box(
            modifier = Modifier
                .size(width = 30.dp, height = 26.dp)
                .desktopFluidScale(
                    interaction,
                    hoverScale = 1.12f,
                    pressScale = 0.92f,
                    liftDp = 0.dp,
                    dockScaleCap = 1.15f,
                )
                .clip(shape)
                .background(bg)
                .then(
                    if (!danger) {
                        Modifier.cursorRevealGlass(
                            shape = shape,
                            isDarkOverride = if (onDarkSurface) true else null,
                            fillPeakAlpha = if (onDarkSurface) 0.18f else if (AppleColors.isDark) 0.14f else 0.085f,
                            borderPeakAlpha = if (onDarkSurface) 0.56f else if (AppleColors.isDark) 0.52f else 0.40f,
                            minRadiusDp = 28.dp,
                            maxRadiusDp = 38.dp,
                        )
                    } else {
                        Modifier
                    },
                )
                .pointerHoverIcon(PointerIcon.Hand)
                .semantics { contentDescription = description }
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            icon(tint)
        }
    }
}

private const val EDGE_LEFT = WindowsNativeWindowOps.EDGE_LEFT
private const val EDGE_RIGHT = WindowsNativeWindowOps.EDGE_RIGHT
private const val EDGE_TOP = WindowsNativeWindowOps.EDGE_TOP
private const val EDGE_BOTTOM = WindowsNativeWindowOps.EDGE_BOTTOM

// 高刷屏（144Hz/240Hz）自适应节拍：限制单秒 SwapChain 重建次数，同时 60Hz 显示器保持 1:1 逐帧提交。
private const val MIN_RESIZE_COMMIT_INTERVAL_NS = 12_000_000L

/**
 * 无边框浮动窗口的四边四角拖拽缩放热区（严格遵守 980x640 最小安全尺寸）。
 */
@Composable
fun BoxScope.WindowEdgeResizeHandles(
    window: Window?,
    enabled: Boolean,
) {
    WindowEdgeResizeHandlesImpl(
        window = window,
        enabled = enabled,
        pointerScreenProvider = DefaultScreenPointerProvider,
    )
}

@Composable
internal fun BoxScope.WindowEdgeResizeHandlesImpl(
    window: Window?,
    enabled: Boolean,
    pointerScreenProvider: () -> Point? = DefaultScreenPointerProvider,
) {
    if (!enabled || window == null) return
    val cornerSize = 14.dp
    val edgeThickness = 8.dp

    EdgeResizeStrip(
        window = window,
        edgeMask = EDGE_LEFT,
        cursorType = Cursor.W_RESIZE_CURSOR,
        pointerScreenProvider = pointerScreenProvider,
        modifier = Modifier.align(Alignment.CenterStart).padding(vertical = cornerSize).width(edgeThickness).fillMaxHeight(),
    )
    EdgeResizeStrip(
        window = window,
        edgeMask = EDGE_RIGHT,
        cursorType = Cursor.E_RESIZE_CURSOR,
        pointerScreenProvider = pointerScreenProvider,
        modifier = Modifier.align(Alignment.CenterEnd).padding(vertical = cornerSize).width(edgeThickness).fillMaxHeight(),
    )
    EdgeResizeStrip(
        window = window,
        edgeMask = EDGE_TOP,
        cursorType = Cursor.N_RESIZE_CURSOR,
        pointerScreenProvider = pointerScreenProvider,
        modifier = Modifier.align(Alignment.TopCenter).padding(horizontal = cornerSize).fillMaxWidth().height(edgeThickness),
    )
    EdgeResizeStrip(
        window = window,
        edgeMask = EDGE_BOTTOM,
        cursorType = Cursor.S_RESIZE_CURSOR,
        pointerScreenProvider = pointerScreenProvider,
        modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = cornerSize).fillMaxWidth().height(edgeThickness),
    )
    EdgeResizeStrip(
        window = window,
        edgeMask = EDGE_TOP or EDGE_LEFT,
        cursorType = Cursor.NW_RESIZE_CURSOR,
        pointerScreenProvider = pointerScreenProvider,
        modifier = Modifier.align(Alignment.TopStart).size(cornerSize),
    )
    EdgeResizeStrip(
        window = window,
        edgeMask = EDGE_TOP or EDGE_RIGHT,
        cursorType = Cursor.NE_RESIZE_CURSOR,
        pointerScreenProvider = pointerScreenProvider,
        modifier = Modifier.align(Alignment.TopEnd).size(cornerSize),
    )
    EdgeResizeStrip(
        window = window,
        edgeMask = EDGE_BOTTOM or EDGE_LEFT,
        cursorType = Cursor.SW_RESIZE_CURSOR,
        pointerScreenProvider = pointerScreenProvider,
        modifier = Modifier.align(Alignment.BottomStart).size(cornerSize),
    )
    EdgeResizeStrip(
        window = window,
        edgeMask = EDGE_BOTTOM or EDGE_RIGHT,
        cursorType = Cursor.SE_RESIZE_CURSOR,
        pointerScreenProvider = pointerScreenProvider,
        modifier = Modifier.align(Alignment.BottomEnd).size(cornerSize),
    )
}

@Composable
private fun EdgeResizeStrip(
    window: Window,
    edgeMask: Int,
    cursorType: Int,
    pointerScreenProvider: () -> Point?,
    modifier: Modifier,
) {
    val pointerIcon = remember(cursorType) { PointerIcon(Cursor.getPredefinedCursor(cursorType)) }
    val interactionController = LocalWindowInteractionController.current
    val latestInteractionController by rememberUpdatedState(interactionController)
    Box(
        modifier = modifier
            .pointerHoverIcon(pointerIcon)
            .pointerInput(window, edgeMask, pointerScreenProvider) {
                coroutineScope {
                    var flushJob: Job? = null

                    fun boundsEqual(a: Rectangle?, b: Rectangle): Boolean =
                        a != null && a.x == b.x && a.y == b.y && a.width == b.width && a.height == b.height

                    try {
                        awaitPointerEventScope {
                            while (true) {
                                val down = awaitPointerEvent(PointerEventPass.Initial)
                                if (down.type != PointerEventType.Press) continue
                                val buttons = down.buttons
                                val isPrimary = !buttons.isSecondaryPressed &&
                                    !buttons.isTertiaryPressed &&
                                    (buttons.isPrimaryPressed || !buttons.areAnyPressed)
                                if (!isPrimary || down.changes.any { it.isConsumed }) continue
                                down.changes.forEach { it.consume() }

                                // 首帧改变尺寸前立即冻结重型卡片与常驻动效，松手前绝不闪烁回落
                                latestInteractionController?.beginResize()
                                var hasPendingSample = false
                                var finalFlush: (() -> Unit)? = null

                                try {
                                    val preferWin32Physical = Platform.isWindows() &&
                                        window.isDisplayable &&
                                        pointerScreenProvider === DefaultScreenPointerProvider
                                    val physStartCursor = if (preferWin32Physical) {
                                        WindowsNativeWindowOps.getPhysicalCursorPos()
                                    } else {
                                        null
                                    }
                                    val physStartRect = if (physStartCursor != null) {
                                        WindowsNativeWindowOps.getPhysicalWindowRect(window)
                                    } else {
                                        null
                                    }
                                    val usePhysical = physStartCursor != null && physStartRect != null

                                    val startCursor: Point?
                                    val startRect: Rectangle
                                    val minW: Int
                                    val minH: Int
                                    if (usePhysical) {
                                        val (scaleX, scaleY) = WindowsNativeWindowOps.getDpiScale(window)
                                        val minPhys = WindowsNativeWindowOps.computePhysicalMinSize(
                                            minLogicalW = window.minimumSize.width,
                                            minLogicalH = window.minimumSize.height,
                                            scaleX = scaleX,
                                            scaleY = scaleY,
                                        )
                                        startCursor = physStartCursor
                                        startRect = physStartRect!!
                                        minW = minPhys.width
                                        minH = minPhys.height
                                    } else {
                                        startCursor = pointerScreenProvider()
                                        startRect = window.bounds
                                        minW = window.minimumSize.width.coerceAtLeast(980)
                                        minH = window.minimumSize.height.coerceAtLeast(640)
                                    }

                                    if (startCursor == null) {
                                        continue
                                    }

                                    var lastAppliedBounds: Rectangle? = Rectangle(startRect)
                                    var lastCommitFrameNanos = 0L

                                    fun commitBounds(next: Rectangle) {
                                        if (boundsEqual(lastAppliedBounds, next)) return
                                        val applied = if (usePhysical) {
                                            WindowsNativeWindowOps.setPhysicalWindowBounds(
                                                window = window,
                                                x = next.x,
                                                y = next.y,
                                                width = next.width,
                                                height = next.height,
                                            )
                                        } else {
                                            window.setBounds(next.x, next.y, next.width, next.height)
                                            true
                                        }
                                        if (applied) {
                                            val cached = lastAppliedBounds
                                            if (cached == null) {
                                                lastAppliedBounds = Rectangle(next)
                                            } else {
                                                cached.setBounds(next)
                                            }
                                        }
                                    }

                                    fun sampleAndCommitLatest() {
                                        val currentCursor = if (usePhysical) {
                                            WindowsNativeWindowOps.getPhysicalCursorPos()
                                        } else {
                                            pointerScreenProvider()
                                        } ?: return
                                        val next = WindowsNativeWindowOps.computeResizedBounds(
                                            startRect = startRect,
                                            startCursor = startCursor,
                                            currentCursor = currentCursor,
                                            edgeMask = edgeMask,
                                            minW = minW,
                                            minH = minH,
                                        )
                                        commitBounds(next)
                                    }
                                    finalFlush = ::sampleAndCommitLatest

                                    fun scheduleCoalescedResize() {
                                        hasPendingSample = true
                                        if (flushJob?.isActive != true) {
                                            flushJob = launch {
                                                while (hasPendingSample) {
                                                    var frameNanos = 0L
                                                    withFrameNanos { frameNanos = it }
                                                    if (!hasPendingSample) break
                                                    val elapsed = frameNanos - lastCommitFrameNanos
                                                    if (lastCommitFrameNanos != 0L && elapsed in 0L until MIN_RESIZE_COMMIT_INTERVAL_NS) {
                                                        continue
                                                    }
                                                    hasPendingSample = false
                                                    sampleAndCommitLatest()
                                                    lastCommitFrameNanos = frameNanos
                                                }
                                            }
                                        }
                                    }

                                    while (true) {
                                        val move = awaitPointerEvent(PointerEventPass.Initial)
                                        if (move.type == PointerEventType.Release || move.changes.none { it.pressed }) {
                                            break
                                        }
                                        move.changes.forEach { it.consume() }
                                        scheduleCoalescedResize()
                                    }
                                } finally {
                                    flushJob?.cancel()
                                    flushJob = null
                                    if (hasPendingSample) {
                                        hasPendingSample = false
                                        finalFlush?.invoke()
                                    }
                                    latestInteractionController?.endResize()
                                }
                            }
                        }
                    } finally {
                        flushJob?.cancel()
                    }
                }
            },
    )
}
