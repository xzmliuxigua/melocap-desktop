package com.liverec.desktop.ui.components

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.io.File
import java.util.concurrent.CompletableFuture
import kotlin.math.roundToInt

/**
 * 有界缩略图解码缓存：
 * - [peek] 仅查内存缓存、零磁盘 I/O，供卡片首帧直接出图避免闪白；
 * - [load] 仅用轻量锁保护 LRU 与 in-flight 去重表，文件读取与 Skia 降采样解码完全在锁外并发执行；
 * - 宽于 480px 的封面按比例降采样至 480px 宽，32MB 预算可稳定容纳 60+ 张。
 */
internal object ThumbnailCache {
    private data class Key(val path: String, val bytes: Long, val modified: Long)

    private val lock = Any()
    private val cache = LinkedHashMap<Key, ImageBitmap>(64, 0.75f, true)
    private val byPath = HashMap<String, Key>(64)
    private val inFlight = HashMap<Key, CompletableFuture<ImageBitmap?>>()
    private val pathGenerations = HashMap<String, Long>()
    private var globalGeneration = 0L
    private var bytes = 0L

    private const val MAX_BYTES = 32L * 1024 * 1024
    private const val MAX_ENTRIES = 96
    private const val MAX_THUMB_WIDTH = 480

    /** 仅查内存缓存立即返回（无磁盘 I/O、不阻塞）。 */
    fun peek(path: String): ImageBitmap? {
        if (path.isBlank()) return null
        val normalized = normalizePath(path)
        synchronized(lock) {
            val key = byPath[path] ?: byPath[normalized] ?: return null
            return cache[key]
        }
    }

    /** 主动失效指定路径的缓存项并推进路径代次，防止进行中的锁外旧解码脏回写。 */
    fun invalidate(path: String) {
        if (path.isBlank()) return
        val normalized = normalizePath(path)
        synchronized(lock) {
            bumpPathGenerationLocked(path)
            removeByPathLocked(path)
            removeInFlightByPathLocked(path)
            if (normalized != path) {
                bumpPathGenerationLocked(normalized)
                removeByPathLocked(normalized)
                removeInFlightByPathLocked(normalized)
            }
        }
    }

    /** 清空内存缓存并推进全局代次，防止进行中的锁外旧解码脏回写。 */
    fun clear() {
        synchronized(lock) {
            globalGeneration++
            pathGenerations.clear()
            cache.clear()
            byPath.clear()
            inFlight.clear()
            bytes = 0L
        }
    }

    fun load(file: File): ImageBitmap? {
        val path = file.absolutePath
        if (!file.isFile) {
            synchronized(lock) {
                bumpPathGenerationLocked(path)
                removeByPathLocked(path)
                removeInFlightByPathLocked(path)
            }
            return null
        }
        val length = file.length()
        if (length !in 1..(16L shl 20)) {
            synchronized(lock) {
                bumpPathGenerationLocked(path)
                removeByPathLocked(path)
                removeInFlightByPathLocked(path)
            }
            return null
        }
        val key = Key(path, length, file.lastModified())

        var owner = false
        var capturedGlobalGen = 0L
        var capturedPathGen = 0L
        val future: CompletableFuture<ImageBitmap?>
        synchronized(lock) {
            cache[key]?.let { return it }
            val existing = inFlight[key]
            if (existing != null) {
                future = existing
            } else {
                future = CompletableFuture()
                inFlight[key] = future
                capturedGlobalGen = globalGeneration
                capturedPathGen = pathGenerations[path] ?: 0L
                owner = true
            }
        }

        if (!owner) {
            return runCatching { future.get() }.getOrNull()
        }

        var decoded: ImageBitmap? = null
        try {
            decoded = decodeDownsampled(file)
            if (decoded != null) {
                putLocked(key, decoded, capturedGlobalGen, capturedPathGen)
            }
        } finally {
            synchronized(lock) {
                if (inFlight[key] === future) {
                    inFlight.remove(key)
                }
            }
            future.complete(decoded)
        }
        return decoded
    }

    private fun decodeDownsampled(file: File): ImageBitmap? = runCatching {
        val encoded = file.readBytes()
        if (encoded.isEmpty()) return@runCatching null
        val raw = SkiaImage.makeFromEncoded(encoded)
        try {
            val srcW = raw.width
            val srcH = raw.height
            if (srcW <= 0 || srcH <= 0) return@runCatching null
            if (srcW <= MAX_THUMB_WIDTH) {
                return@runCatching raw.toComposeImageBitmap()
            }
            val scale = MAX_THUMB_WIDTH.toFloat() / srcW.toFloat()
            val dstW = MAX_THUMB_WIDTH
            val dstH = (srcH * scale).roundToInt().coerceAtLeast(1)
            Surface.makeRasterN32Premul(dstW, dstH).use { surface ->
                surface.canvas.drawImageRect(
                    raw,
                    Rect.makeWH(srcW.toFloat(), srcH.toFloat()),
                    Rect.makeWH(dstW.toFloat(), dstH.toFloat()),
                    SamplingMode.MITCHELL,
                    null,
                    true,
                )
                surface.makeImageSnapshot().use { resized ->
                    resized.toComposeImageBitmap()
                }
            }
        } finally {
            raw.close()
        }
    }.getOrNull()

    private fun putLocked(
        key: Key,
        bitmap: ImageBitmap,
        capturedGlobalGen: Long,
        capturedPathGen: Long,
    ) {
        val cost = bitmap.width.toLong() * bitmap.height * 4L
        if (cost > MAX_BYTES) return
        synchronized(lock) {
            // 若锁外解码期间触发了 invalidate(path) 或 clear()，放弃写回防止脏图回灌。
            if (globalGeneration != capturedGlobalGen || (pathGenerations[key.path] ?: 0L) != capturedPathGen) {
                return
            }
            removeByPathLocked(key.path)
            cache[key] = bitmap
            byPath[key.path] = key
            bytes += cost
            while (bytes > MAX_BYTES || cache.size > MAX_ENTRIES) {
                val oldest = cache.entries.iterator()
                if (!oldest.hasNext()) break
                val entry = oldest.next()
                bytes -= entry.value.width.toLong() * entry.value.height * 4L
                if (byPath[entry.key.path] == entry.key) {
                    byPath.remove(entry.key.path)
                }
                oldest.remove()
            }
            // Do not explicitly close evicted images: visible Compose nodes may still hold them.
        }
    }

    private fun bumpPathGenerationLocked(path: String) {
        pathGenerations[path] = (pathGenerations[path] ?: 0L) + 1L
    }

    private fun removeInFlightByPathLocked(path: String) {
        val iter = inFlight.entries.iterator()
        while (iter.hasNext()) {
            if (iter.next().key.path == path) {
                iter.remove()
            }
        }
    }

    private fun removeByPathLocked(path: String) {
        val existingKey = byPath.remove(path)
        if (existingKey != null) {
            cache.remove(existingKey)?.let { evicted ->
                bytes -= evicted.width.toLong() * evicted.height * 4L
            }
            return
        }
        val iter = cache.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.key.path == path) {
                bytes -= entry.value.width.toLong() * entry.value.height * 4L
                iter.remove()
            }
        }
    }

    private fun normalizePath(path: String): String =
        runCatching { File(path).absolutePath }.getOrDefault(path)
}
