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
import androidx.compose.ui.window.WindowScope
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.theme.AppleColors
import java.awt.Cursor
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Rectangle
import java.awt.Window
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
)

val LocalWindowChromeActions = compositionLocalOf<WindowChromeActions?> { null }
val LocalWindowDragScope = staticCompositionLocalOf<WindowScope?> { null }
val LocalIsWindowResizing = compositionLocalOf { false }

private class ResizeFreezeTracker {
    var initialized = false
    var lastSize = IntSize.Zero
    var lastChangeAtNs = 0L
    var watcherJob: Job? = null
}

/**
 * 窗口尺寸变化监听宿主：首帧落位后，在连续拉伸期间向外广播 `LocalIsWindowResizing = true`，
 * 静止超过 [settleDelayMs] 后自动恢复，中间帧不写 Compose 快照状态以保证零掉帧。
 */
@Composable
fun WindowResizeFreezeHost(
    modifier: Modifier = Modifier,
    settleDelayMs: Long = 130L,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val tracker = remember { ResizeFreezeTracker() }
    var isResizing by remember { mutableStateOf(false) }
    val latestSettleDelayMs by rememberUpdatedState(settleDelayMs)

    DisposableEffect(Unit) {
        onDispose {
            tracker.watcherJob?.cancel()
            tracker.watcherJob = null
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
            tracker.lastChangeAtNs = System.nanoTime()
            if (!isResizing) {
                isResizing = true
                tracker.watcherJob?.cancel()
                tracker.watcherJob = scope.launch {
                    while (isActive) {
                        val settleNs = latestSettleDelayMs.coerceAtLeast(1L) * 1_000_000L
                        val elapsedNs = System.nanoTime() - tracker.lastChangeAtNs
                        val remainingMs = (settleNs - elapsedNs) / 1_000_000L
                        if (remainingMs <= 0L) {
                            isResizing = false
                            break
                        }
                        delay(remainingMs.coerceIn(12L, 40L))
                    }
                    tracker.watcherJob = null
                }
            }
        },
    ) {
        CompositionLocalProvider(LocalIsWindowResizing provides isResizing) {
            content()
        }
    }
}

private val DefaultScreenPointerProvider: () -> Point? = {
    runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()
}

/**
 * 可拖拽窗口顶栏容器（内置双击最大化/还原），使用屏幕绝对坐标与帧合并更新，
 * 避免 Win32 子画布捕获拦截导致无法拖动，同时确保子按钮点击事件不被抢占。
 */
@Composable
fun WindowDragHandleArea(
    modifier: Modifier = Modifier,
    onDoubleClick: (() -> Unit)? = null,
    pointerScreenProvider: () -> Point? = DefaultScreenPointerProvider,
    content: @Composable () -> Unit,
) {
    val scope = LocalWindowDragScope.current
    if (scope == null) {
        Box(modifier = modifier) { content() }
        return
    }
    val chromeActions = LocalWindowChromeActions.current
    val latestOnDoubleClick by rememberUpdatedState(onDoubleClick)
    val latestMaximized by rememberUpdatedState(chromeActions?.isMaximized == true)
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
                        var activeDragOrigin: Point? = null
                        val startWinLoc = window.location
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
                                    if (latestMaximized || origin == null) {
                                        lastUnconsumedReleaseAt = 0L
                                        break
                                    }
                                    activeDragOrigin = origin
                                    dragStarted = true
                                    lastUnconsumedReleaseAt = 0L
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
                        }

                        if (!dragStarted) {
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
    Row(
        modifier = modifier,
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
    val bg = when {
        danger -> animateHoverWash(
            hovered = hovered,
            tint = AppleColors.SystemRed,
            tintAlpha = 0.88f,
        )
        onDarkSurface -> animateHoverWash(
            hovered = hovered,
            tint = Color.White,
            tintAlpha = 0.14f,
        )
        else -> animateHoverWash(hovered = hovered, lightAlpha = 0.07f, darkAlpha = 0.09f)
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
                .desktopPressScale(interaction, targetScale = 0.96f)
                .clip(shape)
                .background(bg)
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

private const val EDGE_LEFT = 1
private const val EDGE_RIGHT = 2
private const val EDGE_TOP = 4
private const val EDGE_BOTTOM = 8

/**
 * 无边框浮动窗口的四边四角拖拽缩放热区（严格遵守 980x640 最小安全尺寸）。
 */
@Composable
fun BoxScope.WindowEdgeResizeHandles(
    window: Window?,
    enabled: Boolean,
) {
    if (!enabled || window == null) return
    val cornerSize = 14.dp
    val edgeThickness = 8.dp

    EdgeResizeStrip(
        window = window,
        edgeMask = EDGE_LEFT,
        cursorType = Cursor.W_RESIZE_CURSOR,
        modifier = Modifier.align(Alignment.CenterStart).padding(vertical = cornerSize).width(edgeThickness).fillMaxHeight(),
    )
    EdgeResizeStrip(
        window = window,
        edgeMask = EDGE_RIGHT,
        cursorType = Cursor.E_RESIZE_CURSOR,
        modifier = Modifier.align(Alignment.CenterEnd).padding(vertical = cornerSize).width(edgeThickness).fillMaxHeight(),
    )
    EdgeResizeStrip(
        window = window,
        edgeMask = EDGE_TOP,
        cursorType = Cursor.N_RESIZE_CURSOR,
        modifier = Modifier.align(Alignment.TopCenter).padding(horizontal = cornerSize).fillMaxWidth().height(edgeThickness),
    )
    EdgeResizeStrip(
        window = window,
        edgeMask = EDGE_BOTTOM,
        cursorType = Cursor.S_RESIZE_CURSOR,
        modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = cornerSize).fillMaxWidth().height(edgeThickness),
    )
    EdgeResizeStrip(
        window = window,
        edgeMask = EDGE_TOP or EDGE_LEFT,
        cursorType = Cursor.NW_RESIZE_CURSOR,
        modifier = Modifier.align(Alignment.TopStart).size(cornerSize),
    )
    EdgeResizeStrip(
        window = window,
        edgeMask = EDGE_TOP or EDGE_RIGHT,
        cursorType = Cursor.NE_RESIZE_CURSOR,
        modifier = Modifier.align(Alignment.TopEnd).size(cornerSize),
    )
    EdgeResizeStrip(
        window = window,
        edgeMask = EDGE_BOTTOM or EDGE_LEFT,
        cursorType = Cursor.SW_RESIZE_CURSOR,
        modifier = Modifier.align(Alignment.BottomStart).size(cornerSize),
    )
    EdgeResizeStrip(
        window = window,
        edgeMask = EDGE_BOTTOM or EDGE_RIGHT,
        cursorType = Cursor.SE_RESIZE_CURSOR,
        modifier = Modifier.align(Alignment.BottomEnd).size(cornerSize),
    )
}

@Composable
private fun EdgeResizeStrip(
    window: Window,
    edgeMask: Int,
    cursorType: Int,
    modifier: Modifier,
) {
    val pointerIcon = remember(cursorType) { PointerIcon(Cursor.getPredefinedCursor(cursorType)) }
    Box(
        modifier = modifier
            .pointerHoverIcon(pointerIcon)
            .pointerInput(window, edgeMask) {
                coroutineScope {
                    var pendingBounds: Rectangle? = null
                    var lastAppliedBounds: Rectangle? = null
                    var flushJob: Job? = null

                    fun boundsEqual(a: Rectangle?, nx: Int, ny: Int, nw: Int, nh: Int): Boolean =
                        a != null && a.x == nx && a.y == ny && a.width == nw && a.height == nh

                    fun commitBounds(nx: Int, ny: Int, nw: Int, nh: Int) {
                        if (boundsEqual(lastAppliedBounds, nx, ny, nw, nh)) return
                        window.setBounds(nx, ny, nw, nh)
                        val applied = lastAppliedBounds
                        if (applied == null) {
                            lastAppliedBounds = Rectangle(nx, ny, nw, nh)
                        } else {
                            applied.setBounds(nx, ny, nw, nh)
                        }
                    }

                    fun scheduleBoundsCommit(nx: Int, ny: Int, nw: Int, nh: Int) {
                        if (boundsEqual(lastAppliedBounds, nx, ny, nw, nh)) {
                            pendingBounds = null
                            return
                        }
                        val target = pendingBounds
                        if (target == null) {
                            pendingBounds = Rectangle(nx, ny, nw, nh)
                        } else {
                            target.setBounds(nx, ny, nw, nh)
                        }
                        if (flushJob?.isActive != true) {
                            flushJob = launch {
                                while (true) {
                                    withFrameNanos { }
                                    val next = pendingBounds ?: break
                                    pendingBounds = null
                                    commitBounds(next.x, next.y, next.width, next.height)
                                    if (pendingBounds == null) break
                                }
                            }
                        }
                    }

                    fun flushRemainingAndStop() {
                        flushJob?.cancel()
                        flushJob = null
                        val finalTarget = pendingBounds
                        pendingBounds = null
                        if (finalTarget != null) {
                            commitBounds(finalTarget.x, finalTarget.y, finalTarget.width, finalTarget.height)
                        }
                    }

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
                                val startPoint = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull() ?: continue
                                val startBounds = window.bounds
                                lastAppliedBounds = Rectangle(startBounds)
                                val minW = window.minimumSize.width.coerceAtLeast(980)
                                val minH = window.minimumSize.height.coerceAtLeast(640)

                                try {
                                    while (true) {
                                        val move = awaitPointerEvent(PointerEventPass.Initial)
                                        if (move.changes.none { it.pressed }) break
                                        move.changes.forEach { it.consume() }
                                        val currentPoint = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull() ?: continue
                                        val dx = currentPoint.x - startPoint.x
                                        val dy = currentPoint.y - startPoint.y

                                        var nx = startBounds.x
                                        var ny = startBounds.y
                                        var nw = startBounds.width
                                        var nh = startBounds.height

                                        if ((edgeMask and EDGE_LEFT) != 0) {
                                            val nextW = (startBounds.width - dx).coerceAtLeast(minW)
                                            nx = startBounds.x + (startBounds.width - nextW)
                                            nw = nextW
                                        }
                                        if ((edgeMask and EDGE_RIGHT) != 0) {
                                            nw = (startBounds.width + dx).coerceAtLeast(minW)
                                        }
                                        if ((edgeMask and EDGE_TOP) != 0) {
                                            val nextH = (startBounds.height - dy).coerceAtLeast(minH)
                                            ny = startBounds.y + (startBounds.height - nextH)
                                            nh = nextH
                                        }
                                        if ((edgeMask and EDGE_BOTTOM) != 0) {
                                            nh = (startBounds.height + dy).coerceAtLeast(minH)
                                        }
                                        scheduleBoundsCommit(nx, ny, nw, nh)
                                    }
                                } finally {
                                    flushRemainingAndStop()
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
