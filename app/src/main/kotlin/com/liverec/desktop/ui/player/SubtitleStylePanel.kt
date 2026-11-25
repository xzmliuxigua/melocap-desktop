package com.liverec.desktop.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.SubtitleAlign
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.translate.formatStyleSummary
import com.liverec.desktop.translate.stepFontSize
import com.liverec.desktop.translate.stepPosY
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.TabularNumberStyle

private val SUBTITLE_COLOR_SWATCHES = listOf(
    0xFFFFFFFFL to "纯白",
    0xFFFFEAA7L to "鹅黄",
    0xFF55EFC4L to "青绿",
    0xFF74B9FFL to "天蓝",
    0xFFFF7675L to "暖粉",
)

private val SUBTITLE_Y_PRESETS = listOf(
    88 to "贴底 88%",
    80 to "下沿 80%",
    68 to "避控 68%",
    50 to "居中 50%",
    12 to "顶部 12%",
)

/**
 * 字幕样式自由精细调节侧边浮层面板（不占焦点、不遮挡左侧视频与可拖拽字幕）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubtitleStylePanel(
    style: SubtitleStyleConfig,
    onChange: (SubtitleStyleConfig) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val clean = style.sanitized()
    Column(
        modifier = modifier
            .width(340.dp)
            .fillMaxHeight()
            .background(EditorColors.Panel.copy(alpha = 0.96f))
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
            ) { /* 防止点击穿透到播放器画面触发暂停 */ }
            .padding(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("字幕样式微调", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onCancel) {
                    Text("取消", color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
                }
                Button(
                    onClick = onSave,
                    colors = ButtonDefaults.buttonColors(containerColor = EditorColors.Accent),
                ) {
                    Text("保存", color = Color(0xFF08170C), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        Text(
            text = "可直接用鼠标拖动视频画面中的字幕框，保存后在播放器与硬压制导出同时生效",
            color = EditorColors.Accent.copy(alpha = 0.9f),
            fontSize = 10.sp,
            lineHeight = 14.sp,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = formatStyleSummary(clean),
            color = Color.White.copy(alpha = 0.65f),
            style = TabularNumberStyle,
            fontSize = 11.sp,
        )

        Spacer(Modifier.height(10.dp))
        HorizontalDivider(color = Color.White.copy(alpha = 0.1f))

        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. 垂直位置 Y 轴
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("垂直位置 (Y轴)", color = Color.White.copy(alpha = 0.8f), fontSize = 11.sp)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SmallStepChip("-1%") { onChange(clean.copy(posYPercent = stepPosY(clean.posYPercent, -1))) }
                        Text("${clean.posYPercent}%", color = EditorColors.Accent, style = TabularNumberStyle, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        SmallStepChip("+1%") { onChange(clean.copy(posYPercent = stepPosY(clean.posYPercent, 1))) }
                    }
                }
                Slider(
                    value = clean.posYPercent.toFloat(),
                    onValueChange = { onChange(clean.copy(posYPercent = it.toInt())) },
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(thumbColor = EditorColors.Accent, activeTrackColor = EditorColors.Accent),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SUBTITLE_Y_PRESETS.forEach { (presetY, label) ->
                        val selected = clean.posYPercent == presetY
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) EditorColors.Accent.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.08f))
                                .clickable { onChange(clean.copy(posYPercent = presetY)) }
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                        ) {
                            Text(label, fontSize = 10.sp, color = if (selected) EditorColors.TextPrimary else Color.White.copy(alpha = 0.72f))
                        }
                    }
                }
            }

            // 2. 水平位置与对齐
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val baseX = clean.posXPercent ?: when (clean.alignMode) {
                    SubtitleAlign.LEFT -> 12f
                    SubtitleAlign.CENTER -> 50f
                    SubtitleAlign.RIGHT -> 88f
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("水平位置 / 对齐", color = Color.White.copy(alpha = 0.8f), fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SmallStepChip("← 左移") { onChange(clean.copy(posXPercent = (baseX - 2f).coerceIn(0f, 100f))) }
                        SmallStepChip("右移 →") { onChange(clean.copy(posXPercent = (baseX + 2f).coerceIn(0f, 100f))) }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SubtitleAlign.entries.forEach { align ->
                        val selected = clean.posXPercent == null && clean.alignMode == align
                        val label = when (align) {
                            SubtitleAlign.LEFT -> "靠左"
                            SubtitleAlign.CENTER -> "居中"
                            SubtitleAlign.RIGHT -> "靠右"
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) EditorColors.Accent.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.08f))
                                .clickable { onChange(clean.copy(alignMode = align, posXPercent = null)) }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(label, fontSize = 11.sp, color = if (selected) EditorColors.TextPrimary else Color.White.copy(alpha = 0.75f))
                        }
                    }
                }
            }

            // 3. 字号
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("字号大小", color = Color.White.copy(alpha = 0.8f), fontSize = 11.sp)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SmallStepChip("-1") { onChange(clean.copy(fontSizeSp = stepFontSize(clean.fontSizeSp, -1))) }
                        Text("${clean.fontSizeSp} sp", color = EditorColors.Accent, style = TabularNumberStyle, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        SmallStepChip("+1") { onChange(clean.copy(fontSizeSp = stepFontSize(clean.fontSizeSp, 1))) }
                    }
                }
                Slider(
                    value = clean.fontSizeSp.toFloat(),
                    onValueChange = { onChange(clean.copy(fontSizeSp = it.toInt())) },
                    valueRange = 12f..28f,
                    colors = SliderDefaults.colors(thumbColor = EditorColors.Accent, activeTrackColor = EditorColors.Accent),
                )
            }

            // 4. 文字颜色
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("原文颜色（译文固定琥珀金）", color = Color.White.copy(alpha = 0.8f), fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SUBTITLE_COLOR_SWATCHES.forEach { (colorLong, _) ->
                        val selected = clean.textColorArgb == colorLong
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(Color(colorLong))
                                .border(if (selected) 2.5.dp else 1.dp, if (selected) EditorColors.Accent else Color.White.copy(alpha = 0.35f), CircleShape)
                                .clickable { onChange(clean.copy(textColorArgb = colorLong)) },
                        )
                    }
                }
            }

            // 5. 底色透明度
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("背景底色不透明度", color = Color.White.copy(alpha = 0.8f), fontSize = 11.sp)
                    Text("${clean.bgOpacityPercent}%", color = EditorColors.Accent, style = TabularNumberStyle, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = clean.bgOpacityPercent.toFloat(),
                    onValueChange = { onChange(clean.copy(bgOpacityPercent = it.toInt())) },
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(thumbColor = EditorColors.Accent, activeTrackColor = EditorColors.Accent),
                )
            }

            // 6. 阴影开关 & 重置
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("文字阴影 / 描边", color = Color.White.copy(alpha = 0.85f), fontSize = 11.sp)
                    Text("浅色画面依然保持清晰边缘", color = Color.White.copy(alpha = 0.48f), fontSize = 10.sp)
                }
                Switch(
                    checked = clean.hasShadow,
                    onCheckedChange = { onChange(clean.copy(hasShadow = it)) },
                )
            }

            OutlinedButton(
                onClick = { onChange(SubtitleStyleConfig()) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("恢复默认样式", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun SmallStepChip(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color.White.copy(alpha = 0.1f))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(label, color = Color.White.copy(alpha = 0.88f), fontSize = 10.sp)
    }
}
