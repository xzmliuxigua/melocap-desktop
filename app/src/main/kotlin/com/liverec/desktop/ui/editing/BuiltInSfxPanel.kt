package com.liverec.desktop.ui.editing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.editing.BuiltInSfxCatalog
import com.liverec.desktop.editing.BuiltInSfxItem
import com.liverec.desktop.editing.SfxAuditionPlayer
import com.liverec.desktop.editing.SfxCategory
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.EditorDimens
import com.liverec.desktop.ui.theme.TabularNumberStyle

/**
 * 内置音效库子视图（嵌在左侧素材库「音频」标签内）：
 * 支持按分类筛选、点击零延迟试听与一键插入独立音轨（自动按需写入工程 `media/sfx_<id>.wav` 复用）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BuiltInSfxLibrarySection(
    searchQuery: String,
    onAddBuiltInSfx: (BuiltInSfxItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedCategory by remember { mutableStateOf<SfxCategory?>(null) }
    var auditioningId by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            SfxAuditionPlayer.stop()
        }
    }

    val filtered = remember(selectedCategory, searchQuery) {
        val q = searchQuery.trim()
        BuiltInSfxCatalog.all.filter { item ->
            (selectedCategory == null || item.category == selectedCategory) &&
                (q.isEmpty() || item.nameZh.contains(q, ignoreCase = true) ||
                    item.descriptionZh.contains(q, ignoreCase = true) ||
                    item.category.labelZh.contains(q, ignoreCase = true))
        }
    }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ProMiniChip(
                label = tr("全部分类"),
                selected = selectedCategory == null,
                onClick = { selectedCategory = null },
            )
            for (cat in SfxCategory.entries) {
                ProMiniChip(
                    label = tr(cat.labelZh),
                    selected = selectedCategory == cat,
                    onClick = { selectedCategory = cat },
                )
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            items(filtered, key = { it.id }) { item ->
                val isPlaying = auditioningId == item.id
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(EditorDimens.RadiusControl)
                        .background(if (isPlaying) EditorColors.AccentSoft else EditorColors.Raised)
                        .border(
                            width = if (isPlaying) 1.dp else 0.6.dp,
                            color = if (isPlaying) EditorColors.Accent else EditorColors.Divider,
                            shape = EditorDimens.RadiusControl,
                        )
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppTooltip(if (isPlaying) tr("停止试听") else tr("试听音效")) {
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(EditorDimens.RadiusControl)
                                .background(if (isPlaying) EditorColors.Accent else EditorColors.Panel)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable {
                                    if (isPlaying) {
                                        SfxAuditionPlayer.stop()
                                        auditioningId = null
                                    } else {
                                        auditioningId = item.id
                                        SfxAuditionPlayer.playBuiltIn(item.id)
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = if (isPlaying) EditorColors.OnAccent else EditorColors.Accent,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(Icons.Default.GraphicEq, null, tint = EditorColors.Accent, modifier = Modifier.size(11.dp))
                            Text(
                                text = tr(item.nameZh),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = EditorColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = String.format(java.util.Locale.US, "%.2fs", item.durationMillis / 1000.0),
                                fontSize = 10.sp,
                                color = EditorColors.TextTertiary,
                                style = TabularNumberStyle,
                            )
                        }
                        Text(
                            text = tr(item.descriptionZh),
                            fontSize = 10.sp,
                            color = EditorColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    AppTooltip(tr("添加到当前播放头音轨")) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(EditorDimens.RadiusControl)
                                .background(EditorColors.AccentSoft)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { onAddBuiltInSfx(item) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = tr("添加到音轨"),
                                tint = EditorColors.Accent,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
