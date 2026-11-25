package com.liverec.desktop.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.translate.*
import kotlinx.coroutines.*
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

@Composable
fun SubtitleDialog(files: List<File>, sessionDir: File?, onDismiss: () -> Unit, onChanged: () -> Unit = {}) {
    val config by MonitorHost.config.collectAsState()
    val isSingleStandalone = sessionDir == null && files.size == 1
    val dir = sessionDir ?: files.firstOrNull()?.parentFile
    val taskKey = if (isSingleStandalone) files[0].canonicalPath else dir?.canonicalPath
    val jobs by SubtitleService.jobs.collectAsState()
    val state = taskKey?.let { jobs[it] }
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("") }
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
    ) {
        engineState = withContext(Dispatchers.IO) { BuiltInSubtitleRuntime.inspect(config) }
    }
    var count by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(state, taskKey) {
        busy = state?.busy == true
    }
    val completedState = state?.takeIf { !it.busy }
    LaunchedEffect(completedState, taskKey) {
        if (dir != null) {
            count = withContext(Dispatchers.IO) { loadCuesFor(files.firstOrNull(), sessionDir).size }
            onChanged()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("语音字幕") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("已有 $count 句字幕")
                Text("内置字幕引擎：${engineState.message}", style = MaterialTheme.typography.bodySmall)
                Text(
                    if (config.subtitleTranslate) {
                        if (config.subtitleAllowNetwork) "翻译已开启：识别完成后将调用设置的翻译 API 生成双语。"
                        else "当前已开启双语但未允许联网，将仅保留原文。"
                    } else {
                        "当前只识别原文。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                state?.let {
                    Text("${it.phase} · ${it.message}")
                    if (busy) LinearProgressIndicator(progress = { it.progress }, modifier = Modifier.fillMaxWidth())
                }
                if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = taskKey != null && !busy && files.isNotEmpty() && engineState.ready,
                        onClick = {
                            scope.launch {
                                message = "准备中…"
                                try {
                                    val started = if (isSingleStandalone) {
                                        SubtitleService.generateForFile(files[0], config)
                                    } else {
                                        SubtitleService.generate(dir!!, files, config)
                                    }
                                    message = if (started) "已加入字幕队列" else "当前已有字幕任务在运行"
                                    busy = SubtitleService.isBusyKey(taskKey!!)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    message = e.message ?: "启动失败"
                                }
                            }
                        },
                    ) {
                        Text(if (count > 0) "重新生成" else "生成字幕")
                    }
                    OutlinedButton(
                        enabled = dir != null && !busy,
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
                                                if (sessionDir == null) files.firstOrNull() else null,
                                            )
                                        }
                                        count = withContext(Dispatchers.IO) { loadCuesFor(files.firstOrNull(), sessionDir).size }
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
                        TextButton(onClick = { SubtitleService.cancelKey(taskKey); message = "正在取消" }) {
                            Text("取消任务")
                        }
                    }
                }
                Text(
                    "如需导入/更换模型或彻底卸载字幕组件释放空间，请前往「设置 → 语音字幕」。",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}
