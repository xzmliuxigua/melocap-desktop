package com.liverec.desktop.editing

import com.liverec.desktop.translate.SubtitleCue
import com.liverec.desktop.translate.formatSrt
import com.liverec.desktop.translate.parseSrt
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToLong

/**
 * 剪辑工作台内存中的可编辑字幕条目。
 *
 * 为每条字幕提供稳定 [id]，用于在时间线选中、拖拽移动、边缘缩放、拆分、合并与撤销重做过程中
 * 精准追踪目标条目；落盘 `editor_subtitles.jsonl` 时仍写出标准 `s/e/x/y` JSONL，保持双端格式 100% 兼容。
 */
data class EditorSubtitleItem(
    val id: String,
    val cue: SubtitleCue,
) {
    val startMillis: Long get() = cue.startMillis
    val endMillis: Long get() = cue.endMillis
    val durationMillis: Long get() = (cue.endMillis - cue.startMillis).coerceAtLeast(0L)
    val source: String get() = cue.source
    val translation: String get() = cue.translation
}

/** 字幕在时间线字幕轨中的分层结果（重叠字幕自动分配不同子轨，防止块相互遮挡）。 */
data class SubtitleLaneAssignment(
    val item: EditorSubtitleItem,
    val lane: Int,
)

/** 剪辑内字幕最小允许时长（毫秒），与主视频轨片段最小长度保持一致。 */
const val MIN_SUBTITLE_MILLIS: Long = 100L

/** 默认新建字幕时长（毫秒）。 */
const val DEFAULT_NEW_SUBTITLE_MILLIS: Long = 2_000L

/** 字幕轨默认最大自动展开子轨层数（超出后归入末层渲染，避免时间线无限增高）。 */
const val MAX_SUBTITLE_LANES: Int = 3

private fun newSubtitleId(): String = "sub_${UUID.randomUUID().toString().replace("-", "").take(12)}"

private fun sortEditorSubtitleItems(items: List<EditorSubtitleItem>): List<EditorSubtitleItem> =
    items.sortedWith(compareBy<EditorSubtitleItem>({ it.startMillis }, { it.endMillis }, { it.id }))

private fun EditorSubtitleItem.isPersistable(): Boolean =
    startMillis >= 0L && endMillis > startMillis && (source.isNotBlank() || translation.isNotBlank())

/**
 * 将无 ID 的 [SubtitleCue] 列表包装为带稳定 ID 的 [EditorSubtitleItem] 列表。
 *
 * 尽量按内容与时间匹配复用 [existing] 中已有的 ID（例如撤销/重做或刷新重绘时），避免选中态丢失。
 */
fun syncSubtitleItems(
    cues: List<SubtitleCue>,
    existing: List<EditorSubtitleItem> = emptyList(),
): List<EditorSubtitleItem> {
    if (cues.isEmpty()) return emptyList()
    val pool = existing.toMutableList()
    val result = ArrayList<EditorSubtitleItem>(cues.size)
    for (cue in cues) {
        val exactIdx = pool.indexOfFirst { it.cue == cue }
        val reused = if (exactIdx >= 0) {
            pool.removeAt(exactIdx)
        } else {
            null
        }
        result += EditorSubtitleItem(id = reused?.id ?: newSubtitleId(), cue = cue)
    }
    return sortEditorSubtitleItems(result)
}

/** 还原为标准有序 [SubtitleCue] 列表（供原子持久化、预览播放层与导出管线复用）。 */
fun unwrapSubtitleCues(items: List<EditorSubtitleItem>): List<SubtitleCue> =
    items.asSequence()
        .filter { it.isPersistable() }
        .map { it.cue }
        .sortedWith(compareBy<SubtitleCue> { it.startMillis }.thenBy { it.endMillis })
        .toList()

/** 修改指定字幕的原文与译文（保留稳定 ID 与时间戳）。 */
fun updateCueText(
    items: List<EditorSubtitleItem>,
    id: String,
    source: String,
    translation: String = "",
): List<EditorSubtitleItem> {
    var changed = false
    val next = items.map { item ->
        if (item.id == id) {
            val updated = item.copy(cue = item.cue.copy(source = source, translation = translation))
            if (updated != item) changed = true
            updated
        } else {
            item
        }
    }
    return if (changed) next else items
}

/** 精确调整指定字幕的起止时间（夹紧到合法范围与最小时长）。 */
fun updateCueTiming(
    items: List<EditorSubtitleItem>,
    id: String,
    startMillis: Long,
    endMillis: Long,
    totalDurationMs: Long? = null,
    minDurationMs: Long = MIN_SUBTITLE_MILLIS,
): List<EditorSubtitleItem> {
    val safeMin = minDurationMs.coerceAtLeast(1L)
    val maxEnd = totalDurationMs?.takeIf { it > 0L }
    var changed = false
    val next = items.map { item ->
        if (item.id != id) return@map item
        val upperStart = maxEnd?.let { (it - safeMin).coerceAtLeast(0L) } ?: Long.MAX_VALUE
        val safeStart = startMillis.coerceIn(0L, upperStart)
        val rawEnd = endMillis.coerceAtLeast(safeStart + safeMin)
        val safeEnd = if (maxEnd != null && maxEnd >= safeStart + safeMin) {
            rawEnd.coerceAtMost(maxEnd)
        } else if (maxEnd != null) {
            maxOf(maxEnd, safeStart + safeMin)
        } else {
            rawEnd
        }
        val updated = item.copy(cue = item.cue.copy(startMillis = safeStart, endMillis = safeEnd))
        if (updated != item) changed = true
        updated
    }
    return if (changed) sortEditorSubtitleItems(next) else items
}

/** 平移指定字幕时间位置（保持自身时长不变，自动夹紧到 `[0, totalDurationMs]`）。 */
fun moveCue(
    items: List<EditorSubtitleItem>,
    id: String,
    deltaMillis: Long,
    totalDurationMs: Long? = null,
): List<EditorSubtitleItem> {
    if (deltaMillis == 0L) return items
    val target = items.firstOrNull { it.id == id } ?: return items
    val duration = target.durationMillis.coerceAtLeast(MIN_SUBTITLE_MILLIS)
    val maxStart = totalDurationMs?.takeIf { it > 0L }?.let { (it - duration).coerceAtLeast(0L) } ?: Long.MAX_VALUE
    val nextStart = (target.startMillis + deltaMillis).coerceIn(0L, maxStart)
    val nextEnd = nextStart + duration
    return updateCueTiming(items, id, nextStart, nextEnd, totalDurationMs = null, minDurationMs = duration)
}

/** 拖动字幕左缘或右缘调整起止时间与时长。 */
fun trimCue(
    items: List<EditorSubtitleItem>,
    id: String,
    edge: TrimEdge,
    deltaMillis: Long,
    totalDurationMs: Long? = null,
    minDurationMs: Long = MIN_SUBTITLE_MILLIS,
): List<EditorSubtitleItem> {
    if (deltaMillis == 0L) return items
    val target = items.firstOrNull { it.id == id } ?: return items
    val safeMin = minDurationMs.coerceAtLeast(1L)
    return when (edge) {
        TrimEdge.LEFT -> {
            val maxStart = (target.endMillis - safeMin).coerceAtLeast(0L)
            val nextStart = (target.startMillis + deltaMillis).coerceIn(0L, maxStart)
            updateCueTiming(items, id, nextStart, target.endMillis, totalDurationMs = null, minDurationMs = safeMin)
        }
        TrimEdge.RIGHT -> {
            val minEnd = target.startMillis + safeMin
            val maxEnd = totalDurationMs?.takeIf { it >= minEnd } ?: Long.MAX_VALUE
            val nextEnd = (target.endMillis + deltaMillis).coerceIn(minEnd, maxEnd)
            updateCueTiming(items, id, target.startMillis, nextEnd, totalDurationMs = null, minDurationMs = safeMin)
        }
    }
}

/**
 * 在指定播放头时刻新增一条字幕。
 *
 * 若时间线总长有剩余空间不足 [durationMillis]，自动收紧至视频末尾并保留至少 [MIN_SUBTITLE_MILLIS]。
 */
fun addCueAt(
    items: List<EditorSubtitleItem>,
    startMillis: Long,
    durationMillis: Long = DEFAULT_NEW_SUBTITLE_MILLIS,
    source: String = "新字幕",
    translation: String = "",
    totalDurationMs: Long? = null,
): Pair<List<EditorSubtitleItem>, EditorSubtitleItem> {
    val safeDur = durationMillis.coerceAtLeast(MIN_SUBTITLE_MILLIS)
    val maxEnd = totalDurationMs?.takeIf { it >= MIN_SUBTITLE_MILLIS }
    val safeStart = if (maxEnd != null) {
        startMillis.coerceIn(0L, (maxEnd - MIN_SUBTITLE_MILLIS).coerceAtLeast(0L))
    } else {
        startMillis.coerceAtLeast(0L)
    }
    val safeEnd = if (maxEnd != null) {
        (safeStart + safeDur).coerceIn(safeStart + MIN_SUBTITLE_MILLIS, maxEnd)
    } else {
        safeStart + safeDur
    }
    val created = EditorSubtitleItem(
        id = newSubtitleId(),
        cue = SubtitleCue(
            startMillis = safeStart,
            endMillis = safeEnd,
            source = source,
            translation = translation,
        ),
    )
    return sortEditorSubtitleItems(items + created) to created
}

/** 删除单条字幕。 */
fun deleteCue(items: List<EditorSubtitleItem>, id: String): List<EditorSubtitleItem> =
    items.filterNot { it.id == id }

/** 批量删除多条字幕。 */
fun deleteCues(items: List<EditorSubtitleItem>, ids: Set<String>): List<EditorSubtitleItem> =
    if (ids.isEmpty()) items else items.filterNot { it.id in ids }

/** 判断指定时刻是否可将字幕一分为二（两侧均需 ≥ [minDurationMs]）。 */
fun canSplitCueAt(
    item: EditorSubtitleItem,
    splitMillis: Long,
    minDurationMs: Long = MIN_SUBTITLE_MILLIS,
): Boolean {
    val safeMin = minDurationMs.coerceAtLeast(1L)
    return splitMillis >= item.startMillis + safeMin && splitMillis <= item.endMillis - safeMin
}

private fun splitTextByRatio(text: String, ratio: Double): Pair<String, String> {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return "" to ""
    if (trimmed.length <= 1) return trimmed to ""
    val approx = (trimmed.length * ratio.coerceIn(0.1, 0.9)).roundToLong().toInt()
        .coerceIn(1, trimmed.length - 1)
    // 优先在邻近空格或标点处切分，避免把英文单词拦腰切断
    val searchStart = (approx - 4).coerceAtLeast(1)
    val searchEnd = (approx + 4).coerceAtMost(trimmed.length - 1)
    var splitIndex = approx
    var bestDist = Int.MAX_VALUE
    val breakChars = " ，,。！!？?；;、\n"
    for (i in searchStart..searchEnd) {
        if (trimmed[i] in breakChars || trimmed[i - 1] in breakChars) {
            val d = kotlin.math.abs(i - approx)
            if (d < bestDist) {
                bestDist = d
                splitIndex = i
            }
        }
    }
    val left = trimmed.substring(0, splitIndex).trim()
    val right = trimmed.substring(splitIndex).trim()
    return if (left.isEmpty() || right.isEmpty()) trimmed to "" else left to right
}

/**
 * 在 [splitMillis] 处将指定字幕拆成前后两条。
 *
 * 按时间比例智能切分原文与译文（优先对齐标点/空格）；若时间点过于靠近边缘则返回原列表与 `null`。
 */
fun splitCueAt(
    items: List<EditorSubtitleItem>,
    id: String,
    splitMillis: Long,
    minDurationMs: Long = MIN_SUBTITLE_MILLIS,
): Pair<List<EditorSubtitleItem>, String?> {
    val target = items.firstOrNull { it.id == id } ?: return items to null
    if (!canSplitCueAt(target, splitMillis, minDurationMs)) return items to null
    val ratio = (splitMillis - target.startMillis).toDouble() / target.durationMillis.coerceAtLeast(1L).toDouble()
    val (srcLeft, srcRight) = splitTextByRatio(target.source, ratio)
    val (trLeft, trRight) = splitTextByRatio(target.translation, ratio)
    val leftItem = target.copy(
        cue = target.cue.copy(
            endMillis = splitMillis,
            source = srcLeft,
            translation = trLeft,
        ),
    )
    val rightItem = EditorSubtitleItem(
        id = newSubtitleId(),
        cue = SubtitleCue(
            startMillis = splitMillis,
            endMillis = target.endMillis,
            source = srcRight,
            translation = trRight,
        ),
    )
    val next = items.flatMap { item ->
        if (item.id == id) listOf(leftItem, rightItem) else listOf(item)
    }
    return sortEditorSubtitleItems(next) to rightItem.id
}

/** 合并指定字幕与其按时间排序后的下一条字幕。 */
fun mergeWithNextCue(
    items: List<EditorSubtitleItem>,
    id: String,
): Pair<List<EditorSubtitleItem>, String?> {
    val sorted = sortEditorSubtitleItems(items)
    val idx = sorted.indexOfFirst { it.id == id }
    if (idx < 0 || idx + 1 >= sorted.size) return items to null
    val current = sorted[idx]
    val next = sorted[idx + 1]
    val mergedSource = listOf(current.source.trim(), next.source.trim())
        .filter { it.isNotEmpty() }
        .joinToString("\n")
    val mergedTranslation = listOf(current.translation.trim(), next.translation.trim())
        .filter { it.isNotEmpty() }
        .joinToString("\n")
    val merged = current.copy(
        cue = SubtitleCue(
            startMillis = minOf(current.startMillis, next.startMillis),
            endMillis = maxOf(current.endMillis, next.endMillis),
            source = mergedSource,
            translation = mergedTranslation,
        ),
    )
    val result = sorted.mapIndexedNotNull { i, item ->
        when (i) {
            idx -> merged
            idx + 1 -> null
            else -> item
        }
    }
    return sortEditorSubtitleItems(result) to merged.id
}

/** 整条时间线字幕统一前移/后移校时（组内统一夹紧偏移量，严格保持各字幕相对间距不被挤压重叠）。 */
fun shiftAllCues(
    items: List<EditorSubtitleItem>,
    deltaMillis: Long,
    totalDurationMs: Long? = null,
): List<EditorSubtitleItem> {
    if (deltaMillis == 0L || items.isEmpty()) return items
    val minStart = items.minOf { it.startMillis }
    val maxEnd = items.maxOf { it.endMillis }
    val lowerBoundDelta = -minStart
    val upperBoundDelta = totalDurationMs?.takeIf { it > 0L && it >= maxEnd }?.let { it - maxEnd }
        ?: if (totalDurationMs != null && totalDurationMs > 0L) 0L else Long.MAX_VALUE
    val clampedDelta = deltaMillis.coerceIn(lowerBoundDelta, upperBoundDelta)
    if (clampedDelta == 0L) return items
    val shifted = items.map { item ->
        val nextStart = (item.startMillis + clampedDelta).coerceAtLeast(0L)
        val nextEnd = maxOf(item.endMillis + clampedDelta, nextStart + MIN_SUBTITLE_MILLIS)
        item.copy(cue = item.cue.copy(startMillis = nextStart, endMillis = nextEnd))
    }
    return sortEditorSubtitleItems(shifted)
}

/**
 * 为存在时间重叠的字幕分配子轨索引（贪心区间着色），避免字幕块在时间线上互相遮挡。
 */
fun assignSubtitleLanes(
    items: List<EditorSubtitleItem>,
    maxLanes: Int = MAX_SUBTITLE_LANES,
): List<SubtitleLaneAssignment> {
    if (items.isEmpty()) return emptyList()
    val safeMax = maxLanes.coerceAtLeast(1)
    val sorted = sortEditorSubtitleItems(items)
    val laneEnds = LongArray(safeMax) { Long.MIN_VALUE }
    val result = ArrayList<SubtitleLaneAssignment>(sorted.size)
    for (item in sorted) {
        var assigned = laneEnds.indexOfFirst { it <= item.startMillis }
        if (assigned < 0) {
            // 全满时落入最早结束的子轨（或上限层）
            assigned = laneEnds.indices.minByOrNull { laneEnds[it] } ?: (safeMax - 1)
        }
        laneEnds[assigned] = maxOf(laneEnds[assigned], item.endMillis)
        result += SubtitleLaneAssignment(item = item, lane = assigned)
    }
    return result
}

/** 计算给定播放头时刻最先命中的字幕索引（未命中返回 `-1`）。 */
fun findSubtitleIndexAt(items: List<EditorSubtitleItem>, timeMs: Long): Int =
    items.indexOfFirst { timeMs >= it.startMillis && timeMs < it.endMillis }

/** 从 SRT 文本导入为带稳定 ID 的编辑器字幕列表。 */
fun importSrtToEditorItems(srtText: String): List<EditorSubtitleItem> =
    syncSubtitleItems(parseSrt(srtText))

/** 导出编辑器字幕为标准 SRT 文本。 */
fun exportEditorItemsToSrt(items: List<EditorSubtitleItem>): String =
    formatSrt(unwrapSubtitleCues(items))

/** 格式化字幕精确编辑时间码：`HH:MM:SS.mmm`（如 `00:01:23.450`）。 */
fun formatSubtitleTimecode(millis: Long): String {
    val safe = millis.coerceAtLeast(0L)
    val h = safe / 3_600_000L
    val m = (safe % 3_600_000L) / 60_000L
    val s = (safe % 60_000L) / 1_000L
    val ms = safe % 1_000L
    return String.format(Locale.ROOT, "%02d:%02d:%02d.%03d", h, m, s, ms)
}

/**
 * 解析字幕时间码文本：支持 `HH:MM:SS.mmm`、`HH:MM:SS,mmm`、`MM:SS.d`、`MM:SS`、`SS.mmm` 以及全角符号。
 */
fun parseSubtitleTimecode(raw: String): Long? {
    val normalized = buildString(raw.length) {
        for (ch in raw.trim()) {
            append(
                when (ch) {
                    in '０'..'９' -> ('0'.code + (ch.code - '０'.code)).toChar()
                    '：' -> ':'
                    '．', '。', '，', ',' -> '.'
                    else -> ch
                },
            )
        }
    }
    if (normalized.isEmpty()) return null
    val match = Regex("""^(?:(\d{1,4}):)?(?:(\d{1,2}):)?(\d{1,6})(?:\.(\d{1,3}))?$""")
        .matchEntire(normalized) ?: return null
    val (g1, g2, g3, fracRaw) = match.destructured
    val fracMs = if (fracRaw.isEmpty()) 0L else fracRaw.padEnd(3, '0').toLong()
    val seconds: Long
    val minutes: Long
    val hours: Long
    when {
        g1.isNotEmpty() && g2.isNotEmpty() -> {
            hours = g1.toLong()
            minutes = g2.toLong()
            seconds = g3.toLong()
            if (minutes > 59 || seconds > 59) return null
        }
        g1.isNotEmpty() -> {
            hours = 0L
            minutes = g1.toLong()
            seconds = g3.toLong()
            if (seconds > 59) return null
        }
        else -> {
            hours = 0L
            minutes = 0L
            seconds = g3.toLong()
        }
    }
    return hours * 3_600_000L + minutes * 60_000L + seconds * 1_000L + fracMs
}
