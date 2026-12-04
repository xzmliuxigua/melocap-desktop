package com.liverec.desktop.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.SubtitleAlign
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.translate.formatStyleSummary
import com.liverec.desktop.translate.stepFontSize
import com.liverec.desktop.translate.stepPosY
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.DesktopGhostButton
import com.liverec.desktop.ui.components.DesktopPrimaryButton
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.DesktopSwitch
import com.liverec.desktop.ui.theme.DarkAppColors
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.LightAppColors
import com.liverec.desktop.ui.theme.LocalAppColors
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
 * 配色完全走 [EditorColors]，在剪辑工作台跟随深/浅双主题，在播放器暗色视频层保持暗色高对比。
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
    val isDark = EditorColors.isDark
    val panelShape = RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp)
    val sliderColors = SliderDefaults.colors(
        thumbColor = EditorColors.Accent,
        activeTrackColor = EditorColors.Accent,
        inactiveTrackColor = EditorColors.Raised,
    )

    CompositionLocalProvider(LocalAppColors provides if (isDark) DarkAppColors else LightAppColors) {
        Column(
            modifier = modifier
                .width(332.dp)
                .fillMaxHeight()
                .shadow(
                    elevation = if (isDark) 18.dp else 12.dp,
                    shape = panelShape,
                    ambientColor = Color.Black.copy(alpha = if (isDark) 0.30f else 0.08f),
                    spotColor = Color.Black.copy(alpha = if (isDark) 0.42f else 0.14f),
                )
                .clip(panelShape)
                .background(EditorColors.OverlaySurface)
                .border(0.9.dp, EditorColors.Divider, panelShape)
                .pointerInput(Unit) { detectTapGestures { /* 防止点击穿透到底层画面触发暂停 */ } }
                .padding(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "字幕样式微调",
                    color = EditorColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DesktopGhostButton(
                        onClick = onCancel,
                        modifier = Modifier.height(30.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                    ) {
                        Text("取消", fontSize = 12.sp)
                    }
                    DesktopPrimaryButton(
                        onClick = onSave,
                        modifier = Modifier.height(30.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) {
                        Text("保存", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            Text(
                text = "可直接用鼠标拖动视频画面中的字幕框，保存后在播放器与硬压制导出同时生效",
                color = EditorColors.Accent,
                fontSize = 10.5.sp,
                lineHeight = 15.sp,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = formatStyleSummary(clean),
                color = EditorColors.TextSecondary,
                style = TabularNumberStyle,
                fontSize = 11.sp,
            )

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = EditorColors.Divider, thickness = 0.8.dp)

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SubtitleStyleEditorFields(
                    style = style,
                    onChange = onChange,
                    useEditorPalette = true,
                )

                DesktopSecondaryButton(
                    onClick = { onChange(SubtitleStyleConfig()) },
                    modifier = Modifier.fillMaxWidth().height(32.dp),
                ) {
                    Text("恢复默认样式", fontSize = 12.sp)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubtitleStyleEditorFields(
    style: SubtitleStyleConfig,
    onChange: (SubtitleStyleConfig) -> Unit,
    useEditorPalette: Boolean = false,
) {
    val clean = style.sanitized()
    val accent = if (useEditorPalette) EditorColors.Accent else MaterialTheme.colorScheme.primary
    val accentSoft = if (useEditorPalette) EditorColors.AccentSoft else MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
    val raised = if (useEditorPalette) EditorColors.Raised else MaterialTheme.colorScheme.surfaceVariant
    val hover = if (useEditorPalette) EditorColors.Hover else MaterialTheme.colorScheme.surfaceVariant
    val divider = if (useEditorPalette) EditorColors.Divider else MaterialTheme.colorScheme.outline
    val textPrimary = if (useEditorPalette) EditorColors.TextPrimary else MaterialTheme.colorScheme.onSurface
    val textSecondary = if (useEditorPalette) EditorColors.TextSecondary else MaterialTheme.colorScheme.onSurfaceVariant
    val sliderColors = SliderDefaults.colors(
        thumbColor = accent,
        activeTrackColor = accent,
        inactiveTrackColor = raised,
    )

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 1. 垂直位置 Y 轴
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("垂直位置 (Y轴)", color = textPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallStepChip("-1%", hover, raised, divider, textPrimary) {
                        onChange(clean.copy(posYPercent = stepPosY(clean.posYPercent, -1)))
                    }
                    Text(
                        "${clean.posYPercent}%",
                        color = accent,
                        style = TabularNumberStyle,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    SmallStepChip("+1%", hover, raised, divider, textPrimary) {
                        onChange(clean.copy(posYPercent = stepPosY(clean.posYPercent, 1)))
                    }
                }
            }
            Slider(
                value = clean.posYPercent.toFloat(),
                onValueChange = { onChange(clean.copy(posYPercent = it.toInt())) },
                valueRange = 0f..100f,
                colors = sliderColors,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SUBTITLE_Y_PRESETS.forEach { (presetY, label) ->
                    val selected = clean.posYPercent == presetY
                    StyleOptionChip(
                        label = label,
                        selected = selected,
                        onClick = { onChange(clean.copy(posYPercent = presetY)) },
                        accent = accent,
                        accentSoft = accentSoft,
                        hover = hover,
                        raised = raised,
                        divider = divider,
                        textSecondary = textSecondary,
                    )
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
                Text("水平位置 / 对齐", color = textPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallStepChip("← 左移", hover, raised, divider, textPrimary) {
                        onChange(clean.copy(posXPercent = (baseX - 2f).coerceIn(0f, 100f)))
                    }
                    SmallStepChip("右移 →", hover, raised, divider, textPrimary) {
                        onChange(clean.copy(posXPercent = (baseX + 2f).coerceIn(0f, 100f)))
                    }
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
                    StyleOptionChip(
                        label = label,
                        selected = selected,
                        onClick = { onChange(clean.copy(alignMode = align, posXPercent = null)) },
                        modifier = Modifier.weight(1f),
                        centered = true,
                        accent = accent,
                        accentSoft = accentSoft,
                        hover = hover,
                        raised = raised,
                        divider = divider,
                        textSecondary = textSecondary,
                    )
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
                Text("字号大小", color = textPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallStepChip("-1", hover, raised, divider, textPrimary) {
                        onChange(clean.copy(fontSizeSp = stepFontSize(clean.fontSizeSp, -1)))
                    }
                    Text(
                        "${clean.fontSizeSp} sp",
                        color = accent,
                        style = TabularNumberStyle,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    SmallStepChip("+1", hover, raised, divider, textPrimary) {
                        onChange(clean.copy(fontSizeSp = stepFontSize(clean.fontSizeSp, 1)))
                    }
                }
            }
            Slider(
                value = clean.fontSizeSp.toFloat(),
                onValueChange = { onChange(clean.copy(fontSizeSp = it.toInt())) },
                valueRange = 12f..28f,
                colors = sliderColors,
            )
        }

        // 4. 文字颜色
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("原文颜色（译文固定琥珀金）", color = textPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SUBTITLE_COLOR_SWATCHES.forEach { (colorLong, swatchName) ->
                    val selected = clean.textColorArgb == colorLong
                    AppTooltip(swatchName) {
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(Color(colorLong))
                                .border(
                                    width = if (selected) 2.5.dp else 1.dp,
                                    color = if (selected) accent else divider,
                                    shape = CircleShape,
                                )
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(role = Role.RadioButton) {
                                    onChange(clean.copy(textColorArgb = colorLong))
                                },
                        )
                    }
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
                Text("背景底色不透明度", color = textPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                Text(
                    "${clean.bgOpacityPercent}%",
                    color = accent,
                    style = TabularNumberStyle,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Slider(
                value = clean.bgOpacityPercent.toFloat(),
                onValueChange = { onChange(clean.copy(bgOpacityPercent = it.toInt())) },
                valueRange = 0f..100f,
                colors = sliderColors,
            )
        }

        // 6. 阴影开关
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("文字阴影 / 描边", color = textPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                Text("浅色画面依然保持清晰边缘", color = textSecondary, fontSize = 10.sp)
            }
            DesktopSwitch(
                checked = clean.hasShadow,
                onCheckedChange = { onChange(clean.copy(hasShadow = it)) },
            )
        }
    }
}

@Composable
private fun StyleOptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    centered: Boolean = false,
    accent: Color,
    accentSoft: Color,
    hover: Color,
    raised: Color,
    divider: Color,
    textSecondary: Color,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg = when {
        selected -> accentSoft
        hovered -> hover
        else -> raised
    }
    val border = if (selected) accent.copy(alpha = 0.55f) else divider
    val ink = if (selected) accent else textSecondary
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(0.8.dp, border, RoundedCornerShape(8.dp))
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 9.dp, vertical = 5.dp),
        contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart,
    ) {
        Text(
            text = label,
            fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = ink,
            style = TabularNumberStyle,
            maxLines = 1,
        )
    }
}

@Composable
private fun SmallStepChip(
    label: String,
    hover: Color,
    raised: Color,
    divider: Color,
    textPrimary: Color,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (hovered) hover else raised)
            .border(0.7.dp, divider, RoundedCornerShape(6.dp))
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(label, color = textPrimary, fontSize = 10.sp, style = TabularNumberStyle)
    }
}
