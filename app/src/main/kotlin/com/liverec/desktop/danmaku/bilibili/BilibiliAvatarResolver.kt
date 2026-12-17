package com.liverec.desktop.danmaku.bilibili

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.core.Http
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.EmoteImages
import com.liverec.desktop.recorder.RecordingStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * B 站弹幕发送者 UID → 真实头像 URL 批量解析器与持久化索引缓存。
 *
 * 背景：
 * - 历史录播的 `danmaku.jsonl` 仅记录了观众 UID（`i`）未记录头像地址；
 * - 即便新录播的 B 站直播 WebSocket 普通 `DANMU_MSG` 也常省略 `base.face`。
 *
 * 本解析器走 B 站直播官方免登录批量接口 `user/v3/User/getMultiple`（单次最多 50 个 UID，
 * 进程级共享并发上限 2、禁重定向、1 MB 响应上限、412/429 风控自动短路），并将 `uid -> faceUrl`
 * 索引持久化至录制盘同级 `LiveRecDanmakuCache/bilibili_uid_faces.json`，再次打开或导出直接命中磁盘零网络请求；
 * 所有返回 URL 均经官方图床白名单校验。
 */
internal object BilibiliAvatarResolver {

    const val CACHE_FILE_NAME = "bilibili_uid_faces.json"
    const val BATCH_SIZE = 50
    const val MAX_CONCURRENCY = 2
    const val MAX_DISK_ENTRIES = 10_000
    const val MAX_MEMORY_ENTRIES = 12_000
    const val MAX_RESPONSE_BYTES = 1 * 1024 * 1024
    const val POSITIVE_TTL_MILLIS = 7L * 24 * 60 * 60 * 1000
    const val NEGATIVE_TTL_MILLIS = 6L * 60 * 60 * 1000
    const val DEFAULT_BLOCKING_BUDGET_MILLIS = 8_000L

    private const val TAG = "BilibiliAvatarResolver"
    private const val GET_MULTIPLE_URL = "https://api.live.bilibili.com/user/v3/User/getMultiple"
    private val COLLAPSED_SUFFIX_REGEX = Regex("""\s+\(x\d+\)$""")

    data class ClearCacheResult(
        val deletedFiles: Int,
        val deletedBytes: Long,
        val remainingFiles: Int,
        val remainingBytes: Long,
    )

    private data class CacheEntry(
        val faceUrl: String,
        val updatedAtMillis: Long,
    )

    private class RateLimitedException(message: String) : IOException(message)

    @Volatile
    internal var cacheFileOverride: File? = null

    private val diskLock = Any()
    private val fetchGate = Semaphore(MAX_CONCURRENCY)
    private val clearGeneration = AtomicLong(0L)
    private val memory = ConcurrentHashMap<Long, CacheEntry>()

    @Volatile
    private var loadedCachePath: String? = null

    /** 严格禁用重定向，避免带最多 50 个 UID 的查询被劫持或跳转到第三方/明文域。 */
    private val noRedirectClient by lazy {
        Http.emoteClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    fun defaultCacheFile(recordingsRoot: File = RecordingStorage.root()): File =
        cacheFileOverride ?: File(EmoteImages.danmakuCacheRoot(recordingsRoot), CACHE_FILE_NAME)

    /**
     * 收集需要按 UID 补齐头像的 B 站聊天流用户列表：
     * - 跳过 SC（由独立左下角卡片承载）、`uid <= 0`、已有 `userFaceUrl` 及折叠汇总条；
     * - 按发弹幕频次降序（同频次按首次出现先后）截断至 [maxUids]，确保超长录播高频发言观众优先出图。
     */
    fun collectMissingUids(
        items: List<DanmakuItem>,
        maxUids: Int = EmoteImages.MAX_CHAT_AVATAR_URLS,
    ): List<Long> {
        val limit = maxUids.coerceAtLeast(0)
        if (items.isEmpty() || limit == 0) return emptyList()
        val counts = LinkedHashMap<Long, Int>()
        val firstOrder = HashMap<Long, Int>()
        var order = 0
        for (item in items) {
            if (item.kind == DanmakuKind.SUPER_CHAT) continue
            val uid = item.uid
            if (uid <= 0L) continue
            if (!item.userFaceUrl.isNullOrBlank()) continue
            if (COLLAPSED_SUFFIX_REGEX.containsMatchIn(item.text)) continue
            counts[uid] = (counts[uid] ?: 0) + 1
            if (uid !in firstOrder) {
                firstOrder[uid] = order++
            }
        }
        if (counts.isEmpty()) return emptyList()
        if (counts.size <= limit) return counts.keys.toList()
        return counts.entries
            .sortedWith(
                compareByDescending<Map.Entry<Long, Int>> { it.value }
                    .thenBy { firstOrder[it.key] ?: Int.MAX_VALUE },
            )
            .take(limit)
            .map { it.key }
    }

    /** 仅查询当前内存 + 磁盘缓存中尚未过期的 `uid -> 规范化头像 URL`（不发起任何网络请求）。 */
    fun cachedFaceUrls(
        uids: Collection<Long>,
        cacheFile: File = defaultCacheFile(),
        nowMillis: Long = System.currentTimeMillis(),
    ): Map<Long, String> {
        if (uids.isEmpty()) return emptyMap()
        ensureDiskLoaded(cacheFile, nowMillis)
        val out = LinkedHashMap<Long, String>()
        for (uid in uids) {
            if (uid <= 0L) continue
            val entry = memory[uid] ?: continue
            if (!isEntryFresh(entry, nowMillis)) continue
            if (entry.faceUrl.isNotEmpty()) {
                out[uid] = entry.faceUrl
            }
        }
        return out
    }

    /**
     * 批量解析一批 B 站 UID 的真实头像 URL：
     * 1. 先命中内存与本地磁盘索引；
     * 2. 缺失 UID 按 50 个/批走官方 `getMultiple` 接口（进程级并发上限 2，单批异常/超时互相隔离）；
     * 3. 遇到 412/429 风控自动短路后续批次；仅当期间未发生 `clearCache()` 且有新增有效项时原子写回磁盘。
     */
    suspend fun resolveUids(
        uids: Collection<Long>,
        cacheFile: File = defaultCacheFile(),
        nowMillis: Long = System.currentTimeMillis(),
        fetchBatch: suspend (List<Long>) -> String? = ::httpFetchMultiple,
    ): Map<Long, String> {
        val wanted = uids.asSequence().filter { it > 0L }.distinct().toList()
        if (wanted.isEmpty()) return emptyMap()

        val startGen = clearGeneration.get()
        withContext(Dispatchers.IO) { ensureDiskLoaded(cacheFile, nowMillis) }

        val resolved = LinkedHashMap<Long, String>(wanted.size)
        val missing = ArrayList<Long>(wanted.size)
        for (uid in wanted) {
            val entry = memory[uid]
            if (entry != null && isEntryFresh(entry, nowMillis)) {
                if (entry.faceUrl.isNotEmpty()) resolved[uid] = entry.faceUrl
            } else {
                missing += uid
            }
        }
        if (missing.isEmpty()) return resolved

        val fetchedAll = ConcurrentHashMap<Long, CacheEntry>()
        val rateLimited = AtomicBoolean(false)
        val hasPositiveUpdate = AtomicBoolean(false)
        val batches = missing.chunked(BATCH_SIZE)
        try {
            coroutineScope {
                batches.map { batch ->
                    async(Dispatchers.IO) {
                        if (rateLimited.get() || clearGeneration.get() != startGen) return@async
                        fetchGate.withPermit {
                            if (rateLimited.get() || clearGeneration.get() != startGen) return@withPermit
                            val rawJson = try {
                                fetchBatch(batch)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: RateLimitedException) {
                                rateLimited.set(true)
                                AppLog.w(TAG, "B 站批量头像接口触发限流，已暂停本场剩余批次：${e.message}")
                                null
                            } catch (e: Exception) {
                                AppLog.w(TAG, "批量拉取 B 站头像失败（${batch.size} 人）：${e.message}")
                                null
                            } ?: return@withPermit

                            val status = parseMultipleStatus(rawJson)
                            if (status.rateLimited) {
                                rateLimited.set(true)
                                AppLog.w(TAG, "B 站批量头像返回风控码 code=${status.code}，已暂停本场剩余批次")
                                return@withPermit
                            }
                            val parsed = status.faces ?: return@withPermit
                            if (clearGeneration.get() != startGen) return@withPermit

                            for (uid in batch) {
                                val face = parsed[uid].orEmpty()
                                val entry = CacheEntry(face, nowMillis)
                                fetchedAll[uid] = entry
                                if (face.isNotEmpty()) hasPositiveUpdate.set(true)
                                if (clearGeneration.get() == startGen) {
                                    memory[uid] = entry
                                }
                            }
                        }
                    }
                }.awaitAll()
            }
        } finally {
            if (hasPositiveUpdate.get() && clearGeneration.get() == startGen) {
                withContext(Dispatchers.IO) {
                    if (clearGeneration.get() == startGen) {
                        trimMemoryIfNeeded(nowMillis)
                        persistDiskCache(cacheFile, nowMillis, expectedGen = startGen)
                    }
                }
            }
        }

        fetchedAll.forEach { (uid, entry) ->
            if (entry.faceUrl.isNotEmpty()) resolved[uid] = entry.faceUrl
        }
        AppLog.i(
            TAG,
            "B 站头像 UID 解析：请求 ${wanted.size} 人，缓存命中 ${wanted.size - missing.size}，" +
                "网络补齐 ${fetchedAll.values.count { it.faceUrl.isNotEmpty() }}，有效合计 ${resolved.size}",
        )
        return resolved
    }

    /** 同步预算内批量解析，供硬压制导出线程调用（断网或超时自动按已得结果继续，绝不卡死导出）。 */
    fun resolveUidsBlocking(
        uids: Collection<Long>,
        cacheFile: File = defaultCacheFile(),
        budgetMillis: Long = DEFAULT_BLOCKING_BUDGET_MILLIS,
        fetchBatch: suspend (List<Long>) -> String? = ::httpFetchMultiple,
    ): Map<Long, String> {
        val wanted = uids.asSequence().filter { it > 0L }.distinct().toList()
        if (wanted.isEmpty()) return emptyMap()
        val now = System.currentTimeMillis()
        val cached = cachedFaceUrls(wanted, cacheFile, nowMillis = now)
        if (cached.size >= wanted.size || budgetMillis <= 50L) return cached
        val resolved = runBlocking {
            withTimeoutOrNull(budgetMillis.coerceAtLeast(200L)) {
                resolveUids(wanted, cacheFile = cacheFile, nowMillis = now, fetchBatch = fetchBatch)
            }
        }
        return resolved ?: cachedFaceUrls(wanted, cacheFile, nowMillis = now)
    }

    private data class MultipleStatus(
        val code: Int,
        val rateLimited: Boolean,
        val faces: Map<Long, String>?,
    )

    private fun parseMultipleStatus(rawJson: String): MultipleStatus {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return MultipleStatus(-1, false, null)
        val code = root.optInt("code", -1)
        if (code == -412 || code == -799 || code == 412 || code == 429) {
            return MultipleStatus(code, rateLimited = true, faces = null)
        }
        if (code != 0) return MultipleStatus(code, rateLimited = false, faces = null)
        val data = root.optJSONObject("data") ?: return MultipleStatus(0, rateLimited = false, faces = emptyMap())
        val out = LinkedHashMap<Long, String>()
        val keys = data.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val uid = key.toLongOrNull()?.takeIf { it > 0L } ?: continue
            val info = data.optJSONObject(key)?.optJSONObject("info") ?: continue
            val rawFace = info.optString("face", "").trim()
            if (rawFace.isEmpty()) continue
            val normalized = EmoteImages.normalizeAvatarUrl(rawFace) ?: continue
            out[uid] = normalized
        }
        return MultipleStatus(0, rateLimited = false, faces = out)
    }

    /** 解析 `user/v3/User/getMultiple` 返回 JSON，提取经官方图床白名单归一后的 `uid -> https faceUrl`。 */
    internal fun parseMultipleResponse(rawJson: String): Map<Long, String>? =
        parseMultipleStatus(rawJson).faces

    /** 统计本地 UID 映射缓存文件体积（0 表示不存在）。 */
    fun cacheFileBytes(recordingsRoot: File = RecordingStorage.root()): Long {
        val file = defaultCacheFile(recordingsRoot)
        return if (file.isFile) file.length().coerceAtLeast(0L) else 0L
    }

    /** 清空内存与磁盘上的 UID → 头像映射缓存（递增代数防止在途请求回写，失败时准确上报残留体积）。 */
    fun clearCache(recordingsRoot: File = RecordingStorage.root()): ClearCacheResult {
        synchronized(diskLock) {
            clearGeneration.incrementAndGet()
            memory.clear()
            loadedCachePath = null
            val file = defaultCacheFile(recordingsRoot)
            if (!file.isFile) return ClearCacheResult(0, 0L, 0, 0L)
            val bytes = file.length().coerceAtLeast(0L)
            return if (runCatching { file.delete() }.getOrDefault(false)) {
                ClearCacheResult(deletedFiles = 1, deletedBytes = bytes, remainingFiles = 0, remainingBytes = 0L)
            } else {
                ClearCacheResult(deletedFiles = 0, deletedBytes = 0L, remainingFiles = 1, remainingBytes = bytes)
            }
        }
    }

    private fun isEntryFresh(entry: CacheEntry, nowMillis: Long): Boolean {
        val ttl = if (entry.faceUrl.isNotEmpty()) POSITIVE_TTL_MILLIS else NEGATIVE_TTL_MILLIS
        return entry.updatedAtMillis > 0L && nowMillis - entry.updatedAtMillis in 0L until ttl
    }

    private fun trimMemoryIfNeeded(nowMillis: Long) {
        if (memory.size <= MAX_MEMORY_ENTRIES) return
        val iter = memory.entries.iterator()
        while (iter.hasNext()) {
            if (!isEntryFresh(iter.next().value, nowMillis)) iter.remove()
        }
        if (memory.size <= MAX_MEMORY_ENTRIES) return
        val toDrop = memory.entries
            .sortedBy { it.value.updatedAtMillis }
            .take(memory.size - MAX_DISK_ENTRIES)
        toDrop.forEach { memory.remove(it.key, it.value) }
    }

    private fun ensureDiskLoaded(cacheFile: File, nowMillis: Long) {
        val absPath = cacheFile.absolutePath
        if (loadedCachePath == absPath) return
        synchronized(diskLock) {
            if (loadedCachePath == absPath) return
            memory.clear()
            if (cacheFile.isFile && cacheFile.length() in 1L..(16L * 1024 * 1024)) {
                runCatching {
                    val root = JSONObject(cacheFile.readText(Charsets.UTF_8))
                    val entries = root.optJSONObject("entries") ?: return@runCatching
                    val keys = entries.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val uid = key.toLongOrNull()?.takeIf { it > 0L } ?: continue
                        val obj = entries.optJSONObject(key) ?: continue
                        val updatedAt = obj.optLong("t", 0L)
                        val rawUrl = obj.optString("u", "")
                        val normalized = if (rawUrl.isEmpty()) "" else (EmoteImages.normalizeAvatarUrl(rawUrl) ?: continue)
                        val entry = CacheEntry(normalized, updatedAt)
                        if (isEntryFresh(entry, nowMillis)) {
                            memory[uid] = entry
                        }
                    }
                }.onFailure {
                    AppLog.w(TAG, "读取 B 站头像索引缓存失败，已忽略重建：${it.message}")
                }
            }
            loadedCachePath = absPath
        }
    }

    private fun persistDiskCache(cacheFile: File, nowMillis: Long, expectedGen: Long) {
        synchronized(diskLock) {
            if (clearGeneration.get() != expectedGen) return
            val fresh = memory.entries
                .asSequence()
                .filter { (_, entry) -> entry.faceUrl.isNotEmpty() && isEntryFresh(entry, nowMillis) }
                .sortedByDescending { it.value.updatedAtMillis }
                .take(MAX_DISK_ENTRIES)
                .toList()
            val entriesObj = JSONObject()
            for ((uid, entry) in fresh) {
                entriesObj.put(
                    uid.toString(),
                    JSONObject()
                        .put("u", entry.faceUrl)
                        .put("t", entry.updatedAtMillis),
                )
            }
            val payload = JSONObject()
                .put("v", 1)
                .put("entries", entriesObj)
                .toString()
            val parent = cacheFile.parentFile
            if (parent != null && !parent.exists()) {
                runCatching { parent.mkdirs() }
            }
            val tmp = runCatching { File.createTempFile(CACHE_FILE_NAME + ".", ".tmp", parent) }.getOrNull() ?: return
            try {
                tmp.writeText(payload, Charsets.UTF_8)
                AtomicFiles.promoteTemp(tmp, cacheFile, replaceExisting = true)
            } catch (e: Exception) {
                AppLog.w(TAG, "写入 B 站头像索引缓存失败：${e.message}")
            } finally {
                runCatching { if (tmp.exists()) tmp.delete() }
            }
        }
    }

    internal fun buildMultipleUrl(uids: List<Long>): String {
        val qs = uids.joinToString("&") { "uids[]=$it" }
        return "$GET_MULTIPLE_URL?$qs&attributes[]=info"
    }

    private suspend fun httpFetchMultiple(uids: List<Long>): String? {
        if (uids.isEmpty()) return null
        val url = buildMultipleUrl(uids)
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", Http.DESKTOP_UA)
            .header("Referer", "https://live.bilibili.com/")
            .header("Accept", "application/json, text/plain, */*")
            .build()
        val call = noRedirectClient.newCall(req)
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
                        val bodyText = response.use { res ->
                            if (res.code == 412 || res.code == 429) {
                                throw RateLimitedException("HTTP ${res.code}")
                            }
                            if (!res.isSuccessful) {
                                AppLog.w(TAG, "B 站批量头像接口返回 HTTP ${res.code}")
                                return@use null
                            }
                            val body = res.body ?: return@use null
                            val declaredLen = body.contentLength()
                            if (declaredLen > MAX_RESPONSE_BYTES) {
                                AppLog.w(TAG, "B 站批量头像响应体积超限（$declaredLen 字节）")
                                return@use null
                            }
                            val bytes = readBoundedUtf8Bytes(body.byteStream(), MAX_RESPONSE_BYTES)
                            if (bytes == null) {
                                AppLog.w(TAG, "B 站批量头像响应流读取超限（>${MAX_RESPONSE_BYTES} 字节）")
                                return@use null
                            }
                            String(bytes, Charsets.UTF_8)
                        }
                        if (cont.isActive) cont.resume(bodyText)
                    } catch (e: Exception) {
                        if (canceledByCoroutine.get() || !cont.isActive) return
                        cont.resumeWithException(e)
                    }
                }
            })
        }
    }

    private fun readBoundedUtf8Bytes(input: java.io.InputStream, maxBytes: Int): ByteArray? {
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
}
