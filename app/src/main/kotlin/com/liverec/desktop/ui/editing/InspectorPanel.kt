package com.liverec.desktop.ui.editing

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.clipOffsetOf
import com.liverec.desktop.editing.totalDurationMs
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

    Surface(color = EditorColors.Panel, shape = AppDimens.RadiusCard, modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("属性", color = EditorColors.TextPrimary, fontSize = 13.sp)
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
    Text("未选中片段", color = EditorColors.TextSecondary, fontSize = 12.sp)
    InfoRow("段数", "${segments.size}")
    InfoRow("总时长", timecode(total))
    Text(
        "单击时间线上的片段查看它的参数。",
        color = EditorColors.TextSecondary,
        fontSize = 11.sp,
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
    InfoRow("片段", "第 ${index + 1} 段")
    InfoRow("类型", if (segment is ClipSegment.Still) "图片" else "视频")
    InfoRow("时长", String.format(Locale.ROOT, "%.2f 秒", segment.durationMillis / 1000.0))
    InfoRow("起点", timecode(offsetMs))
    if (materialLabel != null) {
        Text(
            text = materialLabel,
            color = EditorColors.TextSecondary,
            fontSize = 11.sp,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    if (segment is ClipSegment.Video) {
        InfoRow("素材区间", "${timecode(segment.inMillis)} → ${timecode(segment.outMillis)}")
    }

    if (segment is ClipSegment.Still) {
        var text by remember(segment.id, segment.durationMillis) {
            mutableStateOf((segment.durationMillis / 1000).toString())
        }
        var wasFocused by remember(segment.id) { mutableStateOf(false) }

        fun commitStillDuration() {
            val secs = text.toLongOrNull()
            if (secs != null) {
                val targetMs = secs * 1000L
                if (targetMs != segment.durationMillis) {
                    onStillDurationChange(targetMs)
                }
            } else {
                text = (segment.durationMillis / 1000).toString()
            }
        }

        DisposableEffect(segment.id) {
            onDispose { onTextEditingChange(false) }
        }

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
                onTextEditingChange(focused)
            },
        )
        Text(
            text = "范围 ${ClipProject.MIN_STILL_MILLIS / 1000} 秒 .. ${ClipProject.MAX_STILL_MILLIS / 1000 / 60} 分钟",
            color = EditorColors.TextSecondary,
            fontSize = 10.sp,
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ActionText("跳到此段", EditorColors.TextPrimary, onJumpTo)
        ActionText("删除这一段", EditorColors.Danger, onDelete)
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = EditorColors.TextSecondary, fontSize = 11.sp, modifier = Modifier.weight(1f))
        Text(
            text = value,
            color = EditorColors.TextPrimary,
            fontSize = 11.sp,
            style = TabularNumberStyle,
        )
    }
}

@Composable
private fun ActionText(label: String, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    Text(
        text = label,
        color = color,
        fontSize = 12.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(EditorColors.Raised)
            .pointerInput(label) { detectTapGestures { onClick() } }
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}
