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
import com.liverec.desktop.translate.BuiltInSubtitleState
import com.liverec.desktop.translate.BuiltInSubtitleStatus
import com.liverec.desktop.translate.EngineCatalog
import com.liverec.desktop.translate.LocalAsrModelCatalog
import com.liverec.desktop.translate.ModelPresets
import com.liverec.desktop.translate.SubtitleGlossary
import com.liverec.desktop.translate.SubtitleKeys
import com.liverec.desktop.translate.subtitleTranslationEnabled
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.StatusColors

/**
 * 语音与字幕二级主控面板（「核心引擎配置」），聚焦语音识别、翻译大模型、术语库与仅识别模式。
 */
@Composable
internal fun SubtitleCoreConfigHub(
    config: MonitorConfig,
    engineState: BuiltInSubtitleState? = null,
    onOpenEnginePicker: () -> Unit,
    onOpenAsrPicker: () -> Unit,
    onOpenGlossary: () -> Unit,
    onToggleRecognizeOnly: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val sub: SubtitleModelConfig = config.subtitleModel
    val terms by SubtitleGlossary.entriesFlow().collectAsState()
    val keyRevision by SubtitleKeys.revision.collectAsState()

    val recognizeOnly = !subtitleTranslationEnabled(config)
    val canonicalProvider = if (recognizeOnly) "NONE" else ModelPresets.canonicalTranslationId(sub.translationProvider)
    val providerName = tr(EngineCatalog.translationDisplayName(canonicalProvider))
    val providerColor = Color(EngineCatalog.translationBrandColor(canonicalProvider))
    val activeKey = remember(canonicalProvider, sub.translationProvider, keyRevision) {
        SubtitleKeys.getTranslationKeyFor(canonicalProvider, sub.translationProvider)
    }
    val usingSharedTransKey = remember(canonicalProvider, keyRevision) {
        SubtitleKeys.isUsingSharedTranslationKey(canonicalProvider)
    }
    val activeSlot = EngineCatalog.resolveTranslationSlot(sub, canonicalProvider)
    val transSummary = when {
        recognizeOnly || canonicalProvider == "NONE" -> tr("已开启仅识别模式，不调用翻译引擎 · 点击切换或配置")
        EngineCatalog.isKeylessTranslation(canonicalProvider) -> tr("{0}免密通道已就绪 · 点击切换免费通道、API 或局域网模型", providerName)
        activeKey.isNotBlank() && usingSharedTransKey ->
            tr("{0}（已自动复用 ASR Key）· 点击切换或配置", activeSlot.model.ifBlank { EngineCatalog.defaultModelForTranslation(canonicalProvider) })
        activeKey.isNotBlank() || EngineCatalog.isOpenSourceTranslation(canonicalProvider) ->
            tr("{0} · 点击切换商业 API、局域网模型或免密通道", activeSlot.model.ifBlank { EngineCatalog.defaultModelForTranslation(canonicalProvider) })
        else -> tr("尚未填写 Key · 点击挑选引擎或切换免密通道")
    }

    val isLocalAsr = config.subtitleEngineMode != "cloud" && sub.asrEngine == AsrEngine.SENSEVOICE_LOCAL
    val localPreset = remember(sub.asrLocalModelId) {
        LocalAsrModelCatalog.getPresetById(
            BuiltInSubtitleRuntime.root(),
            sub.asrLocalModelId.ifBlank { LocalAsrModelCatalog.DEFAULT_MODEL_ID },
        )
    }
    val resolvedCloud = remember(config.subtitleModel, config.subtitleAsrApiUrl, config.subtitleAsrModel) {
        EngineCatalog.resolveEffectiveCloudAsr(config)
    }
    val asrBaseLabel = tr(if (isLocalAsr) localPreset.shortName else (resolvedCloud.spec?.shortName ?: resolvedCloud.engine.displayName))
    val asrReadyTint = when (engineState?.status) {
        null, BuiltInSubtitleStatus.READY -> AppleColors.SystemGreen
        BuiltInSubtitleStatus.FFMPEG_MISSING -> AppleColors.DangerText
        BuiltInSubtitleStatus.DISABLED -> AppleColors.LabelSecondary
        else -> StatusColors.Queued
    }
    val asrPillLabel = when (engineState?.status) {
        BuiltInSubtitleStatus.RUNTIME_MISSING -> tr("{0} · 缺引擎", asrBaseLabel)
        BuiltInSubtitleStatus.MODEL_MISSING -> tr("{0} · 待导入模型", asrBaseLabel)
        BuiltInSubtitleStatus.CLOUD_CONFIG_MISSING -> tr("{0} · 待配置", asrBaseLabel)
        else -> asrBaseLabel
    }
    val asrSummary = if (isLocalAsr) {
        tr("本地离线 6 套模型（与手机版通用）· VAD {0}s 切分 · 点击下载/导入", sub.vadMaxSpeechSec)
    } else {
        val usingSharedAsrKey = remember(resolvedCloud.engine.id, keyRevision) {
            SubtitleKeys.isUsingSharedAsrKey(resolvedCloud.engine.id)
        }
        val keyHint = if (usingSharedAsrKey) tr("（已复用翻译 Key）") else ""
        tr("{0}{1} · 云端 API · VAD {2}s · 点击切换或测试连接", resolvedCloud.model, keyHint, sub.vadMaxSpeechSec)
    }
    val enabledTermsCount = terms.count { it.enabled }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SubtitleSubPageHeader(
            title = tr("核心引擎配置"),
            subtitle = tr("先配语音识别 (ASR)，按需开启双语翻译与术语校正"),
            onBack = onBack,
            trailing = {
                SubtitlePillBadge(text = tr("应用内自建"), tint = AppleColors.Accent)
            },
        )

        SubtitleSectionLabel(tr("核心引擎"))

        SubtitleGroupedCard {
            // 1. 语音识别 (ASR)
            CoreHubNavigationRow(
                icon = Icons.Outlined.Mic,
                iconTint = asrReadyTint,
                title = tr("语音识别 (ASR)"),
                pillText = asrPillLabel,
                pillColor = asrReadyTint,
                subtitle = asrSummary,
                onClick = onOpenAsrPicker,
            )
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            // 2. 翻译大模型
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

            // 3. 专业术语库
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

            // 4. 音视频字幕仅识别不翻译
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
