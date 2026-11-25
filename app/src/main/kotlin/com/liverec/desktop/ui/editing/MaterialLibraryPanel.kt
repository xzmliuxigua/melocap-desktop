package com.liverec.desktop.ui.editing

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.ui.components.desktopSmoothWheelScroll
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.TabularNumberStyle

/**
 * 左栏素材库：三个标签 + 卡片网格。
 *
 * 卡片两种用法 —— 单击追加到时间线末尾，拖动则把**指针的窗口坐标**交给上层，
 * 由上层拿时间线的 `boundsInRoot()` 换算成落点。面板自己不知道时间线在哪儿，
 * 也就不需要把它们耦合在一起。
 */
@Composable
fun MaterialLibraryPanel(
    items: List<MaterialItem>,
    loading: Boolean,
    addedIds: Set<String>,
    coverCache: CoverFrameCache,
    onAdd: (MaterialItem) -> Unit,
    onImport: (MaterialTab) -> Unit,
    onDrag: (MaterialItem, Offset) -> Unit,
    onDragEnd: (MaterialItem, Offset) -> Unit,
    onDragCancel: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var tab by remember { mutableStateOf(MaterialTab.RECORDING) }
    val visible = remember(items, tab) { items.filter { it.tab == tab } }
    val gridState = rememberLazyGridState()

    Surface(
        color = EditorColors.Panel,
        shape = AppDimens.RadiusCard,
        modifier = modifier
            .fillMaxSize()
            .border(0.8.dp, EditorColors.Divider, AppDimens.RadiusCard),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 统一分段选项卡槽位；窗口最窄时仍可横向滚动不裁切
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(EditorColors.Track)
                    .border(0.7.dp, EditorColors.Divider, RoundedCornerShape(10.dp))
                    .padding(3.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MaterialTab.entries.forEach { entry ->
                    TabChip(
                        label = entry.label,
                        selected = entry == tab,
                        onClick = { tab = entry },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${visible.size} 项",
                    color = EditorColors.TextSecondary,
                    fontSize = 11.sp,
                    style = TabularNumberStyle,
                )
                Spacer(modifier = Modifier.weight(1f))
                if (tab != MaterialTab.RECORDING) {
                    val importInteraction = remember { MutableInteractionSource() }
                    val importHovered by importInteraction.collectIsHoveredAsState()
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (importHovered) EditorColors.AccentSoft else EditorColors.Raised)
                            .border(0.7.dp, EditorColors.Accent.copy(alpha = 0.42f), RoundedCornerShape(8.dp))
                            .hoverable(importInteraction)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(
                                interactionSource = importInteraction,
                                indication = null,
                                role = Role.Button,
                                onClick = { onImport(tab) },
                            )
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, tint = EditorColors.Accent, modifier = Modifier.size(13.dp))
                        Text(
                            text = "导入文件",
                            color = EditorColors.Accent,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            when {
                loading -> Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = EditorColors.Accent, modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
                visible.isEmpty() -> Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (tab == MaterialTab.RECORDING) "录制根目录里没有可用的场次" else "还没有导入过${tab.label}",
                        color = EditorColors.TextSecondary,
                        fontSize = 12.sp,
                    )
                }
                else -> Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Adaptive(132.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(end = 8.dp, bottom = 4.dp),
                        modifier = Modifier.fillMaxSize().desktopSmoothWheelScroll(gridState),
                    ) {
                        items(visible, key = { it.id }) { item ->
                            MaterialCard(
                                item = item,
                                added = item.id in addedIds,
                                coverCache = coverCache,
                                onClick = { onAdd(item) },
                                onDrag = onDrag,
                                onDragEnd = onDragEnd,
                                onDragCancel = onDragCancel,
                            )
                        }
                    }
                    AppVerticalScrollbar(
                        gridState = gridState,
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                    )
                }
            }
        }
    }
}

@Composable
private fun TabChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val hoverWash = com.liverec.desktop.ui.components.animateHoverWash(hovered = !selected && hovered, darkAlpha = 0.07f)
    val bg = if (selected) EditorColors.Accent else hoverWash
    val textColor = when {
        selected -> EditorColors.OnAccent
        hovered -> EditorColors.TextPrimary
        else -> EditorColors.TextSecondary
    }
    Text(
        text = label,
        color = textColor,
        fontSize = 11.5.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        maxLines = 1,
        modifier = Modifier
            .desktopPressScale(interaction, targetScale = 0.97f)
            .clip(RoundedCornerShape(7.dp))
            .background(bg)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}

@Composable
private fun MaterialCard(
    item: MaterialItem,
    added: Boolean,
    coverCache: CoverFrameCache,
    onClick: () -> Unit,
    onDrag: (MaterialItem, Offset) -> Unit,
    onDragEnd: (MaterialItem, Offset) -> Unit,
    onDragCancel: () -> Unit,
) {
    var originInRoot by remember { mutableStateOf(Offset.Zero) }
    var lastDrag by remember { mutableStateOf(Offset.Zero) }
    val cardInteraction = remember { MutableInteractionSource() }
    val hovered by cardInteraction.collectIsHoveredAsState()
    val cardBorder by animateColorAsState(
        targetValue = if (hovered) EditorColors.Accent.copy(alpha = 0.65f) else EditorColors.Divider,
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "mat_card_border",
    )
    val bitmap = rememberCoverBitmap(
        cache = coverCache,
        video = item.file.takeIf { item.tab != MaterialTab.IMAGE },
        still = item.coverFile.takeIf { item.tab == MaterialTab.IMAGE },
    )

    val cardShape = RoundedCornerShape(10.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { originInRoot = it.positionInRoot() }
            .clip(cardShape)
            .background(EditorColors.Raised)
            .border(0.8.dp, cardBorder, cardShape)
            .hoverable(cardInteraction)
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(item.id) { detectTapGestures { onClick() } }
            .pointerInput(item.id) {
                detectDragGestures(
                    onDragStart = { startOffset ->
                        lastDrag = startOffset
                        onDrag(item, originInRoot + startOffset)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        lastDrag = change.position
                        onDrag(item, originInRoot + lastDrag)
                    },
                    onDragEnd = {
                        val dropPos = originInRoot + lastDrag
                        lastDrag = Offset.Zero
                        onDragEnd(item, dropPos)
                    },
                    onDragCancel = {
                        lastDrag = Offset.Zero
                        onDragCancel()
                    },
                )
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(EditorColors.Background),
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = if (item.tab == MaterialTab.IMAGE) Icons.Default.Image else Icons.Default.Movie,
                    contentDescription = null,
                    tint = EditorColors.TextSecondary.copy(alpha = 0.45f),
                    modifier = Modifier.size(20.dp),
                )
            }
            if (added) {
                Text(
                    text = "已添加",
                    color = EditorColors.OnAccent,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(5.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(EditorColors.Accent)
                        .padding(horizontal = 6.dp, vertical = 1.5.dp),
                )
            }
        }
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = item.title,
                color = EditorColors.TextPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = item.subtitle,
                color = EditorColors.TextSecondary,
                fontSize = 10.sp,
                style = TabularNumberStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
