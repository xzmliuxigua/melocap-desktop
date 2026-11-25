package com.liverec.desktop.data

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.jetbrains.skia.Image as SkiaImage
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * 主播头像本地持久化与内存缓存。
 */
object AvatarCache {

    private const val TAG = "AvatarCache"
    private const val TTL_MILLIS = 7 * 24 * 60 * 60 * 1000L // 7 天本地缓存

    private val memCache = ConcurrentHashMap<String, ImageBitmap>()

    private val cacheDir: File by lazy {
        val liverecDir = File(System.getProperty("user.home") ?: ".", ".liverec")
        val dir = File(liverecDir, "avatars")
        dir.mkdirs()
        dir
    }

    fun cachedSync(sessionKey: String): ImageBitmap? = memCache[sessionKey]

    suspend fun getOrFetch(sessionKey: String, url: String?): ImageBitmap? = withContext(Dispatchers.IO) {
        memCache[sessionKey]?.let { return@withContext it }

        val hash = md5(sessionKey)
        val file = File(cacheDir, "$hash.jpg")

        // 1. 本地缓存命中
        if (file.exists() && file.length() > 0L) {
            val isFresh = System.currentTimeMillis() - file.lastModified() < TTL_MILLIS
            if (isFresh) {
                val bitmap = decodeBitmap(file)
                if (bitmap != null) {
                    memCache[sessionKey] = bitmap
                    return@withContext bitmap
                }
            }
        }

        // 2. 离线状态：即使缓存已超 TTL，也直接复用本地已落盘头像，避免网络依赖
        if (url.isNullOrBlank()) {
            if (file.exists() && file.length() > 0L) {
                val stale = decodeBitmap(file)
                if (stale != null) {
                    memCache[sessionKey] = stale
                    return@withContext stale
                }
            }
            return@withContext null
        }

        try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", Http.DESKTOP_UA)
                .build()

            Http.client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val bytes = resp.body?.bytes()
                    if (bytes != null && bytes.isNotEmpty()) {
                        file.writeBytes(bytes)
                        val bitmap = decodeBytes(bytes)
                        if (bitmap != null) {
                            memCache[sessionKey] = bitmap
                            return@withContext bitmap
                        }
                    }
                }
            }
        } catch (e: Exception) {
            AppLog.w(TAG, "下载主播头像失败 [$sessionKey]：${e.message}")
        }

        // 降级使用过期缓存
        if (file.exists() && file.length() > 0L) {
            val stale = decodeBitmap(file)
            if (stale != null) {
                memCache[sessionKey] = stale
                return@withContext stale
            }
        }

        null
    }

    private fun decodeBitmap(file: File): ImageBitmap? = runCatching {
        decodeBytes(file.readBytes())
    }.getOrNull()

    private fun decodeBytes(bytes: ByteArray): ImageBitmap? = runCatching {
        SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap()
    }.getOrNull()

    private fun md5(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        val digest = md.digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
