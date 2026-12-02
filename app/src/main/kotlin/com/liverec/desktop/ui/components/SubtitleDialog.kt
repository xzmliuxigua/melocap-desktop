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
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.*
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubtitleDialog(files: List<File>, sessionDir: File?, onDismiss: () -> Unit, onChanged: () -> Unit = {}) {
    val config by MonitorHost.config.collectAsState()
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
    var importingRuntime by remember { mutableStateOf(false) }
    var engineState by remember {
        mutableStateOf(
            BuiltInSubtitleState(
                status = if (config.subtitleModuleEnabled) BuiltInSubtitleStatus.RUNTIME_MISSING else BuiltInSubtitleStatus.DISABLED,
                engineMode = config.subtitleEngineMode,
                message = "检测字幕组件中…",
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
        if (state != null && message in setOf("准备中…", "已加入字幕队列", "正在取消")) {
            message = ""
        }
    }
    val completedState = state?.takeIf { !it.busy }
    LaunchedEffect(completedState, taskKey) {
        if (dir != null) {
            count = withContext(Dispatchers.IO) { loadCuesFor(files.firstOrNull(), targetSession).size }
            onChanged()
        }
    }

    DesktopModalDialog(
        onDismissRequest = onDismiss,
        title = "语音字幕",
        subtitle = videoFile?.name ?: targetSession?.name,
        width = 480.dp,
        confirmButton = {
            DesktopPrimaryButton(
                enabled = taskKey != null && !busy && !launching && !inspecting && !importingRuntime && files.isNotEmpty() && engineState.ready,
                onClick = {
                    scope.launch {
                        launching = true
                        message = "准备中…"
                        try {
                            val started = if (videoFile != null) {
                                SubtitleService.generateForFile(videoFile, config)
                            } else {
                                SubtitleService.generate(checkNotNull(targetSession), files, config)
                            }
                            message = if (started) "" else "未能入队：文件正在使用或字幕队列已满"
                            busy = SubtitleService.isBusyKey(taskKey!!)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            message = e.message ?: "启动失败"
                        } finally {
                            launching = false
                        }
                    }
                },
            ) {
                Text(if (count > 0) "重新生成" else "生成字幕")
            }
        },
        dismissButton = {
            DesktopSecondaryButton(onClick = onDismiss) { Text("关闭") }
        },
        extraFooterStart = {
            DesktopSecondaryButton(
                enabled = dir != null && !busy && !launching,
                onClick = {
                    val chooser = JFileChooser().apply { fileFilter = FileNameExtensionFilter("SRT 字幕", "srt") }
                    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                        val file = chooser.selectedFile
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    SubtitleService.importSrt(
                                        dir!!,
                                        file.readText(Charsets.UTF_8),
                                        videoFile,
                                    )
                                }
                                count = withContext(Dispatchers.IO) { loadCuesFor(files.firstOrNull(), targetSession).size }
                                message = "已导入 $count 句"
                                onChanged()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                message = e.message ?: "导入失败"
                            }
                        }
                    }
                },
            ) {
                Text("导入 SRT")
            }
            if (busy && taskKey != null) {
                DesktopGhostButton(
                    danger = true,
                    onClick = { SubtitleService.cancelKey(taskKey); message = "正在取消" },
                ) {
                    Text("取消任务")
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
                    text = "已有 $count 句字幕",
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
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(AppleColors.SurfaceElevated.copy(alpha = 0.55f))
                    .border(
                        width = if (showNotReadyWarning) 1.dp else 0.7.dp,
                        color = if (showNotReadyWarning) AppleColors.WarningText.copy(alpha = 0.55f) else AppleColors.HairlineBorder,
                        shape = RoundedCornerShape(12.dp),
                    )
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = if (inspecting) "内置字幕引擎：检测字幕组件中…" else "内置字幕引擎：${engineState.message}",
                    fontSize = 12.sp,
                    color = when {
                        inspecting -> AppleColors.LabelSecondary
                        engineState.ready -> AppleColors.LabelPrimary
                        else -> AppleColors.WarningText
                    },
                )
                if (showNotReadyWarning) {
                    FlowRow(
                        modifier = Modifier.padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (engineState.status == BuiltInSubtitleStatus.RUNTIME_MISSING) {
                            DesktopSecondaryButton(
                                enabled = !busy && !launching && !importingRuntime,
                                onClick = {
                                    val chooser = JFileChooser().apply {
                                        dialogTitle = "选择离线识别引擎 (.exe) 或引擎目录"
                                        fileSelectionMode = JFileChooser.FILES_AND_DIRECTORIES
                                        fileFilter = FileNameExtensionFilter("离线引擎 (.exe) 或引擎目录", "exe")
                                    }
                                    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                        val chosen = chooser.selectedFile ?: return@DesktopSecondaryButton
                                        scope.launch {
                                            importingRuntime = true
                                            try {
                                                val imported = withContext(Dispatchers.IO) {
                                                    BuiltInSubtitleRuntime.importRuntime(chosen)
                                                }
                                                inspectTick++
                                                message = "已导入离线引擎：${imported.name}"
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                message = "导入失败：${e.message ?: "未知错误"}"
                                            } finally {
                                                importingRuntime = false
                                            }
                                        }
                                    }
                                },
                            ) {
                                Text(if (importingRuntime) "正在导入…" else "导入离线引擎 (.exe/目录)")
                            }
                            DesktopSecondaryButton(
                                onClick = {
                                    scope.launch(Dispatchers.IO) {
                                        DesktopUtils.openDirectory(
                                            BuiltInSubtitleRuntime.runtimeDir(),
                                            createIfMissing = true,
                                        )
                                    }
                                },
                            ) {
                                Text("打开引擎目录")
                            }
                        }
                        DesktopSecondaryButton(
                            enabled = !inspecting && !importingRuntime,
                            onClick = { inspectTick++ },
                        ) {
                            Text("重新检测")
                        }
                    }
                }
                val translateActive = subtitleTranslationEnabled(config)
                val effectiveTransCfg = BuiltInSubtitleEngine.resolveEffectiveTranslationConfig(config.subtitleOptions())
                val isLocalTranslator = BuiltInSubtitleEngine.isLocalTranslationEndpoint(effectiveTransCfg)
                Text(
                    text = if (translateActive) {
                        when {
                            config.subtitleAllowNetwork -> "翻译已开启：识别完成后将调用设置的翻译引擎生成双语。"
                            isLocalTranslator -> "翻译已开启（本机/局域网模型）：未允许公网联网，仍将调用本地服务生成双语。"
                            else -> "当前已开启双语但未允许联网，将仅保留原文。"
                        }
                    } else {
                        "当前只识别原文。"
                    },
                    fontSize = 11.5.sp,
                    color = AppleColors.LabelSecondary,
                )
            }
            state?.let {
                val statusColor = when (it.phase) {
                    "失败" -> AppleColors.DangerText
                    "未完成", "部分完成", "无语音", "已取消" -> AppleColors.WarningText
                    "完成" -> AppleColors.SuccessText
                    else -> AppleColors.Accent
                }
                val statusText = listOf(it.phase, it.message)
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
                val msgColor = if (message.contains("失败")) AppleColors.DangerText else AppleColors.LabelSecondary
                Text(message, fontSize = 12.sp, color = msgColor)
            }
            Text(
                text = "如需导入/更换模型或彻底卸载字幕组件释放空间，请前往「设置 → 语音字幕」。",
                fontSize = 11.5.sp,
                color = AppleColors.LabelTertiary,
            )
        }
    }
}
