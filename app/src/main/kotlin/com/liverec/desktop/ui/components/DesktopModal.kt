package com.liverec.desktop.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors

/**
 * 追踪当前是否打开了桌面模态弹窗，以便底层主工作台自动触发轻柔背景虚化（Blur）。
 */
class ModalBlurTracker {
    var activeCount by mutableIntStateOf(0)
        private set

    fun enter() {
        activeCount++
    }

    fun exit() {
        activeCount = (activeCount - 1).coerceAtLeast(0)
    }
}

val LocalModalBlurTracker = compositionLocalOf { ModalBlurTracker() }

/**
 * 全站统一的桌面端毛玻璃悬浮弹窗容器（替代生硬的原生 Android Material AlertDialog）：
 * - 自动通知 [LocalModalBlurTracker] 为主画布施加实时高斯微虚化
 * - 带轻量物理弹簧缩放浮现（0.96 -> 1.0）
 * - 顶部微高光受光描边与分层柔光阴影
 */
@Composable
fun DesktopModalDialog(
    onDismissRequest: () -> Unit,
    title: String? = null,
    subtitle: String? = null,
    width: Dp = 460.dp,
    maxHeight: Dp = 640.dp,
    showCloseButton: Boolean = true,
    dismissOnClickOutside: Boolean = true,
    confirmButton: (@Composable () -> Unit)? = null,
    dismissButton: (@Composable () -> Unit)? = null,
    extraFooterStart: (@Composable RowScope.() -> Unit)? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val blurTracker = LocalModalBlurTracker.current
    DisposableEffect(blurTracker) {
        blurTracker.enter()
        onDispose { blurTracker.exit() }
    }

    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }

    val scaleState = animateFloatAsState(
        targetValue = if (entered) 1f else 0.965f,
        animationSpec = AppMotion.ModalScaleSpring,
        label = "modal_scale",
    )
    val liftOffsetYState = animateDpAsState(
        targetValue = if (entered) 0.dp else 12.dp,
        animationSpec = AppMotion.ModalOffsetSpring,
        label = "modal_offset_y",
    )
    val alphaState = animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(durationMillis = AppMotion.ModalFadeMs, easing = AppMotion.EaseOutFluid),
        label = "modal_alpha",
    )

    val isDark = AppleColors.isDark
    val chromeActions = LocalWindowChromeActions.current
    val dragScope = LocalWindowDragScope.current
    val modalShape = RoundedCornerShape(AppDimens.ModalRadius)
    val frostedBg = AppleColors.PopoverSurface
    val rimTop = if (isDark) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.95f)
    val rimBottom = if (isDark) Color.White.copy(alpha = 0.05f) else AppleColors.HairlineBorderLight

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = dismissOnClickOutside,
        ),
    ) {
        val scrimInteraction = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        drawRect(Color.Black.copy(alpha = (if (isDark) 0.46f else 0.22f) * alphaState.value))
                    }
                    .clickable(
                        interactionSource = scrimInteraction,
                        indication = null,
                        enabled = dismissOnClickOutside,
                        onClick = onDismissRequest,
                    ),
            )
            // 保持与主顶栏完全一致的 56dp 窗控基准高度，弹出弹窗期间右上角最小化/最大化/关闭按钮零垂直跳位
            if (chromeActions != null || dragScope != null) {
                val captionEndPad = if (chromeActions?.isMaximized == true) 6.dp else 14.dp
                WindowDragHandleArea(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(56.dp),
                    onDoubleClick = chromeActions?.onToggleMaximize,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(end = captionEndPad),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        WindowCaptionButtons(onDarkSurface = isDark)
                    }
                }
            }
            Column(
                modifier = modifier
                    .padding(
                        start = 20.dp,
                        end = 20.dp,
                        top = if (chromeActions != null || dragScope != null) 56.dp else 20.dp,
                        bottom = 16.dp,
                    )
                    .widthIn(max = width)
                    .fillMaxWidth()
                    .heightIn(max = maxHeight)
                    .graphicsLayer {
                        val s = scaleState.value
                        scaleX = s
                        scaleY = s
                        translationY = liftOffsetYState.value.toPx()
                        alpha = alphaState.value
                    }
                    .shadow(
                        elevation = if (isDark) 28.dp else 22.dp,
                        shape = modalShape,
                        ambientColor = Color.Black.copy(alpha = if (isDark) 0.34f else 0.12f),
                        spotColor = Color.Black.copy(alpha = if (isDark) 0.45f else 0.18f),
                    )
                    .clip(modalShape)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                if (isDark) lerp(frostedBg, Color.White, 0.045f) else Color(0xFAFFFFFF),
                                frostedBg,
                            ),
                        ),
                    )
                    .drawWithContent {
                        drawContent()
                        val cornerPx = AppDimens.ModalRadius.toPx()
                        val inset = 0.9.dp.toPx()
                        val topSpanStart = size.width * 0.12f
                        val topSpanEnd = (size.width * 0.88f).coerceAtLeast(topSpanStart + 16f)
                        drawRoundRect(
                            brush = Brush.verticalGradient(colors = listOf(rimTop, rimBottom)),
                            topLeft = Offset(inset * 0.5f, inset * 0.5f),
                            size = Size((size.width - inset).coerceAtLeast(1f), (size.height - inset).coerceAtLeast(1f)),
                            cornerRadius = CornerRadius((cornerPx - inset * 0.5f).coerceAtLeast(1f), (cornerPx - inset * 0.5f).coerceAtLeast(1f)),
                            style = Stroke(width = 1.dp.toPx()),
                        )
                        drawLine(
                            brush = Brush.horizontalGradient(
                                0f to Color.Transparent,
                                0.5f to Color.White.copy(alpha = if (isDark) 0.42f else 0.92f),
                                1f to Color.Transparent,
                                startX = topSpanStart,
                                endX = topSpanEnd,
                            ),
                            start = Offset(topSpanStart, inset),
                            end = Offset(topSpanEnd, inset),
                            strokeWidth = 1.25.dp.toPx(),
                            cap = androidx.compose.ui.graphics.StrokeCap.Round,
                        )
                    }
                    .pointerInput(Unit) {
                        detectTapGestures { /* block click-through to scrim without merging descendant semantics */ }
                    },
            ) {
                if (title != null || showCloseButton) {
                    // 按住弹窗标题栏同样可直接拖拽移动整个主窗口（双击可切换最大化/还原）
                    WindowDragHandleArea(
                        modifier = Modifier.fillMaxWidth(),
                        onDoubleClick = chromeActions?.onToggleMaximize,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 22.dp, end = 18.dp, top = 18.dp, bottom = if (subtitle != null) 12.dp else 10.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                if (title != null) {
                                    Text(
                                        text = title,
                                        fontFamily = DesktopFontFamily,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = AppleColors.LabelPrimary,
                                    )
                                }
                                if (!subtitle.isNullOrBlank()) {
                                    Text(
                                        text = subtitle,
                                        fontFamily = DesktopFontFamily,
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp,
                                        color = AppleColors.LabelSecondary,
                                    )
                                }
                            }
                            if (showCloseButton) {
                                ModalCloseButton(onClick = onDismissRequest)
                            }
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .padding(
                            start = 22.dp,
                            end = 22.dp,
                            top = if (title != null || showCloseButton) 2.dp else 20.dp,
                            bottom = if (confirmButton != null || dismissButton != null || extraFooterStart != null) 14.dp else 20.dp,
                        ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = content,
                )

                if (confirmButton != null || dismissButton != null || extraFooterStart != null) {
                    HorizontalDivider(
                        color = AppleColors.HairlineBorder.copy(alpha = 0.72f),
                        thickness = 0.7.dp,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 22.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            extraFooterStart?.invoke(this)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            dismissButton?.invoke()
                            confirmButton?.invoke()
                        }
                    }
                }
            }
            WindowEdgeResizeHandles(
                window = dragScope?.window,
                enabled = chromeActions != null && !chromeActions.isMaximized,
            )
        }
    }
}

@Composable
private fun ModalCloseButton(onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val ink = if (hovered) AppleColors.LabelPrimary else AppleColors.LabelSecondary
    val strings = LocalAppStrings.current
    AppTooltip(text = strings.actionClose) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .desktopFluidScale(interaction, hoverScale = 1.12f, pressScale = 0.92f)
                .clip(CircleShape)
                .cursorRevealGlass(
                    shape = CircleShape,
                    fillPeakAlpha = if (AppleColors.isDark) 0.14f else 0.08f,
                    borderPeakAlpha = if (AppleColors.isDark) 0.56f else 0.40f,
                    minRadiusDp = 28.dp,
                    maxRadiusDp = 38.dp,
                )
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(10.dp)) {
                val stroke = 1.4.dp.toPx()
                val pad = 1.dp.toPx()
                drawLine(ink, Offset(pad, pad), Offset(size.width - pad, size.height - pad), stroke, StrokeCap.Round)
                drawLine(ink, Offset(size.width - pad, pad), Offset(pad, size.height - pad), stroke, StrokeCap.Round)
            }
        }
    }
}

/**
 * 统一危险 / 信息二次确认毛玻璃弹窗（替代原生 AlertDialog）。
 */
@Composable
fun DesktopConfirmDialog(
    onDismissRequest: () -> Unit,
    title: String,
    message: String? = null,
    confirmText: String = LocalAppStrings.current.actionConfirm,
    dismissText: String = LocalAppStrings.current.actionCancel,
    danger: Boolean = false,
    confirmEnabled: Boolean = true,
    dismissEnabled: Boolean = true,
    dismissOnClickOutside: Boolean = true,
    onConfirm: () -> Unit,
    body: (@Composable ColumnScope.() -> Unit)? = null,
) {
    DesktopModalDialog(
        onDismissRequest = onDismissRequest,
        title = title,
        width = 420.dp,
        showCloseButton = false,
        dismissOnClickOutside = dismissOnClickOutside,
        confirmButton = {
            if (danger) {
                DesktopDangerPrimaryButton(
                    onClick = onConfirm,
                    enabled = confirmEnabled,
                ) {
                    Text(confirmText)
                }
            } else {
                DesktopPrimaryButton(
                    onClick = onConfirm,
                    enabled = confirmEnabled,
                ) {
                    Text(confirmText)
                }
            }
        },
        dismissButton = {
            DesktopSecondaryButton(
                onClick = onDismissRequest,
                enabled = dismissEnabled,
            ) {
                Text(dismissText)
            }
        },
    ) {
        if (!message.isNullOrBlank()) {
            Text(
                text = message,
                fontFamily = DesktopFontFamily,
                fontSize = 13.sp,
                lineHeight = 20.sp,
                color = AppleColors.LabelSecondary,
            )
        }
        body?.invoke(this)
    }
}

/**
 * 强提示危险主按钮（高对比度警示填充，保留弹簧按压反馈）。
 */
@Composable
fun DesktopDangerPrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val resting = AppleColors.SystemRed
    val hoveredBg = lerp(resting, Color.White, 0.16f)
    val bg by animateColorAsState(
        targetValue = when {
            !enabled -> resting.copy(alpha = 0.42f)
            hovered -> hoveredBg
            else -> resting
        },
        animationSpec = AppMotion.quickTween(),
        label = "danger_primary_bg",
    )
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
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            ProvideTextStyle(
                value = TextStyle(
                    fontFamily = DesktopFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                ),
            ) {
                content()
            }
        }
    }
}

/**
 * 精致紧凑的桌面端文本输入框（替代笨重高挑的 Material 3 OutlinedTextField）：
 * - 清爽顶部外置标签，消除悬浮标签切割边框线条感
 * - 柔和凹陷内井底色 + 聚焦高光描边与微光晕
 * - 单行默认 36.dp 黄金桌面尺寸，同时完整保留占位符、辅助说明、错误态及密码语义
 */
@Composable
fun DesktopTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    fieldModifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    supportingText: String? = null,
    isError: Boolean = false,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    textStyle: TextStyle = LocalTextStyle.current,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    DesktopTextFieldLayout(
        isEmpty = value.isEmpty(),
        modifier = modifier,
        label = label,
        placeholder = placeholder,
        supportingText = supportingText,
        isError = isError,
        enabled = enabled,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        textStyle = textStyle,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
    ) { mergedStyle, interaction, onFocusChange, decorationBox ->
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            readOnly = readOnly,
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            visualTransformation = visualTransformation,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            textStyle = mergedStyle,
            interactionSource = interaction,
            cursorBrush = SolidColor(if (isError) AppleColors.DangerText else AppleColors.Accent),
            modifier = fieldModifier
                .fillMaxWidth()
                .onFocusChanged { onFocusChange(it.isFocused) },
            decorationBox = decorationBox,
        )
    }
}

/**
 * 支持选区控制（如重命名弹窗默认全选）的桌面端标准输入框重载。
 */
@Composable
fun DesktopTextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    fieldModifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    supportingText: String? = null,
    isError: Boolean = false,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    textStyle: TextStyle = LocalTextStyle.current,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    DesktopTextFieldLayout(
        isEmpty = value.text.isEmpty(),
        modifier = modifier,
        label = label,
        placeholder = placeholder,
        supportingText = supportingText,
        isError = isError,
        enabled = enabled,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        textStyle = textStyle,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
    ) { mergedStyle, interaction, onFocusChange, decorationBox ->
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            readOnly = readOnly,
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            visualTransformation = visualTransformation,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            textStyle = mergedStyle,
            interactionSource = interaction,
            cursorBrush = SolidColor(if (isError) AppleColors.DangerText else AppleColors.Accent),
            modifier = fieldModifier
                .fillMaxWidth()
                .onFocusChanged { onFocusChange(it.isFocused) },
            decorationBox = decorationBox,
        )
    }
}

@Composable
private fun DesktopTextFieldLayout(
    isEmpty: Boolean,
    modifier: Modifier,
    label: String?,
    placeholder: String?,
    supportingText: String?,
    isError: Boolean,
    enabled: Boolean,
    singleLine: Boolean,
    minLines: Int,
    maxLines: Int,
    textStyle: TextStyle,
    leadingIcon: (@Composable () -> Unit)?,
    trailingIcon: (@Composable () -> Unit)?,
    fieldSlot: @Composable (
        mergedStyle: TextStyle,
        interaction: MutableInteractionSource,
        onFocusChange: (Boolean) -> Unit,
        decorationBox: @Composable (@Composable () -> Unit) -> Unit,
    ) -> Unit,
) {
    val isDark = AppleColors.isDark
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }

    val wellBg by animateColorAsState(
        targetValue = when {
            !enabled -> AppleColors.SurfaceElevated.copy(alpha = 0.55f)
            focused -> AppleColors.InputWellFocused
            hovered -> AppleColors.InputWellHover
            else -> AppleColors.InputWell
        },
        animationSpec = AppMotion.quickTween(),
        label = "textfield_bg",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            isError -> AppleColors.DangerText
            focused -> AppleColors.Accent
            hovered && enabled -> AppleColors.HairlineBorderLight
            else -> AppleColors.HairlineBorderLight.copy(alpha = if (isDark) 0.72f else 0.85f)
        },
        animationSpec = AppMotion.quickTween(),
        label = "textfield_border",
    )

    val mergedStyle = textStyle.merge(
        TextStyle(
            fontFamily = DesktopFontFamily,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            color = if (enabled) AppleColors.LabelPrimary else AppleColors.LabelTertiary,
        ),
    )

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                fontFamily = DesktopFontFamily,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = if (isError) AppleColors.DangerText else AppleColors.LabelSecondary,
            )
        }

        val fieldShape = RoundedCornerShape(10.dp)
        val minHeight = if (singleLine) 34.dp else (minLines.coerceAtLeast(2) * 20 + 16).dp
        fieldSlot(mergedStyle, interaction, { focused = it }) { innerTextField ->
            val haloColor = AppleColors.Accent.copy(alpha = if (isDark) 0.22f else 0.16f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(2.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = minHeight)
                        .drawBehind {
                            if (focused && !isError) {
                                val inset = (-1).dp.toPx()
                                val radius = 11.dp.toPx()
                                drawRoundRect(
                                    color = haloColor,
                                    topLeft = Offset(inset, inset),
                                    size = Size(size.width - inset * 2f, size.height - inset * 2f),
                                    cornerRadius = CornerRadius(radius, radius),
                                    style = Stroke(width = 2.dp.toPx()),
                                )
                            }
                        }
                        .clip(fieldShape)
                        .background(wellBg)
                        .border(if (focused || isError) 1.2.dp else 0.85.dp, borderColor, fieldShape)
                        .padding(horizontal = 11.dp, vertical = if (singleLine) 6.5.dp else 8.5.dp),
                    verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (leadingIcon != null) {
                        Box(contentAlignment = Alignment.Center) { leadingIcon() }
                    }
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
                    ) {
                        if (isEmpty && !placeholder.isNullOrBlank()) {
                            Text(
                                text = placeholder,
                                style = mergedStyle.copy(color = AppleColors.LabelTertiary),
                                maxLines = if (singleLine) 1 else maxLines,
                            )
                        }
                        innerTextField()
                    }
                    if (trailingIcon != null) {
                        Box(contentAlignment = Alignment.Center) { trailingIcon() }
                    }
                }
            }
        }

        if (!supportingText.isNullOrBlank()) {
            Text(
                text = supportingText,
                fontFamily = DesktopFontFamily,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = if (isError) AppleColors.DangerText else AppleColors.LabelSecondary,
            )
        }
    }
}

/**
 * 剪辑暗黑工作室专用紧凑文本输入框（适配 EditorColors 色彩令牌）。
 */
@Composable
fun StudioTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    singleLine: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(9.dp)
    val style = TextStyle(
        fontFamily = DesktopFontFamily,
        fontSize = 12.5.sp,
        color = EditorColors.TextPrimary,
    )
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = singleLine,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        textStyle = style,
        cursorBrush = SolidColor(EditorColors.Accent),
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused },
        decorationBox = { inner ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 34.dp)
                    .clip(shape)
                    .background(if (focused) EditorColors.Raised else EditorColors.InputBackground)
                    .border(
                        width = if (focused) 1.2.dp else 0.8.dp,
                        color = if (focused) EditorColors.Accent else EditorColors.Divider,
                        shape = shape,
                    )
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty() && !placeholder.isNullOrBlank()) {
                    Text(placeholder, style = style.copy(color = EditorColors.TextSecondary.copy(alpha = 0.85f)))
                }
                inner()
            }
        },
    )
}
