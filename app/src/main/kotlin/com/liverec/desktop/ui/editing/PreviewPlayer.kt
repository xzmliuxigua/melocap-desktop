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
import kotlinx.coroutines.withContext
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
 * ## 线程
 *
 * 解码在 [Dispatchers.IO] 上跑，对外只暴露三个 StateFlow。UI 侧只读不写。
 */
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
    private var source: FfmpegVideoSource? = null
    private var audio: AudioOutput? = null

    /** 正在播的那一轮。暂停/跳转时置 true，等帧循环自己退出来。 */
    @Volatile
    private var stopFlag = false

    /** 同一份文件在一次预览里会被反复起解码，探测结果按文件指纹缓存。 */
    private val probeCache = ConcurrentHashMap<String, MediaInfo>()

    /** 图片解码结果，按文件指纹缓存。 */
    private val stillCache = ConcurrentHashMap<String, ImageBitmap>()

    /**
     * 交给 Skia 的帧必须延迟释放：渲染线程可能还在画上一帧。
     * 见 [com.liverec.desktop.player.PlaybackController] 里同名字段的说明。
     */
    private val pendingClose = ArrayDeque<SkiaImage>()

    // ------------------------------------------------------------ 时间线

    /** 换时间线。正在播就用新时间线从当前位置续上，不打断用户的观看位置。 */
    fun setSlices(newSlices: List<ExportSlice>, total: Long) {
        slices = newSlices
        totalMillis = total
        val pos = _positionMillis.value.coerceIn(0L, total)
        if (_playing.value) {
            restart(pos)
        } else {
            _positionMillis.value = pos
            if (slices.isEmpty()) _frame.value = null else showFrameAt(pos)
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
            halt()
            showFrameAt(target)
        }
    }

    fun release() {
        stopFlag = true
        job?.cancel()
        source?.stop()
        source = null
        audio?.release()
        audio = null
        _frame.value = null
        while (pendingClose.isNotEmpty()) {
            runCatching { pendingClose.removeFirst().close() }
        }
        stillCache.clear()
        probeCache.clear()
        scope.cancel()
    }

    // ------------------------------------------------------------ 内部

    private fun halt() {
        stopFlag = true
        job?.cancel()
        job = null
        source?.stop()
        source = null
        audio?.stop()
        audio = null
    }

    private fun restart(fromMillis: Long) {
        halt()
        stopFlag = false
        _positionMillis.value = fromMillis
        job = scope.launch { runFrom(fromMillis) }
    }

    /** 暂停状态下只解一帧，用来让时间线点击 / 拖播放头时画面跟着变。 */
    private fun showFrameAt(millis: Long) {
        halt()
        stopFlag = false
        job = scope.launch {
            val slice = sliceAt(millis)
            if (slice == null) {
                _frame.value = null
                return@launch
            }
            if (slice.isStill) {
                _frame.value = loadStill(slice.file)
                return@launch
            }
            val info = probeOf(slice.file)
            if (!info.hasVideo || info.width <= 0) {
                _frame.value = null
                return@launch
            }
            val local = slice.inMillis + (millis - slice.atMillis).coerceAtLeast(0L)
            val src = FfmpegVideoSource(ffmpegPath, slice.file, info)
            source = src
            try {
                src.start(local)
                val bytes = src.readFrame() ?: return@launch
                _frame.value = toImageBitmap(bytes, info.width, info.height)
            } finally {
                src.stop()
                if (source === src) source = null
            }
        }
    }

    private suspend fun runFrom(startMillis: Long) {
        val baseNanos = System.nanoTime()
        var index = indexAt(startMillis)
        if (index < 0) {
            _playing.value = false
            return
        }

        while (index < slices.size && scope.isActive && !stopFlag) {
            val slice = slices[index]
            val sliceEnd = slice.atMillis + slice.durationMillis

            if (slice.isStill) {
                _frame.value = loadStill(slice.file)
                while (!stopFlag && positionAt(baseNanos, startMillis) < sliceEnd) {
                    val pos = positionAt(baseNanos, startMillis)
                    _positionMillis.value = pos.coerceIn(0L, totalMillis)
                    if (pos >= sliceEnd) break
                    delay(16)
                }
                index++
                continue
            }

            val info = probeOf(slice.file)
            if (!info.hasVideo || info.width <= 0) {
                index++
                continue
            }

            val localIn = slice.inMillis +
                (positionAt(baseNanos, startMillis) - slice.atMillis).coerceAtLeast(0L)
            val src = FfmpegVideoSource(ffmpegPath, slice.file, info)
            source = src
            val sound = if (info.hasAudio) {
                AudioOutput(ffmpegPath, slice.file).also { it.start(localIn, 1f) }
            } else {
                null
            }
            audio = sound

            val fps = if (info.fps > 1.0) info.fps else 30.0
            val frameMillis = 1000.0 / fps
            var frameIndex = 0L
            try {
                src.start(localIn)
                while (!stopFlag) {
                    val bytes = src.readFrame() ?: break
                    val global = slice.atMillis + (localIn - slice.inMillis) +
                        (frameIndex * frameMillis).toLong()
                    if (global >= sliceEnd) break
                    waitUntil(baseNanos, startMillis, global)
                    if (stopFlag) break
                    _frame.value = toImageBitmap(bytes, info.width, info.height)
                    _positionMillis.value = global.coerceIn(0L, totalMillis)
                    frameIndex++
                }
            } catch (e: Exception) {
                if (!stopFlag) AppLog.w(TAG, "预览解码中断：${e.message}")
            } finally {
                src.stop()
                if (source === src) source = null
                sound?.stop()
                if (audio === sound) audio = null
            }

            _positionMillis.value = sliceEnd.coerceIn(0L, totalMillis)
            index++
        }

        if (!stopFlag) {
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
    private fun waitUntil(baseNanos: Long, startMillis: Long, targetMedia: Long) {
        val targetNanos = baseNanos + (targetMedia - startMillis) * 1_000_000L
        while (!stopFlag) {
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
        while (pendingClose.size >= 5) {
            runCatching { pendingClose.removeFirst().close() }
        }
        pendingClose.addLast(image)
        return image.toComposeImageBitmap()
    }

    private companion object {
        const val TAG = "PreviewPlayer"
    }
}
