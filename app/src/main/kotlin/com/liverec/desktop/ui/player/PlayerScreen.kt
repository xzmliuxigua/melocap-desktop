package com.liverec.desktop.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.material.icons.filled.ArrowBack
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
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.SubtitlesOff
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import com.liverec.desktop.core.AppLog
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.liverec.desktop.analysis.AiClient
import com.liverec.desktop.analysis.HighlightSuggestion
import com.liverec.desktop.analysis.buildPrompt
import com.liverec.desktop.analysis.buildTimelineDigest
import com.liverec.desktop.analysis.decodeHighlights
import com.liverec.desktop.analysis.encodeHighlights
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.ui.components.DanmakuDensityStrip
import com.liverec.desktop.translate.AutoSubtitleService
import com.liverec.desktop.translate.SubtitleBridge
import com.liverec.desktop.translate.loadCuesFor
import com.liverec.desktop.ui.components.HighlightPanel
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.danmaku.EmoteImages
import com.liverec.desktop.data.PlaybackHistoryStore
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.player.DanmakuArea
import com.liverec.desktop.player.DanmakuOpacity
import com.liverec.desktop.player.PLAYBACK_SPEED_PRESETS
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
import com.liverec.desktop.player.formatPlayerClock
import com.liverec.desktop.player.formatSpeedLabel
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.recorder.RecordingStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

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

    val controller = remember(files) { PlaybackController(ffmpegPath, files) }
    val state by controller.state.collectAsState()
    val frame by controller.frame.collectAsState()

    // ---- 本地播放偏好（不落盘，一次会话内有效）----
    var mirror by remember { mutableStateOf(PlaybackMirrorMode.NORMAL) }
    var rotation by remember { mutableStateOf(PlaybackRotation.ROTATION_0) }
    var zoom by remember { mutableStateOf(PlaybackZoomLevel.ZOOM_100) }
    var night by remember { mutableStateOf(PlaybackNightFilter.OFF) }
    var warm by remember { mutableStateOf(PlaybackWarmFilter.OFF) }
    var resizeMode by remember { mutableStateOf(PlaybackResizeMode.FIT) }
    var danmakuOn by remember { mutableStateOf(true) }
    var danmakuOpacity by remember { mutableStateOf(DanmakuOpacity.OPACITY_100) }
    var danmakuArea by remember { mutableStateOf(DanmakuArea.FULL) }
    var timeDisplay by remember { mutableStateOf(PlaybackTimeDisplayMode.TOTAL) }
    var nudgeStep by remember { mutableStateOf(PlaybackNudgeStep.DEFAULT) }
    var sleepTimer by remember { mutableStateOf(PlaybackSleepTimer.OFF) }
    var settingsOpen by remember { mutableStateOf(false) }
    var speedMenuOpen by remember { mutableStateOf(false) }
    var bookmarkMenuOpen by remember { mutableStateOf(false) }
    // 弹幕密度条展开状态。与下面的自动隐藏判断、`danmakuInset` 都有关系。
    var densityOpen by remember { mutableStateOf(false) }

    // 字幕：没有字幕时不出开关，否则点了也是一片空白。
    var subtitleOn by remember { mutableStateOf(true) }
    var subtitleCues by remember { mutableStateOf<List<SubtitleBridge.Cue>>(emptyList()) }
    val subtitleStyle = config.subtitleStyle
    LaunchedEffect(sessionDir, files) {
        val video = files.firstOrNull()
        subtitleCues = withContext(Dispatchers.IO) { loadCuesFor(video, sessionDir) }
    }

    // AI 爆点分析
    var highlightOpen by remember { mutableStateOf(false) }
    var highlights by remember { mutableStateOf<List<HighlightSuggestion>>(emptyList()) }
    var highlightLoading by remember { mutableStateOf(false) }
    var highlightError by remember { mutableStateOf<String?>(null) }
    var fullscreen by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var hudText by remember { mutableStateOf<String?>(null) }

    // ---- 切片 (与移动端 ClipPicker 对齐) ----
    var isClipping by remember(initialClipping) { mutableStateOf(initialClipping) }
    var clipConfirm by remember { mutableStateOf(false) }
    var clipBurn by remember { mutableStateOf(false) }
    var clipBurnSubtitle by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    val clipPicker = rememberClipPicker(
        key = sessionDir?.absolutePath ?: title,
        onDone = { clipConfirm = true },
    )

    // ---- 弹幕 ----
    var danmaku by remember { mutableStateOf<List<DanmakuItem>>(emptyList()) }
    // 表情图：url -> 位图。空表表示这批弹幕没有表情，或者一张都没取到。
    var emoteBitmaps by remember { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    LaunchedEffect(sessionDir) {
        val dir = sessionDir ?: return@LaunchedEffect
        danmaku = withContext(Dispatchers.IO) {
            runCatching {
                if (DanmakuStore.hasDanmaku(dir)) DanmakuStore.read(dir) else emptyList()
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

    // ---- 打开 / 关闭 ----
    DisposableEffect(controller) {
        controller.open(startAtMillis)
        onDispose {
            val s = controller.state.value
            if (sessionDir != null && s.positionMillis > 5_000L) {
                PlaybackHistoryStore.record(sessionDir, s.positionMillis, s.durationMillis)
            }
            controller.close()
        }
    }

    // ---- 播放进度定期落盘（每 5 秒一次，避免每次 position 变化都写文件）----
    LaunchedEffect(sessionDir, controller) {
        val dir = sessionDir ?: return@LaunchedEffect
        var last = 0L
        snapshotFlow { controller.state.value.positionMillis }.collect { pos ->
            val now = System.currentTimeMillis()
            if (now - last >= 5_000L) {
                last = now
                val s = controller.state.value
                if (s.durationMillis > 0) PlaybackHistoryStore.record(dir, pos, s.durationMillis)
            }
        }
    }

    // ---- 睡眠定时 ----
    LaunchedEffect(sleepTimer, controller) {
        when (val t = sleepTimer) {
            PlaybackSleepTimer.OFF -> Unit
            PlaybackSleepTimer.END_OF_SEGMENT -> Unit
            else -> {
                delay(t.durationMillis)
                controller.pause()
                hudText = "睡眠定时到，已暂停"
            }
        }
    }

    // ---- HUD 自动消失 ----
    LaunchedEffect(state.hud) {
        val h = state.hud ?: return@LaunchedEffect
        hudText = h
        delay(2_200)
        hudText = null
        controller.consumeHud()
    }

    // ---- 全屏切换 ----
    // 注意：这里刻意不用 LaunchedEffect(fullscreen) 去同步 placement。
    // 首次组合时就把 placement 写成 Floating，会让 Compose Desktop 对窗口
    // 再做一次 setExtendedState，实测会把窗口直接收进托盘（窗口凭空消失）。
    // 只在用户真正点全屏时才动窗口状态。
    val applyFullscreen: (Boolean) -> Unit = { next ->
        fullscreen = next
        windowState?.placement =
            if (next) WindowPlacement.Fullscreen else WindowPlacement.Floating
    }

    // ---- 控制栏自动隐藏 ----
    LaunchedEffect(controlsVisible, state.isPlaying) {
        if (controlsVisible && state.isPlaying && !settingsOpen && !speedMenuOpen &&
            !bookmarkMenuOpen && !densityOpen && !highlightOpen
        ) {
            delay(2_500)
            controlsVisible = false
        }
    }

    // AI 分析：先读缓存（highlights.json），没有再跑模型。
    val runHighlightAnalysis: (com.liverec.desktop.analysis.HighlightTemplate) -> Unit = { template ->
        val dir = sessionDir
        if (dir == null) {
            highlightError = "当前不是录制会话，无法分析"
        } else if (highlightLoading) {
            // 已在跑，忽略重复点击
        } else {
            highlightLoading = true
            highlightError = null
            coroutineScope.launch {
                val total = state.durationMillis
                val subtitleCues = AutoSubtitleService.readCues(File(dir, AutoSubtitleService.FILE_NAME))
                val danmakuTimes = danmaku.map { it.atMillis }
                val digest = buildTimelineDigest(
                    subtitles = subtitleCues,
                    danmakuTimes = danmakuTimes,
                    totalMillis = total,
                    danmakuItems = danmaku,
                )
                val prompt = buildPrompt(title, digest, subtitleCues.isNotEmpty(), total, template = template)
                when (
                    val result = AiClient.analyze(
                        profile = config.activeAiProfile,
                        prompt = prompt,
                        totalMillis = total,
                    )
                ) {
                    is AiClient.Result.Ok -> {
                        highlights = result.items
                        runCatching {
                            File(dir, "highlights.json")
                                .writeText(encodeHighlights(config.activeAiProfile?.model.orEmpty(), result.items), Charsets.UTF_8)
                        }
                    }
                    is AiClient.Result.Failed -> {
                        highlightError = result.message
                    }
                }
                highlightLoading = false
            }
        }
    }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

    // 控制栏可见时把弹幕整体下压，避免压在标题上
    val density = androidx.compose.ui.platform.LocalDensity.current
    // 密度条展开时再多让出它的高度，否则弹幕会盖在密度条上。
    val danmakuInset = when {
        !controlsVisible -> 0f
        densityOpen -> with(density) { (66 + 52).dp.toPx() }
        else -> with(density) { 66.dp.toPx() }
    }

    // 外层 Row：爆点面板出现时**挤占**画面宽度，而不是浮在画面上压暗它。
    // 见 HighlightPanel 顶部那段「为什么是停靠而不是浮层」。
    Row(modifier = Modifier.fillMaxSize().background(Color.Black)) {
    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .focusRequester(focusRequester)
            .focusable()
            .onPointerEvent(PointerEventType.Move) { controlsVisible = true }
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

                    Key.Escape -> {
                        if (fullscreen) applyFullscreen(false) else onBack()
                        true
                    }

                    else -> false
                }
            },
    ) {
        PlayerSurface(
            frame = frame,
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
            subtitleCues = subtitleCues,
            subtitleEnabled = subtitleOn,
            subtitleStyle = subtitleStyle,
        )

        // 点击画面：切播放/暂停 + 唤出控制栏
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    indication = null,
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                ) {
                    controller.togglePlay()
                    controlsVisible = true
                },
        )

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
                        color = Color(0xFF6366F1),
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
                Text(err, color = Color(0xFFFCA5A5), fontSize = 13.sp)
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
                        icon = Icons.Default.ArrowBack,
                        onClick = onBack,
                        contentDescription = "返回",
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = title,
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
                    Spacer(modifier = Modifier.weight(1f))
                    PlayerIconButton(
                        icon = Icons.Default.ClosedCaption,
                        onClick = { danmakuOn = !danmakuOn },
                        active = danmakuOn,
                        contentDescription = "弹幕",
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    // 字幕开关。没有字幕时不出现。
                    if (subtitleCues.isNotEmpty()) {
                        PlayerIconButton(
                            icon = if (subtitleOn) Icons.Default.Subtitles else Icons.Default.SubtitlesOff,
                            onClick = { subtitleOn = !subtitleOn },
                            active = subtitleOn,
                            contentDescription = if (subtitleOn) "关闭字幕" else "显示字幕",
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    // AI 爆点分析。仅录制会话可用。
                    if (sessionDir != null) {
                        PlayerIconButton(
                            icon = Icons.Default.AutoAwesome,
                            onClick = {
                                if (highlightOpen) {
                                    highlightOpen = false
                                } else {
                                    highlightOpen = true
                                    if (highlights.isEmpty() && highlightError == null) {
                                        highlights = decodeHighlights(File(sessionDir, "highlights.json"))
                                        if (highlights.isEmpty()) runHighlightAnalysis(com.liverec.desktop.analysis.HighlightTemplate.DEFAULT)
                                    }
                                }
                            },
                            active = highlightOpen,
                            contentDescription = if (highlightOpen) "收起 AI 爆点" else "AI 爆点分析",
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                    }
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
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }

                if (isClipping) {
                    ClipMarkBar(
                        picker = clipPicker,
                        positionMillis = state.positionMillis,
                        totalMillis = state.durationMillis,
                        onSeek = { controller.seekTo(it) },
                    )
                } else {
                    PlayerSeekBar(
                        positionMillis = state.positionMillis,
                        durationMillis = state.durationMillis,
                        abRepeat = state.abRepeat,
                        bookmarks = state.bookmarks,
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
                            onClick = { controller.addBookmarkHere() },
                            active = state.bookmarks.isNotEmpty(),
                            contentDescription = "加书签",
                        )
                        DropdownMenu(
                            expanded = bookmarkMenuOpen,
                            onDismissRequest = { bookmarkMenuOpen = false },
                        ) {
                            if (state.bookmarks.isEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("还没有书签（按 B 打点）", fontSize = 12.sp) },
                                    onClick = { bookmarkMenuOpen = false },
                                )
                            } else {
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
                            hudText = "循环：${next.label}"
                        },
                        active = state.repeatMode != PlaybackRepeatMode.OFF,
                        contentDescription = "循环模式",
                    )

                    // 音量
                    PlayerIconButton(
                        icon = if (state.muted || state.volume <= 0f) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                        onClick = { controller.toggleMute() },
                        contentDescription = "静音",
                    )

                    // 切片模式
                    PlayerIconButton(
                        icon = Icons.Default.ContentCut,
                        onClick = {
                            isClipping = !isClipping
                            hudText = if (isClipping) "已开启切片标记模式" else "已退出切片模式"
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
            ClipConfirmDialog(
                label = title,
                ranges = clipPicker.ranges,
                burnDanmaku = clipBurn,
                hasDanmaku = danmaku.isNotEmpty(),
                onBurnChange = { clipBurn = it },
                burnSubtitle = clipBurnSubtitle,
                hasSubtitle = subtitleCues.isNotEmpty(),
                onBurnSubtitleChange = { clipBurnSubtitle = it },
                onRemove = { idx -> clipPicker.onRemoveAt(idx) },
                onDismiss = { clipConfirm = false },
                onStart = {
                    clipConfirm = false
                    val dir = sessionDir
                    if (dir != null) {
                        coroutineScope.launch {
                            hudText = "正在导出 ${clipPicker.ranges.size} 个切片..."
                            val targetVideo = withContext(Dispatchers.IO) {
                                RecordingStorage.bestVideoIn(dir) ?: files.firstOrNull()
                            }
                            if (targetVideo != null) {
                                var successCount = 0
                                var archivedCount = 0
                                withContext(Dispatchers.IO) {
                                    clipPicker.ranges.forEach { range ->
                                        val nextIndex = RecordingStorage.nextClipIndexIn(dir)
                                        val outputFile = RecordingStorage.clipIn(dir, nextIndex)
                                        val startSec = range.startMillis / 1000L
                                        val durSec = ((range.endMillis - range.startMillis) / 1000L).coerceAtLeast(1L)

                                        val tempSub = if (clipBurnSubtitle && subtitleCues.isNotEmpty()) {
                                            val sliced = com.liverec.desktop.translate.sliceCuesForClip(
                                                subtitleCues,
                                                range.startMillis,
                                                durSec * 1000L,
                                            )
                                            File.createTempFile("liverec-clip-sub-", ".srt").apply {
                                                writeText(com.liverec.desktop.translate.formatSrt(sliced), Charsets.UTF_8)
                                            }
                                        } else null

                                        val tempDanmaku = if (clipBurn && danmaku.isNotEmpty()) {
                                            val startMs = range.startMillis
                                            val endMs = range.endMillis
                                            val filtered = danmaku.filter { it.atMillis >= startMs && it.atMillis < endMs }
                                                .map { it.copy(atMillis = it.atMillis - startMs) }
                                            File.createTempFile("liverec-clip-danmaku-", ".ass").apply {
                                                writeText(com.liverec.desktop.danmaku.DanmakuExport.toAss(filtered, 1920, 1080), Charsets.UTF_8)
                                            }
                                        } else null

                                        val ok = FFmpegEngine.cutClip(
                                            inputFile = targetVideo,
                                            outputFile = outputFile,
                                            startSeconds = startSec,
                                            durationSeconds = durSec,
                                            burnSubtitleFile = tempSub,
                                            burnDanmakuFile = tempDanmaku,
                                            subtitleStyle = subtitleStyle,
                                        )
                                        tempSub?.delete()
                                        tempDanmaku?.delete()

                                        if (ok) {
                                            successCount++
                                            // 归档到统一导出目录，名字用**源直播时刻**（开录 + 片内偏移）。
                                            // 归档失败时切片原地不动，不影响已成功的导出
                                            if (ExportLibrary.archiveClip(
                                                    clipFile = outputFile,
                                                    sessionDir = dir,
                                                    offsetInVideoMillis = range.startMillis,
                                                    fallbackAnchorName = title,
                                                ) != null
                                            ) archivedCount++
                                        }
                                    }
                                }
                                hudText = when {
                                    successCount == 0 -> "切片导出失败，详情见日志"
                                    archivedCount == successCount -> "已导出 $successCount 个切片至「导出作品」"
                                    else -> "已导出 $successCount 个切片（$archivedCount 个已归档）"
                                }
                            } else {
                                hudText = "未找到可供截取的视频源文件"
                            }
                            delay(3500)
                            hudText = null
                        }
                    } else {
                        hudText = "当前非录播会话目录，无法导出切片"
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
                timeDisplay = timeDisplay,
                nudgeStep = nudgeStep,
                sleepTimer = sleepTimer,
                abRepeatActive = state.abRepeat.isActive,
                subtitleStyle = subtitleStyle,
                onResizeMode = { resizeMode = it },
                onRotation = { rotation = it },
                onMirror = { mirror = it },
                onZoom = { zoom = it },
                onNight = { night = it },
                onWarm = { warm = it },
                onDanmakuOn = { danmakuOn = it },
                onDanmakuOpacity = { danmakuOpacity = it },
                onDanmakuArea = { danmakuArea = it },
                onSubtitleStyleChange = {
                    MonitorHost.store.updateConfig { cfg -> cfg.withSubtitleStyle(it) }
                },
                onTimeDisplay = { timeDisplay = it },
                onNudgeStep = { nudgeStep = it },
                onSleepTimer = { sleepTimer = it },
                onClearAbRepeat = { controller.clearAbRepeat() },
                onDismiss = { settingsOpen = false },
            )
        }
    }

        // ---- AI 爆点建议 ----
        // 放在 Row 里、Box 之外：它占真实宽度，画面自动让出一块。
        if (highlightOpen) {
            HighlightPanel(
                items = highlights,
                loading = highlightLoading,
                error = highlightError,
                onAnalyze = runHighlightAnalysis,
                onPreview = {
                    controller.seekTo(it.startMillis)
                    runCatching { focusRequester.requestFocus() }
                },
                onDismiss = { highlightOpen = false },
            )
        }
    }
}
