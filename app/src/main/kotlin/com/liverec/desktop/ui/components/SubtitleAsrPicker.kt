package com.liverec.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.data.AsrEngine
import com.liverec.desktop.data.SubtitleModelConfig
import com.liverec.desktop.translate.BuiltInSubtitleRuntime
import com.liverec.desktop.translate.CloudAsrClient
import com.liverec.desktop.translate.EngineCatalog
import com.liverec.desktop.translate.LocalAsrArchiveImporter
import com.liverec.desktop.translate.LocalAsrModelCatalog
import com.liverec.desktop.translate.LocalAsrProbeResult
import com.liverec.desktop.translate.ModelImportResult
import com.liverec.desktop.translate.SubtitleKeys
import com.liverec.desktop.translate.SubtitleService
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SubtitleAsrPicker(
    modelConfig: SubtitleModelConfig,
    onSelectLocalAsr: (modelId: String) -> Unit,
    onSaveCloudAsr: (
        engine: AsrEngine,
        model: String,
        endpoint: String,
        apiKey: String,
        workspaceId: String,
        appId: String,
    ) -> Unit,
    onUpdateVad: (minSilenceSec: Float, maxSpeechSec: Int) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val cloudSpecs = EngineCatalog.CLOUD_ASR_ENGINES
    val rootDir = remember { BuiltInSubtitleRuntime.root() }

    var localPresets by remember { mutableStateOf(LocalAsrModelCatalog.getAllPresets(rootDir)) }
    var probeMap by remember { mutableStateOf<Map<String, LocalAsrProbeResult>>(emptyMap()) }
    var runtimeCount by remember { mutableIntStateOf(0) }
    var asrTab by rememberSaveable {
        mutableIntStateOf(if (modelConfig.asrEngine == AsrEngine.SENSEVOICE_LOCAL) 0 else 1)
    }

    var selectedLocalId by rememberSaveable {
        mutableStateOf(modelConfig.asrLocalModelId.ifBlank { LocalAsrModelCatalog.DEFAULT_MODEL_ID })
    }
    var selectedApiEngineName by rememberSaveable {
        mutableStateOf(
            if (modelConfig.asrEngine != AsrEngine.SENSEVOICE_LOCAL) modelConfig.asrEngine.name
            else AsrEngine.SILICONFLOW_ASR.name,
        )
    }

    var localBanner by remember { mutableStateOf<Pair<SubtitleBannerTone, String>?>(null) }
    var isImporting by remember { mutableStateOf(false) }

    var apiBanner by remember(selectedApiEngineName) { mutableStateOf<Pair<SubtitleBannerTone, String>?>(null) }
    var isTestingApi by remember { mutableStateOf(false) }
    var apiGuideExpanded by remember(selectedApiEngineName) { mutableStateOf(false) }

    fun refreshLocalCatalog() {
        scope.launch {
            val all = withContext(Dispatchers.IO) { LocalAsrModelCatalog.getAllPresets(rootDir) }
            val probes = withContext(Dispatchers.IO) {
                all.associate { preset -> preset.id to LocalAsrModelCatalog.probe(rootDir, preset.id) }
            }
            val rtCnt = withContext(Dispatchers.IO) { BuiltInSubtitleRuntime.inspectStorage(rootDir).runtimes.size }
            localPresets = all
            probeMap = probes
            runtimeCount = rtCnt
        }
    }

    LaunchedEffect(Unit) {
        refreshLocalCatalog()
    }

    var vadMinSilence by remember(modelConfig.vadMinSilenceSec) {
        mutableFloatStateOf(modelConfig.vadMinSilenceSec.coerceIn(0.10f, 1.00f))
    }
    var vadMaxSpeech by remember(modelConfig.vadMaxSpeechSec) {
        mutableIntStateOf(modelConfig.vadMaxSpeechSec.coerceIn(1, 10))
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SubtitleSubPageHeader(
            title = "语音识别 (ASR) 配置",
            subtitle = "安装包不预装模型 · 支持 6 种本地架构按需导入与云端 API",
            onBack = onBack,
            trailing = {
                SubtitlePillBadge(
                    text = if (modelConfig.asrEngine == AsrEngine.SENSEVOICE_LOCAL) "本地离线" else "云端 API",
                    tint = AppleColors.SystemGreen,
                )
            },
        )

        DesktopSegmentedControl(
            options = listOf(0, 1),
            selected = asrTab,
            labelFor = { tab ->
                if (tab == 0) "本地开源模型 (${localPresets.size})" else "云端 API (${cloudSpecs.size})"
            },
            onSelect = { asrTab = it },
            fillWidth = true,
        )

        if (asrTab == 0) {
            if (runtimeCount == 0) {
                SubtitleNoticeBanner(
                    text = "尚未导入本地离线推理引擎（如 sherpa-onnx-offline.exe 或 whisper-cli.exe）。可点击下方「导入离线引擎 (.exe)」添加，或切换至「云端 API」。",
                    tone = SubtitleBannerTone.WARNING,
                )
            }

            SubtitleTwoColumnGrid(items = localPresets) { preset, tileMod ->
                val ready = probeMap[preset.id]?.isReady == true
                val inUse = modelConfig.asrEngine == AsrEngine.SENSEVOICE_LOCAL &&
                    modelConfig.asrLocalModelId.ifBlank { LocalAsrModelCatalog.DEFAULT_MODEL_ID } == preset.id
                SubtitleEngineTile(
                    title = preset.shortName,
                    miniSub = preset.supportedLangs.joinToString("/"),
                    badge = if (preset.sizeMb > 0) "约 ${preset.sizeMb}MB" else preset.badge,
                    brandColor = Color(preset.brandColorLong),
                    avatarLetter = preset.badgeText,
                    selected = selectedLocalId == preset.id,
                    inUse = inUse,
                    onClick = {
                        selectedLocalId = preset.id
                        localBanner = null
                    },
                    modifier = tileMod,
                    statusPill = {
                        SubtitlePillBadge(
                            text = if (ready) "已就绪" else "未导入",
                            tint = if (ready) AppleColors.SystemGreen else AppleColors.LabelSecondary,
                        )
                    },
                )
            }

            val selectedPreset = localPresets.firstOrNull { it.id == selectedLocalId } ?: localPresets.first()
            val isReady = probeMap[selectedPreset.id]?.isReady == true
            val isActive = modelConfig.asrEngine == AsrEngine.SENSEVOICE_LOCAL &&
                modelConfig.asrLocalModelId.ifBlank { LocalAsrModelCatalog.DEFAULT_MODEL_ID } == selectedPreset.id

            SubtitleDetailCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SubtitleBrandAvatar(
                        text = selectedPreset.badgeText,
                        brandColor = Color(selectedPreset.brandColorLong),
                        size = 40.dp,
                        cornerRadius = 11.dp,
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = selectedPreset.shortName,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppleColors.LabelPrimary,
                            )
                            SubtitlePillBadge(
                                text = if (isReady) "模型已就绪" else "待导入权重",
                                tint = if (isReady) AppleColors.SystemGreen else StatusColors.Queued,
                            )
                        }
                        Text(
                            text = "语种：${selectedPreset.supportedLangs.joinToString("/")} · 架构：${selectedPreset.architecture.name}" +
                                if (selectedPreset.sizeMb > 0) " · 约 ${selectedPreset.sizeMb}MB" else "",
                            fontSize = 11.5.sp,
                            color = AppleColors.LabelSecondary,
                            style = TabularNumberStyle,
                        )
                    }
                }

                Text(
                    text = selectedPreset.description,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = AppleColors.LabelSecondary,
                )
                SubtitleNoticeBanner(text = selectedPreset.hint, tone = SubtitleBannerTone.INFO)

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DesktopSecondaryButton(
                        enabled = !isImporting,
                        onClick = {
                            val chooser = JFileChooser().apply {
                                dialogTitle = "选择离线模型压缩包 (.zip / .tar.gz / .tgz)"
                                fileSelectionMode = JFileChooser.FILES_ONLY
                                fileFilter = FileNameExtensionFilter(
                                    "模型压缩包 (*.zip, *.tar.gz, *.tgz, *.tar)",
                                    "zip", "gz", "tgz", "tar",
                                )
                            }
                            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                val chosen = chooser.selectedFile ?: return@DesktopSecondaryButton
                                scope.launch {
                                    isImporting = true
                                    localBanner = SubtitleBannerTone.INFO to "正在解析压缩包权重文件…"
                                    val result = LocalAsrArchiveImporter.importFromArchive(
                                        archiveFile = chosen,
                                        rootDir = rootDir,
                                        targetModelId = selectedLocalId,
                                        onProgress = { msg -> localBanner = SubtitleBannerTone.INFO to msg },
                                    )
                                    isImporting = false
                                    when (result) {
                                        is ModelImportResult.Success -> {
                                            refreshLocalCatalog()
                                            selectedLocalId = result.modelId
                                            onSelectLocalAsr(result.modelId)
                                            val mb = String.format(Locale.US, "%.1f", result.totalBytes / (1024f * 1024f))
                                            localBanner = SubtitleBannerTone.SUCCESS to
                                                "已导入「${result.modelName}」（${result.fileCount} 个文件 / ${mb}MB）并自动启用"
                                        }
                                        is ModelImportResult.Failure -> {
                                            localBanner = SubtitleBannerTone.ERROR to result.reason
                                        }
                                    }
                                }
                            }
                        },
                    ) {
                        Text(if (isImporting) "正在解压导入…" else "导入压缩包 (.zip/.tar.gz)", fontSize = 11.5.sp)
                    }
                    DesktopSecondaryButton(
                        enabled = !isImporting,
                        onClick = {
                            val chooser = JFileChooser().apply {
                                dialogTitle = "选择离线识别引擎 (.exe) 或引擎目录"
                                fileSelectionMode = JFileChooser.FILES_AND_DIRECTORIES
                                fileFilter = FileNameExtensionFilter("可执行程序 (*.exe) 或引擎目录", "exe")
                            }
                            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                val chosen = chooser.selectedFile ?: return@DesktopSecondaryButton
                                scope.launch {
                                    localBanner = runCatching {
                                        val dst = withContext(Dispatchers.IO) {
                                            BuiltInSubtitleRuntime.importRuntime(chosen, rootDir)
                                        }
                                        refreshLocalCatalog()
                                        SubtitleBannerTone.SUCCESS to "已导入离线引擎：${dst.name}"
                                    }.getOrElse { SubtitleBannerTone.ERROR to "导入引擎失败：${it.message}" }
                                }
                            }
                        },
                    ) {
                        Text("导入离线引擎 (.exe)", fontSize = 11.5.sp)
                    }
                    DesktopSecondaryButton(
                        enabled = !isImporting,
                        onClick = {
                            val chooser = JFileChooser().apply {
                                dialogTitle = "选择本地模型文件或目录"
                                fileSelectionMode = JFileChooser.FILES_AND_DIRECTORIES
                            }
                            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                val chosen = chooser.selectedFile ?: return@DesktopSecondaryButton
                                scope.launch {
                                    localBanner = runCatching {
                                        val dst = withContext(Dispatchers.IO) {
                                            val target = File(rootDir, "models/asr/${selectedPreset.id}").apply { mkdirs() }
                                            if (chosen.isDirectory) {
                                                chosen.copyRecursively(target, overwrite = true)
                                                target
                                            } else {
                                                BuiltInSubtitleRuntime.importModel(chosen, rootDir)
                                            }
                                        }
                                        refreshLocalCatalog()
                                        onSelectLocalAsr(selectedPreset.id)
                                        SubtitleBannerTone.SUCCESS to "已导入模型：${dst.name}"
                                    }.getOrElse { SubtitleBannerTone.ERROR to "导入模型失败：${it.message}" }
                                }
                            }
                        },
                    ) {
                        Text("导入模型文件/目录", fontSize = 11.5.sp)
                    }
                    DesktopSecondaryButton(
                        onClick = { DesktopUtils.openDirectory(rootDir, createIfMissing = true) },
                    ) {
                        Text("打开组件目录", fontSize = 11.5.sp)
                    }
                    if (selectedPreset.domesticDownloadUrl.isNotBlank()) {
                        DesktopSecondaryButton(
                            onClick = { DesktopUtils.openUrl(selectedPreset.domesticDownloadUrl) },
                        ) {
                            Text("魔搭下载", fontSize = 11.5.sp)
                        }
                    }
                    if (selectedPreset.mirrorUrl.isNotBlank()) {
                        DesktopSecondaryButton(
                            onClick = { DesktopUtils.openUrl(selectedPreset.mirrorUrl) },
                        ) {
                            Text("HF 镜像", fontSize = 11.5.sp)
                        }
                    }
                    DesktopSecondaryButton(
                        onClick = { DesktopUtils.openUrl(LocalAsrModelCatalog.BACKUP_QUARK_URL) },
                    ) {
                        Text("夸克全量包", fontSize = 11.5.sp)
                    }
                    DesktopSecondaryButton(
                        onClick = {
                            copyToClipboard(LocalAsrModelCatalog.BACKUP_BAIDU_PWD)
                            DesktopUtils.openUrl(LocalAsrModelCatalog.BACKUP_BAIDU_URL)
                            localBanner = SubtitleBannerTone.INFO to "已复制提取码 ${LocalAsrModelCatalog.BACKUP_BAIDU_PWD} 并打开网盘"
                        },
                    ) {
                        Text("百度盘(码:${LocalAsrModelCatalog.BACKUP_BAIDU_PWD})", fontSize = 11.5.sp)
                    }
                    DesktopSecondaryButton(
                        onClick = {
                            refreshLocalCatalog()
                            localBanner = SubtitleBannerTone.INFO to "已重新扫描本地 models/asr 目录"
                        },
                    ) {
                        Text("刷新检测", fontSize = 11.5.sp)
                    }
                }

                if (isReady) {
                    SubtitleActionPair(
                        secondaryLabel = "删除本地模型",
                        secondaryDanger = true,
                        onSecondary = {
                            scope.launch {
                                val deleted = withContext(Dispatchers.IO) {
                                    if (isActive) {
                                        SubtitleService.shutdown()
                                    }
                                    LocalAsrModelCatalog.deleteModelFiles(rootDir, selectedPreset.id)
                                }
                                refreshLocalCatalog()
                                if (isActive) {
                                    selectedLocalId = LocalAsrModelCatalog.DEFAULT_MODEL_ID
                                    onSelectLocalAsr(LocalAsrModelCatalog.DEFAULT_MODEL_ID)
                                }
                                localBanner = if (deleted) {
                                    SubtitleBannerTone.INFO to "已删除 ${selectedPreset.shortName} 模型文件并释放空间"
                                } else {
                                    SubtitleBannerTone.ERROR to "未找到可删除的权重文件"
                                }
                            }
                        },
                        primaryLabel = if (isActive) "当前正在使用" else "切换并启用此模型",
                        onPrimary = {
                            onSelectLocalAsr(selectedPreset.id)
                            localBanner = SubtitleBannerTone.SUCCESS to "已切换本地 ASR 模型为：${selectedPreset.shortName}"
                        },
                    )
                }

                localBanner?.let { (tone, msg) ->
                    SubtitleNoticeBanner(text = msg, tone = tone)
                }
            }
        } else {
            val selectedEngine = remember(selectedApiEngineName) {
                cloudSpecs.firstOrNull { it.engine.name == selectedApiEngineName }?.engine
                    ?: AsrEngine.SILICONFLOW_ASR
            }
            val selectedSpec = EngineCatalog.findCloudAsr(selectedEngine) ?: cloudSpecs.first()
            val slot = remember(selectedEngine, modelConfig) {
                EngineCatalog.resolveAsrSlot(modelConfig, selectedEngine)
            }

            var draftKey by remember(selectedEngine) {
                mutableStateOf(SubtitleKeys.getAsrKeyFor(selectedEngine.id, modelConfig.asrEngine.id))
            }
            var draftModel by remember(selectedEngine, slot.model) {
                mutableStateOf(slot.model.ifBlank { selectedSpec.defaultModel })
            }
            var draftEndpoint by remember(selectedEngine, slot.endpoint) {
                mutableStateOf(slot.endpoint.ifBlank { selectedSpec.defaultEndpoint })
            }
            var draftAppId by remember(selectedEngine, slot.appId) {
                mutableStateOf(slot.appId)
            }
            var draftWorkspaceId by remember(selectedEngine, slot.workspaceId) {
                mutableStateOf(slot.workspaceId)
            }

            SubtitleTwoColumnGrid(items = cloudSpecs) { spec, tileMod ->
                SubtitleEngineTile(
                    title = spec.shortName,
                    miniSub = spec.developer,
                    badge = spec.categoryBadge,
                    brandColor = Color(spec.brandColorLong),
                    avatarLetter = spec.badgeText,
                    selected = selectedEngine == spec.engine,
                    inUse = modelConfig.asrEngine == spec.engine,
                    onClick = { selectedApiEngineName = spec.engine.name },
                    modifier = tileMod,
                )
            }

            SubtitleDetailCard {
                val brandColor = Color(selectedSpec.brandColorLong)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SubtitleBrandAvatar(
                        text = selectedSpec.badgeText,
                        brandColor = brandColor,
                        size = 40.dp,
                        cornerRadius = 11.dp,
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = selectedSpec.name,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppleColors.LabelPrimary,
                            )
                            SubtitlePillBadge(text = selectedSpec.developer, tint = brandColor)
                        }
                        Text(
                            text = selectedSpec.highlight,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppleColors.Accent,
                        )
                    }
                }

                Text(
                    text = selectedSpec.detailText,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = AppleColors.LabelSecondary,
                )
                Text(
                    text = "适用场景：${selectedSpec.suitableScenarios}",
                    fontSize = 11.5.sp,
                    color = AppleColors.LabelPrimary,
                )
                Text(
                    text = "资费成本：${selectedSpec.costDesc}",
                    fontSize = 11.5.sp,
                    color = AppleColors.LabelPrimary,
                )

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                if (selectedSpec.needsAppId) {
                    SubtitleLabeledField(
                        value = draftAppId,
                        onValueChange = { draftAppId = it },
                        label = "火山引擎 AppID",
                        placeholder = "输入语音技术控制台 AppID",
                    )
                }

                SubtitleSecretField(
                    value = draftKey,
                    onValueChange = { draftKey = it },
                    label = if (selectedSpec.needsAppId) "Access Token (独立保存)" else "ASR API Key (按引擎独立保存)",
                    placeholder = if (selectedEngine == AsrEngine.WHISPER_API) "自建局域网 Whisper 可留空" else "输入 API Key…",
                    actionLabel = if (selectedSpec.keyUrl.isNotBlank()) "官网获取 Key" else null,
                    onActionClick = { DesktopUtils.openUrl(selectedSpec.keyUrl) },
                )

                if (selectedSpec.supportsWorkspaceId) {
                    SubtitleLabeledField(
                        value = draftWorkspaceId,
                        onValueChange = { draftWorkspaceId = it },
                        label = "阿里云百炼 Workspace ID（仅 Qwen-Audio 需填，默认留空）",
                        placeholder = "ws-xxxxxxxx（可选）",
                    )
                }

                SubtitleFieldHeader(label = "识别模型预设")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    selectedSpec.presetModels.forEach { presetModel ->
                        DesktopFilterPill(
                            selected = draftModel == presetModel,
                            onClick = { draftModel = presetModel },
                            label = presetModel,
                        )
                    }
                }

                SubtitleLabeledField(
                    value = draftModel,
                    onValueChange = { draftModel = it },
                    label = "模型 ID",
                    placeholder = selectedSpec.defaultModel,
                )

                SubtitleLabeledField(
                    value = draftEndpoint,
                    onValueChange = { draftEndpoint = it },
                    label = "接口地址 (Endpoint)",
                    placeholder = selectedSpec.defaultEndpoint,
                    actionLabel = "恢复默认",
                    onActionClick = { draftEndpoint = selectedSpec.defaultEndpoint },
                )

                SubtitleActionPair(
                    secondaryLabel = "仅保存配置",
                    onSecondary = {
                        onSaveCloudAsr(
                            selectedEngine,
                            draftModel,
                            draftEndpoint,
                            draftKey,
                            draftWorkspaceId,
                            draftAppId,
                        )
                        apiBanner = SubtitleBannerTone.SUCCESS to "已保存并启用 ${selectedSpec.shortName}"
                    },
                    primaryLabel = "保存并测试连接",
                    primaryLoading = isTestingApi,
                    onPrimary = {
                        scope.launch {
                            isTestingApi = true
                            apiBanner = SubtitleBannerTone.INFO to "正在测试 ${selectedSpec.shortName} 语音握手…"
                            val res = withContext(Dispatchers.IO) {
                                CloudAsrClient.testConnection(
                                    engine = selectedEngine,
                                    endpoint = draftEndpoint,
                                    apiKey = draftKey,
                                    model = draftModel,
                                    appId = draftAppId,
                                    workspaceId = draftWorkspaceId,
                                )
                            }
                            isTestingApi = false
                            res.onSuccess { msg ->
                                onSaveCloudAsr(
                                    selectedEngine,
                                    draftModel,
                                    draftEndpoint,
                                    draftKey,
                                    draftWorkspaceId,
                                    draftAppId,
                                )
                                apiBanner = SubtitleBannerTone.SUCCESS to msg
                            }.onFailure { err ->
                                apiBanner = SubtitleBannerTone.ERROR to (err.message ?: "连接失败")
                            }
                        }
                    },
                )

                apiBanner?.let { (tone, msg) ->
                    SubtitleNoticeBanner(text = msg, tone = tone)
                }

                if (selectedSpec.guideSteps.isNotEmpty()) {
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
                                    .clickable { apiGuideExpanded = !apiGuideExpanded }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "${selectedSpec.shortName} 配置指引",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AppleColors.LabelPrimary,
                                )
                                Icon(
                                    imageVector = if (apiGuideExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = AppleColors.LabelSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            AnimatedVisibility(visible = apiGuideExpanded) {
                                Column(
                                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    selectedSpec.guideSteps.forEachIndexed { idx, step ->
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

        // 共享底部 VAD 参数卡片
        SubtitleSectionLabel("VAD 语音活动检测 & 分句参数")
        SubtitleDetailCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "最小静音停顿切分时长",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppleColors.LabelPrimary,
                )
                Text(
                    text = String.format(Locale.US, "%.2f 秒", vadMinSilence),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppleColors.Accent,
                    style = TabularNumberStyle,
                )
            }
            Slider(
                value = vadMinSilence,
                onValueChange = { raw ->
                    vadMinSilence = ((raw * 20f).roundToInt() / 20f).coerceIn(0.10f, 1.00f)
                },
                onValueChangeFinished = { onUpdateVad(vadMinSilence, vadMaxSpeech) },
                valueRange = 0.10f..1.00f,
                steps = 17,
                colors = SliderDefaults.colors(
                    thumbColor = AppleColors.Accent,
                    activeTrackColor = AppleColors.Accent,
                    inactiveTrackColor = AppleColors.SurfaceElevated,
                ),
            )
            Text(
                text = "越小分句越碎实时性越强；越大句子更完整，避免半截断句",
                fontSize = 11.5.sp,
                color = AppleColors.LabelSecondary,
            )

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "单句最长强制截断上限",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppleColors.LabelPrimary,
                )
                Text(
                    text = "$vadMaxSpeech 秒",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppleColors.Accent,
                    style = TabularNumberStyle,
                )
            }
            Slider(
                value = vadMaxSpeech.toFloat(),
                onValueChange = { vadMaxSpeech = it.roundToInt().coerceIn(1, 10) },
                onValueChangeFinished = { onUpdateVad(vadMinSilence, vadMaxSpeech) },
                valueRange = 1f..10f,
                steps = 8,
                colors = SliderDefaults.colors(
                    thumbColor = AppleColors.Accent,
                    activeTrackColor = AppleColors.Accent,
                    inactiveTrackColor = AppleColors.SurfaceElevated,
                ),
            )
            Text(
                text = "主播连续语速不停顿超过此时长也会自动切片输出，保证双语字幕节奏清晰。",
                fontSize = 11.5.sp,
                color = AppleColors.LabelSecondary,
            )
        }
    }
}
