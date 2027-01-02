package com.liverec.desktop.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AppVersion
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.core.FileNamingTemplate
import com.liverec.desktop.core.RemoteUpdateInfo
import com.liverec.desktop.core.UpdateChecker
import com.liverec.desktop.core.UpdateCheckResult
import com.liverec.desktop.core.WindowsAutoStart
import com.liverec.desktop.data.*
import com.liverec.desktop.danmaku.DanmakuChatLayout
import com.liverec.desktop.danmaku.DanmakuFilter
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.danmaku.EmoteImages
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
import com.liverec.desktop.ui.components.DesktopDurationPicker
import com.liverec.desktop.ui.components.DesktopFilterPill
import com.liverec.desktop.ui.components.DesktopModalDialog
import com.liverec.desktop.ui.components.DesktopPrimaryButton
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.DesktopSegmentedControl
import com.liverec.desktop.ui.components.DesktopSwitch
import com.liverec.desktop.ui.components.DesktopTextField
import com.liverec.desktop.ui.components.DesktopTopBar
import com.liverec.desktop.ui.components.DockItemWrapper
import com.liverec.desktop.ui.components.DockPreset
import com.liverec.desktop.ui.components.DockScope
import com.liverec.desktop.ui.components.DurationUnit
import com.liverec.desktop.ui.components.EditableNumericReadout
import com.liverec.desktop.ui.components.LocalIsWindowResizing
import com.liverec.desktop.ui.components.LocalThemeTransitionController
import com.liverec.desktop.ui.components.ReplaySurgeParamsEditor
import com.liverec.desktop.ui.components.UpdateDialog
import com.liverec.desktop.ui.components.appleCardSurface
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.ui.components.desktopSmoothWheelScroll
import com.liverec.desktop.ui.components.dockPointerTrack
import com.liverec.desktop.ui.components.drawDockHoverPill
import kotlinx.coroutines.launch
import com.liverec.desktop.data.*
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.postprocess.GpuEncoder
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.replay.ReplayRamPool
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.components.PlatformAccountsSection
import com.liverec.desktop.ui.guide.GuideAnchorId
import com.liverec.desktop.ui.guide.GuideHubDialog
import com.liverec.desktop.ui.guide.GuideHubSection
import com.liverec.desktop.ui.guide.GuideStartSource
import com.liverec.desktop.ui.guide.GuideTourId
import com.liverec.desktop.ui.guide.InlineGuideTrigger
import com.liverec.desktop.ui.guide.LocalGuideAnchorRegistry
import com.liverec.desktop.ui.guide.guideAnchor
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.i18n.MonitorStrings
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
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
    initialTabNonce: Int = 0,
    hotkeyStatusFlow: StateFlow<HotkeyStatus>? = null,
    onUpdateConfig: (((MonitorConfig) -> MonitorConfig) -> Unit)? = null,
    completedGuideTourIds: Set<String> = emptySet(),
    onStartGuideTour: ((GuideTourId, GuideStartSource) -> Unit)? = null,
) {
    val coroutineScope = rememberCoroutineScope()
    val language = LocalAppLanguage.current
    val config by (configFlow ?: MonitorHost.config).collectAsState()
    val credentialRevision by Credentials.revision.collectAsState()

    var selectedTab by remember { mutableStateOf(initialTab) }
    var pendingScrollToReplayCleanup by remember { mutableStateOf(false) }
    LaunchedEffect(initialTab, initialTabNonce) {
        pendingScrollToReplayCleanup = false
        selectedTab = initialTab
    }

    var showReplayGuideDialog by remember { mutableStateOf(false) }
    var showGuideHubDialog by remember { mutableStateOf(false) }
    val guideRegistry = LocalGuideAnchorRegistry.current

    var detectedEncoder by remember { mutableStateOf<GpuEncoder?>(null) }
    var probingGpu by remember { mutableStateOf(false) }

    var snackbarMessage by remember { mutableStateOf<String?>(null) }
    var failureMessage by remember { mutableStateOf<FeedbackMessage?>(null) }
    val showFailure = remember {
        { text: String ->
            snackbarMessage = null
            failureMessage = FeedbackMessage(DesktopFeedbackTone.Error, text, persistent = true)
        }
    }

    val updateChecker = remember { UpdateChecker() }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var manualUpdateInfo by remember { mutableStateOf<RemoteUpdateInfo?>(null) }

    val rightScrollState = rememberScrollState()
    LaunchedEffect(selectedTab) {
        if (!(selectedTab == SettingsTab.STORAGE && pendingScrollToReplayCleanup) && guideRegistry?.scrollRequest == null) {
            rightScrollState.scrollTo(0)
        }
        if (selectedTab != SettingsTab.STORAGE && pendingScrollToReplayCleanup) {
            pendingScrollToReplayCleanup = false
        }
    }

    val latestConfig by rememberUpdatedState(config)
    val latestLanguage by rememberUpdatedState(language)
    val onSelectTab = remember(initialTab) {
        { tab: SettingsTab ->
            pendingScrollToReplayCleanup = false
            selectedTab = tab
        }
    }
    val onDismissFailure = remember { { failureMessage = null } }
    val onOpenReplayGuide = remember { { showReplayGuideDialog = true } }
    val onOpenGuideHub = remember { { showGuideHubDialog = true } }
    val onOpenStorageTabForReplayCleanup = remember(initialTab) {
        {
            pendingScrollToReplayCleanup = true
            selectedTab = SettingsTab.STORAGE
        }
    }
    val onSnackbar = remember {
        { message: String ->
            failureMessage = null
            snackbarMessage = message
        }
    }
    val onSubtitleRouteChange = remember(coroutineScope, rightScrollState) {
        { _: com.liverec.desktop.ui.components.SubtitleSettingsRoute ->
            coroutineScope.launch { rightScrollState.scrollTo(0) }
            Unit
        }
    }
    val onConsumedScrollToReplayCleanup = remember { { pendingScrollToReplayCleanup = false } }
    val onProbeGpu = remember(coroutineScope) {
        {
            coroutineScope.launch {
                val lang = latestLanguage
                val ffmpegConfigPath = latestConfig.ffmpegPath
                probingGpu = true
                try {
                    val enc = withContext(Dispatchers.IO) {
                        FFmpegEngine.detectEncoder(FFmpegEngine.resolveFfmpegPath(ffmpegConfigPath))
                    }
                    detectedEncoder = enc
                    failureMessage = null
                    snackbarMessage = I18nCatalog.format(lang, "检测完成：{0} ({1})", enc.displayName, enc.codecName)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    showFailure(
                        I18nCatalog.format(
                            lang,
                            "硬件检测失败：{0}",
                            error.message ?: I18nCatalog.tr(lang, "请检查 FFmpeg 路径后重试"),
                        ),
                    )
                } finally {
                    probingGpu = false
                }
            }
            Unit
        }
    }
    val onCheckUpdate = remember(coroutineScope, updateChecker) {
        {
            coroutineScope.launch {
                val lang = latestLanguage
                isCheckingUpdate = true
                try {
                    val result = withContext(Dispatchers.IO) {
                        updateChecker.checkForUpdate(currentVersionCode = AppVersion.CODE)
                    }
                    when (result) {
                        is UpdateCheckResult.HasUpdate -> manualUpdateInfo = result.info
                        is UpdateCheckResult.AlreadyLatest -> {
                            failureMessage = null
                            snackbarMessage = I18nCatalog.format(lang, "当前已是最新版本 ({0})", AppVersion.NAME)
                        }
                        is UpdateCheckResult.Failed -> showFailure(
                            I18nCatalog.format(lang, "检查更新失败：{0}。请稍后重试。", result.reason),
                        )
                    }
                } finally {
                    isCheckingUpdate = false
                }
            }
            Unit
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AppleColors.WindowBackground),
    ) {
        // 离散断点跳过边界：窗口在同一宽窄分桶内连续拉伸时仅计算 compactSettings，完整跳过设置正文与各表单重组。
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val compactSettings = maxWidth < 680.dp
            SettingsScreenBody(
                compactSettings = compactSettings,
                selectedTab = selectedTab,
                config = config,
                credentialRevision = credentialRevision,
                streamersFlow = streamersFlow,
                hotkeyStatusFlow = hotkeyStatusFlow,
                onUpdateConfig = onUpdateConfig,
                onOpenUsage = onOpenUsage,
                detectedEncoder = detectedEncoder,
                probingGpu = probingGpu,
                isCheckingUpdate = isCheckingUpdate,
                failureMessage = failureMessage,
                rightScrollState = rightScrollState,
                pendingScrollToReplayCleanup = pendingScrollToReplayCleanup,
                onSelectTab = onSelectTab,
                onDismissFailure = onDismissFailure,
                onOpenReplayGuide = onOpenReplayGuide,
                onOpenGuideHub = onOpenGuideHub,
                completedGuideTourIds = completedGuideTourIds,
                onStartGuideTour = onStartGuideTour,
                onOpenStorageTabForReplayCleanup = onOpenStorageTabForReplayCleanup,
                onProbeGpu = onProbeGpu,
                onSnackbar = onSnackbar,
                onError = showFailure,
                onConsumedScrollToReplayCleanup = onConsumedScrollToReplayCleanup,
                onCancelScrollToReplayCleanup = { pendingScrollToReplayCleanup = false },
                onSubtitleRouteChange = onSubtitleRouteChange,
                onCheckUpdate = onCheckUpdate,
            )
        }

    if (showReplayGuideDialog) {
        InstantReplayGuideDialog(
            onDismiss = { showReplayGuideDialog = false },
            onOpenFullUsage = {
                showReplayGuideDialog = false
                onOpenUsage()
            },
        )
    }

    if (showGuideHubDialog) {
        GuideHubDialog(
            completedTourIds = completedGuideTourIds,
            onStartTour = { tourId, source ->
                showGuideHubDialog = false
                onStartGuideTour?.invoke(tourId, source)
            },
            onOpenUsage = {
                showGuideHubDialog = false
                onOpenUsage()
            },
            onDismiss = { showGuideHubDialog = false },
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
private fun SettingsScreenBody(
    compactSettings: Boolean,
    selectedTab: SettingsTab,
    config: MonitorConfig,
    credentialRevision: Int,
    streamersFlow: StateFlow<List<Streamer>>?,
    hotkeyStatusFlow: StateFlow<HotkeyStatus>?,
    onUpdateConfig: (((MonitorConfig) -> MonitorConfig) -> Unit)?,
    onOpenUsage: () -> Unit,
    detectedEncoder: GpuEncoder?,
    probingGpu: Boolean,
    isCheckingUpdate: Boolean,
    failureMessage: FeedbackMessage?,
    rightScrollState: ScrollState,
    pendingScrollToReplayCleanup: Boolean,
    onSelectTab: (SettingsTab) -> Unit,
    onDismissFailure: () -> Unit,
    onOpenReplayGuide: () -> Unit,
    onOpenGuideHub: () -> Unit,
    completedGuideTourIds: Set<String>,
    onStartGuideTour: ((GuideTourId, GuideStartSource) -> Unit)?,
    onOpenStorageTabForReplayCleanup: () -> Unit,
    onProbeGpu: () -> Unit,
    onSnackbar: (String) -> Unit,
    onError: (String) -> Unit,
    onConsumedScrollToReplayCleanup: () -> Unit,
    onCancelScrollToReplayCleanup: () -> Unit,
    onSubtitleRouteChange: (com.liverec.desktop.ui.components.SubtitleSettingsRoute) -> Unit,
    onCheckUpdate: () -> Unit,
) {
    val scrollBarPadding = if (compactSettings) 20.dp else 28.dp
    val activeTab = selectedTab
    val tabDescription = when (activeTab) {
        SettingsTab.RECORDING -> tr("录制调度、分段、并发与即时回放")
        SettingsTab.DANMAKU -> tr("弹幕录制、样式比例（预览与烧录 1:1）及智能过滤规则")
        SettingsTab.SUBTITLE -> tr("内置离线 / 在线语音识别与翻译，支持一键卸载释放存储与内存")
        SettingsTab.AI -> tr("AI 爆点分析 · 敬请期待")
        SettingsTab.STORAGE -> tr("管理视频与弹幕存储路径、自动防爆盘清理与 GPU 硬件加速")
        SettingsTab.PLATFORMS -> tr("管理直播平台登录凭据与跨端数据备份同步")
        SettingsTab.GENERAL -> tr("播放器联动、桌面系统托盘行为、界面主题与实时运行日志")
    }

    val guideRegistry = LocalGuideAnchorRegistry.current
    val allowMotion = com.liverec.desktop.ui.components.rememberRecordingPulseAllowed()
    var viewportTopInRoot by remember { mutableStateOf(0f) }
    val scrollReq = guideRegistry?.scrollRequest
    val density = androidx.compose.ui.platform.LocalDensity.current
    LaunchedEffect(scrollReq, activeTab, allowMotion) {
        val registry = guideRegistry ?: return@LaunchedEffect
        val activeReq = scrollReq ?: return@LaunchedEffect
        if (pendingScrollToReplayCleanup) {
            onCancelScrollToReplayCleanup()
        }
        val reqAnchor = activeReq.anchorId
        val matchesTab = when (reqAnchor) {
            GuideAnchorId.SETTINGS_SECTION_RECORDING_CORE,
            GuideAnchorId.SETTINGS_RECORDING_POLL_ROW,
            GuideAnchorId.SETTINGS_RECORDING_SEGMENT_ROW,
            GuideAnchorId.SETTINGS_RECORDING_CONCURRENCY_ROW,
            GuideAnchorId.SETTINGS_SECTION_REPLAY,
            GuideAnchorId.SETTINGS_REPLAY_BUFFER_CARD,
            GuideAnchorId.SETTINGS_REPLAY_HOTKEY_CARD,
            GuideAnchorId.SETTINGS_REPLAY_SURGE_CARD,
            GuideAnchorId.SETTINGS_REPLAY_ADVANCED_TOGGLE -> activeTab == SettingsTab.RECORDING
            GuideAnchorId.SETTINGS_SECTION_DANMAKU_CORE,
            GuideAnchorId.SETTINGS_DANMAKU_MODE_SWITCH,
            GuideAnchorId.SETTINGS_DANMAKU_PREVIEW_STAGE,
            GuideAnchorId.SETTINGS_SECTION_DANMAKU_STYLE,
            GuideAnchorId.SETTINGS_SECTION_DANMAKU_FILTER -> activeTab == SettingsTab.DANMAKU
            GuideAnchorId.SETTINGS_SECTION_SUBTITLE_MAIN,
            GuideAnchorId.SETTINGS_SUBTITLE_QUICK_GUIDE,
            GuideAnchorId.SETTINGS_SUBTITLE_CORE_ENGINE,
            GuideAnchorId.SETTINGS_SUBTITLE_RUNTIME_STORAGE,
            GuideAnchorId.SETTINGS_SUBTITLE_UNINSTALL_ACTIONS,
            GuideAnchorId.SETTINGS_SUBTITLE_GENERATION_PRIVACY,
            GuideAnchorId.SETTINGS_SUBTITLE_EXPORT -> activeTab == SettingsTab.SUBTITLE
            GuideAnchorId.SETTINGS_SECTION_STORAGE_CLEANUP,
            GuideAnchorId.SETTINGS_SECTION_FILE_NAMING,
            GuideAnchorId.SETTINGS_SECTION_REPLAY_CLEANUP,
            GuideAnchorId.SETTINGS_SECTION_FFMPEG_GPU,
            GuideAnchorId.SETTINGS_GPU_PROBE_BUTTON -> activeTab == SettingsTab.STORAGE
            GuideAnchorId.SETTINGS_SECTION_PLATFORM_ACCOUNTS,
            GuideAnchorId.SETTINGS_SECTION_BILIBILI_UPLOAD,
            GuideAnchorId.SETTINGS_SECTION_CONFIG_TRANSFER -> activeTab == SettingsTab.PLATFORMS
            GuideAnchorId.SETTINGS_SECTION_GENERAL_APPEARANCE,
            GuideAnchorId.SETTINGS_SECTION_GENERAL_GUIDE_HUB,
            GuideAnchorId.SETTINGS_SECTION_GENERAL_PLAYER,
            GuideAnchorId.SETTINGS_SECTION_GENERAL_TRAY,
            GuideAnchorId.SETTINGS_SECTION_GENERAL_LOG -> activeTab == SettingsTab.GENERAL
            else -> false
        }
        if (!matchesTab) return@LaunchedEffect
        try {
            withFrameNanos { }
            withFrameNanos { }
            val padTopPx = with(density) { 20.dp.toPx() }
            var bounds = registry.currentBounds(reqAnchor)
            var attempts = 0
            val maxAttempts = if (activeTab == SettingsTab.SUBTITLE) 10 else 6
            while (bounds == null && attempts < maxAttempts) {
                kotlinx.coroutines.delay(35L)
                bounds = registry.currentBounds(reqAnchor)
                attempts++
            }
            if (bounds == null &&
                activeTab == SettingsTab.SUBTITLE &&
                reqAnchor != GuideAnchorId.SETTINGS_SECTION_SUBTITLE_MAIN
            ) {
                bounds = registry.currentBounds(GuideAnchorId.SETTINGS_SECTION_SUBTITLE_MAIN)
            }
            if (bounds != null) {
                val maxScroll = rightScrollState.maxValue.takeIf { it != Int.MAX_VALUE } ?: Int.MAX_VALUE
                val desired = (rightScrollState.value + (bounds.top - viewportTopInRoot) - padTopPx)
                    .roundToInt()
                    .coerceIn(0, maxScroll)
                if (abs(desired - rightScrollState.value) > 4) {
                    if (allowMotion) {
                        rightScrollState.animateScrollTo(
                            value = desired,
                            animationSpec = tween(durationMillis = AppMotion.PageEnterMs, easing = AppMotion.EaseOutFluid),
                        )
                    } else {
                        rightScrollState.scrollTo(desired)
                    }
                }
            }
        } finally {
            registry.clearScrollRequest(activeReq.nonce)
        }
    }

    Column(Modifier.fillMaxSize()) {
        DesktopTopBar(
            title = tr("系统设置"),
            subtitle = "${tr(activeTab.title)} · $tabDescription",
            actions = {
                DesktopSecondaryButton(
                    onClick = onOpenGuideHub,
                    contentPadding = PaddingValues(horizontal = 11.dp),
                    modifier = Modifier
                        .height(30.dp)
                        .guideAnchor(GuideAnchorId.SETTINGS_TOP_GUIDE_BUTTON)
                        .testTag("settings-open-guide-hub"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Explore,
                        contentDescription = null,
                        tint = AppleColors.Accent,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(tr("功能引导"), fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
            },
        )

        // 居中单行胶囊分类条（宽度收拢至 780dp，保证整洁平铺不换行）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = scrollBarPadding, vertical = 12.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            Box(
                modifier = Modifier
                    .widthIn(max = 780.dp)
                    .fillMaxWidth()
                    .guideAnchor(GuideAnchorId.SETTINGS_CATEGORY_BAR),
            ) {
                if (compactSettings) {
                    SettingsCategoryPicker(
                        selected = selectedTab,
                        onSelect = onSelectTab,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    val trackShape = RoundedCornerShape(11.dp)
                    val pillShape = RoundedCornerShape(8.dp)
                    val isDarkSettings = AppleColors.isDark
                    val isResizingSettings = LocalIsWindowResizing.current
                    DockScope(preset = DockPreset.TabStrip) { settingsTabDock ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(trackShape)
                            .background(AppleColors.SidebarBackground)
                            .border(0.8.dp, AppleColors.HairlineBorder, trackShape)
                            .padding(4.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .dockPointerTrack(settingsTabDock),
                        ) {
                            val tabBounds = remember { mutableStateMapOf<SettingsTab, Pair<Float, Float>>() }
                            val indicatorX = remember { Animatable(0f) }
                            val indicatorW = remember { Animatable(0f) }
                            var lastSettingsTab by remember { mutableStateOf<SettingsTab?>(null) }
                            val targetBounds = tabBounds[selectedTab]
                            LaunchedEffect(selectedTab, targetBounds, isResizingSettings) {
                                val bounds = targetBounds ?: return@LaunchedEffect
                                val (tx, tw) = bounds
                                val prev = lastSettingsTab
                                lastSettingsTab = selectedTab
                                if (prev == null || prev == selectedTab || isResizingSettings || indicatorW.value <= 0.5f) {
                                    indicatorX.snapTo(tx)
                                    indicatorW.snapTo(tw)
                                } else {
                                    kotlinx.coroutines.coroutineScope {
                                        launch { indicatorX.animateTo(tx, AppMotion.NavIndicatorSpring) }
                                        launch { indicatorW.animateTo(tw, AppMotion.NavIndicatorSpring) }
                                    }
                                }
                            }
                            val cardBg = AppleColors.CardBackground
                            val accentColor = AppleColors.Accent
                            val tabGlassTop = if (isDarkSettings) Color.White.copy(alpha = 0.11f) else Color.White.copy(alpha = 0.96f)
                            val tabGlassBottom = if (isDarkSettings) Color.White.copy(alpha = 0.045f) else cardBg.copy(alpha = 0.90f)
                            val tabRimTop = if (isDarkSettings) Color.White.copy(alpha = 0.28f) else Color.White
                            val tabRimBottom = if (isDarkSettings) accentColor.copy(alpha = 0.26f) else accentColor.copy(alpha = 0.20f)
                            Spacer(
                                modifier = Modifier
                                    .matchParentSize()
                                    .drawDockHoverPill(
                                        state = settingsTabDock,
                                        cornerRadius = 8.dp,
                                        suppressedKey = selectedTab,
                                        suppressedAlphaMultiplier = 0.35f,
                                    )
                                    .drawBehind {
                                        val w = indicatorW.value
                                        if (w <= 0.5f) return@drawBehind
                                        val x = indicatorX.value
                                        val r = CornerRadius(8.dp.toPx(), 8.dp.toPx())
                                        if (!isDarkSettings) {
                                            drawRoundRect(
                                                color = Color.Black.copy(alpha = 0.06f),
                                                topLeft = Offset(x, 1.2.dp.toPx()),
                                                size = Size(w, size.height),
                                                cornerRadius = r,
                                            )
                                        }
                                        drawRoundRect(
                                            brush = androidx.compose.ui.graphics.Brush.verticalGradient(
                                                colors = listOf(tabGlassTop, tabGlassBottom),
                                            ),
                                            topLeft = Offset(x, 0f),
                                            size = Size(w, size.height),
                                            cornerRadius = r,
                                        )
                                        drawRoundRect(
                                            brush = androidx.compose.ui.graphics.Brush.linearGradient(
                                                colors = listOf(tabRimTop, tabRimBottom),
                                                start = Offset(x, 0f),
                                                end = Offset(x + w, size.height),
                                            ),
                                            topLeft = Offset(x + 0.45.dp.toPx(), 0.45.dp.toPx()),
                                            size = Size((w - 0.9.dp.toPx()).coerceAtLeast(1f), (size.height - 0.9.dp.toPx()).coerceAtLeast(1f)),
                                            cornerRadius = CornerRadius((8.dp.toPx() - 0.45.dp.toPx()).coerceAtLeast(0f), (8.dp.toPx() - 0.45.dp.toPx()).coerceAtLeast(0f)),
                                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 0.85.dp.toPx()),
                                        )
                                    },
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SettingsTab.entries.forEach { tab ->
                                    val isSelected = selectedTab == tab
                                    val interaction = remember(tab) { MutableInteractionSource() }
                                    val hovered by interaction.collectIsHoveredAsState()
                                    val ink by animateColorAsState(
                                        targetValue = when {
                                            isSelected -> AppleColors.Accent
                                            hovered -> AppleColors.LabelPrimary
                                            else -> AppleColors.LabelSecondary
                                        },
                                        animationSpec = AppMotion.quickTween(),
                                        label = "settings_pill_ink_${tab.name}",
                                    )
                                    DockItemWrapper(
                                        itemKey = tab,
                                        interactionSource = interaction,
                                        scaleCap = 1.045f,
                                        liftDpOverride = 0.dp,
                                        pressScaleOverride = 0.96f,
                                    ) { dockMod ->
                                        Box(
                                            modifier = dockMod
                                                .onPlaced { coords ->
                                                    val b = coords.positionInParent().x to coords.size.width.toFloat()
                                                    val prev = tabBounds[tab]
                                                    if (prev == null || kotlin.math.abs(prev.first - b.first) > 0.5f || kotlin.math.abs(prev.second - b.second) > 0.5f) {
                                                        tabBounds[tab] = b
                                                    }
                                                }
                                                .clip(pillShape)
                                                .hoverable(interaction)
                                                .pointerHoverIcon(PointerIcon.Hand)
                                                .clickable(
                                                    interactionSource = interaction,
                                                    indication = null,
                                                    onClick = { onSelectTab(tab) },
                                                )
                                                .padding(horizontal = 11.dp, vertical = 6.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = tr(tab.title),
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
                }
            }
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        // 居中分组内容滚动区
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .onGloballyPositioned { coords ->
                    viewportTopInRoot = coords.boundsInRoot().top
                },
        ) {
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
                        failureMessage?.let { SettingsFeedbackPanel(it, onDismissFailure) }

                        when (tab) {
                            SettingsTab.RECORDING -> {
                                RecordingSettingsTab(
                                    config = config,
                                    streamersFlow = streamersFlow,
                                    onStartRecordingGuide = onStartGuideTour?.let { start ->
                                        { start(GuideTourId.ADD_AND_MONITOR, GuideStartSource.SETTINGS_INLINE) }
                                    },
                                )
                                InstantReplaySettings(
                                    config = config,
                                    hotkeyStatusFlow = hotkeyStatusFlow,
                                    streamersFlow = streamersFlow,
                                    onOpenGuide = onOpenReplayGuide,
                                    onStartInteractiveGuide = onStartGuideTour?.let { start ->
                                        { start(GuideTourId.INSTANT_REPLAY, GuideStartSource.SETTINGS_INLINE) }
                                    },
                                    onOpenStorageTab = onOpenStorageTabForReplayCleanup,
                                    onUpdateConfig = onUpdateConfig,
                                )
                            }
                            SettingsTab.DANMAKU -> DanmakuSettingsTab(
                                config = config,
                                onStartDanmakuGuide = onStartGuideTour?.let { start ->
                                    { start(GuideTourId.DANMAKU, GuideStartSource.SETTINGS_INLINE) }
                                },
                            )
                            SettingsTab.SUBTITLE -> com.liverec.desktop.ui.components.SubtitleSettings(
                                config = config,
                                onRouteChange = onSubtitleRouteChange,
                                onStartSubtitleGuide = onStartGuideTour?.let { start ->
                                    { start(GuideTourId.SUBTITLE, GuideStartSource.SETTINGS_INLINE) }
                                },
                            )
                            SettingsTab.AI -> com.liverec.desktop.ui.components.AiModelSettings()
                            SettingsTab.STORAGE -> StorageSettingsTab(
                                config = config,
                                detectedEncoder = detectedEncoder,
                                probingGpu = probingGpu,
                                onProbeGpu = onProbeGpu,
                                onSnackbar = onSnackbar,
                                onError = onError,
                                scrollState = rightScrollState,
                                scrollToReplayCleanup = pendingScrollToReplayCleanup,
                                onConsumedScrollToReplayCleanup = onConsumedScrollToReplayCleanup,
                                onStartStorageGuide = onStartGuideTour?.let { start ->
                                    { start(GuideTourId.STORAGE_AND_GPU, GuideStartSource.SETTINGS_INLINE) }
                                },
                            )
                            SettingsTab.PLATFORMS -> PlatformsSettingsTab(
                                config = config,
                                credentialRevision = credentialRevision,
                                onSnackbar = onSnackbar,
                                onError = onError,
                                onStartPlatformsGuide = onStartGuideTour?.let { start ->
                                    { start(GuideTourId.PLATFORMS_AND_SYNC, GuideStartSource.SETTINGS_INLINE) }
                                },
                            )
                            SettingsTab.GENERAL -> GeneralSettingsTab(
                                config = config,
                                onOpenUsage = onOpenUsage,
                                isCheckingUpdate = isCheckingUpdate,
                                onCheckUpdate = onCheckUpdate,
                                onSnackbar = onSnackbar,
                                completedGuideTourIds = completedGuideTourIds,
                                onStartGuideTour = onStartGuideTour,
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

@Composable
internal fun SettingsCategoryPicker(selected: SettingsTab, onSelect: (SettingsTab) -> Unit, modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { expanded = true }, shape = AppDimens.RadiusControl) {
            Text(tr("分类：{0}", tr(selected.title)), fontSize = 13.sp, lineHeight = 19.sp)
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Default.ExpandMore, null, Modifier.size(18.dp))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            SettingsTab.entries.forEach { tab ->
                DropdownMenuItem(text = { Text(tr(tab.title)) },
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
                    if (feedback.tone == DesktopFeedbackTone.Error) tr("操作未完成") else tr("操作提示"),
                    tone,
                    feedback.tone.icon,
                ),
            )
            TextButton(onClick = onDismiss, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                Text(tr("关闭提示"), fontSize = 12.sp)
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
        label = tr("凭据 / Cookie（已遮蔽）"),
        placeholder = tr("请粘贴完整 Cookie 字符串"),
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
    onStartRecordingGuide: (() -> Unit)? = null,
) {
    val language = LocalAppLanguage.current
    val ms = LocalAppStrings.current.monitor
    val streamers by (streamersFlow ?: MonitorHost.streamers).collectAsState()
    val customSegmentCount = remember(streamers) {
        streamers.count { it.segmentMinutes != SEGMENT_INHERIT }
    }
    SettingsSection(
        title = tr("监控调度与分段策略"),
        subtitle = tr("管理房间开播轮询间隔、自动录制切片时长与并发任务上限"),
        icon = Icons.Default.Tune,
        modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_SECTION_RECORDING_CORE),
        trailing = onStartRecordingGuide?.let { start ->
            { InlineGuideTrigger(onClick = start) }
        },
    ) {
        // 轮询周期
        Row(
            modifier = Modifier.fillMaxWidth().guideAnchor(GuideAnchorId.SETTINGS_RECORDING_POLL_ROW),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tr("开播检测轮询间隔"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    tr("每个主播之间串行轮询的时间间隔，越短越快感知开播，过短可能触发风控"),
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }

            val pollChoices = remember { listOf(15, 30, 60, 120, 300, 600) }
            DesktopDurationPicker(
                selected = config.pollIntervalSeconds,
                presets = pollChoices,
                minValue = MonitorConfig.MIN_POLL_SECONDS,
                maxValue = MonitorConfig.MAX_POLL_SECONDS,
                unit = DurationUnit.SECONDS,
                step = 5,
                largeStep = 30,
                labelFor = { formatLocalizedCompactSeconds(it, ms) },
                hintFor = { sec ->
                    if (sec < 20) I18nCatalog.tr(language, "轮询间隔低于 20 秒可能增加平台限流或风控风险") else null
                },
                onSelect = { sec ->
                    MonitorHost.store.updateConfig { it.copy(pollIntervalSeconds = sec) }
                },
                modifier = Modifier.width(144.dp).testTag("settings-poll-interval-picker"),
            )
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        // 全局默认分段
        Row(
            modifier = Modifier.fillMaxWidth().guideAnchor(GuideAnchorId.SETTINGS_RECORDING_SEGMENT_ROW),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tr("全局默认分段时长"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    tr("单场直播连续录制时，仅按设定时长在关键帧切出新分段（不限单段大小）；选「不切割」则整场录为单个文件"),
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
                if (customSegmentCount > 0) {
                    Text(
                        text = tr("当前有 {0} 位主播单独设置了分段时长，全局修改不会覆盖它们", customSegmentCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = AppleColors.WarningText,
                    )
                }
            }

            DesktopDurationPicker(
                selected = config.segmentMinutes,
                presets = MonitorConfig.SEGMENT_MINUTE_CHOICES,
                minValue = MonitorConfig.MIN_SEGMENT_MINUTES,
                maxValue = MonitorConfig.MAX_SEGMENT_MINUTES,
                unit = DurationUnit.MINUTES,
                step = 5,
                largeStep = 30,
                customSeedValue = MonitorConfig.DEFAULT_SEGMENT_MINUTES,
                labelFor = { formatLocalizedSegmentMinutes(it, ms) },
                onSelect = { min ->
                    MonitorHost.store.updateConfig { it.copy(segmentMinutes = min) }
                },
                modifier = Modifier.width(144.dp).testTag("settings-segment-minutes-picker"),
            )
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        // 同时录制路数
        Row(
            modifier = Modifier.fillMaxWidth().guideAnchor(GuideAnchorId.SETTINGS_RECORDING_CONCURRENCY_ROW),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tr("同时录制路数"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    tr("超出额度时排队；无限制不设软件上限，实际受网络与磁盘能力限制"),
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }

            val recChoices = remember { (1..MonitorConfig.MAX_CONCURRENT_LIMIT).toList() + MonitorConfig.UNLIMITED_CONCURRENCY }
            DesktopDropdown(
                options = recChoices,
                selected = config.maxConcurrentRecordings,
                labelFor = {
                    if (it == MonitorConfig.UNLIMITED_CONCURRENCY) I18nCatalog.tr(language, "无限制")
                    else I18nCatalog.format(language, "{0} 路", it)
                },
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
                Text(tr("同时转换路数"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    tr("限制同时执行的转换任务；无限制会同时启动多个 FFmpeg，受 CPU、显存和磁盘能力限制"),
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }

            val convChoices = remember { (1..MonitorConfig.MAX_CONVERSION_CONCURRENT_LIMIT).toList() + MonitorConfig.UNLIMITED_CONCURRENCY }
            DesktopDropdown(
                options = convChoices,
                selected = config.maxConcurrentConversions,
                labelFor = {
                    if (it == MonitorConfig.UNLIMITED_CONCURRENCY) I18nCatalog.tr(language, "无限制")
                    else I18nCatalog.format(language, "{0} 路", it)
                },
                onSelect = { n ->
                    MonitorHost.store.updateConfig { it.copy(maxConcurrentConversions = n) }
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
                Text(tr("录制引擎模式"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    tr("轻后台模式可在退出界面后低内存挂机盯开播/录制/弹幕；若遇兼容问题可切回进程内录制"),
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }
            val backendChoices = remember {
                listOf(MonitorConfig.RECORDING_BACKEND_AUTO, MonitorConfig.RECORDING_BACKEND_IN_PROCESS)
            }
            DesktopDropdown(
                options = backendChoices,
                selected = config.recordingBackendMode,
                labelFor = { mode ->
                    if (mode == MonitorConfig.RECORDING_BACKEND_IN_PROCESS) I18nCatalog.tr(language, "进程内录制（回退）")
                    else I18nCatalog.tr(language, "轻后台挂机（推荐）")
                },
                onSelect = { mode ->
                    MonitorHost.store.updateConfig { it.copy(recordingBackendMode = mode) }
                },
                modifier = Modifier.width(184.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InstantReplaySettings(
    config: MonitorConfig,
    hotkeyStatusFlow: StateFlow<HotkeyStatus>?,
    streamersFlow: StateFlow<List<Streamer>>? = null,
    onOpenGuide: () -> Unit = {},
    onStartInteractiveGuide: (() -> Unit)? = null,
    onOpenStorageTab: () -> Unit = {},
    onUpdateConfig: (((MonitorConfig) -> MonitorConfig) -> Unit)? = null,
) {
    val language = LocalAppLanguage.current
    val ms = LocalAppStrings.current.monitor
    val applyConfig: ((MonitorConfig) -> MonitorConfig) -> Unit = onUpdateConfig ?: { transform ->
        MonitorHost.store.updateConfig(transform)
    }
    val streamers by (streamersFlow ?: MonitorHost.streamers).collectAsState()
    val forcedOnSurgeRoomCount = remember(streamers) {
        streamers.count { it.isInstantReplay && it.effectiveReplayAutoSaveOnSurge(globalEnabled = false) }
    }
    val showSharedSurgeSettings = config.replayAutoSaveOnDanmakuSurge || forcedOnSurgeRoomCount > 0
    val safeRamCeiling = remember { ReplayRamPool.detectSafeDirectMemoryCeilingBytes() }
    val hotkeyStatus = hotkeyStatusFlow?.collectAsState()?.value
        ?: if (config.replayHotkeyEnabled) null else HotkeyStatus.Disabled
    val formattedHotkey = remember(config.replayHotkey) {
        HotkeyParser.parse(config.replayHotkey)?.displayText ?: config.replayHotkey
    }
    var showReplayAdvanced by remember { mutableStateOf(false) }
    var showSurgeDefaultTune by remember { mutableStateOf(false) }
    val hotkeyShowsForwardDuration = config.replayHotkeyEnabled &&
        config.replayHotkeyAction == ReplayHotkeyAction.FORWARD_CAPTURE

    val effectiveParams = remember(
        config.replaySurgeWindowSeconds,
        config.replaySurgeMinBurstCount,
        config.replaySurgeMinMultiplier,
    ) {
        config.effectiveReplaySurgeParams()
    }
    val standardDefaults = remember { ReplaySurgeParams() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .guideAnchor(GuideAnchorId.SETTINGS_SECTION_REPLAY),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // ---- 分区 1：即时回放 · 基础缓冲 ----
        SettingsSection(
            title = tr("即时回放 · 基础缓冲"),
            subtitle = tr("像行车记录仪一样循环暂存最近画面，需要时再保存成正式视频"),
            icon = Icons.Default.Replay,
            modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_REPLAY_BUFFER_CARD),
            trailing = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onStartInteractiveGuide != null) {
                        InlineGuideTrigger(onClick = onStartInteractiveGuide)
                    }
                    ReplayGuideButton(
                        onClick = onOpenGuide,
                        modifier = Modifier.testTag("settings-replay-guide-button"),
                    )
                }
            },
        ) {
            ReplaySettingRow(
                label = tr("回溯缓存时长"),
                description = tr("后台持续保留最近几分钟画面，手动保存或前瞻抓拍都会完整带走这段前置画面（单主播可单独覆盖）"),
            ) {
                DesktopDurationPicker(
                    selected = config.replayDurationSeconds,
                    presets = MonitorConfig.REPLAY_DURATION_CHOICES,
                    minValue = MonitorConfig.MIN_REPLAY_DURATION_SECONDS,
                    maxValue = MonitorConfig.MAX_REPLAY_DURATION_SECONDS,
                    unit = DurationUnit.SECONDS,
                    step = 10,
                    largeStep = 60,
                    labelFor = { formatLocalizedReplayDuration(it, ms) },
                    onSelect = { seconds ->
                        applyConfig { it.copy(replayDurationSeconds = seconds) }
                    },
                    modifier = Modifier.width(144.dp).testTag("settings-replay-duration-picker"),
                )
            }

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            ReplaySettingRow(
                label = tr("缓冲存储方式"),
                description = when (config.replayBufferStorageMode) {
                    ReplayBufferStorageMode.DISK ->
                        tr("每约 5 秒写入临时目录循环覆盖，几乎不占内存，适合长时间多路挂机")
                    ReplayBufferStorageMode.RAM ->
                        tr("挂机全程 0 写盘，按上方回溯缓存时长保留画面；已内置自动防爆内存保护（本机安全上限约 {0}）", Format.formatBytes(safeRamCeiling))
                },
            ) {
                DesktopSegmentedControl(
                    options = ReplayBufferStorageMode.entries,
                    selected = config.replayBufferStorageMode,
                    labelFor = { I18nCatalog.tr(language, it.displayName) },
                    onSelect = { mode ->
                        applyConfig { it.copy(replayBufferStorageMode = mode) }
                    },
                    slotWidth = 132.dp,
                    modifier = Modifier.testTag("settings-replay-storage-mode"),
                )
            }

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = when (config.replayBufferStorageMode) {
                        ReplayBufferStorageMode.DISK ->
                            tr("临时缓存放在录制目录同级的 LiveRecReplayBuffer，退出即清空；已保存回放归档在「录播媒体库」。")
                        ReplayBufferStorageMode.RAM ->
                            tr("当前为纯内存零写盘模式：挂机不读写硬盘，退出即自动释放内存；仅保存回放时临时封装 MP4 并归档在「录播媒体库」。")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                    modifier = Modifier.weight(1f),
                )
                DesktopSecondaryButton(
                    onClick = onOpenStorageTab,
                    modifier = Modifier.testTag("settings-replay-goto-storage"),
                ) {
                    Text(tr("前往清理设置"))
                }
            }
        }

        // ---- 分区 2：手动抓拍与全局热键 ----
        SettingsSection(
            title = tr("手动抓拍与全局热键"),
            subtitle = tr("通过后台快捷键或右键菜单，一键回溯过去画面或前瞻续录反应"),
            icon = Icons.Default.Save,
            modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_REPLAY_HOTKEY_CARD),
        ) {
            ReplaySettingRow(
                label = tr("Windows 全局快捷键"),
                description = if (config.replayHotkeyEnabled) {
                    tr("软件不在前台时也能一键保存回放（已内置 2.5 秒防手抖）")
                } else {
                    tr("已关闭（当前按键：{0}）；开启后后台也能一键保存", formattedHotkey)
                },
            ) {
                DesktopSwitch(
                    checked = config.replayHotkeyEnabled,
                    onCheckedChange = { enabled ->
                        applyConfig { it.copy(replayHotkeyEnabled = enabled) }
                    },
                )
            }

            AnimatedVisibility(
                visible = config.replayHotkeyEnabled,
                enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
                exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
            ) {
                SettingsSubPanel {
                    ReplaySettingRow(
                        label = tr("按下热键时"),
                        description = tr("即时回溯：立刻存刚过去的回溯缓存；前瞻抓拍：存下回溯缓存并继续往后录一段反应"),
                    ) {
                        DesktopSegmentedControl(
                            options = ReplayHotkeyAction.entries,
                            selected = config.replayHotkeyAction,
                            labelFor = { I18nCatalog.tr(language, it.displayName) },
                            onSelect = { action ->
                                applyConfig { it.copy(replayHotkeyAction = action) }
                            },
                            slotWidth = 132.dp,
                            modifier = Modifier.testTag("settings-replay-hotkey-action"),
                        )
                    }

                    AnimatedVisibility(
                        visible = config.replayHotkeyAction == ReplayHotkeyAction.FORWARD_CAPTURE,
                        enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
                        exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.7.dp)
                            ManualForwardPostDurationRow(
                                config = config,
                                label = tr("前瞻抓拍往后续录"),
                                description = tr("按下热键或右键「前瞻抓拍」时，保留当前回溯缓冲后继续往后录多久"),
                                onUpdateConfig = applyConfig,
                            )
                        }
                    }

                    HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.7.dp)

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ReplayHotkeyRecorder(config.replayHotkey, onUpdateConfig = applyConfig)
                        ReplayHotkeyStatusBadge(hotkeyStatus)
                    }
                }
            }

            if (!hotkeyShowsForwardDuration) {
                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)
                ManualForwardPostDurationRow(
                    config = config,
                    label = tr("右键前瞻抓拍往后续录"),
                    description = tr("右键主播卡片点「前瞻抓拍」时，保留当前回溯缓冲后继续往后录多久"),
                    onUpdateConfig = applyConfig,
                )
            }
        }

        // ---- 分区 3：弹幕刷屏自动抓拍 ----
        SettingsSection(
            title = tr("弹幕刷屏自动抓拍"),
            subtitle = tr("弹幕突然暴涨时自动存下前后完整片段；每个直播间可在主播设置中单独调灵敏度"),
            icon = Icons.Default.LocalFireDepartment,
            modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_REPLAY_SURGE_CARD),
        ) {
            ReplaySettingRow(
                label = tr("弹幕刷屏自动抓拍"),
                description = tr("开启后人不在电脑前也能自动抓高能名场面，可随时为单个直播间单独开关"),
            ) {
                DesktopSwitch(
                    checked = config.replayAutoSaveOnDanmakuSurge,
                    onCheckedChange = { enabled ->
                        applyConfig { it.copy(replayAutoSaveOnDanmakuSurge = enabled) }
                    },
                    modifier = Modifier.testTag("settings-replay-auto-surge-switch"),
                )
            }

            AnimatedVisibility(
                visible = showSharedSurgeSettings,
                enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
                exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
            ) {
                SettingsSubPanel {
                    if (!config.replayAutoSaveOnDanmakuSurge && forcedOnSurgeRoomCount > 0) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(AppleColors.AccentSoft)
                                .border(
                                    0.7.dp,
                                    AppleColors.Accent.copy(alpha = 0.28f),
                                    RoundedCornerShape(8.dp),
                                )
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                                .testTag("settings-replay-surge-per-room-note"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = null,
                                tint = AppleColors.Accent,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = tr("全局默认已关闭，以下共享参数当前仅对 {0} 个单独开启自动抓拍的直播间生效", forcedOnSurgeRoomCount),
                                style = MaterialTheme.typography.bodySmall.merge(TabularNumberStyle),
                                color = AppleColors.LabelPrimary,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.7.dp)
                    }
                    val tuneInteraction = remember { MutableInteractionSource() }
                    val tuneHovered by tuneInteraction.collectIsHoveredAsState()
                    val tunePillBg by animateColorAsState(
                        targetValue = when {
                            showSurgeDefaultTune -> AppleColors.AccentSoft
                            tuneHovered -> AppleColors.SurfaceHover
                            else -> AppleColors.SurfaceElevated
                        },
                        animationSpec = tween(AppMotion.QuickDurationMs),
                        label = "replay_default_surge_tune_bg",
                    )
                    val tunePillBorder by animateColorAsState(
                        targetValue = if (showSurgeDefaultTune) {
                            AppleColors.Accent.copy(alpha = 0.42f)
                        } else {
                            AppleColors.HairlineBorderLight
                        },
                        animationSpec = tween(AppMotion.QuickDurationMs),
                        label = "replay_default_surge_tune_border",
                    )
                    ReplaySettingRow(
                        label = tr("全局默认触发条件"),
                        description = tr("{0} · 未单独设置的直播间均沿用此条件，可在编辑主播时逐房间调整", formatLocalizedReplaySurgeSummary(effectiveParams, ms)),
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .background(tunePillBg)
                                .border(0.8.dp, tunePillBorder, RoundedCornerShape(9.dp))
                                .hoverable(tuneInteraction)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(
                                    interactionSource = tuneInteraction,
                                    indication = null,
                                    role = Role.Button,
                                    onClick = { showSurgeDefaultTune = !showSurgeDefaultTune },
                                )
                                .padding(horizontal = 11.dp, vertical = 7.dp)
                                .testTag("settings-replay-surge-default-toggle"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = null,
                                tint = if (showSurgeDefaultTune) AppleColors.Accent else AppleColors.LabelPrimary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = if (showSurgeDefaultTune) tr("收起参数") else tr("调整默认参数"),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (showSurgeDefaultTune) AppleColors.Accent else AppleColors.LabelPrimary,
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = showSurgeDefaultTune,
                        enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
                        exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
                    ) {
                        ReplaySurgeParamsEditor(
                            params = effectiveParams,
                            onChange = { next ->
                                val clean = next.sanitized()
                                applyConfig {
                                    it.copy(
                                        replaySurgeCustomEnabled = true,
                                        replaySurgeWindowSeconds = clean.windowSeconds,
                                        replaySurgeMinBurstCount = clean.minBurstCount,
                                        replaySurgeMinMultiplier = clean.minMultiplier,
                                    )
                                }
                            },
                            onReset = {
                                applyConfig {
                                    it.copy(
                                        replaySurgeCustomEnabled = true,
                                        replaySurgeWindowSeconds = standardDefaults.windowSeconds,
                                        replaySurgeMinBurstCount = standardDefaults.minBurstCount,
                                        replaySurgeMinMultiplier = standardDefaults.minMultiplier,
                                    )
                                }
                            },
                            canReset = effectiveParams != standardDefaults,
                            tagPrefix = "settings-replay-surge",
                            headerTitle = tr("全局默认灵敏度参数"),
                            headerSubtitle = tr("仅作用于未单独调整灵敏度的直播间；推荐直接在对应主播的设置弹窗里微调"),
                            resetLabel = tr("恢复默认"),
                            framed = false,
                        )
                    }

                    HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.7.dp)

                    ReplaySettingRow(
                        label = tr("自动抓拍前后时长"),
                        description = tr("检测到刷屏瞬间时，往前截取铺垫、往后继续接住观众完整反应"),
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = tr("前"),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = AppleColors.LabelSecondary,
                                )
                                DesktopDurationPicker(
                                    selected = config.replaySurgePreSeconds,
                                    presets = MonitorConfig.REPLAY_SURGE_PRE_CHOICES,
                                    minValue = MonitorConfig.MIN_REPLAY_SURGE_PRE_SECONDS,
                                    maxValue = MonitorConfig.MAX_REPLAY_SURGE_PRE_SECONDS,
                                    unit = DurationUnit.SECONDS,
                                    step = 5,
                                    largeStep = 30,
                                    customSeedValue = MonitorConfig.DEFAULT_REPLAY_SURGE_PRE_SECONDS,
                                    labelFor = { seconds ->
                                        val clean = sanitizeReplaySurgePreSeconds(seconds)
                                        if (clean == MonitorConfig.REPLAY_SURGE_PRE_FOLLOW_WINDOW) {
                                            I18nCatalog.tr(language, "跟随回溯时长")
                                        } else {
                                            formatLocalizedReplaySpanSeconds(clean, ms)
                                        }
                                    },
                                    hintFor = { sec ->
                                        if (sec > config.replayDurationSeconds) {
                                            I18nCatalog.format(
                                                language,
                                                "超过全局回溯缓存（{0}），实际不超过该房间缓存上限",
                                                formatLocalizedReplayDuration(config.replayDurationSeconds, ms),
                                            )
                                        } else null
                                    },
                                    onSelect = { seconds ->
                                        applyConfig { it.copy(replaySurgePreSeconds = seconds) }
                                    },
                                    modifier = Modifier.width(136.dp).testTag("settings-replay-surge-pre-dropdown"),
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = tr("后"),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = AppleColors.LabelSecondary,
                                )
                                DesktopDurationPicker(
                                    selected = config.replaySurgePostSeconds,
                                    presets = MonitorConfig.REPLAY_SURGE_POST_CHOICES,
                                    minValue = 1,
                                    maxValue = MonitorConfig.MAX_REPLAY_SURGE_POST_SECONDS,
                                    unit = DurationUnit.SECONDS,
                                    step = 5,
                                    largeStep = 15,
                                    customSeedValue = MonitorConfig.DEFAULT_REPLAY_SURGE_POST_SECONDS,
                                    labelFor = { seconds ->
                                        val clean = sanitizeReplaySurgePostSeconds(seconds)
                                        if (clean == 0) I18nCatalog.tr(language, "不续录")
                                        else formatLocalizedReplaySpanSeconds(clean, ms)
                                    },
                                    onSelect = { seconds ->
                                        applyConfig {
                                            it.copy(
                                                replaySurgePostSeconds = seconds,
                                                replaySurgeMaxPostSeconds = sanitizeReplaySurgeMaxPostSeconds(
                                                    it.replaySurgeMaxPostSeconds,
                                                    seconds,
                                                ),
                                            )
                                        }
                                    },
                                    modifier = Modifier.width(120.dp).testTag("settings-replay-surge-post-dropdown"),
                                )
                            }
                        }
                    }
                }
            }
        }

        // ---- 分区 4：即时回放高级微调（默认折叠，已移除单路缓存上限） ----
        val advancedSummary = if (showSharedSurgeSettings) {
            val flags = buildList {
                add(config.replaySurgeSmartScoring)
                add(config.replaySurgeBitrateLagCompensation)
                if (config.replaySurgePostSeconds > 0) add(config.replaySurgeSmartExtend)
                add(config.replaySurgeAutoBookmarks)
                add(config.replayManualIncrementalSave)
            }
            val onCount = flags.count { it }
            val totalCount = flags.size
            val cooldownText = formatLocalizedCompactSeconds(
                sanitizeReplaySurgeCooldownSeconds(config.replaySurgeCooldownSeconds),
                ms,
            )
            if (config.replayManualIncrementalSave) {
                tr("智能辅助 {0}/{1} 项开启 · 防重复间隔 {2} · 连存接续已开启", onCount, totalCount, cooldownText)
            } else {
                tr("智能辅助 {0}/{1} 项开启 · 防重复间隔 {2} · 连存接续已关闭", onCount, totalCount, cooldownText)
            }
        } else {
            if (config.replayManualIncrementalSave) {
                tr("手动连存自动接续已开启")
            } else {
                tr("手动连存自动接续已关闭")
            }
        }
        val advancedToggleInteraction = remember { MutableInteractionSource() }
        val advancedToggleHovered by advancedToggleInteraction.collectIsHoveredAsState()
        val advancedPillBg by animateColorAsState(
            targetValue = when {
                showReplayAdvanced -> AppleColors.AccentSoft
                advancedToggleHovered -> AppleColors.SurfaceHover
                else -> AppleColors.SurfaceElevated
            },
            animationSpec = tween(AppMotion.QuickDurationMs),
            label = "replay_advanced_pill_bg",
        )
        val advancedStateDesc = if (showReplayAdvanced) tr("已展开") else tr("已收起")
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .appleCardSurface(AppDimens.RadiusCard)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .semantics {
                        stateDescription = advancedStateDesc
                    }
                    .clickable(
                        interactionSource = advancedToggleInteraction,
                        indication = null,
                        role = Role.Button,
                        onClick = { showReplayAdvanced = !showReplayAdvanced },
                    )
                    .pointerHoverIcon(PointerIcon.Hand)
                    .padding(vertical = 2.dp)
                    .guideAnchor(GuideAnchorId.SETTINGS_REPLAY_ADVANCED_TOGGLE)
                    .testTag("settings-replay-advanced-toggle"),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(AppleColors.AccentSoft)
                        .border(0.7.dp, AppleColors.Accent.copy(alpha = 0.28f), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = null,
                        tint = AppleColors.Accent,
                        modifier = Modifier.size(15.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = tr("即时回放高级微调"),
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppleColors.LabelPrimary,
                    )
                    Text(
                        text = advancedSummary,
                        style = MaterialTheme.typography.bodySmall.merge(TabularNumberStyle),
                        color = AppleColors.LabelSecondary,
                    )
                }
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(advancedPillBg)
                        .border(
                            0.7.dp,
                            if (showReplayAdvanced) AppleColors.Accent.copy(alpha = 0.35f) else AppleColors.HairlineBorder,
                            CircleShape,
                        )
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = if (showReplayAdvanced) tr("收起") else tr("展开"),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = if (showReplayAdvanced) AppleColors.Accent else AppleColors.LabelPrimary,
                    )
                    Icon(
                        imageVector = if (showReplayAdvanced) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = if (showReplayAdvanced) AppleColors.Accent else AppleColors.LabelSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            AnimatedVisibility(
                visible = showReplayAdvanced,
                enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
                exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.85.dp)

                    if (showSharedSurgeSettings) {
                        ReplaySettingRow(
                            label = tr("防刷屏误触发"),
                            description = tr("同一个人连发最多算 2 次、自动跳过抽奖口令，优先认准情绪词、SC 与大额礼物"),
                        ) {
                            DesktopSwitch(
                                checked = config.replaySurgeSmartScoring,
                                onCheckedChange = { enabled ->
                                    applyConfig { it.copy(replaySurgeSmartScoring = enabled) }
                                },
                                modifier = Modifier.testTag("settings-replay-surge-smart-scoring"),
                            )
                        }

                        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.7.dp)

                        ReplaySettingRow(
                            label = tr("高能防切头（画面波动补偿）"),
                            description = tr("观众打字慢几秒时，结合画面突然激烈变化的时刻往前多留几秒起手"),
                        ) {
                            DesktopSwitch(
                                checked = config.replaySurgeBitrateLagCompensation,
                                onCheckedChange = { enabled ->
                                    applyConfig { it.copy(replaySurgeBitrateLagCompensation = enabled) }
                                },
                                modifier = Modifier.testTag("settings-replay-surge-bitrate-lag"),
                            )
                        }

                        AnimatedVisibility(
                            visible = config.replaySurgeBitrateLagCompensation,
                            enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
                            exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
                        ) {
                            ReplayIndentedSubRow(
                                label = tr("最大往前补偿"),
                                description = tr("画面剧烈变化时最多再往前多留几秒起手"),
                            ) {
                                DesktopDurationPicker(
                                    selected = config.replaySurgeBitrateLagMaxSeconds,
                                    presets = MonitorConfig.REPLAY_SURGE_BITRATE_LAG_MAX_CHOICES,
                                    minValue = MonitorConfig.MIN_REPLAY_SURGE_BITRATE_LAG_MAX_SECONDS,
                                    maxValue = MonitorConfig.MAX_REPLAY_SURGE_BITRATE_LAG_MAX_SECONDS,
                                    unit = DurationUnit.SECONDS,
                                    step = 1,
                                    largeStep = 5,
                                    labelFor = { formatLocalizedCompactSeconds(sanitizeReplaySurgeBitrateLagMaxSeconds(it), ms) },
                                    onSelect = { seconds ->
                                        applyConfig { it.copy(replaySurgeBitrateLagMaxSeconds = seconds) }
                                    },
                                    modifier = Modifier.width(144.dp).testTag("settings-replay-surge-bitrate-lag-max"),
                                )
                            }
                        }

                        AnimatedVisibility(
                            visible = config.replaySurgePostSeconds > 0,
                            enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
                            exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.7.dp)

                                ReplaySettingRow(
                                    label = tr("高潮未停自动顺延"),
                                    description = tr("往后录时如果弹幕还在狂刷，继续顺延录完，等弹幕安静再收尾"),
                                ) {
                                    DesktopSwitch(
                                        checked = config.replaySurgeSmartExtend,
                                        onCheckedChange = { enabled ->
                                            applyConfig { it.copy(replaySurgeSmartExtend = enabled) }
                                        },
                                    )
                                }

                                AnimatedVisibility(
                                    visible = config.replaySurgeSmartExtend,
                                    enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
                                    exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                        val maxPostMin = maxOf(
                                            MonitorConfig.MIN_REPLAY_SURGE_MAX_POST_SECONDS,
                                            config.replaySurgePostSeconds,
                                        )
                                        val maxPostChoices = remember(config.replaySurgePostSeconds, config.replaySurgeMaxPostSeconds) {
                                            MonitorConfig.REPLAY_SURGE_MAX_POST_CHOICES
                                                .filter { it >= maxPostMin }
                                                .ifEmpty { listOf(config.replaySurgeMaxPostSeconds) }
                                        }
                                        ReplayIndentedSubRow(
                                            label = tr("顺延最长封顶"),
                                            description = tr("弹幕一直没停时最多往后录多久就强制收尾，防止单段拖太长"),
                                        ) {
                                            DesktopDurationPicker(
                                                selected = config.replaySurgeMaxPostSeconds,
                                                presets = maxPostChoices,
                                                minValue = maxPostMin,
                                                maxValue = MonitorConfig.MAX_REPLAY_SURGE_MAX_POST_SECONDS,
                                                unit = DurationUnit.SECONDS,
                                                step = 5,
                                                largeStep = 30,
                                                labelFor = { formatLocalizedReplaySpanSeconds(sanitizeReplaySurgeMaxPostSeconds(it), ms) },
                                                onSelect = { seconds ->
                                                    applyConfig { it.copy(replaySurgeMaxPostSeconds = seconds) }
                                                },
                                                modifier = Modifier.width(144.dp).testTag("settings-replay-surge-max-post"),
                                            )
                                        }

                                        ReplayIndentedSubRow(
                                            label = tr("安静多久算结束"),
                                            description = tr("弹幕安静满设定秒数才收尾，调大可避免同一波高潮被拆成两段"),
                                        ) {
                                            DesktopDurationPicker(
                                                selected = config.replaySurgeQuietTailSeconds,
                                                presets = MonitorConfig.REPLAY_SURGE_QUIET_TAIL_CHOICES,
                                                minValue = MonitorConfig.MIN_REPLAY_SURGE_QUIET_TAIL_SECONDS,
                                                maxValue = MonitorConfig.MAX_REPLAY_SURGE_QUIET_TAIL_SECONDS,
                                                unit = DurationUnit.SECONDS,
                                                step = 1,
                                                largeStep = 5,
                                                labelFor = { ms.unitSeconds(sanitizeReplaySurgeQuietTailSeconds(it)) },
                                                onSelect = { seconds ->
                                                    applyConfig { it.copy(replaySurgeQuietTailSeconds = seconds) }
                                                },
                                                modifier = Modifier.width(144.dp).testTag("settings-replay-surge-quiet-tail"),
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.7.dp)

                        ReplaySettingRow(
                            label = tr("自动标出高能时间点"),
                            description = tr("自动回放存完后在进度条标出最炸的 1–3 个位置，回看时一键跳过去"),
                        ) {
                            DesktopSwitch(
                                checked = config.replaySurgeAutoBookmarks,
                                onCheckedChange = { enabled ->
                                    applyConfig { it.copy(replaySurgeAutoBookmarks = enabled) }
                                },
                                modifier = Modifier.testTag("settings-replay-surge-auto-bookmarks"),
                            )
                        }

                        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.7.dp)

                        ReplaySettingRow(
                            label = tr("防重复连存间隔"),
                            description = tr("一段自动回放封口后，这段时间内不再重复自动抓拍，避免同一笑点连存多份"),
                        ) {
                            DesktopDurationPicker(
                                selected = config.replaySurgeCooldownSeconds,
                                presets = MonitorConfig.REPLAY_SURGE_COOLDOWN_CHOICES,
                                minValue = MonitorConfig.MIN_REPLAY_SURGE_COOLDOWN_SECONDS,
                                maxValue = MonitorConfig.MAX_REPLAY_SURGE_COOLDOWN_SECONDS,
                                unit = DurationUnit.SECONDS,
                                step = 5,
                                largeStep = 30,
                                labelFor = { formatLocalizedCompactSeconds(sanitizeReplaySurgeCooldownSeconds(it), ms) },
                                onSelect = { seconds ->
                                    applyConfig { it.copy(replaySurgeCooldownSeconds = seconds) }
                                },
                                modifier = Modifier.width(144.dp).testTag("settings-replay-surge-cooldown"),
                            )
                        }

                        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.7.dp)
                    }

                    val overlapSeconds = sanitizeReplayManualIncrementalOverlapSeconds(
                        config.replayManualIncrementalOverlapSeconds,
                    )
                    ReplaySettingRow(
                        label = tr("手动连存自动接续"),
                        description = if (overlapSeconds <= 0) {
                            tr("短时间连续手动保存时，自动从上次结尾无缝接着存，不重复存旧画面")
                        } else {
                            tr("短时间连续手动保存时，自动从上次结尾前 {0} 秒接着存，不重复存旧画面", overlapSeconds)
                        },
                    ) {
                        DesktopSwitch(
                            checked = config.replayManualIncrementalSave,
                            onCheckedChange = { enabled ->
                                applyConfig { it.copy(replayManualIncrementalSave = enabled) }
                            },
                            modifier = Modifier.testTag("settings-replay-manual-incremental"),
                        )
                    }

                    AnimatedVisibility(
                        visible = config.replayManualIncrementalSave,
                        enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
                        exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
                    ) {
                        ReplayIndentedSubRow(
                            label = tr("接续重叠时长"),
                            description = tr("连按保存时与上一段保留几秒衔接画面，设为 0 秒则无缝不重叠"),
                        ) {
                            DesktopDurationPicker(
                                selected = config.replayManualIncrementalOverlapSeconds,
                                presets = MonitorConfig.REPLAY_MANUAL_INCREMENTAL_OVERLAP_CHOICES,
                                minValue = MonitorConfig.MIN_REPLAY_MANUAL_INCREMENTAL_OVERLAP_SECONDS,
                                maxValue = MonitorConfig.MAX_REPLAY_MANUAL_INCREMENTAL_OVERLAP_SECONDS,
                                unit = DurationUnit.SECONDS,
                                step = 1,
                                largeStep = 5,
                                labelFor = { seconds ->
                                    val clean = sanitizeReplayManualIncrementalOverlapSeconds(seconds)
                                    if (clean == 0) I18nCatalog.tr(language, "不重叠") else ms.unitSeconds(clean)
                                },
                                onSelect = { seconds ->
                                    applyConfig { it.copy(replayManualIncrementalOverlapSeconds = seconds) }
                                },
                                modifier = Modifier.width(144.dp).testTag("settings-replay-manual-incremental-overlap"),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReplayGuideButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(
        targetValue = if (hovered) {
            if (AppleColors.isDark) AppleColors.SurfaceElevated else AppleColors.WindowBackground
        } else {
            AppleColors.CardBackground
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "replay_guide_button_bg",
    )
    val border by animateColorAsState(
        targetValue = if (hovered) AppleColors.HairlineBorderLight else AppleColors.HairlineBorder,
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "replay_guide_button_border",
    )
    val contentColor by animateColorAsState(
        targetValue = if (hovered) AppleColors.LabelPrimary else AppleColors.LabelSecondary,
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "replay_guide_button_ink",
    )

    Row(
        modifier = modifier
            .height(30.dp)
            .desktopPressScale(interaction, targetScale = 0.96f)
            .clip(CircleShape)
            .background(bg)
            .border(0.6.dp, border, CircleShape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.MenuBook,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(13.dp),
        )
        Text(
            text = tr("使用说明"),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun SettingsSubPanel(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val panelShape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(panelShape)
            .background(AppleColors.SubPanelBackground)
            .border(0.85.dp, AppleColors.HairlineBorderLight, panelShape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun InstantReplayGuideDialog(
    onDismiss: () -> Unit,
    onOpenFullUsage: () -> Unit,
) {
    val scrollState = rememberScrollState()
    DesktopModalDialog(
        onDismissRequest = onDismiss,
        title = tr("即时回放使用说明"),
        subtitle = tr("一分钟看懂原理、三种抓拍方式与推荐配置"),
        width = 580.dp,
        maxHeight = 620.dp,
        modifier = Modifier.testTag("settings-replay-guide-dialog"),
        extraFooterStart = {
            DesktopSecondaryButton(onClick = onOpenFullUsage) {
                Text(tr("查看完整使用方法"))
            }
        },
        confirmButton = {
            DesktopPrimaryButton(onClick = onDismiss) {
                Text(tr("我知道了"))
            }
        },
    ) {
        Box(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .desktopSmoothWheelScroll(scrollState, pass = PointerEventPass.Main)
                    .padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // 1. 它是怎么工作的？
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ReplayGuideSectionTitle(tr("它是怎么工作的？"))
                    Text(
                        text = tr("像行车记录仪：给主播切到「即时回放」模式后，软件只在后台循环暂存最近几分钟，旧画面自动顶掉不占长期硬盘；遇到精彩瞬间才会正式存进「录播媒体库」。默认用磁盘临时目录循环缓存，内存充裕且想挂机完全不写硬盘可切到「纯内存（零写盘）」。"),
                        style = MaterialTheme.typography.bodySmall,
                        lineHeight = 19.sp,
                        color = AppleColors.LabelSecondary,
                    )
                }

                HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.7f), thickness = 0.7.dp)

                // 2. 三种抓拍方式怎么选？
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ReplayGuideSectionTitle(tr("三种抓拍方式怎么选？"))
                    ReplayGuideBullet(
                        lead = tr("手动即时回溯"),
                        body = tr("刚发生名场面，点卡片按钮或按快捷键立刻存下刚过去的几分钟（短时间连按会自动从上次结尾按接续重叠时长衔接，默认 5 秒、可在高级微调中自定义 0～30 秒）。"),
                    )
                    ReplayGuideBullet(
                        lead = tr("手动前瞻抓拍"),
                        body = tr("感觉马上要开团/整活，右键主播卡片或把热键切到前瞻模式按一下，自动留住当前回溯缓存里的前置铺垫并继续往后录完整反应。"),
                    )
                    ReplayGuideBullet(
                        lead = tr("弹幕刷屏自动抓拍"),
                        body = tr("人不在电脑前也能抓，发现全场突然刷屏时自动录前后完整一段。"),
                    )
                }

                HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.7f), thickness = 0.7.dp)

                // 3. 自动抓拍时间线（以默认参数为例）
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReplayGuideSectionTitle(tr("自动抓拍时间线（以默认参数为例）"))
                    val timelineShape = RoundedCornerShape(10.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(timelineShape)
                            .background(AppleColors.SurfaceElevated.copy(alpha = 0.55f))
                            .border(0.7.dp, AppleColors.HairlineBorder, timelineShape)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val steps = listOf(
                            tr("① 前留 30 秒铺垫") to tr("（画面剧变时自动再往前多留几秒，防止起手被切）"),
                            tr("② 突然刷屏触发") to tr("（自动过滤单人刷屏与抽奖口令，认准情绪词、SC 与大额礼物）"),
                            tr("③ 至少往后录 20 秒") to tr("（把主播与观众完整反应接住）"),
                            tr("④ 还在狂刷就自动顺延") to tr("（最多顺延到 60 秒封顶）"),
                            tr("⑤ 安静满 12 秒封口") to tr("（并自动在进度条标出 1～3 个橙黄高能书签）"),
                            tr("⑥ 冷却 1 分钟防重复") to tr("（避免同一波高能连存多份重叠视频）"),
                        )
                        steps.forEach { (stepHead, stepDetail) ->
                            Text(
                                text = buildAnnotatedString {
                                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = AppleColors.LabelPrimary)) {
                                        append(stepHead)
                                    }
                                    withStyle(SpanStyle(color = AppleColors.LabelSecondary)) {
                                        append(stepDetail)
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall.merge(TabularNumberStyle),
                                lineHeight = 19.sp,
                            )
                        }
                    }
                }

                HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.7f), thickness = 0.7.dp)

                // 4. 推荐怎么配？（直接抄作业）
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ReplayGuideSectionTitle(tr("推荐怎么配？（直接抄作业）"))
                    ReplayGuideBullet(
                        lead = tr("大多数直播间"),
                        body = tr("全部保持默认就行；所有时间下拉点开都支持自定义输入精确到秒或分钟。"),
                    )
                    ReplayGuideBullet(
                        lead = tr("冷清小房间"),
                        body = tr("在主播设置弹窗中给该房间单独开启灵敏度调整，适当降低「最少弹幕条数」。"),
                    )
                    ReplayGuideBullet(
                        lead = tr("热门大主播"),
                        body = tr("在主播设置弹窗中适当提高该房间的「最少弹幕条数」与「相对平时倍率」，避免持续刷屏反复误触发。"),
                    )
                    ReplayGuideBullet(
                        lead = tr("怕占硬盘"),
                        body = tr("点「前往清理设置」打开回放独立配额（如 15 GB / 14 天）。"),
                    )
                }

                HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.7f), thickness = 0.7.dp)

                // 5. 常见小疑问
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ReplayGuideSectionTitle(tr("常见小疑问"))
                    ReplayGuideBullet(
                        lead = tr("自动高能书签在哪？"),
                        body = tr("进「录播媒体库」播放该回放，进度条上的橙黄色小点就是，一点直达；重命名后会升级为你的手动书签并永久免删。"),
                        separator = " ",
                    )
                    ReplayGuideBullet(
                        lead = tr("开了自动清理会误删重要片段吗？"),
                        body = tr("打过手动书签（或重命名过自动书签）、已拉进剪辑草稿，或主播标了「永久保留」的回放会永久跳过、绝不自动删除。开启「空间满时优先留精彩片段」后，手动保存的回放会排在所有自动回放之后尽量靠后清理（超过保留天数或空间仍不够时仍会被清理，想永久留存请打个手动书签或设为永久保留）。"),
                        separator = " ",
                    )
                    ReplayGuideBullet(
                        lead = tr("退出软件缓存会残留吗？"),
                        body = tr("不会，未保存的临时缓存在软件退出时会自动清空。"),
                        separator = " ",
                    )
                }
            }
            AppVerticalScrollbar(
                scrollState = scrollState,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

@Composable
private fun ReplayGuideSectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        color = AppleColors.LabelPrimary,
    )
}

@Composable
private fun ReplayGuideBullet(
    lead: String,
    body: String,
    separator: String? = null,
) {
    val effectiveSep = separator ?: tr("：")
    Text(
        text = buildAnnotatedString {
            withStyle(SpanStyle(color = AppleColors.Accent, fontWeight = FontWeight.SemiBold)) {
                append("• ")
            }
            withStyle(SpanStyle(color = AppleColors.LabelPrimary, fontWeight = FontWeight.SemiBold)) {
                append(lead)
                append(effectiveSep)
            }
            withStyle(SpanStyle(color = AppleColors.LabelSecondary)) {
                append(body)
            }
        },
        style = MaterialTheme.typography.bodySmall.merge(TabularNumberStyle),
        lineHeight = 19.sp,
    )
}

@Composable
private fun ManualForwardPostDurationRow(
    config: MonitorConfig,
    label: String,
    description: String,
    onUpdateConfig: ((MonitorConfig) -> MonitorConfig) -> Unit = { MonitorHost.store.updateConfig(it) },
) {
    val ms = LocalAppStrings.current.monitor
    ReplaySettingRow(
        label = label,
        description = description,
    ) {
        DesktopDurationPicker(
            selected = config.replayManualForwardPostSeconds,
            presets = MonitorConfig.REPLAY_MANUAL_FORWARD_POST_CHOICES,
            minValue = MonitorConfig.MIN_REPLAY_MANUAL_FORWARD_POST_SECONDS,
            maxValue = MonitorConfig.MAX_REPLAY_MANUAL_FORWARD_POST_SECONDS,
            unit = DurationUnit.SECONDS,
            step = 5,
            largeStep = 30,
            labelFor = { formatLocalizedReplaySpanSeconds(sanitizeReplayManualForwardPostSeconds(it), ms) },
            onSelect = { seconds ->
                onUpdateConfig { it.copy(replayManualForwardPostSeconds = seconds) }
            },
            modifier = Modifier.width(144.dp).testTag("settings-replay-forward-post-picker"),
        )
    }
}

@Composable
private fun ReplayIndentedSubRow(
    label: String,
    description: String,
    control: @Composable () -> Unit,
) {
    val guideColor = AppleColors.Accent.copy(alpha = 0.45f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                val barWidth = 2.dp.toPx()
                val inset = 2.dp.toPx()
                drawRoundRect(
                    color = guideColor,
                    topLeft = Offset(4.dp.toPx(), inset),
                    size = Size(barWidth, (size.height - inset * 2f).coerceAtLeast(0f)),
                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
                )
            }
            .padding(start = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = AppleColors.LabelPrimary,
            )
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

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ReplayHotkeyRecorder(
    hotkey: String,
    onUpdateConfig: ((MonitorConfig) -> MonitorConfig) -> Unit = { MonitorHost.store.updateConfig(it) },
) {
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
        Text(tr("全局保存快捷键"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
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
                                    onUpdateConfig { it.copy(replayHotkey = spec.displayText) }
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
                    text = if (capturing) tr("等待按键…") else displayText,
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
                Text(tr("重新录入"))
            }
            DesktopSecondaryButton(onClick = {
                stopCapture()
                onUpdateConfig { it.copy(replayHotkey = MonitorConfig.DEFAULT_REPLAY_HOTKEY) }
            }) {
                Text(tr("恢复默认 ({0})", MonitorConfig.DEFAULT_REPLAY_HOTKEY), style = LocalTextStyle.current.merge(TabularNumberStyle))
            }
        }
        if (capturing) {
            Text(
                text = if (invalidInput) tr("此按键不可用，请尝试 Ctrl、Alt、Shift 或 Win 加字母。按 Esc 取消")
                else tr("请直接按下组合键，按 Esc 取消"),
                style = MaterialTheme.typography.bodySmall,
                color = if (invalidInput) AppleColors.DangerText else AppleColors.LabelSecondary,
            )
        }
    }
}

@Composable
private fun ReplayHotkeyStatusBadge(status: HotkeyStatus?) {
    val language = LocalAppLanguage.current
    val (label, tone, detail) = when (status) {
        is HotkeyStatus.Registered -> Triple(tr("全局快捷键已生效 ({0})", status.spec.displayText), DesktopStatusTone.Good, null)
        is HotkeyStatus.Conflict -> Triple(tr("全局快捷键冲突"), DesktopStatusTone.Warning, status.reason?.let { I18nCatalog.tr(language, it) })
        is HotkeyStatus.Invalid -> Triple(tr("全局快捷键无效"), DesktopStatusTone.Critical, status.reason?.let { I18nCatalog.tr(language, it) })
        HotkeyStatus.Disabled -> Triple(tr("已关闭全局快捷键"), DesktopStatusTone.Neutral, null)
        is HotkeyStatus.Unsupported -> Triple(tr("全局快捷键不可用"), DesktopStatusTone.Neutral, status.reason?.let { I18nCatalog.tr(language, it) })
        null -> Triple(tr("暂未获取全局快捷键状态"), DesktopStatusTone.Neutral, null)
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
    onStartDanmakuGuide: (() -> Unit)? = null,
) {
    val language = LocalAppLanguage.current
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
    SettingsSection(
        title = tr("弹幕录制与礼物"),
        icon = Icons.Default.Forum,
        modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_SECTION_DANMAKU_CORE),
        trailing = onStartDanmakuGuide?.let { start ->
            { InlineGuideTrigger(onClick = start) }
        },
    ) {
        // 默认弹幕抓取
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tr("默认抓取并保存同期弹幕"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    tr("随录像保存，结束后生成 ASS 与 XML 弹幕文件"),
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
                        Text(tr("录制醒目留言 (SC / SuperChat)"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(
                            tr("抓取付费高亮置顶留言，导出 ASS 字幕时以橙珊瑚色醒目标注，并在 AI 分析中重点识别"),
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
                        Text(tr("录制送礼打赏信息"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(
                            tr("开启后记录 B 站礼物图标、连击合并、盲盒与大航海；舰长/提督/总督默认保留，不受小礼物门槛过滤"),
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
                                Text(tr("最低礼物价值门槛"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                Text(
                                    tr("设为 0 元保留全部免费银瓜子与付费礼物；其他档位过滤低于门槛的小礼物"),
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
                                            label = if (price == 0) tr("0 元(全部)") else tr("≥{0} 元", price),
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
    SettingsSection(
        title = tr("弹幕视觉样式（预览与烧录 1:1 同步）"),
        icon = Icons.Default.Tune,
        modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_SECTION_DANMAKU_STYLE),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = tr("播放器实时预览、剪辑工作台与硬压制导出共用同一套比例公式，720p / 1080p / 4K 观感 1:1 一致"),
                style = MaterialTheme.typography.bodySmall,
                color = AppleColors.LabelSecondary,
                modifier = Modifier.weight(1f).padding(end = 12.dp),
            )
            if (safeStyle != DanmakuStyleConfig()) {
                DesktopSecondaryButton(
                    onClick = { updateStyle(DanmakuStyleConfig()) },
                    modifier = Modifier.testTag("settings-danmaku-style-reset"),
                ) {
                    Text(tr("恢复默认样式"))
                }
            }
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        // 弹幕显示形式（传统滚动 / 右侧聊天流）
        val isChatMode = safeStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM
        var advancedChatExpanded by remember { mutableStateOf(false) }
        Row(
            modifier = Modifier.fillMaxWidth().guideAnchor(GuideAnchorId.SETTINGS_DANMAKU_MODE_SWITCH),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tr("弹幕显示形式"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    text = if (isChatMode) {
                        tr("右侧悬浮聊天流（礼物/上舰融入右侧，SC 可自由贴边；外部 .ass 字幕仍保持传统滚动）")
                    } else {
                        tr("传统横向滚动弹幕（画幅上方轨道，SC 可在下方预览框自由贴边与缩放）")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DesktopFilterPill(
                    selected = !isChatMode,
                    onClick = { updateStyle(safeStyle.copy(displayMode = DanmakuDisplayMode.SCROLLING)) },
                    label = tr("传统滚动"),
                    modifier = Modifier.testTag("settings-danmaku-mode-scrolling"),
                )
                DesktopFilterPill(
                    selected = isChatMode,
                    onClick = { updateStyle(safeStyle.copy(displayMode = DanmakuDisplayMode.CHAT_STREAM)) },
                    label = tr("右侧聊天流"),
                    modifier = Modifier.testTag("settings-danmaku-mode-chat_stream"),
                )
            }
        }

        // 16:9 实时效果与拖拽预览舞台（传统滚动与右侧聊天流均可用，支持直接拖 SC 贴边与拽四角缩放）
        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        var previewDraftStyle by remember(safeStyle) { mutableStateOf(safeStyle) }
        var previewBrightScene by remember { mutableStateOf(false) }
        var previewPlayheadMs by remember { mutableStateOf(3_600L) }
        var lastReplayedAnim by remember { mutableStateOf(safeStyle.effectiveChatEnterAnim) }
        var previewTargetSc by remember { mutableStateOf(false) }
        var stageSizePx by remember { mutableStateOf(androidx.compose.ui.unit.IntSize(560, 315)) }

        LaunchedEffect(previewDraftStyle.showSuperChat) {
            if (!previewDraftStyle.showSuperChat && previewTargetSc) {
                previewTargetSc = false
            }
        }

        val effectiveAdjustSc = if (isChatMode) {
            previewTargetSc && previewDraftStyle.showSuperChat
        } else {
            previewDraftStyle.showSuperChat
        }

        // 切换出场动效时，在 16:9 预览舞台回放一次末条入场动画（空闲零开销）
        LaunchedEffect(previewDraftStyle.effectiveChatEnterAnim, isChatMode) {
            if (!isChatMode) return@LaunchedEffect
            val anim = previewDraftStyle.effectiveChatEnterAnim
            if (anim == lastReplayedAnim) return@LaunchedEffect
            lastReplayedAnim = anim
            val animDuration = DanmakuChatLayout.enterAnimMillisFor(anim)
            if (animDuration <= 0L) {
                previewPlayheadMs = 3_600L
                return@LaunchedEffect
            }
            val startPlayhead = 3_100L
            val totalSweepMs = animDuration + 80L
            val startNanos = withFrameNanos { it }
            while (true) {
                val elapsedMs = (withFrameNanos { it } - startNanos) / 1_000_000L
                if (elapsedMs >= totalSweepMs) {
                    previewPlayheadMs = 3_600L
                    break
                }
                previewPlayheadMs = startPlayhead + elapsedMs
            }
        }

        val draftWidthPct = (previewDraftStyle.chatWidthRatio * 100f).roundToInt()
        val draftHeightPct = (previewDraftStyle.areaRatio * 100f).roundToInt()
        val posSummary = if (previewDraftStyle.hasCustomChatPosition) {
            val previewMetrics = DanmakuChatLayout.metricsFor(0f, 0f, 1600f, 900f, previewDraftStyle)
            val xPct = ((previewMetrics.panelLeft / 1600f) * 100f).roundToInt().coerceIn(0, 100)
            val yPct = ((previewMetrics.panelTop / 900f) * 100f).roundToInt().coerceIn(0, 100)
            tr("自定义 X {0}% · Y {1}%", xPct, yPct)
        } else {
            tr("默认右下")
        }
        val stageWf = stageSizePx.width.coerceAtLeast(1).toFloat()
        val stageHf = stageSizePx.height.coerceAtLeast(1).toFloat()
        val scPreviewMetrics = remember(previewDraftStyle, stageSizePx) {
            DanmakuLayout.superChatMetricsFor(stageWf, stageHf, previewDraftStyle)
        }
        val scScalePctDraft = (previewDraftStyle.effectiveSuperChatScale * 100f).roundToInt()
        val scMaxX = (stageWf - scPreviewMetrics.cardWidth).coerceAtLeast(0f)
        val scXPct = if (scMaxX > 0.5f) {
            ((scPreviewMetrics.xLeft / scMaxX) * 100f).roundToInt().coerceIn(0, 100)
        } else {
            0
        }
        val scYPct = if (scPreviewMetrics.stackDownwards) {
            if (scPreviewMetrics.yTopStart <= 0.5f) 0 else ((scPreviewMetrics.yTopStart / stageHf) * 100f).roundToInt().coerceIn(0, 100)
        } else {
            if (scPreviewMetrics.yBottomStart >= stageHf - 0.5f) 100 else ((scPreviewMetrics.yBottomStart / stageHf) * 100f).roundToInt().coerceIn(0, 100)
        }
        val scDirLabel = if (scPreviewMetrics.stackDownwards) tr("向下") else tr("向上")
        val canResetChatLayout = previewDraftStyle.hasCustomChatPosition ||
            abs(previewDraftStyle.chatWidthRatio - DanmakuStyleConfig.DEFAULT_CHAT_WIDTH_RATIO) > 0.005f ||
            abs(previewDraftStyle.areaRatio - DanmakuStyleConfig.DEFAULT_AREA_RATIO) > 0.005f
        val canResetPreview = if (effectiveAdjustSc) previewDraftStyle.hasCustomSuperChatLayout else canResetChatLayout

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(tr("效果与位置预览"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        text = when {
                            effectiveAdjustSc -> tr(
                                "拖 SC 贴边、拽四角调大小（SC {0}% · X {1}% Y {2}% · {3}）",
                                scScalePctDraft,
                                scXPct,
                                scYPct,
                                scDirLabel,
                            )
                            isChatMode -> tr(
                                "拖框挪位置、拽边角调大小（{0} · 宽 {1}% · 高 {2}% · {3}）",
                                tr(previewDraftStyle.chatStyle.label),
                                draftWidthPct,
                                draftHeightPct,
                                posSummary,
                            )
                            else -> tr(
                                "传统滚动预览（字号 {0}% · 区域 {1}）",
                                (previewDraftStyle.fontScale * 100f).roundToInt(),
                                formatDanmakuAreaReadout(previewDraftStyle.areaRatio, language),
                            )
                        },
                        style = MaterialTheme.typography.bodySmall.merge(TabularNumberStyle),
                        color = AppleColors.LabelSecondary,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (isChatMode && previewDraftStyle.showSuperChat) {
                        DesktopFilterPill(
                            selected = !effectiveAdjustSc,
                            onClick = { previewTargetSc = false },
                            label = tr("调整聊天流"),
                            modifier = Modifier.testTag("settings-preview-target-chat"),
                        )
                        DesktopFilterPill(
                            selected = effectiveAdjustSc,
                            onClick = { previewTargetSc = true },
                            label = tr("调整 SC"),
                            modifier = Modifier.testTag("settings-preview-target-sc"),
                        )
                    }
                    DesktopFilterPill(
                        selected = !previewBrightScene,
                        onClick = { previewBrightScene = false },
                        label = tr("暗景"),
                        modifier = Modifier.testTag("settings-danmaku-chat-preview-dark"),
                    )
                    DesktopFilterPill(
                        selected = previewBrightScene,
                        onClick = { previewBrightScene = true },
                        label = tr("亮景"),
                        modifier = Modifier.testTag("settings-danmaku-chat-preview-light"),
                    )
                    if (isChatMode || effectiveAdjustSc) {
                        DesktopSecondaryButton(
                            onClick = {
                                val reset = if (effectiveAdjustSc) {
                                    previewDraftStyle.resetSuperChatLayout()
                                } else {
                                    previewDraftStyle.resetChatLayout()
                                }
                                previewDraftStyle = reset
                                updateStyle(reset)
                            },
                            enabled = canResetPreview,
                            modifier = Modifier.testTag("settings-danmaku-chat-reset-layout"),
                        ) {
                            Text(if (effectiveAdjustSc) tr("复位 SC") else tr("复位位置"))
                        }
                    }
                }
            }

            val stageBrush = remember(previewBrightScene) {
                if (previewBrightScene) {
                    androidx.compose.ui.graphics.Brush.linearGradient(
                        colors = listOf(Color(0xFFCFDCE8), Color(0xFFE9EFF5), Color(0xFFD8E4D8)),
                    )
                } else {
                    androidx.compose.ui.graphics.Brush.linearGradient(
                        colors = listOf(Color(0xFF0E131C), Color(0xFF1A2232), Color(0xFF141B24)),
                    )
                }
            }
            val latestUpdateStyle by rememberUpdatedState(updateStyle)
            val previewPlayheadProvider = remember { { previewPlayheadMs } }
            val onPreviewDraftStyle: (DanmakuStyleConfig) -> Unit = { next ->
                previewDraftStyle = next.sanitized()
            }
            val onCommitDraftStyle: (DanmakuStyleConfig) -> Unit = { next ->
                val clean = next.sanitized()
                previewDraftStyle = clean
                latestUpdateStyle(clean)
            }
            val onResetChatStyle: () -> Unit = {
                val reset = previewDraftStyle.resetChatLayout()
                previewDraftStyle = reset
                latestUpdateStyle(reset)
            }
            val onResetScStyle: () -> Unit = {
                val reset = previewDraftStyle.resetSuperChatLayout()
                previewDraftStyle = reset
                latestUpdateStyle(reset)
            }
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(stageBrush)
                    .border(1.dp, AppleColors.HairlineBorder, RoundedCornerShape(10.dp))
                    .drawBehind {
                        val gridColor = if (previewBrightScene) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.06f)
                        drawLine(gridColor, Offset(size.width / 3f, 0f), Offset(size.width / 3f, size.height), strokeWidth = 1f)
                        drawLine(gridColor, Offset(size.width * 2f / 3f, 0f), Offset(size.width * 2f / 3f, size.height), strokeWidth = 1f)
                        drawLine(gridColor, Offset(0f, size.height / 3f), Offset(size.width, size.height / 3f), strokeWidth = 1f)
                        drawLine(gridColor, Offset(0f, size.height * 2f / 3f), Offset(size.width, size.height * 2f / 3f), strokeWidth = 1f)
                    }
                    .guideAnchor(GuideAnchorId.SETTINGS_DANMAKU_PREVIEW_STAGE)
                    .testTag("settings-danmaku-chat-preview-stage"),
            ) {
                val stageW = constraints.maxWidth
                val stageH = constraints.maxHeight
                LaunchedEffect(stageW, stageH) {
                    if (stageW > 1 && stageH > 1 && (stageSizePx.width != stageW || stageSizePx.height != stageH)) {
                        stageSizePx = androidx.compose.ui.unit.IntSize(stageW, stageH)
                    }
                }
                DanmakuChatPreviewStageContent(
                    stageWidthPx = stageW,
                    stageHeightPx = stageH,
                    playheadMsProvider = previewPlayheadProvider,
                    style = previewDraftStyle,
                    adjustingSuperChat = effectiveAdjustSc,
                    onStylePreview = onPreviewDraftStyle,
                    onStyleCommit = onCommitDraftStyle,
                    onResetChat = onResetChatStyle,
                    onResetSuperChat = onResetScStyle,
                )
            }
        }

        if (isChatMode) {
            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            // 外观风格 + 排版方式（单行精简）
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("外观风格"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DanmakuChatStyle.entries.forEach { option ->
                        DesktopFilterPill(
                            selected = safeStyle.chatStyle == option,
                            onClick = { updateStyle(safeStyle.copy(chatStyle = option)) },
                            label = tr(option.label),
                            modifier = Modifier.testTag("settings-danmaku-chat-style-${option.id}"),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("排版方式"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DanmakuChatLayoutMode.entries.forEach { layout ->
                        DesktopFilterPill(
                            selected = safeStyle.chatLayout == layout,
                            onClick = { updateStyle(safeStyle.copy(chatLayout = layout)) },
                            label = tr(layout.label),
                            modifier = Modifier.testTag("settings-danmaku-chat-layout-${layout.id}"),
                        )
                    }
                }
            }

            // 显示元素：一排紧凑开关胶囊
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = tr("显示元素"),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(end = 12.dp),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DesktopFilterPill(
                        selected = safeStyle.chatShowAvatar,
                        onClick = { updateStyle(safeStyle.copy(chatShowAvatar = !safeStyle.chatShowAvatar)) },
                        label = tr("头像"),
                        modifier = Modifier.testTag("settings-danmaku-chat-show-avatar"),
                    )
                    DesktopFilterPill(
                        selected = safeStyle.chatShowUser,
                        onClick = { updateStyle(safeStyle.copy(chatShowUser = !safeStyle.chatShowUser)) },
                        label = tr("昵称"),
                        modifier = Modifier.testTag("settings-danmaku-chat-show-user"),
                    )
                    DesktopFilterPill(
                        selected = safeStyle.chatShowMedal,
                        onClick = { updateStyle(safeStyle.copy(chatShowMedal = !safeStyle.chatShowMedal)) },
                        label = tr("勋章"),
                        modifier = Modifier.testTag("settings-danmaku-chat-show-medal"),
                    )
                    DesktopFilterPill(
                        selected = safeStyle.chatShowGifts,
                        onClick = { updateStyle(safeStyle.copy(chatShowGifts = !safeStyle.chatShowGifts)) },
                        label = tr("礼物"),
                        modifier = Modifier.testTag("settings-danmaku-chat-show-gifts"),
                    )
                    DesktopFilterPill(
                        selected = safeStyle.chatFadeTop,
                        onClick = { updateStyle(safeStyle.copy(chatFadeTop = !safeStyle.chatFadeTop)) },
                        label = tr("顶渐隐"),
                        modifier = Modifier.testTag("settings-danmaku-chat-fade-top"),
                    )
                }
            }

            // 出场动效（6 档可选，点选即在上方舞台回放）
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = tr("出场动效"),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(end = 12.dp),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DanmakuChatEnterAnim.entries.forEach { anim ->
                        DesktopFilterPill(
                            selected = safeStyle.effectiveChatEnterAnim == anim,
                            onClick = { updateStyle(safeStyle.withChatEnterAnim(anim)) },
                            label = tr(anim.label),
                            modifier = Modifier.testTag("settings-danmaku-chat-anim-${anim.id}"),
                        )
                    }
                }
            }

            if (safeStyle.chatStyle != DanmakuChatStyle.MINIMAL) {
                val bgPct = (safeStyle.chatBgOpacity * 100f).roundToInt()
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (safeStyle.chatStyle == DanmakuChatStyle.PANEL) tr("面板深浅") else tr("气泡深浅"),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "$bgPct%",
                            style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                            fontWeight = FontWeight.SemiBold,
                            color = AppleColors.Accent,
                        )
                    }
                    SettingsDanmakuSlider(
                        value = safeStyle.chatBgOpacity,
                        valueRange = DanmakuStyleConfig.MIN_CHAT_BG_OPACITY..DanmakuStyleConfig.MAX_CHAT_BG_OPACITY,
                        onValueChange = { raw ->
                            val stepped = ((raw * 20f).roundToInt() / 20f)
                                .coerceIn(DanmakuStyleConfig.MIN_CHAT_BG_OPACITY, DanmakuStyleConfig.MAX_CHAT_BG_OPACITY)
                            updateStyle(safeStyle.copy(chatBgOpacity = stepped))
                        },
                        modifier = Modifier.testTag("settings-danmaku-chat-bg-opacity-slider"),
                    )
                }
            }

            val widthPct = (safeStyle.chatWidthRatio * 100f).roundToInt()
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(tr("聊天流列宽占比"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        text = "$widthPct%",
                        style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                        fontWeight = FontWeight.SemiBold,
                        color = AppleColors.Accent,
                    )
                }
                SettingsDanmakuSlider(
                    value = safeStyle.chatWidthRatio,
                    valueRange = DanmakuStyleConfig.MIN_CHAT_WIDTH_RATIO..DanmakuStyleConfig.MAX_CHAT_WIDTH_RATIO,
                    onValueChange = { raw ->
                        val stepped = ((raw * 50f).roundToInt() / 50f)
                            .coerceIn(DanmakuStyleConfig.MIN_CHAT_WIDTH_RATIO, DanmakuStyleConfig.MAX_CHAT_WIDTH_RATIO)
                        updateStyle(safeStyle.copy(chatWidthRatio = stepped))
                    },
                    modifier = Modifier.testTag("settings-danmaku-chat-width-slider"),
                )
            }

            // 低频精细微调收纳至折叠区，默认保持界面简洁
            val fineSummary = tr(
                "圆角 {0} · 间距 {1} · {2}行 · {3}条",
                safeStyle.chatCornerRadius.roundToInt(),
                formatDanmakuScaleFactor(safeStyle.chatLineSpacing),
                safeStyle.chatMaxLines,
                safeStyle.chatMaxItems,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(AppleColors.SurfaceElevated.copy(alpha = 0.45f))
                    .border(0.7.dp, AppleColors.HairlineBorder, RoundedCornerShape(8.dp))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { advancedChatExpanded = !advancedChatExpanded }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("settings-danmaku-chat-fine-toggle"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(tr("更多排版微调"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(
                        text = fineSummary,
                        style = MaterialTheme.typography.bodySmall.merge(TabularNumberStyle),
                        color = AppleColors.LabelSecondary,
                    )
                }
                Text(
                    text = if (advancedChatExpanded) tr("收起") else tr("展开"),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = AppleColors.Accent,
                )
            }

            if (advancedChatExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(AppleColors.SurfaceElevated.copy(alpha = 0.35f))
                        .border(0.7.dp, AppleColors.HairlineBorder, RoundedCornerShape(10.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (safeStyle.chatStyle != DanmakuChatStyle.MINIMAL) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(tr("圆角大小"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(0f to "直角", 6f to "微圆", 10f to "柔和", 16f to "胶囊").forEach { (r, label) ->
                                    DesktopFilterPill(
                                        selected = abs(safeStyle.chatCornerRadius - r) < 1.5f,
                                        onClick = { updateStyle(safeStyle.copy(chatCornerRadius = r)) },
                                        label = tr(label),
                                        modifier = Modifier.testTag("settings-danmaku-chat-corner-${r.roundToInt()}"),
                                    )
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(tr("消息条间距"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(0.65f to "紧凑", 1.0f to "标准", 1.35f to "宽松").forEach { (sp, label) ->
                                DesktopFilterPill(
                                    selected = abs(safeStyle.chatLineSpacing - sp) < 0.10f,
                                    onClick = { updateStyle(safeStyle.copy(chatLineSpacing = sp)) },
                                    label = tr(label),
                                    modifier = Modifier.testTag("settings-danmaku-chat-spacing-$label"),
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(tr("单条行数上限"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(1, 2, 3, 4, 5).forEach { lines ->
                                DesktopFilterPill(
                                    selected = safeStyle.chatMaxLines == lines,
                                    onClick = { updateStyle(safeStyle.copy(chatMaxLines = lines)) },
                                    label = tr("{0} 行", lines),
                                    modifier = Modifier.testTag("settings-danmaku-chat-max-lines-$lines"),
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(tr("同屏条数上限"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(12, 18, 24, 36, 48).forEach { count ->
                                DesktopFilterPill(
                                    selected = safeStyle.chatMaxItems == count,
                                    onClick = { updateStyle(safeStyle.copy(chatMaxItems = count)) },
                                    label = tr("{0} 条", count),
                                    modifier = Modifier.testTag("settings-danmaku-chat-max-items-$count"),
                                )
                            }
                        }
                    }
                }
            }
        }

        // 头像缓存状态条（不依赖显示模式或头像开关，随时可查占盘并清理录制盘缓存及旧 C 盘残留）
        val cacheScope = rememberCoroutineScope()
        val effectiveRecRoot = remember(config.recordingRootPath) {
            config.recordingRootPath.trim().takeIf { it.isNotEmpty() }?.let(::File) ?: RecordingStorage.root()
        }
        var avatarCacheUsage by remember { mutableStateOf<EmoteImages.AvatarCacheUsage?>(null) }
        var avatarCacheCleaning by remember { mutableStateOf(false) }
        var avatarCacheNotice by remember { mutableStateOf<String?>(null) }

        LaunchedEffect(effectiveRecRoot) {
            avatarCacheNotice = null
            avatarCacheUsage = withContext(Dispatchers.IO) {
                EmoteImages.inspectAvatarCacheUsage(effectiveRecRoot)
            }
        }

        val usage = avatarCacheUsage
        val legacyHint = if (usage != null && usage.legacyBytes > 0L) {
            tr("（含旧 C 盘 {0}）", Format.formatBytes(usage.legacyBytes))
        } else {
            ""
        }
        val usageText = when {
            avatarCacheNotice != null -> avatarCacheNotice!!
            usage == null -> tr("头像缓存存于录制盘同级 · 单类上限 64 MB 自动清理")
            usage.totalFiles == 0 -> tr("头像缓存（录制盘同级）· 当前 0 KB · 单类上限 64 MB 自动清理")
            else -> tr(
                "头像缓存（录制盘同级）· {0} 张 / {1}{2} · 单类上限 64 MB 自动清理",
                usage.totalFiles,
                Format.formatBytes(usage.totalBytes),
                legacyHint,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(AppleColors.SurfaceElevated.copy(alpha = 0.45f))
                .border(0.7.dp, AppleColors.HairlineBorder, RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = usageText,
                style = MaterialTheme.typography.bodySmall.merge(TabularNumberStyle),
                color = AppleColors.LabelSecondary,
                modifier = Modifier.weight(1f).padding(end = 10.dp),
            )
            DesktopSecondaryButton(
                onClick = {
                    if (avatarCacheCleaning) return@DesktopSecondaryButton
                    avatarCacheCleaning = true
                    cacheScope.launch {
                        try {
                            val report = withContext(Dispatchers.IO) { EmoteImages.clearAvatarCaches(effectiveRecRoot) }
                            avatarCacheUsage = withContext(Dispatchers.IO) { EmoteImages.inspectAvatarCacheUsage(effectiveRecRoot) }
                            avatarCacheNotice = when {
                                report.remainingFiles > 0 ->
                                    I18nCatalog.format(language, "已清理 {0} 张，另有 {1} 张正在占用未删除", report.deletedFiles, report.remainingFiles)
                                report.deletedFiles > 0 ->
                                    I18nCatalog.format(language, "已清理 {0} 张头像，释放 {1}", report.deletedFiles, Format.formatBytes(report.deletedBytes))
                                else -> I18nCatalog.tr(language, "当前头像缓存已为空")
                            }
                        } catch (e: Exception) {
                            avatarCacheNotice = I18nCatalog.format(
                                language,
                                "清理失败：{0}",
                                e.message ?: I18nCatalog.tr(language, "请稍后重试"),
                            )
                        } finally {
                            avatarCacheCleaning = false
                        }
                    }
                },
                enabled = !avatarCacheCleaning,
                modifier = Modifier.testTag("settings-danmaku-chat-clear-avatar-cache"),
            ) {
                Text(if (avatarCacheCleaning) tr("清理中…") else tr("清理缓存"))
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
                Text(tr("字号大小"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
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
                Text(tr("弹幕不透明度"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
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

        // 显示区域 / 聊天流高度
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (isChatMode) tr("聊天流垂直高度") else tr("弹幕显示区域"),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = if (isChatMode) {
                        tr("当前占右侧画面高度 {0}", formatDanmakuAreaReadout(safeStyle.areaRatio, language))
                    } else {
                        tr("当前占用画面上方 {0}", formatDanmakuAreaReadout(safeStyle.areaRatio, language))
                    },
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
                        label = tr(label),
                        modifier = Modifier.testTag("settings-danmaku-area-$label"),
                    )
                }
            }
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        // 滚动速度 / 上推节奏
        val travelSecNum = String.format(Locale.ROOT, "%.1f", DanmakuLayout.travelMillisFor(safeStyle.speedFactor) / 1000.0)
        val chatStaySecNum = String.format(
            Locale.ROOT,
            "%.0f",
            (DanmakuChatLayout.BASE_WINDOW_MILLIS / safeStyle.speedFactor.toDouble()).coerceIn(8_000.0, 45_000.0) / 1000.0,
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (isChatMode) tr("聊天流上推节奏") else tr("弹幕滚动速度"),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = if (isChatMode) {
                        tr("{0} · 停留 {1} 秒", formatDanmakuScaleFactor(safeStyle.speedFactor), chatStaySecNum)
                    } else {
                        tr("{0} · 滚屏 {1} 秒", formatDanmakuScaleFactor(safeStyle.speedFactor), travelSecNum)
                    },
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
                Text(
                    text = if (isChatMode) tr("显示常规聊天与礼物弹幕") else tr("显示常规滚动弹幕"),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = if (isChatMode) {
                        tr("同步控制播放器预览与硬压制中的右侧聊天与礼物消息")
                    } else {
                        tr("同步控制播放器预览与弹幕硬压制中的普通滚动弹幕轨")
                    },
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
                Text(tr("显示醒目留言（SC 悬浮卡）"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    tr("开启后可独立调整 SC 大小与四边贴边位置，同步作用于预览与硬压制"),
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (safeStyle.showSuperChat && safeStyle.hasCustomSuperChatLayout) {
                    DesktopSecondaryButton(
                        onClick = { updateStyle(safeStyle.resetSuperChatLayout()) },
                        modifier = Modifier.testTag("settings-sc-pos-reset"),
                    ) {
                        Text(tr("恢复默认"))
                    }
                }
                DesktopSwitch(
                    checked = safeStyle.showSuperChat,
                    onCheckedChange = { updateStyle(safeStyle.copy(showSuperChat = it)) },
                    modifier = Modifier.testTag("settings-danmaku-show-sc"),
                )
            }
        }

        if (safeStyle.showSuperChat) {
            val scScale = safeStyle.effectiveSuperChatScale
            val scScalePct = (scScale * 100f).roundToInt()
            val scScaleReadout = if (safeStyle.hasCustomSuperChatScale) {
                tr("{0}% · 独立", scScalePct)
            } else {
                tr("{0}% · 跟随弹幕", scScalePct)
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(tr("SC 大小"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        text = scScaleReadout,
                        style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                        fontWeight = FontWeight.SemiBold,
                        color = AppleColors.Accent,
                    )
                }
                SettingsDanmakuSlider(
                    value = scScale,
                    valueRange = DanmakuStyleConfig.MIN_SC_SCALE..DanmakuStyleConfig.MAX_SC_SCALE,
                    onValueChange = { raw ->
                        val stepped = ((raw * 20f).roundToInt() / 20f)
                            .coerceIn(DanmakuStyleConfig.MIN_SC_SCALE, DanmakuStyleConfig.MAX_SC_SCALE)
                        updateStyle(safeStyle.copy(superChatScale = stepped))
                    },
                    modifier = Modifier.testTag("settings-sc-scale-slider"),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(0.75f to "75%", 1.0f to "100%", 1.25f to "125%", 1.5f to "150%").forEach { (preset, label) ->
                        DesktopFilterPill(
                            selected = safeStyle.hasCustomSuperChatScale && abs(scScale - preset) < 0.025f,
                            onClick = { updateStyle(safeStyle.copy(superChatScale = preset)) },
                            label = label,
                            modifier = Modifier.testTag("settings-sc-scale-preset-$label"),
                        )
                    }
                    if (safeStyle.hasCustomSuperChatScale) {
                        DesktopFilterPill(
                            selected = false,
                            onClick = { updateStyle(safeStyle.copy(superChatScale = null)) },
                            label = tr("跟随弹幕"),
                            modifier = Modifier.testTag("settings-sc-scale-follow"),
                        )
                    }
                }
            }

            val activeScCorner = safeStyle.matchedSuperChatCorner()
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(tr("醒目留言 SC 默认位置"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(
                            tr("点选预设可 0px 贴合四角，也可直接在上方预览框拖动 SC 或拽角缩放"),
                            style = MaterialTheme.typography.bodySmall,
                            color = AppleColors.LabelSecondary,
                        )
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    com.liverec.desktop.data.SuperChatCornerPreset.entries.forEach { corner ->
                        DesktopFilterPill(
                            label = I18nCatalog.tr(language, corner.label),
                            selected = activeScCorner == corner,
                            onClick = { updateStyle(safeStyle.withSuperChatCorner(corner)) },
                            modifier = Modifier.testTag("settings-sc-corner-${corner.id}"),
                        )
                    }
                }
            }
        }
    }

    // ---- 卡片 3：弹幕过滤与密度限流 ----
    val activeFilterCount = remember(safeFilter) { countActiveDanmakuFilters(safeFilter) }
    SettingsSection(
        title = if (activeFilterCount > 0) tr("弹幕过滤与密度限流（已启用 {0} 项）", activeFilterCount) else tr("弹幕过滤与密度限流"),
        icon = Icons.Default.FilterList,
        modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_SECTION_DANMAKU_FILTER),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = tr("过滤规则实时作用于播放器画面、高能弹幕密度条、剪辑预览及硬压制导出"),
                style = MaterialTheme.typography.bodySmall,
                color = AppleColors.LabelSecondary,
                modifier = Modifier.weight(1f).padding(end = 12.dp),
            )
            if (safeFilter != DanmakuFilterConfig()) {
                DesktopSecondaryButton(
                    onClick = { updateFilter(DanmakuFilterConfig()) },
                    modifier = Modifier.testTag("settings-danmaku-filter-reset"),
                ) {
                    Text(tr("重置过滤规则"))
                }
            }
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        // 允许显示类型
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(tr("允许显示的弹幕类型"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DesktopFilterPill(
                    selected = safeFilter.allowChat,
                    onClick = { updateFilter(safeFilter.copy(allowChat = !safeFilter.allowChat)) },
                    label = tr("普通聊天"),
                )
                DesktopFilterPill(
                    selected = safeFilter.allowGift,
                    onClick = { updateFilter(safeFilter.copy(allowGift = !safeFilter.allowGift)) },
                    label = tr("送礼打赏"),
                )
                DesktopFilterPill(
                    selected = safeFilter.allowSuperChat,
                    onClick = { updateFilter(safeFilter.copy(allowSuperChat = !safeFilter.allowSuperChat)) },
                    label = tr("醒目留言 SC"),
                )
                DesktopFilterPill(
                    selected = safeFilter.allowMember,
                    onClick = { updateFilter(safeFilter.copy(allowMember = !safeFilter.allowMember)) },
                    label = tr("舰长/会员"),
                )
                DesktopFilterPill(
                    selected = safeFilter.allowOther,
                    onClick = { updateFilter(safeFilter.copy(allowOther = !safeFilter.allowOther)) },
                    label = tr("其他类型"),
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
            label = tr("关键词屏蔽（中英文逗号或换行分隔，不区分大小写）"),
            placeholder = tr("例如：剧透, 广告, 刷屏词"),
            supportingText = if (safeFilter.blockedKeywords.isNotEmpty()) {
                tr("当前已启用 {0} 个屏蔽关键词", safeFilter.blockedKeywords.size)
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
            label = tr("正则表达式屏蔽（每行一条，支持 {m,n} 量词，自动拦截高危 ReDoS 正则）"),
            placeholder = tr("例如：^打卡\\d+$\n免费领.*福利"),
            isError = invalidRegexes.isNotEmpty(),
            supportingText = when {
                invalidRegexes.isNotEmpty() ->
                    tr("无效或存在 ReDoS 风险的正则（已安全忽略）：{0}", invalidRegexes.joinToString(tr("、")))
                parsedRegexes.isNotEmpty() ->
                    tr("当前已生效 {0} 条正则规则", parsedRegexes.size)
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
                text = tr("请修正以上 {0} 条无效正则，其余合法规则仍正常生效。", invalidRegexes.size),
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
            label = tr("屏蔽用户 / UID（逗号或换行分隔，支持用户名、纯数字 UID 或 uid:12345）"),
            placeholder = tr("例如：刷屏小号, 123456, uid:998877"),
            supportingText = if (safeFilter.blockedUsers.isNotEmpty()) {
                tr("当前已屏蔽 {0} 个用户或 UID", safeFilter.blockedUsers.size)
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
                Text(tr("弹幕刷屏去重与折叠 (xN)"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    tr("合并时间窗内连续重复的普通弹幕并标注 (xN)；礼物与 SC 单独保留"),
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
                val windowSec = tr("{0} 秒", String.format(Locale.ROOT, "%.1f", safeFilter.duplicateWindowMillis / 1000.0))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(tr("重复弹幕合并时间窗"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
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
                            label = tr("{0} 秒", ms / 1000L),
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
                Text(tr("屏蔽纯表情弹幕"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    tr("过滤仅由平台表情包、[表情] 或纯 Unicode Emoji 组成且不含正文的弹幕"),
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
                Text(tr("屏蔽纯符号弹幕"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    tr("过滤 ???、...、！！！ 等纯标点空白刷屏；保留 666、www、哈哈 等含字母数字或汉字的弹幕"),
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
            Text(tr("字数范围限制（0 或留空表示不限）"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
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
                    label = tr("最小字数"),
                    placeholder = tr("不限 (0)"),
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
                    label = tr("最大字数"),
                    placeholder = tr("不限 (0)"),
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
                    Text(tr("每秒弹幕密度上限"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        tr("限制高能时刻每秒普通弹幕最大条数以防画面被遮满；醒目留言（SC）豁免限流"),
                        style = MaterialTheme.typography.bodySmall,
                        color = AppleColors.LabelSecondary,
                    )
                }
                Text(
                    text = if (safeFilter.maxPerSecond <= 0) tr("不限") else tr("{0} 条/秒", safeFilter.maxPerSecond),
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
                    val label = if (limit == 0) tr("不限") else tr("{0}条/秒", limit)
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
    scrollState: ScrollState? = null,
    scrollToReplayCleanup: Boolean = false,
    onConsumedScrollToReplayCleanup: () -> Unit = {},
    onStartStorageGuide: (() -> Unit)? = null,
) {
    val coroutineScope = rememberCoroutineScope()
    val language = LocalAppLanguage.current
    var isCleaningNow by remember { mutableStateOf(false) }

    SettingsSection(
        title = tr("文件存储与自动清理"),
        icon = Icons.Default.Folder,
        modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_SECTION_STORAGE_CLEANUP),
        trailing = onStartStorageGuide?.let { start ->
            { InlineGuideTrigger(onClick = start) }
        },
    ) {
        // 录制落盘目录
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tr("录制文件存储根目录"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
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
                            dialogTitle = I18nCatalog.tr(language, "选择录播保存目录")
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
                                    onSnackbar(I18nCatalog.tr(language, "已更改录制保存目录"))
                                }
                            }
                        }
                    },
                ) {
                    Text(tr("更改目录"))
                }

                DesktopSecondaryButton(
                    onClick = { DesktopUtils.openDirectory(File(config.recordingRootPath)) },
                ) {
                    Text(tr("打开"))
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
                Text(tr("自动清理防爆盘机制"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    tr("超出设定占用空间或保存时间上限时，自动从最旧的历史录播开始清理"),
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
                        tr("录像最大占用空间上限"),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f).padding(end = 16.dp),
                    )
                    DesktopDropdown(
                        options = CleanupPolicy.SIZE_CHOICES,
                        selected = config.cleanup.maxTotalBytes,
                        labelFor = { bytes -> if (bytes == 0L) I18nCatalog.tr(language, "不限制") else Format.formatBytes(bytes) },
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
                        tr("录像最长保留天数"),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f).padding(end = 16.dp),
                    )
                    DesktopDurationPicker(
                        selected = config.cleanup.maxAgeDays,
                        presets = CleanupPolicy.AGE_CHOICES,
                        minValue = 1,
                        maxValue = CleanupPolicy.MAX_AGE_DAYS,
                        unit = DurationUnit.DAYS,
                        step = 1,
                        largeStep = 7,
                        customSeedValue = 30,
                        labelFor = { days ->
                            if (days <= 0) I18nCatalog.tr(language, "不限制")
                            else I18nCatalog.format(language, "{0} 天", days)
                        },
                        onSelect = { days ->
                            MonitorHost.store.updateConfig { it.copy(cleanup = it.cleanup.copy(maxAgeDays = days)) }
                        },
                        modifier = Modifier.width(144.dp).testTag("settings-cleanup-max-age"),
                    )
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(tr("立即执行清理"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(
                            if (config.replayCleanup.effective) {
                                tr("仅清理完整录播（即时回放由独立配额管理），自动跳过永久保留与受保护场次")
                            } else {
                                tr("仅清理已结束且未受「永久保留」与切片保护的过期录播")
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
                                        onError(
                                            I18nCatalog.format(
                                                language,
                                                "清理完成 {0} 场，另有 {1} 项失败。请查看系统运行日志并检查文件权限。",
                                                report.deletedCount,
                                                report.failures.size,
                                            ),
                                        )
                                    } else if (report.deletedCount > 0) {
                                        onSnackbar(
                                            I18nCatalog.format(
                                                language,
                                                "清理完成：删除 {0} 场，释放 {1}",
                                                report.deletedCount,
                                                Format.formatBytes(report.deletedBytes),
                                            ),
                                        )
                                    } else {
                                        onSnackbar(I18nCatalog.tr(language, "当前没有超出上限的旧录播"))
                                    }
                                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                    throw cancelled
                                } catch (error: Exception) {
                                    onError(
                                        I18nCatalog.format(
                                            language,
                                            "清理失败：{0}",
                                            error.message ?: I18nCatalog.tr(language, "请查看系统运行日志"),
                                        ),
                                    )
                                } finally {
                                    isCleaningNow = false
                                }
                            }
                        },
                    ) {
                        if (isCleaningNow) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(tr("清理中…"))
                        } else {
                            Text(tr("立即清理"))
                        }
                    }
                }
            }
        }
    }

    FileNamingSettingsSection(
        config = config,
        onSnackbar = onSnackbar,
    )

    ReplayCleanupSettingsSection(
        config = config,
        onSnackbar = onSnackbar,
        onError = onError,
        scrollState = scrollState,
        scrollToSelf = scrollToReplayCleanup,
        onConsumedScrollToSelf = onConsumedScrollToReplayCleanup,
    )

    SettingsSection(
        title = tr("FFmpeg 后处理与 GPU 硬件加速"),
        icon = Icons.Default.LocalFireDepartment,
        modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_SECTION_FFMPEG_GPU),
    ) {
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
                Text(tr("FFmpeg 可执行文件路径"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    text = tr("当前实际解析：{0}", resolved),
                    style = MaterialTheme.typography.bodySmall.merge(TabularNumberStyle),
                    color = AppleColors.LabelSecondary,
                )
            }

            DesktopPrimaryButton(
                onClick = onProbeGpu,
                enabled = !probingGpu,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_GPU_PROBE_BUTTON),
            ) {
                if (probingGpu) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(tr("探测中…"))
                } else {
                    Icon(imageVector = Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(tr("探测 GPU 编码器"))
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
                label = tr("自定义 ffmpeg.exe 路径（留空或填 ffmpeg 自动探测）"),
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            DesktopSecondaryButton(
                enabled = ffmpegDraft.trim() != config.ffmpegPath,
                modifier = Modifier.padding(bottom = 2.dp),
                onClick = {
                    val trimmed = ffmpegDraft.trim()
                    MonitorHost.store.updateConfig { it.copy(ffmpegPath = trimmed) }
                    onSnackbar(I18nCatalog.tr(language, "已更新 FFmpeg 路径配置"))
                },
            ) {
                Text(tr("应用"))
            }
            DesktopSecondaryButton(
                onClick = {
                    val chooser = JFileChooser().apply {
                        dialogTitle = I18nCatalog.tr(language, "选择 ffmpeg 可执行文件")
                        fileSelectionMode = JFileChooser.FILES_ONLY
                        fileFilter = javax.swing.filechooser.FileNameExtensionFilter(I18nCatalog.tr(language, "可执行文件 (*.exe)"), "exe")
                        val cur = File(ffmpegDraft)
                        if (cur.parentFile?.exists() == true) currentDirectory = cur.parentFile
                    }
                    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                        val selected = chooser.selectedFile.absolutePath
                        ffmpegDraft = selected
                        MonitorHost.store.updateConfig { it.copy(ffmpegPath = selected) }
                        onSnackbar(I18nCatalog.format(language, "已更新 FFmpeg 路径：{0}", chooser.selectedFile.name))
                    }
                },
            ) {
                Text(tr("浏览"))
            }
            DesktopSecondaryButton(
                onClick = {
                    coroutineScope.launch {
                        val defaultPath = withContext(Dispatchers.IO) { MonitorConfig.defaultFfmpegPath() }
                        ffmpegDraft = defaultPath
                        MonitorHost.store.updateConfig { it.copy(ffmpegPath = defaultPath) }
                        onSnackbar(I18nCatalog.tr(language, "已恢复默认 FFmpeg 路径"))
                    }
                },
            ) {
                Text(tr("默认"))
            }
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tr("视频导出与弹幕压制硬件加速"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    tr("控制成片导出与弹幕硬压制使用的编码后端；硬件失败时自动回退 CPU"),
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }

            val hwAutoLabel = tr("自动探测")
            val hwCpuLabel = tr("仅 CPU (x264)")
            val hwOptions = remember(hwAutoLabel, hwCpuLabel) {
                listOf(
                    "auto" to hwAutoLabel,
                    "nvenc" to "NVIDIA NVENC",
                    "qsv" to "Intel QuickSync",
                    "amf" to "AMD AMF",
                    "none" to hwCpuLabel,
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
                            text = tr("当前环境已就绪：检测到 {0}（编码器参数 {1}），已支持高速弹幕硬压制", enc.displayName, enc.codecName),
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
                Text(tr("录播结束自动转封装 MP4"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    tr("单场直播结束后自动调用 FFmpeg 将全部 FLV 分段无损拼接为单个 MP4 文件"),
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
                Text(tr("转封装完成后删除原始 FLV 分段"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    tr("节省硬盘空间；若转封装失败则源文件将被保留不会误删"),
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FileNamingSettingsSection(
    config: MonitorConfig,
    onSnackbar: (String) -> Unit,
) {
    val language = LocalAppLanguage.current
    val useZhTokens = language == com.liverec.desktop.ui.i18n.AppLanguage.ZH_CN ||
        language == com.liverec.desktop.ui.i18n.AppLanguage.ZH_TW
    var sessionDraft by remember(config.sessionDirNameTemplate) { mutableStateOf(config.sessionDirNameTemplate) }
    var exportDraft by remember(config.exportFileNameTemplate) { mutableStateOf(config.exportFileNameTemplate) }

    val sampleAtMillis = remember {
        java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.DECEMBER, 26, 21, 30, 45)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
    val sampleAnchor = if (useZhTokens) "示例主播" else "MeloCap"
    val sampleTitle = if (useZhTokens) "今晚冲分" else "RankedStream"
    val samplePlatform = if (useZhTokens) "B站" else "Bilibili"
    val sampleQuality = if (useZhTokens) "原画" else "1080P"
    val sampleExportName = if (useZhTokens) "精彩高光" else "Highlight"

    val sessionPreview = remember(sessionDraft, useZhTokens) {
        FileNamingTemplate.renderSessionDirName(
            template = sessionDraft,
            anchorName = sampleAnchor,
            roomId = "21452505",
            title = sampleTitle,
            platformName = samplePlatform,
            qualityLabel = sampleQuality,
            atMillis = sampleAtMillis,
        )
    }
    val exportPreview = remember(exportDraft, useZhTokens) {
        FileNamingTemplate.renderExportFileName(
            template = exportDraft,
            name = sampleExportName,
            anchorName = sampleAnchor,
            roomId = "21452505",
            title = sampleTitle,
            platformName = samplePlatform,
            qualityLabel = sampleQuality,
            atMillis = sampleAtMillis,
        ) + ".mp4"
    }

    fun appendToken(current: String, token: String): String {
        val trimmed = current.trimEnd()
        val candidate = when {
            trimmed.isEmpty() -> token
            trimmed.endsWith("_") || trimmed.endsWith("-") || trimmed.endsWith(" ") -> "$trimmed$token"
            else -> "${trimmed}_$token"
        }
        return if (candidate.length <= FileNamingTemplate.MAX_TEMPLATE_LENGTH) candidate else current
    }

    @Composable
    fun localizedTokenLabel(labelKey: String): String = when (labelKey) {
        "日期" -> tr("日期")
        "时间" -> tr("时间")
        "主播名" -> tr("主播名")
        "房间号" -> tr("房间号")
        "标题" -> tr("标题")
        "平台" -> tr("平台")
        "画质" -> tr("画质")
        "名称" -> tr("名称")
        else -> labelKey
    }

    val sanitizedSession = FileNamingTemplate.sanitizeTemplate(
        sessionDraft,
        FileNamingTemplate.DEFAULT_SESSION_DIR_TEMPLATE,
    )
    val sanitizedExport = FileNamingTemplate.sanitizeTemplate(
        exportDraft,
        FileNamingTemplate.DEFAULT_EXPORT_FILE_TEMPLATE,
    )
    val hasChanges = sanitizedSession != config.sessionDirNameTemplate ||
        sanitizedExport != config.exportFileNameTemplate
    val isDefault = config.sessionDirNameTemplate == FileNamingTemplate.DEFAULT_SESSION_DIR_TEMPLATE &&
        config.exportFileNameTemplate == FileNamingTemplate.DEFAULT_EXPORT_FILE_TEMPLATE &&
        sessionDraft == FileNamingTemplate.DEFAULT_SESSION_DIR_TEMPLATE &&
        exportDraft == FileNamingTemplate.DEFAULT_EXPORT_FILE_TEMPLATE

    SettingsSection(
        title = tr("自定义文件命名格式"),
        icon = Icons.Default.Edit,
        modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_SECTION_FILE_NAMING),
    ) {
        Text(
            text = tr("仅定制录播场次文件夹名与导出作品文件名；场次内部视频、弹幕与字幕协议文件保持固定，确保媒体库与剪辑链路稳定"),
            style = MaterialTheme.typography.bodySmall,
            color = AppleColors.LabelSecondary,
        )

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DesktopTextField(
                value = sessionDraft,
                onValueChange = { sessionDraft = it.take(FileNamingTemplate.MAX_TEMPLATE_LENGTH) },
                label = tr("录播场次文件夹名"),
                placeholder = FileNamingTemplate.DEFAULT_SESSION_DIR_TEMPLATE,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FileNamingTemplate.SESSION_DIR_TOKENS.forEach { spec ->
                    val tokenText = if (useZhTokens) spec.zhToken else spec.enToken
                    DesktopFilterPill(
                        selected = sessionDraft.contains(spec.zhToken) || sessionDraft.contains(spec.enToken, ignoreCase = true),
                        label = "+ ${localizedTokenLabel(spec.labelKey)}",
                        onClick = { sessionDraft = appendToken(sessionDraft, tokenText) },
                    )
                }
            }
            Text(
                text = tr("实时预览：{0}", "$sampleAnchor/$sessionPreview/"),
                style = MaterialTheme.typography.bodySmall.merge(TabularNumberStyle),
                color = AppleColors.Accent,
            )
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DesktopTextField(
                value = exportDraft,
                onValueChange = { exportDraft = it.take(FileNamingTemplate.MAX_TEMPLATE_LENGTH) },
                label = tr("导出作品文件名（切片与剪辑成片）"),
                placeholder = FileNamingTemplate.DEFAULT_EXPORT_FILE_TEMPLATE,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FileNamingTemplate.EXPORT_FILE_TOKENS.forEach { spec ->
                    val tokenText = if (useZhTokens) spec.zhToken else spec.enToken
                    DesktopFilterPill(
                        selected = exportDraft.contains(spec.zhToken) || exportDraft.contains(spec.enToken, ignoreCase = true),
                        label = "+ ${localizedTokenLabel(spec.labelKey)}",
                        onClick = { exportDraft = appendToken(exportDraft, tokenText) },
                    )
                }
            }
            Text(
                text = tr("实时预览：{0}", exportPreview),
                style = MaterialTheme.typography.bodySmall.merge(TabularNumberStyle),
                color = AppleColors.Accent,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = tr("点击下方变量快速插入，非法字符与路径斜杠会自动清理"),
                style = MaterialTheme.typography.bodySmall,
                color = AppleColors.LabelSecondary,
                modifier = Modifier.weight(1f).padding(end = 12.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DesktopSecondaryButton(
                    enabled = !isDefault,
                    onClick = {
                        sessionDraft = FileNamingTemplate.DEFAULT_SESSION_DIR_TEMPLATE
                        exportDraft = FileNamingTemplate.DEFAULT_EXPORT_FILE_TEMPLATE
                        MonitorHost.store.updateConfig {
                            it.copy(
                                sessionDirNameTemplate = FileNamingTemplate.DEFAULT_SESSION_DIR_TEMPLATE,
                                exportFileNameTemplate = FileNamingTemplate.DEFAULT_EXPORT_FILE_TEMPLATE,
                            )
                        }
                        onSnackbar(I18nCatalog.tr(language, "已恢复默认文件命名模板"))
                    },
                ) {
                    Text(tr("恢复默认"))
                }
                DesktopPrimaryButton(
                    enabled = hasChanges,
                    onClick = {
                        sessionDraft = sanitizedSession
                        exportDraft = sanitizedExport
                        MonitorHost.store.updateConfig {
                            it.copy(
                                sessionDirNameTemplate = sanitizedSession,
                                exportFileNameTemplate = sanitizedExport,
                            )
                        }
                        onSnackbar(I18nCatalog.tr(language, "已保存文件命名模板"))
                    },
                ) {
                    Text(tr("保存命名模板"))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BilibiliAutoUploadSettingsSection(
    config: MonitorConfig,
    credentialRevision: Int,
    onSnackbar: (String) -> Unit,
) {
    val language = LocalAppLanguage.current
    val current = config.bilibiliUpload
    val hasUploadAuth = remember(credentialRevision) {
        com.liverec.desktop.upload.BilibiliUploader.extractUploadAuth(
            Credentials.cookieFor(com.liverec.desktop.platform.PlatformId.BILIBILI),
        ) != null
    }

    var copyright by remember(current.copyright) { mutableIntStateOf(current.copyright) }
    var tid by remember(current.tid) { mutableIntStateOf(current.tid) }
    var line by remember(current.line) { mutableStateOf(current.line) }
    var minDurationSeconds by remember(current.minDurationSeconds) { mutableIntStateOf(current.minDurationSeconds) }
    var titleTemplate by remember(current.titleTemplate) { mutableStateOf(current.titleTemplate) }
    var sourceTemplate by remember(current.sourceTemplate) { mutableStateOf(current.sourceTemplate) }
    var tags by remember(current.tags) { mutableStateOf(current.tags) }
    var descTemplate by remember(current.descTemplate) { mutableStateOf(current.descTemplate) }
    var versionMode by remember(current.versionMode) { mutableStateOf(current.versionMode) }
    var dualPublishMode by remember(current.dualPublishMode) { mutableStateOf(current.dualPublishMode) }

    val selectedPartition = remember(tid) {
        com.liverec.desktop.upload.BilibiliUploader.PRESET_PARTITIONS.firstOrNull { it.tid == tid }
            ?: com.liverec.desktop.upload.BilibiliUploader.PRESET_PARTITIONS.first()
    }
    val selectedLine = remember(line) {
        com.liverec.desktop.upload.BilibiliUploader.LINES.firstOrNull { it.id == line }
            ?: com.liverec.desktop.upload.BilibiliUploader.LINES.first()
    }
    val draftConfig = BilibiliUploadConfig(
        autoUploadEnabled = current.autoUploadEnabled,
        copyright = copyright,
        sourceTemplate = sourceTemplate,
        tid = tid,
        titleTemplate = titleTemplate,
        tags = tags,
        descTemplate = descTemplate,
        line = line,
        minDurationSeconds = minDurationSeconds,
        uploadCover = current.uploadCover,
        versionMode = versionMode,
        dualPublishMode = dualPublishMode,
        fallbackToCleanOnBurnFailure = current.fallbackToCleanOnBurnFailure,
    ).sanitized()
    val hasPendingChanges = draftConfig != current

    SettingsSection(
        title = tr("B 站自动投稿设置"),
        icon = Icons.Default.CloudUpload,
        modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_SECTION_BILIBILI_UPLOAD),
    ) {
        Text(
            text = tr("录制或转封装完成后自动按模板分片上传至 B 站（不会删除本地录像）；也可在单主播设置里按房间覆写"),
            style = MaterialTheme.typography.bodySmall,
            color = AppleColors.LabelSecondary,
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(if (hasUploadAuth) AppleColors.AccentSoft else AppleColors.SystemRed.copy(alpha = 0.10f))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = if (hasUploadAuth) Icons.Default.CheckCircle else Icons.Default.Warning,
                contentDescription = null,
                tint = if (hasUploadAuth) AppleColors.Accent else AppleColors.DangerText,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = if (hasUploadAuth) {
                    tr("B 站投稿凭证已就绪")
                } else {
                    tr("请先在上方 B 站账号处重新扫码登录以获取投稿凭证")
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (hasUploadAuth) AppleColors.Accent else AppleColors.DangerText,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tr("全局自动投稿开关"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    tr("开启后，所有继承全局配置的主播在录播完成后自动加入 B 站投稿队列"),
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }
            DesktopSwitch(
                checked = current.autoUploadEnabled,
                onCheckedChange = { enabled ->
                    MonitorHost.store.updateConfig {
                        it.copy(bilibiliUpload = it.bilibiliUpload.copy(autoUploadEnabled = enabled))
                    }
                },
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tr("自动上传场次封面"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    tr("若场次目录存在封面图，投稿时自动上传为视频封面"),
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }
            DesktopSwitch(
                checked = current.uploadCover,
                onCheckedChange = { enabled ->
                    MonitorHost.store.updateConfig {
                        it.copy(bilibiliUpload = it.bilibiliUpload.copy(uploadCover = enabled))
                    }
                },
            )
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(tr("自动投稿版本"), fontSize = 12.sp, color = AppleColors.LabelSecondary)
            DesktopDropdown(
                options = com.liverec.desktop.data.BilibiliUploadVersionMode.entries,
                selected = versionMode,
                labelFor = { mode ->
                    when (mode) {
                        com.liverec.desktop.data.BilibiliUploadVersionMode.CLEAN_ONLY -> I18nCatalog.tr(language, "仅纯净版")
                        com.liverec.desktop.data.BilibiliUploadVersionMode.DANMAKU_ONLY -> I18nCatalog.tr(language, "仅弹幕版")
                        com.liverec.desktop.data.BilibiliUploadVersionMode.DUAL_DANMAKU_FIRST -> I18nCatalog.tr(language, "弹幕版 + 纯净版（P1 弹幕）")
                        com.liverec.desktop.data.BilibiliUploadVersionMode.DUAL_CLEAN_FIRST -> I18nCatalog.tr(language, "纯净版 + 弹幕版（P1 纯净）")
                    }
                },
                onSelect = { versionMode = it },
                modifier = Modifier.fillMaxWidth(),
            )
            if (versionMode.needsDanmaku) {
                Text(
                    text = if (versionMode.isDual) {
                        tr("录播完成后将按全局弹幕模式自动压制弹幕版；若整场零弹幕则自动跳过压制仅上传纯净版")
                    } else {
                        tr("录播完成后将按全局弹幕模式自动压制弹幕版；若整场零弹幕，开启下方回退开关时仅上传纯净版，关闭则跳过投稿")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }
        }

        if (versionMode.isDual) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr("双版发布方式"), fontSize = 12.sp, color = AppleColors.LabelSecondary)
                DesktopSegmentedControl(
                    options = com.liverec.desktop.data.BilibiliDualPublishMode.entries,
                    selected = dualPublishMode,
                    labelFor = { mode ->
                        if (mode == com.liverec.desktop.data.BilibiliDualPublishMode.MULTI_PART) {
                            I18nCatalog.tr(language, "同稿双 P")
                        } else {
                            I18nCatalog.tr(language, "分两稿发布")
                        }
                    },
                    onSelect = { dualPublishMode = it },
                    fillWidth = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (versionMode.needsDanmaku) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(tr("压制失败回退纯净版"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        tr("开启后，若弹幕硬压制异常失败，自动改为上传纯净版避免漏稿"),
                        style = MaterialTheme.typography.bodySmall,
                        color = AppleColors.LabelSecondary,
                    )
                }
                DesktopSwitch(
                    checked = current.fallbackToCleanOnBurnFailure,
                    onCheckedChange = { enabled ->
                        MonitorHost.store.updateConfig {
                            it.copy(bilibiliUpload = it.bilibiliUpload.copy(fallbackToCleanOnBurnFailure = enabled))
                        }
                    },
                )
            }
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr("稿件类型"), fontSize = 12.sp, color = AppleColors.LabelSecondary)
                DesktopSegmentedControl(
                    options = listOf(2, 1),
                    selected = copyright,
                    labelFor = { code ->
                        if (code == 1) I18nCatalog.tr(language, "自制") else I18nCatalog.tr(language, "转载")
                    },
                    onSelect = { copyright = it },
                    fillWidth = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr("投稿分区"), fontSize = 12.sp, color = AppleColors.LabelSecondary)
                DesktopDropdown(
                    options = com.liverec.desktop.upload.BilibiliUploader.PRESET_PARTITIONS,
                    selected = selectedPartition,
                    labelFor = { "${I18nCatalog.tr(language, it.name)} (${it.tid})" },
                    onSelect = { tid = it.tid },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr("上传线路"), fontSize = 12.sp, color = AppleColors.LabelSecondary)
                DesktopDropdown(
                    options = com.liverec.desktop.upload.BilibiliUploader.LINES,
                    selected = selectedLine,
                    labelFor = { I18nCatalog.tr(language, it.label) },
                    onSelect = { line = it.id },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr("最短可投稿时长"), fontSize = 12.sp, color = AppleColors.LabelSecondary)
                val durChoices = remember { listOf(0, 60, 180, 300, 600) }
                DesktopDropdown(
                    options = durChoices,
                    selected = durChoices.firstOrNull { it == minDurationSeconds } ?: 60,
                    labelFor = { sec ->
                        if (sec == 0) I18nCatalog.tr(language, "不限制")
                        else I18nCatalog.format(language, "{0} 秒", sec)
                    },
                    onSelect = { minDurationSeconds = it },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        DesktopTextField(
            value = titleTemplate,
            onValueChange = { titleTemplate = it.take(100) },
            label = tr("默认标题模板"),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (copyright == 2) {
            DesktopTextField(
                value = sourceTemplate,
                onValueChange = { sourceTemplate = it.take(200) },
                label = tr("默认转载来源模板"),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        DesktopTextField(
            value = tags,
            onValueChange = { tags = it.take(200) },
            label = tr("标签（逗号分隔，最多 10 个）"),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        DesktopTextField(
            value = descTemplate,
            onValueChange = { descTemplate = it.take(1000) },
            label = tr("默认简介模板"),
            singleLine = false,
            minLines = 2,
            maxLines = 3,
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            DesktopPrimaryButton(
                enabled = hasPendingChanges,
                onClick = {
                    MonitorHost.store.updateConfig { it.copy(bilibiliUpload = draftConfig) }
                    onSnackbar(I18nCatalog.tr(language, "已保存 B 站投稿配置"))
                },
            ) {
                Text(tr("保存投稿配置"))
            }
        }
    }
}

@Composable
private fun ReplayCleanupSettingsSection(
    config: MonitorConfig,
    onSnackbar: (String) -> Unit,
    onError: (String) -> Unit,
    scrollState: ScrollState? = null,
    scrollToSelf: Boolean = false,
    onConsumedScrollToSelf: () -> Unit = {},
) {
    val coroutineScope = rememberCoroutineScope()
    val language = LocalAppLanguage.current
    var isCleaningReplayNow by remember { mutableStateOf(false) }
    var replayCleanupFeedback by remember { mutableStateOf<String?>(null) }
    var sectionTopPx by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(config.replayCleanup) {
        replayCleanupFeedback = null
    }
    LaunchedEffect(scrollToSelf, scrollState) {
        if (!scrollToSelf || scrollState == null) return@LaunchedEffect
        try {
            snapshotFlow { sectionTopPx }.filterNotNull().first()
            withFrameNanos {}
            val targetY = (sectionTopPx ?: 0).coerceAtLeast(0)
            scrollState.animateScrollTo(
                value = targetY,
                animationSpec = tween(durationMillis = AppMotion.PageEnterMs, easing = AppMotion.EaseOutFluid),
            )
            val settledY = (sectionTopPx ?: targetY).coerceAtLeast(0)
            val finalTarget = if (scrollState.maxValue != Int.MAX_VALUE) {
                settledY.coerceAtMost(scrollState.maxValue)
            } else {
                settledY
            }
            if (scrollState.value != finalTarget) {
                scrollState.animateScrollTo(
                    value = finalTarget,
                    animationSpec = tween(durationMillis = AppMotion.QuickDurationMs, easing = AppMotion.EaseOutFluid),
                )
            }
        } finally {
            onConsumedScrollToSelf()
        }
    }

    SettingsSection(
        title = tr("即时回放空间清理"),
        icon = Icons.Default.DeleteSweep,
        modifier = Modifier
            .testTag("settings-replay-cleanup-section")
            .guideAnchor(GuideAnchorId.SETTINGS_SECTION_REPLAY_CLEANUP)
            .onGloballyPositioned { coords ->
                sectionTopPx = coords.positionInParent().y.roundToInt()
            },
    ) {
        ReplaySettingRow(
            label = tr("独立配额与自动清理"),
            description = tr("给即时回放单独定空间上限，每次回放存完自动轻量自查，不挤占完整录播空间"),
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
                    label = tr("回放最多占多少空间"),
                    description = tr("超出后按策略自动腾空间；设为「不限制」则仅按保留天数清理"),
                ) {
                    DesktopDropdown(
                        options = ReplayCleanupPolicy.MAX_BYTES_CHOICES,
                        selected = config.replayCleanup.maxTotalBytes,
                        labelFor = { bytes ->
                            val clean = bytes.coerceAtLeast(0L)
                            when {
                                clean == 0L -> I18nCatalog.tr(language, "不限制")
                                clean % ReplayCleanupPolicy.GB == 0L -> "${clean / ReplayCleanupPolicy.GB} GB"
                                else -> String.format(Locale.ROOT, "%.1f GB", clean.toDouble() / ReplayCleanupPolicy.GB)
                            }
                        },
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
                    label = tr("回放最多留几天"),
                    description = tr("早于设定天数的旧回放会自动清理；设为「不限制」则仅按空间上限清理"),
                ) {
                    DesktopDurationPicker(
                        selected = config.replayCleanup.maxAgeDays,
                        presets = ReplayCleanupPolicy.MAX_AGE_DAYS_CHOICES,
                        minValue = 1,
                        maxValue = ReplayCleanupPolicy.MAX_AGE_DAYS,
                        unit = DurationUnit.DAYS,
                        step = 1,
                        largeStep = 7,
                        customSeedValue = ReplayCleanupPolicy.DEFAULT_MAX_AGE_DAYS,
                        labelFor = { days ->
                            val clean = days.coerceIn(0, ReplayCleanupPolicy.MAX_AGE_DAYS)
                            if (clean == 0) I18nCatalog.tr(language, "不限制")
                            else I18nCatalog.format(language, "{0} 天", clean)
                        },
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
                        tr("空间上限与保留天数均为「不限制」，独立回放清理暂未生效"),
                        style = MaterialTheme.typography.bodySmall,
                        color = AppleColors.WarningText,
                    )
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                ReplaySettingRow(
                    label = tr("空间满时优先留精彩片段"),
                    description = tr("空间紧张时先删低热度自动回放、尽量靠后清理手动保存片段；带手动书签、剪辑草稿和永久保留的片段永久跳过"),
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
                    label = tr("立即清理旧回放"),
                    description = replayCleanupFeedback
                        ?: tr("按上方独立配额立即检查并清理旧回放，自动跳过手动书签、剪辑草稿引用和永久保留片段"),
                ) {
                    DesktopSecondaryButton(
                        enabled = !isCleaningReplayNow && config.replayCleanup.effective,
                        onClick = {
                            isCleaningReplayNow = true
                            coroutineScope.launch {
                                try {
                                    val report = MonitorHost.runReplayCleanupNow()
                                    if (report.failures.isNotEmpty()) {
                                        val msg = I18nCatalog.format(
                                            language,
                                            "回放清理完成 {0} 条，另有 {1} 项失败。请查看系统运行日志并检查文件权限。",
                                            report.deletedCount,
                                            report.failures.size,
                                        )
                                        replayCleanupFeedback = msg
                                        onError(msg)
                                    } else if (report.deletedCount > 0) {
                                        val msg = I18nCatalog.format(
                                            language,
                                            "已清理 {0} 条回放，释放 {1}",
                                            report.deletedCount,
                                            Format.formatBytes(report.deletedBytes),
                                        )
                                        replayCleanupFeedback = msg
                                        onSnackbar(msg)
                                    } else {
                                        val msg = if (report.plan.protectedBytes > 0L && !report.plan.reachedTarget) {
                                            I18nCatalog.format(
                                                language,
                                                "无可清理回放（其余 {0} 受书签、草稿或永久保留保护）",
                                                Format.formatBytes(report.plan.protectedBytes),
                                            )
                                        } else {
                                            I18nCatalog.tr(language, "当前没有超出上限的旧回放")
                                        }
                                        replayCleanupFeedback = msg
                                        onSnackbar(msg)
                                    }
                                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                    throw cancelled
                                } catch (error: Exception) {
                                    val msg = I18nCatalog.format(
                                        language,
                                        "回放清理失败：{0}",
                                        error.message ?: I18nCatalog.tr(language, "请查看系统运行日志"),
                                    )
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
                            Text(tr("清理中…"))
                        } else {
                            Text(tr("立即清理旧回放"))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DanmakuChatPreviewStageContent(
    stageWidthPx: Int,
    stageHeightPx: Int,
    playheadMsProvider: () -> Long,
    style: DanmakuStyleConfig,
    adjustingSuperChat: Boolean,
    onStylePreview: (DanmakuStyleConfig) -> Unit,
    onStyleCommit: (DanmakuStyleConfig) -> Unit,
    onResetChat: () -> Unit,
    onResetSuperChat: () -> Unit,
) {
    val wPx = stageWidthPx.toFloat()
    val hPx = stageHeightPx.toFloat()
    if (wPx <= 1f || hPx <= 1f) return
    val isChatMode = style.displayMode == DanmakuDisplayMode.CHAT_STREAM
    val stageRect = remember(stageWidthPx, stageHeightPx) {
        androidx.compose.ui.geometry.Rect(0f, 0f, wPx, hPx)
    }
    val density = androidx.compose.ui.platform.LocalDensity.current

    if (isChatMode) {
        com.liverec.desktop.ui.components.DanmakuChatOverlay(
            items = emptyList(),
            playheadMsProvider = playheadMsProvider,
            viewportRect = stageRect,
            style = style,
            showSampleWhenEmpty = true,
        )
    } else if (style.showNormal) {
        val sampleFontPx = DanmakuLayout.fontSizeFor(hPx, style.fontScale)
        val sampleFontSp = with(density) { sampleFontPx.toSp() }
        val laneH = sampleFontPx * DanmakuLayout.LANE_SPACING
        val maxY = (hPx * style.areaRatio - sampleFontPx).coerceAtLeast(0f)
        val cues = listOf(
            Triple(tr("这波操作太帅了！"), 0.14f, 0.06f),
            Triple(tr("666666 终于等到了"), 0.48f, 0.24f),
            Triple(tr("哈哈哈哈哈前排围观"), 0.26f, 0.46f),
        )
        cues.forEachIndexed { idx, (label, xRatio, yRatio) ->
            val yPx = (DanmakuLayout.topMarginFor(sampleFontPx) + idx * laneH).coerceAtMost(maxY)
            if (yRatio <= style.areaRatio + 0.05f || idx == 0) {
                Text(
                    text = label,
                    color = Color.White.copy(alpha = style.opacity),
                    fontSize = sampleFontSp,
                    fontWeight = FontWeight.Medium,
                    style = androidx.compose.ui.text.TextStyle(
                        shadow = androidx.compose.ui.graphics.Shadow(
                            color = Color.Black.copy(alpha = (0.85f * style.opacity).coerceIn(0f, 1f)),
                            offset = Offset(1f, 1f),
                            blurRadius = 3f,
                        ),
                    ),
                    maxLines = 1,
                    modifier = Modifier
                        .offset {
                            androidx.compose.ui.unit.IntOffset(
                                (wPx * xRatio).roundToInt(),
                                yPx.roundToInt(),
                            )
                        },
                )
            }
        }
    }

    if (style.showSuperChat) {
        val sampleUser = tr("示例观众")
        val sampleText = tr("拖动即可调整醒目留言 SC 显示位置")
        val sampleItems = remember(sampleUser, sampleText) {
            com.liverec.desktop.ui.player.samplePreviewSuperChats(sampleUser, sampleText)
        }
        val scMetrics = remember(stageWidthPx, stageHeightPx, style) {
            DanmakuLayout.superChatMetricsFor(wPx, hPx, style)
        }
        val cardWidthPx = scMetrics.cardWidth.roundToInt().coerceAtLeast(1)
        val maxOffsetX = (stageWidthPx - cardWidthPx).coerceAtLeast(0)
        val offsetX = scMetrics.xLeft.roundToInt().coerceIn(0, maxOffsetX)
        var stackHeightPx by remember { mutableIntStateOf(0) }
        Box(modifier = Modifier.fillMaxSize()) {
            val maxStackOffsetY = (stageHeightPx - stackHeightPx).coerceAtLeast(0)
            val stackModifier = if (scMetrics.stackDownwards) {
                val offsetY = scMetrics.topMargin.roundToInt().coerceIn(0, maxStackOffsetY)
                Modifier
                    .align(Alignment.TopStart)
                    .onSizeChanged { stackHeightPx = it.height }
                    .offset { androidx.compose.ui.unit.IntOffset(offsetX, offsetY) }
            } else {
                val bottomOffset = scMetrics.bottomMargin.roundToInt().coerceIn(0, maxStackOffsetY)
                Modifier
                    .align(Alignment.BottomStart)
                    .onSizeChanged { stackHeightPx = it.height }
                    .offset { androidx.compose.ui.unit.IntOffset(offsetX, -bottomOffset) }
            }
            com.liverec.desktop.ui.player.WebSuperChatStack(
                activeSCs = sampleItems,
                metrics = scMetrics,
                opacity = style.opacity,
                modifier = stackModifier,
            )
        }
    }

    if (adjustingSuperChat && style.showSuperChat) {
        com.liverec.desktop.ui.components.SuperChatAdjustOverlay(
            viewportRect = stageRect,
            style = style,
            onStylePreview = onStylePreview,
            onStyleCommit = onStyleCommit,
            onReset = onResetSuperChat,
            showToolbar = false,
            compact = true,
        )
    } else if (isChatMode) {
        com.liverec.desktop.ui.components.DanmakuChatAdjustOverlay(
            viewportRect = stageRect,
            style = style,
            onStylePreview = onStylePreview,
            onStyleCommit = onStyleCommit,
            onReset = onResetChat,
            showToolbar = false,
            compact = true,
        )
    }
}

@Composable
private fun PlatformsSettingsTab(
    config: MonitorConfig,
    credentialRevision: Int,
    onSnackbar: (String) -> Unit,
    onError: (String) -> Unit,
    onStartPlatformsGuide: (() -> Unit)? = null,
) {
    val coroutineScope = rememberCoroutineScope()
    val language = LocalAppLanguage.current
    var pendingImport by remember { mutableStateOf<Pair<ImportedConfig, MergeOutcome>?>(null) }

    Box(modifier = Modifier.fillMaxWidth().guideAnchor(GuideAnchorId.SETTINGS_SECTION_PLATFORM_ACCOUNTS)) {
        PlatformAccountsSection(
            credentialRevision = credentialRevision,
            onSnackbar = onSnackbar,
            onError = onError,
        )
    }

    BilibiliAutoUploadSettingsSection(
        config = config,
        credentialRevision = credentialRevision,
        onSnackbar = onSnackbar,
    )

    SettingsSection(
        title = tr("移动端与跨设备数据互通 (备份与同步)"),
        icon = Icons.Default.SwapHoriz,
        modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_SECTION_CONFIG_TRANSFER),
        trailing = onStartPlatformsGuide?.let { start ->
            { InlineGuideTrigger(onClick = start) }
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tr("双端主播与监控配置互通"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    tr("与西瓜录制手机版使用同一配置格式。支持导出或导入 JSON 配置，去重合并房间列表"),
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
                            dialogTitle = I18nCatalog.tr(language, "保存配置文件到电脑")
                            selectedFile = File(RecordingStorage.root(), defaultName)
                            fileFilter = javax.swing.filechooser.FileNameExtensionFilter(I18nCatalog.tr(language, "配置文件 (*.json)"), "json")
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
                                    onSnackbar(I18nCatalog.format(language, "已导出 {0} 位主播配置到：{1}", currentStreamers.size, it))
                                }.onFailure {
                                    onError(I18nCatalog.format(language, "导出失败：{0}。请检查目标文件夹权限后重试。", it.message.orEmpty()))
                                }
                            }
                        }
                    },
                ) {
                    Icon(imageVector = Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(tr("导出配置 (JSON)"))
                }

                // 导入配置
                DesktopPrimaryButton(
                    onClick = {
                        val chooser = JFileChooser().apply {
                            dialogTitle = I18nCatalog.tr(language, "选择要导入的配置文件 (*.json)")
                            fileFilter = javax.swing.filechooser.FileNameExtensionFilter(I18nCatalog.tr(language, "配置文件 (*.json)"), "json")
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
                                        onError(I18nCatalog.tr(language, "无法解析该配置文件，请选择西瓜录制导出的 JSON 配置后重试。"))
                                    }
                                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                    throw cancelled
                                } catch (e: Exception) {
                                    onError(I18nCatalog.format(language, "导入失败：{0}。请检查文件格式与访问权限。", e.message.orEmpty()))
                                }
                            }
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                ) {
                    Icon(imageVector = Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(tr("从文件导入"))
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
                onSnackbar(
                    I18nCatalog.format(
                        language,
                        "导入成功！新增 {0} 位主播，跳过 {1} 位已存在主播",
                        mergedOutcome.added,
                        mergedOutcome.duplicates,
                    ),
                )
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
        title = tr("确认导入配置？"),
        confirmText = tr("确认导入"),
        dismissText = tr("取消"),
        onConfirm = onConfirm,
    ) {
        Text(
            text = if (preview.localCount > 0) {
                tr("将新增 {0} 位主播，跳过 {1} 位已存在主播（本机现有 {2} 位主播保留）。", preview.added, preview.duplicates, preview.localCount)
            } else {
                tr("将新增 {0} 位主播，跳过 {1} 位已存在主播。", preview.added, preview.duplicates)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = AppleColors.LabelPrimary,
        )
        if (imported.unreadableCount > 0) {
            Text(
                text = tr("注意：文件中有 {0} 位主播属于当前桌面端暂不支持的平台或格式有误，将被自动跳过。", imported.unreadableCount),
                style = MaterialTheme.typography.bodySmall,
                color = AppleColors.WarningText,
            )
        }
        Text(
            text = tr("安全保护：本机录制/FFmpeg/翻译软件路径、登录凭据，以及「自动清理 / 转封装后删原文件」开关会保持本机原设置不变。"),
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
    completedGuideTourIds: Set<String> = emptySet(),
    onStartGuideTour: ((GuideTourId, GuideStartSource) -> Unit)? = null,
) {
    val language = LocalAppLanguage.current
    SettingsSection(
        title = tr("界面外观与主题风格"),
        icon = Icons.Default.Palette,
        modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_SECTION_GENERAL_APPEARANCE),
        trailing = onStartGuideTour?.let { start ->
            { InlineGuideTrigger(onClick = { start(GuideTourId.POWER_USER_TIPS, GuideStartSource.SETTINGS_INLINE) }) }
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tr("主题风格模式"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    if (config.themeMode != "light") tr("当前为深色模式")
                    else tr("当前为浅色模式"),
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
                labelFor = { if (it == "dark") I18nCatalog.tr(language, "深色") else I18nCatalog.tr(language, "浅色") },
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

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tr("卡片 3D 动效与流光"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    tr("开启卡片悬浮 3D 倾角与边沿流光；若部分显卡出现卡片色块花屏或频闪，关闭此项可立即切为纯净平面样式"),
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }
            DesktopSwitch(
                checked = config.card3dEffectsEnabled,
                onCheckedChange = { v ->
                    MonitorHost.store.updateConfig { it.copy(card3dEffectsEnabled = v) }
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
                Text(tr("界面图形渲染引擎"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    tr("默认使用 Direct3D 硬件加速；如遇界面花屏、色块或频闪，可改用 OpenGL 或软件兼容模式（重启应用后生效）"),
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }
            val renderOptions = remember {
                listOf(
                    MonitorConfig.UI_RENDER_API_AUTO,
                    MonitorConfig.UI_RENDER_API_OPENGL,
                    MonitorConfig.UI_RENDER_API_SOFTWARE,
                )
            }
            val selectedRenderApi = if (config.uiRenderApi == MonitorConfig.UI_RENDER_API_DIRECT3D) {
                MonitorConfig.UI_RENDER_API_AUTO
            } else {
                config.uiRenderApi
            }
            DesktopSegmentedControl(
                options = renderOptions,
                selected = selectedRenderApi,
                labelFor = { mode ->
                    when (mode) {
                        MonitorConfig.UI_RENDER_API_OPENGL -> "OpenGL"
                        MonitorConfig.UI_RENDER_API_SOFTWARE -> I18nCatalog.tr(language, "软件兼容")
                        else -> I18nCatalog.tr(language, "自动 (D3D)")
                    }
                },
                onSelect = { mode ->
                    if (mode != selectedRenderApi) {
                        MonitorHost.store.updateConfig { it.copy(uiRenderApi = mode) }
                        onSnackbar(I18nCatalog.tr(language, "已保存渲染引擎设置，重启应用后生效"))
                    }
                },
                slotWidth = 96.dp,
            )
        }
    }

    GuideHubSection(
        completedTourIds = completedGuideTourIds,
        onStartTour = { tourId, source -> onStartGuideTour?.invoke(tourId, source) },
        onOpenUsage = onOpenUsage,
        modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_SECTION_GENERAL_GUIDE_HUB),
    )

    SettingsSection(
        title = tr("外部专业播放器与字幕挂载联动"),
        icon = Icons.Default.PlayCircle,
        modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_SECTION_GENERAL_PLAYER),
    ) {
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
                Text(tr("默认视频播放器程序 (EXE)"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    text = when {
                        config.customPlayerPath.isNotBlank() -> tr("自定义：{0}", config.customPlayerPath)
                        detectedPlayers.isNotEmpty() -> tr("自动探测到：{0} ({1})", detectedPlayers.first().name, detectedPlayers.first().exeFile.absolutePath)
                        else -> tr("未检测到 PotPlayer/VLC/mpv，将使用系统默认关联播放器打开")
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
                            onSnackbar(I18nCatalog.format(language, "已设为 {0}", detectedPlayers.first().name))
                        },
                    ) {
                        Text(tr("使用已探测"))
                    }
                }

                DesktopPrimaryButton(
                    onClick = {
                        val chooser = JFileChooser().apply {
                            dialogTitle = I18nCatalog.tr(language, "选择视频播放器可执行程序 (.exe)")
                            fileSelectionMode = JFileChooser.FILES_ONLY
                            fileFilter = javax.swing.filechooser.FileNameExtensionFilter(I18nCatalog.tr(language, "可执行文件 (*.exe)"), "exe")
                        }
                        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                            val selected = chooser.selectedFile.absolutePath
                            MonitorHost.store.updateConfig { it.copy(customPlayerPath = selected) }
                            onSnackbar(I18nCatalog.format(language, "已配置播放器：{0}", chooser.selectedFile.name))
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                ) {
                    Icon(imageVector = Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(tr("浏览选择"))
                }

                if (config.customPlayerPath.isNotBlank()) {
                    DesktopSecondaryButton(
                        onClick = {
                            MonitorHost.store.updateConfig { it.copy(customPlayerPath = "") }
                            onSnackbar(I18nCatalog.tr(language, "已重置为自动探测"))
                        },
                    ) {
                        Text(tr("重置"))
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
                Text(tr("播放录播时自动挂载 ASS 弹幕字幕"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    tr("启动 PotPlayer/VLC/mpv 时通过命令行注入同目录下的弹幕字幕文件，实现即时同屏弹幕回放"),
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

    SettingsSection(
        title = tr("桌面系统托盘与常驻行为"),
        icon = Icons.Default.DesktopWindows,
        modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_SECTION_GENERAL_TRAY),
    ) {
        val autoStartScope = rememberCoroutineScope()
        val autoStartAvailability = remember { WindowsAutoStart.availability() }
        val autoStartSupported = autoStartAvailability is WindowsAutoStart.Availability.Supported
        var updatingAutoStart by remember { mutableStateOf(false) }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tr("开机自启动（静默驻留系统托盘）"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    text = if (autoStartSupported) {
                        tr("登录 Windows 后自动在后台启动并驻留托盘，无需手动打开主窗口")
                    } else {
                        tr("当前为开发或便携脚本运行，安装桌面安装包版 MeloCap.exe 后可开启开机自启动")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }
            DesktopSwitch(
                checked = config.autoStartOnBoot,
                enabled = !updatingAutoStart && autoStartSupported,
                onCheckedChange = { v ->
                    updatingAutoStart = true
                    autoStartScope.launch {
                        val result = withContext(Dispatchers.IO) { WindowsAutoStart.setEnabled(v) }
                        result.onSuccess { applied ->
                            MonitorHost.store.updateConfig { it.copy(autoStartOnBoot = applied) }
                            onSnackbar(
                                if (applied) I18nCatalog.tr(language, "已开启开机自启动")
                                else I18nCatalog.tr(language, "已关闭开机自启动"),
                            )
                        }.onFailure { err ->
                            onSnackbar(I18nCatalog.format(language, "更新开机自启动失败：{0}", err.message.orEmpty()))
                        }
                        updatingAutoStart = false
                    }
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
                Text(tr("关闭主窗口时最小化至 Windows 系统托盘"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(tr("程序在后台持续挂机检测开播，双击托盘图标或右键菜单可唤醒主窗口"), style = MaterialTheme.typography.bodySmall, color = AppleColors.LabelSecondary)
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
                Text(tr("主播开播时发送系统气泡桌面通知"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(tr("后台检测到主播开播并自动开录时，通过 Windows 托盘弹出通知提醒"), style = MaterialTheme.typography.bodySmall, color = AppleColors.LabelSecondary)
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
                Text(tr("录制期间阻止系统睡眠"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    tr("有活跃录制时告诉 Windows 不要进入睡眠。屏幕仍可正常息屏，不影响录制"),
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

    SettingsSection(title = tr("关于与版本更新"), icon = Icons.Default.Info) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tr("当前版本 {0}", AppVersion.NAME), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    tr("检查云端是否有新版本发布"),
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DesktopSecondaryButton(onClick = onOpenUsage) {
                    Text(tr("使用方法"))
                }
                DesktopSecondaryButton(
                    enabled = !isCheckingUpdate,
                    onClick = onCheckUpdate,
                ) {
                    Text(if (isCheckingUpdate) tr("正在检查…") else tr("检查新版本"))
                }
            }
        }
    }

    SystemLogSettingsSection(
        onSnackbar = onSnackbar,
        modifier = Modifier.guideAnchor(GuideAnchorId.SETTINGS_SECTION_GENERAL_LOG),
    )
}

@Composable
private fun SystemLogSettingsSection(
    onSnackbar: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val language = LocalAppLanguage.current
    val logLines by AppLog.lines.collectAsState()
    val logListState = rememberLazyListState()

    LaunchedEffect(logLines.size) {
        if (logLines.isNotEmpty()) {
            logListState.animateScrollToItem(logLines.size - 1)
        }
    }

    SettingsSection(title = tr("系统运行日志"), icon = Icons.Default.Terminal, modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                tr("记录各平台流地址解析、关键帧切段落盘及错误捕获"),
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
                        onSnackbar(I18nCatalog.tr(language, "日志已复制到剪贴板"))
                    },
                ) {
                    Text(tr("复制日志"))
                }
                DesktopSecondaryButton(
                    danger = true,
                    onClick = { AppLog.clear() },
                ) {
                    Text(tr("清空"))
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
    subtitle: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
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
                    .border(0.7.dp, AppleColors.Accent.copy(alpha = 0.28f), RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = AppleColors.Accent, modifier = Modifier.size(15.dp))
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = AppleColors.LabelSecondary,
                    )
                }
            }
            trailing?.invoke(this)
        }
        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.85.dp)
        content()
    }
}

private fun formatLocalizedReplaySpanSeconds(seconds: Int, ms: MonitorStrings): String = when {
    seconds <= 90 -> ms.unitSeconds(seconds)
    seconds % 60 == 0 -> ms.unitMinutes(seconds / 60)
    else -> ms.unitMinSec(seconds / 60, seconds % 60)
}
