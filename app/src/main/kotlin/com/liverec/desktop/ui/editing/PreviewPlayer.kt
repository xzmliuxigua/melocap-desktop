package com.liverec.desktop.ui.editing

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.editing.ExportSlice
import com.liverec.desktop.player.AudioOutput
import com.liverec.desktop.player.FfmpegVideoSource
import com.liverec.desktop.player.MediaInfo
import com.liverec.desktop.player.MediaProbe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 编辑页中栏的实时预览播放器。
 *
 * ## 为什么不用窗口级 [com.liverec.desktop.player.PlaybackController]
 *
 * 那个播放器的时间轴是「素材自己的时间轴」：给它一场录制，它从 0 播到结尾。
 * 而预览要的是**成片时间轴** —— 第 8 秒可能已经跳到另一份文件、
 * 也可能落在一张图片上。两套坐标混用就会出现「时间线 8 秒处显示的是第 2 秒的画面」。
 *
 * 所以这里直接吃 [ExportSlice] 列表（和导出**同一份**切片表，`planExport` 的产物），
 * 播什么、从哪开始，全部由它说了算。预览和成片因此不可能对不上。
 *
 * ## 暂停为什么要停解码进程
 *
 * 主播放器用「阻塞读 + 轮询暂停标志」保持进程活着，那是为了暂停后立刻恢复、不闪黑。
 * 预览里暂停后用户常常去改时间线，画面本来就要重算；留着进程只是占 CPU。
 * 直接停掉、恢复时按当前位置重新拉起，代码少一半，行为也更符合直觉。
 *
 * ## 拖动播放头
 *
 * 拖动时 seek 以每帧一次的频率打进来。**不能**每次都起一个解码进程（拖动时 CPU 打满、
 * 画面反而更卡），也**不能**像早先那样防抖到「松手才出画面」——用户要的是指针到哪、
 * 画面到哪。这里用一条常驻的追帧协程 + 一个「最新目标位置」：拖动只更新目标，
 * 协程解完一帧立刻看目标有没有变，变了就接着解。中间位置被自然丢弃，
 * 只保证最终落在指针停下的地方。
 *
 * 线程：解码在 [Dispatchers.IO] 上跑，对外只暴露 StateFlow。UI 侧只读不写。
 */
internal fun computePreviewSliceStart(
    cursorMillis: Long,
    sliceAtMillis: Long,
    sliceInMillis: Long,
    sliceDurationMillis: Long,
): Pair<Long, Long> {
    val clampedCursor = cursorMillis.coerceIn(sliceAtMillis, sliceAtMillis + sliceDurationMillis)
    val localIn = sliceInMillis + (clampedCursor - sliceAtMillis)
    return clampedCursor to localIn
}

class PreviewPlayer(private val ffmpegPath: String) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _frame = MutableStateFlow<ImageBitmap?>(null)
    val frame: StateFlow<ImageBitmap?> = _frame.asStateFlow()

    private val _positionMillis = MutableStateFlow(0L)
    val positionMillis: StateFlow<Long> = _positionMillis.asStateFlow()

    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing.asStateFlow()

    private var slices: List<ExportSlice> = emptyList()
    private var totalMillis: Long = 0L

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
    private var lastDecodedKey: String? = null

    private var source: FfmpegVideoSource? = null
    private var audio: AudioOutput? = null

    /**
     * 每次停解码都 +1。旧的帧循环看到代次变了就退出，不会和新循环抢着写画面。
     *
     * 之前用一个布尔 stopFlag：halt() 置 true、新一轮置 false，旧循环如果恰好在这一瞬间
     * 读到 false，就会和新循环并行跑，两路同时往 [_frame] 里塞帧 —— 画面会闪回上一段。
     */
    @Volatile
    private var generation = 0

    /** 同一份文件在一次预览里会被反复起解码，探测结果按文件指纹缓存。 */
    private val probeCache = ConcurrentHashMap<String, MediaInfo>()

    /** 图片解码结果，按文件指纹缓存。 */
    private val stillCache = ConcurrentHashMap<String, ImageBitmap>()

    /**
     * 交给 Skia 的帧必须延迟释放：渲染线程可能还在画上一帧。
     * 见 [com.liverec.desktop.player.PlaybackController] 里同名字段的说明。
     */
    private val pendingClose = ArrayDeque<SkiaImage>()
    private val pendingLock = Any()

    @Volatile
    private var released = false

    // ------------------------------------------------------------ 时间线

    /** 换时间线。正在播就用新时间线从当前位置续上，不打断用户的观看位置。 */
    fun setSlices(newSlices: List<ExportSlice>, total: Long) {
        slices = newSlices
        totalMillis = total
        lastDecodedKey = null
        val pos = _positionMillis.value.coerceIn(0L, total)
        if (_playing.value) {
            restart(pos)
        } else {
            _positionMillis.value = pos
            if (slices.isEmpty()) _frame.value = null else scrubTo(pos, immediate = true)
        }
    }

    // ------------------------------------------------------------ 控制

    fun play() {
        if (slices.isEmpty()) return
        val from = if (_positionMillis.value >= totalMillis) 0L else _positionMillis.value
        _playing.value = true
        restart(from)
    }

    fun pause() {
        if (!_playing.value) return
        _playing.value = false
        halt()
    }

    fun togglePlay() {
        if (_playing.value) pause() else play()
    }

    /** 跳转。播着就接着播，暂停着就只把那一帧画出来。 */
    fun seekTo(millis: Long) {
        val target = millis.coerceIn(0L, totalMillis)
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
        if (resumeAfterScrub && slices.isNotEmpty()) {
            resumeAfterScrub = false
            play()
        } else {
            resumeAfterScrub = false
            if (slices.isNotEmpty()) {
                scrubTo(_positionMillis.value, immediate = true)
            }
        }
    }

    /**
     * 拖动播放头。只更新目标位置，由常驻的追帧协程节流合并后再解。
     *
     * 位置读数立刻更新（时间码要跟手），拖动中跳过过密中间位置以免连续启停 ffmpeg。
     */
    private fun scrubTo(millis: Long, immediate: Boolean = false) {
        val targetPos = millis.coerceIn(0L, totalMillis)
        _positionMillis.value = targetPos
        scrubQueue.request(targetPos, immediate = immediate)
        if (scrubJob?.isActive == true) return
        scrubJob = scope.launch {
            scrubQueue.consume(coalesceMillis = SCRUB_COALESCE_MS) { target -> decodeFrameAt(target) }
        }
    }

    fun release() {
        released = true
        generation++
        lastDecodedKey = null
        scrubQueue.clear()
        scrubJob?.cancel()
        scrubJob = null
        job?.cancel()
        job = null
        val oldSource = source
        source = null
        val oldAudio = audio
        audio = null
        _frame.value = null
        synchronized(pendingLock) {
            while (pendingClose.isNotEmpty()) {
                runCatching { pendingClose.removeFirst().close() }
            }
        }
        stillCache.clear()
        probeCache.clear()
        scope.cancel()
        if (oldSource != null || oldAudio != null) {
            Thread({
                runCatching { oldSource?.stop() }
                runCatching { oldAudio?.release() }
            }, "liverec-preview-cleanup").apply {
                isDaemon = true
                start()
            }
        }
    }

    // ------------------------------------------------------------ 内部

    private fun halt() {
        generation++
        job?.cancel()
        job = null
        scrubQueue.clear()
        scrubJob?.cancel()
        scrubJob = null
        val oldSource = source
        source = null
        val oldAudio = audio
        audio = null
        if (oldSource != null || oldAudio != null) {
            scope.launch {
                runCatching { oldSource?.stop() }
                runCatching { oldAudio?.release() }
            }
        }
    }

    private fun restart(fromMillis: Long) {
        halt()
        val gen = generation
        _positionMillis.value = fromMillis
        job = scope.launch { runFrom(fromMillis, gen) }
    }

    /**
     * 解出成片时间 [millis] 处的那一帧。
     *
     * 和播放循环一样认代次：解到一半被新的拖动顶掉就丢掉这帧，
     * 免得慢的那次解码把画面拽回旧位置。
     */
    private suspend fun decodeFrameAt(millis: Long) {
        val gen = generation
        val slice = sliceAt(millis) ?: run {
            _frame.value = null
            lastDecodedKey = null
            return
        }
        if (slice.isStill) {
            val stillKey = "still:${slice.file.absolutePath}:${slice.file.lastModified()}"
            if (_frame.value != null && lastDecodedKey == stillKey) return
            if (gen == generation && scrubQueue.isLatest(millis)) {
                val bmp = loadStill(slice.file)
                _frame.value = bmp
                lastDecodedKey = if (bmp != null) stillKey else null
            }
            return
        }
        val info = probeOf(slice.file)
        if (!info.hasVideo || info.width <= 0) {
            _frame.value = null
            lastDecodedKey = null
            return
        }
        val local = slice.inMillis + (millis - slice.atMillis).coerceAtLeast(0L)
        val bucket = if (scrubbing) (local / SCRUB_BUCKET_MS) else local
        val frameKey = "video:${slice.file.absolutePath}:${slice.file.lastModified()}:$bucket"
        if (_frame.value != null && lastDecodedKey == frameKey) return

        val src = FfmpegVideoSource(ffmpegPath, slice.file, info)
        try {
            src.start(local)
            val bytes = src.readFrame() ?: return
            if (gen == generation && scrubQueue.isLatest(millis)) {
                _frame.value = toImageBitmap(bytes, info.width, info.height)
                lastDecodedKey = frameKey
            }
        } catch (e: Exception) {
            AppLog.w(TAG, "预览追帧中断：${e.message}")
        } finally {
            src.stop()
        }
    }

    private suspend fun runFrom(startMillis: Long, gen: Int) {
        var cursorMillis = startMillis.coerceIn(0L, totalMillis)
        var index = indexAt(cursorMillis)
        if (index < 0) {
            _playing.value = false
            return
        }

        while (index < slices.size && scope.isActive && gen == generation) {
            val slice = slices[index]
            val sliceEnd = slice.atMillis + slice.durationMillis

            if (slice.isStill) {
                val sliceStartAt = maxOf(cursorMillis, slice.atMillis).coerceAtMost(sliceEnd)
                val stillBaseNanos = System.nanoTime()
                _frame.value = loadStill(slice.file)
                while (gen == generation && positionAt(stillBaseNanos, sliceStartAt) < sliceEnd) {
                    val pos = positionAt(stillBaseNanos, sliceStartAt)
                    _positionMillis.value = pos.coerceIn(0L, totalMillis)
                    if (pos >= sliceEnd) break
                    delay(16)
                }
                cursorMillis = sliceEnd
                if (gen == generation) _positionMillis.value = sliceEnd.coerceIn(0L, totalMillis)
                index++
                continue
            }

            val info = probeOf(slice.file)
            if (!info.hasVideo || info.width <= 0) {
                cursorMillis = sliceEnd
                index++
                continue
            }

            val (sliceStartAt, localIn) = computePreviewSliceStart(
                cursorMillis = cursorMillis,
                sliceAtMillis = slice.atMillis,
                sliceInMillis = slice.inMillis,
                sliceDurationMillis = slice.durationMillis,
            )
            val src = FfmpegVideoSource(ffmpegPath, slice.file, info)
            source = src
            var sound: AudioOutput? = null

            val fps = if (info.fps > 1.0) info.fps else 30.0
            val frameMillis = 1000.0 / fps
            try {
                src.start(localIn)
                val firstBytes = src.readFrame()
                if (firstBytes != null && gen == generation) {
                    // 等首帧解码吐出后再启动音频并立墙钟，消除冷启动延迟导致的声音超前与开头跳帧
                    if (info.hasAudio) {
                        sound = AudioOutput(ffmpegPath, slice.file).also { it.start(localIn, 1f) }
                        audio = sound
                    }
                    val streamStartNanos = System.nanoTime()
                    _frame.value = toImageBitmap(firstBytes, info.width, info.height)
                    val firstGlobal = slice.atMillis + (localIn - slice.inMillis)
                    if (firstGlobal < sliceEnd) {
                        _positionMillis.value = firstGlobal.coerceIn(0L, totalMillis)
                    }
                    var frameIndex = 1L
                    while (gen == generation && firstGlobal < sliceEnd) {
                        val bytes = src.readFrame() ?: break
                        val global = slice.atMillis + (localIn - slice.inMillis) +
                            (frameIndex * frameMillis).toLong()
                        if (global >= sliceEnd) break
                        waitUntil(streamStartNanos, sliceStartAt, global, gen)
                        if (gen != generation) break
                        _frame.value = toImageBitmap(bytes, info.width, info.height)
                        _positionMillis.value = global.coerceIn(0L, totalMillis)
                        frameIndex++
                    }
                }
            } catch (e: Exception) {
                if (gen == generation) AppLog.w(TAG, "预览解码中断：${e.message}")
            } finally {
                src.stop()
                if (source === src) source = null
                sound?.release()
                if (audio === sound) audio = null
            }

            cursorMillis = sliceEnd
            if (gen == generation) _positionMillis.value = sliceEnd.coerceIn(0L, totalMillis)
            index++
        }

        if (gen == generation) {
            _playing.value = false
            _positionMillis.value = totalMillis
        }
    }

    /** 相对起播时刻已经走到成片的第几毫秒。 */
    private fun positionAt(baseNanos: Long, startMillis: Long): Long =
        startMillis + (System.nanoTime() - baseNanos) / 1_000_000L

    /**
     * 等到成片时间 [targetMedia] 该上屏的那一刻。
     *
     * 和主播放器同一套做法：`delay()` 在 Windows 上精度只有 15ms 量级，
     * 30fps 下每帧都晚一点，一分钟就能看出画面落后于时间码。
     * 剩得多就粗睡，剩不到 2ms 才自旋。
     */
    private fun waitUntil(baseNanos: Long, startMillis: Long, targetMedia: Long, gen: Int) {
        val targetNanos = baseNanos + (targetMedia - startMillis) * 1_000_000L
        while (gen == generation) {
            val remain = targetNanos - System.nanoTime()
            if (remain <= 0L) return
            if (remain > 2_000_000L) {
                runCatching { Thread.sleep(1) }
            } else {
                Thread.onSpinWait()
            }
        }
    }

    private fun indexAt(millis: Long): Int {
        if (slices.isEmpty()) return -1
        val clamped = millis.coerceIn(0L, totalMillis)
        for ((index, slice) in slices.withIndex()) {
            val end = slice.atMillis + slice.durationMillis
            if (clamped < end) return index
            if (clamped == end && index == slices.lastIndex) return index
        }
        return slices.lastIndex
    }

    private fun sliceAt(millis: Long): ExportSlice? {
        val index = indexAt(millis)
        return slices.getOrNull(index)
    }

    private fun probeOf(file: File): MediaInfo {
        val key = "${file.absolutePath}:${file.length()}:${file.lastModified()}"
        return probeCache.getOrPut(key) { MediaProbe.probe(file, ffmpegPath) }
    }

    private fun loadStill(file: File): ImageBitmap? {
        val key = "${file.absolutePath}:${file.length()}:${file.lastModified()}"
        stillCache[key]?.let { return it }
        val bitmap = runCatching {
            SkiaImage.makeFromEncoded(file.readBytes()).toComposeImageBitmap()
        }.getOrNull() ?: return null
        stillCache[key] = bitmap
        return bitmap
    }

    /** BGRA 裸字节 → Compose 位图。和主播放器一样走零色彩转换。 */
    private fun toImageBitmap(bytes: ByteArray, width: Int, height: Int): ImageBitmap {
        val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
        val image = SkiaImage.makeRaster(info, bytes, width * 4)
        synchronized(pendingLock) {
            if (released) {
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
        const val TAG = "PreviewPlayer"
        const val SCRUB_COALESCE_MS = 90L
        const val SCRUB_BUCKET_MS = 40L
    }
}
