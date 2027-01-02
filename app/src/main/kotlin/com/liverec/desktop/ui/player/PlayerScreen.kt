package com.liverec.desktop.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.isActive
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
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
import com.liverec.desktop.danmaku.DanmakuFilter
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.danmaku.GiftBannerEntry
import com.liverec.desktop.danmaku.GiftBannerLogic
import com.liverec.desktop.danmaku.GiftHighlightMarker
import com.liverec.desktop.danmaku.GiftMarkers
import com.liverec.desktop.danmaku.isScrollingDanmaku
import com.liverec.desktop.danmaku.shiftTimestampsForDensity
import com.liverec.desktop.ui.components.DanmakuDensityStrip
import com.liverec.desktop.ui.components.DockPreset
import com.liverec.desktop.ui.components.DockScope
import com.liverec.desktop.ui.components.LocalWindowChromeActions
import com.liverec.desktop.ui.components.LocalWindowDragScope
import com.liverec.desktop.ui.components.WindowCaptionButtons
import com.liverec.desktop.ui.components.WindowDragHandleArea
import com.liverec.desktop.ui.components.WindowsNativeWindowOps
import com.liverec.desktop.ui.components.dockPointerTrack
import com.sun.jna.Platform
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.danmaku.EmoteImages
import com.liverec.desktop.danmaku.SuperChatLogic
import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.PlaybackHistoryStore
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.player.AbRepeatStepResult
import com.liverec.desktop.player.DanmakuArea
import com.liverec.desktop.player.DanmakuOpacity
import com.liverec.desktop.player.MediaInfo
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.player.PLAYBACK_SPEED_PRESETS
import com.liverec.desktop.player.ManagedSkiaFrame
import com.liverec.desktop.player.PlaybackBoostSpeed
import com.liverec.desktop.player.PlaybackController
import com.liverec.desktop.player.PlaybackMarkerTarget
import com.liverec.desktop.player.PlaybackMirrorMode
import com.liverec.desktop.player.PlaybackNightFilter
import com.liverec.desktop.player.PlaybackNudgeStep
import com.liverec.desktop.player.PlaybackNudgeStepSpec
import com.liverec.desktop.player.PlaybackPhase
import com.liverec.desktop.player.PlaybackRepeatMode
import com.liverec.desktop.player.PlaybackResizeMode
import com.liverec.desktop.player.PlaybackRotation
import com.liverec.desktop.player.PlaybackSleepTimer
import com.liverec.desktop.player.PlaybackSleepTimerSpec
import com.liverec.desktop.player.PlaybackTimeDisplayMode
import com.liverec.desktop.player.PlaybackWarmFilter
import com.liverec.desktop.player.addBookmark
import com.liverec.desktop.player.checkAbRepeatLoopTarget
import com.liverec.desktop.player.jumpBookmark
import com.liverec.desktop.player.nextBookmarkLabel
import com.liverec.desktop.player.removeBookmark
import com.liverec.desktop.player.renameBookmark
import com.liverec.desktop.player.stepAbRepeat
import com.liverec.desktop.ui.guide.GuideAnchorId
import com.liverec.desktop.ui.guide.GuideDemoFixtures
import com.liverec.desktop.ui.guide.GuideDemoPlayerSession
import com.liverec.desktop.ui.guide.GuideDemoStageOverlay
import com.liverec.desktop.ui.guide.LocalGuideAnchorRegistry
import com.liverec.desktop.ui.guide.guideAnchor
import com.liverec.desktop.player.PlaybackZoomLevel
import com.liverec.desktop.player.PlayerState
import com.liverec.desktop.player.formatAbRepeatButtonLabel
import com.liverec.desktop.player.formatBookmarkChapters
import com.liverec.desktop.player.formatPlayerClock
import com.liverec.desktop.player.formatSpeedLabel
import com.liverec.desktop.editing.EditingExportController
import com.liverec.desktop.editing.ExportPhase
import com.liverec.desktop.editing.QuickClipExportRequest
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.postprocess.MediaTimelineMap
import com.liverec.desktop.postprocess.SessionMediaTimeline
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.translate.BuiltInSubtitleRuntime
import com.liverec.desktop.translate.BuiltInSubtitleState
import com.liverec.desktop.translate.BuiltInSubtitleStatus
import com.liverec.desktop.translate.SubtitleCue
import com.liverec.desktop.translate.SubtitleStorageUsage
import com.liverec.desktop.translate.SubtitleTrack
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.StatusColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.util.concurrent.atomic.AtomicLong

internal fun cancelQuickClipExports() {
    EditingExportController.cancelQuickClips()
}

internal fun shouldIgnorePlayerShortcutKey(
    settingsOpen: Boolean,
    settingsTextEditing: Boolean,
    key: Key,
): Boolean = settingsOpen && settingsTextEditing && key != Key.Escape

private data class ResolvedSessionPlatform(
    val loaded: Boolean,
    val platform: PlatformId?,
)

private data class DanmakuDerivedMeta(
    val giftBanners: List<GiftBannerEntry> = emptyList(),
    val hasSuperChat: Boolean = false,
    val hasNormalDanmaku: Boolean = false,
    val timestamps: List<Long> = emptyList(),
)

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
 * 2. **无边框全屏**：Windows 下优先走 Win32 无边框全屏（避免多屏失焦最小化），其它平台回退 `WindowState.placement`；
 * 3. **控制栏自动隐藏**：可见时占独立空间；播放时鼠标 2.5 秒不动，隐藏后归还画面空间。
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
    initialClipStartMs: Long? = null,
    initialClipEndMs: Long? = null,
    sourceAlreadyBurned: Boolean = false,
    allowSubtitleTools: Boolean = true,
    windowState: WindowState? = null,
    initialMarker: PlaybackMarkerTarget? = null,
    onBack: () -> Unit,
    onOpenSubtitleSettings: (() -> Unit)? = null,
    demoSession: GuideDemoPlayerSession? = null,
    forceDensityOpen: Boolean = false,
    forceClipBarOpen: Boolean = false,
    onFullscreenChanged: ((Boolean) -> Unit)? = null,
) {
    val isDemo = demoSession != null
    val guideActive = LocalGuideAnchorRegistry.current?.activeTourRunning == true
    val config by MonitorHost.config.collectAsState()
    val language = LocalAppLanguage.current
    val playbackSourceAlreadyBurned = remember(files, sourceAlreadyBurned, isDemo) {
        !isDemo && (sourceAlreadyBurned || files.any { RecordingStorage.isBurnedVideo(it) })
    }
    // 组合阶段禁止同步磁盘 I/O：场次元数据与 FFmpeg 路径解析全部移至 Dispatchers.IO 异步完成。
    val resolvedPlatform by produceState(
        initialValue = ResolvedSessionPlatform(loaded = sessionDir == null || isDemo, platform = demoSession?.platform),
        key1 = sessionDir,
        key2 = demoSession,
    ) {
        if (demoSession != null) {
            value = ResolvedSessionPlatform(loaded = true, platform = demoSession.platform)
        } else if (sessionDir == null) {
            value = ResolvedSessionPlatform(loaded = true, platform = null)
        } else {
            value = ResolvedSessionPlatform(loaded = false, platform = null)
            val platform = withContext(Dispatchers.IO) {
                runCatching { SessionMetaStore.read(sessionDir)?.platform }.getOrNull()
            }
            value = ResolvedSessionPlatform(loaded = true, platform = platform)
        }
    }
    val sessionPlatform = resolvedPlatform.platform

    val resolvedFfmpegPath by produceState<String?>(
        initialValue = null,
        key1 = config.ffmpegPath,
        key2 = isDemo,
    ) {
        if (isDemo) {
            value = null
        } else {
            value = withContext(Dispatchers.IO) {
                FFmpegEngine.resolveFfmpegPath(config.ffmpegPath)
            }
        }
    }

    val controller = remember(resolvedFfmpegPath, files, sessionDir, startAtMillis, initialMarker, isDemo) {
        if (isDemo) null
        else resolvedFfmpegPath?.let { path -> PlaybackController(path, files, sessionDir = sessionDir) }
    }
    // 纯内存示例播放状态与独立走表时钟（零 FFmpeg、零磁盘与配置副作用）
    val demoStateFlow = remember(demoSession) {
        MutableStateFlow(
            demoSession?.let { ds ->
                PlayerState(
                    phase = PlaybackPhase.PLAYING,
                    positionMillis = ds.initialPositionMillis,
                    durationMillis = ds.durationMillis,
                    media = ds.media,
                    bookmarks = ds.bookmarks,
                    segmentCount = 1,
                    canSeek = true,
                )
            } ?: PlayerState(phase = PlaybackPhase.PREPARING),
        )
    }
    val demoPositionFlow = remember(demoSession, startAtMillis) {
        MutableStateFlow(demoSession?.initialPositionMillis ?: startAtMillis.coerceAtLeast(0L))
    }
    val demoFrameBitmap = remember(demoSession) {
        if (demoSession != null) GuideDemoFixtures.demoBackdropBitmap() else null
    }
    LaunchedEffect(demoSession) {
        val ds = demoSession ?: return@LaunchedEffect
        while (true) {
            delay(50L)
            val s = demoStateFlow.value
            if (!s.isPlaying) continue
            val dur = ds.durationMillis.coerceAtLeast(1L)
            val stepMs = (50f * s.speed).toLong().coerceAtLeast(1L)
            var next = demoPositionFlow.value + stepMs
            val loopTarget = checkAbRepeatLoopTarget(next, s.abRepeat)
            next = when {
                loopTarget != null -> loopTarget
                next >= dur -> 0L
                else -> next
            }
            demoPositionFlow.value = next
        }
    }
    // 页面根部仅订阅去除高频 positionMillis 的低频控制状态，常规播放期间根部零重组；
    // 实时进度由 positionMillisFlow 下沉至进度条/时间码/弹幕/波形图/字幕/SC/礼物横幅叶子组件。
    val lowFreqStateFlow = remember(controller, demoStateFlow, isDemo) {
        val src = if (isDemo) demoStateFlow else controller?.state
        src?.map { it.copy(positionMillis = 0L) }?.distinctUntilChanged()
    }
    val state = if (isDemo) {
        lowFreqStateFlow!!.collectAsState(initial = demoStateFlow.value.copy(positionMillis = 0L)).value
    } else if (lowFreqStateFlow != null && controller != null) {
        val initialState = controller.state.value.let { current ->
            if (current.phase == PlaybackPhase.IDLE) {
                current.copy(phase = PlaybackPhase.PREPARING, positionMillis = 0L)
            } else {
                current.copy(positionMillis = 0L)
            }
        }
        lowFreqStateFlow.collectAsState(initial = initialState).value
    } else {
        PlayerState(phase = PlaybackPhase.PREPARING)
    }
    val fallbackFrameFlow = remember { MutableStateFlow<ManagedSkiaFrame?>(null) }
    val positionMillisFlow = if (isDemo) demoPositionFlow else (controller?.positionMillisFlow ?: demoPositionFlow)
    val frameFlow = if (isDemo) fallbackFrameFlow else (controller?.frame ?: fallbackFrameFlow)
    val vsyncMediaState = rememberPlayerVsyncMediaState(frameFlow, positionMillisFlow)

    // ---- 本地播放偏好（不落盘，一次会话内有效）----
    var mirror by remember { mutableStateOf(PlaybackMirrorMode.NORMAL) }
    var rotation by remember { mutableStateOf(PlaybackRotation.ROTATION_0) }
    var zoom by remember { mutableStateOf(PlaybackZoomLevel.ZOOM_100) }
    var night by remember { mutableStateOf(PlaybackNightFilter.OFF) }
    var warm by remember { mutableStateOf(PlaybackWarmFilter.OFF) }
    var resizeMode by remember { mutableStateOf(PlaybackResizeMode.FIT) }
    var danmakuOn by remember(sessionDir, playbackSourceAlreadyBurned, isDemo) {
        mutableStateOf(if (isDemo) true else config.autoLoadDanmaku && !playbackSourceAlreadyBurned)
    }
    var giftBannersOn by remember(sessionDir, playbackSourceAlreadyBurned, isDemo) {
        mutableStateOf(if (isDemo) true else config.autoLoadDanmaku && !playbackSourceAlreadyBurned)
    }
    var superChatOn by remember(sessionDir, playbackSourceAlreadyBurned, isDemo) {
        mutableStateOf(if (isDemo) true else config.autoLoadDanmaku && !playbackSourceAlreadyBurned)
    }
    var demoDanmakuStyle by remember(demoSession) {
        mutableStateOf(DanmakuStyleConfig(showNormal = true, showSuperChat = true).sanitized())
    }
    var demoDanmakuFilter by remember(demoSession) {
        mutableStateOf(DanmakuFilterConfig(collapseDuplicates = false).sanitized())
    }
    var demoSubtitleEnabled by remember(demoSession) { mutableStateOf(true) }
    var demoSubtitleStyle by remember(demoSession) { mutableStateOf(config.subtitleStyle.sanitized()) }
    val effectiveSubtitleEnabled = if (isDemo) demoSubtitleEnabled else config.subtitleEnabled
    val effectiveSubtitleStyle = if (isDemo) demoSubtitleStyle else config.subtitleStyle
    val danmakuStyle = remember(config.danmakuStyle, demoDanmakuStyle, isDemo) {
        (if (isDemo) demoDanmakuStyle else config.danmakuStyle).sanitized()
    }
    val danmakuFilter = remember(config.danmakuFilter, demoDanmakuFilter, isDemo) {
        (if (isDemo) demoDanmakuFilter else config.danmakuFilter).sanitized()
    }
    val updateDanmakuStyle: (DanmakuStyleConfig) -> Unit = { next ->
        val clean = next.sanitized()
        if (isDemo) {
            demoDanmakuStyle = clean
        } else {
            MonitorHost.store.updateConfig { it.copy(danmakuStyle = clean) }
        }
    }
    val updateDanmakuFilter: (DanmakuFilterConfig) -> Unit = { next ->
        val clean = next.sanitized()
        if (isDemo) {
            demoDanmakuFilter = clean
        } else {
            MonitorHost.store.updateConfig {
                it.copy(
                    danmakuFilter = clean,
                    filterDuplicateDanmaku = clean.collapseDuplicates,
                )
            }
        }
    }
    val updateSubtitleEnabled: (Boolean) -> Unit = { enabled ->
        if (isDemo) {
            demoSubtitleEnabled = enabled
        } else {
            MonitorHost.store.updateConfig { it.copy(subtitleEnabled = enabled) }
        }
    }
    val updateSubtitleStyle: (SubtitleStyleConfig) -> Unit = { next ->
        val clean = next.sanitized()
        if (isDemo) {
            demoSubtitleStyle = clean
        } else {
            MonitorHost.store.updateConfig { it.copy(subtitleStyle = clean) }
        }
    }
    val actionTogglePlay: () -> Unit = {
        if (isDemo) {
            val s = demoStateFlow.value
            demoStateFlow.value = s.copy(phase = if (s.isPlaying) PlaybackPhase.PAUSED else PlaybackPhase.PLAYING)
        } else {
            controller?.togglePlay()
        }
    }
    val actionPause: () -> Unit = {
        if (isDemo) {
            demoStateFlow.value = demoStateFlow.value.copy(phase = PlaybackPhase.PAUSED)
        } else {
            controller?.pause()
        }
    }
    val actionSeekTo: (Long) -> Unit = { targetMs ->
        if (isDemo) {
            val dur = demoStateFlow.value.durationMillis
            demoPositionFlow.value = if (dur > 0L) targetMs.coerceIn(0L, dur) else targetMs.coerceAtLeast(0L)
        } else {
            controller?.seekTo(targetMs)
        }
    }
    val actionNudge: (Long) -> Unit = { deltaMs ->
        if (isDemo) {
            actionSeekTo(demoPositionFlow.value + deltaMs)
        } else {
            controller?.nudge(deltaMs)
        }
    }
    val actionStepFrame: (Boolean) -> Unit = { forward ->
        if (isDemo) {
            demoStateFlow.value = demoStateFlow.value.copy(phase = PlaybackPhase.PAUSED)
            actionSeekTo(demoPositionFlow.value + if (forward) 40L else -40L)
        } else {
            controller?.stepFrame(forward)
        }
    }
    val actionSetSpeed: (Float) -> Unit = { rate ->
        if (isDemo) {
            demoStateFlow.value = demoStateFlow.value.copy(speed = rate.coerceIn(0.5f, 4f))
        } else {
            controller?.setSpeed(rate)
        }
    }
    val actionMarkAbRepeat: () -> Unit = {
        if (isDemo) {
            val s = demoStateFlow.value
            when (val res = stepAbRepeat(demoPositionFlow.value, s.durationMillis, s.abRepeat)) {
                is AbRepeatStepResult.StateChanged -> {
                    demoStateFlow.value = s.copy(abRepeat = res.newState, hud = res.hudMessage)
                }
                is AbRepeatStepResult.Rejected -> {
                    demoStateFlow.value = s.copy(hud = res.reason)
                }
            }
        } else {
            controller?.markAbRepeatStep()
        }
    }
    val actionAddBookmark: () -> Unit = {
        if (isDemo) {
            val s = demoStateFlow.value
            val pos = demoPositionFlow.value
            val label = nextBookmarkLabel(s.bookmarks)
            val updated = addBookmark(s.bookmarks, pos, label)
            val msg = if (updated !== s.bookmarks) "已添加书签：$label" else "该位置附近已有书签"
            demoStateFlow.value = s.copy(bookmarks = updated, hud = msg)
        } else {
            controller?.addBookmarkHere()
        }
    }
    val actionJumpBookmark: (Boolean) -> Unit = { forward ->
        if (isDemo) {
            val target = jumpBookmark(demoStateFlow.value.bookmarks, demoPositionFlow.value, forward)
            if (target != null) actionSeekTo(target)
        } else {
            controller?.jumpToBookmark(forward)
        }
    }
    val actionRenameBookmark: (String, String) -> Unit = { id, newLabel ->
        if (isDemo) {
            val s = demoStateFlow.value
            demoStateFlow.value = s.copy(bookmarks = renameBookmark(s.bookmarks, id, newLabel))
        } else {
            controller?.renameBookmark(id, newLabel)
        }
    }
    val actionRemoveBookmark: (String) -> Unit = { id ->
        if (isDemo) {
            val s = demoStateFlow.value
            demoStateFlow.value = s.copy(bookmarks = removeBookmark(s.bookmarks, id))
        } else {
            controller?.removeBookmarkAt(id)
        }
    }
    val actionSetRepeatMode: (PlaybackRepeatMode) -> Unit = { mode ->
        if (isDemo) {
            demoStateFlow.value = demoStateFlow.value.copy(repeatMode = mode)
        } else {
            controller?.setRepeatMode(mode)
        }
    }
    val actionToggleMute: () -> Unit = {
        if (isDemo) {
            val s = demoStateFlow.value
            demoStateFlow.value = s.copy(muted = !s.muted)
        } else {
            controller?.toggleMute()
        }
    }
    val actionSetVolume: (Float) -> Unit = { volume ->
        if (isDemo) {
            demoStateFlow.value = demoStateFlow.value.copy(volume = volume.coerceIn(0f, 1f), muted = volume <= 0f)
        } else {
            controller?.setVolume(volume)
        }
    }
    val actionConsumeHud: () -> Unit = {
        if (isDemo) {
            demoStateFlow.value = demoStateFlow.value.copy(hud = null)
        } else {
            controller?.consumeHud()
        }
    }
    val liveDanmakuEnabled = danmakuOn && !playbackSourceAlreadyBurned
    val liveGiftBannersEnabled = liveDanmakuEnabled && giftBannersOn
    val liveSuperChatEnabled = liveDanmakuEnabled && superChatOn && danmakuStyle.showSuperChat
    var timeDisplay by remember { mutableStateOf(PlaybackTimeDisplayMode.TOTAL) }
    var nudgeStepSpec by remember { mutableStateOf(PlaybackNudgeStepSpec.DEFAULT) }
    var sleepTimerSpec by remember { mutableStateOf(PlaybackSleepTimerSpec.OFF) }
    var sleepTimerNonce by remember { mutableStateOf(0) }
    var boostSpeed by remember { mutableStateOf(PlaybackBoostSpeed.BOOST_2X) }
    var boostActive by remember { mutableStateOf(false) }
    var preBoostSpeed by remember { mutableStateOf(1.0f) }
    var highlightsOpen by remember { mutableStateOf(false) }
    var subtitleOpen by remember { mutableStateOf(false) }
    var mediaInfoOpen by remember { mutableStateOf(false) }
    var subtitleAdjusting by remember { mutableStateOf(false) }
    var draftSubtitleStyle by remember { mutableStateOf<SubtitleStyleConfig?>(null) }
    var chatAdjusting by remember { mutableStateOf(false) }
    var superChatAdjusting by remember { mutableStateOf(false) }
    var draftDanmakuStyle by remember { mutableStateOf<DanmakuStyleConfig?>(null) }
    val latestChatAdjusting by rememberUpdatedState(chatAdjusting)
    val latestSuperChatAdjusting by rememberUpdatedState(superChatAdjusting)
    val latestDraftDanmakuStyle by rememberUpdatedState(draftDanmakuStyle)
    val activeDanmakuStyle = if (chatAdjusting || superChatAdjusting) {
        (draftDanmakuStyle ?: danmakuStyle).sanitized()
    } else danmakuStyle
    var subtitleRevision by remember { mutableStateOf(0) }
    var reloadNonce by remember(controller) { mutableStateOf(0) }
    var subtitleCues by remember(files, sessionDir, demoSession) {
        mutableStateOf(demoSession?.subtitles.orEmpty())
    }
    val subtitleJobs by com.liverec.desktop.translate.SubtitleService.jobs.collectAsState()
    val subtitleCompletion = subtitleJobs.filterValues { !it.busy }
    LaunchedEffect(controller, files, sessionDir, subtitleRevision, subtitleCompletion, resolvedFfmpegPath, reloadNonce, demoSession) {
        if (demoSession != null) {
            subtitleCues = demoSession.subtitles
            return@LaunchedEffect
        }
        val ffmpeg = resolvedFfmpegPath ?: return@LaunchedEffect
        val activeController = if (sessionDir != null) controller ?: return@LaunchedEffect else null
        subtitleCues = try {
            if (activeController == null) {
                MediaProbe.runCancellableProbe {
                    com.liverec.desktop.translate.loadStandalonePlaylistCues(files, ffmpeg)
                }
            } else {
                // 等待播放器完成首轮探测后再加载场次字幕，直接命中 MediaProbe 缓存、避免并发重复拉起 ffprobe。
                val playback = activeController.state.first { it.segmentCount > 0 || it.phase == PlaybackPhase.FAILED }
                if (playback.segmentCount == 0) {
                    emptyList()
                } else {
                    MediaProbe.runCancellableProbe {
                        com.liverec.desktop.translate.loadPlaylistCues(activeController.files.ifEmpty { files }, ffmpeg)
                    }
                }
            }
        }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { AppLog.w("PlayerScreen", "字幕读取失败：${e.message}"); emptyList() }
    }
    var settingsOpen by remember { mutableStateOf(false) }
    var settingsTextEditing by remember { mutableStateOf(false) }
    var settingsInitialTab by remember { mutableStateOf(PlayerSettingsTab.DANMAKU) }
    LaunchedEffect(settingsOpen) {
        if (!settingsOpen) settingsTextEditing = false
    }
    fun finishChatAdjust(commit: Boolean = true) {
        if (!chatAdjusting) return
        val pending = draftDanmakuStyle
        chatAdjusting = false
        draftDanmakuStyle = null
        if (commit && pending != null) {
            updateDanmakuStyle(pending)
        }
    }
    fun finishSuperChatAdjust(commit: Boolean = true) {
        if (!superChatAdjusting) return
        val pending = draftDanmakuStyle
        superChatAdjusting = false
        draftDanmakuStyle = null
        if (commit && pending != null) {
            updateDanmakuStyle(pending)
        }
    }
    fun startChatAdjust() {
        if (playbackSourceAlreadyBurned) return
        finishSuperChatAdjust(commit = true)
        if (subtitleAdjusting) {
            val pending = draftSubtitleStyle
            if (pending != null && pending.sanitized() != effectiveSubtitleStyle.sanitized()) {
                updateSubtitleStyle(pending)
            }
            draftSubtitleStyle = null
            subtitleAdjusting = false
        }
        if (settingsOpen) {
            settingsInitialTab = PlayerSettingsTab.DANMAKU
        }
        danmakuOn = true
        val initial = if (danmakuStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM) {
            danmakuStyle
        } else {
            danmakuStyle.copy(displayMode = DanmakuDisplayMode.CHAT_STREAM)
        }
        draftDanmakuStyle = initial
        chatAdjusting = true
    }
    fun startSuperChatAdjust() {
        if (playbackSourceAlreadyBurned) return
        finishChatAdjust(commit = true)
        if (subtitleAdjusting) {
            val pending = draftSubtitleStyle
            if (pending != null && pending.sanitized() != effectiveSubtitleStyle.sanitized()) {
                updateSubtitleStyle(pending)
            }
            draftSubtitleStyle = null
            subtitleAdjusting = false
        }
        if (settingsOpen) {
            settingsInitialTab = PlayerSettingsTab.DANMAKU
        }
        danmakuOn = true
        superChatOn = true
        val initial = if (danmakuStyle.showSuperChat) {
            danmakuStyle
        } else {
            danmakuStyle.copy(showSuperChat = true)
        }
        draftDanmakuStyle = initial
        superChatAdjusting = true
    }
    var speedMenuOpen by remember { mutableStateOf(false) }
    var bookmarkMenuOpen by remember { mutableStateOf(false) }
    var giftHighlightsMenuOpen by remember { mutableStateOf(false) }
    // 弹幕密度条展开状态。
    var densityOpen by remember(forceDensityOpen) { mutableStateOf(forceDensityOpen) }
    LaunchedEffect(forceDensityOpen) {
        if (forceDensityOpen) densityOpen = true
    }

    var fullscreen by remember { mutableStateOf(false) }
    var preFullscreenPlacement by remember { mutableStateOf(windowState?.placement ?: WindowPlacement.Floating) }
    var borderlessFullscreenSnapshot by remember {
        mutableStateOf<WindowsNativeWindowOps.BorderlessFullscreenSnapshot?>(null)
    }
    val hostWindow = LocalWindowDragScope.current?.window
    val latestOnFullscreenChanged by rememberUpdatedState(onFullscreenChanged)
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
    var isClipping by remember(initialClipping, forceClipBarOpen) { mutableStateOf(initialClipping || forceClipBarOpen) }
    LaunchedEffect(forceClipBarOpen) {
        if (forceClipBarOpen) isClipping = true
    }
    var clipConfirm by remember { mutableStateOf(false) }
    var clipBurn by remember { mutableStateOf(false) }
    var clipBurnSuperChat by remember { mutableStateOf(false) }
    var clipBurnGiftBanners by remember { mutableStateOf(false) }
    var clipBurnGiftTouched by remember(sessionDir) { mutableStateOf(false) }
    var clipBurnSubtitles by remember { mutableStateOf(false) }
    var clipAutoRecognizeSubtitles by remember { mutableStateOf(false) }
    var reopenClipConfirmAfterStyle by remember { mutableStateOf(false) }
    var activeQuickClipJobId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(allowSubtitleTools) {
        if (!allowSubtitleTools) {
            subtitleOpen = false
            subtitleAdjusting = false
            draftSubtitleStyle = null
            clipAutoRecognizeSubtitles = false
            reopenClipConfirmAfterStyle = false
            if (settingsInitialTab == PlayerSettingsTab.SUBTITLE) {
                settingsInitialTab = PlayerSettingsTab.DANMAKU
            }
        }
    }
    fun commitPendingSubtitleDraft(showToast: Boolean = false) {
        val pending = draftSubtitleStyle
        val saved = (pending ?: effectiveSubtitleStyle).sanitized()
        if (pending != null && saved != effectiveSubtitleStyle.sanitized()) {
            updateSubtitleStyle(saved)
        }
        draftSubtitleStyle = null
        if (showToast) showHud(I18nCatalog.tr(language, "字幕样式与位置已保存"), false)
    }
    fun openSidebarTab(tab: PlayerSettingsTab) {
        val resolvedTab = if (tab == PlayerSettingsTab.SUBTITLE && !allowSubtitleTools) {
            PlayerSettingsTab.DANMAKU
        } else {
            tab
        }
        highlightsOpen = false
        if (resolvedTab == PlayerSettingsTab.SUBTITLE) {
            finishChatAdjust(commit = true)
            finishSuperChatAdjust(commit = true)
            draftSubtitleStyle = draftSubtitleStyle ?: effectiveSubtitleStyle
            subtitleAdjusting = true
        } else if (subtitleAdjusting) {
            commitPendingSubtitleDraft(showToast = false)
            subtitleAdjusting = false
        }
        settingsInitialTab = resolvedTab
        settingsOpen = true
    }
    fun closeSidebar(saveSubtitleDraft: Boolean = true) {
        settingsTextEditing = false
        settingsOpen = false
        if (subtitleAdjusting) {
            if (saveSubtitleDraft) {
                commitPendingSubtitleDraft(showToast = false)
            } else {
                draftSubtitleStyle = null
            }
            subtitleAdjusting = false
        }
        if (reopenClipConfirmAfterStyle) {
            reopenClipConfirmAfterStyle = false
            clipConfirm = true
        }
    }
    val subtitleEngineState by produceState(
        initialValue = BuiltInSubtitleState(
            status = if (config.subtitleModuleEnabled) BuiltInSubtitleStatus.RUNTIME_MISSING else BuiltInSubtitleStatus.DISABLED,
            engineMode = config.subtitleEngineMode,
            message = I18nCatalog.tr(language, "检测内置字幕引擎中…"),
            storage = SubtitleStorageUsage(BuiltInSubtitleRuntime.root(), 0L, 0L, 0L, emptyList(), emptyList()),
        ),
        key1 = config,
        key2 = allowSubtitleTools && subtitleOpen && !isDemo,
        key3 = allowSubtitleTools && (isClipping || clipConfirm) && !isDemo,
    ) {
        if (!isDemo && allowSubtitleTools && (isClipping || clipConfirm || subtitleOpen)) {
            value = withContext(Dispatchers.IO) { BuiltInSubtitleRuntime.inspect(config) }
        }
    }
    val exportJobs by EditingExportController.jobs.collectAsState()
    val activeQuickClipJob = remember(exportJobs, activeQuickClipJobId) {
        activeQuickClipJobId?.let { targetId -> exportJobs.firstOrNull { it.id == targetId } }
    }
    LaunchedEffect(activeQuickClipJob?.id, activeQuickClipJob?.phase) {
        val job = activeQuickClipJob ?: return@LaunchedEffect
        if (job.phase != ExportPhase.RUNNING) {
            val doneMsg = job.message?.takeIf { it.isNotBlank() } ?: when (job.phase) {
                ExportPhase.COMPLETED -> I18nCatalog.tr(language, "切片已导出至「导出作品」")
                ExportPhase.CANCELLED -> I18nCatalog.tr(language, "已取消切片导出")
                else -> I18nCatalog.tr(language, "切片导出失败")
            }
            showHud(doneMsg, false)
            activeQuickClipJobId = null
        }
    }
    var initialClipConsumed by remember(controller, initialClipStartMs, initialClipEndMs) { mutableStateOf(false) }

    val clipPickerKey = remember(sessionDir, files) {
        val dirKey = sessionDir?.let { d ->
            runCatching { d.toPath().toAbsolutePath().normalize().toString() }.getOrElse { d.absolutePath }
        }.orEmpty()
        val filesKey = files.joinToString(";") { f ->
            runCatching { f.toPath().toAbsolutePath().normalize().toString() }.getOrElse { f.absolutePath }
        }
        "$dirKey|$filesKey"
    }
    val clipPicker = rememberClipPicker(
        key = clipPickerKey,
        onDone = { if (!(allowSubtitleTools && subtitleAdjusting)) clipConfirm = true },
    )

    // ---- 弹幕 ----
    var loadedDanmaku by remember(controller, demoSession) { mutableStateOf(demoSession?.danmaku.orEmpty()) }
    val rawDanmaku = loadedDanmaku
    var danmaku by remember(controller, demoSession) { mutableStateOf(demoSession?.danmaku.orEmpty()) }
    LaunchedEffect(controller, demoSession, rawDanmaku, danmakuFilter) {
        danmaku = if (rawDanmaku.isEmpty()) {
            emptyList()
        } else {
            withContext(Dispatchers.Default) { DanmakuFilter.apply(rawDanmaku, danmakuFilter) }
        }
    }
    var emoteBitmaps by remember(controller) { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    var giftIconBitmaps by remember(controller) { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    var chatAvatarBitmaps by remember(controller) { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    LaunchedEffect(controller, demoSession, sessionDir, resolvedPlatform, resolvedFfmpegPath, reloadNonce) {
        if (demoSession != null) {
            loadedDanmaku = demoSession.danmaku
            danmakuOn = true
            giftBannersOn = true
            superChatOn = true
            return@LaunchedEffect
        }
        val dir = sessionDir
        if (dir == null) {
            danmakuOn = false
            giftBannersOn = false
            superChatOn = false
            return@LaunchedEffect
        }
        val activeController = controller ?: return@LaunchedEffect
        val ffmpeg = resolvedFfmpegPath ?: return@LaunchedEffect
        if (!resolvedPlatform.loaded) return@LaunchedEffect
        var openFailed = false
        val loaded = try {
            withContext(Dispatchers.IO) {
                val source = if (DanmakuStore.hasDanmaku(dir)) DanmakuStore.read(dir) else emptyList()
                if (source.isEmpty()) return@withContext source

                // 与 QuickClip 一样使用播放器探测后实际接受的文件顺序。
                val playback = activeController.state.first { it.segmentCount > 0 || it.phase == PlaybackPhase.FAILED }
                if (playback.segmentCount == 0) {
                    openFailed = true
                    return@withContext emptyList()
                }
                val playable = activeController.files
                val mergedTimeline = playable.singleOrNull()?.let(SessionMediaTimeline::read)
                if (mergedTimeline != null) return@withContext mergedTimeline.mapDanmakuToMedia(source)

                val meta = SessionMetaStore.read(dir) ?: return@withContext source
                remapSegmentDanmakuForPlayback(source, playable, meta) { file ->
                    MediaProbe.probeCancellable(file, ffmpeg).durationMillis
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("PlayerScreen", "读弹幕失败：${e.message}")
            emptyList()
        }
        loadedDanmaku = loaded
        if (loaded.isEmpty() && !openFailed) {
            danmakuOn = false
            giftBannersOn = false
            superChatOn = false
        }

        launch {
            if (loaded.any { it.emotes.isNotEmpty() }) {
                try {
                    EmoteImages.preloadProgressive(loaded) { snapshot -> emoteBitmaps = snapshot }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.w("PlayerScreen", "加载弹幕表情失败：${e.message}")
                }
            }
        }
        launch {
            try {
                EmoteImages.preloadProgressiveUrls(
                    GiftBannerLogic.iconUrlsOf(loaded, sessionPlatform),
                ) { snapshot -> giftIconBitmaps = snapshot }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("PlayerScreen", "加载礼物图标失败：${e.message}")
            }
        }
    }

    val needChatAvatars = !isDemo && danmakuOn &&
        activeDanmakuStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM &&
        activeDanmakuStyle.chatShowAvatar
    LaunchedEffect(controller, loadedDanmaku, sessionPlatform, needChatAvatars, isDemo) {
        if (isDemo || !needChatAvatars || loadedDanmaku.isEmpty()) return@LaunchedEffect
        try {
            EmoteImages.preloadProgressiveChatAvatarsForItems(
                items = loadedDanmaku,
                sessionPlatform = sessionPlatform,
            ) { snapshot ->
                chatAvatarBitmaps = snapshot
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("PlayerScreen", "加载聊天流头像失败：${e.message}")
        }
    }

    // 在 Dispatchers.Default 异步一次性计算礼物横幅、弹幕时间戳与特征标志，供叠层与切片确认复用，彻底消除 UI 线程重复全量扫描。
    val danmakuMeta by produceState(
        initialValue = DanmakuDerivedMeta(),
        key1 = danmaku,
        key2 = sessionPlatform,
    ) {
        value = if (danmaku.isEmpty()) {
            DanmakuDerivedMeta()
        } else {
            withContext(Dispatchers.Default) {
                val banners = GiftBannerLogic.buildBanners(danmaku, sessionPlatform)
                var hasSc = false
                var hasNormal = false
                val ts = ArrayList<Long>(danmaku.size)
                for (item in danmaku) {
                    ts.add(item.atMillis)
                    if (!hasSc && item.kind == DanmakuKind.SUPER_CHAT) hasSc = true
                    if (!hasNormal && item.isScrollingDanmaku(sessionPlatform)) hasNormal = true
                }
                DanmakuDerivedMeta(
                    giftBanners = banners,
                    hasSuperChat = hasSc,
                    hasNormalDanmaku = hasNormal,
                    timestamps = ts,
                )
            }
        }
    }
    val giftBanners = danmakuMeta.giftBanners
    val hasGiftBanners = giftBanners.isNotEmpty()
    val hasSuperChat = danmakuMeta.hasSuperChat
    val hasNormalDanmaku = danmakuMeta.hasNormalDanmaku

    val rawGiftMarkers by produceState(
        initialValue = emptyList<GiftHighlightMarker>(),
        key1 = danmaku,
        key2 = state.durationMillis,
        key3 = sessionPlatform,
    ) {
        value = if (danmaku.isEmpty() || state.durationMillis <= 0L) {
            emptyList()
        } else {
            withContext(Dispatchers.Default) {
                GiftMarkers.extractMarkers(danmaku, state.durationMillis, sessionPlatform)
            }
        }
    }
    val danmakuOffsetMs = danmakuStyle.offsetMillis
    val danmakuTimestamps = remember(danmakuMeta.timestamps, state.durationMillis, danmakuOffsetMs) {
        shiftTimestampsForDensity(danmakuMeta.timestamps, state.durationMillis, danmakuOffsetMs)
    }
    val giftMarkers = remember(rawGiftMarkers, state.durationMillis, danmakuOffsetMs) {
        GiftMarkers.shiftMarkers(rawGiftMarkers, state.durationMillis, danmakuOffsetMs)
    }
    LaunchedEffect(hasGiftBanners, clipBurnGiftTouched, playbackSourceAlreadyBurned) {
        if (playbackSourceAlreadyBurned) {
            clipBurn = false
            clipBurnSuperChat = false
            clipBurnGiftBanners = false
        } else if (!clipBurnGiftTouched) {
            clipBurnGiftBanners = hasGiftBanners
        }
    }

    val seekTo: (Long) -> Unit = actionSeekTo
    val triggerPresetGiftClip: (Long, Long, Long) -> Unit = { startMs, endMs, focusMs ->
        val duration = state.durationMillis
        if (duration > 0L) {
            val (start, end) = GiftMarkers.clampClipRange(
                centerStartMs = startMs,
                centerEndMs = endMs,
                durationMillis = duration,
                preRollMs = 0L,
                postRollMs = 0L,
            )
            if (end > start) {
                actionPause()
                seekTo(focusMs.coerceIn(0L, duration))
                clipPicker.onInjectRange(com.liverec.desktop.editing.ClipRange(start, end))
                clipBurnGiftBanners = !playbackSourceAlreadyBurned
                clipBurnGiftTouched = true
                clipConfirm = true
                controlsVisible = true
            }
        }
    }
    LaunchedEffect(controller, initialClipStartMs, initialClipEndMs, state.durationMillis) {
        val start = initialClipStartMs ?: return@LaunchedEffect
        val end = initialClipEndMs ?: return@LaunchedEffect
        if (!initialClipConsumed && state.durationMillis > 0L) {
            initialClipConsumed = true
            val focusMs = if (startAtMillis in start..end) startAtMillis else start + (end - start) / 2L
            triggerPresetGiftClip(start, end, focusMs)
        }
    }

    val applyFullscreen: (Boolean) -> Unit = { next ->
        if (next != fullscreen) {
            if (next) {
                val snapshot = if (hostWindow != null && Platform.isWindows()) {
                    WindowsNativeWindowOps.enterBorderlessFullscreen(hostWindow)
                } else {
                    null
                }
                if (snapshot != null) {
                    borderlessFullscreenSnapshot = snapshot
                } else {
                    windowState?.let {
                        if (it.placement != WindowPlacement.Fullscreen) {
                            preFullscreenPlacement = it.placement
                        }
                        it.placement = WindowPlacement.Fullscreen
                    }
                }
            } else {
                val snapshot = borderlessFullscreenSnapshot
                if (snapshot != null) {
                    if (hostWindow != null) {
                        WindowsNativeWindowOps.exitBorderlessFullscreen(hostWindow, snapshot)
                    }
                    borderlessFullscreenSnapshot = null
                }
                windowState?.let {
                    if (it.placement == WindowPlacement.Fullscreen) {
                        it.placement = preFullscreenPlacement
                    }
                }
            }
            fullscreen = next
            latestOnFullscreenChanged?.invoke(next)
        }
    }
    val latestSubtitleAdjusting by rememberUpdatedState(subtitleAdjusting)
    val latestDraftSubtitleStyle by rememberUpdatedState(draftSubtitleStyle)
    val exitPlayer: () -> Unit = {
        finishChatAdjust(commit = true)
        finishSuperChatAdjust(commit = true)
        if (subtitleAdjusting) {
            commitPendingSubtitleDraft(showToast = false)
            subtitleAdjusting = false
        }
        if (fullscreen) applyFullscreen(false)
        onBack()
    }

    // ---- 打开 / 关闭 ----
    DisposableEffect(Unit) {
        onDispose {
            if (latestChatAdjusting || latestSuperChatAdjusting) {
                latestDraftDanmakuStyle?.let { updateDanmakuStyle(it) }
            }
            if (latestSubtitleAdjusting && !isDemo) {
                latestDraftSubtitleStyle?.let { pending ->
                    val saved = pending.sanitized()
                    if (saved != MonitorHost.store.config.value.subtitleStyle.sanitized()) {
                        MonitorHost.store.updateConfig { it.copy(subtitleStyle = saved) }
                    }
                }
            }
            if (fullscreen || borderlessFullscreenSnapshot != null) {
                val snapshot = borderlessFullscreenSnapshot
                if (snapshot != null) {
                    if (hostWindow != null) {
                        WindowsNativeWindowOps.exitBorderlessFullscreen(hostWindow, snapshot)
                    }
                    borderlessFullscreenSnapshot = null
                }
                windowState?.let {
                    if (it.placement == WindowPlacement.Fullscreen) {
                        it.placement = preFullscreenPlacement
                    }
                }
                fullscreen = false
                latestOnFullscreenChanged?.invoke(false)
            }
        }
    }
    DisposableEffect(controller) {
        val activeController = controller
        activeController?.open(startAtMillis, initialMarker)
        onDispose {
            if (activeController != null) {
                val pos = activeController.positionMillisFlow.value
                val dur = activeController.state.value.durationMillis
                if (sessionDir != null && pos > 5_000L) {
                    PlaybackHistoryStore.record(sessionDir, pos, dur)
                }
                activeController.closeAsync()
            }
        }
    }

    // ---- 播放进度定期落盘（每 5 秒一次，直接收集高频进度流，不依赖 Compose 快照）----
    LaunchedEffect(sessionDir, controller) {
        val dir = sessionDir ?: return@LaunchedEffect
        val activeController = controller ?: return@LaunchedEffect
        var last = 0L
        activeController.positionMillisFlow.collect { pos ->
            val now = System.currentTimeMillis()
            val dur = activeController.state.value.durationMillis
            if (now - last >= 5_000L && dur > 0L && pos > 0L) {
                last = now
                withContext(Dispatchers.IO) {
                    PlaybackHistoryStore.record(dir, pos, dur)
                }
            }
        }
    }

    // ---- 睡眠定时 ----
    LaunchedEffect(sleepTimerSpec, sleepTimerNonce, controller) {
        val activeController = controller ?: return@LaunchedEffect
        when {
            !sleepTimerSpec.isActive -> Unit
            sleepTimerSpec.isEndOfSegment -> {
                var baselineSeg: Int? = null
                activeController.state.first { s ->
                    if (baselineSeg == null) {
                        if (s.isPlaying || s.phase == PlaybackPhase.PAUSED) {
                            baselineSeg = s.segmentIndex
                        }
                        false
                    } else {
                        s.segmentIndex != baselineSeg || s.phase == PlaybackPhase.ENDED
                    }
                }
                activeController.pause()
                sleepTimerSpec = PlaybackSleepTimerSpec.OFF
                showHud(I18nCatalog.tr(language, "本段播完，睡眠定时已暂停"), false)
            }
            else -> {
                delay(sleepTimerSpec.durationMillis)
                activeController.pause()
                sleepTimerSpec = PlaybackSleepTimerSpec.OFF
                showHud(I18nCatalog.tr(language, "睡眠定时到，已暂停"), false)
            }
        }
    }

    // ---- HUD 自动消失（无论来源均按时长自动淡出）----
    LaunchedEffect(state.hud, language) {
        val h = state.hud ?: return@LaunchedEffect
        showHud(localizePlayerControllerText(language, h), false)
        actionConsumeHud()
    }
    LaunchedEffect(hudText, hudNonce, hudPersistent) {
        if (hudText != null && !hudPersistent) {
            delay(2_200)
            hudText = null
        }
    }

    // ---- 控制栏自动隐藏（非响应式 AtomicLong + Channel(CONFLATED)，鼠标移动零重组）----
    val pointerActivityChannel = remember { Channel<Unit>(Channel.CONFLATED) }
    val lastPointerActivityNanos = remember { AtomicLong(System.nanoTime()) }
    val notifyPointerActivity: () -> Unit = remember {
        {
            lastPointerActivityNanos.set(System.nanoTime())
            if (!controlsVisible) {
                controlsVisible = true
            }
            pointerActivityChannel.trySend(Unit)
        }
    }
    val canAutoHideControls = controlsVisible && state.isPlaying && !guideActive && !settingsOpen && !speedMenuOpen &&
        !bookmarkMenuOpen && !giftHighlightsMenuOpen && !densityOpen && !isClipping && !mediaInfoOpen &&
        !subtitleAdjusting && !chatAdjusting && !superChatAdjusting && !clipConfirm && !boostActive
    LaunchedEffect(guideActive) {
        if (guideActive) controlsVisible = true
    }
    LaunchedEffect(canAutoHideControls) {
        if (!canAutoHideControls) return@LaunchedEffect
        while (pointerActivityChannel.tryReceive().isSuccess) {
            // 清空进入自动隐藏计时前的历史信号
        }
        var deadlineNanos = System.nanoTime() + 2_500_000_000L
        while (true) {
            val remainingMs = ((deadlineNanos - System.nanoTime()) / 1_000_000L).coerceAtLeast(1L)
            val activity = withTimeoutOrNull(remainingMs) { pointerActivityChannel.receive() }
            if (activity == null) {
                val idleMs = (System.nanoTime() - lastPointerActivityNanos.get()) / 1_000_000L
                if (idleMs >= 2_450L) {
                    controlsVisible = false
                    break
                }
                deadlineNanos = lastPointerActivityNanos.get() + 2_500_000_000L
            } else {
                deadlineNanos = lastPointerActivityNanos.get() + 2_500_000_000L
            }
        }
    }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(guideActive) {
        if (!guideActive) runCatching { focusRequester.requestFocus() }
    }
    LaunchedEffect(guideActive, settingsOpen, mediaInfoOpen, subtitleAdjusting, chatAdjusting, superChatAdjusting, clipConfirm, highlightsOpen, subtitleOpen, bookmarkMenuOpen) {
        if (!guideActive && !settingsOpen && !mediaInfoOpen && !subtitleAdjusting && !chatAdjusting && !superChatAdjusting && !clipConfirm && !highlightsOpen && !subtitleOpen && !bookmarkMenuOpen) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    val consumedPlayerDownKeys = remember { HashSet<Key>() }
    val topBar: @Composable () -> Unit = {
        // ---- 标题与窗口控制区（始终全宽置顶，打开侧边栏时窗口控制键固定在整窗右上角不裁切）----
        if (controlsVisible) {
            val topCapsuleShape = RoundedCornerShape(16.dp)
            val topCapsuleContent: @Composable () -> Unit = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xCC12141C), topCapsuleShape)
                            .border(0.8.dp, Color.White.copy(alpha = 0.14f), topCapsuleShape)
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .guideAnchor(GuideAnchorId.PLAYER_TOP_BAR),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PlayerIconButton(
                            icon = Icons.AutoMirrored.Filled.ArrowBack,
                            onClick = exitPlayer,
                            contentDescription = tr("返回"),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            val segmentText = if (state.segmentCount > 1) {
                                tr("第 {0}/{1} 段", state.segmentIndex + 1, state.segmentCount)
                            } else null
                            val meta = buildString {
                                subtitle?.let { append(it) }
                                if (segmentText != null) {
                                    if (isNotEmpty()) append(" · ")
                                    append(segmentText)
                                }
                                if (state.media.width > 0) {
                                    if (isNotEmpty()) append(" · ")
                                    append("${state.media.width}×${state.media.height}")
                                }
                            }
                            if (meta.isNotEmpty()) {
                                Text(
                                    text = meta,
                                    color = Color.White.copy(alpha = 0.84f),
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        DockScope(preset = DockPreset.FloatingTopBar) { topDock ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .guideAnchor(GuideAnchorId.PLAYER_OVERLAYS_AND_INFO_GROUP)
                                .dockPointerTrack(topDock),
                        ) {
                        PlayerTopBarSubtitleActions(
                            allowSubtitleTools = allowSubtitleTools,
                            hasSubtitles = subtitleCues.isNotEmpty(),
                            subtitleEnabled = effectiveSubtitleEnabled,
                            subtitleAdjusting = subtitleAdjusting,
                            onOpenSubtitles = { if (allowSubtitleTools) subtitleOpen = true },
                            onAdjustSubtitleStyle = {
                                if (allowSubtitleTools) {
                                    if (settingsOpen && settingsInitialTab == PlayerSettingsTab.SUBTITLE) {
                                        closeSidebar(saveSubtitleDraft = true)
                                    } else {
                                        openSidebarTab(PlayerSettingsTab.SUBTITLE)
                                    }
                                }
                            },
                            onToggleSubtitles = {
                                updateSubtitleEnabled(!effectiveSubtitleEnabled)
                            },
                        )
                        if (allowSubtitleTools || subtitleCues.isNotEmpty()) {
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        PlayerAiHighlightsAction {
                            closeSidebar(saveSubtitleDraft = true)
                            actionPause()
                            highlightsOpen = true
                        }
                        if (rawDanmaku.isNotEmpty()) {
                            PlayerDanmakuQuickControls(
                                enabled = liveDanmakuEnabled,
                                style = activeDanmakuStyle,
                                filter = danmakuFilter,
                                filteredCount = danmaku.size,
                                rawCount = rawDanmaku.size,
                                onToggleEnabled = {
                                    val nextEnabled = !danmakuOn && !playbackSourceAlreadyBurned
                                    if (!nextEnabled) finishChatAdjust(commit = true)
                                    danmakuOn = nextEnabled
                                },
                                onOpenDanmakuSettings = {
                                    if (settingsOpen && (settingsInitialTab == PlayerSettingsTab.DANMAKU || settingsInitialTab == PlayerSettingsTab.FILTER)) {
                                        closeSidebar(saveSubtitleDraft = true)
                                    } else {
                                        openSidebarTab(PlayerSettingsTab.DANMAKU)
                                    }
                                },
                                chatAdjusting = chatAdjusting,
                                onAdjustChatLayout = if (!playbackSourceAlreadyBurned) {
                                    {
                                        if (chatAdjusting) finishChatAdjust(commit = true) else startChatAdjust()
                                    }
                                } else null,
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        PlayerIconButton(
                            icon = Icons.Default.Info,
                            onClick = { mediaInfoOpen = true },
                            active = mediaInfoOpen,
                            contentDescription = tr("视频属性与诊断（I）"),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        PlayerIconButton(
                            icon = Icons.Default.Settings,
                            onClick = {
                                if (settingsOpen) {
                                    closeSidebar(saveSubtitleDraft = true)
                                } else {
                                    val defaultTab = if (rawDanmaku.isEmpty() && allowSubtitleTools) {
                                        PlayerSettingsTab.SUBTITLE
                                    } else {
                                        PlayerSettingsTab.DANMAKU
                                    }
                                    openSidebarTab(defaultTab)
                                }
                            },
                            active = settingsOpen,
                            contentDescription = tr("弹幕与字幕调整"),
                        )
                        }
                        }
                        if (!fullscreen && LocalWindowChromeActions.current != null) {
                            Spacer(modifier = Modifier.width(8.dp))
                            WindowCaptionButtons(onDarkSurface = true)
                        }
                    }
                }
            }
            if (!fullscreen) {
                WindowDragHandleArea(
                    modifier = Modifier.fillMaxWidth(),
                    onDoubleClick = windowState?.let { ws ->
                        {
                            ws.placement = if (ws.placement == WindowPlacement.Maximized) {
                                WindowPlacement.Floating
                            } else {
                                WindowPlacement.Maximized
                            }
                        }
                    },
                ) {
                    topCapsuleContent()
                }
            } else {
                Box(modifier = Modifier.fillMaxWidth()) {
                    topCapsuleContent()
                }
            }
        }
    }

    // 快捷键监听与焦点挂载在外层全屏容器上，确保焦点在右侧停靠侧边栏时 Esc 与控播键仍正常响应（输入态按规则隔离）。
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { event ->
                if (guideActive) return@onPreviewKeyEvent false
                if (shouldIgnorePlayerShortcutKey(settingsOpen, settingsTextEditing, event.key)) {
                    return@onPreviewKeyEvent false
                }
                if (event.key == Key.Spacebar && !event.isCtrlPressed && !event.isAltPressed && !event.isShiftPressed) {
                    when (event.type) {
                        KeyEventType.KeyDown -> {
                            consumedPlayerDownKeys.add(event.key)
                            actionTogglePlay()
                            return@onPreviewKeyEvent true
                        }
                        KeyEventType.KeyUp -> {
                            consumedPlayerDownKeys.remove(event.key)
                            return@onPreviewKeyEvent true
                        }
                        else -> Unit
                    }
                }
                false
            }
            .onKeyEvent { event ->
                if (guideActive) return@onKeyEvent false
                if (event.type == KeyEventType.KeyUp) {
                    return@onKeyEvent consumedPlayerDownKeys.remove(event.key)
                }
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                if (shouldIgnorePlayerShortcutKey(settingsOpen, settingsTextEditing, event.key)) {
                    return@onKeyEvent false
                }
                when (event.key) {
                    Key.Spacebar -> {
                        consumedPlayerDownKeys.add(event.key)
                        actionTogglePlay(); true
                    }

                    Key.DirectionRight -> {
                        actionNudge(nudgeStepSpec.millis); true
                    }

                    Key.DirectionLeft -> {
                        actionNudge(-nudgeStepSpec.millis); true
                    }

                    Key.Comma -> {
                        if (!event.isCtrlPressed && !event.isAltPressed) {
                            actionStepFrame(false); true
                        } else {
                            false
                        }
                    }

                    Key.Period -> {
                        if (!event.isCtrlPressed && !event.isAltPressed) {
                            actionStepFrame(true); true
                        } else {
                            false
                        }
                    }

                    Key.DirectionUp -> {
                        actionSetVolume(state.volume + 0.05f); true
                    }

                    Key.DirectionDown -> {
                        actionSetVolume(state.volume - 0.05f); true
                    }

                    Key.M -> {
                        actionToggleMute(); true
                    }

                    Key.F -> {
                        applyFullscreen(!fullscreen); true
                    }

                    Key.B -> {
                        actionAddBookmark(); true
                    }

                    Key.A -> {
                        actionMarkAbRepeat(); true
                    }

                    Key.I -> {
                        mediaInfoOpen = !mediaInfoOpen; true
                    }

                    Key.LeftBracket -> {
                        actionJumpBookmark(false); true
                    }

                    Key.RightBracket -> {
                        actionJumpBookmark(true); true
                    }

                    Key.Escape -> {
                        when {
                            mediaInfoOpen -> mediaInfoOpen = false
                            chatAdjusting -> finishChatAdjust(commit = true)
                            superChatAdjusting -> finishSuperChatAdjust(commit = true)
                            allowSubtitleTools && subtitleAdjusting -> {
                                closeSidebar(saveSubtitleDraft = !reopenClipConfirmAfterStyle)
                            }
                            highlightsOpen -> highlightsOpen = false
                            settingsOpen -> closeSidebar(saveSubtitleDraft = true)
                            giftHighlightsMenuOpen -> giftHighlightsMenuOpen = false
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
            }
            .focusRequester(focusRequester)
            .focusable()
            .onPointerEvent(PointerEventType.Move) {
                notifyPointerActivity()
            },
    ) {
    topBar()
    Row(Modifier.weight(1f).fillMaxWidth()) {
    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .background(Color.Black),
    ) {
        val activeSubtitleStyle = draftSubtitleStyle ?: effectiveSubtitleStyle
        val videoContent: @Composable BoxScope.() -> Unit = {
            // PlayerViewportLayout 已为控制栏预留独立空间，浮层无需再额外避让控制栏。
            val overlayExtraBottom = 0f
            PlayerVideoLayer(
                frameProvider = vsyncMediaState.frameProvider,
                positionProvider = vsyncMediaState.positionProvider,
                demoFrame = demoFrameBitmap,
                positionMillisFlow = positionMillisFlow,
                media = state.media,
                danmaku = danmaku,
                emoteBitmaps = emoteBitmaps,
                avatarBitmaps = chatAvatarBitmaps,
                sessionPlatform = sessionPlatform,
                danmakuEnabled = liveDanmakuEnabled,
                superChatEnabled = liveSuperChatEnabled && hasSuperChat,
                giftBannersEnabled = liveGiftBannersEnabled,
                danmakuStyle = activeDanmakuStyle,
                chatShowSampleWhenEmpty = chatAdjusting,
                superChatShowSampleWhenEmpty = superChatAdjusting,
                mirror = mirror,
                rotation = rotation,
                zoom = zoom,
                nightFilter = night,
                warmFilter = warm,
                resizeMode = resizeMode,
                extraBottomInsetPx = overlayExtraBottom,
                onViewportSizeChanged = { w, h -> controller?.updateViewportSize(w, h) },
                modifier = Modifier.fillMaxSize(),
            )

            if (demoSession != null) {
                GuideDemoStageOverlay(
                    positionMillisFlow = positionMillisFlow,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (playbackSourceAlreadyBurned) {
                Box(
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 54.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.62f))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(
                        tr("当前播放已压制弹幕成片，已自动隐藏实时叠层防重影"),
                        color = Color.White.copy(alpha = 0.90f),
                        fontSize = 12.sp,
                    )
                }
            }
            val chatStreamActive = liveDanmakuEnabled && activeDanmakuStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM
            if (liveGiftBannersEnabled && hasGiftBanners && !chatStreamActive) {
                PlayerGiftBannerLayer(
                    items = danmaku,
                    precomputedBanners = giftBanners,
                    videoWidth = state.media.width,
                    videoHeight = state.media.height,
                    positionMillisFlow = positionMillisFlow,
                    giftIconBitmaps = giftIconBitmaps,
                    modifier = Modifier.fillMaxSize(),
                    sessionPlatform = sessionPlatform,
                    extraBottomInsetPx = overlayExtraBottom,
                    offsetMillis = activeDanmakuStyle.offsetMillis,
                    danmakuStyle = activeDanmakuStyle,
                )
            }

            val showStaticSubtitle = effectiveSubtitleEnabled && !(allowSubtitleTools && subtitleAdjusting) && subtitleCues.isNotEmpty()
            if (showStaticSubtitle) {
                PlayerSubtitleLayer(
                    cues = subtitleCues,
                    positionMillisFlow = positionMillisFlow,
                    bottomInset = 16,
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
                                actionTogglePlay()
                                notifyPointerActivity()
                            } else if (latestIsPlaying) {
                                preBoostSpeed = latestSpeed
                                boostActive = true
                                actionSetSpeed(latestBoost.multiplier)
                                try {
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        if (ev.changes.all { !it.pressed }) break
                                    }
                                } finally {
                                    if (boostActive) {
                                        boostActive = false
                                        actionSetSpeed(preBoostSpeed)
                                    }
                                }
                            }
                        }
                    },
            )

            if (allowSubtitleTools && subtitleAdjusting) {
                PlayerSubtitleLayer(
                    cues = subtitleCues,
                    positionMillisFlow = positionMillisFlow,
                    bottomInset = 0,
                    style = activeSubtitleStyle,
                    videoWidth = state.media.width,
                    videoHeight = state.media.height,
                    resizeMode = resizeMode,
                    rotation = rotation,
                    zoom = zoom,
                    adjusting = true,
                    onPositionChange = { xPct, yPct ->
                        draftSubtitleStyle = (draftSubtitleStyle ?: effectiveSubtitleStyle)
                            .copy(posXPercent = xPct, posYPercent = yPct)
                            .sanitized()
                    },
                )
            }

            if (!playbackSourceAlreadyBurned && liveDanmakuEnabled && chatAdjusting && activeDanmakuStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM) {
                PlayerChatAdjustLayer(
                    frameFlow = frameFlow,
                    media = state.media,
                    style = activeDanmakuStyle,
                    resizeMode = resizeMode,
                    rotation = rotation,
                    zoom = zoom,
                    mirror = mirror,
                    onStylePreview = { draftDanmakuStyle = it.sanitized() },
                    onStyleCommit = { next ->
                        val clean = next.sanitized()
                        draftDanmakuStyle = clean
                        updateDanmakuStyle(clean)
                    },
                    onReset = {
                        val reset = activeDanmakuStyle.resetChatLayout()
                        draftDanmakuStyle = reset
                        updateDanmakuStyle(reset)
                    },
                    onDone = { finishChatAdjust(commit = true) },
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (!playbackSourceAlreadyBurned && superChatAdjusting) {
                PlayerSuperChatAdjustLayer(
                    frameFlow = frameFlow,
                    media = state.media,
                    style = activeDanmakuStyle,
                    resizeMode = resizeMode,
                    rotation = rotation,
                    zoom = zoom,
                    mirror = mirror,
                    onStylePreview = { draftDanmakuStyle = it.sanitized() },
                    onStyleCommit = { next ->
                        val clean = next.sanitized()
                        draftDanmakuStyle = clean
                        updateDanmakuStyle(clean)
                    },
                    onReset = {
                        val reset = activeDanmakuStyle.resetSuperChatLayout()
                        draftDanmakuStyle = reset
                        updateDanmakuStyle(reset)
                    },
                    onDone = { finishSuperChatAdjust(commit = true) },
                    modifier = Modifier.fillMaxSize(),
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
                        text = tr("⏩ {0} 极速播放中", boostSpeed.label),
                        color = EditorColors.Accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            // 暂停/准备中的中央大图标（调位态下隐藏，防止遮挡居中对齐的调位框或抢占点击）
            if (!state.isPlaying && state.canControl && !chatAdjusting && !superChatAdjusting && !subtitleAdjusting) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(32.dp))
                            .background(Color.Black.copy(alpha = 0.45f))
                            .clickable { actionTogglePlay() },
                        contentAlignment = Alignment.Center,
                    ) {
                        androidx.compose.material3.Icon(
                            imageVector = if (state.phase == PlaybackPhase.ENDED) Icons.Default.Replay else Icons.Default.PlayArrow,
                            contentDescription = tr("播放"),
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
                        Text(tr("正在解码…"), color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp)
                    }
                }
            }

            // 出错
            state.error?.let { err ->
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(horizontal = 24.dp),
                    ) {
                        Text(localizePlayerControllerText(language, err), color = StatusColors.Error, fontSize = 13.sp)
                        if (controller != null) {
                            PlayerPillButton(
                                text = tr("重新加载"),
                                onClick = {
                                    controller.open(startAtMillis, initialMarker)
                                    reloadNonce++
                                },
                                active = true,
                            )
                        }
                    }
                }
            }
        }

        val bottomBar: @Composable () -> Unit = {
            // ---- 进度、切片与播放控制区 ----
            if (controlsVisible) {
                val bottomCapsuleShape = RoundedCornerShape(18.dp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    // 不对胶囊外框施加 clip()，确保 PlayerSeekBar 轻量内联悬停气泡可自然向上浮出胶囊上沿而不被裁切。
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xD612141C), bottomCapsuleShape)
                            .border(0.8.dp, Color.White.copy(alpha = 0.14f), bottomCapsuleShape)
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        awaitPointerEvent()
                                    }
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                    // 密度条与进度条共用播放坐标，礼物标记只预填切片确认框。
                    if (densityOpen && (danmakuTimestamps.isNotEmpty() || giftMarkers.isNotEmpty())) {
                        PlayerDensityStripSlot(
                            timestamps = danmakuTimestamps,
                            totalMillis = state.durationMillis,
                            positionProvider = vsyncMediaState.positionProvider,
                            onSeek = seekTo,
                            giftMarkers = giftMarkers,
                            onGiftMarkerClick = { triggerPresetGiftClip(it.clipStartMs, it.clipEndMs, it.atMillis) },
                            onGiftMarkerClip = { triggerPresetGiftClip(it.clipStartMs, it.clipEndMs, it.atMillis) },
                            modifier = Modifier
                                .padding(bottom = 6.dp)
                                .guideAnchor(GuideAnchorId.PLAYER_DENSITY_GIFT_GROUP),
                        )
                    }

                    PlayerSeekBarSlot(
                        positionProvider = vsyncMediaState.positionProvider,
                        durationMillis = state.durationMillis,
                        abRepeat = state.abRepeat,
                        bookmarks = state.bookmarks,
                        onSeek = seekTo,
                        giftMarkers = giftMarkers,
                        onGiftMarkerClick = { triggerPresetGiftClip(it.clipStartMs, it.clipEndMs, it.atMillis) },
                        onGiftMarkerClip = { triggerPresetGiftClip(it.clipStartMs, it.clipEndMs, it.atMillis) },
                    )

                    if (isClipping && !(allowSubtitleTools && subtitleAdjusting)) {
                        PlayerClipMarkBarSlot(
                            picker = clipPicker,
                            positionMillisFlow = positionMillisFlow,
                            isPlaying = state.isPlaying,
                            totalMillis = state.durationMillis,
                            onSeek = seekTo,
                            onStepFrame = if (state.canSeek) actionStepFrame else null,
                            modifier = Modifier.guideAnchor(GuideAnchorId.PLAYER_CLIP_MARK_BAR),
                        )
                    }

                    DockScope(preset = DockPreset.FloatingBottomBar) { bottomDock ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp)
                            .dockPointerTrack(bottomDock),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PlayerIconButton(
                            icon = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            onClick = actionTogglePlay,
                            contentDescription = tr("播放/暂停"),
                        )
                        PlayerIconButton(
                            icon = Icons.Default.FastRewind,
                            onClick = { actionNudge(-nudgeStepSpec.millis) },
                            contentDescription = nudgeStepSpec.localizedMinusText(language),
                        )
                        PlayerIconButton(
                            icon = Icons.Default.FastForward,
                            onClick = { actionNudge(nudgeStepSpec.millis) },
                            contentDescription = nudgeStepSpec.localizedPlusText(language),
                        )

                        PlayerClockSlot(
                            positionMillisFlow = positionMillisFlow,
                            durationMillis = state.durationMillis,
                            remaining = timeDisplay == PlaybackTimeDisplayMode.REMAINING,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )

                        Spacer(modifier = Modifier.weight(1f))

                        // 密度图在本场只有礼物打点时也可展开，继续同步弹幕过滤。
                        if (rawDanmaku.isNotEmpty() || rawGiftMarkers.isNotEmpty() || giftMarkers.isNotEmpty()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.guideAnchor(GuideAnchorId.PLAYER_DENSITY_GIFT_TOGGLE),
                            ) {
                                if (rawDanmaku.isNotEmpty() || rawGiftMarkers.isNotEmpty()) {
                                    PlayerIconButton(
                                        icon = Icons.Default.BarChart,
                                        onClick = { densityOpen = !densityOpen },
                                        contentDescription = if (densityOpen) tr("收起弹幕密度与礼物高光") else tr("展开弹幕密度与礼物高光（已同步过滤）"),
                                        active = densityOpen,
                                    )
                                }
                                if (giftMarkers.isNotEmpty()) {
                                    Box {
                                        PlayerPillButton(
                                            text = tr("礼物高光 ({0})", giftMarkers.size),
                                            onClick = { giftHighlightsMenuOpen = true },
                                            active = giftHighlightsMenuOpen,
                                        )
                                        DropdownMenu(
                                            expanded = giftHighlightsMenuOpen,
                                            onDismissRequest = { giftHighlightsMenuOpen = false },
                                            shape = RoundedCornerShape(12.dp),
                                            containerColor = Color(0xF21B1E28),
                                            tonalElevation = 0.dp,
                                            border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.14f)),
                                        ) {
                                            giftMarkers.forEach { marker ->
                                                DropdownMenuItem(
                                                    text = {
                                                        Column {
                                                            Text(
                                                                marker.title,
                                                                maxLines = 1,
                                                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                                                fontSize = 12.5.sp,
                                                                color = Color.White.copy(alpha = 0.95f),
                                                            )
                                                            Text(
                                                                "${formatPlayerClock(marker.atMillis)} · ${marker.subtitle}",
                                                                fontSize = 11.5.sp,
                                                                color = Color(0xFFC4CCD9),
                                                            )
                                                        }
                                                    },
                                                    leadingIcon = {
                                                        androidx.compose.material3.Icon(Icons.Default.AutoAwesome, null, modifier = Modifier.size(16.dp), tint = EditorColors.Accent)
                                                    },
                                                    trailingIcon = {
                                                        Text(tr("切高光"), color = EditorColors.Accent, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                                                    },
                                                    onClick = {
                                                        triggerPresetGiftClip(marker.clipStartMs, marker.clipEndMs, marker.atMillis)
                                                        giftHighlightsMenuOpen = false
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // 倍速 + A-B 循环
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.guideAnchor(GuideAnchorId.PLAYER_SPEED_AB_GROUP),
                        ) {
                            Box {
                                PlayerPillButton(
                                    text = formatSpeedLabel(state.speed),
                                    onClick = { speedMenuOpen = true },
                                    active = state.speed != 1f,
                                )
                                DropdownMenu(
                                    expanded = speedMenuOpen,
                                    onDismissRequest = { speedMenuOpen = false },
                                    shape = RoundedCornerShape(12.dp),
                                    containerColor = Color(0xF21B1E28),
                                    tonalElevation = 0.dp,
                                    border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.14f)),
                                ) {
                                    PLAYBACK_SPEED_PRESETS.forEach { rate ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    formatSpeedLabel(rate),
                                                    fontSize = 12.sp,
                                                    color = if (state.speed == rate) EditorColors.Accent else Color.White.copy(alpha = 0.9f),
                                                )
                                            },
                                            onClick = {
                                                actionSetSpeed(rate)
                                                speedMenuOpen = false
                                            },
                                        )
                                    }
                                }
                            }

                            PlayerPillButton(
                                text = formatAbRepeatButtonLabel(state.abRepeat, language),
                                onClick = actionMarkAbRepeat,
                                active = state.abRepeat.isActive || state.abRepeat.isSettingEnd,
                            )
                        }

                        // 标签与书签
                        Box(modifier = Modifier.guideAnchor(GuideAnchorId.PLAYER_BOOKMARK_BUTTON)) {
                            PlayerBookmarkTriggerButton(
                                count = state.bookmarks.size,
                                menuExpanded = bookmarkMenuOpen,
                                onClick = { bookmarkMenuOpen = !bookmarkMenuOpen },
                            )
                            DropdownMenu(
                                expanded = bookmarkMenuOpen,
                                onDismissRequest = { bookmarkMenuOpen = false },
                                shape = RoundedCornerShape(12.dp),
                                containerColor = EditorColors.OverlaySurface,
                                tonalElevation = 0.dp,
                                border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.14f)),
                            ) {
                                PlayerBookmarkMenuSlot(
                                    bookmarks = state.bookmarks,
                                    positionMillisFlow = positionMillisFlow,
                                    onAddHere = actionAddBookmark,
                                    onJumpPrevious = { actionJumpBookmark(false) },
                                    onJumpNext = { actionJumpBookmark(true) },
                                    onExportChapters = {
                                        val chapters = formatBookmarkChapters(state.bookmarks)
                                        runCatching {
                                            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(chapters), null)
                                            showHud(I18nCatalog.format(language, "已复制 {0} 个书签章节到剪贴板", state.bookmarks.size), false)
                                        }.onFailure {
                                            showHud(I18nCatalog.format(language, "复制剪贴板失败：{0}", it.message.orEmpty()), false)
                                        }
                                    },
                                    onSeek = actionSeekTo,
                                    onRename = actionRenameBookmark,
                                    onRemove = actionRemoveBookmark,
                                    onCloseMenu = { bookmarkMenuOpen = false },
                                )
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
                                actionSetRepeatMode(next)
                                showHud(I18nCatalog.format(language, "循环：{0}", I18nCatalog.tr(language, next.label)), false)
                            },
                            active = state.repeatMode != PlaybackRepeatMode.OFF,
                            contentDescription = tr("循环模式"),
                        )

                        // 音量
                        PlayerIconButton(
                            icon = if (state.muted || state.volume <= 0f) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            onClick = actionToggleMute,
                            contentDescription = tr("静音"),
                        )

                        // 切片模式
                        Box(modifier = Modifier.guideAnchor(GuideAnchorId.PLAYER_CLIP_BUTTON)) {
                            PlayerIconButton(
                                icon = Icons.Default.ContentCut,
                                onClick = {
                                    isClipping = !isClipping
                                    showHud(I18nCatalog.tr(language, if (isClipping) "已开启切片标记模式" else "已退出切片模式"), false)
                                },
                                active = isClipping,
                                contentDescription = if (isClipping) tr("退出切片模式") else tr("进入切片模式"),
                            )
                        }

                        // 全屏
                        PlayerIconButton(
                            icon = if (fullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                            onClick = { applyFullscreen(!fullscreen) },
                            contentDescription = tr("全屏"),
                        )
                    }
                    }
                    }
                }
            }
        }

        PlayerViewportLayout(topBar = {}, bottomBar = bottomBar, content = videoContent)

        // ---- 切片确认导出弹窗 ----
        if (clipConfirm) {
            val hasGiftBannersInRanges = remember(giftBanners, clipPicker.ranges) {
                clipPicker.ranges.any { range ->
                    giftBanners.any { it.startMillis < range.endMillis && it.endMillis > range.startMillis }
                }
            }
            val hasSubtitles = remember(subtitleCues, clipPicker.ranges) {
                clipPicker.ranges.any { range ->
                    com.liverec.desktop.translate.sliceCues(subtitleCues, range.startMillis, range.endMillis).isNotEmpty()
                }
            }
            ClipConfirmDialog(
                label = title,
                ranges = clipPicker.ranges,
                burnDanmaku = clipBurn && !playbackSourceAlreadyBurned,
                hasDanmaku = hasNormalDanmaku && !playbackSourceAlreadyBurned,
                onBurnChange = { clipBurn = it && !playbackSourceAlreadyBurned },
                burnSuperChat = clipBurnSuperChat && !playbackSourceAlreadyBurned,
                hasSuperChat = hasSuperChat && !playbackSourceAlreadyBurned,
                onBurnSuperChatChange = { clipBurnSuperChat = it && !playbackSourceAlreadyBurned },
                burnSubtitles = clipBurnSubtitles,
                hasSubtitles = hasSubtitles,
                onBurnSubtitlesChange = { clipBurnSubtitles = it },
                autoRecognizeSubtitles = allowSubtitleTools && clipAutoRecognizeSubtitles,
                canAutoRecognizeSubtitles = allowSubtitleTools && subtitleEngineState.ready,
                subtitleEngineHint = if (allowSubtitleTools) subtitleEngineState.message else null,
                onAutoRecognizeSubtitlesChange = { clipAutoRecognizeSubtitles = it && allowSubtitleTools },
                subtitleStyle = effectiveSubtitleStyle,
                danmakuStyle = danmakuStyle,
                danmakuFilter = danmakuFilter,
                isRecordingSession = sessionDir != null,
                allowSubtitleTools = allowSubtitleTools,
                onAdjustSubtitleStyle = if (allowSubtitleTools) {
                    {
                        finishChatAdjust(commit = true)
                        finishSuperChatAdjust(commit = true)
                        actionPause()
                        clipConfirm = false
                        reopenClipConfirmAfterStyle = true
                        openSidebarTab(PlayerSettingsTab.SUBTITLE)
                    }
                } else null,
                onOpenSubtitleConfig = if (allowSubtitleTools) { { subtitleOpen = true } } else null,
                burnGiftBanners = clipBurnGiftBanners && !playbackSourceAlreadyBurned,
                hasGiftBanners = hasGiftBannersInRanges && !playbackSourceAlreadyBurned,
                onBurnGiftBannersChange = {
                    clipBurnGiftBanners = it && !playbackSourceAlreadyBurned
                    clipBurnGiftTouched = true
                },
                onRemove = { idx -> clipPicker.onRemoveAt(idx) },
                onDismiss = { clipConfirm = false },
                onStart = {
                    clipConfirm = false
                    if (isDemo) {
                        showHud(I18nCatalog.tr(language, "示例模式仅供体验，录制后可真实导出成片"), false)
                        return@ClipConfirmDialog
                    }
                    val ffmpeg = resolvedFfmpegPath
                    if ((sessionDir == null && files.isEmpty()) || ffmpeg == null) {
                        showHud(I18nCatalog.tr(language, "未找到可供截取的视频文件"), false)
                    } else {
                        val rangesSnapshot = clipPicker.ranges.toList()
                        val burnNormalSnapshot = clipBurn && hasNormalDanmaku && !playbackSourceAlreadyBurned
                        val burnScSnapshot = clipBurnSuperChat && hasSuperChat && !playbackSourceAlreadyBurned
                        val burnGiftBanners = clipBurnGiftBanners && hasGiftBannersInRanges && !playbackSourceAlreadyBurned
                        val burnSubSnapshot = clipBurnSubtitles && hasSubtitles
                        val autoRecognizeSnapshot = allowSubtitleTools && !hasSubtitles && clipAutoRecognizeSubtitles && subtitleEngineState.ready
                        // 传入已对齐播放坐标、但尚未过滤的弹幕，由导出端按同一份预览配置过滤一次。
                        // 礼物也走统一队列，沿用独立视频、源租约、取消和字幕导出的完整语义。
                        val jobId = EditingExportController.startQuickClip(
                            QuickClipExportRequest(
                                title = title,
                                sessionDir = sessionDir,
                                files = controller?.files?.toList() ?: files,
                                ranges = rangesSnapshot,
                                danmaku = rawDanmaku,
                                existingSubtitles = subtitleCues,
                                burnDanmaku = burnNormalSnapshot,
                                burnSuperChat = burnScSnapshot,
                                burnGiftBanners = burnGiftBanners && !sourceAlreadyBurned,
                                sessionPlatform = sessionPlatform,
                                burnSubtitles = burnSubSnapshot,
                                autoRecognizeSubtitles = autoRecognizeSnapshot,
                                subtitleStyle = config.subtitleStyle.sanitized(),
                                danmakuStyle = danmakuStyle,
                                danmakuFilter = danmakuFilter,
                                videoWidth = state.media.width.takeIf { it > 0 } ?: 1920,
                                videoHeight = state.media.height.takeIf { it > 0 } ?: 1080,
                                configSnapshot = config,
                                ffmpegPath = ffmpeg,
                            ),
                        )
                        activeQuickClipJobId = jobId
                        showHud(I18nCatalog.tr(language, "已加入「转码队列」后台导出，退出播放器不中断"), false)
                    }
                },
            )
        }

        // ---- 正在导出的切片实时进度胶囊（同步展示在「转码队列」，退出播放器继续运行）----
        if (activeQuickClipJob != null && activeQuickClipJob.phase == ExportPhase.RUNNING) {
            val pct = (activeQuickClipJob.progress.coerceIn(0f, 1f) * 100).toInt()
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = if (controlsVisible) 66.dp else 18.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xD912141C))
                    .border(0.8.dp, EditorColors.Accent.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "${activeQuickClipJob.message ?: tr("正在导出切片…")}  $pct%",
                    color = Color.White,
                    fontSize = 12.sp,
                    style = com.liverec.desktop.ui.theme.TabularNumberStyle,
                )
                Text(
                    text = tr("查看队列"),
                    color = EditorColors.Accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable {
                            exitPlayer()
                            com.liverec.desktop.ui.onNavRequested?.invoke(com.liverec.desktop.ui.NavItem.CONVERSION)
                        }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
                Text(
                    text = tr("取消"),
                    color = StatusColors.Error,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { EditingExportController.cancel(activeQuickClipJob.id) }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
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

        if (allowSubtitleTools && subtitleOpen) com.liverec.desktop.ui.components.SubtitleDialog(
            files = files,
            sessionDir = sessionDir,
            onDismiss = { subtitleOpen = false },
            onChanged = { subtitleRevision++ },
            onOpenSubtitleSettings = onOpenSubtitleSettings,
        )

        if (mediaInfoOpen) {
            PlayerMediaInfoDialogSlot(
                title = title,
                state = state,
                positionMillisFlow = positionMillisFlow,
                resizeMode = resizeMode,
                mirror = mirror,
                rotation = rotation,
                sleepTimer = sleepTimerSpec.preset,
                sleepTimerLabel = sleepTimerSpec.takeIf { it.isActive }?.label,
                night = night,
                warm = warm,
                boostSpeed = boostSpeed,
                zoom = zoom,
                timeDisplay = timeDisplay,
                danmakuTotal = danmaku.size,
                danmakuEnabled = liveDanmakuEnabled,
                danmakuStyle = danmakuStyle,
                subtitleTotal = subtitleCues.size,
                subtitleEnabled = effectiveSubtitleEnabled,
                onDismiss = { mediaInfoOpen = false },
            )
        }
    }
    // ---- 右侧常驻停靠侧边栏（完全不遮挡左侧完整视频画面）----
    if (settingsOpen) {
        val subtitleDirty = draftSubtitleStyle != null &&
            draftSubtitleStyle!!.sanitized() != effectiveSubtitleStyle.sanitized()
        PlayerAdjustSidebar(
            danmakuOn = liveDanmakuEnabled,
            danmakuStyle = activeDanmakuStyle,
            danmakuFilter = danmakuFilter,
            onDanmakuOn = { enabled ->
                val next = enabled && !playbackSourceAlreadyBurned
                if (!next) {
                    finishChatAdjust(commit = true)
                    finishSuperChatAdjust(commit = true)
                }
                danmakuOn = next
            },
            onDanmakuStyleChange = { next ->
                val clean = next.sanitized()
                if (chatAdjusting) {
                    if (clean.displayMode != DanmakuDisplayMode.CHAT_STREAM) {
                        finishChatAdjust(commit = false)
                    } else {
                        draftDanmakuStyle = clean
                    }
                } else if (superChatAdjusting) {
                    if (!clean.showSuperChat) {
                        finishSuperChatAdjust(commit = false)
                    } else {
                        draftDanmakuStyle = clean
                    }
                }
                updateDanmakuStyle(clean)
            },
            onDanmakuFilterChange = updateDanmakuFilter,
            onStartChatAdjust = if (!playbackSourceAlreadyBurned) {
                { if (chatAdjusting) finishChatAdjust(commit = true) else startChatAdjust() }
            } else null,
            onStartSuperChatAdjust = if (!playbackSourceAlreadyBurned) {
                { if (superChatAdjusting) finishSuperChatAdjust(commit = true) else startSuperChatAdjust() }
            } else null,
            chatAdjusting = chatAdjusting,
            superChatAdjusting = superChatAdjusting,
            giftBannersOn = liveGiftBannersEnabled,
            onGiftBannersOn = { giftBannersOn = it && !playbackSourceAlreadyBurned },
            hasGiftBanners = hasGiftBanners && !playbackSourceAlreadyBurned,
            superChatOn = liveSuperChatEnabled,
            onSuperChatOn = { enabled ->
                if (!enabled) finishSuperChatAdjust(commit = true)
                superChatOn = enabled && !playbackSourceAlreadyBurned
            },
            hasSuperChat = hasSuperChat && !playbackSourceAlreadyBurned,
            filteredDanmakuCount = danmaku.size,
            rawDanmakuCount = rawDanmaku.size,
            allowSubtitleTools = allowSubtitleTools,
            subtitleEnabled = effectiveSubtitleEnabled,
            onSubtitleEnabled = { enabled -> updateSubtitleEnabled(enabled) },
            subtitleStyle = (draftSubtitleStyle ?: effectiveSubtitleStyle).sanitized(),
            onSubtitleStyleChange = { next ->
                draftSubtitleStyle = next.sanitized()
                if (!subtitleAdjusting && allowSubtitleTools) subtitleAdjusting = true
            },
            onSaveSubtitleStyle = {
                commitPendingSubtitleDraft(showToast = true)
                if (reopenClipConfirmAfterStyle) {
                    reopenClipConfirmAfterStyle = false
                    subtitleAdjusting = false
                    settingsOpen = false
                    clipConfirm = true
                }
            },
            onResetSubtitleDraft = {
                draftSubtitleStyle = effectiveSubtitleStyle
            },
            subtitleDirty = subtitleDirty,
            onOpenSubtitleManager = if (allowSubtitleTools) {
                { subtitleOpen = true }
            } else null,
            activeTab = settingsInitialTab,
            onActiveTabChange = { openSidebarTab(it) },
            onDismiss = { closeSidebar(saveSubtitleDraft = true) },
            onTextEditingChange = { settingsTextEditing = it },
        )
    }
    if (highlightsOpen) {
        com.liverec.desktop.ui.components.HighlightAnalysisDialog(files, sessionDir,
            onDismiss = { highlightsOpen = false },
            onPreview = { actionSeekTo(it.startMillis) },
            docked = true, modifier = Modifier.width(310.dp).fillMaxHeight())
    }
    }
    }

}

/** 直接以完整播放请求打开播放器，保留时光机传入的预填区间与已压制标记。 */
@Composable
fun PlayerScreen(
    request: PlaybackRequest,
    windowState: WindowState? = null,
    onBack: () -> Unit,
) {
    PlayerScreen(
        files = request.files,
        sessionDir = request.sessionDir,
        title = request.title,
        subtitle = request.subtitle,
        startAtMillis = request.startAtMillis,
        initialMarker = request.initialMarker,
        initialClipping = request.isClipping,
        initialClipStartMs = request.initialClipStartMs,
        initialClipEndMs = request.initialClipEndMs,
        sourceAlreadyBurned = request.sourceAlreadyBurned,
        allowSubtitleTools = request.allowSubtitleTools,
        windowState = windowState,
        onBack = onBack,
        demoSession = request.demoSession,
    )
}

@Composable
internal fun PlayerViewportLayout(
    topBar: @Composable () -> Unit,
    bottomBar: @Composable () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        topBar()
        // 先量出两条控制栏（含展开的密度图或切片工具），再把剩余空间交给画面和叠层。
        Box(
            modifier = Modifier.fillMaxWidth().weight(1f).clipToBounds(),
            content = content,
        )
        bottomBar()
    }
}

private class PlayerVsyncMediaState(
    val frameProvider: () -> ManagedSkiaFrame?,
    val positionProvider: () -> Long,
)

/**
 * VSync 推转拉合批泵：将视频帧与高频进度流合并为每次 `withFrameNanos` 至多 1 次原子 Snapshot 提交，
 * 严禁在 PlayerScreen 根部读取 `.value`，确保画面、弹幕、进度条与密度波形同相位零抖动刷新。
 */
@Composable
private fun rememberPlayerVsyncMediaState(
    frameFlow: StateFlow<ManagedSkiaFrame?>,
    positionMillisFlow: StateFlow<Long>,
): PlayerVsyncMediaState {
    val vsyncFrameState = remember(frameFlow) { mutableStateOf(frameFlow.value) }
    val vsyncPositionState = remember(positionMillisFlow) { mutableLongStateOf(positionMillisFlow.value) }
    val dirty = remember(frameFlow, positionMillisFlow) { AtomicBoolean(false) }
    val wake = remember(frameFlow, positionMillisFlow) { Channel<Unit>(Channel.CONFLATED) }

    LaunchedEffect(frameFlow) {
        withContext(Dispatchers.Default) {
            frameFlow.collect {
                dirty.set(true)
                wake.trySend(Unit)
            }
        }
    }
    LaunchedEffect(positionMillisFlow) {
        withContext(Dispatchers.Default) {
            positionMillisFlow.collect {
                dirty.set(true)
                wake.trySend(Unit)
            }
        }
    }
    LaunchedEffect(frameFlow, positionMillisFlow) {
        while (isActive) {
            if (!dirty.get()) {
                wake.receive()
            }
            withFrameNanos {
                dirty.set(false)
                val nextFrame = frameFlow.value
                if (vsyncFrameState.value !== nextFrame) {
                    vsyncFrameState.value = nextFrame
                }
                val nextPos = positionMillisFlow.value
                if (vsyncPositionState.longValue != nextPos) {
                    vsyncPositionState.longValue = nextPos
                }
            }
        }
    }

    return remember(vsyncFrameState, vsyncPositionState) {
        PlayerVsyncMediaState(
            frameProvider = { vsyncFrameState.value },
            positionProvider = { vsyncPositionState.longValue },
        )
    }
}

@Composable
private fun PlayerVideoLayer(
    frameProvider: () -> ManagedSkiaFrame?,
    positionProvider: () -> Long,
    positionMillisFlow: StateFlow<Long>,
    media: MediaInfo,
    danmaku: List<DanmakuItem>,
    emoteBitmaps: Map<String, ImageBitmap>,
    avatarBitmaps: Map<String, ImageBitmap> = emptyMap(),
    sessionPlatform: PlatformId?,
    danmakuEnabled: Boolean,
    superChatEnabled: Boolean,
    giftBannersEnabled: Boolean = true,
    danmakuStyle: DanmakuStyleConfig,
    chatShowSampleWhenEmpty: Boolean = false,
    superChatShowSampleWhenEmpty: Boolean = false,
    mirror: PlaybackMirrorMode,
    rotation: PlaybackRotation,
    zoom: PlaybackZoomLevel,
    nightFilter: PlaybackNightFilter,
    warmFilter: PlaybackWarmFilter,
    resizeMode: PlaybackResizeMode,
    extraBottomInsetPx: Float = 0f,
    demoFrame: ImageBitmap? = null,
    onViewportSizeChanged: (Int, Int) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    PlayerSurface(
        frame = demoFrame,
        media = media,
        positionMillis = 0L,
        danmaku = danmaku,
        emoteBitmaps = emoteBitmaps,
        avatarBitmaps = avatarBitmaps,
        sessionPlatform = sessionPlatform,
        danmakuEnabled = danmakuEnabled,
        danmakuStyle = danmakuStyle,
        mirror = mirror,
        rotation = rotation,
        zoom = zoom,
        nightFilter = nightFilter,
        warmFilter = warmFilter,
        resizeMode = resizeMode,
        skiaFrameProvider = if (demoFrame != null) null else frameProvider,
        positionMillisProvider = positionProvider,
        giftBannersEnabled = giftBannersEnabled,
        chatShowSampleWhenEmpty = chatShowSampleWhenEmpty,
        onViewportSizeChanged = onViewportSizeChanged,
        modifier = modifier,
    )
    if ((danmakuEnabled && superChatEnabled && danmakuStyle.showSuperChat && danmaku.isNotEmpty()) ||
        superChatShowSampleWhenEmpty
    ) {
        PlayerSuperChatLayer(
            items = danmaku,
            frameProvider = frameProvider,
            media = media,
            positionMillisFlow = positionMillisFlow,
            resizeMode = resizeMode,
            rotation = rotation,
            zoom = zoom,
            extraBottomInsetPx = extraBottomInsetPx,
            style = danmakuStyle,
            mirror = mirror,
            showSampleWhenEmpty = superChatShowSampleWhenEmpty,
            modifier = modifier,
        )
    }
}

@Composable
private fun PlayerSuperChatAdjustLayer(
    frameFlow: StateFlow<ManagedSkiaFrame?>,
    media: MediaInfo,
    style: DanmakuStyleConfig,
    resizeMode: PlaybackResizeMode,
    rotation: PlaybackRotation,
    zoom: PlaybackZoomLevel,
    mirror: PlaybackMirrorMode,
    onStylePreview: (DanmakuStyleConfig) -> Unit,
    onStyleCommit: (DanmakuStyleConfig) -> Unit,
    onReset: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val frameState = frameFlow.collectAsState()
    val sourceDims by remember(frameState, media.width, media.height) {
        derivedStateOf {
            val active = frameState.value
            val w = active?.width?.takeIf { it > 0 } ?: media.width
            val h = active?.height?.takeIf { it > 0 } ?: media.height
            androidx.compose.ui.unit.IntSize(w, h)
        }
    }
    BoxWithConstraints(modifier = modifier.clipToBounds()) {
        val wPx = if (constraints.hasBoundedWidth) constraints.maxWidth.toFloat() else 0f
        val hPx = if (constraints.hasBoundedHeight) constraints.maxHeight.toFloat() else 0f
        if (wPx <= 1f || hPx <= 1f) return@BoxWithConstraints
        val viewportRect = computeDanmakuViewportRect(
            containerWidthPx = wPx,
            containerHeightPx = hPx,
            videoWidth = sourceDims.width,
            videoHeight = sourceDims.height,
            resizeMode = resizeMode,
            rotation = rotation,
            zoom = zoom,
            mirror = mirror,
        )
        com.liverec.desktop.ui.components.SuperChatAdjustOverlay(
            viewportRect = viewportRect,
            style = style,
            onStylePreview = onStylePreview,
            onStyleCommit = onStyleCommit,
            onReset = onReset,
            onDone = onDone,
        )
    }
}

@Composable
private fun PlayerChatAdjustLayer(
    frameFlow: StateFlow<ManagedSkiaFrame?>,
    media: MediaInfo,
    style: DanmakuStyleConfig,
    resizeMode: PlaybackResizeMode,
    rotation: PlaybackRotation,
    zoom: PlaybackZoomLevel,
    mirror: PlaybackMirrorMode,
    onStylePreview: (DanmakuStyleConfig) -> Unit,
    onStyleCommit: (DanmakuStyleConfig) -> Unit,
    onReset: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val frameState = frameFlow.collectAsState()
    val sourceDims by remember(frameState, media.width, media.height) {
        derivedStateOf {
            val active = frameState.value
            val w = active?.width?.takeIf { it > 0 } ?: media.width
            val h = active?.height?.takeIf { it > 0 } ?: media.height
            androidx.compose.ui.unit.IntSize(w, h)
        }
    }
    BoxWithConstraints(modifier = modifier.clipToBounds()) {
        val wPx = if (constraints.hasBoundedWidth) constraints.maxWidth.toFloat() else 0f
        val hPx = if (constraints.hasBoundedHeight) constraints.maxHeight.toFloat() else 0f
        if (wPx <= 1f || hPx <= 1f) return@BoxWithConstraints
        val viewportRect = computeDanmakuViewportRect(
            containerWidthPx = wPx,
            containerHeightPx = hPx,
            videoWidth = sourceDims.width,
            videoHeight = sourceDims.height,
            resizeMode = resizeMode,
            rotation = rotation,
            zoom = zoom,
            mirror = mirror,
        )
        com.liverec.desktop.ui.components.DanmakuChatAdjustOverlay(
            viewportRect = viewportRect,
            style = style,
            onStylePreview = onStylePreview,
            onStyleCommit = onStyleCommit,
            onReset = onReset,
            onDone = onDone,
        )
    }
}

@Composable
private fun PlayerSuperChatLayer(
    items: List<DanmakuItem>,
    frameProvider: () -> ManagedSkiaFrame?,
    media: MediaInfo,
    positionMillisFlow: StateFlow<Long>,
    resizeMode: PlaybackResizeMode,
    rotation: PlaybackRotation,
    zoom: PlaybackZoomLevel,
    extraBottomInsetPx: Float,
    style: DanmakuStyleConfig,
    mirror: PlaybackMirrorMode,
    showSampleWhenEmpty: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val videoDims by remember(frameProvider, media.width, media.height) {
        derivedStateOf {
            val f = frameProvider()
            androidx.compose.ui.unit.IntSize(f?.width ?: media.width, f?.height ?: media.height)
        }
    }
    val quantizedPosition by remember(positionMillisFlow) {
        positionMillisFlow.map { (it / 250L) * 250L }.distinctUntilChanged()
    }.collectAsState(initial = (positionMillisFlow.value / 250L) * 250L)

    val safeOffsetMillis = style.sanitized().offsetMillis
    SuperChatOverlay(
        items = items,
        videoWidth = videoDims.width,
        videoHeight = videoDims.height,
        positionMillis = quantizedPosition - safeOffsetMillis,
        resizeMode = resizeMode,
        rotation = rotation,
        zoom = zoom,
        extraBottomInsetPx = extraBottomInsetPx,
        style = style,
        modifier = modifier,
        mirror = mirror,
        showSampleWhenEmpty = showSampleWhenEmpty,
    )
}

@Composable
private fun PlayerGiftBannerLayer(
    items: List<DanmakuItem>,
    precomputedBanners: List<GiftBannerEntry>,
    videoWidth: Int,
    videoHeight: Int,
    positionMillisFlow: StateFlow<Long>,
    giftIconBitmaps: Map<String, ImageBitmap>,
    sessionPlatform: PlatformId?,
    extraBottomInsetPx: Float,
    modifier: Modifier = Modifier,
    offsetMillis: Long = 0L,
    danmakuStyle: DanmakuStyleConfig = DanmakuStyleConfig(),
) {
    val quantizedPosition by remember(positionMillisFlow) {
        positionMillisFlow.map { (it / 250L) * 250L }.distinctUntilChanged()
    }.collectAsState(initial = (positionMillisFlow.value / 250L) * 250L)

    val clampedOffset = offsetMillis.coerceIn(
        DanmakuStyleConfig.MIN_OFFSET_MILLIS,
        DanmakuStyleConfig.MAX_OFFSET_MILLIS,
    )
    GiftBannerOverlay(
        items = items,
        videoWidth = videoWidth,
        videoHeight = videoHeight,
        positionMillis = quantizedPosition - clampedOffset,
        giftIconBitmaps = giftIconBitmaps,
        modifier = modifier,
        sessionPlatform = sessionPlatform,
        extraBottomInsetPx = extraBottomInsetPx,
        precomputedBanners = precomputedBanners,
        danmakuStyle = danmakuStyle,
    )
}

@Composable
private fun PlayerSubtitleLayer(
    cues: List<SubtitleCue>,
    positionMillisFlow: StateFlow<Long>,
    bottomInset: Int,
    style: SubtitleStyleConfig,
    videoWidth: Int,
    videoHeight: Int,
    resizeMode: PlaybackResizeMode,
    rotation: PlaybackRotation,
    zoom: PlaybackZoomLevel,
    adjusting: Boolean = false,
    onPositionChange: ((Float, Int) -> Unit)? = null,
) {
    // 仅在命中字幕句真正切换时才触发 SubtitleOverlay 重组，彻底消除 60fps 字幕重组。
    val subtitlePosition by remember(cues, positionMillisFlow) {
        val track = SubtitleTrack(cues)
        positionMillisFlow
            .map { pos -> pos to track.at(pos) }
            .distinctUntilChanged { old, new -> old.second == new.second }
            .map { it.first }
    }.collectAsState(initial = positionMillisFlow.value)

    com.liverec.desktop.ui.components.SubtitleOverlay(
        cues = cues,
        positionMillis = subtitlePosition,
        bottomInset = bottomInset,
        style = style,
        videoWidth = videoWidth,
        videoHeight = videoHeight,
        resizeMode = resizeMode,
        rotation = rotation,
        zoom = zoom,
        adjusting = adjusting,
        onPositionChange = onPositionChange,
    )
}

@Composable
private fun PlayerDensityStripSlot(
    timestamps: List<Long>,
    totalMillis: Long,
    positionProvider: () -> Long,
    onSeek: (Long) -> Unit,
    giftMarkers: List<GiftHighlightMarker>,
    onGiftMarkerClick: (GiftHighlightMarker) -> Unit,
    onGiftMarkerClip: (GiftHighlightMarker) -> Unit,
    modifier: Modifier = Modifier,
) {
    DanmakuDensityStrip(
        timestamps = timestamps,
        totalMillis = totalMillis,
        height = 40.dp,
        playheadMillis = null,
        playheadMillisProvider = positionProvider,
        onSeek = onSeek,
        onDarkSurface = true,
        viewportStartFraction = 0f,
        viewportEndFraction = 1f,
        giftMarkers = giftMarkers,
        onGiftMarkerClick = onGiftMarkerClick,
        onGiftMarkerClip = onGiftMarkerClip,
        modifier = modifier,
    )
}

@Composable
private fun PlayerSeekBarSlot(
    positionProvider: () -> Long,
    durationMillis: Long,
    abRepeat: com.liverec.desktop.player.PlaybackAbRepeat,
    bookmarks: List<com.liverec.desktop.player.PlaybackBookmark>,
    onSeek: (Long) -> Unit,
    giftMarkers: List<GiftHighlightMarker>,
    onGiftMarkerClick: (GiftHighlightMarker) -> Unit,
    onGiftMarkerClip: (GiftHighlightMarker) -> Unit,
) {
    PlayerSeekBar(
        positionMillis = 0L,
        durationMillis = durationMillis,
        abRepeat = abRepeat,
        bookmarks = bookmarks,
        onSeek = onSeek,
        giftMarkers = giftMarkers,
        onGiftMarkerClick = onGiftMarkerClick,
        onGiftMarkerClip = onGiftMarkerClip,
        positionMillisProvider = positionProvider,
    )
}

@Composable
private fun PlayerClipMarkBarSlot(
    picker: ClipPicker,
    positionMillisFlow: StateFlow<Long>,
    isPlaying: Boolean,
    totalMillis: Long,
    onSeek: (Long) -> Unit,
    onStepFrame: ((Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    // 播放期按 100ms 步进节流刷新时间轴避免 60fps 全条重组；暂停态全精度响应逐帧微调，按钮点击始终读取实时毫秒位置
    val displayPosition by remember(positionMillisFlow, isPlaying) {
        if (isPlaying) {
            positionMillisFlow.distinctUntilChanged { old, new -> (old / 100L) == (new / 100L) }
        } else {
            positionMillisFlow
        }
    }.collectAsState(initial = positionMillisFlow.value)
    Box(modifier = modifier.fillMaxWidth()) {
        ClipMarkBar(
            picker = picker,
            positionMillis = displayPosition,
            totalMillis = totalMillis,
            onSeek = onSeek,
            livePositionProvider = { positionMillisFlow.value },
            onStepFrame = onStepFrame,
        )
    }
}

@Composable
private fun PlayerClockSlot(
    positionMillisFlow: StateFlow<Long>,
    durationMillis: Long,
    remaining: Boolean,
    modifier: Modifier = Modifier,
) {
    // 时间码按秒显示，仅在展示秒数跳变时重组（60fps -> 1fps），同时精确对齐剩余时长边界。
    val displayPosition by remember(positionMillisFlow, durationMillis, remaining) {
        positionMillisFlow.distinctUntilChanged { old, new ->
            if (remaining) {
                ((durationMillis - old).coerceAtLeast(0L) / 1_000L) ==
                    ((durationMillis - new).coerceAtLeast(0L) / 1_000L)
            } else {
                (old / 1_000L) == (new / 1_000L)
            }
        }
    }.collectAsState(initial = positionMillisFlow.value)
    PlayerClock(
        positionMillis = displayPosition,
        durationMillis = durationMillis,
        remaining = remaining,
        modifier = modifier,
    )
}

@Composable
private fun PlayerBookmarkMenuSlot(
    bookmarks: List<com.liverec.desktop.player.PlaybackBookmark>,
    positionMillisFlow: StateFlow<Long>,
    onAddHere: () -> Unit,
    onJumpPrevious: () -> Unit,
    onJumpNext: () -> Unit,
    onExportChapters: () -> Unit,
    onSeek: (Long) -> Unit,
    onRename: (id: String, newLabel: String) -> Unit,
    onRemove: (id: String) -> Unit,
    onCloseMenu: () -> Unit,
) {
    val secondAlignedPosition by remember(positionMillisFlow) {
        positionMillisFlow.map { (it / 1_000L) * 1_000L }.distinctUntilChanged()
    }.collectAsState(initial = (positionMillisFlow.value / 1_000L) * 1_000L)
    PlayerBookmarkMenuContent(
        bookmarks = bookmarks,
        positionMillis = secondAlignedPosition,
        onAddHere = onAddHere,
        onJumpPrevious = onJumpPrevious,
        onJumpNext = onJumpNext,
        onExportChapters = onExportChapters,
        onSeek = onSeek,
        onRename = onRename,
        onRemove = onRemove,
        onCloseMenu = onCloseMenu,
    )
}

@Composable
private fun PlayerMediaInfoDialogSlot(
    title: String,
    state: PlayerState,
    positionMillisFlow: StateFlow<Long>,
    resizeMode: PlaybackResizeMode,
    mirror: PlaybackMirrorMode,
    rotation: PlaybackRotation,
    sleepTimer: PlaybackSleepTimer,
    sleepTimerLabel: String? = null,
    night: PlaybackNightFilter,
    warm: PlaybackWarmFilter,
    boostSpeed: PlaybackBoostSpeed,
    zoom: PlaybackZoomLevel,
    timeDisplay: PlaybackTimeDisplayMode,
    danmakuTotal: Int,
    danmakuEnabled: Boolean,
    danmakuStyle: DanmakuStyleConfig,
    subtitleTotal: Int,
    subtitleEnabled: Boolean,
    onDismiss: () -> Unit,
) {
    val secondAlignedPosition by remember(positionMillisFlow) {
        positionMillisFlow.map { (it / 1_000L) * 1_000L }.distinctUntilChanged()
    }.collectAsState(initial = (positionMillisFlow.value / 1_000L) * 1_000L)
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
            currentPositionMs = secondAlignedPosition,
            durationMs = state.durationMillis,
            speed = state.speed,
            repeatMode = state.repeatMode,
            resizeMode = resizeMode,
            mirrorMode = mirror,
            rotation = rotation,
            sleepTimer = sleepTimer,
            sleepTimerLabel = sleepTimerLabel,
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
            danmakuTotal = danmakuTotal,
            danmakuEnabled = danmakuEnabled,
            danmakuOpacity = DanmakuOpacity.nearestFor(danmakuStyle.opacity),
            danmakuArea = DanmakuArea.nearestFor(danmakuStyle.areaRatio),
            subtitleTotal = subtitleTotal,
            subtitleEnabled = subtitleEnabled,
            playbackEngine = state.playbackEngine,
        ),
        onDismiss = onDismiss,
    )
}

@Composable
internal fun PlayerTopBarSubtitleActions(
    allowSubtitleTools: Boolean,
    hasSubtitles: Boolean,
    subtitleEnabled: Boolean,
    subtitleAdjusting: Boolean,
    onOpenSubtitles: () -> Unit,
    onAdjustSubtitleStyle: () -> Unit,
    onToggleSubtitles: () -> Unit,
) {
    if (allowSubtitleTools) {
        PlayerPillButton(text = tr("字幕"), onClick = onOpenSubtitles, active = subtitleEnabled)
        if (hasSubtitles || subtitleEnabled) {
            Spacer(modifier = Modifier.width(4.dp))
            PlayerPillButton(
                text = tr("字幕样式"),
                onClick = onAdjustSubtitleStyle,
                active = subtitleAdjusting,
            )
        }
    }
    if (hasSubtitles) {
        if (allowSubtitleTools) Spacer(modifier = Modifier.width(4.dp))
        PlayerPillButton(
            text = if (subtitleEnabled) tr("隐藏字幕") else tr("显示字幕"),
            onClick = onToggleSubtitles,
        )
    }
}

@Composable
internal fun PlayerAiHighlightsAction(onClick: () -> Unit) {
    val availability = com.liverec.desktop.analysis.AiHighlightsAvailability
    PlayerPillButton(text = tr(availability.actionLabel),
        onClick = { if (availability.enabled) onClick() }, enabled = availability.enabled)
}

private val HUD_AB_START_REGEX = Regex("""^已标记起点 A (.+)（播到目标点再按一次定终点 B）$""")
private val HUD_AB_END_BEFORE_START_REGEX = Regex("""^终点需在起点 (.+) 之后$""")
private val HUD_AB_ENABLED_REGEX = Regex("""^AB 循环已开启：(.+) ~ (.+)$""")
private val HUD_BOOKMARK_ADDED_REGEX = Regex("""^已加标签 (.+)（共 (\d+) 个）$""")
private val HUD_BOOKMARK_UPDATED_REGEX = Regex("""^已更新标签「(.+)」$""")
private val HUD_BOOKMARK_DELETED_REGEX = Regex("""^已删除标签「(.+)」$""")
private val HUD_MARKER_LOCATED_LABELED_REGEX = Regex("""^已定位到标签「(.+)」\((.+)\)$""")
private val HUD_MARKER_LOCATED_TIME_REGEX = Regex("""^已定位到标签时刻 \((.+)\)$""")
private val HUD_MARKER_PERSIST_FAIL_REGEX = Regex("""^(新增|重命名|删除)标签失败：请检查录制目录和标签文件后重试$""")
private val ERR_DECODE_STREAM_REGEX = Regex("""^无法解码媒体流：(.+)$""")
private val ERR_PLAYER_INIT_REGEX = Regex("""^播放器初始化失败：(.+)$""")

/** 将 PlaybackController / PlaybackModel 发出的中文提示与错误按当前界面语言本地化，保持内核与单测字符串契约不变。 */
internal fun localizePlayerControllerText(language: AppLanguage, raw: String): String {
    if (language == AppLanguage.ZH_CN) return raw
    HUD_AB_START_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "已标记起点 A {0}（播到目标点再按一次定终点 B）", m.groupValues[1])
    }
    HUD_AB_END_BEFORE_START_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "终点需在起点 {0} 之后", m.groupValues[1])
    }
    HUD_AB_ENABLED_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "AB 循环已开启：{0} ~ {1}", m.groupValues[1], m.groupValues[2])
    }
    HUD_BOOKMARK_ADDED_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "已加标签 {0}（共 {1} 个）", m.groupValues[1], m.groupValues[2])
    }
    HUD_BOOKMARK_UPDATED_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "已更新标签「{0}」", m.groupValues[1])
    }
    HUD_BOOKMARK_DELETED_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "已删除标签「{0}」", m.groupValues[1])
    }
    HUD_MARKER_LOCATED_LABELED_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "已定位到标签「{0}」({1})", m.groupValues[1], m.groupValues[2])
    }
    HUD_MARKER_LOCATED_TIME_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "已定位到标签时刻 ({0})", m.groupValues[1])
    }
    HUD_MARKER_PERSIST_FAIL_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(
            language,
            "{0}标签失败：请检查录制目录和标签文件后重试",
            I18nCatalog.tr(language, m.groupValues[1]),
        )
    }
    ERR_DECODE_STREAM_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "无法解码媒体流：{0}", m.groupValues[1])
    }
    ERR_PLAYER_INIT_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "播放器初始化失败：{0}", m.groupValues[1])
    }
    return I18nCatalog.tr(language, raw)
}

/** 分段表提供原始起点；播放与切片按实际探测时长累计媒体起点。 */
internal suspend fun remapSegmentDanmakuForPlayback(
    items: List<DanmakuItem>,
    files: List<File>,
    meta: SessionMeta,
    durationOf: suspend (File) -> Long,
): List<DanmakuItem> {
    val source = SessionMediaTimeline.buildForSegments(meta, files) { 0L }
    if (source.spans.size != files.size) return items // 老录制或未知文件缺少可靠的源时间轴。

    var mediaStart = 0L
    val spans = source.spans.mapIndexed { index, span ->
        val duration = durationOf(files[index])
        if (duration <= 0L) return items
        val mediaEnd = mediaStart + duration
        span.copy(
            sourceEndMillis = span.sourceStartMillis + minOf(span.sourceDurationMillis, duration),
            mediaStartMillis = mediaStart,
            mediaEndMillis = mediaEnd,
        ).also { mediaStart = mediaEnd }
    }
    val timeline = MediaTimelineMap(spans)
    val coverageChanged = spans.size != meta.segments.size || timeline.sourceEndMillis != source.sourceEndMillis
    return if (timeline.hasGaps || coverageChanged) timeline.mapDanmakuToMedia(items) else items
}

/**
 * 截取切片区间 `[startMs, endMs)` 内的弹幕并重映射时间轴到以 0 起算。
 * 普通弹幕额外回溯 [travelMillis]，保留切入瞬间已在屏幕上滚动但尚未离开画面的弹幕。
 */
internal fun sliceDanmakuForClip(
    danmaku: List<DanmakuItem>,
    startMs: Long,
    endMs: Long,
    includeNormal: Boolean,
    includeSuperChat: Boolean,
    travelMillis: Long = DanmakuLayout.TRAVEL_MILLIS,
    includeGiftBanners: Boolean = false,
    sessionPlatform: PlatformId? = null,
): List<DanmakuItem> {
    if (startMs >= endMs) return emptyList()
    val leadWindowStart = startMs - travelMillis.coerceAtLeast(1L)
    val clipped = danmaku.mapNotNull { item ->
        when {
            item.kind == DanmakuKind.SUPER_CHAT -> {
                if (!includeSuperChat) {
                    null
                } else {
                    val effEnd = item.atMillis + SuperChatLogic.effectiveHoldMillis(item)
                    if (effEnd <= startMs || item.atMillis >= endMs) {
                        null
                    } else {
                        val cs = maxOf(item.atMillis, startMs) - startMs
                        val ce = minOf(effEnd, endMs) - startMs
                        item.copy(atMillis = cs, holdMillis = (ce - cs).coerceAtLeast(1L))
                    }
                }
            }
            item.isScrollingDanmaku(sessionPlatform) -> {
                if (includeNormal && item.atMillis > leadWindowStart && item.atMillis < endMs) {
                    item.copy(atMillis = item.atMillis - startMs)
                } else {
                    null
                }
            }
            else -> null
        }
    }
    val clippedGiftBanners = if (includeGiftBanners) {
        GiftBannerLogic.sliceBannersForClip(danmaku, startMs, endMs, sessionPlatform)
    } else {
        emptyList()
    }
    return (clipped + clippedGiftBanners).sortedBy { it.atMillis }
}
