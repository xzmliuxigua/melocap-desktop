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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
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
 * 醒目留言（SC）可视化位置拖拽调整叠层（播放器与剪辑预览共用）。
 *
 * - 支持直接拖动 SC 框体平移（带安全边距钳位、四角/居中磁吸及上下半屏自动切换堆叠方向）；
 * - 双击框体快速恢复默认左下角；
 * - 框内与顶部悬浮操作条全量消费指针按下/抬起，避免误触底层播放暂停或长按倍速；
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

    val boxLeft = viewportRect.left + metrics.xLeft
    val boxTop = if (metrics.stackDownwards) {
        viewportRect.top + metrics.yTopStart
    } else {
        viewportRect.top + (metrics.yBottomStart - boxHeightPx).coerceAtLeast(viewportRect.height * 0.04f)
    }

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
    val boxWdp = with(density) { metrics.cardWidth.coerceAtLeast(1f).toDp() }
    val boxHdp = with(density) { boxHeightPx.coerceAtLeast(1f).toDp() }

    BoxWithConstraints(modifier = modifier.fillMaxSize().testTag("superchat-adjust-layer")) {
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
                        text = tr("拖动调整 SC · 双击复位"),
                        fontFamily = DesktopFontFamily,
                        color = Color.White.copy(alpha = 0.92f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        // 2. 顶部悬浮紧凑操作条（坐标读数 + 四角一键预设 + 复位 + 完成）
        if (showToolbar) {
            var toolbarSize by remember { mutableStateOf(IntSize.Zero) }
            val topInsetPx = with(density) { 10.dp.toPx() }
            val safeContainerW = containerW.coerceAtLeast(viewportRect.right)
            val safeContainerH = containerH.coerceAtLeast(viewportRect.bottom)
            val maxToolbarX = (safeContainerW - toolbarSize.width - 8f).coerceAtLeast(8f)
            val desiredX = viewportRect.left + (viewportRect.width - toolbarSize.width) * 0.5f
            val toolbarX = desiredX.coerceIn(8f, maxToolbarX)
            val maxToolbarY = (safeContainerH - toolbarSize.height - 8f).coerceAtLeast(8f)
            val toolbarY = (viewportRect.top + topInsetPx).coerceIn(8f, maxToolbarY)

            val xPct = ((metrics.xLeft / viewportRect.width) * 100f).roundToInt()
            val yPct = (((if (metrics.stackDownwards) metrics.yTopStart else metrics.yBottomStart) / viewportRect.height) * 100f).roundToInt()
            val dirText = if (metrics.stackDownwards) tr("向下") else tr("向上")
            val activeCorner = cleanStyle.matchedSuperChatCorner()

            Row(
                modifier = Modifier
                    .offset { IntOffset(toolbarX.roundToInt(), toolbarY.roundToInt()) }
                    .onSizeChanged { toolbarSize = it }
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
                Text(
                    text = "SC $xPct%,$yPct% · $dirText",
                    fontFamily = DesktopFontFamily,
                    style = TabularNumberStyle,
                    color = Color.White.copy(alpha = 0.88f),
                    fontSize = 11.sp,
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
                        )
                    }
                }
                if (cleanStyle.hasCustomSuperChatPosition) {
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
                        )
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
                        )
                    }
                }
            }
        }
    }
}
