package com.liverec.desktop.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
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
import androidx.compose.runtime.rememberUpdatedState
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
import com.liverec.desktop.translate.EndpointUrlPolicy
import com.liverec.desktop.translate.EngineCatalog
import com.liverec.desktop.translate.LocalAsrArchiveImporter
import com.liverec.desktop.translate.LocalAsrModelCatalog
import com.liverec.desktop.translate.ModelImportResult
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
import com.liverec.desktop.ui.guide.GuideAnchorId
import com.liverec.desktop.ui.guide.InlineGuideTrigger
import com.liverec.desktop.ui.guide.LocalGuideAnchorRegistry
import com.liverec.desktop.ui.guide.guideAnchor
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
    onRouteChange: (SubtitleSettingsRoute) -> Unit = {},
    onStartSubtitleGuide: (() -> Unit)? = null,
) {
    val language = LocalAppLanguage.current
    val latestConfig by rememberUpdatedState(config)
    val keyRevision by SubtitleKeys.revision.collectAsState()
    var refresh by remember { mutableIntStateOf(0) }
    var detectCompleted by remember { mutableStateOf(false) }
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
    var confirmReleaseMemory by remember { mutableStateOf(false) }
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
        keyRevision,
        refresh,
    ) {
        state = withContext(Dispatchers.IO) { detect(config) }
        detectCompleted = true
    }

    SubtitleSettingsContent(
        config = config,
        state = state,
        detectCompleted = detectCompleted,
        message = message,
        busyAction = busyAction,
        onChange = { next -> onConfigChange(syncLegacySubtitleFields(next)) },
        onRefresh = { refresh++ },
        onRouteChange = onRouteChange,
        onStartSubtitleGuide = onStartSubtitleGuide,
        onImportRuntime = {
            val chooser = JFileChooser().apply {
                dialogTitle = I18nCatalog.tr(language, "选择离线识别引擎 (.exe / .zip / .tar.gz / 引擎目录)")
                fileSelectionMode = JFileChooser.FILES_AND_DIRECTORIES
                fileFilter = FileNameExtensionFilter(
                    I18nCatalog.tr(language, "离线引擎 (*.exe, *.zip, *.tar.gz, *.tar.bz2) 或引擎目录"),
                    "exe", "zip", "gz", "tgz", "tar", "bz2",
                )
            }
            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                val chosen = chooser.selectedFile ?: return@SubtitleSettingsContent
                scope.launch {
                    busyAction = true
                    try {
                        message = runCatching {
                            val dst = withContext(Dispatchers.IO) { BuiltInSubtitleRuntime.importRuntime(chosen) }
                            I18nCatalog.format(language, "已导入本地引擎：{0}", dst.name)
                        }.getOrElse { I18nCatalog.format(language, "导入失败：{0}", it.message.orEmpty()) }
                    } finally {
                        busyAction = false
                        refresh++
                    }
                }
            }
        },
        onImportModelArchive = {
            val chooser = JFileChooser().apply {
                dialogTitle = I18nCatalog.tr(language, "选择离线模型压缩包 (.zip / .tar.gz / .tar.bz2)")
                fileSelectionMode = JFileChooser.FILES_ONLY
                fileFilter = FileNameExtensionFilter(
                    I18nCatalog.tr(language, "模型压缩包 (*.zip, *.tar.gz, *.tgz, *.tar, *.tar.bz2)"),
                    "zip", "gz", "tgz", "tar", "bz2",
                )
            }
            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                val chosen = chooser.selectedFile ?: return@SubtitleSettingsContent
                scope.launch {
                    busyAction = true
                    message = I18nCatalog.tr(language, "正在解压导入模型压缩包…")
                    try {
                        val targetId = latestConfig.subtitleModel.asrLocalModelId.ifBlank { LocalAsrModelCatalog.DEFAULT_MODEL_ID }
                        val res = LocalAsrArchiveImporter.importFromArchive(
                            archiveFile = chosen,
                            rootDir = BuiltInSubtitleRuntime.root(),
                            targetModelId = targetId,
                            onProgress = { msg -> message = I18nCatalog.tr(language, msg) },
                        )
                        message = when (res) {
                            is ModelImportResult.Success -> {
                                val cur = latestConfig
                                onConfigChange(
                                    syncLegacySubtitleFields(
                                        cur.copy(
                                            subtitleModel = cur.subtitleModel.copy(
                                                asrLocalModelId = res.modelId,
                                            ),
                                        ),
                                    ),
                                )
                                I18nCatalog.format(language, "已导入模型「{0}」（{1} 个文件）", I18nCatalog.tr(language, res.modelName), res.fileCount)
                            }
                            is ModelImportResult.Failure -> I18nCatalog.format(language, "导入失败：{0}", I18nCatalog.tr(language, res.reason))
                        }
                    } finally {
                        busyAction = false
                        refresh++
                    }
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
                    try {
                        message = runCatching {
                            val dst = withContext(Dispatchers.IO) { BuiltInSubtitleRuntime.importModel(chosen) }
                            val cur = latestConfig
                            if (cur.subtitleAsrModel.isBlank()) {
                                onConfigChange(syncLegacySubtitleFields(cur.copy(subtitleAsrModel = dst.name, subtitleModel = cur.subtitleModel.copy(asrLocalModelId = dst.name))))
                            }
                            I18nCatalog.format(language, "已导入模型：{0}", dst.name)
                        }.getOrElse { I18nCatalog.format(language, "导入模型失败：{0}", it.message.orEmpty()) }
                    } finally {
                        busyAction = false
                        refresh++
                    }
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
                    try {
                        message = runCatching {
                            val dst = withContext(Dispatchers.IO) { BuiltInSubtitleRuntime.importModel(chosen) }
                            val allPresets = withContext(Dispatchers.IO) { LocalAsrModelCatalog.getAllPresets() }
                            val matchedPreset = allPresets.firstOrNull { it.id.equals(dst.name, ignoreCase = true) }
                            val cur = latestConfig
                            if (matchedPreset != null) {
                                onConfigChange(
                                    syncLegacySubtitleFields(
                                        cur.copy(
                                            subtitleModel = cur.subtitleModel.copy(asrLocalModelId = matchedPreset.id),
                                        ),
                                    ),
                                )
                            } else if (cur.subtitleAsrModel.isBlank()) {
                                onConfigChange(syncLegacySubtitleFields(cur.copy(subtitleAsrModel = dst.name, subtitleModel = cur.subtitleModel.copy(asrLocalModelId = dst.name))))
                            }
                            I18nCatalog.format(language, "已导入模型目录：{0}", dst.name)
                        }.getOrElse { I18nCatalog.format(language, "导入模型目录失败：{0}", it.message.orEmpty()) }
                    } finally {
                        busyAction = false
                        refresh++
                    }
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
                try {
                    val freed = withContext(Dispatchers.IO) { BuiltInSubtitleRuntime.clearCache() }
                    message = if (freed > 0L) {
                        I18nCatalog.format(language, "已清理缓存 {0}", Format.formatBytes(freed))
                    } else {
                        I18nCatalog.tr(language, "当前没有可清理的临时缓存")
                    }
                } finally {
                    busyAction = false
                    refresh++
                }
            }
        },
        onReleaseMemory = {
            confirmReleaseMemory = true
        },
        onRequestUninstall = {
            clearGlossaryOnUninstall = false
            confirmUninstall = true
        },
    )

    if (confirmReleaseMemory) {
        DesktopModalDialog(
            onDismissRequest = { if (!busyAction) confirmReleaseMemory = false },
            title = tr("确认释放字幕内存"),
            width = 420.dp,
            showCloseButton = false,
            dismissOnClickOutside = !busyAction,
            confirmButton = {
                DesktopPrimaryButton(
                    enabled = !busyAction,
                    onClick = {
                        scope.launch {
                            busyAction = true
                            try {
                                withContext(Dispatchers.IO) {
                                    SubtitleService.shutdown()
                                    BuiltInSubtitleEngine.releaseMemory()
                                }
                                message = I18nCatalog.tr(language, "已终止活跃字幕任务并释放推理引擎内存")
                            } finally {
                                busyAction = false
                                confirmReleaseMemory = false
                                refresh++
                            }
                        }
                    },
                ) {
                    Text(if (busyAction) tr("释放中…") else tr("确认释放"))
                }
            },
            dismissButton = {
                DesktopSecondaryButton(enabled = !busyAction, onClick = { confirmReleaseMemory = false }) {
                    Text(tr("取消"))
                }
            },
        ) {
            Text(
                tr("将终止当前正在排队的字幕识别任务并释放本地推理子进程与内存；已导入的引擎、模型文件及已生成的 .srt 字幕均会完整保留。"),
                color = AppleColors.LabelSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }

    if (confirmUninstall) {
        val projectedBytes = if (clearGlossaryOnUninstall) {
            state.storage.totalWithGlossaryBytes
        } else {
            state.storage.totalBytes
        }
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
                            try {
                                val report = withContext(Dispatchers.IO) {
                                    SubtitleService.shutdown()
                                    BuiltInSubtitleRuntime.uninstallAndRelease(
                                        includeGlossary = clearGlossaryOnUninstall,
                                    ) { BuiltInSubtitleEngine.releaseMemory() }
                                }
                                val cur = latestConfig
                                onConfigChange(
                                    syncLegacySubtitleFields(
                                        cur.copy(subtitleModuleEnabled = false, autoSubtitle = false),
                                    ),
                                )
                                message = if (report.success) {
                                    I18nCatalog.format(language, "已卸载字幕模块并释放 {0}", Format.formatBytes(report.freedBytes))
                                } else {
                                    I18nCatalog.format(language, "已关闭字幕模块，部分文件被占用未能删除（已释放 {0}）", Format.formatBytes(report.freedBytes))
                                }
                            } finally {
                                busyAction = false
                                confirmUninstall = false
                                refresh++
                            }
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
                    "将立即停止正在进行的字幕识别、释放子进程资源，并删除以下用户导入的本地字幕组件：\n\n• 用户离线引擎：{0}\n• 离线语音模型：{1}\n• 临时音频缓存：{2}\n共预计释放：{3}\n\n您录播与导出目录中已生成的 .srt 字幕会完整保留；日后如需使用可随时在此页面重新启用。",
                    Format.formatBytes(state.storage.runtimeBytes),
                    Format.formatBytes(state.storage.modelsBytes),
                    Format.formatBytes(state.storage.cacheBytes),
                    Format.formatBytes(projectedBytes),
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
    detectCompleted: Boolean = true,
    message: String = "",
    busyAction: Boolean = false,
    onChange: (MonitorConfig) -> Unit,
    onRefresh: () -> Unit = {},
    onRouteChange: (SubtitleSettingsRoute) -> Unit = {},
    onStartSubtitleGuide: (() -> Unit)? = null,
    onImportRuntime: () -> Unit = {},
    onImportModelArchive: () -> Unit = {},
    onImportModelFile: () -> Unit = {},
    onImportModelDir: () -> Unit = {},
    onOpenStorageDir: () -> Unit = {},
    onClearCache: () -> Unit = {},
    onReleaseMemory: () -> Unit = {},
    onRequestUninstall: () -> Unit = {},
    initialRoute: SubtitleSettingsRoute = SubtitleSettingsRoute.OVERVIEW,
) {
    var route by rememberSaveable(initialRoute) { mutableStateOf(initialRoute) }
    var asrPickerInitialTab by rememberSaveable { mutableStateOf<Int?>(null) }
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

    fun navigateTo(next: SubtitleSettingsRoute) {
        if (route != next) {
            route = next
            onRouteChange(next)
        }
    }

    val guideRegistry = LocalGuideAnchorRegistry.current
    val guideScrollReq = guideRegistry?.scrollRequest
    LaunchedEffect(guideScrollReq) {
        val target = guideScrollReq?.anchorId
        val isSubtitleAnchor = target == GuideAnchorId.SETTINGS_SECTION_SUBTITLE_MAIN ||
            target == GuideAnchorId.SETTINGS_SUBTITLE_QUICK_GUIDE ||
            target == GuideAnchorId.SETTINGS_SUBTITLE_CORE_ENGINE ||
            target == GuideAnchorId.SETTINGS_SUBTITLE_RUNTIME_STORAGE ||
            target == GuideAnchorId.SETTINGS_SUBTITLE_UNINSTALL_ACTIONS ||
            target == GuideAnchorId.SETTINGS_SUBTITLE_GENERATION_PRIVACY ||
            target == GuideAnchorId.SETTINGS_SUBTITLE_EXPORT
        if (isSubtitleAnchor && route != SubtitleSettingsRoute.OVERVIEW) {
            navigateTo(SubtitleSettingsRoute.OVERVIEW)
        }
    }

    if (!config.subtitleModuleEnabled) {
        Column(
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_SECTION_SUBTITLE_MAIN),
        ) {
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

    AnimatedContent(
        targetState = route,
        transitionSpec = {
            AppMotion.drillTransitionSpec(isForward = targetState.ordinal >= initialState.ordinal)
        },
        label = "subtitle_settings_route_transition",
    ) { activeRoute ->
    when (activeRoute) {
        SubtitleSettingsRoute.OVERVIEW -> SubtitleOverviewContent(
            config = config,
            state = state,
            detectCompleted = detectCompleted,
            message = message,
            busyAction = busyAction,
            onChange = onChange,
            onOpenCoreEngine = { navigateTo(SubtitleSettingsRoute.CORE_ENGINE) },
            onOpenAsrPicker = { tab ->
                asrPickerInitialTab = tab
                navigateTo(SubtitleSettingsRoute.ASR_PICKER)
            },
            onOpenEnginePicker = {
                selectedTransProviderId = if (activeTranslationProviderId(config) == "NONE") {
                    "DEEPSEEK"
                } else {
                    ModelPresets.canonicalTranslationId(config.subtitleModel.translationProvider)
                }
                navigateTo(SubtitleSettingsRoute.ENGINE_PICKER)
            },
            onRefresh = onRefresh,
            onImportRuntime = onImportRuntime,
            onImportModelArchive = onImportModelArchive,
            onImportModelFile = onImportModelFile,
            onImportModelDir = onImportModelDir,
            onOpenStorageDir = onOpenStorageDir,
            onClearCache = onClearCache,
            onReleaseMemory = onReleaseMemory,
            onRequestUninstall = onRequestUninstall,
            onStartSubtitleGuide = onStartSubtitleGuide,
        )

        SubtitleSettingsRoute.CORE_ENGINE -> SubtitleCoreConfigHub(
            config = config,
            engineState = state,
            onOpenEnginePicker = {
                selectedTransProviderId = if (activeTranslationProviderId(config) == "NONE") {
                    "NONE"
                } else {
                    ModelPresets.canonicalTranslationId(config.subtitleModel.translationProvider)
                }
                navigateTo(SubtitleSettingsRoute.ENGINE_PICKER)
            },
            onOpenAsrPicker = {
                asrPickerInitialTab = null
                navigateTo(SubtitleSettingsRoute.ASR_PICKER)
            },
            onOpenGlossary = { navigateTo(SubtitleSettingsRoute.GLOSSARY) },
            onToggleRecognizeOnly = { only ->
                if (!only && ModelPresets.canonicalTranslationId(config.subtitleModel.translationProvider) == "NONE") {
                    selectedTransProviderId = "NONE"
                    navigateTo(SubtitleSettingsRoute.ENGINE_PICKER)
                } else {
                    onChange(withSubtitleTranslationEnabled(config, !only))
                }
            },
            onBack = { navigateTo(SubtitleSettingsRoute.OVERVIEW) },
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
                navigateTo(SubtitleSettingsRoute.MODEL_PICKER)
            },
            onSaveEngineConfig = { providerId, model, baseUrl, apiKey, thinking, activate ->
                val canonical = ModelPresets.canonicalTranslationId(providerId)
                if (apiKey.isNotEmpty() || !SubtitleKeys.isUsingSharedTranslationKey(canonical)) {
                    SubtitleKeys.setTranslationKeyFor(canonical, apiKey, syncLegacy = activate)
                }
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
                onRefresh()
            },
            onBack = { navigateTo(SubtitleSettingsRoute.CORE_ENGINE) },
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
                navigateTo(SubtitleSettingsRoute.ENGINE_PICKER)
            },
            onBack = { navigateTo(SubtitleSettingsRoute.ENGINE_PICKER) },
        )

        SubtitleSettingsRoute.ASR_PICKER -> SubtitleAsrPicker(
            modelConfig = config.subtitleModel,
            initialTab = asrPickerInitialTab,
            onRuntimeOrModelChanged = onRefresh,
            onSelectLocalAsr = { localModelId ->
                val nextSub = config.subtitleModel.copy(
                    asrEngine = AsrEngine.SENSEVOICE_LOCAL,
                    asrLocalModelId = localModelId,
                )
                onChange(syncLegacySubtitleFields(config.copy(subtitleModel = nextSub)))
                onRefresh()
            },
            onSaveCloudAsr = { engine, model, endpoint, apiKey, workspaceId, appId ->
                if (apiKey.isNotEmpty() || !SubtitleKeys.isUsingSharedAsrKey(engine.id)) {
                    SubtitleKeys.setAsrKeyFor(engine.id, apiKey, syncLegacy = true)
                }
                val nextSub = EngineCatalog.applyCloudAsrSelection(
                    cfg = config.subtitleModel,
                    engine = engine,
                    model = model,
                    endpoint = endpoint,
                    workspaceId = workspaceId,
                    appId = appId,
                )
                onChange(syncLegacySubtitleFields(config.copy(subtitleModel = nextSub)))
                onRefresh()
            },
            onUpdateVad = { minSilenceSec, maxSpeechSec ->
                val nextSub = config.subtitleModel.copy(
                    vadMinSilenceSec = minSilenceSec,
                    vadMaxSpeechSec = maxSpeechSec,
                ).sanitized()
                onChange(syncLegacySubtitleFields(config.copy(subtitleModel = nextSub)))
            },
            onBack = { navigateTo(SubtitleSettingsRoute.CORE_ENGINE) },
        )

        SubtitleSettingsRoute.GLOSSARY -> SubtitleGlossaryView(
            legacyPrompt = config.subtitleModel.glossaryPrompt,
            onBack = { navigateTo(SubtitleSettingsRoute.CORE_ENGINE) },
        )
    }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubtitleOverviewContent(
    config: MonitorConfig,
    state: BuiltInSubtitleState,
    detectCompleted: Boolean,
    message: String,
    busyAction: Boolean,
    onChange: (MonitorConfig) -> Unit,
    onOpenCoreEngine: () -> Unit,
    onOpenAsrPicker: (initialTab: Int?) -> Unit,
    onOpenEnginePicker: () -> Unit,
    onRefresh: () -> Unit,
    onImportRuntime: () -> Unit,
    onImportModelArchive: () -> Unit,
    onImportModelFile: () -> Unit,
    onImportModelDir: () -> Unit,
    onOpenStorageDir: () -> Unit,
    onClearCache: () -> Unit,
    onReleaseMemory: () -> Unit,
    onRequestUninstall: () -> Unit,
    onStartSubtitleGuide: (() -> Unit)? = null,
) {
    val language = LocalAppLanguage.current
    val sub = config.subtitleModel
    val terms by SubtitleGlossary.entriesFlow().collectAsState()
    val keyRevision by SubtitleKeys.revision.collectAsState()
    val recognizeOnly = !subtitleTranslationEnabled(config)
    val canonicalTrans = if (recognizeOnly) "NONE" else ModelPresets.canonicalTranslationId(sub.translationProvider)
    val transName = tr(EngineCatalog.translationDisplayName(canonicalTrans))
    val transColor = Color(EngineCatalog.translationBrandColor(canonicalTrans))
    val isLocalAsr = config.subtitleEngineMode != "cloud" && sub.asrEngine == AsrEngine.SENSEVOICE_LOCAL
    val allLocalPresets = remember(state.storage.models) {
        LocalAsrModelCatalog.getAllPresets(state.storage.rootDir)
    }
    val resolvedCloud = remember(config.subtitleModel, config.subtitleAsrApiUrl, config.subtitleAsrModel) {
        EngineCatalog.resolveEffectiveCloudAsr(config)
    }
    val asrPresetName = tr(
        if (isLocalAsr) {
            LocalAsrModelCatalog.getPresetById(
                state.storage.rootDir,
                sub.asrLocalModelId.ifBlank { LocalAsrModelCatalog.DEFAULT_MODEL_ID },
            ).shortName
        } else {
            resolvedCloud.spec?.shortName ?: resolvedCloud.engine.displayName
        },
    )
    val asrBadgeTint = when (state.status) {
        BuiltInSubtitleStatus.READY -> AppleColors.SystemGreen
        BuiltInSubtitleStatus.FFMPEG_MISSING -> AppleColors.DangerText
        BuiltInSubtitleStatus.DISABLED -> AppleColors.LabelSecondary
        else -> StatusColors.Queued
    }
    val asrBadgeText = when (state.status) {
        BuiltInSubtitleStatus.READY -> tr("ASR：{0}", asrPresetName)
        BuiltInSubtitleStatus.RUNTIME_MISSING -> tr("ASR：{0}（缺引擎）", asrPresetName)
        BuiltInSubtitleStatus.MODEL_MISSING -> tr("ASR：{0}（缺模型）", asrPresetName)
        BuiltInSubtitleStatus.CLOUD_CONFIG_MISSING -> tr("ASR：{0}（待配置）", asrPresetName)
        BuiltInSubtitleStatus.FFMPEG_MISSING -> tr("ASR：缺 FFmpeg")
        BuiltInSubtitleStatus.DISABLED -> tr("ASR：已关闭")
    }

    var guideExpanded by rememberSaveable(detectCompleted, state.ready) {
        mutableStateOf(detectCompleted && !state.ready)
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(18.dp),
        modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_SECTION_SUBTITLE_MAIN),
    ) {
        // Card 0: 快速上手引导（未就绪时展开直给操作，就绪后自动收敛为单行可展开条）
        SubtitleQuickGuideCard(
            config = config,
            state = state,
            isLocalAsr = isLocalAsr,
            keyRevision = keyRevision,
            busyAction = busyAction,
            expanded = guideExpanded,
            onToggleExpanded = { guideExpanded = !guideExpanded },
            onImportRuntime = onImportRuntime,
            onImportModelArchive = onImportModelArchive,
            onOpenAsrPicker = onOpenAsrPicker,
            onEnableNetwork = { onChange(config.copy(subtitleAllowNetwork = true)) },
            onStartSubtitleGuide = onStartSubtitleGuide,
            modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_SUBTITLE_QUICK_GUIDE),
        )

        // Card 1: 核心引擎与翻译入口
        SubtitleCard(
            title = tr("核心引擎与翻译"),
            modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_SUBTITLE_CORE_ENGINE),
        ) {
            Text(
                tr("统一配置语音识别引擎（本地离线 6 套 / 云端 4 套）、翻译大模型（商业 API / 本机 Ollama / 免费免密通道）、VAD 切分与术语库。"),
                color = AppleColors.LabelSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SubtitlePillBadge(
                    text = asrBadgeText,
                    tint = asrBadgeTint,
                )
                SubtitlePillBadge(
                    text = if (recognizeOnly) tr("翻译：仅识别原文") else tr("翻译：{0}", transName),
                    tint = transColor,
                )
                SubtitlePillBadge(
                    text = tr("术语：{0} 条生效", terms.count { it.enabled }),
                    tint = AppleColors.Accent,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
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
                DesktopSecondaryButton(onClick = { onOpenAsrPicker(if (isLocalAsr) 0 else 1) }) {
                    Text(tr("下载与管理识别引擎"), fontSize = 12.sp)
                }
                DesktopGhostButton(onClick = onOpenEnginePicker) {
                    Text(tr("配置翻译引擎"), fontSize = 12.sp)
                }
            }
        }

        // Card 2: 内置字幕引擎与组件 (存储 & 快速导入 & 释放内存)
        SubtitleCard(
            title = tr("内置字幕引擎与组件"),
            modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_SUBTITLE_RUNTIME_STORAGE),
        ) {
            Text(
                tr("字幕能力完全内置（安装包不预装模型权重，零外部软件联动），支持本地离线识别（模型与手机版通用）或云端 API 识别。"),
                color = AppleColors.LabelSecondary,
                style = MaterialTheme.typography.bodySmall,
            )

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("识别模式"), color = AppleColors.LabelPrimary, modifier = Modifier.weight(1f))
                DesktopFilterPill(
                    selected = isLocalAsr,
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
                    selected = !isLocalAsr,
                    onClick = {
                        val cloudEngine = if (sub.asrEngine == AsrEngine.SENSEVOICE_LOCAL) {
                            AsrEngine.SILICONFLOW_ASR
                        } else {
                            sub.asrEngine
                        }
                        onChange(
                            syncLegacySubtitleFields(
                                config.copy(
                                    subtitleEngineMode = "cloud",
                                    subtitleModel = sub.copy(asrEngine = cloudEngine),
                                ),
                            ),
                        )
                    },
                    label = tr("云端 API 识别"),
                )
            }

            val statusColor = when (state.status) {
                BuiltInSubtitleStatus.READY -> AppleColors.SuccessText
                BuiltInSubtitleStatus.FFMPEG_MISSING -> AppleColors.DangerText
                BuiltInSubtitleStatus.DISABLED -> AppleColors.LabelSecondary
                else -> AppleColors.WarningText
            }
            Text(localizeBuiltInSubtitleMessage(language, state.message), color = statusColor, style = MaterialTheme.typography.bodySmall)

            val bundledSuffix = if (state.storage.bundledRuntimes.isNotEmpty()) {
                tr(" · 含随包内置引擎")
            } else {
                ""
            }
            Text(
                tr(
                    "存储占用：{0}（引擎 {1} · 模型 {2} · 缓存 {3} · 术语 {4}）{5}",
                    Format.formatBytes(state.storage.totalBytes),
                    Format.formatBytes(state.storage.runtimeBytes),
                    Format.formatBytes(state.storage.modelsBytes),
                    Format.formatBytes(state.storage.cacheBytes),
                    Format.formatBytes(state.storage.glossaryBytes),
                    bundledSuffix,
                ),
                color = AppleColors.LabelSecondary,
                style = MaterialTheme.typography.bodySmall.merge(TabularNumberStyle),
            )
            SubtitleStorageBar(state.storage)

            if (isLocalAsr) {
                if (state.storage.models.isNotEmpty()) {
                    val modelNames = state.storage.models.map { it.name }
                    val activeModel = BuiltInSubtitleRuntime.matchModel(
                        state.storage.models,
                        sub.asrLocalModelId.ifBlank { config.subtitleAsrModel },
                    )?.name ?: modelNames.first()
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(tr("当前识别模型"), color = AppleColors.LabelPrimary)
                        DesktopDropdown(
                            options = modelNames,
                            selected = activeModel,
                            labelFor = { rawName ->
                                allLocalPresets.firstOrNull { it.id.equals(rawName, ignoreCase = true) }
                                    ?.let { I18nCatalog.tr(language, it.shortName) } ?: rawName
                            },
                            onSelect = { picked ->
                                val matchedPreset = allLocalPresets.firstOrNull { it.id.equals(picked, ignoreCase = true) }
                                val nextLocalId = matchedPreset?.id ?: picked
                                onChange(
                                    config.copy(
                                        subtitleAsrModel = picked,
                                        subtitleModel = sub.copy(asrLocalModelId = nextLocalId),
                                    ),
                                )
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
                    DesktopSecondaryButton(onClick = onImportModelArchive, enabled = !busyAction) { Text(tr("导入模型压缩包")) }
                    DesktopSecondaryButton(onClick = onImportModelFile, enabled = !busyAction) { Text(tr("导入模型文件")) }
                    DesktopSecondaryButton(onClick = onImportModelDir, enabled = !busyAction) { Text(tr("导入模型目录")) }
                    DesktopGhostButton(onClick = onOpenStorageDir) { Text(tr("打开组件目录")) }
                    DesktopGhostButton(onClick = onRefresh) { Text(tr("重新检测")) }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        tr("当前为云端识别模式；硅基流动与阿里百炼支持与翻译页共用 API Key。"),
                        color = AppleColors.LabelSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    DesktopSecondaryButton(onClick = { onOpenAsrPicker(1) }) {
                        Text(tr("配置云端 ASR"), fontSize = 12.sp)
                    }
                }
            }

            if (message.isNotBlank()) {
                Text(message, color = AppleColors.Accent, style = MaterialTheme.typography.bodySmall)
            }

            HorizontalDivider(
                color = AppleColors.HairlineBorder.copy(alpha = 0.65f),
                thickness = 0.6.dp,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_SUBTITLE_UNINSTALL_ACTIONS),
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
        SubtitleCard(
            title = tr("字幕生成"),
            modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_SUBTITLE_GENERATION_PRIVACY),
        ) {
            SubtitleToggle(tr("录制时自动生成字幕"), config.autoSubtitle) { onChange(config.copy(autoSubtitle = it)) }
            Text(tr("完成一个分段后后台识别，录制优先。未完成的任务可在播放器或媒体库手动补跑。"), color = AppleColors.LabelSecondary, style = MaterialTheme.typography.bodySmall)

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

            SubtitleToggle(tr("启用双语翻译"), !recognizeOnly) { enableTrans ->
                if (enableTrans && ModelPresets.canonicalTranslationId(sub.translationProvider) == "NONE") {
                    onOpenEnginePicker()
                } else {
                    onChange(withSubtitleTranslationEnabled(config, enableTrans))
                }
            }
            if (!recognizeOnly) {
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
            } else {
                Text(
                    tr("当前为仅识别模式，生成字幕时只输出原语言时间轴；如需双语请打开上方开关。"),
                    color = AppleColors.LabelSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        // Card 4: 字幕导出
        SubtitleCard(
            title = tr("字幕导出"),
            modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_SUBTITLE_EXPORT),
        ) {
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubtitleQuickGuideCard(
    config: MonitorConfig,
    state: BuiltInSubtitleState,
    isLocalAsr: Boolean,
    keyRevision: Long,
    busyAction: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onImportRuntime: () -> Unit,
    onImportModelArchive: () -> Unit,
    onOpenAsrPicker: (initialTab: Int?) -> Unit,
    onEnableNetwork: () -> Unit,
    onStartSubtitleGuide: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val language = LocalAppLanguage.current
    val hasAnyRuntime = state.storage.availableRuntimes.isNotEmpty()
    val hasCompatibleLocalRt = state.selectedRuntime != null || (state.status == BuiltInSubtitleStatus.MODEL_MISSING && hasAnyRuntime)
    val hasLocalModel = state.selectedModel != null || state.storage.models.isNotEmpty()
    val resolvedCloud = remember(config.subtitleModel, config.subtitleAsrApiUrl, config.subtitleAsrModel) {
        EngineCatalog.resolveEffectiveCloudAsr(config)
    }
    val hasCloudKey = remember(resolvedCloud.engine.id, config.subtitleAsrApiKey, keyRevision) {
        SubtitleKeys.getAsrKeyFor(resolvedCloud.engine.id, resolvedCloud.engine.id).isNotBlank() ||
            config.subtitleAsrApiKey.isNotBlank()
    }
    val accent = if (state.ready) AppleColors.SystemGreen else AppleColors.Accent

    Card(
        modifier = modifier
            .fillMaxWidth()
            .border(0.8.dp, accent.copy(alpha = 0.35f), AppDimens.RadiusCard),
        shape = AppDimens.RadiusCard,
        colors = CardDefaults.cardColors(containerColor = AppleColors.CardBackground),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(onClick = onToggleExpanded),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = tr("快速上手引导"),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                )
                SubtitlePillBadge(
                    text = if (state.ready) tr("已就绪") else tr("按步骤完成即可使用"),
                    tint = if (state.ready) AppleColors.SystemGreen else StatusColors.Queued,
                )
                Spacer(Modifier.weight(1f))
                if (onStartSubtitleGuide != null) {
                    InlineGuideTrigger(onClick = onStartSubtitleGuide)
                }
                Text(
                    text = if (expanded) tr("收起") else tr("查看指引"),
                    fontSize = 11.5.sp,
                    color = AppleColors.LabelSecondary,
                )
                Icon(
                    imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = AppleColors.LabelSecondary,
                    modifier = Modifier.size(16.dp),
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.65f), thickness = 0.7.dp)
                    if (isLocalAsr) {
                        GuideStepRow(
                            done = hasCompatibleLocalRt,
                            title = tr("1. 准备离线运行引擎（sherpa-onnx-offline.exe）"),
                            detail = if (state.runtimeIsBundled) {
                                tr("当前安装包已随包内置引擎，无需额外下载。")
                            } else if (hasCompatibleLocalRt) {
                                tr("已检测到离线引擎：{0}。", state.selectedRuntime?.name ?: state.storage.availableRuntimes.firstOrNull()?.name.orEmpty())
                            } else {
                                tr("网盘 01～06 仅含模型权重；电脑版需先导入 1 次 Windows 引擎（支持直接选 .exe、引擎目录或 .zip 压缩包）。")
                            },
                            actions = if (!hasCompatibleLocalRt) {
                                {
                                    DesktopSecondaryButton(onClick = onImportRuntime, enabled = !busyAction) {
                                        Text(tr("导入引擎 (.exe/.zip)"), fontSize = 12.sp)
                                    }
                                    DesktopGhostButton(onClick = { DesktopUtils.openUrl(LocalAsrModelCatalog.BACKUP_QUARK_URL) }) {
                                        Text(tr("夸克网盘"), fontSize = 12.sp)
                                    }
                                    DesktopGhostButton(onClick = { DesktopUtils.openUrl(LocalAsrModelCatalog.RUNTIME_RELEASE_URL) }) {
                                        Text(tr("GitHub 下载引擎"), fontSize = 12.sp)
                                    }
                                }
                            } else null,
                        )
                        GuideStepRow(
                            done = hasLocalModel,
                            title = tr("2. 下载并导入离线模型包（推荐 01_SenseVoice 或 02_Paraformer）"),
                            detail = if (hasLocalModel) {
                                tr("已导入本地模型权重，可随时前往「语音识别 (ASR)」切换其他语种模型。")
                            } else {
                                tr("01～06 模型包与手机版完全通用，下载 .zip 后点下方按钮一键导入，软件会自动识别模型架构。")
                            },
                            actions = if (!hasLocalModel) {
                                {
                                    DesktopSecondaryButton(onClick = onImportModelArchive, enabled = !busyAction) {
                                        Text(tr("导入模型包 (.zip)"), fontSize = 12.sp)
                                    }
                                    DesktopGhostButton(onClick = { DesktopUtils.openUrl(LocalAsrModelCatalog.BACKUP_QUARK_URL) }) {
                                        Text(tr("夸克网盘"), fontSize = 12.sp)
                                    }
                                }
                            } else null,
                        )
                        GuideStepRow(
                            done = state.ready,
                            title = tr("3. 开始生成字幕"),
                            detail = tr("打开任意录播播放器点顶栏「字幕」即可一键生成，或在下方开启「录制时自动生成字幕」。"),
                        )
                    } else {
                        val isLocalCloudEndpoint = remember(resolvedCloud.endpoint) {
                            resolvedCloud.endpoint.isNotBlank() && EndpointUrlPolicy.isLocalOrPrivateUrl(resolvedCloud.endpoint)
                        }
                        val cloudStep1Done = (isLocalCloudEndpoint || hasCloudKey) &&
                            resolvedCloud.model.isNotBlank() &&
                            (resolvedCloud.engine != AsrEngine.VOLCENGINE_ASR || resolvedCloud.appId.isNotBlank())
                        val cloudStep2Done = config.subtitleAllowNetwork || isLocalCloudEndpoint
                        GuideStepRow(
                            done = cloudStep1Done,
                            title = tr("1. 配置云端 ASR 服务商与 API Key"),
                            detail = if (cloudStep1Done) {
                                tr("已配置 {0}（模型：{1}）；如遇 HTTP 401 请点「测试连接」确认 Key 有效且站区匹配。", tr(resolvedCloud.spec?.shortName ?: resolvedCloud.engine.displayName), resolvedCloud.model)
                            } else {
                                tr("推荐「硅基流动 ASR」（SenseVoiceSmall 免费调用），且与硅基流动翻译共用同一把 Key。")
                            },
                            actions = {
                                DesktopSecondaryButton(onClick = { onOpenAsrPicker(1) }) {
                                    Text(if (cloudStep1Done) tr("更换或测试 Key") else tr("前往配置并测试"), fontSize = 12.sp)
                                }
                            },
                        )
                        GuideStepRow(
                            done = cloudStep2Done,
                            title = tr("2. 开启「允许联网（在线识别与翻译）」"),
                            detail = if (cloudStep2Done) {
                                tr("联网权限已开启，可正常发起云端语音转写。")
                            } else {
                                tr("当前处于离线保护状态，云端识别请求会被拦截。")
                            },
                            actions = if (!cloudStep2Done) {
                                {
                                    DesktopSecondaryButton(onClick = onEnableNetwork) {
                                        Text(tr("一键开启联网"), fontSize = 12.sp)
                                    }
                                }
                            } else null,
                        )
                        GuideStepRow(
                            done = state.ready,
                            title = tr("3. 生成单语或双语字幕"),
                            detail = tr("如需同时翻译成中文/外语，在下方打开「启用双语翻译」或在「核心引擎配置」选好翻译引擎。"),
                        )
                    }
                    if (!isLocalAsr && state.status == BuiltInSubtitleStatus.CLOUD_CONFIG_MISSING) {
                        Text(
                            text = I18nCatalog.tr(language, "提示：硅基流动国内站（cloud.siliconflow.cn）与国际站（.com）密钥不互通，401 报错时请检查站区。"),
                            fontSize = 11.5.sp,
                            color = AppleColors.LabelTertiary,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GuideStepRow(
    done: Boolean,
    title: String,
    detail: String,
    actions: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = if (done) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (done) AppleColors.SystemGreen else StatusColors.Queued,
            modifier = Modifier.padding(top = 2.dp).size(16.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = title,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppleColors.LabelPrimary,
            )
            Text(
                text = detail,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = AppleColors.LabelSecondary,
            )
            if (actions != null) {
                FlowRow(
                    modifier = Modifier.padding(top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    actions()
                }
            }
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
private fun SubtitleCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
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
private val SUBTITLE_LOCAL_BUNDLED_READY_REGEX = Regex("""^内置本地语音识别已就绪（随包引擎：(.+) · 模型：(.+)）$""")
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
    SUBTITLE_LOCAL_BUNDLED_READY_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(
            language,
            "内置本地语音识别已就绪（随包引擎：{0} · 模型：{1}）",
            m.groupValues[1],
            I18nCatalog.tr(language, m.groupValues[2]),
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
