package com.liverec.desktop.ui.editing

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.TrimEdge
import com.liverec.desktop.editing.clipOffsetOf
import com.liverec.desktop.editing.totalDurationMs
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.DesktopGhostButton
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.desktopSmoothWheelScroll
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val SPEED_PRESETS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

/** 规范化图片时长输入：仅保留数字与至多一个小数点，支持小数秒精确编辑。 */
internal fun sanitizeSecondsInput(raw: String): String {
    val sb = StringBuilder(raw.length)
    var hasDot = false
    for (ch in raw) {
        when {
            ch.isDigit() -> sb.append(ch)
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

/** 解析用户输入的图片秒数并夹到合法毫秒区间；输入非法返回 null。 */
internal fun parseStillDurationMillis(text: String): Long? {
    val secs = text.trim().toDoubleOrNull() ?: return null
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
    canResetTrim: Boolean = false,
    canSplit: Boolean = false,
    onSplit: (() -> Unit)? = null,
    onMoveLeft: (() -> Unit)? = null,
    onMoveRight: (() -> Unit)? = null,
    subtitleRecognizing: Boolean = false,
    selectedSegmentHasSubtitles: Boolean = false,
    onRecognizeSegmentSubtitles: ((segmentId: String, forceReRecognize: Boolean) -> Unit)? = null,
) {
    val segment = segments.getOrNull(selectedIndex)
    val scrollState = rememberScrollState()

    Surface(
        color = EditorColors.Panel,
        shape = AppDimens.RadiusCard,
        modifier = modifier
            .fillMaxSize()
            .border(0.8.dp, EditorColors.Divider, AppDimens.RadiusCard),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 固定顶栏：滚动时不遮挡标题
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "属性",
                    color = EditorColors.TextPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                val scrollHint = if (segment != null && scrollState.maxValue > 0) {
                    if (scrollState.value < scrollState.maxValue - 8) "下滑调区间/音量" else "可上滑回看详情"
                } else null
                if (scrollHint != null) {
                    Text(
                        text = scrollHint,
                        color = EditorColors.Accent.copy(alpha = 0.85f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            HorizontalDivider(color = EditorColors.Divider, thickness = 0.7.dp)

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .desktopSmoothWheelScroll(scrollState)
                        .verticalScroll(scrollState)
                        .padding(start = 10.dp, end = 12.dp, top = 8.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (segment == null) {
                        EmptyState(segments)
                    } else {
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
                            canResetTrim = canResetTrim,
                            canSplit = canSplit,
                            onSplit = onSplit,
                            onMoveLeft = onMoveLeft,
                            onMoveRight = onMoveRight,
                            onTextEditingChange = onTextEditingChange,
                            subtitleRecognizing = subtitleRecognizing,
                            selectedSegmentHasSubtitles = selectedSegmentHasSubtitles,
                            onRecognizeSegmentSubtitles = onRecognizeSegmentSubtitles,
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

            // 底部核心操作条常驻可见：即使不滚动也能随时「跳到此段 / 删除这一段」
            if (segment != null) {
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
private fun EmptyState(segments: List<ClipSegment>) {
    val total = totalDurationMs(segments)
    InspectorCardGroup {
        InfoRow("状态", "未选中片段")
        InspectorHairline()
        InfoRow("段数", "${segments.size}")
        InspectorHairline()
        InfoRow("总时长", timecode(total))
    }
    Text(
        text = "单击时间线上的片段即可查看与精调区间、音量、倍速等参数。",
        color = EditorColors.TextSecondary,
        fontSize = 11.sp,
        lineHeight = 16.sp,
    )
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
    canResetTrim: Boolean,
    canSplit: Boolean,
    onSplit: (() -> Unit)?,
    onMoveLeft: (() -> Unit)?,
    onMoveRight: (() -> Unit)?,
    onTextEditingChange: (Boolean) -> Unit,
    subtitleRecognizing: Boolean = false,
    selectedSegmentHasSubtitles: Boolean = false,
    onRecognizeSegmentSubtitles: ((segmentId: String, forceReRecognize: Boolean) -> Unit)? = null,
) {
    // 元信息卡：把「片段 + 类型」「成片时长 + 起点」在常规两两并列展示，大幅减少竖向高度占用
    InspectorCardGroup {
        InfoRow("片段 · 类型", "第 ${index + 1}/$totalCount 段 · ${if (segment is ClipSegment.Still) "图片" else "视频"}")
        InspectorHairline()
        InfoRow("成片时长", String.format(Locale.ROOT, "%.2f 秒", segment.durationMillis / 1000.0))
        InspectorHairline()
        InfoRow("时间线起点", timecode(offsetMs))
        if (segment is ClipSegment.Video) {
            InspectorHairline()
            InfoBlockRow(
                label = "素材区间",
                value = "${timecode(segment.inMillis)} → ${timecode(segment.outMillis)}",
            )
        }
        if (!materialLabel.isNullOrBlank()) {
            InspectorHairline()
            InfoRow("素材", materialLabel)
        }
    }

    // 快捷片段编排（分割 / 前移 / 后移）
    if (onSplit != null || onMoveLeft != null || onMoveRight != null) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (onSplit != null) {
                InspectorMiniAction(
                    icon = Icons.Default.ContentCut,
                    label = "分割",
                    tooltip = "在播放头处分割 (S)",
                    enabled = canSplit,
                    onClick = onSplit,
                    modifier = Modifier.weight(1f),
                )
            }
            if (onMoveLeft != null) {
                InspectorMiniAction(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    label = "前移",
                    tooltip = "将当前片段向前移动一位",
                    enabled = index > 0,
                    onClick = onMoveLeft,
                    modifier = Modifier.weight(1f),
                )
            }
            if (onMoveRight != null) {
                InspectorMiniAction(
                    icon = Icons.AutoMirrored.Filled.ArrowForward,
                    label = "后移",
                    tooltip = "将当前片段向后移动一位",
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
            if (onVideoTrimById != null) {
                InspectorCardGroup {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("区间精调", color = EditorColors.TextPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        if (onVideoResetTrimById != null && canResetTrim) {
                            AppTooltip("恢复到该素材完整起止范围") {
                                InspectorChip(
                                    label = "恢复全长",
                                    selected = false,
                                    onClick = { onVideoResetTrimById(segment.id) },
                                )
                            }
                        }
                    }
                    InspectorHairline()
                    TrimStepRow(
                        label = "入点",
                        timeText = timecode(segment.inMillis),
                        onMinus = { onVideoTrimById(segment.id, TrimEdge.LEFT, -1_000L) },
                        onPlus = { onVideoTrimById(segment.id, TrimEdge.LEFT, 1_000L) },
                    )
                    TrimStepRow(
                        label = "出点",
                        timeText = timecode(segment.outMillis),
                        onMinus = { onVideoTrimById(segment.id, TrimEdge.RIGHT, -1_000L) },
                        onPlus = { onVideoTrimById(segment.id, TrimEdge.RIGHT, 1_000L) },
                    )
                }
            }

            if (onVideoAudioSpeedChangeById != null) {
                // 音量与静音控制
                InspectorCardGroup {
                    val effectiveVolume = if (segment.muted) 0f else segment.volume
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("音量", color = EditorColors.TextPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = if (segment.muted) "已静音" else "${(segment.volume * 100f).roundToInt()}%",
                                color = if (segment.muted) EditorColors.Danger else EditorColors.Accent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = TabularNumberStyle,
                            )
                            if (segment.muted || abs(segment.volume - 1f) > 0.01f) {
                                AppTooltip("重置为 100% 音量") {
                                    Box(
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(EditorColors.Raised)
                                            .border(0.6.dp, EditorColors.Divider, RoundedCornerShape(6.dp))
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .clickable(role = Role.Button) {
                                                onVideoAudioSpeedChangeById(segment.id, 1f, false, segment.speed)
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = "重置音量",
                                            tint = EditorColors.TextSecondary,
                                            modifier = Modifier.size(12.dp),
                                        )
                                    }
                                }
                            }
                            AppTooltip(if (segment.muted) "取消静音" else "静音当前片段") {
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (segment.muted) EditorColors.Danger.copy(alpha = 0.16f) else EditorColors.Raised)
                                        .border(
                                            0.7.dp,
                                            if (segment.muted) EditorColors.Danger.copy(alpha = 0.45f) else EditorColors.Divider,
                                            RoundedCornerShape(6.dp),
                                        )
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable(role = Role.Switch) {
                                            onVideoAudioSpeedChangeById(segment.id, segment.volume, !segment.muted, segment.speed)
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = if (segment.muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                        contentDescription = if (segment.muted) "取消静音" else "静音",
                                        tint = if (segment.muted) EditorColors.Danger else EditorColors.TextPrimary,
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
                            val storedVol = if (nextMuted) segment.volume.coerceAtLeast(0.05f) else snapped
                            onVideoAudioSpeedChangeById(segment.id, storedVol, nextMuted, segment.speed)
                        },
                        valueRange = 0f..2f,
                        colors = SliderDefaults.colors(
                            thumbColor = if (segment.muted) EditorColors.TextSecondary else EditorColors.Accent,
                            activeTrackColor = if (segment.muted) EditorColors.TextSecondary else EditorColors.Accent,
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
                        Text("倍速", color = EditorColors.TextPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = formatSpeedLabel(segment.speed),
                            color = EditorColors.Accent,
                            fontSize = 11.sp,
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

            if (onRecognizeSegmentSubtitles != null) {
                InspectorCardGroup {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("片段字幕", color = EditorColors.TextPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = if (selectedSegmentHasSubtitles) "已有字幕" else "未识别",
                            color = if (selectedSegmentHasSubtitles) EditorColors.Accent else EditorColors.TextSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        InspectorMiniAction(
                            icon = Icons.Default.Subtitles,
                            label = if (subtitleRecognizing) "识别中…" else "识别当前片段",
                            tooltip = "直连内置语音引擎识别第 ${index + 1} 段（${timecode(segment.durationMillis)}），保留其余段已有字幕",
                            enabled = !subtitleRecognizing,
                            onClick = { onRecognizeSegmentSubtitles(segment.id, false) },
                            modifier = Modifier.weight(1f),
                        )
                        if (selectedSegmentHasSubtitles) {
                            InspectorMiniAction(
                                icon = Icons.Default.Refresh,
                                label = "重识",
                                tooltip = "忽略缓存，重新识别第 ${index + 1} 段字幕",
                                enabled = !subtitleRecognizing,
                                onClick = { onRecognizeSegmentSubtitles(segment.id, true) },
                                modifier = Modifier.width(64.dp),
                            )
                        }
                    }
                }
            }
        }
    }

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
                    Text("跳到此段", fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DesktopGhostButton(
                    onClick = onDelete,
                    danger = true,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier.weight(1f).height(30.dp),
                ) {
                    Text("删除这一段", fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                    Text("跳到此段", fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DesktopGhostButton(
                    onClick = onDelete,
                    danger = true,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier.fillMaxWidth().height(28.dp),
                ) {
                    Text("删除这一段", fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                text = "显示时长（秒）",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = EditorColors.TextPrimary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                InspectorChip(
                    label = "-1s",
                    selected = false,
                    onClick = { applyDuration(segment.id, segment.durationMillis - 1_000L) },
                )
                InspectorChip(
                    label = "+1s",
                    selected = false,
                    onClick = { applyDuration(segment.id, segment.durationMillis + 1_000L) },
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
            keyboardActions = KeyboardActions(onDone = { commitStillDuration() }),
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
            text = "范围 ${ClipProject.MIN_STILL_MILLIS / 1000} 秒 .. ${ClipProject.MAX_STILL_MILLIS / 1000 / 60} 分钟（支持小数秒）",
            color = EditorColors.TextSecondary,
            fontSize = 10.sp,
            style = TabularNumberStyle,
        )
    }
}

@Composable
private fun TrimStepRow(
    label: String,
    timeText: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(label, color = EditorColors.TextSecondary, fontSize = 11.sp)
        Text(
            text = timeText,
            color = EditorColors.TextPrimary,
            fontSize = 11.sp,
            style = TabularNumberStyle,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        InspectorChip(label = "-1s", selected = false, onClick = onMinus)
        InspectorChip(label = "+1s", selected = false, onClick = onPlus)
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
                val ink = if (enabled) EditorColors.TextPrimary else EditorColors.TextSecondary.copy(alpha = 0.45f)
                Icon(icon, contentDescription = label, tint = ink, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(3.dp))
                Text(label, color = ink, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun InspectorChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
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
            .padding(horizontal = 7.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = ink,
            fontSize = 10.5.sp,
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
            fontSize = 11.sp,
            maxLines = 1,
        )
        Text(
            text = value,
            color = EditorColors.TextPrimary,
            fontSize = 11.5.sp,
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
            fontSize = 10.5.sp,
            maxLines = 1,
        )
        Text(
            text = value,
            color = EditorColors.TextPrimary,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            style = TabularNumberStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
