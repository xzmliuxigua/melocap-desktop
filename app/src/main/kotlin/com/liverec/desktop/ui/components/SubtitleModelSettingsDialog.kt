package com.liverec.desktop.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.translate.*
import com.liverec.desktop.ui.theme.*

private val languages = linkedMapOf(
    "auto" to "自动检测", "ja" to "日语", "en" to "英语", "ko" to "韩语", "zh" to "中文", "yue" to "粤语",
    "zh-Hans" to "简体中文", "zh-Hant" to "繁体中文", "ru" to "俄语", "de" to "德语", "fr" to "法语",
    "es" to "西班牙语", "pt" to "葡萄牙语", "it" to "意大利语", "th" to "泰语", "vi" to "越南语",
    "id" to "印尼语", "ar" to "阿拉伯语", "hi" to "印地语", "tr" to "土耳其语", "pl" to "波兰语", "nl" to "荷兰语", "uk" to "乌克兰语",
)
private val backends = linkedMapOf("none" to "不翻译", "local_nmt" to "本地离线翻译", "cloud" to "DeepSeek", "custom" to "自定义 API", "free" to "微软在线翻译")
private val domains = linkedMapOf("general" to "通用", "game_anime" to "动漫游戏", "business" to "商务", "academic" to "学术", "entertainment" to "影视综艺")

@Composable
fun SubtitleModelSettingsDialog(config: MonitorConfig, snapshot: TranslatorSettingsSnapshot?, onSave: (MonitorConfig)->Unit, onDismiss: ()->Unit) {
    DesktopModalDialog(onDismissRequest=onDismiss, width=680.dp, showCloseButton=false) {
        SubtitleModelSettingsContent(config,snapshot,onSave,onDismiss)
    }
}

/** A local draft. Only Save/Restore invoke the caller; opening or cancelling never writes configuration. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubtitleModelSettingsContent(config: MonitorConfig, snapshot: TranslatorSettingsSnapshot?, onSave: (MonitorConfig)->Unit, onDismiss: ()->Unit) {
    var draft by remember { mutableStateOf(config) }
    val editing = draft.subtitleModelMode == "override"
    val effective = runCatching { draft.effectiveSubtitleSettings(snapshot) }.getOrNull()
    val selectedAsr = effective?.localAsrModel.orEmpty()
    val backend = effective?.translationBackend.orEmpty()
    val models = snapshot?.translationModels.orEmpty().filter { it.backend == backend }
    val error = when {
        snapshot == null -> "当前版本未提供模型设置，请更新电脑版西瓜翻译后重新检测。"
        effective == null -> "请填写不含密钥、查询参数或片段的 HTTP(S) 地址。"
        snapshot.asrModels.none { it.id == selectedAsr && it.available } -> "所选识别模型未安装，请在西瓜翻译中安装后重新检测。"
        backend == "local_nmt" && models.none {it.id == effective.translationModel && it.available} -> "所选本地翻译模型未安装，请在西瓜翻译中安装后重新检测。"
        backend == "local_nmt" && models.firstOrNull {it.id==effective.translationModel}?.let {
            (it.sourceLanguages.isNotEmpty() && effective.sourceLanguage !in it.sourceLanguages) ||
                (it.targetLanguages.isNotEmpty() && effective.targetLanguage !in it.targetLanguages)
        } == true -> "所选翻译模型不支持该语言组合，请更换模型或源语言、目标语言。"
        backend in listOf("cloud","custom") && effective.translationModel.isBlank() -> "请填写翻译模型名称。"
        backend == "custom" && effective.translationBaseUrl.isBlank() && !effective.translationBaseUrlRedacted -> "请填写自定义 API 地址。"
        else -> ""
    }
    Column(Modifier.fillMaxWidth().heightIn(max=560.dp).padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Text("语音识别与翻译模型",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold,color=AppleColors.LabelPrimary)
        Column(Modifier.weight(1f,false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text(if(editing) "配置来源：录制端独立覆盖" else "配置来源：跟随西瓜翻译",color=AppleColors.Accent)
            snapshot?.let { current ->
                Text("西瓜翻译当前设置",fontWeight=FontWeight.Medium,color=AppleColors.LabelPrimary)
                val s=current.settings
                Text("${s.localAsrModel} · ${backends[s.translationBackend] ?: s.translationBackend} · ${s.translationModel.ifBlank {"无翻译模型"}}\n${languages[s.sourceLanguage] ?: s.sourceLanguage} → ${languages[s.targetLanguage] ?: s.targetLanguage}",
                    color=AppleColors.LabelSecondary,style=MaterialTheme.typography.bodySmall)
                if(s.asrEngine!="local_sensevoice") Text("西瓜翻译当前使用云识别；录制字幕仍使用其选中的本地模型，录音不会上传。",style=MaterialTheme.typography.bodySmall,color=StatusColors.Queued)
                OutlinedButton(onClick={draft=config.copyTranslatorModels(current)},modifier=Modifier.fillMaxWidth()) {Text("复制当前设置到录制端")}
            }
            if(editing && snapshot!=null) {
                ModelChoice("本地识别模型","subtitle-asr",snapshot.asrModels.map {it.id},selectedAsr,
                    {id -> snapshot.asrModels.firstOrNull {it.id==id}?.let {"${it.name} · ${if(it.available) "可用" else "未安装"}"} ?: "$id · 未安装"}) {
                    draft=draft.copy(subtitleAsrModelOverride=it)
                }
                ModelChoice("识别语言","subtitle-asr-language",listOf("auto","zh","en","ja","ko","yue"),draft.subtitleLanguage,{languages[it] ?: it}) {
                    draft=draft.copy(subtitleLanguage=it)
                }
                ModelChoice("翻译方式","subtitle-backend",backends.keys.toList(),backend,{backends[it] ?: it}) {chosen ->
                    val model=if(chosen==snapshot.settings.translationBackend) snapshot.settings.translationModel
                        else snapshot.translationModels.firstOrNull {it.backend==chosen && it.selected}?.id
                            ?: snapshot.translationModels.firstOrNull {it.backend==chosen}?.id.orEmpty()
                    draft=draft.copy(subtitleTranslationBackendOverride=chosen,subtitleTranslationModelOverride=model)
                }
                if(backend=="local_nmt") {
                    ModelChoice("翻译模型","subtitle-nmt",models.map {it.id},effective?.translationModel.orEmpty(),{id ->
                        models.firstOrNull {it.id==id}?.let {"${it.name} · ${if(it.available) "可用" else "未安装"}"} ?: "$id · 未安装"
                    }) {draft=draft.copy(subtitleTranslationModelOverride=it)}
                } else if(backend in listOf("cloud","custom")) {
                    DesktopTextField(
                        value=draft.subtitleTranslationModelOverride,
                        onValueChange={draft=draft.copy(subtitleTranslationModelOverride=it)},
                        label="翻译模型名称",
                        placeholder=effective?.translationModel.orEmpty(),
                        singleLine=true,
                        modifier=Modifier.fillMaxWidth(),
                        fieldModifier=Modifier.testTag("subtitle-translation-model"),
                    )
                    if(models.isNotEmpty()) ModelChoice("已配置的模型","subtitle-model-preset",models.map {it.id},effective?.translationModel.orEmpty(),{it}) {draft=draft.copy(subtitleTranslationModelOverride=it)}
                }
                if(backend=="custom") {
                    DesktopTextField(
                        value=draft.subtitleTranslationBaseUrlOverride,
                        onValueChange={draft=draft.copy(subtitleTranslationBaseUrlOverride=it)},
                        label="自定义 API 地址",
                        placeholder="留空沿用西瓜翻译",
                        singleLine=true,
                        modifier=Modifier.fillMaxWidth(),
                        fieldModifier=Modifier.testTag("subtitle-base-url"),
                    )
                    Text("支持标准 API 路径；特殊路径或含凭据地址请在西瓜翻译配置并留空沿用。更换地址不会复用另一服务的密钥。",style=MaterialTheme.typography.bodySmall,color=AppleColors.LabelSecondary)
                    if(snapshot.settings.translationBaseUrlRedacted) Text("原地址为特殊路径或含凭据，已隐藏；留空时仍由西瓜翻译读取。",style=MaterialTheme.typography.bodySmall,color=AppleColors.LabelSecondary)
                }
                ModelChoice("翻译源语言","subtitle-source",languages.keys.filter {it !in listOf("zh-Hans","zh-Hant")},effective?.sourceLanguage.orEmpty(),{languages[it] ?: it}) {draft=draft.copy(subtitleSourceLanguageOverride=it)}
                ModelChoice("目标语言","subtitle-target",languages.keys.filter {it !in listOf("auto","zh","yue")},effective?.targetLanguage.orEmpty(),{languages[it] ?: it}) {draft=draft.copy(subtitleTargetLanguageOverride=it)}
                ModelChoice("翻译风格","subtitle-domain",domains.keys.toList(),effective?.domainStyle.orEmpty(),{domains[it] ?: it}) {draft=draft.copy(subtitleDomainStyleOverride=it)}
                if(backend in listOf("cloud","custom","free")) Text("在线翻译还需要在字幕生成中打开“生成双语对照字幕”和“允许联网翻译”。",style=MaterialTheme.typography.bodySmall,color=AppleColors.LabelSecondary)
            }
            Text("覆盖只用于录制软件，不会修改西瓜翻译。已开始的录制沿用开录时的设置。",color=AppleColors.LabelSecondary,style=MaterialTheme.typography.bodySmall)
            Text("API Key 仍由西瓜翻译读取，录制端不保存或导出密钥。识别音频始终在本机处理。",color=AppleColors.LabelSecondary,style=MaterialTheme.typography.bodySmall)
            if(error.isNotEmpty()) Text(error,color=StatusColors.Error,style=MaterialTheme.typography.bodySmall)
        }
        HorizontalDivider(color=AppleColors.HairlineBorder)
        FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            DesktopGhostButton(onClick={onSave(config.followTranslatorModels())}) {Text("恢复跟随西瓜翻译")}
            DesktopSecondaryButton(onClick=onDismiss) {Text("取消")}
            DesktopPrimaryButton(enabled=editing && error.isEmpty(),onClick={onSave(draft)}) {Text("保存覆盖")}
        }
    }
}

@Composable
private fun ModelChoice(label: String, tag: String, choices: List<String>, value: String, labelFor: (String)->String, onSelect: (String)->Unit) {
    Column(verticalArrangement=Arrangement.spacedBy(5.dp)) {
        Text(label,style=MaterialTheme.typography.bodySmall,color=AppleColors.LabelSecondary)
        DesktopDropdown(choices,value,labelFor,onSelect,Modifier.fillMaxWidth().semantics(mergeDescendants=true){}.testTag(tag))
    }
}
