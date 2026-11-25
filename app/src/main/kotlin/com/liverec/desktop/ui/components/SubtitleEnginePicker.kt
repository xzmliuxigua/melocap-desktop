package com.liverec.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.data.SubtitleModelConfig
import com.liverec.desktop.translate.EngineCatalog
import com.liverec.desktop.translate.ModelPresets
import com.liverec.desktop.translate.OpenSourceMode
import com.liverec.desktop.translate.SubtitleKeys
import com.liverec.desktop.translate.SubtitleTranslator
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SubtitleEnginePicker(
    modelConfig: SubtitleModelConfig,
    recognizeOnly: Boolean,
    selectedProviderId: String,
    onSelectProviderId: (String) -> Unit,
    onOpenModelPicker: (providerId: String, currentModel: String, baseUrl: String, apiKey: String) -> Unit,
    onSaveEngineConfig: (
        providerId: String,
        model: String,
        baseUrl: String,
        apiKey: String,
        thinking: Boolean,
        activate: Boolean,
    ) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val apiEngines = EngineCatalog.API_TRANSLATION_ENGINES
    val openEngines = EngineCatalog.OPEN_SOURCE_TRANSLATION_ENGINES

    var categoryTab by rememberSaveable {
        mutableIntStateOf(if (EngineCatalog.isOpenSourceTranslation(selectedProviderId)) 1 else 0)
    }

    val currentCanonical = ModelPresets.canonicalTranslationId(selectedProviderId)
    val selectedApiSpec = apiEngines.firstOrNull { it.id == currentCanonical } ?: apiEngines.first()
    val selectedOpenSpec = openEngines.firstOrNull { it.id == currentCanonical } ?: openEngines.first()

    val activeCanonical = if (recognizeOnly) "NONE" else ModelPresets.canonicalTranslationId(modelConfig.translationProvider)
    val activeTileId = if (categoryTab == 0) selectedApiSpec.id else selectedOpenSpec.id

    val resolvedSlot = remember(activeTileId, modelConfig) {
        EngineCatalog.resolveTranslationSlot(modelConfig, activeTileId)
    }

    var draftKey by remember(activeTileId) {
        mutableStateOf(SubtitleKeys.getTranslationKeyFor(activeTileId, modelConfig.translationProvider))
    }
    var draftModel by remember(activeTileId, resolvedSlot.model) {
        mutableStateOf(resolvedSlot.model.ifBlank { EngineCatalog.defaultModelForTranslation(activeTileId) })
    }
    var draftBaseUrl by remember(activeTileId, resolvedSlot.baseUrl) {
        mutableStateOf(resolvedSlot.baseUrl.ifBlank { EngineCatalog.defaultBaseUrlForTranslation(activeTileId) })
    }
    var draftThinking by remember(activeTileId, resolvedSlot.thinking) {
        mutableStateOf(resolvedSlot.thinking)
    }

    var isTesting by remember(activeTileId) { mutableStateOf(false) }
    var testBanner by remember(activeTileId) { mutableStateOf<Pair<SubtitleBannerTone, String>?>(null) }
    var guideExpanded by remember(activeTileId) { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SubtitleSubPageHeader(
            title = "翻译引擎选择",
            subtitle = "每个引擎独立记忆专属 API Key、模型与接口地址，随时自由切换",
            onBack = onBack,
        )

        DesktopSegmentedControl(
            options = listOf(0, 1),
            selected = categoryTab,
            labelFor = { tab ->
                if (tab == 0) "商业 API (${apiEngines.size})" else "开源 / 免密 (${openEngines.size})"
            },
            onSelect = { next ->
                categoryTab = next
                if (next == 0 && EngineCatalog.isOpenSourceTranslation(selectedProviderId)) {
                    onSelectProviderId(apiEngines.first().id)
                } else if (next == 1 && !EngineCatalog.isOpenSourceTranslation(selectedProviderId)) {
                    onSelectProviderId(openEngines.first().id)
                }
            },
            fillWidth = true,
        )

        if (categoryTab == 0) {
            SubtitleTwoColumnGrid(items = apiEngines) { spec, tileMod ->
                SubtitleEngineTile(
                    title = spec.shortName,
                    miniSub = spec.highlight,
                    badge = spec.categoryBadge,
                    brandColor = Color(spec.brandColorLong),
                    avatarLetter = spec.badgeText,
                    selected = selectedApiSpec.id == spec.id,
                    inUse = activeCanonical == spec.id,
                    onClick = { onSelectProviderId(spec.id) },
                    modifier = tileMod,
                )
            }
        } else {
            SubtitleTwoColumnGrid(items = openEngines) { spec, tileMod ->
                SubtitleEngineTile(
                    title = spec.shortName,
                    miniSub = spec.highlight,
                    badge = spec.categoryBadge,
                    brandColor = Color(spec.brandColorLong),
                    avatarLetter = spec.badgeText,
                    selected = selectedOpenSpec.id == spec.id,
                    inUse = activeCanonical == spec.id,
                    onClick = { onSelectProviderId(spec.id) },
                    modifier = tileMod,
                )
            }
        }

        SubtitleDetailCard {
            val brandColor: Color
            val displayName: String
            val devLabel: String
            val highlight: String
            val desc: String
            val scenarios: String
            val cost: String

            if (categoryTab == 0) {
                brandColor = Color(selectedApiSpec.brandColorLong)
                displayName = selectedApiSpec.name
                devLabel = selectedApiSpec.developer
                highlight = selectedApiSpec.highlight
                desc = selectedApiSpec.detailText
                scenarios = selectedApiSpec.suitableScenarios
                cost = selectedApiSpec.costDesc
            } else {
                brandColor = Color(selectedOpenSpec.brandColorLong)
                displayName = selectedOpenSpec.name
                devLabel = selectedOpenSpec.developer
                highlight = selectedOpenSpec.highlight
                desc = selectedOpenSpec.detailText
                scenarios = selectedOpenSpec.suitableScenarios
                cost = selectedOpenSpec.costDesc
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SubtitleBrandAvatar(
                    text = if (categoryTab == 0) selectedApiSpec.badgeText else selectedOpenSpec.badgeText,
                    brandColor = brandColor,
                    size = 42.dp,
                    cornerRadius = 11.dp,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = displayName,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppleColors.LabelPrimary,
                        )
                        SubtitlePillBadge(text = devLabel, tint = brandColor)
                    }
                    Text(
                        text = highlight,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppleColors.Accent,
                    )
                }
            }

            Text(
                text = desc,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = AppleColors.LabelSecondary,
            )
            Text(
                text = "适用场景：$scenarios",
                fontSize = 11.5.sp,
                color = AppleColors.LabelPrimary,
            )
            Text(
                text = "资费成本：$cost",
                fontSize = 11.5.sp,
                color = AppleColors.LabelPrimary,
            )

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            val isNoneMode = categoryTab == 1 && selectedOpenSpec.mode == OpenSourceMode.PASSTHROUGH_NONE
            val isKeylessFree = categoryTab == 1 && selectedOpenSpec.mode == OpenSourceMode.KEYLESS_FREE
            val isOllamaLan = categoryTab == 1 && selectedOpenSpec.mode == OpenSourceMode.OLLAMA_LAN

            when {
                isNoneMode -> {
                    SubtitleNoticeBanner(
                        text = "已选择「仅识别(不翻译)」模式：生成字幕时只保留语音识别结果，不发送任何翻译网络请求。",
                        tone = SubtitleBannerTone.INFO,
                    )
                    SubtitleActionPair(
                        secondaryLabel = "返回主页",
                        onSecondary = onBack,
                        primaryLabel = "设为仅识别模式",
                        onPrimary = {
                            onSaveEngineConfig("NONE", "", "", "", false, true)
                            testBanner = SubtitleBannerTone.SUCCESS to "已切换为「仅识别不翻译」模式"
                        },
                    )
                }

                isKeylessFree -> {
                    SubtitleNoticeBanner(
                        text = "免密通道已激活：内置免费通道，无需申请或填写任何 API Key。",
                        tone = SubtitleBannerTone.SUCCESS,
                    )
                    SubtitleActionPair(
                        secondaryLabel = "仅设为当前引擎",
                        onSecondary = {
                            onSaveEngineConfig(selectedOpenSpec.id, "", "", "", false, true)
                            testBanner = SubtitleBannerTone.SUCCESS to "已启用免密通道：${selectedOpenSpec.shortName}"
                        },
                        primaryLabel = "测试连通并启用",
                        primaryLoading = isTesting,
                        onPrimary = {
                            scope.launch {
                                isTesting = true
                                testBanner = SubtitleBannerTone.INFO to "正在测试 ${selectedOpenSpec.shortName} 连通性…"
                                val res = withContext(Dispatchers.IO) {
                                    SubtitleTranslator.testConnection(
                                        providerId = selectedOpenSpec.id,
                                        model = "",
                                        baseUrl = "",
                                        apiKey = "",
                                        targetLang = modelConfig.targetLang,
                                    )
                                }
                                isTesting = false
                                res.onSuccess { msg ->
                                    onSaveEngineConfig(selectedOpenSpec.id, "", "", "", false, true)
                                    testBanner = SubtitleBannerTone.SUCCESS to msg
                                }.onFailure { err ->
                                    testBanner = SubtitleBannerTone.ERROR to "测试失败：${err.message}"
                                }
                            }
                        },
                    )
                }

                else -> {
                    if (isOllamaLan) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(0.8.dp, AppleColors.Accent.copy(alpha = 0.35f), AppDimens.RadiusControl),
                            color = AppleColors.Accent.copy(alpha = 0.08f),
                            shape = AppDimens.RadiusControl,
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "局域网 Ollama / 自建桥接引导",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = AppleColors.LabelPrimary,
                                )
                                Text(
                                    text = selectedOpenSpec.ollamaCommand,
                                    fontSize = 11.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = AppleColors.Accent,
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    DesktopSecondaryButton(
                                        onClick = {
                                            copyToClipboard(selectedOpenSpec.ollamaCommand)
                                            testBanner = SubtitleBannerTone.INFO to "已复制命令到剪贴板"
                                        },
                                    ) {
                                        Text("复制启动命令", fontSize = 11.5.sp)
                                    }
                                    if (selectedOpenSpec.modelScopeUrl.isNotBlank()) {
                                        DesktopSecondaryButton(
                                            onClick = { DesktopUtils.openUrl(selectedOpenSpec.modelScopeUrl) },
                                        ) {
                                            Text("魔搭下载", fontSize = 11.5.sp)
                                        }
                                    }
                                    if (selectedOpenSpec.hfMirrorUrl.isNotBlank()) {
                                        DesktopSecondaryButton(
                                            onClick = { DesktopUtils.openUrl(selectedOpenSpec.hfMirrorUrl) },
                                        ) {
                                            Text("HF 镜像", fontSize = 11.5.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    val keyUrl = if (categoryTab == 0) selectedApiSpec.keyUrl else ""
                    SubtitleSecretField(
                        value = draftKey,
                        onValueChange = { draftKey = it },
                        label = if (isOllamaLan) "访问密钥 / Bearer Token (本地局域网可留空)" else "API Key (仅保存给当前引擎)",
                        placeholder = if (isOllamaLan) "本地部署通常无需填写" else "粘贴 API Key…",
                        actionLabel = if (keyUrl.isNotBlank()) "官网获取 Key" else null,
                        onActionClick = { DesktopUtils.openUrl(keyUrl) },
                    )

                    SubtitleFieldHeader(label = "模型名称（点击进入三级模型选择器）")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(AppDimens.RadiusControl)
                            .background(AppleColors.SurfaceElevated.copy(alpha = 0.65f))
                            .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusControl)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable {
                                onSaveEngineConfig(activeTileId, draftModel, draftBaseUrl, draftKey, draftThinking, false)
                                onOpenModelPicker(activeTileId, draftModel, draftBaseUrl, draftKey)
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = draftModel.ifBlank { EngineCatalog.defaultModelForTranslation(activeTileId) },
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppleColors.LabelPrimary,
                            )
                            Text(
                                text = "点击挑选推荐模型或实时拉取 /v1/models 探测可用性",
                                fontSize = 11.sp,
                                color = AppleColors.LabelSecondary,
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = AppleColors.LabelTertiary,
                            modifier = Modifier.size(18.dp),
                        )
                    }

                    if (categoryTab == 0 && selectedApiSpec.supportsThinkingToggle) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(AppDimens.RadiusControl)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { draftThinking = !draftThinking }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "AI 深度思考模式 (Reasoning)",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AppleColors.LabelPrimary,
                                )
                                Text(
                                    text = "开启更精准但耗时显著增加；直播字幕批量翻译建议关闭",
                                    fontSize = 11.sp,
                                    color = AppleColors.LabelSecondary,
                                )
                            }
                            DesktopSwitch(
                                checked = draftThinking,
                                onCheckedChange = { draftThinking = it },
                            )
                        }
                    }

                    SubtitleLabeledField(
                        value = draftBaseUrl,
                        onValueChange = { draftBaseUrl = it },
                        label = "接口地址 (Base URL)",
                        placeholder = EngineCatalog.defaultBaseUrlForTranslation(activeTileId).ifBlank { "https://..." },
                        actionLabel = "恢复默认",
                        onActionClick = {
                            draftBaseUrl = EngineCatalog.defaultBaseUrlForTranslation(activeTileId)
                        },
                    )

                    SubtitleActionPair(
                        secondaryLabel = "仅保存配置",
                        onSecondary = {
                            onSaveEngineConfig(activeTileId, draftModel, draftBaseUrl, draftKey, draftThinking, true)
                            testBanner = SubtitleBannerTone.SUCCESS to "已保存并启用 $displayName（$draftModel）"
                        },
                        primaryLabel = "保存并测试连接",
                        primaryLoading = isTesting,
                        onPrimary = {
                            scope.launch {
                                isTesting = true
                                testBanner = SubtitleBannerTone.INFO to "正在连接 $displayName 探测模型 $draftModel …"
                                val res = withContext(Dispatchers.IO) {
                                    SubtitleTranslator.testConnection(
                                        providerId = activeTileId,
                                        model = draftModel,
                                        baseUrl = draftBaseUrl,
                                        apiKey = draftKey,
                                        targetLang = modelConfig.targetLang,
                                    )
                                }
                                isTesting = false
                                res.onSuccess { msg ->
                                    onSaveEngineConfig(activeTileId, draftModel, draftBaseUrl, draftKey, draftThinking, true)
                                    testBanner = SubtitleBannerTone.SUCCESS to msg
                                }.onFailure { err ->
                                    testBanner = SubtitleBannerTone.ERROR to "连接失败：${err.message}"
                                }
                            }
                        },
                    )
                }
            }

            testBanner?.let { (tone, msg) ->
                SubtitleNoticeBanner(text = msg, tone = tone)
            }

            val guideSteps = if (categoryTab == 0) selectedApiSpec.keyGuideSteps else selectedOpenSpec.guideSteps
            if (guideSteps.isNotEmpty()) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusControl),
                    color = AppleColors.SurfaceElevated.copy(alpha = 0.45f),
                    shape = AppDimens.RadiusControl,
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { guideExpanded = !guideExpanded }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "$displayName 申请与配置指南",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppleColors.LabelPrimary,
                            )
                            Icon(
                                imageVector = if (guideExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                contentDescription = null,
                                tint = AppleColors.LabelSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        AnimatedVisibility(visible = guideExpanded) {
                            Column(
                                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                guideSteps.forEachIndexed { idx, step ->
                                    Text(
                                        text = "${idx + 1}. $step",
                                        fontSize = 11.5.sp,
                                        lineHeight = 17.sp,
                                        color = AppleColors.LabelSecondary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
