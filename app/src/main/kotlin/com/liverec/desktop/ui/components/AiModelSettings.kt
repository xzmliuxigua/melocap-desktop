package com.liverec.desktop.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.liverec.desktop.data.*
import com.liverec.desktop.monitor.MonitorHost
import kotlinx.coroutines.launch
import com.liverec.desktop.analysis.AiClient
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr

@Composable
fun AiModelSettings() {
    if (!com.liverec.desktop.analysis.AiHighlightsAvailability.enabled) {
        AiHighlightsComingSoon()
        return
    }
    val config by MonitorHost.config.collectAsState()
    val language = LocalAppLanguage.current
    var editing by remember { mutableStateOf<AiProfile?>(null) }
    var status by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(tr("AI 爆点"), style = MaterialTheme.typography.titleMedium)
        Text(tr("分析模型综合弹幕、字幕和画面；图像模型负责识别抽帧。"), style = MaterialTheme.typography.bodySmall)
        val ids = listOf("") + config.aiProfiles.map { it.id }
        Text(tr("分析模型"))
        DesktopDropdown(ids, config.activeAiProfileId,
            { id -> config.aiProfiles.find { it.id == id }?.displayName ?: I18nCatalog.tr(language, "未选择") },
            { id -> MonitorHost.store.updateConfig { it.copy(activeAiProfileId = id) } }, Modifier.fillMaxWidth())
        Text(tr("图像模型（需支持图片输入）"))
        DesktopDropdown(ids, config.visionAiProfileId,
            { id -> config.aiProfiles.find { it.id == id }?.displayName ?: I18nCatalog.tr(language, "不使用画面") },
            { id -> MonitorHost.store.updateConfig { it.copy(visionAiProfileId = id) } }, Modifier.fillMaxWidth())
        Text(tr("画面抽样数量"))
        DesktopDropdown(listOf(4, 8, 12, 24), config.aiFrameCount, { I18nCatalog.format(language, "{0} 张", it) },
            { n -> MonitorHost.store.updateConfig { it.copy(aiFrameCount = n) } }, Modifier.width(140.dp))
        Text(tr("点击分析才发送摘要和抽帧到所选接口。缺少字幕时会明确标注，可在分析窗口导入 SRT。"), style = MaterialTheme.typography.bodySmall)
        config.aiProfiles.forEach { profile ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(profile.displayName + " · " + profile.model, Modifier.weight(1f))
                TextButton(onClick = { editing = profile }) { Text(tr("编辑")) }
                TextButton(onClick = {
                    scope.launch {
                        status = I18nCatalog.tr(language, "测试中")
                        status = when (val result = AiClient.testConnection(profile)) {
                            is AiClient.TestResult.Ok -> I18nCatalog.format(language, "连接成功 {0} ms", result.latencyMillis)
                            is AiClient.TestResult.Failed -> result.message
                        }
                    }
                }) { Text(tr("测试")) }
            }
        }
        DesktopSecondaryButton(onClick = { editing = AiProfile(name = I18nCatalog.tr(language, "新模型")) }) { Text(tr("添加模型")) }
        if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)
    }
    editing?.let { original ->
        var draft by remember(original.id) { mutableStateOf(original) }
        var key by remember(original.id) { mutableStateOf("") }
        DesktopModalDialog(
            onDismissRequest = { editing = null },
            title = tr("模型配置"),
            width = 480.dp,
            confirmButton = {
                DesktopPrimaryButton(
                    onClick = {
                        val saved = draft.sanitized()
                        if (key.isNotBlank()) Credentials.setAiKeyFor(saved.id, key.trim())
                        MonitorHost.store.updateConfig { c ->
                            c.copy(aiProfiles = c.aiProfiles.filterNot { it.id == saved.id } + saved)
                        }
                        editing = null
                    },
                ) {
                    Text(tr("保存"))
                }
            },
            dismissButton = {
                DesktopSecondaryButton(onClick = { editing = null }) { Text(tr("取消")) }
            },
        ) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DesktopTextField(draft.name, { draft = draft.copy(name = it) }, label = tr("名称"), singleLine = true)
                DesktopDropdown(AiProtocol.entries, draft.protocol, { I18nCatalog.tr(language, it.label) }, { protocol ->
                    draft = draft.copy(protocol = protocol, baseUrl = protocol.defaultBaseUrl, model = protocol.defaultModel)
                }, Modifier.fillMaxWidth())
                DesktopTextField(draft.baseUrl, { draft = draft.copy(baseUrl = it) }, label = tr("接口地址"), singleLine = true)
                DesktopTextField(draft.model, { draft = draft.copy(model = it) }, label = tr("模型名称"), singleLine = true)
                DesktopTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = tr("API Key（留空保留已有值）"),
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesktopSwitch(draft.localNoKey, { draft = draft.copy(localNoKey = it) })
                    Text(tr("无需密钥的本地接口"))
                }
                if (draft.protocol == AiProtocol.CUSTOM) {
                    DesktopTextField(
                        value = draft.customHeaders,
                        onValueChange = { draft = draft.copy(customHeaders = it) },
                        label = tr("请求头（密钥用 {key}）"),
                    )
                }
            }
        }
    }
}
