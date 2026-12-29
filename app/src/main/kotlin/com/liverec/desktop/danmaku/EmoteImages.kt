package com.liverec.desktop.danmaku

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.core.Http
import com.liverec.desktop.danmaku.bilibili.BilibiliAvatarResolver
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.RecordingStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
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
import java.net.URI
import java.security.MessageDigest
import java.util.IdentityHashMap
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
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
        val seen = IdentityHashMap<SkiaImage, Boolean>(images.size)
        images.values.forEach { img ->
            if (seen.put(img, java.lang.Boolean.TRUE) == null) {
                runCatching { img.close() }
            }
        }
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
    const val GIFT_DIR_NAME = "gift_icon_cache"
    const val AVATAR_DIR_NAME = "sc_avatar_cache"
    const val DANMAKU_CACHE_ROOT_DIR_NAME = "LiveRecDanmakuCache"
    const val CHAT_AVATAR_DIR_NAME = "chat_avatars"
    const val SC_AVATAR_DIR_NAME = "sc_avatars"
    const val CHAT_AVATAR_DISK_MAX_BYTES = 64L * 1024 * 1024
    const val CHAT_AVATAR_DISK_MAX_FILES = 3_000
    const val SC_AVATAR_DISK_MAX_BYTES = 64L * 1024 * 1024
    const val SC_AVATAR_DISK_MAX_FILES = 1_000
    const val AVATAR_DISK_MAX_AGE_MILLIS = 30L * 24 * 60 * 60 * 1000
    private const val AVATAR_PRUNE_MIN_INTERVAL_MILLIS = 10L * 60 * 1000
    private const val AVATAR_TOUCH_INTERVAL_MILLIS = 24L * 60 * 60 * 1000
    const val MAX_CONCURRENCY = 8
    const val MEMORY_MAX = 512
    const val MAX_SESSION_EMOTES = 1024
    const val PROGRESSIVE_EMIT_INTERVAL_MS = 250L
    const val DEFAULT_BURN_BUDGET_MILLIS = 30_000L
    const val DEFAULT_SKIA_BUDGET_MILLIS = DEFAULT_BURN_BUDGET_MILLIS
    const val MAX_EMOTE_BYTES = 8 * 1024 * 1024
    const val MAX_EMOTE_DIMENSION = 2048
    const val MAX_EMOTE_PIXELS = 2048L * 2048L
    const val MAX_SKIA_PRELOAD_BYTES = 128L * 1024 * 1024

    data class DiskPruneReport(
        val deletedFiles: Int,
        val deletedBytes: Long,
        val remainingFiles: Int,
        val remainingBytes: Long,
    )

    data class AvatarCacheUsage(
        val cacheRoot: File,
        val totalFiles: Int,
        val totalBytes: Long,
        val legacyBytes: Long,
    )

    fun defaultCacheDir(): File =
        File(System.getProperty("user.home") ?: ".", ".liverec/$DIR_NAME")

    /** 礼物图标独立于聊天表情磁盘缓存，避免两类资源互相影响淘汰。 */
    fun defaultGiftCacheDir(): File =
        File(System.getProperty("user.home") ?: ".", ".liverec/$GIFT_DIR_NAME")

    /** 弹幕头像等外部静态图缓存根目录：默认位于录制目录同级 `LiveRecDanmakuCache`，不占 C 盘也不混入录制目录。 */
    fun danmakuCacheRoot(recordingsRoot: File = RecordingStorage.root()): File {
        val abs = recordingsRoot.absoluteFile
        return File(abs.parentFile ?: abs, DANMAKU_CACHE_ROOT_DIR_NAME)
    }

    /** 历史版本遗留在用户目录下的旧头像缓存目录（供清理与统计兜底）。 */
    fun legacyAvatarCacheDir(): File =
        File(System.getProperty("user.home") ?: ".", ".liverec/$AVATAR_DIR_NAME")

    @Volatile
    internal var avatarCacheDirOverride: File? = null

    /** SC 用户头像独立磁盘缓存目录，默认落在录制盘同级 `LiveRecDanmakuCache/sc_avatars`。 */
    fun defaultAvatarCacheDir(recordingsRoot: File = RecordingStorage.root()): File =
        avatarCacheDirOverride ?: File(danmakuCacheRoot(recordingsRoot), SC_AVATAR_DIR_NAME)

    /** 聊天流 64×64 缩图头像磁盘缓存目录，默认落在录制盘同级 `LiveRecDanmakuCache/chat_avatars`。 */
    fun defaultChatAvatarCacheDir(recordingsRoot: File = RecordingStorage.root()): File =
        avatarCacheDirOverride ?: File(danmakuCacheRoot(recordingsRoot), CHAT_AVATAR_DIR_NAME)

    /** 检查 B 站官方静态资源图床 HTTPS 地址；HTTP 升级只由 [normalizeGiftIconUrl] 执行。 */
    fun isAllowedBilibiliAssetUrl(rawUrl: String): Boolean {
        val normalized = normalizeUrl(rawUrl)
        if (normalized.isEmpty()) return false
        return try {
            val uri = URI(normalized)
            if (!uri.scheme.equals("https", ignoreCase = true) || uri.rawUserInfo != null) return false
            if (uri.port != -1 && uri.port != 443) return false
            val host = uri.host?.lowercase(Locale.ROOT) ?: return false
            val authority = uri.rawAuthority?.lowercase(Locale.ROOT) ?: return false
            if (authority != host && authority != "$host:443") return false
            BILIBILI_ASSET_HOSTS.any { host == it || host.endsWith(".$it") }
        } catch (_: Exception) {
            false
        }
    }

    /** 升级协议相对及官方 HTTP 图床链接，并统一 host/scheme 以稳定缓存 key。 */
    fun normalizeGiftIconUrl(rawUrl: String): String? {
        val normalized = normalizeUrl(rawUrl)
        if (normalized.isEmpty()) return null
        val parsed = try {
            URI(normalized)
        } catch (_: Exception) {
            return null
        }
        if (parsed.rawUserInfo != null) return null
        val host = parsed.host?.lowercase(Locale.ROOT) ?: return null
        val candidate = when {
            parsed.scheme.equals("https", ignoreCase = true) -> normalized
            parsed.scheme.equals("http", ignoreCase = true) &&
                BILIBILI_ASSET_HOSTS.any { host == it || host.endsWith(".$it") } -> {
                val port = if (parsed.port == -1) "" else ":${parsed.port}"
                buildString {
                    append("https://").append(host).append(port)
                    append(parsed.rawPath.orEmpty())
                    parsed.rawQuery?.let { append('?').append(it) }
                    parsed.rawFragment?.let { append('#').append(it) }
                }
            }
            else -> return null
        }
        if (!isAllowedBilibiliAssetUrl(candidate)) return null
        return canonicalHttpsUrl(candidate)
    }

    /** 规范化 SC 用户头像 URL（同样仅放行 B 站官方静态资源域名并统一升级为 HTTPS）。 */
    fun normalizeAvatarUrl(rawUrl: String): String? = normalizeGiftIconUrl(rawUrl)

    /** 规范化多平台聊天流用户头像 URL（仅放行受信任官方图床白名单并统一升级 HTTPS）。 */
    fun normalizeChatAvatarUrl(rawUrl: String): String? = normalizeHostAllowlistedUrl(rawUrl, CHAT_AVATAR_HOSTS)

    private fun normalizeHostAllowlistedUrl(rawUrl: String, allowedHosts: Set<String>): String? {
        val normalized = normalizeUrl(rawUrl)
        if (normalized.isEmpty()) return null
        val parsed = try {
            URI(normalized)
        } catch (_: Exception) {
            return null
        }
        if (parsed.rawUserInfo != null) return null
        val host = parsed.host?.lowercase(Locale.ROOT) ?: return null
        if (allowedHosts.none { host == it || host.endsWith(".$it") }) return null
        val candidate = when {
            parsed.scheme.equals("https", ignoreCase = true) -> normalized
            parsed.scheme.equals("http", ignoreCase = true) -> {
                val port = if (parsed.port == -1) "" else ":${parsed.port}"
                buildString {
                    append("https://").append(host).append(port)
                    append(parsed.rawPath.orEmpty())
                    parsed.rawQuery?.let { append('?').append(it) }
                    parsed.rawFragment?.let { append('#').append(it) }
                }
            }
            else -> return null
        }
        if (!isAllowedHostUrl(candidate, allowedHosts)) return null
        return canonicalHttpsUrl(candidate)
    }

    private fun isAllowedHostUrl(rawUrl: String, allowedHosts: Set<String>): Boolean {
        val parsed = try {
            URI(rawUrl)
        } catch (_: Exception) {
            return false
        }
        if (!parsed.scheme.equals("https", ignoreCase = true) || parsed.rawUserInfo != null) return false
        if (parsed.port != -1 && parsed.port != 443) return false
        val host = parsed.host?.lowercase(Locale.ROOT) ?: return false
        val authority = parsed.rawAuthority?.lowercase(Locale.ROOT) ?: return false
        if (authority != host && authority != "$host:443") return false
        return allowedHosts.any { host == it || host.endsWith(".$it") }
    }

    /** 提取聊天流（含普通弹幕与礼物/大航海）待预载的用户头像 URL，去重并限制上限防止爆内存/流量。 */
    fun chatAvatarUrlsOf(
        items: List<DanmakuItem>,
        requireAllowedHost: Boolean = true,
        maxUrls: Int = MAX_CHAT_AVATAR_URLS,
    ): List<String> {
        val out = LinkedHashSet<String>()
        val limit = maxUrls.coerceAtLeast(0)
        for (item in items) {
            if (out.size >= limit) break
            val raw = item.userFaceUrl ?: continue
            val normalized = if (requireAllowedHost) {
                normalizeChatAvatarUrl(raw)
            } else {
                normalizeUrl(raw).takeIf { it.isNotEmpty() }
            } ?: continue
            out += normalized
        }
        return out.toList()
    }

    /** 提取 SC 弹幕中待预载的头像地址列表（去重，默认过滤非 B 站官方域名）。 */
    fun avatarUrlsOf(
        items: List<DanmakuItem>,
        requireBilibiliHost: Boolean = true,
    ): List<String> = normalizeAssetUrls(
        items.asSequence()
            .filter { it.kind == DanmakuKind.SUPER_CHAT }
            .mapNotNull { it.userFaceUrl }
            .toList(),
        requireBilibiliHost = requireBilibiliHost,
    )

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
                fetch = { url -> httpGet(url) },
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

    /** 礼物图标可直接按 URL 渐进预载，不需要伪装成聊天表情条目。 */
    suspend fun preloadProgressiveUrls(
        urls: Collection<String>,
        cacheDir: File = defaultGiftCacheDir(),
        requireBilibiliHost: Boolean = true,
        emitIntervalMillis: Long = PROGRESSIVE_EMIT_INTERVAL_MS,
        onUpdate: (Map<String, ImageBitmap>) -> Unit,
    ): Map<String, ImageBitmap> = preloadProgressiveFromCache(
        urls = urls,
        cacheDir = cacheDir,
        memory = giftMemory,
        memoryLock = giftMemoryLock,
        resourceLabel = "礼物图标",
        requireBilibiliHost = requireBilibiliHost,
        emitIntervalMillis = emitIntervalMillis,
        onUpdate = onUpdate,
    )

    /** SC 用户头像按 URL 渐进预载到独立内存 LRU 与磁盘缓存（解码下采样至 <=128px 防巨图撑爆内存）。 */
    suspend fun preloadProgressiveAvatars(
        urls: Collection<String>,
        cacheDir: File = defaultAvatarCacheDir(),
        requireBilibiliHost: Boolean = true,
        emitIntervalMillis: Long = PROGRESSIVE_EMIT_INTERVAL_MS,
        onUpdate: (Map<String, ImageBitmap>) -> Unit,
    ): Map<String, ImageBitmap> = preloadProgressiveFromCache(
        urls = urls,
        cacheDir = cacheDir,
        memory = avatarMemory,
        memoryLock = avatarMemoryLock,
        resourceLabel = "SC 头像",
        requireBilibiliHost = requireBilibiliHost,
        decode = ::decodeComposeScAvatarThumbnail,
        diskMaxBytes = SC_AVATAR_DISK_MAX_BYTES,
        diskMaxFiles = SC_AVATAR_DISK_MAX_FILES,
        emitIntervalMillis = emitIntervalMillis,
        onUpdate = onUpdate,
    )

    /** 聊天流头像按 UID 回退查图时的规范化键（与规范化 URL 键天然无冲突）。 */
    fun chatAvatarUidKey(uid: Long): String = "uid:$uid"

    /** 聊天流用户头像按 64×64 轻量缩图渐进预载并压缩落盘（支持多平台官方图床白名单与自动限额清理）。 */
    suspend fun preloadProgressiveChatAvatars(
        urls: Collection<String>,
        cacheDir: File = defaultChatAvatarCacheDir(),
        requireAllowedHost: Boolean = true,
        emitIntervalMillis: Long = PROGRESSIVE_EMIT_INTERVAL_MS,
        onUpdate: (Map<String, ImageBitmap>) -> Unit,
    ): Map<String, ImageBitmap> = preloadProgressiveFromCache(
        urls = urls,
        cacheDir = cacheDir,
        memory = chatAvatarMemory,
        memoryLock = chatAvatarMemoryLock,
        resourceLabel = "聊天流头像",
        allowedHosts = if (requireAllowedHost) CHAT_AVATAR_HOSTS else null,
        decode = ::decodeComposeAvatarThumbnail,
        prepareDiskBytes = ::encodeAvatarThumbnailBytes,
        diskMaxBytes = CHAT_AVATAR_DISK_MAX_BYTES,
        diskMaxFiles = CHAT_AVATAR_DISK_MAX_FILES,
        emitIntervalMillis = emitIntervalMillis,
        onUpdate = onUpdate,
    )

    /**
     * 面向整场弹幕的聊天流头像渐进预载（兼容自带 `userFaceUrl` 与历史/B 站缺失 `face` 时按 UID 批量补齐）：
     * 1. 先立即从自带 URL + 本地 UID 索引缓存吐出已落盘的 64×64 缩图；
     * 2. 若为 B 站录播且存在缺 `face` 的有效 UID，则后台批量解析后再增量补齐缩图；
     * 3. 返回表同时包含规范化 URL 与 `uid:<id>` 别名（共用同一份位图引用，零额外内存占用）。
     */
    suspend fun preloadProgressiveChatAvatarsForItems(
        items: List<DanmakuItem>,
        sessionPlatform: PlatformId?,
        cacheDir: File = defaultChatAvatarCacheDir(),
        uidCacheFile: File = BilibiliAvatarResolver.defaultCacheFile(),
        requireAllowedHost: Boolean = true,
        emitIntervalMillis: Long = PROGRESSIVE_EMIT_INTERVAL_MS,
        fetchUidBatch: (suspend (List<Long>) -> String?)? = null,
        onUpdate: (Map<String, ImageBitmap>) -> Unit,
    ): Map<String, ImageBitmap> {
        if (items.isEmpty()) {
            onUpdate(emptyMap())
            return emptyMap()
        }
        val directUrls = withContext(Dispatchers.Default) {
            chatAvatarUrlsOf(items, requireAllowedHost = requireAllowedHost)
        }
        val missingUids = if (sessionPlatform == PlatformId.BILIBILI) {
            withContext(Dispatchers.Default) { BilibiliAvatarResolver.collectMissingUids(items) }
        } else {
            emptyList()
        }
        val cachedUidFaces = if (missingUids.isNotEmpty()) {
            withContext(Dispatchers.IO) { BilibiliAvatarResolver.cachedFaceUrls(missingUids, cacheFile = uidCacheFile) }
        } else {
            emptyMap()
        }

        val initialUrls = LinkedHashSet<String>(directUrls.size + cachedUidFaces.size).apply {
            addAll(directUrls)
            addAll(cachedUidFaces.values)
        }.toList()
        val initialUrlSet = initialUrls.toHashSet()

        var latestByUrl: Map<String, ImageBitmap> = emptyMap()
        if (initialUrls.isNotEmpty()) {
            latestByUrl = preloadProgressiveChatAvatars(
                urls = initialUrls,
                cacheDir = cacheDir,
                requireAllowedHost = requireAllowedHost,
                emitIntervalMillis = emitIntervalMillis,
            ) { snap ->
                onUpdate(mergeUidAvatarAliases(snap, cachedUidFaces))
            }
        }

        val unresolvedUids = missingUids.filterNot { it in cachedUidFaces }
        if (unresolvedUids.isEmpty()) {
            val finalMap = mergeUidAvatarAliases(latestByUrl, cachedUidFaces)
            if (initialUrls.isEmpty()) onUpdate(finalMap)
            return finalMap
        }

        val resolvedUidFaces = if (fetchUidBatch != null) {
            BilibiliAvatarResolver.resolveUids(
                uids = missingUids,
                cacheFile = uidCacheFile,
                fetchBatch = fetchUidBatch,
            )
        } else {
            BilibiliAvatarResolver.resolveUids(
                uids = missingUids,
                cacheFile = uidCacheFile,
            )
        }
        val allUidFaces = LinkedHashMap<Long, String>(cachedUidFaces.size + resolvedUidFaces.size).apply {
            putAll(cachedUidFaces)
            putAll(resolvedUidFaces)
        }
        // 二阶段仅对一阶段未尝试过的增量 URL 拉取缩图，避免重刷已失败 URL、避免回闪或重复推送
        val deltaUrls = allUidFaces.values
            .asSequence()
            .filterNot { it in initialUrlSet }
            .distinct()
            .toList()

        if (deltaUrls.isEmpty()) {
            val finalMap = mergeUidAvatarAliases(latestByUrl, allUidFaces)
            if (allUidFaces.size > cachedUidFaces.size || initialUrls.isEmpty()) {
                onUpdate(finalMap)
            }
            return finalMap
        }

        val baseSnapshot = latestByUrl
        val deltaLoaded = preloadProgressiveChatAvatars(
            urls = deltaUrls,
            cacheDir = cacheDir,
            requireAllowedHost = requireAllowedHost,
            emitIntervalMillis = emitIntervalMillis,
        ) { deltaSnap ->
            val combined = LinkedHashMap<String, ImageBitmap>(baseSnapshot.size + deltaSnap.size).apply {
                putAll(baseSnapshot)
                putAll(deltaSnap)
            }
            onUpdate(mergeUidAvatarAliases(combined, allUidFaces))
        }
        val combinedFinal = LinkedHashMap<String, ImageBitmap>(baseSnapshot.size + deltaLoaded.size).apply {
            putAll(baseSnapshot)
            putAll(deltaLoaded)
        }
        return mergeUidAvatarAliases(combinedFinal, allUidFaces)
    }

    private fun <T> mergeUidAvatarAliases(
        byUrl: Map<String, T>,
        uidFaces: Map<Long, String>,
    ): Map<String, T> {
        if (uidFaces.isEmpty() || byUrl.isEmpty()) return byUrl
        val out = LinkedHashMap<String, T>(byUrl.size + uidFaces.size)
        out.putAll(byUrl)
        for ((uid, url) in uidFaces) {
            val img = byUrl[url] ?: continue
            out[chatAvatarUidKey(uid)] = img
        }
        return out
    }

    private suspend fun preloadProgressiveFromCache(
        urls: Collection<String>,
        cacheDir: File,
        memory: Lru<String, ImageBitmap>,
        memoryLock: Any,
        resourceLabel: String,
        requireBilibiliHost: Boolean = false,
        allowedHosts: Set<String>? = if (requireBilibiliHost) BILIBILI_ASSET_HOSTS else null,
        decode: (ByteArray) -> ImageBitmap? = ::decodeComposeBitmap,
        prepareDiskBytes: ((ByteArray) -> ByteArray?)? = null,
        diskMaxBytes: Long = 0L,
        diskMaxFiles: Int = 0,
        emitIntervalMillis: Long,
        onUpdate: (Map<String, ImageBitmap>) -> Unit,
    ): Map<String, ImageBitmap> {
        val normalizedUrls = normalizeAssetUrlsWithHosts(urls, allowedHosts)
        if (normalizedUrls.isEmpty()) {
            onUpdate(emptyMap())
            return emptyMap()
        }
        val out = LinkedHashMap<String, ImageBitmap>(normalizedUrls.size)
        val afterMemory = ArrayList<String>(normalizedUrls.size)
        synchronized(memoryLock) {
            normalizedUrls.forEach { url ->
                val hit = memory.get(url)
                if (hit != null) out[url] = hit else afterMemory += url
            }
        }
        val diskHits = if (afterMemory.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                loadFromDiskOnly(afterMemory, cacheDir, decode = decode)
            }
        } else {
            emptyMap()
        }
        if (diskHits.isNotEmpty()) {
            synchronized(memoryLock) { diskHits.forEach { (url, image) -> memory.put(url, image) } }
            out.putAll(diskHits)
        }
        if (out.isNotEmpty()) onUpdate(out.toMap())

        val allMissing = afterMemory.filterNot { it in diskHits }
        val missing = if (allMissing.size > MAX_SESSION_EMOTES) {
            AppLog.w(TAG, "${resourceLabel}待下载数 ${allMissing.size} 超过上限 $MAX_SESSION_EMOTES，只下载前 $MAX_SESSION_EMOTES 张")
            allMissing.take(MAX_SESSION_EMOTES)
        } else {
            allMissing
        }
        if (missing.isNotEmpty()) {
            val fetched = loadProgressive(
                urls = missing,
                dir = cacheDir,
                fetch = { url -> httpGetWithAllowedHosts(url, allowedHosts) },
                decode = decode,
                prepareDiskBytes = prepareDiskBytes,
                emitIntervalMillis = emitIntervalMillis,
                initial = out,
                onProgress = { snapshot ->
                    synchronized(memoryLock) {
                        snapshot.forEach { (url, image) -> if (url !in out) memory.put(url, image) }
                    }
                    onUpdate(snapshot)
                },
            )
            synchronized(memoryLock) { fetched.forEach { (url, image) -> memory.put(url, image) } }
            out.putAll(fetched)
            if (fetched.isNotEmpty() && diskMaxBytes > 0L && diskMaxFiles > 0) {
                withContext(Dispatchers.IO) {
                    runCatching { maybePruneDiskCache(cacheDir, diskMaxBytes, diskMaxFiles) }
                        .onFailure { AppLog.w(TAG, "${resourceLabel}磁盘缓存自动清理失败：${it.message}") }
                }
            }
        }
        val finalSnapshot = out.toMap()
        onUpdate(finalSnapshot)
        return finalSnapshot
    }

    /** 查礼物图标独立内存 LRU；协议相对与大小写差异会先归一到相同 URL key。 */
    fun cachedComposeBitmap(url: String): ImageBitmap? {
        val normalized = normalizeGiftIconUrl(url) ?: return null
        return synchronized(giftMemoryLock) { giftMemory.get(normalized) }
    }

    /** 查 SC 头像独立内存 LRU；协议相对与大小写差异会先归一到相同 URL key。 */
    fun cachedAvatarBitmap(url: String): ImageBitmap? {
        val normalized = normalizeAvatarUrl(url) ?: return null
        return synchronized(avatarMemoryLock) { avatarMemory.get(normalized) }
    }

    /** 同步礼物图标 Skia 预载；返回的原生图像必须由调用方关闭。 */
    fun preloadSkiaUrls(
        urls: Collection<String>,
        cacheDir: File = defaultGiftCacheDir(),
        requireBilibiliHost: Boolean = true,
        budgetMillis: Long = DEFAULT_SKIA_BUDGET_MILLIS,
    ): LoadedSkiaEmotes = runBlocking {
        preloadSkiaUrlsSuspend(urls, cacheDir, requireBilibiliHost, budgetMillis)
    }

    /** 同步 SC 用户头像 Skia 预载；返回的原生图像必须由调用方关闭。 */
    fun preloadSkiaAvatars(
        urls: Collection<String>,
        cacheDir: File = defaultAvatarCacheDir(),
        requireBilibiliHost: Boolean = true,
        budgetMillis: Long = DEFAULT_SKIA_BUDGET_MILLIS,
    ): LoadedSkiaEmotes = runBlocking {
        preloadSkiaUrlsSuspend(
            urls = urls,
            cacheDir = cacheDir,
            requireBilibiliHost = requireBilibiliHost,
            budgetMillis = budgetMillis,
            diskMaxBytes = SC_AVATAR_DISK_MAX_BYTES,
            diskMaxFiles = SC_AVATAR_DISK_MAX_FILES,
        )
    }

    /** 同步聊天流用户头像 Skia 缩图（≤64px）预载并压缩落盘；返回的原生图像必须由调用方关闭。 */
    fun preloadSkiaChatAvatars(
        urls: Collection<String>,
        cacheDir: File = defaultChatAvatarCacheDir(),
        requireAllowedHost: Boolean = true,
        budgetMillis: Long = DEFAULT_SKIA_BUDGET_MILLIS,
    ): LoadedSkiaEmotes = runBlocking {
        preloadSkiaUrlsSuspend(
            urls = urls,
            cacheDir = cacheDir,
            allowedHosts = if (requireAllowedHost) CHAT_AVATAR_HOSTS else null,
            decode = ::decodeSkiaAvatarThumbnail,
            prepareDiskBytes = ::encodeAvatarThumbnailBytes,
            diskMaxBytes = CHAT_AVATAR_DISK_MAX_BYTES,
            diskMaxFiles = CHAT_AVATAR_DISK_MAX_FILES,
            budgetMillis = budgetMillis,
        )
    }

    /** 面向硬压制导出的聊天流头像同步预算预载：支持自带 URL 与 B 站 UID 批量补齐（返回句柄按对象去重关闭）。 */
    fun preloadSkiaChatAvatarsForItems(
        items: List<DanmakuItem>,
        sessionPlatform: PlatformId?,
        cacheDir: File = defaultChatAvatarCacheDir(),
        uidCacheFile: File = BilibiliAvatarResolver.defaultCacheFile(),
        requireAllowedHost: Boolean = true,
        budgetMillis: Long = DEFAULT_SKIA_BUDGET_MILLIS,
    ): LoadedSkiaEmotes {
        if (items.isEmpty()) return LoadedSkiaEmotes(emptyMap())
        val startedAt = System.currentTimeMillis()
        val totalBudget = budgetMillis.coerceAtLeast(1_000L)
        val directUrls = chatAvatarUrlsOf(items, requireAllowedHost = requireAllowedHost)
        val uidFaces = if (sessionPlatform == PlatformId.BILIBILI) {
            val missingUids = BilibiliAvatarResolver.collectMissingUids(items)
            if (missingUids.isEmpty()) {
                emptyMap()
            } else {
                val uidBudget = (totalBudget / 3L).coerceIn(1_500L, BilibiliAvatarResolver.DEFAULT_BLOCKING_BUDGET_MILLIS)
                BilibiliAvatarResolver.resolveUidsBlocking(
                    uids = missingUids,
                    cacheFile = uidCacheFile,
                    budgetMillis = uidBudget,
                )
            }
        } else {
            emptyMap()
        }
        val allUrls = LinkedHashSet<String>(directUrls.size + uidFaces.size).apply {
            addAll(directUrls)
            addAll(uidFaces.values)
        }.toList()
        if (allUrls.isEmpty()) return LoadedSkiaEmotes(emptyMap())
        val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
        val remainingBudget = (totalBudget - elapsed).coerceAtLeast(1_000L)
        val loaded = preloadSkiaChatAvatars(
            urls = allUrls,
            cacheDir = cacheDir,
            requireAllowedHost = requireAllowedHost,
            budgetMillis = remainingBudget,
        )
        if (uidFaces.isEmpty() || loaded.images.isEmpty()) return loaded
        return LoadedSkiaEmotes(mergeUidAvatarAliases(loaded.images, uidFaces))
    }

    private suspend fun preloadSkiaUrlsSuspend(
        urls: Collection<String>,
        cacheDir: File,
        requireBilibiliHost: Boolean = false,
        budgetMillis: Long,
        allowedHosts: Set<String>? = if (requireBilibiliHost) BILIBILI_ASSET_HOSTS else null,
        decode: (ByteArray) -> SkiaImage? = ::decodeSkiaImage,
        prepareDiskBytes: ((ByteArray) -> ByteArray?)? = null,
        diskMaxBytes: Long = 0L,
        diskMaxFiles: Int = 0,
    ): LoadedSkiaEmotes {
        val normalizedUrls = normalizeAssetUrlsWithHosts(urls, allowedHosts)
        if (normalizedUrls.isEmpty()) return LoadedSkiaEmotes(emptyMap())
        val budget = budgetMillis.coerceAtLeast(1_000L)
        val deadlineMs = System.currentTimeMillis() + budget
        val out = LinkedHashMap<String, SkiaImage>(normalizedUrls.size)
        val retainedBytes = AtomicLong(0L)
        val collected = ConcurrentHashMap<String, SkiaImage>()
        try {
            val diskHits = withContext(Dispatchers.IO) {
                loadFromDiskOnly(
                    urls = normalizedUrls,
                    dir = cacheDir,
                    deadlineMs = deadlineMs,
                    isCanceled = { !coroutineContext.isActive },
                    canRetain = { image -> tryReserveSkiaBytes(retainedBytes, image) },
                    decode = decode,
                )
            }
            out.putAll(diskHits)
            val allMissing = normalizedUrls.filterNot { it in diskHits }
            val missing = if (allMissing.size > MAX_SESSION_EMOTES) {
                AppLog.w(TAG, "资源压制待下载数 ${allMissing.size} 超过上限 $MAX_SESSION_EMOTES，只下载前 $MAX_SESSION_EMOTES 张")
                allMissing.take(MAX_SESSION_EMOTES)
            } else {
                allMissing
            }
            val remainingMs = deadlineMs - System.currentTimeMillis()
            if (missing.isNotEmpty() && remainingMs > 50L) {
                val completedInBudget = withTimeoutOrNull(remainingMs) {
                    loadProgressive(
                        urls = missing,
                        dir = cacheDir,
                        fetch = { url -> httpGetWithAllowedHosts(url, allowedHosts) },
                        decode = decode,
                        prepareDiskBytes = prepareDiskBytes,
                        emitIntervalMillis = Long.MAX_VALUE,
                        initial = emptyMap(),
                        onItemLoaded = { url, image ->
                            if (tryReserveSkiaBytes(retainedBytes, image)) collected[url] = image
                            else runCatching { image.close() }
                        },
                        onProgress = {},
                    )
                } != null
                val fetchedCount = collected.size
                out.putAll(collected)
                collected.clear()
                if (!completedInBudget) {
                    AppLog.w(TAG, "资源 Skia 预载达到 ${budget / 1000}s 预算，已拿到 ${out.size}/${normalizedUrls.size} 张")
                }
                if (fetchedCount > 0 && diskMaxBytes > 0L && diskMaxFiles > 0) {
                    withContext(Dispatchers.IO) {
                        runCatching { maybePruneDiskCache(cacheDir, diskMaxBytes, diskMaxFiles) }
                            .onFailure { AppLog.w(TAG, "资源 Skia 磁盘缓存自动清理失败：${it.message}") }
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            return LoadedSkiaEmotes(out)
        } catch (t: Throwable) {
            out.values.forEach { runCatching { it.close() } }
            collected.values.forEach { runCatching { it.close() } }
            throw t
        }
    }

    private fun normalizeAssetUrls(urls: Collection<String>, requireBilibiliHost: Boolean): List<String> =
        normalizeAssetUrlsWithHosts(urls, if (requireBilibiliHost) BILIBILI_ASSET_HOSTS else null)

    private fun normalizeAssetUrlsWithHosts(urls: Collection<String>, allowedHosts: Set<String>?): List<String> =
        urls.mapNotNull { raw ->
            if (allowedHosts != null) normalizeHostAllowlistedUrl(raw, allowedHosts)
            else normalizeUrl(raw).takeIf { it.isNotEmpty() }
        }.distinct()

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
                        fetch = { url -> httpGet(url) },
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
                    val now = System.currentTimeMillis()
                    if (now - file.lastModified() > AVATAR_TOUCH_INTERVAL_MILLIS) {
                        runCatching { file.setLastModified(now) }
                    }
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
        prepareDiskBytes: ((ByteArray) -> ByteArray?)? = null,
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
                    val img = gate.withPermit { one(url, dir, fetch, decode, prepareDiskBytes) }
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
        prepareDiskBytes: ((ByteArray) -> ByteArray?)? = null,
    ): T? {
        val file = File(dir, cacheName(url))

        if (file.isFile) {
            val cached = if (file.length() <= MAX_EMOTE_BYTES) {
                runCatching { decode(file.readBytes()) }.getOrNull()
            } else {
                null
            }
            if (cached != null) {
                val now = System.currentTimeMillis()
                if (now - file.lastModified() > AVATAR_TOUCH_INTERVAL_MILLIS) {
                    runCatching { file.setLastModified(now) }
                }
                return cached
            }
            AppLog.w(TAG, "表情缓存损坏或超限，已删除重下：${file.name}")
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

        val preparedBytes = prepareDiskBytes?.let { prep -> runCatching { prep(bytes) }.getOrNull() }
        val decodedPrepared = preparedBytes?.let { runCatching { decode(it) }.getOrNull() }
        val image = decodedPrepared ?: runCatching { decode(bytes) }.getOrNull()
        if (image == null) {
            AppLog.w(TAG, "表情解码失败（${bytes.size} 字节）：$normalized")
            return null
        }

        val bytesToPersist = if (decodedPrepared != null) (preparedBytes ?: bytes) else bytes
        val tmp = runCatching { File.createTempFile(cacheName(url) + ".", ".tmp", dir) }.getOrNull()
        if (tmp != null) {
            try {
                tmp.writeBytes(bytesToPersist)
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

    private fun canonicalHttpsUrl(url: String): String? {
        return try {
            val uri = URI(url)
            val host = uri.host?.lowercase(Locale.ROOT) ?: return null
            buildString {
                append("https://").append(host)
                if (uri.port != -1 && uri.port != 443) append(':').append(uri.port)
                append(uri.rawPath.orEmpty())
                uri.rawQuery?.let { append('?').append(it) }
                uri.rawFragment?.let { append('#').append(it) }
            }
        } catch (_: Exception) {
            null
        }
    }

    internal fun cacheName(url: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(url.toByteArray(Charsets.UTF_8))
        return buildString(32 + 4) {
            digest.take(16).forEach { b -> append(HEX[(b.toInt() ushr 4) and 0xF]); append(HEX[b.toInt() and 0xF]) }
            append(".png")
        }
    }

    private suspend fun httpGet(url: String, requireBilibiliHost: Boolean = false): ByteArray? =
        httpGetWithAllowedHosts(url, if (requireBilibiliHost) BILIBILI_ASSET_HOSTS else null)

    private suspend fun httpGetWithAllowedHosts(url: String, allowedHosts: Set<String>?): ByteArray? {
        if (allowedHosts == null) return httpGetUnrestricted(url)
        var nextUrl = url
        repeat(MAX_ALLOWED_REDIRECTS + 1) { redirectCount ->
            if (!isAllowedHostUrl(nextUrl, allowedHosts)) {
                AppLog.w(TAG, "资源 URL 不在官方图床白名单：$nextUrl")
                return null
            }
            val response = httpGetWithoutFollowingRedirects(nextUrl) ?: return null
            if (!isAllowedHostUrl(response.requestUrl, allowedHosts)) {
                AppLog.w(TAG, "资源重定向最终地址不在白名单：${response.requestUrl}")
                return null
            }
            if (response.code in REDIRECT_CODES) {
                val redirectUrl = response.redirectUrl ?: return null
                if (!isAllowedHostUrl(redirectUrl, allowedHosts)) {
                    AppLog.w(TAG, "拒绝资源跳转到非白名单域名：$redirectUrl")
                    return null
                }
                if (redirectCount == MAX_ALLOWED_REDIRECTS) {
                    AppLog.w(TAG, "资源重定向次数超过上限：$url")
                    return null
                }
                nextUrl = normalizeHostAllowlistedUrl(redirectUrl, allowedHosts) ?: return null
            } else {
                if (response.code !in 200..299) {
                    AppLog.w(TAG, "资源返回 ${response.code}：$nextUrl")
                    return null
                }
                return response.bytes
            }
        }
        return null
    }

    private data class HttpPayload(
        val requestUrl: String,
        val code: Int,
        val redirectUrl: String?,
        val bytes: ByteArray?,
    )

    /** strict 模式手动逐跳校验，避免 OkHttp 自动请求白名单之外的 Location。 */
    private suspend fun httpGetWithoutFollowingRedirects(url: String): HttpPayload? {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", Http.DESKTOP_UA)
        if (isBilibiliHost(url)) {
            builder.header("Referer", "https://live.bilibili.com/")
        }
        val call = restrictedEmoteClient.newCall(builder.build())
        return suspendCancellableCoroutine { cont ->
            val canceledByCoroutine = AtomicBoolean(false)
            cont.invokeOnCancellation {
                canceledByCoroutine.set(true)
                call.cancel()
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (canceledByCoroutine.get() || !cont.isActive) return
                    cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val payload = response.use { res ->
                            val responseUrl = res.request.url.toString()
                            val location = res.header("Location")
                            val redirectUrl = location?.let { res.request.url.resolve(it)?.toString() }
                            var bytes: ByteArray? = null
                            if (res.code !in REDIRECT_CODES && res.isSuccessful) {
                                val body = res.body
                                if (body != null) {
                                    val declaredLen = body.contentLength()
                                    if (declaredLen > MAX_EMOTE_BYTES) {
                                        AppLog.w(TAG, "礼物图标体积超限（$declaredLen 字节）：$responseUrl")
                                    } else {
                                        bytes = readBoundedBytes(body.byteStream(), MAX_EMOTE_BYTES)
                                        if (bytes == null) {
                                            AppLog.w(TAG, "礼物图标流读取超限（>${MAX_EMOTE_BYTES} 字节）：$responseUrl")
                                        }
                                    }
                                }
                            }
                            HttpPayload(responseUrl, res.code, redirectUrl, bytes)
                        }
                        if (cont.isActive) cont.resume(payload)
                    } catch (t: Throwable) {
                        if (canceledByCoroutine.get() || !cont.isActive) return
                        cont.resumeWithException(t)
                    }
                }
            })
        }
    }

    private val restrictedEmoteClient by lazy {
        Http.emoteClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    private suspend fun httpGetUnrestricted(url: String): ByteArray? {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", Http.DESKTOP_UA)
        if (isBilibiliHost(url)) {
            builder.header("Referer", "https://live.bilibili.com/")
        }
        val call = Http.emoteClient.newCall(builder.build())
        return suspendCancellableCoroutine { cont ->
            val canceledByCoroutine = AtomicBoolean(false)
            cont.invokeOnCancellation {
                canceledByCoroutine.set(true)
                call.cancel()
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (canceledByCoroutine.get() || !cont.isActive) return
                    cont.resumeWithException(e)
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
                        if (canceledByCoroutine.get() || !cont.isActive) return
                        cont.resumeWithException(t)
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

    internal fun decodeSkiaAvatarThumbnail(
        bytes: ByteArray,
        maxDim: Int = CHAT_AVATAR_MAX_DIM_PX,
    ): SkiaImage? = runCatching {
        val raw = SkiaImage.makeFromEncoded(bytes)
        if (!isValidImageDimensions(raw.width, raw.height)) {
            raw.close()
            return@runCatching null
        }
        val side = minOf(raw.width, raw.height)
        val target = minOf(side, maxDim.coerceAtLeast(16))
        if (raw.width == target && raw.height == target) {
            return@runCatching raw
        }
        raw.use { src ->
            val srcLeft = (src.width - side) * 0.5f
            val srcTop = (src.height - side) * 0.5f
            val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(target, target)
            surface.use { surf ->
                surf.canvas.drawImageRect(
                    src,
                    org.jetbrains.skia.Rect.makeXYWH(srcLeft, srcTop, side.toFloat(), side.toFloat()),
                    org.jetbrains.skia.Rect.makeWH(target.toFloat(), target.toFloat()),
                    org.jetbrains.skia.SamplingMode.MITCHELL,
                    null,
                    true,
                )
                surf.makeImageSnapshot()
            }
        }
    }.getOrNull()

    internal fun encodeAvatarThumbnailBytes(
        bytes: ByteArray,
        maxDim: Int = CHAT_AVATAR_MAX_DIM_PX,
    ): ByteArray? = runCatching {
        decodeSkiaAvatarThumbnail(bytes, maxDim)?.use { thumb ->
            val encoded = thumb.encodeToData(org.jetbrains.skia.EncodedImageFormat.WEBP, 85)
                ?: thumb.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)
            encoded?.use { it.bytes }
        }
    }.getOrNull()

    internal fun decodeComposeAvatarThumbnail(bytes: ByteArray): ImageBitmap? =
        runCatching {
            decodeSkiaAvatarThumbnail(bytes)?.use { it.toComposeImageBitmap() }
        }.getOrNull()

    internal fun decodeComposeScAvatarThumbnail(bytes: ByteArray): ImageBitmap? =
        runCatching {
            decodeSkiaAvatarThumbnail(bytes, maxDim = SC_AVATAR_MAX_DIM_PX)?.use { it.toComposeImageBitmap() }
        }.getOrNull()

    private val pruneLock = Any()
    private val lastPruneAtByDir = ConcurrentHashMap<String, Long>()

    private fun maybePruneDiskCache(
        dir: File,
        maxBytes: Long,
        maxFiles: Int,
        maxAgeMillis: Long = AVATAR_DISK_MAX_AGE_MILLIS,
    ) {
        val key = dir.absolutePath
        val now = System.currentTimeMillis()
        val prev = lastPruneAtByDir[key] ?: 0L
        if (now - prev < AVATAR_PRUNE_MIN_INTERVAL_MILLIS) return
        lastPruneAtByDir[key] = now
        val report = pruneDiskCache(dir, maxBytes, maxFiles, maxAgeMillis, now)
        if (report.deletedFiles > 0) {
            AppLog.i(
                TAG,
                "头像磁盘缓存自动清理（${dir.name}）：删除 ${report.deletedFiles} 张，释放 ${report.deletedBytes / 1024} KB，剩余 ${report.remainingFiles} 张",
            )
        }
    }

    private data class CachedFileEntry(
        val file: File,
        val length: Long,
        val lastModified: Long,
    )

    /** 按过期时间与 LRU（最久未访问）清理缓存目录，跳过 `.tmp` 临时文件。 */
    internal fun pruneDiskCache(
        dir: File,
        maxBytes: Long,
        maxFiles: Int,
        maxAgeMillis: Long = AVATAR_DISK_MAX_AGE_MILLIS,
        nowMillis: Long = System.currentTimeMillis(),
    ): DiskPruneReport {
        if (!dir.isDirectory) return DiskPruneReport(0, 0L, 0, 0L)
        val safeMaxBytes = maxBytes.coerceAtLeast(0L)
        val safeMaxFiles = maxFiles.coerceAtLeast(0)
        synchronized(pruneLock) {
            val files = dir.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(".tmp", ignoreCase = true) }
                ?: return DiskPruneReport(0, 0L, 0, 0L)
            val cutoff = if (maxAgeMillis > 0L) nowMillis - maxAgeMillis else Long.MIN_VALUE
            var deletedFiles = 0
            var deletedBytes = 0L
            val survivors = ArrayList<CachedFileEntry>(files.size)
            var totalBytes = 0L
            for (f in files) {
                val len = f.length().coerceAtLeast(0L)
                val mtime = f.lastModified()
                if (maxAgeMillis > 0L && mtime in 1L until cutoff) {
                    if (runCatching { f.delete() }.getOrDefault(false)) {
                        deletedFiles++
                        deletedBytes += len
                        continue
                    }
                }
                survivors += CachedFileEntry(f, len, mtime)
                totalBytes += len
            }
            if (survivors.size > safeMaxFiles || totalBytes > safeMaxBytes) {
                survivors.sortBy { it.lastModified }
                var remainingCount = survivors.size
                for (entry in survivors) {
                    if (remainingCount <= safeMaxFiles && totalBytes <= safeMaxBytes) break
                    if (runCatching { entry.file.delete() }.getOrDefault(false)) {
                        deletedFiles++
                        deletedBytes += entry.length
                        remainingCount--
                        totalBytes = (totalBytes - entry.length).coerceAtLeast(0L)
                    }
                }
                return DiskPruneReport(deletedFiles, deletedBytes, remainingCount, totalBytes)
            }
            return DiskPruneReport(deletedFiles, deletedBytes, survivors.size, totalBytes)
        }
    }

    /** 统计当前头像磁盘缓存总占用（含聊天流、SC 与旧版 C 盘残留）。 */
    fun inspectAvatarCacheUsage(
        recordingsRoot: File = RecordingStorage.root(),
        includeLegacy: Boolean = avatarCacheDirOverride == null,
    ): AvatarCacheUsage {
        val root = danmakuCacheRoot(recordingsRoot)
        val primaryDirs = listOf(defaultChatAvatarCacheDir(recordingsRoot), defaultAvatarCacheDir(recordingsRoot))
            .distinctBy { it.absolutePath }
        val legacyDir = legacyAvatarCacheDir()
        var totalFiles = 0
        var totalBytes = 0L
        var legacyBytes = 0L
        primaryDirs.forEach { dir ->
            val (cnt, bytes) = measureCacheDir(dir)
            totalFiles += cnt
            totalBytes += bytes
        }
        if (includeLegacy && primaryDirs.none { it.absolutePath.equals(legacyDir.absolutePath, ignoreCase = true) }) {
            val (cnt, bytes) = measureCacheDir(legacyDir)
            totalFiles += cnt
            totalBytes += bytes
            legacyBytes = bytes
        }
        if (avatarCacheDirOverride == null) {
            val uidIndexBytes = BilibiliAvatarResolver.cacheFileBytes(recordingsRoot)
            if (uidIndexBytes > 0L) {
                totalFiles += 1
                totalBytes += uidIndexBytes
            }
        }
        return AvatarCacheUsage(
            cacheRoot = avatarCacheDirOverride ?: root,
            totalFiles = totalFiles,
            totalBytes = totalBytes,
            legacyBytes = legacyBytes,
        )
    }

    /** 一键清空头像磁盘缓存（新录制盘目录 + 旧 C 盘残留）与内存 LRU。 */
    fun clearAvatarCaches(
        recordingsRoot: File = RecordingStorage.root(),
        includeLegacy: Boolean = avatarCacheDirOverride == null,
    ): DiskPruneReport {
        synchronized(chatAvatarMemoryLock) { chatAvatarMemory.clear() }
        synchronized(avatarMemoryLock) { avatarMemory.clear() }
        val dirs = buildList {
            add(defaultChatAvatarCacheDir(recordingsRoot))
            add(defaultAvatarCacheDir(recordingsRoot))
            if (includeLegacy) add(legacyAvatarCacheDir())
        }.distinctBy { it.absolutePath }
        var deletedFiles = 0
        var deletedBytes = 0L
        var remainingFiles = 0
        var remainingBytes = 0L
        synchronized(pruneLock) {
            dirs.forEach { dir ->
                lastPruneAtByDir.remove(dir.absolutePath)
                if (!dir.isDirectory) return@forEach
                val files = dir.listFiles() ?: return@forEach
                for (f in files) {
                    if (!f.isFile || f.name.endsWith(".tmp", ignoreCase = true)) continue
                    val len = f.length().coerceAtLeast(0L)
                    if (runCatching { f.delete() }.getOrDefault(false)) {
                        deletedFiles++
                        deletedBytes += len
                    } else {
                        remainingFiles++
                        remainingBytes += len
                    }
                }
            }
        }
        if (avatarCacheDirOverride == null) {
            val uidClear = BilibiliAvatarResolver.clearCache(recordingsRoot)
            deletedFiles += uidClear.deletedFiles
            deletedBytes += uidClear.deletedBytes
            remainingFiles += uidClear.remainingFiles
            remainingBytes += uidClear.remainingBytes
        }
        return DiskPruneReport(deletedFiles, deletedBytes, remainingFiles, remainingBytes)
    }

    private fun measureCacheDir(dir: File): Pair<Int, Long> {
        if (!dir.isDirectory) return 0 to 0L
        val files = dir.listFiles() ?: return 0 to 0L
        var count = 0
        var bytes = 0L
        for (f in files) {
            if (f.isFile && !f.name.endsWith(".tmp", ignoreCase = true)) {
                count++
                bytes += f.length().coerceAtLeast(0L)
            }
        }
        return count to bytes
    }

    private val memory = Lru<String, ImageBitmap>(MEMORY_MAX)
    private val giftMemoryLock = Any()
    private val giftMemory = Lru<String, ImageBitmap>(MEMORY_MAX)
    private val avatarMemoryLock = Any()
    private val avatarMemory = Lru<String, ImageBitmap>(MEMORY_MAX)
    private val chatAvatarMemoryLock = Any()
    private val chatAvatarMemory = Lru<String, ImageBitmap>(MEMORY_MAX)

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
        fun clear() {
            map.clear()
        }
    }

    private fun isBilibiliHost(url: String): Boolean {
        val lower = url.lowercase()
        return "bilibili.com" in lower || "hdslb.com" in lower || "biliimg.com" in lower
    }

    private val BILIBILI_ASSET_HOSTS = setOf("hdslb.com", "biliimg.com", "bilivideo.com")
    private val CHAT_AVATAR_HOSTS = setOf(
        "hdslb.com", "biliimg.com", "bilivideo.com",
        "douyinpic.com", "byteimg.com", "pstatp.com", "ibytedtos.com", "snssdk.com",
        "douyucdn.cn",
        "kwimgs.com", "yximgs.com", "kuaishou.com",
    )
    const val CHAT_AVATAR_MAX_DIM_PX = 64
    const val SC_AVATAR_MAX_DIM_PX = 128
    const val MAX_CHAT_AVATAR_URLS = 512
    private val REDIRECT_CODES = setOf(300, 301, 302, 303, 307, 308)
    private const val MAX_ALLOWED_REDIRECTS = 10
    private const val TAG = "EmoteImages"
    private val HEX = "0123456789abcdef".toCharArray()
}
