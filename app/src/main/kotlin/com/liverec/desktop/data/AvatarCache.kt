package com.liverec.desktop.data

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.core.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * 主播头像本地持久化与内存缓存。
 *
 * 采用「先出本地缓存、后台静默刷新（Stale-While-Revalidate）」策略：
 * - 启动时直接命中内存或毫秒级读盘显示，不再因文件超过 7 天 TTL 而被慢网同步卡住首屏；
 * - 过期缓存通过后台单飞（in-flight 去重）队列按短超时静默更新，失败进入冷却期避免风暴重试；
 * - 超大图在首次解码或下载时按比例压缩至 ≤ 256px 并原子回写磁盘，显著降低冷启解码开销。
 */
object AvatarCache {

    private const val TAG = "AvatarCache"
    internal const val TTL_MILLIS = 7 * 24 * 60 * 60 * 1000L // 7 天软有效期
    internal const val FAILED_RETRY_COOLDOWN_MILLIS = 15 * 60 * 1000L // 15 分钟失败退避
    internal const val MAX_AVATAR_PX = 256
    internal const val MAX_MEM_ENTRIES = 128

    private val memCacheLock = Any()
    private val memCache = object : LinkedHashMap<String, ImageBitmap>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean =
            size > MAX_MEM_ENTRIES
    }
    private val inFlight = ConcurrentHashMap<String, Deferred<ImageBitmap?>>()
    private val failedUntilMillis = ConcurrentHashMap<String, Long>()
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _revisions = MutableStateFlow<Map<String, Int>>(emptyMap())
    val revisions: StateFlow<Map<String, Int>> = _revisions.asStateFlow()

    @Volatile
    internal var cacheDirOverride: File? = null

    @Volatile
    internal var clockMillis: () -> Long = System::currentTimeMillis

    @Volatile
    internal var networkFetcher: (String) -> ByteArray? = ::downloadBytes

    private val defaultCacheDir: File by lazy {
        val liverecDir = File(System.getProperty("user.home") ?: ".", ".liverec")
        File(liverecDir, "avatars").apply { mkdirs() }
    }

    private val avatarClient by lazy {
        Http.client.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    private data class DecodedAvatar(
        val bitmap: ImageBitmap,
        val compactBytes: ByteArray?,
        val wasResized: Boolean,
    )

    private fun cacheDir(): File = cacheDirOverride?.apply { mkdirs() } ?: defaultCacheDir

    private fun cacheFile(sessionKey: String): File = File(cacheDir(), "${md5(sessionKey)}.jpg")

    fun cachedSync(sessionKey: String): ImageBitmap? = synchronized(memCacheLock) { memCache[sessionKey] }

    private fun putMemIfAbsent(sessionKey: String, bitmap: ImageBitmap): ImageBitmap = synchronized(memCacheLock) {
        memCache[sessionKey] ?: bitmap.also { memCache[sessionKey] = it }
    }

    private fun putMem(sessionKey: String, bitmap: ImageBitmap) = synchronized(memCacheLock) {
        memCache[sessionKey] = bitmap
    }

    private fun containsMemKey(sessionKey: String): Boolean = synchronized(memCacheLock) {
        memCache.containsKey(sessionKey)
    }

    fun revisionOf(sessionKey: String): Int = _revisions.value[sessionKey] ?: 0

    /**
     * 优先命中内存缓存，否则仅从本地磁盘读取并解码（无论缓存是否超 TTL，绝不触发网络阻塞）。
     */
    suspend fun loadCachedOrDisk(sessionKey: String): ImageBitmap? {
        if (sessionKey.isBlank()) return null
        cachedSync(sessionKey)?.let { return it }
        return withContext(Dispatchers.IO) {
            cachedSync(sessionKey)?.let { return@withContext it }
            val file = cacheFile(sessionKey)
            if (!file.isFile || file.length() <= 0L) return@withContext null

            val originalMtime = file.lastModified()
            val bytes = runCatching { file.readBytes() }.getOrNull() ?: return@withContext null
            val decoded = decodeAndResize(bytes) ?: return@withContext null
            if (decoded.wasResized && decoded.compactBytes != null) {
                writeBytesAtomic(file, decoded.compactBytes, preserveLastModified = originalMtime)
            }
            putMemIfAbsent(sessionKey, decoded.bitmap)
        }
    }

    /**
     * 并行预热一批主播的本地磁盘头像到内存缓存，消除冷启首帧空白。
     */
    suspend fun preloadFromDisk(sessionKeys: Collection<String>) {
        val keys = sessionKeys.asSequence()
            .filter { it.isNotBlank() && !containsMemKey(it) }
            .distinct()
            .take(MAX_MEM_ENTRIES)
            .toList()
        if (keys.isEmpty()) return
        withContext(Dispatchers.IO) {
            coroutineScope {
                keys.forEach { key ->
                    launch {
                        runCatching { loadCachedOrDisk(key) }
                    }
                }
            }
        }
    }

    /**
     * 若本地无有效缓存或缓存已超 TTL，且未处于失败退避期，则发起非阻塞后台刷新（同 key 去重）。
     */
    fun scheduleRefreshIfStale(sessionKey: String, url: String?) {
        if (sessionKey.isBlank() || url.isNullOrBlank()) return
        val now = clockMillis()
        val file = cacheFile(sessionKey)
        if (file.isFile && file.length() > 0L && now - file.lastModified() < TTL_MILLIS) {
            return
        }
        if ((failedUntilMillis[sessionKey] ?: 0L) > now) return
        launchFetchDeduped(sessionKey, url)
    }

    /**
     * 获取头像：本地有图即刻返回（已过期则异步后台更新），仅本地无图时才等待网络下载。
     */
    suspend fun getOrFetch(sessionKey: String, url: String?): ImageBitmap? {
        if (sessionKey.isBlank()) return null
        val cached = loadCachedOrDisk(sessionKey)
        if (cached != null) {
            if (!url.isNullOrBlank()) {
                scheduleRefreshIfStale(sessionKey, url)
            }
            return cached
        }
        if (url.isNullOrBlank()) return null
        return launchFetchDeduped(sessionKey, url)?.await()
    }

    private fun launchFetchDeduped(sessionKey: String, url: String): Deferred<ImageBitmap?>? {
        val now = clockMillis()
        if ((failedUntilMillis[sessionKey] ?: 0L) > now) return null
        inFlight[sessionKey]?.let { return it }

        val created = refreshScope.async(start = CoroutineStart.LAZY) {
            try {
                val rawBytes = networkFetcher(url)
                if (rawBytes == null || rawBytes.isEmpty()) {
                    failedUntilMillis[sessionKey] = clockMillis() + FAILED_RETRY_COOLDOWN_MILLIS
                    AppLog.w(TAG, "下载主播头像失败 [$sessionKey]：响应为空")
                    return@async null
                }
                val decoded = decodeAndResize(rawBytes)
                if (decoded == null) {
                    failedUntilMillis[sessionKey] = clockMillis() + FAILED_RETRY_COOLDOWN_MILLIS
                    AppLog.w(TAG, "下载主播头像失败 [$sessionKey]：图片解码失败")
                    return@async null
                }
                val toWrite = decoded.compactBytes ?: rawBytes
                writeBytesAtomic(cacheFile(sessionKey), toWrite)
                putMem(sessionKey, decoded.bitmap)
                failedUntilMillis.remove(sessionKey)
                _revisions.update { it + (sessionKey to ((it[sessionKey] ?: 0) + 1)) }
                decoded.bitmap
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failedUntilMillis[sessionKey] = clockMillis() + FAILED_RETRY_COOLDOWN_MILLIS
                AppLog.w(TAG, "下载主播头像失败 [$sessionKey]：${e.message}")
                null
            }
        }

        val existing = inFlight.putIfAbsent(sessionKey, created)
        return if (existing == null) {
            created.invokeOnCompletion { inFlight.remove(sessionKey, created) }
            created.start()
            created
        } else {
            created.cancel()
            existing
        }
    }

    private fun downloadBytes(url: String): ByteArray? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", Http.DESKTOP_UA)
            .build()
        return avatarClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            resp.body?.bytes()?.takeIf { it.isNotEmpty() }
        }
    }

    private fun decodeAndResize(bytes: ByteArray): DecodedAvatar? = runCatching {
        val raw = SkiaImage.makeFromEncoded(bytes)
        try {
            val srcW = raw.width
            val srcH = raw.height
            if (srcW <= 0 || srcH <= 0) return@runCatching null
            if (srcW <= MAX_AVATAR_PX && srcH <= MAX_AVATAR_PX) {
                return@runCatching DecodedAvatar(
                    bitmap = raw.toComposeImageBitmap(),
                    compactBytes = null,
                    wasResized = false,
                )
            }
            val scale = MAX_AVATAR_PX.toFloat() / maxOf(srcW, srcH).toFloat()
            val dstW = (srcW * scale).roundToInt().coerceIn(1, MAX_AVATAR_PX)
            val dstH = (srcH * scale).roundToInt().coerceIn(1, MAX_AVATAR_PX)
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
                    val pngBytes = resized.encodeToData(EncodedImageFormat.PNG)?.use { it.bytes }
                    DecodedAvatar(
                        bitmap = resized.toComposeImageBitmap(),
                        compactBytes = pngBytes,
                        wasResized = true,
                    )
                }
            }
        } finally {
            raw.close()
        }
    }.getOrNull()

    private fun writeBytesAtomic(target: File, bytes: ByteArray, preserveLastModified: Long? = null) {
        runCatching {
            val parent = target.absoluteFile.parentFile
            parent?.mkdirs()
            val temp = File.createTempFile(".${target.name}.", ".tmp", parent)
            try {
                temp.writeBytes(bytes)
                if (AtomicFiles.promoteTemp(temp, target, replaceExisting = true)) {
                    if (preserveLastModified != null && preserveLastModified > 0L) {
                        runCatching { target.setLastModified(preserveLastModified) }
                    }
                }
            } finally {
                if (temp.exists()) temp.delete()
            }
        }
    }

    internal fun cacheFileForTest(sessionKey: String): File = cacheFile(sessionKey)

    internal suspend fun awaitInFlightForTest(sessionKey: String) {
        inFlight[sessionKey]?.join()
    }

    internal fun resetForTest(
        cacheDir: File? = null,
        clock: () -> Long = System::currentTimeMillis,
        fetcher: (String) -> ByteArray? = ::downloadBytes,
    ) {
        inFlight.values.forEach { it.cancel() }
        inFlight.clear()
        synchronized(memCacheLock) { memCache.clear() }
        failedUntilMillis.clear()
        _revisions.value = emptyMap()
        cacheDirOverride = cacheDir
        clockMillis = clock
        networkFetcher = fetcher
    }

    private fun md5(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        val digest = md.digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
