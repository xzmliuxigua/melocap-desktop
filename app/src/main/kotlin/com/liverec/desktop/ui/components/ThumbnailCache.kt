package com.liverec.desktop.ui.components

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Image
import java.io.File

/** Bounded decoded thumbnail cache. Call from an IO dispatcher, never the composition thread. */
internal object ThumbnailCache {
    private data class Key(val path: String, val bytes: Long, val modified: Long)
    private val cache = LinkedHashMap<Key, ImageBitmap>(32, 0.75f, true)
    private var bytes = 0L
    private const val MAX_BYTES = 32L * 1024 * 1024
    private const val MAX_ENTRIES = 64

    @Synchronized
    fun load(file: File): ImageBitmap? {
        if (!file.isFile || file.length() !in 1..(16L shl 20)) return null
        val key = Key(file.absolutePath, file.length(), file.lastModified())
        cache[key]?.let { return it }
        val bitmap = runCatching { Image.makeFromEncoded(file.readBytes()).toComposeImageBitmap() }.getOrNull() ?: return null
        val cost = bitmap.width.toLong() * bitmap.height * 4
        if (cost > MAX_BYTES) return bitmap
        val iter = cache.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.key.path == key.path) {
                bytes -= entry.value.width.toLong() * entry.value.height * 4
                iter.remove()
            }
        }
        cache[key] = bitmap
        bytes += cost
        while (bytes > MAX_BYTES || cache.size > MAX_ENTRIES) {
            val oldest = cache.entries.iterator()
            val entry = oldest.next()
            bytes -= entry.value.width.toLong() * entry.value.height * 4
            oldest.remove()
        }
        // Do not explicitly close evicted images: visible Compose nodes may still hold them.
        return bitmap
    }
}
