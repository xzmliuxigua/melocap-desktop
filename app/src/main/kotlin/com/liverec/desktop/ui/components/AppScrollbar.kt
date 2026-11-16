package com.liverec.desktop.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.liverec.desktop.ui.theme.AppleColors

@Composable
private fun desktopScrollbarStyle(): ScrollbarStyle = ScrollbarStyle(
    minimalHeight = 32.dp,
    thickness = 6.dp,
    shape = RoundedCornerShape(3.dp),
    hoverDurationMillis = 180,
    unhoverColor = AppleColors.LabelTertiary.copy(alpha = 0.28f),
    hoverColor = AppleColors.LabelSecondary.copy(alpha = 0.56f),
)

/**
 * 桌面端垂直滚动条（普通 `ScrollState` 版本）。
 */
@Composable
fun AppVerticalScrollbar(
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
) {
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(scrollState),
        modifier = modifier,
        style = desktopScrollbarStyle(),
    )
}

/**
 * 桌面端垂直滚动条（`LazyListState` 列表版本）。
 */
@Composable
fun AppVerticalScrollbar(
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(listState),
        modifier = modifier,
        style = desktopScrollbarStyle(),
    )
}

/**
 * 桌面端垂直滚动条（`LazyGridState` 网格版本）。
 */
@Composable
fun AppVerticalScrollbar(
    gridState: LazyGridState,
    modifier: Modifier = Modifier,
) {
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(gridState),
        modifier = modifier,
        style = desktopScrollbarStyle(),
    )
}
