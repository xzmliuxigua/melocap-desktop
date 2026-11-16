package com.liverec.desktop.ui.editing

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

    Surface(color = EditorColors.Panel, shape = AppDimens.RadiusCard, modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().padding(10.dp)) {
            // 窗口拉到最窄时左栏只剩 169dp，三个 chip 单行放不下 —— 可横向滚动，不裁切。
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${visible.size} 项",
                    color = EditorColors.TextSecondary,
                    fontSize = 11.sp,
                    style = TabularNumberStyle,
                )
                Box(modifier = Modifier.weight(1f))
                if (tab != MaterialTab.RECORDING) {
                    Text(
                        text = "导入文件",
                        color = EditorColors.Accent,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(EditorColors.Raised)
                            .pointerInput(tab) { detectTapGestures { onImport(tab) } }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }

            when {
                loading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = EditorColors.Accent, modifier = Modifier.height(24.dp))
                }
                visible.isEmpty() -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (tab == MaterialTab.RECORDING) "录制根目录里没有可用的场次" else "还没有导入过${tab.label}",
                        color = EditorColors.TextSecondary,
                        fontSize = 12.sp,
                    )
                }
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(132.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize(),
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
            }
        }
    }
}

@Composable
private fun TabChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text = label,
        color = if (selected) MaterialTheme.colorScheme.onPrimary else EditorColors.TextSecondary,
        fontSize = 12.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) EditorColors.Accent else EditorColors.Raised)
            .pointerInput(label) { detectTapGestures { onClick() } }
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
    val bitmap = rememberCoverBitmap(
        cache = coverCache,
        video = item.file.takeIf { item.tab != MaterialTab.IMAGE },
        still = item.coverFile.takeIf { item.tab == MaterialTab.IMAGE },
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { originInRoot = it.positionInRoot() }
            .clip(RoundedCornerShape(8.dp))
            .background(EditorColors.Raised)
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
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (added) {
                Text(
                    text = "已添加",
                    color = Color.White,
                    fontSize = 9.sp,
                    modifier = Modifier
                        .padding(4.dp)
                        .background(EditorColors.Accent.copy(alpha = 0.85f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
        Text(
            text = item.title,
            color = EditorColors.TextPrimary,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 4.dp),
        )
        Text(
            text = item.subtitle,
            color = EditorColors.TextSecondary,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 5.dp),
        )
    }
}
