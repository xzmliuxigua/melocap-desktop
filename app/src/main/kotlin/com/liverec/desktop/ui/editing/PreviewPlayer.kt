package com.liverec.desktop.ui.editing

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.WindowsTimerPrecision
import com.liverec.desktop.editing.AudioEnhanceFilters
import com.liverec.desktop.editing.ClipAudioDucking
import com.liverec.desktop.editing.ClipKeyframes
import com.liverec.desktop.editing.DuckingEnvelope
import com.liverec.desktop.editing.ExportAudioSlice
import com.liverec.desktop.editing.ExportSlice
import com.liverec.desktop.editing.KeyframeProperty
import com.liverec.desktop.editing.SfxSynthesizer
import com.liverec.desktop.editing.sanitizeFadePair
import com.liverec.desktop.player.AudioOutput
import com.liverec.desktop.player.FfmpegVideoSource
import com.liverec.desktop.player.FlvFastSeeker
import com.liverec.desktop.player.FlvFeedSession
import com.liverec.desktop.player.FlvSeekPlan
import com.liverec.desktop.player.LibMpvPlaybackEngine
import com.liverec.desktop.player.LibMpvRuntime
import com.liverec.desktop.player.ManagedSkiaFrame
import com.liverec.desktop.player.MediaInfo
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.player.MpvLoadOutcome
import com.liverec.desktop.player.VideoColorSpace
import com.liverec.desktop.player.terminatePlayerProcess
import java.io.BufferedInputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.ImageInfo

/**
 * 编辑页中栏的实时预览播放器。
 *
 * ## 为什么不用窗口级 [com.liverec.desktop.player.PlaybackController]
 *
 * 那个播放器的时间轴是「素材自己的时间轴」：给它一场录制，它从 0 播到结尾。
 * 而预览要的是**成片时间轴** —— 第 8 秒可能已经跳到另一份文件、
 * 可能是 2x 倍速裁剪片段、也可能落在一张图片上。两套坐标混用就会出现
 * 「时间线 8 秒处显示的是第 2 秒的画面」。
 *
 * 所以这里直接吃 [ExportSlice] 列表（和导出**同一份**切片表，`planExport` 的产物），
 * 播什么、从哪开始、倍速/静音/音量增益全部由它说了算。预览和成片因此不可能对不上。
 *
 * ## 拖动播放头
 *
 * 拖动时 seek 以每帧一次的频率打进来。这里用单工常驻的追帧协程 + [LatestScrubQueue]：
 * 静止起手时短暂合并突发电平，解码完一帧立刻上屏并马上追最新目标（不再反复空等防抖窗口），
 * 且单帧追帧仅分配 1 份帧缓冲，并纳入 `scrubSource` 生命周期，切播放/退出立刻中断无孤儿进程。
 *
 * 线程：解码在 [Dispatchers.IO] 上跑，对外只暴露 StateFlow。UI 侧只读不写。
 */
internal fun computePreviewSliceStart(
    cursorMillis: Long,
    sliceAtMillis: Long,
    sliceInMillis: Long,
    sliceDurationMillis: Long,
    speed: Float = 1f,
): Pair<Long, Long> {
    val safeSpeed = com.liverec.desktop.editing.sanitizeSpeed(speed)
    val clampedCursor = cursorMillis.coerceIn(sliceAtMillis, sliceAtMillis + sliceDurationMillis)
    val localIn = sliceInMillis + ((clampedCursor - sliceAtMillis) * safeSpeed).toLong()
    return clampedCursor to localIn
}

/** 把成片时间 [millis] 映射到切片对应素材的本地时间点（考虑倍速、曲线变速、倒放与切片边界）。 */
internal fun computeScrubLocalMillis(millis: Long, slice: ExportSlice): Long {
    val offsetInTimeline = (millis - slice.atMillis).coerceAtLeast(0L)
    val curve = slice.speedCurve
    val sourceOffset = if (curve != null && !slice.isStill) {
        curve.timelineToSourceMillis(offsetInTimeline, slice.sourceDurationMillis)
    } else {
        val safeSpeed = slice.speed.coerceIn(MIN_PREVIEW_SPEED, MAX_PREVIEW_SPEED)
        (offsetInTimeline * safeSpeed).toLong()
    }
    val safeOut = slice.outMillis.coerceAtLeast(slice.inMillis)
    val rawLocal = if (slice.reversed) {
        safeOut - sourceOffset
    } else {
        slice.inMillis + sourceOffset
    }
    return rawLocal.coerceIn(slice.inMillis, safeOut)
}

/** 计算 J/K/L 穿梭倍速切换：默认 `1 -> 2 -> 4`，支持 [maxRate] 扩展到 `8×`，暂停归 `0`。 */
internal fun nextShuttleSpeed(current: Float, direction: Int, maxRate: Float = 4f): Float {
    val cap = maxRate.coerceIn(1f, 8f)
    return when {
        direction > 0 -> when {
            current >= 3.5f -> if (cap >= 8f) 8f else 4f
            current >= 1.5f -> minOf(4f, cap)
            current >= 0.5f -> minOf(2f, cap)
            else -> 1f
        }
        direction < 0 -> when {
            current <= -3.5f -> if (cap >= 8f) -8f else -4f
            current <= -1.5f -> -minOf(4f, cap)
            current <= -0.5f -> -minOf(2f, cap)
            else -> -1f
        }
        else -> 0f
    }
}

/**
 * 16bit 小端 PCM 增益缩放，支持 `0f..2f`（含静音与 200% 增益并做 Int16 饱和截断）。
 */
internal fun applyPcm16Gain(buffer: ByteArray, length: Int, volume: Float) {
    val safe = volume.coerceIn(0f, MAX_PREVIEW_VOLUME)
    val usable = length.coerceAtMost(buffer.size)
    if (usable <= 0) return
    if (safe <= SILENT_VOLUME_THRESHOLD) {
        buffer.fill(0, 0, usable)
        return
    }
    if (safe in 0.999f..1.001f) return
    var i = 0
    while (i + 1 < usable) {
        val sample = ((buffer[i + 1].toInt() shl 8) or (buffer[i].toInt() and 0xFF)).toShort()
        val scaled = (sample * safe).toInt().coerceIn(-32768, 32767)
        buffer[i] = (scaled and 0xFF).toByte()
        buffer[i + 1] = ((scaled shr 8) and 0xFF).toByte()
        i += 2
    }
}

/**
 * 计算切片在输出时间偏移 [elapsedMs] 处的线性淡入/淡出增益（`0f..1f`）。
 * 淡入 + 淡出超过 [totalDurationMs] 时通过 [sanitizeFadePair] 按比例缩放，与导出滤镜保持一致。
 */
internal fun computeFadeGain(
    elapsedMs: Long,
    totalDurationMs: Long,
    fadeInMs: Long,
    fadeOutMs: Long,
): Float {
    if (totalDurationMs <= 0L) return 1f
    val (safeIn, safeOut) = sanitizeFadePair(fadeInMs, fadeOutMs, totalDurationMs)
    if (safeIn <= 0L && safeOut <= 0L) return 1f
    val t = elapsedMs.coerceIn(0L, totalDurationMs)
    val inGain = if (safeIn > 0L && t < safeIn) {
        (t.toDouble() / safeIn.toDouble()).toFloat()
    } else {
        1f
    }
    val outStart = totalDurationMs - safeOut
    val outGain = if (safeOut > 0L && t > outStart) {
        ((totalDurationMs - t).toDouble() / safeOut.toDouble()).toFloat()
    } else {
        1f
    }
    return minOf(inGain, outGain).coerceIn(0f, 1f)
}

/**
 * 16bit 小端 PCM 增益与逐采样线性淡入/淡出缩放，消除块级音量跳变导致的爆音与拉链噪声。
 * 当 [fadeInMs] 与 [fadeOutMs] 均为 0 时直接复用 [applyPcm16Gain] 快速路径。
 */
internal fun applyPcm16GainWithFade(
    buffer: ByteArray,
    length: Int,
    baseVolume: Float,
    frameStartElapsedMs: Long,
    sampleRate: Int,
    channels: Int,
    speed: Float,
    totalDurationMs: Long,
    fadeInMs: Long,
    fadeOutMs: Long,
) {
    applyPcm16GainWithFadeDouble(
        buffer = buffer,
        length = length,
        baseVolume = baseVolume,
        frameStartElapsedMs = frameStartElapsedMs.toDouble(),
        sampleRate = sampleRate,
        channels = channels,
        speed = speed,
        totalDurationMs = totalDurationMs,
        fadeInMs = fadeInMs,
        fadeOutMs = fadeOutMs,
    )
}

private fun applyPcm16GainWithFadeDouble(
    buffer: ByteArray,
    length: Int,
    baseVolume: Float,
    frameStartElapsedMs: Double,
    sampleRate: Int,
    channels: Int,
    speed: Float,
    totalDurationMs: Long,
    fadeInMs: Long,
    fadeOutMs: Long,
    volumeKeyframes: ClipKeyframes = ClipKeyframes.EMPTY,
    duckingEnvelope: DuckingEnvelope? = null,
    sliceGlobalStartMs: Long = 0L,
) {
    val hasVolKf = volumeKeyframes.hasTrack(KeyframeProperty.VOLUME)
    val hasDuck = duckingEnvelope != null && !duckingEnvelope.isEmpty
    if (fadeInMs <= 0L && fadeOutMs <= 0L && !hasVolKf && !hasDuck) {
        applyPcm16Gain(buffer, length, baseVolume)
        return
    }
    val usable = length.coerceAtMost(buffer.size)
    if (usable <= 0) return
    if (totalDurationMs <= 0L || sampleRate <= 0 || channels <= 0) {
        applyPcm16Gain(buffer, usable, baseVolume)
        return
    }
    val (safeIn, safeOut) = sanitizeFadePair(fadeInMs, fadeOutMs, totalDurationMs)
    if (safeIn <= 0L && safeOut <= 0L && !hasVolKf && !hasDuck) {
        applyPcm16Gain(buffer, usable, baseVolume)
        return
    }
    val safeBase = baseVolume.coerceIn(0f, MAX_PREVIEW_VOLUME)
    if (!hasVolKf && safeBase <= SILENT_VOLUME_THRESHOLD) {
        buffer.fill(0, 0, usable)
        return
    }
    val frameSize = channels * 2
    val frameCount = usable / frameSize
    if (frameCount <= 0) return
    val safeSpeed = if (speed.isFinite() && speed > 0f) {
        speed.coerceIn(MIN_PREVIEW_SPEED, MAX_PREVIEW_SPEED)
    } else {
        1f
    }
    val msPerFrame = (1000.0 * safeSpeed) / sampleRate.toDouble()
    val durD = totalDurationMs.toDouble()
    val inD = safeIn.toDouble()
    val outD = safeOut.toDouble()
    val outStart = durD - outD
    for (f in 0 until frameCount) {
        val elapsed = (frameStartElapsedMs + f * msPerFrame).coerceIn(0.0, durD)
        val inGain = if (safeIn > 0L && elapsed < inD) (elapsed / inD).toFloat() else 1f
        val outGain = if (safeOut > 0L && elapsed > outStart) ((durD - elapsed) / outD).toFloat() else 1f
        val volNow = if (hasVolKf) {
            volumeKeyframes.evaluate(KeyframeProperty.VOLUME, elapsed.toLong(), safeBase)
        } else {
            safeBase
        }
        val duckMul = if (hasDuck) {
            duckingEnvelope!!.sampleAt(sliceGlobalStartMs + elapsed.toLong())
        } else {
            1f
        }
        val gain = (volNow * minOf(inGain, outGain).coerceIn(0f, 1f) * duckMul).coerceIn(0f, MAX_PREVIEW_VOLUME)
        val frameByteOffset = f * frameSize
        if (gain <= SILENT_VOLUME_THRESHOLD) {
            buffer.fill(0, frameByteOffset, frameByteOffset + frameSize)
        } else if (gain !in 0.999f..1.001f) {
            var ch = 0
            while (ch < channels) {
                val i = frameByteOffset + ch * 2
                val sample = ((buffer[i + 1].toInt() shl 8) or (buffer[i].toInt() and 0xFF)).toShort()
                val scaled = (sample * gain).toInt().coerceIn(-32768, 32767)
                buffer[i] = (scaled and 0xFF).toByte()
                buffer[i + 1] = ((scaled shr 8) and 0xFF).toByte()
                ch++
            }
        }
    }
}

/** 计算当前播放时刻画面淡入/淡出应叠加的纯黑遮罩透明度（`0f` 无遮罩，`1f` 全黑）。 */
fun computeVideoFadeAlpha(slice: ExportSlice?, positionMillis: Long): Float {
    if (slice == null || slice.isStill || slice.disabled) return 0f
    return (1f - computeFadeGain(
        elapsedMs = positionMillis - slice.atMillis,
        totalDurationMs = slice.durationMillis,
        fadeInMs = slice.fadeInMillis,
        fadeOutMs = slice.fadeOutMillis,
    )).coerceIn(0f, 1f)
}

/**
 * 把管道读入的 [totalBytes] 按 [frameSize] 字节帧边界对齐消费，并将未满一帧的尾字节搬回缓冲区开头，
 * 避免 16bit 立体声 PCM 因丢弃 1~3 字节产生高低字节错位爆音或左右声道互换。
 *
 * @return 留在 [chunk] 开头等待下一轮拼接的剩余字节数（`0 until frameSize`）。
 */
internal inline fun drainAlignedPcmFrames(
    chunk: ByteArray,
    totalBytes: Int,
    frameSize: Int,
    onAlignedBytes: (usableBytes: Int) -> Unit,
): Int {
    if (totalBytes <= 0 || frameSize <= 0) return 0
    val usable = totalBytes - (totalBytes % frameSize)
    if (usable > 0) {
        onAlignedBytes(usable)
    }
    val remainder = totalBytes - usable
    if (remainder > 0) {
        System.arraycopy(chunk, usable, chunk, 0, remainder)
    }
    return remainder
}

/**
 * 判断相邻两个切片是否同源、同速、同静音状态且素材时间连续（如按 S 分割的两段），
 * 满足条件时可直接复用正在运行的视频/音频解码流，做到 0ms 无缝跨切点。
 */
internal fun canContinueSeamlessSlice(prev: ExportSlice, next: ExportSlice): Boolean {
    if (prev.isStill || next.isStill || prev.reversed || next.reversed || prev.disabled || next.disabled) return false
    if (prev.speedCurve != null || next.speedCurve != null) return false
    if (prev.audioEnhance != next.audioEnhance) return false
    if (prev.file.absolutePath != next.file.absolutePath) return false
    val prevSpeed = prev.speed.coerceIn(MIN_PREVIEW_SPEED, MAX_PREVIEW_SPEED)
    val nextSpeed = next.speed.coerceIn(MIN_PREVIEW_SPEED, MAX_PREVIEW_SPEED)
    if (abs(prevSpeed - nextSpeed) > 0.001f) return false
    val prevSilent = prev.muted || !prev.keyframes.hasNonZeroVolume(prev.volume)
    val nextSilent = next.muted || !next.keyframes.hasNonZeroVolume(next.volume)
    if (prevSilent != nextSilent) return false
    if (prev.audioFadeInMillis > 0L || prev.audioFadeOutMillis > 0L ||
        next.audioFadeInMillis > 0L || next.audioFadeOutMillis > 0L
    ) {
        return false
    }
    return abs(next.inMillis - prev.outMillis) <= SEAMLESS_GAP_TOLERANCE_MS
}

internal fun isPreviewAudioClockHealthy(
    advancedSourceMs: Long,
    wallElapsedMs: Long,
    speed: Float,
): Boolean {
    val safeSpeed = speed.coerceIn(MIN_PREVIEW_SPEED, MAX_PREVIEW_SPEED)
    val minExpected = (wallElapsedMs * safeSpeed / 3.0).toLong().coerceAtLeast(50L)
    return advancedSourceMs >= minExpected
}

/** 保持预览时钟单调不回拨，杜绝音频迟到或切回降级时把画面死死冻住。 */
internal fun advanceMonotonicPreviewClock(
    candidateMillis: Long,
    lastClockMillis: Long,
): Long = if (lastClockMillis >= 0L) maxOf(candidateMillis, lastClockMillis) else candidateMillis

/** 按视频总时长动态放宽拖动打断阈值，防止 3 小时时间轴每拖 1 像素就强杀重扫。 */
internal fun shouldAbortActiveScrub(
    targetPosMs: Long,
    decodingTargetMs: Long,
    totalDurationMs: Long,
    decodingElapsedMs: Long,
): Boolean {
    if (decodingTargetMs < 0L || decodingElapsedMs < 120L) return false
    val minJumpMs = maxOf(1_500L, (totalDurationMs / 60L).coerceAtMost(30_000L))
    return abs(targetPosMs - decodingTargetMs) > minJumpMs
}

/** 判断两次切片快照是否仅有音量或静音变化（无需重建 FFmpeg 解码管线）。 */
internal fun slicesDifferOnlyByAudio(
    oldSlices: List<ExportSlice>,
    newSlices: List<ExportSlice>,
): Boolean {
    if (oldSlices.size != newSlices.size) return false
    for (i in oldSlices.indices) {
        val a = oldSlices[i]
        val b = newSlices[i]
        if (a.file != b.file ||
            a.inMillis != b.inMillis ||
            a.outMillis != b.outMillis ||
            a.atMillis != b.atMillis ||
            a.isStill != b.isStill ||
            abs(a.speed - b.speed) > 0.0005f ||
            a.speedCurve != b.speedCurve ||
            a.reversed != b.reversed ||
            a.disabled != b.disabled
        ) {
            return false
        }
    }
    return true
}

/** 有界 LRU 缓存；淘汰和清空时在锁外回调 [onEvict] 安全释放底层资源。 */
internal class BoundedLruCache<K, V>(
    private val maxEntries: Int,
    private val onEvict: (V) -> Unit,
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive: $maxEntries" }
    }

    private val lock = Any()
    private val entries = LinkedHashMap<K, V>(maxEntries + 1, 0.75f, true)

    fun get(key: K): V? = synchronized(lock) { entries[key] }

    fun put(key: K, value: V) {
        val evicted = ArrayList<V>(2)
        synchronized(lock) {
            val previous = entries.put(key, value)
            if (previous != null && previous !== value) {
                evicted += previous
            }
            val iter = entries.entries.iterator()
            while (entries.size > maxEntries && iter.hasNext()) {
                evicted += iter.next().value
                iter.remove()
            }
        }
        evicted.forEach(onEvict)
    }

    fun clear() {
        val removed: List<V>
        synchronized(lock) {
            removed = entries.values.toList()
            entries.clear()
        }
        removed.forEach(onEvict)
    }

    fun size(): Int = synchronized(lock) { entries.size }
}

private const val MIN_PREVIEW_SPEED = 0.15f
private const val MAX_PREVIEW_SPEED = 8f
private const val MAX_PREVIEW_VOLUME = 2f
private const val SILENT_VOLUME_THRESHOLD = 0.001f
private const val SEAMLESS_GAP_TOLERANCE_MS = 50L

class PreviewPlayer(private val ffmpegPath: String) {

    private data class TimelineSnapshot(
        val slices: List<ExportSlice> = emptyList(),
        val totalMillis: Long = 0L,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _frame = MutableStateFlow<ManagedSkiaFrame?>(null)
    val frame: StateFlow<ManagedSkiaFrame?> = _frame.asStateFlow()

    /** 受 [frameLock] 保护的近期上屏帧队列：保留最多 3 帧防渲染线程绘制中提前关闭，淘汰帧一律在锁外释放。 */
    private val pendingClose = ArrayDeque<ManagedSkiaFrame>()

    /** 受 [frameLock] 保护的 1ms 系统定时器租约，仅在连续视频播放期间持有，halt/release/finally 幂等归还。 */
    private var activeTimerLease: WindowsTimerPrecision.Lease? = null

    private val _positionMillis = MutableStateFlow(0L)
    val positionMillis: StateFlow<Long> = _positionMillis.asStateFlow()

    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing.asStateFlow()

    private val _shuttleSpeed = MutableStateFlow(0f)
    val shuttleSpeed: StateFlow<Float> = _shuttleSpeed.asStateFlow()

    /** 不可变时间线快照，保证播放/追帧读取切片列表与总时长始终原子一致、绝不并发越界。 */
    @Volatile
    private var timeline = TimelineSnapshot()

    /** 独立音频 / BGM 轨切片快照；不参与视频主时钟，支持播放期间零黑闪热更新。 */
    @Volatile
    private var audioSlices: List<ExportAudioSlice> = emptyList()

    private val bgmEngine = BgmPreviewEngine(ffmpegPath)

    /** 可选的实时自动闪避包络提供者（由 UI 层根据主轨已缓存波形实时预计算并热替换）。 */
    @Volatile
    private var duckingEnvelopeProvider: ((ExportAudioSlice) -> DuckingEnvelope?)? = null

    fun setDuckingEnvelopeProvider(provider: ((ExportAudioSlice) -> DuckingEnvelope?)?) {
        duckingEnvelopeProvider = provider
    }

    private var job: Job? = null

    /** 拖动播放头时的追帧协程，与 [job] 分开，避免互相 cancel 导致画面停在半路。 */
    private var scrubJob: Job? = null

    /** 拖动中要追到的最新位置；追帧协程每解完一帧就来取一次，取走即清零。 */
    private val scrubQueue = LatestScrubQueue()

    /** 开始拖动前是否在播。松手时要还原成同样的状态。 */
    private var resumeAfterScrub = false

    @Volatile
    private var scrubbing = false

    @Volatile
    private var decodingScrubTargetMs: Long = -1L

    @Volatile
    private var decodingScrubStartedNanos: Long = 0L

    @Volatile
    private var lastDecodedKey: String? = null

    private var activeSliceAudioState = AUDIO_STATE_IDLE

    private val mediaLock = Any()

    @Volatile
    private var source: FfmpegVideoSource? = null

    /** 正在运行中的单帧追帧解码源；halt/release 时同步强杀，杜绝阻塞 15s 或残留孤儿进程。 */
    @Volatile
    private var scrubSource: FfmpegVideoSource? = null

    private var trimPreviewJob: Job? = null
    private var trimPreviewGeneration = 0L
    private var trimPreviewRequest: Pair<File, Long>? = null

    @Volatile
    private var audioEngine: PreviewAudioEngine? = null

    /** 待异步释放的资源集合；保证 `halt()` 后立刻 `release()` 也不会因 `scope.cancel()` 遗漏清理。 */
    private val pendingStopSources = LinkedHashSet<FfmpegVideoSource>()
    private val pendingStopAudios = LinkedHashSet<PreviewAudioEngine>()

    private val cleanupExecutor: ExecutorService = Executors.newFixedThreadPool(2) { runnable ->
        Thread(runnable, "liverec-preview-cleanup-${CLEANUP_THREAD_SEQ.incrementAndGet()}").apply {
            isDaemon = true
        }
    }

    /**
     * 每次停解码都 +1。旧的帧循环看到代次变了就退出，不会和新循环抢着写画面。
     */
    @Volatile
    private var generation = 0

    /** 同一份文件在一次预览里会被反复起解码，探测结果按文件指纹缓存。 */
    private val probeCache = ConcurrentHashMap<String, MediaInfo>()

    /** 纯内存音轨存在缓存，供 UI 线程 [updateSliceAudio] 零 I/O 判定。 */
    private val hasAudioByPath = ConcurrentHashMap<String, Boolean>()

    /** 保护 `_frame` 发布与 `release()` 原子性，确保释放后绝不再发布新帧。 */
    private val frameLock = Any()

    /**
     * 图片解码结果有界 LRU 缓存（上限 24 张）。
     * 缓存自身独立持有一份 [ManagedSkiaFrame] 引用，淘汰/清空时释放；命中交付给 UI 前必须先 `tryAcquire()`。
     */
    private val stillCache = BoundedLruCache<String, ManagedSkiaFrame>(MAX_STILL_CACHE_ENTRIES) { it.release() }

    /** 拖动/缩放预览近邻帧有界 LRU 缓存（降采样小图，独立持有一份引用，命中 0ms 出帧）。 */
    private val scrubFrameCache = BoundedLruCache<String, ManagedSkiaFrame>(MAX_SCRUB_CACHE_ENTRIES) { it.release() }

    @Volatile
    private var released = false

    // ── 进程内 libmpv 常驻解码器（零重启毫秒级寻帧、裁边与连续播放；不可用或失败时自动回退 FFmpeg） ──
    private val mpvLock = Any()
    @Volatile private var mpvEngine: LibMpvPlaybackEngine? = null
    @Volatile private var mpvUnavailable: Boolean = false
    @Volatile private var mpvLoadedPath: String? = null
    @Volatile private var mpvLoadedToken: Long = 0L
    @Volatile private var mpvActiveGen: Int = -1
    @Volatile private var mpvTrimGen: Long = -1L
    @Volatile private var mpvPlayingActive: Boolean = false
    @Volatile private var mpvInFlightToken: Long = 0L
    @Volatile private var mpvNeedsRedrawAfterNonMpv: Boolean = false
    private val mpvTokenSeq = AtomicLong(0L)

    /** 供外部或单测查询当前预览是否已启用进程内 `libmpv` 加速引擎。 */
    internal val isLibMpvActive: Boolean get() = mpvEngine != null && !mpvUnavailable

    private fun ensureMpvEngine(): LibMpvPlaybackEngine? {
        if (released || mpvUnavailable) return null
        mpvEngine?.let { return it }
        synchronized(mpvLock) {
            if (released || mpvUnavailable) return null
            mpvEngine?.let { return it }
            val api = LibMpvRuntime.loadOrNull(ffmpegPath) ?: run {
                mpvUnavailable = true
                return null
            }
            val engine = LibMpvPlaybackEngine(
                api = api,
                videoEnabled = true,
                onFrame = { token, frame -> publishMpvFrame(token, frame) },
                onTimePos = { _, _ -> },
                onEof = { false },
                onError = { _, msg -> AppLog.w(TAG, "剪辑预览 libmpv 提示：$msg") },
            )
            engine.updateViewportSize(PREVIEW_MAX_WIDTH, 540)
            if (!engine.initialize()) {
                runCatching { engine.close() }
                mpvUnavailable = true
                return null
            }
            mpvEngine = engine
            AppLog.i(TAG, "剪辑预览已启用进程内 libmpv 引擎（零重启寻帧与连续播放）")
            return engine
        }
    }

    private fun publishMpvFrame(loadToken: Long, frame: ManagedSkiaFrame) {
        var evicted: ManagedSkiaFrame? = null
        val accepted = synchronized(frameLock) {
            val tokenMatches = loadToken == mpvLoadedToken
            val allowNormal = mpvActiveGen == generation && (mpvPlayingActive || !scrubQueue.isCleared())
            val allowTrim = !_playing.value && mpvTrimGen >= 0L && mpvTrimGen == trimPreviewGeneration
            if (released || !tokenMatches || (!allowNormal && !allowTrim)) {
                false
            } else {
                if (pendingClose.size >= PENDING_CLOSE_CAPACITY) {
                    evicted = pendingClose.removeFirst()
                }
                pendingClose.addLast(frame)
                _frame.value = frame
                true
            }
        }
        if (!accepted) {
            frame.release()
        } else {
            evicted?.release()
        }
    }

    private fun pauseMpvKeepWarm(markNonMpvOverlay: Boolean = false) {
        val eng = mpvEngine ?: return
        val needCancelLoad = synchronized(mpvLock) {
            if (mpvInFlightToken != 0L) {
                mpvLoadedPath = null
                true
            } else {
                false
            }
        }
        synchronized(frameLock) {
            mpvPlayingActive = false
            mpvActiveGen = -1
            mpvTrimGen = -1L
            if (markNonMpvOverlay) mpvNeedsRedrawAfterNonMpv = true
        }
        // 无论是否正在取消加载，均必须发 pause=true，彻底杜绝加载期暂停后台继续出声
        eng.setPaused(true)
        if (needCancelLoad) {
            eng.cancelPendingLoad(mpvTokenSeq.incrementAndGet())
        }
    }

    /** 仅当仍属于 [expectedGen] 代次时才停掉 mpv，防止旧协程 finally 踩死新起播代次。 */
    private fun pauseMpvIfCurrentGen(expectedGen: Int, markNonMpvOverlay: Boolean = false) {
        val shouldPause = synchronized(frameLock) {
            if (expectedGen == generation) {
                mpvPlayingActive = false
                mpvActiveGen = -1
                if (markNonMpvOverlay) mpvNeedsRedrawAfterNonMpv = true
                true
            } else {
                false
            }
        }
        if (shouldPause) {
            mpvEngine?.setPaused(true)
        }
    }

    // ------------------------------------------------------------ 时间线

    /** 纯音频属性热更新：仅音量/静音变更时直接更新音频增益与切片快照，免重启解码器与画面黑闪。 */
    fun updateSliceAudio(updatedSlices: List<ExportSlice>): Boolean {
        val currentTimeline = timeline
        if (!slicesDifferOnlyByAudio(currentTimeline.slices, updatedSlices)) return false
        val nextSnapshot = TimelineSnapshot(updatedSlices.toList(), currentTimeline.totalMillis)
        val playingNow: Boolean
        val curSlice: ExportSlice?
        val engine: PreviewAudioEngine?
        val audioState: Int
        val mpvPlayingNow: Boolean
        synchronized(frameLock) {
            if (released) return false
            timeline = nextSnapshot
            playingNow = _playing.value
            curSlice = if (playingNow) sliceAt(nextSnapshot, _positionMillis.value) else null
            engine = audioEngine
            audioState = activeSliceAudioState
            mpvPlayingNow = mpvPlayingActive
        }
        if (playingNow && curSlice != null && !curSlice.isStill && !curSlice.reversed &&
            abs(_shuttleSpeed.value) < 0.05f
        ) {
            val localOut = (_positionMillis.value - curSlice.atMillis).coerceIn(0L, curSlice.durationMillis)
            val baseVol = curSlice.keyframes.evaluate(KeyframeProperty.VOLUME, localOut, curSlice.volume)
            val wantsAudio = !curSlice.muted && (baseVol > SILENT_VOLUME_THRESHOLD || curSlice.keyframes.hasNonZeroVolume(curSlice.volume))
            if (mpvPlayingNow) {
                mpvEngine?.let { mpv ->
                    mpv.setMuted(!wantsAudio)
                    val fadeMul = computeFadeGain(localOut, curSlice.durationMillis, curSlice.audioFadeInMillis, curSlice.audioFadeOutMillis)
                    mpv.setGain(if (wantsAudio) baseVol * fadeMul else 0f)
                    mpv.setAudioFilter(AudioEnhanceFilters.buildMpvLavfiSpec(curSlice.audioEnhance))
                }
                return true
            }
            when (audioState) {
                AUDIO_STATE_SILENT -> {
                    // 禁止在 UI 线程触发 ffprobe/stat：已知无音轨则免重启，有音轨或未知则回退 setSlices 重建音频流
                    if (hasAudioByPath[curSlice.file.absolutePath] != false) return false
                }
                AUDIO_STATE_RUNNING -> {
                    val gain = if (wantsAudio) baseVol else 0f
                    engine?.setVolume(gain)
                    engine?.setFades(curSlice.audioFadeInMillis, curSlice.audioFadeOutMillis)
                }
                // AUDIO_STATE_IDLE：处于起播或切段窗口，runFrom 启动音频前会在 frameLock 下重读最新 timeline
            }
        }
        return true
    }

    /** 换时间线。正在播就用新时间线从当前位置续上，不打断用户的观看位置。 */
    fun setSlices(newSlices: List<ExportSlice>, total: Long) {
        val safeTotal = total.coerceAtLeast(0L)
        val snapshot = TimelineSnapshot(newSlices.toList(), safeTotal)
        val shouldRestart: Boolean
        val pos: Long
        synchronized(frameLock) {
            if (released) return
            timeline = snapshot
            lastDecodedKey = null
            pos = _positionMillis.value.coerceIn(0L, safeTotal)
            shouldRestart = _playing.value
            if (!shouldRestart) {
                _positionMillis.value = pos
                if (snapshot.slices.isEmpty()) {
                    mpvPlayingActive = false
                    mpvActiveGen = -1
                    mpvNeedsRedrawAfterNonMpv = true
                    _frame.value = null
                    return
                }
            }
        }
        if (shouldRestart) {
            restart(pos)
        } else {
            scrubTo(pos, immediate = true)
        }
    }

    /** 更新独立音频 / BGM 轨切片；正常倍速播放时热同步至 [bgmEngine]，不重启视频解码器。 */
    fun setAudioSlices(slices: List<ExportAudioSlice>) {
        if (released) return
        val copy = slices.toList()
        val syncPos: Long?
        synchronized(frameLock) {
            if (released) return
            audioSlices = copy
            syncPos = if (_playing.value && abs(_shuttleSpeed.value) < 0.05f) {
                _positionMillis.value
            } else {
                null
            }
        }
        if (syncPos != null) {
            bgmEngine.updateSlices(copy, syncPos)
        }
    }

    // ------------------------------------------------------------ 控制

    fun play() {
        if (released) return
        val snap = timeline
        if (snap.slices.isEmpty()) return
        val from = if (_positionMillis.value >= snap.totalMillis) 0L else _positionMillis.value
        _shuttleSpeed.value = 0f
        _playing.value = true
        restart(from)
    }

    fun pause() {
        _shuttleSpeed.value = 0f
        if (!_playing.value) return
        _playing.value = false
        halt()
    }

    fun togglePlay() {
        if (_playing.value) pause() else play()
    }

    /** L 键正向穿梭倍速（1× → 2× → 4× → 8×）。 */
    fun shuttleForward() {
        if (released) return
        val snap = timeline
        if (snap.slices.isEmpty()) return
        val next = nextShuttleSpeed(_shuttleSpeed.value, +1, maxRate = 8f)
        val from = if (_positionMillis.value >= snap.totalMillis) 0L else _positionMillis.value
        _shuttleSpeed.value = next
        _playing.value = true
        restart(from)
    }

    /** J 键反向穿梭倒放（-1× → -2× → -4× → -8×）。 */
    fun shuttleBackward() {
        if (released) return
        val snap = timeline
        if (snap.slices.isEmpty() || snap.totalMillis <= 0L) return
        val next = nextShuttleSpeed(_shuttleSpeed.value, -1, maxRate = 8f)
        val from = if (_positionMillis.value <= 0L) snap.totalMillis else _positionMillis.value
        _shuttleSpeed.value = next
        _playing.value = true
        restart(from)
    }

    /** K+L / K+J 慢速 0.5× 穿梭预览。 */
    fun shuttleSlow(direction: Int) {
        if (released) return
        val snap = timeline
        if (snap.slices.isEmpty() || snap.totalMillis <= 0L) return
        val rate = if (direction >= 0) 0.5f else -0.5f
        val from = when {
            direction > 0 && _positionMillis.value >= snap.totalMillis -> 0L
            direction < 0 && _positionMillis.value <= 0L -> snap.totalMillis
            else -> _positionMillis.value
        }
        _shuttleSpeed.value = rate
        _playing.value = true
        restart(from)
    }

    /** K 键停止穿梭并暂停。 */
    fun shuttlePause() {
        pause()
    }

    /**
     * 精准逐帧微调（← / →）：
     * 同视频片段内且 `libmpv` 已热加载时优先调用原生 `frame-step` / `frame-back-step` 避免 60fps 跳两帧，
     * 跨段边界或静止图/倒放片段自动回退至 `±33ms` 精准寻帧。
     */
    fun stepFrame(forward: Boolean, fallbackStepMillis: Long = FRAME_STEP_MILLIS) {
        if (released) return
        if (_playing.value) pause()
        val snap = timeline
        if (snap.slices.isEmpty() || snap.totalMillis <= 0L) return
        val curPos = _positionMillis.value.coerceIn(0L, snap.totalMillis)
        val slice = sliceAt(snap, curPos)
        val delta = if (forward) fallbackStepMillis else -fallbackStepMillis
        val mpv = mpvEngine
        val (loadedPath, loadInFlight) = synchronized(mpvLock) { mpvLoadedPath to (mpvInFlightToken != 0L) }
        if (!loadInFlight &&
            slice != null &&
            !slice.isStill &&
            !slice.disabled &&
            !slice.reversed &&
            slice.speedCurve == null &&
            mpv != null &&
            loadedPath == slice.file.absolutePath
        ) {
            val curLocal = computeScrubLocalMillis(curPos, slice)
            val nearEdge = if (forward) {
                curPos + fallbackStepMillis >= slice.atMillis + slice.durationMillis
            } else {
                curPos - fallbackStepMillis <= slice.atMillis
            }
            if (!nearEdge && abs(mpv.currentLocalMillis() - curLocal) <= 120L) {
                val activeGen = synchronized(frameLock) {
                    if (released) return
                    generation++
                    scrubQueue.clear()
                    scrubJob?.cancel()
                    scrubJob = null
                    trimPreviewRequest = null
                    trimPreviewGeneration++
                    trimPreviewJob?.cancel()
                    trimPreviewJob = null
                    mpvPlayingActive = false
                    mpvTrimGen = -1L
                    mpvActiveGen = generation
                    mpvNeedsRedrawAfterNonMpv = false
                    generation
                }
                if (mpv.stepFrame(forward)) {
                    scope.launch {
                        delay(28L)
                        val observedLocal = mpv.currentLocalMillis()
                        val safeSpeed = slice.speed.coerceIn(MIN_PREVIEW_SPEED, MAX_PREVIEW_SPEED)
                        val nextGlobal = (slice.atMillis + ((observedLocal - slice.inMillis).coerceAtLeast(0L) / safeSpeed).toLong())
                            .coerceIn(slice.atMillis, (slice.atMillis + slice.durationMillis).coerceAtMost(snap.totalMillis))
                        synchronized(frameLock) {
                            if (!released && generation == activeGen && !_playing.value) {
                                _positionMillis.value = if (nextGlobal != curPos) nextGlobal else (curPos + delta).coerceIn(0L, snap.totalMillis)
                            }
                        }
                    }
                    return
                }
            }
        }
        seekTo((curPos + delta).coerceIn(0L, snap.totalMillis))
    }

    /** 跳转。播着就接着播，暂停着就只把那一帧画出来。 */
    fun seekTo(millis: Long) {
        if (released) return
        val target = millis.coerceIn(0L, timeline.totalMillis)
        _positionMillis.value = target
        if (_playing.value) {
            restart(target)
        } else {
            scrubTo(target, immediate = !scrubbing)
        }
    }

    /**
     * 拖动开始。记住拖动前是不是在播，并先停下正在跑的播放循环 ——
     * 否则播放循环会一直往 [_frame] 写帧，和追帧协程抢画面。
     */
    fun beginScrub() {
        if (released) return
        scrubbing = true
        resumeAfterScrub = _playing.value
        if (_playing.value) {
            _playing.value = false
            halt()
        }
    }

    /** 拖动结束。拖动前在播就从当前位置接着播，否则立刻补解停靠帧。 */
    fun endScrub() {
        scrubbing = false
        if (released) return
        val snap = timeline
        if (resumeAfterScrub && snap.slices.isNotEmpty()) {
            resumeAfterScrub = false
            play()
        } else {
            resumeAfterScrub = false
            if (snap.slices.isNotEmpty()) {
                scrubTo(_positionMillis.value, immediate = true)
            }
        }
    }

    /**
     * 拖动播放头。只更新目标位置，由常驻的追帧协程合并后再解。
     *
     * 位置读数立刻更新（时间码要跟手），拖动中持续出帧并在解完后立刻追最新目标。
     */
    private fun scrubTo(millis: Long, immediate: Boolean = false) {
        val targetPos = millis.coerceIn(0L, timeline.totalMillis)
        var staleSourceToAbort: FfmpegVideoSource? = null
        synchronized(frameLock) {
            if (released) return
            val hadTrimPreview = trimPreviewJob != null || trimPreviewRequest != null
            trimPreviewRequest = null
            trimPreviewGeneration++
            trimPreviewJob?.cancel()
            trimPreviewJob = null
            _positionMillis.value = targetPos
            val decodingElapsedMs = if (decodingScrubStartedNanos > 0L) {
                (System.nanoTime() - decodingScrubStartedNanos) / 1_000_000L
            } else {
                0L
            }
            if (hadTrimPreview || (
                    scrubbing && shouldAbortActiveScrub(
                        targetPosMs = targetPos,
                        decodingTargetMs = decodingScrubTargetMs,
                        totalDurationMs = timeline.totalMillis,
                        decodingElapsedMs = decodingElapsedMs,
                    )
                    )
            ) {
                synchronized(mediaLock) {
                    val activeScrub = scrubSource
                    if (activeScrub != null) {
                        pendingStopSources.add(activeScrub)
                        scrubSource = null
                        staleSourceToAbort = activeScrub
                    }
                }
            }
            scrubQueue.request(targetPos, immediate = immediate)
            if (scrubJob?.isActive == true) {
                staleSourceToAbort?.let { submitCleanup(listOf(it), emptyList(), shutdownExecutor = false) }
                return
            }
            scrubJob = scope.launch {
                val coalesce = if (mpvEngine != null) SCRUB_COALESCE_MS_MPV else SCRUB_COALESCE_MS
                scrubQueue.consume(coalesceMillis = coalesce) { target -> decodeFrameAt(target) }
            }
        }
        staleSourceToAbort?.let { submitCleanup(listOf(it), emptyList(), shutdownExecutor = false) }
    }

    /**
     * 拖动裁剪手柄期间按源素材时刻抽帧预览对应边缘画面（不改播放头坐标）。
     * 优先走进程内 libmpv 零重启寻帧；FFmpeg 回退时经 45ms 合并防抖，杜绝每像素自杀风暴。
     */
    fun previewSourceFrame(file: File, localMillis: Long) {
        val safeLocal = localMillis.coerceAtLeast(0L)
        synchronized(frameLock) {
            if (released || _playing.value) return
            scrubQueue.clear()
            scrubJob?.cancel()
            scrubJob = null
            trimPreviewRequest = file to safeLocal
            trimPreviewGeneration++
            if (trimPreviewJob == null) {
                trimPreviewJob = scope.launch { drainTrimPreviewLoop() }
            }
        }
    }

    private suspend fun drainTrimPreviewLoop() {
        val myJob = coroutineContext[Job]
        try {
            while (scope.isActive) {
                var req = synchronized(frameLock) {
                    if (released || _playing.value) {
                        trimPreviewRequest = null
                        if (trimPreviewJob === myJob) trimPreviewJob = null
                        null
                    } else {
                        val pending = trimPreviewRequest
                        if (pending == null) {
                            if (trimPreviewJob === myJob) trimPreviewJob = null
                            null
                        } else {
                            trimPreviewRequest = null
                            Triple(pending.first, pending.second, trimPreviewGeneration)
                        }
                    }
                } ?: break

                // libmpv 可用时走 16ms 节流零重启寻帧；FFmpeg 回退时先合并 45ms 内的连续拖动手势再解最新帧
                if (req.first.isFile && tryMpvTrimPreview(req.first, req.second, req.third)) {
                    delay(16)
                    continue
                }
                delay(TRIM_PREVIEW_COALESCE_MS)
                req = synchronized(frameLock) {
                    if (released || _playing.value) {
                        trimPreviewRequest = null
                        null
                    } else {
                        val newer = trimPreviewRequest
                        if (newer != null) {
                            trimPreviewRequest = null
                            Triple(newer.first, newer.second, trimPreviewGeneration)
                        } else {
                            req
                        }
                    }
                } ?: break
                decodeTrimPreviewFrame(req.first, req.second, req.third)
            }
        } finally {
            synchronized(frameLock) {
                if (trimPreviewJob === myJob) trimPreviewJob = null
            }
        }
    }

    private fun tryMpvTrimPreview(file: File, localMillis: Long, reqGen: Long): Boolean {
        val mpv = ensureMpvEngine() ?: return false
        val path = file.absolutePath
        val alreadyLoaded = synchronized(mpvLock) { mpvLoadedPath == path && mpvLoadedToken > 0L }
        if (alreadyLoaded) {
            val active = synchronized(frameLock) {
                if (released || _playing.value || trimPreviewGeneration != reqGen) false
                else {
                    mpvActiveGen = -1
                    mpvTrimGen = reqGen
                    true
                }
            }
            if (!active) return true
            mpv.setMuted(true)
            mpv.setPaused(true)
            mpv.seekLocal(localMillis, exact = false)
            return true
        }
        val info = probeOf(file)
        if (!info.hasVideo || info.width <= 0) return false
        val token = mpvTokenSeq.incrementAndGet()
        synchronized(mpvLock) {
            mpvLoadedToken = token
            mpvLoadedPath = null
            mpvInFlightToken = token
        }
        synchronized(frameLock) {
            if (released || _playing.value || trimPreviewGeneration != reqGen) {
                synchronized(mpvLock) { if (mpvInFlightToken == token) mpvInFlightToken = 0L }
                return true
            }
            mpvActiveGen = -1
            mpvTrimGen = reqGen
        }
        val outcome = try {
            mpv.loadFile(
                file = file,
                startMillis = localMillis,
                startPaused = true,
                speed = 1f,
                volume = 0f,
                muted = true,
                videoWidth = info.width,
                videoHeight = info.height,
                fps = info.fps,
                loadToken = token,
            )
        } finally {
            synchronized(mpvLock) { if (mpvInFlightToken == token) mpvInFlightToken = 0L }
        }
        if (outcome == MpvLoadOutcome.LOADED) {
            synchronized(mpvLock) {
                if (mpvLoadedToken == token) mpvLoadedPath = path
            }
            return true
        }
        return outcome == MpvLoadOutcome.CANCELLED
    }

    /** 结束边缘裁剪帧预览并恢复显示当前播放头所在位置画面。 */
    fun endTrimPreview() {
        var staleSourceToAbort: FfmpegVideoSource? = null
        val shouldScrub: Boolean
        val pos: Long
        synchronized(frameLock) {
            trimPreviewRequest = null
            trimPreviewGeneration++
            trimPreviewJob?.cancel()
            trimPreviewJob = null
            synchronized(mediaLock) {
                val activeScrub = scrubSource
                if (activeScrub != null) {
                    pendingStopSources.add(activeScrub)
                    scrubSource = null
                    staleSourceToAbort = activeScrub
                }
            }
            shouldScrub = !released && !_playing.value && timeline.slices.isNotEmpty()
            pos = _positionMillis.value
        }
        staleSourceToAbort?.let { submitCleanup(listOf(it), emptyList(), shutdownExecutor = false) }
        if (shouldScrub) {
            scrubTo(pos, immediate = true)
        }
    }

    private fun publishTrimFrame(frame: ManagedSkiaFrame?, gen: Int, reqGen: Long): Boolean {
        var evicted: ManagedSkiaFrame? = null
        val accepted = synchronized(frameLock) {
            if (released || gen != generation || _playing.value || trimPreviewGeneration != reqGen) {
                false
            } else {
                if (frame != null) {
                    if (pendingClose.size >= PENDING_CLOSE_CAPACITY) {
                        evicted = pendingClose.removeFirst()
                    }
                    pendingClose.addLast(frame)
                }
                _frame.value = frame
                true
            }
        }
        if (!accepted) {
            frame?.release()
        } else {
            evicted?.release()
        }
        return accepted
    }

    private suspend fun decodeTrimPreviewFrame(file: File, localMillis: Long, reqGen: Long) {
        val gen = synchronized(frameLock) {
            if (released || _playing.value || trimPreviewGeneration != reqGen) return
            generation
        }
        val info = probeOf(file)
        if (!info.hasVideo || info.width <= 0) return
        val bucket = (localMillis / SCRUB_BUCKET_MS) * SCRUB_BUCKET_MS
        val frameKey = "video:${file.absolutePath}:${file.lastModified()}:$bucket:$SCRUB_MAX_WIDTH"
        acquireCachedFrame(scrubFrameCache, frameKey)?.let { cached ->
            if (publishTrimFrame(cached, gen, reqGen)) {
                lastDecodedKey = frameKey
            }
            return
        }
        val src = FfmpegVideoSource(
            ffmpegPath = ffmpegPath,
            file = file,
            info = info,
            poolSize = 1,
            singleFrame = true,
            maxWidth = SCRUB_MAX_WIDTH,
            fastSeek = true,
        )
        val ok = synchronized(frameLock) {
            if (released || gen != generation || _playing.value || trimPreviewGeneration != reqGen) false else {
                synchronized(mediaLock) { scrubSource = src }
                true
            }
        }
        if (!ok) {
            src.stop()
            return
        }
        try {
            src.start(localMillis)
            val bytes = src.readFrame() ?: return
            val stillFresh = synchronized(frameLock) {
                !released && gen == generation && !_playing.value && trimPreviewGeneration == reqGen
            }
            if (stillFresh) {
                val frame = toBgraSkiaFrame(bytes, src.outputWidth, src.outputHeight) ?: return
                storeFrameInCache(scrubFrameCache, frameKey, frame)
                if (publishTrimFrame(frame, gen, reqGen)) {
                    lastDecodedKey = frameKey
                }
            }
        } catch (_: Exception) {
        } finally {
            synchronized(mediaLock) {
                if (scrubSource === src) scrubSource = null
            }
            src.stop()
            markSourceClosed(src)
        }
    }

    fun release() {
        val leaseToClose: WindowsTimerPrecision.Lease?
        val framesToRelease: List<ManagedSkiaFrame>
        val (sourcesToStop, audiosToRelease) = synchronized(frameLock) {
            released = true
            generation++
            activeSliceAudioState = AUDIO_STATE_IDLE
            mpvPlayingActive = false
            mpvActiveGen = -1
            mpvTrimGen = -1L
            _playing.value = false
            _shuttleSpeed.value = 0f
            _frame.value = null
            framesToRelease = pendingClose.toList()
            pendingClose.clear()
            leaseToClose = activeTimerLease
            activeTimerLease = null
            scrubQueue.clear()
            scrubJob?.cancel()
            scrubJob = null
            trimPreviewRequest = null
            trimPreviewGeneration++
            trimPreviewJob?.cancel()
            trimPreviewJob = null
            job?.cancel()
            job = null
            collectMediaToStopLocked()
        }
        val mpvToClose = synchronized(mpvLock) {
            mpvLoadedPath = null
            mpvLoadedToken = -1L
            mpvEngine.also { mpvEngine = null }
        }
        leaseToClose?.close()
        bgmEngine.close()
        lastDecodedKey = null
        stillCache.clear()
        scrubFrameCache.clear()
        framesToRelease.forEach { it.release() }
        probeCache.clear()
        hasAudioByPath.clear()
        scope.cancel()
        submitCleanup(sourcesToStop, audiosToRelease, shutdownExecutor = true, mpvToClose = mpvToClose)
    }

    /**
     * 在 [frameLock] 保护下原子校验代次与释放态后接管 [frame] 引用并发布，
     * 拒绝发布时立即释放传入引用，被 `pendingClose` 顶出的旧帧在锁外释放。
     */
    private fun publishFrame(frame: ManagedSkiaFrame?, gen: Int, requireActiveScrub: Boolean = false): Boolean {
        var evicted: ManagedSkiaFrame? = null
        val accepted = synchronized(frameLock) {
            if (released || gen != generation) {
                false
            } else if (requireActiveScrub && scrubQueue.isCleared()) {
                false
            } else {
                if (frame != null) {
                    if (pendingClose.size >= PENDING_CLOSE_CAPACITY) {
                        evicted = pendingClose.removeFirst()
                    }
                    pendingClose.addLast(frame)
                }
                _frame.value = frame
                true
            }
        }
        if (!accepted) {
            frame?.release()
        } else {
            evicted?.release()
        }
        return accepted
    }

    // ------------------------------------------------------------ 内部

    private fun halt() {
        val leaseToClose: WindowsTimerPrecision.Lease?
        val (sourcesToStop, audiosToRelease) = synchronized(frameLock) {
            generation++
            activeSliceAudioState = AUDIO_STATE_IDLE
            leaseToClose = activeTimerLease
            activeTimerLease = null
            scrubQueue.clear()
            job?.cancel()
            job = null
            scrubJob?.cancel()
            scrubJob = null
            trimPreviewRequest = null
            trimPreviewGeneration++
            trimPreviewJob?.cancel()
            trimPreviewJob = null
            collectMediaToStopLocked()
        }
        leaseToClose?.close()
        pauseMpvKeepWarm()
        bgmEngine.pause()
        submitCleanup(sourcesToStop, audiosToRelease, shutdownExecutor = false)
    }

    /**
     * 将摘除并登记待停的资源投递到独立守护线程池停止。
     * 不走 [scope]（不会被 [release] 的 `scope.cancel()` 取消），且若旧清理尚未执行便再次触发
     * [release]，[pendingStopSources]/[pendingStopAudios] 集合保证所有残留解码器与声卡实例 100% 完成停止与关闭。
     */
    private fun submitCleanup(
        sourcesToStop: List<FfmpegVideoSource>,
        audiosToRelease: List<PreviewAudioEngine>,
        shutdownExecutor: Boolean,
        mpvToClose: LibMpvPlaybackEngine? = null,
    ) {
        if (sourcesToStop.isNotEmpty() || audiosToRelease.isNotEmpty() || mpvToClose != null) {
            val task = Runnable {
                mpvToClose?.let { eng -> runCatching { eng.close() } }
                for (src in sourcesToStop) {
                    runCatching { src.stop() }
                    synchronized(mediaLock) {
                        pendingStopSources.remove(src)
                    }
                }
                for (eng in audiosToRelease) {
                    runCatching { eng.release() }
                    synchronized(mediaLock) {
                        pendingStopAudios.remove(eng)
                    }
                }
            }
            val submitted = runCatching {
                if (!cleanupExecutor.isShutdown) cleanupExecutor.execute(task) else throw IllegalStateException("shutdown")
            }.isSuccess
            if (!submitted) {
                Thread(task, "liverec-preview-cleanup-fallback").apply {
                    isDaemon = true
                    start()
                }
            }
        }
        if (shutdownExecutor) {
            runCatching { cleanupExecutor.shutdown() }
        }
    }

    /** 原子提取当前活跃与待停资源；由 [halt]、[restart]、[release] 共用。 */
    private fun collectMediaToStopLocked(): Pair<List<FfmpegVideoSource>, List<PreviewAudioEngine>> =
        synchronized(mediaLock) {
            source?.let {
                pendingStopSources.add(it)
                source = null
            }
            scrubSource?.let {
                pendingStopSources.add(it)
                scrubSource = null
            }
            audioEngine?.let {
                pendingStopAudios.add(it)
                audioEngine = null
            }
            pendingStopSources.toList() to pendingStopAudios.toList()
        }

    private fun markSourceClosed(src: FfmpegVideoSource) {
        synchronized(mediaLock) {
            pendingStopSources.remove(src)
            if (scrubSource === src) scrubSource = null
            if (source === src) source = null
        }
    }

    private fun markAudioClosed(eng: PreviewAudioEngine) {
        synchronized(mediaLock) {
            pendingStopAudios.remove(eng)
            if (audioEngine === eng) audioEngine = null
        }
    }

    private fun restart(fromMillis: Long) {
        val (sourcesToStop, audiosToRelease, gen) = synchronized(frameLock) {
            if (released) return
            generation++
            val nextGen = generation
            activeSliceAudioState = AUDIO_STATE_IDLE
            mpvPlayingActive = false
            mpvActiveGen = -1
            mpvTrimGen = -1L
            scrubQueue.clear()
            val media = collectMediaToStopLocked()
            job?.cancel()
            scrubJob?.cancel()
            scrubJob = null
            trimPreviewRequest = null
            trimPreviewGeneration++
            trimPreviewJob?.cancel()
            trimPreviewJob = null
            _positionMillis.value = fromMillis
            bgmEngine.pause()
            Triple(media.first, media.second, nextGen)
        }
        // 必须先暂停/取消旧 mpv 再启动新代次协程，绝不允许在 scope.launch 之后反向清掉新代次状态
        pauseMpvKeepWarm()
        synchronized(frameLock) {
            if (!released && gen == generation) {
                job = scope.launch { runFrom(fromMillis, gen) }
            }
        }
        submitCleanup(sourcesToStop, audiosToRelease, shutdownExecutor = false)
    }

    private fun tryMpvScrub(file: File, localMillis: Long, exact: Boolean, gen: Int): Boolean {
        if (!file.isFile) return false
        val mpv = ensureMpvEngine() ?: return false
        val path = file.absolutePath
        val alreadyLoaded = synchronized(mpvLock) { mpvLoadedPath == path && mpvLoadedToken > 0L }
        if (alreadyLoaded) {
            var forceRedraw = false
            val active = synchronized(frameLock) {
                if (released || gen != generation || scrubQueue.isCleared()) false
                else {
                    mpvPlayingActive = false
                    mpvTrimGen = -1L
                    mpvActiveGen = gen
                    forceRedraw = mpvNeedsRedrawAfterNonMpv
                    mpvNeedsRedrawAfterNonMpv = false
                    true
                }
            }
            if (!active) return true
            mpv.setMuted(true)
            mpv.setPaused(true)
            mpv.seekLocal(localMillis, exact = exact)
            if (forceRedraw) mpv.requestRedraw()
            return true
        }
        val info = probeOf(file)
        if (!info.hasVideo || info.width <= 0) return false
        val token = mpvTokenSeq.incrementAndGet()
        synchronized(mpvLock) {
            mpvLoadedToken = token
            mpvLoadedPath = null
            mpvInFlightToken = token
        }
        synchronized(frameLock) {
            if (released || gen != generation || scrubQueue.isCleared()) {
                synchronized(mpvLock) { if (mpvInFlightToken == token) mpvInFlightToken = 0L }
                return true
            }
            mpvPlayingActive = false
            mpvTrimGen = -1L
            mpvActiveGen = gen
            mpvNeedsRedrawAfterNonMpv = false
        }
        val outcome = try {
            mpv.loadFile(
                file = file,
                startMillis = localMillis,
                startPaused = true,
                speed = 1f,
                volume = 0f,
                muted = true,
                videoWidth = info.width,
                videoHeight = info.height,
                fps = info.fps,
                loadToken = token,
            )
        } finally {
            synchronized(mpvLock) { if (mpvInFlightToken == token) mpvInFlightToken = 0L }
        }
        if (outcome == MpvLoadOutcome.LOADED) {
            synchronized(mpvLock) {
                if (mpvLoadedToken == token) mpvLoadedPath = path
            }
            return true
        }
        if (outcome == MpvLoadOutcome.FAILED) {
            pauseMpvIfCurrentGen(gen, markNonMpvOverlay = true)
        }
        return outcome == MpvLoadOutcome.CANCELLED
    }

    /**
     * 解出成片时间 [millis] 处的那一帧。
     *
     * [LatestScrubQueue] 串行保证绝不会并发乱序，只要代次未变且队列未被清空即可立即上屏，
     * 拖动过程中预览持续更新、不再定格；解码完成后队列会零延迟立刻追下一个最新目标。
     */
    private suspend fun decodeFrameAt(millis: Long) {
        val gen = synchronized(frameLock) {
            if (released) return
            generation
        }
        if (released || gen != generation || scrubQueue.isCleared()) return
        val snap = timeline
        val slice = sliceAt(snap, millis) ?: run {
            pauseMpvIfCurrentGen(gen, markNonMpvOverlay = true)
            if (publishFrame(null, gen, requireActiveScrub = true)) {
                lastDecodedKey = null
            }
            return
        }
        if (slice.isStill) {
            pauseMpvIfCurrentGen(gen, markNonMpvOverlay = true)
            val stillKey = "still:${slice.file.absolutePath}:${slice.file.lastModified()}"
            if (_frame.value != null && lastDecodedKey == stillKey) return
            val frame = acquireStillFrame(slice.file)
            if (publishFrame(frame, gen, requireActiveScrub = true)) {
                lastDecodedKey = if (frame != null) stillKey else null
            }
            return
        }
        val local = computeScrubLocalMillis(millis, slice)
        // 优先走进程内 libmpv 毫秒级寻帧（零子进程启停）
        if (tryMpvScrub(slice.file, local, exact = !scrubbing, gen = gen)) {
            lastDecodedKey = null
            return
        }
        val info = probeOf(slice.file)
        if (!info.hasVideo || info.width <= 0) {
            if (publishFrame(null, gen, requireActiveScrub = true)) {
                lastDecodedKey = null
            }
            return
        }
        val useFast = scrubbing
        val maxW = if (useFast) SCRUB_MAX_WIDTH else PREVIEW_MAX_WIDTH
        val bucket = if (useFast) (local / SCRUB_BUCKET_MS) * SCRUB_BUCKET_MS else local
        val frameKey = "video:${slice.file.absolutePath}:${slice.file.lastModified()}:$bucket:$maxW"
        if (_frame.value != null && lastDecodedKey == frameKey) return
        acquireCachedFrame(scrubFrameCache, frameKey)?.let { cached ->
            if (publishFrame(cached, gen, requireActiveScrub = true)) {
                lastDecodedKey = frameKey
            }
            return
        }

        val src = FfmpegVideoSource(
            ffmpegPath = ffmpegPath,
            file = slice.file,
            info = info,
            poolSize = 1,
            singleFrame = true,
            maxWidth = maxW,
            fastSeek = useFast,
        )
        val publishOk = synchronized(frameLock) {
            if (released || gen != generation || scrubQueue.isCleared()) {
                false
            } else {
                decodingScrubTargetMs = millis
                decodingScrubStartedNanos = System.nanoTime()
                synchronized(mediaLock) {
                    scrubSource = src
                }
                true
            }
        }
        if (!publishOk) {
            decodingScrubTargetMs = -1L
            decodingScrubStartedNanos = 0L
            src.stop()
            return
        }
        try {
            src.start(local)
            val bytes = src.readFrame() ?: return
            if (!released && gen == generation && !scrubQueue.isCleared()) {
                val frame = toBgraSkiaFrame(bytes, src.outputWidth, src.outputHeight) ?: return
                storeFrameInCache(scrubFrameCache, frameKey, frame)
                if (publishFrame(frame, gen, requireActiveScrub = true)) {
                    lastDecodedKey = frameKey
                }
            }
        } catch (e: Exception) {
            if (!released && gen == generation) AppLog.w(TAG, "预览追帧中断：${e.message}")
        } finally {
            decodingScrubTargetMs = -1L
            decodingScrubStartedNanos = 0L
            synchronized(mediaLock) {
                if (scrubSource === src) scrubSource = null
            }
            src.stop()
            markSourceClosed(src)
        }
    }

    private suspend fun runFrom(startMillis: Long, gen: Int) {
        val snap = timeline
        val currentSlices = snap.slices
        val currentTotal = snap.totalMillis
        var cursorMillis = startMillis.coerceIn(0L, currentTotal)
        var index = indexAt(currentSlices, currentTotal, cursorMillis)
        if (index < 0) {
            synchronized(frameLock) {
                if (!released && gen == generation) _playing.value = false
            }
            return
        }

        // 整次播放复用同一个音频引擎，跨切片不频繁关闭/重开 OS 声卡句柄
        val sessionAudio = PreviewAudioEngine(ffmpegPath)
        val audioPublished = synchronized(frameLock) {
            if (released || gen != generation) {
                false
            } else {
                synchronized(mediaLock) {
                    audioEngine = sessionAudio
                }
                true
            }
        }
        if (!audioPublished) {
            sessionAudio.release()
            return
        }

        var timerLease: WindowsTimerPrecision.Lease? = null
        try {
            val activeShuttle = _shuttleSpeed.value
            if (activeShuttle < 0f) {
                runReverseStepping(startMillis = cursorMillis, shuttleRate = -activeShuttle, gen = gen, sessionAudio = sessionAudio)
                return
            }
            timerLease = acquireTimerLeaseForGeneration(gen)
            val shuttleMul = if (activeShuttle > 0f) activeShuttle else 1f
            var bgmSynced = false
            while (index < currentSlices.size && scope.isActive && !released && gen == generation) {
                var slice = timeline.slices.getOrNull(index) ?: break
                var sliceEnd = slice.atMillis + slice.durationMillis

                if (slice.disabled) {
                    if (!bgmSynced && activeShuttle == 0f) {
                        bgmEngine.sync(audioSlices, cursorMillis)
                        bgmSynced = true
                    }
                    synchronized(frameLock) { activeSliceAudioState = AUDIO_STATE_IDLE }
                    sessionAudio.silenceSlice()
                    cursorMillis = sliceEnd
                    synchronized(frameLock) {
                        if (!released && gen == generation) {
                            _positionMillis.value = sliceEnd.coerceIn(0L, currentTotal)
                        }
                    }
                    index++
                    continue
                }

                if (slice.isStill) {
                    if (!bgmSynced && activeShuttle == 0f) {
                        bgmEngine.sync(audioSlices, maxOf(cursorMillis, slice.atMillis).coerceAtMost(sliceEnd))
                        bgmSynced = true
                    }
                    synchronized(frameLock) { activeSliceAudioState = AUDIO_STATE_IDLE }
                    sessionAudio.silenceSlice()
                    val sliceStartAt = maxOf(cursorMillis, slice.atMillis).coerceAtMost(sliceEnd)
                    val stillBaseNanos = System.nanoTime()
                    acquireStillFrame(slice.file)?.let { frame ->
                        publishFrame(frame, gen)
                    }
                    while (!released && gen == generation) {
                        val pos = positionAt(stillBaseNanos, sliceStartAt, shuttleMul)
                        synchronized(frameLock) {
                            if (!released && gen == generation) {
                                _positionMillis.value = pos.coerceIn(0L, currentTotal)
                            }
                        }
                        if (pos >= sliceEnd) break
                        delay(16)
                    }
                    cursorMillis = sliceEnd
                    synchronized(frameLock) {
                        if (!released && gen == generation) {
                            _positionMillis.value = sliceEnd.coerceIn(0L, currentTotal)
                        }
                    }
                    index++
                    continue
                }

                if (slice.reversed || slice.speed * shuttleMul > MAX_PREVIEW_SPEED) {
                    if (!bgmSynced && activeShuttle == 0f) {
                        bgmEngine.sync(audioSlices, maxOf(cursorMillis, slice.atMillis))
                        bgmSynced = true
                    }
                    synchronized(frameLock) { activeSliceAudioState = AUDIO_STATE_IDLE }
                    sessionAudio.silenceSlice()
                    val finished = runForwardSteppingSlice(
                        slice = slice,
                        startCursor = maxOf(cursorMillis, slice.atMillis),
                        sliceEnd = sliceEnd,
                        totalMillis = currentTotal,
                        shuttleMul = shuttleMul,
                        gen = gen,
                    )
                    if (!finished || released || gen != generation) return
                    cursorMillis = sliceEnd
                    synchronized(frameLock) {
                        if (!released && gen == generation) {
                            _positionMillis.value = sliceEnd.coerceIn(0L, currentTotal)
                        }
                    }
                    index++
                    continue
                }

                val info = probeOf(slice.file)
                if (!info.hasVideo || info.width <= 0) {
                    sessionAudio.silenceSlice()
                    cursorMillis = sliceEnd
                    index++
                    continue
                }

                val clipSpeed = slice.speedCurve?.averageSpeed()?.coerceIn(MIN_PREVIEW_SPEED, MAX_PREVIEW_SPEED)
                    ?: slice.speed.coerceIn(MIN_PREVIEW_SPEED, MAX_PREVIEW_SPEED)
                val effectivePlaySpeed = (clipSpeed * shuttleMul).coerceIn(MIN_PREVIEW_SPEED, MAX_PREVIEW_SPEED)
                val streamStartGlobal = cursorMillis.coerceIn(slice.atMillis, sliceEnd)
                val streamLocalIn = if (slice.speedCurve != null) {
                    computeScrubLocalMillis(streamStartGlobal, slice)
                } else {
                    computePreviewSliceStart(
                        cursorMillis = cursorMillis,
                        sliceAtMillis = slice.atMillis,
                        sliceInMillis = slice.inMillis,
                        sliceDurationMillis = slice.durationMillis,
                        speed = clipSpeed,
                    ).second
                }
                if (streamStartGlobal >= sliceEnd) {
                    cursorMillis = sliceEnd
                    index++
                    continue
                }

                val (latestSlice, sliceWantsAudio) = synchronized(frameLock) {
                    if (released || gen != generation) {
                        activeSliceAudioState = AUDIO_STATE_IDLE
                        slice to false
                    } else {
                        val cur = timeline.slices.getOrNull(index) ?: slice
                        val wants = info.hasAudio && !cur.muted && cur.keyframes.hasNonZeroVolume(cur.volume)
                        activeSliceAudioState = if (wants) AUDIO_STATE_RUNNING else AUDIO_STATE_SILENT
                        cur to wants
                    }
                }
                if (released || gen != generation) break
                slice = latestSlice

                // 优先走进程内 libmpv 播放当前及同文件无缝后继切片（零冷启、不断声、原生支持 0.25x..4x 与 200% 增益）
                if (slice.file.isFile) {
                    val mpvRes = tryRunMpvPlaybackSlices(
                        initialIndex = index,
                        initialSlice = slice,
                        initialCursorMillis = streamStartGlobal,
                        initialLocalIn = streamLocalIn,
                        info = info,
                        shuttleMul = shuttleMul,
                        activeShuttle = activeShuttle,
                        currentSlices = currentSlices,
                        currentTotal = currentTotal,
                        gen = gen,
                        sessionAudio = sessionAudio,
                        bgmAlreadySynced = bgmSynced,
                    )
                    if (mpvRes != null) {
                        bgmSynced = mpvRes.bgmSynced
                        if (released || gen != generation) break
                        cursorMillis = mpvRes.nextCursorMillis
                        synchronized(frameLock) {
                            activeSliceAudioState = AUDIO_STATE_IDLE
                            if (!released && gen == generation) {
                                _positionMillis.value = cursorMillis.coerceIn(0L, currentTotal)
                            }
                        }
                        index = mpvRes.nextIndex
                        continue
                    }
                }
                pauseMpvIfCurrentGen(gen, markNonMpvOverlay = true)

                val sharedFlvPlan = FlvFastSeeker.locate(
                    file = slice.file,
                    startMillis = streamLocalIn,
                    requireVideoKeyframe = true,
                )
                val src = FfmpegVideoSource(
                    ffmpegPath = ffmpegPath,
                    file = slice.file,
                    info = info,
                    poolSize = PLAYBACK_FRAME_POOL_SIZE,
                    maxWidth = PREVIEW_MAX_WIDTH,
                    preferNv12 = ManagedSkiaFrame.isNv12Supported(),
                    preferHwaccel = true,
                )
                val publishOk = synchronized(frameLock) {
                    if (released || gen != generation) {
                        false
                    } else {
                        synchronized(mediaLock) {
                            source = src
                        }
                        true
                    }
                }
                if (!publishOk) {
                    src.stop()
                    return
                }

                val fps = if (info.fps > 1.0) info.fps else 30.0
                val timelineFrameMillis = (1000.0 / fps) / clipSpeed
                val outW = src.outputWidth
                val outH = src.outputHeight
                val useNv12 = src.useNv12
                val bgraImageInfo = if (!useNv12 && outW > 0 && outH > 0) {
                    ImageInfo(outW, outH, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
                } else {
                    null
                }
                val bgraRowBytes = outW * 4
                var readerJob: Job? = null
                var prefetchChannel: Channel<ManagedSkiaFrame?>? = null
                var inFlightFrame: ManagedSkiaFrame? = null

                try {
                    // 音画并行起播：先在同步门闩上非阻塞预热音频，立刻同时拉起视频解码，消除双倍等待
                    if (sliceWantsAudio) {
                        sessionAudio.prepareSlice(
                            file = slice.file,
                            startMillis = streamLocalIn,
                            playbackSpeed = effectivePlaySpeed,
                            sliceVolume = slice.volume,
                            flvSeekPlan = sharedFlvPlan,
                            awaitGate = true,
                            sliceOutOffsetMs = (streamStartGlobal - slice.atMillis).coerceAtLeast(0L),
                            sliceOutDurationMs = slice.durationMillis,
                            sliceFadeInMs = slice.audioFadeInMillis,
                            sliceFadeOutMs = slice.audioFadeOutMillis,
                            timelineScale = if (clipSpeed > 0f) effectivePlaySpeed / clipSpeed else 1f,
                        )
                    } else {
                        sessionAudio.silenceSlice()
                    }

                    src.start(streamLocalIn, precomputedFlvPlan = sharedFlvPlan, skipAutoFlvLocate = true)
                    val firstBytes = src.readFrame()
                    if (firstBytes == null) {
                        sessionAudio.silenceSlice()
                    } else if (!released && gen == generation) {
                        // 首帧先上屏显示目标画面，随后等音频首块就绪再同刻开声与启动主时钟
                        buildPlaybackSkiaFrame(firstBytes, useNv12, outW, outH, bgraImageInfo, bgraRowBytes)?.let { frame ->
                            publishFrame(frame, gen)
                        }
                        _positionMillis.value = streamStartGlobal.coerceIn(0L, currentTotal)

                        val (liveGain, liveFadeIn, liveFadeOut) = synchronized(frameLock) {
                            val cur = timeline.slices.getOrNull(index) ?: slice
                            val g = if (cur.muted || cur.volume <= SILENT_VOLUME_THRESHOLD) 0f else cur.volume
                            Triple(g, cur.audioFadeInMillis, cur.audioFadeOutMillis)
                        }
                        if (sliceWantsAudio) {
                            if (liveGain != slice.volume) {
                                sessionAudio.setVolume(liveGain)
                            }
                            if (liveFadeIn != slice.audioFadeInMillis || liveFadeOut != slice.audioFadeOutMillis) {
                                sessionAudio.setFades(liveFadeIn, liveFadeOut)
                            }
                        }

                        var audioClockUsable = false
                        var audioAnchored = false
                        var audioProbePos = -1L
                        var audioProbeNanos = 0L
                        var audioProbeStrikes = 0

                        if (sliceWantsAudio && sessionAudio.available) {
                            val audioReady = sessionAudio.awaitFirstChunk(AUDIO_SYNC_BARRIER_TIMEOUT_MS) {
                                released || gen != generation
                            }
                            if (released || gen != generation) {
                                sessionAudio.silenceSlice()
                                break
                            }
                            if (audioReady) {
                                sessionAudio.releasePlaybackGate()
                                audioClockUsable = true
                                audioAnchored = false
                            } else {
                                // 超时或异常：立刻停掉迟到音频，绝不允许后续迟到声音把画面时钟回拨冻住
                                sessionAudio.silenceSlice()
                                synchronized(frameLock) {
                                    if (activeSliceAudioState == AUDIO_STATE_RUNNING) {
                                        activeSliceAudioState = AUDIO_STATE_SILENT
                                    }
                                }
                                AppLog.w(TAG, "预览音频首块等待超时或无数据，本段降级无声播放：${slice.file.name}")
                            }
                        }

                        var wallBaseNanos = System.nanoTime()
                        var wallBaseGlobal = streamStartGlobal
                        var lastClockGlobal = streamStartGlobal
                        if (!bgmSynced && activeShuttle == 0f) {
                            bgmEngine.sync(audioSlices, streamStartGlobal)
                            bgmSynced = true
                        }

                        fun currentClockGlobalMillis(): Long {
                            val wallGlobal = positionAt(wallBaseNanos, wallBaseGlobal, shuttleMul)
                            val rawClock = if (!sliceWantsAudio || !audioClockUsable || !sessionAudio.available) {
                                wallGlobal
                            } else if (!sessionAudio.isLineStarted || !sessionAudio.hasDeliveredAudio) {
                                wallGlobal
                            } else {
                                val localAudio = sessionAudio.positionMillis
                                val audioGlobal = streamStartGlobal + ((localAudio - streamLocalIn) / clipSpeed).toLong()
                                val now = System.nanoTime()
                                if (!audioAnchored) {
                                    audioAnchored = true
                                    val anchorBase = maxOf(lastClockGlobal, audioGlobal)
                                    wallBaseNanos = now
                                    wallBaseGlobal = anchorBase
                                    audioProbePos = localAudio
                                    audioProbeNanos = now
                                    audioProbeStrikes = 0
                                    anchorBase
                                } else {
                                    val wallElapsedMs = (now - audioProbeNanos) / 1_000_000L
                                    if (wallElapsedMs >= AUDIO_PROBE_WINDOW_MILLIS) {
                                        val advancedSourceMs = localAudio - audioProbePos
                                        if (!isPreviewAudioClockHealthy(advancedSourceMs, wallElapsedMs, effectivePlaySpeed)) {
                                            audioProbeStrikes++
                                            if (audioProbeStrikes >= AUDIO_PROBE_STRIKES_TO_FAIL) {
                                                audioClockUsable = false
                                                val fallbackBase = maxOf(lastClockGlobal, audioGlobal)
                                                wallBaseNanos = now
                                                wallBaseGlobal = fallbackBase
                                                AppLog.w(
                                                    TAG,
                                                    "预览音频时钟连续 $audioProbeStrikes 次推进异常（${advancedSourceMs}ms/${wallElapsedMs}ms, speed=$effectivePlaySpeed），降级系统时钟",
                                                )
                                                lastClockGlobal = fallbackBase
                                                return fallbackBase
                                            }
                                        } else {
                                            audioProbeStrikes = 0
                                        }
                                        audioProbePos = localAudio
                                        audioProbeNanos = now
                                    }
                                    audioGlobal
                                }
                            }
                            val monotonic = advanceMonotonicPreviewClock(rawClock, lastClockGlobal)
                            lastClockGlobal = monotonic
                            return monotonic
                        }

                        // 2 帧有界异步预取通道：使 TCP 读帧/建 Skia 帧与等待呈现时刻完全重叠，关闭或中断时自动释放未消费帧零泄漏
                        val channel = Channel<ManagedSkiaFrame?>(
                            capacity = PREFETCH_CHANNEL_CAPACITY,
                            onUndeliveredElement = { it?.release() },
                        )
                        prefetchChannel = channel
                        readerJob = scope.launch {
                            try {
                                while (!released && gen == generation) {
                                    val bytes = src.readFrame() ?: break
                                    val built = buildPlaybackSkiaFrame(bytes, useNv12, outW, outH, bgraImageInfo, bgraRowBytes)
                                    channel.send(built)
                                }
                            } finally {
                                channel.close()
                            }
                        }

                        var frameIndex = 1L
                        while (!released && gen == generation) {
                            val nextResult = channel.receiveCatching()
                            if (nextResult.isClosed) break
                            inFlightFrame = nextResult.getOrNull()
                            val global = streamStartGlobal + (frameIndex * timelineFrameMillis).toLong()
                            while (global >= sliceEnd) {
                                val liveSlices = timeline.slices
                                val currentLive = liveSlices.getOrNull(index) ?: slice
                                val nextSlice = liveSlices.getOrNull(index + 1)
                                if (nextSlice != null &&
                                    abs(shuttleMul - 1f) < 0.01f &&
                                    canContinueSeamlessSlice(currentLive, nextSlice)
                                ) {
                                    val nextWantsAudio = info.hasAudio && !nextSlice.muted && nextSlice.volume > SILENT_VOLUME_THRESHOLD
                                    if (!sliceWantsAudio && nextWantsAudio) {
                                        break
                                    }
                                    slice = nextSlice
                                    sliceEnd = slice.atMillis + slice.durationMillis
                                    index++
                                    if (sliceWantsAudio) {
                                        val gain = if (slice.muted || slice.volume <= SILENT_VOLUME_THRESHOLD) 0f else slice.volume
                                        sessionAudio.setVolume(gain)
                                    }
                                } else {
                                    break
                                }
                            }
                            if (global >= sliceEnd) {
                                inFlightFrame?.release()
                                inFlightFrame = null
                                break
                            }

                            val clock = currentClockGlobalMillis()
                            val behind = global - clock
                            if (behind > 0L) {
                                waitUntilClock(
                                    targetGlobal = global,
                                    gen = gen,
                                    clockMillis = ::currentClockGlobalMillis,
                                    wallMillis = { positionAt(wallBaseNanos, wallBaseGlobal, shuttleMul) },
                                )
                                if (released || gen != generation) {
                                    inFlightFrame?.release()
                                    inFlightFrame = null
                                    break
                                }
                            } else if (behind < -FRAME_DROP_THRESHOLD_MS) {
                                // 落后超过 250ms 直接丢弃中间帧追时钟，防高码率/高倍速持续拖慢
                                inFlightFrame?.release()
                                inFlightFrame = null
                                frameIndex++
                                continue
                            }

                            val readyFrame = inFlightFrame
                            inFlightFrame = null
                            if (readyFrame == null) break
                            if (!publishFrame(readyFrame, gen)) break
                            _positionMillis.value = global.coerceIn(0L, currentTotal)
                            frameIndex++
                        }
                    }
                } catch (e: Exception) {
                    if (!released && gen == generation) AppLog.w(TAG, "预览解码中断：${e.message}")
                } finally {
                    inFlightFrame?.release()
                    inFlightFrame = null
                    readerJob?.cancel()
                    prefetchChannel?.cancel()
                    if (prefetchChannel != null) {
                        while (true) {
                            val leftover = prefetchChannel!!.tryReceive()
                            if (!leftover.isSuccess) break
                            leftover.getOrNull()?.release()
                        }
                    }
                    synchronized(mediaLock) {
                        if (source === src) source = null
                        pendingStopSources.add(src)
                    }
                    // 异步回收旧 FFmpeg 进程，避免 500ms 同步强杀阻塞下一段起播
                    submitCleanup(listOf(src), emptyList(), shutdownExecutor = false)
                }

                cursorMillis = sliceEnd
                synchronized(frameLock) {
                    activeSliceAudioState = AUDIO_STATE_IDLE
                    if (!released && gen == generation) {
                        _positionMillis.value = sliceEnd.coerceIn(0L, currentTotal)
                    }
                }
                index++
            }

            synchronized(frameLock) {
                if (!released && gen == generation) {
                    _shuttleSpeed.value = 0f
                    _playing.value = false
                    if (cursorMillis >= currentTotal) {
                        _positionMillis.value = currentTotal
                    }
                }
            }
        } finally {
            // 优先立即归还 1ms 定时器精度，不被后续声卡 join 拖延
            releaseTimerLease(timerLease)
            if (gen == generation) {
                bgmEngine.pause()
            }
            synchronized(frameLock) {
                activeSliceAudioState = AUDIO_STATE_IDLE
            }
            synchronized(mediaLock) {
                if (audioEngine === sessionAudio) audioEngine = null
            }
            sessionAudio.release()
            markAudioClosed(sessionAudio)
        }
    }

    private data class MpvSlicesOutcome(
        val nextIndex: Int,
        val nextCursorMillis: Long,
        val bgmSynced: Boolean,
    )

    private suspend fun tryRunMpvPlaybackSlices(
        initialIndex: Int,
        initialSlice: ExportSlice,
        initialCursorMillis: Long,
        initialLocalIn: Long,
        info: MediaInfo,
        shuttleMul: Float,
        activeShuttle: Float,
        currentSlices: List<ExportSlice>,
        currentTotal: Long,
        gen: Int,
        sessionAudio: PreviewAudioEngine,
        bgmAlreadySynced: Boolean,
    ): MpvSlicesOutcome? {
        val mpv = ensureMpvEngine() ?: return null
        sessionAudio.silenceSlice()

        var index = initialIndex
        var slice = initialSlice
        var sliceEnd = slice.atMillis + slice.durationMillis
        var clipSpeed = slice.speedCurve?.speedAtSourceMillis(
            (initialLocalIn - slice.inMillis).coerceAtLeast(0L),
            slice.sourceDurationMillis,
        )?.coerceIn(MIN_PREVIEW_SPEED, MAX_PREVIEW_SPEED)
            ?: slice.speed.coerceIn(MIN_PREVIEW_SPEED, MAX_PREVIEW_SPEED)
        var effectivePlaySpeed = (clipSpeed * shuttleMul).coerceIn(MIN_PREVIEW_SPEED, MAX_PREVIEW_SPEED)
        var bgmSynced = bgmAlreadySynced

        val localOut0 = (initialCursorMillis - slice.atMillis).coerceIn(0L, slice.durationMillis)
        val initVol0 = slice.keyframes.evaluate(KeyframeProperty.VOLUME, localOut0, slice.volume)
        val wantsAudio0 = info.hasAudio && !slice.muted && slice.keyframes.hasNonZeroVolume(slice.volume)
        val initGain = if (wantsAudio0) {
            initVol0 * computeFadeGain(localOut0, slice.durationMillis, slice.audioFadeInMillis, slice.audioFadeOutMillis)
        } else 0f
        var lastAfSpec = AudioEnhanceFilters.buildMpvLavfiSpec(slice.audioEnhance)

        val path = slice.file.absolutePath
        val reuseLoaded = synchronized(mpvLock) { mpvLoadedPath == path && mpvLoadedToken > 0L }
        if (reuseLoaded) {
            val active = synchronized(frameLock) {
                if (released || gen != generation) false
                else {
                    mpvTrimGen = -1L
                    mpvActiveGen = gen
                    mpvPlayingActive = true
                    mpvNeedsRedrawAfterNonMpv = false
                    true
                }
            }
            if (!active) return MpvSlicesOutcome(index, initialCursorMillis, bgmSynced)
            if (abs(mpv.currentLocalMillis() - initialLocalIn) > 75L || mpv.isEofReachedForActiveToken()) {
                mpv.seekLocal(initialLocalIn, exact = true)
            }
            mpv.setSpeed(effectivePlaySpeed)
            mpv.setMuted(!wantsAudio0)
            mpv.setGain(initGain)
            mpv.setAudioFilter(lastAfSpec)
            mpv.setPaused(false)
        } else {
            val token = mpvTokenSeq.incrementAndGet()
            synchronized(mpvLock) {
                mpvLoadedToken = token
                mpvLoadedPath = null
                mpvInFlightToken = token
            }
            val active = synchronized(frameLock) {
                if (released || gen != generation) {
                    false
                } else {
                    mpvTrimGen = -1L
                    mpvActiveGen = gen
                    mpvPlayingActive = true
                    mpvNeedsRedrawAfterNonMpv = false
                    true
                }
            }
            if (!active) {
                synchronized(mpvLock) { if (mpvInFlightToken == token) mpvInFlightToken = 0L }
                return MpvSlicesOutcome(index, initialCursorMillis, bgmSynced)
            }
            val outcome = try {
                mpv.loadFile(
                    file = slice.file,
                    startMillis = initialLocalIn,
                    startPaused = false,
                    speed = effectivePlaySpeed,
                    volume = initGain.coerceIn(0f, 1f),
                    muted = !wantsAudio0,
                    videoWidth = info.width,
                    videoHeight = info.height,
                    fps = info.fps,
                    loadToken = token,
                )
            } finally {
                synchronized(mpvLock) { if (mpvInFlightToken == token) mpvInFlightToken = 0L }
            }
            when (outcome) {
                MpvLoadOutcome.LOADED -> {
                    val stillCurrent = synchronized(mpvLock) {
                        if (mpvLoadedToken == token) {
                            mpvLoadedPath = path
                            true
                        } else {
                            false
                        }
                    }
                    if (stillCurrent) {
                        if (initGain > 1f) mpv.setGain(initGain)
                        mpv.setAudioFilter(lastAfSpec)
                    }
                }
                MpvLoadOutcome.CANCELLED -> {
                    pauseMpvIfCurrentGen(gen)
                    return MpvSlicesOutcome(index, initialCursorMillis, bgmSynced)
                }
                MpvLoadOutcome.FAILED -> {
                    pauseMpvIfCurrentGen(gen, markNonMpvOverlay = true)
                    return null
                }
            }
        }

        var lastGlobal = initialCursorMillis
        var lastMuted = !wantsAudio0
        var lastGain = initGain
        var lastLocal = initialLocalIn
        var lastCurveSpeedUpdateNs = System.nanoTime()
        var lastProgressNanos = System.nanoTime()
        if (!bgmSynced && activeShuttle == 0f) {
            bgmEngine.sync(audioSlices, initialCursorMillis)
            bgmSynced = true
        }

        try {
            while (!released && gen == generation && scope.isActive) {
                val localMs = mpv.currentLocalMillis()
                val activeCurve = slice.speedCurve
                val rawGlobal = if (activeCurve != null) {
                    val srcOff = (localMs - slice.inMillis).coerceIn(0L, slice.sourceDurationMillis)
                    slice.atMillis + activeCurve.sourceToTimelineMillis(srcOff, slice.sourceDurationMillis)
                } else {
                    slice.atMillis + ((localMs - slice.inMillis).coerceAtLeast(0L) / clipSpeed).toLong()
                }
                val maxSliceGlobal = minOf(sliceEnd, currentTotal)
                val globalMs = advanceMonotonicPreviewClock(rawGlobal, lastGlobal).coerceIn(slice.atMillis, maxSliceGlobal)
                if (localMs != lastLocal) {
                    lastLocal = localMs
                    lastProgressNanos = System.nanoTime()
                }
                lastGlobal = globalMs
                _positionMillis.value = globalMs

                // 曲线变速动态调速（≥32ms 节流 + 3% 死区，防止高频刷新 scaletempo2 引发爆音）
                if (activeCurve != null) {
                    val nowNs = System.nanoTime()
                    if (nowNs - lastCurveSpeedUpdateNs >= 32_000_000L) {
                        val srcOff = (localMs - slice.inMillis).coerceIn(0L, slice.sourceDurationMillis)
                        val targetSpeed = (activeCurve.speedAtSourceMillis(srcOff, slice.sourceDurationMillis) * shuttleMul)
                            .coerceIn(MIN_PREVIEW_SPEED, MAX_PREVIEW_SPEED)
                        if (abs(targetSpeed - effectivePlaySpeed) / effectivePlaySpeed.coerceAtLeast(0.1f) > 0.03f) {
                            mpv.setSpeed(targetSpeed)
                            effectivePlaySpeed = targetSpeed
                        }
                        lastCurveSpeedUpdateNs = nowNs
                    }
                }

                // 实时更新音量关键帧 / 静音 / 淡入淡出增益 / 实时音频增强滤镜
                val liveSlice = synchronized(frameLock) { timeline.slices.getOrNull(index) ?: slice }
                val liveLocalOut = (globalMs - slice.atMillis).coerceIn(0L, slice.durationMillis)
                val liveVol = liveSlice.keyframes.evaluate(KeyframeProperty.VOLUME, liveLocalOut, liveSlice.volume)
                val liveWantsAudio = info.hasAudio && !liveSlice.muted && liveSlice.keyframes.hasNonZeroVolume(liveSlice.volume)
                val liveGain = if (liveWantsAudio) {
                    liveVol * computeFadeGain(
                        liveLocalOut,
                        slice.durationMillis,
                        liveSlice.audioFadeInMillis,
                        liveSlice.audioFadeOutMillis,
                    )
                } else 0f
                val wantMuted = !liveWantsAudio
                if (wantMuted != lastMuted) {
                    mpv.setMuted(wantMuted)
                    lastMuted = wantMuted
                }
                if (abs(liveGain - lastGain) > 0.005f) {
                    mpv.setGain(liveGain)
                    lastGain = liveGain
                }
                val liveAfSpec = AudioEnhanceFilters.buildMpvLavfiSpec(liveSlice.audioEnhance)
                if (liveAfSpec != lastAfSpec) {
                    mpv.setAudioFilter(liveAfSpec)
                    lastAfSpec = liveAfSpec
                }

                val eof = mpv.isEofReachedForActiveToken()
                val reachedEnd = globalMs >= sliceEnd - 15L || eof
                if (reachedEnd) {
                    val nextSlice = synchronized(frameLock) { timeline.slices.getOrNull(index + 1) }
                    val canSeamless = !eof &&
                        nextSlice != null &&
                        slice.speedCurve == null &&
                        nextSlice.speedCurve == null &&
                        nextSlice.audioEnhance == slice.audioEnhance &&
                        !nextSlice.isStill &&
                        !nextSlice.disabled &&
                        !nextSlice.reversed &&
                        nextSlice.file.absolutePath == slice.file.absolutePath &&
                        abs(nextSlice.inMillis - slice.outMillis) <= 50L &&
                        nextSlice.speed * shuttleMul <= MAX_PREVIEW_SPEED
                    if (canSeamless) {
                        val next = nextSlice!!
                        index++
                        slice = next
                        sliceEnd = slice.atMillis + slice.durationMillis
                        val nextClipSpeed = slice.speed.coerceIn(MIN_PREVIEW_SPEED, MAX_PREVIEW_SPEED)
                        val nextEffSpeed = (nextClipSpeed * shuttleMul).coerceIn(MIN_PREVIEW_SPEED, MAX_PREVIEW_SPEED)
                        if (abs(nextEffSpeed - effectivePlaySpeed) > 0.005f) {
                            mpv.setSpeed(nextEffSpeed)
                            effectivePlaySpeed = nextEffSpeed
                        }
                        clipSpeed = nextClipSpeed
                        continue
                    }
                    pauseMpvIfCurrentGen(gen)
                    return MpvSlicesOutcome(index + 1, sliceEnd, bgmSynced)
                }

                // 防止异常损坏流长时间停滞不前
                val stalledMs = (System.nanoTime() - lastProgressNanos) / 1_000_000L
                if (stalledMs > 2_500L && globalMs < sliceEnd - 50L) {
                    AppLog.w(TAG, "libmpv 预览时钟停滞，本段切回 FFmpeg 回退：${slice.file.name}")
                    pauseMpvIfCurrentGen(gen, markNonMpvOverlay = true)
                    return null
                }
                delay(16)
            }
        } finally {
            pauseMpvIfCurrentGen(gen)
        }
        return MpvSlicesOutcome(index, lastGlobal, bgmSynced)
    }

    private suspend fun runReverseStepping(
        startMillis: Long,
        shuttleRate: Float,
        gen: Int,
        sessionAudio: PreviewAudioEngine,
    ) {
        synchronized(frameLock) { activeSliceAudioState = AUDIO_STATE_IDLE }
        sessionAudio.silenceSlice()
        val snap = timeline
        val slices = snap.slices
        val total = snap.totalMillis
        var cursor = startMillis.coerceIn(0L, total)
        val tickMs = 66L
        val stepTimelineMs = (tickMs * shuttleRate).toLong().coerceAtLeast(33L)
        while (!released && gen == generation && scope.isActive && cursor > 0L) {
            val stepStartNs = System.nanoTime()
            val slice = sliceAt(snap, cursor)
            if (slice != null && slice.disabled) {
                cursor = (slice.atMillis - 1L).coerceAtLeast(0L)
                synchronized(frameLock) {
                    if (!released && gen == generation) _positionMillis.value = cursor
                }
                continue
            }
            if (slice != null) {
                val sliceEnd = slice.atMillis + slice.durationMillis
                // 从段末按 J 倒放时回退至少 40ms，避免首帧直接撞到文件 EOF
                val samplePos = if (cursor >= sliceEnd) (sliceEnd - 40L).coerceAtLeast(slice.atMillis) else cursor
                decodePlaybackFrameForSlice(samplePos, slice, gen)
            }
            synchronized(frameLock) {
                if (!released && gen == generation) _positionMillis.value = cursor.coerceIn(0L, total)
            }
            if (cursor <= 0L) break
            val elapsedMs = (System.nanoTime() - stepStartNs) / 1_000_000L
            val remainDelay = (tickMs - elapsedMs).coerceAtLeast(1L)
            delay(remainDelay)
            cursor = (cursor - stepTimelineMs).coerceAtLeast(0L)
            if (slices.isEmpty()) break
        }
        synchronized(frameLock) {
            if (!released && gen == generation) {
                _shuttleSpeed.value = 0f
                _playing.value = false
                if (cursor <= 0L) _positionMillis.value = 0L
            }
        }
    }

    private suspend fun runForwardSteppingSlice(
        slice: ExportSlice,
        startCursor: Long,
        sliceEnd: Long,
        totalMillis: Long,
        shuttleMul: Float,
        gen: Int,
    ): Boolean {
        var cursor = startCursor.coerceIn(slice.atMillis, sliceEnd)
        val tickMs = 66L
        val stepTimelineMs = (tickMs * shuttleMul).toLong().coerceAtLeast(33L)
        while (!released && gen == generation && scope.isActive && cursor < sliceEnd) {
            val stepStartNs = System.nanoTime()
            decodePlaybackFrameForSlice(cursor, slice, gen)
            _positionMillis.value = cursor.coerceIn(0L, totalMillis)
            val elapsedMs = (System.nanoTime() - stepStartNs) / 1_000_000L
            val remainDelay = (tickMs - elapsedMs).coerceAtLeast(1L)
            delay(remainDelay)
            cursor = (cursor + stepTimelineMs).coerceAtMost(sliceEnd)
        }
        return !released && gen == generation
    }

    private fun tryMpvShuttleSeek(file: File, localMillis: Long, info: MediaInfo, gen: Int): Boolean {
        if (!file.isFile) return false
        val mpv = ensureMpvEngine() ?: return false
        val path = file.absolutePath
        val alreadyLoaded = synchronized(mpvLock) { mpvLoadedPath == path && mpvLoadedToken > 0L }
        if (alreadyLoaded) {
            var forceRedraw = false
            val active = synchronized(frameLock) {
                if (released || gen != generation) false
                else {
                    mpvPlayingActive = false
                    mpvTrimGen = -1L
                    mpvActiveGen = gen
                    forceRedraw = mpvNeedsRedrawAfterNonMpv
                    mpvNeedsRedrawAfterNonMpv = false
                    true
                }
            }
            if (!active) return true
            mpv.setMuted(true)
            mpv.setPaused(true)
            mpv.seekLocal(localMillis, exact = false)
            if (forceRedraw) mpv.requestRedraw()
            return true
        }
        val token = mpvTokenSeq.incrementAndGet()
        synchronized(mpvLock) {
            mpvLoadedToken = token
            mpvLoadedPath = null
            mpvInFlightToken = token
        }
        val active = synchronized(frameLock) {
            if (released || gen != generation) false
            else {
                mpvPlayingActive = false
                mpvTrimGen = -1L
                mpvActiveGen = gen
                mpvNeedsRedrawAfterNonMpv = false
                true
            }
        }
        if (!active) {
            synchronized(mpvLock) { if (mpvInFlightToken == token) mpvInFlightToken = 0L }
            return true
        }
        val outcome = try {
            mpv.loadFile(
                file = file,
                startMillis = localMillis,
                startPaused = true,
                speed = 1f,
                volume = 0f,
                muted = true,
                videoWidth = info.width,
                videoHeight = info.height,
                fps = info.fps,
                loadToken = token,
            )
        } finally {
            synchronized(mpvLock) { if (mpvInFlightToken == token) mpvInFlightToken = 0L }
        }
        if (outcome == MpvLoadOutcome.LOADED) {
            synchronized(mpvLock) {
                if (mpvLoadedToken == token) mpvLoadedPath = path
            }
            return true
        }
        return false
    }

    private suspend fun decodePlaybackFrameForSlice(
        millis: Long,
        slice: ExportSlice,
        gen: Int,
    ) {
        if (released || gen != generation) return
        if (slice.isStill) {
            acquireStillFrame(slice.file)?.let { publishFrame(it, gen) }
            return
        }
        val info = probeOf(slice.file)
        if (!info.hasVideo || info.width <= 0) return
        val local = computeScrubLocalMillis(millis, slice)
        // 优先走常驻 libmpv 进程内零启停寻帧，彻底告别每 66ms 拉起 FFmpeg 进程的倒放/超快穿梭卡顿
        if (tryMpvShuttleSeek(slice.file, local, info, gen)) {
            return
        }
        val bucket = (local / SCRUB_BUCKET_MS) * SCRUB_BUCKET_MS
        val frameKey = "video:${slice.file.absolutePath}:${slice.file.lastModified()}:$bucket:$SCRUB_MAX_WIDTH"
        acquireCachedFrame(scrubFrameCache, frameKey)?.let { cached ->
            publishFrame(cached, gen)
            return
        }
        val src = FfmpegVideoSource(
            ffmpegPath = ffmpegPath,
            file = slice.file,
            info = info,
            poolSize = 1,
            singleFrame = true,
            maxWidth = SCRUB_MAX_WIDTH,
            fastSeek = true,
        )
        val publishOk = synchronized(frameLock) {
            if (released || gen != generation) {
                false
            } else {
                synchronized(mediaLock) { source = src }
                true
            }
        }
        if (!publishOk) {
            src.stop()
            return
        }
        try {
            src.start(local)
            val bytes = src.readFrame() ?: return
            if (!released && gen == generation) {
                val frame = toBgraSkiaFrame(bytes, src.outputWidth, src.outputHeight) ?: return
                storeFrameInCache(scrubFrameCache, frameKey, frame)
                publishFrame(frame, gen)
            }
        } catch (_: Exception) {
            // 倒放/超快穿梭跳帧解码遇边尾中断时静默忽略
        } finally {
            synchronized(mediaLock) {
                if (source === src) source = null
            }
            src.stop()
            markSourceClosed(src)
        }
    }

    /** 相对起播时刻已经走到成片的第几毫秒。 */
    private fun positionAt(baseNanos: Long, startMillis: Long, speedScale: Float = 1f): Long =
        startMillis + (((System.nanoTime() - baseNanos) / 1_000_000L) * speedScale).toLong()

    /**
     * 等到成片时间 [targetGlobal] 该上屏的那一刻。
     * 优先跟随音频主时钟；若声卡完全停滞，墙钟超出安全余量后放行以免卡死探测循环。
     */
    private fun waitUntilClock(
        targetGlobal: Long,
        gen: Int,
        clockMillis: () -> Long,
        wallMillis: () -> Long,
    ) {
        while (!released && gen == generation) {
            val remainMs = targetGlobal - clockMillis()
            if (remainMs <= 0L) return
            if (wallMillis() > targetGlobal + AUDIO_STALL_GUARD_MS) return
            val remainNanos = remainMs * 1_000_000L
            if (remainNanos > 1_000_000L) {
                // 单次 park 不超过 8ms，尾部留 0.5ms 自旋对齐目标时刻
                LockSupport.parkNanos((remainNanos - 500_000L).coerceAtMost(8_000_000L))
            } else {
                Thread.onSpinWait()
            }
        }
    }

    private fun acquireTimerLeaseForGeneration(gen: Int): WindowsTimerPrecision.Lease? {
        val lease = WindowsTimerPrecision.acquire("preview-player")
        val keep = synchronized(frameLock) {
            if (released || gen != generation) {
                false
            } else {
                activeTimerLease?.let { old ->
                    if (old !== lease) old.close()
                }
                activeTimerLease = lease
                true
            }
        }
        if (!keep) {
            lease.close()
            return null
        }
        return lease
    }

    private fun releaseTimerLease(lease: WindowsTimerPrecision.Lease?) {
        if (lease == null) return
        synchronized(frameLock) {
            if (activeTimerLease === lease) activeTimerLease = null
        }
        lease.close()
    }

    private fun acquireCachedFrame(
        cache: BoundedLruCache<String, ManagedSkiaFrame>,
        key: String,
    ): ManagedSkiaFrame? {
        val cached = cache.get(key) ?: return null
        return if (cached.tryAcquire()) cached else null
    }

    private fun storeFrameInCache(
        cache: BoundedLruCache<String, ManagedSkiaFrame>,
        key: String,
        frame: ManagedSkiaFrame,
    ) {
        // 与 release() 共享 frameLock 串行检查 released 并入缓存（锁序固定 frameLock -> cache.lock），
        // 彻底杜绝 release() 清空缓存后晚到的后台线程再次写入导致永久泄漏。
        synchronized(frameLock) {
            if (released) return
            if (frame.tryAcquire()) {
                cache.put(key, frame)
            }
        }
    }

    private fun indexAt(slices: List<ExportSlice>, totalMillis: Long, millis: Long): Int {
        if (slices.isEmpty()) return -1
        val clamped = millis.coerceIn(0L, totalMillis)
        for ((index, slice) in slices.withIndex()) {
            val end = slice.atMillis + slice.durationMillis
            if (clamped < end) return index
            if (clamped == end && index == slices.lastIndex) return index
        }
        return slices.lastIndex
    }

    private fun sliceAt(snap: TimelineSnapshot, millis: Long): ExportSlice? {
        val index = indexAt(snap.slices, snap.totalMillis, millis)
        return snap.slices.getOrNull(index)
    }

    private fun probeOf(file: File): MediaInfo {
        val key = "${file.absolutePath}:${file.length()}:${file.lastModified()}"
        return probeCache.getOrPut(key) { MediaProbe.probe(file, ffmpegPath) }.also { info ->
            hasAudioByPath[file.absolutePath] = info.hasAudio
        }
    }

    /** 返回已独立 `tryAcquire()` 的 [ManagedSkiaFrame]，由调用方移交给 [publishFrame] 管理释放。 */
    private fun acquireStillFrame(file: File): ManagedSkiaFrame? {
        if (released) return null
        if (!file.isFile || file.length() !in 1L..MAX_STILL_FILE_BYTES) return null
        val key = "${file.absolutePath}:${file.length()}:${file.lastModified()}"
        acquireCachedFrame(stillCache, key)?.let { return it }
        val image = runCatching {
            SkiaImage.makeFromEncoded(file.readBytes())
        }.getOrNull() ?: return null
        val frame = ManagedSkiaFrame(image)
        if (released) {
            frame.release()
            return null
        }
        storeFrameInCache(stillCache, key, frame)
        return frame
    }

    /** BGRA 裸字节 → 零二次拷贝的 [ManagedSkiaFrame]（初始 `refCount = 1`）。 */
    private fun toBgraSkiaFrame(bytes: ByteArray, width: Int, height: Int): ManagedSkiaFrame? {
        if (released || width <= 0 || height <= 0) return null
        val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
        return runCatching {
            ManagedSkiaFrame.fromBgraBytes(bytes, info, width * 4)
        }.getOrNull()
    }

    /** 按视频源实际格式构造连续播放帧（NV12 直走 SkSL 着色器；奇数尺寸或不支持 SkSL 时回退 BGRA）。 */
    private fun buildPlaybackSkiaFrame(
        bytes: ByteArray,
        useNv12: Boolean,
        width: Int,
        height: Int,
        bgraInfo: ImageInfo?,
        bgraRowBytes: Int,
    ): ManagedSkiaFrame? {
        if (released || width <= 0 || height <= 0) return null
        return runCatching {
            if (useNv12) {
                ManagedSkiaFrame.fromNv12Bytes(bytes, width, height, VideoColorSpace.BT709)
            } else {
                val info = bgraInfo ?: ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
                ManagedSkiaFrame.fromBgraBytes(bytes, info, bgraRowBytes)
            }
        }.getOrNull()
    }

    /**
     * 预览专用可复用音频输出引擎：一次播放会话仅打开一次 [SourceDataLine]，
     * 跨切片切换只重起 ffmpeg PCM 流，避免反复关闭/重开 OS 声卡带来数百毫秒卡顿与爆音，
     * 并支持 `0f..2f` PCM 增益缩放与 `0.25f..4f` 倍速时钟换算。
     */
    private class PreviewAudioEngine(
        private val ffmpegPath: String,
        private val sampleRate: Int = 48_000,
        private val channels: Int = 2,
    ) {
        private class SliceRun(
            initialProcess: Process,
            initialFeed: FlvFeedSession?,
            val usedFastFlvSeek: Boolean,
        ) {
            val processRef = AtomicReference<Process>(initialProcess)
            val feedRef = AtomicReference<FlvFeedSession?>(initialFeed)
            val firstChunkReady = CountDownLatch(1)
            val startGate = CountDownLatch(1)
            val firstChunkOk = AtomicBoolean(false)

            fun releaseLatches() {
                firstChunkReady.countDown()
                startGate.countDown()
            }
        }

        private val frameSize = channels * 2
        private val stateLock = Any()

        @Volatile
        private var line: SourceDataLine? = null

        @Volatile
        private var activeRun: SliceRun? = null

        @Volatile
        private var thread: Thread? = null

        @Volatile
        private var running = false

        @Volatile
        private var closed = false

        @Volatile
        var available: Boolean = false
            private set

        @Volatile
        private var baseMillis: Long = 0L

        @Volatile
        private var baselineFrames: Long = 0L

        @Volatile
        private var lineStarted: Boolean = false

        @Volatile
        private var speed: Float = 1f

        @Volatile
        private var volume: Float = 1f

        @Volatile
        private var outOffsetMs: Long = 0L

        @Volatile
        private var outDurationMs: Long = 0L

        @Volatile
        private var fadeInMs: Long = 0L

        @Volatile
        private var fadeOutMs: Long = 0L

        @Volatile
        private var outTimelineScale: Float = 1f

        @Volatile
        private var writtenFrames: Long = 0L

        @Volatile
        private var deliveredBytes: Long = 0L

        val hasDeliveredAudio: Boolean get() = deliveredBytes > 0L
        val isLineStarted: Boolean get() = lineStarted

        val positionMillis: Long
            get() {
                val l = line ?: return baseMillis
                if (!lineStarted) return baseMillis
                val played = (l.longFramePosition - baselineFrames).coerceAtLeast(0L)
                return baseMillis + AudioOutput.scaleAudioMillis(played, sampleRate, speed)
            }

        fun setVolume(v: Float) {
            volume = v.coerceIn(0f, MAX_PREVIEW_VOLUME)
        }

        fun setFades(fadeIn: Long, fadeOut: Long) {
            fadeInMs = fadeIn.coerceAtLeast(0L)
            fadeOutMs = fadeOut.coerceAtLeast(0L)
        }

        fun prepareSlice(
            file: File,
            startMillis: Long,
            playbackSpeed: Float,
            sliceVolume: Float,
            flvSeekPlan: FlvSeekPlan? = null,
            awaitGate: Boolean = true,
            sliceOutOffsetMs: Long = 0L,
            sliceOutDurationMs: Long = 0L,
            sliceFadeInMs: Long = 0L,
            sliceFadeOutMs: Long = 0L,
            timelineScale: Float = 1f,
        ) {
            synchronized(stateLock) {
                if (closed) return
                // 先停并排空声卡，立刻唤醒可能阻塞在 line.write() 中的旧 pump 线程
                lineStarted = false
                runCatching {
                    line?.stop()
                    line?.flush()
                }
                stopProcessLocked()
                baseMillis = startMillis.coerceAtLeast(0L)
                speed = playbackSpeed.coerceIn(MIN_PREVIEW_SPEED, MAX_PREVIEW_SPEED)
                volume = sliceVolume.coerceIn(0f, MAX_PREVIEW_VOLUME)
                outOffsetMs = sliceOutOffsetMs.coerceAtLeast(0L)
                outDurationMs = sliceOutDurationMs.coerceAtLeast(0L)
                fadeInMs = sliceFadeInMs.coerceAtLeast(0L)
                fadeOutMs = sliceFadeOutMs.coerceAtLeast(0L)
                outTimelineScale = if (timelineScale.isFinite() && timelineScale > 0f) {
                    timelineScale.coerceIn(MIN_PREVIEW_SPEED, MAX_PREVIEW_SPEED)
                } else {
                    1f
                }
                writtenFrames = 0L
                deliveredBytes = 0L

                val l = ensureLine() ?: run {
                    available = false
                    AppLog.w(TAG, "预览没有可用的音频输出设备，按无声播放")
                    return
                }
                available = true
                runCatching {
                    l.stop()
                    l.flush()
                    baselineFrames = l.longFramePosition
                    if (!awaitGate) {
                        l.start()
                        lineStarted = true
                    }
                }

                val args = AudioOutput.buildFfmpegArgs(
                    ffmpegPath = ffmpegPath,
                    file = file,
                    startMillis = baseMillis,
                    speed = speed,
                    sampleRate = sampleRate,
                    channels = channels,
                    flvSeekPlan = flvSeekPlan,
                )
                val p = runCatching {
                    ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD).start()
                }.getOrElse { e ->
                    AppLog.w(TAG, "预览音频进程起不来：${e.message}")
                    available = false
                    return
                }
                val feed = try {
                    if (flvSeekPlan != null) {
                        FlvFastSeeker.startFeeder(
                            plan = flvSeekPlan,
                            targetOutput = p.outputStream,
                            threadName = "liverec-preview-flv-afeed",
                        )
                    } else {
                        null
                    }
                } catch (e: Exception) {
                    AppLog.w(TAG, "预览音频 FLV 喂流启动失败：${e.message}")
                    p.terminatePlayerProcess()
                    available = false
                    return
                }
                val run = SliceRun(p, feed, usedFastFlvSeek = flvSeekPlan != null)
                activeRun = run
                running = true
                val targetFile = file
                val targetBaseMs = baseMillis
                val targetSpeed = speed
                try {
                    thread = Thread({ pump(run, targetFile, targetBaseMs, targetSpeed, awaitGate) }, "liverec-preview-audio").apply {
                        isDaemon = true
                        start()
                    }
                } catch (e: Exception) {
                    running = false
                    activeRun = null
                    run.releaseLatches()
                    feed?.markClosed()
                    p.terminatePlayerProcess()
                    feed?.close()
                    available = false
                    AppLog.w(TAG, "预览音频线程启动失败：${e.message}")
                }
            }
        }

        /** 等待首块对齐 PCM 就绪（期间定时检查 [shouldAbort] 以便切播放/拖动/释放立即返回）。 */
        fun awaitFirstChunk(timeoutMillis: Long, shouldAbort: () -> Boolean): Boolean {
            val run = activeRun ?: return false
            val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis.coerceAtLeast(0L))
            while (running && !closed && activeRun === run) {
                if (shouldAbort()) return false
                if (run.firstChunkReady.count == 0L) return run.firstChunkOk.get()
                val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime())
                if (remainingMs <= 0L) return run.firstChunkOk.get()
                try {
                    if (run.firstChunkReady.await(minOf(20L, remainingMs), TimeUnit.MILLISECONDS)) {
                        return run.firstChunkOk.get()
                    }
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return false
                }
            }
            return false
        }

        /** 打开起播门闩，让已缓冲首块 PCM 的音频线程立即启动声卡并同步出声。 */
        fun releasePlaybackGate() {
            activeRun?.startGate?.countDown()
        }

        fun silenceSlice() {
            synchronized(stateLock) {
                lineStarted = false
                runCatching {
                    line?.stop()
                    line?.flush()
                }
                stopProcessLocked()
                writtenFrames = 0L
                deliveredBytes = 0L
            }
        }

        fun release() {
            synchronized(stateLock) {
                closed = true
                lineStarted = false
                runCatching {
                    line?.stop()
                    line?.flush()
                }
                stopProcessLocked()
                writtenFrames = 0L
                runCatching { line?.close() }
                line = null
                available = false
            }
        }

        private fun readFirstAlignedChunk(
            p: Process,
            run: SliceRun,
            chunk: ByteArray,
        ): Triple<BufferedInputStream, Int, Int>? {
            val stream = BufferedInputStream(p.inputStream, 64 * 1024)
            var remainder = 0
            try {
                while (running && !closed && activeRun === run && run.processRef.get() === p) {
                    val read = stream.read(chunk, remainder, chunk.size - remainder)
                    if (read <= 0) break
                    val total = remainder + read
                    val usable = total - (total % frameSize)
                    if (usable > 0) {
                        return Triple(stream, usable, total)
                    }
                    remainder = total
                }
            } catch (_: Exception) {
                // 进程被停或管道中断
            }
            runCatching { stream.close() }
            return null
        }

        private fun pump(
            run: SliceRun,
            file: File,
            targetBaseMs: Long,
            targetSpeed: Float,
            awaitGate: Boolean,
        ) {
            val l = line ?: run {
                run.releaseLatches()
                return
            }
            val chunk = ByteArray(frameSize * 1024)
            var currentStream: BufferedInputStream? = null
            var activeProc: Process = run.processRef.get()
            var remainder = 0
            try {
                var first = readFirstAlignedChunk(activeProc, run, chunk)
                if (first == null && run.usedFastFlvSeek && running && !closed && activeRun === run) {
                    // 快速定位未产出采样时无感回退直接文件路径 `-ss` 重试一次
                    run.feedRef.getAndSet(null)?.let { oldFeed ->
                        oldFeed.markClosed()
                        activeProc.terminatePlayerProcess()
                        oldFeed.close()
                    } ?: activeProc.terminatePlayerProcess()

                    val fallbackProc = synchronized(stateLock) {
                        if (!running || closed || activeRun !== run) {
                            null
                        } else {
                            AppLog.w(TAG, "预览 FLV 快速定位音频未产出采样，回退常规模式：${file.name}")
                            val fallbackArgs = AudioOutput.buildFfmpegArgs(
                                ffmpegPath = ffmpegPath,
                                file = file,
                                startMillis = targetBaseMs,
                                speed = targetSpeed,
                                sampleRate = sampleRate,
                                channels = channels,
                                flvSeekPlan = null,
                            )
                            runCatching {
                                ProcessBuilder(fallbackArgs).redirectError(ProcessBuilder.Redirect.DISCARD).start()
                            }.getOrNull()?.also { fp ->
                                run.processRef.set(fp)
                            }
                        }
                    }
                    if (fallbackProc != null) {
                        activeProc = fallbackProc
                        first = readFirstAlignedChunk(fallbackProc, run, chunk)
                    }
                }

                if (first == null) {
                    run.firstChunkReady.countDown()
                    return
                }
                currentStream = first.first
                if (!running || closed || activeRun !== run) {
                    run.firstChunkReady.countDown()
                    return
                }

                val firstUsable = first.second
                val firstTotal = first.third
                run.firstChunkOk.set(true)
                run.firstChunkReady.countDown()

                if (awaitGate) {
                    while (running && !closed && activeRun === run && run.startGate.count > 0L) {
                        run.startGate.await(50, TimeUnit.MILLISECONDS)
                    }
                    if (!running || closed || activeRun !== run) return
                    val lineOk = synchronized(stateLock) {
                        if (!running || closed || activeRun !== run || line !== l) {
                            false
                        } else {
                            try {
                                l.flush()
                                baselineFrames = l.longFramePosition
                                l.start()
                                lineStarted = true
                                true
                            } catch (e: Exception) {
                                AppLog.w(TAG, "预览门闩放行后启动声卡失败，降级系统时钟：${e.message}")
                                available = false
                                false
                            }
                        }
                    }
                    if (!lineOk) return
                }

                // 写出预缓冲的首块对齐 PCM 并保留未满一帧的尾字节
                var aborted = false
                val firstElapsedMs = outOffsetMs.toDouble() +
                    (writtenFrames.toDouble() * 1000.0 * outTimelineScale) / sampleRate.toDouble()
                applyPcm16GainWithFadeDouble(
                    buffer = chunk,
                    length = firstUsable,
                    baseVolume = volume,
                    frameStartElapsedMs = firstElapsedMs,
                    sampleRate = sampleRate,
                    channels = channels,
                    speed = outTimelineScale,
                    totalDurationMs = outDurationMs,
                    fadeInMs = fadeInMs,
                    fadeOutMs = fadeOutMs,
                )
                if (!running || closed || activeRun !== run) {
                    aborted = true
                } else {
                    l.write(chunk, 0, firstUsable)
                    deliveredBytes += firstUsable
                    writtenFrames += firstUsable / frameSize
                }
                remainder = firstTotal - firstUsable
                if (remainder > 0) {
                    System.arraycopy(chunk, firstUsable, chunk, 0, remainder)
                }

                while (!aborted && running && !closed && activeRun === run && run.processRef.get() === activeProc) {
                    val read = currentStream.read(chunk, remainder, chunk.size - remainder)
                    if (read <= 0) break
                    val total = remainder + read
                    remainder = drainAlignedPcmFrames(chunk, total, frameSize) { usable ->
                        val chunkElapsedMs = outOffsetMs.toDouble() +
                            (writtenFrames.toDouble() * 1000.0 * outTimelineScale) / sampleRate.toDouble()
                        applyPcm16GainWithFadeDouble(
                            buffer = chunk,
                            length = usable,
                            baseVolume = volume,
                            frameStartElapsedMs = chunkElapsedMs,
                            sampleRate = sampleRate,
                            channels = channels,
                            speed = outTimelineScale,
                            totalDurationMs = outDurationMs,
                            fadeInMs = fadeInMs,
                            fadeOutMs = fadeOutMs,
                        )
                        if (!running || closed || activeRun !== run) {
                            aborted = true
                        } else {
                            l.write(chunk, 0, usable)
                            deliveredBytes += usable
                            writtenFrames += usable / frameSize
                        }
                    }
                }
            } catch (e: Exception) {
                if (!closed && activeRun === run) AppLog.w(TAG, "预览音频输出中断：${e.message}")
            } finally {
                run.releaseLatches()
                runCatching { currentStream?.close() }
                val feed = run.feedRef.getAndSet(null)
                feed?.markClosed()
                if (run.processRef.get() === activeProc) {
                    runCatching { activeProc.terminatePlayerProcess() }
                }
                feed?.close()
                if (!closed && activeRun === run && deliveredBytes == 0L) {
                    available = false
                    AppLog.w(TAG, "预览音频进程退出前未产出采样，降级系统时钟")
                }
            }
        }

        private fun stopProcessLocked() {
            running = false
            val t = thread
            thread = null
            val run = activeRun
            activeRun = null
            if (run != null) {
                run.releaseLatches()
                val feed = run.feedRef.getAndSet(null)
                feed?.markClosed()
                run.processRef.get().terminatePlayerProcess()
                feed?.close()
            }
            if (t != null && t != Thread.currentThread()) {
                runCatching { t.join(200) }
            }
        }

        private fun ensureLine(): SourceDataLine? {
            line?.let { if (it.isOpen) return it }
            return runCatching {
                val format = AudioFormat(sampleRate.toFloat(), 16, channels, true, false)
                val info = DataLine.Info(SourceDataLine::class.java, format)
                if (!AudioSystem.isLineSupported(info)) {
                    AppLog.w(TAG, "声卡不支持 ${sampleRate}Hz/${channels}ch/16bit")
                    return null
                }
                val l = AudioSystem.getLine(info) as SourceDataLine
                l.open(format, sampleRate * frameSize * 4 / 10)
                line = l
                l
            }.getOrElse { e ->
                AppLog.w(TAG, "预览打开声卡失败：${e.message}")
                null
            }
        }
    }

    /**
     * 独立音频 / BGM 轨预览引擎：使用独立 [SourceDataLine]（48kHz/2ch/16bit LE），
     * 仅跟随主播放器时间轴位置进行混音输出，不参与视频主时钟；无声卡或出错时静默降级。
     */
    private data class BgmLiveParams(
        val slice: ExportAudioSlice,
        val volume: Float,
        val fadeInMs: Long,
        val fadeOutMs: Long,
        val keyframes: ClipKeyframes,
        val ducking: ClipAudioDucking,
    )

    private class BgmSyncState(
        val gen: Long,
        val slices: List<ExportAudioSlice>,
    )

    private inner class BgmPreviewEngine(
        private val ffmpegPath: String,
        private val sampleRate: Int = 48_000,
        private val channels: Int = 2,
    ) {
        private val frameSize = channels * 2
        private val lock = ReentrantLock()
        private val signal = lock.newCondition()

        @Volatile
        private var closed = false

        @Volatile
        private var active = false

        @Volatile
        private var sessionGen = 0L

        @Volatile
        private var sliceSwitchGen = 0L

        @Volatile
        private var slices: List<ExportAudioSlice> = emptyList()

        @Volatile
        private var worker: Thread? = null

        @Volatile
        private var line: SourceDataLine? = null

        @Volatile
        private var lineUnavailable = false

        @Volatile
        private var activeProcess: Process? = null

        @Volatile
        private var playingSlice: ExportAudioSlice? = null

        @Volatile
        private var liveParams: BgmLiveParams? = null

        private val shortWavCache = ConcurrentHashMap<String, Pair<Int, ShortArray>>()

        @Volatile
        private var failedSliceKey: String? = null

        @Volatile
        private var completedSliceKey: String? = null

        @Volatile
        private var completedSliceGen: Long = -1L

        private var workerRunning: Boolean = false

        fun sync(newSlices: List<ExportAudioSlice>, posMs: Long) {
            val procToKill: Process?
            val lineToStop: SourceDataLine?
            lock.withLock {
                if (closed) return
                slices = newSlices
                failedSliceKey = null
                completedSliceKey = null
                completedSliceGen = -1L
                active = true
                sessionGen++
                sliceSwitchGen++
                procToKill = activeProcess
                lineToStop = line
                val hasPlayable = newSlices.any(::isPlayableBgmSlice)
                if (hasPlayable && !workerRunning && !lineUnavailable) {
                    workerRunning = true
                    val t = Thread(::workerLoop, "liverec-preview-bgm").apply { isDaemon = true }
                    worker = t
                    runCatching { t.start() }.onFailure { e ->
                        workerRunning = false
                        worker = null
                        AppLog.w(TAG, "BGM 预览线程启动失败：${e.message}")
                    }
                }
                signal.signalAll()
            }
            runCatching {
                lineToStop?.stop()
                lineToStop?.flush()
            }
            runCatching { procToKill?.destroyForcibly() }
        }

        fun updateSlices(newSlices: List<ExportAudioSlice>, posMs: Long) {
            var procToKill: Process? = null
            var lineToStop: SourceDataLine? = null
            lock.withLock {
                if (closed) return
                slices = newSlices
                failedSliceKey = null
                completedSliceKey = null
                completedSliceGen = -1L
                if (!active) return

                val current = playingSlice
                val replacement = findActiveBgmSlice(newSlices, posMs.coerceAtLeast(0L))
                if (current != null && replacement != null && isSameBgmSource(current, replacement)) {
                    // 同段仅音量/关键帧/闪避/淡入淡出变更时直接热更新，免重启 FFmpeg 进程
                    playingSlice = replacement
                    liveParams = BgmLiveParams(
                        slice = replacement,
                        volume = replacement.volume,
                        fadeInMs = replacement.fadeInMillis,
                        fadeOutMs = replacement.fadeOutMillis,
                        keyframes = replacement.keyframes,
                        ducking = replacement.ducking,
                    )
                    return
                }
                sliceSwitchGen++
                procToKill = activeProcess
                lineToStop = line
                val hasPlayable = newSlices.any(::isPlayableBgmSlice)
                if (hasPlayable && !workerRunning && !lineUnavailable) {
                    workerRunning = true
                    val t = Thread(::workerLoop, "liverec-preview-bgm").apply { isDaemon = true }
                    worker = t
                    runCatching { t.start() }.onFailure { e ->
                        workerRunning = false
                        worker = null
                        AppLog.w(TAG, "BGM 预览线程启动失败：${e.message}")
                    }
                }
                signal.signalAll()
            }
            runCatching {
                lineToStop?.stop()
                lineToStop?.flush()
            }
            runCatching { procToKill?.destroyForcibly() }
        }

        fun pause() {
            val procToKill: Process?
            val lineToStop: SourceDataLine?
            lock.withLock {
                active = false
                sessionGen++
                sliceSwitchGen++
                playingSlice = null
                completedSliceKey = null
                completedSliceGen = -1L
                procToKill = activeProcess
                lineToStop = line
                signal.signalAll()
            }
            runCatching {
                lineToStop?.stop()
                lineToStop?.flush()
            }
            runCatching { procToKill?.destroyForcibly() }
        }

        fun close() {
            val procToKill: Process?
            val lineToClose: SourceDataLine?
            val closeLineHere: Boolean
            lock.withLock {
                if (closed) return
                closed = true
                active = false
                sessionGen++
                sliceSwitchGen++
                playingSlice = null
                liveParams = null
                procToKill = activeProcess
                closeLineHere = !workerRunning
                lineToClose = if (closeLineHere) line.also { line = null } else line
                signal.signalAll()
            }
            shortWavCache.clear()
            runCatching {
                lineToClose?.stop()
                lineToClose?.flush()
            }
            runCatching { procToKill?.destroyForcibly() }
            if (closeLineHere) {
                runCatching { lineToClose?.close() }
            }
        }

        private fun workerLoop() {
            try {
                while (true) {
                    val state = lock.withLock {
                        if (closed || !active || lineUnavailable) {
                            workerRunning = false
                            worker = null
                            return
                        }
                        BgmSyncState(gen = sessionGen, slices = slices)
                    }
                    val targetPosMs = _positionMillis.value.coerceAtLeast(0L)
                    val match = findActiveBgmSlice(state.slices, targetPosMs)
                    if (match == null) {
                        val wavOnly = findActiveShortWavSlices(state.slices, targetPosMs, excludeKey = null)
                        if (wavOnly.isNotEmpty()) {
                            playMemoryWavMixWindow(state.slices, targetPosMs, state.gen)
                            continue
                        }
                        waitBriefly(state.gen, findNextBgmStart(state.slices, targetPosMs), targetPosMs)
                        continue
                    }
                    val key = bgmSliceKey(match)
                    if (key == failedSliceKey || (key == completedSliceKey && completedSliceGen == state.gen)) {
                        waitBriefly(state.gen, null, targetPosMs)
                        continue
                    }
                    playBgmSlice(match, key, targetPosMs, state.gen)
                }
            } finally {
                val lineToClose = lock.withLock {
                    workerRunning = false
                    worker = null
                    playingSlice = null
                    if (closed) line.also { line = null } else null
                }
                if (lineToClose != null) {
                    runCatching {
                        lineToClose.stop()
                        lineToClose.flush()
                        lineToClose.close()
                    }
                }
            }
        }

        private fun waitBriefly(expectedGen: Long, nextStartMs: Long?, nowPosMs: Long) {
            lock.withLock {
                if (closed || !active || sessionGen != expectedGen) return
                val waitMs = if (nextStartMs != null) {
                    (nextStartMs - nowPosMs).coerceIn(10L, BGM_IDLE_POLL_MS)
                } else {
                    BGM_IDLE_POLL_MS
                }
                runCatching { signal.await(waitMs, TimeUnit.MILLISECONDS) }
            }
        }

        private fun playBgmSlice(
            slice: ExportAudioSlice,
            sliceKey: String,
            startPosMs: Long,
            runGen: Long,
        ) {
            val offsetInSliceMs = (startPosMs - slice.atMillis).coerceAtLeast(0L)
            val remainSliceMs = (slice.durationMillis - offsetInSliceMs).coerceAtLeast(0L)
            if (remainSliceMs <= 0L) return

            val l = ensureLine() ?: return
            val mySwitchGen = lock.withLock {
                if (closed || !active || sessionGen != runGen) return
                playingSlice = slice
                liveParams = BgmLiveParams(
                    slice = slice,
                    volume = slice.volume,
                    fadeInMs = slice.fadeInMillis,
                    fadeOutMs = slice.fadeOutMillis,
                    keyframes = slice.keyframes,
                    ducking = slice.ducking,
                )
                sliceSwitchGen
            }

            val sourceStartMs = slice.inMillis + offsetInSliceMs
            val args = AudioOutput.buildFfmpegArgs(
                ffmpegPath = ffmpegPath,
                file = slice.file,
                startMillis = sourceStartMs,
                speed = 1f,
                sampleRate = sampleRate,
                channels = channels,
                extraAudioFilters = AudioEnhanceFilters.buildLivePreviewFilterSteps(slice.audioEnhance),
            )
            val proc = runCatching {
                ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            }.getOrElse { e ->
                AppLog.w(TAG, "BGM 预览进程启动失败：${e.message}")
                failedSliceKey = sliceKey
                clearPlayingSliceIfCurrent()
                return
            }

            val registered = lock.withLock {
                if (closed || !active || sessionGen != runGen || sliceSwitchGen != mySwitchGen) {
                    false
                } else {
                    activeProcess = proc
                    true
                }
            }
            if (!registered) {
                runCatching { proc.terminatePlayerProcess() }
                clearPlayingSliceIfCurrent()
                return
            }

            val chunk = ByteArray(frameSize * 1024)
            var stream: BufferedInputStream? = null
            var writtenFrames = 0L
            var aborted = false
            var lineStarted = false
            var baselineFrames = 0L
            val totalTargetFrames = (remainSliceMs * sampleRate.toLong()) / 1000L
            try {
                stream = BufferedInputStream(proc.inputStream, 32 * 1024)
                var remainder = 0
                while (!aborted && writtenFrames < totalTargetFrames) {
                    if (isBgmAborted(runGen, mySwitchGen)) {
                        aborted = true
                        break
                    }
                    val read = stream.read(chunk, remainder, chunk.size - remainder)
                    if (read <= 0) break
                    val total = remainder + read
                    remainder = drainAlignedPcmFrames(chunk, total, frameSize) { usable ->
                        if (isBgmAborted(runGen, mySwitchGen)) {
                            aborted = true
                            return@drainAlignedPcmFrames
                        }
                        if (!lineStarted) {
                            // 冷启动（Windows 杀软/M4A/FLAC 解析）允许更大容差，避免 250ms 误打断无限重启
                            if (abs(_positionMillis.value - startPosMs) > 2_500L) {
                                aborted = true
                                return@drainAlignedPcmFrames
                            }
                            runCatching {
                                l.stop()
                                l.flush()
                                baselineFrames = l.longFramePosition
                                l.start()
                                lineStarted = true
                            }.onFailure { e ->
                                AppLog.w(TAG, "BGM 预览声卡启动失败，静默降级：${e.message}")
                                lineUnavailable = true
                                aborted = true
                            }
                            if (aborted) return@drainAlignedPcmFrames
                        } else {
                            val playedMs = startPosMs +
                                ((l.longFramePosition - baselineFrames).coerceAtLeast(0L) * 1000L) / sampleRate.toLong()
                            if (abs(_positionMillis.value - playedMs) > BGM_DRIFT_RESYNC_MS) {
                                aborted = true
                                return@drainAlignedPcmFrames
                            }
                        }
                        val remainingBytes = ((totalTargetFrames - writtenFrames) * frameSize.toLong())
                            .coerceAtLeast(0L)
                        val bytesToWrite = minOf(usable.toLong(), remainingBytes).toInt()
                        if (bytesToWrite <= 0) return@drainAlignedPcmFrames
                        val chunkElapsedMs = offsetInSliceMs.toDouble() +
                            (writtenFrames.toDouble() * 1000.0) / sampleRate.toDouble()
                        val snapLive = liveParams ?: BgmLiveParams(
                            slice = slice,
                            volume = slice.volume,
                            fadeInMs = slice.fadeInMillis,
                            fadeOutMs = slice.fadeOutMillis,
                            keyframes = slice.keyframes,
                            ducking = slice.ducking,
                        )
                        val duckEnv = if (snapLive.ducking.enabled) {
                            duckingEnvelopeProvider?.invoke(snapLive.slice)
                        } else null
                        applyPcm16GainWithFadeDouble(
                            buffer = chunk,
                            length = bytesToWrite,
                            baseVolume = snapLive.volume,
                            frameStartElapsedMs = chunkElapsedMs,
                            sampleRate = sampleRate,
                            channels = channels,
                            speed = 1f,
                            totalDurationMs = snapLive.slice.durationMillis,
                            fadeInMs = snapLive.fadeInMs,
                            fadeOutMs = snapLive.fadeOutMs,
                            volumeKeyframes = snapLive.keyframes,
                            duckingEnvelope = duckEnv,
                            sliceGlobalStartMs = snapLive.slice.atMillis,
                        )
                        // 叠加同时间重叠播放的短 WAV 音效（内存零 FFmpeg 直混，与导出 amix 听感一致）
                        val chunkGlobalStartMs = slice.atMillis + chunkElapsedMs.toLong()
                        mixOverlappingShortWavsIntoChunk(
                            buffer = chunk,
                            lengthBytes = bytesToWrite,
                            chunkGlobalStartMs = chunkGlobalStartMs,
                            allSlices = slices,
                            excludeKey = sliceKey,
                        )
                        if (isBgmAborted(runGen, mySwitchGen)) {
                            aborted = true
                            return@drainAlignedPcmFrames
                        }
                        l.write(chunk, 0, bytesToWrite)
                        writtenFrames += bytesToWrite / frameSize
                    }
                }
                if (!aborted && writtenFrames > 0L && lineStarted) {
                    // 等缓冲区尾音播完，避免截断 BGM 淡出尾部
                    val drainDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(450L)
                    while (!isBgmAborted(runGen, mySwitchGen) && System.nanoTime() < drainDeadline) {
                        val played = (l.longFramePosition - baselineFrames).coerceAtLeast(0L)
                        if (played >= writtenFrames) break
                        lock.withLock {
                            if (closed || !active || sessionGen != runGen || sliceSwitchGen != mySwitchGen) return@withLock
                            runCatching { signal.await(15L, TimeUnit.MILLISECONDS) }
                        }
                    }
                    completedSliceKey = sliceKey
                    completedSliceGen = runGen
                } else if (!aborted && writtenFrames == 0L) {
                    failedSliceKey = sliceKey
                }
            } catch (_: Exception) {
                if (!aborted && !isBgmAborted(runGen, mySwitchGen) && writtenFrames == 0L) {
                    failedSliceKey = sliceKey
                }
            } finally {
                runCatching { stream?.close() }
                runCatching { proc.terminatePlayerProcess() }
                lock.withLock {
                    if (activeProcess === proc) activeProcess = null
                    playingSlice = null
                }
            }
        }

        private fun isBgmAborted(runGen: Long, switchGen: Long): Boolean =
            closed || !active || sessionGen != runGen || sliceSwitchGen != switchGen

        private fun clearPlayingSliceIfCurrent() {
            lock.withLock { playingSlice = null }
        }

        private fun ensureLine(): SourceDataLine? {
            if (lineUnavailable) return null
            line?.let { if (it.isOpen) return it }
            val format = AudioFormat(sampleRate.toFloat(), 16, channels, true, false)
            val info = DataLine.Info(SourceDataLine::class.java, format)
            val opened = runCatching {
                if (!AudioSystem.isLineSupported(info)) {
                    AppLog.w(TAG, "BGM 预览声卡不支持 ${sampleRate}Hz/${channels}ch/16bit")
                    lineUnavailable = true
                    return null
                }
                (AudioSystem.getLine(info) as SourceDataLine).also {
                    it.open(format, sampleRate * frameSize * 2 / 10)
                }
            }.getOrElse { e ->
                AppLog.w(TAG, "BGM 预览打开声卡失败，静默降级：${e.message}")
                lineUnavailable = true
                return null
            }
            val keep = lock.withLock {
                if (closed) {
                    false
                } else {
                    line = opened
                    true
                }
            }
            if (!keep) {
                runCatching { opened.close() }
                return null
            }
            return opened
        }

        private fun isPlayableBgmSlice(slice: ExportAudioSlice): Boolean =
            !slice.disabled &&
                !slice.muted &&
                slice.keyframes.hasNonZeroVolume(slice.volume) &&
                slice.durationMillis > 0L

        private fun isShortInMemoryWav(slice: ExportAudioSlice): Boolean =
            slice.audioEnhance.isDefault &&
                slice.file.extension.equals("wav", ignoreCase = true) &&
                slice.file.isFile &&
                slice.file.length() in 45L..(8L * 1024L * 1024L)

        private fun loadShortWavPcm(file: File): Pair<Int, ShortArray>? {
            val key = "${file.absolutePath}|${file.lastModified()}|${file.length()}"
            shortWavCache[key]?.let { return it.takeIf { p -> p.first > 0 && p.second.isNotEmpty() } }
            if (shortWavCache.size >= 32) {
                shortWavCache.clear()
            }
            return shortWavCache.computeIfAbsent(key) {
                SfxSynthesizer.readWavPcm16Stereo(file) ?: (0 to ShortArray(0))
            }.takeIf { it.first > 0 && it.second.isNotEmpty() }
        }

        private fun findActiveShortWavSlices(
            list: List<ExportAudioSlice>,
            tMs: Long,
            excludeKey: String?,
        ): List<ExportAudioSlice> = list.filter { s ->
            isPlayableBgmSlice(s) &&
                isShortInMemoryWav(s) &&
                (excludeKey == null || bgmSliceKey(s) != excludeKey) &&
                tMs in s.atMillis until (s.atMillis + s.durationMillis)
        }

        private fun mixOverlappingShortWavsIntoChunk(
            buffer: ByteArray,
            lengthBytes: Int,
            chunkGlobalStartMs: Long,
            allSlices: List<ExportAudioSlice>,
            excludeKey: String?,
        ) {
            val frames = lengthBytes / frameSize
            if (frames <= 0) return
            val chunkDurMs = ((frames.toLong() * 1000L) / sampleRate.toLong()).coerceAtLeast(1L)
            val chunkGlobalEndMs = chunkGlobalStartMs + chunkDurMs
            val overlapping = allSlices.filter { s ->
                isPlayableBgmSlice(s) &&
                    isShortInMemoryWav(s) &&
                    (excludeKey == null || bgmSliceKey(s) != excludeKey) &&
                    s.atMillis < chunkGlobalEndMs &&
                    (s.atMillis + s.durationMillis) > chunkGlobalStartMs
            }
            if (overlapping.isEmpty()) return
            val msPerFrame = 1000.0 / sampleRate.toDouble()
            for (sfx in overlapping) {
                val decoded = loadShortWavPcm(sfx.file) ?: continue
                val wavSr = decoded.first
                val wavPcm = decoded.second
                val wavFrames = wavPcm.size / 2
                if (wavFrames <= 0) continue
                val duckEnv = if (sfx.ducking.enabled) duckingEnvelopeProvider?.invoke(sfx) else null
                for (f in 0 until frames) {
                    val globalMs = chunkGlobalStartMs.toDouble() + f * msPerFrame
                    val localMs = globalMs - sfx.atMillis.toDouble()
                    if (localMs < 0.0 || localMs >= sfx.durationMillis.toDouble()) continue
                    val srcMs = sfx.inMillis.toDouble() + localMs
                    val srcFrame = ((srcMs * wavSr.toDouble()) / 1000.0).toInt()
                    if (srcFrame !in 0 until wavFrames) continue
                    val fade = computeFadeGain(localMs.toLong(), sfx.durationMillis, sfx.fadeInMillis, sfx.fadeOutMillis)
                    val vol = sfx.keyframes.evaluate(KeyframeProperty.VOLUME, localMs.toLong(), sfx.volume)
                    val duckMul = duckEnv?.sampleAt(globalMs.toLong()) ?: 1f
                    val gain = (vol * fade * duckMul).coerceIn(0f, MAX_PREVIEW_VOLUME)
                    if (gain <= SILENT_VOLUME_THRESHOLD) continue
                    val byteOff = f * frameSize
                    for (ch in 0 until minOf(channels, 2)) {
                        val idx = byteOff + ch * 2
                        val base = ((buffer[idx + 1].toInt() shl 8) or (buffer[idx].toInt() and 0xFF)).toShort().toInt()
                        val add = (wavPcm[srcFrame * 2 + ch].toInt() * gain).toInt()
                        val mixed = (base + add).coerceIn(-32768, 32767)
                        buffer[idx] = (mixed and 0xFF).toByte()
                        buffer[idx + 1] = ((mixed shr 8) and 0xFF).toByte()
                    }
                }
            }
        }

        private fun playMemoryWavMixWindow(
            allSlices: List<ExportAudioSlice>,
            startPosMs: Long,
            runGen: Long,
        ) {
            val l = ensureLine() ?: return
            val mySwitchGen = lock.withLock {
                if (closed || !active || sessionGen != runGen) return
                sliceSwitchGen
            }
            val framesPerChunk = 960 // 20ms @ 48kHz
            val chunk = ByteArray(framesPerChunk * frameSize)
            var cursorMs = startPosMs
            runCatching {
                l.stop()
                l.flush()
                l.start()
            }.onFailure {
                lineUnavailable = true
                return
            }
            while (!isBgmAborted(runGen, mySwitchGen)) {
                val curSlices = slices
                // 一旦进入非短 WAV 主 BGM 段，立即让出控制权给 FFmpeg 流主循环（主循环也会自动叠混短 WAV）
                if (findActiveBgmSlice(curSlices, cursorMs) != null) break
                val activeWavs = findActiveShortWavSlices(curSlices, cursorMs, excludeKey = null)
                if (activeWavs.isEmpty()) break
                if (abs(_positionMillis.value - cursorMs) > BGM_DRIFT_RESYNC_MS) break
                chunk.fill(0)
                mixOverlappingShortWavsIntoChunk(
                    buffer = chunk,
                    lengthBytes = chunk.size,
                    chunkGlobalStartMs = cursorMs,
                    allSlices = curSlices,
                    excludeKey = null,
                )
                if (isBgmAborted(runGen, mySwitchGen)) break
                l.write(chunk, 0, chunk.size)
                cursorMs += (framesPerChunk * 1000L) / sampleRate.toLong()
            }
        }

        private fun findActiveBgmSlice(list: List<ExportAudioSlice>, tMs: Long): ExportAudioSlice? =
            list.firstOrNull {
                isPlayableBgmSlice(it) && !isShortInMemoryWav(it) && tMs in it.atMillis until (it.atMillis + it.durationMillis)
            }

        private fun findNextBgmStart(list: List<ExportAudioSlice>, tMs: Long): Long? =
            list.asSequence()
                .filter { isPlayableBgmSlice(it) && it.atMillis > tMs }
                .minOfOrNull { it.atMillis }

        private fun isSameBgmSource(a: ExportAudioSlice, b: ExportAudioSlice): Boolean =
            isPlayableBgmSlice(a) &&
                isPlayableBgmSlice(b) &&
                a.file.absolutePath == b.file.absolutePath &&
                a.inMillis == b.inMillis &&
                a.outMillis == b.outMillis &&
                a.atMillis == b.atMillis &&
                a.audioEnhance == b.audioEnhance

        private fun bgmSliceKey(slice: ExportAudioSlice): String =
            "${slice.file.absolutePath}|${slice.inMillis}|${slice.outMillis}|${slice.atMillis}|${slice.audioEnhance}"
    }

    private companion object {
        const val TAG = "PreviewPlayer"
        const val PREVIEW_MAX_WIDTH = 960
        const val SCRUB_MAX_WIDTH = 640
        const val PLAYBACK_FRAME_POOL_SIZE = 2
        const val PREFETCH_CHANNEL_CAPACITY = 2
        const val PENDING_CLOSE_CAPACITY = 3
        const val SCRUB_COALESCE_MS = 60L
        const val SCRUB_COALESCE_MS_MPV = 16L
        const val TRIM_PREVIEW_COALESCE_MS = 45L
        const val SCRUB_BUCKET_MS = 40L
        const val MAX_STILL_CACHE_ENTRIES = 24
        const val MAX_SCRUB_CACHE_ENTRIES = 128
        const val MAX_STILL_FILE_BYTES = 32L shl 20
        const val FRAME_DROP_THRESHOLD_MS = 250L
        const val AUDIO_SYNC_BARRIER_TIMEOUT_MS = 4_000L
        const val AUDIO_PROBE_WINDOW_MILLIS = 3_000L
        const val AUDIO_PROBE_STRIKES_TO_FAIL = 3
        const val AUDIO_STALL_GUARD_MS = 500L
        const val BGM_DRIFT_RESYNC_MS = 250L
        const val BGM_IDLE_POLL_MS = 50L
        const val AUDIO_STATE_IDLE = 0
        const val AUDIO_STATE_RUNNING = 1
        const val AUDIO_STATE_SILENT = 2
        val CLEANUP_THREAD_SEQ = AtomicInteger(0)
    }
}
