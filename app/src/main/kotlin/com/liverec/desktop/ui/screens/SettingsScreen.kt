package com.liverec.desktop.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AppVersion
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.core.RemoteUpdateInfo
import com.liverec.desktop.core.UpdateChecker
import com.liverec.desktop.core.UpdateCheckResult
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppFeedbackToastHost
import com.liverec.desktop.ui.components.DesktopPageHeader
import com.liverec.desktop.ui.components.DesktopFeedbackTone
import com.liverec.desktop.ui.components.FeedbackMessage
import com.liverec.desktop.ui.components.DesktopStatusBadge
import com.liverec.desktop.ui.components.DesktopStatusModel
import com.liverec.desktop.ui.components.DesktopStatusTone
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.focus.onFocusChanged
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.DesktopDropdown
import com.liverec.desktop.ui.components.DesktopFilterPill
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.DesktopSegmentedControl
import com.liverec.desktop.ui.components.DesktopSwitch
import com.liverec.desktop.ui.components.UpdateDialog
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.data.*
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.postprocess.GpuEncoder
import com.liverec.desktop.recorder.RecordingCleaner
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.components.BilibiliQrDialog
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import javax.swing.JFileChooser

enum class SettingsTab(val title: String, val icon: ImageVector) {
    RECORDING("录制与并发", Icons.Default.Tune),
    DANMAKU("弹幕与礼物", Icons.Default.Forum),
    SUBTITLE("语音字幕", Icons.Default.Subtitles),
    AI("AI 模型 · 敬请期待", Icons.Default.AutoAwesome),
    STORAGE("存储与硬件", Icons.Default.Folder),
    PLATFORMS("平台与互通", Icons.Default.VpnKey),
    GENERAL("常规与系统", Icons.Default.Settings),
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
    var failureMessage by remember { mutableStateOf<FeedbackMessage?>(null) }
    fun showFailure(text: String) {
        snackbarMessage = null
        failureMessage = FeedbackMessage(DesktopFeedbackTone.Error, text, persistent = true)
    }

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

    val rightScrollState = rememberScrollState()
    LaunchedEffect(selectedTab) {
        rightScrollState.scrollTo(0)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AppleColors.WindowBackground),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
        val compactSettings = maxWidth < 700.dp
        Column(Modifier.fillMaxSize()) {
            if (compactSettings) {
                SettingsCategoryPicker(selectedTab, { selectedTab = it },
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp))
                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)
            }
        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
        if (!compactSettings) {
        // 左侧二级子菜单导航
        Column(
            modifier = Modifier
                .width(184.dp)
                .fillMaxHeight()
                .background(AppleColors.SidebarBackground)
                .padding(vertical = 20.dp, horizontal = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "设置",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppleColors.LabelPrimary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)
                Spacer(Modifier.height(4.dp))

                SettingsTab.entries.forEach { tab ->
                    val isSelected = selectedTab == tab
                    var tabFocused by remember { mutableStateOf(false) }
                    val interactionSource = remember { MutableInteractionSource() }
                    val isHovered by interactionSource.collectIsHoveredAsState()
                    val bg by animateColorAsState(
                        targetValue = when {
                            isSelected -> AppleColors.AccentSoft
                            isHovered -> AppleColors.SurfaceElevated.copy(alpha = 0.6f)
                            else -> Color.Transparent
                        },
                        animationSpec = tween(AppMotion.QuickDurationMs),
                        label = "settings_tab_bg",
                    )
                    val border by animateColorAsState(
                        targetValue = if (tabFocused) StatusColors.SurfaceBorderFocused else if (isSelected) AppleColors.HairlineBorder else Color.Transparent,
                        animationSpec = tween(AppMotion.QuickDurationMs),
                        label = "settings_tab_border",
                    )
                    val indicatorHeight by animateDpAsState(
                        targetValue = if (isSelected) 16.dp else 0.dp,
                        animationSpec = AppMotion.ControlSpring,
                        label = "settings_tab_indicator",
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .desktopPressScale(interactionSource, targetScale = 0.985f)
                            .clip(AppDimens.RadiusControl)
                            .background(bg)
                            .border(0.8.dp, border, AppDimens.RadiusControl)
                            .hoverable(interactionSource)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .onFocusChanged { tabFocused = it.isFocused }
                            .clickable(
                                interactionSource = interactionSource,
                                indication = null,
                                onClick = { selectedTab = tab },
                            )
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(indicatorHeight)
                                .clip(AppDimens.RadiusPill)
                                .background(AppleColors.Accent),
                        )
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp),
                            tint = if (isSelected) AppleColors.Accent else AppleColors.LabelSecondary,
                        )
                        Text(
                            text = tab.title,
                            fontSize = 12.5.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) AppleColors.LabelPrimary else AppleColors.LabelSecondary,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        // 右侧单线分割（避免四边封闭线条）
        Box(
            modifier = Modifier
                .width(0.8.dp)
                .fillMaxHeight()
                .background(AppleColors.HairlineBorder),
        )

        }

        // 右侧详情独立滚动区
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rightScrollState)
                    .padding(horizontal = if (compactSettings) 24.dp else 32.dp, vertical = if (compactSettings) 16.dp else 24.dp),
            ) {
                key(selectedTab) {
                    val activeTab = selectedTab
                    Column(
                        modifier = Modifier.widthIn(max = 900.dp).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        DesktopPageHeader(
                            title = activeTab.title,
                            breadcrumb = "设置 / ${activeTab.title}",
                            description = when (activeTab) {
                                SettingsTab.RECORDING -> "录制调度、分段与并发额度"
                                SettingsTab.DANMAKU -> "普通弹幕、礼物门槛与醒目留言"
                                SettingsTab.SUBTITLE -> "连接翻译软件，生成、显示与导出语音字幕"
                                SettingsTab.AI -> "AI 爆点分析 · 敬请期待"
                                SettingsTab.STORAGE -> "管理视频与弹幕存储路径、自动防爆盘清理与 GPU 硬件加速"
                                SettingsTab.PLATFORMS -> "管理直播平台登录凭据与跨端数据备份同步"
                                SettingsTab.GENERAL -> "播放器联动、桌面系统托盘行为、界面主题与实时运行日志"
                            },
                            actions = {},
                        )
                        failureMessage?.let { SettingsFeedbackPanel(it, { failureMessage = null }) }

                        when (activeTab) {
                            SettingsTab.RECORDING -> RecordingSettingsTab(config = config)
                            SettingsTab.DANMAKU -> DanmakuSettingsTab(config)
                            SettingsTab.SUBTITLE -> com.liverec.desktop.ui.components.SubtitleSettings(config)
                            SettingsTab.AI -> SettingsSection("AI 爆点", Icons.Default.AutoAwesome) {
                                com.liverec.desktop.ui.components.AiModelSettings()
                            }
                            SettingsTab.STORAGE -> StorageSettingsTab(
                                config = config,
                                detectedEncoder = detectedEncoder,
                                probingGpu = probingGpu,
                                onProbeGpu = {
                                    coroutineScope.launch {
                                        probingGpu = true
                                        try {
                                            val enc = withContext(Dispatchers.IO) {
                                                FFmpegEngine.detectEncoder(FFmpegEngine.resolveFfmpegPath(config.ffmpegPath))
                                            }
                                            detectedEncoder = enc
                                            failureMessage = null
                                            snackbarMessage = "检测完成：${enc.displayName} (${enc.codecName})"
                                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                            throw cancelled
                                        } catch (error: Exception) {
                                            showFailure("硬件检测失败：${error.message ?: "请检查 FFmpeg 路径后重试"}")
                                        } finally { probingGpu = false }
                                    }
                                },
                                onSnackbar = { failureMessage = null; snackbarMessage = it },
                                onError = ::showFailure,
                            )
                            SettingsTab.PLATFORMS -> PlatformsSettingsTab(
                                config = config,
                                onShowBilibiliQr = { showBilibiliQrDialog = true },
                                onShowManualCookie = {
                                    manualCookieText = Credentials.cookieFor(it) ?: ""
                                    showManualCookieDialog = it
                                },
                                onSnackbar = { failureMessage = null; snackbarMessage = it },
                                onError = ::showFailure,
                            )
                            SettingsTab.GENERAL -> GeneralSettingsTab(
                                config = config,
                                onOpenUsage = onOpenUsage,
                                isCheckingUpdate = isCheckingUpdate,
                                onCheckUpdate = {
                                    coroutineScope.launch {
                                        isCheckingUpdate = true
                                        try {
                                            val result = withContext(Dispatchers.IO) {
                                                updateChecker.checkForUpdate(currentVersionCode = AppVersion.CODE)
                                            }
                                            when (result) {
                                                is UpdateCheckResult.HasUpdate -> manualUpdateInfo = result.info
                                                is UpdateCheckResult.AlreadyLatest -> {
                                                    failureMessage = null
                                                    snackbarMessage = "当前已是最新版本 (${AppVersion.NAME})"
                                                }
                                                is UpdateCheckResult.Failed -> showFailure("检查更新失败：${result.reason}。请稍后重试。")
                                            }
                                        } finally { isCheckingUpdate = false }
                                    }
                                },
                                logLines = logLines,
                                logListState = logListState,
                                onSnackbar = { failureMessage = null; snackbarMessage = it },
                            )
                        }
                    }
                }
            }
            AppVerticalScrollbar(
                scrollState = rightScrollState,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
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
                    SettingsCredentialInput(manualCookieText, { manualCookieText = it })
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
                    shape = AppDimens.RadiusControl,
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

    AppFeedbackToastHost(
        feedback = snackbarMessage?.let { FeedbackMessage(DesktopFeedbackTone.Success, it) },
        onDismiss = { snackbarMessage = null },
        modifier = Modifier.align(Alignment.BottomCenter),
    )
    }
}

@Composable
internal fun SettingsCategoryPicker(selected: SettingsTab, onSelect: (SettingsTab) -> Unit, modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { expanded = true }, shape = AppDimens.RadiusControl) {
            Text("分类：${selected.title}", fontSize = 13.sp, lineHeight = 19.sp)
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Default.ExpandMore, null, Modifier.size(18.dp))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            SettingsTab.entries.forEach { tab ->
                DropdownMenuItem(text = { Text(tab.title) },
                    leadingIcon = { Icon(tab.icon, null, Modifier.size(18.dp)) },
                    onClick = { expanded = false; onSelect(tab) })
            }
        }
    }
}

@Composable
internal fun SettingsFeedbackPanel(feedback: FeedbackMessage, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val tone = when (feedback.tone) {
        DesktopFeedbackTone.Error -> DesktopStatusTone.Critical
        DesktopFeedbackTone.Warning -> DesktopStatusTone.Warning
        DesktopFeedbackTone.Success -> DesktopStatusTone.Good
        DesktopFeedbackTone.Info -> DesktopStatusTone.Info
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        DesktopStatusBadge(DesktopStatusModel(
            if (feedback.tone == DesktopFeedbackTone.Error) "操作未完成" else "操作提示", tone, feedback.tone.icon))
        Text(feedback.text, color = AppleColors.LabelPrimary, fontSize = 12.sp, lineHeight = 18.sp)
        TextButton(onClick = onDismiss) { Text("关闭提示") }
    }
}

@Composable
internal fun SettingsCredentialInput(value: String, onValueChange: (String) -> Unit) {
    OutlinedTextField(value = value, onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth().height(140.dp), maxLines = 6,
        label = { Text("凭据 / Cookie（已遮蔽）") }, visualTransformation = PasswordVisualTransformation())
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
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("开播检测轮询间隔", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "每个主播之间串行轮询的时间间隔，越短越快感知开播，过短可能触发风控",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                val pollChoices = remember { listOf(30, 60, 120, 300, 600) }
                DesktopDropdown(
                    options = pollChoices,
                    selected = config.pollIntervalSeconds,
                    labelFor = { "$it 秒" },
                    onSelect = { sec ->
                        MonitorHost.store.updateConfig { it.copy(pollIntervalSeconds = sec) }
                    },
                    modifier = Modifier.width(126.dp),
                )
            }

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            // 全局默认分段
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("全局默认分段时长", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "单场直播连续录制时，每隔指定时间自动在下一个关键帧切出新分段",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                DesktopDropdown(
                    options = MonitorConfig.SEGMENT_MINUTE_CHOICES,
                    selected = config.segmentMinutes,
                    labelFor = { "$it 分钟" },
                    onSelect = { min ->
                        MonitorHost.store.updateConfig { it.copy(segmentMinutes = min) }
                    },
                    modifier = Modifier.width(126.dp),
                )
            }

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            // 同时录制路数
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("同时录制路数", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "超出额度时排队；无限制不设软件上限，实际受网络与磁盘能力限制",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                val recChoices = remember { (1..MonitorConfig.MAX_CONCURRENT_LIMIT).toList() + MonitorConfig.UNLIMITED_CONCURRENCY }
                DesktopDropdown(
                    options = recChoices,
                    selected = config.maxConcurrentRecordings,
                    labelFor = { if (it == MonitorConfig.UNLIMITED_CONCURRENCY) "无限制" else "$it 路" },
                    onSelect = { n ->
                        MonitorHost.store.updateConfig { it.copy(maxConcurrentRecordings = n) }
                    },
                    modifier = Modifier.width(126.dp),
                )
            }

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            // 同时转换路数
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("同时转换路数", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "限制同时执行的转换任务；无限制会同时启动多个 FFmpeg，受 CPU、显存和磁盘能力限制",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                val convChoices = remember { (1..MonitorConfig.MAX_CONVERSION_CONCURRENT_LIMIT).toList() + MonitorConfig.UNLIMITED_CONCURRENCY }
                DesktopDropdown(
                    options = convChoices,
                    selected = config.maxConcurrentConversions,
                    labelFor = { if (it == MonitorConfig.UNLIMITED_CONCURRENCY) "无限制" else "$it 路" },
                    onSelect = { n ->
                        MonitorHost.store.updateConfig { it.copy(maxConcurrentConversions = n) }
                    },
                    modifier = Modifier.width(126.dp),
                )
            }

        }
}

@Composable
private fun DanmakuSettingsTab(config: MonitorConfig) {
    SettingsSection(title = "弹幕与礼物", icon = Icons.Default.Subtitles) {
            // 默认弹幕抓取
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("默认抓取并保存同期弹幕", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "随录像保存，结束后生成 ASS 与 XML 弹幕文件",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DesktopSwitch(
                    checked = config.recordDanmaku,
                    onCheckedChange = { v ->
                        MonitorHost.store.updateConfig { it.copy(recordDanmaku = v) }
                    },
                )
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = config.recordDanmaku,
                enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
                exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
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
                        DesktopSwitch(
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
                        DesktopSwitch(
                            checked = config.recordDanmakuGift,
                            onCheckedChange = { v ->
                                MonitorHost.store.updateConfig { it.copy(recordDanmakuGift = v) }
                            },
                        )
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = config.recordDanmakuGift,
                        enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
                        exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
                    ) {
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
                                    DesktopFilterPill(
                                        selected = config.minGiftPriceRmb == price,
                                        onClick = {
                                            MonitorHost.store.updateConfig { it.copy(minGiftPriceRmb = price) }
                                        },
                                        label = if (price == 0) "全收" else "≥${price}元",
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                    // 弹幕刷屏去重与折叠
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                            Text("弹幕刷屏去重与折叠", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(
                                "导出时合并重复普通弹幕；礼物与 SC 单独保留",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        DesktopSwitch(
                            checked = config.filterDuplicateDanmaku,
                            onCheckedChange = { v ->
                                MonitorHost.store.updateConfig { it.copy(filterDuplicateDanmaku = v) }
                            },
                        )
                    }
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
    onError: (String) -> Unit,
) {
    val coroutineScope = rememberCoroutineScope()
    var isCleaningNow by remember { mutableStateOf(false) }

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
                    DesktopSecondaryButton(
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
                                    coroutineScope.launch {
                                        withContext(Dispatchers.IO) {
                                            RecordingStorage.setRootDirectory(selected)
                                        }
                                        MonitorHost.store.updateConfig { it.copy(recordingRootPath = selected.absolutePath) }
                                        onSnackbar("已更改录制保存目录")
                                    }
                                }
                            }
                        },
                    ) {
                        Text("更改目录", fontSize = 12.sp, color = AppleColors.LabelPrimary)
                    }

                    DesktopSecondaryButton(
                        onClick = { DesktopUtils.openDirectory(File(config.recordingRootPath)) },
                    ) {
                        Text("打开", fontSize = 12.sp, color = AppleColors.LabelPrimary)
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
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("自动清理防爆盘机制", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "超出设定占用空间或保存时间上限时，自动从最旧的历史录播开始清理",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DesktopSwitch(
                    checked = config.cleanup.enabled,
                    onCheckedChange = { v ->
                        MonitorHost.store.updateConfig { it.copy(cleanup = it.cleanup.copy(enabled = v)) }
                    },
                )
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = config.cleanup.enabled,
                enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
                exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "录像最大占用空间上限",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f).padding(end = 16.dp),
                        )
                        DesktopDropdown(
                            options = CleanupPolicy.SIZE_CHOICES,
                            selected = config.cleanup.maxTotalBytes,
                            labelFor = { bytes -> if (bytes == 0L) "不限制" else Format.formatBytes(bytes) },
                            onSelect = { bytes ->
                                MonitorHost.store.updateConfig { it.copy(cleanup = it.cleanup.copy(maxTotalBytes = bytes)) }
                            },
                            modifier = Modifier.width(126.dp),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "录像最长保留天数",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f).padding(end = 16.dp),
                        )
                        DesktopDropdown(
                            options = CleanupPolicy.AGE_CHOICES,
                            selected = config.cleanup.maxAgeDays,
                            labelFor = { days -> if (days <= 0) "不限制" else "$days 天" },
                            onSelect = { days ->
                                MonitorHost.store.updateConfig { it.copy(cleanup = it.cleanup.copy(maxAgeDays = days)) }
                            },
                            modifier = Modifier.width(126.dp),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                            Text("立即执行清理", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "仅清理已结束且未受「永久保留」与切片保护的过期录播",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        DesktopSecondaryButton(
                            enabled = !isCleaningNow && config.cleanup.effective,
                            onClick = {
                                isCleaningNow = true
                                coroutineScope.launch {
                                    try {
                                        val report = RecordingCleaner.run(policy = config.cleanup)
                                        if (report.failures.isNotEmpty()) {
                                            onError("清理完成 ${report.deletedCount} 场，另有 ${report.failures.size} 项失败。请查看系统运行日志并检查文件权限。")
                                        } else if (report.deletedCount > 0) {
                                            onSnackbar("清理完成：删除 ${report.deletedCount} 场，释放 ${Format.formatBytes(report.deletedBytes)}")
                                        } else {
                                            onSnackbar("当前没有超出上限的旧录播")
                                        }
                                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                        throw cancelled
                                    } catch (error: Exception) {
                                        onError("清理失败：${error.message ?: "请查看系统运行日志"}")
                                    } finally {
                                        isCleaningNow = false
                                    }
                                }
                            },
                        ) {
                            if (isCleaningNow) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("清理中…", fontSize = 12.sp, color = AppleColors.LabelPrimary)
                            } else {
                                Text("立即清理", fontSize = 12.sp, color = AppleColors.LabelPrimary)
                            }
                        }
                    }
                }
            }
        }

    Spacer(modifier = Modifier.height(8.dp))

SettingsSection(title = "FFmpeg 后处理与 GPU 硬件加速", icon = Icons.Default.LocalFireDepartment) {
            // FFmpeg 路径
            val resolved by produceState(initialValue = config.ffmpegPath, key1 = config.ffmpegPath) {
                value = withContext(Dispatchers.IO) { FFmpegEngine.resolveFfmpegPath(config.ffmpegPath) }
            }
            var ffmpegDraft by remember(config.ffmpegPath) { mutableStateOf(config.ffmpegPath) }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("FFmpeg 可执行文件路径", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        text = "当前实际解析：$resolved",
                        style = MaterialTheme.typography.bodySmall.merge(TabularNumberStyle),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Button(
                    onClick = onProbeGpu,
                    enabled = !probingGpu,
                    shape = AppDimens.RadiusControl,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.height(32.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    if (probingGpu) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("探测中…", fontSize = 12.sp)
                    } else {
                        Icon(imageVector = Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("探测 GPU 编码器", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = ffmpegDraft,
                    onValueChange = { ffmpegDraft = it },
                    label = { Text("自定义 ffmpeg.exe 路径（留空或填 ffmpeg 自动探测）") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                DesktopSecondaryButton(
                    enabled = ffmpegDraft.trim() != config.ffmpegPath,
                    onClick = {
                        val trimmed = ffmpegDraft.trim()
                        MonitorHost.store.updateConfig { it.copy(ffmpegPath = trimmed) }
                        onSnackbar("已更新 FFmpeg 路径配置")
                    },
                ) {
                    Text("应用", fontSize = 12.sp, color = AppleColors.LabelPrimary)
                }
                DesktopSecondaryButton(
                    onClick = {
                        val chooser = JFileChooser().apply {
                            dialogTitle = "选择 ffmpeg 可执行文件"
                            fileSelectionMode = JFileChooser.FILES_ONLY
                            fileFilter = javax.swing.filechooser.FileNameExtensionFilter("可执行文件 (*.exe)", "exe")
                            val cur = File(ffmpegDraft)
                            if (cur.parentFile?.exists() == true) currentDirectory = cur.parentFile
                        }
                        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                            val selected = chooser.selectedFile.absolutePath
                            ffmpegDraft = selected
                            MonitorHost.store.updateConfig { it.copy(ffmpegPath = selected) }
                            onSnackbar("已更新 FFmpeg 路径：${chooser.selectedFile.name}")
                        }
                    },
                ) {
                    Text("浏览", fontSize = 12.sp, color = AppleColors.LabelPrimary)
                }
                DesktopSecondaryButton(
                    onClick = {
                        coroutineScope.launch {
                            val defaultPath = withContext(Dispatchers.IO) { MonitorConfig.defaultFfmpegPath() }
                            ffmpegDraft = defaultPath
                            MonitorHost.store.updateConfig { it.copy(ffmpegPath = defaultPath) }
                            onSnackbar("已恢复默认 FFmpeg 路径")
                        }
                    },
                ) {
                    Text("默认", fontSize = 12.sp, color = AppleColors.LabelPrimary)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("视频导出与弹幕压制硬件加速", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "控制成片导出与弹幕硬压制使用的编码后端；硬件失败时自动回退 CPU",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                val hwOptions = remember {
                    listOf(
                        "auto" to "自动探测",
                        "nvenc" to "NVIDIA NVENC",
                        "qsv" to "Intel QuickSync",
                        "amf" to "AMD AMF",
                        "none" to "仅 CPU (x264)",
                    )
                }
                DesktopDropdown(
                    options = hwOptions,
                    selected = hwOptions.firstOrNull { it.first == config.hardwareAcceleration } ?: hwOptions.first(),
                    labelFor = { it.second },
                    onSelect = { (key, _) ->
                        MonitorHost.store.updateConfig { it.copy(hardwareAcceleration = key) }
                    },
                    modifier = Modifier.width(168.dp),
                )
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = detectedEncoder != null,
                enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
                exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
            ) {
                detectedEncoder?.let { enc ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(AppleColors.AccentSoft)
                            .padding(12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = AppleColors.Accent, modifier = Modifier.size(20.dp))
                            Text(
                                text = "当前环境已就绪：检测到 ${enc.displayName}（编码器参数 ${enc.codecName}），已支持高速弹幕硬压制",
                                style = MaterialTheme.typography.bodyMedium,
                                color = AppleColors.Accent,
                            )
                        }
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
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("录播结束自动转封装 MP4", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "单场直播结束后自动调用 FFmpeg 将全部 FLV 分段无损拼接为单个 MP4 文件",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DesktopSwitch(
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
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("转封装完成后删除原始 FLV 分段", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "节省硬盘空间；若转封装失败则源文件将被保留不会误删",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DesktopSwitch(
                    checked = config.deleteSourceAfterConvert,
                    onCheckedChange = { v ->
                        MonitorHost.store.updateConfig { it.copy(deleteSourceAfterConvert = v) }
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
    onError: (String) -> Unit,
) {
    val coroutineScope = rememberCoroutineScope()
SettingsSection(title = "直播平台登录与凭据管理", icon = Icons.Default.VpnKey) {
            // Bilibili
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("哔哩哔哩 (Bilibili)", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        val masked = Credentials.maskedFor(PlatformId.BILIBILI)
                        if (masked != null) {
                            Text("已配置 ($masked)", style = MaterialTheme.typography.bodySmall, color = AppleColors.Accent)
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
                    Button(
                        onClick = { onShowBilibiliQr() },
                        shape = AppDimens.RadiusControl,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(imageVector = Icons.Default.QrCode, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("扫码登录", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }

                    if (Credentials.has(PlatformId.BILIBILI)) {
                        DesktopSecondaryButton(
                            danger = true,
                            onClick = {
                                Credentials.clear(PlatformId.BILIBILI)
                                onSnackbar("已清除 Bilibili 登录凭据")
                            },
                        ) {
                            Text("清除凭据", fontSize = 12.sp, color = AppleColors.SystemRed)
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
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("抖音 (Douyin)", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        val masked = Credentials.maskedFor(PlatformId.DOUYIN)
                        if (masked != null) {
                            Text("已配置 ($masked)", style = MaterialTheme.typography.bodySmall, color = AppleColors.Accent)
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
                    DesktopSecondaryButton(onClick = { onShowManualCookie(PlatformId.DOUYIN) }) {
                        Text("设置 Cookie", fontSize = 12.sp, color = AppleColors.LabelPrimary)
                    }

                    if (Credentials.has(PlatformId.DOUYIN)) {
                        DesktopSecondaryButton(
                            danger = true,
                            onClick = { Credentials.clear(PlatformId.DOUYIN) },
                        ) {
                            Text("清除", fontSize = 12.sp, color = AppleColors.SystemRed)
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
                        "与西瓜录制手机版使用同一配置格式。支持导出或导入 JSON 配置，去重合并房间列表",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // 导出配置
                    DesktopSecondaryButton(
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
                                val chosen = chooser.selectedFile
                                coroutineScope.launch {
                                    val targetName = runCatching {
                                        withContext(Dispatchers.IO) {
                                            var target = chosen
                                            if (!target.name.endsWith(".json", ignoreCase = true)) {
                                                target = File(target.parentFile, "${target.name}.json")
                                            }
                                            target.writeText(exportedJson, Charsets.UTF_8)
                                            target.name
                                        }
                                    }
                                    targetName.onSuccess {
                                        onSnackbar("已导出 ${currentStreamers.size} 位主播配置到：$it")
                                    }.onFailure {
                                        onError("导出失败：${it.message}。请检查目标文件夹权限后重试。")
                                    }
                                }
                            }
                        },
                    ) {
                        Icon(imageVector = Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp), tint = AppleColors.LabelPrimary)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("导出配置 (JSON)", fontSize = 12.sp, color = AppleColors.LabelPrimary)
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
                                coroutineScope.launch {
                                    try {
                                        val content = withContext(Dispatchers.IO) { file.readText(Charsets.UTF_8) }
                                        val imported = ConfigTransfer.parse(content)
                                        if (imported != null) {
                                            val currentStreamers = MonitorHost.streamers.value
                                            val outcome = ConfigTransfer.merge(currentStreamers, imported.streamers)
                                            MonitorHost.store.updateStreamers { outcome.streamers }
                                            if (imported.config != null) {
                                                MonitorHost.store.updateConfig { local ->
                                                    ConfigTransfer.applyImportedConfig(local, imported)
                                                }
                                            }
                                            onSnackbar("导入成功！新增 ${outcome.added} 位主播，跳过 ${outcome.duplicates} 位已存在主播")
                                        } else {
                                            onError("无法解析该配置文件，请选择西瓜录制导出的 JSON 配置后重试。")
                                        }
                                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                        throw cancelled
                                    } catch (e: Exception) {
                                        onError("导入失败：${e.message}。请检查文件格式与访问权限。")
                                    }
                                }
                            }
                        },
                        shape = AppDimens.RadiusControl,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(imageVector = Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("从文件导入", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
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
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("主题风格模式", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        if (config.themeMode != "light") "当前为深色模式"
                        else "当前为浅色模式",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                val themeOptions = remember { listOf("dark", "light") }
                DesktopSegmentedControl(
                    options = themeOptions,
                    selected = if (config.themeMode == "light") "light" else "dark",
                    labelFor = { if (it == "dark") "深色" else "浅色" },
                    iconFor = { if (it == "dark") Icons.Default.DarkMode else Icons.Default.LightMode },
                    onSelect = { mode ->
                        MonitorHost.store.updateConfig { it.copy(themeMode = mode) }
                    },
                    slotWidth = 76.dp,
                )
            }
        }

    Spacer(modifier = Modifier.height(8.dp))

SettingsSection(title = "外部专业播放器与字幕挂载联动", icon = Icons.Default.PlayCircle) {
            val detectedPlayers by produceState(initialValue = emptyList<DesktopUtils.KnownPlayer>()) {
                value = withContext(Dispatchers.IO) { DesktopUtils.detectInstalledPlayers() }
            }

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
                        DesktopSecondaryButton(
                            onClick = {
                                val p = detectedPlayers.first().exeFile.absolutePath
                                MonitorHost.store.updateConfig { it.copy(customPlayerPath = p) }
                                onSnackbar("已设为 ${detectedPlayers.first().name}")
                            },
                        ) {
                            Text("使用已探测", fontSize = 12.sp, color = AppleColors.LabelPrimary)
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
                        shape = AppDimens.RadiusControl,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(imageVector = Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("浏览选择", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }

                    if (config.customPlayerPath.isNotBlank()) {
                        DesktopSecondaryButton(
                            onClick = {
                                MonitorHost.store.updateConfig { it.copy(customPlayerPath = "") }
                                onSnackbar("已重置为自动探测")
                            },
                        ) {
                            Text("重置", fontSize = 12.sp, color = AppleColors.LabelPrimary)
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
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("播放录播时自动挂载 ASS 弹幕字幕", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "启动 PotPlayer/VLC/mpv 时通过命令行注入同目录下的弹幕字幕文件，实现即时同屏弹幕回放",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DesktopSwitch(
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
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("关闭主窗口时最小化至 Windows 系统托盘", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text("程序在后台持续挂机检测开播，双击托盘图标或右键菜单可唤醒主窗口", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DesktopSwitch(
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
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("主播开播时发送系统气泡桌面通知", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text("后台检测到主播开播并自动开录时，通过 Windows 托盘弹出通知提醒", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DesktopSwitch(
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
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("录制期间阻止系统睡眠", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "有活跃录制时告诉 Windows 不要进入睡眠。屏幕仍可正常息屏，不影响录制",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DesktopSwitch(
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
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("当前版本 ${AppVersion.NAME}", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "检查云端是否有新版本发布",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesktopSecondaryButton(onClick = onOpenUsage) {
                        Text("使用方法", fontSize = 12.sp, color = AppleColors.LabelPrimary)
                    }
                    DesktopSecondaryButton(
                        enabled = !isCheckingUpdate,
                        onClick = onCheckUpdate,
                    ) {
                        Text(
                            if (isCheckingUpdate) "正在检查…" else "检查新版本",
                            fontSize = 12.sp,
                            color = AppleColors.LabelPrimary,
                        )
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
                Text(
                    "记录各平台流地址解析、关键帧切段落盘及错误捕获",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f).padding(end = 16.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesktopSecondaryButton(
                        onClick = {
                            val allLogs = logLines.joinToString("\n")
                            val sel = StringSelection(allLogs)
                            Toolkit.getDefaultToolkit().systemClipboard.setContents(sel, null)
                            onSnackbar("日志已复制到剪贴板")
                        },
                    ) {
                        Text("复制日志", fontSize = 12.sp, color = AppleColors.LabelPrimary)
                    }
                    DesktopSecondaryButton(
                        danger = true,
                        onClick = { AppLog.clear() },
                    ) {
                        Text("清空", fontSize = 12.sp, color = AppleColors.SystemRed)
                    }
                }
            }

            SystemLogViewport(logLines, logListState)
        }
}

@Composable
internal fun SystemLogViewport(logLines: List<String>, logListState: LazyListState) {
    val logStyle = LocalTextStyle.current.merge(TabularNumberStyle)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(240.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(EditorColors.Background)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
            .padding(8.dp),
    ) {
        LazyColumn(
            state = logListState,
            modifier = Modifier.fillMaxSize().padding(end = 10.dp),
        ) {
            items(logLines) { line ->
                Text(
                    text = line,
                    style = logStyle,
                    fontSize = 11.sp,
                    color = when {
                        line.contains(" ERROR ") || line.contains(" 失败") -> StatusColors.Error
                        line.contains(" WARN ") -> StatusColors.Queued
                        line.contains("开新分段") || line.contains("分段收尾") -> StatusColors.Live
                        else -> EditorColors.TextSecondary
                    },
                )
            }
        }
        AppVerticalScrollbar(
            listState = logListState,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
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
                Icon(imageVector = icon, contentDescription = null, tint = AppleColors.Accent, modifier = Modifier.size(18.dp))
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
