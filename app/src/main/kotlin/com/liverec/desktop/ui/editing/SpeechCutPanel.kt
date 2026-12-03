package com.liverec.desktop.ui.editing

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.EditorSubtitleProgress
import com.liverec.desktop.editing.EditorSubtitleScope
import com.liverec.desktop.editing.SpeechCutDocument
import com.liverec.desktop.editing.SpeechCutEntry
import com.liverec.desktop.editing.SpeechCutOptions
import com.liverec.desktop.editing.collectSilenceCutRanges
import com.liverec.desktop.editing.searchSpeechCut
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.DesktopGhostButton
import com.liverec.desktop.ui.components.DesktopPrimaryButton
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.desktopSmoothWheelScroll
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import java.util.Locale

/** 时间线当前选中片段的轻量摘要，供「识别当前片段」菜单展示与禁用判定。 */
data class SpeechCutSelectedSegmentInfo(
    val segmentId: String,
    val index: Int,
    val durationMillis: Long,
    val isVideo: Boolean,
)

private val SILENCE_THRESHOLD_CHOICES = listOf(600L to "0.6s", 1_000L to "1.0s", 1_500L to "1.5s")
private val PAUSE_PADDING_CHOICES = listOf(0L to "0ms", 80L to "80ms", 120L to "120ms", 200L to "200ms")

/** 对口播文本内的关键词命中区段做大小写不敏感高亮。 */
internal fun buildHighlightedSpeechText(
    text: String,
    query: String,
    highlightBg: Color,
    highlightFg: Color,
): AnnotatedString {
    val needle = query.trim()
    if (needle.isEmpty() || text.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        var start = 0
        while (start < text.length) {
            val found = text.indexOf(needle, startIndex = start, ignoreCase = true)
            if (found < 0) break
            addStyle(
                style = SpanStyle(
                    background = highlightBg,
                    color = highlightFg,
                    fontWeight = FontWeight.SemiBold,
                ),
                start = found,
                end = found + needle.length,
            )
            start = found + needle.length
        }
    }
}

/** 环形递增/递减关键词命中下标。 */
internal fun nextSearchMatchIndex(current: Int, total: Int, step: Int): Int {
    if (total <= 0) return -1
    val safeCur = if (current in 0 until total) current else 0
    val raw = (safeCur + step) % total
    return if (raw < 0) raw + total else raw
}

/** 根据普通点击 / Ctrl 加选 / Shift 连选计算新的选中条目集合与锚点。 */
internal fun computeMultiSelectEntryIds(
    visibleIds: List<String>,
    currentSelection: Set<String>,
    anchorId: String?,
    clickedId: String,
    ctrlPressed: Boolean,
    shiftPressed: Boolean,
): Pair<Set<String>, String> {
    if (shiftPressed && anchorId != null) {
        val anchorIdx = visibleIds.indexOf(anchorId)
        val clickedIdx = visibleIds.indexOf(clickedId)
        if (anchorIdx >= 0 && clickedIdx >= 0) {
            val from = minOf(anchorIdx, clickedIdx)
            val to = maxOf(anchorIdx, clickedIdx)
            val rangeIds = visibleIds.subList(from, to + 1).toSet()
            val merged = if (ctrlPressed) currentSelection + rangeIds else rangeIds
            return merged to anchorId
        }
    }
    if (ctrlPressed) {
        val toggled = if (clickedId in currentSelection) {
            currentSelection - clickedId
        } else {
            currentSelection + clickedId
        }
        return toggled to clickedId
    }
    return setOf(clickedId) to clickedId
}

/**
 * 剪映同款「智能剪口播」左栏全高工作面板：
 * - 顶部直连字幕识别（全部 / 选中片段 / 重新识别）与实时进度条 + 取消；
 * - 关键词快速定位搜索框（命中计数 `i/N`、上/下跳定位、Enter 跳播放头、行内关键词高亮）；
 * - 一键去气口/静音（支持 `0.6s / 1.0s / 1.5s` 阈值与留白微调）、一键去水词（语气词+重复口吃）、显示/隐藏已删切换；
 * - 流式文字 + 内联静音胶囊 `[...1.2s]`，播放头实时高亮，点击直达，支持 Ctrl/Shift 多选与剪映风格情境操作条。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpeechCutPanel(
    document: SpeechCutDocument,
    options: SpeechCutOptions,
    onOptionsChange: (SpeechCutOptions) -> Unit,
    playheadMsProvider: () -> Long,
    hasSegments: Boolean,
    hasSubtitles: Boolean,
    selectedSegment: SpeechCutSelectedSegmentInfo?,
    recognitionProgress: EditorSubtitleProgress?,
    onRecognize: (scope: EditorSubtitleScope, forceReRecognize: Boolean) -> Unit,
    onCancelRecognition: () -> Unit,
    onSeek: (Long) -> Unit,
    onCutSilences: () -> Unit,
    onCutFillers: () -> Unit,
    onDeleteEntries: (Set<String>) -> Unit,
    onSplitAtMillis: (Long) -> Unit,
    canUndo: Boolean,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
    recognitionError: String? = null,
    onDismissRecognitionError: () -> Unit = {},
    onTextEditingChange: (Boolean) -> Unit = {},
    embedded: Boolean = false,
    initialShowDeleted: Boolean = false,
    initialSelectedEntryIds: Set<String> = emptySet(),
    initialSearchQuery: String = "",
    subtitlesStale: Boolean = false,
) {
    var searchQuery by remember { mutableStateOf(initialSearchQuery) }
    var activeMatchIndex by remember { mutableIntStateOf(0) }
    var showDeleted by remember { mutableStateOf(initialShowDeleted) }
    var selectedEntryIds by remember { mutableStateOf(initialSelectedEntryIds) }
    var selectionAnchorId by remember { mutableStateOf(initialSelectedEntryIds.firstOrNull()) }
    var recognizeMenuExpanded by remember { mutableStateOf(false) }
    var silenceSettingsExpanded by remember { mutableStateOf(false) }
    var ctrlPressed by remember { mutableStateOf(false) }
    var shiftPressed by remember { mutableStateOf(false) }

    val currentOnTextEditingChange by rememberUpdatedState(onTextEditingChange)
    DisposableEffect(Unit) {
        onDispose { currentOnTextEditingChange(false) }
    }

    val visibleEntries = remember(document, showDeleted) { document.visibleEntries(showDeleted) }
    val visibleIds = remember(visibleEntries) { visibleEntries.map { it.id } }
    val entryById = remember(document) { document.entries.associateBy { it.id } }

    // 清理已不存在的选中 ID（例如切换项目或撤销后）
    LaunchedEffect(entryById) {
        val valid = selectedEntryIds.filterTo(LinkedHashSet()) { it in entryById }
        if (valid.size != selectedEntryIds.size) {
            selectedEntryIds = valid
            if (selectionAnchorId !in entryById) selectionAnchorId = valid.firstOrNull()
        }
    }

    val searchMatches = remember(document, searchQuery, showDeleted) {
        searchSpeechCut(document, searchQuery, includeDeleted = showDeleted)
    }
    LaunchedEffect(searchMatches) {
        activeMatchIndex = if (searchMatches.isEmpty()) 0 else activeMatchIndex.coerceIn(0, searchMatches.lastIndex)
    }
    val focusedMatchId = searchMatches.getOrNull(activeMatchIndex)

    val silenceCutRanges = remember(document, options) { collectSilenceCutRanges(document, options) }
    val silenceCount = silenceCutRanges.size
    val fillerCount = document.fillerEntryIds.size
    val deletedCount = document.deletedEntries.size
    val activeUtteranceCount = remember(document) { document.utterances.count { !it.deleted } }
    val hasUtterances = document.utterances.isNotEmpty()

    val selectedEntries = remember(selectedEntryIds, visibleEntries, entryById) {
        selectedEntryIds.mapNotNull { entryById[it] }.sortedBy { it.startMillis }
    }
    val activeSelectedIds = remember(selectedEntries) {
        selectedEntries.filterNot { it.deleted }.map { it.id }.toSet()
    }
    val selectedRange: ClipRange? = remember(selectedEntries) {
        val active = selectedEntries.filterNot { it.deleted }
        if (active.isEmpty()) null else ClipRange(active.minOf { it.startMillis }, active.maxOf { it.endMillis })
    }

    fun jumpToMatch(index: Int) {
        val id = searchMatches.getOrNull(index) ?: return
        activeMatchIndex = index
        val target = entryById[id] ?: return
        selectedEntryIds = setOf(id)
        selectionAnchorId = id
        onSeek(target.startMillis)
    }

    val scrollState = rememberScrollState()
    val isRecognizing = recognitionProgress != null

    val contentBlock: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .onPreviewKeyEvent { ev ->
                    ctrlPressed = ev.isCtrlPressed
                    shiftPressed = ev.isShiftPressed
                    false
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            ctrlPressed = event.keyboardModifiers.isCtrlPressed
                            shiftPressed = event.keyboardModifiers.isShiftPressed
                        }
                    }
                }
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            // ── 1. 顶栏：标题 + 统计 + 识别字幕下拉入口 ──
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = "智能剪口播",
                        color = EditorColors.TextPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (activeUtteranceCount > 0) {
                            "$activeUtteranceCount 句 · ${timecode(document.totalDurationMillis)}"
                        } else {
                            "文字流同步删减"
                        },
                        color = EditorColors.TextSecondary,
                        fontSize = 10.sp,
                        style = TabularNumberStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // 「识别字幕」下拉菜单触发按钮
                Box {
                    val recInteraction = remember { MutableInteractionSource() }
                    val recHovered by recInteraction.collectIsHoveredAsState()
                    val recEnabled = hasSegments && !isRecognizing
                    val recShape = RoundedCornerShape(8.dp)
                    AppTooltip(
                        text = when {
                            isRecognizing -> "正在识别时间线字幕…"
                            !hasSegments -> "请先向时间线添加视频素材"
                            else -> "直连内置语音引擎识别全部或当前选中片段字幕"
                        },
                    ) {
                        Row(
                            modifier = Modifier
                                .height(28.dp)
                                .clip(recShape)
                                .background(
                                    when {
                                        !recEnabled -> EditorColors.Raised.copy(alpha = 0.65f)
                                        recHovered -> EditorColors.Accent.copy(alpha = 0.22f)
                                        else -> EditorColors.AccentSoft
                                    },
                                )
                                .border(
                                    width = 0.8.dp,
                                    color = if (recEnabled) EditorColors.Accent.copy(alpha = 0.52f) else EditorColors.Divider,
                                    shape = recShape,
                                )
                                .hoverable(recInteraction)
                                .pointerHoverIcon(if (recEnabled) PointerIcon.Hand else PointerIcon.Default)
                                .clickable(
                                    interactionSource = recInteraction,
                                    indication = null,
                                    enabled = recEnabled,
                                    role = Role.Button,
                                    onClick = { recognizeMenuExpanded = true },
                                )
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Subtitles,
                                contentDescription = null,
                                tint = if (recEnabled) EditorColors.Accent else EditorColors.TextSecondary,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = if (isRecognizing) "识别中…" else "识别字幕",
                                color = if (recEnabled) EditorColors.Accent else EditorColors.TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = null,
                                tint = if (recEnabled) EditorColors.Accent else EditorColors.TextSecondary,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }

                    val canRecognizeSelected = selectedSegment != null && selectedSegment.isVideo
                    val selectedSegSubtitle = when {
                        selectedSegment == null -> "请先在时间线选中一个片段"
                        !selectedSegment.isVideo -> "当前选中为静态图片，无语音"
                        else -> "第 ${selectedSegment.index + 1} 段 · ${timecode(selectedSegment.durationMillis)}"
                    }
                    DropdownMenu(
                        expanded = recognizeMenuExpanded,
                        onDismissRequest = { recognizeMenuExpanded = false },
                        containerColor = EditorColors.OverlaySurface,
                        border = BorderStroke(0.8.dp, EditorColors.Divider),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        DropdownMenuItem(
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(
                                        text = "识别全部",
                                        color = EditorColors.TextPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(
                                        text = "整条时间线（优先复用录播场次字幕）",
                                        color = EditorColors.TextSecondary,
                                        fontSize = 10.sp,
                                    )
                                }
                            },
                            onClick = {
                                recognizeMenuExpanded = false
                                onRecognize(EditorSubtitleScope.All, false)
                            },
                        )
                        AppTooltip(if (canRecognizeSelected) "仅识别并更新该视频段区间字幕" else selectedSegSubtitle) {
                            DropdownMenuItem(
                                enabled = canRecognizeSelected,
                                text = {
                                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                        Text(
                                            text = "识别当前片段",
                                            color = if (canRecognizeSelected) EditorColors.TextPrimary else EditorColors.TextSecondary.copy(alpha = 0.55f),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            text = selectedSegSubtitle,
                                            color = EditorColors.TextSecondary.copy(alpha = if (canRecognizeSelected) 0.9f else 0.55f),
                                            fontSize = 10.sp,
                                            style = TabularNumberStyle,
                                        )
                                    }
                                },
                                onClick = {
                                    val seg = selectedSegment ?: return@DropdownMenuItem
                                    recognizeMenuExpanded = false
                                    onRecognize(EditorSubtitleScope.Segment(seg.segmentId), false)
                                },
                            )
                        }
                        if (hasSubtitles) {
                            HorizontalDivider(
                                color = EditorColors.Divider,
                                thickness = 0.6.dp,
                                modifier = Modifier.padding(vertical = 3.dp),
                            )
                            DropdownMenuItem(
                                text = {
                                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                        Text(
                                            text = "重新识别全部",
                                            color = EditorColors.Warning,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            text = "忽略已有缓存，强制重新语音识别",
                                            color = EditorColors.TextSecondary,
                                            fontSize = 10.sp,
                                        )
                                    }
                                },
                                onClick = {
                                    recognizeMenuExpanded = false
                                    onRecognize(EditorSubtitleScope.All, true)
                                },
                            )
                            DropdownMenuItem(
                                enabled = canRecognizeSelected,
                                text = {
                                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                        Text(
                                            text = "重新识别当前片段",
                                            color = if (canRecognizeSelected) EditorColors.Warning else EditorColors.TextSecondary.copy(alpha = 0.55f),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            text = selectedSegSubtitle,
                                            color = EditorColors.TextSecondary.copy(alpha = if (canRecognizeSelected) 0.9f else 0.55f),
                                            fontSize = 10.sp,
                                            style = TabularNumberStyle,
                                        )
                                    }
                                },
                                onClick = {
                                    val seg = selectedSegment ?: return@DropdownMenuItem
                                    recognizeMenuExpanded = false
                                    onRecognize(EditorSubtitleScope.Segment(seg.segmentId), true)
                                },
                            )
                        }
                    }
                }
            }

            // ── 2. 识别实时进度条 + 取消按钮 ──
            if (recognitionProgress != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(EditorColors.AccentSoft)
                        .border(0.7.dp, EditorColors.Accent.copy(alpha = 0.40f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "${recognitionProgress.stage} · ${(recognitionProgress.fraction.coerceIn(0f, 1f) * 100f).toInt()}%",
                            color = EditorColors.Accent,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TabularNumberStyle,
                            maxLines = 1,
                        )
                        Spacer(Modifier.weight(1f))
                        DesktopGhostButton(
                            onClick = onCancelRecognition,
                            danger = true,
                            contentPadding = PaddingValues(horizontal = 6.dp),
                            modifier = Modifier.height(22.dp),
                        ) {
                            Text("取消", fontSize = 10.sp)
                        }
                    }
                    Text(
                        text = recognitionProgress.message,
                        color = EditorColors.TextSecondary,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    LinearProgressIndicator(
                        progress = { recognitionProgress.fraction.coerceIn(0.04f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape),
                        color = EditorColors.Accent,
                        trackColor = EditorColors.Raised,
                    )
                }
            }

            // ── 3. 配置缺失 / 识别错误引导提示条 ──
            if (!recognitionError.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(EditorColors.Warning.copy(alpha = if (EditorColors.isDark) 0.14f else 0.12f))
                        .border(0.7.dp, EditorColors.Warning.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = EditorColors.Warning,
                        modifier = Modifier.padding(top = 1.dp).size(13.dp),
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = recognitionError,
                            color = EditorColors.TextPrimary,
                            fontSize = 10.5.sp,
                            lineHeight = 14.sp,
                        )
                        Text(
                            text = "请前往「设置 → 语音字幕」检查或启用引擎与模型配置",
                            color = EditorColors.Warning,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    AppTooltip("关闭提示") {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(role = Role.Button, onClick = onDismissRecognitionError),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "关闭提示",
                                tint = EditorColors.TextSecondary,
                                modifier = Modifier.size(11.dp),
                            )
                        }
                    }
                }
            }

            // ── 4. 字幕时间戳失效保护 ──
            if (subtitlesStale) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(EditorColors.Warning.copy(alpha = if (EditorColors.isDark) 0.14f else 0.12f))
                        .border(0.7.dp, EditorColors.Warning.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = EditorColors.Warning,
                            modifier = Modifier.padding(top = 1.dp).size(13.dp),
                        )
                        Text(
                            text = "时间线已手动调整，现有字幕时间戳已失效，请重新识别后再剪口播或烧录",
                            color = EditorColors.TextPrimary,
                            fontSize = 10.5.sp,
                            lineHeight = 14.sp,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    DesktopSecondaryButton(
                        onClick = { onRecognize(EditorSubtitleScope.All, true) },
                        enabled = hasSegments && !isRecognizing,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.height(26.dp).align(Alignment.End),
                    ) {
                        Text("重新识别", fontSize = 10.sp)
                    }
                }
            }

            // ── 5. 关键词快速定位搜索条 ──
            SpeechCutSearchBar(
                value = searchQuery,
                onValueChange = {
                    searchQuery = it
                    activeMatchIndex = 0
                },
                matchIndex = if (searchMatches.isEmpty()) 0 else activeMatchIndex + 1,
                matchTotal = searchMatches.size,
                onPrevMatch = {
                    if (searchMatches.isNotEmpty()) {
                        jumpToMatch(nextSearchMatchIndex(activeMatchIndex, searchMatches.size, -1))
                    }
                },
                onNextMatch = {
                    if (searchMatches.isNotEmpty()) {
                        jumpToMatch(nextSearchMatchIndex(activeMatchIndex, searchMatches.size, 1))
                    }
                },
                onSubmitEnter = {
                    if (searchMatches.isNotEmpty()) {
                        jumpToMatch(activeMatchIndex.coerceIn(0, searchMatches.lastIndex))
                    }
                },
                onFocusChanged = { currentOnTextEditingChange(it) },
            )

            // ── 5. 智能工具条：一键去气口/静音 + 阈值 + 一键去水词 + 显示/隐藏已删 ──
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                // 一键去气口/静音
                SpeechToolbarChip(
                    icon = Icons.Default.GraphicEq,
                    label = if (silenceCount > 0) "去气口 ($silenceCount)" else "去气口",
                    tooltip = when {
                        !hasUtterances -> "请先点击上方「识别字幕」识别口播内容"
                        subtitlesStale -> "时间线调整后字幕已失效，请重新识别"
                        silenceCount > 0 -> "一键裁除 ≥${formatThresholdSec(options.minPauseMillis)} 的静音气口（共 $silenceCount 处，保留 ${options.keepPausePaddingMillis}ms 呼吸留白）"
                        else -> "当前阈值下没有可裁除的静音停顿"
                    },
                    enabled = hasUtterances && !subtitlesStale && silenceCount > 0 && !isRecognizing,
                    highlighted = silenceCount > 0,
                    onClick = {
                        selectedEntryIds = emptySet()
                        onCutSilences()
                    },
                )

                // 气口阈值与留白微调下拉
                Box {
                    SpeechToolbarChip(
                        icon = Icons.Default.Tune,
                        label = formatThresholdSec(options.minPauseMillis),
                        tooltip = "调整静音判定阈值（当前 ≥${formatThresholdSec(options.minPauseMillis)}，留白 ${options.keepPausePaddingMillis}ms）",
                        enabled = true,
                        highlighted = false,
                        onClick = { silenceSettingsExpanded = true },
                    )
                    DropdownMenu(
                        expanded = silenceSettingsExpanded,
                        onDismissRequest = { silenceSettingsExpanded = false },
                        containerColor = EditorColors.OverlaySurface,
                        border = BorderStroke(0.8.dp, EditorColors.Divider),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Column(
                            modifier = Modifier.widthIn(min = 196.dp).padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "静音气口判定阈值",
                                color = EditorColors.TextPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                SILENCE_THRESHOLD_CHOICES.forEach { (ms, label) ->
                                    val active = options.minPauseMillis == ms
                                    CompactOptionPill(
                                        label = label,
                                        selected = active,
                                        onClick = {
                                            onOptionsChange(options.copy(minPauseMillis = ms).sanitized())
                                        },
                                    )
                                }
                            }
                            HorizontalDivider(color = EditorColors.Divider, thickness = 0.6.dp)
                            Text(
                                text = "剪除后保留呼吸留白",
                                color = EditorColors.TextPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                PAUSE_PADDING_CHOICES.forEach { (ms, label) ->
                                    val active = options.keepPausePaddingMillis == ms
                                    CompactOptionPill(
                                        label = label,
                                        selected = active,
                                        onClick = {
                                            onOptionsChange(options.copy(keepPausePaddingMillis = ms).sanitized())
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                // 一键去水词（语气词 + 重复口吃）
                SpeechToolbarChip(
                    icon = Icons.Default.AutoAwesome,
                    label = if (fillerCount > 0) "去水词 ($fillerCount)" else "去水词",
                    tooltip = when {
                        !hasUtterances -> "请先点击上方「识别字幕」识别口播内容"
                        subtitlesStale -> "时间线调整后字幕已失效，请重新识别"
                        fillerCount > 0 -> "一键删除语气词、口癖与重复口吃（已检出 $fillerCount 处）"
                        else -> "当前未检出语气水词或重复口吃"
                    },
                    enabled = hasUtterances && !subtitlesStale && fillerCount > 0 && !isRecognizing,
                    highlighted = fillerCount > 0,
                    warningAccent = fillerCount > 0,
                    onClick = {
                        selectedEntryIds = emptySet()
                        onCutFillers()
                    },
                )

                // 显示/隐藏已删切换（眼睛按钮）
                AppTooltip(
                    text = if (showDeleted) {
                        "当前显示已删片段（$deletedCount 处），点击隐藏"
                    } else {
                        "显示已删片段（$deletedCount 处）"
                    },
                ) {
                    val eyeInteraction = remember { MutableInteractionSource() }
                    val eyeHovered by eyeInteraction.collectIsHoveredAsState()
                    val eyeShape = RoundedCornerShape(7.dp)
                    Row(
                        modifier = Modifier
                            .height(26.dp)
                            .clip(eyeShape)
                            .background(
                                when {
                                    showDeleted -> EditorColors.AccentSoft
                                    eyeHovered -> EditorColors.Hover
                                    else -> EditorColors.Raised
                                },
                            )
                            .border(
                                width = 0.7.dp,
                                color = if (showDeleted) EditorColors.Accent.copy(alpha = 0.55f) else EditorColors.Divider,
                                shape = eyeShape,
                            )
                            .hoverable(eyeInteraction)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(
                                interactionSource = eyeInteraction,
                                indication = null,
                                role = Role.Switch,
                                onClick = { showDeleted = !showDeleted },
                            )
                            .padding(horizontal = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            imageVector = if (showDeleted) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                            contentDescription = if (showDeleted) "隐藏已删片段" else "显示已删片段",
                            tint = if (showDeleted) EditorColors.Accent else EditorColors.TextSecondary,
                            modifier = Modifier.size(13.dp),
                        )
                        if (deletedCount > 0) {
                            Text(
                                text = "$deletedCount",
                                color = if (showDeleted) EditorColors.Accent else EditorColors.TextSecondary,
                                fontSize = 10.sp,
                                style = TabularNumberStyle,
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = EditorColors.Divider, thickness = 0.6.dp)

            // ── 6. 流式口播文字主体区 ──
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (visibleEntries.isEmpty()) {
                    SpeechCutEmptyState(
                        hasSegments = hasSegments,
                        hasDeletedOnly = document.entries.isNotEmpty() && !showDeleted,
                        selectedSegment = selectedSegment,
                        isRecognizing = isRecognizing,
                        onShowDeleted = { showDeleted = true },
                        onRecognizeAll = { onRecognize(EditorSubtitleScope.All, false) },
                        onRecognizeSelected = { segId ->
                            onRecognize(EditorSubtitleScope.Segment(segId), false)
                        },
                    )
                } else {
                    SpeechCutTranscriptFlow(
                        entries = visibleEntries,
                        document = document,
                        playheadMsProvider = playheadMsProvider,
                        selectedEntryIds = selectedEntryIds,
                        searchQuery = searchQuery,
                        focusedMatchId = focusedMatchId,
                        scrollState = scrollState,
                        onEntryClick = { entry ->
                            val (nextSel, nextAnchor) = computeMultiSelectEntryIds(
                                visibleIds = visibleIds,
                                currentSelection = selectedEntryIds,
                                anchorId = selectionAnchorId,
                                clickedId = entry.id,
                                ctrlPressed = ctrlPressed,
                                shiftPressed = shiftPressed,
                            )
                            selectedEntryIds = nextSel
                            selectionAnchorId = nextAnchor
                            onSeek(entry.startMillis)
                        },
                    )
                    if (scrollState.maxValue > 0) {
                        AppVerticalScrollbar(
                            scrollState = scrollState,
                            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp),
                        )
                    }
                }
            }

            // ── 7. 剪映风格情境操作条（选中任意条目后自动浮现） ──
            if (selectedEntries.isNotEmpty()) {
                val singleActiveEntry = selectedEntries.singleOrNull { !it.deleted }
                    .takeIf { selectedEntries.size == 1 }
                val summaryText = if (selectedRange != null) {
                    val durSec = (selectedRange.endMillis - selectedRange.startMillis).coerceAtLeast(0L) / 1000.0
                    "已选 ${selectedEntries.size} 项 · ${timecode(selectedRange.startMillis)} (${String.format(Locale.US, "%.1fs", durSec)})"
                } else {
                    "已选 ${selectedEntries.size} 项（已删除，可撤销恢复）"
                }

                SpeechCutSelectionBar(
                    summaryText = summaryText,
                    canDelete = activeSelectedIds.isNotEmpty() && !isRecognizing && !subtitlesStale,
                    canSplit = singleActiveEntry != null && !isRecognizing && !subtitlesStale,
                    canReRecognize = selectedRange != null && !isRecognizing && !subtitlesStale,
                    canUndo = canUndo,
                    onDelete = {
                        if (activeSelectedIds.isNotEmpty()) {
                            onDeleteEntries(activeSelectedIds)
                            selectedEntryIds = emptySet()
                            selectionAnchorId = null
                        }
                    },
                    onSplit = {
                        singleActiveEntry?.let { entry ->
                            onSplitAtMillis(entry.startMillis)
                        }
                    },
                    onReRecognize = {
                        selectedRange?.let { range ->
                            if (range.endMillis > range.startMillis) {
                                onRecognize(EditorSubtitleScope.Range(range.startMillis, range.endMillis), true)
                            }
                        }
                    },
                    onUndo = onUndo,
                    onClearSelection = {
                        selectedEntryIds = emptySet()
                        selectionAnchorId = null
                    },
                )
            }
        }
    }

    if (embedded) {
        Box(modifier = modifier.fillMaxSize()) {
            contentBlock()
        }
    } else {
        Surface(
            color = EditorColors.Panel,
            shape = AppDimens.RadiusCard,
            modifier = modifier
                .fillMaxSize()
                .border(0.8.dp, EditorColors.Divider, AppDimens.RadiusCard),
        ) {
            contentBlock()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpeechCutTranscriptFlow(
    entries: List<SpeechCutEntry>,
    document: SpeechCutDocument,
    playheadMsProvider: () -> Long,
    selectedEntryIds: Set<String>,
    searchQuery: String,
    focusedMatchId: String?,
    scrollState: androidx.compose.foundation.ScrollState,
    onEntryClick: (SpeechCutEntry) -> Unit,
) {
    // 将 playhead 读取收敛到 Flow 层内部，减少外层工具条重组
    val playheadMs = playheadMsProvider()
    val activeEntryId = document.entryAt(playheadMs)?.id

    Column(
        modifier = Modifier
            .fillMaxSize()
            .desktopSmoothWheelScroll(scrollState)
            .verticalScroll(scrollState)
            .padding(end = 8.dp, top = 2.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            entries.forEach { entry ->
                val isSelected = entry.id in selectedEntryIds
                val isPlayingHere = !entry.deleted && entry.id == activeEntryId
                val isFocusedSearchMatch = entry.id == focusedMatchId
                when (entry) {
                    is SpeechCutEntry.Pause -> PauseTokenChip(
                        entry = entry,
                        selected = isSelected,
                        activePlayhead = isPlayingHere,
                        onClick = { onEntryClick(entry) },
                    )
                    is SpeechCutEntry.Utterance -> UtteranceTokenChip(
                        entry = entry,
                        selected = isSelected,
                        activePlayhead = isPlayingHere,
                        focusedMatch = isFocusedSearchMatch,
                        searchQuery = searchQuery,
                        onClick = { onEntryClick(entry) },
                    )
                }
            }
        }
    }
}

@Composable
private fun UtteranceTokenChip(
    entry: SpeechCutEntry.Utterance,
    selected: Boolean,
    activePlayhead: Boolean,
    focusedMatch: Boolean,
    searchQuery: String,
    onClick: () -> Unit,
) {
    val interaction = remember(entry.id) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val isFlagged = !entry.deleted && (entry.isFiller || entry.isRepeat)
    val shape = RoundedCornerShape(6.dp)

    val bg = when {
        entry.deleted -> EditorColors.Track.copy(alpha = 0.65f)
        selected -> EditorColors.SnapGuide.copy(alpha = if (EditorColors.isDark) 0.24f else 0.18f)
        focusedMatch -> EditorColors.Warning.copy(alpha = if (EditorColors.isDark) 0.24f else 0.18f)
        activePlayhead -> EditorColors.AccentSoft
        isFlagged -> EditorColors.Warning.copy(alpha = if (EditorColors.isDark) 0.12f else 0.10f)
        hovered -> EditorColors.Hover.copy(alpha = 0.72f)
        else -> Color.Transparent
    }
    val borderColor = when {
        selected -> EditorColors.SnapGuide.copy(alpha = 0.80f)
        focusedMatch -> EditorColors.Warning.copy(alpha = 0.85f)
        activePlayhead -> EditorColors.Accent.copy(alpha = 0.65f)
        isFlagged -> EditorColors.Warning.copy(alpha = 0.42f)
        else -> Color.Transparent
    }
    val textColor = when {
        entry.deleted -> EditorColors.TextSecondary.copy(alpha = 0.52f)
        activePlayhead -> EditorColors.TextPrimary
        else -> EditorColors.TextPrimary.copy(alpha = 0.94f)
    }

    val tooltipText = buildString {
        append(timecode(entry.startMillis))
        append(" - ")
        append(timecode(entry.endMillis))
        if (entry.deleted) {
            append(" · 已删除")
        } else {
            val reason = entry.fillerReason ?: if (entry.isRepeat) "检测到相邻重复口吃" else null
            if (!reason.isNullOrBlank()) {
                append(" · ")
                append(reason)
            }
        }
        if (!entry.translation.isNullOrBlank()) {
            append("\n译文：")
            append(entry.translation)
        }
    }

    val highlightBg = if (focusedMatch) {
        EditorColors.Warning.copy(alpha = 0.45f)
    } else {
        EditorColors.Accent.copy(alpha = 0.30f)
    }
    val highlightFg = EditorColors.TextPrimary
    val highlighted = remember(entry.text, searchQuery, highlightBg, highlightFg) {
        buildHighlightedSpeechText(
            text = entry.text,
            query = searchQuery,
            highlightBg = highlightBg,
            highlightFg = highlightFg,
        )
    }

    AppTooltip(tooltipText) {
        Row(
            modifier = Modifier
                .clip(shape)
                .background(bg)
                .then(if (borderColor != Color.Transparent) Modifier.border(0.8.dp, borderColor, shape) else Modifier)
                .hoverable(interaction)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                )
                .padding(horizontal = 5.dp, vertical = 2.5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (isFlagged) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(EditorColors.Warning),
                )
            }
            Text(
                text = highlighted,
                color = textColor,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                fontWeight = if (activePlayhead || selected) FontWeight.Medium else FontWeight.Normal,
                textDecoration = when {
                    entry.deleted -> TextDecoration.LineThrough
                    isFlagged -> TextDecoration.Underline
                    else -> TextDecoration.None
                },
            )
            if (isFlagged) {
                Text(
                    text = if (entry.isRepeat && !entry.isFiller) "重复" else "水词",
                    color = EditorColors.Warning,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(EditorColors.Warning.copy(alpha = 0.16f))
                        .padding(horizontal = 3.5.dp, vertical = 0.5.dp),
                )
            }
        }
    }
}

@Composable
private fun PauseTokenChip(
    entry: SpeechCutEntry.Pause,
    selected: Boolean,
    activePlayhead: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember(entry.id) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(6.dp)
    val bg = when {
        entry.deleted -> EditorColors.Track.copy(alpha = 0.55f)
        selected -> EditorColors.SnapGuide.copy(alpha = if (EditorColors.isDark) 0.24f else 0.18f)
        activePlayhead -> EditorColors.AccentSoft
        hovered -> EditorColors.Hover
        else -> EditorColors.Raised.copy(alpha = 0.72f)
    }
    val border = when {
        selected -> EditorColors.SnapGuide.copy(alpha = 0.80f)
        activePlayhead -> EditorColors.Accent.copy(alpha = 0.65f)
        else -> EditorColors.Divider.copy(alpha = 0.7f)
    }
    val ink = when {
        entry.deleted -> EditorColors.TextSecondary.copy(alpha = 0.48f)
        activePlayhead -> EditorColors.Accent
        selected -> EditorColors.TextPrimary
        else -> EditorColors.TextSecondary
    }
    val tooltip = if (entry.deleted) {
        "已删除静音停顿 ${entry.formatLabel()}"
    } else {
        "静音停顿 ${entry.formatLabel()}（${timecode(entry.startMillis)} - ${timecode(entry.endMillis)}），点击跳转并可选中删除"
    }

    AppTooltip(tooltip) {
        Box(
            modifier = Modifier
                .clip(shape)
                .background(bg)
                .border(0.7.dp, border, shape)
                .hoverable(interaction)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                )
                .padding(horizontal = 5.dp, vertical = 2.5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = entry.formatLabel(),
                color = ink,
                fontSize = 10.5.sp,
                style = TabularNumberStyle,
                textDecoration = if (entry.deleted) TextDecoration.LineThrough else TextDecoration.None,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SpeechCutSelectionBar(
    summaryText: String,
    canDelete: Boolean,
    canSplit: Boolean,
    canReRecognize: Boolean,
    canUndo: Boolean,
    onDelete: () -> Unit,
    onSplit: () -> Unit,
    onReRecognize: () -> Unit,
    onUndo: () -> Unit,
    onClearSelection: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(EditorColors.OverlaySurface)
            .border(0.8.dp, EditorColors.SnapGuide.copy(alpha = 0.55f), shape)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = summaryText,
                color = EditorColors.TextSecondary,
                fontSize = 10.sp,
                style = TabularNumberStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            AppTooltip("取消选中") {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(EditorColors.Raised)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(role = Role.Button, onClick = onClearSelection),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "取消选中",
                        tint = EditorColors.TextSecondary,
                        modifier = Modifier.size(11.dp),
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SelectionActionButton(
                icon = Icons.Default.DeleteOutline,
                label = "删除该段",
                tooltip = if (canDelete) "非破坏性删减选中口播片段与对应视频时间轴" else "已删除条目不可重复裁除",
                enabled = canDelete,
                danger = true,
                onClick = onDelete,
                modifier = Modifier.weight(1f),
            )
            SelectionActionButton(
                icon = Icons.Default.ContentCut,
                label = "分割",
                tooltip = if (canSplit) "在选中口播起止边界处分割时间线片段" else "请单选一条未删口播再执行分割",
                enabled = canSplit,
                onClick = onSplit,
                modifier = Modifier.weight(1f),
            )
            SelectionActionButton(
                icon = Icons.Default.Refresh,
                label = "重识",
                tooltip = if (canReRecognize) "仅重新识别当前选中区间字幕（保留其余区间）" else "当前无法重识选中区间",
                enabled = canReRecognize,
                onClick = onReRecognize,
                modifier = Modifier.weight(1f),
            )
            SelectionActionButton(
                icon = Icons.AutoMirrored.Filled.Undo,
                label = "恢复",
                tooltip = if (canUndo) "撤销上一步剪口播操作 (Ctrl+Z)" else "没有可恢复的历史步骤",
                enabled = canUndo,
                onClick = onUndo,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SelectionActionButton(
    icon: ImageVector,
    label: String,
    tooltip: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(7.dp)
    val bg = when {
        !enabled -> EditorColors.Raised.copy(alpha = 0.45f)
        danger && hovered -> EditorColors.Danger.copy(alpha = 0.22f)
        danger -> EditorColors.Danger.copy(alpha = 0.12f)
        hovered -> EditorColors.Hover
        else -> EditorColors.Raised
    }
    val ink = when {
        !enabled -> EditorColors.TextSecondary.copy(alpha = 0.42f)
        danger -> EditorColors.Danger
        else -> EditorColors.TextPrimary
    }
    Box(modifier = modifier) {
        AppTooltip(tooltip) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp)
                    .clip(shape)
                    .background(bg)
                    .border(
                        width = 0.7.dp,
                        color = if (danger && enabled) EditorColors.Danger.copy(alpha = 0.42f) else EditorColors.Divider,
                        shape = shape,
                    )
                    .hoverable(interaction)
                    .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
                    .clickable(
                        interactionSource = interaction,
                        indication = null,
                        enabled = enabled,
                        role = Role.Button,
                        onClick = onClick,
                    )
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(imageVector = icon, contentDescription = label, tint = ink, modifier = Modifier.size(12.dp))
                Spacer(Modifier.width(2.dp))
                Text(
                    text = label,
                    color = ink,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SpeechCutSearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    matchIndex: Int,
    matchTotal: Int,
    onPrevMatch: () -> Unit,
    onNextMatch: () -> Unit,
    onSubmitEnter: () -> Unit,
    onFocusChanged: (Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    val borderColor by animateColorAsState(
        targetValue = if (focused) EditorColors.Accent else EditorColors.Divider,
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "speech_search_border",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(30.dp)
            .clip(shape)
            .background(EditorColors.InputBackground)
            .border(if (focused) 1.1.dp else 0.7.dp, borderColor, shape)
            .padding(horizontal = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            tint = if (focused) EditorColors.Accent else EditorColors.TextSecondary,
            modifier = Modifier.size(13.dp),
        )
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSubmitEnter() }),
            textStyle = TextStyle(
                fontFamily = DesktopFontFamily,
                fontSize = 11.5.sp,
                color = EditorColors.TextPrimary,
            ),
            cursorBrush = SolidColor(EditorColors.Accent),
            modifier = Modifier
                .weight(1f)
                .onFocusChanged { state ->
                    focused = state.isFocused
                    onFocusChanged(state.isFocused)
                }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when {
                        event.key == Key.Escape && value.isNotEmpty() -> {
                            onValueChange("")
                            true
                        }
                        event.key == Key.Enter || event.key == Key.NumPadEnter -> {
                            onSubmitEnter()
                            true
                        }
                        else -> false
                    }
                },
            decorationBox = { inner ->
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(
                            text = "输入关键词快速定位",
                            color = EditorColors.TextSecondary.copy(alpha = 0.75f),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                }
            },
        )
        if (value.isNotEmpty()) {
            Text(
                text = "$matchIndex/$matchTotal",
                color = if (matchTotal > 0) EditorColors.Accent else EditorColors.TextSecondary,
                fontSize = 10.sp,
                style = TabularNumberStyle,
                maxLines = 1,
            )
            AppTooltip("上一处命中") {
                SearchNavIconButton(
                    icon = Icons.Default.KeyboardArrowUp,
                    contentDescription = "上一处命中",
                    enabled = matchTotal > 0,
                    onClick = onPrevMatch,
                )
            }
            AppTooltip("下一处命中") {
                SearchNavIconButton(
                    icon = Icons.Default.KeyboardArrowDown,
                    contentDescription = "下一处命中",
                    enabled = matchTotal > 0,
                    onClick = onNextMatch,
                )
            }
            AppTooltip("清空关键词 (Esc)") {
                SearchNavIconButton(
                    icon = Icons.Default.Clear,
                    contentDescription = "清空关键词",
                    enabled = true,
                    onClick = { onValueChange("") },
                )
            }
        }
    }
}

@Composable
private fun SearchNavIconButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(18.dp)
            .clip(CircleShape)
            .background(if (enabled) EditorColors.Raised else Color.Transparent)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) EditorColors.TextPrimary else EditorColors.TextSecondary.copy(alpha = 0.4f),
            modifier = Modifier.size(12.dp),
        )
    }
}

@Composable
private fun SpeechToolbarChip(
    icon: ImageVector,
    label: String,
    tooltip: String,
    enabled: Boolean,
    highlighted: Boolean,
    onClick: () -> Unit,
    warningAccent: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(7.dp)
    val accent = if (warningAccent) EditorColors.Warning else EditorColors.Accent
    val bg = when {
        !enabled -> EditorColors.Raised.copy(alpha = 0.50f)
        highlighted && hovered -> accent.copy(alpha = 0.22f)
        highlighted -> accent.copy(alpha = if (EditorColors.isDark) 0.14f else 0.12f)
        hovered -> EditorColors.Hover
        else -> EditorColors.Raised
    }
    val border = when {
        !enabled -> EditorColors.Divider.copy(alpha = 0.6f)
        highlighted -> accent.copy(alpha = 0.48f)
        else -> EditorColors.Divider
    }
    val ink = when {
        !enabled -> EditorColors.TextSecondary.copy(alpha = 0.48f)
        highlighted -> accent
        else -> EditorColors.TextPrimary
    }
    AppTooltip(tooltip) {
        Row(
            modifier = Modifier
                .height(26.dp)
                .clip(shape)
                .background(bg)
                .border(0.7.dp, border, shape)
                .hoverable(interaction)
                .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                )
                .padding(horizontal = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = ink, modifier = Modifier.size(12.dp))
            Text(
                text = label,
                color = ink,
                fontSize = 10.5.sp,
                fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
                style = TabularNumberStyle,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun CompactOptionPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) EditorColors.AccentSoft else EditorColors.Raised)
            .border(0.7.dp, if (selected) EditorColors.Accent.copy(alpha = 0.6f) else EditorColors.Divider, shape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) EditorColors.Accent else EditorColors.TextPrimary,
            fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            style = TabularNumberStyle,
        )
    }
}

@Composable
private fun SpeechCutEmptyState(
    hasSegments: Boolean,
    hasDeletedOnly: Boolean,
    selectedSegment: SpeechCutSelectedSegmentInfo?,
    isRecognizing: Boolean,
    onShowDeleted: () -> Unit,
    onRecognizeAll: () -> Unit,
    onRecognizeSelected: (String) -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Subtitles,
                contentDescription = null,
                tint = EditorColors.TextSecondary.copy(alpha = 0.55f),
                modifier = Modifier.size(26.dp),
            )
            Text(
                text = when {
                    hasDeletedOnly -> "当前全部条目已删除"
                    !hasSegments -> "先向时间线添加视频片段"
                    else -> "还没有口播字幕"
                },
                color = EditorColors.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = when {
                    hasDeletedOnly -> "点击下方按钮可查看已删条目，或按 Ctrl+Z 撤销恢复。"
                    !hasSegments -> "从「素材库」添加录播或本地视频后，即可一键识别并像改文档一样剪辑视频。"
                    else -> "请先点击上方「识别字幕」识别口播内容，再标注气口停顿与语气水词并一键精剪。"
                },
                color = EditorColors.TextSecondary,
                fontSize = 10.5.sp,
                lineHeight = 15.sp,
                textAlign = TextAlign.Center,
            )
            if (hasDeletedOnly) {
                DesktopSecondaryButton(
                    onClick = onShowDeleted,
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    modifier = Modifier.height(28.dp),
                ) {
                    Text("显示已删片段", fontSize = 11.sp)
                }
            } else if (hasSegments) {
                DesktopPrimaryButton(
                    onClick = onRecognizeAll,
                    enabled = !isRecognizing,
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier.height(30.dp),
                ) {
                    Text(if (isRecognizing) "识别中…" else "识别全部字幕", fontSize = 11.5.sp)
                }
                if (selectedSegment != null && selectedSegment.isVideo) {
                    DesktopSecondaryButton(
                        onClick = { onRecognizeSelected(selectedSegment.segmentId) },
                        enabled = !isRecognizing,
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier.height(28.dp),
                    ) {
                        Text(
                            text = "仅识别第 ${selectedSegment.index + 1} 段",
                            fontSize = 11.sp,
                            style = TabularNumberStyle,
                        )
                    }
                }
            }
        }
    }
}

private fun formatThresholdSec(millis: Long): String =
    String.format(Locale.US, "%.1fs", millis.coerceAtLeast(100L) / 1000.0)
