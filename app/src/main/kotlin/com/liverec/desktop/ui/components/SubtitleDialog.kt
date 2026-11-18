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

@Composable
fun SubtitleDialog(files: List<File>, sessionDir: File?, onDismiss: ()->Unit, onChanged: ()->Unit = {}) {
    val config by MonitorHost.config.collectAsState()
    val dir=sessionDir ?: files.firstOrNull()?.parentFile
    val jobs by SubtitleService.jobs.collectAsState()
    val state=dir?.let {jobs[it.canonicalPath]}
    val scope=rememberCoroutineScope()
    var message by remember {mutableStateOf("")}
    var installation by remember { mutableStateOf(TranslatorState(TranslatorStatus.CHECKING,"检测中…")) }
    LaunchedEffect(config.subtitleExecutablePath, config.subtitleProjectPath, config.subtitleModelMode, config.subtitleAsrModelOverride) {
        installation=TranslatorInstallation.detect(config.subtitleOptions())
    }
    var count by remember {mutableStateOf(0)}
    var busy by remember {mutableStateOf(false)}
    LaunchedEffect(state,dir) {
        busy=state?.busy == true
    }
    val completedState = state?.takeIf { !it.busy }
    LaunchedEffect(completedState,dir) {
        if(dir!=null) {
            count=withContext(Dispatchers.IO) {loadCuesFor(files.firstOrNull(),sessionDir).size}
            onChanged()
        }
    }
    AlertDialog(onDismissRequest=onDismiss,title={Text("字幕")},text={
        Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text("已有 $count 句字幕")
            Text("电脑版西瓜翻译：${installation.message}",style=MaterialTheme.typography.bodySmall)
            Text("识别在本机运行。${if(config.subtitleTranslate) "翻译使用字幕模型设置，"+(if(config.subtitleAllowNetwork) "已允许联网翻译。" else "仅允许本地翻译。") else "当前只识别原文。"}",style=MaterialTheme.typography.bodySmall)
            state?.let {Text("${it.phase} · ${it.message}");if(busy) LinearProgressIndicator(progress={it.progress},modifier=Modifier.fillMaxWidth())}
            if(message.isNotBlank()) Text(message,style=MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Button(enabled=dir!=null&&!busy&&files.isNotEmpty()&&installation.ready,onClick={
                    scope.launch {
                        message="准备中…"
                        try {
                            val started=SubtitleService.generate(dir!!,files,config)
                            message=if(started) "已加入字幕队列" else "该场次已有字幕任务"
                            busy=SubtitleService.queue.isBusy(dir)
                        } catch(e: CancellationException) {throw e} catch(e: Exception) {message=e.message ?: "启动失败"}
                    }
                }) {Text(if(count>0) "重新生成" else "生成字幕")}
                OutlinedButton(enabled=dir!=null&&!busy,onClick={
                    val chooser=JFileChooser().apply {fileFilter=javax.swing.filechooser.FileNameExtensionFilter("SRT 字幕","srt")}
                    if(chooser.showOpenDialog(null)==JFileChooser.APPROVE_OPTION) {
                        val file=chooser.selectedFile
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {SubtitleService.importSrt(dir!!,file.readText(Charsets.UTF_8),if(sessionDir == null) files.firstOrNull() else null)}
                                count=withContext(Dispatchers.IO) {loadCuesFor(files.firstOrNull(),sessionDir).size}
                                message="已导入 $count 句";onChanged()
                            } catch(e: CancellationException) {throw e} catch(e: Exception) {message=e.message ?: "导入失败"}
                        }
                    }
                }) {Text("导入 SRT")}
                if(busy) TextButton(onClick={dir?.let {SubtitleService.cancel(it)};message="正在取消"}) {Text("取消任务")}
            }
            Text("关闭窗口后任务继续。退出软件会取消未完成任务并保留已有字幕；可下次手动补跑。",style=MaterialTheme.typography.bodySmall)
        }
    },confirmButton={TextButton(onClick=onDismiss){Text("关闭")}})
}
