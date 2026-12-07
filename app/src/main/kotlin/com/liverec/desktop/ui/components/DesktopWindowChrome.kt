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
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowScope
import com.liverec.desktop.ui.theme.AppleColors
import java.awt.Cursor
import java.awt.MouseInfo
import java.awt.Rectangle
import java.awt.Window
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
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
)

val LocalWindowChromeActions = compositionLocalOf<WindowChromeActions?> { null }
val LocalWindowDragScope = staticCompositionLocalOf<WindowScope?> { null }

/**
 * 可拖拽窗口顶栏容器（内置双击最大化/还原），无 WindowScope 时零开销透传。
 */
@Composable
fun WindowDragHandleArea(
    modifier: Modifier = Modifier,
    onDoubleClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val scope = LocalWindowDragScope.current
    if (scope == null) {
        Box(modifier = modifier) { content() }
        return
    }
    val doubleClickModifier = if (onDoubleClick != null) {
        Modifier.pointerInput(onDoubleClick) {
            awaitPointerEventScope {
                var lastPressAt = 0L
                var lastPressPos = Offset.Zero
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    if (event.type == PointerEventType.Press) {
                        if (event.changes.any { it.isConsumed }) {
                            lastPressAt = 0L
                            continue
                        }
                        val pos = event.changes.firstOrNull()?.position ?: Offset.Zero
                        val now = System.currentTimeMillis()
                        val withinTime = now - lastPressAt in 40L..340L
                        val withinDist = abs(pos.x - lastPressPos.x) < 10f && abs(pos.y - lastPressPos.y) < 10f
                        if (withinTime && withinDist) {
                            lastPressAt = 0L
                            onDoubleClick()
                        } else {
                            lastPressAt = now
                            lastPressPos = pos
                        }
                    }
                }
            }
        }
    } else {
        Modifier
    }
    scope.WindowDraggableArea(modifier = modifier.then(doubleClickModifier)) {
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
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        CaptionButton(
            description = "最小化窗口",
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

        CaptionButton(
            description = if (actions.isMaximized) "向下还原窗口" else "最大化窗口",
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
            description = "关闭窗口",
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
        onDarkSurface -> if (hovered) Color.White.copy(alpha = 0.14f) else Color.Transparent
        else -> animateHoverWash(hovered = hovered, lightAlpha = 0.07f, darkAlpha = 0.09f)
    }
    val tint = when {
        danger && hovered -> Color.White
        onDarkSurface -> if (hovered) Color.White else Color.White.copy(alpha = 0.78f)
        hovered -> AppleColors.LabelPrimary
        else -> AppleColors.LabelSecondary
    }
    Box(
        modifier = Modifier
            .size(width = 30.dp, height = 26.dp)
            .desktopPressScale(interaction, targetScale = 0.92f)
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
    val cornerSize = 10.dp
    val edgeThickness = 5.dp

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
