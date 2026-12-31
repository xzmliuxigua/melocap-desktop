package com.liverec.desktop.danmaku

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.platform.PlatformId
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStreamWriter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * 一场录制的弹幕落盘。录制期只写这一个文件，ASS/XML 一律等录完再生成。
 *
 * ## 文件格式：JSONL
 * 逐行追加写入，最后一行截断只损失一条，其余完好。
 *
 * 字段编码：
 * - t: 相对开录毫秒偏移
 * - x: 弹幕正文
 * - u: 用户名
 * - i: 用户UID
 * - k: 种类 key
 * - m: 粉丝勋章名
 * - l: 粉丝勋章等级
 * - p: 价格
 * - e: 表情 Map
 * - g: 结构化礼物元数据（可选）
 * - face: 用户头像 URL（可选）
 */
class DanmakuStore private constructor(private val file: File) {

    private val lock = Any()
    private val storeKey: File = normalizeKey(file)
    private val fileOutput: FileOutputStream
    private val out: BufferedWriter
    private var closed = false
    private var lastFlushAtMillis = 0L
    private var lastSyncAt = System.currentTimeMillis()
    private var lastSyncedCount = 0L
    private var dirtySinceFlush = false

    var count: Long = 0L
        private set

    var emoteCount: Long = 0L
        private set

    var giftCount: Long = 0L
        private set

    init {
        file.parentFile?.mkdirs()
        fileOutput = FileOutputStream(file, true)
        out = BufferedWriter(
            OutputStreamWriter(fileOutput, Charsets.UTF_8),
            BUFFER_CHARS,
        )
        registerActiveStore(storeKey, this)
    }

    fun append(item: DanmakuItem) {
        synchronized(lock) {
            if (closed) return
            val json = encodeItem(item)
            try {
                out.write(json.toString())
                out.write("\n")
                count++
                if (item.emotes.isNotEmpty()) emoteCount++
                if (item.isGiftBannerEvent()) giftCount++
                dirtySinceFlush = true
                val now = System.currentTimeMillis()
                val highPriority = item.kind == DanmakuKind.SUPER_CHAT ||
                    item.kind == DanmakuKind.GIFT ||
                    item.kind == DanmakuKind.MEMBER
                if (highPriority || lastFlushAtMillis == 0L || now - lastFlushAtMillis >= FLUSH_INTERVAL_MILLIS) {
                    out.flush()
                    dirtySinceFlush = false
                    lastFlushAtMillis = now
                }
            } catch (e: IOException) {
                AppLog.w(TAG, "弹幕写入失败：${e.message}", e)
            }
        }
    }

    /** 显式将内存缓冲刷入操作系统页缓存，确保并发读取可见。 */
    fun flush() {
        synchronized(lock) {
            if (closed || !dirtySinceFlush) return
            try {
                out.flush()
                dirtySinceFlush = false
                lastFlushAtMillis = System.currentTimeMillis()
            } catch (e: IOException) {
                AppLog.w(TAG, "弹幕 flush 失败：${e.message}", e)
            }
        }
    }

    private fun flushIfIdleDirty(now: Long) {
        synchronized(lock) {
            if (closed || !dirtySinceFlush) return
            if (now - lastFlushAtMillis < FLUSH_INTERVAL_MILLIS) return
            try {
                out.flush()
                dirtySinceFlush = false
                lastFlushAtMillis = now
            } catch (e: IOException) {
                AppLog.w(TAG, "弹幕定时 flush 失败：${e.message}", e)
            }
        }
    }

    fun syncIfDue(): Boolean {
        synchronized(lock) {
            if (closed) return false
            val now = System.currentTimeMillis()
            if (now - lastSyncAt < SYNC_INTERVAL_MILLIS) return false
            lastSyncAt = now
            if (count == lastSyncedCount && !dirtySinceFlush) return false
            return flushAndSync()
        }
    }

    fun finish(): File? {
        synchronized(lock) {
            if (closed) return null
            closed = true
            try {
                flushAndSync()
            } finally {
                runCatching { out.close() }
                runCatching { fileOutput.close() }
                unregisterActiveStore(storeKey, this)
            }
            return if (count > 0) file else null
        }
    }

    fun abandon() {
        synchronized(lock) {
            if (closed) return
            closed = true
            try {
                flushAndSync()
            } finally {
                runCatching { out.close() }
                runCatching { fileOutput.close() }
                unregisterActiveStore(storeKey, this)
            }
        }
    }

    private fun flushAndSync(): Boolean = try {
        out.flush()
        dirtySinceFlush = false
        lastFlushAtMillis = System.currentTimeMillis()
        fileOutput.fd.sync()
        lastSyncedCount = count
        true
    } catch (e: IOException) {
        AppLog.w(TAG, "弹幕 sync 失败：${e.message}", e)
        false
    }

    companion object {
        private const val TAG = "DanmakuStore"
        private const val BUFFER_CHARS = 64 * 1024
        private const val FLUSH_INTERVAL_MILLIS = 1_000L
        private const val PERIODIC_FLUSH_MILLIS = 1_500L
        private const val SYNC_INTERVAL_MILLIS = 5_000L

        const val FILE_NAME = "danmaku.jsonl"

        private val activeStores = ConcurrentHashMap<File, DanmakuStore>()
        private val periodicLock = Any()
        private var flushScheduler: ScheduledExecutorService? = null
        private var flushTask: ScheduledFuture<*>? = null

        private fun normalizeKey(file: File): File =
            file.absoluteFile.toPath().normalize().toFile()

        private fun registerActiveStore(key: File, store: DanmakuStore) {
            activeStores[key] = store
            synchronized(periodicLock) {
                if (flushTask == null) {
                    val scheduler = flushScheduler ?: Executors.newSingleThreadScheduledExecutor { runnable ->
                        Thread(runnable, "LiveRec-Danmaku-Flush").apply { isDaemon = true }
                    }.also { flushScheduler = it }
                    flushTask = scheduler.scheduleWithFixedDelay(
                        ::flushAllActiveStores,
                        PERIODIC_FLUSH_MILLIS,
                        PERIODIC_FLUSH_MILLIS,
                        TimeUnit.MILLISECONDS,
                    )
                }
            }
        }

        private fun unregisterActiveStore(key: File, store: DanmakuStore) {
            activeStores.remove(key, store)
            synchronized(periodicLock) {
                if (activeStores.isEmpty()) {
                    flushTask?.cancel(false)
                    flushTask = null
                }
            }
        }

        private fun flushAllActiveStores() {
            val now = System.currentTimeMillis()
            for (store in activeStores.values) {
                runCatching { store.flushIfIdleDirty(now) }
            }
        }

        private fun flushActiveStoreIfOpen(file: File) {
            activeStores[normalizeKey(file)]?.flush()
        }

        fun open(sessionDir: File): DanmakuStore = DanmakuStore(fileOf(sessionDir))

        fun fileOf(sessionDir: File): File = File(sessionDir, FILE_NAME)

        fun writeAll(targetFile: File, items: List<DanmakuItem>): Boolean {
            if (items.isEmpty()) return false
            val parent = targetFile.absoluteFile.parentFile
            if (parent != null && !parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
                throw IOException("无法创建弹幕父目录：${parent.absolutePath}")
            }
            val content = items.joinToString(separator = "\n", postfix = "\n") { encodeItem(it).toString() }
            com.liverec.desktop.core.AtomicFiles.writeTextAtomic(
                targetFile,
                content,
                Charsets.UTF_8,
                sync = true,
            )
            return true
        }

        private fun encodeItem(item: DanmakuItem): JSONObject = JSONObject().apply {
            put("t", item.atMillis)
            put("x", item.text)
            put("u", item.user)
            put("i", item.uid)
            put("k", item.kind.key)
            if (item.medalName != null) put("m", item.medalName)
            if (item.medalLevel > 0) put("l", item.medalLevel)
            if (item.price != 0) put("p", item.price)
            if (item.holdMillis > 0L) put("h", item.holdMillis)
            if (item.emotes.isNotEmpty()) put("e", encodeEmotes(item.emotes))
            item.gift?.let { put("g", encodeGift(it)) }
            item.userFaceUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { put("face", it) }
        }

        fun hasDanmaku(sessionDir: File): Boolean {
            val file = fileOf(sessionDir)
            flushActiveStoreIfOpen(file)
            return file.isFile && file.length() > 0
        }

        /** 是否包含醒目留言（Super Chat）。快速流式扫描，不解析全量 JSON。 */
        fun hasSuperChat(sessionDir: File): Boolean {
            val file = fileOf(sessionDir)
            flushActiveStoreIfOpen(file)
            if (!file.isFile || file.length() <= 0L) return false
            return try {
                file.useLines { lines ->
                    lines.any { it.contains("\"k\":\"super_chat\"") || it.contains("\"k\":\"sc\"") }
                }
            } catch (_: IOException) {
                false
            }
        }

        /** 先按种类快筛，再只解析候选行；旧礼物由会话平台兜底，其他平台元数据不会误判。 */
        fun hasGiftBanners(sessionDir: File, platform: PlatformId? = null): Boolean {
            val file = fileOf(sessionDir)
            flushActiveStoreIfOpen(file)
            if (!file.isFile || file.length() <= 0L) return false
            return try {
                file.useLines { lines ->
                    lines.any { line ->
                        (line.contains("\"k\":\"gift\"") || line.contains("\"k\":\"member\"")) &&
                            parseLine(line)?.isGiftBannerEvent(platform) == true
                    }
                }
            } catch (e: IOException) {
                AppLog.w(TAG, "礼物横幅读取失败：${e.message}", e)
                false
            }
        }

        fun read(sessionDir: File): List<DanmakuItem> {
            val file = fileOf(sessionDir)
            flushActiveStoreIfOpen(file)
            if (!file.isFile) return emptyList()
            return try {
                file.useLines { lines ->
                    lines.mapNotNull(::parseLine).toList()
                }
            } catch (e: IOException) {
                AppLog.w(TAG, "弹幕读取失败：${e.message}", e)
                emptyList()
            }
        }

        private fun parseLine(line: String): DanmakuItem? {
            if (line.isBlank()) return null
            return try {
                val o = JSONObject(line)
                DanmakuItem(
                    atMillis = o.optLong("t", 0L),
                    text = o.optString("x", ""),
                    user = o.optString("u", ""),
                    uid = o.optLong("i", 0L),
                    kind = DanmakuKind.fromKey(o.optString("k", "")),
                    medalName = o.optString("m", "").takeIf { it.isNotEmpty() },
                    medalLevel = o.optInt("l", 0),
                    price = o.optInt("p", 0),
                    emotes = decodeEmotes(o),
                    holdMillis = o.optLong("h", 0L),
                    gift = o.optJSONObject("g")?.let(::decodeGift),
                    userFaceUrl = if (o.isNull("face")) null else o.optString("face", "").trim().takeIf { it.isNotEmpty() },
                )
            } catch (e: Exception) {
                null
            }
        }

        private fun encodeGift(gift: GiftMeta): JSONObject = JSONObject().apply {
            if (gift.sourcePlatform.isNotEmpty()) put("sp", gift.sourcePlatform)
            if (gift.giftId != 0) put("id", gift.giftId)
            if (gift.giftName.isNotEmpty()) put("n", gift.giftName)
            if (gift.count != 1) put("c", gift.count)
            if (gift.coinType.isNotEmpty()) put("ct", gift.coinType)
            if (gift.totalCoin != 0) put("tc", gift.totalCoin)
            gift.comboId?.let { put("cb", it) }
            gift.iconUrl?.let { put("ic", it) }
            if (gift.guardLevel != 0) put("gl", gift.guardLevel)
            gift.blindBoxName?.let { put("bn", it) }
            if (gift.blindBoxPriceCoin != 0) put("bp", gift.blindBoxPriceCoin)
        }

        private fun decodeGift(gift: JSONObject): GiftMeta = GiftMeta(
            sourcePlatform = gift.optString("sp", ""),
            giftId = gift.optInt("id", 0),
            giftName = gift.optString("n", ""),
            count = gift.optInt("c", 1),
            coinType = gift.optString("ct", ""),
            totalCoin = gift.optInt("tc", 0),
            comboId = if (gift.isNull("cb")) null else gift.optString("cb", ""),
            iconUrl = if (gift.isNull("ic")) null else gift.optString("ic", ""),
            guardLevel = gift.optInt("gl", 0),
            blindBoxName = if (gift.isNull("bn")) null else gift.optString("bn", ""),
            blindBoxPriceCoin = gift.optInt("bp", 0),
        )

        private fun encodeEmotes(emotes: Map<String, EmoteSpec>): JSONObject {
            val out = JSONObject()
            emotes.forEach { (token, spec) ->
                out.put(token, JSONObject().apply {
                    put("u", spec.url)
                    if (spec.descript.isNotEmpty() && spec.descript != token) put("d", spec.descript)
                })
            }
            return out
        }

        private fun decodeEmotes(o: JSONObject): Map<String, EmoteSpec> {
            val e = o.optJSONObject("e") ?: return emptyMap()
            if (e.length() == 0) return emptyMap()
            val out = LinkedHashMap<String, EmoteSpec>(e.length())
            val keys = e.keys()
            while (keys.hasNext()) {
                val token = keys.next()
                val entry = e.optJSONObject(token) ?: continue
                val url = entry.optString("u", "").trim()
                if (url.isEmpty()) continue
                out[token] = EmoteSpec(url = url, descript = entry.optString("d", "").ifEmpty { token })
            }
            return out
        }
    }
}
