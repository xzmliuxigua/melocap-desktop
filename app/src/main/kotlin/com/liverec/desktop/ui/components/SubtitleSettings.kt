package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.data.AsrEngine
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SUBTITLE_LANGUAGES
import com.liverec.desktop.data.TARGET_LANGUAGE_CHOICES
import com.liverec.desktop.data.sanitizeSubtitleLanguage
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.translate.BuiltInSubtitleEngine
import com.liverec.desktop.translate.BuiltInSubtitleRuntime
import com.liverec.desktop.translate.BuiltInSubtitleState
import com.liverec.desktop.translate.BuiltInSubtitleStatus
import com.liverec.desktop.translate.EngineCatalog
import com.liverec.desktop.translate.LocalAsrModelCatalog
import com.liverec.desktop.translate.ModelPresets
import com.liverec.desktop.translate.SubtitleGlossary
import com.liverec.desktop.translate.SubtitleKeys
import com.liverec.desktop.translate.SubtitleService
import com.liverec.desktop.translate.SubtitleStorageUsage
import com.liverec.desktop.translate.activeTranslationProviderId
import com.liverec.desktop.translate.subtitleTranslationEnabled
import com.liverec.desktop.translate.syncLegacySubtitleFields
import com.liverec.desktop.translate.withPickedSubtitleModel
import com.liverec.desktop.translate.withSubtitleTranslationEnabled
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

enum class SubtitleSettingsRoute {
    OVERVIEW,
    CORE_ENGINE,
    ENGINE_PICKER,
    MODEL_PICKER,
    ASR_PICKER,
    GLOSSARY,
}

@Composable
fun SubtitleSettings(
    config: MonitorConfig,
    onConfigChange: (MonitorConfig) -> Unit = { updated -> MonitorHost.store.updateConfig { updated } },
    detect: (MonitorConfig) -> BuiltInSubtitleState = { cfg -> BuiltInSubtitleRuntime.inspect(cfg) },
) {
    val language = LocalAppLanguage.current
    var refresh by remember { mutableIntStateOf(0) }
    var state by remember {
        mutableStateOf(
            BuiltInSubtitleState(
                status = if (config.subtitleModuleEnabled) BuiltInSubtitleStatus.RUNTIME_MISSING else BuiltInSubtitleStatus.DISABLED,
                engineMode = config.subtitleEngineMode,
                message = I18nCatalog.tr(language, "检测字幕组件中…"),
                storage = SubtitleStorageUsage(BuiltInSubtitleRuntime.root(), 0L, 0L, 0L, emptyList(), emptyList()),
            ),
        )
    }
    var message by remember { mutableStateOf("") }
    var confirmUninstall by remember { mutableStateOf(false) }
    var clearGlossaryOnUninstall by remember { mutableStateOf(false) }
    var busyAction by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(
        config.subtitleModuleEnabled,
        config.subtitleEngineMode,
        config.subtitleAsrApiUrl,
        config.subtitleAsrApiKey,
        config.subtitleAsrModel,
        config.subtitleAllowNetwork,
        config.ffmpegPath,
        config.subtitleModel,
        refresh,
    ) {
        state = withContext(Dispatchers.IO) { detect(config) }
    }

    SubtitleSettingsContent(
        config = config,
        state = state,
        message = message,
        busyAction = busyAction,
        onChange = { next -> onConfigChange(syncLegacySubtitleFields(next)) },
        onRefresh = { refresh++ },
        onImportRuntime = {
            val chooser = JFileChooser().apply {
                dialogTitle = I18nCatalog.tr(language, "选择离线识别引擎文件 (.exe) 或所在目录")
                fileSelectionMode = JFileChooser.FILES_AND_DIRECTORIES
                fileFilter = FileNameExtensionFilter(I18nCatalog.tr(language, "可执行程序 (*.exe) 或引擎目录"), "exe")
            }
            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                val chosen = chooser.selectedFile ?: return@SubtitleSettingsContent
                scope.launch {
                    busyAction = true
                    message = runCatching {
                        val dst = withContext(Dispatchers.IO) { BuiltInSubtitleRuntime.importRuntime(chosen) }
                        I18nCatalog.format(language, "已导入本地引擎：{0}", dst.name)
                    }.getOrElse { I18nCatalog.format(language, "导入失败：{0}", it.message.orEmpty()) }
                    busyAction = false
                    refresh++
                }
            }
        },
        onImportModelFile = {
            val chooser = JFileChooser().apply {
                dialogTitle = I18nCatalog.tr(language, "选择本地离线语音模型 (.bin / .gguf / .onnx)")
                fileSelectionMode = JFileChooser.FILES_ONLY
                fileFilter = FileNameExtensionFilter(I18nCatalog.tr(language, "语音模型文件 (*.bin, *.gguf, *.onnx)"), "bin", "gguf", "onnx")
            }
            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                val chosen = chooser.selectedFile ?: return@SubtitleSettingsContent
                scope.launch {
                    busyAction = true
                    message = runCatching {
                        val dst = withContext(Dispatchers.IO) { BuiltInSubtitleRuntime.importModel(chosen) }
                        if (config.subtitleAsrModel.isBlank()) {
                            onConfigChange(syncLegacySubtitleFields(config.copy(subtitleAsrModel = dst.name)))
                        }
                        I18nCatalog.format(language, "已导入模型：{0}", dst.name)
                    }.getOrElse { I18nCatalog.format(language, "导入模型失败：{0}", it.message.orEmpty()) }
                    busyAction = false
                    refresh++
                }
            }
        },
        onImportModelDir = {
            val chooser = JFileChooser().apply {
                dialogTitle = I18nCatalog.tr(language, "选择本地模型目录（如 Sherpa-ONNX SenseVoice 文件夹）")
                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            }
            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                val chosen = chooser.selectedFile ?: return@SubtitleSettingsContent
                scope.launch {
                    busyAction = true
                    message = runCatching {
                        val dst = withContext(Dispatchers.IO) { BuiltInSubtitleRuntime.importModel(chosen) }
                        if (config.subtitleAsrModel.isBlank()) {
                            onConfigChange(syncLegacySubtitleFields(config.copy(subtitleAsrModel = dst.name)))
                        }
                        I18nCatalog.format(language, "已导入模型目录：{0}", dst.name)
                    }.getOrElse { I18nCatalog.format(language, "导入模型目录失败：{0}", it.message.orEmpty()) }
                    busyAction = false
                    refresh++
                }
            }
        },
        onOpenStorageDir = {
            scope.launch {
                val dir = withContext(Dispatchers.IO) { BuiltInSubtitleRuntime.root().apply { mkdirs() } }
                DesktopUtils.openDirectory(dir)
            }
        },
        onClearCache = {
            scope.launch {
                busyAction = true
                val freed = withContext(Dispatchers.IO) { BuiltInSubtitleRuntime.clearCache() }
                message = if (freed > 0L) {
                    I18nCatalog.format(language, "已清理缓存 {0}", Format.formatBytes(freed))
                } else {
                    I18nCatalog.tr(language, "当前没有可清理的临时缓存")
                }
                busyAction = false
                refresh++
            }
        },
        onReleaseMemory = {
            scope.launch {
                busyAction = true
                withContext(Dispatchers.IO) { SubtitleService.shutdown() }
                message = I18nCatalog.tr(language, "已终止活跃字幕任务并释放推理引擎内存")
                busyAction = false
                refresh++
            }
        },
        onRequestUninstall = {
            clearGlossaryOnUninstall = false
            confirmUninstall = true
        },
    )

    if (confirmUninstall) {
        DesktopModalDialog(
            onDismissRequest = { if (!busyAction) confirmUninstall = false },
            title = tr("确认卸载并关闭字幕模块"),
            width = 460.dp,
            showCloseButton = false,
            dismissOnClickOutside = !busyAction,
            confirmButton = {
                DesktopDangerPrimaryButton(
                    enabled = !busyAction,
                    onClick = {
                        scope.launch {
                            busyAction = true
                            val report = withContext(Dispatchers.IO) {
                                SubtitleService.shutdown()
                                BuiltInSubtitleRuntime.uninstallAndRelease(
                                    includeGlossary = clearGlossaryOnUninstall,
                                ) { BuiltInSubtitleEngine.releaseMemory() }
                            }
                            onConfigChange(
                                syncLegacySubtitleFields(
                                    config.copy(subtitleModuleEnabled = false, autoSubtitle = false),
                                ),
                            )
                            message = if (report.success) {
                                I18nCatalog.format(language, "已卸载字幕模块并释放 {0}", Format.formatBytes(report.freedBytes))
                            } else {
                                I18nCatalog.format(language, "已关闭字幕模块，部分文件被占用未能删除（已释放 {0}）", Format.formatBytes(report.freedBytes))
                            }
                            busyAction = false
                            confirmUninstall = false
                            refresh++
                        }
                    },
                ) {
                    Text(if (busyAction) tr("卸载中…") else tr("确认卸载"))
                }
            },
            dismissButton = {
                DesktopSecondaryButton(enabled = !busyAction, onClick = { confirmUninstall = false }) {
                    Text(tr("取消"))
                }
            },
        ) {
            Text(
                tr(
                    "将立即停止正在进行的字幕识别、释放子进程资源，并删除以下本地字幕组件：\n\n• 离线识别引擎：{0}\n• 离线语音模型：{1}\n• 临时音频缓存：{2}\n共预计释放：{3}\n\n您录播与导出目录中已生成的 .srt 字幕会完整保留；日后如需使用可随时在此页面重新启用。",
                    Format.formatBytes(state.storage.runtimeBytes),
                    Format.formatBytes(state.storage.modelsBytes),
                    Format.formatBytes(state.storage.cacheBytes),
                    Format.formatBytes(state.storage.totalBytes),
                ),
                color = AppleColors.LabelSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(AppDimens.RadiusControl)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(enabled = !busyAction) { clearGlossaryOnUninstall = !clearGlossaryOnUninstall }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Checkbox(
                    checked = clearGlossaryOnUninstall,
                    onCheckedChange = { if (!busyAction) clearGlossaryOnUninstall = it },
                )
                Text(
                    tr("同时清空专业术语表（{0} 条 / {1}）", state.storage.glossaryTermCount, Format.formatBytes(state.storage.glossaryBytes)),
                    fontSize = 12.sp,
                    color = AppleColors.LabelPrimary,
                )
            }
        }
    }
}

/** 纯组件渲染内容（支持多级子路由导航与独立单测注入）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubtitleSettingsContent(
    config: MonitorConfig,
    state: BuiltInSubtitleState,
    message: String = "",
    busyAction: Boolean = false,
    onChange: (MonitorConfig) -> Unit,
    onRefresh: () -> Unit = {},
    onImportRuntime: () -> Unit = {},
    onImportModelFile: () -> Unit = {},
    onImportModelDir: () -> Unit = {},
    onOpenStorageDir: () -> Unit = {},
    onClearCache: () -> Unit = {},
    onReleaseMemory: () -> Unit = {},
    onRequestUninstall: () -> Unit = {},
    initialRoute: SubtitleSettingsRoute = SubtitleSettingsRoute.OVERVIEW,
) {
    var route by rememberSaveable(initialRoute) { mutableStateOf(initialRoute) }
    var selectedTransProviderId by rememberSaveable {
        mutableStateOf(
            if (activeTranslationProviderId(config) == "NONE") "DEEPSEEK"
            else ModelPresets.canonicalTranslationId(config.subtitleModel.translationProvider),
        )
    }
    var modelPickerProviderId by rememberSaveable { mutableStateOf("DEEPSEEK") }
    var modelPickerModel by rememberSaveable { mutableStateOf("") }
    var modelPickerBaseUrl by rememberSaveable { mutableStateOf("") }
    var modelPickerKey by rememberSaveable { mutableStateOf("") }

    if (!config.subtitleModuleEnabled) {
        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            SubtitleCard(tr("内置字幕模块已卸载关闭")) {
                Text(
                    tr("字幕识别与组件已从内存与运行目录移除（当前组件占用 {0}）。录制与导出目录中已有的 .srt 字幕仍可正常显示与使用。", Format.formatBytes(state.storage.totalBytes)),
                    color = AppleColors.LabelSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (message.isNotBlank()) {
                    Text(message, color = AppleColors.Accent, style = MaterialTheme.typography.bodySmall)
                }
                Button(
                    onClick = { onChange(config.copy(subtitleModuleEnabled = true)) },
                    shape = AppDimens.RadiusControl,
                ) {
                    Text(tr("重新启用字幕功能"))
                }
            }
        }
        return
    }

    when (route) {
        SubtitleSettingsRoute.OVERVIEW -> SubtitleOverviewContent(
            config = config,
            state = state,
            message = message,
            busyAction = busyAction,
            onChange = onChange,
            onOpenCoreEngine = { route = SubtitleSettingsRoute.CORE_ENGINE },
            onRefresh = onRefresh,
            onImportRuntime = onImportRuntime,
            onImportModelFile = onImportModelFile,
            onImportModelDir = onImportModelDir,
            onOpenStorageDir = onOpenStorageDir,
            onClearCache = onClearCache,
            onReleaseMemory = onReleaseMemory,
            onRequestUninstall = onRequestUninstall,
        )

        SubtitleSettingsRoute.CORE_ENGINE -> SubtitleCoreConfigHub(
            config = config,
            onOpenEnginePicker = {
                selectedTransProviderId = if (activeTranslationProviderId(config) == "NONE") {
                    "NONE"
                } else {
                    ModelPresets.canonicalTranslationId(config.subtitleModel.translationProvider)
                }
                route = SubtitleSettingsRoute.ENGINE_PICKER
            },
            onOpenAsrPicker = { route = SubtitleSettingsRoute.ASR_PICKER },
            onOpenGlossary = { route = SubtitleSettingsRoute.GLOSSARY },
            onToggleRecognizeOnly = { only ->
                if (!only && ModelPresets.canonicalTranslationId(config.subtitleModel.translationProvider) == "NONE") {
                    selectedTransProviderId = "NONE"
                    route = SubtitleSettingsRoute.ENGINE_PICKER
                } else {
                    onChange(withSubtitleTranslationEnabled(config, !only))
                }
            },
            onBack = { route = SubtitleSettingsRoute.OVERVIEW },
        )

        SubtitleSettingsRoute.ENGINE_PICKER -> SubtitleEnginePicker(
            modelConfig = config.subtitleModel,
            recognizeOnly = activeTranslationProviderId(config) == "NONE",
            selectedProviderId = selectedTransProviderId,
            onSelectProviderId = { selectedTransProviderId = it },
            onOpenModelPicker = { providerId, currentModel, baseUrl, apiKey ->
                modelPickerProviderId = providerId
                modelPickerModel = currentModel
                modelPickerBaseUrl = baseUrl
                modelPickerKey = apiKey
                route = SubtitleSettingsRoute.MODEL_PICKER
            },
            onSaveEngineConfig = { providerId, model, baseUrl, apiKey, thinking, activate ->
                val canonical = ModelPresets.canonicalTranslationId(providerId)
                SubtitleKeys.setTranslationKeyFor(canonical, apiKey, syncLegacy = activate)
                val nextSub = EngineCatalog.applyTranslationSelection(
                    cfg = config.subtitleModel,
                    providerId = canonical,
                    model = model,
                    baseUrl = baseUrl,
                    thinking = thinking,
                    activate = activate,
                )
                val nextRecognizeOnly = if (activate) canonical == "NONE" else config.subtitleRecognizeOnly
                onChange(
                    syncLegacySubtitleFields(
                        config.copy(
                            subtitleRecognizeOnly = nextRecognizeOnly,
                            subtitleModel = nextSub,
                        ),
                    ),
                )
            },
            onBack = { route = SubtitleSettingsRoute.CORE_ENGINE },
        )

        SubtitleSettingsRoute.MODEL_PICKER -> SubtitleModelPicker(
            providerId = modelPickerProviderId,
            currentModel = modelPickerModel,
            baseUrl = modelPickerBaseUrl,
            apiKey = modelPickerKey,
            onPickModel = { pickedModel ->
                val canonical = ModelPresets.canonicalTranslationId(modelPickerProviderId)
                onChange(withPickedSubtitleModel(config, canonical, pickedModel, modelPickerBaseUrl))
                selectedTransProviderId = canonical
                modelPickerModel = pickedModel
                route = SubtitleSettingsRoute.ENGINE_PICKER
            },
            onBack = { route = SubtitleSettingsRoute.ENGINE_PICKER },
        )

        SubtitleSettingsRoute.ASR_PICKER -> SubtitleAsrPicker(
            modelConfig = config.subtitleModel,
            onSelectLocalAsr = { localModelId ->
                val nextSub = config.subtitleModel.copy(
                    asrEngine = AsrEngine.SENSEVOICE_LOCAL,
                    asrLocalModelId = localModelId,
                )
                onChange(syncLegacySubtitleFields(config.copy(subtitleModel = nextSub)))
            },
            onSaveCloudAsr = { engine, model, endpoint, apiKey, workspaceId, appId ->
                SubtitleKeys.setAsrKeyFor(engine.id, apiKey, syncLegacy = true)
                val nextSub = EngineCatalog.applyCloudAsrSelection(
                    cfg = config.subtitleModel,
                    engine = engine,
                    model = model,
                    endpoint = endpoint,
                    workspaceId = workspaceId,
                    appId = appId,
                )
                onChange(syncLegacySubtitleFields(config.copy(subtitleModel = nextSub)))
            },
            onUpdateVad = { minSilenceSec, maxSpeechSec ->
                val nextSub = config.subtitleModel.copy(
                    vadMinSilenceSec = minSilenceSec,
                    vadMaxSpeechSec = maxSpeechSec,
                ).sanitized()
                onChange(syncLegacySubtitleFields(config.copy(subtitleModel = nextSub)))
            },
            onBack = { route = SubtitleSettingsRoute.CORE_ENGINE },
        )

        SubtitleSettingsRoute.GLOSSARY -> SubtitleGlossaryView(
            legacyPrompt = config.subtitleModel.glossaryPrompt,
            onBack = { route = SubtitleSettingsRoute.CORE_ENGINE },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubtitleOverviewContent(
    config: MonitorConfig,
    state: BuiltInSubtitleState,
    message: String,
    busyAction: Boolean,
    onChange: (MonitorConfig) -> Unit,
    onOpenCoreEngine: () -> Unit,
    onRefresh: () -> Unit,
    onImportRuntime: () -> Unit,
    onImportModelFile: () -> Unit,
    onImportModelDir: () -> Unit,
    onOpenStorageDir: () -> Unit,
    onClearCache: () -> Unit,
    onReleaseMemory: () -> Unit,
    onRequestUninstall: () -> Unit,
) {
    val language = LocalAppLanguage.current
    val sub = config.subtitleModel
    val terms by SubtitleGlossary.entriesFlow().collectAsState()
    val recognizeOnly = !subtitleTranslationEnabled(config)
    val canonicalTrans = if (recognizeOnly) "NONE" else ModelPresets.canonicalTranslationId(sub.translationProvider)
    val transName = tr(EngineCatalog.translationDisplayName(canonicalTrans))
    val transColor = Color(EngineCatalog.translationBrandColor(canonicalTrans))
    val isLocalAsr = sub.asrEngine == AsrEngine.SENSEVOICE_LOCAL
    val asrPresetName = tr(
        if (isLocalAsr) {
            LocalAsrModelCatalog.getPresetById(
                BuiltInSubtitleRuntime.root(),
                sub.asrLocalModelId.ifBlank { LocalAsrModelCatalog.DEFAULT_MODEL_ID },
            ).shortName
        } else {
            EngineCatalog.findCloudAsr(sub.asrEngine)?.shortName ?: sub.asrEngine.displayName
        },
    )

    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        // Card 1: 核心引擎与翻译入口
        SubtitleCard(tr("核心引擎与翻译")) {
            Text(
                tr("统一配置翻译大模型（商业 API / Ollama / 免密通道）、语音识别引擎（本地离线 8 套 / 云端 4 套）、VAD 参数与专业术语库。"),
                color = AppleColors.LabelSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SubtitlePillBadge(
                    text = if (recognizeOnly) tr("翻译：仅识别原文") else tr("翻译：{0}", transName),
                    tint = transColor,
                )
                SubtitlePillBadge(
                    text = tr("ASR：{0}", asrPresetName),
                    tint = AppleColors.SystemGreen,
                )
                SubtitlePillBadge(
                    text = tr("术语：{0} 条生效", terms.count { it.enabled }),
                    tint = AppleColors.Accent,
                )
            }
            DesktopPrimaryButton(
                onClick = onOpenCoreEngine,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
            ) {
                Icon(Icons.Outlined.Tune, null, Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text(tr("进入核心引擎配置"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(4.dp))
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(16.dp))
            }
        }

        // Card 2: 内置字幕引擎与组件 (存储 & 快速导入 & 释放内存)
        SubtitleCard(tr("内置字幕引擎与组件")) {
            Text(
                tr("字幕能力完全内置（安装包不预装模型权重，零外部软件联动），可按需导入本地离线引擎或使用在线语音识别 API。"),
                color = AppleColors.LabelSecondary,
                style = MaterialTheme.typography.bodySmall,
            )

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("识别模式"), color = AppleColors.LabelPrimary, modifier = Modifier.weight(1f))
                val isLocal = config.subtitleEngineMode != "cloud" && sub.asrEngine == AsrEngine.SENSEVOICE_LOCAL
                DesktopFilterPill(
                    selected = isLocal,
                    onClick = {
                        onChange(
                            syncLegacySubtitleFields(
                                config.copy(
                                    subtitleEngineMode = "local",
                                    subtitleModel = sub.copy(asrEngine = AsrEngine.SENSEVOICE_LOCAL),
                                ),
                            ),
                        )
                    },
                    label = tr("本地离线识别"),
                )
                DesktopFilterPill(
                    selected = !isLocal,
                    onClick = {
                        val cloudEngine = if (sub.asrEngine == AsrEngine.SENSEVOICE_LOCAL) AsrEngine.WHISPER_API else sub.asrEngine
                        onChange(
                            syncLegacySubtitleFields(
                                config.copy(
                                    subtitleEngineMode = "cloud",
                                    subtitleModel = sub.copy(asrEngine = cloudEngine),
                                ),
                            ),
                        )
                    },
                    label = tr("在线 Whisper API"),
                )
            }

            val statusColor = when (state.status) {
                BuiltInSubtitleStatus.READY -> AppleColors.SuccessText
                BuiltInSubtitleStatus.FFMPEG_MISSING -> AppleColors.DangerText
                BuiltInSubtitleStatus.DISABLED -> AppleColors.LabelSecondary
                else -> AppleColors.WarningText
            }
            Text(localizeBuiltInSubtitleMessage(language, state.message), color = statusColor, style = MaterialTheme.typography.bodySmall)

            Text(
                tr(
                    "存储占用：{0}（引擎 {1} · 模型 {2} · 缓存 {3} · 术语 {4}）",
                    Format.formatBytes(state.storage.totalBytes),
                    Format.formatBytes(state.storage.runtimeBytes),
                    Format.formatBytes(state.storage.modelsBytes),
                    Format.formatBytes(state.storage.cacheBytes),
                    Format.formatBytes(state.storage.glossaryBytes),
                ),
                color = AppleColors.LabelSecondary,
                style = MaterialTheme.typography.bodySmall.merge(TabularNumberStyle),
            )
            SubtitleStorageBar(state.storage)

            if (config.subtitleEngineMode != "cloud") {
                if (state.storage.models.isNotEmpty()) {
                    val modelNames = state.storage.models.map { it.name }
                    val activeModel = BuiltInSubtitleRuntime.matchModel(state.storage.models, config.subtitleAsrModel)?.name
                        ?: modelNames.first()
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(tr("当前识别模型"), color = AppleColors.LabelPrimary)
                        DesktopDropdown(
                            options = modelNames,
                            selected = activeModel,
                            labelFor = { it },
                            onSelect = {
                                onChange(config.copy(subtitleAsrModel = it, subtitleModel = sub.copy(asrLocalModelId = it)))
                            },
                            modifier = Modifier.width(220.dp),
                        )
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DesktopSecondaryButton(onClick = onImportRuntime, enabled = !busyAction) { Text(tr("导入离线引擎")) }
                    DesktopSecondaryButton(onClick = onImportModelFile, enabled = !busyAction) { Text(tr("导入模型文件")) }
                    DesktopSecondaryButton(onClick = onImportModelDir, enabled = !busyAction) { Text(tr("导入模型目录")) }
                    DesktopGhostButton(onClick = onOpenStorageDir) { Text(tr("打开组件目录")) }
                    DesktopGhostButton(onClick = onRefresh) { Text(tr("重新检测")) }
                }
            } else {
                Text(
                    tr("当前处于在线识别模式；请在「核心引擎配置 → 语音识别 (ASR)」管理硅基流动、阿里 FunASR、Whisper API 或火山引擎凭据。"),
                    color = AppleColors.LabelSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            if (message.isNotBlank()) {
                Text(message, color = AppleColors.Accent, style = MaterialTheme.typography.bodySmall)
            }

            androidx.compose.material3.HorizontalDivider(
                color = AppleColors.HairlineBorder.copy(alpha = 0.65f),
                thickness = 0.6.dp,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DesktopSecondaryButton(onClick = onClearCache, enabled = !busyAction) {
                    Text(tr("清理缓存"))
                }
                DesktopSecondaryButton(onClick = onReleaseMemory, enabled = !busyAction) {
                    Text(tr("释放内存"))
                }
                DesktopTonalButton(
                    onClick = onRequestUninstall,
                    enabled = !busyAction,
                    danger = true,
                ) {
                    Text(tr("卸载字幕组件并释放内存"))
                }
            }
        }

        // Card 3: 字幕生成
        SubtitleCard(tr("字幕生成")) {
            SubtitleToggle(tr("录制时自动生成字幕"), config.autoSubtitle) { onChange(config.copy(autoSubtitle = it)) }
            Text(tr("完成一个分段后后台识别，录制优先。未完成的任务可在媒体库或导出页手动补跑。"), color = AppleColors.LabelSecondary, style = MaterialTheme.typography.bodySmall)

            val langCode = sanitizeSubtitleLanguage(config.subtitleLanguage)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(tr("识别语言"), color = AppleColors.LabelPrimary)
                DesktopDropdown(
                    options = SUBTITLE_LANGUAGES.map { it.first },
                    selected = langCode,
                    labelFor = { code -> SUBTITLE_LANGUAGES.firstOrNull { it.first == code }?.second?.let { I18nCatalog.tr(language, it) } ?: code },
                    onSelect = {
                        onChange(config.copy(subtitleLanguage = it))
                    },
                    modifier = Modifier.width(155.dp),
                )
            }

            SubtitleToggle(tr("允许联网（在线识别与翻译）"), config.subtitleAllowNetwork) {
                onChange(config.copy(subtitleAllowNetwork = it))
            }
            Text(tr("关闭时严格禁用所有外网字幕请求，仅使用本地离线引擎与模型。"), color = AppleColors.LabelSecondary, style = MaterialTheme.typography.bodySmall)

            val targetCode = config.subtitleTargetLanguage.ifBlank { sub.targetLang }.ifBlank { "zh-Hans" }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(tr("目标译文语言"), color = AppleColors.LabelPrimary)
                DesktopDropdown(
                    options = TARGET_LANGUAGE_CHOICES.map { it.first },
                    selected = if (TARGET_LANGUAGE_CHOICES.any { it.first == targetCode }) targetCode else TARGET_LANGUAGE_CHOICES.first().first,
                    labelFor = { code -> TARGET_LANGUAGE_CHOICES.firstOrNull { it.first == code }?.second?.let { I18nCatalog.tr(language, it) } ?: code },
                    onSelect = {
                        onChange(
                            config.copy(
                                subtitleTargetLanguage = it,
                                subtitleModel = sub.copy(targetLang = it),
                            ),
                        )
                    },
                    modifier = Modifier.width(155.dp),
                )
            }
        }

        // Card 4: 字幕导出
        SubtitleCard(tr("字幕导出")) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(tr("剪辑成片字幕"), color = AppleColors.LabelPrimary)
                DesktopDropdown(
                    options = listOf("none", "soft", "burn"),
                    selected = config.subtitleExportMode,
                    labelFor = {
                        when (it) {
                            "none" -> I18nCatalog.tr(language, "不导出")
                            "burn" -> I18nCatalog.tr(language, "烧录到画面")
                            else -> I18nCatalog.tr(language, "内嵌软字幕")
                        }
                    },
                    onSelect = { onChange(config.copy(subtitleExportMode = it)) },
                    modifier = Modifier.width(155.dp),
                )
            }
            Text(tr("软字幕保留可开关的文字轨道并附同名 SRT；烧录后按预设样式将字幕压入画面。"), color = AppleColors.LabelSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SubtitleStorageBar(storage: SubtitleStorageUsage) {
    val total = storage.totalWithGlossaryBytes.coerceAtLeast(1L).toFloat()
    val rtFrac = if (storage.totalWithGlossaryBytes > 0L) (storage.runtimeBytes / total).coerceIn(0f, 1f) else 0f
    val mdlFrac = if (storage.totalWithGlossaryBytes > 0L) (storage.modelsBytes / total).coerceIn(0f, 1f) else 0f
    val cacheFrac = if (storage.totalWithGlossaryBytes > 0L) (storage.cacheBytes / total).coerceIn(0f, 1f) else 0f
    val glosFrac = if (storage.totalWithGlossaryBytes > 0L) (storage.glossaryBytes / total).coerceIn(0f, 1f) else 0f
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
                .background(AppleColors.SurfaceElevated),
            horizontalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            if (rtFrac > 0f) Box(Modifier.weight(rtFrac.coerceAtLeast(0.02f)).fillMaxHeight().background(AppleColors.SystemIndigo))
            if (mdlFrac > 0f) Box(Modifier.weight(mdlFrac.coerceAtLeast(0.02f)).fillMaxHeight().background(AppleColors.Accent))
            if (cacheFrac > 0f) Box(Modifier.weight(cacheFrac.coerceAtLeast(0.02f)).fillMaxHeight().background(AppleColors.SystemOrange))
            if (glosFrac > 0f) Box(Modifier.weight(glosFrac.coerceAtLeast(0.02f)).fillMaxHeight().background(AppleColors.SystemGreen))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            StorageLegendDot(tr("引擎"), AppleColors.SystemIndigo)
            StorageLegendDot(tr("模型"), AppleColors.Accent)
            StorageLegendDot(tr("缓存"), AppleColors.SystemOrange)
            StorageLegendDot(tr("术语库"), AppleColors.SystemGreen)
        }
    }
}

@Composable
private fun StorageLegendDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Text(label, fontSize = 11.sp, color = AppleColors.LabelTertiary)
    }
}

@Composable
private fun SubtitleCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .appleCardSurface(AppDimens.RadiusCard)
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = title,
            color = AppleColors.LabelPrimary,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.SemiBold,
        )
        HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.65f), thickness = 0.7.dp)
        content()
    }
}

@Composable
private fun SubtitleToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, color = AppleColors.LabelPrimary, modifier = Modifier.weight(1f))
        DesktopSwitch(checked, onChange)
    }
}

private val SUBTITLE_NEED_API_KEY_REGEX = Regex("""^请先在「核心引擎配置 -> 语音识别 \(ASR\)」填入 (.+) API Key$""")
private val SUBTITLE_CLOUD_READY_REGEX = Regex("""^(.+) 已就绪（模型：(.+)）$""")
private val SUBTITLE_MISSING_RUNTIME_NEED_REGEX = Regex("""^未导入本地识别引擎（当前模型需要 (.+)），请先导入离线引擎或切换云端 ASR$""")
private val SUBTITLE_MISSING_MODEL_REGEX = Regex("""^未导入本地识别模型（推荐 (.+)，支持 \.zip/\.tar\.gz 或模型文件/目录导入）$""")
private val SUBTITLE_INCOMPAT_RUNTIME_REGEX = Regex("""^当前模型（(.+)）需要 (.+) 离线引擎，已导入程序（(.+)）不兼容$""")
private val SUBTITLE_LOCAL_READY_REGEX = Regex("""^内置本地语音识别已就绪（引擎：(.+) · 模型：(.+)）$""")
private val SUBTITLE_PHASE_PROGRESS_REGEX = Regex("""^(翻译字幕|阿里 FunASR 识别|硅基流动识别|云端识别) \((\d+)/(\d+)\)$""")

internal fun localizeBuiltInSubtitleMessage(language: AppLanguage, raw: String): String {
    if (raw.isBlank() || language == AppLanguage.ZH_CN) return raw
    SUBTITLE_NEED_API_KEY_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(
            language,
            "请先在「核心引擎配置 -> 语音识别 (ASR)」填入 {0} API Key",
            I18nCatalog.tr(language, m.groupValues[1]),
        )
    }
    SUBTITLE_CLOUD_READY_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(
            language,
            "{0} 已就绪（模型：{1}）",
            I18nCatalog.tr(language, m.groupValues[1]),
            m.groupValues[2],
        )
    }
    SUBTITLE_MISSING_RUNTIME_NEED_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(
            language,
            "未导入本地识别引擎（当前模型需要 {0}），请先导入离线引擎或切换云端 ASR",
            m.groupValues[1],
        )
    }
    SUBTITLE_MISSING_MODEL_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(
            language,
            "未导入本地识别模型（推荐 {0}，支持 .zip/.tar.gz 或模型文件/目录导入）",
            I18nCatalog.tr(language, m.groupValues[1]),
        )
    }
    SUBTITLE_INCOMPAT_RUNTIME_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(
            language,
            "当前模型（{0}）需要 {1} 离线引擎，已导入程序（{2}）不兼容",
            I18nCatalog.tr(language, m.groupValues[1]),
            m.groupValues[2],
            m.groupValues[3],
        )
    }
    SUBTITLE_LOCAL_READY_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(
            language,
            "内置本地语音识别已就绪（引擎：{0} · 模型：{1}）",
            m.groupValues[1],
            I18nCatalog.tr(language, m.groupValues[2]),
        )
    }
    SUBTITLE_PHASE_PROGRESS_REGEX.matchEntire(raw)?.let { m ->
        val prefix = when (m.groupValues[1]) {
            "翻译字幕" -> I18nCatalog.format(language, "翻译字幕 ({0}/{1})", m.groupValues[2], m.groupValues[3])
            "阿里 FunASR 识别" -> I18nCatalog.format(language, "阿里 FunASR 识别 ({0}/{1})", m.groupValues[2], m.groupValues[3])
            "硅基流动识别" -> I18nCatalog.format(language, "硅基流动识别 ({0}/{1})", m.groupValues[2], m.groupValues[3])
            else -> I18nCatalog.format(language, "云端识别 ({0}/{1})", m.groupValues[2], m.groupValues[3])
        }
        return prefix
    }
    return I18nCatalog.tr(language, raw)
}
