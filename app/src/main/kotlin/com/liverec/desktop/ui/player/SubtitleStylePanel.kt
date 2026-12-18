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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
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
import androidx.compose.ui.text.style.TextOverflow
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
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.DarkAppColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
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

@Immutable
private data class SubtitleFieldPalette(
    val panelBg: Color,
    val panelBorder: Color,
    val accent: Color,
    val accentSoft: Color,
    val chipSelectedBorder: Color,
    val chipBg: Color,
    val chipHover: Color,
    val chipBorder: Color,
    val chipText: Color,
    val sliderInactive: Color,
    val textPrimary: Color,
    val textSecondary: Color,
)

@Composable
private fun resolveSubtitleFieldPalette(useEditorPalette: Boolean): SubtitleFieldPalette {
    if (!useEditorPalette) {
        val scheme = MaterialTheme.colorScheme
        return remember(scheme) {
            SubtitleFieldPalette(
                panelBg = scheme.surface,
                panelBorder = scheme.outline,
                accent = scheme.primary,
                accentSoft = scheme.primary.copy(alpha = 0.12f),
                chipSelectedBorder = scheme.primary.copy(alpha = 0.55f),
                chipBg = scheme.surfaceVariant,
                chipHover = scheme.surfaceVariant,
                chipBorder = scheme.outline,
                chipText = scheme.onSurface,
                sliderInactive = scheme.surfaceVariant,
                textPrimary = scheme.onSurface,
                textSecondary = scheme.onSurfaceVariant,
            )
        }
    }
    val isDark = EditorColors.isDark
    val lightAccent = EditorColors.Accent
    val lightAccentSoft = EditorColors.AccentSoft
    return remember(isDark, lightAccent, lightAccentSoft) {
        if (isDark) {
            SubtitleFieldPalette(
                panelBg = Color(0xFF0F1219),
                panelBorder = Color(0xFF30394C),
                accent = Color(0xFF56E38B),
                accentSoft = Color(0xFF153825),
                chipSelectedBorder = Color(0xFF3FD97A).copy(alpha = 0.72f),
                chipBg = Color(0xFF252C3C),
                chipHover = Color(0xFF2F384C),
                chipBorder = Color(0xFF3B455C),
                chipText = Color(0xFFF2F5FB),
                sliderInactive = Color(0xFF2E3648),
                textPrimary = Color(0xFFF7F9FC),
                textSecondary = Color(0xFFC2CAD8),
            )
        } else {
            SubtitleFieldPalette(
                panelBg = Color(0xFFFFFFFF),
                panelBorder = Color(0xFFC9D2E0),
                accent = lightAccent,
                accentSoft = lightAccentSoft,
                chipSelectedBorder = lightAccent.copy(alpha = 0.55f),
                chipBg = Color(0xFFEBF0F7),
                chipHover = Color(0xFFDFE7F2),
                chipBorder = Color(0xFFC4CEDE),
                chipText = Color(0xFF141A24),
                sliderInactive = Color(0xFFD7DFEB),
                textPrimary = Color(0xFF111620),
                textSecondary = Color(0xFF475266),
            )
        }
    }
}

/**
 * 字幕样式自由精细调节侧边浮层面板（不占焦点、不遮挡左侧视频与可拖拽字幕）。
 * 配色跟随深/浅双主题高对比调色板，在播放器暗色视频层保持暗色高对比。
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
    val language = LocalAppLanguage.current
    val clean = style.sanitized()
    val isDark = EditorColors.isDark
    val palette = resolveSubtitleFieldPalette(useEditorPalette = true)
    val panelShape = RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp)

    CompositionLocalProvider(
        LocalAppColors provides if (isDark) DarkAppColors else LightAppColors,
        LocalContentColor provides palette.textPrimary,
    ) {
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
                .background(palette.panelBg)
                .border(0.9.dp, palette.panelBorder, panelShape)
                .pointerInput(Unit) { detectTapGestures { /* 防止点击穿透到底层画面触发暂停 */ } }
                .padding(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = tr("字幕样式微调"),
                    fontFamily = DesktopFontFamily,
                    color = palette.textPrimary,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DesktopGhostButton(
                        onClick = onCancel,
                        modifier = Modifier.height(32.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                    ) {
                        Text(tr("取消"), fontSize = 12.5.sp)
                    }
                    DesktopPrimaryButton(
                        onClick = onSave,
                        modifier = Modifier.height(32.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) {
                        Text(tr("保存"), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            Text(
                text = tr("可直接用鼠标拖动视频画面中的字幕框，保存后在播放器与硬压制导出同时生效"),
                fontFamily = DesktopFontFamily,
                color = palette.accent,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = formatStyleSummary(clean, language),
                color = palette.textSecondary,
                style = TabularNumberStyle,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
            )

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = palette.panelBorder, thickness = 0.8.dp)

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
                    Text(tr("恢复默认样式"), fontSize = 12.5.sp)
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
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SubtitlePositionFields(
            style = style,
            onChange = onChange,
            useEditorPalette = useEditorPalette,
        )
        SubtitleAppearanceFields(
            style = style,
            onChange = onChange,
            useEditorPalette = useEditorPalette,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubtitlePositionFields(
    style: SubtitleStyleConfig,
    onChange: (SubtitleStyleConfig) -> Unit,
    useEditorPalette: Boolean = false,
) {
    val language = LocalAppLanguage.current
    val clean = style.sanitized()
    val palette = resolveSubtitleFieldPalette(useEditorPalette)
    val sliderColors = SliderDefaults.colors(
        thumbColor = palette.accent,
        activeTrackColor = palette.accent,
        inactiveTrackColor = palette.sliderInactive,
    )

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // 1. 垂直位置 Y 轴
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = tr("垂直位置 (Y轴)"),
                    fontFamily = DesktopFontFamily,
                    color = palette.textPrimary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallStepChip("-1%", palette.chipHover, palette.chipBg, palette.chipBorder, palette.chipText) {
                        onChange(clean.copy(posYPercent = stepPosY(clean.posYPercent, -1)))
                    }
                    Text(
                        "${clean.posYPercent}%",
                        color = palette.accent,
                        style = TabularNumberStyle,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    SmallStepChip("+1%", palette.chipHover, palette.chipBg, palette.chipBorder, palette.chipText) {
                        onChange(clean.copy(posYPercent = stepPosY(clean.posYPercent, 1)))
                    }
                }
            }
            Slider(
                value = clean.posYPercent.toFloat(),
                onValueChange = { onChange(clean.copy(posYPercent = it.toInt())) },
                valueRange = 0f..100f,
                colors = sliderColors,
                modifier = Modifier.height(28.dp),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SUBTITLE_Y_PRESETS.forEach { (presetY, label) ->
                    val selected = clean.posYPercent == presetY
                    StyleOptionChip(
                        label = tr(label),
                        selected = selected,
                        onClick = { onChange(clean.copy(posYPercent = presetY)) },
                        accent = palette.accent,
                        accentSoft = palette.accentSoft,
                        selectedBorder = palette.chipSelectedBorder,
                        hover = palette.chipHover,
                        raised = palette.chipBg,
                        divider = palette.chipBorder,
                        textPrimary = palette.chipText,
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
                Text(
                    text = tr("水平对齐"),
                    fontFamily = DesktopFontFamily,
                    color = palette.textPrimary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallStepChip(tr("← 左移"), palette.chipHover, palette.chipBg, palette.chipBorder, palette.chipText) {
                        onChange(clean.copy(posXPercent = (baseX - 2f).coerceIn(0f, 100f)))
                    }
                    SmallStepChip(tr("右移 →"), palette.chipHover, palette.chipBg, palette.chipBorder, palette.chipText) {
                        onChange(clean.copy(posXPercent = (baseX + 2f).coerceIn(0f, 100f)))
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SubtitleAlign.entries.forEach { align ->
                    val selected = clean.posXPercent == null && clean.alignMode == align
                    val label = when (align) {
                        SubtitleAlign.LEFT -> tr("靠左")
                        SubtitleAlign.CENTER -> tr("居中")
                        SubtitleAlign.RIGHT -> tr("靠右")
                    }
                    StyleOptionChip(
                        label = label,
                        selected = selected,
                        onClick = { onChange(clean.copy(alignMode = align, posXPercent = null)) },
                        modifier = Modifier.weight(1f),
                        centered = true,
                        accent = palette.accent,
                        accentSoft = palette.accentSoft,
                        selectedBorder = palette.chipSelectedBorder,
                        hover = palette.chipHover,
                        raised = palette.chipBg,
                        divider = palette.chipBorder,
                        textPrimary = palette.chipText,
                    )
                }
            }
        }
    }
}

@Composable
fun SubtitleAppearanceFields(
    style: SubtitleStyleConfig,
    onChange: (SubtitleStyleConfig) -> Unit,
    useEditorPalette: Boolean = false,
) {
    val language = LocalAppLanguage.current
    val clean = style.sanitized()
    val palette = resolveSubtitleFieldPalette(useEditorPalette)
    val sliderColors = SliderDefaults.colors(
        thumbColor = palette.accent,
        activeTrackColor = palette.accent,
        inactiveTrackColor = palette.sliderInactive,
    )

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // 3. 字号
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = tr("字号大小"),
                    fontFamily = DesktopFontFamily,
                    color = palette.textPrimary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallStepChip("-1", palette.chipHover, palette.chipBg, palette.chipBorder, palette.chipText) {
                        onChange(clean.copy(fontSizeSp = stepFontSize(clean.fontSizeSp, -1)))
                    }
                    Text(
                        "${clean.fontSizeSp} sp",
                        color = palette.accent,
                        style = TabularNumberStyle,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    SmallStepChip("+1", palette.chipHover, palette.chipBg, palette.chipBorder, palette.chipText) {
                        onChange(clean.copy(fontSizeSp = stepFontSize(clean.fontSizeSp, 1)))
                    }
                }
            }
            Slider(
                value = clean.fontSizeSp.toFloat(),
                onValueChange = { onChange(clean.copy(fontSizeSp = it.toInt())) },
                valueRange = 12f..28f,
                colors = sliderColors,
                modifier = Modifier.height(28.dp),
            )
        }

        // 4. 文字颜色
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = tr("原文颜色（译文固定琥珀金）"),
                fontFamily = DesktopFontFamily,
                color = palette.textPrimary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SUBTITLE_COLOR_SWATCHES.forEach { (colorLong, swatchName) ->
                    val selected = clean.textColorArgb == colorLong
                    AppTooltip(tr(swatchName)) {
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(Color(colorLong))
                                .border(
                                    width = if (selected) 2.5.dp else 1.dp,
                                    color = if (selected) palette.accent else palette.chipBorder,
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
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = tr("背景底色深浅"),
                    fontFamily = DesktopFontFamily,
                    color = palette.textPrimary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    "${clean.bgOpacityPercent}%",
                    color = palette.accent,
                    style = TabularNumberStyle,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Slider(
                value = clean.bgOpacityPercent.toFloat(),
                onValueChange = { onChange(clean.copy(bgOpacityPercent = it.toInt())) },
                valueRange = 0f..100f,
                colors = sliderColors,
                modifier = Modifier.height(28.dp),
            )
        }

        // 6. 阴影开关
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = tr("文字阴影 / 描边"),
                    fontFamily = DesktopFontFamily,
                    color = palette.textPrimary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = tr("浅色画面依然保持清晰边缘"),
                    fontFamily = DesktopFontFamily,
                    color = palette.textSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                )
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
    selectedBorder: Color,
    hover: Color,
    raised: Color,
    divider: Color,
    textPrimary: Color,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg = when {
        selected -> accentSoft
        hovered -> hover
        else -> raised
    }
    val border = if (selected) selectedBorder else divider
    val ink = if (selected) accent else textPrimary
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .heightIn(min = 30.dp)
            .clip(shape)
            .background(bg)
            .border(0.8.dp, border, shape)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = ink,
            style = TabularNumberStyle,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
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
    val shape = RoundedCornerShape(7.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (hovered) hover else raised)
            .border(0.8.dp, divider, shape)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 9.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = textPrimary,
            fontSize = 11.5.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.Medium,
            style = TabularNumberStyle,
            maxLines = 1,
            softWrap = false,
        )
    }
}
