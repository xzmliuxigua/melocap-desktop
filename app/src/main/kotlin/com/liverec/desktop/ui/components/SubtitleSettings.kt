package com.liverec.desktop.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import com.liverec.desktop.core.DesktopUtils
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.translate.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun SubtitleSettings(config: MonitorConfig) {
    var dependency by remember { mutableStateOf("检测中…") }
    var installGuidance by remember { mutableStateOf<SubtitleInstallGuidance?>(null) }
    LaunchedEffect(config.subtitleProjectPath,config.subtitlePythonPath) {
        val options=config.subtitleOptions()
        val available=withContext(Dispatchers.IO) { SubtitleBridge.isAvailable(options) }
        installGuidance=subtitleInstallGuidance(available)
        dependency=withContext(Dispatchers.IO) { SubtitleBridge.dependencyMessage(options) }
    }
    Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Text("语音识别与翻译由西瓜翻译提供，需先下载并配置连接目录。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Text(dependency,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurface)
        installGuidance?.let { guidance ->
            Text(guidance.message,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick={DesktopUtils.openUrl(guidance.downloadUrl)}) {
                Text("下载西瓜翻译",color=MaterialTheme.colorScheme.primary)
            }
        }
        OutlinedTextField(value=config.subtitleProjectPath,onValueChange={ value -> MonitorHost.store.updateConfig {it.copy(subtitleProjectPath=value)} },label={Text("翻译软件目录（空为自动查找）")},singleLine=true,modifier=Modifier.fillMaxWidth())
        OutlinedTextField(value=config.subtitlePythonPath,onValueChange={ value -> MonitorHost.store.updateConfig {it.copy(subtitlePythonPath=value)} },label={Text("Python 路径（空为软件自带环境）")},singleLine=true,modifier=Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
            Text("录制时自动生成字幕",color=MaterialTheme.colorScheme.onSurface)
            DesktopSwitch(config.autoSubtitle,{v -> MonitorHost.store.updateConfig {it.copy(autoSubtitle=v)}})
        }
        Text("完成一个分段后识别；录制优先，字幕在后台排队。未完成的任务可在媒体库重新生成。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
            Text("识别语言",color=MaterialTheme.colorScheme.onSurface)
            DesktopDropdown(options=listOf("auto","zh","en","ja","ko","yue"),selected=config.subtitleLanguage,labelFor={mapOf("auto" to "自动","zh" to "中文","en" to "英语","ja" to "日语","ko" to "韩语","yue" to "粤语")[it] ?: it},onSelect={v -> MonitorHost.store.updateConfig {it.copy(subtitleLanguage=v)}},modifier=Modifier.width(145.dp))
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
            Text("同时翻译字幕",color=MaterialTheme.colorScheme.onSurface)
            DesktopSwitch(config.subtitleTranslate,{v -> MonitorHost.store.updateConfig {it.copy(subtitleTranslate=v)}})
        }
        Text("翻译目标语言、模型和密钥沿用翻译软件配置。识别音频始终在本机处理。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        if(config.subtitleTranslate) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                Text("允许联网翻译",color=MaterialTheme.colorScheme.onSurface)
                DesktopSwitch(config.subtitleAllowNetwork,{v -> MonitorHost.store.updateConfig {it.copy(subtitleAllowNetwork=v)}})
            }
            Text("开启后，若翻译软件选择云端或在线后端，识别文字会发送到该服务；关闭时只允许本地翻译。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
            Text("剪辑成片字幕",color=MaterialTheme.colorScheme.onSurface)
            DesktopDropdown(options=listOf("none","soft","burn"),selected=config.subtitleExportMode,labelFor={when(it){"none"->"不导出";"burn"->"烧录到画面";else->"内嵌软字幕"}},onSelect={v -> MonitorHost.store.updateConfig {it.copy(subtitleExportMode=v)}},modifier=Modifier.width(145.dp))
        }
        Text("软字幕保留可开关的文字轨道并附同名 SRT；烧录后字幕成为画面的一部分。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
