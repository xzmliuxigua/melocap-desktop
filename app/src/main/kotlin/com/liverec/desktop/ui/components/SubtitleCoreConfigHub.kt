package com.liverec.desktop.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.AsrEngine
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SubtitleModelConfig
import com.liverec.desktop.translate.BuiltInSubtitleRuntime
import com.liverec.desktop.translate.EngineCatalog
import com.liverec.desktop.translate.LocalAsrModelCatalog
import com.liverec.desktop.translate.ModelPresets
import com.liverec.desktop.translate.SubtitleGlossary
import com.liverec.desktop.translate.SubtitleKeys
import com.liverec.desktop.translate.subtitleTranslationEnabled
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppleColors

/**
 * 语音与字幕二级主控面板（「核心引擎配置」），与移动端 6 行核心架构 1:1 对齐。
 */
@Composable
internal fun SubtitleCoreConfigHub(
    config: MonitorConfig,
    onOpenEnginePicker: () -> Unit,
    onOpenAsrPicker: () -> Unit,
    onOpenGlossary: () -> Unit,
    onToggleRecognizeOnly: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val sub: SubtitleModelConfig = config.subtitleModel
    val terms by SubtitleGlossary.entriesFlow().collectAsState()

    val recognizeOnly = !subtitleTranslationEnabled(config)
    val canonicalProvider = if (recognizeOnly) "NONE" else ModelPresets.canonicalTranslationId(sub.translationProvider)
    val providerName = tr(EngineCatalog.translationDisplayName(canonicalProvider))
    val providerColor = Color(EngineCatalog.translationBrandColor(canonicalProvider))
    val activeKey = SubtitleKeys.getTranslationKeyFor(canonicalProvider, sub.translationProvider)
    val activeSlot = EngineCatalog.resolveTranslationSlot(sub, canonicalProvider)
    val transSummary = when {
        recognizeOnly || canonicalProvider == "NONE" -> tr("已开启仅识别模式，不调用翻译引擎 · 点击调整")
        EngineCatalog.isKeylessTranslation(canonicalProvider) -> tr("{0}免密通道已就绪 · 点击切换/配置", providerName)
        activeKey.isNotBlank() || EngineCatalog.isOpenSourceTranslation(canonicalProvider) ->
            tr("{0} · 点击切换/配置", activeSlot.model.ifBlank { EngineCatalog.defaultModelForTranslation(canonicalProvider) })
        else -> tr("尚未填写 Key · 点击挑选引擎或切换免密通道")
    }

    val isLocalAsr = sub.asrEngine == AsrEngine.SENSEVOICE_LOCAL
    val localPreset = remember(sub.asrLocalModelId) {
        LocalAsrModelCatalog.getPresetById(
            BuiltInSubtitleRuntime.root(),
            sub.asrLocalModelId.ifBlank { LocalAsrModelCatalog.DEFAULT_MODEL_ID },
        )
    }
    val cloudAsrSpec = remember(sub.asrEngine) { EngineCatalog.findCloudAsr(sub.asrEngine) }
    val asrPillLabel = tr(if (isLocalAsr) localPreset.shortName else (cloudAsrSpec?.shortName ?: sub.asrEngine.displayName))
    val asrSummary = if (isLocalAsr) {
        tr("本地离线模型 ({0}) · 零流量 · VAD {1}s 切分", localPreset.architecture.name, sub.vadMaxSpeechSec)
    } else {
        tr("{0} · 云端 API · VAD {1}s", sub.asrModel.ifBlank { cloudAsrSpec?.defaultModel.orEmpty() }, sub.vadMaxSpeechSec)
    }
    val enabledTermsCount = terms.count { it.enabled }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SubtitleSubPageHeader(
            title = tr("核心引擎配置"),
            subtitle = tr("应用内自建语音识别与翻译 · 安装包不预装模型权重"),
            onBack = onBack,
            trailing = {
                SubtitlePillBadge(text = tr("应用内自建"), tint = AppleColors.Accent)
            },
        )

        SubtitleSectionLabel(tr("核心引擎"))

        SubtitleGroupedCard {
            // 1. 翻译大模型
            CoreHubNavigationRow(
                icon = Icons.Outlined.Language,
                iconTint = providerColor,
                title = tr("翻译大模型"),
                pillText = if (recognizeOnly) tr("已跳过") else providerName,
                pillColor = providerColor,
                subtitle = transSummary,
                onClick = onOpenEnginePicker,
            )
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            // 2. 其他引擎
            CoreHubNavigationRow(
                icon = Icons.Outlined.SwapHoriz,
                iconTint = AppleColors.Accent,
                title = tr("其他引擎"),
                pillText = tr("切换 / 配置"),
                pillColor = AppleColors.Accent,
                subtitle = tr("免费通道、云端 API 与局域网模型"),
                onClick = onOpenEnginePicker,
            )
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            // 3. 语音识别 (ASR)
            CoreHubNavigationRow(
                icon = Icons.Outlined.Mic,
                iconTint = AppleColors.SystemGreen,
                title = tr("语音识别 (ASR)"),
                pillText = asrPillLabel,
                pillColor = AppleColors.SystemGreen,
                subtitle = asrSummary,
                onClick = onOpenAsrPicker,
            )
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            // 4. 其他语音识别引擎
            CoreHubNavigationRow(
                icon = Icons.Outlined.SwapHoriz,
                iconTint = AppleColors.SystemGreen,
                title = tr("其他语音识别引擎"),
                pillText = tr("切换 / 配置"),
                pillColor = AppleColors.SystemGreen,
                subtitle = tr("本地离线模型、百炼、硅基流动与兼容接口"),
                onClick = onOpenAsrPicker,
            )
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            // 5. 专业术语库
            CoreHubNavigationRow(
                icon = Icons.AutoMirrored.Outlined.MenuBook,
                iconTint = AppleColors.Accent,
                title = tr("专业术语库"),
                pillText = tr("已生效 {0} 条", enabledTermsCount),
                pillColor = AppleColors.Accent,
                subtitle = tr("共 {0} 条术语 · 专有名词 / 游戏黑话精准对齐", terms.size),
                onClick = onOpenGlossary,
            )
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            // 6. 音视频字幕仅识别不翻译
            val toggleInteraction = remember { MutableInteractionSource() }
            val toggleHovered by toggleInteraction.collectIsHoveredAsState()
            val toggleBg = animateHoverWash(hovered = toggleHovered)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(toggleBg)
                    .hoverable(toggleInteraction)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(interactionSource = toggleInteraction, indication = null) {
                        onToggleRecognizeOnly(!recognizeOnly)
                    }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = tr("音视频字幕仅识别不翻译"),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppleColors.LabelPrimary,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = tr("开启后只跑 ASR 语音转文字，跳过翻译引擎直接输出原文时间轴"),
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = AppleColors.LabelSecondary,
                    )
                }
                DesktopSwitch(
                    checked = recognizeOnly,
                    onCheckedChange = onToggleRecognizeOnly,
                )
            }
        }
    }
}

@Composable
private fun CoreHubNavigationRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    pillText: String,
    pillColor: Color,
    subtitle: String,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val rowBg = animateHoverWash(hovered = hovered)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(iconTint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                    maxLines = 1,
                )
                SubtitlePillBadge(text = pillText, tint = pillColor)
            }
            Text(
                text = subtitle,
                fontSize = 11.5.sp,
                color = AppleColors.LabelSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = AppleColors.LabelTertiary,
            modifier = Modifier.size(18.dp),
        )
    }
}
