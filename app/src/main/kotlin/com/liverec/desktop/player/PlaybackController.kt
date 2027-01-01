package com.liverec.desktop.player

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.WindowsTimerPrecision
import com.liverec.desktop.data.MarkerSource
import com.liverec.desktop.data.SessionMarker
import com.liverec.desktop.data.SessionMarkerStore
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.data.mapMarkerMediaToSourceMillis
import com.liverec.desktop.data.mapMarkerSourceToMediaMillis
import com.liverec.desktop.postprocess.MediaTimelineMap
import com.liverec.desktop.postprocess.SessionMediaTimeline
import com.liverec.desktop.translate.isWholeSessionVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport
import javax.swing.SwingUtilities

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
    val playbackEngine: PlaybackEngineKind = PlaybackEngineKind.NONE,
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

    /** 高频播放进度流（逐帧更新），供进度条、时间码、弹幕层、波形图播放头等局部订阅，避免每帧重组整个页面。 */
    private val _positionMillisFlow = MutableStateFlow(0L)
    val positionMillisFlow: StateFlow<Long> = _positionMillisFlow.asStateFlow()

    private val _frame = MutableStateFlow<ManagedSkiaFrame?>(null)
    val frame: StateFlow<ManagedSkiaFrame?> = _frame.asStateFlow()

    private var source: FfmpegVideoSource? = null
    @Volatile private var audio: AudioOutput? = null
    @Volatile private var mpvEngine: LibMpvPlaybackEngine? = null
    @Volatile private var mpvLoadSeq: Long = 0L
    @Volatile private var mpvReadyToken: Long = -1L
    @Volatile private var mpvLoading: Boolean = false
    @Volatile private var mpvFallbackToFfmpeg: Boolean = false
    @Volatile private var mpvViewportWidthPx: Int = 0
    @Volatile private var mpvViewportHeightPx: Int = 0
    private var openJob: Job? = null
    private var playJob: Job? = null
    private val commandMutex = Mutex()
    // 不持有此锁等待视频连接/探测/Skia 拷帧；close 和 seek 必须能从另一个线程即时打断它们。
    private val pendingLock = Any()
    private val cleanupLock = Any()
    private val inFlightCleanups = LinkedHashSet<Future<*>>()
    private var playRequestedSinceOpen = false // 由 pendingLock 保护
    @Volatile private var lastStateSyncNanos: Long = 0L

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

    /** 与 [playableFiles] 一一对应的分段探测结果缓存，避免 seek/nudge/AB循环/切段重复触发 ffprobe。 */
    @Volatile
    private var playableInfos: List<MediaInfo> = emptyList()

    @Volatile
    private var markerCoverage = MarkerPlaybackCoverage(null, 0L)

    val files: List<File> get() = playableFiles

    /** 仅测试用探测替换钩子，生产环境恒为 null。 */
    @Volatile
    internal var probeOverrideForTest: (suspend (MediaInput) -> MediaInfo)? = null

    // ---------------------------------------------------------------- 打开

    /** 探测并准备播放。不会自动开播，调用方随后调 [play]。 */
    fun open(startAtMillis: Long = 0L, initialMarker: PlaybackMarkerTarget? = null) {
        val inputs = remoteInput?.let { listOf(it) } ?: playlist.map { MediaInput.LocalFile(it) }
        synchronized(pendingLock) {
            if (closed) {
                AppLog.w(TAG, "忽略已关闭控制器的打开请求：${inputs.firstOrNull()?.playbackName ?: "空列表"}")
                return
            }
            if (inputs.isEmpty()) {
                AppLog.w(TAG, "打开播放列表失败：文件列表为空")
                _state.update { it.copy(phase = PlaybackPhase.FAILED, error = "没有可播放的文件") }
                return
            }
            val firstName = inputs.first().playbackName
            AppLog.i(TAG, "开始打开播放列表：${inputs.size} 项，首项=$firstName")
            val seq = ++commandSeq
            generation++
            mpvLoadSeq++
            mpvReadyToken = -1L
            mpvLoading = false
            mpvFallbackToFfmpeg = false
            val staleMpv = mpvEngine
            mpvEngine = null
            staleMpv?.let { eng ->
                eng.cancelPendingLoad(Long.MAX_VALUE)
                eng.setPaused(true)
                submitCleanupTask { runCatching { eng.close() } }
            }
            paused = true
            playRequestedSinceOpen = false
            pendingSeekMillis = if (initialMarker == null && remoteInput?.isLive != true) startAtMillis.coerceAtLeast(0L) else 0L
            val initialPos = if (remoteInput == null) pendingSeekMillis else 0L
            segmentDurations = LongArray(0)
            segmentStarts = LongArray(0)
            segmentIndex = 0
            segmentOffsetMillis = 0L
            measuredDuration = 0L
            playableFiles = playlist
            playableInfos = emptyList()
            markerCoverage = MarkerPlaybackCoverage(null, 0L)
            _positionMillisFlow.value = initialPos
            lastStateSyncNanos = System.nanoTime()
            _state.update {
                it.copy(
                    phase = PlaybackPhase.PREPARING,
                    media = MediaInfo.EMPTY,
                    durationMillis = 0L,
                    segmentIndex = 0,
                    segmentCount = 0,
                    positionMillis = initialPos,
                    canSeek = remoteInput == null,
                    isAudioOnly = remoteInput?.isAudioOnlyHint == true,
                    playbackEngine = PlaybackEngineKind.NONE,
                    error = null,
                )
            }
            openJob?.cancel()
            openJob = launchGuardedCommand(seq, firstName, actionLabel = "打开播放列表") {
                openInputsLocked(inputs, initialMarker, seq)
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
                AppLog.w(TAG, "探测未发现可播放音视频流：${inputs.first().playbackName}")
                _state.update {
                    it.copy(phase = PlaybackPhase.FAILED, error = "无法解码媒体流：${inputs.first().playbackName}")
                }
                return
            }
            playableFiles = playable.mapNotNull { (input) -> (input as? MediaInput.LocalFile)?.file }
            playableInfos = playable.map { it.second }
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
            _positionMillisFlow.value = target
            lastStateSyncNanos = System.nanoTime()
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

    /** 上报播放器视口物理像素尺寸，供进程内 libmpv 按窗口自适应调整输出分辨率。 */
    fun updateViewportSize(widthPx: Int, heightPx: Int) {
        if (widthPx <= 0 || heightPx <= 0) return
        mpvViewportWidthPx = widthPx
        mpvViewportHeightPx = heightPx
        mpvEngine?.updateViewportSize(widthPx, heightPx)
    }

    fun play() {
        synchronized(pendingLock) {
            if (closed) return
            val s = _state.value
            if (s.phase == PlaybackPhase.IDLE || s.phase == PlaybackPhase.FAILED || s.isPlaying) return
            playRequestedSinceOpen = true
            paused = false
            if (s.phase == PlaybackPhase.PREPARING) return
            val activeMpv = mpvEngine
            if (activeMpv != null && remoteInput == null && !mpvFallbackToFfmpeg && !mpvLoading && mpvReadyToken == mpvLoadSeq) {
                if (s.phase == PlaybackPhase.ENDED) {
                    if (playableFiles.size <= 1) {
                        streamStartGlobalMillis = 0L
                        segmentOffsetMillis = 0L
                        resetClockAt(0L, keepPaused = false)
                        _positionMillisFlow.value = 0L
                        lastStateSyncNanos = System.nanoTime()
                        _state.update { it.copy(phase = PlaybackPhase.PLAYING, positionMillis = 0L) }
                        activeMpv.seekLocal(0L)
                        activeMpv.setPaused(false)
                    } else {
                        schedulePrepareLocked(resolveSegment(0L), 0L, 0L)
                    }
                    return
                }
                resumeClock()
                _state.update { it.copy(phase = PlaybackPhase.PLAYING) }
                activeMpv.setPaused(false)
                return
            }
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
            val activeMpv = mpvEngine
            if (activeMpv != null && remoteInput == null && !mpvFallbackToFfmpeg && !mpvLoading && mpvReadyToken == mpvLoadSeq) {
                activeMpv.setPaused(true)
                val pos = cappedPosition(
                    segmentStarts.getOrElse(segmentIndex) { 0L } + activeMpv.currentLocalMillis(),
                    _state.value.durationMillis,
                )
                resetClockAt(pos, keepPaused = true)
                _positionMillisFlow.value = pos
                lastStateSyncNanos = System.nanoTime()
                _state.update { it.copy(phase = PlaybackPhase.PAUSED, positionMillis = pos) }
                return
            }
            val current = currentPositionMillis()
            val pos = if (remoteInput == null) current else cappedPosition(current, _state.value.durationMillis)
            if (remoteInput != null) {
                // 不长期占着远程连接；点播从当前位置重开两路，直播回到直播边缘。
                generation++
                enqueueDetachedCleanup(detachPlaybackLocked())
                resetClockAt(pos, keepPaused = true)
            } else {
                scope.launch {
                    commandMutex.withLock {
                        if (paused && !closed) audio?.pause()
                    }
                }
            }
            _positionMillisFlow.value = pos
            lastStateSyncNanos = System.nanoTime()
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
                _positionMillisFlow.value = pending
                lastStateSyncNanos = System.nanoTime()
                _state.update { it.copy(positionMillis = pending) }
                return
            }
            if (!s.canSeek || s.durationMillis <= 0L || segmentStarts.isEmpty()) return

            val target = globalMillis.coerceIn(0L, s.durationMillis)
            val idx = resolveSegment(target)
            val local = (target - segmentStarts[idx]).coerceAtLeast(0L)
            val activeMpv = mpvEngine
            if (activeMpv != null &&
                remoteInput == null &&
                !mpvFallbackToFfmpeg &&
                !mpvLoading &&
                mpvReadyToken == mpvLoadSeq &&
                idx == segmentIndex &&
                s.phase != PlaybackPhase.PREPARING &&
                s.phase != PlaybackPhase.IDLE
            ) {
                // 同段零重启毫秒级 seek，不再销毁/重建子进程。
                streamStartGlobalMillis = target
                segmentOffsetMillis = local
                resetClockAt(target, keepPaused = paused)
                _positionMillisFlow.value = target
                lastStateSyncNanos = System.nanoTime()
                val nextPhase = if (s.phase == PlaybackPhase.ENDED) {
                    if (paused) PlaybackPhase.PAUSED else PlaybackPhase.PLAYING
                } else {
                    s.phase
                }
                _state.update { it.copy(positionMillis = target, segmentIndex = idx, phase = nextPhase) }
                activeMpv.seekLocal(local, exact = true)
                return
            }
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
        _positionMillisFlow.value = target
        lastStateSyncNanos = System.nanoTime()
        _state.update {
            it.copy(
                positionMillis = target,
                segmentIndex = index,
                phase = if (remoteInput == null) it.phase else PlaybackPhase.PREPARING,
            )
        }
        val targetName = remoteInput?.playbackName ?: playableFiles.getOrNull(index)?.name ?: "分段#${index + 1}"
        openJob?.cancel()
        openJob = launchGuardedCommand(seq, targetName, actionLabel = "准备播放片段") {
            prepareSegmentLocked(index, local, seq)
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

        val activeMpv = mpvEngine
        if (activeMpv != null && remoteInput == null && !mpvFallbackToFfmpeg && !mpvLoading && mpvReadyToken == mpvLoadSeq) {
            activeMpv.setSpeed(safe)
            return
        }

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
        mpvEngine?.setVolume(safe)
        _state.update { it.copy(volume = safe) }
    }

    fun toggleMute() {
        val next = !_state.value.muted
        audio?.setVolume(if (next) 0f else _state.value.volume)
        mpvEngine?.setMuted(next)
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

    /**
     * 逐帧微调（向前/向后步进 1 帧并进入暂停态）：
     * - 进程内 `libmpv` 启用且含视频轨时原生走 `frame-step` / `frame-back-step`；
     * - 跨段边界或 FFmpeg 回退路径则按单帧间隔精确跳转并保持暂停。
     */
    fun stepFrame(forward: Boolean) {
        synchronized(pendingLock) {
            if (closed) return
            val s = _state.value
            if (!s.canControl || !s.canSeek || s.durationMillis <= 0L || segmentStarts.isEmpty()) return
            if (forward && s.phase == PlaybackPhase.ENDED) return

            val fps = s.media.fps.takeIf { it > 1.0 } ?: 30.0
            val frameMs = kotlin.math.round(1000.0 / fps).toLong().coerceIn(16L, 100L)
            val activeMpv = mpvEngine
            val mpvActive = activeMpv != null &&
                remoteInput == null &&
                !mpvFallbackToFfmpeg &&
                !mpvLoading &&
                mpvReadyToken == mpvLoadSeq

            if (mpvActive && activeMpv!!.videoEnabled) {
                val curLocal = activeMpv.currentLocalMillis()
                val curGlobal = segmentStarts.getOrElse(segmentIndex) { 0L } + curLocal
                val crossPrev = !forward && segmentIndex > 0 && curLocal < frameMs
                val crossNext = forward && segmentIndex < playableFiles.lastIndex && activeMpv.isEofReachedForActiveToken()
                if (crossPrev) {
                    paused = true
                    pauseClock()
                    activeMpv.setPaused(true)
                    _state.update { it.copy(phase = PlaybackPhase.PAUSED) }
                    seekTo((curGlobal - frameMs).coerceAtLeast(0L))
                } else if (crossNext) {
                    paused = true
                    pauseClock()
                    activeMpv.setPaused(true)
                    _state.update { it.copy(phase = PlaybackPhase.PAUSED) }
                    seekTo(segmentStarts.getOrElse(segmentIndex + 1) { s.durationMillis })
                } else {
                    if (!paused) {
                        paused = true
                        pauseClock()
                    }
                    val pos = cappedPosition(curGlobal, s.durationMillis)
                    resetClockAt(pos, keepPaused = true)
                    _positionMillisFlow.value = pos
                    lastStateSyncNanos = System.nanoTime()
                    _state.update { it.copy(phase = PlaybackPhase.PAUSED, positionMillis = pos) }
                    activeMpv.stepFrame(forward)
                }
            } else {
                val curGlobal = currentPositionMillis()
                val target = (curGlobal + if (forward) frameMs else -frameMs).coerceIn(0L, s.durationMillis)
                if (!paused) {
                    paused = true
                    pauseClock()
                    audioProbePos = -1L
                    audioProbeNanos = 0L
                }
                if (mpvActive) {
                    activeMpv!!.setPaused(true)
                }
                _state.update { it.copy(phase = PlaybackPhase.PAUSED) }
                seekTo(target)
            }
        }
    }

    fun consumeHud() {
        _state.update { it.copy(hud = null) }
    }

    private data class DetachedPlayback(
        val source: FfmpegVideoSource?,
        val audio: AudioOutput?,
    ) {
        val isEmpty: Boolean get() = source == null && audio == null
    }

    override fun close() {
        // 在 Swing EDT（UI 线程）调用时立即返回并由后台守护线程并行回收进程与声卡，杜绝关闭播放器卡死 UI；
        // 在非 UI 线程（如单测或后台收尾）调用时并行终止并等待退出，保证返回瞬间零残留子进程。
        closeInternal(awaitCompletion = !SwingUtilities.isEventDispatchThread())
    }

    /** 显式异步关闭：立即置关闭标志并摘除状态，将子进程与声卡回收卸载到后台守护线程。 */
    fun closeAsync() {
        closeInternal(awaitCompletion = false)
    }

    private fun closeInternal(awaitCompletion: Boolean) {
        val submitted = ArrayList<Future<*>>(4)
        synchronized(pendingLock) {
            if (!closed) {
                closed = true
                commandSeq++
                audioSpeedSeq++
                generation++
                openJob?.cancel()
                openJob = null
                val detached = detachPlaybackLocked()
                val detachedMpv = mpvEngine
                mpvEngine = null
                mpvLoadSeq++
                val detachedProbe = probeProcess.detachActiveAndClose()
                _frame.value = null
                val framesToRelease = if (pendingClose.isEmpty()) {
                    emptyList()
                } else {
                    pendingClose.toList().also { pendingClose.clear() }
                }
                scope.cancel()
                // 在释放 pendingLock 前即登记所有清理任务，消除与并发 detach/close 之间的竞态窗口。
                detachedProbe?.let { proc ->
                    submitted += submitCleanupTask {
                        if (proc.isAlive) runCatching { proc.terminatePlayerProcess() }
                    }
                }
                submitted += enqueueDetachedCleanup(detached)
                detachedMpv?.let { eng ->
                    submitted += submitCleanupTask { runCatching { eng.close() } }
                }
                if (framesToRelease.isNotEmpty()) {
                    submitted += submitCleanupTask {
                        framesToRelease.forEach { f -> f.release() }
                    }
                }
            }
        }

        if (awaitCompletion) {
            val allPending = synchronized(cleanupLock) {
                (inFlightCleanups + submitted).toList()
            }
            awaitCleanupFutures(allPending)
        }
    }

    fun release() = close()

    private fun submitCleanupTask(block: () -> Unit): Future<*> {
        val futureHolder = arrayOfNulls<Future<*>>(1)
        val wrapper = Runnable {
            try {
                block()
            } finally {
                synchronized(GLOBAL_CLEANUP_LOCK) {
                    val f = futureHolder[0]
                    if (f != null) {
                        GLOBAL_IN_FLIGHT_CLEANUPS.remove(f)
                        synchronized(cleanupLock) {
                            inFlightCleanups.remove(f)
                        }
                    }
                }
            }
        }
        return synchronized(GLOBAL_CLEANUP_LOCK) {
            val future = CLEANUP_EXECUTOR.submit(wrapper)
            futureHolder[0] = future
            GLOBAL_IN_FLIGHT_CLEANUPS.add(future)
            synchronized(cleanupLock) {
                inFlightCleanups.add(future)
            }
            future
        }
    }

    private fun enqueueDetachedCleanup(detached: DetachedPlayback): List<Future<*>> {
        if (detached.isEmpty) return emptyList()
        val tasks = ArrayList<Future<*>>(2)
        detached.source?.let { src -> tasks += submitCleanupTask { runCatching { src.stop() } } }
        detached.audio?.let { aud -> tasks += submitCleanupTask { runCatching { aud.release() } } }
        return tasks
    }

    private fun launchGuardedCommand(
        seq: Int,
        targetName: String,
        actionLabel: String,
        block: suspend () -> Unit,
    ): Job = scope.launch {
        try {
            interruptActivePlayback(seq)
            commandMutex.withLock {
                block()
            }
        } catch (e: CancellationException) {
            synchronized(pendingLock) {
                if (!closed && seq == commandSeq) {
                    AppLog.w(TAG, "${actionLabel}被意外中断：$targetName", e)
                    _state.update {
                        it.copy(phase = PlaybackPhase.FAILED, error = "媒体探测被意外中断，请重试")
                    }
                }
            }
            throw e
        } catch (t: Throwable) {
            AppLog.e(TAG, "${actionLabel}异常：$targetName", t)
            synchronized(pendingLock) {
                if (!closed && seq == commandSeq) {
                    _state.update {
                        it.copy(
                            phase = PlaybackPhase.FAILED,
                            error = "播放器初始化失败：${t.message ?: t.javaClass.simpleName}",
                        )
                    }
                }
            }
        } finally {
            synchronized(pendingLock) {
                if (!closed && seq == commandSeq && _state.value.phase == PlaybackPhase.PREPARING) {
                    AppLog.w(TAG, "${actionLabel}流程结束但仍停留在 PREPARING，转入失败态：$targetName")
                    _state.update {
                        it.copy(phase = PlaybackPhase.FAILED, error = "无法解码媒体流：$targetName")
                    }
                }
            }
        }
    }

    private fun awaitCleanupFutures(tasks: List<Future<*>>, abortOnInterrupt: Boolean = true) {
        if (!abortOnInterrupt) {
            // 非关闭退出场景先清掉工作线程可能残留的历史中断位，避免跳过旧解码器与声卡的释放步骤。
            Thread.interrupted()
        }
        for (future in tasks) {
            while (true) {
                try {
                    future.get()
                    break
                } catch (_: InterruptedException) {
                    if (abortOnInterrupt) {
                        Thread.currentThread().interrupt()
                        return
                    }
                    if (closed) return
                } catch (_: Throwable) {
                    // 清理异常已在任务内部隔离
                    break
                }
            }
        }
    }

    private fun interruptActivePlayback(seq: Int) {
        val tasks = synchronized(pendingLock) {
            if (!closed && seq == commandSeq) enqueueDetachedCleanup(detachPlaybackLocked()) else emptyList()
        }
        awaitCleanupFutures(tasks, abortOnInterrupt = false)
    }

    private fun detachPlaybackLocked(): DetachedPlayback {
        playJob?.cancel()
        playJob = null
        // 切段或停止准备期间立即失效旧 libmpv token、打断在途加载等待并暂停，防止卡锁或旧段进度/EOF 串台
        val nextMinValidToken = ++mpvLoadSeq
        mpvReadyToken = -1L
        mpvLoading = false
        mpvEngine?.cancelPendingLoad(nextMinValidToken)
        mpvEngine?.setPaused(true)
        val src = source
        source = null
        val aud = audio
        audio = null
        return DetachedPlayback(src, aud)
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

    private suspend fun probe(input: MediaInput): MediaInfo {
        probeOverrideForTest?.let { return it(input) }
        return MediaProbe.runCancellableProbe(isClosed = { closed || probeProcess.isClosed() }) {
            MediaProbe.probeInput(ffmpegPath, input, probeProcess)
        }
    }

    private fun MediaInfo.hasUsableVideo(input: MediaInput): Boolean =
        hasVideo && (!input.isRemote || width > 0 && height > 0)

    private fun updatePlayableInfoLocked(index: Int, info: MediaInfo) {
        if (index !in playableInfos.indices) return
        val copy = playableInfos.toMutableList()
        copy[index] = info
        playableInfos = copy
    }

    /** 启动第 [index] 段，从段内 [localMillis] 开始解码。需在 [commandMutex] 内调用。 */
    private suspend fun prepareSegmentLocked(index: Int, localMillis: Long, expectedSeq: Int) {
        if (closed || expectedSeq != commandSeq) return
        val input = remoteInput ?: playableFiles.getOrNull(index)?.let { MediaInput.LocalFile(it) } ?: return
        // 优先复用控制器内分段探测缓存；seek / nudge / AB 循环 / 切段不再重复拉起 ffprobe。
        val info = if (input.isRemote) {
            _state.value.media
        } else {
            playableInfos.getOrNull(index)?.takeIf { it != MediaInfo.EMPTY }
                ?: probe(input).also { probed ->
                    if (probed != MediaInfo.EMPTY) {
                        synchronized(pendingLock) {
                            updatePlayableInfoLocked(index, probed)
                        }
                    }
                }
        }
        val hasVideo = info.hasUsableVideo(input)
        val videoSource: FfmpegVideoSource?
        val output: AudioOutput?
        val previousTasks: List<Future<*>>
        synchronized(pendingLock) {
            if (closed || expectedSeq != commandSeq) return
            previousTasks = enqueueDetachedCleanup(detachPlaybackLocked())
            if (!hasVideo && !info.hasAudio) {
                val staleMpv = mpvEngine
                mpvEngine = null
                staleMpv?.let { eng -> submitCleanupTask { runCatching { eng.close() } } }
                AppLog.w(TAG, "分段缺少可播放音视频流：${input.playbackName}")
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
                _positionMillisFlow.value = streamStartGlobalMillis
                lastStateSyncNanos = System.nanoTime()
                publishPreparedState(
                    info = info,
                    index = index,
                    hasVideo = hasVideo,
                    phase = if (paused) PlaybackPhase.PAUSED else PlaybackPhase.ENDED,
                    engineKind = PlaybackEngineKind.FFMPEG,
                )
                return
            }
        }

        // 先回收上一段 FFmpeg 资源，避免与 libmpv 或新 FFmpeg 管道争抢声卡。
        awaitCleanupFutures(previousTasks, abortOnInterrupt = false)
        if (closed || expectedSeq != commandSeq) return

        if (input is MediaInput.LocalFile && !mpvFallbackToFfmpeg) {
            if (tryPrepareWithLibMpvLocked(input, info, hasVideo, index, localMillis, expectedSeq)) {
                return
            }
            if (closed || expectedSeq != commandSeq) return
        }

        synchronized(pendingLock) {
            if (closed || expectedSeq != commandSeq) return
            videoSource = if (hasVideo) {
                FfmpegVideoSource(
                    ffmpegPath = ffmpegPath,
                    input = input,
                    info = info,
                    poolSize = VIDEO_FRAME_POOL_SIZE,
                    preferNv12 = ManagedSkiaFrame.isNv12Supported(),
                    preferHwaccel = true,
                )
            } else {
                null
            }
            output = if (info.hasAudio) AudioOutput(ffmpegPath, input) else null
            // 在 start 之前登记，close/seek 可终止仍在等远程输入的视频进程。
            source = videoSource
            audio = output
        }

        val sharedFlvPlan = if (input is MediaInput.LocalFile && !input.isLive) {
            FlvFastSeeker.locate(input.file, localMillis, requireVideoKeyframe = hasVideo)
        } else {
            null
        }
        if (closed || expectedSeq != commandSeq) return

        val parallelAudioStarted = !paused && !input.isRemote && output != null
        if (parallelAudioStarted) {
            output!!.setVolume(if (_state.value.muted) 0f else _state.value.volume)
            output.start(
                startMillis = localMillis,
                playbackSpeed = speed,
                startPaused = false,
                precomputedFlvPlan = sharedFlvPlan,
                skipAutoFlvLocate = true,
                awaitGate = true,
            )
        }
        videoSource?.start(localMillis, precomputedFlvPlan = sharedFlvPlan, skipAutoFlvLocate = true)
        synchronized(pendingLock) {
            if (closed || expectedSeq != commandSeq) return
            if (parallelAudioStarted) {
                output?.releasePlaybackGate()
            } else {
                output?.setVolume(if (_state.value.muted) 0f else _state.value.volume)
                // 视频帧已在管道等待，音频从相同位置起播并作为两路的主时钟。
                output?.start(
                    startMillis = localMillis,
                    playbackSpeed = speed,
                    startPaused = paused,
                    precomputedFlvPlan = sharedFlvPlan,
                    skipAutoFlvLocate = true,
                )
            }
            audioClockUsable = true
            resetClock(keepPaused = paused)
            _positionMillisFlow.value = streamStartGlobalMillis
            lastStateSyncNanos = System.nanoTime()
            val token = ++generation
            val ffmpegEngineKind = if (remoteInput != null) PlaybackEngineKind.FFMPEG else PlaybackEngineKind.FFMPEG_FALLBACK
            publishPreparedState(
                info = info,
                index = index,
                hasVideo = hasVideo,
                phase = if (paused) PlaybackPhase.PAUSED else PlaybackPhase.PLAYING,
                engineKind = ffmpegEngineKind,
            )
            if (!closed && generation == token) startLoop(videoSource, info, token)
        }
    }

    private fun publishPreparedState(
        info: MediaInfo,
        index: Int,
        hasVideo: Boolean,
        phase: PlaybackPhase,
        engineKind: PlaybackEngineKind,
    ) {
        val pos = streamStartGlobalMillis
        _state.update {
            it.copy(
                media = info,
                segmentIndex = index,
                positionMillis = if (remoteInput == null) pos else cappedPosition(pos, it.durationMillis),
                phase = phase,
                isAudioOnly = !hasVideo && info.hasAudio,
                playbackEngine = engineKind,
            )
        }
    }

    private data class PrefetchedFrame(
        val frame: ManagedSkiaFrame?,
    )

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
            val useNv12 = videoSource.useNv12
            val outW = videoSource.outputWidth
            val outH = videoSource.outputHeight
            val frameImageInfo = if (!useNv12) {
                ImageInfo(outW, outH, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
            } else {
                null
            }
            val rowBytes = outW * 4
            AppLog.i(TAG, "loop-start gen=$myGeneration fps=$fps base=$loopStreamStart nv12=$useNv12 tier=${videoSource.activeDecodeTier}")

            // 2 帧有界异步预取通道：使 TCP 读帧/建 Skia 帧与等待呈现时刻完全重叠，关闭或中断时自动释放未消费帧零泄漏
            val prefetchChannel = Channel<PrefetchedFrame>(
                capacity = PREFETCH_CHANNEL_CAPACITY,
                onUndeliveredElement = { it.frame?.release() },
            )
            val readerJob = launch(Dispatchers.IO) {
                var produced = 0L
                try {
                    while (!closed && myGeneration == generation) {
                        val bytes = videoSource.readFrame() ?: break
                        produced++
                        val built = runCatching {
                            if (useNv12) {
                                ManagedSkiaFrame.fromNv12Bytes(bytes, outW, outH, VideoColorSpace.BT709)
                            } else {
                                buildSkiaFrame(bytes, frameImageInfo!!, rowBytes)
                            }
                        }.onFailure {
                            if (produced == 1L) AppLog.w(TAG, "生成播放画面失败：${it.message}")
                        }.getOrNull()
                        prefetchChannel.send(PrefetchedFrame(built))
                    }
                } finally {
                    prefetchChannel.close()
                }
            }

            var timerLease: WindowsTimerPrecision.Lease? = null
            var inFlightFrame: ManagedSkiaFrame? = null
            try {
                while (!closed && myGeneration == generation) {
                    val item = prefetchChannel.receiveCatching().getOrNull()
                    if (item == null) {
                        AppLog.i(TAG, "loop-eof gen=$myGeneration frames=$frameIndex closed=$closed gen_now=$generation")
                        break
                    }
                    inFlightFrame = item.frame

                    // 暂停状态下：先投递第一帧（frameIndex == 0）避免黑屏，之后再在下一帧挂起并归还 1ms 计时器
                    if (frameIndex > 0L) {
                        if (paused) {
                            timerLease?.close()
                            timerLease = null
                        }
                        while (paused && !closed && myGeneration == generation) {
                            delay(16)
                        }
                        if (closed || myGeneration != generation) {
                            return@launch
                        }
                        if (timerLease == null) {
                            timerLease = WindowsTimerPrecision.acquire("player")
                        }

                        val targetGlobal = computeFrameGlobalMillis(loopStreamStart, frameIndex, frameDurationMs)
                        val clock = currentPositionMillis()
                        val behind = targetGlobal - clock

                        if (behind > 0L) {
                            // 媒体时间差 ÷ 倍速 = 真实要等的墙钟时间
                            waitUntilMediaTime(targetGlobal, myGeneration)
                            if (paused) {
                                timerLease?.close()
                                timerLease = null
                            }
                            while (paused && !closed && myGeneration == generation) {
                                delay(16)
                            }
                            if (closed || myGeneration != generation) {
                                return@launch
                            }
                            if (timerLease == null) {
                                timerLease = WindowsTimerPrecision.acquire("player")
                            }
                        } else if (behind < -250L) {
                            // 落后超过 250ms：直接丢弃并立即释放原生帧，从预取通道快进追齐
                            inFlightFrame?.release()
                            inFlightFrame = null
                            frameIndex++
                            continue
                        }
                    } else if (!paused && timerLease == null) {
                        timerLease = WindowsTimerPrecision.acquire("player")
                    }

                    frameIndex++

                    var staleFrame: ManagedSkiaFrame? = null
                    var evictedFrame: ManagedSkiaFrame? = null
                    synchronized(pendingLock) {
                        val candidate = inFlightFrame
                        inFlightFrame = null
                        if (closed || myGeneration != generation) {
                            staleFrame = candidate
                        } else if (paused && frameIndex > 1L) {
                            // 在无锁等待期间触发了 pause()：保留 pause() 记录的精确位置，丢弃过时帧避免位置/画面回跳。
                            decodedFrames = frameIndex
                            evictedFrame = candidate
                        } else {
                            if (candidate != null) {
                                if (pendingClose.size >= 3) {
                                    evictedFrame = pendingClose.removeFirst()
                                }
                                pendingClose.addLast(candidate)
                                _frame.value = candidate
                            }
                            decodedFrames = frameIndex
                            val nextRaw = computeFrameGlobalMillis(loopStreamStart, frameIndex, frameDurationMs)
                            val nextPos = if (remoteInput == null) nextRaw else cappedPosition(nextRaw, _state.value.durationMillis)
                            _positionMillisFlow.value = nextPos
                            val targetPhase = if (paused) PlaybackPhase.PAUSED else PlaybackPhase.PLAYING
                            val nowNanos = System.nanoTime()
                            if (_state.value.phase != targetPhase ||
                                frameIndex == 1L ||
                                nowNanos - lastStateSyncNanos >= STATE_POSITION_SYNC_INTERVAL_NANOS
                            ) {
                                lastStateSyncNanos = nowNanos
                                _state.update {
                                    it.copy(
                                        positionMillis = if (remoteInput == null) nextRaw else cappedPosition(nextRaw, it.durationMillis),
                                        phase = targetPhase,
                                    )
                                }
                            }
                        }
                    }
                    if (staleFrame != null) {
                        staleFrame.release()
                        return@launch
                    }
                    evictedFrame?.release()

                    applyAbRepeatIfNeeded(myGeneration)
                    if (frameIndex == 1L && paused) {
                        timerLease?.close()
                        timerLease = null
                        while (paused && !closed && myGeneration == generation) {
                            delay(16)
                        }
                        if (closed || myGeneration != generation) return@launch
                    }
                }
            } finally {
                inFlightFrame?.release()
                inFlightFrame = null
                timerLease?.close()
                readerJob.cancel()
                prefetchChannel.cancel()
                while (true) {
                    val leftover = prefetchChannel.tryReceive().getOrNull() ?: break
                    leftover.frame?.release()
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
                val effectivePos = if (remoteInput == null) pos else cappedPosition(pos, segEnd)
                _positionMillisFlow.value = effectivePos
                val nowNanos = System.nanoTime()
                if (nowNanos - lastStateSyncNanos >= STATE_POSITION_SYNC_INTERVAL_NANOS) {
                    lastStateSyncNanos = nowNanos
                    _state.update { it.copy(positionMillis = effectivePos) }
                }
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
            enqueueDetachedCleanup(detachPlaybackLocked())
            val end = if (!failed && s.durationMillis > 0L) s.durationMillis else _positionMillisFlow.value
            resetClockAt(end, keepPaused = true)
            _positionMillisFlow.value = end
            lastStateSyncNanos = System.nanoTime()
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
                playableInfos.getOrNull(segmentIndex)?.let { cached ->
                    updatePlayableInfoLocked(segmentIndex, cached.copy(durationMillis = actualLocal))
                }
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

            else -> {
                synchronized(pendingLock) {
                    if (closed || myGeneration != generation) return
                    enqueueDetachedCleanup(detachPlaybackLocked())
                    val endPos = _state.value.durationMillis
                    resetClockAt(endPos, keepPaused = true)
                    _positionMillisFlow.value = endPos
                    lastStateSyncNanos = System.nanoTime()
                    _state.update { it.copy(phase = PlaybackPhase.ENDED, positionMillis = it.durationMillis) }
                }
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
            if (remain > WAIT_SPIN_TAIL_NANOS) {
                // 配合 Windows 1ms 多媒体计时器做短切片 parkNanos，兼顾倍速/暂停响应与亚毫秒帧率精度
                LockSupport.parkNanos((remain - WAIT_SPIN_TAIL_NANOS).coerceAtMost(WAIT_MAX_PARK_NANOS))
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
    private fun publishManagedFrame(candidate: ManagedSkiaFrame, expectedMpvToken: Long? = null) {
        var staleFrame: ManagedSkiaFrame? = null
        var evictedFrame: ManagedSkiaFrame? = null
        synchronized(pendingLock) {
            if (closed || (expectedMpvToken != null && expectedMpvToken != mpvLoadSeq)) {
                staleFrame = candidate
            } else {
                if (pendingClose.size >= 3) {
                    evictedFrame = pendingClose.removeFirst()
                }
                pendingClose.addLast(candidate)
                _frame.value = candidate
            }
        }
        staleFrame?.release()
        evictedFrame?.release()
    }

    /** 尝试用进程内 `libmpv` 引擎加载本地分段；不可用或失败时自动回退 FFmpeg。 */
    private fun tryPrepareWithLibMpvLocked(
        input: MediaInput.LocalFile,
        info: MediaInfo,
        hasVideo: Boolean,
        index: Int,
        localMillis: Long,
        expectedSeq: Int,
    ): Boolean {
        val api = LibMpvRuntime.loadOrNull(ffmpegPath) ?: return false
        var engine = mpvEngine
        if (engine != null && engine.videoEnabled != hasVideo) {
            val oldEngine = engine
            synchronized(pendingLock) {
                if (mpvEngine === oldEngine) mpvEngine = null
            }
            val closeTask = submitCleanupTask { runCatching { oldEngine.close() } }
            awaitCleanupFutures(listOf(closeTask), abortOnInterrupt = false)
            if (closed || expectedSeq != commandSeq) return false
            engine = null
        }
        if (engine == null) {
            val created = LibMpvPlaybackEngine(
                api = api,
                videoEnabled = hasVideo,
                onFrame = { token, frame -> publishManagedFrame(frame, token) },
                onTimePos = ::onMpvTimePos,
                onEof = ::onMpvEof,
                onError = ::onMpvError,
            )
            if (!created.initialize()) {
                if (!closed && expectedSeq == commandSeq) {
                    mpvFallbackToFfmpeg = true
                }
                return false
            }
            if (mpvViewportWidthPx > 0 && mpvViewportHeightPx > 0) {
                created.updateViewportSize(mpvViewportWidthPx, mpvViewportHeightPx)
            }
            val registered = synchronized(pendingLock) {
                if (closed || expectedSeq != commandSeq) {
                    false
                } else {
                    mpvEngine = created
                    true
                }
            }
            if (!registered) {
                submitCleanupTask { runCatching { created.close() } }
                return false
            }
            engine = created
        }

        val token: Long
        val startPausedSnap: Boolean
        val speedSnap: Float
        val volumeSnap: Float
        val mutedSnap: Boolean
        synchronized(pendingLock) {
            if (closed || expectedSeq != commandSeq) return false
            token = ++mpvLoadSeq
            mpvReadyToken = -1L
            mpvLoading = true
            startPausedSnap = paused
            speedSnap = speed
            val s = _state.value
            volumeSnap = s.volume
            mutedSnap = s.muted
        }
        val loadOutcome = engine.loadFile(
            file = input.file,
            startMillis = localMillis,
            startPaused = startPausedSnap,
            speed = speedSnap,
            volume = volumeSnap,
            muted = mutedSnap,
            videoWidth = info.width,
            videoHeight = info.height,
            fps = info.fps,
            loadToken = token,
        )
        if (loadOutcome == MpvLoadOutcome.CANCELLED) {
            synchronized(pendingLock) {
                if (token == mpvLoadSeq) mpvLoading = false
            }
            return false
        }
        if (loadOutcome != MpvLoadOutcome.LOADED) {
            if (closed || expectedSeq != commandSeq) return false
            AppLog.w(TAG, "libmpv 无法加载 ${input.playbackName}，本会话自动回退 FFmpeg 管线")
            val staleEngine = synchronized(pendingLock) {
                mpvFallbackToFfmpeg = true
                mpvLoadSeq++
                mpvReadyToken = -1L
                mpvLoading = false
                mpvEngine.also { mpvEngine = null }
            }
            staleEngine?.let { eng -> submitCleanupTask { runCatching { eng.close() } } }
            return false
        }

        synchronized(pendingLock) {
            if (closed || expectedSeq != commandSeq || token != mpvLoadSeq) return false
            mpvLoading = false
            mpvReadyToken = token
            // 若加载阻塞期间用户改过播放/倍速/音量/静音，立即补同步到 libmpv 避免状态脱节
            val latestState = _state.value
            if (paused != startPausedSnap) engine.setPaused(paused)
            if (speed != speedSnap) engine.setSpeed(speed)
            if (latestState.volume != volumeSnap) engine.setVolume(latestState.volume)
            if (latestState.muted != mutedSnap) engine.setMuted(latestState.muted)
            resetClock(keepPaused = paused)
            _positionMillisFlow.value = streamStartGlobalMillis
            lastStateSyncNanos = System.nanoTime()
            val targetPhase = if (paused) PlaybackPhase.PAUSED else PlaybackPhase.PLAYING
            publishPreparedState(info, index, hasVideo, targetPhase, PlaybackEngineKind.LIBMPV)
            // 若在加载交接窗口内极短片段已提前到达段末，立即唤醒事件线程补发 onMpvEof
            if (!paused && engine.isEofReachedForActiveToken()) {
                engine.wakeEventLoop()
            }
        }
        return true
    }

    private fun onMpvTimePos(token: Long, localMillis: Long) {
        val abTarget: Long?
        synchronized(pendingLock) {
            val phase = _state.value.phase
            if (closed ||
                mpvFallbackToFfmpeg ||
                mpvLoading ||
                token != mpvLoadSeq ||
                token != mpvReadyToken ||
                mpvEngine == null ||
                phase == PlaybackPhase.PREPARING ||
                phase == PlaybackPhase.ENDED
            ) {
                return
            }
            val global = segmentStarts.getOrElse(segmentIndex) { 0L } + localMillis
            _positionMillisFlow.value = global
            if (paused) {
                // 暂停态 seek / 逐帧步进后同步权威落点，确保进度条与书签/微调基准完全一致
                resetClockAt(global, keepPaused = true)
                lastStateSyncNanos = System.nanoTime()
                _state.update { it.copy(positionMillis = global) }
                abTarget = null
            } else {
                val nowNanos = System.nanoTime()
                if (nowNanos - lastStateSyncNanos >= STATE_POSITION_SYNC_INTERVAL_NANOS) {
                    lastStateSyncNanos = nowNanos
                    _state.update { it.copy(positionMillis = global) }
                }
                abTarget = if (_state.value.abRepeat.isActive && _state.value.canSeek) {
                    checkAbRepeatLoopTarget(global, _state.value.abRepeat)
                } else {
                    null
                }
            }
        }
        abTarget?.let(::seekTo)
    }

    private fun onMpvEof(token: Long): Boolean {
        var durationsToReload: LongArray? = null
        val handled = synchronized(pendingLock) {
            if (closed || mpvFallbackToFfmpeg || mpvLoading || token != mpvLoadSeq || token != mpvReadyToken || paused) {
                return@synchronized false
            }
            val activeMpv = mpvEngine ?: return@synchronized false
            val curIndex = segmentIndex

            // 直播 FLV 容器时长常偏短，对齐 FFmpeg 路径在段末按实测时长修正，防时间轴回跳与弹幕/书签错位
            val actualLocal = activeMpv.observedDurationMillis()
            val declaredLocal = segmentDurations.getOrElse(curIndex) { 0L }
            if (curIndex in segmentDurations.indices &&
                actualLocal > 0L &&
                (declaredLocal <= 0L || actualLocal > declaredLocal + 500L)
            ) {
                segmentDurations[curIndex] = actualLocal
                playableInfos.getOrNull(curIndex)?.let { cached ->
                    updatePlayableInfoLocked(curIndex, cached.copy(durationMillis = actualLocal))
                }
                var acc = 0L
                segmentStarts = LongArray(segmentDurations.size) { i -> acc.also { acc += segmentDurations[i] } }
                measuredDuration = acc
                AppLog.w(TAG, "libmpv 第 ${curIndex + 1} 段实际时长 ${actualLocal}ms，修正容器报的 ${declaredLocal}ms")
                _state.update { it.copy(durationMillis = acc, canSeek = acc > 0L) }
                durationsToReload = segmentDurations.copyOf()
            }

            val s = _state.value
            val hasNext = curIndex < playableFiles.lastIndex
            val segStart = segmentStarts.getOrElse(curIndex) { 0L }
            val segEndGlobal = segStart + maxOf(actualLocal, segmentDurations.getOrElse(curIndex) { 0L })
            val ab = s.abRepeat
            if (ab.isActive && s.canSeek) {
                val startMs = ab.startMs
                val endMs = ab.endMs
                val endThreshold = if (hasNext) segEndGlobal else segEndGlobal + AB_EOF_TOLERANCE_MS
                if (startMs != null && endMs != null && segStart <= endMs && endMs <= endThreshold) {
                    seekTo(startMs)
                    return@synchronized true
                }
            }

            val repeat = s.repeatMode
            when {
                repeat == PlaybackRepeatMode.ONE && playableFiles.size <= 1 -> {
                    streamStartGlobalMillis = 0L
                    segmentOffsetMillis = 0L
                    resetClockAt(0L, keepPaused = false)
                    _positionMillisFlow.value = 0L
                    lastStateSyncNanos = System.nanoTime()
                    _state.update { it.copy(positionMillis = 0L, phase = PlaybackPhase.PLAYING) }
                    activeMpv.seekLocal(0L, exact = true)
                    activeMpv.setPaused(false)
                }

                repeat == PlaybackRepeatMode.ONE -> {
                    paused = false
                    schedulePrepareLocked(curIndex, 0L, segmentStarts.getOrElse(curIndex) { 0L })
                }

                hasNext -> {
                    val next = curIndex + 1
                    schedulePrepareLocked(next, 0L, segmentStarts.getOrElse(next) { 0L })
                }

                repeat == PlaybackRepeatMode.ALL -> {
                    paused = false
                    schedulePrepareLocked(0, 0L, 0L)
                }

                else -> {
                    paused = true
                    val endPos = _state.value.durationMillis
                    resetClockAt(endPos, keepPaused = true)
                    _positionMillisFlow.value = endPos
                    lastStateSyncNanos = System.nanoTime()
                    _state.update { it.copy(phase = PlaybackPhase.ENDED, positionMillis = endPos) }
                    activeMpv.setPaused(true)
                }
            }
            true
        }

        durationsToReload?.let { snapshot ->
            scope.launch {
                if (!closed) reloadSessionMarkers(snapshot)
            }
        }
        return handled
    }

    private fun onMpvError(token: Long, message: String) {
        synchronized(pendingLock) {
            if (closed || mpvFallbackToFfmpeg || token != mpvLoadSeq) return
            AppLog.w(TAG, "libmpv 播放中出错（$message），自动回退 FFmpeg 继续播放")
            mpvFallbackToFfmpeg = true
            mpvLoadSeq++
            mpvReadyToken = -1L
            mpvLoading = false
            generation++
            val stale = mpvEngine
            mpvEngine = null
            stale?.let { eng ->
                eng.cancelPendingLoad(Long.MAX_VALUE)
                submitCleanupTask { runCatching { eng.close() } }
            }
            val currentIdx = segmentIndex
            val currentLocal = (_positionMillisFlow.value - segmentStarts.getOrElse(segmentIndex) { 0L }).coerceAtLeast(0L)
            val seq = ++commandSeq
            openJob?.cancel()
            openJob = launchGuardedCommand(seq, playableFiles.getOrNull(currentIdx)?.name ?: "分段", "回退 FFmpeg 播放") {
                prepareSegmentLocked(currentIdx, currentLocal, seq)
            }
        }
    }

    private fun currentPositionMillis(): Long {
        val activeMpv = mpvEngine
        if (activeMpv != null && remoteInput == null && !mpvFallbackToFfmpeg && !mpvLoading && mpvReadyToken == mpvLoadSeq) {
            return segmentStarts.getOrElse(segmentIndex) { 0L } + activeMpv.currentLocalMillis()
        }
        val audioLocal = audioClockMillis()
        if (audioLocal != null) {
            return segmentStarts.getOrElse(segmentIndex) { 0L } + audioLocal
        }
        if (clockStartNanos == 0L) {
            return _positionMillisFlow.value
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
     * 最近几帧的 [ManagedSkiaFrame]，配合原子引用计数做延迟释放（保留当前帧 + 2 帧缓冲，淘汰即精准释放原生内存）。
     */
    private val pendingClose = ArrayDeque<ManagedSkiaFrame>()

    /** 在 [pendingLock] 之外将原始 BGRA 像素单次拷贝为 [ManagedSkiaFrame]，零 `SkBitmap` 二次重绘。 */
    private fun buildSkiaFrame(bytes: ByteArray, imageInfo: ImageInfo, rowBytes: Int): ManagedSkiaFrame =
        ManagedSkiaFrame(Image.makeRaster(imageInfo, bytes, rowBytes))

    companion object {
        /** 与本地构造方式一致：由调用方调用 open() 探测，play() 开始播放。 */
        fun forMediaInput(ffmpegPath: String, input: MediaInput): PlaybackController = when (input) {
            is MediaInput.LocalFile -> PlaybackController(ffmpegPath, listOf(input.file))
            is MediaInput.RemoteSingle, is MediaInput.RemoteDash -> PlaybackController(ffmpegPath, emptyList(), null, input)
        }

        private const val TAG = "PlaybackController"

        /**
         * 视频帧池容量：Skia `Image.makeRaster` 会同步将字节拷贝进 native 内存，
         * 读帧循环严格串行消费，2 份双缓冲即可安全无拷贝竞争，同时将每次 seek 的巨型数组分配量降低 75%。
         */
        private const val VIDEO_FRAME_POOL_SIZE = 2
        private const val PREFETCH_CHANNEL_CAPACITY = 2
        private const val WAIT_SPIN_TAIL_NANOS = 500_000L
        private const val WAIT_MAX_PARK_NANOS = 8_000_000L

        /** 常规播放时向低频 [state] 同步 `positionMillis` 的节流间隔（兼容历史订阅方与测试，避免 60fps 全量重组）。 */
        private const val STATE_POSITION_SYNC_INTERVAL_NANOS = 250_000_000L

        /** A-B 循环终点 B 紧贴分段尾时，允许段末 EOF 提前 250ms 触发回跳 A。 */
        private const val AB_EOF_TOLERANCE_MS = 250L

        private val CLEANUP_THREAD_SEQ = AtomicInteger(0)
        private val CLEANUP_EXECUTOR = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "liverec-player-cleanup-${CLEANUP_THREAD_SEQ.incrementAndGet()}").apply {
                isDaemon = true
            }
        }
        private val GLOBAL_CLEANUP_LOCK = Any()
        private val GLOBAL_IN_FLIGHT_CLEANUPS = LinkedHashSet<Future<*>>()

        /**
         * 等待所有播放器实例正在后台执行的子进程与声卡回收完成。
         * 供应用退出收尾（如 `finishBackendShutdown`）调用，防止 EDT 异步关闭后进程退出前遗留孤儿 ffmpeg。
         */
        fun awaitPendingCleanups(timeoutMillis: Long = 2_000L) {
            val deadlineNanos = System.nanoTime() + timeoutMillis.coerceAtLeast(0L) * 1_000_000L
            while (true) {
                val pending = synchronized(GLOBAL_CLEANUP_LOCK) { GLOBAL_IN_FLIGHT_CLEANUPS.toList() }
                if (pending.isEmpty()) return
                var timedOut = false
                for (future in pending) {
                    val remainingNanos = deadlineNanos - System.nanoTime()
                    if (remainingNanos <= 0L) {
                        timedOut = true
                        break
                    }
                    try {
                        future.get(remainingNanos, TimeUnit.NANOSECONDS)
                    } catch (_: TimeoutException) {
                        timedOut = true
                        break
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return
                    } catch (_: Throwable) {
                        // 单个任务清理失败不影响继续等待其他任务
                    }
                }
                if (timedOut) return
            }
        }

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
