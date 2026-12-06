package com.liverec.desktop.player

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.MarkerSource
import com.liverec.desktop.data.SessionMarker
import com.liverec.desktop.data.SessionMarkerStore
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.data.mapMarkerMediaToSourceMillis
import com.liverec.desktop.data.mapMarkerSourceToMediaMillis
import com.liverec.desktop.postprocess.MediaTimelineMap
import com.liverec.desktop.postprocess.SessionMediaTimeline
import com.liverec.desktop.translate.isWholeSessionVideo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * 播放器对外暴露的全部状态。UI 只读这个。
 *
 * [frame] 单独放一个 flow（[PlaybackController.frame]）而不是塞进来：
 * 30fps 换帧会让整个 state 变一次，控制栏、进度条、按钮全跟着重组；
 * 帧率相关的重组必须被隔离在画面那一层。
 */
data class PlayerState(
    val phase: PlaybackPhase = PlaybackPhase.IDLE,
    val positionMillis: Long = 0L,
    val durationMillis: Long = 0L,
    val media: MediaInfo = MediaInfo.EMPTY,
    val speed: Float = 1f,
    val volume: Float = 1f,
    val muted: Boolean = false,
    val segmentIndex: Int = 0,
    val segmentCount: Int = 0,
    val abRepeat: PlaybackAbRepeat = PlaybackAbRepeat(),
    val bookmarks: List<PlaybackBookmark> = emptyList(),
    val repeatMode: PlaybackRepeatMode = PlaybackRepeatMode.OFF,
    val error: String? = null,
    val hud: String? = null,
    val canSeek: Boolean = true,
    val isLive: Boolean = false,
    val isAudioOnly: Boolean = false,
) {
    val isPlaying: Boolean get() = phase == PlaybackPhase.PLAYING
    val canControl: Boolean
        get() = phase == PlaybackPhase.PLAYING ||
            phase == PlaybackPhase.PAUSED ||
            phase == PlaybackPhase.ENDED
}

/**
 * 一个播放会话的解码与调度中枢。
 *
 * ## 线程模型
 *
 * - 视频帧在 IO 协程里阻塞读，读完转 [ImageBitmap] 后投递；
 * - 音频在 [AudioOutput] 自己的线程里跑，顺带当主时钟；
 * - 状态更新走 `StateFlow`，Compose 侧 collectAsState 订阅。
 *
 * ## seek 为什么必须销毁进程
 *
 * `-ss` 是进程启动参数，改不了。所以 seek 一定是「杀掉 ffmpeg → 带新 `-ss` 重开」。
 * 杀进程会顺带打断阻塞中的 `readFrame()`，这正是我们想要的：不用另外搞中断信号。
 * 代价是 seek 有 100~300ms 的重启延迟，这也是所有基于 ffmpeg 管道的播放器的共同特征。
 */
class PlaybackController private constructor(
    private val ffmpegPath: String,
    private val playlist: List<File>,
    private val sessionDir: File?,
    private val remoteInput: MediaInput?,
) : AutoCloseable {
    constructor(ffmpegPath: String, playlist: List<File>, sessionDir: File? = null) :
        this(ffmpegPath, playlist, sessionDir, remoteInput = null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val probeProcess = MediaProbe.ProbeProcess()

    private val _state = MutableStateFlow(PlayerState(
        canSeek = remoteInput == null,
        isLive = remoteInput?.isLive == true,
        isAudioOnly = remoteInput?.isAudioOnlyHint == true,
    ))
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    private val _frame = MutableStateFlow<ImageBitmap?>(null)
    val frame: StateFlow<ImageBitmap?> = _frame.asStateFlow()

    private var source: FfmpegVideoSource? = null
    @Volatile private var audio: AudioOutput? = null
    private var openJob: Job? = null
    private var playJob: Job? = null
    private val commandMutex = Mutex()
    // 不持有此锁等待视频连接/探测；close 和 seek 必须能从另一个线程打断它们。
    private val pendingLock = Any()
    private var playRequestedSinceOpen = false // 由 pendingLock 保护

    @Volatile
    private var commandSeq: Int = 0

    @Volatile
    private var audioSpeedSeq: Int = 0

    @Volatile
    private var pendingSeekMillis: Long = 0L

    /** 每段的时长（毫秒），按 playlist 顺序累计。 */
    @Volatile
    private var segmentDurations: LongArray = LongArray(0)

    /** 每段在全局时间轴上的起点。EOF 修正时长时会整体重建，所以要 volatile。 */
    @Volatile
    private var segmentStarts: LongArray = LongArray(0)

    /** 当前段索引与段内起始位置。 */
    @Volatile
    private var segmentIndex: Int = 0

    @Volatile
    private var segmentOffsetMillis: Long = 0L

    /** 当前解码流第 0 帧在全局时间轴上的起点。只在 [prepareSegmentLocked]/[seekTo] 设定，不随暂停/变速修改。 */
    @Volatile
    internal var streamStartGlobalMillis: Long = 0L
        private set

    /** 系统兜底时钟基准（对应 [clockStartNanos]），仅在 [resetClockAt] 时随 [wallStartMediaMillis] 更新。 */
    @Volatile
    internal var clockBaseMediaMillis: Long = 0L
        private set

    private val audioProbeLock = Any()

    @Volatile
    private var speed: Float = 1f

    @Volatile
    private var paused = false

    @Volatile
    private var closed = false

    /** 每次 (重) 启动播放递增，用来让过期的播放循环安静退出。 */
    @Volatile
    private var generation: Int = 0

    /** 无音频时的时钟基准。 */
    @Volatile
    private var clockStartNanos: Long = 0L

    @Volatile
    private var clockPausedNanos: Long = 0L

    @Volatile
    private var pausedAtNanos: Long = 0L

    /**
     * 声卡时钟是否可信。
     *
     * ## 为什么需要这个开关
     *
     * `AudioSystem.getLine()` 在 Windows 上可能**打开成功但根本不消费数据**
     * （默认输出设备被禁用、切到未插入的 HDMI、或者被独占占用）。
     * 这种情况下 `SourceDataLine.longFramePosition` 永远停在 0，
     * 而视频是拿它当主时钟的 —— 结果就是每帧都判定「还没到时间」，
     * 一帧要等 500ms，90 秒的视频能播成 22 分钟。
     *
     * 所以每 1.5 秒探一次：位置前进速度不到墙钟的 1/3，就认定声卡没在真播，
     * 立刻降级到 `System.nanoTime()` 计时（画面照常走，只是没声音）。
     */
    @Volatile
    private var audioClockUsable: Boolean = true

    @Volatile
    private var audioProbePos: Long = -1L

    @Volatile
    private var audioProbeNanos: Long = 0L

    /**
     * 连续多少次探测失败才判定声卡没在真播。
     *
     * 声卡缓冲区是 400ms 的音频，刚开始播时 `longFramePosition` 会先停在 0
     * 直到缓冲区填满才开始推进。一次探测失败就降级，会把正常启动误判成故障，
     * 而降级是**永久**的（`audioClockUsable` 不再恢复）。
     */
    @Volatile
    private var audioProbeStrikes: Int = 0

    /** 时钟基准的墙钟时刻，用于把「媒体时间」换算成「什么时候该上屏」。 */
    @Volatile
    private var wallStartNanos: Long = 0L

    /** 与 [wallStartNanos] 对应的媒体时间。 */
    @Volatile
    private var wallStartMediaMillis: Long = 0L

    /** 当前段实际解出的帧数，用于 EOF 时修正 ffprobe 报错的时长。 */
    @Volatile
    private var decodedFrames: Long = 0L

    /** 跨段累计的实际时长（毫秒）。EOF 修正用。 */
    private var measuredDuration: Long = 0L

    private val sessionMarkersEnabled: Boolean = sessionDir != null && playlist.isNotEmpty() &&
        (playlist.all { it.extension.equals("flv", ignoreCase = true) } ||
            (playlist.size == 1 && isWholeSessionVideo(playlist.first())))

    @Volatile
    private var playableFiles: List<File> = playlist

    @Volatile
    private var markerCoverage = MarkerPlaybackCoverage(null, 0L)

    val files: List<File> get() = playableFiles

    // ---------------------------------------------------------------- 打开

    /** 探测并准备播放。不会自动开播，调用方随后调 [play]。 */
    fun open(startAtMillis: Long = 0L, initialMarker: PlaybackMarkerTarget? = null) {
        val inputs = remoteInput?.let { listOf(it) } ?: playlist.map { MediaInput.LocalFile(it) }
        synchronized(pendingLock) {
            if (closed) return
            if (inputs.isEmpty()) {
                _state.update { it.copy(phase = PlaybackPhase.FAILED, error = "没有可播放的文件") }
                return
            }
            val seq = ++commandSeq
            generation++
            paused = true
            playRequestedSinceOpen = false
            pendingSeekMillis = if (initialMarker == null && remoteInput?.isLive != true) startAtMillis.coerceAtLeast(0L) else 0L
            _state.update {
                it.copy(
                    phase = PlaybackPhase.PREPARING,
                    positionMillis = if (remoteInput == null) pendingSeekMillis else 0L,
                    canSeek = remoteInput == null,
                    error = null,
                )
            }
            openJob?.cancel()
            openJob = scope.launch {
                interruptActivePlayback(seq)
                commandMutex.withLock {
                    openInputsLocked(inputs, initialMarker, seq)
                }
            }
        }
    }

    private suspend fun openInputsLocked(inputs: List<MediaInput>, initialMarker: PlaybackMarkerTarget?, seq: Int) {
        val playable = ArrayList<Pair<MediaInput, MediaInfo>>(inputs.size)
        for (input in inputs) {
            if (closed || seq != commandSeq) return
            val info = probe(input)
            if (info.hasAudio || info.hasUsableVideo(input)) playable += input to info
        }
        val durations = LongArray(playable.size) { i ->
            if (playable[i].first.isLive) 0L else playable[i].second.durationMillis.coerceAtLeast(0L)
        }
        var total = 0L
        val starts = LongArray(durations.size) { i -> total.also { total += durations[i] } }
        synchronized(pendingLock) {
            if (closed || seq != commandSeq) return
            if (playable.isEmpty()) {
                _state.update {
                    it.copy(phase = PlaybackPhase.FAILED, error = "无法解码媒体流：${inputs.first().playbackName}")
                }
                return
            }
            playableFiles = playable.mapNotNull { (input) -> (input as? MediaInput.LocalFile)?.file }
            segmentStarts = starts
            segmentDurations = durations
            measuredDuration = total
        }
        reloadSessionMarkers(durations)

        val located: MarkerStart?
        val target: Long
        val index: Int
        val local: Long
        val firstInfo = playable.first().second
        synchronized(pendingLock) {
            if (closed || seq != commandSeq) return
            located = initialMarker?.let(::resolveMarkerStart)
            val requested = located?.positionMillis ?: pendingSeekMillis
            target = when {
                total > 0L -> requested.coerceIn(0L, total)
                remoteInput != null -> 0L
                else -> requested
            }
            index = resolveSegment(target)
            local = (target - starts[index]).coerceAtLeast(0L)
            _state.update {
                it.copy(
                    media = firstInfo,
                    durationMillis = total,
                    segmentCount = playable.size,
                    segmentIndex = index,
                    positionMillis = target,
                    canSeek = total > 0L,
                )
            }
        }
        AppLog.i(
            TAG,
            "打开播放列表：${playable.size} 段，总长 ${formatPlayerClock(total)}，" +
                "${firstInfo.width}x${firstInfo.height} @${"%.2f".format(Locale.ROOT, firstInfo.fps)}fps",
        )
        prepareSegmentLocked(index, local, seq)
        synchronized(pendingLock) {
            if (initialMarker != null && !closed && seq == commandSeq && _state.value.canControl) {
                val hud = when {
                    located == null -> "无法定位标签：对应片段不在当前播放列表"
                    located.label != null -> "已定位到标签「${located.label}」(${formatPlayerClock(target)})"
                    else -> "已定位到标签时刻 (${formatPlayerClock(target)})"
                }
                _state.update { it.copy(hud = hud) }
            }
        }
    }

    // ---------------------------------------------------------------- 控制

    /** 自动播放只响应这次打开的初始暂停，不能撤销用户开播之后的手动暂停。 */
    internal fun playOnInitialPause() {
        synchronized(pendingLock) {
            if (!playRequestedSinceOpen && _state.value.phase == PlaybackPhase.PAUSED) play()
        }
    }

    fun play() {
        synchronized(pendingLock) {
            if (closed) return
            val s = _state.value
            if (s.phase == PlaybackPhase.IDLE || s.phase == PlaybackPhase.FAILED || s.isPlaying) return
            playRequestedSinceOpen = true
            paused = false
            if (s.phase == PlaybackPhase.PREPARING) return
            if (s.phase == PlaybackPhase.ENDED) {
                schedulePrepareLocked(resolveSegment(0L), 0L, 0L)
                return
            }
            if (remoteInput != null) {
                val start = s.positionMillis.takeIf { s.canSeek && it < s.durationMillis } ?: 0L
                schedulePrepareLocked(0, start, start)
                return
            }

            resumeClock()
            audioProbePos = -1L
            audioProbeNanos = 0L
            _state.update { it.copy(phase = PlaybackPhase.PLAYING) }
            scope.launch {
                commandMutex.withLock {
                    if (!paused && !closed) audio?.resume()
                }
            }
        }
    }

    fun pause() {
        synchronized(pendingLock) {
            if (closed || !_state.value.isPlaying) return
            paused = true
            pauseClock()
            audioProbePos = -1L
            audioProbeNanos = 0L
            val current = currentPositionMillis()
            val pos = if (remoteInput == null) current else cappedPosition(current, _state.value.durationMillis)
            if (remoteInput != null) {
                // 不长期占着远程连接；点播从当前位置重开两路，直播回到直播边缘。
                generation++
                stopPlaybackLocked()
                resetClockAt(pos, keepPaused = true)
            } else {
                scope.launch {
                    commandMutex.withLock {
                        if (paused && !closed) audio?.pause()
                    }
                }
            }
            _state.update { it.copy(phase = PlaybackPhase.PAUSED, positionMillis = pos) }
        }
    }

    fun togglePlay() {
        if (_state.value.isPlaying) pause() else play()
    }

    /** 跳到全局时间轴上的某一点。 */
    fun seekTo(globalMillis: Long) {
        synchronized(pendingLock) {
            if (closed) return
            val s = _state.value
            // 保留本地列表未探测完成时记录初始定位的旧契约。
            if (remoteInput == null && (s.phase == PlaybackPhase.PREPARING || segmentStarts.isEmpty())) {
                val pending = globalMillis.coerceAtLeast(0L)
                pendingSeekMillis = pending
                _state.update { it.copy(positionMillis = pending) }
                return
            }
            if (!s.canSeek || s.durationMillis <= 0L || segmentStarts.isEmpty()) return

            val target = globalMillis.coerceIn(0L, s.durationMillis)
            val idx = resolveSegment(target)
            val local = (target - segmentStarts[idx]).coerceAtLeast(0L)
            AppLog.i(TAG, "seek → ${formatPlayerClock(target)}（第 ${idx + 1} 段内 ${local}ms）")
            schedulePrepareLocked(idx, local, target)
        }
    }

    private fun schedulePrepareLocked(index: Int, local: Long, target: Long) {
        val seq = ++commandSeq
        generation++
        streamStartGlobalMillis = target
        segmentOffsetMillis = local
        resetClockAt(target, keepPaused = paused)
        _state.update {
            it.copy(
                positionMillis = target,
                segmentIndex = index,
                phase = if (remoteInput == null) it.phase else PlaybackPhase.PREPARING,
            )
        }
        scope.launch {
            interruptActivePlayback(seq)
            commandMutex.withLock {
                prepareSegmentLocked(index, local, seq)
            }
        }
    }

    fun setSpeed(rate: Float) {
        if (closed) return
        // 不可 seek 的远程流无法单独在当前时刻重启音频；播放中保留原速。
        val s = _state.value
        if (remoteInput != null && !s.canSeek && s.isPlaying) return
        val safe = rate.coerceIn(0.25f, 4f)
        if (safe == speed) return
        val pos = currentPositionMillis()
        speed = safe
        resetClockAt(pos, keepPaused = paused)
        synchronized(audioProbeLock) {
            // 旧音轨已降级时，等新解码器启动后再恢复音频时钟。
            audioProbePos = -1L
            audioProbeNanos = 0L
            audioProbeStrikes = 0
        }
        _state.update { it.copy(speed = safe) }

        val speedSeq = ++audioSpeedSeq
        val expectedGen = generation
        scope.launch {
            commandMutex.withLock {
                if (closed || speedSeq != audioSpeedSeq || expectedGen != generation) return@withLock
                val a = audio ?: return@withLock
                val latestPos = currentPositionMillis()
                val localPos = (latestPos - segmentStarts.getOrElse(segmentIndex) { 0L }).coerceAtLeast(0L)
                a.setVolume(if (_state.value.muted) 0f else _state.value.volume)
                // atempo 是解码参数，改倍速只能重启音频；视频侧节奏靠 resetClockAt 与 waitUntilMediaTime 重新对齐，不能改 streamStartGlobalMillis
                a.start(localPos, safe, startPaused = paused)
                synchronized(audioProbeLock) {
                    audioClockUsable = a.available
                    audioProbePos = -1L
                    audioProbeNanos = 0L
                    audioProbeStrikes = 0
                }
            }
        }
    }

    fun setVolume(v: Float) {
        val safe = v.coerceIn(0f, 1f)
        audio?.setVolume(if (_state.value.muted) 0f else safe)
        _state.update { it.copy(volume = safe) }
    }

    fun toggleMute() {
        val next = !_state.value.muted
        audio?.setVolume(if (next) 0f else _state.value.volume)
        _state.update { it.copy(muted = next) }
    }

    /** A-B 按钮的三段式推进（标 A → 标 B → 关闭）。 */
    fun markAbRepeatStep() {
        val result = stepAbRepeat(
            currentPositionMs = currentPositionMillis(),
            totalDurationMs = _state.value.durationMillis,
            currentState = _state.value.abRepeat,
        )
        when (result) {
            is AbRepeatStepResult.StateChanged -> _state.update {
                it.copy(abRepeat = result.newState, hud = result.hudMessage)
            }

            is AbRepeatStepResult.Rejected -> _state.update { it.copy(hud = result.reason) }
        }
    }

    fun clearAbRepeat() {
        _state.update { it.copy(abRepeat = PlaybackAbRepeat(), hud = "AB 循环已关闭") }
    }

    fun addBookmarkHere() {
        addBookmarkAt(currentPositionMillis(), label = null)
    }

    fun addBookmarkHere(label: String?) {
        addBookmarkAt(currentPositionMillis(), label = label)
    }

    fun addBookmarkAt(positionMs: Long, label: String? = null) {
        if (closed) return
        if (_state.value.phase == PlaybackPhase.PREPARING) {
            _state.update { it.copy(hud = "媒体仍在加载，请稍后再打点") }
            return
        }
        val pos = positionMs.coerceAtLeast(0L)
        val chosenLabel = label?.trim()?.takeIf { it.isNotEmpty() }
        val dir = sessionDir?.takeIf { sessionMarkersEnabled }
        if (dir == null) {
            _state.update { state ->
                val next = addBookmark(state.bookmarks, pos, chosenLabel ?: nextBookmarkLabel(state.bookmarks))
                if (next === state.bookmarks) state.copy(hud = "1 秒内已打过点")
                else state.copy(bookmarks = next, hud = addedMarkerHud(pos, next.size))
            }
            return
        }
        val sourcePos = markerCoverage.sourceAt(pos)
        if (sourcePos == null) {
            _state.update { it.copy(hud = "无法保存标签：当前时刻不在录制时间轴内") }
            return
        }
        persistMarkers(dir, "新增") {
            // 按实际播放器时间防抖；磁盘里已删段的标签不占用播放器上的打点位置。
            val manualBookmarks = SessionMarkerStore.read(dir).filter { it.isManualUserMarker }
            if (playbackBookmarks(manualBookmarks).any { kotlin.math.abs(it.positionMs - pos) < 1_000L }) {
                _state.update { it.copy(hud = "1 秒内已打过点") }
                return@persistMarkers
            }
            val saved = SessionMarkerStore.add(dir, sourcePos, chosenLabel, MarkerSource.PLAYBACK)
            val bookmarks = playbackBookmarks(saved.markers)
            _state.update { it.copy(bookmarks = bookmarks, hud = addedMarkerHud(pos, bookmarks.size)) }
        }
    }

    fun renameBookmark(id: String, newLabel: String) {
        if (closed) return
        val trimmed = newLabel.trim()
        if (trimmed.isEmpty()) {
            _state.update { it.copy(hud = "标签名称不能为空") }
            return
        }
        val dir = sessionDir?.takeIf { sessionMarkersEnabled }
        if (dir == null) {
            _state.update { state ->
                val next = renameBookmark(state.bookmarks, id, trimmed)
                if (next === state.bookmarks) state else state.copy(bookmarks = next, hud = "已更新标签「$trimmed」")
            }
            return
        }
        persistMarkers(dir, "重命名") {
            val saved = SessionMarkerStore.rename(dir, id, trimmed)
            val marker = saved.target
            if (marker == null) {
                _state.update { it.copy(hud = "重命名失败：标签已不存在") }
            } else {
                val bookmarks = playbackBookmarks(saved.markers)
                _state.update { it.copy(bookmarks = bookmarks, hud = "已更新标签「${marker.label}」") }
            }
        }
    }

    fun removeBookmarkAt(id: String) {
        if (closed) return
        val dir = sessionDir?.takeIf { sessionMarkersEnabled }
        if (dir == null) {
            _state.update { state ->
                val removed = state.bookmarks.firstOrNull { it.id == id } ?: return@update state
                state.copy(bookmarks = removeBookmark(state.bookmarks, id), hud = "已删除标签「${removed.label}」")
            }
            return
        }
        persistMarkers(dir, "删除") {
            val saved = SessionMarkerStore.remove(dir, id)
            val marker = saved.target
            if (marker == null) {
                _state.update { it.copy(hud = "删除失败：标签已不存在") }
            } else {
                val bookmarks = playbackBookmarks(saved.markers)
                _state.update { it.copy(bookmarks = bookmarks, hud = "已删除标签「${marker.label}」") }
            }
        }
    }

    private fun addedMarkerHud(pos: Long, count: Int) = "已加标签 ${formatPlayerClock(pos)}（共 $count 个）"

    private fun persistMarkers(dir: File, action: String, block: () -> Unit) {
        // UI 与磁盘结果在同一个 FIFO 操作里按序发布；关闭播放器不会取消已提交操作。
        val write = SessionMarkerStore.submit(dir, block)
        write.invokeOnCompletion { failure ->
            if (failure is IOException) {
                AppLog.w(TAG, "${action}标签失败：${dir.name}", failure)
                _state.update { it.copy(hud = "${action}标签失败：请检查录制目录和标签文件后重试") }
            }
        }
    }

    private suspend fun reloadSessionMarkers(durations: LongArray) {
        val dir = sessionDir?.takeIf { sessionMarkersEnabled } ?: return
        try {
            // 等已提交的标签写入；刷新与后续变更也保持同一顺序，避免旧列表覆盖新结果。
            SessionMarkerStore.submit(dir) { if (!closed) loadSessionMarkersSync(durations) }.await()
        } catch (failure: IOException) {
            AppLog.w(TAG, "刷新播放标签失败：${dir.name}", failure)
        }
    }

    internal fun loadSessionMarkersSync(durations: LongArray? = null) {
        val dir = sessionDir?.takeIf { sessionMarkersEnabled } ?: return
        markerCoverage = resolveMarkerCoverage(dir, durations)
        val bookmarks = playbackBookmarks(SessionMarkerStore.read(dir))
        _state.update { it.copy(bookmarks = bookmarks) }
    }

    internal data class MarkerStart(val positionMillis: Long, val label: String? = null)

    /** 新打开和播放器内的标签列表共用同一投影；不要以「附近的标签」冒充请求的 ID。 */
    internal fun resolveMarkerStart(target: PlaybackMarkerTarget): MarkerStart? {
        if (!sessionMarkersEnabled) return null
        val bookmark = _state.value.bookmarks.firstOrNull { it.id == target.id }
        return if (bookmark != null) MarkerStart(bookmark.positionMs, bookmark.label)
        else markerCoverage.mediaAt(target.sourceMillis)?.let { MarkerStart(it) }
    }

    private fun playbackBookmarks(raw: List<SessionMarker>): List<PlaybackBookmark> {
        val coverage = markerCoverage
        return raw.mapNotNull { marker ->
            val mediaAt = coverage.mediaAt(marker.positionMillis) ?: return@mapNotNull null
            PlaybackBookmark(marker.id, mediaAt, marker.label, marker.createdAtMillis, marker.source)
        }.sortedWith(compareBy<PlaybackBookmark> { it.positionMs }.thenBy { it.createdAt })
    }

    internal suspend fun awaitMarkerPersistenceForTest() {
        sessionDir?.let { SessionMarkerStore.flush(it) }
    }

    private class MarkerPlaybackCoverage(
        val timeline: MediaTimelineMap?,
        val durationMillis: Long,
    ) {
        fun mediaAt(sourceMillis: Long): Long? {
            val safeSource = sourceMillis.coerceAtLeast(0L)
            val mapped = if (timeline == null) safeSource else {
                // 通用映射允许封口时间；播放器需要实际可寻址的帧，按半开区间覆盖。
                if (timeline.spans.none { span ->
                    safeSource >= span.sourceStartMillis && safeSource < span.sourceEndMillis &&
                        safeSource - span.sourceStartMillis < span.mediaDurationMillis
                }) return null
                mapMarkerSourceToMediaMillis(safeSource, timeline) ?: return null
            }
            return mapped.takeIf { durationMillis <= 0L || it < durationMillis }
        }

        fun sourceAt(mediaMillis: Long): Long? {
            val source = mapMarkerMediaToSourceMillis(mediaMillis, timeline)
            return source.takeIf { mediaAt(it) == mediaMillis }
        }
    }

    private fun resolveMarkerCoverage(dir: File, durations: LongArray?): MarkerPlaybackCoverage {
        val probedDuration = durations?.takeIf { it.all { d -> d > 0L } }?.sum() ?: 0L
        val actual = playableFiles
        if (actual.size == 1 && isWholeSessionVideo(actual.first())) {
            return MarkerPlaybackCoverage(SessionMediaTimeline.read(actual.first()), probedDuration)
        }
        val fallback = MarkerPlaybackCoverage(null, probedDuration)
        if (durations == null || durations.size != actual.size || probedDuration <= 0L) return fallback
        val meta = SessionMetaStore.read(dir) ?: return fallback
        val byName = meta.segments.associateBy { it.name }
        if (!actual.all { file -> byName[file.name]?.let { it.durationMillis > 0L } == true }) return fallback

        val source = SessionMediaTimeline.buildForSegments(meta, actual) { 0L }
        var mediaStart = 0L
        val spans = source.spans.mapIndexed { index, span ->
            val length = durations[index]
            val mediaEnd = mediaStart + length
            span.copy(
                sourceEndMillis = span.sourceStartMillis + minOf(span.sourceDurationMillis, length),
                mediaStartMillis = mediaStart,
                mediaEndMillis = mediaEnd,
            ).also { mediaStart = mediaEnd }
        }
        // 连续保留前几段也有覆盖边界，不能以 hasGaps=false 丢掉这张图。
        return MarkerPlaybackCoverage(MediaTimelineMap(spans), probedDuration)
    }

    fun jumpToBookmark(forward: Boolean) {
        val target = jumpBookmark(_state.value.bookmarks, currentPositionMillis(), forward) ?: run {
            _state.update { it.copy(hud = if (forward) "后面没有书签了" else "前面没有书签了") }
            return
        }
        seekTo(target)
    }

    fun setRepeatMode(mode: PlaybackRepeatMode) {
        _state.update { it.copy(repeatMode = mode) }
    }

    /** 相对当前位置快进/快退 [deltaMillis]（负数为后退）。 */
    fun nudge(deltaMillis: Long) {
        val from = currentPositionMillis()
        AppLog.i(TAG, "nudge ${deltaMillis}ms，从 ${formatPlayerClock(from)}")
        seekTo(from + deltaMillis)
    }

    fun consumeHud() {
        _state.update { it.copy(hud = null) }
    }

    override fun close() {
        synchronized(pendingLock) {
            if (closed) return
            closed = true
            commandSeq++
            audioSpeedSeq++
            generation++
            scope.cancel()
            openJob = null
            probeProcess.close()
            stopPlaybackLocked()
            _frame.value = null
            while (pendingClose.isNotEmpty()) {
                runCatching { pendingClose.removeFirst().close() }
            }
        }
    }

    fun release() = close()

    private fun interruptActivePlayback(seq: Int) {
        synchronized(pendingLock) {
            if (!closed && seq == commandSeq) stopPlaybackLocked()
        }
    }

    private fun stopPlaybackLocked() {
        playJob?.cancel()
        playJob = null
        source?.stop()
        source = null
        audio?.release()
        audio = null
    }

    // ---------------------------------------------------------------- 内部

    private fun resolveSegment(globalMillis: Long): Int {
        if (segmentStarts.isEmpty()) return 0
        var idx = 0
        for (i in segmentStarts.indices) {
            if (globalMillis >= segmentStarts[i]) idx = i else break
        }
        return idx
    }

    private suspend fun probe(input: MediaInput): MediaInfo = runInterruptible(Dispatchers.IO) {
        MediaProbe.probeInput(ffmpegPath, input, probeProcess)
    }

    private fun MediaInfo.hasUsableVideo(input: MediaInput): Boolean =
        hasVideo && (!input.isRemote || width > 0 && height > 0)

    /** 启动第 [index] 段，从段内 [localMillis] 开始解码。需在 [commandMutex] 内调用。 */
    private suspend fun prepareSegmentLocked(index: Int, localMillis: Long, expectedSeq: Int) {
        if (closed || expectedSeq != commandSeq) return
        val input = remoteInput ?: playableFiles.getOrNull(index)?.let { MediaInput.LocalFile(it) } ?: return
        // 远程 VOD seek 只重启两路解码，不重复下载探测数据。
        val info = if (input.isRemote) _state.value.media else probe(input)
        val hasVideo = info.hasUsableVideo(input)
        val videoSource: FfmpegVideoSource?
        val output: AudioOutput?
        synchronized(pendingLock) {
            if (closed || expectedSeq != commandSeq) return
            stopPlaybackLocked()
            if (!hasVideo && !info.hasAudio) {
                _state.update {
                    it.copy(phase = PlaybackPhase.FAILED, error = "无法解码媒体流：${input.playbackName}")
                }
                return
            }

            segmentIndex = index
            segmentOffsetMillis = localMillis
            streamStartGlobalMillis = segmentStarts.getOrElse(index) { 0L } + localMillis
            decodedFrames = 0L
            val atRemoteEnd = input.isRemote && _state.value.canSeek && localMillis >= _state.value.durationMillis
            if (input.isRemote && (paused || atRemoteEnd)) {
                // 远程准备/暂停定位只登记位置；开播时视频和音频从这一点一起拉流。
                resetClock(keepPaused = true)
                publishPreparedState(info, index, hasVideo, if (paused) PlaybackPhase.PAUSED else PlaybackPhase.ENDED)
                return
            }

            videoSource = if (hasVideo) FfmpegVideoSource(ffmpegPath, input, info) else null
            output = if (info.hasAudio) AudioOutput(ffmpegPath, input) else null
            // 在 start 之前登记，close/seek 可终止仍在等远程输入的视频进程。
            source = videoSource
            audio = output
        }

        videoSource?.start(localMillis)
        synchronized(pendingLock) {
            if (closed || expectedSeq != commandSeq) return
            output?.setVolume(if (_state.value.muted) 0f else _state.value.volume)
            // 视频帧已在管道等待，音频从相同位置起播并作为两路的主时钟。
            output?.start(localMillis, speed, startPaused = paused)
            audioClockUsable = true
            resetClock(keepPaused = paused)
            val token = ++generation
            publishPreparedState(info, index, hasVideo, if (paused) PlaybackPhase.PAUSED else PlaybackPhase.PLAYING)
            if (!closed && generation == token) startLoop(videoSource, info, token)
        }
    }

    private fun publishPreparedState(info: MediaInfo, index: Int, hasVideo: Boolean, phase: PlaybackPhase) {
        _state.update { it.copy(media = info, segmentIndex = index, phase = phase, isAudioOnly = !hasVideo && info.hasAudio) }
    }

    private fun startLoop(videoSource: FfmpegVideoSource?, info: MediaInfo, myGeneration: Int) {
        playJob = scope.launch {
            if (videoSource == null) {
                runAudioOnlyLoop(info, myGeneration)
                return@launch
            }
            val fps = if (info.fps > 1.0) info.fps else 30.0
            var frameIndex = 0L
            val frameDurationMs = 1000.0 / fps
            val loopStreamStart = streamStartGlobalMillis
            AppLog.i(TAG, "loop-start gen=$myGeneration fps=$fps base=$loopStreamStart")

            while (!closed && myGeneration == generation) {
                val bytes = videoSource.readFrame()
                if (bytes == null) {
                    AppLog.i(TAG, "loop-eof gen=$myGeneration frames=$frameIndex closed=$closed gen_now=$generation")
                    break
                }

                // 暂停状态下：先投递第一帧（frameIndex == 0）避免黑屏，之后再在下一帧阻塞挂起
                if (frameIndex > 0L) {
                    while (paused && !closed && myGeneration == generation) {
                        delay(16)
                    }
                    if (closed || myGeneration != generation) return@launch

                    val targetGlobal = computeFrameGlobalMillis(loopStreamStart, frameIndex, frameDurationMs)
                    val clock = currentPositionMillis()
                    val behind = targetGlobal - clock

                    if (behind > 0L) {
                        // 媒体时间差 ÷ 倍速 = 真实要等的墙钟时间
                        waitUntilMediaTime(targetGlobal, myGeneration)
                        while (paused && !closed && myGeneration == generation) {
                            delay(16)
                        }
                        if (closed || myGeneration != generation) return@launch
                    } else if (behind < -250L) {
                        // 落后超过 250ms：直接丢这一帧，别让积压滚雪球
                        frameIndex++
                        continue
                    }
                }

                frameIndex++
                synchronized(pendingLock) {
                    if (closed || myGeneration != generation) return@launch
                    runCatching { publishFrame(bytes, info.width, info.height) }.onFailure {
                        if (frameIndex == 1L) AppLog.w(TAG, "生成播放画面失败：${it.message}")
                    }
                    if (closed || myGeneration != generation) return@launch
                    decodedFrames = frameIndex
                    val next = computeFrameGlobalMillis(loopStreamStart, frameIndex, frameDurationMs)
                    _state.update {
                        it.copy(
                            positionMillis = if (remoteInput == null) next else cappedPosition(next, it.durationMillis),
                            phase = if (paused) PlaybackPhase.PAUSED else PlaybackPhase.PLAYING,
                        )
                    }
                }

                applyAbRepeatIfNeeded(myGeneration)
                if (frameIndex == 1L && paused) {
                    while (paused && !closed && myGeneration == generation) {
                        delay(16)
                    }
                    if (closed || myGeneration != generation) return@launch
                }
            }

            if (myGeneration == generation && !closed) {
                onSegmentEnded(info, frameIndex, fps, myGeneration)
            }
        }
    }

    private suspend fun runAudioOnlyLoop(info: MediaInfo, myGeneration: Int) {
        while (!closed && myGeneration == generation) {
            delay(if (remoteInput == null) 200L else 50L)
            val ended = synchronized(pendingLock) {
                if (closed || myGeneration != generation) return
                if (paused) return@synchronized false
                val pos = currentPositionMillis()
                val segEnd = segmentStarts.getOrElse(segmentIndex) { 0L } + segmentDurations.getOrElse(segmentIndex) { 0L }
                _state.update { it.copy(positionMillis = if (remoteInput == null) pos else cappedPosition(pos, segEnd)) }
                val audioDone = remoteInput != null && (audio?.isExhausted == true || audio?.failedBeforeSamples == true)
                (segEnd > 0L && pos >= segEnd) || audioDone
            }
            if (ended) break
            if (!paused) applyAbRepeatIfNeeded(myGeneration)
        }
        onSegmentEnded(info, 0L, 30.0, myGeneration)
    }

    private fun cappedPosition(pos: Long, end: Long): Long = if (end > 0L) minOf(pos, end) else pos

    private fun onRemoteEnded(myGeneration: Int, frames: Long) {
        synchronized(pendingLock) {
            if (closed || myGeneration != generation) return
            val s = _state.value
            val failed = if (s.isAudioOnly) audio?.failedBeforeSamples == true else frames == 0L
            if (!failed && s.canSeek && s.repeatMode != PlaybackRepeatMode.OFF) {
                schedulePrepareLocked(0, 0L, 0L)
                return
            }
            stopPlaybackLocked()
            val end = if (!failed && s.durationMillis > 0L) s.durationMillis else s.positionMillis
            resetClockAt(end, keepPaused = true)
            _state.update {
                it.copy(
                    phase = if (failed) PlaybackPhase.FAILED else PlaybackPhase.ENDED,
                    positionMillis = end,
                    error = if (failed) "远程媒体解码未输出数据" else null,
                )
            }
        }
    }

    /** 到 EOF：先修正本地录制分段的时长，再决定切段、循环还是收尾。 */
    private suspend fun onSegmentEnded(info: MediaInfo, frames: Long, fps: Double, myGeneration: Int) {
        if (remoteInput != null) {
            onRemoteEnded(myGeneration, frames)
            return
        }
        if (closed || myGeneration != generation) return
        val actualLocal = computeActualSegmentDurationMillis(
            segmentOffsetMillis = segmentOffsetMillis,
            decodedFrames = frames,
            fps = fps,
            declaredMillis = info.durationMillis,
            hasVideo = info.hasVideo,
        )
        val declaredLocal = info.durationMillis
        if (info.hasVideo && actualLocal > declaredLocal + 500L) {
            synchronized(pendingLock) {
                if (closed || myGeneration != generation) return
                // 直播 FLV 的容器时长常年偏短，以实际解出来的帧数为准
                val delta = actualLocal - declaredLocal
                segmentDurations[segmentIndex] = actualLocal
                measuredDuration += delta
                var acc = 0L
                segmentStarts = LongArray(segmentDurations.size) { i -> acc.also { acc += segmentDurations[i] } }
                AppLog.w(TAG, "第 ${segmentIndex + 1} 段实际时长 ${actualLocal}ms，修正容器报的 ${declaredLocal}ms")
                _state.update { it.copy(durationMillis = acc, canSeek = acc > 0L) }
            }
            if (!closed) reloadSessionMarkers(segmentDurations)
        }

        val hasNext = segmentIndex < playableFiles.lastIndex
        val repeat = _state.value.repeatMode
        when {
            repeat == PlaybackRepeatMode.ONE && playableFiles.size > 1 -> {
                commandMutex.withLock {
                    val seq = commandSeq
                    if (!closed && myGeneration == generation) {
                        paused = false
                        prepareSegmentLocked(segmentIndex, 0L, seq)
                    }
                }
            }

            hasNext -> {
                val next = segmentIndex + 1
                commandMutex.withLock {
                    val seq = commandSeq
                    if (!closed && myGeneration == generation) prepareSegmentLocked(next, 0L, seq)
                }
            }

            repeat == PlaybackRepeatMode.ONE || repeat == PlaybackRepeatMode.ALL -> {
                commandMutex.withLock {
                    val seq = commandSeq
                    if (!closed && myGeneration == generation) {
                        paused = false
                        prepareSegmentLocked(0, 0L, seq)
                    }
                }
            }

            else -> synchronized(pendingLock) {
                if (closed || myGeneration != generation) return
                stopPlaybackLocked()
                resetClockAt(_state.value.durationMillis, keepPaused = true)
                _state.update { it.copy(phase = PlaybackPhase.ENDED, positionMillis = it.durationMillis) }
            }
        }
    }

    /** 越过 B 点时回跳 A。 */
    private fun applyAbRepeatIfNeeded(myGeneration: Int) {
        if (!_state.value.abRepeat.isActive) return
        synchronized(pendingLock) {
            if (closed || myGeneration != generation || !_state.value.canSeek) return
            checkAbRepeatLoopTarget(currentPositionMillis(), _state.value.abRepeat)?.let(::seekTo)
        }
    }

    // ---------------------------------------------------------------- 时钟

    private fun resetClock(keepPaused: Boolean = false) {
        resetClockAt(streamStartGlobalMillis, keepPaused)
        synchronized(audioProbeLock) {
            audioProbePos = -1L
            audioProbeNanos = 0L
            // 每一段 / 每一次 seek 都是新的声卡生命周期，失败计数必须归零。
            // 不然上一段攒下的 2 次失败会让这一段第一次探测就判死。
            audioProbeStrikes = 0
        }
    }

    /** 把系统时钟的基准挪到 [globalMillis]，用于音频降级与暂停/倍速同步；不修改 [streamStartGlobalMillis]。 */
    private fun resetClockAt(globalMillis: Long, keepPaused: Boolean = false) {
        val now = System.nanoTime()
        clockBaseMediaMillis = globalMillis
        clockStartNanos = now
        clockPausedNanos = 0L
        pausedAtNanos = if (keepPaused) now else 0L
        wallStartNanos = now
        wallStartMediaMillis = globalMillis
    }

    /**
     * 等到媒体时间 [mediaMillis] 该上屏的那一刻。
     *
     * 每次循环重新读取 [wallStartMediaMillis] / [wallStartNanos] / [speed]，
     * 保证等待期间中途切倍速或恢复播放立刻生效而不过睡。
     */
    private fun waitUntilMediaTime(mediaMillis: Long, myGeneration: Int) {
        while (!closed && myGeneration == generation && !paused) {
            val curSpeed = speed.coerceAtLeast(0.25f)
            val remain = if (remoteInput != null) {
                // 两路网络输入的启动延迟可能不同；声卡可信时不提前按墙钟投递画面。
                ((mediaMillis - currentPositionMillis()) * 1_000_000.0 / curSpeed).toLong()
            } else {
                val audioLocal = audioClockMillis()
                if (audioLocal != null && segmentStarts.getOrElse(segmentIndex) { 0L } + audioLocal >= mediaMillis) return
                val deltaMedia = mediaMillis - wallStartMediaMillis
                wallStartNanos + (deltaMedia * 1_000_000.0 / curSpeed).toLong() - System.nanoTime()
            }
            if (remain <= 0L) return
            if (remain > 2_000_000L) {
                // 粗睡。被中断也无所谓，下一轮会重新算剩余时间
                runCatching { Thread.sleep(1) }
            } else {
                Thread.onSpinWait()
            }
        }
    }

    private fun pauseClock() {
        if (pausedAtNanos == 0L) {
            pausedAtNanos = System.nanoTime()
        }
    }

    private fun resumeClock() {
        if (pausedAtNanos > 0L) {
            val pausedFor = System.nanoTime() - pausedAtNanos
            clockPausedNanos += pausedFor
            // 墙钟基准整体后移，否则恢复播放后会以为「已经过了这么久」而疯狂丢帧
            wallStartNanos += pausedFor
            pausedAtNanos = 0L
        }
    }

    /**
     * 当前播放位置（全局时间轴）。
     *
     * 有声卡且声卡真的在走，就以声卡为准——它不会被 GC 卡住，也不会因为
     * 界面卡顿而跳；否则退回 `nanoTime`，并扣掉暂停期间流逝的时间。
     */
    private fun currentPositionMillis(): Long {
        val audioLocal = audioClockMillis()
        if (audioLocal != null) {
            return segmentStarts.getOrElse(segmentIndex) { 0L } + audioLocal
        }
        if (clockStartNanos == 0L) {
            return _state.value.positionMillis
        }
        val now = if (pausedAtNanos > 0L) pausedAtNanos else System.nanoTime()
        val elapsed = now - clockStartNanos - clockPausedNanos
        val mediaElapsed = (elapsed / 1_000_000.0 * speed).toLong()
        return clockBaseMediaMillis + mediaElapsed
    }

    /** 取声卡时钟；不可信时返回 null 并永久降级。 */
    private fun audioClockMillis(): Long? {
        val a = audio ?: return null
        if (!audioClockUsable) return null

        synchronized(audioProbeLock) {
            if (!audioClockUsable || audio !== a) return null
            val local = a.positionMillis
            if (!a.available) {
                // 从音频位置续计，不把等待首批采样的时间算成播放进度。
                resetClockAt(segmentStarts.getOrElse(segmentIndex) { 0L } + local, keepPaused = paused)
                audioClockUsable = false
                return null
            }
            if (paused) return local
            val now = System.nanoTime()
            if (remoteInput != null && a.isExhausted) {
                // DASH 的音轨可能比视频短，续上最后的音频时钟，不等健康探测超时。
                audioClockUsable = false
                resetClockAt(segmentStarts.getOrElse(segmentIndex) { 0L } + local)
                return null
            }
            if (audioProbePos < 0L) {
                audioProbePos = local
                audioProbeNanos = now
                return local
            }

            val wallElapsed = (now - audioProbeNanos) / 1_000_000L
            if (wallElapsed >= AUDIO_PROBE_WINDOW_MILLIS) {
                val advanced = local - audioProbePos
                if (!isAudioClockProgressHealthy(advanced, wallElapsed, speed)) {
                    audioProbeStrikes++
                    if (audioProbeStrikes >= AUDIO_PROBE_STRIKES_TO_FAIL) {
                        audioClockUsable = false
                        AppLog.w(
                            TAG,
                            "音频时钟连续 ${audioProbeStrikes} 次只前进 ${advanced}ms / ${wallElapsed}ms (speed=$speed)，" +
                                "声卡确实没在真播，改用系统时钟",
                        )
                        // 用系统时钟续上，避免位置倒退回 0（仅更新 clockBaseMediaMillis）
                        resetClockAt(segmentStarts.getOrElse(segmentIndex) { 0L } + local, keepPaused = paused)
                        return null
                    }
                } else {
                    audioProbeStrikes = 0
                }
                audioProbePos = local
                audioProbeNanos = now
            }
            return local
        }
    }

    /**
     * 最近几帧的 Skia Image，用于延迟释放。
     *
     * ## 为什么必须手动关
     *
     * Skia 的像素内存是 native 内存，JVM 的 GC 看不见它。每帧 1280×720×4 = 2.7MB，
     * 30fps 就是 83MB/s —— 不手动 close，播 90 秒就能把进程吃到 1GB 以上，
     * 播一场 30 分钟的直播必然崩。
     *
     * ## 为什么留 5 帧再关
     *
     * Compose Desktop 在独立的渲染线程上取帧绘制。刚换上去的帧如果立刻把上一帧关掉，
     * 渲染线程可能正在画它，会踩到已释放内存（表现为花屏或进程直接挂）。
     * 留 5 帧（约 160ms）的缓冲，足够渲染线程把旧帧用完。
     */
    private val pendingClose = ArrayDeque<Image>()

    /** 需持有 [pendingLock]，避免 close 后发布已经释放的帧。 */
    private fun publishFrame(bytes: ByteArray, width: Int, height: Int) {
        val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
        val image = Image.makeRaster(info, bytes, width * 4)
        val bitmap = try {
            image.toComposeImageBitmap()
        } catch (e: Throwable) {
            image.close()
            throw e
        }
        while (pendingClose.size >= 5) {
            runCatching { pendingClose.removeFirst().close() }
        }
        pendingClose.addLast(image)
        _frame.value = bitmap
    }

    companion object {
        /** 与本地构造方式一致：由调用方调用 open() 探测，play() 开始播放。 */
        fun forMediaInput(ffmpegPath: String, input: MediaInput): PlaybackController = when (input) {
            is MediaInput.LocalFile -> PlaybackController(ffmpegPath, listOf(input.file))
            is MediaInput.RemoteSingle, is MediaInput.RemoteDash -> PlaybackController(ffmpegPath, emptyList(), null, input)
        }

        private const val TAG = "PlaybackController"

        /**
         * 音频时钟健康探测的窗口。
         *
         * 旧值 1500ms 太短：声卡缓冲区本身就有 400ms，加上 ffmpeg 子进程启动
         * 到吐出第一块 PCM 的 100~300ms，1.5 秒内看到的“只前进 400ms”
         * 是**正常启动**，不是故障。拉到 3 秒能跨过这段。
         */
        const val AUDIO_PROBE_WINDOW_MILLIS = 3_000L

        /** 连续多少次探测失败才判死。一次就判会把正常启动误判成故障。 */
        const val AUDIO_PROBE_STRIKES_TO_FAIL = 3
    }
}

internal fun computeFrameGlobalMillis(
    streamStartGlobalMillis: Long,
    frameIndex: Long,
    frameDurationMs: Double,
): Long = streamStartGlobalMillis + (frameIndex * frameDurationMs).toLong()

internal fun isAudioClockProgressHealthy(
    advancedMs: Long,
    wallElapsedMs: Long,
    speed: Float,
): Boolean {
    val minExpected = (wallElapsedMs * speed.coerceAtLeast(0.25f) / 3.0).toLong().coerceAtLeast(50L)
    return advancedMs >= minExpected
}

internal fun computeActualSegmentDurationMillis(
    segmentOffsetMillis: Long,
    decodedFrames: Long,
    fps: Double,
    declaredMillis: Long,
    hasVideo: Boolean,
): Long = if (hasVideo && decodedFrames > 0L && fps > 0.0) {
    segmentOffsetMillis + (decodedFrames * 1000.0 / fps).toLong()
} else {
    declaredMillis
}
