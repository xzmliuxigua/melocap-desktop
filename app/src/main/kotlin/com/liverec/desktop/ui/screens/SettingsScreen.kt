package com.liverec.desktop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AppVersion
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.core.RemoteUpdateInfo
import com.liverec.desktop.core.UpdateChecker
import com.liverec.desktop.core.UpdateCheckResult
import com.liverec.desktop.ui.components.UpdateDialog
import com.liverec.desktop.data.*
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.postprocess.GpuEncoder
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.translate.SubtitleBridge
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.components.BilibiliQrDialog
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.AppDimens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import javax.swing.JFileChooser

/**
 * AI 接口区。多套配置 + 协议选择 + 连接测试。
 *
 * 为什么要多套：用户手上往往同时有几度 Key。单套时每次想换
 * 都要重填 URL / 模型 / Key 三个字段——上一版就是卡在这里：
 * 用户只填了 Key，而 Base URL 与模型名是空串（界面上显示的是
 * placeholder 灰字，看着像已经填好），请求必然被拒。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AiSettingsSection(config: MonitorConfig) {
    val revision by com.liverec.desktop.data.Credentials.revision.collectAsState()
    val scope = rememberCoroutineScope()
    val profiles = config.aiProfiles
    val active = config.activeAiProfile

    var testState by remember { mutableStateOf<AiTestState>(AiTestState.Idle) }

    // 切换/编辑配置后，上一次的测试结论就不再可信。
    LaunchedEffect(active?.id, active?.baseUrl, active?.model, active?.protocol) {
        if (testState !is AiTestState.Idle) testState = AiTestState.Idle
    }

    fun updateActive(transform: (AiProfile) -> AiProfile) {
        val current = active ?: return
        val next = transform(current).sanitized()
        MonitorHost.store.updateConfig { cfg ->
            cfg.copy(aiProfiles = cfg.aiProfiles.map { if (it.id == current.id) next else it })
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                "接入模型分析弹幕与字幕",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                "可存多套配置随时切换；支持 OpenAI 兼容、Anthropic、Gemini 与自定义请求头。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OutlinedButton(
            onClick = {
                val created = AiProfile(name = "新配置 ${profiles.size + 1}").sanitized()
                MonitorHost.store.updateConfig { cfg ->
                    cfg.copy(
                        aiProfiles = cfg.aiProfiles + created,
                        aiActiveProfileId = created.id,
                    )
                }
            },
        ) { Text("新增") }
    }

    Spacer(modifier = Modifier.height(10.dp))

    // 配置下拉
    var profileExpanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = profileExpanded,
        onExpandedChange = { profileExpanded = !profileExpanded },
    ) {
        OutlinedTextField(
            value = active?.let { "${it.displayName} · ${it.summary}" } ?: "尚未配置",
            onValueChange = {},
            readOnly = true,
            label = { Text("当前配置") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = profileExpanded) },
            modifier = Modifier.menuAnchor().fillMaxWidth(),
        )
        ExposedDropdownMenu(
            expanded = profileExpanded,
            onDismissRequest = { profileExpanded = false },
        ) {
            profiles.forEach { p ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(p.displayName, fontSize = 13.sp)
                            Text(
                                p.summary,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    onClick = {
                        MonitorHost.store.updateConfig { it.copy(aiActiveProfileId = p.id) }
                        profileExpanded = false
                    },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("删除当前配置", color = MaterialTheme.colorScheme.error) },
                enabled = profiles.size > 1,
                onClick = {
                    val target = active ?: return@DropdownMenuItem
                    com.liverec.desktop.data.Credentials.clearAiKeyFor(target.id)
                    MonitorHost.store.updateConfig { cfg ->
                        val remaining = cfg.aiProfiles.filterNot { it.id == target.id }
                        cfg.copy(
                            aiProfiles = remaining,
                            aiActiveProfileId = remaining.firstOrNull()?.id.orEmpty(),
                        )
                    }
                    profileExpanded = false
                },
            )
        }
    }

    if (active == null) return

    Spacer(modifier = Modifier.height(10.dp))

    // 名称 + 协议
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = active.name,
            onValueChange = { v -> updateActive { it.copy(name = v) } },
            label = { Text("名称") },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        var protocolExpanded by remember { mutableStateOf(false) }
        ExposedDropdownMenuBox(
            expanded = protocolExpanded,
            onExpandedChange = { protocolExpanded = !protocolExpanded },
            modifier = Modifier.weight(1f),
        ) {
            OutlinedTextField(
                value = active.protocol.label,
                onValueChange = {},
                readOnly = true,
                label = { Text("协议") },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = protocolExpanded) },
                modifier = Modifier.menuAnchor().fillMaxWidth(),
            )
            ExposedDropdownMenu(
                expanded = protocolExpanded,
                onDismissRequest = { protocolExpanded = false },
            ) {
                AiProtocol.entries.forEach { p ->
                    DropdownMenuItem(
                        text = { Text(p.label) },
                        onClick = {
                            // 切协议时把空着的地方补上该协议的默认值，
                            // 否则用户切完仍然是空的。
                            updateActive {
                                it.copy(
                                    protocol = p,
                                    baseUrl = it.baseUrl.trim().ifBlank { p.defaultBaseUrl },
                                    model = it.model.trim().ifBlank { p.defaultModel },
                                )
                            }
                            protocolExpanded = false
                        },
                    )
                }
            }
        }
    }

    Spacer(modifier = Modifier.height(8.dp))

    OutlinedTextField(
        value = active.baseUrl,
        onValueChange = { v -> updateActive { it.copy(baseUrl = v) } },
        label = { Text("Base URL") },
        placeholder = { Text(active.protocol.defaultBaseUrl.ifBlank { "https://..." }) },
        singleLine = true,
        isError = active.baseUrl.isBlank(),
        supportingText = if (active.baseUrl.isBlank()) {
            { Text("必填：服务地址，如 https://api.deepseek.com/v1") }
        } else null,
        modifier = Modifier.fillMaxWidth(),
    )

    Spacer(modifier = Modifier.height(8.dp))

    OutlinedTextField(
        value = active.model,
        onValueChange = { v -> updateActive { it.copy(model = v) } },
        label = { Text("模型名") },
        placeholder = { Text(active.protocol.defaultModel.ifBlank { "如 deepseek-chat" }) },
        singleLine = true,
        isError = active.model.isBlank(),
        supportingText = if (active.model.isBlank()) {
            { Text("必填：模型标识，如 deepseek-chat、gpt-4o-mini") }
        } else null,
        modifier = Modifier.fillMaxWidth(),
    )

    if (active.protocol == AiProtocol.CUSTOM) {
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = active.customHeaders,
            onValueChange = { v -> updateActive { it.copy(customHeaders = v) } },
            label = { Text("自定义请求头") },
            placeholder = { Text("X-Api-Key: {key}\nX-Custom: value") },
            minLines = 2,
            maxLines = 5,
            supportingText = {
                Text("每行一个 Header: 值；值里的 {key} 会被替换成下面的 API Key。留空则默认用 Bearer。")
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }

    Spacer(modifier = Modifier.height(8.dp))

    AiKeyField(profileId = active.id)

    // 本地模型不需要 Key
    if (active.protocol == AiProtocol.OPENAI || active.protocol == AiProtocol.CUSTOM) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("本地模型（不需要 Key）", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Ollama / vLLM / LM Studio 等本机服务，如 http://127.0.0.1:11434/v1",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = active.localNoKey,
                onCheckedChange = { v -> updateActive { it.copy(localNoKey = v) } },
            )
        }
    }

    Spacer(modifier = Modifier.height(10.dp))

    // 测试连接
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Button(
            onClick = {
                if (testState is AiTestState.Running) return@Button
                testState = AiTestState.Running
                scope.launch {
                    val result = com.liverec.desktop.analysis.AiClient.testConnection(active)
                    testState = when (result) {
                        is com.liverec.desktop.analysis.AiClient.TestResult.Ok ->
                            AiTestState.Ok(result.reply, result.latencyMillis)
                        is com.liverec.desktop.analysis.AiClient.TestResult.Failed ->
                            AiTestState.Failed(result.message, result.raw)
                    }
                }
            },
            enabled = testState !is AiTestState.Running && active.baseUrl.isNotBlank() && active.model.isNotBlank(),
        ) {
            Text(if (testState is AiTestState.Running) "测试中…" else "测试连接")
        }
        when (val s = testState) {
            is AiTestState.Ok -> Text(
                "连通 · ${s.latencyMillis} ms · 回复「${s.reply}」",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF10B981),
            )
            is AiTestState.Failed -> Text(
                "失败：${s.message}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            else -> Text(
                "先测一下，能通再去分析。模型名错了也会在这里报。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 测试连接的 UI 状态。 */
private sealed interface AiTestState {
    data object Idle : AiTestState
    data object Running : AiTestState
    data class Ok(val reply: String, val latencyMillis: Long) : AiTestState
    data class Failed(val message: String, val raw: String = "") : AiTestState
}

/** 按配置 id 存的 API Key 输入框。与平台 Cookie 分开存在 credentials.json。 */
@Composable
private fun AiKeyField(profileId: String) {
    val revision by com.liverec.desktop.data.Credentials.revision.collectAsState()
    var draft by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(false) }
    val existing = remember(revision, profileId) {
        com.liverec.desktop.data.Credentials.aiKeyFor(profileId)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = draft,
            onValueChange = {
                draft = it
                saved = false
            },
            label = { Text("API Key") },
            placeholder = {
                Text(
                    when {
                        existing != null -> "已保存（${existing.takeLast(4)}），输入新值可替换"
                        else -> "粘贴 Key"
                    },
                )
            },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        Button(
            onClick = {
                com.liverec.desktop.data.Credentials.setAiKeyFor(profileId, draft)
                draft = ""
                saved = true
            },
            enabled = draft.isNotBlank(),
        ) {
            Text(if (saved) "已保存" else "保存")
        }
        if (existing != null) {
            TextButton(
                onClick = { com.liverec.desktop.data.Credentials.clearAiKeyFor(profileId) },
            ) { Text("清除") }
        }
    }
}

enum class SettingsTab(val title: String, val icon: ImageVector) {
    RECORDING("录制与调度", Icons.Default.Tune),
    STORAGE("存储与硬件", Icons.Default.Folder),
    AI_SUBTITLES("AI与字幕", Icons.Default.AutoAwesome),
    PLATFORMS("平台与互通", Icons.Default.VpnKey),
    GENERAL("常规与系统", Icons.Default.Settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onOpenUsage: () -> Unit = {}) {
    val coroutineScope = rememberCoroutineScope()
    val config by MonitorHost.config.collectAsState()
    val credentialRevision by Credentials.revision.collectAsState()

    var selectedTab by remember { mutableStateOf(SettingsTab.RECORDING) }

    var showBilibiliQrDialog by remember { mutableStateOf(false) }
    var showManualCookieDialog by remember { mutableStateOf<PlatformId?>(null) }
    var manualCookieText by remember { mutableStateOf("") }

    var detectedEncoder by remember { mutableStateOf<GpuEncoder?>(null) }
    var probingGpu by remember { mutableStateOf(false) }

    var snackbarMessage by remember { mutableStateOf<String?>(null) }

    val updateChecker = remember { UpdateChecker() }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var manualUpdateInfo by remember { mutableStateOf<RemoteUpdateInfo?>(null) }

    val logLines by AppLog.lines.collectAsState()
    val logListState = rememberLazyListState()

    LaunchedEffect(logLines.size) {
        if (logLines.isNotEmpty()) {
            logListState.animateScrollToItem(logLines.size - 1)
        }
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(AppleColors.WindowBackground),
    ) {
        // 左侧二级子菜单导航
        Column(
            modifier = Modifier
                .width(190.dp)
                .fillMaxHeight()
                .background(AppleColors.SidebarBackground)
                .border(width = 0.8.dp, color = AppleColors.HairlineBorder)
                .padding(vertical = 20.dp, horizontal = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "系统设置",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppleColors.LabelPrimary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)
                Spacer(Modifier.height(4.dp))

                SettingsTab.entries.forEach { tab ->
                    val isSelected = selectedTab == tab
                    val interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                    val isHovered by interactionSource.collectIsHoveredAsState()
                    val bg = when {
                        isSelected -> AppleColors.CardBackground
                        isHovered -> AppleColors.SurfaceElevated.copy(alpha = 0.6f)
                        else -> Color.Transparent
                    }
                    val border = if (isSelected) AppleColors.HairlineBorder else Color.Transparent

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(AppDimens.RadiusControl)
                            .background(bg)
                            .border(0.8.dp, border, AppDimens.RadiusControl)
                            .clickable(
                                interactionSource = interactionSource,
                                indication = null,
                                onClick = { selectedTab = tab },
                            )
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp),
                            tint = if (isSelected) AppleColors.SystemGreen else AppleColors.LabelSecondary,
                        )
                        Text(
                            text = tab.title,
                            fontSize = 13.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) AppleColors.LabelPrimary else AppleColors.LabelSecondary,
                        )
                    }
                }
            }
        }

        // 右侧详情独立滚动区
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 32.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 右侧标题条
            Column {
                Text(
                    text = selectedTab.title,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = AppleColors.LabelPrimary,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = when (selectedTab) {
                        SettingsTab.RECORDING -> "配置自动录制轮询周期、分段时长与录制并发限制"
                        SettingsTab.STORAGE -> "管理视频与弹幕存储路径、自动防爆盘清理与 GPU 硬件加速"
                        SettingsTab.AI_SUBTITLES -> "配置 AI 爆点分析模型接口与录制期自动语音识别字幕"
                        SettingsTab.PLATFORMS -> "管理直播平台登录凭据与跨端数据备份同步"
                        SettingsTab.GENERAL -> "播放器联动、桌面系统托盘行为、界面主题与实时运行日志"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }

        when (selectedTab) {
            SettingsTab.RECORDING -> RecordingSettingsTab(config = config)
            SettingsTab.STORAGE -> StorageSettingsTab(
                config = config,
                detectedEncoder = detectedEncoder,
                probingGpu = probingGpu,
                onProbeGpu = {
                    coroutineScope.launch {
                        probingGpu = true
                        val resolved = FFmpegEngine.resolveFfmpegPath(config.ffmpegPath)
                        val enc = withContext(Dispatchers.IO) {
                            FFmpegEngine.detectEncoder(resolved)
                        }
                        detectedEncoder = enc
                        probingGpu = false
                        snackbarMessage = "检测完成：${enc.displayName} (${enc.codecName})"
                    }
                },
                onSnackbar = { snackbarMessage = it },
            )
            SettingsTab.AI_SUBTITLES -> AiSubtitlesSettingsTab(config = config)
            SettingsTab.PLATFORMS -> PlatformsSettingsTab(
                config = config,
                onShowBilibiliQr = { showBilibiliQrDialog = true },
                onShowManualCookie = {
                    manualCookieText = Credentials.cookieFor(it) ?: ""
                    showManualCookieDialog = it
                },
                onSnackbar = { snackbarMessage = it },
            )
            SettingsTab.GENERAL -> GeneralSettingsTab(
                config = config,
                onOpenUsage = onOpenUsage,
                isCheckingUpdate = isCheckingUpdate,
                onCheckUpdate = {
                    coroutineScope.launch {
                        isCheckingUpdate = true
                        val result = withContext(Dispatchers.IO) {
                            updateChecker.checkForUpdate(currentVersionCode = AppVersion.CODE)
                        }
                        isCheckingUpdate = false
                        when (result) {
                            is UpdateCheckResult.HasUpdate -> manualUpdateInfo = result.info
                            is UpdateCheckResult.AlreadyLatest ->
                                snackbarMessage = "当前已是最新版本 (${AppVersion.NAME})"
                            is UpdateCheckResult.Failed ->
                                snackbarMessage = "暂时无法连接更新服务，请稍后再试"
                        }
                    }
                },
                logLines = logLines,
                logListState = logListState,
                onSnackbar = { snackbarMessage = it },
            )
        }
    }
}

// 扫码弹窗
    if (showBilibiliQrDialog) {
        BilibiliQrDialog(
            onDismissRequest = { showBilibiliQrDialog = false },
            onSuccess = { cookie ->
                Credentials.set(PlatformId.BILIBILI, cookie)
                showBilibiliQrDialog = false
                snackbarMessage = "Bilibili 扫码登录成功！"
            },
        )
    }

    // 手工设置 Cookie 弹窗
    showManualCookieDialog?.let { platform ->
        AlertDialog(
            onDismissRequest = { showManualCookieDialog = null },
            title = { Text("设置 ${platform.displayName} 凭据 / Cookie") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("请直接粘贴完整 Cookie 字符串：", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = manualCookieText,
                        onValueChange = { manualCookieText = it },
                        modifier = Modifier.fillMaxWidth().height(140.dp),
                        maxLines = 6,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = manualCookieText.trim()
                        if (trimmed.isNotEmpty()) {
                            Credentials.set(platform, trimmed)
                        } else {
                            Credentials.clear(platform)
                        }
                        showManualCookieDialog = null
                        snackbarMessage = "已保存 ${platform.displayName} 凭据"
                    },
                ) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { showManualCookieDialog = null }) {
                    Text("取消")
                }
            },
        )
    }

    manualUpdateInfo?.let { info ->
        UpdateDialog(
            updateInfo = info,
            onDismiss = { manualUpdateInfo = null },
        )
    }

    snackbarMessage?.let { msg ->
        LaunchedEffect(msg) {
            kotlinx.coroutines.delay(3000)
            snackbarMessage = null
        }
        Snackbar(
            modifier = Modifier.padding(16.dp),
            action = { TextButton(onClick = { snackbarMessage = null }) { Text("关闭") } },
        ) {
            Text(msg)
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecordingSettingsTab(config: MonitorConfig) {
SettingsSection(title = "监控调度与分段策略", icon = Icons.Default.Tune) {
            // 轮询周期
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("开播检测轮询间隔", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "每个主播之间串行轮询的时间间隔，越短越快感知开播，过短可能触发风控",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                var pollExpanded by remember { mutableStateOf(false) }
                ExposedDropdownMenuBox(
                    expanded = pollExpanded,
                    onExpandedChange = { pollExpanded = !pollExpanded },
                ) {
                    OutlinedTextField(
                        value = "${config.pollIntervalSeconds} 秒",
                        onValueChange = {},
                        readOnly = true,
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = pollExpanded) },
                        modifier = Modifier.menuAnchor().width(130.dp),
                    )
                    ExposedDropdownMenu(
                        expanded = pollExpanded,
                        onDismissRequest = { pollExpanded = false },
                    ) {
                        listOf(30, 60, 120, 300, 600).forEach { sec ->
                            DropdownMenuItem(
                                text = { Text("$sec 秒") },
                                onClick = {
                                    MonitorHost.store.updateConfig { it.copy(pollIntervalSeconds = sec) }
                                    pollExpanded = false
                                },
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            // 全局默认分段
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("全局默认分段时长", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "单场直播连续录制时，每隔指定时间自动在下一个关键帧切出新分段",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                var segExpanded by remember { mutableStateOf(false) }
                ExposedDropdownMenuBox(
                    expanded = segExpanded,
                    onExpandedChange = { segExpanded = !segExpanded },
                ) {
                    OutlinedTextField(
                        value = "${config.segmentMinutes} 分钟",
                        onValueChange = {},
                        readOnly = true,
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = segExpanded) },
                        modifier = Modifier.menuAnchor().width(130.dp),
                    )
                    ExposedDropdownMenu(
                        expanded = segExpanded,
                        onDismissRequest = { segExpanded = false },
                    ) {
                        MonitorConfig.SEGMENT_MINUTE_CHOICES.forEach { min ->
                            DropdownMenuItem(
                                text = { Text("$min 分钟") },
                                onClick = {
                                    MonitorHost.store.updateConfig { it.copy(segmentMinutes = min) }
                                    segExpanded = false
                                },
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            // 同时录制路数
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("同时录制路数", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "超出额度的主播会显示为排队，等有空位再自动开录",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                var recExpanded by remember { mutableStateOf(false) }
                ExposedDropdownMenuBox(
                    expanded = recExpanded,
                    onExpandedChange = { recExpanded = !recExpanded },
                ) {
                    OutlinedTextField(
                        value = "${config.maxConcurrentRecordings} 路",
                        onValueChange = {},
                        readOnly = true,
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = recExpanded) },
                        modifier = Modifier.menuAnchor().width(130.dp),
                    )
                    ExposedDropdownMenu(
                        expanded = recExpanded,
                        onDismissRequest = { recExpanded = false },
                    ) {
                        (1..MonitorConfig.MAX_CONCURRENT_LIMIT).forEach { n ->
                            DropdownMenuItem(
                                text = { Text("$n 路") },
                                onClick = {
                                    MonitorHost.store.updateConfig { it.copy(maxConcurrentRecordings = n) }
                                    recExpanded = false
                                },
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            // 同时转换路数
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("同时转换路数", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "录完自动转 MP4 时，允许同时跑几个 FFmpeg 进程",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                var convExpanded by remember { mutableStateOf(false) }
                ExposedDropdownMenuBox(
                    expanded = convExpanded,
                    onExpandedChange = { convExpanded = !convExpanded },
                ) {
                    OutlinedTextField(
                        value = "${config.maxConcurrentConversions} 路",
                        onValueChange = {},
                        readOnly = true,
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = convExpanded) },
                        modifier = Modifier.menuAnchor().width(130.dp),
                    )
                    ExposedDropdownMenu(
                        expanded = convExpanded,
                        onDismissRequest = { convExpanded = false },
                    ) {
                        (1..MonitorConfig.MAX_CONVERSION_CONCURRENT_LIMIT).forEach { n ->
                            DropdownMenuItem(
                                text = { Text("$n 路") },
                                onClick = {
                                    MonitorHost.store.updateConfig { it.copy(maxConcurrentConversions = n) }
                                    convExpanded = false
                                },
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            // 默认弹幕抓取
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("默认抓取并保存同期弹幕", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "录制中流式写入 danmaku.jsonl，结束后自动导出为标准 ASS 与 XML 字幕",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = config.recordDanmaku,
                    onCheckedChange = { v ->
                        MonitorHost.store.updateConfig { it.copy(recordDanmaku = v) }
                    },
                )
            }

            if (config.recordDanmaku) {
                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                // 录制醒目留言 (SC)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                        Text("录制醒目留言 (SC / SuperChat)", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(
                            "抓取付费高亮置顶留言，导出 ASS 字幕时以橙珊瑚色醒目标注，并在 AI 分析中重点识别",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = config.recordDanmakuSuperChat,
                        onCheckedChange = { v ->
                            MonitorHost.store.updateConfig { it.copy(recordDanmakuSuperChat = v) }
                        },
                    )
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                // 礼物打赏录制开关
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                        Text("录制送礼打赏信息", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(
                            "默认关闭以防止免费小心心/辣条刷屏撑爆磁盘；开启后金黄色高亮显示打赏",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = config.recordDanmakuGift,
                        onCheckedChange = { v ->
                            MonitorHost.store.updateConfig { it.copy(recordDanmakuGift = v) }
                        },
                    )
                }

                if (config.recordDanmakuGift) {
                    // 最低礼物价值门槛
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                            Text("最低礼物价值门槛", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(
                                "低于该金额（元）的小额免费礼物将自动忽略，仅保留大额打赏",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(0, 1, 5, 10, 50).forEach { price ->
                                FilterChip(
                                    selected = config.minGiftPriceRmb == price,
                                    onClick = {
                                        MonitorHost.store.updateConfig { it.copy(minGiftPriceRmb = price) }
                                    },
                                    label = { Text(if (price == 0) "全收" else "≥${price}元", fontSize = 11.sp) },
                                    shape = AppDimens.RadiusPill,
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                // 弹幕同词折叠去重
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                        Text("弹幕滑动窗口同词折叠", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(
                            "3 秒内连续相同弹幕合并折叠为一条并标注次数 (如 \"666 (x15)\")，大幅提升观感",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = config.filterDuplicateDanmaku,
                        onCheckedChange = { v ->
                            MonitorHost.store.updateConfig { it.copy(filterDuplicateDanmaku = v) }
                        },
                    )
                }
            }
        }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StorageSettingsTab(
    config: MonitorConfig,
    detectedEncoder: GpuEncoder?,
    probingGpu: Boolean,
    onProbeGpu: () -> Unit,
    onSnackbar: (String) -> Unit,
) {
SettingsSection(title = "文件存储与自动清理", icon = Icons.Default.Folder) {
            // 录制落盘目录
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("录制文件存储根目录", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        text = config.recordingRootPath,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val chooser = JFileChooser().apply {
                                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                                dialogTitle = "选择录播保存目录"
                                val current = File(config.recordingRootPath)
                                if (current.exists()) currentDirectory = current
                            }
                            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                val selected = chooser.selectedFile
                                if (selected != null) {
                                    RecordingStorage.setRootDirectory(selected)
                                    MonitorHost.store.updateConfig { it.copy(recordingRootPath = selected.absolutePath) }
                                    onSnackbar("已更改录制保存目录")
                                }
                            }
                        },
                    ) {
                        Text("更改目录")
                    }

                    OutlinedButton(
                        onClick = { DesktopUtils.openDirectory(File(config.recordingRootPath)) },
                    ) {
                        Text("打开")
                    }
                }
            }

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            // 自动清理
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("自动清理防爆盘机制", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "超出设定占用空间或保存时间上限时，自动从最旧的历史录播开始清理",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = config.cleanup.enabled,
                    onCheckedChange = { v ->
                        MonitorHost.store.updateConfig { it.copy(cleanup = it.cleanup.copy(enabled = v)) }
                    },
                )
            }

            if (config.cleanup.enabled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("录像最大占用空间上限", style = MaterialTheme.typography.bodyMedium)
                    var sizeExpanded by remember { mutableStateOf(false) }
                    ExposedDropdownMenuBox(
                        expanded = sizeExpanded,
                        onExpandedChange = { sizeExpanded = !sizeExpanded },
                    ) {
                        val currentText = if (config.cleanup.maxTotalBytes == 0L) "不限制" else Format.formatBytes(config.cleanup.maxTotalBytes)
                        OutlinedTextField(
                            value = currentText,
                            onValueChange = {},
                            readOnly = true,
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = sizeExpanded) },
                            modifier = Modifier.menuAnchor().width(130.dp),
                        )
                        ExposedDropdownMenu(
                            expanded = sizeExpanded,
                            onDismissRequest = { sizeExpanded = false },
                        ) {
                            CleanupPolicy.SIZE_CHOICES.forEach { bytes ->
                                DropdownMenuItem(
                                    text = { Text(if (bytes == 0L) "不限制" else Format.formatBytes(bytes)) },
                                    onClick = {
                                        MonitorHost.store.updateConfig { it.copy(cleanup = it.cleanup.copy(maxTotalBytes = bytes)) }
                                        sizeExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

    Spacer(modifier = Modifier.height(8.dp))

SettingsSection(title = "FFmpeg 后处理与 GPU 硬件加速", icon = Icons.Default.LocalFireDepartment) {
            // FFmpeg 路径
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("FFmpeg 可执行文件路径", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    val resolved = FFmpegEngine.resolveFfmpegPath(config.ffmpegPath)
                    Text(
                        text = "当前使用：$resolved",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Button(onClick = onProbeGpu, enabled = !probingGpu) {
                    if (probingGpu) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), color = MaterialTheme.colorScheme.onPrimary)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("探测中…")
                    } else {
                        Icon(imageVector = Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("探测 GPU 编码器")
                    }
                }
            }

            detectedEncoder?.let { enc ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF10B981).copy(alpha = 0.12f))
                        .padding(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = Color(0xFF10B981), modifier = Modifier.size(20.dp))
                        Text(
                            text = "当前环境已就绪：检测到 ${enc.displayName}（编码器参数 ${enc.codecName}），已支持高速弹幕硬压制",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFF10B981),
                        )
                    }
                }
            }

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            // 录制结束自动转封装 MP4
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("录播结束自动转封装 MP4", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "单场直播结束后自动调用 FFmpeg 将全部 FLV 分段无损拼接为单个 MP4 文件",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = config.autoConvertToMp4,
                    onCheckedChange = { v ->
                        MonitorHost.store.updateConfig { it.copy(autoConvertToMp4 = v) }
                    },
                )
            }

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            // 转码后删除源文件
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("转封装完成后删除原始 FLV 分段", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "节省硬盘空间；若转封装失败则源文件将被保留不会误删",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = config.deleteSourceAfterConvert,
                    onCheckedChange = { v ->
                        MonitorHost.store.updateConfig { it.copy(deleteSourceAfterConvert = v) }
                    },
                )
            }
        }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AiSubtitlesSettingsTab(config: MonitorConfig) {
SettingsSection(title = "AI 爆点与切片建议", icon = Icons.Default.AutoAwesome) {
            AiSettingsSection(config)
        }

    Spacer(modifier = Modifier.height(8.dp))

SettingsSection(title = "录制期自动字幕", icon = Icons.Default.Subtitles) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("录制时自动识别字幕", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "每完成一个分段自动进行语音识别，录完即生成 session.srt。" +
                            "不阻塞录制，但占 CPU。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = config.autoSubtitle,
                    onCheckedChange = { v ->
                        MonitorHost.store.updateConfig { it.copy(autoSubtitle = v) }
                    },
                )
            }

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("识别语言", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "指定主要语音语言可显著提升识别速度与准确率，默认自动判断",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                var langExpanded by remember { mutableStateOf(false) }
                val currentLang = config.subtitleSourceLanguage.ifBlank { "auto" }
                val currentLabel = when (currentLang) {
                    "zh" -> "中文"
                    "en" -> "英语"
                    "ja" -> "日语"
                    "ko" -> "韩语"
                    "yue" -> "粤语"
                    else -> "自动检测"
                }

                ExposedDropdownMenuBox(
                    expanded = langExpanded,
                    onExpandedChange = { langExpanded = !langExpanded },
                ) {
                    OutlinedTextField(
                        value = currentLabel,
                        onValueChange = {},
                        readOnly = true,
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = langExpanded) },
                        modifier = Modifier.menuAnchor().width(130.dp),
                    )
                    ExposedDropdownMenu(
                        expanded = langExpanded,
                        onDismissRequest = { langExpanded = false },
                    ) {
                        listOf(
                            "auto" to "自动检测",
                            "zh" to "中文",
                            "en" to "英语",
                            "ja" to "日语",
                            "ko" to "韩语",
                            "yue" to "粤语",
                        ).forEach { (code, label) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = {
                                    MonitorHost.store.updateConfig { it.copy(subtitleSourceLanguage = code) }
                                    langExpanded = false
                                },
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("识别引擎", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "本地 SenseVoice 离线、零流量；Whisper 走当前翻译器配置的兼容接口",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = config.subtitleEngine != "generic_openai",
                        onClick = {
                            MonitorHost.store.updateConfig { it.copy(subtitleEngine = "local_sensevoice") }
                        },
                        label = { Text("本地 SenseVoice") },
                        shape = AppDimens.RadiusPill,
                    )
                    FilterChip(
                        selected = config.subtitleEngine == "generic_openai",
                        onClick = {
                            MonitorHost.store.updateConfig { it.copy(subtitleEngine = "generic_openai") }
                        },
                        label = { Text("Whisper") },
                        shape = AppDimens.RadiusPill,
                    )
                }
            }

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            // 全局默认字幕样式
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("全局默认字幕样式", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    "设置播放器与切片导出硬压制时默认的字幕字号、颜色与背景衬底",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // 字号选项
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("字号大小", style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        com.liverec.desktop.translate.SubtitleStyle.SIZE_OPTIONS.forEachIndexed { idx, label ->
                            FilterChip(
                                selected = config.subtitleSizeIndex == idx,
                                onClick = {
                                    MonitorHost.store.updateConfig {
                                        it.withSubtitleStyle(it.subtitleStyle.copy(sizeIndex = idx))
                                    }
                                },
                                label = { Text(label, fontSize = 11.sp) },
                                shape = AppDimens.RadiusPill,
                            )
                        }
                    }
                }

                // 颜色选项
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("字体颜色", style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        com.liverec.desktop.translate.SubtitleStyle.COLOR_OPTIONS.forEachIndexed { idx, label ->
                            FilterChip(
                                selected = config.subtitleColorIndex == idx,
                                onClick = {
                                    MonitorHost.store.updateConfig {
                                        it.withSubtitleStyle(it.subtitleStyle.copy(colorIndex = idx))
                                    }
                                },
                                label = { Text(label, fontSize = 11.sp) },
                                shape = AppDimens.RadiusPill,
                            )
                        }
                    }
                }

                // 衬底选项
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("背景衬底", style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        com.liverec.desktop.translate.SubtitleStyle.BG_OPTIONS.forEachIndexed { idx, label ->
                            FilterChip(
                                selected = config.subtitleBgIndex == idx,
                                onClick = {
                                    MonitorHost.store.updateConfig {
                                        it.withSubtitleStyle(it.subtitleStyle.copy(bgIndex = idx))
                                    }
                                },
                                label = { Text(label, fontSize = 11.sp) },
                                shape = AppDimens.RadiusPill,
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            // 本地 SenseVoice 离线模型管理
            var modelSize by remember { mutableLongStateOf(SubtitleBridge.getSenseVoiceModelSize()) }
            var showDeleteModelDialog by remember { mutableStateOf(false) }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("本地 SenseVoice 离线模型", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        if (modelSize > 0) "已就绪，占用 ${Format.formatBytes(modelSize)} 磁盘空间"
                        else "本地模型未安装或已删除（当前将通过云端 Whisper 接口识别）",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (modelSize > 0) AppleColors.SystemGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (modelSize > 0) {
                    OutlinedButton(
                        onClick = { showDeleteModelDialog = true },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AppleColors.SystemRed),
                        border = androidx.compose.foundation.BorderStroke(0.8.dp, AppleColors.SystemRed.copy(alpha = 0.5f)),
                        shape = AppDimens.RadiusControl,
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(14.dp), tint = AppleColors.SystemRed)
                        Spacer(Modifier.width(4.dp))
                        Text("删除模型释放空间", fontSize = 12.sp, color = AppleColors.SystemRed)
                    }
                }
            }

            if (showDeleteModelDialog) {
                AlertDialog(
                    onDismissRequest = { showDeleteModelDialog = false },
                    title = { Text("确认删除 SenseVoice 本地模型") },
                    text = {
                        Text(
                            "删除后将立即释放 ${Format.formatBytes(modelSize)} 磁盘空间。\n" +
                                "删除后如需使用本地识别需手动重新放置模型文件，或切换为云端 Whisper 接口。确定删除吗？",
                            color = AppleColors.LabelSecondary,
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                SubtitleBridge.deleteSenseVoiceModels()
                                modelSize = SubtitleBridge.getSenseVoiceModelSize()
                                showDeleteModelDialog = false
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemRed),
                        ) {
                            Text("确定删除")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showDeleteModelDialog = false }) { Text("取消") }
                    },
                )
            }
        }
}

@Composable
private fun PlatformsSettingsTab(
    config: MonitorConfig,
    onShowBilibiliQr: () -> Unit,
    onShowManualCookie: (PlatformId) -> Unit,
    onSnackbar: (String) -> Unit,
) {
SettingsSection(title = "直播平台登录与凭据管理", icon = Icons.Default.VpnKey) {
            // Bilibili
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("哔哩哔哩 (Bilibili)", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        val masked = Credentials.maskedFor(PlatformId.BILIBILI)
                        if (masked != null) {
                            Text("已配置 ($masked)", style = MaterialTheme.typography.bodySmall, color = Color(0xFF10B981))
                        } else {
                            Text("未登录 (默认仅能录制常规画质)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text(
                        "登录后解锁原画 4K/1080P60 高码率直播流解析及大会员专属画质",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onShowBilibiliQr() }) {
                        Icon(imageVector = Icons.Default.QrCode, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("扫码登录")
                    }

                    if (Credentials.has(PlatformId.BILIBILI)) {
                        OutlinedButton(
                            onClick = {
                                Credentials.clear(PlatformId.BILIBILI)
                                onSnackbar("已清除 Bilibili 登录凭据")
                            },
                        ) {
                            Text("清除凭据")
                        }
                    }
                }
            }

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            // 抖音 Cookie
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("抖音 (Douyin)", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        val masked = Credentials.maskedFor(PlatformId.DOUYIN)
                        if (masked != null) {
                            Text("已配置 ($masked)", style = MaterialTheme.typography.bodySmall, color = Color(0xFF10B981))
                        } else {
                            Text("免登录可用", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text(
                        "抖音通常支持内置免登录直接拉流；如遇特定直播间要求登录可配置 Cookie",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onShowManualCookie(PlatformId.DOUYIN) }) {
                        Text("设置 Cookie")
                    }

                    if (Credentials.has(PlatformId.DOUYIN)) {
                        OutlinedButton(onClick = { Credentials.clear(PlatformId.DOUYIN) }) {
                            Text("清除")
                        }
                    }
                }
            }
        }

    Spacer(modifier = Modifier.height(8.dp))

SettingsSection(title = "移动端与跨设备数据互通 (备份与同步)", icon = Icons.Default.SwapHoriz) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("双端主播与监控配置互通", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "与西瓜录制手机版（E:\\AI）格式 100% 兼容。支持一键导出或从手机端导出的 JSON 导入，智能去重合并房间列表",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // 导出配置
                    OutlinedButton(
                        onClick = {
                            val now = System.currentTimeMillis()
                            val currentStreamers = MonitorHost.streamers.value
                            val exportedJson = ConfigTransfer.export(config, currentStreamers, now)
                            val defaultName = ConfigTransfer.suggestedFileName(now)

                            val chooser = JFileChooser().apply {
                                dialogTitle = "保存配置文件到电脑"
                                selectedFile = File(RecordingStorage.root(), defaultName)
                                fileFilter = javax.swing.filechooser.FileNameExtensionFilter("配置文件 (*.json)", "json")
                            }
                            if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
                                var target = chooser.selectedFile
                                if (!target.name.endsWith(".json", ignoreCase = true)) {
                                    target = File(target.parentFile, "${target.name}.json")
                                }
                                target.writeText(exportedJson, Charsets.UTF_8)
                                onSnackbar("已导出 ${currentStreamers.size} 位主播配置到：${target.name}")
                            }
                        },
                    ) {
                        Icon(imageVector = Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("导出配置 (JSON)")
                    }

                    // 导入配置
                    Button(
                        onClick = {
                            val chooser = JFileChooser().apply {
                                dialogTitle = "选择要导入的配置文件 (*.json)"
                                fileFilter = javax.swing.filechooser.FileNameExtensionFilter("配置文件 (*.json)", "json")
                            }
                            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                val file = chooser.selectedFile
                                try {
                                    val content = file.readText(Charsets.UTF_8)
                                    val imported = ConfigTransfer.parse(content)
                                    if (imported != null) {
                                        val currentStreamers = MonitorHost.streamers.value
                                        val outcome = ConfigTransfer.merge(currentStreamers, imported.streamers)
                                        MonitorHost.store.updateStreamers { outcome.streamers }
                                        if (imported.config != null) {
                                            MonitorHost.store.updateConfig { local ->
                                                local.copy(
                                                    pollIntervalSeconds = imported.config.pollIntervalSeconds,
                                                    maxConcurrentRecordings = imported.config.maxConcurrentRecordings,
                                                    segmentMinutes = imported.config.segmentMinutes,
                                                    recordDanmaku = imported.config.recordDanmaku,
                                                )
                                            }
                                        }
                                        onSnackbar("导入成功！新增 ${outcome.added} 位主播，跳过 ${outcome.duplicates} 位已存在主播")
                                    } else {
                                        onSnackbar("无法解析该配置文件，请确认格式是否正确")
                                    }
                                } catch (e: Exception) {
                                    onSnackbar("导入失败：${e.message}")
                                }
                            }
                        },
                    ) {
                        Icon(imageVector = Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("从文件导入")
                    }
                }
            }
        }
}

@Composable
private fun GeneralSettingsTab(
    config: MonitorConfig,
    onOpenUsage: () -> Unit,
    isCheckingUpdate: Boolean,
    onCheckUpdate: () -> Unit,
    logLines: List<String>,
    logListState: LazyListState,
    onSnackbar: (String) -> Unit,
) {
SettingsSection(title = "界面外观与主题风格", icon = Icons.Default.Palette) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("主题风格模式", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        if (config.themeMode == "dark") "当前为深色模式：剪映/OBS 专业暗黑风，夜间挂机不刺眼"
                        else "当前为浅色模式：macOS 原生磨砂白，温润通透",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = config.themeMode != "light",
                        onClick = {
                            MonitorHost.store.updateConfig { it.copy(themeMode = "dark") }
                        },
                        label = { Text("🌙 剪映暗黑") },
                        shape = AppDimens.RadiusPill,
                    )
                    FilterChip(
                        selected = config.themeMode == "light",
                        onClick = {
                            MonitorHost.store.updateConfig { it.copy(themeMode = "light") }
                        },
                        label = { Text("☀️ macOS 磨砂白") },
                        shape = AppDimens.RadiusPill,
                    )
                }
            }
        }

    Spacer(modifier = Modifier.height(8.dp))

SettingsSection(title = "外部专业播放器与字幕挂载联动", icon = Icons.Default.PlayCircle) {
            val detectedPlayers = remember { DesktopUtils.detectInstalledPlayers() }

            // 自定义播放器路径
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("默认视频播放器程序 (EXE)", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        text = when {
                            config.customPlayerPath.isNotBlank() -> "自定义：${config.customPlayerPath}"
                            detectedPlayers.isNotEmpty() -> "自动探测到：${detectedPlayers.first().name} (${detectedPlayers.first().exeFile.absolutePath})"
                            else -> "未检测到 PotPlayer/VLC/mpv，将使用系统默认关联播放器打开"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (detectedPlayers.isNotEmpty() && config.customPlayerPath.isBlank()) {
                        OutlinedButton(
                            onClick = {
                                val p = detectedPlayers.first().exeFile.absolutePath
                                MonitorHost.store.updateConfig { it.copy(customPlayerPath = p) }
                                onSnackbar("已设为 ${detectedPlayers.first().name}")
                            },
                        ) {
                            Text("使用已探测")
                        }
                    }

                    Button(
                        onClick = {
                            val chooser = JFileChooser().apply {
                                dialogTitle = "选择视频播放器可执行程序 (.exe)"
                                fileSelectionMode = JFileChooser.FILES_ONLY
                                fileFilter = javax.swing.filechooser.FileNameExtensionFilter("可执行文件 (*.exe)", "exe")
                            }
                            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                val selected = chooser.selectedFile.absolutePath
                                MonitorHost.store.updateConfig { it.copy(customPlayerPath = selected) }
                                onSnackbar("已配置播放器：${chooser.selectedFile.name}")
                            }
                        },
                    ) {
                        Icon(imageVector = Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("浏览选择")
                    }

                    if (config.customPlayerPath.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                MonitorHost.store.updateConfig { it.copy(customPlayerPath = "") }
                                onSnackbar("已重置为自动探测")
                            },
                        ) {
                            Text("重置")
                        }
                    }
                }
            }

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            // 自动挂载弹幕
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("播放录播时自动挂载 ASS 弹幕字幕", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "启动 PotPlayer/VLC/mpv 时通过命令行注入同目录下的弹幕字幕文件，实现即时同屏弹幕回放",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = config.autoLoadDanmaku,
                    onCheckedChange = { v ->
                        MonitorHost.store.updateConfig { it.copy(autoLoadDanmaku = v) }
                    },
                )
            }
        }

    Spacer(modifier = Modifier.height(8.dp))

SettingsSection(title = "桌面系统托盘与常驻行为", icon = Icons.Default.DesktopWindows) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("关闭主窗口时最小化至 Windows 系统托盘", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text("程序在后台持续挂机检测开播，双击托盘图标或右键菜单可唤醒主窗口", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = config.minimizeToTrayOnClose,
                    onCheckedChange = { v ->
                        MonitorHost.store.updateConfig { it.copy(minimizeToTrayOnClose = v) }
                    },
                )
            }

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("主播开播时发送系统气泡桌面通知", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text("后台检测到主播开播并自动开录时，通过 Windows 托盘弹出通知提醒", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = config.desktopNotificationOnLive,
                    onCheckedChange = { v ->
                        MonitorHost.store.updateConfig { it.copy(desktopNotificationOnLive = v) }
                    },
                )
            }

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("录制期间阻止系统睡眠", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "有活跃录制时告诉 Windows 不要进入睡眠。屏幕仍可正常息屏，不影响录制",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = config.preventSleepWhileRecording,
                    onCheckedChange = { v ->
                        MonitorHost.store.updateConfig { it.copy(preventSleepWhileRecording = v) }
                    },
                )
            }
        }

    Spacer(modifier = Modifier.height(8.dp))

SettingsSection(title = "关于与版本更新", icon = Icons.Default.Info) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("当前版本 ${AppVersion.NAME}", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "检查云端是否有新版本发布",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onOpenUsage) {
                        Text("使用方法")
                    }
                    OutlinedButton(
                        enabled = !isCheckingUpdate,
                        onClick = onCheckUpdate,
                    ) {
                        Text(if (isCheckingUpdate) "正在检查…" else "检查新版本")
                    }
                }
            }
        }

    Spacer(modifier = Modifier.height(8.dp))

SettingsSection(title = "系统运行日志", icon = Icons.Default.Terminal) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("记录各平台流地址解析、关键帧切段落盘及错误捕获", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val allLogs = logLines.joinToString("\n")
                            val sel = StringSelection(allLogs)
                            Toolkit.getDefaultToolkit().systemClipboard.setContents(sel, null)
                            onSnackbar("日志已复制到剪贴板")
                        },
                    ) {
                        Text("复制日志")
                    }
                    OutlinedButton(onClick = { AppLog.clear() }) {
                        Text("清空")
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(240.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF0F172A))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
                    .padding(8.dp),
            ) {
                LazyColumn(state = logListState) {
                    items(logLines) { line ->
                        Text(
                            text = line,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = when {
                                line.contains(" ERROR ") || line.contains(" 失败") -> MaterialTheme.colorScheme.error
                                line.contains(" WARN ") -> Color(0xFFF59E0B)
                                line.contains("开新分段") || line.contains("分段收尾") -> Color(0xFF10B981)
                                else -> Color(0xFF94A3B8)
                            },
                        )
                    }
                }
            }
        }
}

@Composable
private fun SettingsSection(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
        shape = AppDimens.RadiusCard,
        colors = CardDefaults.cardColors(containerColor = AppleColors.CardBackground),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = AppleColors.SystemGreen, modifier = Modifier.size(18.dp))
                Text(
                    text = title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppleColors.LabelPrimary,
                )
            }
            content()
        }
    }
}
