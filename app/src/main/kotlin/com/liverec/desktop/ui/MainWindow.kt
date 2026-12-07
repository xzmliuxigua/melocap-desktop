package com.liverec.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowScope
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.zIndex
import com.liverec.desktop.core.AppVersion
import com.liverec.desktop.core.HotkeyStatus
import com.liverec.desktop.data.ConfigTransfer
import com.liverec.desktop.data.ImportedConfig
import com.liverec.desktop.data.MergeOutcome
import com.liverec.desktop.editing.EditingExportController
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.ui.shouldShowOnboarding
import com.liverec.desktop.playbackRequestForTarget
import com.liverec.desktop.postprocess.ConversionController
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.replay.ReplayController
import com.liverec.desktop.replay.ReplayPhase
import com.liverec.desktop.replay.ReplaySaveEvent
import com.liverec.desktop.translate.SubtitleService
import com.liverec.desktop.ui.components.AddStreamerDialog
import com.liverec.desktop.ui.components.AppFeedbackToastHost
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.DesktopDropOverlay
import com.liverec.desktop.ui.components.DesktopFeedbackTone
import com.liverec.desktop.ui.components.FeedbackMessage
import com.liverec.desktop.ui.components.InstallWindowDropTarget
import com.liverec.desktop.ui.components.LocalModalBlurTracker
import com.liverec.desktop.ui.components.LocalThemeTransitionController
import com.liverec.desktop.ui.components.LocalWindowChromeActions
import com.liverec.desktop.ui.components.LocalWindowDragScope
import com.liverec.desktop.ui.components.ModalBlurTracker
import com.liverec.desktop.ui.components.PulsingDot
import com.liverec.desktop.ui.components.ThemeTransitionHost
import com.liverec.desktop.ui.components.WindowChromeActions
import com.liverec.desktop.ui.components.WindowDragHandleArea
import com.liverec.desktop.ui.components.WindowEdgeResizeHandles
import com.liverec.desktop.ui.components.appleCardSurface
import com.liverec.desktop.ui.components.desktopCanvasAtmosphere
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.ui.player.PlaybackRequest
import com.liverec.desktop.ui.player.PlayerScreen
import com.liverec.desktop.ui.screens.*
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

enum class NavItem(
    val title: String,
    val icon: ImageVector,
) {
    MONITOR("主播监控", Icons.Outlined.LiveTv),
    LIBRARY("录播媒体库", Icons.Outlined.VideoLibrary),
    EDITING("剪辑专区", Icons.Outlined.ContentCut),
    EXPORT("导出作品", Icons.Outlined.MovieFilter),
    CONVERSION("转码队列", Icons.Outlined.Autorenew),
    SETTINGS("系统设置", Icons.Outlined.Settings),
    ABOUT("关于", Icons.Outlined.Info),
}

var onNavRequested: ((NavItem) -> Unit)? = null
var onOpenLibraryRoomRequested: ((String) -> Unit)? = null

@Composable
fun MainWindow(
    windowState: WindowState? = null,
    initialPlayback: PlaybackRequest? = null,
    windowScope: WindowScope? = null,
    onCloseWindow: (() -> Unit)? = null,
    hotkeyStatusFlow: StateFlow<HotkeyStatus>? = null,
) {
    var selectedNav by remember { mutableStateOf(NavItem.MONITOR) }
    var usageOpen by remember { mutableStateOf(false) }
    var libraryTargetRoomKey by remember { mutableStateOf<String?>(null) }
    var libraryTargetNonce by remember { mutableIntStateOf(0) }
    var playback by remember { mutableStateOf(initialPlayback) }
    var replaySaveEvent by remember { mutableStateOf<ReplaySaveEvent?>(null) }
    LaunchedEffect(Unit) {
        ReplayController.saveEvents.collect { replaySaveEvent = it }
    }

    // 剪辑工作台是页内层级：从列表进去、返回时回到列表，不接管侧边栏选中态
    var editingProjectId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        onNavRequested = {
            selectedNav = it
            usageOpen = false
        }
        onOpenLibraryRoomRequested = { roomKey ->
            libraryTargetRoomKey = roomKey
            libraryTargetNonce++
            selectedNav = NavItem.LIBRARY
            usageOpen = false
            playback = null
        }
    }

    // 离开剪辑专区再回来时回到列表页。
    // 不重置的话，用户点去媒体库找一下素材再点回来，看到的是上次那个草稿的
    // 工作台 —— 而他刚才明明是从列表点进来的，会以为"列表不见了"。
    LaunchedEffect(selectedNav) {
        if (selectedNav != NavItem.EDITING) editingProjectId = null
    }

    // 首次启动向导：没确认过就整屏渲染向导，确认过就渲染原来的东西。
    val onboardingSeenAt by MonitorHost.store.onboardingSeenAtMillis.collectAsState()
    var onboardingDismissed by remember { mutableStateOf(false) }

    // 根部只订阅主题模式；录制/回放/转码/主播状态全部下沉到侧栏角标、遥测卡与各页面内部。
    val themeMode by remember {
        MonitorHost.config.map { it.themeMode }.distinctUntilChanged()
    }.collectAsState(initial = MonitorHost.config.value.themeMode)
    val isDark = themeMode != "light"
    val modalBlurTracker = remember { ModalBlurTracker() }
    val chromeActions = remember(windowScope, windowState, windowState?.placement, onCloseWindow) {
        if (windowScope == null || windowState == null) {
            null
        } else {
            WindowChromeActions(
                isMaximized = windowState.placement == WindowPlacement.Maximized,
                onMinimize = { windowState.isMinimized = true },
                onToggleMaximize = {
                    windowState.placement = if (windowState.placement == WindowPlacement.Maximized) {
                        WindowPlacement.Floating
                    } else {
                        WindowPlacement.Maximized
                    }
                },
                onClose = { onCloseWindow?.invoke() },
            )
        }
    }

    val scope = rememberCoroutineScope()
    var isDraggingExternal by remember { mutableStateOf(false) }
    var droppedRoomPrefill by remember { mutableStateOf<String?>(null) }
    var droppedConfigImport by remember { mutableStateOf<Pair<ImportedConfig, MergeOutcome>?>(null) }
    var dropFeedback by remember { mutableStateOf<FeedbackMessage?>(null) }
    var editorDropHandler by remember { mutableStateOf<((List<java.io.File>) -> Unit)?>(null) }
    val isEditorActive = selectedNav == NavItem.EDITING && editingProjectId != null

    InstallWindowDropTarget(
        window = windowScope?.window,
        onDragActiveChanged = { isDraggingExternal = it },
        onDropPayload = { payload ->
            if (isEditorActive) {
                val handler = editorDropHandler
                if (handler != null && payload.files.isNotEmpty()) {
                    handler(payload.files)
                } else {
                    dropFeedback = FeedbackMessage(DesktopFeedbackTone.Info, "请拖入本地视频或图片文件到当前素材库")
                }
            } else {
                val jsonFile = payload.files.firstOrNull { it.isFile && it.extension.equals("json", ignoreCase = true) }
                val playbackTarget = payload.files.firstOrNull {
                    it.isDirectory || (it.isFile && it.extension.lowercase() in setOf("mp4", "flv", "mkv", "mov", "ts"))
                }
                when {
                    jsonFile != null -> {
                        scope.launch {
                            val imported = withContext(Dispatchers.IO) {
                                runCatching { ConfigTransfer.parse(jsonFile.readText(Charsets.UTF_8)) }.getOrNull()
                            }
                            if (imported != null) {
                                val outcome = ConfigTransfer.merge(MonitorHost.streamers.value, imported.streamers)
                                droppedConfigImport = imported to outcome
                            } else {
                                dropFeedback = FeedbackMessage(DesktopFeedbackTone.Warning, "未能识别该 JSON 配置文件")
                            }
                        }
                    }
                    playbackTarget != null -> scope.launch {
                        val request = withContext(Dispatchers.IO) { playbackRequestForTarget(playbackTarget, "拖入播放") }
                        if (request != null) playback = request
                        else dropFeedback = FeedbackMessage(DesktopFeedbackTone.Warning, "未找到可播放的录播文件")
                    }
                    !payload.text.isNullOrBlank() -> {
                        selectedNav = NavItem.MONITOR
                        usageOpen = false
                        droppedRoomPrefill = payload.text
                    }
                    else -> {
                        dropFeedback = FeedbackMessage(DesktopFeedbackTone.Info, "仅支持拖入直播间链接、.json 配置文件或本地视频")
                    }
                }
            }
        },
    )

    LiveRecDesktopTheme(isDark = isDark) {
        CompositionLocalProvider(
            LocalModalBlurTracker provides modalBlurTracker,
            LocalWindowDragScope provides windowScope,
            LocalWindowChromeActions provides chromeActions,
        ) {
            val isFloatingWindow = windowScope != null && windowState?.placement == WindowPlacement.Floating
            val frameModifier = if (isFloatingWindow) {
                Modifier.fillMaxSize().border(0.8.dp, AppleColors.HairlineBorderLight.copy(alpha = 0.72f))
            } else {
                Modifier.fillMaxSize()
            }

            ThemeTransitionHost(
                currentThemeMode = themeMode,
                onCommitTheme = { nextMode ->
                    MonitorHost.store.updateConfig { it.copy(themeMode = nextMode) }
                },
                modifier = frameModifier,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                if (selectedNav == NavItem.EDITING && editingProjectId != null) {
                    ClipEditorScreen(
                        projectId = editingProjectId!!,
                        onBack = { editingProjectId = null },
                        onNavigateToExports = {
                            editingProjectId = null
                            selectedNav = NavItem.EXPORT
                        },
                        onRegisterDropHandler = { handler -> editorDropHandler = handler },
                    )
                } else if (!onboardingDismissed && shouldShowOnboarding(onboardingSeenAt)) {
                    OnboardingScreen(
                        onDone = {
                            onboardingDismissed = true
                            MonitorHost.store.markOnboardingSeen(System.currentTimeMillis())
                        },
                    )
                } else {
                    // 播放器是**叠在上面的一层**，不是整窗替换，保留底层页面状态。
                    // 弹窗遮罩由 DesktopModalDialog 自带柔和半透明压暗层承担，不再对整窗施加实时 GPU Blur。
                    val onSelectNav = remember {
                        { nav: NavItem ->
                            selectedNav = nav
                            usageOpen = false
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(AppleColors.WindowBackground),
                    ) {
                        LiveMacSidebar(
                            selected = selectedNav,
                            onSelect = onSelectNav,
                            isDark = isDark,
                            modifier = Modifier
                                .width(204.dp)
                                .fillMaxHeight(),
                        )

                        Box(
                            modifier = Modifier
                                .width(0.8.dp)
                                .fillMaxHeight()
                                .background(AppleColors.HairlineBorder),
                        )

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .background(AppleColors.WindowBackground)
                                .desktopCanvasAtmosphere(),
                        ) {
                            AnimatedContent(
                                targetState = usageOpen to selectedNav,
                                transitionSpec = {
                                    fadeIn(tween(durationMillis = 90, easing = AppMotion.EaseOutFluid)) togetherWith
                                        fadeOut(tween(durationMillis = 70, easing = AppMotion.EaseOutFluid))
                                },
                                label = "main_nav_transition",
                            ) { (isUsage, nav) ->
                                if (isUsage) {
                                    UsageScreen(onBack = { usageOpen = false })
                                } else {
                                    when (nav) {
                                        NavItem.MONITOR -> MonitorScreen(
                                            onRequestPlay = { playback = it },
                                            hotkeyStatusFlow = hotkeyStatusFlow,
                                        )
                                        NavItem.LIBRARY -> LibraryScreen(
                                            onRequestPlay = { playback = it },
                                            targetRoomKey = libraryTargetRoomKey,
                                            targetRoomNonce = libraryTargetNonce,
                                            onTargetRoomConsumed = { libraryTargetRoomKey = null },
                                        )
                                        NavItem.EDITING -> {
                                            EditingScreen(
                                                onOpenEditor = { editingProjectId = it },
                                            )
                                        }
                                        NavItem.EXPORT -> ExportScreen(onRequestPlay = { playback = it })
                                        NavItem.CONVERSION -> ConversionScreen()
                                        NavItem.SETTINGS -> SettingsScreen(
                                            onOpenUsage = { usageOpen = true },
                                            initialTab = SettingsTab.RECORDING,
                                            hotkeyStatusFlow = hotkeyStatusFlow,
                                        )
                                        NavItem.ABOUT -> AboutScreen(onOpenUsage = { usageOpen = true })
                                    }
                                }
                            }
                        }
                    }

                    playback?.let { current ->
                        var playerEntered by remember(current) { mutableStateOf(false) }
                        LaunchedEffect(current) { playerEntered = true }
                        val playerAlpha by animateFloatAsState(
                            targetValue = if (playerEntered) 1f else 0f,
                            animationSpec = tween(AppMotion.PageEnterMs, easing = AppMotion.EaseOutFluid),
                            label = "player_enter_alpha",
                        )
                        val playerScale by animateFloatAsState(
                            targetValue = if (playerEntered) 1f else 0.985f,
                            animationSpec = AppMotion.ModalScaleSpring,
                            label = "player_enter_scale",
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    alpha = playerAlpha
                                    scaleX = playerScale
                                    scaleY = playerScale
                                },
                        ) {
                            key(current) {
                                PlayerScreen(
                                    files = current.files,
                                    sessionDir = current.sessionDir,
                                    title = current.title,
                                    subtitle = current.subtitle,
                                    startAtMillis = current.startAtMillis,
                                    initialMarker = current.initialMarker,
                                    initialClipping = current.isClipping,
                                    initialClipStartMs = current.initialClipStartMs,
                                    initialClipEndMs = current.initialClipEndMs,
                                    sourceAlreadyBurned = current.sourceAlreadyBurned,
                                    allowSubtitleTools = current.allowSubtitleTools,
                                    windowState = windowState,
                                    onBack = { playback = null },
                                )
                            }
                        }
                    }
                }

                droppedRoomPrefill?.let { prefill ->
                    AddStreamerDialog(
                        onDismissRequest = { droppedRoomPrefill = null },
                        initialRoomInput = prefill,
                    )
                }

                droppedConfigImport?.let { (imported, outcome) ->
                    ConfigImportConfirmDialog(
                        imported = imported,
                        preview = outcome,
                        onConfirm = {
                            val mergedOutcome = ConfigTransfer.merge(MonitorHost.streamers.value, imported.streamers)
                            MonitorHost.store.updateStreamers { mergedOutcome.streamers }
                            if (imported.config != null) {
                                MonitorHost.store.updateConfig { local ->
                                    ConfigTransfer.applyImportedConfig(local, imported)
                                }
                            }
                            droppedConfigImport = null
                            dropFeedback = FeedbackMessage(
                                DesktopFeedbackTone.Success,
                                "已通过拖入导入配置：新增 ${mergedOutcome.added} 位主播，跳过 ${mergedOutcome.duplicates} 位",
                            )
                        },
                        onDismiss = { droppedConfigImport = null },
                    )
                }

                DesktopDropOverlay(
                    visible = isDraggingExternal,
                    title = if (isEditorActive) "松手导入到当前素材库" else "松手导入到西瓜录制",
                    subtitle = if (isEditorActive) {
                        "支持一次拖入多个视频或图片文件，自动归类到当前剪辑草稿"
                    } else {
                        "松开鼠标后将自动识别类型并打开对应操作"
                    },
                    hints = if (isEditorActive) {
                        listOf("视频 MP4/FLV/MKV/MOV/TS", "图片 PNG/JPG/WEBP/GIF", "自动同步同名字幕")
                    } else {
                        listOf("直播间分享/链接", ".json 跨端配置", "本地视频直接播放")
                    },
                )

                AppFeedbackToastHost(
                    feedback = dropFeedback,
                    onDismiss = { dropFeedback = null },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )

                WindowEdgeResizeHandles(
                    window = windowScope?.window,
                    enabled = isFloatingWindow && playback == null,
                )

                val event = replaySaveEvent
                // 窗口级提示始终位于播放器、剪辑工作台之上；每次保存独立计时。
                key(event) {
                    AppFeedbackToastHost(
                        feedback = when (event) {
                            is ReplaySaveEvent.Saved -> FeedbackMessage(
                                DesktopFeedbackTone.Success,
                                formatReplaySavedToastMessage(event),
                            )
                            is ReplaySaveEvent.Failed -> if (event.autoTriggered) {
                                null
                            } else {
                                FeedbackMessage(
                                    DesktopFeedbackTone.Warning,
                                    "即时回放保存失败：${event.reason}",
                                )
                            }
                            null -> null
                        },
                        onDismiss = { if (replaySaveEvent === event) replaySaveEvent = null },
                        modifier = Modifier.align(Alignment.BottomCenter).zIndex(1f),
                        actionLabel = if (event is ReplaySaveEvent.Saved) "查看录播" else null,
                        onAction = {
                            if (event is ReplaySaveEvent.Saved) {
                                libraryTargetRoomKey = "${event.platform.key}:${event.roomId}"
                                libraryTargetNonce++
                            }
                            selectedNav = NavItem.LIBRARY
                            usageOpen = false
                            playback = null
                        },
                    )
                }
                }
            }
        }
    }
}

internal fun formatReplaySavedToastMessage(event: ReplaySaveEvent.Saved): String {
    val durationText = Format.formatDuration(event.durationMillis)
    val reasonSuffix = event.triggerReason?.trim()?.takeIf { it.isNotEmpty() }?.let { "（$it）" }.orEmpty()
    return if (event.autoTriggered) {
        "弹幕激增！已自动保存「${event.label}」${durationText} 高能回放$reasonSuffix"
    } else if (reasonSuffix.isNotEmpty()) {
        "已保存「${event.label}」${durationText}回放$reasonSuffix"
    } else {
        "已保存「${event.label}」最近 ${durationText}回放"
    }
}

private data class SidebarActivitySummary(
    val isMonitoring: Boolean,
    val recordingCount: Int,
    val replayCount: Int,
    val totalKbps: Int,
)

private fun countLiveStreamers(
    streamers: List<com.liverec.desktop.data.Streamer>,
    statuses: Map<String, com.liverec.desktop.monitor.RoomStatus>,
): Int = streamers.count {
    when (statuses[it.id]?.phase) {
        MonitorPhase.RECORDING,
        MonitorPhase.REPLAY_BUFFERING,
        MonitorPhase.WATCH_ONLY,
        MonitorPhase.QUEUED,
        -> true
        else -> false
    }
}

@Composable
private fun LiveMacSidebar(
    selected: NavItem,
    onSelect: (NavItem) -> Unit,
    isDark: Boolean,
    modifier: Modifier = Modifier,
) {
    MacSidebarShell(
        selected = selected,
        onSelect = onSelect,
        isDark = isDark,
        modifier = modifier,
        navItemBadge = { item ->
            when (item) {
                NavItem.MONITOR -> {
                    val liveCount by remember {
                        combine(MonitorHost.streamers, MonitorHost.statuses, ::countLiveStreamers)
                            .distinctUntilChanged()
                    }.collectAsState(
                        initial = countLiveStreamers(MonitorHost.streamers.value, MonitorHost.statuses.value),
                    )
                    if (liveCount > 0) "$liveCount" else null
                }
                NavItem.CONVERSION -> {
                    val convertingCount by remember {
                        combine(
                            ConversionController.tasks,
                            EditingExportController.jobs,
                            SubtitleService.jobs,
                            ::activeBackgroundTaskCount,
                        ).distinctUntilChanged()
                    }.collectAsState(
                        initial = activeBackgroundTaskCount(
                            ConversionController.tasks.value,
                            EditingExportController.jobs.value,
                            SubtitleService.jobs.value,
                        ),
                    )
                    if (convertingCount > 0) "$convertingCount" else null
                }
                else -> null
            }
        },
        telemetryCard = { LiveSidebarTelemetryCard() },
    )
}

@Composable
private fun LiveSidebarTelemetryCard() {
    val recordingRootPath by remember {
        MonitorHost.config.map { it.recordingRootPath }.distinctUntilChanged()
    }.collectAsState(initial = MonitorHost.config.value.recordingRootPath)
    val rootDir = remember(recordingRootPath) { RecordingStorage.root() }
    val diskSpace by produceState(initialValue = 0L to 0L, rootDir) {
        while (true) {
            value = withContext(Dispatchers.IO) {
                rootDir.usableSpace to rootDir.totalSpace
            }
            delay(10_000L)
        }
    }
    val diskFreeBytes = diskSpace.first
    val diskTotalBytes = diskSpace.second
    val isLowDisk = diskFreeBytes in 1 until 10L * 1024 * 1024 * 1024

    SidebarTelemetryCardShell(
        diskFreeBytes = diskFreeBytes,
        diskTotalBytes = diskTotalBytes,
        diskRootPath = rootDir.absolutePath,
        isLowDisk = isLowDisk,
        activityPill = { LiveSidebarActivityPill() },
    )
}

@Composable
private fun LiveSidebarActivityPill() {
    val summary by remember {
        val recFlow = RecordingController.sessions
            .map { list ->
                val count = list.count { it.phase == Phase.PREPARING || it.phase == Phase.RECORDING }
                val kbps = list.sumOf { it.stats.kbps }
                count to kbps
            }
            .distinctUntilChanged()
        val replayFlow = ReplayController.sessions
            .map { list ->
                val count = list.count { it.phase == ReplayPhase.BUFFERING }
                val kbps = list.sumOf { it.kbps }
                count to kbps
            }
            .distinctUntilChanged()
        combine(MonitorHost.running, recFlow, replayFlow) { isMonitoring, (recCount, recKbps), (replayCount, replayKbps) ->
            SidebarActivitySummary(
                isMonitoring = isMonitoring,
                recordingCount = recCount,
                replayCount = replayCount,
                totalKbps = recKbps + replayKbps,
            )
        }.distinctUntilChanged()
    }.collectAsState(
        initial = remember {
            val recList = RecordingController.sessions.value
            val replayList = ReplayController.sessions.value
            SidebarActivitySummary(
                isMonitoring = MonitorHost.running.value,
                recordingCount = recList.count { it.phase == Phase.PREPARING || it.phase == Phase.RECORDING },
                replayCount = replayList.count { it.phase == ReplayPhase.BUFFERING },
                totalKbps = recList.sumOf { it.stats.kbps } + replayList.sumOf { it.kbps },
            )
        },
    )

    SidebarActivityPillContent(
        recordingBadge = summary.recordingCount,
        replayBadge = summary.replayCount,
        isMonitoring = summary.isMonitoring,
        totalKbps = summary.totalKbps,
    )
}

@Composable
internal fun MacSidebar(
    selected: NavItem,
    onSelect: (NavItem) -> Unit,
    liveBadge: Int,
    recordingBadge: Int,
    convertingBadge: Int,
    isMonitoring: Boolean,
    totalKbps: Int,
    diskFreeBytes: Long,
    diskTotalBytes: Long,
    diskRootPath: String,
    isLowDisk: Boolean,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    replayBadge: Int = 0,
) {
    MacSidebarShell(
        selected = selected,
        onSelect = onSelect,
        isDark = isDark,
        modifier = modifier,
        navItemBadge = { item ->
            when (item) {
                NavItem.MONITOR -> if (liveBadge > 0) "$liveBadge" else null
                NavItem.CONVERSION -> if (convertingBadge > 0) "$convertingBadge" else null
                else -> null
            }
        },
        telemetryCard = {
            SidebarTelemetryCardShell(
                diskFreeBytes = diskFreeBytes,
                diskTotalBytes = diskTotalBytes,
                diskRootPath = diskRootPath,
                isLowDisk = isLowDisk,
                activityPill = {
                    SidebarActivityPillContent(
                        recordingBadge = recordingBadge,
                        replayBadge = replayBadge,
                        isMonitoring = isMonitoring,
                        totalKbps = totalKbps,
                    )
                },
            )
        },
    )
}

@Composable
private fun MacSidebarShell(
    selected: NavItem,
    onSelect: (NavItem) -> Unit,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    navItemBadge: @Composable (NavItem) -> String?,
    telemetryCard: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier,
        color = AppleColors.SidebarBackground,
        tonalElevation = 0.dp,
    ) {
        val sidebarChromeActions = LocalWindowChromeActions.current
        val sidebarScrollState = rememberScrollState()
        WindowDragHandleArea(
            modifier = Modifier.fillMaxSize(),
            onDoubleClick = sidebarChromeActions?.onToggleMaximize,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(vertical = 14.dp, horizontal = 12.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(sidebarScrollState, enabled = sidebarScrollState.maxValue > 0),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // 顶部品牌 Logo 与标题（全侧栏空白区支持拖拽移动窗口）
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                    ) {
                        com.liverec.desktop.ui.components.WatermelonLogo(
                            size = 30.dp,
                            drawBackground = true,
                        )

                        Column {
                            Text(
                                text = "西瓜录制",
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppleColors.LabelPrimary,
                                letterSpacing = 0.2.sp,
                            )
                            Text(
                                text = "MeloCap 工作台",
                                fontSize = 11.sp,
                                color = AppleColors.LabelTertiary,
                            )
                        }
                    }

                    // 侧边导航选项（共享滑动绿框胶囊：在绘制阶段读取 Animatable，滑行期间 0 重组导航项）
                    Box(modifier = Modifier.fillMaxWidth()) {
                        val itemBounds = remember { mutableStateMapOf<NavItem, Pair<Float, Float>>() }
                        val indicatorY = remember { Animatable(0f) }
                        val indicatorHeight = remember { Animatable(0f) }
                        var lastSelected by remember { mutableStateOf<NavItem?>(null) }
                        val targetBounds = itemBounds[selected]

                        LaunchedEffect(selected, targetBounds) {
                            val bounds = targetBounds ?: return@LaunchedEffect
                            val (targetY, targetH) = bounds
                            val prev = lastSelected
                            lastSelected = selected
                            if (prev == null || prev == selected || indicatorHeight.value <= 0.5f) {
                                indicatorY.snapTo(targetY)
                                indicatorHeight.snapTo(targetH)
                            } else {
                                coroutineScope {
                                    launch { indicatorY.animateTo(targetY, AppMotion.NavIndicatorSpring) }
                                    launch { indicatorHeight.animateTo(targetH, AppMotion.NavIndicatorSpring) }
                                }
                            }
                        }

                        val accentSoft = AppleColors.AccentSoft
                        val accent = AppleColors.Accent
                        val borderColor = remember(accent, isDark) {
                            accent.copy(alpha = if (isDark) 0.56f else 0.42f)
                        }
                        Spacer(
                            modifier = Modifier
                                .matchParentSize()
                                .drawBehind {
                                    val bounds = targetBounds ?: return@drawBehind
                                    val h = indicatorHeight.value
                                    if (h <= 0.5f) return@drawBehind
                                    val y = indicatorY.value
                                    val cornerPx = 9.dp.toPx()
                                    drawRoundRect(
                                        color = accentSoft,
                                        topLeft = Offset(0f, y),
                                        size = Size(size.width, h),
                                        cornerRadius = CornerRadius(cornerPx, cornerPx),
                                    )
                                    val strokePx = 1.dp.toPx()
                                    val halfStroke = strokePx * 0.5f
                                    drawRoundRect(
                                        color = borderColor,
                                        topLeft = Offset(halfStroke, y + halfStroke),
                                        size = Size(
                                            (size.width - strokePx).coerceAtLeast(0f),
                                            (h - strokePx).coerceAtLeast(0f),
                                        ),
                                        cornerRadius = CornerRadius(
                                            (cornerPx - halfStroke).coerceAtLeast(0f),
                                            (cornerPx - halfStroke).coerceAtLeast(0f),
                                        ),
                                        style = Stroke(width = strokePx),
                                    )
                                    val travelDeltaDp = abs(bounds.first - y) / density
                                    val barHeightPx = (14f + (travelDeltaDp * 0.14f).coerceAtMost(8f)).dp.toPx()
                                    val barWidthPx = 3.dp.toPx()
                                    val barCorner = CornerRadius(barWidthPx * 0.5f, barWidthPx * 0.5f)
                                    drawRoundRect(
                                        color = accent,
                                        topLeft = Offset(7.dp.toPx(), y + (h - barHeightPx) * 0.5f),
                                        size = Size(barWidthPx, barHeightPx),
                                        cornerRadius = barCorner,
                                    )
                                },
                        )

                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            NavItem.entries.forEach { item ->
                                if (item == NavItem.MONITOR || item == NavItem.SETTINGS) {
                                    Text(
                                        if (item == NavItem.MONITOR) "工作空间" else "偏好设置",
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = AppleColors.LabelTertiary,
                                        modifier = Modifier.padding(
                                            start = 10.dp,
                                            top = if (item == NavItem.SETTINGS) 11.dp else 0.dp,
                                            bottom = 4.dp,
                                        ),
                                    )
                                }
                                val isSelected = selected == item
                                val badgeColor = when (item) {
                                    NavItem.MONITOR -> AppleColors.SystemRed
                                    NavItem.CONVERSION -> AppleColors.Accent
                                    else -> AppleColors.Accent
                                }
                                val onItemClick = remember(onSelect, item) { { onSelect(item) } }

                                MacSidebarItem(
                                    item = item,
                                    selected = isSelected,
                                    badge = navItemBadge(item),
                                    badgeColor = badgeColor,
                                    onClick = onItemClick,
                                    useSharedIndicator = true,
                                    modifier = Modifier.onPlaced { coords ->
                                        val bounds = coords.positionInParent().y to coords.size.height.toFloat()
                                        if (itemBounds[item] != bounds) {
                                            itemBounds[item] = bounds
                                        }
                                    },
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                // 底部一体化运行态与磁盘遥测仪表卡（顶光微立体材质）
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    telemetryCard()

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = AppVersion.display,
                            style = TabularNumberStyle,
                            fontSize = 11.sp,
                            color = AppleColors.LabelTertiary,
                        )
                        com.liverec.desktop.ui.components.AppTooltip(
                            text = if (isDark) "切换到浅色主题" else "切换到深色主题",
                        ) {
                            val themeController = LocalThemeTransitionController.current
                            var toggleCenterInRoot by remember { mutableStateOf<Offset?>(null) }
                            val themeInteraction = remember { MutableInteractionSource() }
                            val themeHovered by themeInteraction.collectIsHoveredAsState()
                            val themeBg by animateColorAsState(
                                targetValue = if (themeHovered) {
                                    if (isDark) Color(0xFF232530) else Color(0xFFF5F7FA)
                                } else {
                                    AppleColors.CardBackground
                                },
                                animationSpec = tween(AppMotion.QuickDurationMs),
                                label = "theme_toggle_bg",
                            )
                            val iconRotation by animateFloatAsState(
                                targetValue = if (isDark) 0f else 180f,
                                animationSpec = AppMotion.NavIndicatorSpring,
                                label = "theme_icon_spin",
                            )
                            Row(
                                modifier = Modifier
                                    .onGloballyPositioned { coords ->
                                        toggleCenterInRoot = coords.boundsInRoot().center
                                    }
                                    .desktopPressScale(themeInteraction, targetScale = 0.96f)
                                    .clip(CircleShape)
                                    .background(themeBg)
                                    .border(0.6.dp, AppleColors.HairlineBorder, CircleShape)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable(interactionSource = themeInteraction, indication = null) {
                                        val nextMode = if (isDark) "light" else "dark"
                                        if (themeController != null) {
                                            themeController.requestThemeChange(nextMode, toggleCenterInRoot)
                                        } else {
                                            MonitorHost.store.updateConfig { it.copy(themeMode = nextMode) }
                                        }
                                    }
                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = if (isDark) Icons.Outlined.DarkMode else Icons.Outlined.LightMode,
                                    contentDescription = null,
                                    tint = if (isDark) AppleColors.LabelSecondary else AppleColors.SystemOrange,
                                    modifier = Modifier
                                        .size(12.dp)
                                        .graphicsLayer { rotationZ = iconRotation },
                                )
                                Text(
                                    text = if (isDark) "深色" else "浅色",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = AppleColors.LabelPrimary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SidebarTelemetryCardShell(
    diskFreeBytes: Long,
    diskTotalBytes: Long,
    diskRootPath: String,
    isLowDisk: Boolean,
    activityPill: @Composable () -> Unit,
) {
    val diskTooltip = if (diskTotalBytes > 0L) {
        "已用 ${Format.formatBytes(diskTotalBytes - diskFreeBytes)} / 共 ${Format.formatBytes(diskTotalBytes)} · $diskRootPath"
    } else {
        diskRootPath
    }
    val usedFraction = if (diskTotalBytes > 0) {
        ((diskTotalBytes - diskFreeBytes).toFloat() / diskTotalBytes.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val smoothUsedFraction by animateFloatAsState(
        targetValue = usedFraction,
        animationSpec = AppMotion.ProgressSpring,
        label = "disk_used_fraction",
    )
    val telemetryShape = remember { RoundedCornerShape(14.dp) }
    val accent = AppleColors.Accent
    val gaugeBrush = remember(isLowDisk, accent) {
        if (isLowDisk) {
            Brush.horizontalGradient(listOf(AppleColors.SystemOrange, AppleColors.SystemRed))
        } else {
            Brush.horizontalGradient(listOf(accent, AppleColors.SystemTeal))
        }
    }
    AppTooltip(text = diskTooltip) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .appleCardSurface(telemetryShape)
                .let { mod ->
                    if (isLowDisk) mod.border(1.dp, AppleColors.SystemRed.copy(alpha = 0.55f), telemetryShape) else mod
                }
                .padding(horizontal = 11.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            activityPill()

            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (isLowDisk) "空间严重不足" else "录制盘剩余",
                        fontSize = 11.sp,
                        color = if (isLowDisk) AppleColors.DangerText else AppleColors.LabelTertiary,
                        fontWeight = if (isLowDisk) FontWeight.Bold else FontWeight.Normal,
                    )
                    Text(
                        text = Format.formatBytes(diskFreeBytes),
                        fontSize = 11.sp,
                        style = TabularNumberStyle,
                        color = if (isLowDisk) AppleColors.DangerText else AppleColors.LabelPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(CircleShape)
                        .background(AppleColors.SurfaceElevated),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(smoothUsedFraction)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(gaugeBrush),
                    )
                }
            }
        }
    }
}

@Composable
private fun SidebarActivityPillContent(
    recordingBadge: Int,
    replayBadge: Int,
    isMonitoring: Boolean,
    totalKbps: Int,
) {
    val pillBg = when {
        recordingBadge > 0 -> StatusColors.RecordingBg
        replayBadge > 0 -> StatusColors.InfoBg
        isMonitoring -> AppleColors.AccentSoft
        else -> AppleColors.SurfaceElevated.copy(alpha = 0.65f)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(pillBg)
            .padding(horizontal = 8.dp, vertical = 5.dp),
    ) {
        if (recordingBadge > 0 || replayBadge > 0) {
            val mixed = recordingBadge > 0 && replayBadge > 0
            val activityColor = if (recordingBadge > 0) StatusColors.Recording else StatusColors.Info
            val activityText = when {
                mixed -> "录制 $recordingBadge 路 · 回放 $replayBadge 路"
                recordingBadge > 0 -> "$recordingBadge 路录制中"
                else -> "$replayBadge 路回放缓冲"
            }
            PulsingDot(color = activityColor, size = 6.dp, pulsing = true)
            val speedText = if (totalKbps > 0) "${Format.formatBytes((totalKbps * 1024L) / 8L)}/s" else ""
            val speedSuffix = when {
                speedText.isEmpty() -> ""
                mixed -> "\n总速率 · $speedText"
                else -> " · $speedText"
            }
            Text(
                text = activityText + speedSuffix,
                fontSize = 11.sp,
                style = TabularNumberStyle,
                color = if (recordingBadge > 0) AppleColors.DangerText else activityColor,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            PulsingDot(
                color = if (isMonitoring) AppleColors.SystemGreen else AppleColors.LabelTertiary,
                size = 6.dp,
                pulsing = false,
            )
            Text(
                text = if (isMonitoring) "监控调度中" else "监控已暂停",
                fontSize = 11.sp,
                color = if (isMonitoring) AppleColors.SuccessText else AppleColors.LabelSecondary,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
internal fun MacSidebarItem(
    item: NavItem,
    selected: Boolean,
    badge: String?,
    badgeColor: Color,
    onClick: () -> Unit,
    useSharedIndicator: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val isPressed by interaction.collectIsPressedAsState()
    var focused by remember { mutableStateOf(false) }
    val isKeyboardMode = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val showKeyboardFocusRing = useSharedIndicator && focused && !selected && !isPressed && !hovered && isKeyboardMode
    val selectedProgress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(160, easing = FastOutSlowInEasing),
        label = "sidebar_selected_ink",
    )
    // 悬停即时提亮保持零帧延迟，仅对选中主色做柔顺过渡；使用共享滑块时底部透出胶囊框
    val background = when {
        useSharedIndicator -> Color.Transparent
        selected -> AppleColors.AccentSoft
        else -> AppleColors.SidebarBackground
    }
    val restingInk = if (hovered) AppleColors.LabelPrimary else AppleColors.LabelSecondary
    val ink = lerp(restingInk, AppleColors.Accent, selectedProgress)
    val badgeInk = lerp(AppleColors.LabelPrimary, AppleColors.Accent, selectedProgress)
    val itemShape = RoundedCornerShape(9.dp)
    val selectedBorder = when {
        useSharedIndicator -> if (showKeyboardFocusRing) AppleColors.LabelTertiary.copy(alpha = 0.42f) else Color.Transparent
        focused -> StatusColors.SurfaceBorderFocused
        selected -> AppleColors.Accent.copy(alpha = if (AppleColors.isDark) 0.28f else 0.18f)
        else -> Color.Transparent
    }
    val borderWidth = when {
        useSharedIndicator -> if (showKeyboardFocusRing) 1.dp else 0.dp
        focused -> 1.5.dp
        selected -> 0.7.dp
        else -> 0.dp
    }
    Row(
        modifier
            .fillMaxWidth()
            .desktopPressScale(interaction, targetScale = 0.985f)
            .clip(itemShape)
            .background(background)
            .border(
                width = borderWidth,
                color = selectedBorder,
                shape = itemShape,
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .onFocusChanged { focused = it.isFocused }
            .semantics { this.selected = selected }
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .let { rowModifier ->
                if (useSharedIndicator) {
                    rowModifier.padding(start = 18.dp, end = 10.dp, top = 8.5.dp, bottom = 8.5.dp)
                } else {
                    rowModifier.padding(horizontal = 10.dp, vertical = 8.5.dp)
                }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        if (selected && !useSharedIndicator) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(14.dp)
                    .clip(CircleShape)
                    .background(AppleColors.Accent),
            )
        }
        AppTooltip(item.title) {
            Icon(item.icon, contentDescription = null, tint = ink, modifier = Modifier.size(16.dp))
        }
        Text(
            item.title,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = ink,
            modifier = Modifier.weight(1f),
            maxLines = 1,
        )
        if (badge != null) {
            Text(
                badge,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                style = TabularNumberStyle,
                color = badgeInk,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(badgeColor.copy(alpha = 0.14f))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            )
        }
    }
}
