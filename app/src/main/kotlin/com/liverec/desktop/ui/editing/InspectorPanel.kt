package com.liverec.desktop.ui.editing

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.LastPage
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.editing.ClipExportOptions
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.EditorSubtitleItem
import com.liverec.desktop.editing.MIN_VIDEO_MILLIS
import com.liverec.desktop.editing.TrimEdge
import com.liverec.desktop.editing.clipOffsetOf
import com.liverec.desktop.editing.sanitizeSpeed
import com.liverec.desktop.editing.totalDurationMs
import com.liverec.desktop.translate.SubtitleCue
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.DesktopGhostButton
import com.liverec.desktop.ui.components.DesktopPrimaryButton
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.DesktopSwitch
import com.liverec.desktop.ui.components.animateHoverWash
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.player.SubtitleStyleEditorFields
import com.liverec.desktop.ui.components.desktopSmoothWheelScroll
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class InspectorTab(val label: String) {
    CLIP("片段"),
    OVERLAY("字幕弹幕"),
    EXPORT("导出"),
}

private val SUBTITLE_EXPORT_MODES: List<Pair<String?, String>> = listOf(
    null to "跟随全局",
    "none" to "不导出",
    "soft" to "软字幕",
    "burn" to "硬压制",
)

private val GPU_EXPORT_CHANNELS: List<Pair<String?, String>> = listOf(
    null to "跟随全局",
    "auto" to "自动探测",
    "nvenc" to "NVENC",
    "qsv" to "QSV",
    "amf" to "AMF",
)

private val SPEED_PRESETS = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f, 4f)
private val VIDEO_TRIM_STEP_CHOICES: List<Pair<Long, String>> = listOf(
    100L to "0.1s",
    1_000L to "1s",
    5_000L to "5s",
)

private fun normalizeInspectorNumericText(raw: String): String = buildString(raw.length) {
    for (ch in raw) {
        append(
            when (ch) {
                in '０'..'９' -> ('0'.code + (ch.code - '０'.code)).toChar()
                '．', '。' -> '.'
                '：' -> ':'
                '－' -> '-'
                else -> ch
            },
        )
    }
}

/** 规范化视频入点/出点输入：将全角数字/冒号/小数点归一化为 ASCII，仅保留数字、至多两个冒号与至多一个小数点。 */
internal fun sanitizeVideoTrimInput(raw: String): String {
    val normalized = normalizeInspectorNumericText(raw)
    val sb = StringBuilder(normalized.length)
    var colons = 0
    var hasDot = false
    for (ch in normalized) {
        when {
            ch in '0'..'9' -> sb.append(ch)
            ch == ':' && colons < 2 && !hasDot -> {
                sb.append(':')
                colons++
            }
            ch == '.' && !hasDot -> {
                if (sb.isEmpty() || sb.last() == ':') sb.append('0')
                sb.append('.')
                hasDot = true
            }
        }
    }
    return sb.toString()
}

/** 格式化视频入点/出点时间码：整秒为 `hh:mm:ss`，含亚秒精度时保留 1~2 位小数（如 `00:01:30.5`）。 */
internal fun formatVideoTrimTimecode(millis: Long): String {
    val safe = millis.coerceAtLeast(0L)
    val base = timecode(safe)
    val rem = safe % 1_000L
    if (rem == 0L) return base
    return if (rem % 100L == 0L) {
        "$base.${rem / 100L}"
    } else {
        val frac = String.format(Locale.ROOT, "%02d", (rem / 10.0).roundToInt().coerceIn(1, 99)).trimEnd('0')
        "$base.$frac"
    }
}

/**
 * 解析视频入点/出点输入：支持纯秒数（如 `12.5`、`90`、`12.5s`）、`mm:ss(.d)` 与 `hh:mm:ss(.d)`（含中文全角数字/标点）。
 * 非法、负值或越界分/秒格式返回 null。
 */
internal fun parseVideoTrimMillis(raw: String): Long? {
    val trimmed = normalizeInspectorNumericText(raw).trim()
        .removeSuffix("秒")
        .removeSuffix("s")
        .removeSuffix("S")
        .trim()
    if (trimmed.isEmpty() || trimmed.startsWith("-")) return null
    val parts = trimmed.split(':')
    val totalSeconds: Double = when (parts.size) {
        1 -> {
            val secs = parts[0].toDoubleOrNull() ?: return null
            if (!secs.isFinite() || secs < 0.0) return null
            secs
        }
        2 -> {
            val mins = parts[0].toLongOrNull() ?: return null
            val secs = parts[1].toDoubleOrNull() ?: return null
            if (mins < 0L || !secs.isFinite() || secs < 0.0 || secs >= 60.0) return null
            mins * 60.0 + secs
        }
        3 -> {
            val hours = parts[0].toLongOrNull() ?: return null
            val mins = parts[1].toLongOrNull() ?: return null
            val secs = parts[2].toDoubleOrNull() ?: return null
            if (hours < 0L || mins !in 0L..59L || !secs.isFinite() || secs < 0.0 || secs >= 60.0) return null
            hours * 3600.0 + mins * 60.0 + secs
        }
        else -> return null
    }
    val millis = (totalSeconds * 1000.0).roundToLong()
    return millis.takeIf { it >= 0L }
}

/**
 * 按片段当前区间与倍速最小源时长约束，将目标入点/出点安全钳位后换算为 `deltaMillis`：
 * 绝不让入点 >= 出点，绝不低于 0，且在提供 [maxSourceMillis] 时不超过源素材总时长。
 */
internal fun computeVideoTrimTargetDeltaMillis(
    segment: ClipSegment.Video,
    edge: TrimEdge,
    targetMillis: Long,
    maxSourceMillis: Long? = null,
): Long {
    val safeSpeed = sanitizeSpeed(segment.speed)
    val minSource = if (safeSpeed == 1f) {
        MIN_VIDEO_MILLIS
    } else {
        ceil(MIN_VIDEO_MILLIS.toDouble() * safeSpeed.toDouble()).toLong().coerceAtLeast(1L)
    }
    return when (edge) {
        TrimEdge.LEFT -> {
            val maxStart = (segment.outMillis - minSource).coerceAtLeast(0L)
            val clamped = targetMillis.coerceIn(0L, maxStart)
            clamped - segment.inMillis
        }
        TrimEdge.RIGHT -> {
            val minEnd = segment.inMillis + minSource
            val upper = maxSourceMillis?.coerceAtLeast(minEnd) ?: Long.MAX_VALUE
            val clamped = targetMillis.coerceIn(minEnd, upper)
            clamped - segment.outMillis
        }
    }
}

/** 规范化图片时长输入：全角归一化后仅保留 ASCII 数字与至多一个小数点，支持小数秒精确编辑。 */
internal fun sanitizeSecondsInput(raw: String): String {
    val normalized = normalizeInspectorNumericText(raw)
    val sb = StringBuilder(normalized.length)
    var hasDot = false
    for (ch in normalized) {
        when {
            ch in '0'..'9' -> sb.append(ch)
            ch == '.' && !hasDot -> {
                if (sb.isEmpty()) sb.append('0')
                sb.append('.')
                hasDot = true
            }
        }
    }
    return sb.toString()
}

/** 把图片毫秒时长格式化为输入框文本，避免整秒截断破坏用户的毫秒精调。 */
internal fun formatStillSecondsInput(durationMillis: Long): String {
    val clamped = durationMillis.coerceIn(ClipProject.MIN_STILL_MILLIS, ClipProject.MAX_STILL_MILLIS)
    return if (clamped % 1000L == 0L) {
        (clamped / 1000L).toString()
    } else {
        String.format(Locale.ROOT, "%.2f", clamped / 1000.0).trimEnd('0').trimEnd('.')
    }
}

/** 解析用户输入的图片秒数（支持全角数字/小数点）并夹到合法毫秒区间；输入非法返回 null。 */
internal fun parseStillDurationMillis(text: String): Long? {
    val secs = normalizeInspectorNumericText(text).trim().toDoubleOrNull() ?: return null
    if (!secs.isFinite() || secs <= 0.0) return null
    return (secs * 1000.0)
        .roundToLong()
        .coerceIn(ClipProject.MIN_STILL_MILLIS, ClipProject.MAX_STILL_MILLIS)
}

internal fun formatSpeedLabel(speed: Float): String {
    val rounded = (speed * 100f).roundToInt() / 100f
    return when {
        abs(rounded - rounded.roundToInt()) < 0.001f -> "${rounded.roundToInt()}x"
        abs(rounded * 10f - (rounded * 10f).roundToInt()) < 0.01f -> String.format(Locale.ROOT, "%.1fx", rounded)
        else -> String.format(Locale.ROOT, "%.2fx", rounded)
    }
}

/**
 * 右栏属性检查器：跟着选中片段切换。
 *
 * - 图片段：支持小数秒输入（仅在用户真正编辑脏改后按 segment.id 提交，消除失焦截断与跨段错改）+ ±1s 快捷微调；
 * - 视频段：提供入点/出点 ±1s 精调、恢复全长、音量（0%~200%）、静音开关、倍速（0.5x..2x）与分割/移位操作；
 * - 980×640 窄宽自适应：素材区间独立成行防省略截断，底部双按钮窄宽自动纵向堆叠。
 */
@Composable
fun InspectorPanel(
    segments: List<ClipSegment>,
    selectedIndex: Int,
    materialLabel: String?,
    onJumpTo: () -> Unit,
    onDelete: () -> Unit,
    onStillDurationChange: (Long) -> Unit = {},
    onTextEditingChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
    onStillDurationChangeById: ((segmentId: String, millis: Long) -> Unit)? = null,
    onVideoTrimById: ((segmentId: String, edge: TrimEdge, deltaMillis: Long) -> Unit)? = null,
    onVideoResetTrimById: ((segmentId: String) -> Unit)? = null,
    onVideoAudioSpeedChangeById: ((segmentId: String, volume: Float, muted: Boolean, speed: Float) -> Unit)? = null,
    onVideoAudioPreviewById: ((segmentId: String, volume: Float, muted: Boolean) -> Unit)? = null,
    canResetTrim: Boolean = false,
    canSplit: Boolean = false,
    onSplit: (() -> Unit)? = null,
    onMoveLeft: (() -> Unit)? = null,
    onMoveRight: (() -> Unit)? = null,
    onTrimLeftToPlayhead: (() -> Unit)? = null,
    onTrimRightToPlayhead: (() -> Unit)? = null,
    onFreezeFrame: (() -> Unit)? = null,
    onToggleReverseById: ((segmentId: String) -> Unit)? = null,
    onToggleDisabledById: ((segmentId: String) -> Unit)? = null,
    canTrimLeft: Boolean = false,
    canTrimRight: Boolean = false,
    subtitleRecognizing: Boolean = false,
    selectedSegmentHasSubtitles: Boolean = false,
    onRecognizeSegmentSubtitles: ((segmentId: String, forceReRecognize: Boolean) -> Unit)? = null,
    activeTab: InspectorTab = InspectorTab.CLIP,
    onSelectTab: (InspectorTab) -> Unit = {},
    subtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig(),
    subtitleCues: List<SubtitleCue> = emptyList(),
    subtitleStyleDirty: Boolean = false,
    onSubtitleStyleChange: (SubtitleStyleConfig) -> Unit = {},
    onSaveSubtitleStyle: () -> Unit = {},
    onResetSubtitleStyle: () -> Unit = {},
    exportOptions: ClipExportOptions = ClipExportOptions(),
    onExportOptionsChange: (ClipExportOptions) -> Unit = {},
    onExportClick: () -> Unit = {},
    canExport: Boolean = segments.isNotEmpty(),
    globalHardwareAcceleration: String? = null,
    exportMarkedRangeOnly: Boolean = false,
    exportMarkInMs: Long? = null,
    exportMarkOutMs: Long? = null,
    onClearExportRange: () -> Unit = {},
    showSubtitlesPreview: Boolean = true,
    subtitlesStale: Boolean = false,
    danmakuStyle: DanmakuStyleConfig = DanmakuStyleConfig(),
    danmakuFilter: DanmakuFilterConfig = DanmakuFilterConfig(),
    onOpenDanmakuSettings: (() -> Unit)? = null,
    chatAdjusting: Boolean = false,
    onStartChatAdjust: (() -> Unit)? = null,
    superChatAdjusting: Boolean = false,
    onStartSuperChatAdjust: (() -> Unit)? = null,
    selectedCount: Int = if (selectedIndex in segments.indices) 1 else 0,
    onBatchMute: (() -> Unit)? = null,
    onBatchDisable: (() -> Unit)? = null,
    onBatchDuplicate: (() -> Unit)? = null,
    onBatchDelete: (() -> Unit)? = null,
    onClearMultiSelect: (() -> Unit)? = null,
    onCollapse: (() -> Unit)? = null,
    subtitleItems: List<EditorSubtitleItem> = emptyList(),
    selectedSubtitleId: String? = null,
    playheadMs: Long = 0L,
    onRealignSubtitles: (() -> Unit)? = null,
    onSelectSubtitle: ((String) -> Unit)? = null,
    onSeekToMillis: ((Long) -> Unit)? = null,
    onAddSubtitleAtPlayhead: (() -> Unit)? = null,
    onUpdateSubtitleText: ((String, String, String) -> Unit)? = null,
    onUpdateSubtitleTiming: ((String, Long, Long) -> Unit)? = null,
    onSplitSubtitleAtPlayhead: ((String) -> Unit)? = null,
    onMergeNextSubtitle: ((String) -> Unit)? = null,
    onDeleteSubtitle: ((String) -> Unit)? = null,
    onShiftAllSubtitles: ((Long) -> Unit)? = null,
    onImportSrt: (() -> Unit)? = null,
    onExportSrt: (() -> Unit)? = null,
    readPlayheadMs: () -> Long = { playheadMs },
    onSubtitleFieldTextEditingChange: (String, Boolean) -> Unit = { _, f -> onTextEditingChange(f) },
    onSubtitleTextEditSessionStart: (String) -> Unit = {},
) {
    val segment = segments.getOrNull(selectedIndex)
    var currentTab by remember { mutableStateOf(activeTab) }
    var lastExternalTab by remember { mutableStateOf(activeTab) }
    if (activeTab != lastExternalTab) {
        lastExternalTab = activeTab
        currentTab = activeTab
    }
    val scrollState = rememberScrollState()
    LaunchedEffect(currentTab) { scrollState.scrollTo(0) }

    Surface(
        color = EditorColors.Panel,
        shape = AppDimens.RadiusCard,
        modifier = modifier
            .fillMaxSize()
            .border(0.8.dp, EditorColors.Divider, AppDimens.RadiusCard),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 固定顶栏：滚动时不遮挡标题，并支持一键折叠属性检视栏
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = tr("属性"),
                    color = EditorColors.TextPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (onCollapse != null) {
                    val collapseInteraction = remember { MutableInteractionSource() }
                    val collapseHovered by collapseInteraction.collectIsHoveredAsState()
                    AppTooltip(tr("折叠属性检视栏（扩大预览与时间线空间）")) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (collapseHovered) EditorColors.Hover else EditorColors.Raised)
                                .border(0.7.dp, EditorColors.Divider, RoundedCornerShape(6.dp))
                                .hoverable(collapseInteraction)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(
                                    interactionSource = collapseInteraction,
                                    indication = null,
                                    role = Role.Button,
                                    onClick = onCollapse,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.LastPage,
                                contentDescription = tr("折叠属性检视栏"),
                                tint = if (collapseHovered) EditorColors.TextPrimary else EditorColors.TextSecondary,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = EditorColors.Divider, thickness = 0.7.dp)

            BoxWithConstraints(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(EditorColors.Track)
                    .border(0.7.dp, EditorColors.Divider, RoundedCornerShape(10.dp))
                    .padding(3.dp),
            ) {
                val fitsEvenly = maxWidth >= 198.dp
                Row(
                    modifier = Modifier.fillMaxWidth().then(
                        if (fitsEvenly) Modifier else Modifier.horizontalScroll(rememberScrollState()),
                    ),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    InspectorTab.entries.forEach { tab ->
                        val tabLabel = when (tab) {
                            InspectorTab.CLIP -> tr("片段")
                            InspectorTab.OVERLAY -> tr("字幕弹幕")
                            InspectorTab.EXPORT -> tr("导出")
                        }
                        InspectorTabPill(
                            label = tabLabel,
                            selected = currentTab == tab,
                            onClick = {
                                currentTab = tab
                                onSelectTab(tab)
                            },
                            modifier = if (fitsEvenly) Modifier.weight(1f) else Modifier,
                        )
                    }
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .desktopSmoothWheelScroll(scrollState)
                        .verticalScroll(scrollState)
                        .padding(start = 10.dp, end = 12.dp, top = 8.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when (currentTab) {
                        InspectorTab.CLIP -> {
                            if (segment == null) {
                                EmptyState(segments)
                            } else {
                                if (selectedCount > 1 && onBatchDelete != null) {
                                    BatchSelectionCard(
                                        selectedCount = selectedCount,
                                        onBatchMute = onBatchMute,
                                        onBatchDisable = onBatchDisable,
                                        onBatchDuplicate = onBatchDuplicate,
                                        onBatchDelete = onBatchDelete,
                                        onClearMultiSelect = onClearMultiSelect,
                                    )
                                }
                                SegmentDetails(
                                    index = selectedIndex,
                                    totalCount = segments.size,
                                    segment = segment,
                                    offsetMs = clipOffsetOf(segments, selectedIndex),
                                    materialLabel = materialLabel,
                                    onJumpTo = onJumpTo,
                                    onDelete = onDelete,
                                    onStillDurationChange = onStillDurationChange,
                                    onStillDurationChangeById = onStillDurationChangeById,
                                    onVideoTrimById = onVideoTrimById,
                                    onVideoResetTrimById = onVideoResetTrimById,
                                    onVideoAudioSpeedChangeById = onVideoAudioSpeedChangeById,
                                    onVideoAudioPreviewById = onVideoAudioPreviewById,
                                    canResetTrim = canResetTrim,
                                    canSplit = canSplit,
                                    onSplit = onSplit,
                                    onMoveLeft = onMoveLeft,
                                    onMoveRight = onMoveRight,
                                    onToggleReverseById = onToggleReverseById,
                                    onToggleDisabledById = onToggleDisabledById,
                                    onTextEditingChange = onTextEditingChange,
                                    subtitleRecognizing = subtitleRecognizing,
                                    selectedSegmentHasSubtitles = selectedSegmentHasSubtitles,
                                    onRecognizeSegmentSubtitles = onRecognizeSegmentSubtitles,
                                )
                            }
                        }
                        InspectorTab.OVERLAY -> OverlayInspectorTab(
                            subtitleStyle = subtitleStyle,
                            subtitleCues = subtitleCues,
                            subtitleStyleDirty = subtitleStyleDirty,
                            showSubtitlesPreview = showSubtitlesPreview,
                            subtitlesStale = subtitlesStale,
                            danmakuStyle = danmakuStyle,
                            danmakuFilter = danmakuFilter,
                            burnDanmaku = exportOptions.burnDanmaku,
                            onSubtitleStyleChange = onSubtitleStyleChange,
                            onSaveSubtitleStyle = onSaveSubtitleStyle,
                            onResetSubtitleStyle = onResetSubtitleStyle,
                            onOpenDanmakuSettings = onOpenDanmakuSettings,
                            chatAdjusting = chatAdjusting,
                            onStartChatAdjust = onStartChatAdjust,
                            superChatAdjusting = superChatAdjusting,
                            onStartSuperChatAdjust = onStartSuperChatAdjust,
                            onGoToExportTab = {
                                currentTab = InspectorTab.EXPORT
                                onSelectTab(InspectorTab.EXPORT)
                            },
                            subtitleItems = subtitleItems,
                            selectedSubtitleId = selectedSubtitleId,
                            playheadMs = playheadMs,
                            onRealignSubtitles = onRealignSubtitles,
                            onSelectSubtitle = onSelectSubtitle,
                            onSeekToMillis = onSeekToMillis,
                            onAddSubtitleAtPlayhead = onAddSubtitleAtPlayhead,
                            onUpdateSubtitleText = onUpdateSubtitleText,
                            onUpdateSubtitleTiming = onUpdateSubtitleTiming,
                            onSplitSubtitleAtPlayhead = onSplitSubtitleAtPlayhead,
                            onMergeNextSubtitle = onMergeNextSubtitle,
                            onDeleteSubtitle = onDeleteSubtitle,
                            onShiftAllSubtitles = onShiftAllSubtitles,
                            onImportSrt = onImportSrt,
                            onExportSrt = onExportSrt,
                            readPlayheadMs = readPlayheadMs,
                            onTextEditingChange = onTextEditingChange,
                            onSubtitleFieldTextEditingChange = onSubtitleFieldTextEditingChange,
                            onSubtitleTextEditSessionStart = onSubtitleTextEditSessionStart,
                        )
                        InspectorTab.EXPORT -> ExportInspectorTab(
                            segments = segments,
                            subtitleCues = subtitleCues,
                            subtitlesStale = subtitlesStale,
                            exportOptions = exportOptions,
                            onExportOptionsChange = onExportOptionsChange,
                            onExportClick = onExportClick,
                            canExport = canExport,
                            globalHardwareAcceleration = globalHardwareAcceleration,
                            exportMarkedRangeOnly = exportMarkedRangeOnly,
                            exportMarkInMs = exportMarkInMs,
                            exportMarkOutMs = exportMarkOutMs,
                            onClearExportRange = onClearExportRange,
                            onOpenDanmakuSettings = onOpenDanmakuSettings,
                            onGoToOverlayTab = {
                                currentTab = InspectorTab.OVERLAY
                                onSelectTab(InspectorTab.OVERLAY)
                            },
                        )
                    }
                }
                if (scrollState.maxValue > 0) {
                    AppVerticalScrollbar(
                        scrollState = scrollState,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .fillMaxHeight()
                            .padding(vertical = 6.dp, horizontal = 3.dp),
                    )
                }
            }

            // 片段标签保留主线常驻底栏，导出/字幕标签不混入会改动草稿的操作。
            if (segment != null && currentTab == InspectorTab.CLIP) {
                HorizontalDivider(color = EditorColors.Divider, thickness = 0.7.dp)
                InspectorFooterActions(
                    onJumpTo = onJumpTo,
                    onDelete = onDelete,
                )
            }
        }
    }
}

@Composable
private fun InspectorTabPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val hoverWash = animateHoverWash(hovered = !selected && hovered, darkAlpha = 0.07f)
    val bg = if (selected) EditorColors.Accent else hoverWash
    val textColor = when {
        selected -> EditorColors.OnAccent
        hovered -> EditorColors.TextPrimary
        else -> EditorColors.TextSecondary
    }
    Box(
        modifier = modifier
            .desktopPressScale(interaction, targetScale = 0.97f)
            .clip(RoundedCornerShape(7.dp))
            .background(bg)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .semantics { this.selected = selected }
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun OverlayInspectorTab(
    subtitleStyle: SubtitleStyleConfig,
    subtitleCues: List<SubtitleCue>,
    subtitleStyleDirty: Boolean,
    showSubtitlesPreview: Boolean,
    subtitlesStale: Boolean,
    danmakuStyle: DanmakuStyleConfig,
    danmakuFilter: DanmakuFilterConfig,
    burnDanmaku: Boolean,
    onSubtitleStyleChange: (SubtitleStyleConfig) -> Unit,
    onSaveSubtitleStyle: () -> Unit,
    onResetSubtitleStyle: () -> Unit,
    onOpenDanmakuSettings: (() -> Unit)?,
    chatAdjusting: Boolean = false,
    onStartChatAdjust: (() -> Unit)? = null,
    superChatAdjusting: Boolean = false,
    onStartSuperChatAdjust: (() -> Unit)? = null,
    onGoToExportTab: () -> Unit,
    subtitleItems: List<EditorSubtitleItem> = emptyList(),
    selectedSubtitleId: String? = null,
    playheadMs: Long = 0L,
    onRealignSubtitles: (() -> Unit)? = null,
    onSelectSubtitle: ((String) -> Unit)? = null,
    onSeekToMillis: ((Long) -> Unit)? = null,
    onAddSubtitleAtPlayhead: (() -> Unit)? = null,
    onUpdateSubtitleText: ((String, String, String) -> Unit)? = null,
    onUpdateSubtitleTiming: ((String, Long, Long) -> Unit)? = null,
    onSplitSubtitleAtPlayhead: ((String) -> Unit)? = null,
    onMergeNextSubtitle: ((String) -> Unit)? = null,
    onDeleteSubtitle: ((String) -> Unit)? = null,
    onShiftAllSubtitles: ((Long) -> Unit)? = null,
    onImportSrt: (() -> Unit)? = null,
    onExportSrt: (() -> Unit)? = null,
    readPlayheadMs: () -> Long = { playheadMs },
    onTextEditingChange: (Boolean) -> Unit = {},
    onSubtitleFieldTextEditingChange: (String, Boolean) -> Unit = { _, f -> onTextEditingChange(f) },
    onSubtitleTextEditSessionStart: (String) -> Unit = {},
) {
    InspectorCardGroup {
        InfoRow(
            tr("时间线字幕"),
            when {
                subtitlesStale -> tr("{0} 条（已失效，待重识）", subtitleCues.size)
                subtitleCues.isEmpty() -> tr("暂无字幕")
                else -> tr("{0} 条", subtitleCues.size)
            },
        )
        InspectorHairline()
        InfoRow(tr("样式状态"), if (subtitleStyleDirty) tr("待保存修改") else tr("已同步全局"))
    }

    if (onAddSubtitleAtPlayhead != null && onUpdateSubtitleText != null && onUpdateSubtitleTiming != null) {
        SubtitleEditorSection(
            subtitleItems = subtitleItems,
            selectedSubtitleId = selectedSubtitleId,
            readPlayheadMs = readPlayheadMs,
            subtitlesStale = subtitlesStale,
            onRealignSubtitles = { onRealignSubtitles?.invoke() },
            onSelectSubtitle = { id -> onSelectSubtitle?.invoke(id) },
            onSeekTo = { ms -> onSeekToMillis?.invoke(ms) },
            onAddSubtitleAtPlayhead = onAddSubtitleAtPlayhead,
            onUpdateText = onUpdateSubtitleText,
            onUpdateTiming = onUpdateSubtitleTiming,
            onSplitSubtitleAtPlayhead = { id -> onSplitSubtitleAtPlayhead?.invoke(id) },
            onMergeNextSubtitle = { id -> onMergeNextSubtitle?.invoke(id) },
            onDeleteSubtitle = { id -> onDeleteSubtitle?.invoke(id) },
            onShiftAll = { delta -> onShiftAllSubtitles?.invoke(delta) },
            onImportSrt = { onImportSrt?.invoke() },
            onExportSrt = { onExportSrt?.invoke() },
            onTextEditingChange = onTextEditingChange,
            onFieldTextEditingChange = onSubtitleFieldTextEditingChange,
            onTextEditSessionStart = onSubtitleTextEditSessionStart,
        )
    }

    Text(
        text = if (showSubtitlesPreview) {
            tr("文本与时间随当前草稿实时保存；支持在预览画面直接拖动字幕位置，硬压制导出按当前样式渲染。")
        } else {
            tr("当前预览已关闭「字幕」叠加层，可在顶栏开启「字幕」查看实时样式效果。")
        },
        color = if (showSubtitlesPreview) EditorColors.TextSecondary else EditorColors.Warning,
        fontSize = 12.sp,
        lineHeight = 15.sp,
    )

    SubtitleStyleEditorFields(
        style = subtitleStyle,
        onChange = onSubtitleStyleChange,
        useEditorPalette = true,
    )

    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AppTooltip(tr("恢复字幕默认样式")) {
            DesktopSecondaryButton(
                onClick = onResetSubtitleStyle,
                contentPadding = PaddingValues(horizontal = 10.dp),
                modifier = Modifier.weight(1f).height(32.dp),
            ) {
                Text(tr("恢复默认"), fontSize = 12.sp, maxLines = 1)
            }
        }
        AppTooltip(tr("将字幕样式保存到全局配置")) {
            DesktopPrimaryButton(
                onClick = onSaveSubtitleStyle,
                enabled = subtitleStyleDirty,
                contentPadding = PaddingValues(horizontal = 10.dp),
                modifier = Modifier.weight(1f).height(32.dp),
            ) {
                Text(if (subtitleStyleDirty) tr("保存样式") else tr("已保存"), fontSize = 12.sp, maxLines = 1)
            }
        }
    }

    InspectorCardGroup {
        val cleanDanmakuStyle = danmakuStyle.sanitized()
        val filterCount = activeDanmakuFilterCount(danmakuFilter)
        if (onOpenDanmakuSettings != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 6.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(tr("弹幕样式与过滤"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    val scScaleSummary = if (cleanDanmakuStyle.hasCustomSuperChatScale) {
                        " · SC ${(cleanDanmakuStyle.effectiveSuperChatScale * 100f).roundToInt()}%"
                    } else {
                        ""
                    }
                    Text(
                        text = tr("字号 {0}% · 过滤 {1} 项", (cleanDanmakuStyle.fontScale * 100f).roundToInt(), filterCount) + scScaleSummary,
                        color = EditorColors.TextSecondary,
                        fontSize = 12.sp,
                        style = TabularNumberStyle,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (cleanDanmakuStyle.displayMode == com.liverec.desktop.data.DanmakuDisplayMode.CHAT_STREAM && onStartChatAdjust != null) {
                        InspectorChip(
                            label = if (chatAdjusting) tr("完成调位") else tr("调位置"),
                            selected = chatAdjusting,
                            onClick = onStartChatAdjust,
                        )
                    }
                    if (onStartSuperChatAdjust != null) {
                        InspectorChip(
                            label = if (superChatAdjusting) tr("完成 SC") else tr("SC 位置"),
                            selected = superChatAdjusting,
                            onClick = onStartSuperChatAdjust,
                        )
                    }
                    InspectorChip(label = tr("调整"), selected = false, onClick = onOpenDanmakuSettings)
                }
            }
            InspectorHairline()
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 6.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(tr("导出压制设置"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Text(
                    text = if (burnDanmaku) tr("已开启弹幕烧录（在导出页管理）") else tr("字幕导出模式与弹幕烧录统一在导出页配置"),
                    color = EditorColors.TextSecondary,
                    fontSize = 12.sp,
                )
            }
            InspectorChip(label = tr("去导出页"), selected = false, onClick = onGoToExportTab)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExportInspectorTab(
    segments: List<ClipSegment>,
    subtitleCues: List<SubtitleCue>,
    subtitlesStale: Boolean,
    exportOptions: ClipExportOptions,
    onExportOptionsChange: (ClipExportOptions) -> Unit,
    onExportClick: () -> Unit,
    canExport: Boolean,
    globalHardwareAcceleration: String?,
    exportMarkedRangeOnly: Boolean,
    exportMarkInMs: Long?,
    exportMarkOutMs: Long?,
    onClearExportRange: () -> Unit,
    onOpenDanmakuSettings: (() -> Unit)?,
    onGoToOverlayTab: () -> Unit,
) {
    val language = LocalAppLanguage.current
    val hasValidExportRange = exportMarkedRangeOnly && exportMarkInMs != null &&
        exportMarkOutMs != null && exportMarkOutMs > exportMarkInMs
    val currentMode = exportOptions.subtitleMode?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
    val currentHw = exportOptions.hardwareAcceleration?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
    val normalizedGlobalHw = globalHardwareAcceleration?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
    val effectiveHw = currentHw ?: normalizedGlobalHw ?: "auto"
    val gpuEnabled = effectiveHw != "none"
    val globalHwLabel = hardwareAccelerationLabel(language, normalizedGlobalHw)
    val gpuSubtitle = when {
        currentHw == null && normalizedGlobalHw == "none" ->
            tr("跟随系统设置 (CPU x264)，未启用 GPU 加速")
        currentHw == null && normalizedGlobalHw != null ->
            tr("跟随系统设置 ({0})，不可用时自动回退 CPU x264", globalHwLabel)
        currentHw == null ->
            tr("跟随系统设置 (默认自动探测)，不可用时自动回退 CPU x264")
        gpuEnabled ->
            tr("硬件编码不可用时自动回退 CPU x264")
        else ->
            tr("已切为仅 CPU (x264) 软件编码")
    }

    if (hasValidExportRange) {
        InspectorCardGroup {
            Text(
                text = tr("仅导出标记区间 {0} – {1}（原草稿保持完整）", exportRangeTimecode(exportMarkInMs!!), exportRangeTimecode(exportMarkOutMs!!)),
                color = EditorColors.Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 16.sp,
            )
            DesktopSecondaryButton(
                onClick = onClearExportRange,
                contentPadding = PaddingValues(horizontal = 10.dp),
                modifier = Modifier.fillMaxWidth().height(30.dp),
            ) {
                Text(tr("清除区间，改为导出整条时间轴"), fontSize = 12.sp, maxLines = 1)
            }
        }
    }

    // 1. 字幕导出方式
    InspectorCardGroup {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = tr("字幕导出模式"),
                color = EditorColors.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            InspectorChip(label = tr("字幕样式"), selected = false, onClick = onGoToOverlayTab)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SUBTITLE_EXPORT_MODES.forEach { (modeKey, _) ->
                InspectorOptionChip(
                    label = localizeSubtitleExportMode(language, modeKey),
                    selected = currentMode == modeKey,
                    onClick = { onExportOptionsChange(exportOptions.copy(subtitleMode = modeKey)) },
                )
            }
        }
        Text(
            text = when {
                subtitlesStale -> tr("时间线已手动调整，现有字幕已失效；导出将自动跳过字幕，请先在「剪口播」重新识别")
                currentMode == "none" -> tr("不导出字幕轨道，也不生成外挂 SRT")
                currentMode == "soft" -> tr("内嵌可开关软字幕轨道，并附带同名 .srt")
                currentMode == "burn" -> if (subtitleCues.isEmpty()) {
                    tr("硬压制模式：当前时间线暂无字幕，导出时将自动跳过")
                } else {
                    tr("按当前字幕样式硬压制到视频画面（共 {0} 条）", subtitleCues.size)
                }
                else -> tr("跟随系统设置中的「剪辑成片字幕」偏好")
            },
            color = if (subtitlesStale) EditorColors.Warning else EditorColors.TextSecondary,
            fontSize = 12.sp,
            lineHeight = 14.sp,
        )
    }

    // 2. 高能弹幕压制
    InspectorCardGroup {
        InspectorSwitchRow(
            title = tr("烧录高能弹幕"),
            subtitle = tr("将时间轴投影的弹幕压制进成片画面"),
            checked = exportOptions.burnDanmaku,
            onCheckedChange = { onExportOptionsChange(exportOptions.copy(burnDanmaku = it)) },
        )
        if (onOpenDanmakuSettings != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                InspectorChip(label = tr("调整弹幕样式与过滤"), selected = false, onClick = onOpenDanmakuSettings)
            }
        }
        AnimatedVisibility(
            visible = exportOptions.burnDanmaku,
            enter = fadeIn(tween(AppMotion.QuickDurationMs)) + expandVertically(AppMotion.ExpandSpring),
            exit = fadeOut(tween(AppMotion.QuickDurationMs)) + shrinkVertically(AppMotion.ExpandSpring),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                InspectorHairline()
                InspectorSwitchRow(
                    title = tr("包含普通弹幕"),
                    subtitle = null,
                    checked = exportOptions.includeNormalDanmaku,
                    onCheckedChange = { onExportOptionsChange(exportOptions.copy(includeNormalDanmaku = it)) },
                )
                InspectorSwitchRow(
                    title = tr("包含醒目留言 (SC)"),
                    subtitle = null,
                    checked = exportOptions.includeSuperChat,
                    onCheckedChange = { onExportOptionsChange(exportOptions.copy(includeSuperChat = it)) },
                )
                InspectorSwitchRow(
                    title = tr("压制礼物横幅"),
                    subtitle = tr("显示符合条件的 B站礼物与大航海横幅（SC 仍由上方开关控制）"),
                    checked = exportOptions.burnGiftBanners,
                    onCheckedChange = { onExportOptionsChange(exportOptions.copy(burnGiftBanners = it)) },
                )
            }
        }
    }

    // 3. GPU 加速开关与通道选择
    InspectorCardGroup {
        InspectorSwitchRow(
            title = tr("GPU 硬件加速"),
            subtitle = gpuSubtitle,
            checked = gpuEnabled,
            onCheckedChange = { enabled ->
                onExportOptionsChange(
                    exportOptions.copy(hardwareAcceleration = if (enabled) "auto" else "none"),
                )
            },
        )
        AnimatedVisibility(
            visible = gpuEnabled,
            enter = fadeIn(tween(AppMotion.QuickDurationMs)) + expandVertically(AppMotion.ExpandSpring),
            exit = fadeOut(tween(AppMotion.QuickDurationMs)) + shrinkVertically(AppMotion.ExpandSpring),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                InspectorHairline()
                Text(
                    text = tr("编码后端"),
                    color = EditorColors.TextSecondary,
                    fontSize = 12.sp,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    GPU_EXPORT_CHANNELS.forEach { (hwKey, hwLabel) ->
                        val chipLabel = when (hwKey) {
                            null -> tr("跟随全局")
                            "auto" -> tr("自动探测")
                            else -> hwLabel
                        }
                        InspectorOptionChip(
                            label = chipLabel,
                            selected = currentHw == hwKey,
                            onClick = { onExportOptionsChange(exportOptions.copy(hardwareAcceleration = hwKey)) },
                        )
                    }
                }
            }
        }
    }

    // 4. 导出摘要
    val modeSummary = localizeSubtitleExportMode(language, currentMode)
    val selectedDanmakuTypes = buildList {
        if (exportOptions.includeNormalDanmaku) add(tr("普通弹幕"))
        if (exportOptions.includeSuperChat) add("SC")
        if (exportOptions.burnGiftBanners) add(tr("礼物横幅"))
    }
    val hasSelectedDanmakuType = selectedDanmakuTypes.isNotEmpty()
    val danmakuSummary = when {
        !exportOptions.burnDanmaku -> tr("关闭")
        hasSelectedDanmakuType -> selectedDanmakuTypes.joinToString(" + ")
        else -> tr("未选类型")
    }
    val exportBlockingReason = clipExportBlockingReason(exportOptions, language)
    val exportEnabled = canExport && exportBlockingReason == null
    val hwSummary = when (currentHw) {
        "none" -> "CPU (x264)"
        null -> if (normalizedGlobalHw != null) tr("跟随全局 ({0})", globalHwLabel) else tr("跟随全局")
        "auto" -> tr("自动探测")
        else -> GPU_EXPORT_CHANNELS.firstOrNull { it.first == currentHw }?.second ?: currentHw.uppercase(Locale.ROOT)
    }

    InspectorCardGroup {
        InfoRow(tr("成片片段"), tr("{0} 段", segments.size))
        InspectorHairline()
        InfoRow(
            tr("成片总时长"),
            timecode(if (hasValidExportRange) exportMarkOutMs!! - exportMarkInMs!! else totalDurationMs(segments)),
        )
        InspectorHairline()
        InfoRow(tr("字幕方案"), modeSummary)
        InspectorHairline()
        InfoRow(tr("弹幕压制"), danmakuSummary)
        if (exportOptions.burnDanmaku && !hasSelectedDanmakuType) {
            Text(
                text = tr("请至少选择普通弹幕、SC 或礼物横幅中的一项。"),
                color = EditorColors.Danger,
                fontSize = 12.sp,
            )
        }
        if (hasValidExportRange) {
            InspectorHairline()
            InfoRow(tr("导出范围"), "${exportRangeTimecode(exportMarkInMs!!)} – ${exportRangeTimecode(exportMarkOutMs!!)}")
        }
        InspectorHairline()
        InfoRow(tr("编码通道"), hwSummary)
    }

    DesktopPrimaryButton(
        onClick = onExportClick,
        enabled = exportEnabled,
        contentPadding = PaddingValues(horizontal = 12.dp),
        modifier = Modifier.fillMaxWidth().height(34.dp),
    ) {
        Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(tr("导出成片"), fontSize = 12.sp, maxLines = 1)
    }
}

private fun exportRangeTimecode(millis: Long): String =
    TimelineMetrics.formatRulerLabel(millis)

private fun localizeSubtitleExportMode(language: AppLanguage, modeKey: String?): String = when (modeKey) {
    "none" -> I18nCatalog.tr(language, "不导出")
    "soft" -> I18nCatalog.tr(language, "软字幕")
    "burn" -> I18nCatalog.tr(language, "硬压制")
    else -> I18nCatalog.tr(language, "跟随全局")
}

private fun hardwareAccelerationLabel(language: AppLanguage, hw: String?): String = when (hw) {
    "none" -> "CPU x264"
    "nvenc" -> "NVENC"
    "qsv" -> "QSV"
    "amf" -> "AMF"
    "auto", null -> I18nCatalog.tr(language, "自动探测")
    else -> hw.uppercase(Locale.ROOT)
}

@Composable
private fun InspectorOptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(
        targetValue = when {
            selected -> EditorColors.AccentSoft
            hovered -> EditorColors.Raised
            else -> EditorColors.Track
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "inspector_chip_bg",
    )
    val borderColor = when {
        selected -> EditorColors.Accent.copy(alpha = 0.6f)
        hovered -> EditorColors.TextSecondary.copy(alpha = 0.45f)
        else -> EditorColors.Divider
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(bg)
            .border(0.7.dp, borderColor, RoundedCornerShape(7.dp))
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 9.dp, vertical = 4.5.dp),
    ) {
        Text(
            text = label,
            color = if (selected) EditorColors.Accent else EditorColors.TextPrimary.copy(alpha = 0.88f),
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

@Composable
private fun InspectorSwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(end = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                color = EditorColors.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = EditorColors.TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 14.sp,
                )
            }
        }
        DesktopSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun EmptyState(segments: List<ClipSegment>) {
    val total = totalDurationMs(segments)
    InspectorCardGroup {
        InfoRow(tr("状态"), tr("未选中片段"))
        InspectorHairline()
        InfoRow(tr("段数"), "${segments.size}")
        InspectorHairline()
        InfoRow(tr("总时长"), timecode(total))
    }
    Text(
        text = tr("单击时间线上的片段即可查看与精调区间、音量、倍速等参数。"),
        color = EditorColors.TextSecondary,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BatchSelectionCard(
    selectedCount: Int,
    onBatchMute: (() -> Unit)?,
    onBatchDisable: (() -> Unit)?,
    onBatchDuplicate: (() -> Unit)?,
    onBatchDelete: () -> Unit,
    onClearMultiSelect: (() -> Unit)?,
) {
    InspectorCardGroup {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = tr("已选 {0} 段", selectedCount),
                color = EditorColors.Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                style = TabularNumberStyle,
            )
            if (onClearMultiSelect != null) {
                InspectorChip(
                    label = tr("取消多选"),
                    selected = false,
                    onClick = onClearMultiSelect,
                )
            }
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (onBatchMute != null) {
                InspectorChip(label = tr("批量静音 (M)"), selected = false, onClick = onBatchMute)
            }
            if (onBatchDisable != null) {
                InspectorChip(label = tr("批量隐藏 (V)"), selected = false, onClick = onBatchDisable)
            }
            if (onBatchDuplicate != null) {
                InspectorChip(label = tr("批量复制 (Ctrl+D)"), selected = false, onClick = onBatchDuplicate)
            }
            InspectorChip(label = tr("批量删除 (Del)"), selected = false, onClick = onBatchDelete)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SegmentDetails(
    index: Int,
    totalCount: Int,
    segment: ClipSegment,
    offsetMs: Long,
    materialLabel: String?,
    onJumpTo: () -> Unit,
    onDelete: () -> Unit,
    onStillDurationChange: (Long) -> Unit,
    onStillDurationChangeById: ((segmentId: String, millis: Long) -> Unit)?,
    onVideoTrimById: ((segmentId: String, edge: TrimEdge, deltaMillis: Long) -> Unit)?,
    onVideoResetTrimById: ((segmentId: String) -> Unit)?,
    onVideoAudioSpeedChangeById: ((segmentId: String, volume: Float, muted: Boolean, speed: Float) -> Unit)?,
    onVideoAudioPreviewById: ((segmentId: String, volume: Float, muted: Boolean) -> Unit)? = null,
    canResetTrim: Boolean,
    canSplit: Boolean,
    onSplit: (() -> Unit)?,
    onMoveLeft: (() -> Unit)?,
    onMoveRight: (() -> Unit)?,
    onToggleReverseById: ((segmentId: String) -> Unit)?,
    onToggleDisabledById: ((segmentId: String) -> Unit)?,
    onTextEditingChange: (Boolean) -> Unit,
    subtitleRecognizing: Boolean = false,
    selectedSegmentHasSubtitles: Boolean = false,
    onRecognizeSegmentSubtitles: ((segmentId: String, forceReRecognize: Boolean) -> Unit)? = null,
) {
    // 1. 片段核心摘要置顶：无需滑到底部即可核对段位、时长与素材区间
    InspectorCardGroup {
        InfoRow(
            tr("片段 · 类型"),
            tr("第 {0}/{1} 段 · {2}", index + 1, totalCount, if (segment is ClipSegment.Still) tr("图片") else tr("视频")),
        )
        InspectorHairline()
        InfoRow(tr("成片时长"), tr("{0} 秒", String.format(Locale.ROOT, "%.2f", segment.durationMillis / 1000.0)))
        InspectorHairline()
        InfoRow(tr("时间线起点"), timecode(offsetMs))
        if (segment is ClipSegment.Video) {
            InspectorHairline()
            InfoBlockRow(
                label = tr("素材区间"),
                value = "${formatVideoTrimTimecode(segment.inMillis)} → ${formatVideoTrimTimecode(segment.outMillis)}",
            )
        }
        if (!materialLabel.isNullOrBlank()) {
            InspectorHairline()
            InfoRow(tr("素材"), materialLabel)
        }
    }

    // 2. 片段排序与分割快捷操作（裁左/裁右/定格统一保留在下方时间线工具条，避免上下重复堆叠）
    if (onSplit != null || onMoveLeft != null || onMoveRight != null) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (onSplit != null) {
                InspectorMiniAction(
                    icon = Icons.Default.ContentCut,
                    label = tr("分割"),
                    tooltip = tr("在播放头处分割 (S)"),
                    enabled = canSplit,
                    onClick = onSplit,
                    modifier = Modifier.weight(1f),
                )
            }
            if (onMoveLeft != null) {
                InspectorMiniAction(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    label = tr("前移"),
                    tooltip = tr("将当前片段向前移动一位"),
                    enabled = index > 0,
                    onClick = onMoveLeft,
                    modifier = Modifier.weight(1f),
                )
            }
            if (onMoveRight != null) {
                InspectorMiniAction(
                    icon = Icons.AutoMirrored.Filled.ArrowForward,
                    label = tr("后移"),
                    tooltip = tr("将当前片段向后移动一位"),
                    enabled = index < totalCount - 1,
                    onClick = onMoveRight,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    when (segment) {
        is ClipSegment.Still -> {
            // 以片段 id 为 key 隔离实例：切换到另一张图片时旧实例在不接收新片段重组的前提下卸载，
            // 未提交的输入只会按它自己的片段 id 落盘，绝不串写到新选中的片段。
            key(segment.id) {
                StillDurationSection(
                    segment = segment,
                    onStillDurationChange = onStillDurationChange,
                    onStillDurationChangeById = onStillDurationChangeById,
                    onTextEditingChange = onTextEditingChange,
                )
            }
        }
        is ClipSegment.Video -> {
            if (onVideoAudioSpeedChangeById != null) {
                // 音量与静音控制（拖动滑块先预览，松手再提交撤销栈与落盘）
                InspectorCardGroup {
                    var draftVolume by remember(segment.id, segment.volume, segment.muted) {
                        mutableStateOf<Float?>(null)
                    }
                    var draftMuted by remember(segment.id, segment.volume, segment.muted) {
                        mutableStateOf<Boolean?>(null)
                    }
                    val shownVol = draftVolume ?: segment.volume
                    val shownMuted = draftMuted ?: segment.muted
                    val effectiveVolume = if (shownMuted) 0f else shownVol
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(tr("音量"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = if (shownMuted) tr("已静音") else "${(shownVol * 100f).roundToInt()}%",
                                color = if (shownMuted) EditorColors.Danger else EditorColors.Accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = TabularNumberStyle,
                            )
                            if (shownMuted || abs(shownVol - 1f) > 0.01f) {
                                AppTooltip(tr("重置为 100% 音量")) {
                                    Box(
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(EditorColors.Raised)
                                            .border(0.6.dp, EditorColors.Divider, RoundedCornerShape(6.dp))
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .clickable(role = Role.Button) {
                                                draftVolume = null
                                                draftMuted = null
                                                onVideoAudioSpeedChangeById(segment.id, 1f, false, segment.speed)
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = tr("重置音量"),
                                            tint = EditorColors.TextSecondary,
                                            modifier = Modifier.size(12.dp),
                                        )
                                    }
                                }
                            }
                            AppTooltip(if (shownMuted) tr("取消静音 (M)") else tr("静音当前片段 (M)")) {
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (shownMuted) EditorColors.Danger.copy(alpha = 0.16f) else EditorColors.Raised)
                                        .border(
                                            0.7.dp,
                                            if (shownMuted) EditorColors.Danger.copy(alpha = 0.45f) else EditorColors.Divider,
                                            RoundedCornerShape(6.dp),
                                        )
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable(role = Role.Switch) {
                                            draftVolume = null
                                            draftMuted = null
                                            onVideoAudioSpeedChangeById(segment.id, segment.volume, !segment.muted, segment.speed)
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = if (shownMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                        contentDescription = if (shownMuted) tr("取消静音") else tr("静音"),
                                        tint = if (shownMuted) EditorColors.Danger else EditorColors.TextPrimary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                        }
                    }
                    Slider(
                        value = effectiveVolume.coerceIn(0f, 2f),
                        onValueChange = { nextVol ->
                            val snapped = ((nextVol * 20f).roundToInt() / 20f).coerceIn(0f, 2f)
                            val nextMuted = snapped <= 0.001f
                            val storedVol = if (nextMuted) (draftVolume ?: segment.volume).coerceAtLeast(0.05f) else snapped
                            draftVolume = storedVol
                            draftMuted = nextMuted
                            val previewHandler = onVideoAudioPreviewById
                            if (previewHandler != null) {
                                previewHandler(segment.id, storedVol, nextMuted)
                            } else {
                                onVideoAudioSpeedChangeById(segment.id, storedVol, nextMuted, segment.speed)
                            }
                        },
                        onValueChangeFinished = {
                            val finalVol = draftVolume
                            val finalMuted = draftMuted
                            draftVolume = null
                            draftMuted = null
                            if (finalVol != null && finalMuted != null) {
                                onVideoAudioSpeedChangeById(segment.id, finalVol, finalMuted, segment.speed)
                            }
                        },
                        valueRange = 0f..2f,
                        colors = SliderDefaults.colors(
                            thumbColor = if (shownMuted) EditorColors.TextSecondary else EditorColors.Accent,
                            activeTrackColor = if (shownMuted) EditorColors.TextSecondary else EditorColors.Accent,
                            inactiveTrackColor = EditorColors.Raised,
                        ),
                        modifier = Modifier.fillMaxWidth().height(20.dp),
                    )
                }

                // 倍速选择
                InspectorCardGroup {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(tr("倍速"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = formatSpeedLabel(segment.speed),
                            color = EditorColors.Accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TabularNumberStyle,
                        )
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        SPEED_PRESETS.forEach { preset ->
                            val selected = abs(segment.speed - preset) < 0.01f
                            InspectorChip(
                                label = formatSpeedLabel(preset),
                                selected = selected,
                                onClick = {
                                    if (!selected) {
                                        onVideoAudioSpeedChangeById(segment.id, segment.volume, segment.muted, preset)
                                    }
                                },
                            )
                        }
                    }
                }
            }

            if (onVideoTrimById != null) {
                var trimStepMillis by remember { mutableLongStateOf(1_000L) }
                key(segment.id) {
                    VideoTrimSection(
                        segment = segment,
                        stepMillis = trimStepMillis,
                        onSelectStepMillis = { trimStepMillis = it },
                        canResetTrim = canResetTrim,
                        onVideoTrimById = onVideoTrimById,
                        onVideoResetTrimById = onVideoResetTrimById,
                        onTextEditingChange = onTextEditingChange,
                    )
                }
            }
        }
    }

    if (onToggleDisabledById != null || (segment is ClipSegment.Video && onToggleReverseById != null)) {
        InspectorCardGroup {
            if (segment is ClipSegment.Video && onToggleReverseById != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Replay,
                                contentDescription = null,
                                tint = if (segment.reversed) EditorColors.Accent else EditorColors.TextSecondary,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(tr("视频倒放"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Text(tr("画面与音频从末尾向开头倒序播放"), color = EditorColors.TextSecondary, fontSize = 12.sp)
                    }
                    DesktopSwitch(
                        checked = segment.reversed,
                        onCheckedChange = { onToggleReverseById(segment.id) },
                    )
                }
            }
            if (onToggleDisabledById != null) {
                if (segment is ClipSegment.Video && onToggleReverseById != null) {
                    InspectorHairline()
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.VisibilityOff,
                                contentDescription = null,
                                tint = if (segment.disabled) EditorColors.Danger else EditorColors.TextSecondary,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(tr("隐藏片段 (V)"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Text(tr("预览跳过且成片导出时自动排除"), color = EditorColors.TextSecondary, fontSize = 12.sp)
                    }
                    DesktopSwitch(
                        checked = segment.disabled,
                        onCheckedChange = { onToggleDisabledById(segment.id) },
                    )
                }
            }
        }
    }

    if (segment is ClipSegment.Video && onRecognizeSegmentSubtitles != null) {
        InspectorCardGroup {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("片段字幕"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = if (selectedSegmentHasSubtitles) tr("已有字幕") else tr("未识别"),
                    color = if (selectedSegmentHasSubtitles) EditorColors.Accent else EditorColors.TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                InspectorMiniAction(
                    icon = Icons.Default.Subtitles,
                    label = if (subtitleRecognizing) tr("识别中…") else tr("识别当前片段"),
                    tooltip = tr("直连内置语音引擎识别第 {0} 段（{1}），保留其余段已有字幕", index + 1, timecode(segment.durationMillis)),
                    enabled = !subtitleRecognizing,
                    onClick = { onRecognizeSegmentSubtitles(segment.id, false) },
                    modifier = Modifier.weight(1f),
                )
                if (selectedSegmentHasSubtitles) {
                    InspectorMiniAction(
                        icon = Icons.Default.Refresh,
                        label = tr("重识"),
                        tooltip = tr("忽略缓存，重新识别第 {0} 段字幕", index + 1),
                        enabled = !subtitleRecognizing,
                        onClick = { onRecognizeSegmentSubtitles(segment.id, true) },
                        modifier = Modifier.width(64.dp),
                    )
                }
            }
        }
    }
}

internal fun clipExportBlockingReason(
    options: ClipExportOptions,
    language: AppLanguage = AppLanguage.ZH_CN,
): String? {
    if (!options.burnDanmaku) return null
    val hasType = options.includeNormalDanmaku || options.includeSuperChat || options.burnGiftBanners
    return if (hasType) null else I18nCatalog.tr(language, "已开启弹幕压制，请先在导出页勾选普通弹幕、SC 或礼物横幅中的至少一项")
}

@Composable
private fun InspectorFooterActions(
    onJumpTo: () -> Unit,
    onDelete: () -> Unit,
) {
    // 底部操作按钮：窄宽时自动纵向堆叠，980×640 最小窗口下绝不裁切文字
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        if (maxWidth >= 176.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DesktopSecondaryButton(
                    onClick = onJumpTo,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier.weight(1f).height(30.dp),
                ) {
                    Text(tr("跳到此段"), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DesktopGhostButton(
                    onClick = onDelete,
                    danger = true,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier.weight(1f).height(30.dp),
                ) {
                    Text(tr("删除这一段"), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DesktopSecondaryButton(
                    onClick = onJumpTo,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier.fillMaxWidth().height(28.dp),
                ) {
                    Text(tr("跳到此段"), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DesktopGhostButton(
                    onClick = onDelete,
                    danger = true,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier.fillMaxWidth().height(28.dp),
                ) {
                    Text(tr("删除这一段"), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun StillDurationSection(
    segment: ClipSegment.Still,
    onStillDurationChange: (Long) -> Unit,
    onStillDurationChangeById: ((segmentId: String, millis: Long) -> Unit)?,
    onTextEditingChange: (Boolean) -> Unit,
) {
    val currentSegment by rememberUpdatedState(segment)
    val currentOnLegacyChange by rememberUpdatedState(onStillDurationChange)
    val currentOnByIdChange by rememberUpdatedState(onStillDurationChangeById)
    val currentOnTextEditingChange by rememberUpdatedState(onTextEditingChange)

    var text by remember(segment.id, segment.durationMillis) {
        mutableStateOf(formatStillSecondsInput(segment.durationMillis))
    }
    var dirtyInput by remember(segment.id, segment.durationMillis) { mutableStateOf(false) }
    var wasFocused by remember(segment.id) { mutableStateOf(false) }
    var focused by remember(segment.id) { mutableStateOf(false) }

    fun applyDuration(targetId: String, millis: Long) {
        val clamped = millis.coerceIn(ClipProject.MIN_STILL_MILLIS, ClipProject.MAX_STILL_MILLIS)
        val byId = currentOnByIdChange
        if (byId != null) {
            byId(targetId, clamped)
        } else {
            currentOnLegacyChange(clamped)
        }
    }

    // 本实例只服务于创建它的那一个片段（外层 key(segment.id) 保证），显式捕获其 id，
    // 卸载时的收尾提交绝不依赖会被新选中片段刷新的 currentSegment.id。
    val ownerId = remember { segment.id }
    val focusManager = LocalFocusManager.current

    fun commitStillDuration() {
        val latest = currentSegment
        if (!dirtyInput) {
            // 未发生用户输入时绝不写回，防止失焦误截断毫秒精度并污染撤销栈
            return
        }
        val parsed = parseStillDurationMillis(text)
        dirtyInput = false
        if (parsed != null) {
            text = formatStillSecondsInput(parsed)
            if (latest.id == ownerId && parsed != latest.durationMillis) {
                applyDuration(ownerId, parsed)
            }
        } else if (latest.id == ownerId) {
            text = formatStillSecondsInput(latest.durationMillis)
        }
    }

    fun cancelStillInput() {
        dirtyInput = false
        text = formatStillSecondsInput(currentSegment.durationMillis)
    }

    DisposableEffect(ownerId) {
        onDispose {
            if (dirtyInput) {
                commitStillDuration()
            }
            currentOnTextEditingChange(false)
        }
    }

    InspectorCardGroup {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = tr("显示时长（秒）"),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = EditorColors.TextPrimary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                InspectorChip(
                    label = "-1s",
                    selected = false,
                    onClick = {
                        val base = if (dirtyInput) {
                            parseStillDurationMillis(text) ?: currentSegment.durationMillis
                        } else {
                            currentSegment.durationMillis
                        }
                        val nextMillis = (base - 1_000L).coerceIn(ClipProject.MIN_STILL_MILLIS, ClipProject.MAX_STILL_MILLIS)
                        dirtyInput = false
                        text = formatStillSecondsInput(nextMillis)
                        applyDuration(ownerId, nextMillis)
                    },
                )
                InspectorChip(
                    label = "+1s",
                    selected = false,
                    onClick = {
                        val base = if (dirtyInput) {
                            parseStillDurationMillis(text) ?: currentSegment.durationMillis
                        } else {
                            currentSegment.durationMillis
                        }
                        val nextMillis = (base + 1_000L).coerceIn(ClipProject.MIN_STILL_MILLIS, ClipProject.MAX_STILL_MILLIS)
                        dirtyInput = false
                        text = formatStillSecondsInput(nextMillis)
                        applyDuration(ownerId, nextMillis)
                    },
                )
            }
        }

        val inputShape = RoundedCornerShape(8.dp)
        val inputStyle = TabularNumberStyle.copy(
            fontFamily = DesktopFontFamily,
            fontSize = 12.5.sp,
            color = EditorColors.TextPrimary,
        )
        BasicTextField(
            value = text,
            onValueChange = { raw ->
                val cleaned = sanitizeSecondsInput(raw)
                if (cleaned != text) {
                    text = cleaned
                    dirtyInput = true
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                commitStillDuration()
                focusManager.clearFocus()
            }),
            textStyle = inputStyle,
            cursorBrush = SolidColor(EditorColors.Accent),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { state ->
                    val isNowFocused = state.isFocused
                    if (wasFocused && !isNowFocused) {
                        commitStillDuration()
                    }
                    wasFocused = isNowFocused
                    focused = isNowFocused
                    currentOnTextEditingChange(isNowFocused)
                }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.Enter, Key.NumPadEnter -> {
                            commitStillDuration()
                            focusManager.clearFocus()
                            true
                        }
                        Key.Escape -> {
                            cancelStillInput()
                            focusManager.clearFocus()
                            true
                        }
                        else -> false
                    }
                },
            decorationBox = { inner ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 34.dp)
                        .clip(inputShape)
                        .background(if (focused) EditorColors.Panel else EditorColors.InputBackground)
                        .border(
                            width = if (focused) 1.2.dp else 0.8.dp,
                            color = if (focused) EditorColors.Accent else EditorColors.Divider,
                            shape = inputShape,
                        )
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    inner()
                }
            },
        )
        Text(
            text = tr("范围 {0} 秒 .. {1} 分钟（支持小数秒）", ClipProject.MIN_STILL_MILLIS / 1000, ClipProject.MAX_STILL_MILLIS / 1000 / 60),
            color = EditorColors.TextSecondary,
            fontSize = 12.sp,
            style = TabularNumberStyle,
        )
    }
}

@Composable
private fun VideoTrimSection(
    segment: ClipSegment.Video,
    stepMillis: Long,
    onSelectStepMillis: (Long) -> Unit,
    canResetTrim: Boolean,
    onVideoTrimById: (segmentId: String, edge: TrimEdge, deltaMillis: Long) -> Unit,
    onVideoResetTrimById: ((segmentId: String) -> Unit)?,
    onTextEditingChange: (Boolean) -> Unit,
) {
    val stepLabel = VIDEO_TRIM_STEP_CHOICES.firstOrNull { it.first == stepMillis }?.second ?: "1s"
    var inFocused by remember(segment.id) { mutableStateOf(false) }
    var outFocused by remember(segment.id) { mutableStateOf(false) }
    val currentOnTextEditingChange by rememberUpdatedState(onTextEditingChange)

    LaunchedEffect(inFocused, outFocused) {
        currentOnTextEditingChange(inFocused || outFocused)
    }
    DisposableEffect(segment.id) {
        onDispose { currentOnTextEditingChange(false) }
    }

    InspectorCardGroup {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tr("区间精调"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            if (onVideoResetTrimById != null && canResetTrim) {
                AppTooltip(tr("恢复到该素材完整起止范围")) {
                    InspectorChip(
                        label = tr("恢复全长"),
                        selected = false,
                        onClick = { onVideoResetTrimById(segment.id) },
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(tr("步长"), color = EditorColors.TextSecondary, fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            VIDEO_TRIM_STEP_CHOICES.forEach { (ms, label) ->
                InspectorChip(
                    label = label,
                    selected = stepMillis == ms,
                    onClick = { onSelectStepMillis(ms) },
                    modifier = Modifier.testTag("inspector-trim-step-$label"),
                )
            }
        }
        InspectorHairline()
        VideoTrimEdgeRow(
            label = tr("入点"),
            segment = segment,
            edge = TrimEdge.LEFT,
            valueMillis = segment.inMillis,
            stepMillis = stepMillis,
            stepLabel = stepLabel,
            tagPrefix = "inspector-trim-in",
            onVideoTrimById = onVideoTrimById,
            onFocusChanged = { inFocused = it },
        )
        VideoTrimEdgeRow(
            label = tr("出点"),
            segment = segment,
            edge = TrimEdge.RIGHT,
            valueMillis = segment.outMillis,
            stepMillis = stepMillis,
            stepLabel = stepLabel,
            tagPrefix = "inspector-trim-out",
            onVideoTrimById = onVideoTrimById,
            onFocusChanged = { outFocused = it },
        )
        Text(
            text = tr("可直输秒数（如 12.5）或时间码（如 01:30）"),
            color = EditorColors.TextSecondary,
            fontSize = 12.sp,
            style = TabularNumberStyle,
        )
    }
}

@Composable
private fun VideoTrimEdgeRow(
    label: String,
    segment: ClipSegment.Video,
    edge: TrimEdge,
    valueMillis: Long,
    stepMillis: Long,
    stepLabel: String,
    tagPrefix: String,
    onVideoTrimById: (segmentId: String, edge: TrimEdge, deltaMillis: Long) -> Unit,
    onFocusChanged: (Boolean) -> Unit,
) {
    val currentSegment by rememberUpdatedState(segment)
    val currentOnTrim by rememberUpdatedState(onVideoTrimById)
    val currentOnFocusChanged by rememberUpdatedState(onFocusChanged)
    val ownerId = remember { segment.id }
    val focusManager = LocalFocusManager.current

    var text by remember(segment.id, valueMillis) {
        mutableStateOf(formatVideoTrimTimecode(valueMillis))
    }
    var dirtyInput by remember(segment.id, valueMillis) { mutableStateOf(false) }
    var wasFocused by remember(segment.id) { mutableStateOf(false) }
    var focused by remember(segment.id) { mutableStateOf(false) }

    fun currentEdgeMillis(seg: ClipSegment.Video): Long =
        if (edge == TrimEdge.LEFT) seg.inMillis else seg.outMillis

    fun commitTrimInput() {
        val latest = currentSegment
        if (!dirtyInput) return
        val raw = text
        dirtyInput = false
        val currentMs = currentEdgeMillis(latest)
        val parsed = parseVideoTrimMillis(raw)
        // 先还原为当前真实值；若父层接受/钳位到新位置，随后的重组会自动刷新为新时间码，
        // 若已触达素材时长边界而未变化，也不会残留越界假值。
        text = formatVideoTrimTimecode(currentMs)
        if (parsed != null && latest.id == ownerId) {
            val delta = computeVideoTrimTargetDeltaMillis(latest, edge, parsed)
            if (delta != 0L) {
                currentOnTrim(ownerId, edge, delta)
            }
        }
    }

    fun cancelTrimInput() {
        dirtyInput = false
        text = formatVideoTrimTimecode(currentEdgeMillis(currentSegment))
    }

    fun applyStep(signedStepMillis: Long) {
        val latest = currentSegment
        val currentMs = currentEdgeMillis(latest)
        val baseMs = if (dirtyInput) {
            dirtyInput = false
            val parsed = parseVideoTrimMillis(text)
            text = formatVideoTrimTimecode(currentMs)
            parsed ?: currentMs
        } else {
            currentMs
        }
        val target = baseMs + signedStepMillis
        val delta = computeVideoTrimTargetDeltaMillis(latest, edge, target)
        if (delta != 0L && latest.id == ownerId) {
            currentOnTrim(ownerId, edge, delta)
        }
    }

    DisposableEffect(ownerId) {
        onDispose {
            if (dirtyInput) {
                commitTrimInput()
            }
            currentOnFocusChanged(false)
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, color = EditorColors.TextSecondary, fontSize = 12.sp, maxLines = 1)
        val inputShape = RoundedCornerShape(6.dp)
        BasicTextField(
            value = text,
            onValueChange = { raw ->
                val cleaned = sanitizeVideoTrimInput(raw).take(12)
                if (cleaned != text) {
                    text = cleaned
                    dirtyInput = true
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                if (dirtyInput) {
                    commitTrimInput()
                } else {
                    focusManager.clearFocus()
                }
            }),
            textStyle = TabularNumberStyle.copy(
                fontFamily = DesktopFontFamily,
                fontSize = 12.sp,
                color = EditorColors.TextPrimary,
            ),
            cursorBrush = SolidColor(EditorColors.Accent),
            modifier = Modifier
                .weight(1f)
                .testTag("$tagPrefix-input")
                .onFocusChanged { state ->
                    val isNowFocused = state.isFocused
                    if (wasFocused && !isNowFocused) {
                        commitTrimInput()
                    }
                    wasFocused = isNowFocused
                    focused = isNowFocused
                    currentOnFocusChanged(isNowFocused)
                }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.Enter, Key.NumPadEnter -> {
                            if (dirtyInput) {
                                commitTrimInput()
                            } else {
                                focusManager.clearFocus()
                            }
                            true
                        }
                        Key.Escape -> {
                            cancelTrimInput()
                            focusManager.clearFocus()
                            true
                        }
                        else -> false
                    }
                },
            decorationBox = { inner ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(25.dp)
                        .clip(inputShape)
                        .background(if (focused) EditorColors.Panel else EditorColors.InputBackground)
                        .border(
                            width = if (focused) 1.1.dp else 0.7.dp,
                            color = if (focused) EditorColors.Accent else EditorColors.Divider,
                            shape = inputShape,
                        )
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    inner()
                }
            },
        )
        InspectorChip(
            label = "−",
            selected = false,
            onClick = { applyStep(-stepMillis) },
            modifier = Modifier
                .semantics { contentDescription = "$label -$stepLabel" }
                .testTag("$tagPrefix-minus"),
        )
        InspectorChip(
            label = "+",
            selected = false,
            onClick = { applyStep(stepMillis) },
            modifier = Modifier
                .semantics { contentDescription = "$label +$stepLabel" }
                .testTag("$tagPrefix-plus"),
        )
    }
}

@Composable
private fun InspectorMiniAction(
    icon: ImageVector,
    label: String,
    tooltip: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(8.dp)
    Box(modifier = modifier) {
        AppTooltip(tooltip) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .clip(shape)
                    .background(if (hovered && enabled) EditorColors.Hover else EditorColors.Raised)
                    .border(0.7.dp, EditorColors.Divider, shape)
                    .hoverable(interaction)
                    .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
                    .clickable(
                        interactionSource = interaction,
                        indication = null,
                        enabled = enabled,
                        role = Role.Button,
                        onClick = onClick,
                    )
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                val ink = if (enabled) EditorColors.TextPrimary else EditorColors.TextSecondary.copy(alpha = 0.68f)
                Icon(icon, contentDescription = label, tint = ink, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(3.dp))
                Text(label, color = ink, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun InspectorChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(6.dp)
    val bg = when {
        selected -> EditorColors.AccentSoft
        hovered -> EditorColors.Hover
        else -> EditorColors.Raised
    }
    val border = if (selected) EditorColors.Accent.copy(alpha = 0.55f) else EditorColors.Divider
    val ink = if (selected) EditorColors.Accent else EditorColors.TextPrimary
    Box(
        modifier = modifier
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
            .padding(horizontal = 7.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = ink,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            style = TabularNumberStyle,
            maxLines = 1,
        )
    }
}

@Composable
private fun InspectorCardGroup(content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(EditorColors.Raised.copy(alpha = if (EditorColors.isDark) 0.45f else 0.55f))
            .border(0.7.dp, EditorColors.Divider, shape)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
        content = content,
    )
}

@Composable
private fun InspectorHairline() {
    HorizontalDivider(color = EditorColors.Divider.copy(alpha = 0.65f), thickness = 0.6.dp)
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            color = EditorColors.TextSecondary,
            fontSize = 12.sp,
            maxLines = 1,
        )
        Text(
            text = value,
            color = EditorColors.TextPrimary,
            fontSize = 12.sp,
            style = TabularNumberStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 宽文本参数（如起止时间码区间）独立成行展示，980×640 窄宽下不触发省略号截断。 */
@Composable
private fun InfoBlockRow(label: String, value: String) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            color = EditorColors.TextSecondary,
            fontSize = 12.sp,
            maxLines = 1,
        )
        Text(
            text = value,
            color = EditorColors.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            style = TabularNumberStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
