package com.liverec.desktop.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.i18n.MonitorStrings
import com.liverec.desktop.ui.i18n.monitorStringsFor
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.TabularNumberStyle
import java.util.Locale
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * 桌面端通用精细时长选择器的基本单位。
 */
enum class DurationUnit(
    val shortLabel: String,
    val fullLabel: String,
    val defaultStep: Int,
    val largeStep: Int,
) {
    SECONDS("秒", "秒", defaultStep = 5, largeStep = 30),
    MINUTES("分", "分钟", defaultStep = 5, largeStep = 30),
    DAYS("天", "天", defaultStep = 1, largeStep = 7);

    fun localizedShortLabel(ms: MonitorStrings): String = when (this) {
        SECONDS -> ms.pickerUnitSecShort
        MINUTES -> ms.pickerUnitMinShort
        DAYS -> ms.pickerUnitDayShort
    }
}

private val COLON_DURATION_REGEX = Regex("""^(\d+)\s*:\s*(\d+)$""")
private val CN_MIN_SEC_REGEX = Regex("""^(\d+(?:\.\d+)?)\s*(?:分钟|分|min|m)\s*(?:(\d+)\s*(?:秒|sec|s)?)?$""", RegexOption.IGNORE_CASE)
private val CN_SEC_REGEX = Regex("""^(\d+(?:\.\d+)?)\s*(?:秒|sec|s)$""", RegexOption.IGNORE_CASE)
private val CN_HOUR_MIN_REGEX = Regex("""^(\d+(?:\.\d+)?)\s*(?:小时|时|hr|h)\s*(?:(\d+)\s*(?:分钟|分|min|m)?)?$""", RegexOption.IGNORE_CASE)
private val CN_MIN_ONLY_REGEX = Regex("""^(\d+(?:\.\d+)?)\s*(?:分钟|分|min|m)$""", RegexOption.IGNORE_CASE)
private val CN_DAY_ONLY_REGEX = Regex("""^(\d+(?:\.\d+)?)\s*(?:天|日|days|day|d)$""", RegexOption.IGNORE_CASE)
private val SIGNED_NUMBER_REGEX = Regex("""^(-?\d+(?:\.\d+)?)$""")

private fun normalizeDurationRawText(raw: String): String {
    val sb = StringBuilder(raw.length)
    for (ch in raw.trim()) {
        when (ch) {
            in '０'..'９' -> sb.append(('0'.code + (ch.code - '０'.code)).toChar())
            '：' -> sb.append(':')
            '．', '。' -> sb.append('.')
            '－', '—', '−' -> sb.append('-')
            else -> sb.append(ch)
        }
    }
    return sb.toString().trim()
}

/**
 * 解析自定义时长文本为目标单位 [unit] 的整数值（无法识别或空白时返回 `null`，避免清空输入框误写 0）。
 *
 * - [DurationUnit.SECONDS]：支持纯秒数（如 `90`）、`分:秒`（如 `1:30` / `1：30`）、`2分` / `1分30秒` / `90s`；
 *   当 [inputInMinutes] 为 `true` 时，纯数字（支持小数如 `1.5`）按分钟换算为秒。
 * - [DurationUnit.MINUTES]：支持纯分钟数及 `1.5小时` / `1小时30分`。
 * - [DurationUnit.DAYS]：支持纯天数及 `30天`。
 */
fun parseDurationInput(
    raw: String,
    unit: DurationUnit,
    inputInMinutes: Boolean = false,
): Int? {
    val normalized = normalizeDurationRawText(raw)
    if (normalized.isEmpty()) return null

    fun safeRoundToInt(value: Double): Int? {
        if (value.isNaN()) return null
        if (value == Double.POSITIVE_INFINITY) return Int.MAX_VALUE
        if (value == Double.NEGATIVE_INFINITY) return Int.MIN_VALUE
        val rounded = round(value)
        return rounded.coerceIn(Int.MIN_VALUE.toDouble(), Int.MAX_VALUE.toDouble()).toInt()
    }

    return when (unit) {
        DurationUnit.SECONDS -> {
            COLON_DURATION_REGEX.matchEntire(normalized)?.let { match ->
                val minutes = match.groupValues[1].toDoubleOrNull() ?: return null
                val seconds = match.groupValues[2].toDoubleOrNull() ?: return null
                return safeRoundToInt(minutes * 60.0 + seconds)
            }
            CN_MIN_SEC_REGEX.matchEntire(normalized)?.let { match ->
                val minutes = match.groupValues[1].toDoubleOrNull() ?: return null
                val extraSec = match.groupValues[2].takeIf { it.isNotEmpty() }?.let { it.toDoubleOrNull() ?: return null } ?: 0.0
                return safeRoundToInt(minutes * 60.0 + extraSec)
            }
            CN_SEC_REGEX.matchEntire(normalized)?.let { match ->
                val seconds = match.groupValues[1].toDoubleOrNull() ?: return null
                return safeRoundToInt(seconds)
            }
            SIGNED_NUMBER_REGEX.matchEntire(normalized)?.let { match ->
                val number = match.groupValues[1].toDoubleOrNull() ?: return null
                val scaled = if (inputInMinutes) number * 60.0 else number
                return safeRoundToInt(scaled)
            }
            null
        }
        DurationUnit.MINUTES -> {
            CN_HOUR_MIN_REGEX.matchEntire(normalized)?.let { match ->
                val hours = match.groupValues[1].toDoubleOrNull() ?: return null
                val extraMin = match.groupValues[2].takeIf { it.isNotEmpty() }?.let { it.toDoubleOrNull() ?: return null } ?: 0.0
                return safeRoundToInt(hours * 60.0 + extraMin)
            }
            CN_MIN_ONLY_REGEX.matchEntire(normalized)?.let { match ->
                val minutes = match.groupValues[1].toDoubleOrNull() ?: return null
                return safeRoundToInt(minutes)
            }
            SIGNED_NUMBER_REGEX.matchEntire(normalized)?.let { match ->
                val number = match.groupValues[1].toDoubleOrNull() ?: return null
                return safeRoundToInt(number)
            }
            null
        }
        DurationUnit.DAYS -> {
            CN_DAY_ONLY_REGEX.matchEntire(normalized)?.let { match ->
                val days = match.groupValues[1].toDoubleOrNull() ?: return null
                return safeRoundToInt(days)
            }
            SIGNED_NUMBER_REGEX.matchEntire(normalized)?.let { match ->
                val number = match.groupValues[1].toDoubleOrNull() ?: return null
                return safeRoundToInt(number)
            }
            null
        }
    }
}

/**
 * 解析并安全钳位自定义时长输入到 `[minValue, maxValue]`。空白或非数字文本返回 `null`。
 */
fun resolveCustomDuration(
    raw: String,
    unit: DurationUnit,
    inputInMinutes: Boolean,
    minValue: Int,
    maxValue: Int,
): Int? {
    val safeMin = minOf(minValue, maxValue)
    val safeMax = maxOf(minValue, maxValue)
    val parsed = parseDurationInput(raw, unit, inputInMinutes) ?: return null
    return parsed.coerceIn(safeMin, safeMax)
}

/**
 * 格式化边界值或预览值，便于底部范围提示阅读（如 `5 秒`、`20 分钟`、`1 分 30 秒`、`3650 天`）。
 */
fun formatDurationBound(
    value: Int,
    unit: DurationUnit,
    ms: MonitorStrings = monitorStringsFor(AppLanguage.ZH_CN),
): String = when (unit) {
    DurationUnit.SECONDS -> when {
        value < 60 -> ms.unitSeconds(value)
        value % 60 == 0 -> ms.unitMinutes(value / 60)
        else -> ms.unitMinSec(value / 60, value % 60)
    }
    DurationUnit.MINUTES -> ms.unitMinutes(value)
    DurationUnit.DAYS -> ms.pickerUnitDays(value)
}

/**
 * 格式化底部合法范围提示，如 `范围：5 秒 ~ 20 分钟`。
 */
fun formatDurationRangeHint(
    minValue: Int,
    maxValue: Int,
    unit: DurationUnit,
    ms: MonitorStrings = monitorStringsFor(AppLanguage.ZH_CN),
): String {
    val safeMin = minOf(minValue, maxValue)
    val safeMax = maxOf(minValue, maxValue)
    return ms.pickerRangeHint(formatDurationBound(safeMin, unit, ms), formatDurationBound(safeMax, unit, ms))
}

/**
 * 将整数时长格式化为自定义输入框的草稿字符串（切到 `分` 模式时保留精确表示，避免四舍五入丢秒）。
 */
internal fun formatDurationDraft(
    value: Int,
    unit: DurationUnit,
    inputInMinutes: Boolean,
): String = when {
    unit == DurationUnit.SECONDS && inputInMinutes -> when {
        value % 60 == 0 -> (value / 60).toString()
        value % 30 == 0 -> "${value / 60}.5"
        else -> "${value / 60}:${(value % 60).toString().padStart(2, '0')}"
    }
    else -> value.toString()
}

/**
 * 解析并安全钳位数值读数（支持整数与小数），空白或非法输入返回 `null`。
 */
fun parseAndClampNumericReadout(
    raw: String,
    minValue: Double,
    maxValue: Double,
    decimals: Int = 0,
): Double? {
    val normalized = normalizeDurationRawText(raw)
    if (normalized.isEmpty()) return null
    val parsed = normalized.toDoubleOrNull() ?: return null
    if (!parsed.isFinite()) return null
    val safeMin = minOf(minValue, maxValue)
    val safeMax = maxOf(minValue, maxValue)
    val clamped = parsed.coerceIn(safeMin, safeMax)
    val factor = 10.0.pow(decimals.coerceAtLeast(0))
    return (round(clamped * factor) / factor).coerceIn(safeMin, safeMax)
}

/**
 * 通用桌面端精细时长选择器（原生 macOS 紧凑下拉 + 精确输入浮层）：
 * - **收起态**：与 `DesktopDropdown` 同尺寸（`height = 34.dp`），仅展示 `labelFor(selected)`（等宽数字）与下拉箭头，不增加垂直高度；
 * - **展开态 Popover**：顶部直接提供 `− / 精确数字输入 / + / 应用`（支持 `Enter` 提交、`Esc` 关闭、`↑↓` 步进、`Shift+↑↓` 大步进、`1:30` 分秒解析与温和越界提示），
 *   仅当存在无法通过输入数字表达的特殊模式（如 `不限制`、`不切割`、`跟随全局默认`、`跟随回溯时长`、`不续录`）时，才在底部渲染一行极简模式按钮。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopDurationPicker(
    selected: Int,
    presets: List<Int>,
    minValue: Int,
    maxValue: Int,
    unit: DurationUnit,
    labelFor: (Int) -> String,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    step: Int? = null,
    largeStep: Int? = null,
    customSeedValue: Int? = null,
    hintFor: ((Int) -> String?)? = null,
    tagPrefix: String = "duration-picker",
) {
    val ms = LocalAppStrings.current.monitor
    val safeMin = minOf(minValue, maxValue)
    val safeMax = maxOf(minValue, maxValue)
    val effectiveStep = (step ?: when (unit) {
        DurationUnit.SECONDS -> if (safeMax - safeMin <= 60) 1 else unit.defaultStep
        else -> unit.defaultStep
    }).coerceAtLeast(1)
    val effectiveLargeStep = (largeStep ?: when (unit) {
        DurationUnit.SECONDS -> if (safeMax - safeMin <= 60) 5 else unit.largeStep
        else -> unit.largeStep
    }).coerceAtLeast(effectiveStep)
    val supportsMinuteToggle = unit == DurationUnit.SECONDS && safeMax >= 120

    val seedValue = remember(selected, customSeedValue, presets, safeMin, safeMax) {
        when {
            selected in safeMin..safeMax -> selected
            customSeedValue != null -> customSeedValue.coerceIn(safeMin, safeMax)
            else -> presets.firstOrNull { it in safeMin..safeMax } ?: safeMin
        }
    }

    var expanded by remember { mutableStateOf(false) }
    var inputInMinutes by remember { mutableStateOf(false) }
    var draftDirty by remember { mutableStateOf(false) }
    val inputFocusRequester = remember { FocusRequester() }
    var draftField by remember {
        val text = formatDurationDraft(seedValue, unit, inputInMinutes = false)
        mutableStateOf(TextFieldValue(text, selection = TextRange(0, text.length)))
    }
    LaunchedEffect(enabled) {
        if (!enabled) {
            draftDirty = false
            expanded = false
        }
    }

    fun openPopover() {
        draftDirty = false
        inputInMinutes = false
        val initial = formatDurationDraft(seedValue, unit, inputInMinutes = false)
        draftField = TextFieldValue(initial, selection = TextRange(0, initial.length))
        expanded = true
    }

    fun dismissPopover(commitIfDirty: Boolean) {
        val shouldCommit = commitIfDirty && draftDirty
        val resolved = if (shouldCommit) {
            resolveCustomDuration(draftField.text, unit, inputInMinutes, safeMin, safeMax)
        } else {
            null
        }
        draftDirty = false
        expanded = false
        if (resolved != null) {
            onSelect(resolved)
        }
    }

    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val isDark = AppleColors.isDark

    val borderColor by animateColorAsState(
        targetValue = when {
            expanded -> AppleColors.Accent
            hovered && enabled -> AppleColors.HairlineBorderLight
            else -> AppleColors.HairlineBorder
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "duration_picker_border",
    )
    val bgColor by animateColorAsState(
        targetValue = if (hovered && enabled && !expanded) {
            AppleColors.SurfaceElevated.copy(alpha = if (isDark) 0.65f else 0.35f)
        } else {
            AppleColors.CardBackground
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "duration_picker_bg",
    )
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = AppMotion.PressSpring,
        label = "duration_picker_chevron",
    )

    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(AppDimens.HeightControlMedium)
                .desktopPressScale(interaction, enabled = enabled, targetScale = 0.985f)
                .clip(AppDimens.RadiusControl)
                .background(bgColor)
                .border(0.9.dp, borderColor, AppDimens.RadiusControl)
                .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = enabled,
                    role = Role.DropdownList,
                    onClick = {
                        if (expanded) dismissPopover(commitIfDirty = true) else openPopover()
                    },
                )
                .padding(horizontal = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = labelFor(selected),
                style = TabularNumberStyle,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) AppleColors.LabelPrimary else AppleColors.LabelTertiary,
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

        val menuShape = RoundedCornerShape(12.dp)
        DropdownMenu(
            expanded = expanded && enabled,
            onDismissRequest = { dismissPopover(commitIfDirty = true) },
            shape = menuShape,
            containerColor = AppleColors.CardBackground,
            tonalElevation = 0.dp,
            shadowElevation = if (isDark) 16.dp else 10.dp,
            border = BorderStroke(0.85.dp, AppleColors.HairlineBorderLight),
            modifier = Modifier
                .width(286.dp)
                .heightIn(max = 420.dp)
                .testTag("$tagPrefix-popover"),
        ) {
            val parsedRaw = parseDurationInput(draftField.text, unit, inputInMinutes)
            val clampedValue = parsedRaw?.coerceIn(safeMin, safeMax)
            val wasClamped = parsedRaw != null && clampedValue != parsedRaw
            val activeStep = if (unit == DurationUnit.SECONDS && inputInMinutes) 60 else effectiveStep
            val activeLargeStep = if (unit == DurationUnit.SECONDS && inputInMinutes) 300 else effectiveLargeStep

            fun setDraftForValue(value: Int, minutesMode: Boolean = inputInMinutes) {
                val formatted = formatDurationDraft(value, unit, minutesMode)
                draftField = TextFieldValue(formatted, selection = TextRange(formatted.length))
            }

            fun nudgeBy(delta: Int) {
                val base = clampedValue ?: seedValue
                val next = (base + delta).coerceIn(safeMin, safeMax)
                draftDirty = true
                setDraftForValue(next)
            }

            fun switchInputMode(toMinutes: Boolean) {
                if (inputInMinutes == toMinutes) return
                val currentValue = clampedValue ?: seedValue
                inputInMinutes = toMinutes
                setDraftForValue(currentValue, minutesMode = toMinutes)
            }

            fun commitCustom() {
                val resolved = resolveCustomDuration(draftField.text, unit, inputInMinutes, safeMin, safeMax)
                if (resolved != null) {
                    draftDirty = false
                    expanded = false
                    onSelect(resolved)
                }
            }

            LaunchedEffect(expanded) {
                if (expanded) {
                    runCatching { inputFocusRequester.requestFocus() }
                }
            }

            val specialOptions = remember(presets, safeMin, safeMax) {
                presets.distinct().filter { it !in safeMin..safeMax }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        if (event.key == Key.Escape) {
                            dismissPopover(commitIfDirty = false)
                            true
                        } else {
                            false
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // 1. 精确数值输入区（移除纯数字快捷预设墙，展开即直输）
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f).padding(end = 6.dp),
                        ) {
                            Text(
                                text = ms.pickerInputTitle,
                                fontFamily = DesktopFontFamily,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppleColors.LabelSecondary,
                                maxLines = 1,
                            )
                            if (clampedValue != null && unit == DurationUnit.SECONDS && clampedValue >= 60) {
                                Text(
                                    text = "= ${formatDurationBound(clampedValue, unit, ms)}",
                                    style = TabularNumberStyle,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = AppleColors.Accent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (supportsMinuteToggle) {
                            DurationUnitToggle(
                                inputInMinutes = inputInMinutes,
                                secLabel = ms.pickerUnitSecShort,
                                minLabel = ms.pickerUnitMinShort,
                                onToggle = ::switchInputMode,
                                tagPrefix = tagPrefix,
                            )
                        }
                    }

                    val currentForBounds = clampedValue ?: seedValue
                    val canDecrement = currentForBounds > safeMin
                    val canIncrement = currentForBounds < safeMax
                    val canApply = clampedValue != null

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        DurationStepperIconButton(
                            icon = Icons.Default.Remove,
                            contentDescription = ms.pickerDecreaseDesc,
                            enabled = canDecrement,
                            onClick = { nudgeBy(-activeStep) },
                            modifier = Modifier.testTag("$tagPrefix-minus"),
                        )

                        DurationCustomInputBox(
                            value = draftField,
                            onValueChange = { next ->
                                if (next.text.length <= 16) {
                                    if (next.text != draftField.text) draftDirty = true
                                    draftField = next
                                }
                            },
                            unitSuffix = if (unit == DurationUnit.SECONDS && inputInMinutes) ms.pickerUnitMinShort else unit.localizedShortLabel(ms),
                            onCommit = ::commitCustom,
                            onCancel = { dismissPopover(commitIfDirty = false) },
                            onStepUp = { shift -> nudgeBy(if (shift) activeLargeStep else activeStep) },
                            onStepDown = { shift -> nudgeBy(-(if (shift) activeLargeStep else activeStep)) },
                            focusRequester = inputFocusRequester,
                            inputTag = "$tagPrefix-input",
                            modifier = Modifier.weight(1f),
                        )

                        DurationStepperIconButton(
                            icon = Icons.Default.Add,
                            contentDescription = ms.pickerIncreaseDesc,
                            enabled = canIncrement,
                            onClick = { nudgeBy(activeStep) },
                            modifier = Modifier.testTag("$tagPrefix-plus"),
                        )

                        DurationApplyButton(
                            label = ms.pickerApplyLabel,
                            enabled = canApply,
                            onClick = ::commitCustom,
                            modifier = Modifier.testTag("$tagPrefix-apply"),
                        )
                    }

                    // 2. 范围与温和动态提示
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val rangeText = buildString {
                            append(formatDurationRangeHint(safeMin, safeMax, unit, ms))
                            if (wasClamped && clampedValue != null) {
                                append(ms.pickerAutoAdjustedHint(formatDurationBound(clampedValue, unit, ms)))
                            }
                        }
                        Text(
                            text = rangeText,
                            style = TabularNumberStyle,
                            fontSize = 12.sp,
                            lineHeight = 15.sp,
                            color = if (wasClamped) AppleColors.WarningText else AppleColors.LabelTertiary,
                            modifier = Modifier.fillMaxWidth().testTag("$tagPrefix-range"),
                        )

                        val hintTarget = clampedValue ?: selected.takeIf { it in safeMin..safeMax }
                        val warningHint = hintTarget?.let { hintFor?.invoke(it) }?.takeIf { it.isNotBlank() }
                        if (warningHint != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth().testTag("$tagPrefix-hint"),
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Info,
                                    contentDescription = null,
                                    tint = AppleColors.WarningText,
                                    modifier = Modifier.padding(top = 1.5.dp).size(12.dp),
                                )
                                Text(
                                    text = warningHint,
                                    style = TabularNumberStyle,
                                    fontSize = 12.sp,
                                    lineHeight = 15.sp,
                                    color = AppleColors.WarningText,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }

                // 3. 特殊模式切换区（仅当存在数字无法表达的特殊模式时按需显示）
                if (specialOptions.isNotEmpty()) {
                    HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.7.dp)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        specialOptions.forEach { option ->
                            DurationPresetChip(
                                label = labelFor(option),
                                selected = option == selected,
                                onClick = {
                                    draftDirty = false
                                    expanded = false
                                    onSelect(option)
                                },
                                modifier = Modifier.testTag("$tagPrefix-preset-$option"),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DurationPresetChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val chipShape = RoundedCornerShape(8.dp)

    val bg by animateColorAsState(
        targetValue = when {
            selected -> AppleColors.AccentSoft
            hovered -> AppleColors.SurfaceHover
            else -> AppleColors.SurfaceElevated.copy(alpha = 0.72f)
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "duration_preset_bg",
    )
    val border by animateColorAsState(
        targetValue = when {
            selected -> AppleColors.Accent.copy(alpha = 0.42f)
            hovered -> AppleColors.HairlineBorderLight
            else -> AppleColors.HairlineBorder
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "duration_preset_border",
    )
    val ink by animateColorAsState(
        targetValue = when {
            selected -> AppleColors.Accent
            hovered -> AppleColors.LabelPrimary
            else -> AppleColors.LabelSecondary
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "duration_preset_ink",
    )

    Row(
        modifier = modifier
            .height(28.dp)
            .desktopPressScale(interaction, targetScale = 0.96f)
            .clip(chipShape)
            .background(bg)
            .border(0.7.dp, border, chipShape)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (selected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = AppleColors.Accent,
                modifier = Modifier.size(12.dp),
            )
        }
        Text(
            text = label,
            style = TabularNumberStyle,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DurationUnitToggle(
    inputInMinutes: Boolean,
    secLabel: String,
    minLabel: String,
    onToggle: (Boolean) -> Unit,
    tagPrefix: String,
) {
    val trackShape = RoundedCornerShape(7.dp)
    val pillShape = RoundedCornerShape(5.dp)
    Row(
        modifier = Modifier
            .height(24.dp)
            .clip(trackShape)
            .background(AppleColors.SurfaceElevated)
            .border(0.6.dp, AppleColors.HairlineBorder, trackShape)
            .padding(2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        listOf(false to secLabel, true to minLabel).forEach { (isMinutes, label) ->
            val active = inputInMinutes == isMinutes
            val tag = if (isMinutes) "$tagPrefix-unit-minutes" else "$tagPrefix-unit-seconds"
            Box(
                modifier = Modifier
                    .height(20.dp)
                    .clip(pillShape)
                    .background(if (active) AppleColors.CardBackground else Color.Transparent)
                    .then(
                        if (active) Modifier.border(0.5.dp, AppleColors.HairlineBorder, pillShape)
                        else Modifier,
                    )
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Tab,
                        onClick = { onToggle(isMinutes) },
                    )
                    .padding(horizontal = 8.dp)
                    .testTag(tag),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    fontFamily = DesktopFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 13.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) AppleColors.Accent else AppleColors.LabelSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun DurationStepperIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(8.dp)

    val bg by animateColorAsState(
        targetValue = when {
            !enabled -> AppleColors.SurfaceElevated.copy(alpha = 0.45f)
            hovered -> AppleColors.SurfaceHover
            else -> AppleColors.SurfaceElevated
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "duration_stepper_bg",
    )

    Box(
        modifier = modifier
            .size(28.dp)
            .alpha(if (enabled) 1f else 0.48f)
            .desktopPressScale(interaction, enabled = enabled, targetScale = 0.94f)
            .clip(shape)
            .background(bg)
            .border(0.7.dp, AppleColors.HairlineBorder, shape)
            .hoverable(interaction)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) AppleColors.LabelPrimary else AppleColors.LabelTertiary,
            modifier = Modifier.size(14.dp),
        )
    }
}

@Composable
private fun DurationCustomInputBox(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    unitSuffix: String,
    onCommit: () -> Unit,
    onCancel: () -> Unit,
    onStepUp: (shift: Boolean) -> Unit,
    onStepDown: (shift: Boolean) -> Unit,
    focusRequester: FocusRequester,
    inputTag: String,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    val borderColor by animateColorAsState(
        targetValue = if (focused) AppleColors.Accent else AppleColors.HairlineBorderLight,
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "duration_input_border",
    )
    val wellBg = if (focused) AppleColors.CardBackground else AppleColors.SurfaceElevated.copy(alpha = 0.6f)

    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = TabularNumberStyle.copy(
            fontSize = 12.5.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Medium,
            color = AppleColors.LabelPrimary,
            textAlign = TextAlign.Start,
        ),
        cursorBrush = SolidColor(AppleColors.Accent),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Text,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { onCommit() }),
        modifier = modifier
            .height(28.dp)
            .focusRequester(focusRequester)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.Enter, Key.NumPadEnter -> {
                        onCommit()
                        true
                    }
                    Key.Escape -> {
                        onCancel()
                        true
                    }
                    Key.DirectionUp -> {
                        onStepUp(event.isShiftPressed)
                        true
                    }
                    Key.DirectionDown -> {
                        onStepDown(event.isShiftPressed)
                        true
                    }
                    else -> false
                }
            }
            .testTag(inputTag),
        decorationBox = { innerTextField ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .clip(shape)
                    .background(wellBg)
                    .border(if (focused) 1.1.dp else 0.75.dp, borderColor, shape)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    innerTextField()
                }
                Text(
                    text = unitSuffix,
                    fontFamily = DesktopFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 14.sp,
                    color = AppleColors.LabelSecondary,
                    maxLines = 1,
                )
            }
        },
    )
}

@Composable
private fun DurationApplyButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(8.dp)
    val bg by animateColorAsState(
        targetValue = when {
            !enabled -> AppleColors.Accent.copy(alpha = 0.35f)
            hovered -> AppleColors.Accent.copy(alpha = 0.88f)
            else -> AppleColors.Accent
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "duration_apply_bg",
    )
    val fg = MaterialTheme.colorScheme.onPrimary.let { if (enabled) it else it.copy(alpha = 0.72f) }

    Box(
        modifier = modifier
            .width(IntrinsicSize.Max)
            .widthIn(min = 48.dp)
            .height(28.dp)
            .desktopPressScale(interaction, enabled = enabled, targetScale = 0.96f)
            .clip(shape)
            .background(bg)
            .hoverable(interaction)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontFamily = DesktopFontFamily,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * 可点击就地编辑的紧凑数值徽章（用于滑块右上角读数）：
 * - 静止态呈现轻盈的强调色数字（等宽字体），悬停显现柔和底片提示可点；
 * - 点击进入紧凑数字编辑态，支持 `Enter` / 失焦自动按 `[minValue, maxValue]` 钳位提交，`Esc` 取消不改值；
 * - 空白或非法输入不会误写 0。
 */
@Composable
fun EditableNumericReadout(
    value: Double,
    minValue: Double,
    maxValue: Double,
    formattedText: String,
    onCommit: (Double) -> Unit,
    modifier: Modifier = Modifier,
    decimals: Int = 0,
    unitSuffix: String = "",
    step: Double? = null,
    enabled: Boolean = true,
    inputTag: String = "editable-numeric-input",
) {
    var editing by remember { mutableStateOf(false) }
    var draftField by remember { mutableStateOf(TextFieldValue("")) }
    var hasFocused by remember { mutableStateOf(false) }
    var cancelled by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }

    fun formatEditableNumber(v: Double): String = if (decimals <= 0) {
        v.roundToInt().toString()
    } else {
        String.format(Locale.ROOT, "%.${decimals}f", v)
    }

    fun startEditing() {
        if (!enabled) return
        val initial = formatEditableNumber(value)
        draftField = TextFieldValue(initial, selection = TextRange(0, initial.length))
        hasFocused = false
        cancelled = false
        editing = true
    }

    fun commitAndClose() {
        if (!editing) return
        editing = false
        val resolved = parseAndClampNumericReadout(draftField.text, minValue, maxValue, decimals)
        if (resolved != null) {
            onCommit(resolved)
        }
    }

    fun cancelAndClose() {
        cancelled = true
        editing = false
    }

    LaunchedEffect(editing) {
        if (editing) {
            focusRequester.requestFocus()
        }
    }

    if (!editing) {
        val interaction = remember { MutableInteractionSource() }
        val hovered by interaction.collectIsHoveredAsState()
        val shape = RoundedCornerShape(6.dp)
        val bg by animateColorAsState(
            targetValue = if (hovered && enabled) AppleColors.AccentSoft else Color.Transparent,
            animationSpec = tween(AppMotion.QuickDurationMs),
            label = "numeric_readout_bg",
        )
        val border by animateColorAsState(
            targetValue = if (hovered && enabled) AppleColors.Accent.copy(alpha = 0.35f) else Color.Transparent,
            animationSpec = tween(AppMotion.QuickDurationMs),
            label = "numeric_readout_border",
        )

        Box(
            modifier = modifier
                .clip(shape)
                .background(bg)
                .border(0.7.dp, border, shape)
                .hoverable(interaction)
                .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = ::startEditing,
                )
                .padding(horizontal = 6.dp, vertical = 2.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Text(
                text = formattedText,
                style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) AppleColors.Accent else AppleColors.LabelTertiary,
                maxLines = 1,
            )
        }
    } else {
        val shape = RoundedCornerShape(7.dp)
        Row(
            modifier = modifier
                .height(26.dp)
                .clip(shape)
                .background(AppleColors.CardBackground)
                .border(1.1.dp, AppleColors.Accent, shape)
                .padding(horizontal = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            BasicTextField(
                value = draftField,
                onValueChange = { next ->
                    if (next.text.length <= 12) {
                        draftField = next
                    }
                },
                singleLine = true,
                textStyle = TabularNumberStyle.copy(
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                    textAlign = TextAlign.End,
                ),
                cursorBrush = SolidColor(AppleColors.Accent),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { commitAndClose() }),
                modifier = Modifier
                    .widthIn(min = 38.dp, max = 64.dp)
                    .focusRequester(focusRequester)
                    .onFocusChanged { state ->
                        if (state.isFocused) {
                            hasFocused = true
                        } else if (hasFocused && !cancelled) {
                            commitAndClose()
                        }
                    }
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.Enter, Key.NumPadEnter -> {
                                commitAndClose()
                                true
                            }
                            Key.Escape -> {
                                cancelAndClose()
                                true
                            }
                            Key.DirectionUp -> {
                                if (step != null) {
                                    val base = parseAndClampNumericReadout(draftField.text, minValue, maxValue, decimals) ?: value
                                    val next = parseAndClampNumericReadout(
                                        formatEditableNumber(base + step),
                                        minValue,
                                        maxValue,
                                        decimals,
                                    ) ?: base
                                    val txt = formatEditableNumber(next)
                                    draftField = TextFieldValue(txt, selection = TextRange(txt.length))
                                    true
                                } else false
                            }
                            Key.DirectionDown -> {
                                if (step != null) {
                                    val base = parseAndClampNumericReadout(draftField.text, minValue, maxValue, decimals) ?: value
                                    val next = parseAndClampNumericReadout(
                                        formatEditableNumber(base - step),
                                        minValue,
                                        maxValue,
                                        decimals,
                                    ) ?: base
                                    val txt = formatEditableNumber(next)
                                    draftField = TextFieldValue(txt, selection = TextRange(txt.length))
                                    true
                                } else false
                            }
                            else -> false
                        }
                    }
                    .testTag(inputTag),
            )
            if (unitSuffix.isNotBlank()) {
                Spacer(modifier = Modifier.width(1.dp))
                Text(
                    text = unitSuffix.trim(),
                    fontFamily = DesktopFontFamily,
                    fontSize = 12.sp,
                    color = AppleColors.LabelSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}
