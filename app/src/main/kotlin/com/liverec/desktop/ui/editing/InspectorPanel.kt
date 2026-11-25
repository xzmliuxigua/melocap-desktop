package com.liverec.desktop.ui.editing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.clipOffsetOf
import com.liverec.desktop.editing.totalDurationMs
import com.liverec.desktop.ui.components.DesktopGhostButton
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import java.util.Locale

/**
 * 右栏属性：跟着选中片段变。
 *
 * 图片段的时长可以在这里改（1 秒..10 分钟）。改时长**不是**裁剪 ——
 * 图片没有「区间」，它就是一个持续的时长，所以这里改的是 `durationMillis`。
 */
@Composable
fun InspectorPanel(
    segments: List<ClipSegment>,
    selectedIndex: Int,
    materialLabel: String?,
    onJumpTo: () -> Unit,
    onDelete: () -> Unit,
    onStillDurationChange: (Long) -> Unit,
    onTextEditingChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val segment = segments.getOrNull(selectedIndex)

    Surface(
        color = EditorColors.Panel,
        shape = AppDimens.RadiusCard,
        modifier = modifier
            .fillMaxSize()
            .border(0.8.dp, EditorColors.Divider, AppDimens.RadiusCard),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "属性",
                color = EditorColors.TextPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            HorizontalDivider(color = EditorColors.Divider, thickness = 0.7.dp)

            if (segment == null) {
                EmptyState(segments)
            } else {
                SegmentDetails(
                    index = selectedIndex,
                    segment = segment,
                    offsetMs = clipOffsetOf(segments, selectedIndex),
                    materialLabel = materialLabel,
                    onJumpTo = onJumpTo,
                    onDelete = onDelete,
                    onStillDurationChange = onStillDurationChange,
                    onTextEditingChange = onTextEditingChange,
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
        text = "单击时间线上的片段即可查看与编辑它的参数。",
        color = EditorColors.TextSecondary,
        fontSize = 11.sp,
        lineHeight = 16.sp,
    )
}

@Composable
private fun SegmentDetails(
    index: Int,
    segment: ClipSegment,
    offsetMs: Long,
    materialLabel: String?,
    onJumpTo: () -> Unit,
    onDelete: () -> Unit,
    onStillDurationChange: (Long) -> Unit,
    onTextEditingChange: (Boolean) -> Unit,
) {
    InspectorCardGroup {
        InfoRow("片段", "第 ${index + 1} 段")
        InspectorHairline()
        InfoRow("类型", if (segment is ClipSegment.Still) "图片" else "视频")
        InspectorHairline()
        InfoRow("时长", String.format(Locale.ROOT, "%.2f 秒", segment.durationMillis / 1000.0))
        InspectorHairline()
        InfoRow("起点", timecode(offsetMs))
        if (segment is ClipSegment.Video) {
            InspectorHairline()
            InfoRow("素材区间", "${timecode(segment.inMillis)} → ${timecode(segment.outMillis)}")
        }
        if (!materialLabel.isNullOrBlank()) {
            InspectorHairline()
            InfoRow("素材", materialLabel)
        }
    }

    if (segment is ClipSegment.Still) {
        val currentSegment by rememberUpdatedState(segment)
        val currentOnStillDurationChange by rememberUpdatedState(onStillDurationChange)
        val currentOnTextEditingChange by rememberUpdatedState(onTextEditingChange)
        var text by remember(segment.id, segment.durationMillis) {
            mutableStateOf((segment.durationMillis / 1000).toString())
        }
        var wasFocused by remember(segment.id) { mutableStateOf(false) }

        fun commitStillDuration() {
            val latest = currentSegment
            val secs = text.toLongOrNull()
            if (secs != null) {
                val clampedMs = (secs * 1000L)
                    .coerceIn(ClipProject.MIN_STILL_MILLIS, ClipProject.MAX_STILL_MILLIS)
                text = (clampedMs / 1000L).toString()
                if (clampedMs != latest.durationMillis) {
                    currentOnStillDurationChange(clampedMs)
                }
            } else {
                text = (latest.durationMillis / 1000L).toString()
            }
        }

        DisposableEffect(segment.id) {
            onDispose { currentOnTextEditingChange(false) }
        }

        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.filter { ch -> ch.isDigit() } },
                label = { Text("显示时长（秒）", fontSize = 11.sp) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { commitStillDuration() }),
                modifier = Modifier.fillMaxWidth().onFocusChanged { state ->
                    val focused = state.isFocused
                    if (wasFocused && !focused) {
                        commitStillDuration()
                    }
                    wasFocused = focused
                    currentOnTextEditingChange(focused)
                },
            )
            Text(
                text = "范围 ${ClipProject.MIN_STILL_MILLIS / 1000} 秒 .. ${ClipProject.MAX_STILL_MILLIS / 1000 / 60} 分钟",
                color = EditorColors.TextSecondary,
                fontSize = 10.sp,
            )
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DesktopSecondaryButton(
            onClick = onJumpTo,
            contentPadding = PaddingValues(horizontal = 10.dp),
            modifier = Modifier.weight(1f).height(32.dp),
        ) {
            Text("跳到此段", fontSize = 11.5.sp, maxLines = 1)
        }
        DesktopGhostButton(
            onClick = onDelete,
            danger = true,
            contentPadding = PaddingValues(horizontal = 10.dp),
            modifier = Modifier.weight(1f).height(32.dp),
        ) {
            Text("删除这一段", fontSize = 11.5.sp, maxLines = 1)
        }
    }
}

@Composable
private fun InspectorCardGroup(content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(EditorColors.Raised.copy(alpha = 0.45f))
            .border(0.7.dp, EditorColors.Divider, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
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
        )
        Text(
            text = value,
            color = EditorColors.TextPrimary,
            fontSize = 11.5.sp,
            style = TabularNumberStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}
