package com.liverec.desktop.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors

/**
 * 桌面端轻量筛选胶囊（替代直角感偏重的 Material 3 FilterChip）。
 * 无水波纹、带 Hover 着色、弹簧微缩与清晰选中态描边。
 */
@Composable
fun DesktopFilterPill(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    leadingColor: Color? = null,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    val bg by animateColorAsState(
        targetValue = when {
            selected -> AppleColors.AccentSoft
            hovered && enabled -> if (AppleColors.isDark) Color(0xFF22242E) else Color(0xFFF7F8FB)
            else -> AppleColors.CardBackground
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "pill_bg",
    )
    val border by animateColorAsState(
        targetValue = when {
            selected -> AppleColors.Accent.copy(alpha = 0.35f)
            hovered && enabled -> AppleColors.HairlineBorderLight
            else -> AppleColors.HairlineBorder
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "pill_border",
    )
    val textColor by animateColorAsState(
        targetValue = when {
            !enabled -> AppleColors.LabelTertiary
            selected -> AppleColors.Accent
            hovered -> AppleColors.LabelPrimary
            else -> AppleColors.LabelSecondary
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "pill_text",
    )

    Row(
        modifier = modifier
            .height(30.dp)
            .desktopPressScale(interaction, enabled = enabled, targetScale = 0.96f)
            .clip(CircleShape)
            .background(bg)
            .border(0.6.dp, border, CircleShape)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = leadingColor ?: textColor,
                modifier = Modifier.size(13.dp),
            )
        }
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = textColor,
            maxLines = 1,
        )
    }
}

/**
 * 带滑动胶囊指示器的桌面分段控件。
 * 通过 `animateDpAsState(AppMotion.ControlSpring)` 平滑滑移高亮底块。
 */
@Composable
fun <T> DesktopSegmentedControl(
    options: List<T>,
    selected: T,
    labelFor: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    slotWidth: Dp = 64.dp,
    fillWidth: Boolean = false,
    iconFor: ((T) -> ImageVector)? = null,
) {
    if (options.isEmpty()) return

    val innerPadding = 3.dp
    val naturalWidth = slotWidth * options.size + innerPadding * 2

    BoxWithConstraints(
        modifier = modifier
            .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier.width(naturalWidth))
            .height(34.dp)
            .clip(AppDimens.RadiusControl)
            .background(AppleColors.SurfaceElevated)
            .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusControl)
            .padding(innerPadding),
    ) {
        val effectiveSlotWidth = if (constraints.hasBoundedWidth) {
            maxWidth / options.size
        } else {
            slotWidth
        }
        val selectedIndex = resolveSegmentedIndex(options.size, options.indexOf(selected))
        val indicatorOffset by animateDpAsState(
            targetValue = effectiveSlotWidth * selectedIndex,
            animationSpec = AppMotion.ControlSpring,
            label = "segmented_indicator",
        )

        val innerShape = RoundedCornerShape(6.dp)
        Box(modifier = Modifier.fillMaxSize()) {
            // 滑动高亮底片（Apple 分段滑块风格）
            Box(
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(effectiveSlotWidth)
                    .fillMaxHeight()
                    .clip(innerShape)
                    .background(AppleColors.CardBackground)
                    .border(0.6.dp, AppleColors.HairlineBorder, innerShape),
            )

            Row(modifier = Modifier.fillMaxSize()) {
                options.forEachIndexed { idx, item ->
                    val isSelected = idx == selectedIndex
                    val interaction = remember(item) { MutableInteractionSource() }
                    val hovered by interaction.collectIsHoveredAsState()
                    val textColor by animateColorAsState(
                        targetValue = when {
                            isSelected -> AppleColors.LabelPrimary
                            hovered -> AppleColors.LabelPrimary.copy(alpha = 0.85f)
                            else -> AppleColors.LabelSecondary
                        },
                        animationSpec = tween(AppMotion.QuickDurationMs),
                        label = "seg_text_$idx",
                    )

                    Row(
                        modifier = Modifier
                            .width(effectiveSlotWidth)
                            .fillMaxHeight()
                            .clip(innerShape)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(
                                interactionSource = interaction,
                                indication = null,
                                role = Role.Tab,
                                onClick = { onSelect(item) },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        if (iconFor != null) {
                            Icon(
                                imageVector = iconFor(item),
                                contentDescription = null,
                                tint = textColor,
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        Text(
                            text = labelFor(item),
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = textColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 紧凑桌面端下拉选择器（34.dp 高度，替代高度突兀的 56.dp OutlinedTextField）。
 */
@Composable
fun <T> DesktopDropdown(
    options: List<T>,
    selected: T,
    labelFor: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    menuMaxHeight: Dp = 280.dp,
) {
    val dropdownEnabled = canOpenDropdown(options, enabled)
    var expanded by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(dropdownEnabled) {
        if (!dropdownEnabled) expanded = false
    }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    val borderColor by animateColorAsState(
        targetValue = when {
            expanded -> AppleColors.Accent
            hovered && dropdownEnabled -> AppleColors.HairlineBorderLight
            else -> AppleColors.HairlineBorder
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "dropdown_border",
    )
    val bgColor by animateColorAsState(
        targetValue = if (hovered && dropdownEnabled && !expanded) {
            if (AppleColors.isDark) Color(0xFF21232C) else Color(0xFFFAFBFD)
        } else {
            AppleColors.CardBackground
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "dropdown_bg",
    )
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = AppMotion.PressSpring,
        label = "dropdown_chevron",
    )

    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .desktopPressScale(interaction, enabled = dropdownEnabled, targetScale = 0.985f)
                .clip(AppDimens.RadiusControl)
                .background(bgColor)
                .border(0.9.dp, borderColor, AppDimens.RadiusControl)
                .pointerHoverIcon(if (dropdownEnabled) PointerIcon.Hand else PointerIcon.Default)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = dropdownEnabled,
                    onClick = {
                        expanded = !expanded
                    },
                )
                .padding(horizontal = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = labelFor(selected),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (dropdownEnabled) AppleColors.LabelPrimary else AppleColors.LabelTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(end = 6.dp),
            )
            Icon(
                imageVector = Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                tint = if (expanded) AppleColors.Accent else AppleColors.LabelSecondary,
                modifier = Modifier.size(16.dp).rotate(chevronRotation),
            )
        }

        DropdownMenu(
            expanded = expanded && dropdownEnabled,
            onDismissRequest = { expanded = false },
            containerColor = AppleColors.CardBackground,
            modifier = Modifier
                .background(AppleColors.CardBackground)
                .heightIn(max = menuMaxHeight),
        ) {
            options.forEach { option ->
                val isCurrent = option == selected
                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = labelFor(option),
                                fontSize = 12.5.sp,
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isCurrent) AppleColors.Accent else AppleColors.LabelPrimary,
                            )
                            if (isCurrent) {
                                Spacer(modifier = Modifier.width(12.dp))
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = AppleColors.Accent,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

/**
 * macOS / Fluent 风格桌面紧凑拨动开关（38.dp × 22.dp，弹簧拇指平滑位移）。
 */
@Composable
fun DesktopSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    val dark = AppleColors.isDark
    val trackColor by animateColorAsState(
        targetValue = when {
            checked -> if (dark) Color(0xFF34C759) else Color(0xFF2E9440)
            hovered && enabled -> AppleColors.HairlineActive
            else -> AppleColors.LabelTertiary.copy(alpha = 0.36f)
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "switch_track",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 16.dp else 0.dp,
        animationSpec = AppMotion.ControlSpring,
        label = "switch_thumb",
    )

    Box(
        modifier = modifier
            .width(38.dp)
            .height(22.dp)
            .alpha(if (enabled) 1f else 0.48f)
            .desktopPressScale(interaction, enabled = enabled, targetScale = 0.94f)
            .clip(CircleShape)
            .background(trackColor)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .toggleable(
                value = checked,
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(2.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(18.dp)
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}

/**
 * 统一桌面主操作按钮（32.dp 高度、平滑悬停态与 0.97x 即时按压微缩，无 Material 水波纹）。
 */
@Composable
fun DesktopPrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val dark = AppleColors.isDark
    val restingBg = AppleColors.Accent
    val hoveredBg = if (dark) Color(0xFF4AD96E) else Color(0xFF0E5A1C)
    val bg by animateColorAsState(
        targetValue = when {
            !enabled -> restingBg.copy(alpha = 0.45f)
            hovered -> hoveredBg
            else -> restingBg
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "primary_btn_bg",
    )
    val fg = (if (dark) Color(0xFF051C0B) else Color.White).let {
        if (enabled) it else it.copy(alpha = 0.72f)
    }
    Row(
        modifier = modifier
            .height(32.dp)
            .desktopPressScale(interaction, enabled = enabled, targetScale = 0.97f)
            .clip(AppDimens.RadiusControl)
            .background(bg)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) {
            ProvideTextStyle(
                value = TextStyle(
                    fontFamily = com.liverec.desktop.ui.theme.DesktopFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = fg,
                ),
            ) {
                content()
            }
        }
    }
}

/**
 * Apple 卡片材质容器：浅色模式补极轻顶部受光投影，深色模式保持纯粹色阶对比与发丝边。
 */
fun Modifier.appleCardSurface(
    shape: Shape = AppDimens.RadiusCard,
    elevated: Boolean = false,
): Modifier = composed {
    val dark = AppleColors.isDark
    val base = if (!dark) {
        this.shadow(
            elevation = if (elevated) 4.dp else 1.5.dp,
            shape = shape,
            ambientColor = Color.Black.copy(alpha = 0.05f),
            spotColor = Color.Black.copy(alpha = 0.08f),
        )
    } else {
        this
    }
    base
        .clip(shape)
        .background(AppleColors.CardBackground)
        .border(0.8.dp, AppleColors.HairlineBorder, shape)
}

/**
 * 统一桌面端描边次级按钮（32.dp 高度、悬停高亮与轻量按压微缩，无圆形水波纹）。
 */
@Composable
fun DesktopSecondaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    danger: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
    content: @Composable RowScope.() -> Unit,
) {
    DesktopActionButtonFrame(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        danger = danger,
        tonal = false,
        ghost = false,
        contentPadding = contentPadding,
        content = content,
    )
}

/**
 * 柔和填充按钮（无生硬外框，适用于行内情境主操作与次级重点动作）。
 */
@Composable
fun DesktopTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    danger: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = 11.dp, vertical = 0.dp),
    content: @Composable RowScope.() -> Unit,
) {
    DesktopActionButtonFrame(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        danger = danger,
        tonal = true,
        ghost = false,
        contentPadding = contentPadding,
        content = content,
    )
}

/**
 * 轻量幽灵按钮（常态全透明无边框，悬停显现柔和底片，大幅降低工具栏与行内视觉噪音）。
 */
@Composable
fun DesktopGhostButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    danger: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
    content: @Composable RowScope.() -> Unit,
) {
    DesktopActionButtonFrame(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        danger = danger,
        tonal = false,
        ghost = true,
        contentPadding = contentPadding,
        content = content,
    )
}

/**
 * 无闪烁纯透明通道悬停柔光：始终保持相同 RGB 仅对 alpha 做线性插值，
 * 彻底消除 Color.Transparent (#00000000) 向浅灰过渡时中间帧发黑闪一下的问题。
 */
@Composable
fun animateHoverWash(
    hovered: Boolean,
    tint: Color? = null,
    lightAlpha: Float = 0.042f,
    darkAlpha: Float = 0.065f,
    tintAlpha: Float = 0.09f,
): Color {
    val isDark = AppleColors.isDark
    val base = tint ?: if (isDark) Color.White else Color.Black
    val targetAlpha = when {
        !hovered -> 0f
        tint != null -> tintAlpha
        isDark -> darkAlpha
        else -> lightAlpha
    }
    val alpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "hover_wash_alpha",
    )
    return base.copy(alpha = alpha)
}

@Composable
private fun DesktopActionButtonFrame(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    danger: Boolean,
    tonal: Boolean,
    ghost: Boolean,
    contentPadding: PaddingValues,
    content: @Composable RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val isDark = AppleColors.isDark

    val tonalBase = when {
        danger -> AppleColors.SystemRed
        isDark -> Color.White
        else -> Color.Black
    }
    val tonalTargetAlpha = when {
        !enabled -> if (danger) 0.06f else if (isDark) 0.045f else 0.03f
        hovered && danger -> 0.18f
        danger -> 0.11f
        hovered && isDark -> 0.14f
        isDark -> 0.085f
        hovered -> 0.095f
        else -> 0.055f
    }
    val tonalAlpha by animateFloatAsState(
        targetValue = tonalTargetAlpha,
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "tonal_btn_alpha",
    )

    val restingSecondaryBg = AppleColors.CardBackground
    val hoveredSecondaryBg = if (isDark) {
        if (danger) Color(0xFF2B1C1E) else Color(0xFF232530)
    } else {
        if (danger) Color(0xFFFFF4F3) else Color(0xFFF6F7FA)
    }
    val secondaryBg by animateColorAsState(
        targetValue = when {
            !enabled -> restingSecondaryBg.copy(alpha = 0.5f)
            hovered -> hoveredSecondaryBg
            else -> restingSecondaryBg
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "secondary_btn_bg",
    )

    val bg = when {
        ghost -> Color.Transparent
        tonal -> tonalBase.copy(alpha = tonalAlpha)
        else -> secondaryBg
    }
    val borderColor by animateColorAsState(
        targetValue = when {
            !enabled -> AppleColors.HairlineBorder.copy(alpha = 0.5f)
            hovered && danger -> AppleColors.SystemRed.copy(alpha = 0.58f)
            danger -> AppleColors.SystemRed.copy(alpha = 0.36f)
            hovered -> AppleColors.HairlineBorderLight
            else -> AppleColors.HairlineBorder
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "action_btn_border",
    )
    val targetContentColor = when {
        !enabled -> AppleColors.LabelTertiary
        danger && ghost && hovered -> AppleColors.DangerText
        danger && ghost -> AppleColors.LabelSecondary
        danger -> AppleColors.DangerText
        ghost && !hovered -> AppleColors.LabelSecondary
        else -> AppleColors.LabelPrimary
    }
    val contentColor by animateColorAsState(
        targetValue = targetContentColor,
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "action_btn_fg",
    )

    val shape = AppDimens.RadiusControl
    Row(
        modifier = modifier
            .height(32.dp)
            .desktopPressScale(interaction, enabled = enabled, targetScale = 0.97f)
            .clip(shape)
            .background(bg)
            .then(if (ghost || tonal) Modifier else Modifier.border(0.8.dp, borderColor, shape))
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            ProvideTextStyle(
                value = TextStyle(
                    fontFamily = com.liverec.desktop.ui.theme.DesktopFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontWeight = if (tonal) FontWeight.Medium else FontWeight.Normal,
                    color = contentColor,
                ),
            ) {
                content()
            }
        }
    }
}

/**
 * 全站统一空状态引导卡片，保证监控/媒体库/剪辑/导出/转码页面视觉度量一致。
 */
@Composable
fun DesktopEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    DesktopStatePanel(
        state = DesktopContentState.Empty(icon, title, subtitle),
        modifier = modifier,
        action = action,
    )
}
