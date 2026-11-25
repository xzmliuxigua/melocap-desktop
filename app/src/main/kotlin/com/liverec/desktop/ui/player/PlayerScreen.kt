package com.liverec.desktop.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import com.liverec.desktop.core.AppLog
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.ui.components.DanmakuDensityStrip
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.danmaku.EmoteImages
import com.liverec.desktop.danmaku.SuperChatLogic
import com.liverec.desktop.data.PlaybackHistoryStore
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.player.DanmakuArea
import com.liverec.desktop.player.DanmakuOpacity
import com.liverec.desktop.player.MediaInfo
import com.liverec.desktop.player.PLAYBACK_SPEED_PRESETS
import com.liverec.desktop.player.PlaybackBoostSpeed
import com.liverec.desktop.player.PlaybackController
import com.liverec.desktop.player.PlaybackMirrorMode
import com.liverec.desktop.player.PlaybackNightFilter
import com.liverec.desktop.player.PlaybackNudgeStep
import com.liverec.desktop.player.PlaybackPhase
import com.liverec.desktop.player.PlaybackRepeatMode
import com.liverec.desktop.player.PlaybackResizeMode
import com.liverec.desktop.player.PlaybackRotation
import com.liverec.desktop.player.PlaybackSleepTimer
import com.liverec.desktop.player.PlaybackTimeDisplayMode
import com.liverec.desktop.player.PlaybackWarmFilter
import com.liverec.desktop.player.PlaybackZoomLevel
import com.liverec.desktop.player.formatAbRepeatButtonLabel
import com.liverec.desktop.player.formatBookmarkChapters
import com.liverec.desktop.player.formatPlayerClock
import com.liverec.desktop.player.formatSpeedLabel
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.StatusColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File

private val quickClipExportScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

internal fun cancelQuickClipExports() {
    quickClipExportScope.coroutineContext[kotlinx.coroutines.Job]?.cancelChildren()
}

/**
 * 内嵌播放器整屏。
 *
 * ## 与移动端的对齐程度
 *
 * 对齐了 `E:\AI\record` 的 `PlaybackScreen` 里所有**与平台无关**的能力：
 * 倍速、步进、A-B 循环、书签、循环模式、镜像、旋转、缩放、暗光/暖光滤镜、
 * 时长双模显示、睡眠定时、弹幕叠加。
 *
 * 没有对齐的（移动端专有、桌面端无意义）：竖屏/横屏切换、防息屏、
 * 亮度手势、双击快进快退手势。桌面端换成了键盘快捷键，见下方 [onKeyEvent]。
 *
 * ## 桌面端独有的三个东西
 *
 * 1. **键盘快捷键**：空格/方向键/字母键，比鼠标点按钮快得多；
 * 2. **真全屏**：直接操作 `WindowState.placement`，不是假全屏；
 * 3. **控制栏自动隐藏**：鼠标 2.5 秒不动就淡出，画面完全无遮挡。
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PlayerScreen(
    files: List<File>,
    sessionDir: File?,
    title: String,
    subtitle: String? = null,
    startAtMillis: Long = 0L,
    initialClipping: Boolean = false,
    windowState: WindowState? = null,
    onBack: () -> Unit,
) {
    val config by MonitorHost.config.collectAsState()
    val ffmpegPath = remember(config.ffmpegPath) {
        FFmpegEngine.resolveFfmpegPath(config.ffmpegPath)
    }

    val controller = remember(ffmpegPath, files) { PlaybackController(ffmpegPath, files) }
    val state by controller.state.collectAsState()

    // ---- 本地播放偏好（不落盘，一次会话内有效）----
    var mirror by remember { mutableStateOf(PlaybackMirrorMode.NORMAL) }
    var rotation by remember { mutableStateOf(PlaybackRotation.ROTATION_0) }
    var zoom by remember { mutableStateOf(PlaybackZoomLevel.ZOOM_100) }
    var night by remember { mutableStateOf(PlaybackNightFilter.OFF) }
    var warm by remember { mutableStateOf(PlaybackWarmFilter.OFF) }
    var resizeMode by remember { mutableStateOf(PlaybackResizeMode.FIT) }
    var danmakuOn by remember { mutableStateOf(config.autoLoadDanmaku) }
    var danmakuOpacity by remember { mutableStateOf(DanmakuOpacity.OPACITY_100) }
    var danmakuArea by remember { mutableStateOf(DanmakuArea.FULL) }
    var timeDisplay by remember { mutableStateOf(PlaybackTimeDisplayMode.TOTAL) }
    var nudgeStep by remember { mutableStateOf(PlaybackNudgeStep.DEFAULT) }
    var sleepTimer by remember { mutableStateOf(PlaybackSleepTimer.OFF) }
    var boostSpeed by remember { mutableStateOf(PlaybackBoostSpeed.BOOST_2X) }
    var boostActive by remember { mutableStateOf(false) }
    var preBoostSpeed by remember { mutableStateOf(1.0f) }
    var highlightsOpen by remember { mutableStateOf(false) }
    var subtitleOpen by remember { mutableStateOf(false) }
    var mediaInfoOpen by remember { mutableStateOf(false) }
    var subtitleAdjusting by remember { mutableStateOf(false) }
    var draftSubtitleStyle by remember { mutableStateOf<SubtitleStyleConfig?>(null) }
    var subtitleRevision by remember { mutableStateOf(0) }
    var subtitleCues by remember(files) { mutableStateOf<List<com.liverec.desktop.translate.SubtitleCue>>(emptyList()) }
    val subtitleJobs by com.liverec.desktop.translate.SubtitleService.jobs.collectAsState()
    val subtitleCompletion = subtitleJobs.filterValues { !it.busy }
    LaunchedEffect(files, subtitleRevision, subtitleCompletion, ffmpegPath) {
        subtitleCues = withContext(Dispatchers.IO) {
            try { com.liverec.desktop.translate.loadPlaylistCues(files, ffmpegPath) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { AppLog.w("PlayerScreen", "字幕读取失败：${e.message}"); emptyList() }
        }
    }
    var settingsOpen by remember { mutableStateOf(false) }
    var speedMenuOpen by remember { mutableStateOf(false) }
    var bookmarkMenuOpen by remember { mutableStateOf(false) }
    // 弹幕密度条展开状态。
    var densityOpen by remember { mutableStateOf(false) }

    var fullscreen by remember { mutableStateOf(false) }
    var preFullscreenPlacement by remember { mutableStateOf(windowState?.placement ?: WindowPlacement.Floating) }
    var controlsVisible by remember { mutableStateOf(true) }
    var hudText by remember { mutableStateOf<String?>(null) }
    var hudNonce by remember { mutableStateOf(0L) }
    var hudPersistent by remember { mutableStateOf(false) }
    val showHud: (String, Boolean) -> Unit = { msg, persistent ->
        hudText = msg
        hudPersistent = persistent
        hudNonce++
    }

    // ---- 切片 (与移动端 ClipPicker 对齐) ----
    var isClipping by remember(initialClipping) { mutableStateOf(initialClipping) }
    var clipConfirm by remember { mutableStateOf(false) }
    var clipBurn by remember { mutableStateOf(false) }
    var clipBurnSuperChat by remember { mutableStateOf(false) }
    var clipBurnSubtitles by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    val clipPicker = rememberClipPicker(
        key = sessionDir?.absolutePath ?: title,
        onDone = { clipConfirm = true },
    )

    // ---- 弹幕 ----
    var danmaku by remember { mutableStateOf<List<DanmakuItem>>(emptyList()) }
    // 表情图：url -> 位图。空表表示这批弹幕没有表情，或者一张都没取到。
    var emoteBitmaps by remember { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    LaunchedEffect(sessionDir, config.filterDuplicateDanmaku) {
        val dir = sessionDir ?: return@LaunchedEffect
        danmaku = withContext(Dispatchers.IO) {
            runCatching {
                if (DanmakuStore.hasDanmaku(dir)) {
                    val raw = DanmakuStore.read(dir)
                    if (config.filterDuplicateDanmaku) {
                        com.liverec.desktop.danmaku.collapseDuplicateDanmaku(raw)
                    } else {
                        raw
                    }
                } else emptyList()
            }.getOrElse { e ->
                AppLog.w("PlayerScreen", "读弹幕失败：${e.message}")
                emptyList()
            }
        }
        if (danmaku.isEmpty()) danmakuOn = false

        // 表情图要在弹幕读完之后单独取：B站 的小表情和房间大表情都只给一个 URL，
        // 图不在磁盘上就得先下载。取不到的那些会退回画文字（`[大笑]`），不影响播放。
        emoteBitmaps = withContext(Dispatchers.IO) {
            runCatching {
                EmoteImages.preload(danmaku).mapValues { it.value.toComposeImageBitmap() }
            }.getOrElse { e ->
                AppLog.w("PlayerScreen", "加载弹幕表情失败：${e.message}")
                emptyMap()
            }
        }
    }

    val applyFullscreen: (Boolean) -> Unit = { next ->
        if (next != fullscreen) {
            if (next) {
                windowState?.let {
                    if (it.placement != WindowPlacement.Fullscreen) {
                        preFullscreenPlacement = it.placement
                    }
                    it.placement = WindowPlacement.Fullscreen
                }
            } else {
                windowState?.let {
                    if (it.placement == WindowPlacement.Fullscreen) {
                        it.placement = preFullscreenPlacement
                    }
                }
            }
            fullscreen = next
        }
    }
    val exitPlayer: () -> Unit = {
        if (fullscreen) applyFullscreen(false)
        onBack()
    }

    // ---- 打开 / 关闭 ----
    DisposableEffect(controller) {
        controller.open(startAtMillis)
        onDispose {
            if (fullscreen) {
                windowState?.let {
                    if (it.placement == WindowPlacement.Fullscreen) {
                        it.placement = preFullscreenPlacement
                    }
                }
            }
            val s = controller.state.value
            if (sessionDir != null && s.positionMillis > 5_000L) {
                PlaybackHistoryStore.record(sessionDir, s.positionMillis, s.durationMillis)
            }
            controller.close()
        }
    }

    // ---- 播放进度定期落盘（每 5 秒一次，直接收集 controller.state，不依赖 Compose 快照）----
    LaunchedEffect(sessionDir, controller) {
        val dir = sessionDir ?: return@LaunchedEffect
        var last = 0L
        controller.state.collect { s ->
            val now = System.currentTimeMillis()
            if (now - last >= 5_000L && s.durationMillis > 0L && s.positionMillis > 0L) {
                last = now
                withContext(Dispatchers.IO) {
                    PlaybackHistoryStore.record(dir, s.positionMillis, s.durationMillis)
                }
            }
        }
    }

    // ---- 睡眠定时 ----
    LaunchedEffect(sleepTimer, controller) {
        when (val t = sleepTimer) {
            PlaybackSleepTimer.OFF -> Unit
            PlaybackSleepTimer.END_OF_SEGMENT -> {
                var baselineSeg: Int? = null
                controller.state.first { s ->
                    if (baselineSeg == null) {
                        if (s.isPlaying || s.phase == PlaybackPhase.PAUSED) {
                            baselineSeg = s.segmentIndex
                        }
                        false
                    } else {
                        s.segmentIndex != baselineSeg || s.phase == PlaybackPhase.ENDED
                    }
                }
                controller.pause()
                sleepTimer = PlaybackSleepTimer.OFF
                showHud("本段播完，睡眠定时已暂停", false)
            }
            else -> {
                delay(t.durationMillis)
                controller.pause()
                sleepTimer = PlaybackSleepTimer.OFF
                showHud("睡眠定时到，已暂停", false)
            }
        }
    }

    // ---- HUD 自动消失（无论来源均按时长自动淡出）----
    LaunchedEffect(state.hud) {
        val h = state.hud ?: return@LaunchedEffect
        showHud(h, false)
        controller.consumeHud()
    }
    LaunchedEffect(hudText, hudNonce, hudPersistent) {
        if (hudText != null && !hudPersistent) {
            delay(2_200)
            hudText = null
        }
    }

    // ---- 控制栏自动隐藏 ----
    var pointerActivityTick by remember { mutableStateOf(0L) }
    LaunchedEffect(
        controlsVisible,
        state.isPlaying,
        settingsOpen,
        speedMenuOpen,
        bookmarkMenuOpen,
        densityOpen,
        isClipping,
        mediaInfoOpen,
        subtitleAdjusting,
        clipConfirm,
        boostActive,
        pointerActivityTick,
    ) {
        if (controlsVisible && state.isPlaying && !settingsOpen && !speedMenuOpen &&
            !bookmarkMenuOpen && !densityOpen && !isClipping && !mediaInfoOpen &&
            !subtitleAdjusting && !clipConfirm && !boostActive
        ) {
            delay(2_500)
            controlsVisible = false
        }
    }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    LaunchedEffect(settingsOpen, mediaInfoOpen, subtitleAdjusting, clipConfirm, highlightsOpen, subtitleOpen) {
        if (!settingsOpen && !mediaInfoOpen && !subtitleAdjusting && !clipConfirm && !highlightsOpen && !subtitleOpen) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    // 控制栏可见时把弹幕整体下压，避免压在标题上（密度条在底部，不影响顶部留白）
    val density = androidx.compose.ui.platform.LocalDensity.current
    val danmakuInset = if (controlsVisible) with(density) { 66.dp.toPx() } else 0f

    Row(Modifier.fillMaxSize()) {
    Box(
        modifier = Modifier
            .weight(1f).fillMaxHeight()
            .background(Color.Black)
            .focusRequester(focusRequester)
            .focusable()
            .onPointerEvent(PointerEventType.Move) {
                controlsVisible = true
                pointerActivityTick++
            }
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.Spacebar -> {
                        controller.togglePlay(); true
                    }

                    Key.DirectionRight -> {
                        controller.nudge(nudgeStep.millis); true
                    }

                    Key.DirectionLeft -> {
                        controller.nudge(-nudgeStep.millis); true
                    }

                    Key.DirectionUp -> {
                        controller.setVolume(state.volume + 0.05f); true
                    }

                    Key.DirectionDown -> {
                        controller.setVolume(state.volume - 0.05f); true
                    }

                    Key.M -> {
                        controller.toggleMute(); true
                    }

                    Key.F -> {
                        applyFullscreen(!fullscreen); true
                    }

                    Key.B -> {
                        controller.addBookmarkHere(); true
                    }

                    Key.A -> {
                        controller.markAbRepeatStep(); true
                    }

                    Key.I -> {
                        mediaInfoOpen = !mediaInfoOpen; true
                    }

                    Key.LeftBracket -> {
                        controller.jumpToBookmark(forward = false); true
                    }

                    Key.RightBracket -> {
                        controller.jumpToBookmark(forward = true); true
                    }

                    Key.Escape -> {
                        when {
                            mediaInfoOpen -> mediaInfoOpen = false
                            subtitleAdjusting -> {
                                draftSubtitleStyle = null
                                subtitleAdjusting = false
                            }
                            highlightsOpen -> highlightsOpen = false
                            settingsOpen -> settingsOpen = false
                            bookmarkMenuOpen -> bookmarkMenuOpen = false
                            speedMenuOpen -> speedMenuOpen = false
                            clipConfirm -> clipConfirm = false
                            fullscreen -> applyFullscreen(false)
                            else -> exitPlayer()
                        }
                        true
                    }

                    else -> false
                }
            },
    ) {
        PlayerVideoLayer(
            frameFlow = controller.frame,
            media = state.media,
            positionMillis = state.positionMillis,
            danmaku = danmaku,
            emoteBitmaps = emoteBitmaps,
            danmakuEnabled = danmakuOn,
            danmakuOpacity = danmakuOpacity,
            danmakuArea = danmakuArea,
            mirror = mirror,
            rotation = rotation,
            zoom = zoom,
            nightFilter = night,
            warmFilter = warm,
            resizeMode = resizeMode,
            modifier = Modifier.fillMaxSize(),
            danmakuTopInset = danmakuInset,
        )

        if (danmakuOn && danmaku.any { it.kind == DanmakuKind.SUPER_CHAT }) {
            val scExtraBottom = if (controlsVisible) {
                with(density) { (if (isClipping) 180 else 96).dp.toPx() }
            } else 0f
            SuperChatOverlay(
                items = danmaku,
                videoWidth = state.media.width,
                videoHeight = state.media.height,
                positionMillis = state.positionMillis,
                resizeMode = resizeMode,
                rotation = rotation,
                zoom = zoom,
                extraBottomInsetPx = scExtraBottom,
                modifier = Modifier.fillMaxSize(),
            )
        }

        val activeSubtitleStyle = draftSubtitleStyle ?: config.subtitleStyle
        val showStaticSubtitle = config.subtitleEnabled && !subtitleAdjusting && subtitleCues.isNotEmpty()
        if (showStaticSubtitle) {
            com.liverec.desktop.ui.components.SubtitleOverlay(
                cues = subtitleCues,
                positionMillis = state.positionMillis,
                bottomInset = if (controlsVisible) 104 else 16,
                style = activeSubtitleStyle,
                videoWidth = state.media.width,
                videoHeight = state.media.height,
                resizeMode = resizeMode,
                rotation = rotation,
                zoom = zoom,
            )
        }

        // 点击切换播放/暂停，按住 >= 350ms 进入长按极速倍速，松手恢复原倍速
        val latestIsPlaying by rememberUpdatedState(state.isPlaying)
        val latestSpeed by rememberUpdatedState(state.speed)
        val latestBoost by rememberUpdatedState(boostSpeed)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(controller) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        val releasedFast = withTimeoutOrNull(350L) {
                            while (true) {
                                val ev = awaitPointerEvent()
                                if (ev.changes.all { !it.pressed }) return@withTimeoutOrNull true
                            }
                            @Suppress("UNREACHABLE_CODE")
                            false
                        }
                        if (releasedFast == true) {
                            controller.togglePlay()
                            controlsVisible = true
                            pointerActivityTick++
                        } else if (latestIsPlaying) {
                            preBoostSpeed = latestSpeed
                            boostActive = true
                            controller.setSpeed(latestBoost.multiplier)
                            try {
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    if (ev.changes.all { !it.pressed }) break
                                }
                            } finally {
                                if (boostActive) {
                                    boostActive = false
                                    controller.setSpeed(preBoostSpeed)
                                }
                            }
                        }
                    }
                },
        )

        if (subtitleAdjusting) {
            com.liverec.desktop.ui.components.SubtitleOverlay(
                cues = subtitleCues,
                positionMillis = state.positionMillis,
                bottomInset = 0,
                style = activeSubtitleStyle,
                videoWidth = state.media.width,
                videoHeight = state.media.height,
                resizeMode = resizeMode,
                rotation = rotation,
                zoom = zoom,
                adjusting = true,
                onPositionChange = { xPct, yPct ->
                    draftSubtitleStyle = (draftSubtitleStyle ?: config.subtitleStyle)
                        .copy(posXPercent = xPct, posYPercent = yPct)
                        .sanitized()
                },
            )
        }

        if (boostActive) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 64.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Text(
                    text = "⏩ ${boostSpeed.label} 极速播放中",
                    color = EditorColors.Accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        // 暂停/准备中的中央大图标
        if (!state.isPlaying && state.canControl) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(32.dp))
                        .background(Color.Black.copy(alpha = 0.45f))
                        .clickable { controller.togglePlay() },
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.compose.material3.Icon(
                        imageVector = if (state.phase == PlaybackPhase.ENDED) Icons.Default.Replay else Icons.Default.PlayArrow,
                        contentDescription = "播放",
                        tint = Color.White,
                        modifier = Modifier.size(34.dp),
                    )
                }
            }
        }

        // 加载中
        if (state.phase == PlaybackPhase.PREPARING) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    androidx.compose.material3.CircularProgressIndicator(
                        color = EditorColors.Accent,
                        modifier = Modifier.size(36.dp),
                        strokeWidth = 3.dp,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("正在解码…", color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp)
                }
            }
        }

        // 出错
        state.error?.let { err ->
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(err, color = StatusColors.Error, fontSize = 13.sp)
            }
        }

        // ---- 顶部栏 ----
        if (controlsVisible) {
            PlayerScrim(
                modifier = Modifier.fillMaxWidth().height(96.dp).align(Alignment.TopCenter),
                top = true,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlayerIconButton(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        onClick = exitPlayer,
                        contentDescription = "返回",
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = title,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val meta = buildString {
                            subtitle?.let { append(it) }
                            if (state.segmentCount > 1) {
                                if (isNotEmpty()) append(" · ")
                                append("第 ${state.segmentIndex + 1}/${state.segmentCount} 段")
                            }
                            if (state.media.width > 0) {
                                if (isNotEmpty()) append(" · ")
                                append("${state.media.width}×${state.media.height}")
                            }
                        }
                        if (meta.isNotEmpty()) {
                            Text(
                                text = meta,
                                color = Color.White.copy(alpha = 0.55f),
                                fontSize = 10.sp,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    PlayerPillButton(text = "字幕", onClick = { subtitleOpen = true }, active = config.subtitleEnabled)
                    if (subtitleCues.isNotEmpty() || config.subtitleEnabled) {
                        Spacer(modifier = Modifier.width(4.dp))
                        PlayerPillButton(
                            text = "字幕样式",
                            onClick = {
                                draftSubtitleStyle = config.subtitleStyle
                                subtitleAdjusting = true
                            },
                            active = subtitleAdjusting,
                        )
                    }
                    if (subtitleCues.isNotEmpty()) {
                        Spacer(modifier = Modifier.width(4.dp))
                        PlayerPillButton(
                            text = if (config.subtitleEnabled) "隐藏字幕" else "显示字幕",
                            onClick = {
                                MonitorHost.store.updateConfig { it.copy(subtitleEnabled = !config.subtitleEnabled) }
                            },
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    PlayerAiHighlightsAction { controller.pause(); highlightsOpen = true }
                    if (danmaku.isNotEmpty()) {
                        PlayerIconButton(
                            icon = Icons.Default.ClosedCaption,
                            onClick = { danmakuOn = !danmakuOn },
                            active = danmakuOn,
                            contentDescription = if (danmakuOn) "关闭弹幕" else "开启弹幕",
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    PlayerIconButton(
                        icon = Icons.Default.Info,
                        onClick = { mediaInfoOpen = true },
                        active = mediaInfoOpen,
                        contentDescription = "视频属性与诊断（I）",
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    PlayerIconButton(
                        icon = Icons.Default.Settings,
                        onClick = { settingsOpen = true },
                        contentDescription = "播放设置",
                    )
                }
            }
        }

        // ---- 底部控制栏 ----
        if (controlsVisible) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.86f)),
                        ),
                    )
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                // 弹幕密度条：放在进度条**上方**，两者同宽同坐标系，点哪儿跳哪儿。
                if (densityOpen && danmaku.isNotEmpty()) {
                    DanmakuDensityStrip(
                        timestamps = remember(danmaku) { danmaku.map { it.atMillis } },
                        totalMillis = state.durationMillis,
                        height = 40.dp,
                        playheadMillis = state.positionMillis,
                        onSeek = { controller.seekTo(it) },
                        onDarkSurface = true,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }

                PlayerSeekBar(
                    positionMillis = state.positionMillis,
                    durationMillis = state.durationMillis,
                    abRepeat = state.abRepeat,
                    bookmarks = state.bookmarks,
                    onSeek = { controller.seekTo(it) },
                )

                if (isClipping) {
                    ClipMarkBar(
                        picker = clipPicker,
                        positionMillis = state.positionMillis,
                        totalMillis = state.durationMillis,
                        onSeek = { controller.seekTo(it) },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PlayerIconButton(
                        icon = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        onClick = { controller.togglePlay() },
                        contentDescription = "播放/暂停",
                    )
                    PlayerIconButton(
                        icon = Icons.Default.FastRewind,
                        onClick = { controller.nudge(-nudgeStep.millis) },
                        contentDescription = nudgeStep.minusText,
                    )
                    PlayerIconButton(
                        icon = Icons.Default.FastForward,
                        onClick = { controller.nudge(nudgeStep.millis) },
                        contentDescription = nudgeStep.plusText,
                    )

                    PlayerClock(
                        positionMillis = state.positionMillis,
                        durationMillis = state.durationMillis,
                        remaining = timeDisplay == PlaybackTimeDisplayMode.REMAINING,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )

                    Spacer(modifier = Modifier.weight(1f))

                    // 弹幕密度下拉图。没弹幕时不出现，否则点了也是一片空白。
                    if (danmaku.isNotEmpty()) {
                        PlayerIconButton(
                            icon = Icons.Default.BarChart,
                            onClick = { densityOpen = !densityOpen },
                            contentDescription = if (densityOpen) "收起弹幕密度" else "展开弹幕密度",
                            active = densityOpen,
                        )
                    }

                    // 倍速
                    Box {
                        PlayerPillButton(
                            text = formatSpeedLabel(state.speed),
                            onClick = { speedMenuOpen = true },
                            active = state.speed != 1f,
                        )
                        DropdownMenu(expanded = speedMenuOpen, onDismissRequest = { speedMenuOpen = false }) {
                            PLAYBACK_SPEED_PRESETS.forEach { rate ->
                                DropdownMenuItem(
                                    text = { Text(formatSpeedLabel(rate), fontSize = 12.sp) },
                                    onClick = {
                                        controller.setSpeed(rate)
                                        speedMenuOpen = false
                                    },
                                )
                            }
                        }
                    }

                    // A-B 循环
                    PlayerPillButton(
                        text = formatAbRepeatButtonLabel(state.abRepeat),
                        onClick = { controller.markAbRepeatStep() },
                        active = state.abRepeat.isActive || state.abRepeat.isSettingEnd,
                    )

                    // 书签
                    Box {
                        PlayerIconButton(
                            icon = if (state.bookmarks.isEmpty()) Icons.Default.BookmarkBorder else Icons.Default.Bookmark,
                            onClick = { bookmarkMenuOpen = !bookmarkMenuOpen },
                            active = state.bookmarks.isNotEmpty() || bookmarkMenuOpen,
                            contentDescription = "书签管理（按 B 快速打点）",
                        )
                        DropdownMenu(
                            expanded = bookmarkMenuOpen,
                            onDismissRequest = { bookmarkMenuOpen = false },
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "在此处添加书签 (${formatPlayerClock(state.positionMillis)})",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                },
                                onClick = {
                                    controller.addBookmarkHere()
                                    bookmarkMenuOpen = false
                                },
                            )
                            HorizontalDivider()
                            if (state.bookmarks.isEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("还没有书签（按 B 打点）", fontSize = 12.sp) },
                                    onClick = { bookmarkMenuOpen = false },
                                )
                            } else {
                                DropdownMenuItem(
                                    text = { Text("上一个书签（[）", fontSize = 12.sp) },
                                    leadingIcon = { androidx.compose.material3.Icon(Icons.Default.SkipPrevious, null, modifier = Modifier.size(16.dp)) },
                                    onClick = {
                                        controller.jumpToBookmark(forward = false)
                                        bookmarkMenuOpen = false
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("下一个书签（]）", fontSize = 12.sp) },
                                    leadingIcon = { androidx.compose.material3.Icon(Icons.Default.SkipNext, null, modifier = Modifier.size(16.dp)) },
                                    onClick = {
                                        controller.jumpToBookmark(forward = true)
                                        bookmarkMenuOpen = false
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("导出章节文本（复制）", fontSize = 12.sp, fontWeight = FontWeight.Medium) },
                                    onClick = {
                                        val chapters = formatBookmarkChapters(state.bookmarks)
                                        runCatching {
                                            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(chapters), null)
                                            showHud("已复制 ${state.bookmarks.size} 个书签章节到剪贴板", false)
                                        }.onFailure {
                                            showHud("复制剪贴板失败：${it.message}", false)
                                        }
                                        bookmarkMenuOpen = false
                                    },
                                )
                                HorizontalDivider()
                                state.bookmarks.forEach { bm ->
                                    DropdownMenuItem(
                                        text = { Text("${formatPlayerClock(bm.positionMs)}  ${bm.label}", fontSize = 12.sp) },
                                        onClick = {
                                            controller.seekTo(bm.positionMs)
                                            bookmarkMenuOpen = false
                                        },
                                        trailingIcon = {
                                            PlayerIconButton(
                                                icon = Icons.Default.Close,
                                                onClick = { controller.removeBookmarkAt(bm.id) },
                                                contentDescription = "删除书签",
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // 循环模式
                    PlayerIconButton(
                        icon = if (state.repeatMode == PlaybackRepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                        onClick = {
                            val next = when (state.repeatMode) {
                                PlaybackRepeatMode.OFF -> PlaybackRepeatMode.ALL
                                PlaybackRepeatMode.ALL -> PlaybackRepeatMode.ONE
                                PlaybackRepeatMode.ONE -> PlaybackRepeatMode.OFF
                            }
                            controller.setRepeatMode(next)
                            showHud("循环：${next.label}", false)
                        },
                        active = state.repeatMode != PlaybackRepeatMode.OFF,
                        contentDescription = "循环模式",
                    )

                    // 音量
                    PlayerIconButton(
                        icon = if (state.muted || state.volume <= 0f) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        onClick = { controller.toggleMute() },
                        contentDescription = "静音",
                    )

                    // 切片模式
                    PlayerIconButton(
                        icon = Icons.Default.ContentCut,
                        onClick = {
                            isClipping = !isClipping
                            showHud(if (isClipping) "已开启切片标记模式" else "已退出切片模式", false)
                        },
                        active = isClipping,
                        contentDescription = if (isClipping) "退出切片模式" else "进入切片模式",
                    )

                    // 全屏
                    PlayerIconButton(
                        icon = if (fullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                        onClick = { applyFullscreen(!fullscreen) },
                        contentDescription = "全屏",
                    )
                }
            }
        }

        // ---- 切片确认导出弹窗 ----
        if (clipConfirm) {
            val hasNormalDanmaku = remember(danmaku) { danmaku.any { it.kind != DanmakuKind.SUPER_CHAT } }
            val hasSuperChat = remember(danmaku) { danmaku.any { it.kind == DanmakuKind.SUPER_CHAT } }
            val hasSubtitles = subtitleCues.isNotEmpty()
            ClipConfirmDialog(
                label = title,
                ranges = clipPicker.ranges,
                burnDanmaku = clipBurn,
                hasDanmaku = hasNormalDanmaku,
                onBurnChange = { clipBurn = it },
                burnSuperChat = clipBurnSuperChat,
                hasSuperChat = hasSuperChat,
                onBurnSuperChatChange = { clipBurnSuperChat = it },
                burnSubtitles = clipBurnSubtitles,
                hasSubtitles = hasSubtitles,
                onBurnSubtitlesChange = { clipBurnSubtitles = it },
                onRemove = { idx -> clipPicker.onRemoveAt(idx) },
                onDismiss = { clipConfirm = false },
                onStart = {
                    clipConfirm = false
                    val dir = sessionDir
                    if (dir != null) {
                        val rangesSnapshot = clipPicker.ranges.toList()
                        val burnNormalSnapshot = clipBurn && hasNormalDanmaku
                        val burnScSnapshot = clipBurnSuperChat && hasSuperChat
                        val burnSubSnapshot = clipBurnSubtitles && hasSubtitles
                        val danmakuSnapshot = danmaku
                        val subtitleCuesSnapshot = subtitleCues
                        val fallbackFiles = files.toList()
                        val titleSnapshot = title
                        val videoW = state.media.width.takeIf { it > 0 } ?: 1920
                        val videoH = state.media.height.takeIf { it > 0 } ?: 1080
                        val subtitleStyleSnapshot = config.subtitleStyle
                        val exportDeferred = quickClipExportScope.async {
                            val targetVideo = RecordingStorage.bestVideoIn(dir) ?: fallbackFiles.firstOrNull()
                                ?: return@async "未找到可供截取的视频源文件"
                            val clipFiles = fallbackFiles.map { file ->
                                file to com.liverec.desktop.player.MediaProbe.probe(file, ffmpegPath).durationMillis
                            }
                            val needTranscode = burnNormalSnapshot || burnScSnapshot || burnSubSnapshot || clipFiles.size > 1
                            var successCount = 0
                            var archivedCount = 0
                            rangesSnapshot.forEach { range ->
                                val nextIndex = RecordingStorage.nextClipIndexIn(dir)
                                val outputFile = RecordingStorage.clipIn(dir, nextIndex)
                                val startSec = range.startMillis / 1000L
                                val durSec = ((range.endMillis - range.startMillis) / 1000L).coerceAtLeast(1L)

                                val tempDanmaku = if (burnNormalSnapshot || burnScSnapshot) {
                                    val startMs = range.startMillis
                                    val endMs = range.endMillis
                                    val filtered = danmakuSnapshot.mapNotNull { item ->
                                        if (item.kind == DanmakuKind.SUPER_CHAT) {
                                            if (!burnScSnapshot) null
                                            else {
                                                val effEnd = item.atMillis + SuperChatLogic.effectiveHoldMillis(item)
                                                if (effEnd <= startMs || item.atMillis >= endMs) null
                                                else {
                                                    val cs = maxOf(item.atMillis, startMs) - startMs
                                                    val ce = minOf(effEnd, endMs) - startMs
                                                    item.copy(atMillis = cs, holdMillis = (ce - cs).coerceAtLeast(1000L))
                                                }
                                            }
                                        } else {
                                            if (burnNormalSnapshot && item.atMillis >= startMs && item.atMillis < endMs) {
                                                item.copy(atMillis = item.atMillis - startMs)
                                            } else null
                                        }
                                    }
                                    File.createTempFile("liverec-clip-danmaku-", ".ass").apply {
                                        writeText(
                                            DanmakuExport.toCombinedAss(
                                                items = filtered,
                                                width = videoW,
                                                height = videoH,
                                                title = titleSnapshot,
                                                includeNormal = burnNormalSnapshot,
                                                includeSuperChat = burnScSnapshot,
                                            ),
                                            Charsets.UTF_8,
                                        )
                                    }
                                } else null

                                val ok = try {
                                    if (needTranscode) {
                                        val slices = com.liverec.desktop.translate.quickClipSlices(clipFiles, range.startMillis, range.endMillis)
                                        val duration = slices.sumOf { it.durationMillis }
                                        val plan = com.liverec.desktop.editing.ExportPlan.Ready(slices, emptyList(), duration, 0)
                                        val subMode = when {
                                            burnSubSnapshot -> "burn"
                                            hasSubtitles -> "soft"
                                            else -> "none"
                                        }
                                        com.liverec.desktop.editing.FilmExporter.export(
                                            plan = plan,
                                            output = outputFile,
                                            ffmpegBin = ffmpegPath,
                                            hardwareAcceleration = config.hardwareAcceleration,
                                            subtitleMode = subMode,
                                            burnDanmakuFile = tempDanmaku,
                                            subtitleStyle = if (burnSubSnapshot) subtitleStyleSnapshot else null,
                                        ) is com.liverec.desktop.editing.FilmOutcome.Done
                                    } else {
                                        val cutOk = FFmpegEngine.cutClip(
                                            inputFile = targetVideo,
                                            outputFile = outputFile,
                                            startSeconds = startSec,
                                            durationSeconds = durSec,
                                            burnDanmakuFile = null,
                                            ffmpegBin = ffmpegPath,
                                        )
                                        if (cutOk && hasSubtitles) {
                                            val clippedCues = com.liverec.desktop.translate.sliceCues(
                                                subtitleCuesSnapshot,
                                                range.startMillis,
                                                range.endMillis,
                                            )
                                            if (clippedCues.isNotEmpty()) {
                                                com.liverec.desktop.core.AtomicFiles.writeTextAtomic(
                                                    File(outputFile.parentFile, outputFile.nameWithoutExtension + ".srt"),
                                                    com.liverec.desktop.translate.formatSrt(clippedCues),
                                                )
                                            }
                                        }
                                        cutOk
                                    }
                                } finally {
                                    tempDanmaku?.delete()
                                }

                                if (ok) {
                                    successCount++
                                    if (ExportLibrary.archiveClip(
                                            clipFile = outputFile,
                                            sessionDir = dir,
                                            offsetInVideoMillis = range.startMillis,
                                            fallbackAnchorName = titleSnapshot,
                                        ) != null
                                    ) archivedCount++
                                }
                            }
                            when {
                                successCount == 0 -> "切片导出失败，详情见日志"
                                archivedCount == successCount -> "已导出 $successCount 个切片至「导出作品」"
                                else -> "已导出 $successCount 个切片（$archivedCount 个已归档）"
                            }
                        }
                        coroutineScope.launch {
                            showHud("正在导出 ${rangesSnapshot.size} 个切片...", true)
                            showHud(exportDeferred.await(), false)
                        }
                    } else {
                        showHud("当前非录播会话目录，无法导出切片", false)
                    }
                },
            )
        }

        // ---- HUD ----
        hudText?.let { text ->
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text(text = text, color = Color.White, fontSize = 12.sp)
            }
        }

        if (subtitleOpen) com.liverec.desktop.ui.components.SubtitleDialog(files, sessionDir,
            onDismiss = { subtitleOpen = false }, onChanged = { subtitleRevision++ })

        if (subtitleAdjusting) {
            SubtitleStylePanel(
                style = activeSubtitleStyle,
                onChange = { draftSubtitleStyle = it },
                onSave = {
                    val savedStyle = (draftSubtitleStyle ?: config.subtitleStyle).sanitized()
                    MonitorHost.store.updateConfig { it.copy(subtitleStyle = savedStyle) }
                    draftSubtitleStyle = null
                    subtitleAdjusting = false
                    showHud("字幕样式已保存", false)
                },
                onCancel = {
                    draftSubtitleStyle = null
                    subtitleAdjusting = false
                },
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }

        if (mediaInfoOpen) {
            MediaInfoDialog(
                info = PlaybackMediaInfo(
                    title = title,
                    width = state.media.width,
                    height = state.media.height,
                    fps = state.media.fps,
                    videoCodec = state.media.videoCodec,
                    videoBitrate = state.media.videoBitrate,
                    audioCodec = state.media.audioCodec,
                    audioSampleRate = state.media.audioSampleRate,
                    audioChannels = state.media.audioChannels,
                    fileSizeBytes = state.media.fileSizeBytes,
                    currentPositionMs = state.positionMillis,
                    durationMs = state.durationMillis,
                    speed = state.speed,
                    repeatMode = state.repeatMode,
                    resizeMode = resizeMode,
                    mirrorMode = mirror,
                    rotation = rotation,
                    sleepTimer = sleepTimer,
                    nightFilter = night,
                    warmFilter = warm,
                    boostSpeed = boostSpeed,
                    zoomLevel = zoom,
                    timeDisplayMode = timeDisplay,
                    bookmarkCount = state.bookmarks.size,
                    volume = state.volume,
                    muted = state.muted,
                    currentSegmentIndex = state.segmentIndex,
                    totalSegments = state.segmentCount.coerceAtLeast(1),
                    danmakuTotal = danmaku.size,
                    danmakuEnabled = danmakuOn,
                    danmakuOpacity = danmakuOpacity,
                    danmakuArea = danmakuArea,
                    subtitleTotal = subtitleCues.size,
                    subtitleEnabled = config.subtitleEnabled,
                ),
                onDismiss = { mediaInfoOpen = false },
            )
        }

        // ---- 设置菜单 ----
        if (settingsOpen) {
            PlayerSettingsSheet(
                resizeMode = resizeMode,
                rotation = rotation,
                mirror = mirror,
                zoom = zoom,
                night = night,
                warm = warm,
                danmakuOn = danmakuOn,
                danmakuOpacity = danmakuOpacity,
                danmakuArea = danmakuArea,
                filterDuplicate = config.filterDuplicateDanmaku,
                timeDisplay = timeDisplay,
                nudgeStep = nudgeStep,
                sleepTimer = sleepTimer,
                abRepeatActive = state.abRepeat.isActive,
                onResizeMode = { resizeMode = it },
                onRotation = { rotation = it },
                onMirror = { mirror = it },
                onZoom = { zoom = it },
                onNight = { night = it },
                onWarm = { warm = it },
                onDanmakuOn = { danmakuOn = it },
                onDanmakuOpacity = { danmakuOpacity = it },
                onDanmakuArea = { danmakuArea = it },
                onFilterDuplicateChange = { v ->
                    MonitorHost.store.updateConfig { it.copy(filterDuplicateDanmaku = v) }
                },
                onTimeDisplay = { timeDisplay = it },
                onNudgeStep = { nudgeStep = it },
                onSleepTimer = { sleepTimer = it },
                onClearAbRepeat = { controller.clearAbRepeat() },
                onDismiss = { settingsOpen = false },
                boostSpeed = boostSpeed,
                onBoostSpeed = { boostSpeed = it },
                onOpenSubtitleStyle = {
                    draftSubtitleStyle = config.subtitleStyle
                    subtitleAdjusting = true
                },
                onOpenMediaInfo = { mediaInfoOpen = true },
            )
        }
    }
    if (highlightsOpen) {
        com.liverec.desktop.ui.components.HighlightAnalysisDialog(files, sessionDir,
            onDismiss = { highlightsOpen = false },
            onPreview = { controller.seekTo(it.startMillis) },
            docked = true, modifier = Modifier.width(310.dp).fillMaxHeight())
    }
    }

}

@Composable
private fun PlayerVideoLayer(
    frameFlow: kotlinx.coroutines.flow.StateFlow<ImageBitmap?>,
    media: MediaInfo,
    positionMillis: Long,
    danmaku: List<DanmakuItem>,
    emoteBitmaps: Map<String, ImageBitmap>,
    danmakuEnabled: Boolean,
    danmakuOpacity: DanmakuOpacity,
    danmakuArea: DanmakuArea,
    mirror: PlaybackMirrorMode,
    rotation: PlaybackRotation,
    zoom: PlaybackZoomLevel,
    nightFilter: PlaybackNightFilter,
    warmFilter: PlaybackWarmFilter,
    resizeMode: PlaybackResizeMode,
    modifier: Modifier = Modifier,
    danmakuTopInset: Float = 0f,
) {
    val frame by frameFlow.collectAsState()
    PlayerSurface(
        frame = frame,
        media = media,
        positionMillis = positionMillis,
        danmaku = danmaku,
        emoteBitmaps = emoteBitmaps,
        danmakuEnabled = danmakuEnabled,
        danmakuOpacity = danmakuOpacity,
        danmakuArea = danmakuArea,
        mirror = mirror,
        rotation = rotation,
        zoom = zoom,
        nightFilter = nightFilter,
        warmFilter = warmFilter,
        resizeMode = resizeMode,
        modifier = modifier,
        danmakuTopInset = danmakuTopInset,
    )
}

@Composable
internal fun PlayerAiHighlightsAction(onClick: () -> Unit) {
    val availability = com.liverec.desktop.analysis.AiHighlightsAvailability
    PlayerPillButton(text = availability.actionLabel,
        onClick = { if (availability.enabled) onClick() }, enabled = availability.enabled)
}
