package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.danmaku.ChatResizeHandle
import com.liverec.desktop.danmaku.DanmakuChatLayout
import com.liverec.desktop.danmaku.DanmakuChatMetrics
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import java.awt.Cursor
import kotlin.math.roundToInt

/**
 * 悬浮聊天流可视化位置与大小调整叠层（播放器、剪辑预览与系统设置小画布共用）。
 *
 * - 支持直接拖动框体平移（带画幅安全钳位与默认边距/居中轻磁吸）；
 * - 支持 4 角 + 4 边共 8 个缩放手柄，拉伸任意一侧时对侧边界严格锚定；
 * - 框内与操作条全量消费指针按下/抬起，绝不误触发底层播放暂停或长按倍速；
 * - 拖动过程仅通过 [onStylePreview] 走内存刷新，松手时通过 [onStyleCommit] 统一落盘。
 */
@Composable
fun DanmakuChatAdjustOverlay(
    viewportRect: Rect,
    style: DanmakuStyleConfig,
    onStylePreview: (DanmakuStyleConfig) -> Unit,
    onStyleCommit: (DanmakuStyleConfig) -> Unit,
    onReset: () -> Unit,
    onDone: (() -> Unit)? = null,
    showToolbar: Boolean = true,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    if (viewportRect.width <= 1f || viewportRect.height <= 1f) return
    val cleanStyle = remember(style) { style.sanitized() }
    val metrics = remember(viewportRect, cleanStyle) {
        DanmakuChatLayout.metricsFor(
            videoLeft = viewportRect.left,
            videoTop = viewportRect.top,
            videoWidth = viewportRect.width,
            videoHeight = viewportRect.height,
            style = cleanStyle,
        )
    }

    val density = LocalDensity.current
    val latestStyle by rememberUpdatedState(cleanStyle)
    val latestMetrics by rememberUpdatedState(metrics)
    val latestViewport by rememberUpdatedState(viewportRect)
    val latestPreview by rememberUpdatedState(onStylePreview)
    val latestCommit by rememberUpdatedState(onStyleCommit)
    val latestReset by rememberUpdatedState(onReset)

    var dragging by remember { mutableStateOf(false) }

    val boxOrigin = Offset(metrics.panelLeft, metrics.panelTop)
    val latestBoxOrigin by rememberUpdatedState(boxOrigin)
    val boxWdp = with(density) { metrics.columnWidth.coerceAtLeast(1f).toDp() }
    val boxHdp = with(density) { metrics.panelHeight.coerceAtLeast(1f).toDp() }
    val cornerHitPx = with(density) { (if (compact) 16.dp else 22.dp).toPx() }
    val edgeThickPx = with(density) { (if (compact) 10.dp else 14.dp).toPx() }
    val edgeLenPx = with(density) { (if (compact) 24.dp else 36.dp).toPx() }
    val accent = EditorColors.Accent

    BoxWithConstraints(modifier = modifier.fillMaxSize().testTag("danmaku-chat-adjust-layer")) {
        val containerW = if (constraints.hasBoundedWidth) constraints.maxWidth.toFloat() else viewportRect.right
        val containerH = if (constraints.hasBoundedHeight) constraints.maxHeight.toFloat() else viewportRect.bottom
        // 1. 聊天流交互主框（拖拽移动 + 双击复位 + 顶部渐隐区辅助虚线）
        val boxShape = RoundedCornerShape(8.dp)
        Box(
            modifier = Modifier
                .offset { IntOffset(metrics.panelLeft.roundToInt(), metrics.panelTop.roundToInt()) }
                .size(width = boxWdp, height = boxHdp)
                .clip(boxShape)
                .background(accent.copy(alpha = if (dragging) 0.14f else 0.08f))
                .border(
                    width = if (dragging) 1.8.dp else 1.4.dp,
                    color = accent.copy(alpha = if (dragging) 0.96f else 0.84f),
                    shape = boxShape,
                )
                .drawBehind {
                    if (metrics.fadeHeightPx > 12f && metrics.fadeHeightPx < size.height - 8f) {
                        drawLine(
                            color = accent.copy(alpha = 0.42f),
                            start = Offset(6f, metrics.fadeHeightPx),
                            end = Offset(size.width - 6f, metrics.fadeHeightPx),
                            strokeWidth = 1f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                        )
                    }
                }
                .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR)))
                .pointerInput(Unit) {
                    var dragStartPointer = Offset.Zero
                    var startMetrics: DanmakuChatMetrics? = null
                    var startStyle: DanmakuStyleConfig? = null
                    var lastDraft: DanmakuStyleConfig? = null
                    detectDragGestures(
                        onDragStart = { local ->
                            dragging = true
                            dragStartPointer = latestBoxOrigin + local
                            startMetrics = latestMetrics
                            startStyle = latestStyle
                            lastDraft = latestStyle
                        },
                        onDragEnd = {
                            dragging = false
                            lastDraft?.let { latestCommit(it) }
                            startMetrics = null
                            startStyle = null
                            lastDraft = null
                        },
                        onDragCancel = {
                            dragging = false
                            lastDraft?.let { latestCommit(it) }
                            startMetrics = null
                            startStyle = null
                            lastDraft = null
                        },
                        onDrag = { change, _ ->
                            val baseMetrics = startMetrics ?: return@detectDragGestures
                            val baseStyle = startStyle ?: return@detectDragGestures
                            change.consume()
                            val currentPointer = latestBoxOrigin + change.position
                            val totalDx = currentPointer.x - dragStartPointer.x
                            val totalDy = currentPointer.y - dragStartPointer.y
                            val vp = latestViewport
                            val updated = DanmakuChatLayout.applyDragMove(
                                startMetrics = baseMetrics,
                                totalDxPx = totalDx,
                                totalDyPx = totalDy,
                                videoLeft = vp.left,
                                videoTop = vp.top,
                                videoWidth = vp.width,
                                videoHeight = vp.height,
                                style = baseStyle,
                            )
                            lastDraft = updated
                            latestPreview(updated)
                        },
                    )
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { /* 消费框内单击，防止穿透播放/暂停 */ },
                        onDoubleTap = { latestReset() },
                    )
                }
                .testTag("danmaku-chat-adjust-box"),
        ) {
            if (!compact) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.62f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.OpenWith,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(11.dp),
                    )
                    Text(
                        text = tr("拖动移位 · 双击复位"),
                        fontFamily = DesktopFontFamily,
                        color = Color.White.copy(alpha = 0.90f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        // 2. 四条边缩放手柄（上、下、左、右）
        val midX = (metrics.panelLeft + metrics.panelRight) * 0.5f
        val midY = (metrics.panelTop + metrics.panelBottom) * 0.5f
        val availH = (metrics.panelHeight - cornerHitPx).coerceAtLeast(12f)
        val availW = (metrics.columnWidth - cornerHitPx).coerceAtLeast(12f)
        val hEdgeLen = minOf(edgeLenPx, availW)
        val vEdgeLen = minOf(edgeLenPx, availH)

        ChatEdgeHandle(
            handle = ChatResizeHandle.TOP,
            originPx = Offset(midX - hEdgeLen * 0.5f, metrics.panelTop - edgeThickPx * 0.5f),
            widthPx = hEdgeLen,
            heightPx = edgeThickPx,
            horizontal = true,
            compact = compact,
            latestMetrics = latestMetrics,
            latestStyle = latestStyle,
            latestViewport = latestViewport,
            onDraggingChange = { dragging = it },
            onPreview = latestPreview,
            onCommit = latestCommit,
        )
        ChatEdgeHandle(
            handle = ChatResizeHandle.BOTTOM,
            originPx = Offset(midX - hEdgeLen * 0.5f, metrics.panelBottom - edgeThickPx * 0.5f),
            widthPx = hEdgeLen,
            heightPx = edgeThickPx,
            horizontal = true,
            compact = compact,
            latestMetrics = latestMetrics,
            latestStyle = latestStyle,
            latestViewport = latestViewport,
            onDraggingChange = { dragging = it },
            onPreview = latestPreview,
            onCommit = latestCommit,
        )
        ChatEdgeHandle(
            handle = ChatResizeHandle.LEFT,
            originPx = Offset(metrics.panelLeft - edgeThickPx * 0.5f, midY - vEdgeLen * 0.5f),
            widthPx = edgeThickPx,
            heightPx = vEdgeLen,
            horizontal = false,
            compact = compact,
            latestMetrics = latestMetrics,
            latestStyle = latestStyle,
            latestViewport = latestViewport,
            onDraggingChange = { dragging = it },
            onPreview = latestPreview,
            onCommit = latestCommit,
        )
        ChatEdgeHandle(
            handle = ChatResizeHandle.RIGHT,
            originPx = Offset(metrics.panelRight - edgeThickPx * 0.5f, midY - vEdgeLen * 0.5f),
            widthPx = edgeThickPx,
            heightPx = vEdgeLen,
            horizontal = false,
            compact = compact,
            latestMetrics = latestMetrics,
            latestStyle = latestStyle,
            latestViewport = latestViewport,
            onDraggingChange = { dragging = it },
            onPreview = latestPreview,
            onCommit = latestCommit,
        )

        // 3. 四个角缩放手柄（左上、右上、左下、右下）
        val halfCorner = cornerHitPx * 0.5f
        listOf(
            ChatResizeHandle.TOP_LEFT to Offset(metrics.panelLeft - halfCorner, metrics.panelTop - halfCorner),
            ChatResizeHandle.TOP_RIGHT to Offset(metrics.panelRight - halfCorner, metrics.panelTop - halfCorner),
            ChatResizeHandle.BOTTOM_LEFT to Offset(metrics.panelLeft - halfCorner, metrics.panelBottom - halfCorner),
            ChatResizeHandle.BOTTOM_RIGHT to Offset(metrics.panelRight - halfCorner, metrics.panelBottom - halfCorner),
        ).forEach { (handle, origin) ->
            ChatCornerHandle(
                handle = handle,
                originPx = origin,
                hitSizePx = cornerHitPx,
                compact = compact,
                latestMetrics = latestMetrics,
                latestStyle = latestStyle,
                latestViewport = latestViewport,
                onDraggingChange = { dragging = it },
                onPreview = latestPreview,
                onCommit = latestCommit,
            )
        }

        // 4. 顶部居中紧凑操作条（按外层容器宽钳位，竖屏/窄画幅下绝不裁切「完成」按钮）
        if (showToolbar) {
            var toolbarSize by remember { mutableStateOf(IntSize.Zero) }
            val topInsetPx = with(density) { 10.dp.toPx() }
            val safeContainerW = containerW.coerceAtLeast(viewportRect.right)
            val safeContainerH = containerH.coerceAtLeast(viewportRect.bottom)
            val maxToolbarX = (safeContainerW - toolbarSize.width - 8f).coerceAtLeast(8f)
            val desiredX = viewportRect.left + (viewportRect.width - toolbarSize.width) * 0.5f
            val toolbarX = desiredX.coerceIn(8f, maxToolbarX)
            val maxToolbarY = (safeContainerH - 40f).coerceAtLeast(4f)
            val toolbarY = (viewportRect.top + topInsetPx).coerceIn(4f, maxToolbarY)
            val widthPct = (cleanStyle.chatWidthRatio * 100f).roundToInt()
            val heightPct = (cleanStyle.areaRatio * 100f).roundToInt()
            val posText = if (cleanStyle.hasCustomChatPosition) {
                val xPct = (((metrics.panelLeft - viewportRect.left) / viewportRect.width) * 100f).roundToInt().coerceIn(0, 100)
                val yPct = (((metrics.panelTop - viewportRect.top) / viewportRect.height) * 100f).roundToInt().coerceIn(0, 100)
                "X $xPct% · Y $yPct%"
            } else {
                tr("默认右下")
            }
            val readoutText = if (safeContainerW < 340f) {
                "$widthPct%×$heightPct%"
            } else {
                tr("宽 {0}% · 高 {1}% · {2}", widthPct, heightPct, posText)
            }

            val barShape = RoundedCornerShape(10.dp)
            Row(
                modifier = Modifier
                    .offset { IntOffset(toolbarX.roundToInt(), toolbarY.roundToInt()) }
                    .onSizeChanged { toolbarSize = it }
                    .clip(barShape)
                    .background(EditorColors.OverlaySurface.copy(alpha = 0.94f))
                    .border(0.9.dp, EditorColors.Divider, barShape)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            do {
                                val ev = awaitPointerEvent()
                                ev.changes.forEach { if (!it.pressed) it.consume() }
                            } while (ev.changes.any { it.pressed })
                        }
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .testTag("danmaku-chat-adjust-toolbar"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = readoutText,
                    style = TabularNumberStyle,
                    fontFamily = DesktopFontFamily,
                    color = EditorColors.TextPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(EditorColors.Raised)
                        .border(0.7.dp, EditorColors.Divider, RoundedCornerShape(6.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(role = Role.Button, onClick = onReset)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("danmaku-chat-adjust-reset"),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            tint = EditorColors.TextSecondary,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = tr("恢复默认"),
                            fontFamily = DesktopFontFamily,
                            color = EditorColors.TextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                if (onDone != null) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(accent)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(role = Role.Button, onClick = onDone)
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                            .testTag("danmaku-chat-adjust-done"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = tr("完成"),
                                fontFamily = DesktopFontFamily,
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatCornerHandle(
    handle: ChatResizeHandle,
    originPx: Offset,
    hitSizePx: Float,
    compact: Boolean,
    latestMetrics: DanmakuChatMetrics,
    latestStyle: DanmakuStyleConfig,
    latestViewport: Rect,
    onDraggingChange: (Boolean) -> Unit,
    onPreview: (DanmakuStyleConfig) -> Unit,
    onCommit: (DanmakuStyleConfig) -> Unit,
) {
    val density = LocalDensity.current
    val currentOrigin by rememberUpdatedState(originPx)
    val currentMetrics by rememberUpdatedState(latestMetrics)
    val currentStyle by rememberUpdatedState(latestStyle)
    val currentViewport by rememberUpdatedState(latestViewport)
    val currentDraggingChange by rememberUpdatedState(onDraggingChange)
    val currentPreview by rememberUpdatedState(onPreview)
    val currentCommit by rememberUpdatedState(onCommit)

    val hitDp = with(density) { hitSizePx.toDp() }
    val dotDp = if (compact) 8.dp else 10.dp
    val accent = EditorColors.Accent

    Box(
        modifier = Modifier
            .offset { IntOffset(originPx.x.roundToInt(), originPx.y.roundToInt()) }
            .size(hitDp)
            .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(cursorTypeFor(handle))))
            .pointerInput(handle) {
                var startPointer = Offset.Zero
                var startMetrics: DanmakuChatMetrics? = null
                var startStyle: DanmakuStyleConfig? = null
                var lastDraft: DanmakuStyleConfig? = null
                detectDragGestures(
                    onDragStart = { local ->
                        currentDraggingChange(true)
                        startPointer = currentOrigin + local
                        startMetrics = currentMetrics
                        startStyle = currentStyle
                        lastDraft = currentStyle
                    },
                    onDragEnd = {
                        currentDraggingChange(false)
                        lastDraft?.let { currentCommit(it) }
                        startMetrics = null
                        startStyle = null
                        lastDraft = null
                    },
                    onDragCancel = {
                        currentDraggingChange(false)
                        lastDraft?.let { currentCommit(it) }
                        startMetrics = null
                        startStyle = null
                        lastDraft = null
                    },
                    onDrag = { change, _ ->
                        val baseMetrics = startMetrics ?: return@detectDragGestures
                        val baseStyle = startStyle ?: return@detectDragGestures
                        change.consume()
                        val nowPointer = currentOrigin + change.position
                        val vp = currentViewport
                        val updated = DanmakuChatLayout.applyResizeHandle(
                            handle = handle,
                            startMetrics = baseMetrics,
                            totalDxPx = nowPointer.x - startPointer.x,
                            totalDyPx = nowPointer.y - startPointer.y,
                            videoLeft = vp.left,
                            videoTop = vp.top,
                            videoWidth = vp.width,
                            videoHeight = vp.height,
                            style = baseStyle,
                        )
                        lastDraft = updated
                        currentPreview(updated)
                    },
                )
            }
            .pointerInput(handle) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val ev = awaitPointerEvent()
                        ev.changes.forEach { if (!it.pressed) it.consume() }
                    } while (ev.changes.any { it.pressed })
                }
            }
            .testTag("danmaku-chat-handle-${handle.id}"),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(dotDp)
                .clip(CircleShape)
                .background(Color.White)
                .border(1.8.dp, accent, CircleShape),
        )
    }
}

@Composable
private fun ChatEdgeHandle(
    handle: ChatResizeHandle,
    originPx: Offset,
    widthPx: Float,
    heightPx: Float,
    horizontal: Boolean,
    compact: Boolean,
    latestMetrics: DanmakuChatMetrics,
    latestStyle: DanmakuStyleConfig,
    latestViewport: Rect,
    onDraggingChange: (Boolean) -> Unit,
    onPreview: (DanmakuStyleConfig) -> Unit,
    onCommit: (DanmakuStyleConfig) -> Unit,
) {
    val density = LocalDensity.current
    val currentOrigin by rememberUpdatedState(originPx)
    val currentMetrics by rememberUpdatedState(latestMetrics)
    val currentStyle by rememberUpdatedState(latestStyle)
    val currentViewport by rememberUpdatedState(latestViewport)
    val currentDraggingChange by rememberUpdatedState(onDraggingChange)
    val currentPreview by rememberUpdatedState(onPreview)
    val currentCommit by rememberUpdatedState(onCommit)

    val wDp = with(density) { widthPx.coerceAtLeast(1f).toDp() }
    val hDp = with(density) { heightPx.coerceAtLeast(1f).toDp() }
    val accent = EditorColors.Accent

    Box(
        modifier = Modifier
            .offset { IntOffset(originPx.x.roundToInt(), originPx.y.roundToInt()) }
            .size(width = wDp, height = hDp)
            .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(cursorTypeFor(handle))))
            .pointerInput(handle) {
                var startPointer = Offset.Zero
                var startMetrics: DanmakuChatMetrics? = null
                var startStyle: DanmakuStyleConfig? = null
                var lastDraft: DanmakuStyleConfig? = null
                detectDragGestures(
                    onDragStart = { local ->
                        currentDraggingChange(true)
                        startPointer = currentOrigin + local
                        startMetrics = currentMetrics
                        startStyle = currentStyle
                        lastDraft = currentStyle
                    },
                    onDragEnd = {
                        currentDraggingChange(false)
                        lastDraft?.let { currentCommit(it) }
                        startMetrics = null
                        startStyle = null
                        lastDraft = null
                    },
                    onDragCancel = {
                        currentDraggingChange(false)
                        lastDraft?.let { currentCommit(it) }
                        startMetrics = null
                        startStyle = null
                        lastDraft = null
                    },
                    onDrag = { change, _ ->
                        val baseMetrics = startMetrics ?: return@detectDragGestures
                        val baseStyle = startStyle ?: return@detectDragGestures
                        change.consume()
                        val nowPointer = currentOrigin + change.position
                        val vp = currentViewport
                        val updated = DanmakuChatLayout.applyResizeHandle(
                            handle = handle,
                            startMetrics = baseMetrics,
                            totalDxPx = nowPointer.x - startPointer.x,
                            totalDyPx = nowPointer.y - startPointer.y,
                            videoLeft = vp.left,
                            videoTop = vp.top,
                            videoWidth = vp.width,
                            videoHeight = vp.height,
                            style = baseStyle,
                        )
                        lastDraft = updated
                        currentPreview(updated)
                    },
                )
            }
            .pointerInput(handle) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val ev = awaitPointerEvent()
                        ev.changes.forEach { if (!it.pressed) it.consume() }
                    } while (ev.changes.any { it.pressed })
                }
            }
            .testTag("danmaku-chat-handle-${handle.id}"),
        contentAlignment = Alignment.Center,
    ) {
        val pillModifier = if (horizontal) {
            Modifier.width(if (compact) 16.dp else 22.dp).height(if (compact) 3.dp else 4.dp)
        } else {
            Modifier.width(if (compact) 3.dp else 4.dp).height(if (compact) 16.dp else 22.dp)
        }
        Box(
            modifier = pillModifier
                .clip(RoundedCornerShape(999.dp))
                .background(Color.White)
                .border(1.dp, accent, RoundedCornerShape(999.dp)),
        )
    }
}

private fun cursorTypeFor(handle: ChatResizeHandle): Int = when (handle) {
    ChatResizeHandle.TOP_LEFT -> Cursor.NW_RESIZE_CURSOR
    ChatResizeHandle.TOP -> Cursor.N_RESIZE_CURSOR
    ChatResizeHandle.TOP_RIGHT -> Cursor.NE_RESIZE_CURSOR
    ChatResizeHandle.RIGHT -> Cursor.E_RESIZE_CURSOR
    ChatResizeHandle.BOTTOM_RIGHT -> Cursor.SE_RESIZE_CURSOR
    ChatResizeHandle.BOTTOM -> Cursor.S_RESIZE_CURSOR
    ChatResizeHandle.BOTTOM_LEFT -> Cursor.SW_RESIZE_CURSOR
    ChatResizeHandle.LEFT -> Cursor.W_RESIZE_CURSOR
}
