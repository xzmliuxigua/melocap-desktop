package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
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
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.danmaku.SuperChatResizeHandle
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.SuperChatCornerPreset
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import java.awt.Cursor
import kotlin.math.roundToInt

/**
 * 醒目留言（SC）可视化位置与独立大小拖拽调整叠层（播放器、剪辑预览与系统设置共用）。
 *
 * - 支持直接拖动 SC 框体平移（允许真正 0px 贴合四边，带边缘/水平居中轻磁吸及上下半屏自动切换堆叠方向）；
 * - 支持四个角手柄等比缩放 SC 大小（严格锚定对角边不漂移）；
 * - 双击框体快速恢复默认位置与大小；
 * - 黑边视频下绘制真实画幅虚线边界；悬浮操作条在 SC 移近顶边时自动翻到底部避让；
 * - 拖动过程走 [onStylePreview] 内存刷新，松手或点击四角预设走 [onStyleCommit] 落盘。
 */
@Composable
fun SuperChatAdjustOverlay(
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
    val language = LocalAppLanguage.current
    val cleanStyle = remember(style) { style.sanitized() }
    val metrics = remember(viewportRect, cleanStyle) {
        DanmakuLayout.superChatMetricsFor(
            videoWidthPx = viewportRect.width,
            videoHeightPx = viewportRect.height,
            style = cleanStyle,
        )
    }
    val boxHeightPx = remember(metrics, viewportRect) {
        DanmakuLayout.estimatedSuperChatBoxHeight(metrics)
            .coerceAtMost((viewportRect.height * 0.7f).coerceAtLeast(metrics.headerHeight))
    }

    val maxBoxTop = (viewportRect.bottom - boxHeightPx).coerceAtLeast(viewportRect.top)
    val boxLeft = (viewportRect.left + metrics.xLeft)
        .coerceIn(viewportRect.left, (viewportRect.right - metrics.cardWidth).coerceAtLeast(viewportRect.left))
    val boxRight = (boxLeft + metrics.cardWidth).coerceAtMost(viewportRect.right)
    val boxTop = if (metrics.stackDownwards) {
        (viewportRect.top + metrics.yTopStart).coerceIn(viewportRect.top, maxBoxTop)
    } else {
        (viewportRect.top + metrics.yBottomStart - boxHeightPx).coerceIn(viewportRect.top, maxBoxTop)
    }
    val boxBottom = (boxTop + boxHeightPx).coerceAtMost(viewportRect.bottom)

    val density = LocalDensity.current
    val latestStyle by rememberUpdatedState(cleanStyle)
    val latestViewport by rememberUpdatedState(viewportRect)
    val latestBoxHeight by rememberUpdatedState(boxHeightPx)
    val latestBoxOrigin by rememberUpdatedState(Offset(boxLeft, boxTop))
    val latestPreview by rememberUpdatedState(onStylePreview)
    val latestCommit by rememberUpdatedState(onStyleCommit)
    val latestReset by rememberUpdatedState(onReset)

    var dragging by remember { mutableStateOf(false) }
    val accent = EditorColors.Accent
    val boxWdp = with(density) { (boxRight - boxLeft).coerceAtLeast(1f).toDp() }
    val boxHdp = with(density) { (boxBottom - boxTop).coerceAtLeast(1f).toDp() }
    val cornerHitPx = with(density) { (if (compact) 16.dp else 20.dp).toPx() }
    val halfCorner = cornerHitPx * 0.5f

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                // 当存在上下或左右黑边时，绘出极细虚线框标识真实视频可放置边缘
                val hasLetterbox = viewportRect.left > 2f ||
                    viewportRect.top > 2f ||
                    size.width - viewportRect.right > 2f ||
                    size.height - viewportRect.bottom > 2f
                if (hasLetterbox) {
                    drawRect(
                        color = accent.copy(alpha = 0.48f),
                        topLeft = Offset(viewportRect.left, viewportRect.top),
                        size = Size(viewportRect.width, viewportRect.height),
                        style = Stroke(
                            width = 1f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f)),
                        ),
                    )
                }
            }
            .testTag("superchat-adjust-layer"),
    ) {
        val containerW = if (constraints.hasBoundedWidth) constraints.maxWidth.toFloat() else viewportRect.right
        val containerH = if (constraints.hasBoundedHeight) constraints.maxHeight.toFloat() else viewportRect.bottom
        val boxShape = RoundedCornerShape(8.dp)

        // 1. SC 拖拽高亮框
        Box(
            modifier = Modifier
                .offset { IntOffset(boxLeft.roundToInt(), boxTop.roundToInt()) }
                .size(width = boxWdp, height = boxHdp)
                .clip(boxShape)
                .background(accent.copy(alpha = if (dragging) 0.16f else 0.09f))
                .border(
                    width = if (dragging) 1.8.dp else 1.4.dp,
                    color = accent.copy(alpha = if (dragging) 0.96f else 0.86f),
                    shape = boxShape,
                )
                .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR)))
                .pointerInput(Unit) {
                    var dragStartPointer = Offset.Zero
                    var startStyle: DanmakuStyleConfig? = null
                    var lastDraft: DanmakuStyleConfig? = null
                    detectDragGestures(
                        onDragStart = { local ->
                            dragging = true
                            dragStartPointer = latestBoxOrigin + local
                            startStyle = latestStyle
                            lastDraft = latestStyle
                        },
                        onDragEnd = {
                            dragging = false
                            lastDraft?.let { latestCommit(it) }
                            startStyle = null
                            lastDraft = null
                        },
                        onDragCancel = {
                            dragging = false
                            lastDraft?.let { latestCommit(it) }
                            startStyle = null
                            lastDraft = null
                        },
                        onDrag = { change, _ ->
                            val baseStyle = startStyle ?: return@detectDragGestures
                            change.consume()
                            val currentPointer = latestBoxOrigin + change.position
                            val totalDx = currentPointer.x - dragStartPointer.x
                            val totalDy = currentPointer.y - dragStartPointer.y
                            val vp = latestViewport
                            val updated = DanmakuLayout.applySuperChatDragMove(
                                style = baseStyle,
                                videoWidthPx = vp.width,
                                videoHeightPx = vp.height,
                                deltaXPx = totalDx,
                                deltaYPx = totalDy,
                                boxHeightPx = latestBoxHeight,
                            )
                            lastDraft = updated
                            latestPreview(updated)
                        },
                    )
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { /* 消费点击，避免穿透暂停 */ },
                        onDoubleTap = { latestReset() },
                    )
                }
                .testTag("superchat-adjust-box"),
        ) {
            if (!compact) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.68f))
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
                        text = tr("拖动移位 · 拽角缩放 · 双击复位"),
                        fontFamily = DesktopFontFamily,
                        color = Color.White.copy(alpha = 0.92f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        // 2. 四个角等比缩放手柄（对角边严格锚定不漂移）
        listOf(
            SuperChatResizeHandle.TOP_LEFT to Offset(boxLeft - halfCorner, boxTop - halfCorner),
            SuperChatResizeHandle.TOP_RIGHT to Offset(boxRight - halfCorner, boxTop - halfCorner),
            SuperChatResizeHandle.BOTTOM_LEFT to Offset(boxLeft - halfCorner, boxBottom - halfCorner),
            SuperChatResizeHandle.BOTTOM_RIGHT to Offset(boxRight - halfCorner, boxBottom - halfCorner),
        ).forEach { (handle, origin) ->
            SuperChatCornerHandle(
                handle = handle,
                originPx = origin,
                hitSizePx = cornerHitPx,
                compact = compact,
                latestStyle = latestStyle,
                latestViewport = latestViewport,
                latestBoxHeight = latestBoxHeight,
                onDraggingChange = { dragging = it },
                onPreview = latestPreview,
                onCommit = latestCommit,
            )
        }

        // 3. 智能避让悬浮操作条（比较顶/底净空选更宽敞侧，窄视口横向滚动且「完成」固定不裁切）
        if (showToolbar) {
            var toolbarSize by remember { mutableStateOf(IntSize.Zero) }
            val edgeInsetPx = with(density) { 10.dp.toPx() }
            val estToolbarH = toolbarSize.height.takeIf { it > 0 }?.toFloat() ?: with(density) { 32.dp.toPx() }
            val safeContainerW = containerW.coerceAtLeast(viewportRect.right)
            val safeContainerH = containerH.coerceAtLeast(viewportRect.bottom)
            val maxToolbarWidthDp = with(density) { (safeContainerW - 16f).coerceAtLeast(120f).toDp() }
            val maxToolbarX = (safeContainerW - toolbarSize.width - 8f).coerceAtLeast(8f)
            val desiredX = viewportRect.left + (viewportRect.width - toolbarSize.width) * 0.5f
            val toolbarX = desiredX.coerceIn(8f, maxToolbarX)
            val maxToolbarY = (safeContainerH - estToolbarH - 8f).coerceAtLeast(8f)
            val neededClearance = estToolbarH + edgeInsetPx + 10f
            val topClearance = (boxTop - viewportRect.top).coerceAtLeast(0f)
            val bottomClearance = (viewportRect.bottom - boxBottom).coerceAtLeast(0f)
            val placeAtBottom = when {
                topClearance >= neededClearance -> false
                bottomClearance >= neededClearance -> true
                else -> bottomClearance > topClearance
            }
            val desiredY = if (placeAtBottom) {
                viewportRect.bottom - estToolbarH - edgeInsetPx
            } else {
                viewportRect.top + edgeInsetPx
            }
            val toolbarY = desiredY.coerceIn(8f, maxToolbarY)

            val scalePct = (cleanStyle.effectiveSuperChatScale * 100f).roundToInt()
            val maxX = (viewportRect.width - metrics.cardWidth).coerceAtLeast(0f)
            val xPct = if (maxX > 0.5f) {
                ((metrics.xLeft / maxX) * 100f).roundToInt().coerceIn(0, 100)
            } else {
                0
            }
            val yPct = if (metrics.stackDownwards) {
                if (metrics.yTopStart <= 0.5f) 0 else ((metrics.yTopStart / viewportRect.height) * 100f).roundToInt().coerceIn(0, 100)
            } else {
                if (metrics.yBottomStart >= viewportRect.height - 0.5f) 100 else ((metrics.yBottomStart / viewportRect.height) * 100f).roundToInt().coerceIn(0, 100)
            }
            val dirText = if (metrics.stackDownwards) tr("向下") else tr("向上")
            val activeCorner = cleanStyle.matchedSuperChatCorner()
            val toolbarScroll = rememberScrollState()

            Row(
                modifier = Modifier
                    .offset { IntOffset(toolbarX.roundToInt(), toolbarY.roundToInt()) }
                    .widthIn(max = maxToolbarWidthDp)
                    .onSizeChanged { toolbarSize = it }
                    .graphicsLayer { alpha = if (toolbarSize == IntSize.Zero) 0f else 1f }
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xE6141821))
                    .border(0.8.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(999.dp))
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            do {
                                val ev = awaitPointerEvent()
                                ev.changes.forEach { if (!it.pressed) it.consume() }
                            } while (ev.changes.any { it.pressed })
                        }
                    }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
                    .testTag("superchat-adjust-toolbar"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .horizontalScroll(toolbarScroll),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "SC $scalePct% · X $xPct% Y $yPct% · $dirText",
                        fontFamily = DesktopFontFamily,
                        style = TabularNumberStyle,
                        color = Color.White.copy(alpha = 0.88f),
                        fontSize = 11.sp,
                        maxLines = 1,
                        softWrap = false,
                    )
                    SuperChatCornerPreset.entries.forEach { corner ->
                        val selected = activeCorner == corner
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (selected) accent.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.08f))
                                .border(
                                    0.7.dp,
                                    if (selected) accent else Color.White.copy(alpha = 0.16f),
                                    RoundedCornerShape(999.dp),
                                )
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(role = Role.Button) {
                                    val next = latestStyle.withSuperChatCorner(corner)
                                    latestPreview(next)
                                    latestCommit(next)
                                }
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                                .testTag("superchat-adjust-corner-${corner.id}"),
                        ) {
                            Text(
                                text = I18nCatalog.tr(language, corner.label),
                                fontFamily = DesktopFontFamily,
                                color = if (selected) Color.White else Color.White.copy(alpha = 0.85f),
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    if (cleanStyle.hasCustomSuperChatLayout) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color.White.copy(alpha = 0.10f))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(role = Role.Button) { latestReset() }
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                                .testTag("superchat-adjust-reset"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.88f),
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = tr("复位"),
                                fontFamily = DesktopFontFamily,
                                color = Color.White.copy(alpha = 0.90f),
                                fontSize = 11.sp,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
                if (onDone != null) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(accent)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(role = Role.Button, onClick = onDone)
                            .padding(horizontal = 9.dp, vertical = 3.dp)
                            .testTag("superchat-adjust-done"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            tint = EditorColors.OnAccent,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = tr("完成"),
                            fontFamily = DesktopFontFamily,
                            color = EditorColors.OnAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SuperChatCornerHandle(
    handle: SuperChatResizeHandle,
    originPx: Offset,
    hitSizePx: Float,
    compact: Boolean,
    latestStyle: DanmakuStyleConfig,
    latestViewport: Rect,
    latestBoxHeight: Float,
    onDraggingChange: (Boolean) -> Unit,
    onPreview: (DanmakuStyleConfig) -> Unit,
    onCommit: (DanmakuStyleConfig) -> Unit,
) {
    val density = LocalDensity.current
    val currentOrigin by rememberUpdatedState(originPx)
    val currentStyle by rememberUpdatedState(latestStyle)
    val currentViewport by rememberUpdatedState(latestViewport)
    val currentBoxHeight by rememberUpdatedState(latestBoxHeight)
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
                var startStyle: DanmakuStyleConfig? = null
                var startBoxHeight = 0f
                var lastDraft: DanmakuStyleConfig? = null
                detectDragGestures(
                    onDragStart = { local ->
                        currentDraggingChange(true)
                        startPointer = currentOrigin + local
                        startStyle = currentStyle
                        startBoxHeight = currentBoxHeight
                        lastDraft = currentStyle
                    },
                    onDragEnd = {
                        currentDraggingChange(false)
                        lastDraft?.let { currentCommit(it) }
                        startStyle = null
                        lastDraft = null
                    },
                    onDragCancel = {
                        currentDraggingChange(false)
                        lastDraft?.let { currentCommit(it) }
                        startStyle = null
                        lastDraft = null
                    },
                    onDrag = { change, _ ->
                        val baseStyle = startStyle ?: return@detectDragGestures
                        change.consume()
                        val nowPointer = currentOrigin + change.position
                        val vp = currentViewport
                        val updated = DanmakuLayout.applySuperChatResizeHandle(
                            handle = handle,
                            startStyle = baseStyle,
                            videoWidthPx = vp.width,
                            videoHeightPx = vp.height,
                            deltaXPx = nowPointer.x - startPointer.x,
                            deltaYPx = nowPointer.y - startPointer.y,
                            startBoxHeightPx = startBoxHeight,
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
            .testTag("superchat-adjust-handle-${handle.id}"),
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

private fun cursorTypeFor(handle: SuperChatResizeHandle): Int = when (handle) {
    SuperChatResizeHandle.TOP_LEFT -> Cursor.NW_RESIZE_CURSOR
    SuperChatResizeHandle.TOP_RIGHT -> Cursor.NE_RESIZE_CURSOR
    SuperChatResizeHandle.BOTTOM_RIGHT -> Cursor.SE_RESIZE_CURSOR
    SuperChatResizeHandle.BOTTOM_LEFT -> Cursor.SW_RESIZE_CURSOR
}
