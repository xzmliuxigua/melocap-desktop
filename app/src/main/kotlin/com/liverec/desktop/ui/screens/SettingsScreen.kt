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
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AppVersion
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.core.RemoteUpdateInfo
import com.liverec.desktop.core.UpdateChecker
import com.liverec.desktop.core.UpdateCheckResult
import com.liverec.desktop.danmaku.DanmakuFilter
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.player.DANMAKU_AREA_PRESETS
import com.liverec.desktop.player.DANMAKU_DUPLICATE_WINDOW_PRESETS_MS
import com.liverec.desktop.player.DANMAKU_FONT_SCALE_PRESETS
import com.liverec.desktop.player.DANMAKU_MAX_PER_SECOND_PRESETS
import com.liverec.desktop.player.DANMAKU_OPACITY_PRESETS
import com.liverec.desktop.player.DANMAKU_SPEED_PRESETS
import com.liverec.desktop.player.countActiveDanmakuFilters
import com.liverec.desktop.player.formatDanmakuAreaReadout
import com.liverec.desktop.player.formatDanmakuScaleFactor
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
import com.liverec.desktop.ui.components.DesktopConfirmDialog
import com.liverec.desktop.ui.components.DesktopDropdown
import com.liverec.desktop.ui.components.DesktopFilterPill
import com.liverec.desktop.ui.components.DesktopModalDialog
import com.liverec.desktop.ui.components.DesktopPrimaryButton
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.DesktopSegmentedControl
import com.liverec.desktop.ui.components.DesktopSwitch
import com.liverec.desktop.ui.components.DesktopTextField
import com.liverec.desktop.ui.components.DesktopTopBar
import com.liverec.desktop.ui.components.LocalThemeTransitionController
import com.liverec.desktop.ui.components.UpdateDialog
import com.liverec.desktop.ui.components.appleCardSurface
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.ui.components.desktopSmoothWheelScroll
import com.liverec.desktop.data.*
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.postprocess.GpuEncoder
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.components.BilibiliQrDialog
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.util.Locale
import javax.swing.JFileChooser
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.foundation.focusable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import com.liverec.desktop.core.HotkeyParser
import com.liverec.desktop.core.HotkeyStatus
import java.awt.event.KeyEvent as AwtKeyEvent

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
fun SettingsScreen(
    onOpenUsage: () -> Unit = {},
    configFlow: StateFlow<MonitorConfig>? = null,
    streamersFlow: StateFlow<List<Streamer>>? = null,
    initialTab: SettingsTab = SettingsTab.RECORDING,
    hotkeyStatusFlow: StateFlow<HotkeyStatus>? = null,
) {
    val coroutineScope = rememberCoroutineScope()
    val config by (configFlow ?: MonitorHost.config).collectAsState()
    val credentialRevision by Credentials.revision.collectAsState()

    var selectedTab by remember(initialTab) { mutableStateOf(initialTab) }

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
            val compactSettings = maxWidth < 680.dp
            val scrollBarPadding = if (compactSettings) 20.dp else 28.dp
            val activeTab = selectedTab
            val tabDescription = when (activeTab) {
                SettingsTab.RECORDING -> "录制调度、分段、并发与即时回放"
                SettingsTab.DANMAKU -> "弹幕录制、样式比例（预览与烧录 1:1）及智能过滤规则"
                SettingsTab.SUBTITLE -> "内置离线 / 在线语音识别与翻译，支持一键卸载释放存储与内存"
                SettingsTab.AI -> "AI 爆点分析 · 敬请期待"
                SettingsTab.STORAGE -> "管理视频与弹幕存储路径、自动防爆盘清理与 GPU 硬件加速"
                SettingsTab.PLATFORMS -> "管理直播平台登录凭据与跨端数据备份同步"
                SettingsTab.GENERAL -> "播放器联动、桌面系统托盘行为、界面主题与实时运行日志"
            }

            Column(Modifier.fillMaxSize()) {
                DesktopTopBar(
                    title = "系统设置",
                    subtitle = "${activeTab.title} · $tabDescription",
                )

                // 居中单行胶囊分类条（宽度收拢至 780dp，保证整洁平铺不换行）
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = scrollBarPadding, vertical = 12.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Box(modifier = Modifier.widthIn(max = 780.dp).fillMaxWidth()) {
                        if (compactSettings) {
                            SettingsCategoryPicker(selectedTab, { selectedTab = it }, Modifier.fillMaxWidth())
                        } else {
                            val trackShape = RoundedCornerShape(11.dp)
                            val pillShape = RoundedCornerShape(8.dp)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(trackShape)
                                    .background(AppleColors.SidebarBackground)
                                    .border(0.8.dp, AppleColors.HairlineBorder, trackShape)
                                    .padding(4.dp),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    SettingsTab.entries.forEach { tab ->
                                        val isSelected = selectedTab == tab
                                        val interaction = remember { MutableInteractionSource() }
                                        val hovered by interaction.collectIsHoveredAsState()
                                        val bg = if (isSelected) AppleColors.CardBackground else Color.Transparent
                                        val ink by animateColorAsState(
                                            targetValue = when {
                                                isSelected -> AppleColors.Accent
                                                hovered -> AppleColors.LabelPrimary
                                                else -> AppleColors.LabelSecondary
                                            },
                                            animationSpec = tween(AppMotion.QuickDurationMs),
                                            label = "settings_pill_ink_${tab.name}",
                                        )
                                        Box(
                                            modifier = Modifier
                                                .desktopPressScale(interaction, targetScale = 0.97f)
                                                .let { mod ->
                                                    if (isSelected && !AppleColors.isDark) {
                                                        mod.shadow(
                                                            elevation = 1.dp,
                                                            shape = pillShape,
                                                            ambientColor = Color.Black.copy(alpha = 0.05f),
                                                            spotColor = Color.Black.copy(alpha = 0.07f),
                                                        )
                                                    } else mod
                                                }
                                                .clip(pillShape)
                                                .background(bg)
                                                .then(
                                                    if (isSelected) Modifier.border(0.6.dp, AppleColors.HairlineBorder, pillShape)
                                                    else Modifier,
                                                )
                                                .hoverable(interaction)
                                                .pointerHoverIcon(PointerIcon.Hand)
                                                .clickable(
                                                    interactionSource = interaction,
                                                    indication = null,
                                                    onClick = { selectedTab = tab },
                                                )
                                                .padding(horizontal = 11.dp, vertical = 6.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = tab.title,
                                                fontSize = 12.sp,
                                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                                color = ink,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                // 居中分组内容滚动区
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rightScrollState)
                            .desktopSmoothWheelScroll(rightScrollState, pass = PointerEventPass.Main)
                            .padding(horizontal = scrollBarPadding, vertical = 20.dp),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        AnimatedContent(
                            targetState = activeTab,
                            transitionSpec = {
                                AppMotion.tabFadeSpec(
                                    direction = targetState.ordinal.compareTo(initialState.ordinal),
                                )
                            },
                            label = "settings_tab_transition",
                        ) { tab ->
                            Column(
                                modifier = Modifier.widthIn(max = 780.dp).fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                failureMessage?.let { SettingsFeedbackPanel(it, { failureMessage = null }) }

                                when (tab) {
                                    SettingsTab.RECORDING -> {
                                        RecordingSettingsTab(config = config, streamersFlow = streamersFlow)
                                        InstantReplaySettings(
                                            config = config,
                                            hotkeyStatusFlow = hotkeyStatusFlow,
                                            onSnackbar = { failureMessage = null; snackbarMessage = it },
                                            onError = ::showFailure,
                                        )
                                    }
                                    SettingsTab.DANMAKU -> DanmakuSettingsTab(config)
                                    SettingsTab.SUBTITLE -> com.liverec.desktop.ui.components.SubtitleSettings(config)
                                    SettingsTab.AI -> com.liverec.desktop.ui.components.AiModelSettings()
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
        DesktopModalDialog(
            onDismissRequest = { showManualCookieDialog = null },
            title = "设置 ${platform.displayName} 凭据 / Cookie",
            width = 480.dp,
            showCloseButton = false,
            confirmButton = {
                DesktopPrimaryButton(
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
                DesktopSecondaryButton(onClick = { showManualCookieDialog = null }) {
                    Text("取消")
                }
            },
        ) {
            Text("请直接粘贴完整 Cookie 字符串：", fontSize = 12.sp, color = AppleColors.LabelSecondary)
            SettingsCredentialInput(manualCookieText, { manualCookieText = it })
        }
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
    val (tone, tintBg, tintBorder) = when (feedback.tone) {
        DesktopFeedbackTone.Error -> Triple(DesktopStatusTone.Critical, StatusColors.RecordingBg, StatusColors.Recording.copy(alpha = 0.30f))
        DesktopFeedbackTone.Warning -> Triple(DesktopStatusTone.Warning, StatusColors.QueuedBg, StatusColors.Queued.copy(alpha = 0.30f))
        DesktopFeedbackTone.Success -> Triple(DesktopStatusTone.Good, AppleColors.AccentSoft, AppleColors.Accent.copy(alpha = 0.30f))
        DesktopFeedbackTone.Info -> Triple(DesktopStatusTone.Info, AppleColors.SurfaceElevated, AppleColors.HairlineBorder)
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(tintBg)
            .border(0.8.dp, tintBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            DesktopStatusBadge(
                DesktopStatusModel(
                    if (feedback.tone == DesktopFeedbackTone.Error) "操作未完成" else "操作提示",
                    tone,
                    feedback.tone.icon,
                ),
            )
            TextButton(onClick = onDismiss, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                Text("关闭提示", fontSize = 12.sp)
            }
        }
        Text(
            text = feedback.text,
            color = AppleColors.LabelPrimary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
internal fun SettingsCredentialInput(value: String, onValueChange: (String) -> Unit) {
    DesktopTextField(
        value = value,
        onValueChange = onValueChange,
        label = "凭据 / Cookie（已遮蔽）",
        placeholder = "请粘贴完整 Cookie 字符串",
        singleLine = false,
        minLines = 4,
        maxLines = 6,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth(),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecordingSettingsTab(
    config: MonitorConfig,
    streamersFlow: StateFlow<List<Streamer>>? = null,
) {
    val streamers by (streamersFlow ?: MonitorHost.streamers).collectAsState()
    val customSegmentCount = remember(streamers) {
        streamers.count { it.segmentMinutes != SEGMENT_INHERIT }
    }
    SettingsSection(title = "监控调度与分段策略", icon = Icons.Default.Tune) {
        // 轮询周期
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("开播检测轮询间隔", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    "每个主播之间串行轮询的时间间隔，越短越快感知开播，过短可能触发风控",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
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
                modifier = Modifier.width(144.dp),
            )
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        // 全局默认分段
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("全局默认分段时长", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    "单场直播连续录制时，仅按设定时长在关键帧切出新分段（不限单段大小）；选「不切割」则整场录为单个文件",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
                if (customSegmentCount > 0) {
                    Text(
                        text = "当前有 $customSegmentCount 位主播单独设置了分段时长，全局修改不会覆盖它们",
                        style = MaterialTheme.typography.bodySmall,
                        color = AppleColors.WarningText,
                    )
                }
            }

            DesktopDropdown(
                options = MonitorConfig.SEGMENT_MINUTE_CHOICES,
                selected = config.segmentMinutes,
                labelFor = { formatSegmentMinutesLabel(it) },
                onSelect = { min ->
                    MonitorHost.store.updateConfig { it.copy(segmentMinutes = min) }
                },
                modifier = Modifier.width(144.dp),
            )
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        // 同时录制路数
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("同时录制路数", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    "超出额度时排队；无限制不设软件上限，实际受网络与磁盘能力限制",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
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
                modifier = Modifier.width(144.dp),
            )
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        // 同时转换路数
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("同时转换路数", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    "限制同时执行的转换任务；无限制会同时启动多个 FFmpeg，受 CPU、显存和磁盘能力限制",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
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
                modifier = Modifier.width(144.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InstantReplaySettings(
    config: MonitorConfig,
    hotkeyStatusFlow: StateFlow<HotkeyStatus>?,
    onSnackbar: (String) -> Unit = {},
    onError: (String) -> Unit = {},
) {
    val coroutineScope = rememberCoroutineScope()
    var isCleaningReplayNow by remember { mutableStateOf(false) }
    var replayCleanupFeedback by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(config.replayCleanup) {
        replayCleanupFeedback = null
    }
    val hotkeyStatus = hotkeyStatusFlow?.collectAsState()?.value
        ?: if (config.replayHotkeyEnabled) null else HotkeyStatus.Disabled

    SettingsSection(title = "即时回放（ShadowPlay 模式）", icon = Icons.Default.Replay) {
        ReplaySettingRow(
            label = "默认回溯时长",
            description = "没有单独设置缓冲时长的主播使用此值",
        ) {
            DesktopDropdown(
                options = MonitorConfig.REPLAY_DURATION_CHOICES,
                selected = config.replayDurationSeconds,
                labelFor = { formatReplayDurationLabel(it) },
                onSelect = { seconds ->
                    MonitorHost.store.updateConfig { it.copy(replayDurationSeconds = seconds) }
                },
                modifier = Modifier.width(144.dp),
            )
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        ReplaySettingRow(
            label = "单路缓冲占用上限",
            description = "每路直播单独计算，达到上限时优先清理最早的缓存片段",
        ) {
            DesktopDropdown(
                options = MonitorConfig.REPLAY_BUFFER_SIZE_CHOICES,
                selected = config.replayMaxBufferBytes,
                labelFor = { if (it == 0L) "不限制" else Format.formatBytes(it) },
                onSelect = { bytes ->
                    MonitorHost.store.updateConfig { it.copy(replayMaxBufferBytes = bytes) }
                },
                modifier = Modifier.width(144.dp),
            )
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        ReplaySettingRow(
            label = "弹幕激增自动保存",
            description = "缓冲期间，聊天与醒目留言突发刷屏时自动抓拍激增前后的高能片段（自动排除礼物横幅与开播预热期）",
        ) {
            DesktopSwitch(
                checked = config.replayAutoSaveOnDanmakuSurge,
                onCheckedChange = { enabled ->
                    MonitorHost.store.updateConfig { it.copy(replayAutoSaveOnDanmakuSurge = enabled) }
                },
            )
        }

        AnimatedVisibility(
            visible = config.replayAutoSaveOnDanmakuSurge,
            enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
            exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
        ) {
            var showSurgeFineTune by remember { mutableStateOf(config.replaySurgeCustomEnabled) }
            LaunchedEffect(config.replaySurgeCustomEnabled) {
                if (config.replaySurgeCustomEnabled) showSurgeFineTune = true
            }
            val effectiveParams = remember(
                config.replaySurgeCustomEnabled,
                config.replaySurgeSensitivity,
                config.replaySurgeWindowSeconds,
                config.replaySurgeMinBurstCount,
                config.replaySurgeMinMultiplier,
                config.replaySurgeBaselineFloor,
            ) {
                config.effectiveReplaySurgeParams()
            }
            val updateCustomParams: ((ReplaySurgeParams) -> ReplaySurgeParams) -> Unit = lambda@{ transform ->
                val base = config.effectiveReplaySurgeParams()
                val next = transform(base).sanitized()
                if (next == base) return@lambda
                MonitorHost.store.updateConfig { current ->
                    val currentBase = current.effectiveReplaySurgeParams()
                    val currentNext = transform(currentBase).sanitized()
                    if (currentNext == currentBase) {
                        current
                    } else {
                        current.copy(
                            replaySurgeCustomEnabled = true,
                            replaySurgeWindowSeconds = currentNext.windowSeconds,
                            replaySurgeMinBurstCount = currentNext.minBurstCount,
                            replaySurgeMinMultiplier = currentNext.minMultiplier,
                            replaySurgeBaselineFloor = currentNext.baselineFloorRatePerSec,
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                val sensitivityDesc = if (config.replaySurgeCustomEnabled) {
                    "已启用精细微调（${effectiveParams.windowSeconds} 秒 ≥ ${effectiveParams.minBurstCount} 条 · " +
                        "${String.format(Locale.ROOT, "%.1f", effectiveParams.minMultiplier)} 倍 · 保底 " +
                        "${String.format(Locale.ROOT, "%.2f", effectiveParams.baselineFloorRatePerSec)} 条/秒）"
                } else {
                    "${config.replaySurgeSensitivity.description}；需同时达到短窗条数与相对平时倍率"
                }
                ReplaySettingRow(
                    label = "激增灵敏度",
                    description = sensitivityDesc,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        DesktopSegmentedControl(
                            options = ReplaySurgeSensitivity.entries,
                            selected = config.replaySurgeSensitivity,
                            labelFor = { it.displayName },
                            onSelect = { sensitivity ->
                                val preset = sensitivity.defaultParams
                                MonitorHost.store.updateConfig {
                                    it.copy(
                                        replaySurgeSensitivity = sensitivity,
                                        replaySurgeCustomEnabled = false,
                                        replaySurgeWindowSeconds = preset.windowSeconds,
                                        replaySurgeMinBurstCount = preset.minBurstCount,
                                        replaySurgeMinMultiplier = preset.minMultiplier,
                                        replaySurgeBaselineFloor = preset.baselineFloorRatePerSec,
                                    )
                                }
                            },
                            slotWidth = 66.dp,
                        )
                        DesktopFilterPill(
                            selected = showSurgeFineTune || config.replaySurgeCustomEnabled,
                            onClick = { showSurgeFineTune = !showSurgeFineTune },
                            label = if (config.replaySurgeCustomEnabled) "已自定义" else "精细微调",
                            leadingIcon = Icons.Default.Tune,
                            modifier = Modifier.testTag("settings-replay-surge-finetune-toggle"),
                        )
                    }
                }

                AnimatedVisibility(
                    visible = showSurgeFineTune,
                    enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
                    exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
                ) {
                    val panelShape = RoundedCornerShape(12.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(panelShape)
                            .background(AppleColors.SurfaceElevated.copy(alpha = 0.45f))
                            .border(0.7.dp, AppleColors.HairlineBorder, panelShape)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f).padding(end = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = "精细灵敏度微调",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AppleColors.LabelPrimary,
                                )
                                Text(
                                    text = if (config.replaySurgeCustomEnabled) {
                                        "当前自定义参数已生效，覆盖「${config.replaySurgeSensitivity.displayName}」预设"
                                    } else {
                                        "当前与「${config.replaySurgeSensitivity.displayName}」预设一致，拖动任意滑块即自动生效"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AppleColors.LabelSecondary,
                                )
                            }
                            DesktopSecondaryButton(
                                enabled = config.replaySurgeCustomEnabled,
                                onClick = {
                                    val preset = config.replaySurgeSensitivity.defaultParams
                                    MonitorHost.store.updateConfig {
                                        it.copy(
                                            replaySurgeCustomEnabled = false,
                                            replaySurgeWindowSeconds = preset.windowSeconds,
                                            replaySurgeMinBurstCount = preset.minBurstCount,
                                            replaySurgeMinMultiplier = preset.minMultiplier,
                                            replaySurgeBaselineFloor = preset.baselineFloorRatePerSec,
                                        )
                                    }
                                },
                                modifier = Modifier.testTag("settings-replay-surge-reset-preset"),
                            ) {
                                Text("恢复当前预设")
                            }
                        }

                        HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.7f), thickness = 0.6.dp)

                        ReplaySurgeFineTuneSlider(
                            label = "统计时间窗",
                            readout = "${effectiveParams.windowSeconds} 秒",
                            helper = "统计几秒内突然刷屏",
                            value = effectiveParams.windowSeconds.toFloat(),
                            valueRange = MonitorConfig.MIN_REPLAY_SURGE_WINDOW_SECONDS.toFloat()..
                                MonitorConfig.MAX_REPLAY_SURGE_WINDOW_SECONDS.toFloat(),
                            onValueChange = { raw ->
                                updateCustomParams { it.copy(windowSeconds = raw.roundToInt()) }
                            },
                            sliderTag = "settings-replay-surge-window-slider",
                        )

                        ReplaySurgeFineTuneSlider(
                            label = "最少弹幕条数",
                            readout = "${effectiveParams.minBurstCount} 条",
                            helper = "短窗内至少达到多少条才算激增",
                            value = effectiveParams.minBurstCount.toFloat(),
                            valueRange = MonitorConfig.MIN_REPLAY_SURGE_MIN_BURST_COUNT.toFloat()..
                                MonitorConfig.MAX_REPLAY_SURGE_MIN_BURST_COUNT.toFloat(),
                            onValueChange = { raw ->
                                updateCustomParams { it.copy(minBurstCount = raw.roundToInt()) }
                            },
                            sliderTag = "settings-replay-surge-burst-slider",
                        )

                        ReplaySurgeFineTuneSlider(
                            label = "相对平时倍率",
                            readout = "${String.format(Locale.ROOT, "%.1f", effectiveParams.minMultiplier)} 倍",
                            helper = "比近 1 分钟平时弹幕快几倍才触发",
                            value = effectiveParams.minMultiplier.toFloat(),
                            valueRange = MonitorConfig.MIN_REPLAY_SURGE_MIN_MULTIPLIER.toFloat()..
                                MonitorConfig.MAX_REPLAY_SURGE_MIN_MULTIPLIER.toFloat(),
                            onValueChange = { raw ->
                                val stepped = (raw * 10f).roundToInt() / 10.0
                                updateCustomParams { it.copy(minMultiplier = stepped) }
                            },
                            sliderTag = "settings-replay-surge-multiplier-slider",
                        )

                        ReplaySurgeFineTuneSlider(
                            label = "低活跃保底基线",
                            readout = "${String.format(Locale.ROOT, "%.2f", effectiveParams.baselineFloorRatePerSec)} 条/秒",
                            helper = "冷清直播间的保底平时语速，越高越不容易误触发",
                            value = effectiveParams.baselineFloorRatePerSec.toFloat(),
                            valueRange = MonitorConfig.MIN_REPLAY_SURGE_BASELINE_FLOOR.toFloat()..
                                MonitorConfig.MAX_REPLAY_SURGE_BASELINE_FLOOR.toFloat(),
                            onValueChange = { raw ->
                                val stepped = (raw * 20f).roundToInt() / 20.0
                                updateCustomParams { it.copy(baselineFloorRatePerSec = stepped) }
                            },
                            sliderTag = "settings-replay-surge-floor-slider",
                        )
                    }
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                ReplaySettingRow(
                    label = "智能防误触打分",
                    description = "按独立观众去重、自动跳过抽奖口令刷屏，并给高能情绪词与付费醒目留言/礼物加权",
                ) {
                    DesktopSwitch(
                        checked = config.replaySurgeSmartScoring,
                        onCheckedChange = { enabled ->
                            MonitorHost.store.updateConfig { it.copy(replaySurgeSmartScoring = enabled) }
                        },
                        modifier = Modifier.testTag("settings-replay-surge-smart-scoring"),
                    )
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                ReplaySettingRow(
                    label = "画面波动滞后补偿",
                    description = "检测视频码率突增并自动往前多留几秒起手画面，补偿观众打字反应延迟",
                ) {
                    DesktopSwitch(
                        checked = config.replaySurgeBitrateLagCompensation,
                        onCheckedChange = { enabled ->
                            MonitorHost.store.updateConfig { it.copy(replaySurgeBitrateLagCompensation = enabled) }
                        },
                        modifier = Modifier.testTag("settings-replay-surge-bitrate-lag"),
                    )
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                ReplaySettingRow(
                    label = "激增前保留时长",
                    description = "触发激增前往前多留多少秒铺垫画面（不超过当前回溯缓冲上限）",
                ) {
                    DesktopDropdown(
                        options = MonitorConfig.REPLAY_SURGE_PRE_CHOICES,
                        selected = config.replaySurgePreSeconds,
                        labelFor = { formatReplaySurgePreLabel(it) },
                        onSelect = { seconds ->
                            MonitorHost.store.updateConfig { it.copy(replaySurgePreSeconds = seconds) }
                        },
                        modifier = Modifier.width(144.dp),
                    )
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                ReplaySettingRow(
                    label = "激增后继续录制",
                    description = "发现弹幕刷屏后，继续往后录多久，把完整反应和高潮接住",
                ) {
                    DesktopDropdown(
                        options = MonitorConfig.REPLAY_SURGE_POST_CHOICES,
                        selected = config.replaySurgePostSeconds,
                        labelFor = { formatReplaySurgePostLabel(it) },
                        onSelect = { seconds ->
                            MonitorHost.store.updateConfig {
                                it.copy(
                                    replaySurgePostSeconds = seconds,
                                    replaySurgeMaxPostSeconds = sanitizeReplaySurgeMaxPostSeconds(
                                        it.replaySurgeMaxPostSeconds,
                                        seconds,
                                    ),
                                )
                            }
                        },
                        modifier = Modifier.width(144.dp),
                    )
                }

                AnimatedVisibility(
                    visible = config.replaySurgePostSeconds > 0,
                    enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
                    exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                        ReplaySettingRow(
                            label = "火爆持续智能延展",
                            description = "弹幕一直在刷屏时自动顺延录完，等弹幕安静回落再收尾",
                        ) {
                            DesktopSwitch(
                                checked = config.replaySurgeSmartExtend,
                                onCheckedChange = { enabled ->
                                    MonitorHost.store.updateConfig { it.copy(replaySurgeSmartExtend = enabled) }
                                },
                            )
                        }

                        AnimatedVisibility(
                            visible = config.replaySurgeSmartExtend,
                            enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
                            exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                                val maxPostChoices = remember(config.replaySurgePostSeconds, config.replaySurgeMaxPostSeconds) {
                                    MonitorConfig.REPLAY_SURGE_MAX_POST_CHOICES
                                        .filter { it >= config.replaySurgePostSeconds }
                                        .ifEmpty { listOf(config.replaySurgeMaxPostSeconds) }
                                }
                                ReplaySettingRow(
                                    label = "激增后最长续录",
                                    description = "弹幕持续刷屏时最多往后录多久，避免超长高潮一直不封口",
                                ) {
                                    DesktopDropdown(
                                        options = maxPostChoices,
                                        selected = config.replaySurgeMaxPostSeconds,
                                        labelFor = { formatReplaySurgeMaxPostLabel(it) },
                                        onSelect = { seconds ->
                                            MonitorHost.store.updateConfig { it.copy(replaySurgeMaxPostSeconds = seconds) }
                                        },
                                        modifier = Modifier.width(144.dp),
                                    )
                                }

                                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                                ReplaySettingRow(
                                    label = "回落静默等待",
                                    description = "弹幕安静回落持续多久才收尾，调大可防止连续两波高潮被拆成两段",
                                ) {
                                    DesktopDropdown(
                                        options = MonitorConfig.REPLAY_SURGE_QUIET_TAIL_CHOICES,
                                        selected = config.replaySurgeQuietTailSeconds,
                                        labelFor = { formatReplaySurgeQuietTailLabel(it) },
                                        onSelect = { seconds ->
                                            MonitorHost.store.updateConfig { it.copy(replaySurgeQuietTailSeconds = seconds) }
                                        },
                                        modifier = Modifier.width(144.dp).testTag("settings-replay-surge-quiet-tail"),
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                ReplaySettingRow(
                    label = "自动写入高能峰值书签",
                    description = "导出回放时自动标出最炸裂的 1–3 个弹幕高峰，播放时一键跳到重点",
                ) {
                    DesktopSwitch(
                        checked = config.replaySurgeAutoBookmarks,
                        onCheckedChange = { enabled ->
                            MonitorHost.store.updateConfig { it.copy(replaySurgeAutoBookmarks = enabled) }
                        },
                        modifier = Modifier.testTag("settings-replay-surge-auto-bookmarks"),
                    )
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                ReplaySettingRow(
                    label = "防连存冷却时间",
                    description = "每段自动回放录完封口后，冷却时间内不再重复触发，避免同一波高能连存多份重叠录像",
                ) {
                    DesktopDropdown(
                        options = MonitorConfig.REPLAY_SURGE_COOLDOWN_CHOICES,
                        selected = config.replaySurgeCooldownSeconds,
                        labelFor = { formatReplaySurgeCooldownLabel(it) },
                        onSelect = { seconds ->
                            MonitorHost.store.updateConfig { it.copy(replaySurgeCooldownSeconds = seconds) }
                        },
                        modifier = Modifier.width(144.dp),
                    )
                }
            }
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        ReplaySettingRow(
            label = "手动连存增量接续",
            description = "短时间连续手动保存时，自动从上次结尾前 5 秒接续，不再重复存旧画面",
        ) {
            DesktopSwitch(
                checked = config.replayManualIncrementalSave,
                onCheckedChange = { enabled ->
                    MonitorHost.store.updateConfig { it.copy(replayManualIncrementalSave = enabled) }
                },
                modifier = Modifier.testTag("settings-replay-manual-incremental"),
            )
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        ReplaySettingRow(
            label = "Windows 全局快捷键",
            description = "开启后，西瓜录制不在前台时也能按快捷键保存回放",
        ) {
            DesktopSwitch(
                checked = config.replayHotkeyEnabled,
                onCheckedChange = { enabled ->
                    MonitorHost.store.updateConfig { it.copy(replayHotkeyEnabled = enabled) }
                },
            )
        }

        AnimatedVisibility(
            visible = config.replayHotkeyEnabled,
            enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
            exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                ReplaySettingRow(
                    label = "热键触发方式",
                    description = "${config.replayHotkeyAction.description}（已内置 2.5 秒防手抖）",
                ) {
                    DesktopSegmentedControl(
                        options = ReplayHotkeyAction.entries,
                        selected = config.replayHotkeyAction,
                        labelFor = { it.displayName },
                        onSelect = { action ->
                            MonitorHost.store.updateConfig { it.copy(replayHotkeyAction = action) }
                        },
                        slotWidth = 132.dp,
                        modifier = Modifier.testTag("settings-replay-hotkey-action"),
                    )
                }
            }
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ReplayHotkeyRecorder(config.replayHotkey)
            ReplayHotkeyStatusBadge(hotkeyStatus)
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Icon(
                imageVector = Icons.Default.DeleteSweep,
                contentDescription = null,
                tint = AppleColors.Accent,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = "即时回放独立空间管理",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = AppleColors.LabelPrimary,
            )
        }

        ReplaySettingRow(
            label = "独立配额与自动清理",
            description = "给即时回放单独定空间上限，每次回放存完自动轻量自查，不挤占完整录播空间",
        ) {
            DesktopSwitch(
                checked = config.replayCleanup.enabled,
                onCheckedChange = { enabled ->
                    MonitorHost.store.updateConfig { it.copy(replayCleanup = it.replayCleanup.copy(enabled = enabled)) }
                },
                modifier = Modifier.testTag("settings-replay-cleanup-enabled"),
            )
        }

        AnimatedVisibility(
            visible = config.replayCleanup.enabled,
            enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
            exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                ReplaySettingRow(
                    label = "回放容量上限",
                    description = "超出后按策略自动腾空间；设为「不限制」则仅按保留天数清理",
                ) {
                    DesktopDropdown(
                        options = ReplayCleanupPolicy.MAX_BYTES_CHOICES,
                        selected = config.replayCleanup.maxTotalBytes,
                        labelFor = { formatReplayCleanupMaxBytesLabel(it) },
                        onSelect = { bytes ->
                            MonitorHost.store.updateConfig {
                                it.copy(replayCleanup = it.replayCleanup.copy(maxTotalBytes = bytes))
                            }
                        },
                        modifier = Modifier.width(144.dp).testTag("settings-replay-cleanup-max-bytes"),
                    )
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                ReplaySettingRow(
                    label = "回放保留天数",
                    description = "早于设定天数的旧回放会自动清理；设为「不限制」则仅按容量上限清理",
                ) {
                    DesktopDropdown(
                        options = ReplayCleanupPolicy.MAX_AGE_DAYS_CHOICES,
                        selected = config.replayCleanup.maxAgeDays,
                        labelFor = { formatReplayCleanupMaxAgeLabel(it) },
                        onSelect = { days ->
                            MonitorHost.store.updateConfig {
                                it.copy(replayCleanup = it.replayCleanup.copy(maxAgeDays = days))
                            }
                        },
                        modifier = Modifier.width(144.dp).testTag("settings-replay-cleanup-max-age"),
                    )
                }

                if (config.replayCleanup.enabled && !config.replayCleanup.effective) {
                    Text(
                        "容量上限与保留天数均为『不限制』，独立回放清理暂未生效",
                        style = MaterialTheme.typography.bodySmall,
                        color = AppleColors.LabelSecondary,
                    )
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                ReplaySettingRow(
                    label = "优先保留高能精品",
                    description = "空间紧张时先删低热度自动回放，永久保护带手动书签和已进剪辑草稿的片段",
                ) {
                    DesktopSwitch(
                        checked = config.replayCleanup.preferKeepHighValue,
                        onCheckedChange = { prefer ->
                            MonitorHost.store.updateConfig {
                                it.copy(replayCleanup = it.replayCleanup.copy(preferKeepHighValue = prefer))
                            }
                        },
                        modifier = Modifier.testTag("settings-replay-cleanup-prefer-high-value"),
                    )
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                ReplaySettingRow(
                    label = "立即清理回放",
                    description = replayCleanupFeedback
                        ?: "按上方独立配额立即检查并清理旧回放，自动跳过手动书签、剪辑草稿引用和永久保留片段",
                ) {
                    DesktopSecondaryButton(
                        enabled = !isCleaningReplayNow && config.replayCleanup.effective,
                        onClick = {
                            isCleaningReplayNow = true
                            coroutineScope.launch {
                                try {
                                    val report = MonitorHost.runReplayCleanupNow()
                                    if (report.failures.isNotEmpty()) {
                                        val msg = "回放清理完成 ${report.deletedCount} 条，另有 ${report.failures.size} 项失败。请查看系统运行日志并检查文件权限。"
                                        replayCleanupFeedback = msg
                                        onError(msg)
                                    } else if (report.deletedCount > 0) {
                                        val msg = "已清理 ${report.deletedCount} 条回放，释放 ${Format.formatBytes(report.deletedBytes)}"
                                        replayCleanupFeedback = msg
                                        onSnackbar(msg)
                                    } else {
                                        val msg = if (report.plan.protectedBytes > 0L && !report.plan.reachedTarget) {
                                            "无可清理回放（其余 ${Format.formatBytes(report.plan.protectedBytes)} 受书签、草稿或永久保留保护）"
                                        } else {
                                            "当前没有超出上限的旧回放"
                                        }
                                        replayCleanupFeedback = msg
                                        onSnackbar(msg)
                                    }
                                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                    throw cancelled
                                } catch (error: Exception) {
                                    val msg = "回放清理失败：${error.message ?: "请查看系统运行日志"}"
                                    replayCleanupFeedback = msg
                                    onError(msg)
                                } finally {
                                    isCleaningReplayNow = false
                                }
                            }
                        },
                        modifier = Modifier.testTag("settings-replay-cleanup-run-now"),
                    ) {
                        if (isCleaningReplayNow) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("清理中…")
                        } else {
                            Text("立即清理回放")
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        Text(
            text = "缓存独立存放在录制目录同级的 LiveRecReplayBuffer，退出时自动清理。保存的回放会自动归档至「录播媒体库」对应主播目录下。",
            style = MaterialTheme.typography.bodySmall,
            color = AppleColors.LabelSecondary,
        )
    }
}

@Composable
private fun ReplaySettingRow(
    label: String,
    description: String,
    control: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall.merge(TabularNumberStyle),
                color = AppleColors.LabelSecondary,
            )
        }
        ProvideTextStyle(LocalTextStyle.current.merge(TabularNumberStyle), content = control)
    }
}

@Composable
private fun ReplaySurgeFineTuneSlider(
    label: String,
    readout: String,
    helper: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    sliderTag: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = AppleColors.LabelPrimary,
            )
            Text(
                text = readout,
                style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                fontWeight = FontWeight.SemiBold,
                color = AppleColors.Accent,
            )
        }
        SettingsDanmakuSlider(
            value = value,
            valueRange = valueRange,
            onValueChange = onValueChange,
            modifier = Modifier.testTag(sliderTag),
        )
        Text(
            text = helper,
            style = MaterialTheme.typography.bodySmall,
            color = AppleColors.LabelSecondary,
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ReplayHotkeyRecorder(hotkey: String) {
    val focusRequester = remember { FocusRequester() }
    val displayText = remember(hotkey) { HotkeyParser.parse(hotkey)?.displayText ?: hotkey }
    var capturing by remember { mutableStateOf(false) }
    var fieldFocused by remember { mutableStateOf(false) }
    var invalidInput by remember { mutableStateOf(false) }

    fun stopCapture() {
        capturing = false
        invalidInput = false
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("全局保存快捷键", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = AppDimens.HeightControlMedium)
                    .focusRequester(focusRequester)
                    .onFocusChanged { focus ->
                        fieldFocused = focus.isFocused
                        if (!fieldFocused) stopCapture()
                    }
                    .onPreviewKeyEvent { event ->
                        if (!capturing) return@onPreviewKeyEvent false
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent true

                        // Compose Desktop 将原始 AWT 事件包在 nativeEvent 内，需通过桥接取出。
                        val awtEvent = event.awtEventOrNull
                        val keyCode = awtEvent?.keyCode ?: event.key.nativeKeyCode
                        when (keyCode) {
                            AwtKeyEvent.VK_ESCAPE -> stopCapture()
                            AwtKeyEvent.VK_CONTROL, AwtKeyEvent.VK_ALT, AwtKeyEvent.VK_SHIFT,
                            AwtKeyEvent.VK_META, AwtKeyEvent.VK_WINDOWS, AwtKeyEvent.VK_ALT_GRAPH -> invalidInput = false
                            else -> {
                                val spec = if (awtEvent != null) {
                                    HotkeyParser.fromAwtKeyEvent(awtEvent.keyCode, awtEvent.modifiersEx)
                                } else {
                                    HotkeyParser.fromComposeKey(
                                        keyCode = keyCode,
                                        isCtrl = event.isCtrlPressed,
                                        isAlt = event.isAltPressed,
                                        isShift = event.isShiftPressed,
                                        isMeta = event.isMetaPressed,
                                    )
                                }
                                if (spec == null) {
                                    invalidInput = true
                                } else {
                                    stopCapture()
                                    MonitorHost.store.updateConfig { it.copy(replayHotkey = spec.displayText) }
                                }
                            }
                        }
                        true
                    }
                    .focusable()
                    .clip(AppDimens.RadiusControl)
                    .background(AppleColors.SurfaceElevated)
                    .border(
                        0.9.dp,
                        if (fieldFocused) AppleColors.Accent else AppleColors.HairlineBorder,
                        AppDimens.RadiusControl,
                    )
                    .padding(horizontal = 11.dp, vertical = 6.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = if (capturing) "等待按键…" else displayText,
                    style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                    color = if (capturing) AppleColors.Accent else AppleColors.LabelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            DesktopSecondaryButton(onClick = {
                invalidInput = false
                capturing = true
                focusRequester.requestFocus()
            }) {
                Text("重新录入")
            }
            DesktopSecondaryButton(onClick = {
                stopCapture()
                MonitorHost.store.updateConfig { it.copy(replayHotkey = MonitorConfig.DEFAULT_REPLAY_HOTKEY) }
            }) {
                Text("恢复默认 (${MonitorConfig.DEFAULT_REPLAY_HOTKEY})", style = LocalTextStyle.current.merge(TabularNumberStyle))
            }
        }
        if (capturing) {
            Text(
                text = if (invalidInput) "此按键不可用，请尝试 Ctrl、Alt、Shift 或 Win 加字母。按 Esc 取消"
                else "请直接按下组合键，按 Esc 取消",
                style = MaterialTheme.typography.bodySmall,
                color = if (invalidInput) AppleColors.DangerText else AppleColors.LabelSecondary,
            )
        }
    }
}

@Composable
private fun ReplayHotkeyStatusBadge(status: HotkeyStatus?) {
    val (label, tone, detail) = when (status) {
        is HotkeyStatus.Registered -> Triple("全局快捷键已生效 (${status.spec.displayText})", DesktopStatusTone.Good, null)
        is HotkeyStatus.Conflict -> Triple("全局快捷键冲突", DesktopStatusTone.Warning, status.reason)
        is HotkeyStatus.Invalid -> Triple("全局快捷键无效", DesktopStatusTone.Critical, status.reason)
        HotkeyStatus.Disabled -> Triple("已关闭全局快捷键", DesktopStatusTone.Neutral, null)
        is HotkeyStatus.Unsupported -> Triple("全局快捷键不可用", DesktopStatusTone.Neutral, status.reason)
        null -> Triple("暂未获取全局快捷键状态", DesktopStatusTone.Neutral, null)
    }
    DesktopStatusBadge(DesktopStatusModel(label = label, tone = tone, icon = tone.icon, detail = detail))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DanmakuSettingsTab(
    config: MonitorConfig,
    onUpdateConfig: ((MonitorConfig) -> MonitorConfig) -> Unit = { transform ->
        MonitorHost.store.updateConfig(transform)
    },
) {
    val safeStyle = remember(config.danmakuStyle) { config.danmakuStyle.sanitized() }
    val safeFilter = remember(config.danmakuFilter) { config.danmakuFilter.sanitized() }
    val updateStyle: (DanmakuStyleConfig) -> Unit = { next ->
        val clean = next.sanitized()
        onUpdateConfig { it.copy(danmakuStyle = clean) }
    }
    val updateFilter: (DanmakuFilterConfig) -> Unit = { next ->
        val clean = next.sanitized()
        onUpdateConfig {
            it.copy(
                danmakuFilter = clean,
                filterDuplicateDanmaku = clean.collapseDuplicates,
            )
        }
    }

    // ---- 卡片 1：弹幕录制与礼物 ----
    SettingsSection(title = "弹幕录制与礼物", icon = Icons.Default.Forum) {
        // 默认弹幕抓取
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("默认抓取并保存同期弹幕", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    "随录像保存，结束后生成 ASS 与 XML 弹幕文件",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }
            DesktopSwitch(
                checked = config.recordDanmaku,
                onCheckedChange = { v ->
                    onUpdateConfig { it.copy(recordDanmaku = v) }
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
                    Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("录制醒目留言 (SC / SuperChat)", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(
                            "抓取付费高亮置顶留言，导出 ASS 字幕时以橙珊瑚色醒目标注，并在 AI 分析中重点识别",
                            style = MaterialTheme.typography.bodySmall,
                            color = AppleColors.LabelSecondary,
                        )
                    }
                    DesktopSwitch(
                        checked = config.recordDanmakuSuperChat,
                        onCheckedChange = { v ->
                            onUpdateConfig { it.copy(recordDanmakuSuperChat = v) }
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
                    Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("录制送礼打赏信息", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(
                            "开启后记录 B 站礼物图标、连击合并、盲盒与大航海；舰长/提督/总督默认保留，不受小礼物门槛过滤",
                            style = MaterialTheme.typography.bodySmall,
                            color = AppleColors.LabelSecondary,
                        )
                    }
                    DesktopSwitch(
                        checked = config.recordDanmakuGift,
                        onCheckedChange = { v ->
                            onUpdateConfig { it.copy(recordDanmakuGift = v) }
                        },
                    )
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = config.recordDanmakuGift,
                    enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
                    exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)
                        // 最低礼物价值门槛：说明与档位分行，窄视口下也不会相互挤压。
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("最低礼物价值门槛", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                Text(
                                    "设为 0 元保留全部免费银瓜子与付费礼物；其他档位过滤低于门槛的小礼物",
                                    style = MaterialTheme.typography.bodySmall.merge(TabularNumberStyle),
                                    color = AppleColors.LabelSecondary,
                                )
                            }
                            CompositionLocalProvider(
                                androidx.compose.material3.LocalTextStyle provides
                                    MaterialTheme.typography.labelSmall.merge(TabularNumberStyle),
                            ) {
                                FlowRow(
                                    modifier = Modifier.widthIn(max = 360.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    listOf(0, 1, 5, 10, 50, 100).forEach { price ->
                                        DesktopFilterPill(
                                            selected = config.minGiftPriceRmb == price,
                                            onClick = {
                                                onUpdateConfig { it.copy(minGiftPriceRmb = price) }
                                            },
                                            label = if (price == 0) "0 元(全部)" else "≥${price} 元",
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // ---- 卡片 2：弹幕视觉样式（预览与烧录 1:1 同步） ----
    SettingsSection(title = "弹幕视觉样式（预览与烧录 1:1 同步）", icon = Icons.Default.Tune) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "播放器实时预览、剪辑工作台与硬压制导出共用同一套比例公式，720p / 1080p / 4K 观感 1:1 一致",
                style = MaterialTheme.typography.bodySmall,
                color = AppleColors.LabelSecondary,
                modifier = Modifier.weight(1f).padding(end = 12.dp),
            )
            if (safeStyle != DanmakuStyleConfig()) {
                DesktopSecondaryButton(
                    onClick = { updateStyle(DanmakuStyleConfig()) },
                    modifier = Modifier.testTag("settings-danmaku-style-reset"),
                ) {
                    Text("恢复默认样式")
                }
            }
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        // 字号大小
        val fontPct = (safeStyle.fontScale * 100f).roundToInt()
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("字号大小", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    text = "$fontPct% (${formatDanmakuScaleFactor(safeStyle.fontScale)})",
                    style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.Accent,
                )
            }
            SettingsDanmakuSlider(
                value = safeStyle.fontScale,
                valueRange = DanmakuStyleConfig.MIN_FONT_SCALE..DanmakuStyleConfig.MAX_FONT_SCALE,
                onValueChange = { raw ->
                    val stepped = ((raw * 20f).roundToInt() / 20f)
                        .coerceIn(DanmakuStyleConfig.MIN_FONT_SCALE, DanmakuStyleConfig.MAX_FONT_SCALE)
                    updateStyle(safeStyle.copy(fontScale = stepped))
                },
                modifier = Modifier.testTag("settings-danmaku-font-slider"),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DANMAKU_FONT_SCALE_PRESETS.forEach { (scale, label) ->
                    DesktopFilterPill(
                        selected = abs(safeStyle.fontScale - scale) < 0.025f,
                        onClick = { updateStyle(safeStyle.copy(fontScale = scale)) },
                        label = label,
                        modifier = Modifier.testTag("settings-danmaku-font-$label"),
                    )
                }
            }
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        // 不透明度
        val opacityPct = (safeStyle.opacity * 100f).roundToInt()
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("弹幕不透明度", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    text = "$opacityPct%",
                    style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.Accent,
                )
            }
            SettingsDanmakuSlider(
                value = safeStyle.opacity,
                valueRange = DanmakuStyleConfig.MIN_OPACITY..DanmakuStyleConfig.MAX_OPACITY,
                onValueChange = { raw ->
                    val stepped = ((raw * 20f).roundToInt() / 20f)
                        .coerceIn(DanmakuStyleConfig.MIN_OPACITY, DanmakuStyleConfig.MAX_OPACITY)
                    updateStyle(safeStyle.copy(opacity = stepped))
                },
                modifier = Modifier.testTag("settings-danmaku-opacity-slider"),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DANMAKU_OPACITY_PRESETS.forEach { (alpha, label) ->
                    DesktopFilterPill(
                        selected = abs(safeStyle.opacity - alpha) < 0.025f,
                        onClick = { updateStyle(safeStyle.copy(opacity = alpha)) },
                        label = label,
                        modifier = Modifier.testTag("settings-danmaku-opacity-$label"),
                    )
                }
            }
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        // 显示区域
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("弹幕显示区域", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    text = "当前占用画面上方 ${formatDanmakuAreaReadout(safeStyle.areaRatio)}",
                    style = MaterialTheme.typography.bodySmall.merge(TabularNumberStyle),
                    color = AppleColors.LabelSecondary,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DANMAKU_AREA_PRESETS.forEach { (ratio, label) ->
                    DesktopFilterPill(
                        selected = abs(safeStyle.areaRatio - ratio) < 0.025f,
                        onClick = { updateStyle(safeStyle.copy(areaRatio = ratio)) },
                        label = label,
                        modifier = Modifier.testTag("settings-danmaku-area-$label"),
                    )
                }
            }
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        // 滚动速度
        val travelSec = String.format(Locale.ROOT, "%.1f 秒", DanmakuLayout.travelMillisFor(safeStyle.speedFactor) / 1000.0)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("弹幕滚动速度", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    text = "${formatDanmakuScaleFactor(safeStyle.speedFactor)} · 滚屏 $travelSec",
                    style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.Accent,
                )
            }
            SettingsDanmakuSlider(
                value = safeStyle.speedFactor,
                valueRange = DanmakuStyleConfig.MIN_SPEED_FACTOR..DanmakuStyleConfig.MAX_SPEED_FACTOR,
                onValueChange = { raw ->
                    val stepped = ((raw * 20f).roundToInt() / 20f)
                        .coerceIn(DanmakuStyleConfig.MIN_SPEED_FACTOR, DanmakuStyleConfig.MAX_SPEED_FACTOR)
                    updateStyle(safeStyle.copy(speedFactor = stepped))
                },
                modifier = Modifier.testTag("settings-danmaku-speed-slider"),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DANMAKU_SPEED_PRESETS.forEach { (speed, label) ->
                    DesktopFilterPill(
                        selected = abs(safeStyle.speedFactor - speed) < 0.025f,
                        onClick = { updateStyle(safeStyle.copy(speedFactor = speed)) },
                        label = label,
                        modifier = Modifier.testTag("settings-danmaku-speed-$label"),
                    )
                }
            }
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        // 常规弹幕 & SC 开关
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("显示常规滚动弹幕", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    "同步控制播放器预览与弹幕硬压制中的普通滚动弹幕轨",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }
            DesktopSwitch(
                checked = safeStyle.showNormal,
                onCheckedChange = { updateStyle(safeStyle.copy(showNormal = it)) },
                modifier = Modifier.testTag("settings-danmaku-show-normal"),
            )
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("显示醒目留言（SC 悬浮卡）", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    "同步控制左下角分层 SC 卡片在预览与压制画面中的显示",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }
            DesktopSwitch(
                checked = safeStyle.showSuperChat,
                onCheckedChange = { updateStyle(safeStyle.copy(showSuperChat = it)) },
                modifier = Modifier.testTag("settings-danmaku-show-sc"),
            )
        }
    }

    // ---- 卡片 3：弹幕过滤与密度限流 ----
    val activeFilterCount = remember(safeFilter) { countActiveDanmakuFilters(safeFilter) }
    SettingsSection(
        title = if (activeFilterCount > 0) "弹幕过滤与密度限流（已启用 $activeFilterCount 项）" else "弹幕过滤与密度限流",
        icon = Icons.Default.FilterList,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "过滤规则实时作用于播放器画面、高能弹幕密度条、剪辑预览及硬压制导出",
                style = MaterialTheme.typography.bodySmall,
                color = AppleColors.LabelSecondary,
                modifier = Modifier.weight(1f).padding(end = 12.dp),
            )
            if (safeFilter != DanmakuFilterConfig()) {
                DesktopSecondaryButton(
                    onClick = { updateFilter(DanmakuFilterConfig()) },
                    modifier = Modifier.testTag("settings-danmaku-filter-reset"),
                ) {
                    Text("重置过滤规则")
                }
            }
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        // 允许显示类型
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("允许显示的弹幕类型", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DesktopFilterPill(
                    selected = safeFilter.allowChat,
                    onClick = { updateFilter(safeFilter.copy(allowChat = !safeFilter.allowChat)) },
                    label = "普通聊天",
                )
                DesktopFilterPill(
                    selected = safeFilter.allowGift,
                    onClick = { updateFilter(safeFilter.copy(allowGift = !safeFilter.allowGift)) },
                    label = "送礼打赏",
                )
                DesktopFilterPill(
                    selected = safeFilter.allowSuperChat,
                    onClick = { updateFilter(safeFilter.copy(allowSuperChat = !safeFilter.allowSuperChat)) },
                    label = "醒目留言 SC",
                )
                DesktopFilterPill(
                    selected = safeFilter.allowMember,
                    onClick = { updateFilter(safeFilter.copy(allowMember = !safeFilter.allowMember)) },
                    label = "舰长/会员",
                )
                DesktopFilterPill(
                    selected = safeFilter.allowOther,
                    onClick = { updateFilter(safeFilter.copy(allowOther = !safeFilter.allowOther)) },
                    label = "其他类型",
                )
            }
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        // 关键词屏蔽
        var keywordsDraft by remember { mutableStateOf(safeFilter.blockedKeywords.joinToString(", ")) }
        LaunchedEffect(safeFilter.blockedKeywords) {
            if (DanmakuFilter.parseKeywords(keywordsDraft) != safeFilter.blockedKeywords) {
                keywordsDraft = safeFilter.blockedKeywords.joinToString(", ")
            }
        }
        DesktopTextField(
            value = keywordsDraft,
            onValueChange = { raw ->
                keywordsDraft = raw
                updateFilter(safeFilter.copy(blockedKeywords = DanmakuFilter.parseKeywords(raw)))
            },
            label = "关键词屏蔽（中英文逗号或换行分隔，不区分大小写）",
            placeholder = "例如：剧透, 广告, 刷屏词",
            supportingText = if (safeFilter.blockedKeywords.isNotEmpty()) {
                "当前已启用 ${safeFilter.blockedKeywords.size} 个屏蔽关键词"
            } else null,
            singleLine = false,
            minLines = 2,
            maxLines = 4,
            fieldModifier = Modifier.testTag("settings-danmaku-keyword-input"),
            modifier = Modifier.fillMaxWidth(),
        )

        // 正则表达式屏蔽 + 实时合法性/ReDoS 提醒
        var regexDraft by remember { mutableStateOf(safeFilter.blockedRegexes.joinToString("\n")) }
        LaunchedEffect(safeFilter.blockedRegexes) {
            if (DanmakuFilter.parseRegexes(regexDraft) != safeFilter.blockedRegexes) {
                regexDraft = safeFilter.blockedRegexes.joinToString("\n")
            }
        }
        val parsedRegexes = remember(regexDraft) { DanmakuFilter.parseRegexes(regexDraft) }
        val invalidRegexes = remember(parsedRegexes) { DanmakuFilter.findInvalidRegexes(parsedRegexes) }
        DesktopTextField(
            value = regexDraft,
            onValueChange = { raw ->
                regexDraft = raw
                updateFilter(safeFilter.copy(blockedRegexes = DanmakuFilter.parseRegexes(raw)))
            },
            label = "正则表达式屏蔽（每行一条，支持 {m,n} 量词，自动拦截高危 ReDoS 正则）",
            placeholder = "例如：^打卡\\d+$\n免费领.*福利",
            isError = invalidRegexes.isNotEmpty(),
            supportingText = when {
                invalidRegexes.isNotEmpty() ->
                    "无效或存在 ReDoS 风险的正则（已安全忽略）：${invalidRegexes.joinToString("、")}"
                parsedRegexes.isNotEmpty() ->
                    "当前已生效 ${parsedRegexes.size} 条正则规则"
                else -> null
            },
            singleLine = false,
            minLines = 2,
            maxLines = 4,
            fieldModifier = Modifier.testTag("settings-danmaku-regex-input"),
            modifier = Modifier.fillMaxWidth(),
        )
        if (invalidRegexes.isNotEmpty()) {
            Text(
                text = "请修正以上 ${invalidRegexes.size} 条无效正则，其余合法规则仍正常生效。",
                style = MaterialTheme.typography.bodySmall,
                color = AppleColors.DangerText,
                modifier = Modifier.testTag("settings-danmaku-regex-error"),
            )
        }

        // 屏蔽用户 / UID
        var usersDraft by remember { mutableStateOf(safeFilter.blockedUsers.joinToString(", ")) }
        LaunchedEffect(safeFilter.blockedUsers) {
            if (DanmakuFilter.parseUsers(usersDraft) != safeFilter.blockedUsers) {
                usersDraft = safeFilter.blockedUsers.joinToString(", ")
            }
        }
        DesktopTextField(
            value = usersDraft,
            onValueChange = { raw ->
                usersDraft = raw
                updateFilter(safeFilter.copy(blockedUsers = DanmakuFilter.parseUsers(raw)))
            },
            label = "屏蔽用户 / UID（逗号或换行分隔，支持用户名、纯数字 UID 或 uid:12345）",
            placeholder = "例如：刷屏小号, 123456, uid:998877",
            supportingText = if (safeFilter.blockedUsers.isNotEmpty()) {
                "当前已屏蔽 ${safeFilter.blockedUsers.size} 个用户或 UID"
            } else null,
            singleLine = true,
            fieldModifier = Modifier.testTag("settings-danmaku-user-input"),
            modifier = Modifier.fillMaxWidth(),
        )

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        // 弹幕刷屏去重与折叠 + 时间窗（同步旧字段 filterDuplicateDanmaku）
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("弹幕刷屏去重与折叠 (xN)", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    "合并时间窗内连续重复的普通弹幕并标注 (xN)；礼物与 SC 单独保留",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }
            DesktopSwitch(
                checked = safeFilter.collapseDuplicates,
                onCheckedChange = { v ->
                    updateFilter(safeFilter.copy(collapseDuplicates = v))
                },
                modifier = Modifier.testTag("settings-danmaku-collapse-switch"),
            )
        }

        androidx.compose.animation.AnimatedVisibility(
            visible = safeFilter.collapseDuplicates,
            enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
            exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val windowSec = String.format(Locale.ROOT, "%.1f 秒", safeFilter.duplicateWindowMillis / 1000.0)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("重复弹幕合并时间窗", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(
                        text = windowSec,
                        style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                        fontWeight = FontWeight.SemiBold,
                        color = AppleColors.Accent,
                    )
                }
                SettingsDanmakuSlider(
                    value = safeFilter.duplicateWindowMillis.toFloat(),
                    valueRange = DanmakuFilterConfig.MIN_DUPLICATE_WINDOW_MILLIS.toFloat()..DanmakuFilterConfig.MAX_DUPLICATE_WINDOW_MILLIS.toFloat(),
                    onValueChange = { raw ->
                        val snapped = (((raw / 500f).roundToInt()) * 500L)
                            .coerceIn(DanmakuFilterConfig.MIN_DUPLICATE_WINDOW_MILLIS, DanmakuFilterConfig.MAX_DUPLICATE_WINDOW_MILLIS)
                        updateFilter(safeFilter.copy(duplicateWindowMillis = snapped))
                    },
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DANMAKU_DUPLICATE_WINDOW_PRESETS_MS.forEach { ms ->
                        DesktopFilterPill(
                            selected = safeFilter.duplicateWindowMillis == ms,
                            onClick = { updateFilter(safeFilter.copy(duplicateWindowMillis = ms)) },
                            label = "${ms / 1000L} 秒",
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        // 屏蔽纯表情 / 纯符号
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("屏蔽纯表情弹幕", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    "过滤仅由平台表情包、[表情] 或纯 Unicode Emoji 组成且不含正文的弹幕",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }
            DesktopSwitch(
                checked = safeFilter.filterEmoteOnly,
                onCheckedChange = { updateFilter(safeFilter.copy(filterEmoteOnly = it)) },
                modifier = Modifier.testTag("settings-danmaku-emote-only"),
            )
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("屏蔽纯符号弹幕", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    "过滤 ???、...、！！！ 等纯标点空白刷屏；保留 666、www、哈哈 等含字母数字或汉字的弹幕",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }
            DesktopSwitch(
                checked = safeFilter.filterSymbolOnly,
                onCheckedChange = { updateFilter(safeFilter.copy(filterSymbolOnly = it)) },
                modifier = Modifier.testTag("settings-danmaku-symbol-only"),
            )
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        // 字数范围限制
        var minLenDraft by remember { mutableStateOf(if (safeFilter.minTextLength > 0) safeFilter.minTextLength.toString() else "") }
        var maxLenDraft by remember { mutableStateOf(if (safeFilter.maxTextLength > 0) safeFilter.maxTextLength.toString() else "") }
        LaunchedEffect(safeFilter.minTextLength) {
            val parsed = minLenDraft.toIntOrNull() ?: 0
            if (parsed != safeFilter.minTextLength) {
                minLenDraft = if (safeFilter.minTextLength > 0) safeFilter.minTextLength.toString() else ""
            }
        }
        LaunchedEffect(safeFilter.maxTextLength) {
            val parsed = maxLenDraft.toIntOrNull() ?: 0
            if (parsed != safeFilter.maxTextLength) {
                maxLenDraft = if (safeFilter.maxTextLength > 0) safeFilter.maxTextLength.toString() else ""
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("字数范围限制（0 或留空表示不限）", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DesktopTextField(
                    value = minLenDraft,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }.take(3)
                        minLenDraft = digits
                        val v = digits.toIntOrNull()?.coerceIn(0, DanmakuFilterConfig.MAX_TEXT_LENGTH_LIMIT) ?: 0
                        updateFilter(safeFilter.copy(minTextLength = v))
                    },
                    label = "最小字数",
                    placeholder = "不限 (0)",
                    textStyle = TabularNumberStyle,
                    fieldModifier = Modifier.testTag("settings-danmaku-min-len"),
                    modifier = Modifier.weight(1f),
                )
                DesktopTextField(
                    value = maxLenDraft,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }.take(3)
                        maxLenDraft = digits
                        val v = digits.toIntOrNull()?.coerceIn(0, DanmakuFilterConfig.MAX_TEXT_LENGTH_LIMIT) ?: 0
                        updateFilter(safeFilter.copy(maxTextLength = v))
                    },
                    label = "最大字数",
                    placeholder = "不限 (0)",
                    textStyle = TabularNumberStyle,
                    fieldModifier = Modifier.testTag("settings-danmaku-max-len"),
                    modifier = Modifier.weight(1f),
                )
            }
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        // 每秒弹幕密度上限（SC 豁免）
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("每秒弹幕密度上限", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "限制高能时刻每秒普通弹幕最大条数以防画面被遮满；醒目留言（SC）豁免限流",
                        style = MaterialTheme.typography.bodySmall,
                        color = AppleColors.LabelSecondary,
                    )
                }
                Text(
                    text = if (safeFilter.maxPerSecond <= 0) "不限" else "${safeFilter.maxPerSecond} 条/秒",
                    style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.Accent,
                )
            }
            SettingsDanmakuSlider(
                value = safeFilter.maxPerSecond.coerceAtMost(100).toFloat(),
                valueRange = 0f..100f,
                onValueChange = { raw ->
                    updateFilter(safeFilter.copy(maxPerSecond = raw.roundToInt().coerceIn(0, 100)))
                },
                modifier = Modifier.testTag("settings-danmaku-rate-slider"),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DANMAKU_MAX_PER_SECOND_PRESETS.forEach { limit ->
                    val label = if (limit == 0) "不限" else "${limit}条/秒"
                    DesktopFilterPill(
                        selected = safeFilter.maxPerSecond == limit,
                        onClick = { updateFilter(safeFilter.copy(maxPerSecond = limit)) },
                        label = label,
                        modifier = Modifier.testTag("settings-danmaku-rate-$limit"),
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsDanmakuSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    Slider(
        value = value.coerceIn(valueRange.start, valueRange.endInclusive),
        onValueChange = onValueChange,
        valueRange = valueRange,
        colors = SliderDefaults.colors(
            thumbColor = AppleColors.Accent,
            activeTrackColor = AppleColors.Accent,
            inactiveTrackColor = AppleColors.SurfaceElevated,
        ),
        modifier = modifier
            .fillMaxWidth()
            .height(30.dp),
    )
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
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("录制文件存储根目录", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    text = config.recordingRootPath,
                    style = MaterialTheme.typography.bodySmall.merge(TabularNumberStyle),
                    color = AppleColors.Accent,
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
                    Text("更改目录")
                }

                DesktopSecondaryButton(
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
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("自动清理防爆盘机制", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    "超出设定占用空间或保存时间上限时，自动从最旧的历史录播开始清理",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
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
                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "录像最大占用空间上限",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f).padding(end = 16.dp),
                    )
                    DesktopDropdown(
                        options = CleanupPolicy.SIZE_CHOICES,
                        selected = config.cleanup.maxTotalBytes,
                        labelFor = { bytes -> if (bytes == 0L) "不限制" else Format.formatBytes(bytes) },
                        onSelect = { bytes ->
                            MonitorHost.store.updateConfig { it.copy(cleanup = it.cleanup.copy(maxTotalBytes = bytes)) }
                        },
                        modifier = Modifier.width(144.dp),
                    )
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "录像最长保留天数",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f).padding(end = 16.dp),
                    )
                    DesktopDropdown(
                        options = CleanupPolicy.AGE_CHOICES,
                        selected = config.cleanup.maxAgeDays,
                        labelFor = { days -> if (days <= 0) "不限制" else "$days 天" },
                        onSelect = { days ->
                            MonitorHost.store.updateConfig { it.copy(cleanup = it.cleanup.copy(maxAgeDays = days)) }
                        },
                        modifier = Modifier.width(144.dp),
                    )
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("立即执行清理", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(
                            if (config.replayCleanup.effective) {
                                "仅清理完整录播（即时回放由独立配额管理），自动跳过永久保留与受保护场次"
                            } else {
                                "仅清理已结束且未受「永久保留」与切片保护的过期录播"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = AppleColors.LabelSecondary,
                        )
                    }
                    DesktopSecondaryButton(
                        enabled = !isCleaningNow && config.cleanup.effective,
                        onClick = {
                            isCleaningNow = true
                            coroutineScope.launch {
                                try {
                                    val report = MonitorHost.runRecordingCleanupNow()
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
                            Text("清理中…")
                        } else {
                            Text("立即清理")
                        }
                    }
                }
            }
        }
    }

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
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("FFmpeg 可执行文件路径", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    text = "当前实际解析：$resolved",
                    style = MaterialTheme.typography.bodySmall.merge(TabularNumberStyle),
                    color = AppleColors.LabelSecondary,
                )
            }

            DesktopPrimaryButton(
                onClick = onProbeGpu,
                enabled = !probingGpu,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
            ) {
                if (probingGpu) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("探测中…")
                } else {
                    Icon(imageVector = Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("探测 GPU 编码器")
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            DesktopTextField(
                value = ffmpegDraft,
                onValueChange = { ffmpegDraft = it },
                label = "自定义 ffmpeg.exe 路径（留空或填 ffmpeg 自动探测）",
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            DesktopSecondaryButton(
                enabled = ffmpegDraft.trim() != config.ffmpegPath,
                modifier = Modifier.padding(bottom = 2.dp),
                onClick = {
                    val trimmed = ffmpegDraft.trim()
                    MonitorHost.store.updateConfig { it.copy(ffmpegPath = trimmed) }
                    onSnackbar("已更新 FFmpeg 路径配置")
                },
            ) {
                Text("应用")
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
                Text("浏览")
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
                Text("默认")
            }
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("视频导出与弹幕压制硬件加速", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    "控制成片导出与弹幕硬压制使用的编码后端；硬件失败时自动回退 CPU",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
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
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("录播结束自动转封装 MP4", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    "单场直播结束后自动调用 FFmpeg 将全部 FLV 分段无损拼接为单个 MP4 文件",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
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
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("转封装完成后删除原始 FLV 分段", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    "节省硬盘空间；若转封装失败则源文件将被保留不会误删",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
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
    var pendingImport by remember { mutableStateOf<Pair<ImportedConfig, MergeOutcome>?>(null) }

    SettingsSection(title = "直播平台登录与凭据管理", icon = Icons.Default.VpnKey) {
        // Bilibili
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("哔哩哔哩 (Bilibili)", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    val masked = Credentials.maskedFor(PlatformId.BILIBILI)
                    if (masked != null) {
                        Text("已配置 ($masked)", style = MaterialTheme.typography.bodySmall, color = AppleColors.Accent)
                    } else {
                        Text("未登录 (默认仅能录制常规画质)", style = MaterialTheme.typography.bodySmall, color = AppleColors.LabelSecondary)
                    }
                }
                Text(
                    "登录后解锁原画 4K/1080P60 高码率直播流解析及大会员专属画质",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DesktopPrimaryButton(
                    onClick = { onShowBilibiliQr() },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                ) {
                    Icon(imageVector = Icons.Default.QrCode, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("扫码登录")
                }

                if (Credentials.has(PlatformId.BILIBILI)) {
                    DesktopSecondaryButton(
                        danger = true,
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
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("抖音 (Douyin)", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    val masked = Credentials.maskedFor(PlatformId.DOUYIN)
                    if (masked != null) {
                        Text("已配置 ($masked)", style = MaterialTheme.typography.bodySmall, color = AppleColors.Accent)
                    } else {
                        Text("免登录可用", style = MaterialTheme.typography.bodySmall, color = AppleColors.LabelSecondary)
                    }
                }
                Text(
                    "抖音通常支持内置免登录直接拉流；如遇特定直播间要求登录可配置 Cookie",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DesktopSecondaryButton(onClick = { onShowManualCookie(PlatformId.DOUYIN) }) {
                    Text("设置 Cookie")
                }

                if (Credentials.has(PlatformId.DOUYIN)) {
                    DesktopSecondaryButton(
                        danger = true,
                        onClick = { Credentials.clear(PlatformId.DOUYIN) },
                    ) {
                        Text("清除")
                    }
                }
            }
        }
    }

    SettingsSection(title = "移动端与跨设备数据互通 (备份与同步)", icon = Icons.Default.SwapHoriz) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("双端主播与监控配置互通", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    "与西瓜录制手机版使用同一配置格式。支持导出或导入 JSON 配置，去重合并房间列表",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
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
                    Icon(imageVector = Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("导出配置 (JSON)")
                }

                // 导入配置
                DesktopPrimaryButton(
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
                                        pendingImport = imported to outcome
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
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                ) {
                    Icon(imageVector = Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("从文件导入")
                }
            }
        }
    }

    pendingImport?.let { (imported, preview) ->
        ConfigImportConfirmDialog(
            imported = imported,
            preview = preview,
            onConfirm = {
                val mergedOutcome = ConfigTransfer.merge(MonitorHost.streamers.value, imported.streamers)
                MonitorHost.store.updateStreamers { mergedOutcome.streamers }
                if (imported.config != null) {
                    MonitorHost.store.updateConfig { local ->
                        ConfigTransfer.applyImportedConfig(local, imported)
                    }
                }
                pendingImport = null
                onSnackbar("导入成功！新增 ${mergedOutcome.added} 位主播，跳过 ${mergedOutcome.duplicates} 位已存在主播")
            },
            onDismiss = { pendingImport = null },
        )
    }
}

@Composable
internal fun ConfigImportConfirmDialog(
    imported: ImportedConfig,
    preview: MergeOutcome,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    DesktopConfirmDialog(
        onDismissRequest = onDismiss,
        title = "确认导入配置？",
        confirmText = "确认导入",
        dismissText = "取消",
        onConfirm = onConfirm,
    ) {
        Text(
            text = buildString {
                append("将新增 ${preview.added} 位主播，跳过 ${preview.duplicates} 位已存在主播")
                if (preview.localCount > 0) append("（本机现有 ${preview.localCount} 位主播保留）")
                append("。")
            },
            style = MaterialTheme.typography.bodyMedium,
            color = AppleColors.LabelPrimary,
        )
        if (imported.unreadableCount > 0) {
            Text(
                text = "注意：文件中有 ${imported.unreadableCount} 位主播属于当前桌面端暂不支持的平台或格式有误，将被自动跳过。",
                style = MaterialTheme.typography.bodySmall,
                color = AppleColors.WarningText,
            )
        }
        Text(
            text = "安全保护：本机录制/FFmpeg/翻译软件路径、登录凭据，以及「自动清理 / 转封装后删原文件」开关会保持本机原设置不变。",
            style = MaterialTheme.typography.bodySmall,
            color = AppleColors.LabelSecondary,
        )
    }
}

@Composable
private fun GeneralSettingsTab(
    config: MonitorConfig,
    onOpenUsage: () -> Unit,
    isCheckingUpdate: Boolean,
    onCheckUpdate: () -> Unit,
    onSnackbar: (String) -> Unit,
) {
    SettingsSection(title = "界面外观与主题风格", icon = Icons.Default.Palette) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("主题风格模式", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    if (config.themeMode != "light") "当前为深色模式"
                    else "当前为浅色模式",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }

            val themeController = LocalThemeTransitionController.current
            var segBoundsInRoot by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
            val themeOptions = remember { listOf("dark", "light") }
            DesktopSegmentedControl(
                options = themeOptions,
                selected = if (config.themeMode == "light") "light" else "dark",
                labelFor = { if (it == "dark") "深色" else "浅色" },
                iconFor = { if (it == "dark") Icons.Default.DarkMode else Icons.Default.LightMode },
                onSelect = { mode ->
                    val rect = segBoundsInRoot
                    val origin = rect?.let {
                        val fracX = if (mode == "dark") 0.25f else 0.75f
                        androidx.compose.ui.geometry.Offset(
                            x = it.left + it.width * fracX,
                            y = it.top + it.height * 0.5f,
                        )
                    }
                    if (themeController != null) {
                        themeController.requestThemeChange(mode, origin)
                    } else {
                        MonitorHost.store.updateConfig { it.copy(themeMode = mode) }
                    }
                },
                slotWidth = 76.dp,
                modifier = Modifier.onGloballyPositioned { coords ->
                    segBoundsInRoot = coords.boundsInRoot()
                },
            )
        }
    }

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
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("默认视频播放器程序 (EXE)", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    text = when {
                        config.customPlayerPath.isNotBlank() -> "自定义：${config.customPlayerPath}"
                        detectedPlayers.isNotEmpty() -> "自动探测到：${detectedPlayers.first().name} (${detectedPlayers.first().exeFile.absolutePath})"
                        else -> "未检测到 PotPlayer/VLC/mpv，将使用系统默认关联播放器打开"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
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
                        Text("使用已探测")
                    }
                }

                DesktopPrimaryButton(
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
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                ) {
                    Icon(imageVector = Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("浏览选择")
                }

                if (config.customPlayerPath.isNotBlank()) {
                    DesktopSecondaryButton(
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
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("播放录播时自动挂载 ASS 弹幕字幕", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    "启动 PotPlayer/VLC/mpv 时通过命令行注入同目录下的弹幕字幕文件，实现即时同屏弹幕回放",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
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

    SettingsSection(title = "桌面系统托盘与常驻行为", icon = Icons.Default.DesktopWindows) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("关闭主窗口时最小化至 Windows 系统托盘", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text("程序在后台持续挂机检测开播，双击托盘图标或右键菜单可唤醒主窗口", style = MaterialTheme.typography.bodySmall, color = AppleColors.LabelSecondary)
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
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("主播开播时发送系统气泡桌面通知", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text("后台检测到主播开播并自动开录时，通过 Windows 托盘弹出通知提醒", style = MaterialTheme.typography.bodySmall, color = AppleColors.LabelSecondary)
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
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("录制期间阻止系统睡眠", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    "有活跃录制时告诉 Windows 不要进入睡眠。屏幕仍可正常息屏，不影响录制",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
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

    SettingsSection(title = "关于与版本更新", icon = Icons.Default.Info) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("当前版本 ${AppVersion.NAME}", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    "检查云端是否有新版本发布",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DesktopSecondaryButton(onClick = onOpenUsage) {
                    Text("使用方法")
                }
                DesktopSecondaryButton(
                    enabled = !isCheckingUpdate,
                    onClick = onCheckUpdate,
                ) {
                    Text(if (isCheckingUpdate) "正在检查…" else "检查新版本")
                }
            }
        }
    }

    SystemLogSettingsSection(onSnackbar = onSnackbar)
}

@Composable
private fun SystemLogSettingsSection(onSnackbar: (String) -> Unit) {
    val logLines by AppLog.lines.collectAsState()
    val logListState = rememberLazyListState()

    LaunchedEffect(logLines.size) {
        if (logLines.isNotEmpty()) {
            logListState.animateScrollToItem(logLines.size - 1)
        }
    }

    SettingsSection(title = "系统运行日志", icon = Icons.Default.Terminal) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "记录各平台流地址解析、关键帧切段落盘及错误捕获",
                style = MaterialTheme.typography.bodySmall,
                color = AppleColors.LabelSecondary,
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
                    Text("复制日志")
                }
                DesktopSecondaryButton(
                    danger = true,
                    onClick = { AppLog.clear() },
                ) {
                    Text("清空")
                }
            }
        }

        SystemLogViewport(logLines, logListState)
    }
}

@Composable
internal fun SystemLogViewport(logLines: List<String>, logListState: LazyListState) {
    val isDark = AppleColors.isDark
    val logBg = if (isDark) Color(0xFF14161D) else AppleColors.SurfaceElevated.copy(alpha = 0.65f)
    val logStyle = LocalTextStyle.current.merge(TabularNumberStyle)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(240.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(logBg)
            .border(0.8.dp, AppleColors.HairlineBorder, RoundedCornerShape(10.dp))
            .padding(10.dp),
    ) {
        LazyColumn(
            state = logListState,
            modifier = Modifier
                .fillMaxSize()
                .desktopSmoothWheelScroll(logListState)
                .padding(end = 10.dp),
        ) {
            items(logLines) { line ->
                Text(
                    text = line,
                    style = logStyle,
                    fontSize = 11.sp,
                    color = when {
                        line.contains(" ERROR ") || line.contains(" 失败") -> AppleColors.DangerText
                        line.contains(" WARN ") -> AppleColors.WarningText
                        line.contains("开新分段") || line.contains("分段收尾") -> AppleColors.SuccessText
                        else -> AppleColors.LabelSecondary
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
    icon: ImageVector,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .appleCardSurface(AppDimens.RadiusCard)
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(AppleColors.AccentSoft)
                    .border(0.6.dp, AppleColors.Accent.copy(alpha = 0.24f), RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = AppleColors.Accent, modifier = Modifier.size(15.dp))
            }
            Text(
                text = title,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppleColors.LabelPrimary,
            )
        }
        HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.65f), thickness = 0.7.dp)
        content()
    }
}
