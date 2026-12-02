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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jetbrains.skia.Bitmap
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
class PlaybackController(
    private val ffmpegPath: String,
    private val playlist: List<File>,
    private val sessionDir: File? = null,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    private val _frame = MutableStateFlow<ImageBitmap?>(null)
    val frame: StateFlow<ImageBitmap?> = _frame.asStateFlow()

    private var source: FfmpegVideoSource? = null
    private var audio: AudioOutput? = null
    private var playJob: Job? = null
    private val commandMutex = Mutex()
    private val pendingLock = Any()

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
        if (playlist.isEmpty()) {
            _state.update { it.copy(phase = PlaybackPhase.FAILED, error = "没有可播放的文件") }
            return
        }
        val seq = ++commandSeq
        paused = true
        pendingSeekMillis = if (initialMarker == null) startAtMillis.coerceAtLeast(0L) else 0L
        _state.update {
            it.copy(
                phase = PlaybackPhase.PREPARING,
                positionMillis = pendingSeekMillis,
                error = null,
            )
        }

        scope.launch {
            commandMutex.withLock {
                if (closed || seq != commandSeq) return@launch
                val playable = ArrayList<Pair<File, MediaInfo>>(playlist.size)
                for (file in playlist) {
                    if (closed || seq != commandSeq) return@launch
                    val info = MediaProbe.probe(file, ffmpegPath)
                    if (info.hasVideo || info.hasAudio) playable += file to info
                }
                if (closed || seq != commandSeq) return@launch
                if (playable.isEmpty()) {
                    _state.update {
                        it.copy(
                            phase = PlaybackPhase.FAILED,
                            error = "无法解码媒体流：${playlist.first().name}",
                        )
                    }
                    return@launch
                }

                playableFiles = playable.map { it.first }
                val firstInfo = playable.first().second
                val durations = LongArray(playable.size) { playable[it].second.durationMillis.coerceAtLeast(0L) }
                segmentDurations = durations
                segmentStarts = LongArray(durations.size)
                var acc = 0L
                for (i in durations.indices) {
                    segmentStarts[i] = acc
                    acc += durations[i]
                }
                measuredDuration = acc
                reloadSessionMarkers(durations)
                if (closed || seq != commandSeq) return@launch

                val located = initialMarker?.let(::resolveMarkerStart)
                val requested = located?.positionMillis ?: pendingSeekMillis
                val target = if (acc > 0L) requested.coerceIn(0L, acc) else requested
                val idx = resolveSegment(target)
                val local = (target - segmentStarts.getOrElse(idx) { 0L }).coerceAtLeast(0L)

                _state.update {
                    it.copy(
                        media = firstInfo,
                        durationMillis = acc,
                        segmentCount = playableFiles.size,
                        segmentIndex = idx,
                        positionMillis = target,
                    )
                }
                AppLog.i(
                    TAG,
                    "打开播放列表：${playableFiles.size} 段，总长 ${formatPlayerClock(acc)}，" +
                        "${firstInfo.width}x${firstInfo.height} @${"%.2f".format(Locale.ROOT, firstInfo.fps)}fps",
                )

                prepareSegmentLocked(idx, local, seq)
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
    }

    // ---------------------------------------------------------------- 控制

    fun play() {
        if (closed) return
        val s = _state.value
        if (s.phase == PlaybackPhase.IDLE || s.phase == PlaybackPhase.FAILED) return

        if (s.phase == PlaybackPhase.ENDED) {
            AppLog.i(TAG, "已在结尾，点播放回到开头")
            paused = false
            seekTo(0L)
            return
        }
        if (s.phase == PlaybackPhase.PREPARING) {
            paused = false
            return
        }

        paused = false
        resumeClock()
        audioProbePos = -1L
        audioProbeNanos = 0L
        _state.update { it.copy(phase = PlaybackPhase.PLAYING) }
        scope.launch {
            commandMutex.withLock {
                if (!paused && !closed) {
                    audio?.resume()
                }
            }
        }
    }

    fun pause() {
        if (_state.value.phase != PlaybackPhase.PLAYING) return
        paused = true
        pauseClock()
        audioProbePos = -1L
        audioProbeNanos = 0L
        val pos = currentPositionMillis()
        _state.update { it.copy(phase = PlaybackPhase.PAUSED, positionMillis = pos) }
        scope.launch {
            commandMutex.withLock {
                if (paused && !closed) {
                    audio?.pause()
                }
            }
        }
    }

    fun togglePlay() {
        if (_state.value.isPlaying) pause() else play()
    }

    /** 跳到全局时间轴上的某一点。 */
    fun seekTo(globalMillis: Long) {
        if (closed) return
        val s = _state.value
        if (s.phase == PlaybackPhase.PREPARING || segmentStarts.isEmpty()) {
            val pending = globalMillis.coerceAtLeast(0L)
            pendingSeekMillis = pending
            _state.update { it.copy(positionMillis = pending) }
            return
        }

        val total = s.durationMillis
        val target = if (total > 0) globalMillis.coerceIn(0L, total) else globalMillis.coerceAtLeast(0L)

        val idx = resolveSegment(target)
        val local = (target - segmentStarts[idx]).coerceAtLeast(0L)
        AppLog.i(TAG, "seek → ${formatPlayerClock(target)}（第 ${idx + 1} 段内 ${local}ms）")

        val seq = ++commandSeq
        generation++
        streamStartGlobalMillis = target
        segmentOffsetMillis = local
        resetClockAt(target, keepPaused = paused)
        _state.update {
            it.copy(
                positionMillis = target,
                segmentIndex = idx,
            )
        }

        scope.launch {
            interruptActivePlayback()
            commandMutex.withLock {
                if (closed || seq != commandSeq) return@withLock
                prepareSegmentLocked(idx, local, seq)
            }
        }
    }

    fun setSpeed(rate: Float) {
        if (closed) return
        val safe = rate.coerceIn(0.25f, 4f)
        if (safe == speed) return
        val pos = currentPositionMillis()
        speed = safe
        resetClockAt(pos, keepPaused = paused)
        synchronized(audioProbeLock) {
            audioClockUsable = true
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
            if (playbackBookmarks(SessionMarkerStore.read(dir)).any { kotlin.math.abs(it.positionMs - pos) < 1_000L }) {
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

    fun close() {
        closed = true
        commandSeq++
        audioSpeedSeq++
        generation++
        playJob?.cancel()
        playJob = null
        val oldSource = source
        source = null
        val oldAudio = audio
        audio = null
        _frame.value = null
        // 把还没关掉的 Skia 帧一起释放，否则退出播放器后 native 内存不还
        synchronized(pendingLock) {
            while (pendingClose.isNotEmpty()) {
                runCatching { pendingClose.removeFirst().close() }
            }
        }
        scope.cancel()
        if (oldSource != null || oldAudio != null) {
            Thread({
                runCatching { oldSource?.stop() }
                runCatching { oldAudio?.release() }
            }, "liverec-player-cleanup").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun interruptActivePlayback() {
        playJob?.cancel()
        runCatching { source?.stop() }
        runCatching { audio?.stop() }
    }

    // ---------------------------------------------------------------- 内部

    private fun resolveSegment(globalMillis: Long): Int {
        if (segmentStarts.isEmpty()) return 0
        var idx = 0
        for (i in segmentStarts.indices) {
            if (globalMillis >= segmentStarts[i]) idx = i else break
        }
        return idx.coerceIn(0, playableFiles.lastIndex)
    }

    /** 启动第 [index] 段，从段内 [localMillis] 开始解码。需在 [commandMutex] 内调用。 */
    private fun prepareSegmentLocked(index: Int, localMillis: Long, expectedSeq: Int) {
        if (closed || expectedSeq != commandSeq) return
        val file = playableFiles.getOrNull(index) ?: return
        val info = MediaProbe.probe(file, ffmpegPath)
        if (closed || expectedSeq != commandSeq) return

        if (!info.hasVideo && !info.hasAudio) {
            source?.stop()
            source = null
            audio?.release()
            audio = null
            _state.update {
                it.copy(
                    phase = PlaybackPhase.FAILED,
                    error = "无法解码媒体流：${file.name}",
                )
            }
            return
        }

        segmentIndex = index
        segmentOffsetMillis = localMillis
        streamStartGlobalMillis = segmentStarts.getOrElse(index) { 0L } + localMillis
        decodedFrames = 0L

        source?.stop()
        val videoSource = FfmpegVideoSource(ffmpegPath, file, info).also { source = it }
        if (info.hasVideo) {
            videoSource.start(localMillis)
            if (closed || expectedSeq != commandSeq) {
                videoSource.stop()
                if (source === videoSource) source = null
                return
            }
        }

        audio?.release()
        AppLog.i(
            TAG,
            "prepareSegment #$index：hasVideo=${info.hasVideo} hasAudio=${info.hasAudio} " +
                "v=${info.videoCodec} a=${info.audioCodec} fps=${info.fps} dur=${info.durationMillis}",
        )
        audio = if (info.hasAudio) {
            AudioOutput(ffmpegPath, file).also {
                it.setVolume(if (_state.value.muted) 0f else _state.value.volume)
                it.start(localMillis, speed, startPaused = paused)
            }
        } else {
            AppLog.w(TAG, "这一段没有音轨，不建 AudioOutput（hasAudio=false）")
            null
        }
        if (closed || expectedSeq != commandSeq) {
            videoSource.stop()
            if (source === videoSource) source = null
            audio?.release()
            audio = null
            return
        }
        // 新音频进程重新获得一次机会，健康检查从头开始
        audioClockUsable = true

        resetClock(keepPaused = paused)
        _state.update {
            it.copy(
                media = info,
                segmentIndex = index,
                phase = if (paused) PlaybackPhase.PAUSED else PlaybackPhase.PLAYING,
            )
        }

        startLoop(videoSource, info, ++generation)
    }

    private fun startLoop(videoSource: FfmpegVideoSource, info: MediaInfo, myGeneration: Int) {
        playJob?.cancel()
        playJob = scope.launch {
            if (!info.hasVideo) {
                // 纯音频：没有帧循环，靠一个轻量心跳把进度推给 UI
                runAudioOnlyLoop(myGeneration)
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

                val bitmap = runCatching { toImageBitmap(bytes, info.width, info.height) }.getOrNull()
                if (bitmap != null && !closed && myGeneration == generation) {
                    _frame.value = bitmap
                }
                frameIndex++
                decodedFrames = frameIndex

                _state.update {
                    it.copy(
                        positionMillis = computeFrameGlobalMillis(loopStreamStart, frameIndex, frameDurationMs),
                        phase = if (paused) PlaybackPhase.PAUSED else PlaybackPhase.PLAYING,
                    )
                }

                applyAbRepeatIfNeeded()
                if (frameIndex == 1L && paused) {
                    while (paused && !closed && myGeneration == generation) {
                        delay(16)
                    }
                    if (closed || myGeneration != generation) return@launch
                }
            }

            if (myGeneration == generation && !closed) {
                onSegmentEnded(info, frameIndex, fps)
            }
        }
    }

    private suspend fun runAudioOnlyLoop(myGeneration: Int) {
        while (!closed && myGeneration == generation) {
            while (paused && !closed && myGeneration == generation) {
                delay(32)
            }
            if (closed || myGeneration != generation) return
            delay(200)
            if (closed || myGeneration != generation) return
            if (paused) continue
            val pos = currentPositionMillis()
            _state.update { it.copy(positionMillis = pos) }
            val segEnd = segmentStarts.getOrElse(segmentIndex) { 0L } +
                segmentDurations.getOrElse(segmentIndex) { 0L }
            if (segEnd > 0L && pos >= segEnd) break
            applyAbRepeatIfNeeded()
        }
        if (myGeneration == generation && !closed) {
            val idx = segmentIndex
            val info = MediaInfo(0, 0, 30.0, segmentDurations.getOrElse(idx) { 0L }, false, true, "", "")
            onSegmentEnded(info, 0L, 30.0)
        }
    }

    /** 到 EOF：先修正 ffprobe 报错的时长，再决定是切段、循环还是收尾。 */
    private suspend fun onSegmentEnded(info: MediaInfo, frames: Long, fps: Double) {
        val actualLocal = computeActualSegmentDurationMillis(
            segmentOffsetMillis = segmentOffsetMillis,
            decodedFrames = frames,
            fps = fps,
            declaredMillis = info.durationMillis,
            hasVideo = info.hasVideo,
        )
        val declaredLocal = info.durationMillis
        if (info.hasVideo && actualLocal > declaredLocal + 500L) {
            // 直播 FLV 的容器时长常年偏短，以实际解出来的帧数为准
            val delta = actualLocal - declaredLocal
            segmentDurations[segmentIndex] = actualLocal
            measuredDuration += delta
            val newStarts = LongArray(segmentStarts.size)
            var acc = 0L
            for (i in segmentDurations.indices) {
                newStarts[i] = acc
                acc += segmentDurations[i]
            }
            segmentStarts = newStarts
            AppLog.w(TAG, "第 ${segmentIndex + 1} 段实际时长 ${actualLocal}ms，修正容器报的 ${declaredLocal}ms")
            _state.update { it.copy(durationMillis = acc) }
            if (!closed) reloadSessionMarkers(segmentDurations)
        }

        val hasNext = segmentIndex < playableFiles.lastIndex
        val repeat = _state.value.repeatMode
        when {
            repeat == PlaybackRepeatMode.ONE && playableFiles.size > 1 -> {
                commandMutex.withLock {
                    if (!closed) {
                        paused = false
                        prepareSegmentLocked(segmentIndex, 0L, commandSeq)
                    }
                }
            }

            hasNext -> {
                val next = segmentIndex + 1
                commandMutex.withLock {
                    if (!closed) prepareSegmentLocked(next, 0L, commandSeq)
                }
            }

            repeat == PlaybackRepeatMode.ONE || repeat == PlaybackRepeatMode.ALL -> {
                commandMutex.withLock {
                    if (!closed) {
                        paused = false
                        prepareSegmentLocked(0, 0L, commandSeq)
                    }
                }
            }

            else -> {
                _state.update {
                    it.copy(
                        phase = PlaybackPhase.ENDED,
                        positionMillis = it.durationMillis,
                    )
                }
                audio?.stop()
            }
        }
    }

    /** 越过 B 点时回跳 A。 */
    private fun applyAbRepeatIfNeeded() {
        val target = checkAbRepeatLoopTarget(currentPositionMillis(), _state.value.abRepeat)
        if (target != null) {
            seekTo(target)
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
            val deltaMedia = mediaMillis - wallStartMediaMillis
            val targetWall = wallStartNanos + (deltaMedia * 1_000_000.0 / curSpeed).toLong()
            val remain = targetWall - System.nanoTime()
            if (remain <= 0L) return
            val audioLocal = if (audioClockUsable) audioClockMillis() else null
            if (audioLocal != null) {
                val audioGlobal = segmentStarts.getOrElse(segmentIndex) { 0L } + audioLocal
                if (audioGlobal >= mediaMillis) return
            }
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
        if (!a.available || !audioClockUsable) return null

        val local = a.positionMillis
        if (paused) return local
        val now = System.nanoTime()
        synchronized(audioProbeLock) {
            if (!audioClockUsable) return null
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
        }
        return local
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

    /** BGRA 裸字节 → Compose 位图。零色彩转换，直接交给 Skia。 */
    private fun toImageBitmap(bytes: ByteArray, width: Int, height: Int): ImageBitmap {
        val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
        val image = Image.makeRaster(info, bytes, width * 4)
        synchronized(pendingLock) {
            if (closed) {
                runCatching { image.close() }
            } else {
                while (pendingClose.size >= 5) {
                    runCatching { pendingClose.removeFirst().close() }
                }
                pendingClose.addLast(image)
            }
        }
        return image.toComposeImageBitmap()
    }

    private companion object {
        const val TAG = "PlaybackController"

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
