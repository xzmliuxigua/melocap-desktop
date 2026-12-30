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
import androidx.compose.runtime.collectAsState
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
import com.liverec.desktop.translate.LocalAsrModelCatalog
import com.liverec.desktop.translate.ModelPresets
import com.liverec.desktop.translate.OpenSourceMode
import com.liverec.desktop.translate.SubtitleKeys
import com.liverec.desktop.translate.SubtitleTranslator
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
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
    val language = LocalAppLanguage.current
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

    val keyRevision by SubtitleKeys.revision.collectAsState()
    val resolvedKey = remember(activeTileId, modelConfig.translationProvider, keyRevision) {
        SubtitleKeys.getTranslationKeyFor(activeTileId, modelConfig.translationProvider)
    }
    var draftKey by remember(activeTileId, keyRevision) {
        mutableStateOf(resolvedKey)
    }
    var keyEdited by remember(activeTileId, keyRevision) { mutableStateOf(false) }
    val usingSharedTransKey = remember(activeTileId, keyRevision) {
        SubtitleKeys.isUsingSharedTranslationKey(activeTileId)
    }
    val hasSharedAsrPartner = remember(activeTileId) {
        com.liverec.desktop.translate.SubtitleKeyStore.sharedPartnerAsrForTranslation(activeTileId) != null
    }
    fun keyToPersist(): String =
        if (usingSharedTransKey && !keyEdited) "" else draftKey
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
            title = tr("翻译引擎选择"),
            subtitle = tr("每个引擎独立记忆专属 API Key、模型与接口地址，随时自由切换"),
            onBack = onBack,
        )

        DesktopSegmentedControl(
            options = listOf(0, 1),
            selected = categoryTab,
            labelFor = { tab ->
                if (tab == 0) I18nCatalog.format(language, "商业 API ({0})", apiEngines.size)
                else I18nCatalog.format(language, "开源 / 免密 ({0})", openEngines.size)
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
                    title = tr(spec.shortName),
                    miniSub = tr(spec.highlight),
                    badge = tr(spec.categoryBadge),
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
                    title = tr(spec.shortName),
                    miniSub = tr(spec.highlight),
                    badge = tr(spec.categoryBadge),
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
                displayName = tr(selectedApiSpec.name)
                devLabel = tr(selectedApiSpec.developer)
                highlight = tr(selectedApiSpec.highlight)
                desc = tr(selectedApiSpec.detailText)
                scenarios = tr(selectedApiSpec.suitableScenarios)
                cost = tr(selectedApiSpec.costDesc)
            } else {
                brandColor = Color(selectedOpenSpec.brandColorLong)
                displayName = tr(selectedOpenSpec.name)
                devLabel = tr(selectedOpenSpec.developer)
                highlight = tr(selectedOpenSpec.highlight)
                desc = tr(selectedOpenSpec.detailText)
                scenarios = tr(selectedOpenSpec.suitableScenarios)
                cost = tr(selectedOpenSpec.costDesc)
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
                        fontSize = 12.sp,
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
                text = tr("适用场景：{0}", scenarios),
                fontSize = 12.sp,
                color = AppleColors.LabelPrimary,
            )
            Text(
                text = tr("资费成本：{0}", cost),
                fontSize = 12.sp,
                color = AppleColors.LabelPrimary,
            )

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            val isNoneMode = categoryTab == 1 && selectedOpenSpec.mode == OpenSourceMode.PASSTHROUGH_NONE
            val isKeylessFree = categoryTab == 1 && selectedOpenSpec.mode == OpenSourceMode.KEYLESS_FREE
            val isOllamaLan = categoryTab == 1 && selectedOpenSpec.mode == OpenSourceMode.OLLAMA_LAN

            when {
                isNoneMode -> {
                    SubtitleNoticeBanner(
                        text = tr("已选择「仅识别(不翻译)」模式：生成字幕时只保留语音识别结果，不发送任何翻译网络请求。"),
                        tone = SubtitleBannerTone.INFO,
                    )
                    SubtitleActionPair(
                        secondaryLabel = tr("返回主页"),
                        onSecondary = onBack,
                        primaryLabel = tr("设为仅识别模式"),
                        onPrimary = {
                            onSaveEngineConfig("NONE", "", "", "", false, true)
                            testBanner = SubtitleBannerTone.SUCCESS to I18nCatalog.tr(language, "已切换为「仅识别不翻译」模式")
                        },
                    )
                }

                isKeylessFree -> {
                    val localizedShort = tr(selectedOpenSpec.shortName)
                    SubtitleNoticeBanner(
                        text = tr("免密通道已激活：内置免费通道，无需申请或填写任何 API Key。"),
                        tone = SubtitleBannerTone.SUCCESS,
                    )
                    SubtitleActionPair(
                        secondaryLabel = tr("仅设为当前引擎"),
                        onSecondary = {
                            onSaveEngineConfig(selectedOpenSpec.id, "", "", "", false, true)
                            testBanner = SubtitleBannerTone.SUCCESS to I18nCatalog.format(language, "已启用免密通道：{0}", localizedShort)
                        },
                        primaryLabel = tr("测试连通并启用"),
                        primaryLoading = isTesting,
                        onPrimary = {
                            scope.launch {
                                isTesting = true
                                testBanner = SubtitleBannerTone.INFO to I18nCatalog.format(language, "正在测试 {0} 连通性…", localizedShort)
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
                                    testBanner = SubtitleBannerTone.ERROR to I18nCatalog.format(language, "测试失败：{0}", err.message.orEmpty())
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
                                    text = tr("局域网 Ollama / 自建桥接引导"),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = AppleColors.LabelPrimary,
                                )
                                Text(
                                    text = selectedOpenSpec.ollamaCommand,
                                    fontSize = 12.sp,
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
                                            testBanner = SubtitleBannerTone.INFO to I18nCatalog.tr(language, "已复制命令到剪贴板")
                                        },
                                    ) {
                                        Text(tr("复制启动命令"), fontSize = 12.sp)
                                    }
                                    DesktopSecondaryButton(
                                        onClick = { DesktopUtils.openUrl(EngineCatalog.OLLAMA_DOWNLOAD_URL) },
                                    ) {
                                        Text(tr("Ollama 官网下载"), fontSize = 12.sp)
                                    }
                                    DesktopSecondaryButton(
                                        onClick = { DesktopUtils.openUrl(LocalAsrModelCatalog.BACKUP_QUARK_URL) },
                                    ) {
                                        Text(tr("夸克网盘"), fontSize = 12.sp)
                                    }
                                    if (selectedOpenSpec.modelScopeUrl.isNotBlank()) {
                                        DesktopSecondaryButton(
                                            onClick = { DesktopUtils.openUrl(selectedOpenSpec.modelScopeUrl) },
                                        ) {
                                            Text(tr("魔搭下载"), fontSize = 12.sp)
                                        }
                                    }
                                    if (selectedOpenSpec.hfMirrorUrl.isNotBlank()) {
                                        DesktopSecondaryButton(
                                            onClick = { DesktopUtils.openUrl(selectedOpenSpec.hfMirrorUrl) },
                                        ) {
                                            Text(tr("HF 镜像"), fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    val keyUrl = if (categoryTab == 0) selectedApiSpec.keyUrl else ""
                    SubtitleSecretField(
                        value = draftKey,
                        onValueChange = {
                            draftKey = it
                            keyEdited = true
                        },
                        label = if (isOllamaLan) tr("访问密钥 / Bearer Token (本地局域网可留空)") else tr("API Key (按引擎保存)"),
                        placeholder = if (isOllamaLan) tr("本地部署通常无需填写") else tr("粘贴 API Key…"),
                        actionLabel = if (keyUrl.isNotBlank()) tr("官网获取 Key") else null,
                        onActionClick = { DesktopUtils.openUrl(keyUrl) },
                    )
                    if (usingSharedTransKey) {
                        Text(
                            text = tr("已自动复用「语音识别 (ASR)」中保存的同服务商 Key；如需单独指定请在此直接覆盖保存。"),
                            fontSize = 11.5.sp,
                            color = AppleColors.SuccessText,
                        )
                    } else if (hasSharedAsrPartner) {
                        Text(
                            text = tr("此服务商支持与「语音识别 (ASR)」共用同一把 Key，任填一处即可生效。"),
                            fontSize = 11.5.sp,
                            color = AppleColors.LabelSecondary,
                        )
                    }

                    SubtitleFieldHeader(label = tr("模型名称（点击进入三级模型选择器）"))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(AppDimens.RadiusControl)
                            .background(AppleColors.SurfaceElevated.copy(alpha = 0.65f))
                            .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusControl)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable {
                                onSaveEngineConfig(activeTileId, draftModel, draftBaseUrl, keyToPersist(), draftThinking, false)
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
                                text = tr("点击挑选推荐模型或实时拉取 /v1/models 探测可用性"),
                                fontSize = 12.sp,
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
                                    text = tr("AI 深度思考模式 (Reasoning)"),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AppleColors.LabelPrimary,
                                )
                                Text(
                                    text = tr("开启更精准但耗时显著增加；直播字幕批量翻译建议关闭"),
                                    fontSize = 12.sp,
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
                        label = tr("接口地址 (Base URL)"),
                        placeholder = EngineCatalog.defaultBaseUrlForTranslation(activeTileId).ifBlank { "https://..." },
                        actionLabel = tr("恢复默认"),
                        onActionClick = {
                            draftBaseUrl = EngineCatalog.defaultBaseUrlForTranslation(activeTileId)
                        },
                    )

                    SubtitleActionPair(
                        secondaryLabel = tr("保存并启用"),
                        onSecondary = {
                            onSaveEngineConfig(activeTileId, draftModel, draftBaseUrl, keyToPersist(), draftThinking, true)
                            testBanner = SubtitleBannerTone.SUCCESS to I18nCatalog.format(language, "已保存并启用 {0}（{1}）", displayName, draftModel)
                        },
                        primaryLabel = tr("保存并测试连接"),
                        primaryLoading = isTesting,
                        onPrimary = {
                            scope.launch {
                                isTesting = true
                                testBanner = SubtitleBannerTone.INFO to I18nCatalog.format(language, "正在连接 {0} 探测模型 {1} …", displayName, draftModel)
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
                                    onSaveEngineConfig(activeTileId, draftModel, draftBaseUrl, keyToPersist(), draftThinking, true)
                                    testBanner = SubtitleBannerTone.SUCCESS to msg
                                }.onFailure { err ->
                                    testBanner = SubtitleBannerTone.ERROR to I18nCatalog.format(language, "连接失败：{0}", err.message.orEmpty())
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
                                text = tr("{0} 申请与配置指南", displayName),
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
                                        text = "${idx + 1}. ${tr(step)}",
                                        fontSize = 12.sp,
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
