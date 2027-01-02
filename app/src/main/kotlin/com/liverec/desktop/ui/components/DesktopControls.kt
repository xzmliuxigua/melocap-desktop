package com.liverec.desktop.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ContextMenuRepresentation
import androidx.compose.foundation.ContextMenuState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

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
    val focused by interaction.collectIsFocusedAsState()

    val bg by animateColorAsState(
        targetValue = if (selected) AppleColors.AccentSoft else AppleColors.CardBackground,
        animationSpec = AppMotion.quickTween(),
        label = "pill_bg",
    )
    val border by animateColorAsState(
        targetValue = when {
            selected -> AppleColors.Accent.copy(alpha = 0.38f)
            else -> AppleColors.HairlineBorder
        },
        animationSpec = AppMotion.quickTween(),
        label = "pill_border",
    )
    val textColor by animateColorAsState(
        targetValue = when {
            !enabled -> AppleColors.LabelTertiary
            selected -> AppleColors.Accent
            hovered -> AppleColors.LabelPrimary
            else -> AppleColors.LabelSecondary
        },
        animationSpec = AppMotion.quickTween(),
        label = "pill_text",
    )

    Row(
        modifier = modifier
            .height(32.dp)
            .desktopFluidScale(
                interaction,
                enabled = enabled,
                hoverScale = 1.045f,
                pressScale = 0.955f,
                dockScaleCap = 1.065f,
            )
            .clip(AppDimens.RadiusControl)
            .background(bg)
            .cursorRevealGlass(
                shape = AppDimens.RadiusControl,
                enabled = enabled,
                tintColor = if (selected) AppleColors.Accent else null,
                fillPeakAlpha = if (AppleColors.isDark) 0.12f else 0.068f,
                borderPeakAlpha = if (AppleColors.isDark) 0.56f else 0.42f,
                minRadiusDp = 44.dp,
                maxRadiusDp = 76.dp,
                radiusFactor = 0.58f,
            )
            .border(0.8.dp, border, AppDimens.RadiusControl)
            .keyboardFocusRing(focused, AppDimens.RadiusControl)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .semantics { this.selected = selected }
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp),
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
            style = TabularNumberStyle,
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
    enabled: Boolean = true,
    iconFor: ((T) -> ImageVector)? = null,
) {
    if (options.isEmpty()) return

    val innerPadding = 3.dp
    val naturalWidth = slotWidth * options.size + innerPadding * 2

    BoxWithConstraints(
        modifier = modifier
            .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier.width(naturalWidth))
            .height(34.dp)
            .alpha(if (enabled) 1f else 0.72f)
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
        val indicatorOffsetState = animateDpAsState(
            targetValue = effectiveSlotWidth * selectedIndex,
            animationSpec = AppMotion.ControlSpring,
            label = "segmented_indicator",
        )

        val innerShape = RoundedCornerShape(6.dp)
        Box(modifier = Modifier.fillMaxSize()) {
            // 滑动高亮底片（在布局位移 Lambda 内读取偏移，避免逐帧触发子树重组）
            Box(
                modifier = Modifier
                    .offset { IntOffset(indicatorOffsetState.value.roundToPx(), 0) }
                    .width(effectiveSlotWidth)
                    .fillMaxHeight()
                    .clip(innerShape)
                    .background(AppleColors.CardBackground)
                    .border(0.6.dp, AppleColors.HairlineBorder, innerShape),
            )

            DockScope(preset = DockPreset.TabStrip) { segDock ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .dockPointerTrack(segDock, enabled = enabled),
                ) {
                    options.forEachIndexed { idx, item ->
                        val isSelected = idx == selectedIndex
                        val interaction = remember(item) { MutableInteractionSource() }
                        val hovered by interaction.collectIsHoveredAsState()
                        val focused by interaction.collectIsFocusedAsState()
                        val textColor by animateColorAsState(
                            targetValue = when {
                                isSelected -> AppleColors.Accent
                                hovered -> AppleColors.LabelPrimary.copy(alpha = 0.85f)
                                else -> AppleColors.LabelSecondary
                            },
                            animationSpec = AppMotion.quickTween(),
                            label = "seg_text_$idx",
                        )

                        Row(
                            modifier = Modifier
                                .width(effectiveSlotWidth)
                                .fillMaxHeight()
                                .desktopFluidScale(
                                    interaction,
                                    enabled = enabled,
                                    hoverScale = 1.035f,
                                    pressScale = 0.965f,
                                    liftDp = 0.dp,
                                    dockScaleCap = 1.045f,
                                )
                                .clip(innerShape)
                                .cursorRevealGlass(
                                    shape = innerShape,
                                    enabled = enabled && !isSelected,
                                    fillPeakAlpha = if (AppleColors.isDark) 0.11f else 0.058f,
                                    borderPeakAlpha = if (AppleColors.isDark) 0.44f else 0.30f,
                                    minRadiusDp = 38.dp,
                                    maxRadiusDp = 64.dp,
                                )
                                .keyboardFocusRing(focused, innerShape)
                                .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
                                .semantics { this.selected = isSelected }
                                .clickable(
                                    interactionSource = interaction,
                                    indication = null,
                                    enabled = enabled,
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
}

private class IntHolder(var value: Int = 0)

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
    val focused by interaction.collectIsFocusedAsState()

    val borderColor by animateColorAsState(
        targetValue = when {
            expanded -> AppleColors.Accent
            else -> AppleColors.HairlineBorder
        },
        animationSpec = AppMotion.quickTween(),
        label = "dropdown_border",
    )
    val bgColor = AppleColors.CardBackground
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = AppMotion.PressSpring,
        label = "dropdown_chevron",
    )

    val latestTriggerWidthPx = remember { IntHolder(0) }
    var menuWidthPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val minMenuWidth = with(density) { menuWidthPx.toDp() }.coerceAtLeast(136.dp)

    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { coords ->
                    val width = coords.size.width
                    if (width > 0) {
                        latestTriggerWidthPx.value = width
                        if (expanded && menuWidthPx != width) {
                            menuWidthPx = width
                        }
                    }
                }
                .height(34.dp)
                .desktopFluidScale(
                    interaction,
                    enabled = dropdownEnabled,
                    hoverScale = 1.015f,
                    pressScale = 0.985f,
                    joinDock = false,
                )
                .clip(AppDimens.RadiusControl)
                .background(bgColor)
                .cursorRevealGlass(
                    shape = AppDimens.RadiusControl,
                    enabled = dropdownEnabled && !expanded,
                    fillPeakAlpha = if (AppleColors.isDark) 0.09f else 0.048f,
                    borderPeakAlpha = if (AppleColors.isDark) 0.50f else 0.36f,
                    minRadiusDp = 52.dp,
                    maxRadiusDp = 110.dp,
                    radiusFactor = 0.42f,
                )
                .keyboardFocusRing(focused, AppDimens.RadiusControl)
                .border(0.9.dp, borderColor, AppDimens.RadiusControl)
                .pointerHoverIcon(if (dropdownEnabled) PointerIcon.Hand else PointerIcon.Default)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = dropdownEnabled,
                    role = Role.Button,
                    onClick = {
                        val nextExpanded = !expanded
                        if (nextExpanded) {
                            menuWidthPx = latestTriggerWidthPx.value
                        }
                        expanded = nextExpanded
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

        val dark = AppleColors.isDark
        val menuShape = RoundedCornerShape(12.dp)
        val menuBg = AppleColors.PopoverSurface
        val menuBorder = if (dark) Color.White.copy(alpha = 0.13f) else AppleColors.HairlineBorderLight
        DropdownMenu(
            expanded = expanded && dropdownEnabled,
            onDismissRequest = { expanded = false },
            shape = menuShape,
            containerColor = menuBg,
            tonalElevation = 0.dp,
            shadowElevation = if (dark) 16.dp else 10.dp,
            border = BorderStroke(0.8.dp, menuBorder),
            modifier = Modifier
                .widthIn(min = minMenuWidth)
                .heightIn(max = menuMaxHeight),
        ) {
            options.forEach { option ->
                val isCurrent = option == selected
                val rowInteraction = remember(option) { MutableInteractionSource() }
                val rowShape = RoundedCornerShape(8.dp)
                DropdownMenuItem(
                    modifier = Modifier
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                        .clip(rowShape)
                        .background(if (isCurrent) AppleColors.AccentSoft.copy(alpha = 0.55f) else Color.Transparent)
                        .cursorRevealGlass(
                            shape = rowShape,
                            tintColor = if (isCurrent) AppleColors.Accent else null,
                            fillPeakAlpha = if (dark) 0.11f else 0.06f,
                            borderPeakAlpha = if (dark) 0.46f else 0.32f,
                            minRadiusDp = 46.dp,
                            maxRadiusDp = 92.dp,
                            radiusFactor = 0.42f,
                        )
                        .pointerHoverIcon(PointerIcon.Hand),
                    interactionSource = rowInteraction,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = labelFor(option),
                                fontFamily = DesktopFontFamily,
                                fontSize = 12.5.sp,
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isCurrent) AppleColors.Accent else AppleColors.LabelPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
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
    val focused by interaction.collectIsFocusedAsState()

    val accent = MaterialTheme.colorScheme.primary
    val trackColor by animateColorAsState(
        targetValue = when {
            checked -> accent
            hovered && enabled -> AppleColors.HairlineActive
            else -> AppleColors.LabelTertiary.copy(alpha = 0.36f)
        },
        animationSpec = AppMotion.quickTween(),
        label = "switch_track",
    )
    val thumbOffsetState = animateDpAsState(
        targetValue = if (checked) 16.dp else 0.dp,
        animationSpec = AppMotion.ControlSpring,
        label = "switch_thumb",
    )

    Box(
        modifier = modifier
            .width(38.dp)
            .height(22.dp)
            .alpha(if (enabled) 1f else 0.48f)
            .desktopFluidScale(
                interaction,
                enabled = enabled,
                hoverScale = 1.08f,
                pressScale = 0.92f,
                joinDock = false,
            )
            .clip(CircleShape)
            .background(trackColor)
            .keyboardFocusRing(focused, CircleShape)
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
                .offset { IntOffset(thumbOffsetState.value.roundToPx(), 0) }
                .size(18.dp)
                .shadow(1.5.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.14f), spotColor = Color.Black.copy(alpha = 0.22f))
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}

/**
 * 精密纤细桌面端滑块（替代触屏感过重的 Material 3 粗胖 Slider）：
 * - 4dp 圆角细轨道 + 13dp 精致悬浮圆钮（悬停/拖拽平滑放大至 15dp 并亮起主色微光环）
 * - 支持直接点击跳转、拖拽调节与离散 `steps` 吸附，暴露完整无障碍 `ProgressBarRangeInfo` 与 `setProgress`
 */
@Composable
fun DesktopSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    activeTrackColor: Color = AppleColors.Accent,
    inactiveTrackColor: Color = AppleColors.SurfaceElevated,
    thumbColor: Color = Color.White,
) {
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(1e-6f)
    val clamped = value.coerceIn(valueRange.start, valueRange.endInclusive)
    val fraction = ((clamped - valueRange.start) / span).coerceIn(0f, 1f)

    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }

    val latestOnChange by rememberUpdatedState(onValueChange)
    val latestOnFinished by rememberUpdatedState(onValueChangeFinished)
    val latestRange by rememberUpdatedState(valueRange)
    val latestSteps by rememberUpdatedState(steps)
    val latestEnabled by rememberUpdatedState(enabled)

    fun quantize(rawFraction: Float): Float {
        val f = rawFraction.coerceIn(0f, 1f)
        val snapped = if (latestSteps > 0) {
            val intervals = latestSteps + 1
            (f * intervals).roundToInt().toFloat() / intervals.toFloat()
        } else {
            f
        }
        val r = latestRange
        return (r.start + snapped * (r.endInclusive - r.start)).coerceIn(r.start, r.endInclusive)
    }

    val thumbRadiusDp by animateDpAsState(
        targetValue = when {
            !enabled -> 5.5.dp
            dragging -> 7.5.dp
            hovered -> 7.dp
            else -> 6.dp
        },
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 500f),
        label = "desktop_slider_thumb_r",
    )
    val ringAlpha by animateFloatAsState(
        targetValue = when {
            !enabled -> 0f
            dragging -> 0.30f
            hovered -> 0.16f
            else -> 0f
        },
        animationSpec = AppMotion.quickTween(),
        label = "desktop_slider_ring_a",
    )
    val isDark = AppleColors.isDark
    val effectiveActive = if (enabled) activeTrackColor else activeTrackColor.copy(alpha = 0.42f)
    val effectiveInactive = if (enabled) inactiveTrackColor else inactiveTrackColor.copy(alpha = 0.55f)
    val effectiveThumb = if (enabled) thumbColor else thumbColor.copy(alpha = 0.72f)
    val thumbBorder = if (dragging || hovered) {
        effectiveActive.copy(alpha = 0.85f)
    } else if (isDark) {
        Color.Black.copy(alpha = 0.28f)
    } else {
        Color(0xFF0F172A).copy(alpha = 0.22f)
    }

    Box(
        modifier = modifier
            .height(24.dp)
            .hoverable(interaction, enabled = enabled)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .semantics(mergeDescendants = true) {
                progressBarRangeInfo = ProgressBarRangeInfo(clamped, valueRange, steps)
                if (enabled) {
                    setProgress { targetValue ->
                        val next = quantize((targetValue - valueRange.start) / span)
                        if (next == clamped) {
                            false
                        } else {
                            latestOnChange(next)
                            latestOnFinished?.invoke()
                            true
                        }
                    }
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    val pad = 7.dp.toPx()
                    val usable = (size.width - pad * 2f).coerceAtLeast(1f)
                    val f = ((offset.x - pad) / usable).coerceIn(0f, 1f)
                    latestOnChange(quantize(f))
                    latestOnFinished?.invoke()
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        if (!latestEnabled) return@detectHorizontalDragGestures
                        dragging = true
                        val pad = 7.dp.toPx()
                        val usable = (size.width - pad * 2f).coerceAtLeast(1f)
                        latestOnChange(quantize((offset.x - pad) / usable))
                    },
                    onDragEnd = {
                        dragging = false
                        latestOnFinished?.invoke()
                    },
                    onDragCancel = {
                        dragging = false
                        latestOnFinished?.invoke()
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val pad = 7.dp.toPx()
                        val usable = (size.width - pad * 2f).coerceAtLeast(1f)
                        latestOnChange(quantize((change.position.x - pad) / usable))
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val pad = 7.dp.toPx().coerceAtMost(size.width * 0.25f)
            val usable = (size.width - pad * 2f).coerceAtLeast(1f)
            val cy = size.height * 0.5f
            val trackH = 4.dp.toPx()
            val trackRadius = CornerRadius(trackH * 0.5f, trackH * 0.5f)
            val thumbX = pad + usable * fraction
            val thumbR = thumbRadiusDp.toPx().coerceAtMost(size.height * 0.45f)

            // 底层轨道
            drawRoundRect(
                color = effectiveInactive,
                topLeft = Offset(pad, cy - trackH * 0.5f),
                size = Size(usable, trackH),
                cornerRadius = trackRadius,
            )
            // 已激活进度填充
            val activeW = (thumbX - pad).coerceAtLeast(0f)
            if (activeW > 0.5f) {
                drawRoundRect(
                    color = effectiveActive,
                    topLeft = Offset(pad, cy - trackH * 0.5f),
                    size = Size(activeW, trackH),
                    cornerRadius = trackRadius,
                )
            }
            // 悬停/拖拽外光环
            if (ringAlpha > 0.005f) {
                drawCircle(
                    color = effectiveActive.copy(alpha = ringAlpha),
                    radius = thumbR + 4.dp.toPx(),
                    center = Offset(thumbX, cy),
                )
            }
            // 拇指轻投影
            drawCircle(
                color = Color.Black.copy(alpha = if (isDark) 0.42f else 0.16f),
                radius = thumbR + 0.6.dp.toPx(),
                center = Offset(thumbX, cy + 1.dp.toPx()),
            )
            // 洁白拇指主体与细边
            drawCircle(
                color = effectiveThumb,
                radius = thumbR,
                center = Offset(thumbX, cy),
            )
            drawCircle(
                color = thumbBorder,
                radius = thumbR,
                center = Offset(thumbX, cy),
                style = Stroke(width = if (dragging) 1.5.dp.toPx() else 0.9.dp.toPx()),
            )
        }
    }
}

/**
 * 精致桌面复选框（18.dp 圆角方框，替代默认触屏大热区 Material 3 Checkbox）。
 */
@Composable
fun DesktopCheckbox(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(5.dp)
    val accent = AppleColors.Accent
    val bg by animateColorAsState(
        targetValue = when {
            checked && enabled -> accent
            checked -> accent.copy(alpha = 0.45f)
            hovered && enabled -> AppleColors.SurfaceHover
            else -> AppleColors.InputWell
        },
        animationSpec = AppMotion.quickTween(),
        label = "desktop_checkbox_bg",
    )
    val border by animateColorAsState(
        targetValue = when {
            checked -> Color.Transparent
            hovered && enabled -> AppleColors.HairlineBorderLight
            else -> AppleColors.HairlineBorderLight.copy(alpha = 0.85f)
        },
        animationSpec = AppMotion.quickTween(),
        label = "desktop_checkbox_border",
    )
    val checkTint = if (AppleColors.isDark) Color(0xFF042216) else Color.White

    Box(
        modifier = modifier
            .size(18.dp)
            .alpha(if (enabled) 1f else 0.48f)
            .desktopPressScale(interaction, enabled = enabled, targetScale = 0.92f)
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .keyboardFocusRing(focused, shape)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .toggleable(
                value = checked,
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                role = Role.Checkbox,
                onValueChange = onCheckedChange,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = checkTint,
                modifier = Modifier.size(13.dp),
            )
        }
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
    val focused by interaction.collectIsFocusedAsState()
    val dark = AppleColors.isDark
    val restingBg = AppleColors.Accent
    val hoveredBg = AppleColors.AccentHover
    val bg by animateColorAsState(
        targetValue = when {
            !enabled -> restingBg.copy(alpha = 0.45f)
            hovered -> hoveredBg
            else -> restingBg
        },
        animationSpec = AppMotion.quickTween(),
        label = "primary_btn_bg",
    )
    val fg = (if (dark) Color(0xFF051C0B) else Color.White).let {
        if (enabled) it else it.copy(alpha = 0.72f)
    }
    Row(
        modifier = modifier
            .height(32.dp)
            .desktopFluidScale(
                interaction,
                enabled = enabled,
                hoverScale = 1.04f,
                pressScale = 0.96f,
                dockScaleCap = 1.065f,
            )
            .clip(AppDimens.RadiusControl)
            .background(bg)
            .keyboardFocusRing(focused, AppDimens.RadiusControl, onAccent = true)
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
                    fontSize = 13.sp,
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

private data class SoftShadowStrokeLayer(
    val color: Color,
    val topLeft: Offset,
    val size: Size,
    val cornerRadius: CornerRadius,
    val stroke: Stroke,
    val complexPath: Path? = null,
)

private val AMBIENT_HALO_STOPS = floatArrayOf(0.92f, 0.74f, 0.56f, 0.38f, 0.22f, 0.08f)
private val CONTACT_HALO_STOPS = floatArrayOf(0.72f, 0.36f, 0.12f)

/**
 * 构建带顶部主光方向感的物理悬浮阴影羽化层（零内部填充重绘）：
 * 阴影顺重力向下坠落、左右自然收束、顶部几乎无多余外溢，呈真实悬空质感而非同心彩圈。
 */
private fun buildSoftShadowStrokeLayers(
    outline: Outline,
    canvasSize: Size,
    color: Color,
    blurPx: Float,
    offsetY: Float,
    stops: FloatArray,
    peakFactor: Float,
    spreadScale: Float,
): List<SoftShadowStrokeLayer> {
    if (color.alpha <= 0.001f || blurPx <= 0.05f || canvasSize.width <= 0.5f || canvasSize.height <= 0.5f) {
        return emptyList()
    }
    val peak = (color.alpha * peakFactor).coerceIn(0f, 0.86f)
    val maxSpread = blurPx * spreadScale
    val bandThickness = (maxSpread / stops.size.coerceAtLeast(1) * 1.55f).coerceAtLeast(1.2f)
    val result = ArrayList<SoftShadowStrokeLayer>(stops.size)

    val uniformRr = (outline as? Outline.Rounded)?.roundRect?.takeIf { rr ->
        rr.topLeftCornerRadius == rr.topRightCornerRadius &&
            rr.topLeftCornerRadius == rr.bottomRightCornerRadius &&
            rr.topLeftCornerRadius == rr.bottomLeftCornerRadius
    }
    val complexRr = (outline as? Outline.Rounded)?.roundRect?.takeIf { uniformRr == null }

    for (t in stops) {
        val inv = (1f - t).coerceIn(0f, 1f)
        // 平滑三次衰减，彻底消除外圈阶梯环带
        val alpha = (peak * inv * inv * (0.52f + 0.36f * inv)).coerceIn(0f, 0.80f)
        if (alpha <= 0.002f) continue

        val spreadX = maxSpread * t * 0.68f
        val spreadTop = maxSpread * t * 0.34f
        val spreadBottom = maxSpread * t * 0.90f
        val strokeWidth = (bandThickness * (0.90f + 0.50f * t)).coerceAtLeast(1.2f)
        val dy = offsetY * (0.48f + 0.68f * t)
        val layerColor = color.copy(alpha = alpha)
        val stroke = Stroke(width = strokeWidth)

        when {
            uniformRr != null -> {
                val avgSpread = (spreadX + spreadBottom) * 0.5f
                result += SoftShadowStrokeLayer(
                    color = layerColor,
                    topLeft = Offset(uniformRr.left - spreadX, uniformRr.top - spreadTop + dy),
                    size = Size(
                        uniformRr.width + spreadX * 2f,
                        uniformRr.height + spreadTop + spreadBottom,
                    ),
                    cornerRadius = CornerRadius(
                        (uniformRr.topLeftCornerRadius.x + avgSpread).coerceAtLeast(0f),
                        (uniformRr.topLeftCornerRadius.y + avgSpread).coerceAtLeast(0f),
                    ),
                    stroke = stroke,
                )
            }
            complexRr != null -> {
                val avgSpread = (spreadX + spreadBottom) * 0.5f
                val expanded = androidx.compose.ui.geometry.RoundRect(
                    left = complexRr.left - spreadX,
                    top = complexRr.top - spreadTop + dy,
                    right = complexRr.right + spreadX,
                    bottom = complexRr.bottom + spreadBottom + dy,
                    topLeftCornerRadius = CornerRadius(
                        (complexRr.topLeftCornerRadius.x + avgSpread).coerceAtLeast(0f),
                        (complexRr.topLeftCornerRadius.y + avgSpread).coerceAtLeast(0f),
                    ),
                    topRightCornerRadius = CornerRadius(
                        (complexRr.topRightCornerRadius.x + avgSpread).coerceAtLeast(0f),
                        (complexRr.topRightCornerRadius.y + avgSpread).coerceAtLeast(0f),
                    ),
                    bottomRightCornerRadius = CornerRadius(
                        (complexRr.bottomRightCornerRadius.x + avgSpread).coerceAtLeast(0f),
                        (complexRr.bottomRightCornerRadius.y + avgSpread).coerceAtLeast(0f),
                    ),
                    bottomLeftCornerRadius = CornerRadius(
                        (complexRr.bottomLeftCornerRadius.x + avgSpread).coerceAtLeast(0f),
                        (complexRr.bottomLeftCornerRadius.y + avgSpread).coerceAtLeast(0f),
                    ),
                )
                result += SoftShadowStrokeLayer(
                    color = layerColor,
                    topLeft = Offset.Zero,
                    size = Size.Zero,
                    cornerRadius = CornerRadius.Zero,
                    stroke = stroke,
                    complexPath = Path().apply { addRoundRect(expanded) },
                )
            }
            else -> {
                val avgSpread = (spreadX + spreadBottom) * 0.5f
                result += SoftShadowStrokeLayer(
                    color = layerColor,
                    topLeft = Offset(-spreadX, -spreadTop + dy),
                    size = Size(canvasSize.width + spreadX * 2f, canvasSize.height + spreadTop + spreadBottom),
                    cornerRadius = CornerRadius(avgSpread, avgSpread),
                    stroke = stroke,
                )
            }
        }
    }
    return result
}

/**
 * 桌面卡片双层柔光漫反射投影（环境大光晕 + 贴底接触影）。
 * 使用预缓存的外沿同心圆角描边羽化层（零内部重绘、零大半径 CPU 模糊），
 * 兼顾 3D 彩色悬浮光晕质感与动画/缩放场景下的丝滑帧率。
 */
internal fun Modifier.softCardShadow(
    shape: Shape,
    ambientColor: Color,
    ambientBlur: Dp,
    ambientOffsetY: Dp,
    contactColor: Color,
    contactBlur: Dp,
    contactOffsetY: Dp,
): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val ambientLayers = buildSoftShadowStrokeLayers(
        outline = outline,
        canvasSize = size,
        color = ambientColor,
        blurPx = ambientBlur.toPx(),
        offsetY = ambientOffsetY.toPx(),
        stops = AMBIENT_HALO_STOPS,
        peakFactor = 0.72f,
        spreadScale = 1.15f,
    )
    val contactLayers = buildSoftShadowStrokeLayers(
        outline = outline,
        canvasSize = size,
        color = contactColor,
        blurPx = contactBlur.toPx(),
        offsetY = contactOffsetY.toPx(),
        stops = CONTACT_HALO_STOPS,
        peakFactor = 0.78f,
        spreadScale = 0.95f,
    )
    onDrawBehind {
        for (layer in ambientLayers) {
            val path = layer.complexPath
            if (path != null) {
                drawPath(path = path, color = layer.color, style = layer.stroke)
            } else {
                drawRoundRect(
                    color = layer.color,
                    topLeft = layer.topLeft,
                    size = layer.size,
                    cornerRadius = layer.cornerRadius,
                    style = layer.stroke,
                )
            }
        }
        for (layer in contactLayers) {
            val path = layer.complexPath
            if (path != null) {
                drawPath(path = path, color = layer.color, style = layer.stroke)
            } else {
                drawRoundRect(
                    color = layer.color,
                    topLeft = layer.topLeft,
                    size = layer.size,
                    cornerRadius = layer.cornerRadius,
                    style = layer.stroke,
                )
            }
        }
    }
}

/**
 * 窗口活跃缩放期的极简 1 环接触影（零多环路径与集合分配），缩放落定后即刻恢复完整 6 层柔光投影。
 */
internal fun Modifier.lightweightCardShadow(
    shape: Shape,
    contactColor: Color,
    offsetY: Dp = 1.5.dp,
    strokeWidth: Dp = 1.6.dp,
): Modifier = drawWithCache {
    val effectiveAlpha = (contactColor.alpha * 0.38f).coerceIn(0f, 0.32f)
    if (effectiveAlpha <= 0.002f || size.width <= 0.5f || size.height <= 0.5f) {
        return@drawWithCache onDrawBehind { }
    }
    val strokeColor = contactColor.copy(alpha = effectiveAlpha)
    val stroke = Stroke(width = strokeWidth.toPx().coerceAtLeast(1f))
    val dy = offsetY.toPx()
    val spread = 0.6.dp.toPx()
    val outline = shape.createOutline(size, layoutDirection, this)
    val uniformRr = (outline as? Outline.Rounded)?.roundRect?.takeIf { rr ->
        rr.topLeftCornerRadius == rr.topRightCornerRadius &&
            rr.topLeftCornerRadius == rr.bottomRightCornerRadius &&
            rr.topLeftCornerRadius == rr.bottomLeftCornerRadius
    }
    val topLeft = if (uniformRr != null) {
        Offset(uniformRr.left - spread, uniformRr.top - spread + dy)
    } else {
        Offset(-spread, -spread + dy)
    }
    val rectSize = if (uniformRr != null) {
        Size(uniformRr.width + spread * 2f, uniformRr.height + spread * 2f)
    } else {
        Size(size.width + spread * 2f, size.height + spread * 2f)
    }
    val cornerRadius = if (uniformRr != null) {
        CornerRadius(
            (uniformRr.topLeftCornerRadius.x + spread).coerceAtLeast(0f),
            (uniformRr.topLeftCornerRadius.y + spread).coerceAtLeast(0f),
        )
    } else {
        CornerRadius(spread, spread)
    }
    onDrawBehind {
        drawRoundRect(
            color = strokeColor,
            topLeft = topLeft,
            size = rectSize,
            cornerRadius = cornerRadius,
            style = stroke,
        )
    }
}

/**
 * 全窗口共享 3D 卡片常驻微动效相位时钟（0f..1f，周期 7.2s）。
 * 由主窗口在获焦且非拉伸态下统一提供，避免多张卡片各自维护独立无限协程；
 * 卡片只在 `graphicsLayer` 与绘制阶段读取 `value`，全程零 Compose 重组。
 */
val LocalCardAmbientPhase = staticCompositionLocalOf<State<Float>?> { null }

/** 控制全应用卡片悬浮 3D 倾角与常驻流光动效开关（默认开启；关闭后彻底跳过 3D 透视层与流光重绘）。 */
val LocalCard3dEffectsEnabled = compositionLocalOf { true }

/** 标识窗口级共享流光驱动当前是否处于活跃推进状态（暂停/失焦/关闭时为 false，防止卡片冻在非零倾角）。 */
val LocalCardAmbientAnimating = staticCompositionLocalOf<State<Boolean>?> { null }

private val StaticAmbientPhase: State<Float> = mutableFloatStateOf(0f)

@Composable
internal fun rememberCardAmbientPhase(enabled: Boolean): State<Float> {
    if (!enabled) return StaticAmbientPhase
    val shared = LocalCardAmbientPhase.current
    if (shared != null) return shared
    val transition = rememberInfiniteTransition(label = "card_ambient_local")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 7200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "card_ambient_local_phase",
    )
}

/** 黄金比例散列错峰相位（0f..1f），避免同屏多张卡片齐刷刷同步闪烁。 */
internal fun ambientPhaseOffsetOf(seed: Any?): Float {
    val h = (seed?.hashCode() ?: 0) and 0x7FFFFFFF
    return ((h * 0.61803399) % 1.0).toFloat()
}

/**
 * 克制光学微倒角常驻丝光绘制器（零廉价跑马灯、零卡通星芒）：
 * 1. 沿顶部 1dp 玻璃倒角缓缓滑移的细腻珍珠受光丝带（静止态有生命呼吸感但绝不浮躁）；
 * 2. 沿圆角外沿极轻掠过的光学高光折射（细刃单线，无粗荧光彩圈）。
 */
internal fun DrawScope.drawAmbientCrystalMotion(
    rawPhase: Float,
    phaseOffset: Float,
    idleWeight: Float,
    isDark: Boolean,
    primary: Color,
    secondary: Color,
    rimTopLeft: Offset,
    rimSize: Size,
    rimCornerRadius: CornerRadius,
    rimStroke: Stroke,
    auraStroke: Stroke? = null,
    bevelStartX: Float,
    bevelEndX: Float,
    bevelY: Float,
    starCenter: Offset? = null,
    starCoreR: Float = 0f,
    starArmH: Float = 0f,
    starArmV: Float = 0f,
    starStrokePx: Float = 1f,
    orbitGlowStrength: Float = 1f,
) {
    @Suppress("UNUSED_VARIABLE")
    val unusedAura = auraStroke
    @Suppress("UNUSED_VARIABLE")
    val unusedStar = starCenter
    val w = idleWeight.coerceIn(0f, 1f)
    if (w <= 0.01f || orbitGlowStrength <= 0.01f || size.width <= 16f || size.height <= 16f) return

    val phase = ((rawPhase + phaseOffset) % 1f + 1f) % 1f
    val angle = phase * 2f * PI.toFloat()
    val s = w * orbitGlowStrength

    // 1. 顶部玻璃倒角丝滑微光带（如钛金/蓝宝石倒角捕捉室内柔光）
    val span = bevelEndX - bevelStartX
    if (span > 24f) {
        val slide = 0.5f + 0.40f * sin(angle)
        val beadCenter = bevelStartX + span * slide
        val halfBead = minOf(56.dp.toPx(), span * 0.36f)
        val bStart = (beadCenter - halfBead).coerceAtLeast(bevelStartX)
        val bEnd = (beadCenter + halfBead).coerceAtMost(bevelEndX)
        if (bEnd > bStart + 6f) {
            drawLine(
                brush = Brush.horizontalGradient(
                    0.00f to Color.Transparent,
                    0.28f to lerp(Color.White, primary, 0.25f).copy(alpha = (if (isDark) 0.22f else 0.34f) * s),
                    0.50f to Color.White.copy(alpha = (if (isDark) 0.58f else 0.78f) * s),
                    0.72f to lerp(Color.White, secondary, 0.25f).copy(alpha = (if (isDark) 0.22f else 0.34f) * s),
                    1.00f to Color.Transparent,
                    startX = bStart,
                    endX = bEnd,
                ),
                start = Offset(bStart, bevelY),
                end = Offset(bEnd, bevelY),
                strokeWidth = 1.15.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
    }

    // 2. 极克制单线倒角边缘折光（呼吸慢移，无粗荧光光晕）
    val catchX = size.width * (0.50f + 0.46f * cos(angle))
    val catchY = size.height * (0.36f + 0.38f * sin(angle))
    val catchRadius = (maxOf(size.width, size.height) * 0.36f).coerceIn(84.dp.toPx(), 165.dp.toPx())
    val fineStroke = Stroke(width = minOf(rimStroke.width, 1.15.dp.toPx()))
    drawRoundRect(
        brush = Brush.radialGradient(
            0.0f to Color.White.copy(alpha = (if (isDark) 0.24f else 0.34f) * s),
            0.42f to lerp(Color.White, primary, 0.45f).copy(alpha = (if (isDark) 0.16f else 0.16f) * s),
            1.0f to Color.Transparent,
            center = Offset(catchX, catchY),
            radius = catchRadius,
        ),
        topLeft = rimTopLeft,
        size = rimSize,
        cornerRadius = rimCornerRadius,
        style = fineStroke,
    )
}

/**
 * Tier 1 沉静桌面容器表面（用于设置页分组卡与表单面板）：
 * 零绿污偏色、零底部发黑脏带，依靠干净中性底面、极细顶沿受光线与贴地柔和阴影建立清晰层级，
 * 把炫目的悬浮光影留给 Tier 2 主角卡片。
 */
fun Modifier.appleCardSurface(
    shape: Shape = AppDimens.RadiusCard,
    elevated: Boolean = false,
    accentColor: Color? = null,
    revealOnHover: Boolean = true,
): Modifier = composed {
    val dark = AppleColors.isDark
    val cardBg = AppleColors.CardBackground
    val glowAccent = accentColor ?: AppleColors.Accent
    val glassAlpha = if (dark) (if (elevated) 0.91f else 0.94f) else (if (elevated) 0.93f else 0.96f)
    val baseTop = if (dark) lerp(cardBg, Color.White, 0.042f) else Color.White
    val baseBottom = if (dark) lerp(cardBg, Color.Black, 0.08f) else lerp(cardBg, Color(0xFFEDF3FA), 0.28f)
    val tintedTop = (if (accentColor != null) lerp(baseTop, accentColor, if (dark) 0.045f else 0.02f) else baseTop).copy(alpha = glassAlpha)
    val tintedBottom = (if (accentColor != null) lerp(baseBottom, accentColor, if (dark) 0.06f else 0.028f) else baseBottom).copy(alpha = (glassAlpha + 0.02f).coerceAtMost(0.98f))
    val hairline = AppleColors.HairlineBorder
    val cornerDp = if (shape == AppDimens.RadiusCard) 12.dp else AppDimens.RoomCardRadius
    val isResizing = LocalIsWindowResizing.current
    val base = when {
        isResizing -> this.lightweightCardShadow(
            shape = shape,
            contactColor = if (dark) {
                Color.Black.copy(alpha = if (elevated) 0.44f else 0.34f)
            } else {
                Color(0xFF0F172A).copy(alpha = if (elevated) 0.10f else 0.07f)
            },
            offsetY = if (elevated) 2.dp else 1.5.dp,
        )
        dark -> this.softCardShadow(
            shape = shape,
            ambientColor = (if (accentColor != null) lerp(Color.Black, accentColor, 0.28f) else Color.Black)
                .copy(alpha = if (elevated) 0.48f else 0.34f),
            ambientBlur = if (elevated) 11.dp else 7.5.dp,
            ambientOffsetY = if (elevated) 4.dp else 3.dp,
            contactColor = Color.Black.copy(alpha = if (elevated) 0.54f else 0.40f),
            contactBlur = if (elevated) 3.5.dp else 2.2.dp,
            contactOffsetY = if (elevated) 2.5.dp else 1.8.dp,
        )
        else -> this.softCardShadow(
            shape = shape,
            ambientColor = Color(0xFF0F172A).copy(alpha = if (elevated) 0.11f else 0.07f),
            ambientBlur = if (elevated) 10.dp else 7.dp,
            ambientOffsetY = if (elevated) 4.dp else 2.5.dp,
            contactColor = Color(0xFF0F172A).copy(alpha = if (elevated) 0.085f else 0.055f),
            contactBlur = 1.8.dp,
            contactOffsetY = 1.4.dp,
        )
    }
    base
        .clip(shape)
        .background(Brush.verticalGradient(colors = listOf(tintedTop, tintedBottom)))
        .then(
            if (isResizing) {
                Modifier
            } else {
                Modifier.drawWithCache {
                    val cornerPx = cornerDp.toPx()
                    val inset = 0.95.dp.toPx()
                    val innerSize = Size(
                        (size.width - inset * 2f).coerceAtLeast(1f),
                        (size.height - inset * 2f).coerceAtLeast(1f),
                    )
                    val innerRadius = CornerRadius(
                        (cornerPx - inset).coerceAtLeast(1f),
                        (cornerPx - inset).coerceAtLeast(1f),
                    )
                    val stroke1 = Stroke(width = 1.0.dp.toPx())
                    val orbCenter = Offset(size.width * 0.90f, size.height * 0.08f)
                    val orbRadius = minOf(maxOf(size.width * 0.28f, 96.dp.toPx()), 180.dp.toPx())
                    val orbTint = if (accentColor != null) lerp(Color.White, accentColor, 0.50f) else Color.White
                    val cornerOrb = Brush.radialGradient(
                        0.0f to orbTint.copy(alpha = if (dark) 0.055f else 0.045f),
                        0.55f to orbTint.copy(alpha = if (dark) 0.018f else 0.015f),
                        1.0f to Color.Transparent,
                        center = orbCenter,
                        radius = orbRadius,
                    )
                    val rimTailTint = if (accentColor != null) {
                        lerp(if (dark) Color.Black else Color(0xFF0F172A), accentColor, 0.24f)
                    } else {
                        if (dark) Color.Black else Color(0xFF0F172A)
                    }
                    val rimBrush = Brush.linearGradient(
                        0.00f to Color.White.copy(alpha = if (dark) 0.22f else 0.92f),
                        0.32f to (if (accentColor != null) lerp(Color.White, accentColor, 0.22f) else Color.White)
                            .copy(alpha = if (dark) 0.10f else 0.42f),
                        0.68f to Color.Transparent,
                        1.00f to rimTailTint.copy(alpha = if (dark) 0.16f else 0.075f),
                        start = Offset.Zero,
                        end = Offset(size.width * 0.72f, size.height),
                    )
                    val topRibbonStart = size.width * 0.06f
                    val topRibbonEnd = (size.width * 0.94f).coerceAtLeast(topRibbonStart + 16f)
                    val ribbonTail = if (accentColor != null) lerp(Color.White, accentColor, 0.26f) else Color.White
                    val topRibbon = Brush.horizontalGradient(
                        0.0f to Color.Transparent,
                        0.28f to Color.White.copy(alpha = if (dark) 0.16f else 0.58f),
                        0.54f to Color.White.copy(alpha = if (dark) 0.36f else 0.92f),
                        0.78f to ribbonTail.copy(alpha = if (dark) 0.18f else 0.52f),
                        1.0f to Color.Transparent,
                        startX = topRibbonStart,
                        endX = topRibbonEnd,
                    )
                    val topGlossH = 24.dp.toPx().coerceAtMost(size.height * 0.24f)
                    val topGloss = Brush.verticalGradient(
                        0.0f to Color.White.copy(alpha = if (dark) 0.045f else 0.38f),
                        1.0f to Color.Transparent,
                        startY = 0f,
                        endY = topGlossH.coerceAtLeast(1f),
                    )
                    onDrawWithContent {
                        drawCircle(brush = cornerOrb, radius = orbRadius, center = orbCenter)
                        if (topGlossH > 1f) {
                            drawRect(brush = topGloss, topLeft = Offset.Zero, size = Size(size.width, topGlossH))
                        }
                        drawContent()
                        drawRoundRect(
                            brush = rimBrush,
                            topLeft = Offset(inset, inset),
                            size = innerSize,
                            cornerRadius = innerRadius,
                            style = stroke1,
                        )
                        if (topRibbonEnd > topRibbonStart + 8f) {
                            drawLine(
                                brush = topRibbon,
                                start = Offset(topRibbonStart, inset),
                                end = Offset(topRibbonEnd, inset),
                                strokeWidth = 1.1.dp.toPx(),
                                cap = StrokeCap.Round,
                            )
                        }
                    }
                }
            },
        )
        .then(
            if (revealOnHover && !isResizing) {
                Modifier.cursorRevealGlass(
                    shape = shape,
                    tintColor = glowAccent,
                    fillPeakAlpha = if (dark) 0.075f else 0.042f,
                    borderPeakAlpha = if (dark) 0.54f else 0.42f,
                    borderWidth = 1.15.dp,
                    minRadiusDp = 90.dp,
                    maxRadiusDp = 175.dp,
                    radiusFactor = 0.36f,
                    drawSurfaceUnderContent = true,
                    drawTopEdgeCatch = true,
                )
            } else {
                Modifier
            },
        )
        .then(
            if (isResizing) {
                Modifier.border(
                    width = if (elevated) 1.dp else 0.85.dp,
                    color = if (accentColor != null) lerp(hairline, accentColor, if (dark) 0.22f else 0.16f) else hairline,
                    shape = shape,
                )
            } else {
                Modifier.border(
                    width = if (elevated) 1.0.dp else 0.9.dp,
                    brush = Brush.linearGradient(
                        0.0f to if (dark) {
                            (if (accentColor != null) lerp(Color.White, accentColor, 0.24f) else Color.White)
                                .copy(alpha = if (elevated) 0.36f else 0.28f)
                        } else {
                            (if (accentColor != null) lerp(Color.White, accentColor, 0.22f) else Color.White)
                                .copy(alpha = 0.88f)
                        },
                        0.45f to hairline.copy(alpha = if (dark) 0.85f else 1f),
                        1.0f to if (accentColor != null) {
                            if (dark) accentColor.copy(alpha = 0.32f) else lerp(Color(0xFFBAC8DC), accentColor, 0.24f)
                        } else {
                            if (dark) hairline.copy(alpha = 0.72f) else Color(0xFFC5D0E0)
                        },
                    ),
                    shape = shape,
                )
            },
        )
}

private val Luminous3dHoverSpring = spring<Float>(dampingRatio = 0.78f, stiffness = 260f)

private class Luminous3dCardState {
    val hoverAlpha = Animatable(0f)
    var pointerX by mutableFloatStateOf(0f)
    var pointerY by mutableFloatStateOf(0f)
    var widthPx: Float = 1f
    var heightPx: Float = 1f

    fun normX(): Float = if (widthPx > 1f) ((pointerX / widthPx) * 2f - 1f).coerceIn(-1f, 1f) else 0f
    fun normY(): Float = if (heightPx > 1f) ((pointerY / heightPx) * 2f - 1f).coerceIn(-1f, 1f) else 0f
}

/**
 * Tier 2 光学悬浮卡片交互修饰器（用于录播场次、剪辑草稿、导出作品等核心媒体卡片）：
 * - 零组合期重组：鼠标滑过只在 `graphicsLayer` 与 `drawWithCache` 绘制阶段响应
 * - 真实物理悬浮：接地深影 + 细腻顶部光学微倒角（彻底去除脏白雾、底黑带与卡通星芒）
 * - 阻尼 3D 触感：精密收敛倾角、轻盈微抬与丝滑光标镜面追光
 */
fun Modifier.luminous3dCard(
    shape: Shape = AppDimens.RadiusCard,
    accentColor: Color? = null,
    secondaryAccent: Color? = null,
    selected: Boolean = false,
    allowMotion: Boolean = true,
    maxTiltX: Float = 5.2f,
    maxTiltY: Float = 6.4f,
    liftDp: Dp = 4.dp,
    scaleBoost: Float = 0.016f,
    cornerRadiusDp: Dp = 12.dp,
    showStarGlint: Boolean = false,
    idleBreathEnabled: Boolean = true,
    ambientSeed: Any? = null,
): Modifier = composed {
    val isDark = AppleColors.isDark
    val primary = accentColor ?: AppleColors.Accent
    val secondary = secondaryAccent ?: primary
    val cardBg = AppleColors.CardBackground
    val hairline = AppleColors.HairlineBorder
    val isResizing = LocalIsWindowResizing.current
    val effects3d = LocalCard3dEffectsEnabled.current
    val ambientAnimating = LocalCardAmbientAnimating.current
    val hasRealWindow = LocalWindowDragScope.current != null
    val windowFocused = !hasRealWindow || LocalWindowInfo.current.isWindowFocused
    val motionEnabled = allowMotion && effects3d && !isResizing
    val hoverMotionEnabled = motionEnabled && windowFocused
    val state = remember { Luminous3dCardState() }
    val ambientPhase = rememberCardAmbientPhase(enabled = motionEnabled && idleBreathEnabled)
    val ambientOffset = remember(ambientSeed) {
        ambientPhaseOffsetOf(ambientSeed ?: System.identityHashCode(state))
    }

    this
        .onSizeChanged { sz ->
            state.widthPx = sz.width.toFloat().coerceAtLeast(1f)
            state.heightPx = sz.height.toFloat().coerceAtLeast(1f)
        }
        .pointerInput(hoverMotionEnabled) {
            if (!hoverMotionEnabled) {
                state.hoverAlpha.snapTo(0f)
                return@pointerInput
            }
            coroutineScope {
                var hovered = false
                var job: Job? = null
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        when (event.type) {
                            PointerEventType.Enter, PointerEventType.Move -> {
                                event.changes.firstOrNull()?.position?.let { pos ->
                                    state.pointerX = pos.x
                                    state.pointerY = pos.y
                                    if (!hovered) {
                                        hovered = true
                                        job?.cancel()
                                        job = launch { state.hoverAlpha.animateTo(1f, Luminous3dHoverSpring) }
                                    }
                                }
                            }
                            PointerEventType.Exit -> {
                                if (hovered) {
                                    hovered = false
                                    job?.cancel()
                                    job = launch { state.hoverAlpha.animateTo(0f, Luminous3dHoverSpring) }
                                }
                            }
                        }
                    }
                }
            }
        }
        .then(
            if (!motionEnabled) {
                Modifier
            } else {
                Modifier.graphicsLayer {
                    val g = state.hoverAlpha.value
                    if (g > 0.002f) {
                        rotationX = -state.normY() * maxTiltX * g
                        rotationY = state.normX() * maxTiltY * g
                        translationY = -g * liftDp.toPx()
                        scaleX = 1f + scaleBoost * g
                        scaleY = 1f + scaleBoost * g
                        cameraDistance = 11.5f * density
                    }
                }
            },
        )
        .let { mod ->
            when {
                isResizing -> mod.lightweightCardShadow(
                    shape = shape,
                    contactColor = if (isDark) {
                        Color.Black.copy(alpha = 0.62f)
                    } else {
                        Color(0xFF0F172A).copy(alpha = 0.12f)
                    },
                    offsetY = 2.dp,
                )
                isDark -> mod.softCardShadow(
                    shape = shape,
                    ambientColor = lerp(Color.Black, primary, if (selected) 0.24f else 0.08f)
                        .copy(alpha = if (selected) 0.54f else 0.44f),
                    ambientBlur = 14.dp,
                    ambientOffsetY = 6.5.dp,
                    contactColor = Color.Black.copy(alpha = 0.64f),
                    contactBlur = 4.dp,
                    contactOffsetY = 3.dp,
                )
                else -> mod.softCardShadow(
                    shape = shape,
                    ambientColor = lerp(Color(0xFF0F172A), primary, if (selected) 0.22f else 0.08f)
                        .copy(alpha = if (selected) 0.16f else 0.10f),
                    ambientBlur = 13.dp,
                    ambientOffsetY = 6.dp,
                    contactColor = Color(0xFF0F172A).copy(alpha = if (selected) 0.11f else 0.07f),
                    contactBlur = 2.2.dp,
                    contactOffsetY = 1.8.dp,
                )
            }
        }
        .clip(shape)
        .background(
            Brush.linearGradient(
                0.00f to lerp(
                    if (isDark) lerp(cardBg, Color.White, 0.055f) else Color.White,
                    primary,
                    if (isDark) 0.085f else 0.032f,
                ).copy(alpha = if (isDark) 0.90f else 0.94f),
                0.55f to lerp(cardBg, primary, if (isDark) 0.075f else 0.036f).copy(alpha = if (isDark) 0.93f else 0.95f),
                1.00f to lerp(
                    if (isDark) lerp(cardBg, Color.Black, 0.10f) else lerp(cardBg, Color(0xFFECF3FA), 0.36f),
                    secondary,
                    if (isDark) 0.10f else 0.052f,
                ).copy(alpha = if (isDark) 0.95f else 0.97f),
                start = Offset.Zero,
                end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY),
            ),
        )
        .then(
            if (isResizing) {
                Modifier
            } else {
                Modifier.drawWithCache {
                    val cornerPx = cornerRadiusDp.toPx()
                    val outerBorderPx = (if (selected) 1.25.dp else 0.95.dp).toPx()
                    val stroke1 = Stroke(width = 0.95.dp.toPx())
                    val strokeGlow = Stroke(width = 1.45.dp.toPx())
                    val innerInset = outerBorderPx + stroke1.width * 0.5f
                    val innerTopLeft = Offset(innerInset, innerInset)
                    val innerSize = Size(
                        (size.width - innerInset * 2f).coerceAtLeast(1f),
                        (size.height - innerInset * 2f).coerceAtLeast(1f),
                    )
                    val innerRadius = CornerRadius(
                        (cornerPx - innerInset).coerceAtLeast(1f),
                        (cornerPx - innerInset).coerceAtLeast(1f),
                    )
                    val glowInset = outerBorderPx + strokeGlow.width * 0.5f
                    val glowTopLeft = Offset(glowInset, glowInset)
                    val glowSize = Size(
                        (size.width - glowInset * 2f).coerceAtLeast(1f),
                        (size.height - glowInset * 2f).coerceAtLeast(1f),
                    )
                    val glowRadius = CornerRadius(
                        (cornerPx - glowInset).coerceAtLeast(1f),
                        (cornerPx - glowInset).coerceAtLeast(1f),
                    )
                    val orbCenter = Offset(size.width * 0.92f, size.height * 0.12f)
                    val orbRadius = (minOf(size.width * 0.28f, 96.dp.toPx())).coerceAtLeast(24f)
                    val cornerOrb = Brush.radialGradient(
                        0.0f to primary.copy(alpha = if (isDark) 0.11f else 0.06f),
                        0.58f to secondary.copy(alpha = if (isDark) 0.04f else 0.02f),
                        1.0f to Color.Transparent,
                        center = orbCenter,
                        radius = orbRadius,
                    )
                    val topRimBrush = Brush.linearGradient(
                        0.00f to Color.White.copy(alpha = if (isDark) 0.14f else 0.78f),
                        0.40f to Color.White.copy(alpha = if (isDark) 0.05f else 0.25f),
                        0.72f to Color.Transparent,
                        1.00f to primary.copy(alpha = if (isDark) 0.10f else 0.08f),
                        start = Offset(size.width * 0.12f, 0f),
                        end = Offset(size.width * 0.88f, size.height),
                    )
                    val rimY = innerInset
                    val bandL = size.width * 0.16f
                    val bandR = (size.width - cornerPx * 0.7f).coerceAtLeast(bandL + 20f)
                    val topRibbon = Brush.horizontalGradient(
                        0.00f to Color.Transparent,
                        0.28f to Color.White.copy(alpha = if (isDark) 0.12f else 0.44f),
                        0.56f to Color.White.copy(alpha = if (isDark) 0.28f else 0.78f),
                        0.80f to lerp(Color.White, primary, 0.25f).copy(alpha = if (isDark) 0.16f else 0.36f),
                        1.00f to Color.Transparent,
                        startX = bandL,
                        endX = bandR,
                    )
                    val sheenRadius = 160.dp.toPx()
                    val staticDiagSheen = Brush.linearGradient(
                        0.00f to Color.Transparent,
                        0.28f to Color.Transparent,
                        0.45f to Color.White.copy(alpha = if (isDark) 0.048f else 0.16f),
                        0.54f to lerp(Color.White, primary, 0.30f).copy(alpha = if (isDark) 0.036f else 0.075f),
                        0.68f to Color.Transparent,
                        1.00f to secondary.copy(alpha = if (isDark) 0.035f else 0.03f),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height),
                    )
                    val topGlossH = 26.dp.toPx().coerceAtMost(size.height * 0.25f)
                    val topGlassSheen = Brush.verticalGradient(
                        0.0f to Color.White.copy(alpha = if (isDark) 0.055f else 0.36f),
                        1.0f to Color.Transparent,
                        startY = 0f,
                        endY = topGlossH.coerceAtLeast(1f),
                    )
                    val bottomStripH = 10.dp.toPx().coerceAtMost(size.height * 0.16f)
                    val bottomStripTop = (size.height - bottomStripH).coerceAtLeast(0f)
                    val bottomThickness = Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        1.0f to if (isDark) Color.Black.copy(alpha = 0.18f) else lerp(Color(0xFF0F172A), primary, 0.20f).copy(alpha = 0.045f),
                        startY = bottomStripTop,
                        endY = size.height,
                    )
                    onDrawWithContent {
                        val g = if (motionEnabled) state.hoverAlpha.value else 0f
                        // 底层玻璃折射：角光球、斜切玻璃带与柔和鼠标追光置于内容之下，保证封面/文字清晰不发白
                        drawCircle(brush = cornerOrb, radius = orbRadius, center = orbCenter)
                        drawRect(brush = staticDiagSheen)
                        if (topGlossH > 1f) {
                            drawRect(
                                brush = topGlassSheen,
                                topLeft = Offset.Zero,
                                size = Size(size.width, topGlossH),
                            )
                        }
                        if (g > 0.01f) {
                            val nx = state.normX()
                            val ny = state.normY()
                            val shift = nx * size.width * 0.24f + ny * size.height * 0.10f
                            drawRect(
                                brush = Brush.linearGradient(
                                    0.00f to Color.Transparent,
                                    0.28f to primary.copy(alpha = (if (isDark) 0.09f else 0.05f) * g),
                                    0.47f to Color.White.copy(alpha = (if (isDark) 0.14f else 0.22f) * g),
                                    0.64f to secondary.copy(alpha = (if (isDark) 0.09f else 0.05f) * g),
                                    1.00f to Color.Transparent,
                                    start = Offset(size.width * 0.18f + shift, 0f),
                                    end = Offset(size.width * 0.82f + shift, size.height),
                                ),
                            )
                            drawCircle(
                                brush = Brush.radialGradient(
                                    0.00f to Color.White.copy(alpha = (if (isDark) 0.16f else 0.24f) * g),
                                    0.42f to primary.copy(alpha = (if (isDark) 0.15f else 0.08f) * g),
                                    1.00f to Color.Transparent,
                                    center = Offset(state.pointerX, state.pointerY),
                                    radius = sheenRadius,
                                ),
                                radius = sheenRadius,
                                center = Offset(state.pointerX, state.pointerY),
                            )
                        }
                        drawContent()
                        // 顶层玻璃厚边与锐利倒角折射（仅沿着边缘与局部受光，不遮挡内容）
                        if (bottomStripH > 1f) {
                            drawRect(
                                brush = bottomThickness,
                                topLeft = Offset(0f, bottomStripTop),
                                size = Size(size.width, bottomStripH),
                            )
                        }
                        drawRoundRect(
                            brush = topRimBrush,
                            topLeft = innerTopLeft,
                            size = innerSize,
                            cornerRadius = innerRadius,
                            style = stroke1,
                        )
                        drawLine(
                            brush = topRibbon,
                            start = Offset(bandL, rimY),
                            end = Offset(bandR, rimY),
                            strokeWidth = 1.05.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                        if (motionEnabled && idleBreathEnabled && (ambientAnimating?.value != false)) {
                            drawAmbientCrystalMotion(
                                rawPhase = ambientPhase.value,
                                phaseOffset = ambientOffset,
                                idleWeight = (1f - g).coerceIn(0f, 1f),
                                isDark = isDark,
                                primary = primary,
                                secondary = secondary,
                                rimTopLeft = glowTopLeft,
                                rimSize = glowSize,
                                rimCornerRadius = glowRadius,
                                rimStroke = strokeGlow,
                                bevelStartX = bandL,
                                bevelEndX = bandR,
                                bevelY = rimY,
                                starCenter = null,
                            )
                        }
                        if (g > 0.01f) {
                            drawRoundRect(
                                brush = Brush.radialGradient(
                                    0.0f to Color.White.copy(alpha = (if (isDark) 0.56f else 0.65f) * g),
                                    0.38f to primary.copy(alpha = (if (isDark) 0.42f else 0.36f) * g),
                                    0.72f to secondary.copy(alpha = (if (isDark) 0.18f else 0.16f) * g),
                                    1.0f to Color.Transparent,
                                    center = Offset(state.pointerX, state.pointerY),
                                    radius = sheenRadius,
                                ),
                                topLeft = glowTopLeft,
                                size = glowSize,
                                cornerRadius = glowRadius,
                                style = strokeGlow,
                            )
                            val trackSpan = 48.dp.toPx()
                            val trackX = state.pointerX.coerceIn(cornerPx, (size.width - cornerPx).coerceAtLeast(cornerPx))
                            val tStart = (trackX - trackSpan).coerceAtLeast(cornerPx * 0.5f)
                            val tEnd = (trackX + trackSpan).coerceAtMost(size.width - cornerPx * 0.5f)
                            if (tEnd > tStart + 4f) {
                                drawLine(
                                    brush = Brush.horizontalGradient(
                                        0.0f to Color.Transparent,
                                        0.35f to lerp(Color.White, primary, 0.25f).copy(alpha = 0.34f * g),
                                        0.50f to Color.White.copy(alpha = 0.72f * g),
                                        0.65f to lerp(Color.White, secondary, 0.25f).copy(alpha = 0.34f * g),
                                        1.0f to Color.Transparent,
                                        startX = tStart,
                                        endX = tEnd,
                                    ),
                                    start = Offset(tStart, rimY),
                                    end = Offset(tEnd, rimY),
                                    strokeWidth = 1.35.dp.toPx(),
                                    cap = StrokeCap.Round,
                                )
                            }
                        }
                    }
                }
            },
        )
        .then(
            if (isResizing) {
                val borderColor = if (selected) {
                    primary.copy(alpha = if (isDark) 0.65f else 0.72f)
                } else {
                    hairline
                }
                Modifier.border(
                    width = if (selected) 1.25.dp else 0.95.dp,
                    color = borderColor,
                    shape = shape,
                )
            } else {
                Modifier.border(
                    width = if (selected) 1.25.dp else 0.95.dp,
                    brush = Brush.linearGradient(
                        0.0f to if (isDark) {
                            lerp(Color.White, primary, if (selected) 0.42f else 0.22f).copy(alpha = if (selected) 0.84f else 0.34f)
                        } else {
                            if (selected) primary.copy(alpha = 0.80f) else lerp(Color.White, primary, 0.20f).copy(alpha = 0.88f)
                        },
                        0.5f to if (isDark) {
                            if (selected) primary.copy(alpha = 0.50f) else hairline.copy(alpha = 0.85f)
                        } else {
                            if (selected) primary.copy(alpha = 0.50f) else hairline
                        },
                        1.0f to if (isDark) {
                            if (selected) secondary.copy(alpha = 0.76f) else lerp(hairline, secondary, 0.34f)
                        } else {
                            if (selected) secondary.copy(alpha = 0.74f) else lerp(Color(0xFFC5D0E0), secondary, 0.30f)
                        },
                    ),
                    shape = shape,
                )
            },
        )
}

/**
 * 主画布静态光学氛围底光（零空闲动画功耗）：
 * 为全软件通透玻璃卡片提供可折射的极淡天光与低饱和对角环境光晕，深浅双主题均清润克制不抢视线。
 */
fun Modifier.desktopCanvasAtmosphere(): Modifier = composed {
    val isDark = AppleColors.isDark
    val accent = AppleColors.Accent
    this.drawWithCache {
        val topWash = if (isDark) {
            Brush.verticalGradient(
                0.0f to Color.White.copy(alpha = 0.022f),
                0.24f to Color.Transparent,
            )
        } else {
            Brush.verticalGradient(
                0.0f to Color.White.copy(alpha = 0.55f),
                0.30f to Color.Transparent,
            )
        }
        val c1 = if (isDark) Offset(size.width * 0.88f, size.height * 0.06f) else Offset(size.width * 0.86f, size.height * 0.08f)
        val r1 = maxOf(size.width * (if (isDark) 0.46f else 0.48f), if (isDark) 340f else 360f)
        val orb1 = Brush.radialGradient(
            0.0f to accent.copy(alpha = if (isDark) 0.048f else 0.062f),
            0.55f to accent.copy(alpha = if (isDark) 0.015f else 0.018f),
            1.0f to Color.Transparent,
            center = c1,
            radius = r1,
        )
        val c2 = if (isDark) Offset(size.width * 0.14f, size.height * 0.88f) else Offset(size.width * 0.12f, size.height * 0.86f)
        val r2 = maxOf(size.width * (if (isDark) 0.42f else 0.44f), if (isDark) 300f else 320f)
        val orb2 = Brush.radialGradient(
            0.0f to (if (isDark) Color(0xFF3B82F6).copy(alpha = 0.036f) else Color(0xFF60A5FA).copy(alpha = 0.055f)),
            (if (isDark) 0.6f else 0.58f) to Color.Transparent,
            1.0f to Color.Transparent,
            center = c2,
            radius = r2,
        )
        onDrawBehind {
            drawRect(brush = topWash)
            drawCircle(brush = orb1, radius = r1, center = c1)
            drawCircle(brush = orb2, radius = r2, center = c2)
        }
    }
}

/**
 * 全站统一毛玻璃悬浮右键菜单（替换 Compose 默认生硬白底 ContextMenu）。
 */
class AppleContextMenuRepresentation(
    private val isDark: Boolean,
) : ContextMenuRepresentation {
    @Composable
    override fun Representation(state: ContextMenuState, items: () -> List<ContextMenuItem>) {
        val status = state.status
        if (status !is ContextMenuState.Status.Open) return
        val menuItems = items()
        if (menuItems.isEmpty()) return

        val positionProvider = remember(status.rect) {
            object : PopupPositionProvider {
                override fun calculatePosition(
                    anchorBounds: IntRect,
                    windowSize: IntSize,
                    layoutDirection: LayoutDirection,
                    popupContentSize: IntSize,
                ): IntOffset {
                    val rawX = anchorBounds.left + status.rect.left.toInt()
                    val rawY = anchorBounds.top + status.rect.top.toInt()
                    val x = rawX.coerceIn(8, (windowSize.width - popupContentSize.width - 8).coerceAtLeast(8))
                    val y = rawY.coerceIn(8, (windowSize.height - popupContentSize.height - 8).coerceAtLeast(8))
                    return IntOffset(x, y)
                }
            }
        }

        val shape = RoundedCornerShape(12.dp)
        val surfaceBg = AppleColors.PopoverSurface
        val rimTop = if (isDark) Color.White.copy(alpha = 0.16f) else AppleColors.HairlineBorderLight
        val rimBottom = if (isDark) Color.White.copy(alpha = 0.05f) else AppleColors.HairlineBorder

        var entered by remember(status) { mutableStateOf(false) }
        LaunchedEffect(status) { entered = true }
        val progressState = animateFloatAsState(
            targetValue = if (entered) 1f else 0f,
            animationSpec = AppMotion.quickTween(110),
            label = "context_menu_enter",
        )

        Popup(
            popupPositionProvider = positionProvider,
            onDismissRequest = { state.status = ContextMenuState.Status.Closed },
            properties = PopupProperties(
                focusable = true,
                dismissOnBackPress = true,
                dismissOnClickOutside = true,
            ),
        ) {
            Column(
                modifier = Modifier
                    .graphicsLayer {
                        val p = progressState.value
                        val s = 0.97f + 0.03f * p
                        alpha = p
                        scaleX = s
                        scaleY = s
                        transformOrigin = TransformOrigin(0f, 0f)
                    }
                    .widthIn(min = 168.dp, max = 264.dp)
                    .width(IntrinsicSize.Max)
                    .heightIn(max = 380.dp)
                    .shadow(
                        elevation = if (isDark) 18.dp else 12.dp,
                        shape = shape,
                        ambientColor = Color.Black.copy(alpha = if (isDark) 0.28f else 0.08f),
                        spotColor = Color.Black.copy(alpha = if (isDark) 0.42f else 0.14f),
                    )
                    .clip(shape)
                    .background(surfaceBg)
                    .drawWithCache {
                        val outline = shape.createOutline(size, layoutDirection, this)
                        val stroke = 0.9.dp.toPx()
                        val brush = Brush.verticalGradient(listOf(rimTop, rimBottom))
                        onDrawWithContent {
                            drawContent()
                            drawOutline(outline, brush = brush, style = Stroke(width = stroke))
                        }
                    }
                    .verticalScroll(rememberScrollState())
                    .padding(5.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                menuItems.forEach { item ->
                    AppleContextMenuRow(
                        item = item,
                        isDark = isDark,
                        onInvoke = {
                            state.status = ContextMenuState.Status.Closed
                            item.onClick()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun AppleContextMenuRow(
    item: ContextMenuItem,
    isDark: Boolean,
    onInvoke: () -> Unit,
) {
    val ms = LocalAppStrings.current.monitor
    val danger = remember(item.label, ms.roomActionRemove) {
        item.label == ms.roomActionRemove ||
            item.label.contains("删除") ||
            item.label.contains("移除") ||
            item.label.contains("清空") ||
            item.label.contains("刪除") ||
            item.label.contains("削除") ||
            item.label.contains("삭제") ||
            item.label.contains("Remove", ignoreCase = true) ||
            item.label.contains("Delete", ignoreCase = true) ||
            item.label.contains("Quitar", ignoreCase = true) ||
            item.label.contains("Eliminar", ignoreCase = true) ||
            item.label.contains("Retirer", ignoreCase = true) ||
            item.label.contains("Supprimer", ignoreCase = true) ||
            item.label.contains("Entfernen", ignoreCase = true) ||
            item.label.contains("löschen", ignoreCase = true) ||
            item.label.contains("Удалить", ignoreCase = true)
    }
    val interaction = remember(item.label) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val tint = if (danger) AppleColors.SystemRed else null
    val ink = when {
        danger && hovered -> AppleColors.DangerText
        danger -> AppleColors.DangerText.copy(alpha = 0.88f)
        else -> AppleColors.LabelPrimary
    }
    val rowShape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(31.dp)
            .desktopPressScale(interaction, targetScale = 0.98f)
            .clip(rowShape)
            .cursorRevealGlass(
                shape = rowShape,
                tintColor = tint,
                fillPeakAlpha = if (AppleColors.isDark) (if (danger) 0.16f else 0.11f) else (if (danger) 0.10f else 0.062f),
                borderPeakAlpha = if (AppleColors.isDark) (if (danger) 0.58f else 0.48f) else (if (danger) 0.44f else 0.34f),
                minRadiusDp = 44.dp,
                maxRadiusDp = 92.dp,
                radiusFactor = 0.44f,
            )
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onInvoke)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = item.label,
            fontFamily = DesktopFontFamily,
            fontSize = 12.5.sp,
            fontWeight = if (hovered) FontWeight.Medium else FontWeight.Normal,
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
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
 * 轻量幽灵按钮（默认常驻与悬停均保持纯透明底以贴合渐变头像卡片等艺术化背景，仅通过文字提亮反馈；
 * 常规工具栏等需要柔和悬停底片的位置可显式传入 [hoverWash] = true）。
 */
@Composable
fun DesktopGhostButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    danger: Boolean = false,
    hoverWash: Boolean = false,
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
        ghostHoverWash = hoverWash,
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
        animationSpec = AppMotion.quickTween(),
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
    ghostHoverWash: Boolean = false,
    contentPadding: PaddingValues,
    content: @Composable RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val isDark = AppleColors.isDark

    val bg: Color
    val borderColor: Color?
    val useCursorReveal: Boolean
    when {
        ghost -> {
            // 默认 ghost 保持 100% 纯透明贴合艺术渐变背景；hoverWash=true 时使用局部追光而非整框铺灰
            bg = Color.Transparent
            borderColor = null
            useCursorReveal = ghostHoverWash
        }
        tonal -> {
            val tonalBase = when {
                danger -> AppleColors.SystemRed
                isDark -> Color.White
                else -> Color.Black
            }
            val tonalRestingAlpha = when {
                !enabled -> if (danger) 0.06f else if (isDark) 0.045f else 0.03f
                danger -> 0.11f
                isDark -> 0.085f
                else -> 0.055f
            }
            bg = tonalBase.copy(alpha = tonalRestingAlpha)
            borderColor = null
            useCursorReveal = true
        }
        else -> {
            val restingSecondaryBg = AppleColors.CardBackground
            val animatedBg by animateColorAsState(
                targetValue = if (!enabled) restingSecondaryBg.copy(alpha = 0.5f) else restingSecondaryBg,
                animationSpec = AppMotion.quickTween(),
                label = "secondary_btn_bg",
            )
            val animatedBorder by animateColorAsState(
                targetValue = when {
                    !enabled -> AppleColors.HairlineBorder.copy(alpha = 0.5f)
                    danger -> AppleColors.SystemRed.copy(alpha = 0.36f)
                    else -> AppleColors.HairlineBorder
                },
                animationSpec = AppMotion.quickTween(),
                label = "action_btn_border",
            )
            bg = animatedBg
            borderColor = animatedBorder
            useCursorReveal = true
        }
    }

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
        animationSpec = AppMotion.quickTween(),
        label = "action_btn_fg",
    )

    val shape = AppDimens.RadiusControl
    Row(
        modifier = modifier
            .height(32.dp)
            .desktopFluidScale(
                interaction,
                enabled = enabled,
                hoverScale = 1.04f,
                pressScale = 0.96f,
                dockScaleCap = 1.065f,
            )
            .clip(shape)
            .background(bg)
            .then(
                if (useCursorReveal) {
                    Modifier.cursorRevealGlass(
                        shape = shape,
                        enabled = enabled,
                        tintColor = if (danger) AppleColors.SystemRed else null,
                        surfaceColorOverride = if (tonal && !danger && !isDark) Color.Black else null,
                        fillPeakAlpha = when {
                            tonal && danger -> if (isDark) 0.16f else 0.11f
                            tonal && !isDark -> 0.085f
                            ghost -> if (isDark) 0.12f else 0.068f
                            else -> if (isDark) 0.105f else 0.056f
                        },
                        borderPeakAlpha = when {
                            danger -> if (isDark) 0.62f else 0.48f
                            tonal -> if (isDark) 0.46f else 0.30f
                            else -> if (isDark) 0.56f else 0.42f
                        },
                        minRadiusDp = 46.dp,
                        maxRadiusDp = 84.dp,
                        radiusFactor = 0.62f,
                    )
                } else {
                    Modifier
                },
            )
            .keyboardFocusRing(focused, shape)
            .then(if (borderColor != null) Modifier.border(0.8.dp, borderColor, shape) else Modifier)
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

@Composable
internal fun Modifier.keyboardFocusRing(focused: Boolean, shape: Shape, onAccent: Boolean = false): Modifier {
    if (!focused || LocalInputModeManager.current.inputMode != InputMode.Keyboard) return this
    return border(1.3.dp, if (onAccent) AppleColors.LabelPrimary else AppleColors.Accent, shape)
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
