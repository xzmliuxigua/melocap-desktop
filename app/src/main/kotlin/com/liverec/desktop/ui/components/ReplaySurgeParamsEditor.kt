package com.liverec.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.INHERIT_SWITCH
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.ReplaySurgeParams
import com.liverec.desktop.data.SWITCH_OFF
import com.liverec.desktop.data.SWITCH_ON
import com.liverec.desktop.data.effectiveSwitch
import com.liverec.desktop.data.formatReplaySurgeParamsSummary
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 弹幕刷屏触发灵敏度 3 项精细滑块编辑器（全局默认与单直播间设置共用，无三档预设概念）。
 */
@Composable
fun ReplaySurgeParamsEditor(
    params: ReplaySurgeParams,
    onChange: (ReplaySurgeParams) -> Unit,
    onReset: () -> Unit,
    canReset: Boolean,
    tagPrefix: String,
    modifier: Modifier = Modifier,
    headerTitle: String = tr("触发条件参数"),
    headerSubtitle: String? = null,
    resetLabel: String = tr("恢复默认"),
    framed: Boolean = false,
) {
    val clean = remember(params) { params.sanitized() }
    val panelShape = RoundedCornerShape(10.dp)
    val containerModifier = if (framed) {
        modifier
            .fillMaxWidth()
            .clip(panelShape)
            .background(AppleColors.SubPanelBackground)
            .border(0.85.dp, AppleColors.HairlineBorderLight, panelShape)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    } else {
        modifier.fillMaxWidth()
    }
    Column(
        modifier = containerModifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!framed) {
            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.7.dp)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f).padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = headerTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                )
                if (!headerSubtitle.isNullOrBlank()) {
                    Text(
                        text = headerSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = AppleColors.LabelSecondary,
                    )
                }
            }
            DesktopSecondaryButton(
                enabled = canReset,
                onClick = onReset,
                modifier = Modifier.testTag("$tagPrefix-reset-default"),
            ) {
                Text(resetLabel)
            }
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.7.dp)

        ReplaySurgeParamSliderRow(
            label = tr("统计时间窗"),
            readout = tr("{0} 秒", clean.windowSeconds),
            helper = tr("统计几秒内突然刷屏"),
            value = clean.windowSeconds.toFloat(),
            valueRange = MonitorConfig.MIN_REPLAY_SURGE_WINDOW_SECONDS.toFloat()..
                MonitorConfig.MAX_REPLAY_SURGE_WINDOW_SECONDS.toFloat(),
            onValueChange = { raw ->
                onChange(clean.copy(windowSeconds = raw.roundToInt()).sanitized())
            },
            sliderTag = "$tagPrefix-window-slider",
            decimals = 0,
            unitSuffix = tr("秒"),
            numericStep = 1.0,
            onCommitNumeric = { v ->
                onChange(clean.copy(windowSeconds = v.roundToInt()).sanitized())
            },
        )

        ReplaySurgeParamSliderRow(
            label = tr("最少弹幕条数"),
            readout = tr("{0} 条", clean.minBurstCount),
            helper = tr("这段时间至少刷满多少条才触发"),
            value = clean.minBurstCount.toFloat(),
            valueRange = MonitorConfig.MIN_REPLAY_SURGE_MIN_BURST_COUNT.toFloat()..
                MonitorConfig.MAX_REPLAY_SURGE_MIN_BURST_COUNT.toFloat(),
            onValueChange = { raw ->
                onChange(clean.copy(minBurstCount = raw.roundToInt()).sanitized())
            },
            sliderTag = "$tagPrefix-burst-slider",
            decimals = 0,
            unitSuffix = tr("条"),
            numericStep = 1.0,
            onCommitNumeric = { v ->
                onChange(clean.copy(minBurstCount = v.roundToInt()).sanitized())
            },
        )

        ReplaySurgeParamSliderRow(
            label = tr("相对平时倍率"),
            readout = tr("{0} 倍", String.format(Locale.ROOT, "%.1f", clean.minMultiplier)),
            helper = tr("比近 1 分钟平时弹幕快几倍才触发"),
            value = clean.minMultiplier.toFloat(),
            valueRange = MonitorConfig.MIN_REPLAY_SURGE_MIN_MULTIPLIER.toFloat()..
                MonitorConfig.MAX_REPLAY_SURGE_MIN_MULTIPLIER.toFloat(),
            onValueChange = { raw ->
                val stepped = (raw * 10f).roundToInt() / 10.0
                onChange(clean.copy(minMultiplier = stepped).sanitized())
            },
            sliderTag = "$tagPrefix-multiplier-slider",
            decimals = 1,
            unitSuffix = tr("倍"),
            numericStep = 0.1,
            onCommitNumeric = { v ->
                onChange(clean.copy(minMultiplier = v).sanitized())
            },
        )
    }
}

@Composable
private fun ReplaySurgeParamSliderRow(
    label: String,
    readout: String,
    helper: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    sliderTag: String,
    decimals: Int,
    unitSuffix: String,
    numericStep: Double,
    onCommitNumeric: (Double) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = AppleColors.LabelPrimary,
            )
            EditableNumericReadout(
                value = value.toDouble(),
                minValue = valueRange.start.toDouble(),
                maxValue = valueRange.endInclusive.toDouble(),
                formattedText = readout,
                onCommit = onCommitNumeric,
                decimals = decimals,
                unitSuffix = unitSuffix,
                step = numericStep,
                inputTag = "$sliderTag-input",
                modifier = Modifier.testTag("$sliderTag-readout"),
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = AppleColors.Accent,
                activeTrackColor = AppleColors.Accent,
                inactiveTrackColor = if (AppleColors.isDark) AppleColors.SurfaceHover else AppleColors.SurfaceElevated,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
                .testTag(sliderTag),
        )
        Text(
            text = helper,
            style = MaterialTheme.typography.bodySmall,
            color = AppleColors.LabelSecondary,
        )
    }
}

/**
 * 单个直播间专属的「弹幕刷屏自动抓拍与触发灵敏度」配置块（用于添加 / 编辑主播弹窗）。
 */
@Composable
fun StreamerReplaySurgeSection(
    autoSave: Int,
    onAutoSaveChange: (Int) -> Unit,
    customEnabled: Boolean,
    onCustomEnabledChange: (Boolean) -> Unit,
    params: ReplaySurgeParams,
    onParamsChange: (ReplaySurgeParams) -> Unit,
    globalAutoSave: Boolean,
    globalParams: ReplaySurgeParams,
    modifier: Modifier = Modifier,
    recordDanmakuEnabled: Boolean = true,
) {
    val language = LocalAppLanguage.current
    val autoOptions = remember { listOf(INHERIT_SWITCH, SWITCH_ON, SWITCH_OFF) }
    val sensitivityOptions = remember { listOf(false, true) }
    val effectiveAuto = effectiveSwitch(autoSave, globalAutoSave)
    val panelShape = RoundedCornerShape(12.dp)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(panelShape)
            .background(AppleColors.SubPanelBackground)
            .border(0.9.dp, AppleColors.HairlineBorderLight, panelShape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = tr("弹幕刷屏自动抓拍（本直播间）"),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = AppleColors.LabelPrimary,
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = tr("自动抓拍"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppleColors.LabelPrimary,
                )
                DesktopSegmentedControl(
                    options = autoOptions,
                    selected = autoSave,
                    labelFor = {
                        when (it) {
                            SWITCH_ON -> I18nCatalog.tr(language, "开启")
                            SWITCH_OFF -> I18nCatalog.tr(language, "关闭")
                            else -> I18nCatalog.tr(language, "跟随全局")
                        }
                    },
                    onSelect = onAutoSaveChange,
                    slotWidth = 72.dp,
                    modifier = Modifier.testTag("streamer-replay-surge-auto-mode"),
                )
            }
            val autoHint = when (autoSave) {
                SWITCH_ON -> tr("本直播间强制开启弹幕刷屏自动抓拍（即使全局关闭也生效）")
                SWITCH_OFF -> tr("本直播间仅保留手动或快捷键保存，不自动抓拍")
                else -> tr("当前跟随全局设置（全局{0}）", if (globalAutoSave) tr("已开启") else tr("已关闭"))
            }
            Text(
                text = autoHint,
                fontSize = 11.sp,
                color = AppleColors.LabelSecondary,
            )
        }

        AnimatedVisibility(
            visible = effectiveAuto,
            enter = fadeIn(tween(180)) + expandVertically(),
            exit = fadeOut(tween(120)) + shrinkVertically(),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!recordDanmakuEnabled) {
                    Text(
                        text = tr("需开启下方「录制直播弹幕」，弹幕刷屏自动抓拍才会生效"),
                        fontSize = 11.5.sp,
                        color = AppleColors.WarningText,
                    )
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.7.dp)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = tr("触发灵敏度"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = AppleColors.LabelPrimary,
                    )
                    DesktopSegmentedControl(
                        options = sensitivityOptions,
                        selected = customEnabled,
                        labelFor = {
                            I18nCatalog.tr(language, if (it) "单独设置本房" else "跟随全局默认")
                        },
                        onSelect = onCustomEnabledChange,
                        slotWidth = 104.dp,
                        modifier = Modifier.testTag("streamer-replay-surge-sensitivity-mode"),
                    )
                }

                if (!customEnabled) {
                    val infoShape = RoundedCornerShape(8.dp)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(infoShape)
                            .background(AppleColors.CardBackground)
                            .border(0.7.dp, AppleColors.HairlineBorder, infoShape)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        val gp = globalParams.sanitized()
                        val summary = tr(
                            "{0} 秒内 ≥{1} 条且 ≥{2} 倍",
                            gp.windowSeconds,
                            gp.minBurstCount,
                            String.format(Locale.ROOT, "%.1f", gp.minMultiplier),
                        )
                        Text(
                            text = tr("当前沿用全局默认：{0}", summary),
                            style = TabularNumberStyle,
                            fontSize = 11.5.sp,
                            color = AppleColors.LabelSecondary,
                        )
                    }
                } else {
                    val standardDefaults = remember { ReplaySurgeParams() }
                    ReplaySurgeParamsEditor(
                        params = params,
                        onChange = onParamsChange,
                        onReset = { onParamsChange(standardDefaults) },
                        canReset = params.sanitized() != standardDefaults,
                        tagPrefix = "streamer-replay-surge",
                        headerTitle = tr("本房间触发灵敏度参数"),
                        headerSubtitle = tr("仅作用于当前直播间，冷清房可适当调低门槛、大房间调高门槛"),
                        resetLabel = tr("恢复默认"),
                        framed = false,
                    )
                }
            }
        }
    }
}
