package com.liverec.desktop.ui.editing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import com.liverec.desktop.editing.ClipMaterial
import com.liverec.desktop.editing.EditingStorage
import com.liverec.desktop.editing.UNKNOWN_MATERIAL_MILLIS
import com.liverec.desktop.postprocess.FFmpegEngine
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * 剪辑页的封面帧。
 *
 * ## 全局共享缓存与并发限流
 *
 * 素材库里几十场录制、时间线上一堆片段都要缩略图。
 * - 不同草稿项目共用同一份全局缓存目录（`LiveRecEditing/.cache/covers`）与进程级内存索引，
 *   新建草稿时不必把所有录播重新抽一遍；
 * - 通过 [Semaphore] 把全局并发 FFmpeg 抽帧数限制在 3 以内，并按文件指纹做同键去重，
 *   防止首次打开页面瞬间拉起几十个 FFmpeg 进程把机器卡死；
 * - 缓存文件名带文件指纹（路径 + 大小 + 修改时间 + 偏移秒），素材被覆盖或重录时自然失效。
 */
class CoverFrameCache internal constructor(
    private val cacheDir: File,
    private val extractCover: suspend (File, File, Int) -> Boolean,
    private val semaphore: Semaphore,
    private val useSharedDir: Boolean,
) {

    internal constructor(
        cacheDir: File,
        ffmpegBinProvider: () -> String,
    ) : this(
        cacheDir = cacheDir,
        extractCover = { video, target, offset ->
            FFmpegEngine.extractCover(video, target, offset, ffmpegBin = ffmpegBinProvider())
        },
        semaphore = extractSemaphore,
        useSharedDir = isProjectScopedCacheDir(cacheDir),
    )

    constructor(cacheDir: File = sharedCoverCacheDir()) : this(
        cacheDir = cacheDir,
        ffmpegBinProvider = defaultFfmpegBinProvider,
    )

    private val effectiveCacheDir: File
        get() = if (useSharedDir) sharedCoverCacheDir() else cacheDir

    /** 仅查内存索引，零磁盘 I/O，供组合首帧快速命中而不阻塞 UI 线程。 */
    internal fun peekFrameFor(video: File, offsetSeconds: Int = 3): File? {
        val safeOffset = offsetSeconds.coerceAtLeast(0)
        return sharedByPath[pathKeyOf(effectiveCacheDir, video, safeOffset)]
    }

    internal fun cachedFrameFor(video: File, offsetSeconds: Int = 3): File? {
        val safeOffset = offsetSeconds.coerceAtLeast(0)
        val dir = effectiveCacheDir
        val memKey = memoryKeyOf(dir, video, safeOffset)
        return sharedKnown[memKey]?.takeIf { it.isFile && it.length() > 0L }
    }

    suspend fun frameFor(video: File, offsetSeconds: Int = 3): File? = withContext(Dispatchers.IO) {
        val safeOffset = offsetSeconds.coerceAtLeast(0)
        val dir = effectiveCacheDir
        val key = keyOf(video, safeOffset)
        val memKey = memoryKeyOf(dir, video, safeOffset)
        val pathKey = pathKeyOf(dir, video, safeOffset)

        sharedKnown[memKey]?.takeIf { it.isFile && it.length() > 0L }?.let {
            sharedByPath[pathKey] = it
            return@withContext it
        }

        val fileName = "cover_${digest(key)}.jpg"
        val target = File(dir, fileName)
        if (target.isFile && target.length() > 0L) {
            sharedKnown[memKey] = target
            sharedByPath[pathKey] = target
            return@withContext target
        }

        // 兼容历史遗留在项目目录下 `.cache/covers` 中的封面，避免重复抽取
        if (useSharedDir && cacheDir != dir) {
            val legacy = File(cacheDir, fileName)
            if (legacy.isFile && legacy.length() > 0L) {
                sharedKnown[memKey] = legacy
                sharedByPath[pathKey] = legacy
                return@withContext legacy
            }
        }

        val stripe = keyStripes[(memKey.hashCode() and Int.MAX_VALUE) % keyStripes.size]
        stripe.withLock {
            sharedKnown[memKey]?.takeIf { it.isFile && it.length() > 0L }?.let {
                sharedByPath[pathKey] = it
                return@withLock it
            }
            if (target.isFile && target.length() > 0L) {
                sharedKnown[memKey] = target
                sharedByPath[pathKey] = target
                return@withLock target
            }

            semaphore.withPermit {
                target.parentFile?.mkdirs()
                val ok = extractCover(video, target, safeOffset)
                if (ok && target.isFile && target.length() > 0L) {
                    sharedKnown[memKey] = target
                    sharedByPath[pathKey] = target
                    target
                } else {
                    target.delete()
                    sharedByPath.remove(pathKey)
                    null
                }
            }
        }
    }

    /**
     * 按整场入点 [inMillis] 精准定位多段素材中的真实分片文件与片内偏移并抽取封面。
     * 若指定偏移抽帧失败（如紧贴段尾关键帧越界），自动回退到该分片第 0 秒重试。
     */
    suspend fun frameForMaterial(material: ClipMaterial, inMillis: Long): File? {
        val (file, offsetSeconds) = resolveMaterialCoverTarget(material, inMillis) ?: return null
        val extracted = frameFor(file, offsetSeconds)
        if (extracted != null) return extracted
        return if (offsetSeconds > 0) frameFor(file, 0) else null
    }

    private fun keyOf(video: File, offsetSeconds: Int): String =
        "${video.absolutePath}|${video.length()}|${video.lastModified()}|$offsetSeconds"

    private fun memoryKeyOf(dir: File, video: File, offsetSeconds: Int): String =
        "${dir.absolutePath}|${keyOf(video, offsetSeconds)}"

    private fun pathKeyOf(dir: File, video: File, offsetSeconds: Int): String =
        "${dir.absolutePath}|${video.absolutePath}|$offsetSeconds"

    private fun digest(value: String): String =
        MessageDigest.getInstance("MD5")
            .digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }

    companion object {
        private const val MAX_CONCURRENT_EXTRACTS = 3
        private const val LOCK_STRIPE_COUNT = 64

        private val extractSemaphore = Semaphore(MAX_CONCURRENT_EXTRACTS)
        private val sharedKnown = ConcurrentHashMap<String, File>()
        private val sharedByPath = ConcurrentHashMap<String, File>()
        private val keyStripes = Array(LOCK_STRIPE_COUNT) { Mutex() }

        fun sharedCoverCacheDir(): File = File(EditingStorage.root(), ".cache/covers")

        private val defaultFfmpegBinProvider: () -> String = {
            val configured = runCatching {
                com.liverec.desktop.monitor.MonitorHost.store.config.value.ffmpegPath
            }.getOrDefault("")
            FFmpegEngine.resolveFfmpegPath(configured)
        }

        private fun isProjectScopedCacheDir(dir: File): Boolean {
            val projectsRootPath = runCatching { EditingStorage.projectsRoot().canonicalFile.path }
                .getOrElse { EditingStorage.projectsRoot().absoluteFile.path }
            val candidatePath = runCatching { dir.canonicalFile.path }
                .getOrElse { dir.absoluteFile.path }
            return candidatePath.startsWith(projectsRootPath + File.separator, ignoreCase = true)
        }
    }
}

/**
 * 把整场时间轴坐标 [inMillis] 映射为 [ClipMaterial] 内真实的分片文件与片内偏移秒数。
 */
internal fun resolveMaterialCoverTarget(
    material: ClipMaterial,
    inMillis: Long,
): Pair<File, Int>? {
    val usable = material.parts.filter { it.endMillis > it.startMillis }
    if (usable.isEmpty()) return null
    val target = inMillis.coerceAtLeast(0L)

    val containing = usable.firstOrNull { target >= it.startMillis && target < it.endMillis }
    if (containing != null) {
        val localMillis = containing.mediaOffsetMillis + (target - containing.startMillis)
        return containing.file to (localMillis / 1000L).toInt().coerceAtLeast(0)
    }

    // 落在首个分段之前或已删中间分段的空洞中：取其后首个可用分段起点
    val nextPart = usable.firstOrNull { it.startMillis >= target }
    if (nextPart != null) {
        return nextPart.file to (nextPart.mediaOffsetMillis / 1000L).toInt().coerceAtLeast(0)
    }

    // 超出全部可用分段末尾（例如恰好落在末段边界）：回落到最后一段结尾前 1 秒处
    val last = usable.last()
    val fallbackLocalMillis = if (last.endMillis == UNKNOWN_MATERIAL_MILLIS) {
        last.mediaOffsetMillis
    } else {
        val partDuration = (last.endMillis - last.startMillis).coerceAtLeast(0L)
        last.mediaOffsetMillis + (partDuration - 1_000L).coerceAtLeast(0L)
    }
    return last.file to (fallbackLocalMillis / 1000L).toInt().coerceAtLeast(0)
}

@Composable
fun rememberCoverFrameCache(cacheDir: File = CoverFrameCache.sharedCoverCacheDir()): CoverFrameCache =
    remember(cacheDir) { CoverFrameCache(cacheDir) }

/**
 * 读一张**图片**为位图。
 *
 * 只读图片、不读视频：把 200MB 的 FLV 整个 `readBytes()` 进内存会直接 OOM，
 * 视频一律先经 [CoverFrameCache] 抽成 jpg 再走这里。
 * 切换封面文件时保留旧帧直到新帧读出，避免拖拽裁剪时胶片条闪白。
 */
@Composable
fun rememberFileBitmap(file: File?): ImageBitmap? {
    val keyPath = file?.path
    val peeked = remember(keyPath) {
        file?.let { com.liverec.desktop.ui.components.ThumbnailCache.peek(it.absolutePath) }
    }
    var loadedPath by remember { mutableStateOf<String?>(null) }
    var bitmap by remember { mutableStateOf<ImageBitmap?>(peeked) }
    LaunchedEffect(keyPath) {
        if (file == null) {
            bitmap = null
            loadedPath = null
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.IO) {
            val target = file.takeIf { it.isFile && it.length() in 1..(16L shl 20) } ?: return@withContext null
            com.liverec.desktop.ui.components.ThumbnailCache.load(target)
        }
        bitmap = decoded
        loadedPath = keyPath
    }
    return when {
        file == null -> null
        loadedPath == keyPath -> bitmap
        else -> peeked ?: bitmap
    }
}

/**
 * 素材卡片 / 片段块的封面：
 * - 图片直接读；
 * - 视频先在 [cache] 里取一张（必要时现抽），再读成位图。
 */
@Composable
fun rememberCoverBitmap(cache: CoverFrameCache, video: File?, still: File? = null, offsetSeconds: Int = 3): ImageBitmap? {
    val initialFrame = remember(cache, video?.path, still?.path, offsetSeconds) {
        still ?: video?.let { cache.peekFrameFor(it, offsetSeconds) }
    }
    var frame by remember(video?.path, still?.path, offsetSeconds) { mutableStateOf(initialFrame) }
    LaunchedEffect(cache, video?.path, still?.path, offsetSeconds) {
        frame = when {
            still != null -> still
            video != null -> cache.frameFor(video, offsetSeconds)
            else -> null
        }
    }
    return rememberFileBitmap(frame)
}
