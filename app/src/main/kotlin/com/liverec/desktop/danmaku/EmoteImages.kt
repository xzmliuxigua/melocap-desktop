package com.liverec.desktop.danmaku

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.core.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import javax.imageio.ImageIO

/**
 * 表情图的获取与缓存。
 *
 * 桌面版使用 Java AWT 的 [BufferedImage] 与 [ImageIO] 解码。
 */
internal object EmoteImages {

    const val DIR_NAME = "emote_cache"
    const val MAX_CONCURRENCY = 4
    const val MEMORY_MAX = 64
    const val MAX_SESSION_EMOTES = 256

    fun defaultCacheDir(): File =
        File(System.getProperty("user.home"), ".liverec/$DIR_NAME")

    fun urlsOf(items: List<DanmakuItem>): List<String> {
        val seen = LinkedHashSet<String>()
        items.forEach { item -> item.emotes.values.forEach { seen += it.url } }
        return seen.toList()
    }

    fun aspectRatio(width: Int, height: Int): Float {
        if (width <= 0 || height <= 0) return 1f
        val ratio = width.toFloat() / height.toFloat()
        return if (ratio.isFinite() && ratio > 0f) ratio else 1f
    }

    fun aspects(images: Map<String, BufferedImage>): Map<String, Float> =
        images.mapValues { aspectRatio(it.value.width, it.value.height) }

    suspend fun preload(items: List<DanmakuItem>, dir: File = defaultCacheDir()): Map<String, BufferedImage> {
        val allUrls = urlsOf(items)
        if (allUrls.isEmpty()) {
            AppLog.i(TAG, "这批弹幕里没有表情，不用取图")
            return emptyMap()
        }
        val urls = if (allUrls.size > MAX_SESSION_EMOTES) {
            AppLog.w(TAG, "本场表情数 ${allUrls.size} 超过上限 $MAX_SESSION_EMOTES，只预载前 $MAX_SESSION_EMOTES 张")
            allUrls.take(MAX_SESSION_EMOTES)
        } else {
            allUrls
        }

        val out = HashMap<String, BufferedImage>(urls.size)
        val missing = ArrayList<String>(urls.size)
        synchronized(memory) {
            urls.forEach { url ->
                val hit = memory.get(url)
                if (hit != null) out[url] = hit else missing += url
            }
        }

        if (missing.isNotEmpty()) {
            val loaded = load(missing, dir, ::httpGet, ::decodeImage)
            if (loaded.isNotEmpty()) {
                synchronized(memory) { loaded.forEach { (url, img) -> memory.put(url, img) } }
                out.putAll(loaded)
            }
        }

        val sample = urls.firstNotNullOfOrNull { out[it] }
            ?.let { "${it.width}x${it.height}" }
            ?: "无"
        AppLog.i(
            TAG,
            "表情预载：需要 ${urls.size} 张，内存命中 ${urls.size - missing.size}，" +
                "没拿到 ${urls.size - out.size}，首张 $sample",
        )
        return out
    }

    internal suspend fun <T : Any> load(
        urls: Collection<String>,
        dir: File,
        fetch: suspend (String) -> ByteArray?,
        decode: (ByteArray) -> T?,
    ): Map<String, T> {
        val wanted = urls.distinct()
        if (wanted.isEmpty()) return emptyMap()
        runCatching { dir.mkdirs() }
            .onFailure { AppLog.w(TAG, "表情缓存目录建不出来：${it.message}", it) }

        val gate = Semaphore(MAX_CONCURRENCY)
        return coroutineScope {
            wanted
                .map { url -> async(Dispatchers.IO) { gate.withPermit { url to one(url, dir, fetch, decode) } } }
                .awaitAll()
                .mapNotNull { (url, image) -> image?.let { url to it } }
                .toMap()
        }
    }

    private suspend fun <T : Any> one(
        url: String,
        dir: File,
        fetch: suspend (String) -> ByteArray?,
        decode: (ByteArray) -> T?,
    ): T? {
        val file = File(dir, cacheName(url))

        if (file.isFile) {
            val cached = runCatching { decode(file.readBytes()) }.getOrNull()
            if (cached != null) return cached
            runCatching { file.delete() }
                .onFailure { AppLog.w(TAG, "坏表情缓存删不掉：${file.name}", it) }
        }

        val bytes = runCatching { fetch(url) }.getOrElse {
            AppLog.w(TAG, "表情下载失败：$url（${it.message}）")
            return null
        } ?: return null
        if (bytes.isEmpty()) return null

        val image = runCatching { decode(bytes) }.getOrNull() ?: return null

        val tmp = runCatching { File.createTempFile(cacheName(url) + ".", ".tmp", dir) }.getOrNull()
        if (tmp != null) {
            try {
                tmp.writeBytes(bytes)
                AtomicFiles.promoteTemp(tmp, file, replaceExisting = true)
            } catch (e: Exception) {
                AppLog.w(TAG, "表情缓存写不进去：${e.message}", e)
            } finally {
                runCatching { if (tmp.exists()) tmp.delete() }
            }
        }

        return image
    }

    private fun cacheName(url: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(url.toByteArray(Charsets.UTF_8))
        return buildString(32 + 4) {
            digest.take(16).forEach { b -> append(HEX[(b.toInt() ushr 4) and 0xF]); append(HEX[b.toInt() and 0xF]) }
            append(".png")
        }
    }

    private suspend fun httpGet(url: String): ByteArray? = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", Http.DESKTOP_UA)
        if (isBilibiliHost(url)) {
            builder.header("Referer", "https://live.bilibili.com/")
        }
        val request = builder.build()
        Http.client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                AppLog.w(TAG, "表情返回 ${response.code}：$url")
                null
            } else {
                response.body?.bytes()
            }
        }
    }

    private fun decodeImage(bytes: ByteArray): BufferedImage? =
        try {
            ImageIO.read(ByteArrayInputStream(bytes))
        } catch (e: Exception) {
            null
        }

    private val memory = Lru<String, BufferedImage>(MEMORY_MAX)

    internal class Lru<K : Any, V : Any>(private val maxSize: Int) {
        private val map = LinkedHashMap<K, V>(16, 0.75f, true)
        val size: Int get() = map.size
        fun get(key: K): V? = map[key]
        fun put(key: K, value: V) {
            map[key] = value
            while (map.size > maxSize) {
                val oldest = map.keys.firstOrNull() ?: break
                map.remove(oldest)
            }
        }
    }

    private fun isBilibiliHost(url: String): Boolean {
        val lower = url.lowercase()
        return "bilibili.com" in lower || "hdslb.com" in lower || "biliimg.com" in lower
    }

    private const val TAG = "EmoteImages"
    private val HEX = "0123456789abcdef".toCharArray()
}
