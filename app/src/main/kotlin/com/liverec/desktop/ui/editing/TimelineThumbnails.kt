package com.liverec.desktop.ui.editing

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.editing.ClipMaterial
import com.liverec.desktop.editing.EditorHostRegistry
import com.liverec.desktop.editing.UNKNOWN_MATERIAL_MILLIS
import com.liverec.desktop.postprocess.FFmpegEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.floor
import kotlin.math.roundToLong

/** 时间线胶片多帧采样桶大小（毫秒）：2 秒一帧，既能看出镜头切换又控住磁盘缓存体积。 */
const val DEFAULT_THUMB_BUCKET_MILLIS: Long = 2_000L

private const val THUMB_HEIGHT_PX = 64
private const val THUMB_EXTRACT_TIMEOUT_SEC = 10L

/** 单个视口内可见的胶片瓦片槽位。 */
data class FilmstripSlot(
    val slotIndex: Int,
    val drawLeftPx: Float,
    val widthPx: Float,
    val sourceMillis: Long,
)

/**
 * 计算视口内某个视频片段可见区需要渲染的胶片瓦片槽位与对应源素材时间戳。
 *
 * - 支持倍速（`speed`）与倒放（`reversed`）精确映射；
 * - 仅返回与 `[0, viewportWidthPx]` 相交的槽位，长视频单帧绘制数量恒定为十几格。
 */
fun computeVisibleFilmstripSlots(
    screenLeftPx: Float,
    clippedWidthPx: Float,
    tilePhasePx: Float,
    tileWidthPx: Float,
    totalBlockWidthPx: Float,
    inMillis: Long,
    outMillis: Long,
    reversed: Boolean = false,
): List<FilmstripSlot> {
    if (clippedWidthPx <= 0f || tileWidthPx <= 1f || totalBlockWidthPx <= 1f || outMillis <= inMillis) {
        return emptyList()
    }
    val spanMs = (outMillis - inMillis).toDouble()
    val startSlot = floor(tilePhasePx.toDouble() / tileWidthPx.toDouble()).toInt().coerceAtLeast(0)
    val endX = tilePhasePx + clippedWidthPx
    val slots = ArrayList<FilmstripSlot>(16)
    var slot = startSlot
    while (true) {
        val contentOffset = slot * tileWidthPx
        if (contentOffset >= endX) break
        val localLeft = screenLeftPx + (contentOffset - tilePhasePx)
        val drawRight = minOf(screenLeftPx + clippedWidthPx, localLeft + tileWidthPx)
        val drawLeft = maxOf(screenLeftPx, localLeft)
        if (drawRight > drawLeft) {
            val centerRatio = ((contentOffset + tileWidthPx * 0.5f) / totalBlockWidthPx).coerceIn(0f, 1f).toDouble()
            val mappedRatio = if (reversed) (1.0 - centerRatio) else centerRatio
            val srcMs = inMillis + (spanMs * mappedRatio).roundToLong()
            slots += FilmstripSlot(
                slotIndex = slot,
                drawLeftPx = localLeft,
                widthPx = tileWidthPx,
                sourceMillis = srcMs.coerceIn(inMillis, outMillis),
            )
        }
        slot++
        if (slots.size > 128) break
    }
    return slots
}

/** 将整场时间轴坐标映射为真实分片文件与片内毫秒偏移。 */
fun resolveMaterialFrameTarget(
    material: ClipMaterial,
    materialTimeMs: Long,
): Pair<File, Long>? {
    val usable = material.parts.filter { it.endMillis > it.startMillis }
    if (usable.isEmpty()) return null
    val target = materialTimeMs.coerceAtLeast(0L)
    val containing = usable.firstOrNull { target >= it.startMillis && target < it.endMillis }
    if (containing != null) {
        val localMs = (containing.mediaOffsetMillis + (target - containing.startMillis)).coerceAtLeast(0L)
        return containing.file to localMs
    }
    val nextPart = usable.firstOrNull { it.startMillis >= target }
    if (nextPart != null) {
        return nextPart.file to nextPart.mediaOffsetMillis.coerceAtLeast(0L)
    }
    val last = usable.last()
    val fallbackMs = if (last.endMillis == UNKNOWN_MATERIAL_MILLIS) {
        last.mediaOffsetMillis
    } else {
        val partDur = (last.endMillis - last.startMillis).coerceAtLeast(0L)
        last.mediaOffsetMillis + (partDur - 500L).coerceAtLeast(0L)
    }
    return last.file to fallbackMs.coerceAtLeast(0L)
}

/** 将源时间量化到最近缩略图桶，避免微调缩放时重复抽取几乎相同的帧。 */
fun quantizeThumbMillis(timeMs: Long, bucketMillis: Long = DEFAULT_THUMB_BUCKET_MILLIS): Long {
    val safeBucket = bucketMillis.coerceAtLeast(500L)
    return (timeMs.coerceAtLeast(0L) / safeBucket) * safeBucket
}

/** 构造 FFmpeg 低分辨率多帧缩略图提取参数（高 64px 等比缩放，快速定位关键帧）。 */
internal fun extractThumbArgs(
    inputFile: File,
    outputFile: File,
    offsetMillis: Long,
    ffmpegBin: String,
): List<String> {
    val secs = (offsetMillis.coerceAtLeast(0L) / 1000.0)
    return listOf(
        ffmpegBin,
        "-nostdin",
        "-v", "error",
        "-ss", String.format(java.util.Locale.ROOT, "%.2f", secs),
        "-i", inputFile.absolutePath,
        "-vframes", "1",
        "-vf", "scale=-2:$THUMB_HEIGHT_PX",
        "-q:v", "5",
        "-f", "image2",
        "-y",
        outputFile.absolutePath,
    )
}

/**
 * 时间线多帧缩略图缓存：
 * - 独立磁盘目录 `LiveRecEditing/.cache/thumbs/`（位于录制目录之外）；
 * - 独立内存 LRU 上限 192 张 64px 小图（总内存 < 6MB），不挤占主封面 `ThumbnailCache`；
 * - 并发限流上限 2，按文件指纹与量化时间桶去重。
 */
class TimelineThumbnailCache internal constructor(
    private val cacheDir: File = sharedThumbCacheDir(),
    private val extractThumb: suspend (File, File, Long) -> Boolean = defaultExtractor,
    private val semaphore: Semaphore = extractSemaphore,
) {
    /** 仅查纯路径+时间桶内存缓存（零磁盘 I/O 与零 NTFS stat() 系统调用；同步触碰 LRU 保活）。 */
    fun peekBitmap(video: File, timeMs: Long, bucketMillis: Long = DEFAULT_THUMB_BUCKET_MILLIS): ImageBitmap? {
        val bucketMs = quantizeThumbMillis(timeMs, bucketMillis)
        val pathKey = pathBucketKeyOf(video, bucketMs)
        return synchronized(memoryLru) {
            memKeyByPathKey[pathKey]?.let { mk -> memoryLru[mk] }
            byPathBucket[pathKey]
        }
    }

    /** 异步获取指定时间桶的低分辨率帧位图（内存 → 磁盘 → FFmpeg 抽帧）。 */
    suspend fun loadBitmap(
        video: File,
        timeMs: Long,
        bucketMillis: Long = DEFAULT_THUMB_BUCKET_MILLIS,
    ): ImageBitmap? = withContext(Dispatchers.IO) {
        if (!video.isFile) return@withContext null
        val bucketMs = quantizeThumbMillis(timeMs, bucketMillis)
        val memKey = memoryKeyOf(video, bucketMs)
        val pathKey = pathBucketKeyOf(video, bucketMs)
        synchronized(failedKeys) { if (memKey in failedKeys) return@withContext null }
        synchronized(memoryLru) {
            memoryLru[memKey]?.also { byPathBucket[pathKey] = it }
        }?.let { return@withContext it }

        val target = File(cacheDir, "th_${digest(keyOf(video, bucketMs))}.jpg")
        if (target.isFile && target.length() > 0L) {
            decodeTinyThumb(target)?.let { bmp ->
                putMemory(memKey, pathKey, bmp)
                return@withContext bmp
            }
        }

        val stripe = keyStripes[(memKey.hashCode() and Int.MAX_VALUE) % keyStripes.size]
        stripe.withLock {
            synchronized(failedKeys) { if (memKey in failedKeys) return@withLock null }
            synchronized(memoryLru) {
                memoryLru[memKey]?.also { byPathBucket[pathKey] = it }
            }?.let { return@withLock it }
            if (target.isFile && target.length() > 0L) {
                decodeTinyThumb(target)?.let { bmp ->
                    putMemory(memKey, pathKey, bmp)
                    return@withLock bmp
                }
            }
            semaphore.withPermit {
                target.parentFile?.mkdirs()
                val ok = extractThumb(video, target, bucketMs)
                if (ok && target.isFile && target.length() > 0L) {
                    val bmp = decodeTinyThumb(target)
                    if (bmp != null) {
                        putMemory(memKey, pathKey, bmp)
                    } else {
                        markFailed(memKey)
                    }
                    bmp
                } else {
                    target.delete()
                    markFailed(memKey)
                    null
                }
            }
        }
    }

    private fun decodeTinyThumb(file: File): ImageBitmap? = runCatching {
        val bytes = file.readBytes()
        if (bytes.isEmpty()) return@runCatching null
        val raw = SkiaImage.makeFromEncoded(bytes)
        try {
            if (raw.width <= 0 || raw.height <= 0) return@runCatching null
            raw.toComposeImageBitmap()
        } finally {
            raw.close()
        }
    }.getOrNull()

    private fun putMemory(key: String, pathKey: String, bmp: ImageBitmap) {
        synchronized(failedKeys) { failedKeys.remove(key) }
        synchronized(memoryLru) {
            memoryLru[key] = bmp
            pathKeyByMemKey[key] = pathKey
            memKeyByPathKey[pathKey] = key
            byPathBucket[pathKey] = bmp
        }
    }

    private fun markFailed(key: String) {
        synchronized(failedKeys) {
            failedKeys[key] = Unit
        }
    }

    private fun pathBucketKeyOf(video: File, bucketMs: Long): String =
        "${cacheDir.absolutePath}|${video.absolutePath}|$bucketMs|$THUMB_HEIGHT_PX"

    private fun keyOf(video: File, bucketMs: Long): String =
        "${video.absolutePath}|${video.length()}|${video.lastModified()}|$bucketMs|$THUMB_HEIGHT_PX"

    private fun memoryKeyOf(video: File, bucketMs: Long): String = "${cacheDir.absolutePath}|${keyOf(video, bucketMs)}"

    private fun digest(value: String): String =
        MessageDigest.getInstance("MD5")
            .digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }

    companion object {
        private const val MAX_CONCURRENT_EXTRACTS = 2
        private const val MAX_MEMORY_ENTRIES = 192
        private const val LOCK_STRIPE_COUNT = 32

        private val extractSemaphore = Semaphore(MAX_CONCURRENT_EXTRACTS)
        private val keyStripes = Array(LOCK_STRIPE_COUNT) { Mutex() }
        private val pathKeyByMemKey = HashMap<String, String>(192)
        private val memKeyByPathKey = HashMap<String, String>(192)
        private val byPathBucket = HashMap<String, ImageBitmap>(192)
        private val memoryLru = object : LinkedHashMap<String, ImageBitmap>(192, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean {
                if (size > MAX_MEMORY_ENTRIES) {
                    eldest?.let { e ->
                        val pk = pathKeyByMemKey.remove(e.key)
                        if (pk != null && byPathBucket[pk] === e.value) {
                            byPathBucket.remove(pk)
                            memKeyByPathKey.remove(pk)
                        }
                    }
                    return true
                }
                return false
            }
        }
        private val failedKeys = object : LinkedHashMap<String, Unit>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?): Boolean =
                size > 256
        }

        fun sharedThumbCacheDir(): File = File(EditorHostRegistry.current().editingRoot(), ".cache/thumbs")

        private val defaultFfmpegBinProvider: () -> String = {
            EditorHostRegistry.current().resolveFfmpegPath()
        }

        private val defaultExtractor: suspend (File, File, Long) -> Boolean = { video, target, offsetMs ->
            val parent = target.absoluteFile.parentFile?.apply { mkdirs() }
            val tmp = File.createTempFile(".thumb.", ".jpg.tmp", parent)
            val cmd = extractThumbArgs(video, tmp, offsetMs, defaultFfmpegBinProvider())
            var proc: Process? = null
            try {
                val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
                proc = p
                val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion {
                    if (p.isAlive) p.destroyForcibly()
                }
                val drain = thread(isDaemon = true, name = "ffmpeg-thumb-stderr") {
                    runCatching { p.inputStream.copyTo(java.io.OutputStream.nullOutputStream()) }
                }
                try {
                    val finished = p.waitFor(THUMB_EXTRACT_TIMEOUT_SEC, TimeUnit.SECONDS)
                    if (!finished) {
                        p.destroyForcibly()
                        drain.join(300)
                        false
                    } else {
                        drain.join(300)
                        val ok = p.exitValue() == 0 && tmp.isFile && tmp.length() > 0L
                        ok && AtomicFiles.promoteTemp(tmp, target, replaceExisting = true)
                    }
                } finally {
                    cancelHandle?.dispose()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            } finally {
                proc?.let { if (it.isAlive) it.destroyForcibly() }
                if (tmp.exists()) tmp.delete()
            }
        }
    }
}
