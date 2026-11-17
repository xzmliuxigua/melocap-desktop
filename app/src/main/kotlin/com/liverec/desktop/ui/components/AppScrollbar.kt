package com.liverec.desktop.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.foundation.v2.ScrollbarAdapter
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
    val adapter: ScrollbarAdapter = rememberScrollbarAdapter(scrollState)
    VerticalScrollbar(
        adapter = remember(adapter) { SafeScrollbarAdapter(adapter) },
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
    val adapter: ScrollbarAdapter = rememberScrollbarAdapter(listState)
    VerticalScrollbar(
        adapter = remember(adapter) { SafeScrollbarAdapter(adapter) },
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
    val adapter: ScrollbarAdapter = rememberScrollbarAdapter(gridState)
    VerticalScrollbar(
        adapter = remember(adapter) { SafeScrollbarAdapter(adapter) },
        modifier = modifier,
        style = desktopScrollbarStyle(),
    )
}

/** Lazy layout estimates may be undefined while their viewport is being replaced. */
internal class SafeScrollbarAdapter(private val delegate: ScrollbarAdapter) : ScrollbarAdapter {
    private fun valid(): Boolean = delegate.contentSize.isFinite() && delegate.contentSize > 0 &&
        delegate.viewportSize.isFinite() && delegate.viewportSize > 0 &&
        delegate.scrollOffset.isFinite() && delegate.scrollOffset >= 0
    override val contentSize: Double get() = if (valid()) maxOf(delegate.contentSize, delegate.viewportSize) else 1.0
    override val viewportSize: Double get() = if (valid()) delegate.viewportSize else 1.0
    override val scrollOffset: Double get() = if (valid()) delegate.scrollOffset.coerceIn(0.0, (contentSize - viewportSize).coerceAtLeast(0.0)) else 0.0
    override suspend fun scrollTo(scrollOffset: Double) {
        if (!valid() || !scrollOffset.isFinite()) return
        delegate.scrollTo(scrollOffset.coerceIn(0.0, (contentSize - viewportSize).coerceAtLeast(0.0)))
    }
}
