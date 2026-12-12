package com.liverec.desktop.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ContextMenuRepresentation
import androidx.compose.foundation.ContextMenuState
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
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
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
import org.jetbrains.skia.FilterBlurMode
import org.jetbrains.skia.MaskFilter
import org.jetbrains.skia.Paint as SkiaPaint
import org.jetbrains.skia.RRect as SkiaRRect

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
            hovered && enabled -> AppleColors.CardHover
            else -> AppleColors.CardBackground
        },
        animationSpec = AppMotion.quickTween(),
        label = "pill_bg",
    )
    val border by animateColorAsState(
        targetValue = when {
            selected -> AppleColors.Accent.copy(alpha = 0.35f)
            hovered && enabled -> AppleColors.HairlineBorderLight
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
            .alpha(if (enabled) 1f else 0.55f)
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
                        animationSpec = AppMotion.quickTween(),
                        label = "seg_text_$idx",
                    )

                    Row(
                        modifier = Modifier
                            .width(effectiveSlotWidth)
                            .fillMaxHeight()
                            .desktopPressScale(interaction, enabled = enabled, targetScale = 0.98f)
                            .clip(innerShape)
                            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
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
        animationSpec = AppMotion.quickTween(),
        label = "dropdown_border",
    )
    val bgColor by animateColorAsState(
        targetValue = if (hovered && dropdownEnabled && !expanded) {
            AppleColors.CardHover
        } else {
            AppleColors.CardBackground
        },
        animationSpec = AppMotion.quickTween(),
        label = "dropdown_bg",
    )
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = AppMotion.PressSpring,
        label = "dropdown_chevron",
    )

    var triggerWidthPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val minMenuWidth = with(density) { triggerWidthPx.toDp() }.coerceAtLeast(136.dp)

    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { coords ->
                    if (coords.size.width > 0 && coords.size.width != triggerWidthPx) {
                        triggerWidthPx = coords.size.width
                    }
                }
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
                val rowHovered by rowInteraction.collectIsHoveredAsState()
                val rowBg = animateHoverWash(
                    hovered = rowHovered,
                    tint = if (isCurrent) AppleColors.Accent else null,
                    lightAlpha = 0.05f,
                    darkAlpha = 0.07f,
                    tintAlpha = 0.08f,
                )
                DropdownMenuItem(
                    modifier = Modifier
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isCurrent) AppleColors.AccentSoft.copy(alpha = 0.55f) else Color.Transparent)
                        .background(rowBg)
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

    val accent = AppleColors.Accent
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
                .offset { IntOffset(thumbOffsetState.value.roundToPx(), 0) }
                .size(18.dp)
                .shadow(1.5.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.14f), spotColor = Color.Black.copy(alpha = 0.22f))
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

private class SoftCardShadowPaints private constructor(
    val ambientPaint: SkiaPaint,
    val ambientMask: MaskFilter,
    val contactPaint: SkiaPaint,
    val contactMask: MaskFilter,
) : RememberObserver {
    @Volatile
    var isClosed: Boolean = false
        private set

    override fun onRemembered() = Unit

    override fun onForgotten() {
        close()
    }

    override fun onAbandoned() {
        close()
    }

    fun close() {
        if (isClosed) return
        isClosed = true
        runCatching { ambientPaint.close() }
        runCatching { ambientMask.close() }
        runCatching { contactPaint.close() }
        runCatching { contactMask.close() }
    }

    companion object {
        fun create(
            ambientBlurPx: Float,
            ambientColorArgb: Int,
            contactBlurPx: Float,
            contactColorArgb: Int,
        ): SoftCardShadowPaints {
            var ambientMask: MaskFilter? = null
            var ambientPaint: SkiaPaint? = null
            var contactMask: MaskFilter? = null
            var contactPaint: SkiaPaint? = null
            try {
                ambientMask = MaskFilter.makeBlur(FilterBlurMode.NORMAL, ambientBlurPx)
                ambientPaint = SkiaPaint().apply {
                    isAntiAlias = true
                    color = ambientColorArgb
                    maskFilter = ambientMask
                }
                contactMask = MaskFilter.makeBlur(FilterBlurMode.NORMAL, contactBlurPx)
                contactPaint = SkiaPaint().apply {
                    isAntiAlias = true
                    color = contactColorArgb
                    maskFilter = contactMask
                }
                return SoftCardShadowPaints(ambientPaint, ambientMask, contactPaint, contactMask)
            } catch (t: Throwable) {
                runCatching { contactPaint?.close() }
                runCatching { contactMask?.close() }
                runCatching { ambientPaint?.close() }
                runCatching { ambientMask?.close() }
                throw t
            }
        }
    }
}

/**
 * 桌面卡片双层柔光漫反射投影（环境大光晕 + 贴底接触影）。
 * 使用 Skia MaskFilter 直接在底层平面绘制高斯扩散轮廓，彻底规避多重 Modifier.shadow(clip=true) 叠加造成的圆角灰斑与边缘噪点。
 */
internal fun Modifier.softCardShadow(
    shape: Shape,
    ambientColor: Color,
    ambientBlur: Dp,
    ambientOffsetY: Dp,
    contactColor: Color,
    contactBlur: Dp,
    contactOffsetY: Dp,
): Modifier = composed {
    val density = LocalDensity.current
    val ambientSigma = with(density) { ambientBlur.toPx().coerceAtLeast(0.5f) }
    val contactSigma = with(density) { contactBlur.toPx().coerceAtLeast(0.5f) }
    val ambientDy = with(density) { ambientOffsetY.toPx() }
    val contactDy = with(density) { contactOffsetY.toPx() }
    val ambientArgb = ambientColor.toArgb()
    val contactArgb = contactColor.toArgb()
    val paints = remember(ambientSigma, ambientArgb, contactSigma, contactArgb) {
        SoftCardShadowPaints.create(
            ambientBlurPx = ambientSigma,
            ambientColorArgb = ambientArgb,
            contactBlurPx = contactSigma,
            contactColorArgb = contactArgb,
        )
    }
    drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val rrect = when (outline) {
            is Outline.Rounded -> {
                val rr = outline.roundRect
                if (rr.topLeftCornerRadius == rr.topRightCornerRadius &&
                    rr.topLeftCornerRadius == rr.bottomRightCornerRadius &&
                    rr.topLeftCornerRadius == rr.bottomLeftCornerRadius
                ) {
                    SkiaRRect.makeXYWH(rr.left, rr.top, rr.width, rr.height, rr.topLeftCornerRadius.x, rr.topLeftCornerRadius.y)
                } else {
                    SkiaRRect.makeComplexXYWH(
                        rr.left,
                        rr.top,
                        rr.width,
                        rr.height,
                        floatArrayOf(
                            rr.topLeftCornerRadius.x,
                            rr.topLeftCornerRadius.y,
                            rr.topRightCornerRadius.x,
                            rr.topRightCornerRadius.y,
                            rr.bottomRightCornerRadius.x,
                            rr.bottomRightCornerRadius.y,
                            rr.bottomLeftCornerRadius.x,
                            rr.bottomLeftCornerRadius.y,
                        ),
                    )
                }
            }
            is Outline.Rectangle -> SkiaRRect.makeXYWH(0f, 0f, size.width, size.height, 0f)
            is Outline.Generic -> SkiaRRect.makeXYWH(0f, 0f, size.width, size.height, 0f)
        }
        onDrawBehind {
            if (paints.isClosed || paints.ambientPaint.isClosed || paints.contactPaint.isClosed) {
                return@onDrawBehind
            }
            drawIntoCanvas { canvas ->
                val skCanvas = canvas.nativeCanvas
                skCanvas.save()
                skCanvas.translate(0f, ambientDy)
                skCanvas.drawRRect(rrect, paints.ambientPaint)
                skCanvas.restore()

                skCanvas.save()
                skCanvas.translate(0f, contactDy)
                skCanvas.drawRRect(rrect, paints.contactPaint)
                skCanvas.restore()
            }
        }
    }
}

/**
 * 顶光微立体桌面卡片材质：
 * - 浅色模式：Skia 双层柔光漫反射投影（环境大影 + 贴边接触影）+ 陶瓷微光泽底面 + 顶部微高光内沿
 * - 深色模式：精确色阶卡片底色 + 顶部微高光金属内边，告别扁平线框感
 */
fun Modifier.appleCardSurface(
    shape: Shape = AppDimens.RadiusCard,
    elevated: Boolean = false,
): Modifier = composed {
    val dark = AppleColors.isDark
    val shadowTone = Color(0xFF0F172A)
    val base = if (!dark) {
        this.softCardShadow(
            shape = shape,
            ambientColor = shadowTone.copy(alpha = if (elevated) 0.068f else 0.048f),
            ambientBlur = if (elevated) 6.5.dp else 4.8.dp,
            ambientOffsetY = if (elevated) 3.8.dp else 2.6.dp,
            contactColor = shadowTone.copy(alpha = if (elevated) 0.065f else 0.052f),
            contactBlur = if (elevated) 1.6.dp else 1.2.dp,
            contactOffsetY = if (elevated) 1.2.dp else 0.9.dp,
        )
    } else {
        this
    }
    val topSpecAlpha = if (elevated) 0.14f else 0.085f
    val borderColor = if (dark) AppleColors.HairlineBorder else Color(0xFFC5CFDD)
    base
        .clip(shape)
        .background(AppleColors.CardBackground)
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val strokeWidth = 1.dp.toPx()
            val darkRimBrush = if (dark) {
                Brush.verticalGradient(
                    0.0f to Color.White.copy(alpha = topSpecAlpha),
                    0.45f to Color.White.copy(alpha = 0.01f),
                    1.0f to Color.Transparent,
                )
            } else null
            val lightGlazeBrush = if (!dark) {
                Brush.verticalGradient(
                    0.0f to Color.White,
                    0.62f to Color.White,
                    1.0f to Color(0xFFF7F9FC),
                )
            } else null
            val lightInnerBevel = if (!dark) {
                Brush.verticalGradient(
                    0.0f to Color.White.copy(alpha = 0.92f),
                    0.28f to Color.White.copy(alpha = 0.15f),
                    0.50f to Color.Transparent,
                )
            } else null
            onDrawWithContent {
                if (lightGlazeBrush != null) {
                    drawRect(brush = lightGlazeBrush)
                }
                drawContent()
                if (darkRimBrush != null) {
                    drawOutline(outline = outline, brush = darkRimBrush, style = Stroke(width = strokeWidth))
                } else if (lightInnerBevel != null) {
                    val insetPx = 0.9.dp.toPx() + strokeWidth * 0.5f
                    val insetSize = Size(
                        (size.width - insetPx * 2f).coerceAtLeast(1f),
                        (size.height - insetPx * 2f).coerceAtLeast(1f),
                    )
                    val insetOutline = shape.createOutline(insetSize, layoutDirection, this)
                    translate(insetPx, insetPx) {
                        drawOutline(outline = insetOutline, brush = lightInnerBevel, style = Stroke(width = strokeWidth))
                    }
                }
            }
        }
        .border(if (dark) 0.8.dp else 0.9.dp, borderColor, shape)
}

/**
 * 主画布顶部极轻中性受光氛围（深色模式下保留极微弱顶部受光，浅色模式保持纯净无偏色底色）。
 */
fun Modifier.desktopCanvasAtmosphere(): Modifier = composed {
    if (!AppleColors.isDark) return@composed this
    this.drawBehind {
        drawRect(
            brush = Brush.verticalGradient(
                0.0f to Color.White.copy(alpha = 0.01f),
                0.16f to Color.Transparent,
            ),
        )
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
    val bg = animateHoverWash(
        hovered = hovered,
        tint = tint,
        lightAlpha = 0.06f,
        darkAlpha = 0.085f,
        tintAlpha = 0.12f,
    )
    val ink = when {
        danger && hovered -> AppleColors.DangerText
        danger -> AppleColors.DangerText.copy(alpha = 0.88f)
        else -> AppleColors.LabelPrimary
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(31.dp)
            .desktopPressScale(interaction, targetScale = 0.98f)
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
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
    val isDark = AppleColors.isDark

    val bg: Color
    val borderColor: Color?
    when {
        ghost -> {
            bg = if (ghostHoverWash) {
                animateHoverWash(
                    hovered = enabled && hovered,
                    tint = if (danger) AppleColors.SystemRed else null,
                    lightAlpha = 0.06f,
                    darkAlpha = 0.09f,
                    tintAlpha = 0.12f,
                )
            } else {
                Color.Transparent
            }
            borderColor = null
        }
        tonal -> {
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
                animationSpec = AppMotion.quickTween(),
                label = "tonal_btn_alpha",
            )
            bg = tonalBase.copy(alpha = tonalAlpha)
            borderColor = null
        }
        else -> {
            val restingSecondaryBg = AppleColors.CardBackground
            val dangerHoverBg = lerp(AppleColors.CardHover, AppleColors.SystemRed, if (isDark) 0.14f else 0.07f)
            val hoveredSecondaryBg = if (danger) dangerHoverBg else AppleColors.CardHover
            val animatedBg by animateColorAsState(
                targetValue = when {
                    !enabled -> restingSecondaryBg.copy(alpha = 0.5f)
                    hovered -> hoveredSecondaryBg
                    else -> restingSecondaryBg
                },
                animationSpec = AppMotion.quickTween(),
                label = "secondary_btn_bg",
            )
            val animatedBorder by animateColorAsState(
                targetValue = when {
                    !enabled -> AppleColors.HairlineBorder.copy(alpha = 0.5f)
                    hovered && danger -> AppleColors.SystemRed.copy(alpha = 0.58f)
                    danger -> AppleColors.SystemRed.copy(alpha = 0.36f)
                    hovered -> AppleColors.HairlineBorderLight
                    else -> AppleColors.HairlineBorder
                },
                animationSpec = AppMotion.quickTween(),
                label = "action_btn_border",
            )
            bg = animatedBg
            borderColor = animatedBorder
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
            .desktopPressScale(interaction, enabled = enabled, targetScale = 0.97f)
            .clip(shape)
            .background(bg)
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
