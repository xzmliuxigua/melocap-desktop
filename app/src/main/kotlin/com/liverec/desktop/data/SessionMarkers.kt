package com.liverec.desktop.data

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.postprocess.MediaTimelineMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

enum class MarkerSource(val key: String, val displayLabel: String) {
    LIVE("live", "直播打点"),
    PLAYBACK("playback", "播放书签"),
    AUTO_PEAK("auto_peak", "高能峰值");

    companion object {
        fun fromKey(raw: String?): MarkerSource = when (raw?.trim()?.lowercase(Locale.ROOT)) {
            "live" -> LIVE
            "playback" -> PLAYBACK
            "auto_peak" -> AUTO_PEAK
            else -> LIVE
        }
    }
}

/**
 * 录制场次内的时间点标签，持久化在 `sessionDir/markers.json`。
 *
 * [positionMillis] 始终对齐整场录制视频的连续输出时间轴（与 `SessionMeta.segments`
 * 及 `danmaku.jsonl` / `subtitles.jsonl` 同源），跨分段与重连不随系统墙钟漂移。
 */
data class SessionMarker(
    val id: String = UUID.randomUUID().toString(),
    val positionMillis: Long,
    val label: String,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val source: MarkerSource = MarkerSource.LIVE,
) {
    /** 仅用户主动创建或编辑升级的书签享受回放清理硬保护；自动峰值书签不阻断淘汰。 */
    val isManualUserMarker: Boolean get() = source != MarkerSource.AUTO_PEAK
}

data class AddMarkerOutcome(
    val marker: SessionMarker,
    val markers: List<SessionMarker>,
    val added: Boolean,
)

data class MarkerMutationResult(
    val target: SessionMarker?,
    val markers: List<SessionMarker>,
)

object SessionMarkerStore {

    private const val TAG = "SessionMarkerStore"
    const val FILE_NAME = "markers.json"
    private const val VERSION = 1
    private val DEFAULT_LABEL_REGEX = Regex("""^标记\s*#?(\d+)$""")

    private val dirLocks = ConcurrentHashMap<String, Any>()
    private val queueLock = Any()
    private val pendingJobs = mutableMapOf<String, Job>()
    private var queueClosed = false
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    fun fileIn(sessionDir: File): File = File(sessionDir, FILE_NAME)

    fun read(sessionDir: File): List<SessionMarker> = synchronized(lockFor(sessionDir)) {
        readInternal(sessionDir)
    }

    fun hasManualUserMarkersFailClosed(sessionDir: File): Boolean = try {
        val key = keyOf(sessionDir)
        val path = fileIn(sessionDir).toPath()
        // notExists 只在确认缺失时为 true，权限错误不能当成没有书签。
        if (!hasPendingWrite(key) && Files.notExists(path, LinkOption.NOFOLLOW_LINKS) && !hasPendingWrite(key)) {
            false
        } else {
            synchronized(lockFor(sessionDir)) {
                val pending = hasPendingWrite(key)
                val markers = readForMutation(sessionDir, allowMissing = false)
                markers.any { it.isManualUserMarker } || pending || hasPendingWrite(key)
            }
        }
    } catch (e: Exception) {
        AppLog.w(TAG, "无法确认 ${sessionDir.name}/$FILE_NAME 的书签保护状态：${e.message}", e)
        true
    }

    private fun hasPendingWrite(key: String): Boolean = synchronized(queueLock) { pendingJobs[key] != null }

    internal fun <T> withSessionMarkerLock(sessionDir: File, block: () -> T): T =
        synchronized(lockFor(sessionDir), block)

    internal fun writeForImport(sessionDir: File, markers: List<SessionMarker>): Boolean = try {
        AtomicFiles.writeTextAtomic(fileIn(sessionDir), encode(markers), sync = true)
        true
    } catch (e: Exception) {
        AppLog.w(TAG, "归档回放时写入 ${sessionDir.name}/$FILE_NAME 失败：${e.message}", e)
        false
    }

    internal fun notifyChanged() {
        _revision.update { it + 1L }
    }

    fun write(sessionDir: File, markers: List<SessionMarker>): List<SessionMarker> =
        synchronized(lockFor(sessionDir)) {
            readForMutation(sessionDir)
            writeInternal(sessionDir, markers)
        }

    fun add(
        sessionDir: File,
        positionMillis: Long,
        label: String? = null,
        source: MarkerSource = MarkerSource.LIVE,
        minIntervalMs: Long = 0L,
        createdAtMillis: Long = System.currentTimeMillis(),
    ): AddMarkerOutcome = synchronized(lockFor(sessionDir)) {
        val current = readForMutation(sessionDir)
        val safePos = positionMillis.coerceAtLeast(0L)
        if (minIntervalMs > 0L) {
            val duplicate = current.firstOrNull {
                (source == MarkerSource.AUTO_PEAK || it.isManualUserMarker) &&
                    abs(it.positionMillis - safePos) < minIntervalMs
            }
            if (duplicate != null) {
                return AddMarkerOutcome(marker = duplicate, markers = current, added = false)
            }
        }
        val effectiveLabel = label?.trim()?.takeIf { it.isNotEmpty() } ?: nextDefaultLabel(current)
        val created = SessionMarker(
            id = UUID.randomUUID().toString(),
            positionMillis = safePos,
            label = effectiveLabel,
            createdAtMillis = createdAtMillis.coerceAtLeast(0L),
            source = source,
        )
        val updated = writeInternal(sessionDir, current + created)
        AddMarkerOutcome(marker = created, markers = updated, added = true)
    }

    fun upsert(sessionDir: File, marker: SessionMarker): List<SessionMarker> =
        synchronized(lockFor(sessionDir)) {
            val current = readForMutation(sessionDir)
            val safePos = marker.positionMillis.coerceAtLeast(0L)
            val safeLabel = marker.label.trim().ifEmpty { nextDefaultLabel(current) }
            val normalized = marker.copy(
                id = marker.id.trim().ifEmpty { UUID.randomUUID().toString() },
                positionMillis = safePos,
                label = safeLabel,
                createdAtMillis = marker.createdAtMillis.coerceAtLeast(0L),
            )
            val filtered = current.filterNot { it.id == normalized.id }
            writeInternal(sessionDir, filtered + normalized)
        }

    fun rename(sessionDir: File, id: String, newLabel: String): MarkerMutationResult =
        synchronized(lockFor(sessionDir)) {
            val trimmed = newLabel.trim()
            val current = readForMutation(sessionDir)
            if (trimmed.isEmpty()) return MarkerMutationResult(null, current)
            val index = current.indexOfFirst { it.id == id }
            if (index < 0) return MarkerMutationResult(null, current)
            val existing = current[index]
            if (trimmed == existing.label) return MarkerMutationResult(target = existing, markers = current)
            val nextSource = if (existing.source == MarkerSource.AUTO_PEAK) {
                MarkerSource.PLAYBACK
            } else {
                existing.source
            }
            val updatedItem = existing.copy(label = trimmed, source = nextSource)
            val updatedList = current.toMutableList().apply { this[index] = updatedItem }
            val saved = writeInternal(sessionDir, updatedList)
            MarkerMutationResult(target = updatedItem, markers = saved)
        }

    fun remove(sessionDir: File, id: String): MarkerMutationResult =
        synchronized(lockFor(sessionDir)) {
            val current = readForMutation(sessionDir)
            val existing = current.firstOrNull { it.id == id } ?: return MarkerMutationResult(null, current)
            val saved = writeInternal(sessionDir, current.filterNot { it.id == id }, requireExistingForDelete = true)
            MarkerMutationResult(target = existing, markers = saved)
        }

    /** 独立 IO 工作者按场次 FIFO 处理；取消等待者不取消已登记的写盘。 */
    fun <T> submit(sessionDir: File, block: () -> T): Deferred<T> {
        val key = keyOf(sessionDir)
        val result = CompletableDeferred<T>()
        synchronized(queueLock) {
            if (queueClosed) {
                result.completeExceptionally(IOException("应用正在退出，不再接收新的标签写入"))
                return result
            }
            val prev = pendingJobs[key]
            val job = ioScope.launch {
                prev?.join()
                try {
                    result.complete(block())
                } catch (e: CancellationException) {
                    result.cancel(e)
                    throw e
                } catch (e: Exception) {
                    result.completeExceptionally(e)
                }
            }
            pendingJobs[key] = job
            job.invokeOnCompletion { cause ->
                if (cause != null) result.completeExceptionally(cause)
                synchronized(queueLock) {
                    if (pendingJobs[key] === job) pendingJobs.remove(key)
                }
            }
        }
        return result
    }

    fun enqueue(sessionDir: File, block: () -> Unit): Job = submit(sessionDir) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "异步落盘标签失败（${sessionDir.name}）：${e.message}", e)
        }
    }

    suspend fun flush(sessionDir: File) {
        val key = keyOf(sessionDir)
        val job = synchronized(queueLock) { pendingJobs[key] }
        job?.join()
    }

    /** 退出时封闭入口，再限时等待各场次已经提交的写盘任务。 */
    internal suspend fun flushAll(timeoutMillis: Long) {
        val jobs = synchronized(queueLock) {
            queueClosed = true
            pendingJobs.values.toList()
        }
        kotlinx.coroutines.withTimeout(timeoutMillis) {
            for (job in jobs) job.join()
        }
    }

    internal fun nextDefaultLabel(existing: List<SessionMarker>): String {
        val manual = existing.filter { it.isManualUserMarker }
        val maxIndex = manual.mapNotNull { marker ->
            DEFAULT_LABEL_REGEX.matchEntire(marker.label.trim())?.groupValues?.getOrNull(1)?.toIntOrNull()
        }.maxOrNull() ?: 0
        val next = maxOf(maxIndex + 1, manual.size + 1)
        return "标记 #$next"
    }

    internal fun encode(markers: List<SessionMarker>): String {
        val sorted = normalize(markers)
        val root = JSONObject().apply {
            put("version", VERSION)
            put(
                "markers",
                JSONArray().apply {
                    sorted.forEach { marker ->
                        put(
                            JSONObject().apply {
                                put("id", marker.id)
                                put("positionMillis", marker.positionMillis)
                                put("label", marker.label)
                                put("createdAtMillis", marker.createdAtMillis)
                                put("source", marker.source.key)
                            },
                        )
                    }
                },
            )
        }
        return root.toString(2)
    }

    internal fun decode(raw: String): List<SessionMarker> {
        val cleaned = raw.trimStart('\uFEFF').trim()
        if (cleaned.isEmpty()) return emptyList()
        val array = if (cleaned.startsWith("[")) {
            JSONArray(cleaned)
        } else {
            JSONObject(cleaned).optJSONArray("markers") ?: return emptyList()
        }
        val out = ArrayList<SessionMarker>(array.length())
        val seenIds = HashSet<String>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            if (!obj.has("positionMillis")) continue
            val pos = obj.optLong("positionMillis", -1L)
            if (pos < 0L) continue
            val id = obj.optString("id").trim().ifEmpty { UUID.randomUUID().toString() }
            if (!seenIds.add(id)) continue
            val label = obj.optString("label").trim().ifEmpty { formatMarkerClock(pos) }
            val createdAt = obj.optLong("createdAtMillis", 0L).coerceAtLeast(0L)
            val source = MarkerSource.fromKey(obj.optString("source"))
            out += SessionMarker(
                id = id,
                positionMillis = pos,
                label = label,
                createdAtMillis = createdAt,
                source = source,
            )
        }
        return out.sortedWith(compareBy<SessionMarker> { it.positionMillis }.thenBy { it.createdAtMillis })
    }

    private fun readInternal(sessionDir: File): List<SessionMarker> {
        val file = fileIn(sessionDir)
        return try {
            if (!file.isFile || file.length() == 0L) emptyList() else decode(file.readText(Charsets.UTF_8))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "读取 ${sessionDir.name}/$FILE_NAME 失败：${e.message}")
            emptyList()
        }
    }

    private fun readForMutation(sessionDir: File, allowMissing: Boolean = true): List<SessionMarker> = markerIo(sessionDir) {
        requireSessionDirectory(sessionDir)
        val path = fileIn(sessionDir).toPath()
        val attrs = try {
            Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        } catch (e: NoSuchFileException) {
            if (!allowMissing) throw e
            return@markerIo emptyList()
        }
        if (!attrs.isRegularFile) throw IOException("标签路径不是普通文件：$path")

        val raw = Files.readString(path, Charsets.UTF_8).removePrefix("\uFEFF")
        StrictJsonSyntax(raw).validate()
        val array = if (raw.trimStart().startsWith("[")) {
            JSONArray(raw)
        } else {
            val root = JSONObject(raw)
            if (root.has("version") && root.opt("version") != VERSION) throw IOException("不支持的标签文件版本")
            root.getJSONArray("markers")
        }
        val seen = HashSet<String>()
        val markers = ArrayList<SessionMarker>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            val id = obj.getString("id").trim()
            if (id.isBlank() || !seen.add(id)) throw IOException("无效或重复的标签 ID（第 ${i + 1} 项）")
            val position = nonnegativeMillis(obj, "positionMillis")
            val label = if (obj.has("label")) obj.getString("label").trim() else ""
            val createdAt = if (obj.has("createdAtMillis")) nonnegativeMillis(obj, "createdAtMillis") else 0L
            val source = if (obj.has("source")) {
                val key = obj.getString("source").trim().lowercase(Locale.ROOT)
                MarkerSource.entries.firstOrNull { it.key == key } ?: throw IOException("未知标签来源：$key")
            } else MarkerSource.LIVE
            markers += SessionMarker(id, position, label.ifEmpty { formatMarkerClock(position) }, createdAt, source)
        }
        markers.sortedWith(compareBy<SessionMarker> { it.positionMillis }.thenBy { it.createdAtMillis })
    }

    private fun nonnegativeMillis(obj: JSONObject, field: String): Long = when (val value = obj.opt(field)) {
        is Int -> value.toLong()
        is Long -> value
        else -> throw IOException("标签的 $field 不是有效整数")
    }.also { if (it < 0) throw IOException("标签的 $field 不能为负数") }

    private fun requireSessionDirectory(sessionDir: File) {
        if (!Files.isDirectory(sessionDir.toPath())) throw IOException("录制目录不存在或不可访问：${sessionDir.absolutePath}")
    }

    private inline fun <T> markerIo(sessionDir: File, block: () -> T): T = try {
        block()
    } catch (e: JSONException) {
        throw IOException("无法读取或编码 ${sessionDir.name}/$FILE_NAME", e)
    } catch (e: SecurityException) {
        throw IOException("无法访问 ${sessionDir.name}/$FILE_NAME", e)
    } catch (e: InvalidPathException) {
        throw IOException("标签路径无效：${sessionDir.name}/$FILE_NAME", e)
    }

    private fun writeInternal(
        sessionDir: File,
        markers: List<SessionMarker>,
        requireExistingForDelete: Boolean = false,
    ): List<SessionMarker> = markerIo(sessionDir) {
        val normalized = normalize(markers)
        val target = fileIn(sessionDir)
        requireSessionDirectory(sessionDir)
        val changed = if (normalized.isEmpty()) {
            if (requireExistingForDelete) {
                Files.delete(target.toPath())
                true
            } else {
                Files.deleteIfExists(target.toPath()).also { if (!it) requireSessionDirectory(sessionDir) }
            }
        } else {
            // 同目录临时文件同步后原子替换，且绝不重建已经删除的场次目录。
            AtomicFiles.writeTextAtomic(target, encode(normalized), strict = true)
            true
        }
        if (changed) notifyChanged()
        normalized
    }

    // org.json intentionally accepts single quotes, bare keys, trailing commas and other non-JSON syntax.
    private class StrictJsonSyntax(private val text: String) {
        private var cursor = 0

        fun validate() {
            value(0)
            whitespace()
            if (cursor != text.length) invalid()
        }

        private fun value(depth: Int) {
            if (depth > 32) invalid()
            whitespace()
            when (text.getOrNull(cursor) ?: invalid()) {
                '{' -> {
                    cursor++
                    if (!take('}')) {
                        do {
                            if (!take('"')) invalid()
                            string()
                            if (!take(':')) invalid()
                            value(depth + 1)
                        } while (take(','))
                        if (!take('}')) invalid()
                    }
                }
                '[' -> {
                    cursor++
                    if (!take(']')) {
                        do { value(depth + 1) } while (take(','))
                        if (!take(']')) invalid()
                    }
                }
                '"' -> { cursor++; string() }
                't' -> token("true")
                'f' -> token("false")
                'n' -> token("null")
                '-', in '0'..'9' -> {
                    val match = JSON_NUMBER.matchAt(text, cursor) ?: invalid()
                    cursor = match.range.last + 1
                }
                else -> invalid()
            }
        }

        private fun string() {
            while (cursor < text.length) {
                when (val char = text[cursor++]) {
                    '"' -> return
                    '\\' -> {
                        when (text.getOrNull(cursor++)) {
                            '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> Unit
                            'u' -> repeat(4) {
                                if (text.getOrNull(cursor++)?.let { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } != true) invalid()
                            }
                            else -> invalid()
                        }
                    }
                    else -> if (char < ' ') invalid()
                }
            }
            invalid()
        }

        private fun token(value: String) {
            if (!text.startsWith(value, cursor)) invalid()
            cursor += value.length
        }

        private fun take(char: Char): Boolean {
            whitespace()
            if (text.getOrNull(cursor) != char) return false
            cursor++
            return true
        }

        private fun whitespace() {
            while (cursor < text.length && text[cursor] in JSON_WHITESPACE) cursor++
        }

        private fun invalid(): Nothing = throw IOException("标签文件不是有效 JSON（位置 $cursor）")

        private companion object {
            val JSON_NUMBER = Regex("""-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?""")
            val JSON_WHITESPACE = setOf(' ', '\t', '\r', '\n')
        }
    }

    private fun normalize(markers: List<SessionMarker>): List<SessionMarker> {
        if (markers.isEmpty()) return emptyList()
        val deduped = LinkedHashMap<String, SessionMarker>(markers.size)
        for (marker in markers) {
            val id = marker.id.trim().ifEmpty { UUID.randomUUID().toString() }
            val pos = marker.positionMillis.coerceAtLeast(0L)
            val label = marker.label.trim().ifEmpty { formatMarkerClock(pos) }
            deduped[id] = marker.copy(
                id = id,
                positionMillis = pos,
                label = label,
                createdAtMillis = marker.createdAtMillis.coerceAtLeast(0L),
            )
        }
        return deduped.values.sortedWith(compareBy<SessionMarker> { it.positionMillis }.thenBy { it.createdAtMillis })
    }

    private fun keyOf(dir: File): String = runCatching { dir.canonicalPath }.getOrElse { dir.absolutePath }

    private fun lockFor(dir: File): Any = dirLocks.computeIfAbsent(keyOf(dir)) { Any() }

    private fun formatMarkerClock(millis: Long): String {
        val totalSeconds = (millis / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
        }
    }
}

/**
 * 把原始整场时间轴上的时间点映射到合并成片的紧凑媒体时间轴；
 * 若对应录制分段已被删除（落入空洞）则返回 `null`。
 */
fun mapMarkerSourceToMediaMillis(sourceMillis: Long, timeline: MediaTimelineMap): Long? {
    val ordered = timeline.spans
        .filter { it.sourceDurationMillis > 0L && it.mediaDurationMillis > 0L }
        .sortedBy { it.sourceStartMillis }
    if (ordered.isEmpty()) return sourceMillis.coerceAtLeast(0L)
    val safeSource = sourceMillis.coerceAtLeast(0L)
    val interiorMatch = ordered.firstOrNull { safeSource >= it.sourceStartMillis && safeSource < it.sourceEndMillis }
    val span = interiorMatch ?: ordered.firstOrNull { safeSource == it.sourceEndMillis } ?: return null
    val offset = (safeSource - span.sourceStartMillis).coerceIn(0L, span.sourceDurationMillis)
    return (span.mediaStartMillis + offset).coerceAtMost(span.mediaEndMillis)
}

/**
 * 批量映射整场标签到合并成片的紧凑媒体时间轴；落在已删段空洞内的标签会被隐藏但磁盘保留。
 */
fun mapMarkersSourceToMedia(
    markers: List<SessionMarker>,
    timeline: MediaTimelineMap?,
): List<SessionMarker> {
    if (timeline == null || timeline.spans.isEmpty()) return markers
    return markers.mapNotNull { marker ->
        val mapped = mapMarkerSourceToMediaMillis(marker.positionMillis, timeline) ?: return@mapNotNull null
        marker.copy(positionMillis = mapped)
    }.sortedWith(compareBy<SessionMarker> { it.positionMillis }.thenBy { it.createdAtMillis })
}

/**
 * 把合并成片播放时刻反算回整场原始录制时间轴（用于播放存在删段空洞的成片时新增标签）。
 */
fun mapMarkerMediaToSourceMillis(mediaMillis: Long, timeline: MediaTimelineMap?): Long {
    val safeMedia = mediaMillis.coerceAtLeast(0L)
    if (timeline == null || timeline.spans.isEmpty()) return safeMedia
    val ordered = timeline.spans
        .filter { it.sourceDurationMillis > 0L && it.mediaDurationMillis > 0L }
        .sortedBy { it.mediaStartMillis }
    if (ordered.isEmpty()) return safeMedia
    val span = ordered.firstOrNull { safeMedia >= it.mediaStartMillis && safeMedia < it.mediaEndMillis }
        ?: ordered.firstOrNull { safeMedia == it.mediaEndMillis }
        ?: if (safeMedia < ordered.first().mediaStartMillis) {
            return ordered.first().sourceStartMillis
        } else {
            val last = ordered.last()
            return last.sourceEndMillis + (safeMedia - last.mediaEndMillis)
        }
    val offset = (safeMedia - span.mediaStartMillis).coerceIn(0L, span.mediaDurationMillis)
    return (span.sourceStartMillis + offset).coerceAtMost(span.sourceEndMillis)
}
