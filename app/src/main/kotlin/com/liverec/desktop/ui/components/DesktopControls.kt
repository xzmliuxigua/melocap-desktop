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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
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
            selected -> AppleColors.Accent.copy(alpha = 0.14f)
            hovered && enabled -> AppleColors.SurfaceHover
            else -> AppleColors.CardBackground
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "pill_bg",
    )
    val border by animateColorAsState(
        targetValue = when {
            selected -> AppleColors.Accent.copy(alpha = 0.55f)
            hovered && enabled -> AppleColors.HairlineActive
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
            .clip(AppDimens.RadiusPill)
            .background(bg)
            .border(0.8.dp, border, AppDimens.RadiusPill)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 11.dp),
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
            // 滑动高亮底片
            Box(
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(effectiveSlotWidth)
                    .fillMaxHeight()
                    .clip(innerShape)
                    .background(AppleColors.CardBackground)
                    .border(0.8.dp, AppleColors.HairlineActive, innerShape),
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
            hovered && dropdownEnabled -> AppleColors.HairlineActive
            else -> AppleColors.HairlineBorder
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "dropdown_border",
    )
    val bgColor by animateColorAsState(
        targetValue = if (hovered && dropdownEnabled && !expanded) AppleColors.SurfaceHover else AppleColors.SurfaceElevated,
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

    val trackColor by animateColorAsState(
        targetValue = when {
            checked -> AppleColors.Accent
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
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    val bg by animateColorAsState(
        targetValue = when {
            !enabled -> AppleColors.CardBackground.copy(alpha = 0.55f)
            hovered && danger -> AppleColors.SystemRed.copy(alpha = 0.12f)
            hovered -> AppleColors.SurfaceHover
            else -> AppleColors.CardBackground
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "sec_btn_bg",
    )
    val border by animateColorAsState(
        targetValue = when {
            !enabled -> AppleColors.HairlineBorder.copy(alpha = 0.55f)
            hovered && danger -> AppleColors.SystemRed.copy(alpha = 0.65f)
            danger -> AppleColors.SystemRed.copy(alpha = 0.42f)
            hovered -> AppleColors.HairlineActive
            else -> AppleColors.HairlineBorder
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "sec_btn_border",
    )
    val contentColor = when {
        !enabled -> AppleColors.LabelTertiary
        danger -> AppleColors.SystemRed
        else -> AppleColors.LabelPrimary
    }

    Row(
        modifier = modifier
            .height(32.dp)
            .desktopPressScale(interaction, enabled = enabled, targetScale = 0.97f)
            .clip(AppDimens.RadiusControl)
            .background(bg)
            .border(0.8.dp, border, AppDimens.RadiusControl)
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
                    fontWeight = FontWeight.Normal,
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
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(AppDimens.RadiusCard)
            .background(AppleColors.CardBackground)
            .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard)
            .padding(vertical = 44.dp, horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(AppleColors.Accent.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = AppleColors.Accent,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppleColors.LabelPrimary,
            )
            Text(
                text = subtitle,
                fontSize = 12.5.sp,
                color = AppleColors.LabelSecondary,
            )
            if (action != null) {
                Spacer(modifier = Modifier.height(6.dp))
                action()
            }
        }
    }
}
