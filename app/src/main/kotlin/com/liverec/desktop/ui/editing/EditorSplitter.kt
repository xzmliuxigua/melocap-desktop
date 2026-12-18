package com.liverec.desktop.ui.editing

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.EditorColors
import java.awt.Cursor

/**
 * 竖向拉伸分隔条（用于横向排布的面板之间，如素材库-预览区-属性区）。
 * 鼠标悬停显示水平拉伸光标（<->），拖拽时通过 [onDelta] 返回水平位移像素。
 */
@Composable
fun VerticalSplitter(
    onDelta: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var isHovered by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    var isFocused by remember { mutableStateOf(false) }
    val currentOnDelta by rememberUpdatedState(onDelta)
    val active = isHovered || isDragging || isFocused

    Box(
        modifier = modifier
            .width(8.dp)
            .fillMaxHeight()
            .keyboardResize(tr("调整左右面板宽度"), onDelta) { isFocused = it }
            .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR)))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        when (event.type) {
                            PointerEventType.Enter -> isHovered = true
                            PointerEventType.Exit -> isHovered = false
                        }
                    }
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { isDragging = true },
                    onDragEnd = { isDragging = false },
                    onDragCancel = { isDragging = false },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        currentOnDelta(dragAmount)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(if (active) 2.dp else 1.dp)
                .fillMaxHeight()
                .background(if (active) EditorColors.Accent else EditorColors.Divider),
        )
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(22.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(
                    if (active) EditorColors.Accent else EditorColors.TextSecondary.copy(alpha = 0.42f),
                ),
        )
    }
}

/**
 * 横向拉伸分隔条（用于纵向排布的区域之间，如上半工作台与下半通栏时间线）。
 * 鼠标悬停显示垂直拉伸光标（^v），拖拽时通过 [onDelta] 返回垂直位移像素。
 */
@Composable
fun HorizontalSplitter(
    onDelta: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var isHovered by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    var isFocused by remember { mutableStateOf(false) }
    val currentOnDelta by rememberUpdatedState(onDelta)
    val active = isHovered || isDragging || isFocused

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(8.dp)
            .keyboardResize(tr("调整时间线高度"), onDelta) { isFocused = it }
            .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.N_RESIZE_CURSOR)))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        when (event.type) {
                            PointerEventType.Enter -> isHovered = true
                            PointerEventType.Exit -> isHovered = false
                        }
                    }
                }
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { isDragging = true },
                    onDragEnd = { isDragging = false },
                    onDragCancel = { isDragging = false },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        currentOnDelta(dragAmount)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (active) 2.dp else 1.dp)
                .background(if (active) EditorColors.Accent else EditorColors.Divider),
        )
        Box(
            modifier = Modifier
                .width(22.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(
                    if (active) EditorColors.Accent else EditorColors.TextSecondary.copy(alpha = 0.42f),
                ),
        )
    }
}

/** Page keys deliberately avoid the editor's existing arrow-key frame nudge shortcuts and Space playback. */
@Composable
private fun Modifier.keyboardResize(label: String, onDelta: (Float) -> Unit, onFocus: (Boolean) -> Unit): Modifier {
    val language = LocalAppLanguage.current
    val step = with(LocalDensity.current) { 16.dp.toPx() }
    val currentOnDelta by rememberUpdatedState(onDelta)
    val stateDesc = I18nCatalog.tr(language, "Page Up 向左或向上移动，Page Down 向右或向下移动，每次 16 dp")
    val movePrevLabel = I18nCatalog.tr(language, "向左或向上移动分隔条")
    val moveNextLabel = I18nCatalog.tr(language, "向右或向下移动分隔条")
    return this
        .semantics {
            contentDescription = label
            stateDescription = stateDesc
            customActions = listOf(
                CustomAccessibilityAction(movePrevLabel) { currentOnDelta(-step); true },
                CustomAccessibilityAction(moveNextLabel) { currentOnDelta(step); true },
            )
        }
        .onFocusChanged { onFocus(it.isFocused) }
        .onKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) false else when (event.key) {
                Key.PageUp -> { currentOnDelta(-step); true }
                Key.PageDown -> { currentOnDelta(step); true }
                else -> false
            }
        }
        .focusable()
}
