package com.liverec.desktop.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.translate.*
import com.liverec.desktop.ui.theme.*
import kotlinx.coroutines.*
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

@Composable
fun SubtitleSettings(config: MonitorConfig,
    onConfigChange: (MonitorConfig)->Unit = {updated -> MonitorHost.store.updateConfig {updated}},
    detect: suspend (SubtitleOptions, Boolean)->TranslatorState = {options,refresh -> TranslatorInstallation.detect(options,refresh)},
) {
    var state by remember { mutableStateOf(TranslatorState(TranslatorStatus.CHECKING,"检测中…")) }
    var refresh by remember { mutableStateOf(0) }
    var message by remember { mutableStateOf("") }
    var editingModels by remember { mutableStateOf(false) }
    val scope=rememberCoroutineScope()
    LaunchedEffect(config.subtitleExecutablePath,config.subtitleProjectPath,config.subtitleModelMode,config.subtitleAsrModelOverride,refresh) {
        state=state.copy(status=TranslatorStatus.CHECKING,message="检测中…")
        state=detect(config.subtitleOptions(),refresh>0)
    }
    SubtitleSettingsContent(config,state,message,
        onChange=onConfigChange,
        onRefresh={refresh++},
        onOpen={models -> scope.launch {
            message=withContext(Dispatchers.IO) {TranslatorInstallation.open(state,false)}.orEmpty()
        }},
        onOpenModels={scope.launch {
            state=state.copy(status=TranslatorStatus.CHECKING,message="读取当前模型设置…")
            val current=detect(config.subtitleOptions(),true)
            state=current
            if(current.jobOverridesSupported && current.status in listOf(TranslatorStatus.READY,TranslatorStatus.DEPENDENCY_MISSING)) editingModels=true
            else message=current.message
        }},
        onDownload={DesktopUtils.openUrl(SUBTITLE_TRANSLATOR_RELEASES)},
        onBrowse={
            val chooser=JFileChooser().apply {
                fileSelectionMode=JFileChooser.FILES_ONLY
                fileFilter=FileNameExtensionFilter("西瓜翻译程序 (*.exe)","exe")
                (state.executable ?: config.subtitleExecutablePath.takeIf {it.isNotBlank()}?.let(::File))?.let {selectedFile=it}
            }
            if(chooser.showOpenDialog(null)==JFileChooser.APPROVE_OPTION) {
                MonitorHost.store.updateConfig {it.copy(subtitleExecutablePath=chooser.selectedFile.absolutePath)}
            }
        })
    if(editingModels) SubtitleModelSettingsDialog(config,state.modelSettings,onSave={ updated ->
        onConfigChange(config.copy(
            subtitleModelMode=updated.subtitleModelMode, subtitleAsrModelOverride=updated.subtitleAsrModelOverride,
            subtitleTranslationBackendOverride=updated.subtitleTranslationBackendOverride,
            subtitleTranslationModelOverride=updated.subtitleTranslationModelOverride,
            subtitleTranslationBaseUrlOverride=updated.subtitleTranslationBaseUrlOverride,
            subtitleSourceLanguageOverride=updated.subtitleSourceLanguageOverride,
            subtitleTargetLanguageOverride=updated.subtitleTargetLanguageOverride,
            subtitleDomainStyleOverride=updated.subtitleDomainStyleOverride, subtitleLanguage=updated.subtitleLanguage,
        ))
        editingModels=false
        refresh++
    },onDismiss={editingModels=false})
}

/** Pure card content: no process, browser, configuration store or physical input. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubtitleSettingsContent(
    config: MonitorConfig,
    state: TranslatorState,
    message: String="",
    onChange: (MonitorConfig)->Unit,
    onRefresh: ()->Unit,
    onOpen: (Boolean)->Unit,
    onOpenModels: ()->Unit = {},
    onDownload: ()->Unit,
    onBrowse: ()->Unit,
) {
    var advanced by remember {mutableStateOf(false)}
    var path by remember(config.subtitleExecutablePath) {mutableStateOf(config.subtitleExecutablePath)}
    Column(verticalArrangement=Arrangement.spacedBy(18.dp)) {
        SubtitleCard("识别与翻译") {
            Text("请先下载安装电脑版西瓜翻译，配合使用语音识别与翻译。",color=AppleColors.LabelSecondary,style=MaterialTheme.typography.bodySmall)
            Text("西瓜翻译 ${state.version.ifBlank {"版本未知"}}",color=AppleColors.LabelPrimary,style=MaterialTheme.typography.bodyMedium)
            val statusColor=when(state.status) {
                TranslatorStatus.READY -> AppleColors.Accent
                TranslatorStatus.FAILED -> StatusColors.Error
                TranslatorStatus.CHECKING,TranslatorStatus.VERIFIED -> AppleColors.LabelSecondary
                else -> StatusColors.Queued
            }
            Text(state.message,color=statusColor,style=MaterialTheme.typography.bodySmall)
            if(state.status==TranslatorStatus.CHECKING) LinearProgressIndicator(modifier=Modifier.fillMaxWidth())
            DesktopSecondaryButton(onClick={onOpen(false)},enabled=state.executable?.isFile==true,modifier=Modifier.fillMaxWidth()) {Text("打开西瓜翻译")}
            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                TextButton(onClick=onDownload) {Text("下载电脑版")}
                TextButton(onClick=onRefresh,enabled=state.status!=TranslatorStatus.CHECKING) {Text("重新检测")}
            }
            Button(onClick=onOpenModels,enabled=state.jobOverridesSupported && state.status in listOf(TranslatorStatus.READY,TranslatorStatus.DEPENDENCY_MISSING),modifier=Modifier.fillMaxWidth(),shape=AppDimens.RadiusControl) {Text("语音识别与翻译模型")}
            Text(if(config.subtitleModelMode=="override") "配置来源：录制端独立覆盖" else "配置来源：跟随西瓜翻译",color=AppleColors.Accent,style=MaterialTheme.typography.bodySmall)
            Text("跟随西瓜翻译或仅为录制端设置独立模型。API Key 仍由西瓜翻译读取，不会复制。",color=AppleColors.LabelSecondary,style=MaterialTheme.typography.bodySmall)
            if(state.ready && !state.jobOverridesSupported) Text("此版本支持字幕生成，但独立模型设置需要更新电脑版西瓜翻译。",color=StatusColors.Queued,style=MaterialTheme.typography.bodySmall)
            if(message.isNotBlank()) Text(message,color=StatusColors.Error,style=MaterialTheme.typography.bodySmall)
            TextButton(onClick={advanced=!advanced}) {Text(if(advanced) "收起高级连接设置" else "高级连接设置")}
            if(advanced) {
                Text("实际路径：${state.executable?.absolutePath ?: "未找到"}",color=AppleColors.LabelSecondary,style=MaterialTheme.typography.bodySmall)
                OutlinedTextField(value=path,onValueChange={path=it},label={Text("LiveTranslator.exe 路径")},placeholder={Text("留空自动查找")},modifier=Modifier.fillMaxWidth(),singleLine=true)
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    DesktopSecondaryButton(onClick={onChange(config.copy(subtitleExecutablePath=path.trim()));onRefresh()}) {Text("应用")}
                    DesktopSecondaryButton(onClick=onBrowse) {Text("浏览…")}
                    DesktopSecondaryButton(onClick={path="";onChange(config.copy(subtitleExecutablePath=""));onRefresh()}) {Text("自动查找")}
                }
                Text("选择解压目录中的程序。旧版没有字幕联动接口时，请下载兼容版本后重新检测。",color=AppleColors.LabelTertiary,style=MaterialTheme.typography.bodySmall)
            }
        }
        SubtitleCard("字幕生成") {
            SubtitleToggle("录制时自动生成字幕",config.autoSubtitle) {onChange(config.copy(autoSubtitle=it))}
            Text("完成一个分段后后台识别，录制优先。未完成的任务可在媒体库重新生成。",color=AppleColors.LabelSecondary,style=MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                Text("识别语言",color=AppleColors.LabelPrimary)
                DesktopDropdown(options=listOf("auto","zh","en","ja","ko","yue"),selected=config.subtitleLanguage,
                    labelFor={mapOf("auto" to "自动","zh" to "中文","en" to "英语","ja" to "日语","ko" to "韩语","yue" to "粤语")[it] ?: it},
                    onSelect={onChange(config.copy(subtitleLanguage=it))},modifier=Modifier.width(145.dp))
            }
            SubtitleToggle("生成双语对照字幕",config.subtitleTranslate) {onChange(config.copy(subtitleTranslate=it))}
            Text("关闭时仅保留原文；开启时使用上方选择的翻译配置。",color=AppleColors.LabelSecondary,style=MaterialTheme.typography.bodySmall)
            if(config.subtitleTranslate) {
                SubtitleToggle("允许联网翻译",config.subtitleAllowNetwork) {onChange(config.copy(subtitleAllowNetwork=it))}
                Text("开启后，在线翻译后端会把识别文字发送到对应服务；关闭时只允许本地翻译。",color=AppleColors.LabelSecondary,style=MaterialTheme.typography.bodySmall)
            }
        }
        SubtitleCard("字幕导出") {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                Text("剪辑成片字幕",color=AppleColors.LabelPrimary)
                DesktopDropdown(options=listOf("none","soft","burn"),selected=config.subtitleExportMode,
                    labelFor={when(it){"none"->"不导出";"burn"->"烧录到画面";else->"内嵌软字幕"}},
                    onSelect={onChange(config.copy(subtitleExportMode=it))},modifier=Modifier.width(155.dp))
            }
            Text("软字幕保留可开关的文字轨道并附同名 SRT；烧录后字幕成为画面的一部分。",color=AppleColors.LabelSecondary,style=MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SubtitleCard(title: String,content: @Composable ColumnScope.()->Unit) {
    Card(modifier=Modifier.fillMaxWidth().border(0.8.dp,AppleColors.HairlineBorder,AppDimens.RadiusCard),shape=AppDimens.RadiusCard,
        colors=CardDefaults.cardColors(containerColor=AppleColors.CardBackground)) {
        Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text(title,color=AppleColors.LabelPrimary,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.Bold)
            content()
        }
    }
}
@Composable
private fun SubtitleToggle(label: String,checked: Boolean,onChange: (Boolean)->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Text(label,color=AppleColors.LabelPrimary,modifier=Modifier.weight(1f))
        DesktopSwitch(checked,onChange)
    }
}
