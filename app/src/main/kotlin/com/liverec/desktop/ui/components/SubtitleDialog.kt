package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.translate.*
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.*
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubtitleDialog(
    files: List<File>,
    sessionDir: File?,
    onDismiss: () -> Unit,
    onChanged: () -> Unit = {},
    onOpenSubtitleSettings: (() -> Unit)? = null,
) {
    val config by MonitorHost.config.collectAsState()
    val keyRevision by SubtitleKeys.revision.collectAsState()
    val language = LocalAppLanguage.current
    val videoFile = remember(files, sessionDir) { standaloneSubtitleTarget(sessionDir, files) }
    val targetSession = sessionDir.takeIf { videoFile == null }
    val dir = videoFile?.absoluteFile?.parentFile ?: targetSession
    val taskKey = (videoFile ?: targetSession)?.canonicalPath
    val jobs by SubtitleService.jobs.collectAsState()
    val state = taskKey?.let { jobs[it] }
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("") }
    var inspectTick by remember { mutableIntStateOf(0) }
    var inspecting by remember { mutableStateOf(true) }
    var importingAsset by remember { mutableStateOf(false) }
    var engineState by remember {
        mutableStateOf(
            BuiltInSubtitleState(
                status = if (config.subtitleModuleEnabled) BuiltInSubtitleStatus.RUNTIME_MISSING else BuiltInSubtitleStatus.DISABLED,
                engineMode = config.subtitleEngineMode,
                message = I18nCatalog.tr(language, "检测字幕组件中…"),
                storage = SubtitleStorageUsage(BuiltInSubtitleRuntime.root(), 0L, 0L, 0L, emptyList(), emptyList()),
            ),
        )
    }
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
        inspectTick,
    ) {
        inspecting = true
        try {
            engineState = withContext(Dispatchers.IO) { BuiltInSubtitleRuntime.inspect(config) }
        } finally {
            inspecting = false
        }
    }
    var count by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var launching by remember { mutableStateOf(false) }
    LaunchedEffect(state, taskKey) {
        busy = state?.busy == true
        val transientMsgs = setOf(
            I18nCatalog.tr(language, "准备中…"),
            I18nCatalog.tr(language, "已加入字幕队列"),
            I18nCatalog.tr(language, "正在取消"),
        )
        if (state != null && message in transientMsgs) {
            message = ""
        }
    }
    val completedState = state?.takeIf { !it.busy }
    val authFailedAtRevision = remember(state) { if (isSubtitleAuthFailure(state)) keyRevision else null }
    val activeAuthFailed = authFailedAtRevision != null &&
        keyRevision == authFailedAtRevision &&
        engineState.engineMode == "cloud" &&
        engineState.ready
    LaunchedEffect(completedState, taskKey) {
        if (dir != null) {
            count = withContext(Dispatchers.IO) { loadCuesFor(files.firstOrNull(), targetSession).size }
            onChanged()
        }
    }

    SubtitleDialogContent(
        subtitleTitle = videoFile?.name ?: targetSession?.name,
        config = config,
        engineState = engineState,
        inspecting = inspecting,
        importingAsset = importingAsset,
        taskState = state,
        authFailedOverride = activeAuthFailed,
        cueCount = count,
        busy = busy,
        launching = launching,
        canGenerate = taskKey != null && files.isNotEmpty(),
        canImportSrt = dir != null,
        message = message,
        onDismiss = onDismiss,
        onGenerate = {
            scope.launch {
                launching = true
                message = I18nCatalog.tr(language, "准备中…")
                try {
                    val started = if (videoFile != null) {
                        SubtitleService.generateForFile(videoFile, config)
                    } else {
                        SubtitleService.generate(checkNotNull(targetSession), files, config)
                    }
                    message = if (started) "" else I18nCatalog.tr(language, "未能入队：文件正在使用或字幕队列已满")
                    busy = SubtitleService.isBusyKey(taskKey!!)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    message = e.message ?: I18nCatalog.tr(language, "启动失败")
                } finally {
                    launching = false
                }
            }
        },
        onCancelTask = {
            if (taskKey != null) {
                SubtitleService.cancelKey(taskKey)
                message = I18nCatalog.tr(language, "正在取消")
            }
        },
        onImportSrt = {
            val chooser = JFileChooser().apply { fileFilter = FileNameExtensionFilter(I18nCatalog.tr(language, "SRT 字幕"), "srt") }
            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                val file = chooser.selectedFile
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            SubtitleService.importSrt(dir!!, file.readText(Charsets.UTF_8), videoFile)
                        }
                        count = withContext(Dispatchers.IO) { loadCuesFor(files.firstOrNull(), targetSession).size }
                        message = I18nCatalog.format(language, "已导入 {0} 句", count)
                        onChanged()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        message = e.message ?: I18nCatalog.tr(language, "导入失败")
                    }
                }
            }
        },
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
                val chosen = chooser.selectedFile ?: return@SubtitleDialogContent
                scope.launch {
                    importingAsset = true
                    try {
                        val imported = withContext(Dispatchers.IO) { BuiltInSubtitleRuntime.importRuntime(chosen) }
                        inspectTick++
                        message = I18nCatalog.format(language, "已导入离线引擎：{0}", imported.name)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        message = I18nCatalog.format(language, "导入失败：{0}", e.message ?: I18nCatalog.tr(language, "未知错误"))
                    } finally {
                        importingAsset = false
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
                val chosen = chooser.selectedFile ?: return@SubtitleDialogContent
                scope.launch {
                    importingAsset = true
                    message = I18nCatalog.tr(language, "正在解压导入模型压缩包…")
                    try {
                        val targetId = config.subtitleModel.asrLocalModelId.ifBlank { LocalAsrModelCatalog.DEFAULT_MODEL_ID }
                        val res = LocalAsrArchiveImporter.importFromArchive(
                            archiveFile = chosen,
                            rootDir = BuiltInSubtitleRuntime.root(),
                            targetModelId = targetId,
                            onProgress = { msg -> message = I18nCatalog.tr(language, msg) },
                        )
                        when (res) {
                            is ModelImportResult.Success -> {
                                MonitorHost.store.updateConfig { cur ->
                                    syncLegacySubtitleFields(
                                        cur.copy(subtitleModel = cur.subtitleModel.copy(asrLocalModelId = res.modelId)),
                                    )
                                }
                                inspectTick++
                                message = I18nCatalog.format(language, "已导入模型：{0}", I18nCatalog.tr(language, res.modelName))
                            }
                            is ModelImportResult.Failure -> {
                                message = I18nCatalog.format(language, "导入失败：{0}", I18nCatalog.tr(language, res.reason))
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } finally {
                        importingAsset = false
                    }
                }
            }
        },
        onOpenRuntimeDir = {
            scope.launch(Dispatchers.IO) {
                DesktopUtils.openDirectory(BuiltInSubtitleRuntime.runtimeDir(), createIfMissing = true)
            }
        },
        onEnableNetwork = {
            MonitorHost.store.updateConfig { cur -> cur.copy(subtitleAllowNetwork = true) }
            inspectTick++
        },
        onEnableModule = {
            MonitorHost.store.updateConfig { cur -> cur.copy(subtitleModuleEnabled = true) }
            inspectTick++
        },
        onRefreshInspect = { inspectTick++ },
        onOpenSubtitleSettings = onOpenSubtitleSettings?.let { open ->
            {
                onDismiss()
                open()
            }
        },
    )
}

internal fun isSubtitleAuthFailure(taskState: SubtitleTaskState?): Boolean {
    if (taskState == null || taskState.phase != "失败") return false
    val msg = taskState.message
    return msg.contains("HTTP 401") ||
        msg.contains("HTTP 403") ||
        msg.contains("Token is invalid", ignoreCase = true) ||
        msg.contains("invalid api key", ignoreCase = true) ||
        msg.contains("Unauthorized", ignoreCase = true)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SubtitleDialogContent(
    subtitleTitle: String?,
    config: com.liverec.desktop.data.MonitorConfig,
    engineState: BuiltInSubtitleState,
    inspecting: Boolean,
    importingAsset: Boolean,
    taskState: SubtitleTaskState?,
    authFailedOverride: Boolean? = null,
    cueCount: Int,
    busy: Boolean,
    launching: Boolean,
    canGenerate: Boolean,
    canImportSrt: Boolean,
    message: String,
    onDismiss: () -> Unit,
    onGenerate: () -> Unit,
    onCancelTask: () -> Unit,
    onImportSrt: () -> Unit,
    onImportRuntime: () -> Unit,
    onImportModelArchive: () -> Unit,
    onOpenRuntimeDir: () -> Unit,
    onEnableNetwork: () -> Unit,
    onEnableModule: () -> Unit,
    onRefreshInspect: () -> Unit,
    onOpenSubtitleSettings: (() -> Unit)? = null,
) {
    val language = LocalAppLanguage.current
    val authFailed = authFailedOverride ?: (
        isSubtitleAuthFailure(taskState) &&
            engineState.engineMode == "cloud" &&
            engineState.ready
        )

    DesktopModalDialog(
        onDismissRequest = onDismiss,
        title = tr("语音字幕"),
        subtitle = subtitleTitle,
        width = 500.dp,
        confirmButton = {
            DesktopPrimaryButton(
                enabled = canGenerate && !busy && !launching && !inspecting && !importingAsset && engineState.ready,
                onClick = onGenerate,
            ) {
                Text(if (cueCount > 0) tr("重新生成") else tr("生成字幕"))
            }
        },
        dismissButton = {
            DesktopSecondaryButton(onClick = onDismiss) { Text(tr("关闭")) }
        },
        extraFooterStart = {
            DesktopSecondaryButton(
                enabled = canImportSrt && !busy && !launching,
                onClick = onImportSrt,
            ) {
                Text(tr("导入 SRT"))
            }
            if (busy) {
                DesktopGhostButton(
                    danger = true,
                    onClick = onCancelTask,
                ) {
                    Text(tr("取消任务"))
                }
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Text(
                    text = tr("已有 {0} 句字幕", cueCount),
                    style = TabularNumberStyle,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(AppleColors.SurfaceElevated)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
            val showNotReadyWarning = !inspecting && !engineState.ready
            val boxBorderColor = when {
                authFailed -> AppleColors.DangerText.copy(alpha = 0.6f)
                showNotReadyWarning -> AppleColors.WarningText.copy(alpha = 0.55f)
                else -> AppleColors.HairlineBorder
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(AppleColors.SurfaceElevated.copy(alpha = 0.55f))
                    .border(
                        width = if (showNotReadyWarning || authFailed) 1.dp else 0.7.dp,
                        color = boxBorderColor,
                        shape = RoundedCornerShape(12.dp),
                    )
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val engineHeaderText = when {
                    inspecting -> tr("内置字幕引擎：检测字幕组件中…")
                    authFailed -> tr("内置字幕引擎：云端鉴权失败（API Key 无效或站区不匹配）")
                    else -> tr("内置字幕引擎：{0}", localizeBuiltInSubtitleMessage(language, engineState.message))
                }
                val engineHeaderColor = when {
                    inspecting -> AppleColors.LabelSecondary
                    authFailed -> AppleColors.DangerText
                    engineState.ready -> AppleColors.LabelPrimary
                    else -> AppleColors.WarningText
                }
                Text(
                    text = engineHeaderText,
                    fontSize = 12.sp,
                    color = engineHeaderColor,
                )
                if (showNotReadyWarning || authFailed) {
                    FlowRow(
                        modifier = Modifier.padding(top = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (authFailed && onOpenSubtitleSettings != null) {
                            DesktopSecondaryButton(onClick = onOpenSubtitleSettings) {
                                Text(tr("前往更换 API Key"))
                            }
                        }
                        if (engineState.status == BuiltInSubtitleStatus.RUNTIME_MISSING) {
                            DesktopSecondaryButton(
                                enabled = !busy && !launching && !importingAsset,
                                onClick = onImportRuntime,
                            ) {
                                Text(if (importingAsset) tr("正在导入…") else tr("导入离线引擎 (.exe/.zip)"))
                            }
                            DesktopSecondaryButton(onClick = onOpenRuntimeDir) {
                                Text(tr("打开引擎目录"))
                            }
                        }
                        if (engineState.status == BuiltInSubtitleStatus.MODEL_MISSING) {
                            DesktopSecondaryButton(
                                enabled = !busy && !launching && !importingAsset,
                                onClick = onImportModelArchive,
                            ) {
                                Text(if (importingAsset) tr("正在导入…") else tr("导入模型包 (.zip)"))
                            }
                        }
                        if (engineState.status == BuiltInSubtitleStatus.CLOUD_CONFIG_MISSING && !config.subtitleAllowNetwork) {
                            DesktopSecondaryButton(onClick = onEnableNetwork) {
                                Text(tr("一键开启联网"))
                            }
                        }
                        if (engineState.status == BuiltInSubtitleStatus.DISABLED) {
                            DesktopSecondaryButton(onClick = onEnableModule) {
                                Text(tr("重新启用字幕"))
                            }
                        }
                        if (!authFailed && onOpenSubtitleSettings != null) {
                            DesktopSecondaryButton(onClick = onOpenSubtitleSettings) {
                                Text(tr("前往语音字幕设置"))
                            }
                        }
                        DesktopGhostButton(
                            enabled = !inspecting && !importingAsset,
                            onClick = onRefreshInspect,
                        ) {
                            Text(tr("重新检测"))
                        }
                    }
                }
                val translateActive = subtitleTranslationEnabled(config)
                val effectiveTransCfg = BuiltInSubtitleEngine.resolveEffectiveTranslationConfig(config.subtitleOptions())
                val isLocalTranslator = BuiltInSubtitleEngine.isLocalTranslationEndpoint(effectiveTransCfg)
                Text(
                    text = if (translateActive) {
                        when {
                            config.subtitleAllowNetwork -> tr("翻译已开启：识别完成后将调用设置的翻译引擎生成双语。")
                            isLocalTranslator -> tr("翻译已开启（本机/局域网模型）：未允许公网联网，仍将调用本地服务生成双语。")
                            else -> tr("当前已开启双语但未允许联网，将仅保留原文。")
                        }
                    } else {
                        tr("当前只识别原文。")
                    },
                    fontSize = 11.5.sp,
                    color = AppleColors.LabelSecondary,
                )
            }
            taskState?.let {
                val statusColor = when (it.phase) {
                    "失败" -> AppleColors.DangerText
                    "未完成", "部分完成", "无语音", "已取消" -> AppleColors.WarningText
                    "完成" -> AppleColors.SuccessText
                    else -> AppleColors.Accent
                }
                val statusText = listOf(
                    localizeBuiltInSubtitleMessage(language, it.phase),
                    localizeBuiltInSubtitleMessage(language, it.message),
                )
                    .filter { part -> part.isNotBlank() }
                    .joinToString(" · ")
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(statusText, fontSize = 12.sp, color = statusColor)
                    if (busy) {
                        LinearProgressIndicator(
                            progress = { it.progress },
                            color = AppleColors.Accent,
                            trackColor = AppleColors.SurfaceElevated,
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                        )
                    }
                }
            }
            if (message.isNotBlank()) {
                val failWord = I18nCatalog.tr(language, "失败")
                val msgColor = if (message.contains("失败") || message.contains(failWord, ignoreCase = true)) AppleColors.DangerText else AppleColors.LabelSecondary
                Text(message, fontSize = 12.sp, color = msgColor)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = tr("如需导入/更换模型或调整语音识别与翻译，可进入「设置 → 语音字幕」。"),
                    fontSize = 11.5.sp,
                    color = AppleColors.LabelTertiary,
                    modifier = Modifier.weight(1f),
                )
                if (onOpenSubtitleSettings != null && engineState.ready && !authFailed) {
                    Spacer(Modifier.width(8.dp))
                    DesktopGhostButton(onClick = onOpenSubtitleSettings) {
                        Text(tr("语音字幕设置"), fontSize = 11.5.sp)
                    }
                }
            }
        }
    }
}
