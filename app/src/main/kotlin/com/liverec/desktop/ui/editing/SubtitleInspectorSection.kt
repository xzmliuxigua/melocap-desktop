package com.liverec.desktop.ui.editing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.editing.EditorSubtitleItem
import com.liverec.desktop.editing.canSplitCueAt
import com.liverec.desktop.editing.findSubtitleIndexAt
import com.liverec.desktop.editing.formatSubtitleTimecode
import com.liverec.desktop.editing.parseSubtitleTimecode
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.EditorDimens
import com.liverec.desktop.ui.theme.TabularNumberStyle

private const val SUBTITLE_LIST_PAGE_SIZE = 60

/**
 * 右栏「字幕弹幕」标签页中的**自由字幕编辑区**（参考剪映字幕编辑面板）：
 * - 新建、导入 SRT、导出 SRT、整体时间偏移校时（±0.1s / ±0.5s）；
 * - 失效提醒条 + 一键「按当前位置继续编辑字幕」解锁；
 * - 当前选中字幕精编卡（原文、译文、起止时间码精调、分割、合并下一条、删除、定位）；
 * - 可搜索字幕列表（当前播放头命中的条目高亮，支持分页防千条字幕卡顿）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SubtitleEditorSection(
    subtitleItems: List<EditorSubtitleItem>,
    selectedSubtitleId: String?,
    readPlayheadMs: () -> Long,
    subtitlesStale: Boolean,
    onRealignSubtitles: () -> Unit,
    onSelectSubtitle: (String) -> Unit,
    onSeekTo: (Long) -> Unit,
    onAddSubtitleAtPlayhead: () -> Unit,
    onUpdateText: (id: String, source: String, translation: String) -> Unit,
    onUpdateTiming: (id: String, startMillis: Long, endMillis: Long) -> Unit,
    onSplitSubtitleAtPlayhead: (id: String) -> Unit,
    onMergeNextSubtitle: (id: String) -> Unit,
    onDeleteSubtitle: (id: String) -> Unit,
    onShiftAll: (deltaMillis: Long) -> Unit,
    onImportSrt: () -> Unit,
    onExportSrt: () -> Unit,
    onTextEditingChange: (Boolean) -> Unit,
    onFieldTextEditingChange: (fieldKey: String, focused: Boolean) -> Unit = { _, focused -> onTextEditingChange(focused) },
    onTextEditSessionStart: (id: String) -> Unit = {},
) {
    var searchQuery by remember { mutableStateOf("") }
    var visibleLimit by remember { mutableIntStateOf(SUBTITLE_LIST_PAGE_SIZE) }
    val activeIdx by remember(subtitleItems, readPlayheadMs) {
        derivedStateOf { findSubtitleIndexAt(subtitleItems, readPlayheadMs()) }
    }
    val activeItem = subtitleItems.getOrNull(activeIdx)
    val selectedItem = remember(subtitleItems, selectedSubtitleId) {
        subtitleItems.firstOrNull { it.id == selectedSubtitleId }
    } ?: activeItem

    val filtered = remember(subtitleItems, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) subtitleItems
        else subtitleItems.filter {
            it.source.lowercase().contains(q) || it.translation.lowercase().contains(q)
        }
    }

    // 失效警告条 + 一键沿用解锁
    if (subtitlesStale) {
        val realignInteraction = remember { MutableInteractionSource() }
        val realignHovered by realignInteraction.collectIsHoveredAsState()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(EditorDimens.RadiusControl)
                .background(EditorColors.Warning.copy(alpha = 0.12f))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = tr("时间线片段已调整，旧字幕可能出现轻微错位"),
                color = EditorColors.Warning,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = tr("可点击下方按钮沿用当前字幕位置继续微调，或去「剪口播」重新识别。"),
                color = EditorColors.TextSecondary,
                fontSize = 11.sp,
                lineHeight = 14.sp,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .clip(EditorDimens.RadiusControl)
                    .background(
                        if (realignHovered) {
                            androidx.compose.ui.graphics.lerp(
                                EditorColors.Accent,
                                androidx.compose.ui.graphics.Color.Black,
                                if (EditorColors.isDark) 0.08f else 0.14f,
                            )
                        } else {
                            EditorColors.Accent
                        },
                    )
                    .hoverable(realignInteraction)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(
                        interactionSource = realignInteraction,
                        indication = null,
                        role = Role.Button,
                        onClick = onRealignSubtitles,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = tr("按当前位置继续编辑字幕"),
                    color = EditorColors.OnAccent,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    // 快捷操作栏：新建 / 导入 / 导出
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        MiniActionChip(
            icon = Icons.Default.Add,
            label = tr("新建"),
            tooltip = tr("在播放头处新建一条 2 秒字幕"),
            highlighted = true,
            onClick = onAddSubtitleAtPlayhead,
        )
        MiniActionChip(
            icon = Icons.Default.FileUpload,
            label = tr("导入 SRT"),
            tooltip = tr("从本地 .srt 文件导入替换当前草稿字幕"),
            onClick = onImportSrt,
        )
        MiniActionChip(
            icon = Icons.Default.FileDownload,
            label = tr("导出 SRT"),
            tooltip = tr("将当前编辑后的字幕另存为 .srt 文件"),
            enabled = subtitleItems.isNotEmpty(),
            onClick = onExportSrt,
        )
    }

    // 整体校时偏移
    if (subtitleItems.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = tr("整体偏移"),
                color = EditorColors.TextSecondary,
                fontSize = 11.5.sp,
                modifier = Modifier.padding(end = 2.dp),
            )
            for ((delta, label) in listOf(-500L to "-0.5s", -100L to "-0.1s", 100L to "+0.1s", 500L to "+0.5s")) {
                SmallTimeChip(
                    label = label,
                    onClick = { onShiftAll(delta) },
                )
            }
        }
    }

    // 当前选中字幕精编卡
    if (selectedItem != null) {
        val selectedIndex = subtitleItems.indexOfFirst { it.id == selectedItem.id }
        val hasNext = selectedIndex >= 0 && selectedIndex + 1 < subtitleItems.size
        val canSplit by remember(selectedItem, readPlayheadMs) {
            derivedStateOf { canSplitCueAt(selectedItem, readPlayheadMs()) }
        }
        SelectedSubtitleCard(
            item = selectedItem,
            indexLabel = if (selectedIndex >= 0) "${selectedIndex + 1}/${subtitleItems.size}" else "",
            canSplit = canSplit,
            hasNext = hasNext,
            onSeekToStart = { onSeekTo(selectedItem.startMillis) },
            onUpdateText = { src, trText -> onUpdateText(selectedItem.id, src, trText) },
            onUpdateTiming = { s, e -> onUpdateTiming(selectedItem.id, s, e) },
            onSplit = { onSplitSubtitleAtPlayhead(selectedItem.id) },
            onMergeNext = { onMergeNextSubtitle(selectedItem.id) },
            onDelete = { onDeleteSubtitle(selectedItem.id) },
            onFieldTextEditingChange = onFieldTextEditingChange,
            onTextEditSessionStart = { onTextEditSessionStart(selectedItem.id) },
        )
    }

    // 搜索框与字幕列表（扁平无框，条目间以 1dp 分隔线区分）
    var searchFocused by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        HorizontalDivider(color = EditorColors.Divider, thickness = 1.dp)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = tr("字幕列表 ({0})", filtered.size),
                color = EditorColors.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                style = TabularNumberStyle,
            )
            if (searchQuery.isNotEmpty()) {
                Text(
                    text = tr("清除"),
                    color = EditorColors.Accent,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { searchQuery = "" },
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .clip(EditorDimens.RadiusControl)
                .background(EditorColors.InputBackground)
                .then(
                    if (searchFocused) {
                        Modifier.border(1.dp, EditorColors.Accent, EditorDimens.RadiusControl)
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = EditorColors.TextTertiary,
                modifier = Modifier.size(13.dp),
            )
            Box(modifier = Modifier.weight(1f)) {
                if (searchQuery.isEmpty()) {
                    Text(
                        text = tr("搜索原文或译文…"),
                        color = EditorColors.TextTertiary,
                        fontSize = 11.sp,
                    )
                }
                BasicTextField(
                    value = searchQuery,
                    onValueChange = {
                        searchQuery = it
                        visibleLimit = SUBTITLE_LIST_PAGE_SIZE
                    },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = EditorColors.TextPrimary,
                        fontFamily = DesktopFontFamily,
                        fontSize = 12.sp,
                    ),
                    cursorBrush = SolidColor(EditorColors.Accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged {
                            searchFocused = it.isFocused
                            onFieldTextEditingChange("subtitle-search", it.isFocused)
                        },
                )
            }
            if (searchQuery.isNotEmpty()) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = tr("清除搜索"),
                    tint = EditorColors.TextSecondary,
                    modifier = Modifier
                        .size(13.dp)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { searchQuery = "" },
                )
            }
        }

        if (filtered.isEmpty()) {
            Text(
                text = if (subtitleItems.isEmpty()) {
                    tr("暂无字幕，可点「新建」或「导入 SRT」，或在时间线右键添加。")
                } else {
                    tr("没有匹配的字幕")
                },
                color = EditorColors.TextTertiary,
                fontSize = 11.sp,
                modifier = Modifier.padding(vertical = 6.dp),
            )
        } else {
            val showing = filtered.take(visibleLimit)
            Column(modifier = Modifier.fillMaxWidth()) {
                showing.forEachIndexed { idx, item ->
                    val isSelected = item.id == selectedItem?.id
                    val isAtPlayhead = item.id == activeItem?.id
                    val rowBg = when {
                        isSelected -> EditorColors.SubtitleClipBase.copy(alpha = if (EditorColors.isDark) 0.58f else 0.72f)
                        isAtPlayhead -> EditorColors.AccentSoft
                        else -> androidx.compose.ui.graphics.Color.Transparent
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(EditorDimens.RadiusControl)
                            .background(rowBg)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable {
                                onSelectSubtitle(item.id)
                                onSeekTo(item.startMillis)
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${formatSubtitleTimecode(item.startMillis)} → ${formatSubtitleTimecode(item.endMillis)}",
                                color = if (isSelected) EditorColors.SubtitleClipSelected else EditorColors.TextSecondary,
                                fontSize = 11.sp,
                                style = TabularNumberStyle,
                            )
                            Text(
                                text = String.format(java.util.Locale.ROOT, "%.1fs", item.durationMillis / 1000.0),
                                color = EditorColors.TextTertiary,
                                fontSize = 11.sp,
                                style = TabularNumberStyle,
                            )
                        }
                        if (item.source.isNotBlank()) {
                            Text(
                                text = item.source.replace('\n', ' '),
                                color = EditorColors.TextPrimary,
                                fontSize = 12.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (item.translation.isNotBlank()) {
                            Text(
                                text = item.translation.replace('\n', ' '),
                                color = EditorColors.TextSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (!isSelected && !isAtPlayhead && idx < showing.lastIndex) {
                        val nextItem = showing[idx + 1]
                        if (nextItem.id != selectedItem?.id && nextItem.id != activeItem?.id) {
                            HorizontalDivider(color = EditorColors.Divider, thickness = 1.dp)
                        }
                    }
                }
                if (filtered.size > visibleLimit) {
                    val moreInteraction = remember { MutableInteractionSource() }
                    val moreHovered by moreInteraction.collectIsHoveredAsState()
                    Spacer(modifier = Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(28.dp)
                            .clip(EditorDimens.RadiusControl)
                            .background(if (moreHovered) EditorColors.Hover else EditorColors.Raised)
                            .hoverable(moreInteraction)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(
                                interactionSource = moreInteraction,
                                indication = null,
                                role = Role.Button,
                                onClick = { visibleLimit += SUBTITLE_LIST_PAGE_SIZE },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = tr("展开更多（剩余 {0} 条）", filtered.size - visibleLimit),
                            color = EditorColors.TextPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            style = TabularNumberStyle,
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = EditorColors.Divider, thickness = 1.dp)
    }
}

@Composable
private fun SelectedSubtitleCard(
    item: EditorSubtitleItem,
    indexLabel: String,
    canSplit: Boolean,
    hasNext: Boolean,
    onSeekToStart: () -> Unit,
    onUpdateText: (source: String, translation: String) -> Unit,
    onUpdateTiming: (startMillis: Long, endMillis: Long) -> Unit,
    onSplit: () -> Unit,
    onMergeNext: () -> Unit,
    onDelete: () -> Unit,
    onFieldTextEditingChange: (fieldKey: String, focused: Boolean) -> Unit,
    onTextEditSessionStart: () -> Unit,
) {
    var sourceDraft by remember(item.id) { mutableStateOf(item.source) }
    var translationDraft by remember(item.id) { mutableStateOf(item.translation) }
    var startText by remember(item.id) { mutableStateOf(formatSubtitleTimecode(item.startMillis)) }
    var endText by remember(item.id) { mutableStateOf(formatSubtitleTimecode(item.endMillis)) }
    var sourceFocused by remember { mutableStateOf(false) }
    var translationFocused by remember { mutableStateOf(false) }
    var startFocused by remember { mutableStateOf(false) }
    var endFocused by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            onFieldTextEditingChange("subtitle-source", false)
            onFieldTextEditingChange("subtitle-tr", false)
            onFieldTextEditingChange("subtitle-start", false)
            onFieldTextEditingChange("subtitle-end", false)
        }
    }

    LaunchedEffect(item.source) {
        if (!sourceFocused && sourceDraft != item.source) sourceDraft = item.source
    }
    LaunchedEffect(item.translation) {
        if (!translationFocused && translationDraft != item.translation) translationDraft = item.translation
    }
    LaunchedEffect(item.startMillis) {
        if (!startFocused) startText = formatSubtitleTimecode(item.startMillis)
    }
    LaunchedEffect(item.endMillis) {
        if (!endFocused) endText = formatSubtitleTimecode(item.endMillis)
    }

    fun commitTiming() {
        val parsedStart = parseSubtitleTimecode(startText)
        val parsedEnd = parseSubtitleTimecode(endText)
        val nextStart = parsedStart ?: item.startMillis
        val nextEnd = parsedEnd ?: item.endMillis
        onUpdateTiming(nextStart, nextEnd)
        // 无效输入时立即回滚显示真实有效时间码，防止脏文本滞留输入框
        if (parsedStart == null) startText = formatSubtitleTimecode(item.startMillis)
        if (parsedEnd == null) endText = formatSubtitleTimecode(item.endMillis)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(EditorDimens.RadiusControl)
            .background(EditorColors.SubtitleClipBase.copy(alpha = if (EditorColors.isDark) 0.40f else 0.55f))
            .padding(9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = if (indexLabel.isNotEmpty()) tr("编辑字幕 {0}", indexLabel) else tr("编辑字幕"),
                color = EditorColors.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                style = TabularNumberStyle,
            )
            Text(
                text = tr("定位开头"),
                color = EditorColors.Accent,
                fontSize = 11.sp,
                modifier = Modifier
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(onClick = onSeekToStart),
            )
        }

        // 原文输入框
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(tr("原文"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
            BasicTextField(
                value = sourceDraft,
                onValueChange = {
                    sourceDraft = it
                    onUpdateText(it, translationDraft)
                },
                textStyle = TextStyle(
                    color = EditorColors.TextPrimary,
                    fontFamily = DesktopFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                ),
                cursorBrush = SolidColor(EditorColors.Accent),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 38.dp, max = 96.dp)
                    .clip(EditorDimens.RadiusControl)
                    .background(EditorColors.InputBackground)
                    .then(
                        if (sourceFocused) {
                            Modifier.border(1.dp, EditorColors.Accent, EditorDimens.RadiusControl)
                        } else {
                            Modifier
                        },
                    )
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .onFocusChanged {
                        if (it.isFocused && !sourceFocused) onTextEditSessionStart()
                        sourceFocused = it.isFocused
                        onFieldTextEditingChange("subtitle-source", it.isFocused)
                    },
            )
        }

        // 译文输入框（可选）
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(tr("译文（可选）"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 30.dp, max = 72.dp)
                    .clip(EditorDimens.RadiusControl)
                    .background(EditorColors.InputBackground)
                    .then(
                        if (translationFocused) {
                            Modifier.border(1.dp, EditorColors.Accent, EditorDimens.RadiusControl)
                        } else {
                            Modifier
                        },
                    )
                    .padding(horizontal = 8.dp, vertical = 5.dp),
            ) {
                if (translationDraft.isEmpty()) {
                    Text(
                        text = tr("留空则仅显示原文"),
                        color = EditorColors.TextTertiary,
                        fontSize = 11.sp,
                    )
                }
                BasicTextField(
                    value = translationDraft,
                    onValueChange = {
                        translationDraft = it
                        onUpdateText(sourceDraft, it)
                    },
                    textStyle = TextStyle(
                        color = EditorColors.TextPrimary,
                        fontFamily = DesktopFontFamily,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    ),
                    cursorBrush = SolidColor(EditorColors.Accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged {
                            if (it.isFocused && !translationFocused) onTextEditSessionStart()
                            translationFocused = it.isFocused
                            onFieldTextEditingChange("subtitle-tr", it.isFocused)
                        },
                )
            }
        }

        // 入点 / 出点时间码精调
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            TimecodeEditField(
                label = tr("入点"),
                value = startText,
                onValueChange = { startText = it },
                onCommit = ::commitTiming,
                onNudge = { delta -> onUpdateTiming((item.startMillis + delta).coerceAtLeast(0L), item.endMillis) },
                onFocusChange = {
                    startFocused = it
                    onFieldTextEditingChange("subtitle-start", it)
                    if (!it) commitTiming()
                },
                modifier = Modifier.weight(1f),
            )
            TimecodeEditField(
                label = tr("出点"),
                value = endText,
                onValueChange = { endText = it },
                onCommit = ::commitTiming,
                onNudge = { delta -> onUpdateTiming(item.startMillis, (item.endMillis + delta).coerceAtLeast(item.startMillis + 100L)) },
                onFocusChange = {
                    endFocused = it
                    onFieldTextEditingChange("subtitle-end", it)
                    if (!it) commitTiming()
                },
                modifier = Modifier.weight(1f),
            )
        }

        // 操作按钮行
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            MiniActionChip(
                icon = Icons.Default.ContentCut,
                label = tr("分割"),
                tooltip = tr("在当前播放头处将字幕一分为二"),
                enabled = canSplit,
                onClick = onSplit,
                modifier = Modifier.weight(1f),
            )
            MiniActionChip(
                icon = Icons.AutoMirrored.Filled.MergeType,
                label = tr("合并"),
                tooltip = tr("与下一条字幕合并"),
                enabled = hasNext,
                onClick = onMergeNext,
                modifier = Modifier.weight(1f),
            )
            MiniActionChip(
                icon = Icons.Default.Delete,
                label = tr("删除"),
                tooltip = tr("删除当前字幕"),
                danger = true,
                onClick = onDelete,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun TimecodeEditField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    onCommit: () -> Unit,
    onNudge: (Long) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = EditorColors.TextSecondary, fontSize = 11.5.sp)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(
                color = EditorColors.TextPrimary,
                fontFamily = DesktopFontFamily,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                fontFeatureSettings = "tnum",
            ),
            cursorBrush = SolidColor(EditorColors.Accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onCommit() }),
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
                .clip(EditorDimens.RadiusControl)
                .background(EditorColors.InputBackground)
                .then(
                    if (focused) {
                        Modifier.border(1.dp, EditorColors.Accent, EditorDimens.RadiusControl)
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 6.dp, vertical = 5.dp)
                .onFocusChanged {
                    focused = it.isFocused
                    onFocusChange(it.isFocused)
                },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            SmallTimeChip(label = "-0.1s", onClick = { onNudge(-100L) })
            SmallTimeChip(label = "+0.1s", onClick = { onNudge(100L) })
        }
    }
}

@Composable
private fun SmallTimeChip(
    label: String,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        modifier = Modifier
            .clip(EditorDimens.RadiusControl)
            .background(if (hovered) EditorColors.Hover else EditorColors.Raised)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 6.dp, vertical = 2.5.dp),
    ) {
        Text(
            text = label,
            color = if (hovered) EditorColors.TextPrimary else EditorColors.TextSecondary,
            fontSize = 11.sp,
            style = TabularNumberStyle,
        )
    }
}

@Composable
private fun MiniActionChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tooltip: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    highlighted: Boolean = false,
    danger: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg = when {
        !enabled -> EditorColors.Raised.copy(alpha = 0.45f)
        highlighted && hovered -> EditorColors.AccentSoft.copy(alpha = 0.82f)
        highlighted -> EditorColors.AccentSoft
        danger && hovered -> EditorColors.Danger.copy(alpha = 0.22f)
        danger -> EditorColors.Danger.copy(alpha = 0.14f)
        hovered -> EditorColors.Hover
        else -> EditorColors.Raised
    }
    val fg = when {
        !enabled -> EditorColors.TextTertiary
        highlighted -> EditorColors.Accent
        danger -> EditorColors.Danger
        else -> EditorColors.TextPrimary
    }
    AppTooltip(text = tooltip) {
        Row(
            modifier = modifier
                .height(28.dp)
                .clip(EditorDimens.RadiusControl)
                .background(bg)
                .hoverable(interaction)
                .then(
                    if (enabled) {
                        Modifier
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(
                                interactionSource = interaction,
                                indication = null,
                                role = Role.Button,
                                onClick = onClick,
                            )
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = fg, modifier = Modifier.size(13.dp))
            Spacer(modifier = Modifier.width(3.dp))
            Text(
                text = label,
                color = fg,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
