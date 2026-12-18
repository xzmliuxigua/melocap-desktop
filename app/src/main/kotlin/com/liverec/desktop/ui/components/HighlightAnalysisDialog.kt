package com.liverec.desktop.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.liverec.desktop.analysis.*
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import kotlinx.coroutines.*
import java.io.File
import javax.swing.JFileChooser

/** Analysis starts only after an explicit click; opening the panel sends nothing. */
@Composable
fun HighlightAnalysisDialog(
    files: List<File>, sessionDir: File?, onDismiss: () -> Unit,
    onPreview: ((HighlightSuggestion) -> Unit)? = null,
    onAdd: ((HighlightSuggestion) -> Unit)? = null,
    docked: Boolean = false,
    modifier: Modifier = Modifier,
) {
    if (!AiHighlightsAvailability.enabled) {
        AiHighlightsComingSoonPanel(onDismiss, docked, modifier)
        return
    }
    val language = LocalAppLanguage.current
    val config by MonitorHost.config.collectAsState()
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var items by remember { mutableStateOf(emptyList<HighlightSuggestion>()) }
    var template by remember { mutableStateOf(HighlightTemplate.DEFAULT) }
    var imported by remember { mutableStateOf<List<SubtitleCue>?>(null) }
    var importing by remember { mutableStateOf(false) }
    val busy = job?.isActive == true
    DisposableEffect(Unit) { onDispose { job?.cancel() } }
    LaunchedEffect(sessionDir) {
        if (sessionDir != null) items = withContext(Dispatchers.IO) { decodeHighlights(File(sessionDir, "highlights.json")) }
    }
    val content: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tr("结合弹幕、字幕和抽样画面。结果：时间段、标题、一句原因。"), style = MaterialTheme.typography.bodySmall)
            DesktopDropdown(HighlightTemplate.entries, template, { I18nCatalog.tr(language, it.title) }, { template = it }, Modifier.fillMaxWidth(), enabled = !busy)
            Text(
                tr(
                    "分析：{0}；图像：{1}",
                    config.aiProfiles.find { it.id == config.activeAiProfileId }?.displayName ?: tr("未配置"),
                    config.aiProfiles.find { it.id == config.visionAiProfileId }?.displayName ?: tr("未启用"),
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(tr("开始分析会将摘要及最多 {0} 张抽帧发送到所选接口。模型可在设置→AI 模型配置。", config.aiFrameCount), style = MaterialTheme.typography.bodySmall)
            DesktopSecondaryButton(enabled = !busy && !importing, onClick = {
                val chooser = JFileChooser().apply {
                    dialogTitle = I18nCatalog.tr(language, "导入字幕")
                    fileFilter = javax.swing.filechooser.FileNameExtensionFilter(I18nCatalog.tr(language, "SRT 字幕"), "srt")
                }
                if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                    importing = true
                    scope.launch {
                        try {
                            val cues = withContext(Dispatchers.IO) { parseHighlightSrt(chooser.selectedFile.readText(Charsets.UTF_8)) }
                            if (cues.isEmpty()) error = I18nCatalog.tr(language, "字幕没有有效时间轴") else { imported = cues; error = "" }
                        } catch (e: Exception) { error = I18nCatalog.tr(language, "字幕读取失败") }
                        finally { importing = false }
                    }
                }
            }) { Text(imported?.let { tr("已导入 {0} 句字幕", it.size) } ?: tr("导入 SRT")) }
            if (busy) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(progress) }
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            items.forEach { item ->
                HorizontalDivider()
                Text("${Format.formatClock(item.startMillis)}–${Format.formatClock(item.endMillis)}  ${item.title}", style = MaterialTheme.typography.titleSmall)
                Text(item.reason, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onPreview != null) TextButton(onClick = { onPreview(item) }) { Text(tr("定位")) }
                    if (onAdd != null) TextButton(onClick = { onAdd(item) }) { Text(tr("加入剪辑")) }
                }
            }
        }
    }
    val action: @Composable () -> Unit = {
        TextButton(enabled = !importing, onClick = {
            if (busy) { job?.cancel(); return@TextButton }
            error = ""
            job = scope.launch {
                try {
                    when (val result = MultimodalHighlights.analyze(files, sessionDir, config, template, { progress = it }, imported)) {
                        is AiClient.Result.Ok -> { items = result.items; if (items.isEmpty()) error = I18nCatalog.tr(language, "未找到足够明确的爆点") }
                        is AiClient.Result.Failed -> error = result.message
                    }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e.message ?: I18nCatalog.tr(language, "分析失败") }
                finally { job = null }
            }
        }) { Text(if (busy) tr("取消分析") else tr("开始分析")) }
    }
    if (docked) {
        Column(
            modifier = modifier.appleCardSurface(com.liverec.desktop.ui.theme.AppDimens.RadiusCard).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Text(tr("AI 爆点"), style = MaterialTheme.typography.titleMedium)
                DesktopGhostButton(onClick = { job?.cancel(); onDismiss() }) { Text(tr("收起")) }
            }
            HorizontalDivider()
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
            action()
        }
    } else {
        DesktopModalDialog(
            onDismissRequest = { job?.cancel(); onDismiss() },
            title = tr("AI 爆点"),
            width = 640.dp,
            confirmButton = action,
            dismissButton = { DesktopSecondaryButton(onClick = { job?.cancel(); onDismiss() }) { Text(tr("关闭")) } },
        ) {
            Box(Modifier.fillMaxWidth().heightIn(max = 500.dp)) { content() }
        }
    }
}
