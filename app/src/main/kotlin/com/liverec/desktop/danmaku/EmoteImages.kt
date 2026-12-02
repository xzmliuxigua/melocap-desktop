package com.liverec.desktop.danmaku

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.core.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import org.jetbrains.skia.Image as SkiaImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 离屏硬压制持有的 Skia 表情图片集合。
 * 与 UI 层的 `ImageBitmap` 内存缓存彻底隔离，压制结束调用 [close] 确定性回收原生句柄。
 */
internal class LoadedSkiaEmotes(
    val images: Map<String, SkiaImage>,
) : AutoCloseable {
    val aspects: Map<String, Float> by lazy { EmoteImages.aspectsOfSkia(images) }

    override fun close() {
        images.values.forEach { img -> runCatching { img.close() } }
    }
}

/**
 * 表情图的获取与缓存。
 *
 * ## 与旧版的关键升级
 * 1. **Skia 解码替代 Java AWT ImageIO**：内置支持 PNG / JPEG / GIF / **WebP**，避免 WebP 表情静默降级为文字。
 * 2. **渐进式加载 [preloadProgressive]**：先毫秒级吐出内存与本地磁盘已缓存的全部表情，再并发补齐缺失项并节流增量回调，
 *    不再因为个别超时 URL 阻塞整场表情几分钟。
 * 3. **独立短超时 + IPv4 优先客户端（[Http.emoteClient]）**：支持协程取消，不影响主直播流。
 * 4. **先查缓存再控网络量**：不再在检查本地缓存前截断 256 张，长录播也能正常出图。
 */
internal object EmoteImages {

    const val DIR_NAME = "emote_cache"
    const val MAX_CONCURRENCY = 8
    const val MEMORY_MAX = 512
    const val MAX_SESSION_EMOTES = 1024
    const val PROGRESSIVE_EMIT_INTERVAL_MS = 250L
    const val DEFAULT_BURN_BUDGET_MILLIS = 30_000L
    const val MAX_EMOTE_BYTES = 8 * 1024 * 1024
    const val MAX_EMOTE_DIMENSION = 2048
    const val MAX_EMOTE_PIXELS = 2048L * 2048L
    const val MAX_SKIA_PRELOAD_BYTES = 128L * 1024 * 1024

    fun defaultCacheDir(): File =
        File(System.getProperty("user.home") ?: ".", ".liverec/$DIR_NAME")

    fun urlsOf(items: List<DanmakuItem>): List<String> {
        val seen = LinkedHashSet<String>()
        items.forEach { item ->
            item.emotes.values.forEach { spec ->
                val url = spec.url.trim()
                if (url.isNotEmpty()) seen += url
            }
        }
        return seen.toList()
    }

    fun aspectRatio(width: Int, height: Int): Float {
        if (width <= 0 || height <= 0) return 1f
        val ratio = width.toFloat() / height.toFloat()
        return if (ratio.isFinite() && ratio > 0f) ratio else 1f
    }

    fun aspectsOfBitmaps(images: Map<String, ImageBitmap>): Map<String, Float> =
        images.mapValues { aspectRatio(it.value.width, it.value.height) }

    fun aspectsOfSkia(images: Map<String, SkiaImage>): Map<String, Float> =
        images.mapValues { aspectRatio(it.value.width, it.value.height) }

    /**
     * 供 UI（内嵌播放器 / 弹幕时光机）使用的渐进式预载：
     * ① 先瞬间返回内存与磁盘缓存命中结果，立刻让已缓存表情显示；
     * ② 再并发拉取缺失项，按 [emitIntervalMillis] 节流增量推送，结束时再推送一次终态。
     */
    suspend fun preloadProgressive(
        items: List<DanmakuItem>,
        dir: File = defaultCacheDir(),
        emitIntervalMillis: Long = PROGRESSIVE_EMIT_INTERVAL_MS,
        onUpdate: suspend (Map<String, ImageBitmap>) -> Unit,
    ): Map<String, ImageBitmap> {
        val allUrls = urlsOf(items)
        if (allUrls.isEmpty()) {
            AppLog.i(TAG, "这批弹幕里没有表情，不用取图")
            onUpdate(emptyMap())
            return emptyMap()
        }
        val urls = allUrls
        val out = LinkedHashMap<String, ImageBitmap>(urls.size)
        val afterMemory = ArrayList<String>(urls.size)
        synchronized(memory) {
            urls.forEach { url ->
                val hit = memory.get(url)
                if (hit != null) out[url] = hit else afterMemory += url
            }
        }
        val memoryHits = out.size

        // 先扫本地磁盘缓存（不截断，已落盘的图全部立即可用），不走任何网络，毫秒级立刻让已缓存表情上屏
        val diskHits = if (afterMemory.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                loadFromDiskOnly(afterMemory, dir, decode = ::decodeComposeBitmap)
            }
        } else {
            emptyMap()
        }
        if (diskHits.isNotEmpty()) {
            synchronized(memory) {
                diskHits.forEach { (url, img) -> memory.put(url, img) }
            }
            out.putAll(diskHits)
        }
        if (out.isNotEmpty()) {
            onUpdate(out.toMap())
        }

        val allMissing = afterMemory.filterNot { it in diskHits }
        val missing = if (allMissing.size > MAX_SESSION_EMOTES) {
            AppLog.w(TAG, "本场待下载表情数 ${allMissing.size} 超过上限 $MAX_SESSION_EMOTES，只下载前 $MAX_SESSION_EMOTES 张")
            allMissing.take(MAX_SESSION_EMOTES)
        } else {
            allMissing
        }
        if (missing.isNotEmpty()) {
            val fetched = loadProgressive(
                urls = missing,
                dir = dir,
                fetch = ::httpGet,
                decode = ::decodeComposeBitmap,
                emitIntervalMillis = emitIntervalMillis,
                initial = out,
                onProgress = { snapshot ->
                    synchronized(memory) {
                        snapshot.forEach { (url, img) ->
                            if (url !in out) memory.put(url, img)
                        }
                    }
                    onUpdate(snapshot)
                },
            )
            synchronized(memory) {
                fetched.forEach { (url, img) -> memory.put(url, img) }
            }
            out.putAll(fetched)
        }

        val finalSnapshot = out.toMap()
        onUpdate(finalSnapshot)

        val sample = urls.firstNotNullOfOrNull { finalSnapshot[it] }
            ?.let { "${it.width}x${it.height}" }
            ?: "无"
        AppLog.i(
            TAG,
            "表情预载：需要 ${urls.size} 张，内存命中 $memoryHits，磁盘命中 ${diskHits.size}，" +
                "网络补齐 ${finalSnapshot.size - memoryHits - diskHits.size}，没拿到 ${urls.size - finalSnapshot.size}，首张 $sample",
        )
        return finalSnapshot
    }

    /** 一次性等待全部加载完成（用于非流式调用方与测试）。 */
    suspend fun preload(
        items: List<DanmakuItem>,
        dir: File = defaultCacheDir(),
    ): Map<String, ImageBitmap> = preloadProgressive(items, dir) {}

    /**
     * 供离屏硬压制（`DanmakuOverlayRenderer`）使用的同步预载。
     * 返回独立的 [LoadedSkiaEmotes]，由调用方用 `.use { ... }` 确定性释放原生 Skia 资源；
     * 带总预算上限 [budgetMillis]，即使图床整体不可达也能在超时后用已拿到的图继续压制，不卡死导出队列。
     */
    suspend fun preloadSkia(
        items: List<DanmakuItem>,
        dir: File = defaultCacheDir(),
        budgetMillis: Long = DEFAULT_BURN_BUDGET_MILLIS,
    ): LoadedSkiaEmotes {
        val allUrls = urlsOf(items)
        if (allUrls.isEmpty()) {
            AppLog.i(TAG, "压制弹幕里没有表情，不用取图")
            return LoadedSkiaEmotes(emptyMap())
        }
        val urls = allUrls
        val budget = budgetMillis.coerceAtLeast(1_000L)
        val deadlineMs = System.currentTimeMillis() + budget
        val out = LinkedHashMap<String, SkiaImage>(urls.size)
        val skiaBytesUsed = AtomicLong(0L)
        val collected = java.util.concurrent.ConcurrentHashMap<String, SkiaImage>()

        try {
            val diskHits = withContext(Dispatchers.IO) {
                loadFromDiskOnly(
                    urls = urls,
                    dir = dir,
                    deadlineMs = deadlineMs,
                    isCanceled = { !coroutineContext.isActive },
                    canRetain = { img -> tryReserveSkiaBytes(skiaBytesUsed, img) },
                    decode = ::decodeSkiaImage,
                )
            }
            out.putAll(diskHits)

            val allMissing = urls.filterNot { it in diskHits }
            val missing = if (allMissing.size > MAX_SESSION_EMOTES) {
                AppLog.w(TAG, "压制待下载表情数 ${allMissing.size} 超过上限 $MAX_SESSION_EMOTES，只下载前 $MAX_SESSION_EMOTES 张")
                allMissing.take(MAX_SESSION_EMOTES)
            } else {
                allMissing
            }
            val remainingMs = deadlineMs - System.currentTimeMillis()
            if (missing.isNotEmpty() && remainingMs > 50L) {
                val completedInBudget = withTimeoutOrNull(remainingMs) {
                    loadProgressive(
                        urls = missing,
                        dir = dir,
                        fetch = ::httpGet,
                        decode = ::decodeSkiaImage,
                        emitIntervalMillis = Long.MAX_VALUE,
                        initial = emptyMap(),
                        onItemLoaded = { url, img ->
                            if (tryReserveSkiaBytes(skiaBytesUsed, img)) {
                                collected[url] = img
                            } else {
                                runCatching { img.close() }
                            }
                        },
                        onProgress = {},
                    )
                } != null
                out.putAll(collected)
                collected.clear()
                if (!completedInBudget) {
                    AppLog.w(
                        TAG,
                        "压制表情预载达到 ${budget / 1000}s 预算，已拿到 ${out.size}/${urls.size} 张，其余自动降级为文字",
                    )
                }
            } else if (missing.isNotEmpty()) {
                AppLog.w(TAG, "压制表情磁盘扫描后剩余预算不足，已拿到 ${out.size}/${urls.size} 张，其余自动降级为文字")
            }

            currentCoroutineContext().ensureActive()

            val sample = urls.firstNotNullOfOrNull { out[it] }
                ?.let { "${it.width}x${it.height}" }
                ?: "无"
            AppLog.i(
                TAG,
                "表情预载（压制）：需要 ${urls.size} 张，磁盘命中 ${diskHits.size}，" +
                    "没拿到 ${urls.size - out.size}，首张 $sample",
            )
            return LoadedSkiaEmotes(out)
        } catch (t: Throwable) {
            out.values.forEach { runCatching { it.close() } }
            collected.values.forEach { runCatching { it.close() } }
            throw t
        }
    }

    private fun tryReserveSkiaBytes(counter: AtomicLong, img: SkiaImage): Boolean {
        val bytes = img.width.toLong() * img.height.toLong() * 4L
        while (true) {
            val prev = counter.get()
            if (prev + bytes > MAX_SKIA_PRELOAD_BYTES) return false
            if (counter.compareAndSet(prev, prev + bytes)) return true
        }
    }

    internal fun <T : Any> loadFromDiskOnly(
        urls: Collection<String>,
        dir: File,
        deadlineMs: Long = Long.MAX_VALUE,
        isCanceled: () -> Boolean = { Thread.currentThread().isInterrupted },
        canRetain: (T) -> Boolean = { true },
        decode: (ByteArray) -> T?,
    ): Map<String, T> {
        val wanted = urls.distinct()
        if (wanted.isEmpty() || !dir.isDirectory) return emptyMap()
        val out = LinkedHashMap<String, T>(wanted.size)
        try {
            for (url in wanted) {
                if (isCanceled() || System.currentTimeMillis() >= deadlineMs) break
                val file = File(dir, cacheName(url))
                if (!file.isFile) continue
                if (file.length() > MAX_EMOTE_BYTES) continue
                val cached = runCatching { decode(file.readBytes()) }.getOrNull()
                if (cached != null) {
                    if (canRetain(cached)) {
                        out[url] = cached
                    } else {
                        if (cached is AutoCloseable) runCatching { cached.close() }
                        break
                    }
                } else {
                    AppLog.w(TAG, "表情磁盘缓存解码失败，已删除以便重下：${file.name}")
                    runCatching { file.delete() }
                        .onFailure { AppLog.w(TAG, "坏表情缓存删不掉：${file.name}", it) }
                }
            }
            return out
        } catch (t: Throwable) {
            out.values.forEach { if (it is AutoCloseable) runCatching { it.close() } }
            throw t
        }
    }

    internal suspend fun <T : Any> load(
        urls: Collection<String>,
        dir: File,
        fetch: suspend (String) -> ByteArray?,
        decode: (ByteArray) -> T?,
    ): Map<String, T> = loadProgressive(
        urls = urls,
        dir = dir,
        fetch = fetch,
        decode = decode,
        emitIntervalMillis = Long.MAX_VALUE,
        initial = emptyMap(),
        onProgress = {},
    )

    internal suspend fun <T : Any> loadProgressive(
        urls: Collection<String>,
        dir: File,
        fetch: suspend (String) -> ByteArray?,
        decode: (ByteArray) -> T?,
        emitIntervalMillis: Long = PROGRESSIVE_EMIT_INTERVAL_MS,
        initial: Map<String, T> = emptyMap(),
        onItemLoaded: ((String, T) -> Unit)? = null,
        onProgress: suspend (Map<String, T>) -> Unit,
    ): Map<String, T> {
        val wanted = urls.distinct()
        if (wanted.isEmpty()) return emptyMap()
        runCatching { dir.mkdirs() }
            .onFailure { AppLog.w(TAG, "表情缓存目录建不出来：${it.message}", it) }

        val gate = Semaphore(MAX_CONCURRENCY)
        val lock = Any()
        val emitMutex = Mutex()
        val accumulated = LinkedHashMap<String, T>(initial.size + wanted.size).apply { putAll(initial) }
        val loadedOnly = LinkedHashMap<String, T>(wanted.size)
        var lastEmitAt = System.currentTimeMillis()

        coroutineScope {
            wanted.map { url ->
                async(Dispatchers.IO) {
                    val img = gate.withPermit { one(url, dir, fetch, decode) }
                    if (img != null) {
                        onItemLoaded?.invoke(url, img)
                        val shouldEmit = synchronized(lock) {
                            accumulated[url] = img
                            loadedOnly[url] = img
                            val now = System.currentTimeMillis()
                            if (emitIntervalMillis < Long.MAX_VALUE && now - lastEmitAt >= emitIntervalMillis) {
                                lastEmitAt = now
                                true
                            } else {
                                false
                            }
                        }
                        if (shouldEmit) {
                            emitMutex.withLock {
                                val latest = synchronized(lock) { accumulated.toMap() }
                                onProgress(latest)
                            }
                        }
                    }
                }
            }.awaitAll()
        }
        return synchronized(lock) { loadedOnly.toMap() }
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
            AppLog.w(TAG, "表情缓存损坏，已删除重下：${file.name}")
            runCatching { file.delete() }
                .onFailure { AppLog.w(TAG, "坏表情缓存删不掉：${file.name}", it) }
        }

        val normalized = normalizeUrl(url)
        if (normalized.isEmpty()) return null

        val bytes = try {
            fetch(normalized)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "表情下载失败：$normalized（${e.message}）")
            return null
        } ?: return null
        if (bytes.isEmpty()) return null

        val image = runCatching { decode(bytes) }.getOrNull()
        if (image == null) {
            AppLog.w(TAG, "表情解码失败（${bytes.size} 字节）：$normalized")
            return null
        }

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

    internal fun normalizeUrl(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return ""
        return when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            else -> ""
        }
    }

    internal fun cacheName(url: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(url.toByteArray(Charsets.UTF_8))
        return buildString(32 + 4) {
            digest.take(16).forEach { b -> append(HEX[(b.toInt() ushr 4) and 0xF]); append(HEX[b.toInt() and 0xF]) }
            append(".png")
        }
    }

    private suspend fun httpGet(url: String): ByteArray? {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", Http.DESKTOP_UA)
        if (isBilibiliHost(url)) {
            builder.header("Referer", "https://live.bilibili.com/")
        }
        val call = Http.emoteClient.newCall(builder.build())
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (call.isCanceled()) {
                        cont.cancel()
                    } else if (cont.isActive) {
                        cont.resumeWithException(e)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use { res ->
                            if (!res.isSuccessful) {
                                AppLog.w(TAG, "表情返回 ${res.code}：$url")
                                if (cont.isActive) cont.resume(null)
                                return
                            }
                            val body = res.body
                            if (body == null) {
                                if (cont.isActive) cont.resume(null)
                                return
                            }
                            val declaredLen = body.contentLength()
                            if (declaredLen > MAX_EMOTE_BYTES) {
                                AppLog.w(TAG, "表情体积超限（$declaredLen 字节）：$url")
                                if (cont.isActive) cont.resume(null)
                                return
                            }
                            val bytes = readBoundedBytes(body.byteStream(), MAX_EMOTE_BYTES)
                            if (bytes == null) {
                                AppLog.w(TAG, "表情流读取超限（>${MAX_EMOTE_BYTES} 字节）：$url")
                            }
                            if (cont.isActive) cont.resume(bytes)
                        }
                    } catch (t: Throwable) {
                        if (call.isCanceled()) {
                            cont.cancel()
                        } else if (cont.isActive) {
                            cont.resumeWithException(t)
                        }
                    }
                }
            })
        }
    }

    private fun readBoundedBytes(input: java.io.InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun isValidImageDimensions(width: Int, height: Int): Boolean =
        width in 1..MAX_EMOTE_DIMENSION &&
            height in 1..MAX_EMOTE_DIMENSION &&
            width.toLong() * height.toLong() <= MAX_EMOTE_PIXELS

    internal fun decodeSkiaImage(bytes: ByteArray): SkiaImage? =
        runCatching {
            val img = SkiaImage.makeFromEncoded(bytes)
            if (isValidImageDimensions(img.width, img.height)) {
                img
            } else {
                img.close()
                null
            }
        }.getOrNull()

    internal fun decodeComposeBitmap(bytes: ByteArray): ImageBitmap? =
        runCatching {
            SkiaImage.makeFromEncoded(bytes).use { img ->
                if (!isValidImageDimensions(img.width, img.height)) return@runCatching null
                img.toComposeImageBitmap()
            }
        }.getOrNull()

    private val memory = Lru<String, ImageBitmap>(MEMORY_MAX)

    internal class Lru<K : Any, V : Any>(private val maxSize: Int) {
        private val map = LinkedHashMap<K, V>(32, 0.75f, true)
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
