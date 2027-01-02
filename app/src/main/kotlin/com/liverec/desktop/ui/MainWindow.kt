package com.liverec.desktop.ui
import com.liverec.desktop.data.localizedTitle

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusable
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowScope
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.zIndex
import com.liverec.desktop.core.AppVersion
import com.liverec.desktop.core.HotkeyStatus
import com.liverec.desktop.data.AvatarCache
import com.liverec.desktop.data.ConfigTransfer
import com.liverec.desktop.data.ImportedConfig
import com.liverec.desktop.data.MergeOutcome
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSourceKind
import com.liverec.desktop.editing.EditingExportController
import com.liverec.desktop.editing.EditingStorage
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.playbackRequestForTarget
import com.liverec.desktop.postprocess.ConversionController
import com.liverec.desktop.postprocess.FFmpegEngine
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
import com.liverec.desktop.ui.components.DockItemWrapper
import com.liverec.desktop.ui.components.DockPreset
import com.liverec.desktop.ui.components.DockScope
import com.liverec.desktop.ui.components.LocalDockContainerState
import com.liverec.desktop.ui.components.cursorRevealGlass
import com.liverec.desktop.ui.components.desktopFluidScale
import com.liverec.desktop.ui.components.dockIconBloom
import com.liverec.desktop.ui.components.dockPointerTrack
import com.liverec.desktop.ui.components.drawDockHoverPill
import com.liverec.desktop.ui.components.AvatarPaletteCache
import com.liverec.desktop.ui.components.DesktopConfirmDialog
import com.liverec.desktop.ui.components.DesktopGhostButton
import com.liverec.desktop.ui.components.DesktopDropOverlay
import com.liverec.desktop.ui.components.DesktopFeedbackTone
import com.liverec.desktop.ui.components.FeedbackMessage
import com.liverec.desktop.ui.components.InstallWindowDropTarget
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.platform.LocalWindowInfo
import com.liverec.desktop.ui.components.LocalCard3dEffectsEnabled
import com.liverec.desktop.ui.components.LocalCardAmbientAnimating
import com.liverec.desktop.ui.components.LocalCardAmbientPhase
import com.liverec.desktop.ui.components.LocalIsWindowDragging
import com.liverec.desktop.ui.components.LocalIsWindowResizing
import com.liverec.desktop.ui.components.LocalRecordingPulseAllowed
import com.liverec.desktop.ui.components.LocalTabActive
import com.liverec.desktop.ui.components.MediaViewSelector
import com.liverec.desktop.ui.components.StreamerAvatar
import com.liverec.desktop.ui.components.ThumbnailCache
import com.liverec.desktop.ui.components.VideoDurationBadge
import com.liverec.desktop.ui.components.rememberRecordingPulseAllowed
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
import com.liverec.desktop.ui.components.WindowResizeFreezeHost
import com.liverec.desktop.ui.components.appleCardSurface
import com.liverec.desktop.ui.components.desktopCanvasAtmosphere
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.ui.components.luminous3dCard
import com.liverec.desktop.ui.components.prewarmAvatarMoodGlow
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.AppStrings
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.i18n.appStringsFor
import com.liverec.desktop.ui.player.PlaybackRequest
import com.liverec.desktop.ui.player.PlayerScreen
import com.liverec.desktop.ui.screens.*
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.guide.GuideAnchorId
import com.liverec.desktop.ui.guide.GuideAnchorRegistry
import com.liverec.desktop.ui.guide.GuideController
import com.liverec.desktop.ui.guide.GuideDemoEditorSession
import com.liverec.desktop.ui.guide.GuideDemoFixtures
import com.liverec.desktop.ui.guide.GuideDemoMode
import com.liverec.desktop.ui.guide.GuideOverlayHost
import com.liverec.desktop.ui.guide.GuideStartSource
import com.liverec.desktop.ui.guide.GuideTourId
import com.liverec.desktop.ui.guide.LocalGuideAnchorRegistry
import com.liverec.desktop.ui.guide.guideAnchor
import com.liverec.desktop.ui.guide.shouldShowOverviewTour
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

enum class NavItem(
    val title: String,
    val icon: ImageVector,
) {
    MONITOR("主播监控", Icons.Outlined.LiveTv),
    LIBRARY("录播媒体库", Icons.Outlined.VideoLibrary),
    EDITING("剪辑专区", Icons.Outlined.ContentCut),
    EXPORT("导出作品", Icons.Outlined.MovieFilter),
    CONVERSION("转码队列", Icons.Outlined.Autorenew),
    MULTIVIEW("监控室", Icons.Outlined.GridView),
    SETTINGS("系统设置", Icons.Outlined.Settings),
    ABOUT("关于", Icons.Outlined.Info),
}

internal fun NavItem.localizedTitle(strings: AppStrings): String = when (this) {
    NavItem.MONITOR -> strings.navMonitor
    NavItem.LIBRARY -> strings.navLibrary
    NavItem.EDITING -> strings.navEditing
    NavItem.EXPORT -> strings.navExport
    NavItem.CONVERSION -> strings.navConversion
    NavItem.MULTIVIEW -> strings.navMultiView
    NavItem.SETTINGS -> strings.navSettings
    NavItem.ABOUT -> strings.navAbout
}

private enum class MainShellStage {
    ONBOARDING,
    WORKSPACE,
    EDITOR,
}

private class OffsetHolder(var value: Offset? = null)

var onNavRequested: ((NavItem) -> Unit)? = null
var onOpenLibraryRoomRequested: ((String) -> Unit)? = null
var onOpenMultiViewRequested: (() -> Unit)? = null
var onOpenPlaybackRequested: ((PlaybackRequest) -> Unit)? = null
var onOpenEditorProjectRequested: ((String) -> Unit)? = null
var onFocusEditorPopoutWindowRequested: (() -> Unit)? = null

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun MainWindow(
    windowState: WindowState? = null,
    windowVisible: Boolean = true,
    initialPlayback: PlaybackRequest? = null,
    windowScope: WindowScope? = null,
    onCloseWindow: (() -> Unit)? = null,
    hotkeyStatusFlow: StateFlow<HotkeyStatus>? = null,
    onExitComparison: (() -> Unit)? = null,
    onPlayerFullscreenChanged: ((Boolean) -> Unit)? = null,
) {
    val showcasePreview = ShowcaseWorkspace.enabled
    var confirmExitComparison by remember { mutableStateOf(false) }
    var selectedNav by remember { mutableStateOf(NavItem.MONITOR) }
    val monitorView = remember { mutableStateOf(MediaViewMode.Grid) }
    var sidebarExpanded by remember { mutableStateOf(true) }
    var usageOpen by remember { mutableStateOf(false) }
    var navChangedByKeyboard by remember { mutableStateOf(false) }
    var libraryTargetRoomKey by remember { mutableStateOf<String?>(null) }
    var libraryTargetNonce by remember { mutableIntStateOf(0) }
    var playback by remember { mutableStateOf(initialPlayback) }
    var replaySaveEvent by remember { mutableStateOf<ReplaySaveEvent?>(null) }
    LaunchedEffect(Unit) {
        ReplayController.saveEvents.collect { replaySaveEvent = it }
    }

    // 真实桌面窗口启动稳定 350ms 后阶段 1 后台 IO 静默预热：
    // 预解析 FFmpeg + 预扫录播/剪辑/作品列表 + 最多 24 房磁盘头像/色板/柔光底图 + 录播前 3 房与剪辑前 6 草稿的已有本地封面（零 ffmpeg 子进程）。
    var stage1PrewarmDone by remember { mutableStateOf(false) }
    var stage2PrewarmDone by remember { mutableStateOf(false) }
    LaunchedEffect(windowScope != null, showcasePreview) {
        if (windowScope == null || showcasePreview) return@LaunchedEffect
        delay(PREWARM_STARTUP_DELAY_MS)
        try {
            withContext(Dispatchers.IO) {
                val resolvedFfmpeg = runCatching {
                    FFmpegEngine.resolveFfmpegPath(MonitorHost.config.value.ffmpegPath)
                }.getOrDefault(MonitorHost.config.value.ffmpegPath)

                val recRoot = RecordingStorage.root()
                val recRootPath = recRoot.absolutePath
                val prewarmedSessions = if (!MediaScreenCache.librarySessionsByRoot.containsKey(recRootPath)) {
                    val revAtStart = RecordingStorage.revision.value
                    runCatching { RecordingStorage.sessions(recRoot) }.getOrNull()?.also { list ->
                        if (RecordingStorage.root().absolutePath == recRootPath &&
                            RecordingStorage.revision.value == revAtStart
                        ) {
                            MediaScreenCache.putLibrarySessions(recRootPath, list, revAtStart, onlyIfAbsent = true)
                        }
                    }
                } else {
                    MediaScreenCache.librarySessionsByRoot[recRootPath]
                }

                currentCoroutineContext().ensureActive()
                val projectsRoot = EditingStorage.projectsRoot(recRoot)
                val projectsRootKey = MediaScreenCache.rootKeyFor(projectsRoot)
                val prewarmedProjects = if (!MediaScreenCache.editingProjectsByRoot.containsKey(projectsRootKey)) {
                    val editRevAtStart = EditingStorage.revision.value
                    runCatching { EditingStorage.projects(recRoot).list() }.getOrNull()?.also { list ->
                        if (EditingStorage.revision.value == editRevAtStart) {
                            MediaScreenCache.putEditingProjects(projectsRootKey, list, editRevAtStart, onlyIfAbsent = true)
                        }
                    }
                } else {
                    MediaScreenCache.editingProjectsByRoot[projectsRootKey]
                }

                currentCoroutineContext().ensureActive()
                val exportRoot = ExportLibrary.root(recRoot)
                val exportRootPath = exportRoot.absolutePath
                if (!MediaScreenCache.exportItemsByRoot.containsKey(exportRootPath)) {
                    runCatching { ExportLibrary.items(exportRoot) }.getOrNull()?.let { list ->
                        MediaScreenCache.exportItemsByRoot.putIfAbsent(exportRootPath, list)
                    }
                }

                // 仅从磁盘预热最多 24 个已关注/历史房间的头像主色与 72×72 柔光底图（零网络请求、全覆盖监控 + 录播库常见房间）
                val candidateRooms = LinkedHashMap<String, String>(PREWARM_MAX_AVATAR_ROOMS + 4)
                val directory = RoomDirectory.entries.value
                val streamerBudget = PREWARM_MAX_AVATAR_ROOMS - 10
                for (streamer in MonitorHost.streamers.value) {
                    if (candidateRooms.size >= streamerBudget) break
                    val key = "${streamer.platform.key}:${streamer.roomId}"
                    val name = streamer.displayName.takeIf { it.isNotBlank() }
                        ?: directory[key]?.anchorName?.takeIf { it.isNotBlank() }
                        ?: streamer.roomId
                    candidateRooms.putIfAbsent(key, name)
                }
                if (!prewarmedSessions.isNullOrEmpty() && candidateRooms.size < PREWARM_MAX_AVATAR_ROOMS) {
                    for (session in prewarmedSessions) {
                        if (candidateRooms.size >= PREWARM_MAX_AVATAR_ROOMS) break
                        val platformKey = session.platformKey.takeIf { it.isNotBlank() } ?: continue
                        val roomId = session.roomId.takeIf { it.isNotBlank() } ?: continue
                        val key = "$platformKey:$roomId"
                        if (key !in candidateRooms) {
                            val name = directory[key]?.anchorName?.takeIf { it.isNotBlank() }
                                ?: session.meta?.anchorName?.takeIf { it.isNotBlank() }
                                ?: session.meta?.displayName?.takeIf { it.isNotBlank() }
                                ?: roomId
                            candidateRooms[key] = name
                        }
                    }
                }
                for ((roomKey, name) in candidateRooms) {
                    currentCoroutineContext().ensureActive()
                    val revBefore = AvatarCache.revisionOf(roomKey)
                    var bmp = AvatarCache.cachedSync(roomKey) ?: AvatarCache.loadCachedOrDisk(roomKey) ?: continue
                    var rev = AvatarCache.revisionOf(roomKey)
                    if (rev != revBefore) {
                        val refreshed = AvatarCache.cachedSync(roomKey) ?: continue
                        bmp = refreshed
                        rev = AvatarCache.revisionOf(roomKey)
                    }
                    val paletteKey = "$roomKey#$rev"
                    val fallback = AvatarTones[avatarChipOf(name).toneIndex]
                    AvatarPaletteCache.dominantColorOf(paletteKey, bmp, fallback)
                    prewarmAvatarMoodGlow(paletteKey, bmp)
                }

                // 预热录播库最新 3 位主播的前 6 场已有本地封面（上限 14 张，零 ffmpeg 子进程），点进主播首帧直出
                if (!prewarmedSessions.isNullOrEmpty()) {
                    val mediaCache = MediaScreenCache.libraryMediaCacheFor(recRootPath)
                    val topGroups = groupSessions(prewarmedSessions).take(PREWARM_LIBRARY_TOP_ROOMS)
                    var prewarmedCovers = 0
                    val hadFfmpeg = resolvedFfmpeg.isNotBlank()
                    outer@ for (group in topGroups) {
                        for (session in group.sessions.take(PREWARM_LIBRARY_COVERS_PER_ROOM)) {
                            if (prewarmedCovers >= PREWARM_LIBRARY_MAX_COVERS) break@outer
                            currentCoroutineContext().ensureActive()
                            val cover = session.existingCoverFile ?: continue
                            if (ThumbnailCache.load(cover) != null) {
                                prewarmedCovers++
                            }
                            val metaDuration = session.meta?.durationMillis ?: 0L
                            if (metaDuration > 0L) {
                                mediaCache.putIfAbsent(
                                    session.dir.absolutePath,
                                    SessionMedia(
                                        thumbnail = cover,
                                        durationMillis = metaDuration,
                                        thumbnailVersion = session.existingCoverLastModifiedMillis,
                                        stamp = SessionMediaStamp(
                                            lastModifiedMillis = session.lastModifiedMillis,
                                            occupiedBytes = session.occupiedBytes,
                                            segmentCount = session.segmentCount,
                                            metaDurationMillis = metaDuration,
                                            hadFfmpeg = hadFfmpeg,
                                        ),
                                        hasDanmaku = session.hasDanmaku,
                                    ),
                                )
                            }
                        }
                    }
                }

                // 预热剪辑专区前 6 个草稿的已有本地封面（仅读已存在图片，绝不拉起 ffmpeg）
                if (!prewarmedProjects.isNullOrEmpty()) {
                    val projectStore = EditingStorage.projects(recRoot)
                    for (entry in prewarmedProjects.take(PREWARM_EDITING_MAX_COVERS)) {
                        currentCoroutineContext().ensureActive()
                        val previewKey = MediaScreenCache.editingPreviewKey(projectsRootKey, entry)
                        if (MediaScreenCache.editingPreviewPathsByKey.containsKey(previewKey)) continue
                        val projectDir = projectStore.dirOf(entry.id)
                        val coverFile = resolveExistingProjectCoverNoFfmpeg(recRoot, projectDir, entry.project) ?: continue
                        if (ThumbnailCache.load(coverFile) != null) {
                            MediaScreenCache.editingPreviewPathsByKey.putIfAbsent(previewKey, coverFile.absolutePath)
                        }
                    }
                }
            }
        } finally {
            stage1PrewarmDone = true
        }
    }

    // 剪辑工作台托管于 ClipEditorWindowController：支持页内编辑与独立弹出窗口无缝切换
    val editorWindowState by com.liverec.desktop.ui.editing.ClipEditorWindowController.state.collectAsState()
    val editingProjectId = editorWindowState.projectId.takeIf { editorWindowState.activeInMain }
    var demoEditorSession by remember { mutableStateOf<GuideDemoEditorSession?>(null) }
    LaunchedEffect(Unit) {
        onNavRequested = {
            navChangedByKeyboard = false
            selectedNav = it
            usageOpen = false
            playback = null
            demoEditorSession = null
        }
        onOpenLibraryRoomRequested = { roomKey ->
            navChangedByKeyboard = false
            libraryTargetRoomKey = roomKey
            libraryTargetNonce++
            selectedNav = NavItem.LIBRARY
            usageOpen = false
            playback = null
            demoEditorSession = null
        }
        onOpenPlaybackRequested = { req ->
            navChangedByKeyboard = false
            usageOpen = false
            demoEditorSession = null
            playback = req
        }
        onOpenEditorProjectRequested = { projectId ->
            navChangedByKeyboard = false
            usageOpen = false
            playback = null
            demoEditorSession = null
            val openedInPopout = com.liverec.desktop.ui.editing.ClipEditorWindowController.openProject(projectId)
            if (openedInPopout) {
                onFocusEditorPopoutWindowRequested?.invoke()
            } else {
                selectedNav = NavItem.EDITING
            }
        }
    }

    // 离开剪辑专区再回来时回到列表页（仅关闭主窗内嵌态，不影响已弹出的独立剪辑窗口）。
    LaunchedEffect(selectedNav) {
        if (selectedNav != NavItem.EDITING) {
            if (com.liverec.desktop.ui.editing.ClipEditorWindowController.state.value.activeInMain) {
                com.liverec.desktop.ui.editing.ClipEditorWindowController.closeProject()
            }
            demoEditorSession = null
        }
    }

    // 首次启动向导：没确认过就整屏渲染向导，确认过就渲染原来的东西。
    val onboardingSeenAt by MonitorHost.store.onboardingSeenAtMillis.collectAsState()
    val overviewTourSeenAt by MonitorHost.store.overviewTourSeenAtMillis.collectAsState()
    val completedGuideTourIds by MonitorHost.store.completedGuideTourIds.collectAsState()
    var onboardingDismissed by remember { mutableStateOf(false) }
    var playerFullscreen by remember { mutableStateOf(false) }
    val latestOnPlayerFullscreenChanged by rememberUpdatedState(onPlayerFullscreenChanged)
    LaunchedEffect(playerFullscreen) {
        latestOnPlayerFullscreenChanged?.invoke(playerFullscreen)
    }
    DisposableEffect(Unit) {
        onDispose { latestOnPlayerFullscreenChanged?.invoke(false) }
    }

    // 根部只订阅主题模式、界面语言与关闭策略；录制/回放/转码/主播状态全部下沉到侧栏角标与各页面内部。
    val themeMode by remember {
        MonitorHost.config.map { it.themeMode }.distinctUntilChanged()
    }.collectAsState(initial = MonitorHost.config.value.themeMode)
    val appLanguageCode by remember {
        MonitorHost.config.map { it.appLanguage }.distinctUntilChanged()
    }.collectAsState(initial = MonitorHost.config.value.appLanguage)
    val minimizeToTrayOnClose by remember {
        MonitorHost.config.map { it.minimizeToTrayOnClose }.distinctUntilChanged()
    }.collectAsState(initial = MonitorHost.config.value.minimizeToTrayOnClose)
    val card3dEffectsEnabled by remember {
        MonitorHost.config.map { it.card3dEffectsEnabled }.distinctUntilChanged()
    }.collectAsState(initial = MonitorHost.config.value.card3dEffectsEnabled)

    val isDark = themeMode != "light"
    val currentLanguage = remember(appLanguageCode) { AppLanguage.fromCode(appLanguageCode) }
    val strings = remember(currentLanguage) { appStringsFor(currentLanguage) }
    val modalBlurTracker = remember { ModalBlurTracker() }
    val chromeActions = remember(windowScope, windowState, windowState?.placement, onCloseWindow, minimizeToTrayOnClose) {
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
                minimizeToTrayOnClose = minimizeToTrayOnClose,
                onRestoreToBounds = { bounds ->
                    windowState.placement = WindowPlacement.Floating
                    windowState.size = DpSize(bounds.width.dp, bounds.height.dp)
                    windowState.position = WindowPosition(bounds.x.dp, bounds.y.dp)
                    val w = windowScope.window
                    (w as? androidx.compose.ui.awt.ComposeWindow)?.placement = WindowPlacement.Floating
                    w.setBounds(bounds.x, bounds.y, bounds.width, bounds.height)
                },
            )
        }
    }

    val scope = rememberCoroutineScope()
    var settingsInitialTab by remember { mutableStateOf(SettingsTab.RECORDING) }
    var settingsTabNonce by remember { mutableIntStateOf(0) }
    val openSubtitleSettings: () -> Unit = {
        playback = null
        usageOpen = false
        navChangedByKeyboard = false
        settingsInitialTab = SettingsTab.SUBTITLE
        settingsTabNonce++
        selectedNav = NavItem.SETTINGS
    }
    var isDraggingExternal by remember { mutableStateOf(false) }
    var droppedRoomPrefill by remember { mutableStateOf<String?>(null) }
    var droppedConfigImport by remember { mutableStateOf<Pair<ImportedConfig, MergeOutcome>?>(null) }
    var dropFeedback by remember { mutableStateOf<FeedbackMessage?>(null) }
    var editorDropHandler by remember { mutableStateOf<((List<java.io.File>) -> Unit)?>(null) }
    val isEditorActive = selectedNav == NavItem.EDITING && (editingProjectId != null || demoEditorSession != null)
    val latestLanguage by rememberUpdatedState(currentLanguage)
    val onboardingVisible = !onboardingDismissed && shouldShowOnboarding(onboardingSeenAt)
    val guideRegistry = remember { GuideAnchorRegistry() }
    val guideController = remember {
        GuideController(
            onNavigate = { dest ->
                usageOpen = false
                navChangedByKeyboard = false
                if (dest.expandSidebar) {
                    sidebarExpanded = true
                } else if (dest.collapseSidebar) {
                    sidebarExpanded = false
                }
                when (dest.demoMode) {
                    GuideDemoMode.PLAYER -> {
                        if (com.liverec.desktop.ui.editing.ClipEditorWindowController.state.value.activeInMain) {
                            com.liverec.desktop.ui.editing.ClipEditorWindowController.closeProject()
                        }
                        demoEditorSession = null
                        selectedNav = dest.nav
                        if (playback?.demoSession == null) {
                            playback = GuideDemoFixtures.createDemoPlaybackRequest(latestLanguage)
                        }
                    }
                    GuideDemoMode.CLIP_EDITOR -> {
                        playback = null
                        if (com.liverec.desktop.ui.editing.ClipEditorWindowController.state.value.activeInMain) {
                            com.liverec.desktop.ui.editing.ClipEditorWindowController.closeProject()
                        }
                        if (demoEditorSession == null) {
                            demoEditorSession = GuideDemoFixtures.createDemoEditorSession(latestLanguage)
                        }
                        selectedNav = NavItem.EDITING
                    }
                    GuideDemoMode.NONE -> {
                        playback = null
                        if (com.liverec.desktop.ui.editing.ClipEditorWindowController.state.value.activeInMain) {
                            com.liverec.desktop.ui.editing.ClipEditorWindowController.closeProject()
                        }
                        demoEditorSession = null
                        if (dest.nav == NavItem.SETTINGS && dest.settingsTab != null) {
                            settingsInitialTab = dest.settingsTab
                            settingsTabNonce++
                        }
                        selectedNav = dest.nav
                    }
                }
                dest.scrollToAnchor?.let { target ->
                    guideRegistry.requestScrollTo(target)
                }
            },
            onOverviewDismissed = {
                MonitorHost.store.markOverviewTourSeen(System.currentTimeMillis())
            },
            onTourCompleted = { tourId ->
                MonitorHost.store.markGuideTourCompleted(tourId.storageKey)
            },
            onOpenHubAfterFinish = {
                playback = null
                usageOpen = false
                if (com.liverec.desktop.ui.editing.ClipEditorWindowController.state.value.activeInMain) {
                    com.liverec.desktop.ui.editing.ClipEditorWindowController.closeProject()
                }
                demoEditorSession = null
                navChangedByKeyboard = false
                settingsInitialTab = SettingsTab.GENERAL
                settingsTabNonce++
                selectedNav = NavItem.SETTINGS
                guideRegistry.requestScrollTo(GuideAnchorId.SETTINGS_SECTION_GENERAL_GUIDE_HUB)
            },
            onTourEnded = {
                if (playback?.demoSession != null) {
                    playback = null
                }
                if (demoEditorSession != null) {
                    demoEditorSession = null
                }
            },
        )
    }
    var autoOverviewTriggered by remember { mutableStateOf(false) }
    val latestOnboardingVisible by rememberUpdatedState(onboardingVisible)
    val latestPlayback by rememberUpdatedState(playback)
    val latestEditingProjectId by rememberUpdatedState(editingProjectId)
    val latestDroppedRoomPrefill by rememberUpdatedState(droppedRoomPrefill)
    val latestDroppedConfigImport by rememberUpdatedState(droppedConfigImport)
    val latestConfirmExitComparison by rememberUpdatedState(confirmExitComparison)
    LaunchedEffect(onboardingVisible, onboardingSeenAt, overviewTourSeenAt, showcasePreview, initialPlayback) {
        if (
            !autoOverviewTriggered &&
            !onboardingVisible &&
            !showcasePreview &&
            initialPlayback == null &&
            shouldShowOverviewTour(onboardingSeenAt, overviewTourSeenAt) &&
            !guideController.isActive
        ) {
            autoOverviewTriggered = true
            delay(260L)
            val canAutoStart = !guideController.isActive &&
                !latestOnboardingVisible &&
                latestPlayback == null &&
                latestEditingProjectId == null &&
                latestDroppedRoomPrefill == null &&
                latestDroppedConfigImport == null &&
                !latestConfirmExitComparison &&
                shouldShowOverviewTour(
                    MonitorHost.store.onboardingSeenAtMillis.value,
                    MonitorHost.store.overviewTourSeenAtMillis.value,
                )
            if (canAutoStart) {
                guideController.start(GuideTourId.OVERVIEW, GuideStartSource.AUTO_FIRST_LAUNCH)
            }
        }
    }

    InstallWindowDropTarget(
        window = windowScope?.window,
        onDragActiveChanged = { isDraggingExternal = it },
        onDropPayload = { payload ->
            if (isEditorActive) {
                val handler = editorDropHandler
                if (handler != null && payload.files.isNotEmpty()) {
                    handler(payload.files)
                } else {
                    dropFeedback = FeedbackMessage(DesktopFeedbackTone.Info, strings.dropInvalidEditor)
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
                                dropFeedback = FeedbackMessage(DesktopFeedbackTone.Warning, strings.dropInvalidJson)
                            }
                        }
                    }
                    playbackTarget != null -> scope.launch {
                        val request = withContext(Dispatchers.IO) {
                            playbackRequestForTarget(playbackTarget, strings.dropPlaybackSubtitle)
                        }
                        if (request != null) playback = request
                        else dropFeedback = FeedbackMessage(DesktopFeedbackTone.Warning, strings.dropNoPlayableMedia)
                    }
                    !payload.text.isNullOrBlank() -> {
                        navChangedByKeyboard = false
                        selectedNav = NavItem.MONITOR
                        usageOpen = false
                        droppedRoomPrefill = payload.text
                    }
                    else -> {
                        dropFeedback = FeedbackMessage(DesktopFeedbackTone.Info, strings.dropUnsupportedPayload)
                    }
                }
            }
        },
    )

    var navTransitionSettling by remember { mutableStateOf(false) }
    var settledNavSeen by remember { mutableStateOf(false) }
    LaunchedEffect(selectedNav, usageOpen) {
        if (!settledNavSeen) {
            settledNavSeen = true
            return@LaunchedEffect
        }
        navTransitionSettling = true
        try {
            delay(250L)
        } finally {
            navTransitionSettling = false
        }
    }

    LiveRecDesktopTheme(isDark = isDark, language = currentLanguage) {
        RecordingPulseAllowedHost {
        CompositionLocalProvider(
            LocalModalBlurTracker provides modalBlurTracker,
            LocalWindowDragScope provides windowScope,
            LocalWindowChromeActions provides chromeActions,
            LocalGuideAnchorRegistry provides guideRegistry,
        ) {
            val isFloatingWindow = windowScope != null && windowState?.placement == WindowPlacement.Floating && !playerFullscreen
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
                WindowResizeFreezeHost(modifier = Modifier.fillMaxSize()) {
                WindowAmbientPhaseHost(
                    active = windowVisible &&
                        !onboardingVisible &&
                        !usageOpen &&
                        !navTransitionSettling &&
                        selectedNav in AMBIENT_SHOWCASE_TABS &&
                        playback == null &&
                        !isEditorActive,
                    card3dEffectsEnabled = card3dEffectsEnabled,
                ) {
                val shellFocusRequester = remember { FocusRequester() }
                val focusManager = LocalFocusManager.current
                LaunchedEffect(selectedNav, usageOpen) {
                    // 切页瞬间强制清理旧页（含保活隐藏页）的键盘焦点，杜绝按键仍落入隐藏槽位搜索框或按钮
                    runCatching { focusManager.clearFocus(force = true) }
                }
                LaunchedEffect(onboardingVisible) {
                    if (!onboardingVisible) runCatching { shellFocusRequester.requestFocus() }
                }
                LaunchedEffect(usageOpen) {
                    if (usageOpen) runCatching { shellFocusRequester.requestFocus() }
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(AppleColors.WindowBackground)
                        .focusRequester(shellFocusRequester)
                        .focusable()
                        .onKeyEvent { event ->
                            if (isEditorActive ||
                                playback != null ||
                                onboardingVisible ||
                                modalBlurTracker.activeCount > 0 ||
                                droppedRoomPrefill != null ||
                                droppedConfigImport != null
                            ) {
                                return@onKeyEvent false
                            }
                            if (event.type == KeyEventType.KeyDown &&
                                event.key == Key.Escape &&
                                !usageOpen &&
                                selectedNav == NavItem.MULTIVIEW &&
                                com.liverec.desktop.multiview.MultiViewController.state.value.focusedSlotIndex != null
                            ) {
                                com.liverec.desktop.multiview.MultiViewController.clearFocusSlot()
                                return@onKeyEvent true
                            }
                            if (event.type != KeyEventType.KeyDown ||
                                !event.isCtrlPressed ||
                                event.isAltPressed ||
                                event.isMetaPressed ||
                                event.isShiftPressed
                            ) {
                                return@onKeyEvent false
                            }
                            val targetIndex = when (event.key) {
                                Key.One -> 0
                                Key.Two -> 1
                                Key.Three -> 2
                                Key.Four -> 3
                                Key.Five -> 4
                                Key.Six -> 5
                                Key.Seven -> 6
                                Key.Eight -> 7
                                else -> -1
                            }
                            if (targetIndex in NavItem.entries.indices) {
                                navChangedByKeyboard = true
                                selectedNav = NavItem.entries[targetIndex]
                                usageOpen = false
                                true
                            } else {
                                false
                            }
                        },
                ) {
                val shellStage = when {
                    selectedNav == NavItem.EDITING && (editingProjectId != null || demoEditorSession != null) -> MainShellStage.EDITOR
                    onboardingVisible -> MainShellStage.ONBOARDING
                    else -> MainShellStage.WORKSPACE
                }
                var activeEditingProjectId by remember { mutableStateOf(editingProjectId ?: demoEditorSession?.projectId) }
                var activeDemoEditorSession by remember { mutableStateOf(demoEditorSession) }
                if (editingProjectId != null) {
                    activeEditingProjectId = editingProjectId
                    activeDemoEditorSession = null
                } else if (demoEditorSession != null) {
                    activeEditingProjectId = demoEditorSession!!.projectId
                    activeDemoEditorSession = demoEditorSession
                }
                var previousShellStage by remember { mutableStateOf(shellStage) }
                LaunchedEffect(shellStage) {
                    val wasFromEditor = previousShellStage == MainShellStage.EDITOR
                    previousShellStage = shellStage
                    if (shellStage != MainShellStage.EDITOR) {
                        editorDropHandler = null
                    }
                    if (wasFromEditor && shellStage == MainShellStage.WORKSPACE) {
                        withFrameNanos { }
                        runCatching { shellFocusRequester.requestFocus() }
                    }
                }
                AnimatedContent(
                    targetState = shellStage,
                    transitionSpec = {
                        when {
                            editorWindowState.isTransferring || editorWindowState.poppedOut ->
                                EnterTransition.None togetherWith ExitTransition.None
                            initialState == MainShellStage.EDITOR || targetState == MainShellStage.EDITOR ->
                                AppMotion.drillTransitionSpec(isForward = targetState == MainShellStage.EDITOR)
                            else ->
                                fadeIn(tween(180, delayMillis = 20, easing = AppMotion.EaseOutFluid)) togetherWith
                                    fadeOut(tween(110, easing = AppMotion.EaseOutFluid))
                        }
                    },
                    label = "shell_stage_transition",
                ) { stage ->
                when (stage) {
                    MainShellStage.EDITOR -> {
                        activeEditingProjectId?.let { projId ->
                            val mainEditorWindowActions = remember(projId, activeDemoEditorSession) {
                                com.liverec.desktop.ui.editing.ClipEditorWindowActions(
                                    isPopoutWindow = false,
                                    canPopout = activeDemoEditorSession == null,
                                    onTogglePopout = {
                                        com.liverec.desktop.ui.editing.ClipEditorWindowController.popOut(projId)
                                    },
                                )
                            }
                            CompositionLocalProvider(
                                com.liverec.desktop.ui.editing.LocalClipEditorWindowActions provides mainEditorWindowActions,
                            ) {
                                ClipEditorScreen(
                                    projectId = projId,
                                    demoSession = activeDemoEditorSession,
                                    guideForceSpeechCut = guideController.currentStep?.destination?.editorOpenSpeechCut == true,
                                    onBack = {
                                        com.liverec.desktop.ui.editing.ClipEditorWindowController.closeProject()
                                        demoEditorSession = null
                                    },
                                    onNavigateToExports = {
                                        navChangedByKeyboard = false
                                        com.liverec.desktop.ui.editing.ClipEditorWindowController.closeProject()
                                        demoEditorSession = null
                                        selectedNav = NavItem.EXPORT
                                    },
                                    onRegisterDropHandler = { handler -> editorDropHandler = handler },
                                )
                            }
                        }
                    }
                    MainShellStage.ONBOARDING -> {
                        OnboardingScreen(
                            onDone = {
                                onboardingDismissed = true
                                MonitorHost.store.markOnboardingSeen(System.currentTimeMillis())
                            },
                        )
                    }
                    MainShellStage.WORKSPACE -> {
                    // 播放器是**叠在上面的一层**，不是整窗替换，保留底层页面状态。
                    // 弹窗遮罩由 DesktopModalDialog 自带柔和半透明压暗层承担，不再对整窗施加实时 GPU Blur。
                    val onSelectNav = remember {
                        { nav: NavItem ->
                            navChangedByKeyboard = false
                            if (nav == NavItem.SETTINGS) {
                                settingsInitialTab = SettingsTab.RECORDING
                            }
                            selectedNav = nav
                            usageOpen = false
                        }
                    }
                    Column(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                    if (showcasePreview || onExitComparison != null) {
                        WindowDragHandleArea(modifier = Modifier.fillMaxWidth(), onDoubleClick = chromeActions?.onToggleMaximize) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(32.dp)
                                .background(AppleColors.AccentSoft)
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(AppleColors.Accent))
                            Text(
                                text = if (showcasePreview) tr("示例预览") else tr("新版对比"),
                                color = AppleColors.Accent,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                            )
                            Text(
                                text = if (showcasePreview) tr("示例内容保存在独立目录，主播与录制操作不会连接平台。") else tr("与原版共用设置和录像，修改会同步生效。"),
                                modifier = Modifier.weight(1f),
                                color = AppleColors.LabelSecondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                            if (onExitComparison != null) {
                                DesktopGhostButton(onClick = { confirmExitComparison = true }, hoverWash = true) {
                                    Text(tr("退出对比"), color = AppleColors.LabelPrimary, fontSize = 12.sp)
                                }
                            }
                        }
                        }
                    }
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        val sidebarWidth by androidx.compose.animation.core.animateDpAsState(
                            targetValue = if (sidebarExpanded) 216.dp else 70.dp,
                            animationSpec = androidx.compose.animation.core.tween(
                                durationMillis = 240,
                                easing = AppMotion.EaseDrawer,
                            ),
                            label = "sidebar_width",
                        )
                        val allowSidebarPulse = selectedNav != NavItem.MULTIVIEW && playback == null && !isEditorActive
                        LiveMacSidebar(
                            selected = if (usageOpen) null else selectedNav,
                            onSelect = onSelectNav,
                            onOpenUsage = {
                                navChangedByKeyboard = false
                                usageOpen = true
                            },
                            onOpenAbout = {
                                navChangedByKeyboard = false
                                selectedNav = NavItem.ABOUT
                                usageOpen = false
                            },
                            onSelectLanguage = { lang ->
                                MonitorHost.store.updateConfig { it.copy(appLanguage = lang.code) }
                            },
                            isDark = isDark,
                            expanded = sidebarExpanded,
                            onToggleExpanded = { sidebarExpanded = !sidebarExpanded },
                            allowActivityPulse = allowSidebarPulse,
                            modifier = Modifier.width(sidebarWidth).fillMaxHeight(),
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
                                .clipToBounds()
                                .background(AppleColors.WindowBackground)
                                .desktopCanvasAtmosphere(),
                        ) {
                            // 高频 3 页（主播监控 / 录播媒体库 / 剪辑专区）条件保活 + 启动空闲阶段 2 底层 1 帧实绘热身：
                            // 仅保活 3 个轻工作区，非活跃槽位跳过 measure/place（0 GPU 绘制、0 焦点、0 轮询），
                            // 首次打开后底层静默实绘 1 帧预编译 D3D12 PSO / 内部类 / 字形，彻底消除首点卡顿。
                            val initialKeepTab = remember {
                                if (!usageOpen && selectedNav in KEEP_ALIVE_TABS) selectedNav else NavItem.MONITOR
                            }
                            var mountedKeepAliveTabs by remember { mutableStateOf(setOf(initialKeepTab)) }
                            var prewarmPaintingTab by remember { mutableStateOf<NavItem?>(null) }
                            var showPrewarmProbe by remember { mutableStateOf(false) }
                            if (!usageOpen && selectedNav in KEEP_ALIVE_TABS && selectedNav !in mountedKeepAliveTabs) {
                                mountedKeepAliveTabs = mountedKeepAliveTabs + selectedNav
                            }

                            val windowRecordingPulseAllowed = rememberRecordingPulseAllowed()
                            val isWindowResizingNow = LocalIsWindowResizing.current
                            val isWindowDraggingNow = LocalIsWindowDragging.current
                            val latestWindowVisible by rememberUpdatedState(windowVisible)
                            val latestIsResizing by rememberUpdatedState(isWindowResizingNow)
                            val latestIsDragging by rememberUpdatedState(isWindowDraggingNow)
                            val latestPlayback by rememberUpdatedState(playback)
                            val latestIsEditorActive by rememberUpdatedState(isEditorActive)
                            val latestUsageOpen by rememberUpdatedState(usageOpen)
                            val latestOnboarding by rememberUpdatedState(onboardingVisible)
                            val latestNavTransitionSettling by rememberUpdatedState(navTransitionSettling)
                            val latestModalCount by rememberUpdatedState(modalBlurTracker.activeCount)
                            val latestMountedTabs by rememberUpdatedState(mountedKeepAliveTabs)

                            LaunchedEffect(stage1PrewarmDone, stage2PrewarmDone, windowScope != null, showcasePreview) {
                                if (stage2PrewarmDone || !stage1PrewarmDone || windowScope == null || showcasePreview) {
                                    return@LaunchedEffect
                                }
                                suspend fun awaitIdleWindow() {
                                    while (
                                        !latestWindowVisible ||
                                        latestIsResizing ||
                                        latestIsDragging ||
                                        latestPlayback != null ||
                                        latestIsEditorActive ||
                                        latestUsageOpen ||
                                        latestOnboarding ||
                                        latestNavTransitionSettling ||
                                        latestModalCount > 0
                                    ) {
                                        delay(200L)
                                    }
                                }
                                try {
                                    // 步 A：底层静默实绘录播媒体库 1~2 帧，预编译 131 个类、DirectWrite 字形与 RoomGroupRow D3D12 PSO
                                    awaitIdleWindow()
                                    if (NavItem.LIBRARY !in latestMountedTabs) {
                                        mountedKeepAliveTabs = mountedKeepAliveTabs + NavItem.LIBRARY
                                        prewarmPaintingTab = NavItem.LIBRARY
                                        withFrameNanos { }
                                        withFrameNanos { }
                                        prewarmPaintingTab = null
                                        delay(PREWARM_STAGE2_STEP_GAP_MS)
                                    }

                                    // 步 B：底层静默实绘剪辑专区 1~2 帧，预编译 71 个类及全应用 luminous3dCard / VideoDurationBadge PSO
                                    awaitIdleWindow()
                                    if (NavItem.EDITING !in latestMountedTabs) {
                                        mountedKeepAliveTabs = mountedKeepAliveTabs + NavItem.EDITING
                                        prewarmPaintingTab = NavItem.EDITING
                                        withFrameNanos { }
                                        withFrameNanos { }
                                        prewarmPaintingTab = null
                                        delay(PREWARM_STAGE2_STEP_GAP_MS)
                                    }

                                    // 步 C：底层 1~2 帧轻量探针（画完即销毁、0 MB 常驻），预编译主播抽屉与录播二级专属组件 PSO 与冷图标
                                    awaitIdleWindow()
                                    showPrewarmProbe = true
                                    withFrameNanos { }
                                    withFrameNanos { }
                                    showPrewarmProbe = false
                                    stage2PrewarmDone = true
                                } finally {
                                    prewarmPaintingTab = null
                                    showPrewarmProbe = false
                                }
                            }

                            // 统一全 8 页 + 空间用量页的丝滑空间过渡：
                            // 无论保活页互切、非保活页互切还是跨轨切换，全部走同一套「方向轻滑 + 柔顺淡入淡出 + 0.988->1.0 轻景深」，
                            // 同时保留高频 3 页保活与静止期零 GPU 额外绘制开销，键盘快捷键仍 0ms 直切。
                            val currentRoute = WorkspaceRoute(usageOpen = usageOpen, nav = selectedNav)
                            var settledRoute by remember { mutableStateOf(currentRoute) }
                            var exitingKeepAliveTab by remember { mutableStateOf<NavItem?>(null) }
                            var transitionDir by remember { mutableIntStateOf(1) }
                            var transitionIsDrill by remember { mutableStateOf(false) }
                            var pendingKeepAliveAnimate by remember { mutableStateOf(false) }
                            val keepAliveEnterProgress = remember { Animatable(1f) }
                            val keepAliveExitProgress = remember { Animatable(1f) }
                            var keepAliveAnimSeq by remember { mutableIntStateOf(0) }
                            var startedKeepAliveAnimSeq by remember { mutableIntStateOf(0) }
                            val densityPx = androidx.compose.ui.platform.LocalDensity.current.density

                            if (currentRoute != settledRoute) {
                                val prev = settledRoute
                                settledRoute = currentRoute
                                val animateNow = !navChangedByKeyboard &&
                                    !isWindowResizingNow &&
                                    windowRecordingPulseAllowed
                                pendingKeepAliveAnimate = animateNow
                                if (animateNow) {
                                    transitionDir = if (currentRoute.orderIndex >= prev.orderIndex) 1 else -1
                                    transitionIsDrill = prev.usageOpen != currentRoute.usageOpen
                                    exitingKeepAliveTab = if (prev.isKeepAlive) prev.nav else null
                                } else {
                                    exitingKeepAliveTab = null
                                }
                                keepAliveAnimSeq++
                            }
                            LaunchedEffect(keepAliveAnimSeq) {
                                if (keepAliveAnimSeq == startedKeepAliveAnimSeq) return@LaunchedEffect
                                startedKeepAliveAnimSeq = keepAliveAnimSeq
                                if (!pendingKeepAliveAnimate) {
                                    keepAliveEnterProgress.snapTo(1f)
                                    keepAliveExitProgress.snapTo(1f)
                                    exitingKeepAliveTab = null
                                    return@LaunchedEffect
                                }
                                val hasEnteringKeepAlive = currentRoute.isKeepAlive
                                val capturedExiting = exitingKeepAliveTab
                                coroutineScope {
                                    if (hasEnteringKeepAlive) {
                                        keepAliveEnterProgress.snapTo(0f)
                                        launch {
                                            keepAliveEnterProgress.animateTo(
                                                targetValue = 1f,
                                                animationSpec = tween(
                                                    durationMillis = AppMotion.PageEnterMs + 25,
                                                    easing = AppMotion.EaseDrawer,
                                                ),
                                            )
                                        }
                                    } else {
                                        keepAliveEnterProgress.snapTo(1f)
                                    }
                                    if (capturedExiting != null) {
                                        keepAliveExitProgress.snapTo(0f)
                                        launch {
                                            try {
                                                keepAliveExitProgress.animateTo(
                                                    targetValue = 1f,
                                                    animationSpec = tween(
                                                        durationMillis = AppMotion.PageExitMs + 25,
                                                        easing = AppMotion.EaseOutFluid,
                                                    ),
                                                )
                                            } finally {
                                                if (exitingKeepAliveTab == capturedExiting) {
                                                    exitingKeepAliveTab = null
                                                }
                                            }
                                        }
                                    } else {
                                        keepAliveExitProgress.snapTo(1f)
                                    }
                                }
                            }

                            val transientTarget: WorkspaceRoute? = if (!currentRoute.isKeepAlive) currentRoute else null
                            val transientTransition = updateTransition(
                                targetState = transientTarget,
                                label = "main_nav_transition",
                            )
                            val showTransientSlot = transientTransition.currentState != null ||
                                transientTransition.targetState != null

                            Layout(
                                modifier = Modifier.fillMaxSize(),
                                content = {
                                    for (keepTab in KEEP_ALIVE_TABS_ORDER) {
                                        if (keepTab in mountedKeepAliveTabs) {
                                            key(keepTab) {
                                                val isActiveSlot = currentRoute.isKeepAlive && currentRoute.nav == keepTab
                                                val isExitingSlot = !isActiveSlot && exitingKeepAliveTab == keepTab
                                                val isPrewarmPaintSlot = !isActiveSlot && !isExitingSlot && prewarmPaintingTab == keepTab
                                                val slotZ = when {
                                                    isActiveSlot -> 2f
                                                    isExitingSlot -> 1f
                                                    else -> 0f
                                                }
                                                CompositionLocalProvider(LocalTabActive provides isActiveSlot) {
                                                    Box(
                                                        modifier = Modifier
                                                            .layoutId(
                                                                KeepAliveSlotTag(
                                                                    active = isActiveSlot || isExitingSlot,
                                                                    prewarmPaint = isPrewarmPaintSlot,
                                                                    zOrder = slotZ,
                                                                ),
                                                            )
                                                            .fillMaxSize()
                                                            .background(AppleColors.WindowBackground)
                                                            .desktopCanvasAtmosphere()
                                                            .focusProperties {
                                                                canFocus = isActiveSlot
                                                                enter = { if (isActiveSlot) FocusRequester.Default else FocusRequester.Cancel }
                                                            }
                                                            .then(if (isActiveSlot) Modifier else Modifier.clearAndSetSemantics {})
                                                            .graphicsLayer {
                                                                if (isWindowResizingNow || !windowRecordingPulseAllowed) return@graphicsLayer
                                                                val pendingFrame = keepAliveAnimSeq != startedKeepAliveAnimSeq
                                                                if (isActiveSlot) {
                                                                    val p = if (pendingFrame) {
                                                                        if (pendingKeepAliveAnimate) 0f else 1f
                                                                    } else {
                                                                        keepAliveEnterProgress.value
                                                                    }
                                                                    if (p < 0.999f) {
                                                                        alpha = (p / 0.82f).coerceIn(0f, 1f)
                                                                        val sc = 0.988f + 0.012f * p
                                                                        scaleX = sc
                                                                        scaleY = sc
                                                                        if (transitionIsDrill) {
                                                                            translationX = -(1f - p) * 24f * densityPx
                                                                        } else {
                                                                            translationY = (1f - p) * 14f * densityPx * transitionDir
                                                                        }
                                                                    }
                                                                } else if (isExitingSlot) {
                                                                    val ep = if (pendingFrame) 0f else keepAliveExitProgress.value
                                                                    alpha = (1f - ep).coerceIn(0f, 1f)
                                                                    val sc = 1f - 0.007f * ep
                                                                    scaleX = sc
                                                                    scaleY = sc
                                                                    if (!transitionIsDrill) {
                                                                        translationY = -ep * 7f * densityPx * transitionDir
                                                                    }
                                                                }
                                                            },
                                                    ) {
                                                        when (keepTab) {
                                                            NavItem.MONITOR -> MonitorScreen(
                                                                viewState = monitorView,
                                                                onRequestPlay = { playback = it },
                                                                hotkeyStatusFlow = hotkeyStatusFlow,
                                                                showcasePreview = showcasePreview,
                                                            )
                                                            NavItem.LIBRARY -> LibraryScreen(
                                                                onRequestPlay = { playback = it },
                                                                targetRoomKey = libraryTargetRoomKey,
                                                                targetRoomNonce = libraryTargetNonce,
                                                                onTargetRoomConsumed = { libraryTargetRoomKey = null },
                                                                onOpenSubtitleSettings = openSubtitleSettings,
                                                                onStartPlayerDemoGuide = {
                                                                    guideController.start(GuideTourId.PLAYER_DEEP_DIVE, GuideStartSource.EMPTY_STATE)
                                                                },
                                                            )
                                                            NavItem.EDITING -> EditingScreen(
                                                                onOpenEditor = { projectId ->
                                                                    val openedInPopout = com.liverec.desktop.ui.editing.ClipEditorWindowController.openProject(projectId)
                                                                    if (openedInPopout) {
                                                                        onFocusEditorPopoutWindowRequested?.invoke()
                                                                    }
                                                                },
                                                                onNavigateToExports = {
                                                                    navChangedByKeyboard = false
                                                                    selectedNav = NavItem.EXPORT
                                                                },
                                                                onNavigateToQueue = {
                                                                    navChangedByKeyboard = false
                                                                    selectedNav = NavItem.CONVERSION
                                                                },
                                                                onStartEditorDemoGuide = {
                                                                    guideController.start(GuideTourId.CLIP_EDITOR_WORKBENCH, GuideStartSource.EMPTY_STATE)
                                                                },
                                                                poppedOutProjectId = editorWindowState.projectId.takeIf { editorWindowState.poppedOut },
                                                                onFocusPoppedOutEditor = { onFocusEditorPopoutWindowRequested?.invoke() },
                                                                onDockPoppedOutEditor = {
                                                                    com.liverec.desktop.ui.editing.ClipEditorWindowController.dockToMain {
                                                                        navChangedByKeyboard = false
                                                                        selectedNav = NavItem.EDITING
                                                                    }
                                                                },
                                                            )
                                                            NavItem.MULTIVIEW -> MultiViewScreen(
                                                                isPopoutWindow = false,
                                                                hostVisible = isActiveSlot && windowVisible && playback == null && !usageOpen,
                                                                onRequestPlay = { playback = it },
                                                                onOpenEditor = { projectId ->
                                                                    val openedInPopout = com.liverec.desktop.ui.editing.ClipEditorWindowController.openProject(projectId)
                                                                    if (openedInPopout) {
                                                                        onFocusEditorPopoutWindowRequested?.invoke()
                                                                    } else {
                                                                        navChangedByKeyboard = false
                                                                        selectedNav = NavItem.EDITING
                                                                    }
                                                                },
                                                            )
                                                            else -> Unit
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    if (showPrewarmProbe) {
                                        Box(
                                            modifier = Modifier
                                                .layoutId(KeepAliveSlotTag(active = false, prewarmPaint = true, zOrder = 0f))
                                                .fillMaxSize()
                                                .focusProperties {
                                                    canFocus = false
                                                    enter = { FocusRequester.Cancel }
                                                }
                                                .clearAndSetSemantics {},
                                        ) {
                                            FirstClickGpuWarmupProbe()
                                        }
                                    }

                                    if (showTransientSlot) {
                                        val transientInteractive = transientTarget != null
                                        Box(
                                            modifier = Modifier
                                                .layoutId(
                                                    KeepAliveSlotTag(
                                                        active = true,
                                                        prewarmPaint = false,
                                                        zOrder = if (transientInteractive) 2.5f else 1.2f,
                                                    ),
                                                )
                                                .fillMaxSize()
                                                .focusProperties {
                                                    canFocus = transientInteractive
                                                    enter = { if (transientInteractive) FocusRequester.Default else FocusRequester.Cancel }
                                                }
                                                .then(if (transientInteractive) Modifier else Modifier.clearAndSetSemantics {}),
                                        ) {
                                            transientTransition.AnimatedContent(
                                                transitionSpec = {
                                                    val from = initialState
                                                    val to = targetState
                                                    when {
                                                        navChangedByKeyboard || isWindowResizingNow || !windowRecordingPulseAllowed ->
                                                            EnterTransition.None togetherWith ExitTransition.None
                                                        from == null && to != null -> {
                                                            if (to.usageOpen) {
                                                                AppMotion.drillTransitionSpec(isForward = true)
                                                            } else {
                                                                AppMotion.pageTransitionSpec(direction = transitionDir)
                                                            }
                                                        }
                                                        from != null && to == null -> {
                                                            val exitDur = AppMotion.PageExitMs + 25
                                                            EnterTransition.None togetherWith (
                                                                fadeOut(tween(exitDur, easing = AppMotion.EaseOutFluid)) +
                                                                    scaleOut(targetScale = 0.993f, animationSpec = tween(exitDur, easing = AppMotion.EaseOutFluid)) +
                                                                    slideOutVertically(tween(exitDur, easing = AppMotion.EaseOutFluid)) { -7 * transitionDir }
                                                                )
                                                        }
                                                        from != null && to != null && from.usageOpen != to.usageOpen ->
                                                            AppMotion.drillTransitionSpec(isForward = to.usageOpen)
                                                        else -> {
                                                            val dir = if ((to?.orderIndex ?: 0) >= (from?.orderIndex ?: 0)) 1 else -1
                                                            AppMotion.pageTransitionSpec(direction = dir)
                                                        }
                                                    }
                                                },
                                            ) { route ->
                                                if (route != null) {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .background(AppleColors.WindowBackground)
                                                            .desktopCanvasAtmosphere(),
                                                    ) {
                                                        if (route.usageOpen) {
                                                            UsageScreen(onBack = {
                                                                navChangedByKeyboard = false
                                                                usageOpen = false
                                                            })
                                                        } else {
                                                            when (route.nav) {
                                                                NavItem.EXPORT -> ExportScreen(onRequestPlay = { playback = it })
                                                                NavItem.CONVERSION -> ConversionScreen(showcasePreview = showcasePreview)
                                                                NavItem.SETTINGS -> SettingsScreen(
                                                                    onOpenUsage = {
                                                                        navChangedByKeyboard = false
                                                                        usageOpen = true
                                                                    },
                                                                    initialTab = settingsInitialTab,
                                                                    initialTabNonce = settingsTabNonce,
                                                                    hotkeyStatusFlow = hotkeyStatusFlow,
                                                                    completedGuideTourIds = completedGuideTourIds,
                                                                    onStartGuideTour = { tourId, source ->
                                                                        guideController.start(tourId, source)
                                                                    },
                                                                )
                                                                NavItem.ABOUT -> AboutScreen(onOpenUsage = {
                                                                    navChangedByKeyboard = false
                                                                    usageOpen = true
                                                                })
                                                                else -> Unit
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                },
                            ) { measurables, constraints ->
                                val w = constraints.maxWidth
                                val h = constraints.maxHeight
                                val full = Constraints.fixed(w, h)
                                val activePlaceables = ArrayList<Pair<Placeable, Float>>(2)
                                val prewarmPlaceables = ArrayList<Placeable>(1)
                                for (measurable in measurables) {
                                    val tag = measurable.layoutId as? KeepAliveSlotTag ?: continue
                                    when {
                                        tag.active -> activePlaceables += measurable.measure(full) to tag.zOrder
                                        tag.prewarmPaint -> prewarmPlaceables += measurable.measure(full)
                                    }
                                }
                                layout(w, h) {
                                    for (p in prewarmPlaceables) p.placeRelative(0, 0, zIndex = 0f)
                                    for ((p, z) in activePlaceables) p.placeRelative(0, 0, zIndex = z)
                                }
                            }
                        }
                    }
                    }

                    }
                }
                }

                var activePlayback by remember { mutableStateOf(playback) }
                if (playback != null) {
                    activePlayback = playback
                }
                val latestPlayback by rememberUpdatedState(playback)
                LaunchedEffect(playback) {
                    if (playback == null && activePlayback != null) {
                        delay(200L)
                        if (latestPlayback == null) {
                            activePlayback = null
                            playerFullscreen = false
                        }
                    }
                }
                AnimatedVisibility(
                    visible = playback != null,
                    enter = fadeIn(tween(180, easing = AppMotion.EaseOutFluid)) +
                        slideInVertically(tween(200, easing = AppMotion.EaseDrawer)) { 18 },
                    exit = fadeOut(tween(130, easing = AppMotion.EaseOutFluid)) +
                        slideOutVertically(tween(140, easing = AppMotion.EaseOutFluid)) { 12 },
                    label = "player_overlay_transition",
                ) {
                    activePlayback?.let { current ->
                        key(current) {
                            Box(modifier = Modifier.fillMaxSize()) {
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
                                    onOpenSubtitleSettings = openSubtitleSettings,
                                    demoSession = current.demoSession,
                                    forceDensityOpen = current.demoSession != null &&
                                        guideController.currentStep?.destination?.playerOpenDensity == true,
                                    forceClipBarOpen = current.demoSession != null &&
                                        guideController.currentStep?.destination?.playerOpenClipBar == true,
                                    onFullscreenChanged = { playerFullscreen = it },
                                )
                            }
                        }
                    }
                }

                if (confirmExitComparison && onExitComparison != null) {
                    DesktopConfirmDialog(
                        onDismissRequest = { confirmExitComparison = false },
                        title = tr("退出新版对比？"),
                        message = tr("退出会停止正在进行的录制和转码。已保存的设置会保留，退出后就可以打开原版。"),
                        confirmText = tr("退出对比"),
                        dismissText = tr("继续查看"),
                        onConfirm = onExitComparison,
                    )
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
                                strings.dropConfigImported(mergedOutcome.added, mergedOutcome.duplicates),
                            )
                        },
                        onDismiss = { droppedConfigImport = null },
                    )
                }

                DesktopDropOverlay(
                    visible = isDraggingExternal,
                    title = if (isEditorActive) strings.dropTitleEditor else strings.dropTitleDefault,
                    subtitle = if (isEditorActive) strings.dropSubtitleEditor else strings.dropSubtitleDefault,
                    hints = if (isEditorActive) strings.dropHintsEditor else strings.dropHintsDefault,
                )

                // 窗口级提示合并收口到统一底部列，存在多条提示时垂直错开不再同坐标重叠（无 key 重建保留平滑动效）
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .zIndex(1f)
                        .padding(bottom = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AppFeedbackToastHost(
                        feedback = dropFeedback,
                        onDismiss = { dropFeedback = null },
                        outerPaddingVertical = 0.dp,
                    )

                    if (dropFeedback != null && replaySaveEvent != null) {
                        Spacer(Modifier.height(8.dp))
                    }

                    val event = replaySaveEvent
                    AppFeedbackToastHost(
                        feedback = when (event) {
                            is ReplaySaveEvent.Saved -> FeedbackMessage(
                                DesktopFeedbackTone.Success,
                                formatReplaySavedToastMessage(event, strings),
                            )
                            is ReplaySaveEvent.Failed -> if (event.autoTriggered) {
                                null
                            } else {
                                FeedbackMessage(
                                    DesktopFeedbackTone.Warning,
                                    strings.replaySaveFailed(event.reason),
                                )
                            }
                            null -> null
                        },
                        feedbackKey = event,
                        onDismiss = { if (replaySaveEvent === event) replaySaveEvent = null },
                        outerPaddingVertical = 0.dp,
                        actionLabel = if (event is ReplaySaveEvent.Saved) strings.actionViewRecordings else null,
                        onAction = {
                            if (event is ReplaySaveEvent.Saved) {
                                libraryTargetRoomKey = "${event.platform.key}:${event.roomId}"
                                libraryTargetNonce++
                            }
                            navChangedByKeyboard = false
                            selectedNav = NavItem.LIBRARY
                            usageOpen = false
                            playback = null
                        },
                    )
                }

                WindowEdgeResizeHandles(
                    window = windowScope?.window,
                    enabled = isFloatingWindow && playback == null && !guideController.isActive,
                )

                GuideOverlayHost(
                    controller = guideController,
                    registry = guideRegistry,
                    modifier = Modifier.fillMaxSize().zIndex(4f),
                )
                }
                }
                }
            }
        }
        }
    }
}

/** 独立作用域宿主：把 `LocalWindowInfo.isWindowFocused` 订阅隔离在此，避免失焦/获焦触发 `MainWindow` 根部重组。 */
@Composable
private fun RecordingPulseAllowedHost(content: @Composable () -> Unit) {
    val allowed = rememberRecordingPulseAllowed()
    CompositionLocalProvider(
        LocalRecordingPulseAllowed provides allowed,
        content = content,
    )
}

/**
 * 窗口级 3D 卡片常驻流光相位宿主：
 * 仅向 `staticCompositionLocalOf` ([LocalCardAmbientPhase]) 提供一次永久稳定的 [MutableFloatState]，
 * 并由独立的零 UI 叶子驱动器 [WindowAmbientPhaseDriver] 在帧循环中推进或原地冻结相位，
 * 彻底消除缩放/拖拽/失焦时更换 `staticCompositionLocalOf` 实例引发的整窗重组风暴与 3D 角度回零跳变。
 */
@Composable
internal fun WindowAmbientPhaseHost(
    active: Boolean = true,
    card3dEffectsEnabled: Boolean = true,
    systemAnimationAllowed: Boolean? = null,
    content: @Composable () -> Unit,
) {
    val windowAmbientPhase = remember { mutableFloatStateOf(0f) }
    val windowAmbientAnimating = remember { mutableStateOf(false) }
    WindowAmbientPhaseDriver(
        phaseState = windowAmbientPhase,
        animatingState = windowAmbientAnimating,
        active = active,
        card3dEffectsEnabled = card3dEffectsEnabled,
        systemAnimationAllowed = systemAnimationAllowed,
    )
    CompositionLocalProvider(
        LocalCard3dEffectsEnabled provides card3dEffectsEnabled,
        LocalCardAmbientPhase provides windowAmbientPhase,
        LocalCardAmbientAnimating provides windowAmbientAnimating,
        content = content,
    )
}

@Composable
private fun WindowAmbientPhaseDriver(
    phaseState: MutableFloatState,
    animatingState: MutableState<Boolean>,
    active: Boolean = true,
    card3dEffectsEnabled: Boolean = true,
    systemAnimationAllowed: Boolean? = null,
) {
    val windowAmbientResizing = LocalIsWindowResizing.current
    val windowAmbientDragging = LocalIsWindowDragging.current
    val windowAmbientFocused = LocalWindowInfo.current.isWindowFocused
    val windowAmbientSystemOk = systemAnimationAllowed ?: rememberRecordingPulseAllowed()
    val shouldAnimateAmbient = card3dEffectsEnabled &&
        active &&
        !windowAmbientResizing &&
        !windowAmbientDragging &&
        windowAmbientFocused &&
        windowAmbientSystemOk

    SideEffect {
        if (animatingState.value != shouldAnimateAmbient) {
            animatingState.value = shouldAnimateAmbient
        }
    }

    val hasRealWindow = LocalWindowDragScope.current != null

    LaunchedEffect(shouldAnimateAmbient, hasRealWindow) {
        if (!shouldAnimateAmbient) return@LaunchedEffect
        var lastFrameNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastFrameNanos != 0L) {
                    val dtSec = ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.1f)
                    phaseState.floatValue = (phaseState.floatValue + dtSec / 7.2f) % 1f
                }
                lastFrameNanos = frameNanos
            }
            // 真窗口下主动休眠 14ms，让 frameClock.hasAwaiters 在间隔期归零，真正跳过高刷屏中间 VSync（180Hz 屏 ~60Hz 步进、3× 降载；60Hz 屏不掉半帧）
            if (hasRealWindow) {
                delay(AMBIENT_TICK_DELAY_MS)
            }
        }
    }
}

private val AMBIENT_SHOWCASE_TABS = setOf(
    NavItem.MONITOR,
    NavItem.LIBRARY,
    NavItem.EDITING,
    NavItem.EXPORT,
    NavItem.CONVERSION,
)
private val KEEP_ALIVE_TABS_ORDER = listOf(
    NavItem.MONITOR,
    NavItem.LIBRARY,
    NavItem.EDITING,
    NavItem.MULTIVIEW,
)
private val KEEP_ALIVE_TABS = KEEP_ALIVE_TABS_ORDER.toSet()

private data class WorkspaceRoute(
    val usageOpen: Boolean,
    val nav: NavItem,
) {
    val isKeepAlive: Boolean get() = !usageOpen && nav in KEEP_ALIVE_TABS
    val orderIndex: Int get() = if (usageOpen) NavItem.entries.size else nav.ordinal
}

private data class KeepAliveSlotTag(
    val active: Boolean,
    val prewarmPaint: Boolean,
    val zOrder: Float = 2f,
)

private const val AMBIENT_TICK_DELAY_MS = 14L
private const val PREWARM_STARTUP_DELAY_MS = 350L
private const val PREWARM_STAGE2_STEP_GAP_MS = 220L
private const val PREWARM_MAX_AVATAR_ROOMS = 24
private const val PREWARM_LIBRARY_TOP_ROOMS = 3
private const val PREWARM_LIBRARY_COVERS_PER_ROOM = 6
private const val PREWARM_LIBRARY_MAX_COVERS = 14
private const val PREWARM_EDITING_MAX_COVERS = 6

/** 仅读取磁盘已落盘的草稿封面图片，绝不拉起 ffmpeg 子进程。 */
private fun resolveExistingProjectCoverNoFfmpeg(
    recordingsRoot: java.io.File,
    projectDir: java.io.File,
    project: ClipProject,
): java.io.File? {
    val first = project.segments.firstOrNull { !it.disabled }
        ?: project.segments.firstOrNull()
        ?: return null
    return when (first) {
        is ClipSegment.Still -> RecordingStorage.resolveRelative(projectDir, first.source.ref)
            ?.takeIf { it.isFile && it.length() > 0L }
        is ClipSegment.Video -> when (first.source.kind) {
            ClipSourceKind.SESSION -> {
                val sessionDir = RecordingStorage.resolveRelative(recordingsRoot, first.source.ref) ?: return null
                RecordingStorage.coverJpgIn(sessionDir).takeIf { it.isFile && it.length() > 0L }
            }
            ClipSourceKind.FILE -> null
        }
    }
}

/**
 * 启动阶段 2 底层一次性 GPU/类预热探针（画完 1~2 帧立即销毁，0 MB 常驻）：
 * 覆盖主播详情抽屉与录播二级页首次绘制才会触发的 Skia D3D12 PSO、TextMeasurer 及高频矢量图标。
 */
@Composable
private fun FirstClickGpuWarmupProbe() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(160.dp, 72.dp).appleCardSurface(AppDimens.RadiusCard))
            Box(
                Modifier.size(160.dp, 72.dp).luminous3dCard(
                    shape = AppDimens.RadiusCard,
                    accentColor = AppleColors.Accent,
                    allowMotion = false,
                ),
            )
            StreamerAvatar(name = "A", size = 40.dp)
            MediaViewSelector(mode = MediaViewMode.Grid, onChange = {})
            VideoDurationBadge(text = "00:00", onImage = true)
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Default.PlayArrow, null, Modifier.size(16.dp))
            Icon(Icons.Default.Folder, null, Modifier.size(16.dp))
            Icon(Icons.Default.Movie, null, Modifier.size(16.dp))
            Icon(Icons.Default.ContentCut, null, Modifier.size(16.dp))
            Icon(Icons.Default.DeleteOutline, null, Modifier.size(16.dp))
            Icon(Icons.Default.MoreVert, null, Modifier.size(16.dp))
            Icon(Icons.Default.Refresh, null, Modifier.size(16.dp))
            Icon(Icons.Default.Check, null, Modifier.size(16.dp))
            Icon(Icons.Default.Close, null, Modifier.size(16.dp))
            Icon(Icons.Default.Edit, null, Modifier.size(16.dp))
            Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(16.dp))
            Icon(Icons.Default.ContentCopy, null, Modifier.size(16.dp))
            Icon(Icons.Default.BookmarkAdd, null, Modifier.size(16.dp))
            Icon(Icons.Default.Subtitles, null, Modifier.size(16.dp))
            Icon(Icons.Default.Info, null, Modifier.size(16.dp))
        }
    }
}

internal fun formatReplaySavedToastMessage(
    event: ReplaySaveEvent.Saved,
    strings: AppStrings = appStringsFor(AppLanguage.ZH_CN),
): String {
    val durationText = Format.formatDuration(event.durationMillis, strings.language)
    val reasonSuffix = event.triggerReason?.trim()?.takeIf { it.isNotEmpty() }?.let(strings.replayReasonSuffix).orEmpty()
    return if (event.autoTriggered) {
        strings.replaySavedAuto(event.label, durationText, reasonSuffix)
    } else if (reasonSuffix.isNotEmpty()) {
        strings.replaySavedManual(event.label, durationText, reasonSuffix)
    } else {
        strings.replaySavedRecent(event.label, durationText)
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
        MonitorPhase.SKIPPED,
        -> true
        else -> false
    }
}

@Composable
private fun LiveMacSidebar(
    selected: NavItem?,
    onSelect: (NavItem) -> Unit,
    onOpenUsage: () -> Unit,
    onOpenAbout: () -> Unit,
    onSelectLanguage: (AppLanguage) -> Unit,
    isDark: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    allowActivityPulse: Boolean = true,
    modifier: Modifier = Modifier,
) {
    MacSidebarShell(
        selected = selected,
        onSelect = onSelect,
        isDark = isDark,
        onOpenUsage = onOpenUsage,
        onOpenAbout = onOpenAbout,
        onSelectLanguage = onSelectLanguage,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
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
                            com.liverec.desktop.upload.BilibiliUploadController.tasks,
                            ::activeBackgroundTaskCount,
                        ).distinctUntilChanged()
                    }.collectAsState(
                        initial = activeBackgroundTaskCount(
                            ConversionController.tasks.value,
                            EditingExportController.jobs.value,
                            SubtitleService.jobs.value,
                            com.liverec.desktop.upload.BilibiliUploadController.tasks.value,
                        ),
                    )
                    if (convertingCount > 0) "$convertingCount" else null
                }
                else -> null
            }
        },
        telemetryCard = { LiveSidebarTelemetrySection(onOpenUsage = onOpenUsage, allowActivityPulse = allowActivityPulse) },
    )
}

@Composable
private fun LiveSidebarTelemetrySection(
    onOpenUsage: () -> Unit,
    allowActivityPulse: Boolean = true,
) {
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

    SidebarTelemetrySectionShell(
        diskFreeBytes = diskFreeBytes,
        diskTotalBytes = diskTotalBytes,
        diskRootPath = rootDir.absolutePath,
        isLowDisk = isLowDisk,
        onOpenUsage = onOpenUsage,
        activityRow = { LiveSidebarActivityRow(allowPulse = allowActivityPulse) },
    )
}

@Composable
private fun LiveSidebarActivityRow(
    allowPulse: Boolean = true,
) {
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

    SidebarActivityContent(
        recordingBadge = summary.recordingCount,
        replayBadge = summary.replayCount,
        isMonitoring = summary.isMonitoring,
        totalKbps = summary.totalKbps,
        allowPulse = allowPulse,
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
    onOpenUsage: () -> Unit = {},
    onOpenAbout: () -> Unit = { onSelect(NavItem.ABOUT) },
    onSelectLanguage: ((AppLanguage) -> Unit)? = null,
    expanded: Boolean = true,
    onToggleExpanded: () -> Unit = {},
) {
    MacSidebarShell(
        selected = selected,
        onSelect = onSelect,
        isDark = isDark,
        onOpenUsage = onOpenUsage,
        onOpenAbout = onOpenAbout,
        onSelectLanguage = onSelectLanguage,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        modifier = modifier,
        navItemBadge = { item ->
            when (item) {
                NavItem.MONITOR -> if (liveBadge > 0) "$liveBadge" else null
                NavItem.CONVERSION -> if (convertingBadge > 0) "$convertingBadge" else null
                else -> null
            }
        },
        telemetryCard = {
            SidebarTelemetrySectionShell(
                diskFreeBytes = diskFreeBytes,
                diskTotalBytes = diskTotalBytes,
                diskRootPath = diskRootPath,
                isLowDisk = isLowDisk,
                onOpenUsage = onOpenUsage,
                activityRow = {
                    SidebarActivityContent(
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
    selected: NavItem?,
    onSelect: (NavItem) -> Unit,
    isDark: Boolean,
    onOpenUsage: () -> Unit = {},
    onOpenAbout: () -> Unit = { onSelect(NavItem.ABOUT) },
    onSelectLanguage: ((AppLanguage) -> Unit)? = null,
    expanded: Boolean = true,
    onToggleExpanded: () -> Unit = {},
    modifier: Modifier = Modifier,
    navItemBadge: @Composable (NavItem) -> String?,
    telemetryCard: @Composable () -> Unit,
) {
    val strings = LocalAppStrings.current
    val currentLanguage = LocalAppLanguage.current
    Surface(
        modifier = modifier,
        color = AppleColors.SidebarBackground,
        tonalElevation = 0.dp,
    ) {
        val sidebarChromeActions = LocalWindowChromeActions.current
        val sidebarScrollState = rememberScrollState()
        val isWindowResizing = LocalIsWindowResizing.current
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.weight(1f),
            ) {
                // 品牌顶栏与左侧空闲区支持拖拽与双击最大化；底部导航按钮自身消费点击不冲突
                WindowDragHandleArea(
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    onDoubleClick = sidebarChromeActions?.onToggleMaximize,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (expanded) 9.dp else 0.dp),
                        modifier = Modifier.fillMaxSize().padding(
                            start = if (expanded) 14.dp else 7.dp,
                            end = if (expanded) 10.dp else 7.dp,
                        ),
                    ) {
                        com.liverec.desktop.ui.components.WatermelonLogo(
                            size = 26.dp,
                            drawBackground = true,
                        )
                        AnimatedVisibility(
                            visible = expanded,
                            enter = fadeIn(tween(120)),
                            exit = fadeOut(tween(80)),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = strings.appName,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppleColors.LabelPrimary,
                                letterSpacing = (-0.15).sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (!expanded) Spacer(Modifier.weight(1f))
                        val collapseInteraction = remember { MutableInteractionSource() }
                        val collapseHovered by collapseInteraction.collectIsHoveredAsState()
                        val collapseTint by animateColorAsState(
                            targetValue = if (collapseHovered) AppleColors.LabelPrimary else AppleColors.LabelSecondary,
                            animationSpec = AppMotion.quickTween(150),
                            label = "sidebar_collapse_tint",
                        )
                        val collapseShape = RoundedCornerShape(8.dp)
                        AppTooltip(text = if (expanded) strings.collapseNavigation else strings.expandNavigation) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .guideAnchor(GuideAnchorId.SIDEBAR_COLLAPSE_TOGGLE)
                                    .desktopFluidScale(collapseInteraction, hoverScale = 1.12f, pressScale = 0.92f)
                                    .clip(collapseShape)
                                    .cursorRevealGlass(
                                        shape = collapseShape,
                                        fillPeakAlpha = if (isDark) 0.13f else 0.08f,
                                        borderPeakAlpha = if (isDark) 0.54f else 0.40f,
                                        minRadiusDp = 32.dp,
                                        maxRadiusDp = 42.dp,
                                    )
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable(
                                        interactionSource = collapseInteraction,
                                        indication = null,
                                        role = Role.Button,
                                        onClick = onToggleExpanded,
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = if (expanded) Icons.AutoMirrored.Filled.KeyboardArrowLeft else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = if (expanded) strings.collapseNavigation else strings.expandNavigation,
                                    tint = collapseTint,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.82f), thickness = 0.7.dp)

                WindowDragHandleArea(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(sidebarScrollState, enabled = sidebarScrollState.maxValue > 0)
                        .padding(horizontal = 10.dp, vertical = 12.dp),
                ) {
                    // 侧边导航选项：macOS Dock 连续波浪放大 + 液态跟手悬停柔光底片 + 选中绿条滑移
                    val sidebarDockPreset = if (expanded) DockPreset.SidebarExpanded else DockPreset.SidebarCollapsed
                    DockScope(preset = sidebarDockPreset) { dockState ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .dockPointerTrack(dockState),
                    ) {
                        val itemBounds = remember { mutableStateMapOf<NavItem, Pair<Float, Float>>() }
                        val indicatorY = remember { Animatable(0f) }
                        val indicatorHeight = remember { Animatable(0f) }
                        var lastSelected by remember { mutableStateOf<NavItem?>(null) }
                        val targetBounds = selected?.let { itemBounds[it] }

                        LaunchedEffect(selected, targetBounds, isWindowResizing) {
                            val bounds = targetBounds ?: return@LaunchedEffect
                            val (targetY, targetH) = bounds
                            val prev = lastSelected
                            lastSelected = selected
                            if (prev == null || prev == selected || isWindowResizing || indicatorHeight.value <= 0.5f) {
                                indicatorY.snapTo(targetY)
                                indicatorHeight.snapTo(targetH)
                            } else {
                                coroutineScope {
                                    launch { indicatorY.animateTo(targetY, AppMotion.NavIndicatorSpring) }
                                    launch { indicatorHeight.animateTo(targetH, AppMotion.NavIndicatorSpring) }
                                }
                            }
                        }

                        val accent = AppleColors.Accent
                        val glassTop = if (isDark) accent.copy(alpha = 0.13f) else Color.White.copy(alpha = 0.90f)
                        val glassBottom = if (isDark) Color.White.copy(alpha = 0.04f) else Color.White.copy(alpha = 0.68f)
                        val glassRimTop = if (isDark) Color.White.copy(alpha = 0.12f) else AppleColors.HairlineBorder.copy(alpha = 0.72f)
                        val glassRimBottom = if (isDark) accent.copy(alpha = 0.22f) else accent.copy(alpha = 0.24f)
                        Spacer(
                            modifier = Modifier
                                .matchParentSize()
                                .drawDockHoverPill(
                                    state = dockState,
                                    cornerRadius = 8.dp,
                                    suppressedKey = selected,
                                    suppressedAlphaMultiplier = 0.36f,
                                )
                                .drawBehind {
                                    val bounds = targetBounds ?: return@drawBehind
                                    val h = indicatorHeight.value
                                    if (h <= 0.5f) return@drawBehind
                                    val y = indicatorY.value
                                    val cornerPx = 8.dp.toPx()
                                    val rr = CornerRadius(cornerPx, cornerPx)
                                    drawRoundRect(
                                        brush = androidx.compose.ui.graphics.Brush.verticalGradient(
                                            colors = listOf(glassTop, glassBottom),
                                            startY = y,
                                            endY = y + h,
                                        ),
                                        topLeft = Offset(0f, y),
                                        size = Size(size.width, h),
                                        cornerRadius = rr,
                                    )
                                    val strokeW = 0.7.dp.toPx()
                                    drawRoundRect(
                                        brush = androidx.compose.ui.graphics.Brush.linearGradient(
                                            colors = listOf(glassRimTop, glassRimBottom),
                                            start = Offset(0f, y),
                                            end = Offset(size.width, y + h),
                                        ),
                                        topLeft = Offset(strokeW * 0.5f, y + strokeW * 0.5f),
                                        size = Size((size.width - strokeW).coerceAtLeast(1f), (h - strokeW).coerceAtLeast(1f)),
                                        cornerRadius = CornerRadius((cornerPx - strokeW * 0.5f).coerceAtLeast(0f), (cornerPx - strokeW * 0.5f).coerceAtLeast(0f)),
                                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = strokeW),
                                    )
                                    val travelDeltaDp = abs(bounds.first - y) / density
                                    val barHeightPx = (14f + (travelDeltaDp * 0.12f).coerceAtMost(7f)).dp.toPx()
                                    val barWidthPx = 3.dp.toPx()
                                    val barCorner = CornerRadius(barWidthPx * 0.5f, barWidthPx * 0.5f)
                                    drawRoundRect(
                                        color = accent,
                                        topLeft = Offset(2.5.dp.toPx(), y + (h - barHeightPx) * 0.5f),
                                        size = Size(barWidthPx, barHeightPx),
                                        cornerRadius = barCorner,
                                    )
                                },
                        )

                        Column(
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier.guideAnchor(GuideAnchorId.SIDEBAR_NAV_LIST),
                        ) {
                            NavItem.entries.forEach { item ->
                                if (item == NavItem.SETTINGS) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 4.dp, vertical = 8.dp)
                                            .height(0.7.dp)
                                            .background(AppleColors.HairlineBorder.copy(alpha = 0.60f)),
                                    )
                                }
                                val isSelected = selected == item
                                val badgeColor = when (item) {
                                    NavItem.MONITOR -> AppleColors.SystemRed
                                    NavItem.CONVERSION -> AppleColors.Accent
                                    else -> AppleColors.Accent
                                }
                                val onItemClick = remember(onSelect, item) { { onSelect(item) } }
                                val navAnchorId = when (item) {
                                    NavItem.MONITOR -> GuideAnchorId.NAV_MONITOR
                                    NavItem.LIBRARY -> GuideAnchorId.NAV_LIBRARY
                                    NavItem.EDITING -> GuideAnchorId.NAV_EDITING
                                    NavItem.EXPORT -> GuideAnchorId.NAV_EXPORT
                                    NavItem.CONVERSION -> GuideAnchorId.NAV_CONVERSION
                                    NavItem.MULTIVIEW -> GuideAnchorId.NAV_MULTIVIEW
                                    NavItem.SETTINGS -> GuideAnchorId.NAV_SETTINGS
                                    NavItem.ABOUT -> null
                                }

                                MacSidebarItem(
                                    item = item,
                                    selected = isSelected,
                                    badge = navItemBadge(item),
                                    badgeColor = badgeColor,
                                    onClick = onItemClick,
                                    expanded = expanded,
                                    useSharedIndicator = true,
                                    modifier = Modifier
                                        .then(if (navAnchorId != null) Modifier.guideAnchor(navAnchorId) else Modifier)
                                        .onPlaced { coords ->
                                            val bounds = coords.positionInParent().y to coords.size.height.toFloat()
                                            val prev = itemBounds[item]
                                            if (prev == null || abs(prev.first - bounds.first) > 0.5f || abs(prev.second - bounds.second) > 0.5f) {
                                                itemBounds[item] = bounds
                                            }
                                        },
                                )
                            }
                        }
                    }
                    }
                }
                }
            }

            Spacer(Modifier.height(10.dp))
            // 底部静谧一体化状态与切换区（统一 14.dp 内容基准线与 10.dp 悬停基准线）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = if (expanded) 10.dp else 7.dp,
                        end = if (expanded) 10.dp else 7.dp,
                        bottom = 12.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = if (expanded) 4.dp else 0.dp)
                        .height(0.7.dp)
                        .background(AppleColors.HairlineBorder.copy(alpha = 0.72f)),
                )
                if (expanded) {
                    Box(modifier = Modifier.fillMaxWidth().guideAnchor(GuideAnchorId.SIDEBAR_DISK_TELEMETRY)) {
                        telemetryCard()
                    }
                } else {
                    val collapsedDiskInteraction = remember { MutableInteractionSource() }
                    val collapsedDiskHovered by collapsedDiskInteraction.collectIsHoveredAsState()
                    val collapsedDiskShape = RoundedCornerShape(8.dp)
                    AppTooltip(text = strings.sidebarDiskOpenUsageHint) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(32.dp)
                                .desktopFluidScale(collapsedDiskInteraction, hoverScale = 1.14f, pressScale = 0.92f)
                                .clip(collapsedDiskShape)
                                .cursorRevealGlass(
                                    shape = collapsedDiskShape,
                                    fillPeakAlpha = if (isDark) 0.13f else 0.08f,
                                    borderPeakAlpha = if (isDark) 0.54f else 0.40f,
                                    minRadiusDp = 34.dp,
                                    maxRadiusDp = 46.dp,
                                )
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(
                                    interactionSource = collapsedDiskInteraction,
                                    indication = null,
                                    role = Role.Button,
                                    onClick = onOpenUsage,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Outlined.Folder,
                                contentDescription = strings.sidebarDiskOpenUsageHint,
                                tint = if (collapsedDiskHovered) AppleColors.LabelPrimary else AppleColors.LabelSecondary,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }

                if (expanded) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 4.dp, end = 4.dp, top = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val verInteraction = remember { MutableInteractionSource() }
                        val verHovered by verInteraction.collectIsHoveredAsState()
                        AppTooltip(
                            text = strings.versionTooltip,
                            modifier = Modifier.weight(1f, fill = false),
                        ) {
                            val verShape = RoundedCornerShape(6.dp)
                            Text(
                                text = AppVersion.display,
                                style = TabularNumberStyle,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (verHovered) AppleColors.LabelPrimary else AppleColors.LabelTertiary,
                                modifier = Modifier
                                    .desktopFluidScale(verInteraction, hoverScale = 1.04f, pressScale = 0.96f)
                                    .clip(verShape)
                                    .cursorRevealGlass(
                                        shape = verShape,
                                        fillPeakAlpha = if (isDark) 0.11f else 0.06f,
                                        borderPeakAlpha = if (isDark) 0.46f else 0.34f,
                                        minRadiusDp = 34.dp,
                                        maxRadiusDp = 52.dp,
                                    )
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable(
                                        interactionSource = verInteraction,
                                        indication = null,
                                        role = Role.Button,
                                        onClick = onOpenAbout,
                                    )
                                    .padding(horizontal = 3.dp, vertical = 3.dp),
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        DockScope(preset = DockPreset.CompactToolbar) { footerDock ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier
                                    .guideAnchor(GuideAnchorId.SIDEBAR_LANG_THEME_PILLS)
                                    .dockPointerTrack(footerDock),
                            ) {
                                SidebarLanguagePill(currentLanguage, onSelectLanguage)
                                SidebarThemeTogglePill(isDark)
                            }
                        }
                    }
                } else {
                    DockScope(preset = DockPreset.SidebarCollapsed) { footerDock ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .dockPointerTrack(footerDock),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SidebarLanguagePill(currentLanguage, onSelectLanguage, compact = true)
                            SidebarThemeTogglePill(isDark, compact = true)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SidebarLanguagePill(
    currentLanguage: AppLanguage,
    onSelectLanguage: ((AppLanguage) -> Unit)?,
    compact: Boolean = false,
) {
    val strings = LocalAppStrings.current
    val isDark = AppleColors.isDark
    var expanded by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val pillShape = RoundedCornerShape(6.dp)
    val bg by animateColorAsState(
        targetValue = if (expanded) {
            AppleColors.AccentSoft
        } else {
            AppleColors.SurfaceElevated.copy(alpha = if (isDark) 0.42f else 0.56f)
        },
        animationSpec = AppMotion.quickTween(),
        label = "lang_toggle_bg",
    )

    Box {
        AppTooltip(text = strings.languageSwitchTooltip) {
            Row(
                modifier = Modifier
                    .height(24.dp)
                    .desktopFluidScale(
                        interaction,
                        hoverScale = if (compact) 1.14f else 1.05f,
                        pressScale = 0.94f,
                        dockScaleCap = if (compact) 1.18f else 1.06f,
                    )
                    .clip(pillShape)
                    .background(bg)
                    .cursorRevealGlass(
                        shape = pillShape,
                        fillPeakAlpha = if (isDark) 0.13f else 0.075f,
                        borderPeakAlpha = if (isDark) 0.56f else 0.42f,
                        minRadiusDp = 30.dp,
                        maxRadiusDp = 50.dp,
                    )
                    .border(
                        0.6.dp,
                        if (expanded) AppleColors.Accent.copy(alpha = 0.55f) else AppleColors.HairlineBorder.copy(alpha = 0.65f),
                        pillShape,
                    )
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                        expanded = !expanded
                    }
                    .padding(horizontal = if (compact) 6.dp else 6.5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Language,
                    contentDescription = strings.languageSwitchTooltip,
                    tint = if (expanded) AppleColors.Accent else AppleColors.LabelSecondary,
                    modifier = Modifier.size(if (compact) 14.dp else 12.dp),
                )
                if (!compact) {
                    Text(
                        text = currentLanguage.shortCode,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = AppleColors.LabelPrimary,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        val menuShape = RoundedCornerShape(12.dp)
        val menuBorder = if (isDark) Color.White.copy(alpha = 0.13f) else AppleColors.HairlineBorderLight
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = menuShape,
            containerColor = AppleColors.PopoverSurface,
            tonalElevation = 0.dp,
            shadowElevation = if (isDark) 16.dp else 10.dp,
            border = BorderStroke(0.8.dp, menuBorder),
            modifier = Modifier
                .widthIn(min = 152.dp)
                .heightIn(max = 320.dp),
        ) {
            AppLanguage.entries.forEach { lang ->
                val active = lang == currentLanguage
                val itemInteraction = remember(lang) { MutableInteractionSource() }
                val langItemShape = RoundedCornerShape(8.dp)
                DropdownMenuItem(
                    modifier = Modifier
                        .height(34.dp)
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                        .clip(langItemShape)
                        .background(if (active) AppleColors.AccentSoft.copy(alpha = 0.55f) else Color.Transparent)
                        .cursorRevealGlass(
                            shape = langItemShape,
                            tintColor = if (active) AppleColors.Accent else null,
                            fillPeakAlpha = if (isDark) 0.11f else 0.06f,
                            borderPeakAlpha = if (isDark) 0.46f else 0.34f,
                            minRadiusDp = 44.dp,
                            maxRadiusDp = 86.dp,
                            radiusFactor = 0.44f,
                        )
                        .pointerHoverIcon(PointerIcon.Hand),
                    interactionSource = itemInteraction,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = lang.nativeName,
                                fontFamily = DesktopFontFamily,
                                fontSize = 12.5.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (active) AppleColors.Accent else AppleColors.LabelPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (active) {
                                Spacer(Modifier.width(10.dp))
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = AppleColors.Accent,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    },
                    onClick = {
                        expanded = false
                        onSelectLanguage?.invoke(lang)
                    },
                )
            }
        }
    }
}

@Composable
private fun SidebarThemeTogglePill(isDark: Boolean, compact: Boolean = false) {
    val strings = LocalAppStrings.current
    val themeController = LocalThemeTransitionController.current
    val toggleCenterHolder = remember { OffsetHolder() }
    val themeInteraction = remember { MutableInteractionSource() }
    val pillShape = RoundedCornerShape(6.dp)
    val themeBg = AppleColors.SurfaceElevated.copy(alpha = if (isDark) 0.42f else 0.56f)
    val iconRotationState = animateFloatAsState(
        targetValue = if (isDark) 0f else 180f,
        animationSpec = AppMotion.NavIndicatorSpring,
        label = "theme_icon_spin",
    )

    AppTooltip(text = if (isDark) strings.switchToLightTooltip else strings.switchToDarkTooltip) {
        Row(
            modifier = Modifier
                .height(24.dp)
                .onGloballyPositioned { coords ->
                    toggleCenterHolder.value = coords.boundsInRoot().center
                }
                .desktopFluidScale(
                    themeInteraction,
                    hoverScale = if (compact) 1.14f else 1.05f,
                    pressScale = 0.94f,
                    dockScaleCap = if (compact) 1.18f else 1.06f,
                )
                .clip(pillShape)
                .background(themeBg)
                .cursorRevealGlass(
                    shape = pillShape,
                    tintColor = if (isDark) null else AppleColors.SystemOrange,
                    fillPeakAlpha = if (isDark) 0.13f else 0.08f,
                    borderPeakAlpha = if (isDark) 0.56f else 0.44f,
                    minRadiusDp = 30.dp,
                    maxRadiusDp = 50.dp,
                )
                .border(0.6.dp, AppleColors.HairlineBorder.copy(alpha = 0.65f), pillShape)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(interactionSource = themeInteraction, indication = null, role = Role.Button) {
                    val nextMode = if (isDark) "light" else "dark"
                    if (themeController != null) {
                        themeController.requestThemeChange(nextMode, toggleCenterHolder.value)
                    } else {
                        MonitorHost.store.updateConfig { it.copy(themeMode = nextMode) }
                    }
                }
                .padding(horizontal = if (compact) 6.dp else 6.5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = if (isDark) Icons.Outlined.DarkMode else Icons.Outlined.LightMode,
                contentDescription = null,
                tint = if (isDark) AppleColors.LabelSecondary else AppleColors.SystemOrange,
                modifier = Modifier
                    .size(if (compact) 14.dp else 12.dp)
                    .graphicsLayer { rotationZ = iconRotationState.value },
            )
            if (!compact) {
                Text(
                    text = if (isDark) strings.themeDark else strings.themeLight,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = AppleColors.LabelPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SidebarTelemetrySectionShell(
    diskFreeBytes: Long,
    diskTotalBytes: Long,
    diskRootPath: String,
    isLowDisk: Boolean,
    onOpenUsage: () -> Unit,
    activityRow: @Composable () -> Unit,
) {
    val strings = LocalAppStrings.current
    val diskTooltip = if (diskTotalBytes > 0L) {
        strings.sidebarDiskTooltip(
            Format.formatBytes(diskTotalBytes - diskFreeBytes),
            Format.formatBytes(diskTotalBytes),
            diskRootPath,
        )
    } else {
        "$diskRootPath · ${strings.sidebarDiskOpenUsageHint}"
    }
    val usedFraction = if (diskTotalBytes > 0L) {
        ((diskTotalBytes - diskFreeBytes).toFloat() / diskTotalBytes.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val usedPercent = (usedFraction * 100f).roundToInt().coerceIn(0, 100)
    val smoothUsedFractionState = animateFloatAsState(
        targetValue = usedFraction,
        animationSpec = AppMotion.ProgressSpring,
        label = "disk_used_fraction",
    )
    val barColor = if (isLowDisk) AppleColors.SystemRed else AppleColors.Accent
    val barTrack = AppleColors.SurfaceElevated
    val diskInteraction = remember { MutableInteractionSource() }
    val diskShape = remember { RoundedCornerShape(9.dp) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)) {
            activityRow()
        }

        AppTooltip(text = diskTooltip) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .desktopFluidScale(diskInteraction, hoverScale = 1.016f, pressScale = 0.985f)
                    .clip(diskShape)
                    .cursorRevealGlass(
                        shape = diskShape,
                        tintColor = if (isLowDisk) AppleColors.SystemRed else null,
                        fillPeakAlpha = if (AppleColors.isDark) 0.11f else 0.062f,
                        borderPeakAlpha = if (AppleColors.isDark) 0.46f else 0.34f,
                        minRadiusDp = 50.dp,
                        maxRadiusDp = 92.dp,
                        radiusFactor = 0.50f,
                    )
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(
                        interactionSource = diskInteraction,
                        indication = null,
                        role = Role.Button,
                        onClick = onOpenUsage,
                    )
                    .padding(horizontal = 4.dp, vertical = 5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (isLowDisk) strings.sidebarDiskLowLabel else strings.sidebarDiskUsedLabel(usedPercent),
                        fontSize = 12.sp,
                        style = TabularNumberStyle,
                        color = if (isLowDisk) AppleColors.DangerText else AppleColors.LabelSecondary,
                        fontWeight = if (isLowDisk) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = strings.sidebarDiskFreeLabel(Format.formatBytes(diskFreeBytes)),
                        fontSize = 12.sp,
                        style = TabularNumberStyle,
                        color = if (isLowDisk) AppleColors.DangerText else AppleColors.LabelPrimary,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Spacer(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape)
                        .drawBehind {
                            val r = CornerRadius(size.height * 0.5f, size.height * 0.5f)
                            drawRoundRect(color = barTrack, cornerRadius = r)
                            val w = size.width * smoothUsedFractionState.value.coerceIn(0f, 1f)
                            if (w > 0f) {
                                drawRoundRect(color = barColor, size = Size(w, size.height), cornerRadius = r)
                            }
                        },
                )
            }
        }
    }
}

@Composable
private fun SidebarActivityContent(
    recordingBadge: Int,
    replayBadge: Int,
    isMonitoring: Boolean,
    totalKbps: Int,
    allowPulse: Boolean = true,
) {
    val strings = LocalAppStrings.current
    val isWindowResizing = LocalIsWindowResizing.current
    val isWindowDragging = LocalIsWindowDragging.current
    val pulseAllowed = allowPulse && rememberRecordingPulseAllowed()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (recordingBadge > 0 || replayBadge > 0) {
            val mixed = recordingBadge > 0 && replayBadge > 0
            val dotColor = if (recordingBadge > 0) StatusColors.Recording else StatusColors.Info
            val textColor = if (recordingBadge > 0) AppleColors.DangerText else AppleColors.InfoText
            val speedText = if (totalKbps > 0) "${Format.formatBytes((totalKbps * 1024L) / 8L)}/s" else ""
            val activityText = when {
                mixed -> strings.sidebarMixedFormat(recordingBadge, replayBadge, speedText)
                recordingBadge > 0 -> strings.sidebarRecordingFormat(recordingBadge, speedText)
                else -> strings.sidebarReplayFormat(replayBadge, speedText)
            }
            PulsingDot(
                color = dotColor,
                size = 5.dp,
                pulsing = pulseAllowed && !isWindowResizing && !isWindowDragging,
            )
            Text(
                text = activityText,
                fontSize = 12.sp,
                style = TabularNumberStyle,
                color = textColor,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        } else {
            PulsingDot(
                color = if (isMonitoring) AppleColors.SystemGreen else AppleColors.LabelTertiary,
                size = 5.dp,
                pulsing = false,
            )
            Text(
                text = if (isMonitoring) strings.sidebarMonitoringActive else strings.sidebarMonitoringPaused,
                fontSize = 12.sp,
                color = AppleColors.LabelSecondary,
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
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
    expanded: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val strings = LocalAppStrings.current
    val labelText = item.localizedTitle(strings)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val isPressed by interaction.collectIsPressedAsState()
    var focused by remember { mutableStateOf(false) }
    val isKeyboardMode = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val showKeyboardFocusRing = useSharedIndicator && focused && !selected && !isPressed && !hovered && isKeyboardMode
    val inDock = LocalDockContainerState.current != null

    val selectedProgress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(180, easing = AppMotion.EaseOutFluid),
        label = "sidebar_selected_ink",
    )
    val hoverInkProgress by animateFloatAsState(
        targetValue = if (hovered) 1f else 0f,
        animationSpec = AppMotion.quickTween(150),
        label = "sidebar_hover_ink",
    )
    // 悬停改为局部鼠标追光（绝不整框变灰）；处于共享 Dock 容器内时统一由容器连续液态追光绘制并照亮邻近边缘。
    val baseBackground = when {
        useSharedIndicator -> Color.Transparent
        selected -> AppleColors.AccentSoft
        else -> AppleColors.SidebarBackground
    }
    val restingInk = lerp(AppleColors.LabelSecondary, AppleColors.LabelPrimary, hoverInkProgress)
    val iconInk = lerp(restingInk, AppleColors.Accent, selectedProgress)
    val labelInk = lerp(restingInk, AppleColors.LabelPrimary, selectedProgress)
    val isAlertBadge = badgeColor == AppleColors.SystemRed || badgeColor == StatusColors.Recording
    val badgeInk = if (isAlertBadge) AppleColors.DangerText else AppleColors.SuccessText
    val badgeBg = if (isAlertBadge) {
        AppleColors.SystemRed.copy(alpha = if (AppleColors.isDark) 0.16f else 0.11f)
    } else {
        AppleColors.AccentSoft
    }
    val badgeBorder = if (isAlertBadge) {
        AppleColors.SystemRed.copy(alpha = 0.30f)
    } else {
        AppleColors.Accent.copy(alpha = 0.28f)
    }
    val itemShape = RoundedCornerShape(8.dp)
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
    AppTooltip(text = if (expanded) "" else labelText, modifier = modifier) {
        DockItemWrapper(
            itemKey = item,
            interactionSource = interaction,
            scaleCap = if (inDock) null else (if (expanded) 1.016f else 1.11f),
            iconBoostCap = if (inDock) null else (if (expanded) 1.10f else 1.14f),
        ) { dockModifier ->
            Row(
                dockModifier
                    .fillMaxWidth()
                    .clip(itemShape)
                    .background(baseBackground)
                    .then(
                        if (!inDock && (!selected || !useSharedIndicator)) {
                            Modifier.cursorRevealGlass(
                                shape = itemShape,
                                fillPeakAlpha = if (AppleColors.isDark) 0.13f else 0.08f,
                                borderPeakAlpha = if (AppleColors.isDark) 0.52f else 0.38f,
                                minRadiusDp = 42.dp,
                                maxRadiusDp = 82.dp,
                                radiusFactor = 0.46f,
                            )
                        } else {
                            Modifier
                        },
                    )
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
                            rowModifier.padding(
                                start = if (expanded) 11.dp else 0.dp,
                                end = if (expanded) 9.dp else 0.dp,
                                top = 8.dp,
                                bottom = 8.dp,
                            )
                        } else {
                            rowModifier.padding(horizontal = 10.dp, vertical = 8.dp)
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (expanded) Arrangement.spacedBy(10.dp) else Arrangement.Center,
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
                Icon(
                    item.icon,
                    contentDescription = if (expanded) null else labelText,
                    tint = iconInk,
                    modifier = Modifier
                        .size(16.dp)
                        .dockIconBloom(),
                )
                if (expanded) Text(
                    labelText,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = labelInk,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (badge != null && expanded) {
                    Box(
                        modifier = Modifier
                            .widthIn(min = 20.dp)
                            .clip(CircleShape)
                            .background(badgeBg)
                            .border(0.6.dp, badgeBorder, CircleShape)
                            .padding(horizontal = 5.5.dp, vertical = 1.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            badge,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TabularNumberStyle,
                            color = badgeInk,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}
