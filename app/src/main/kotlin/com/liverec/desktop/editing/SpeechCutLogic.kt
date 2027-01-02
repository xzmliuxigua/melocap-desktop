package com.liverec.desktop.editing

import com.liverec.desktop.translate.SubtitleCue
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToLong

/**
 * 剪映同款「智能剪口播」纯逻辑引擎。
 *
 * 将时间线字幕与静音空白构建为可编辑的文字流文档（含内联静音停顿胶囊 `[...1.2s]`、
 * 中英文语气水词/口癖识别、短卡壳与重复句检测、关键词定位），并把用户的删减/拆分操作
 * 精确映射回 `List<ClipSegment>`（严格支持倍速缩放、静态图段、`MIN_VIDEO_MILLIS` 下限保护）
 * 以及同步前移剩余字幕时间轴，同时保留已删条目快照供 UI 切换「显示/隐藏已删片段」或撤销还原。
 */

/** 智能剪口播文档：由有序的语句条目与静音停顿条目交错组成。 */
data class SpeechCutDocument(
    val entries: List<SpeechCutEntry>,
    val totalDurationMillis: Long,
) {
    val utterances: List<SpeechCutEntry.Utterance>
        get() = entries.filterIsInstance<SpeechCutEntry.Utterance>()

    val pauses: List<SpeechCutEntry.Pause>
        get() = entries.filterIsInstance<SpeechCutEntry.Pause>()

    val activeEntries: List<SpeechCutEntry>
        get() = entries.filterNot { it.deleted }

    val deletedEntries: List<SpeechCutEntry>
        get() = entries.filter { it.deleted }

    val fillerEntryIds: Set<String>
        get() = entries.asSequence()
            .filterIsInstance<SpeechCutEntry.Utterance>()
            .filter { !it.deleted && (it.isFiller || it.isRepeat) }
            .map { it.id }
            .toSet()

    val silenceEntryIds: Set<String>
        get() = entries.asSequence()
            .filterIsInstance<SpeechCutEntry.Pause>()
            .filter { !it.deleted }
            .map { it.id }
            .toSet()

    /** 根据 UI 的「显示/隐藏已删片段」开关返回可见条目。 */
    fun visibleEntries(showDeleted: Boolean): List<SpeechCutEntry> =
        if (showDeleted) entries else entries.filterNot { it.deleted }

    /** 定位时间线上当前播放头命中的有效条目（未删）。 */
    fun entryAt(timelineMillis: Long): SpeechCutEntry? {
        if (timelineMillis < 0L) return null
        return entries.firstOrNull { !it.deleted && timelineMillis in it.startMillis until it.endMillis }
            ?: entries.lastOrNull { !it.deleted && timelineMillis == it.endMillis }
    }

    /** 切换单条目的 `deleted` 标记（用于删除前预览/勾选）。 */
    fun toggleDeleted(entryId: String): SpeechCutDocument = copy(
        entries = entries.map { entry ->
            if (entry.id == entryId) entry.withDeleted(!entry.deleted) else entry
        },
    )

    /** 批量设置指定条目 ID 的 `deleted` 标记。 */
    fun setDeleted(entryIds: Set<String>, deleted: Boolean): SpeechCutDocument {
        if (entryIds.isEmpty()) return this
        return copy(
            entries = entries.map { entry ->
                if (entry.id in entryIds) entry.withDeleted(deleted) else entry
            },
        )
    }
}

/** 文字流中的单个条目：一句话或一段内联静音停顿。 */
sealed interface SpeechCutEntry {
    val id: String
    val startMillis: Long
    val endMillis: Long
    val deleted: Boolean

    val durationMillis: Long
        get() = (endMillis - startMillis).coerceAtLeast(0L)

    data class Utterance(
        override val id: String,
        override val startMillis: Long,
        override val endMillis: Long,
        val text: String,
        val translation: String? = null,
        val isFiller: Boolean = false,
        val isRepeat: Boolean = false,
        val fillerReason: String? = null,
        override val deleted: Boolean = false,
    ) : SpeechCutEntry

    data class Pause(
        override val id: String,
        override val startMillis: Long,
        override val endMillis: Long,
        override val deleted: Boolean = false,
    ) : SpeechCutEntry {
        /** 格式化为剪映同款停顿胶囊文案，如 `[...1.2s]`、`[...33.9s]`。 */
        fun formatLabel(): String = formatSpeechPauseLabel(durationMillis)
    }
}

private fun SpeechCutEntry.withDeleted(deleted: Boolean): SpeechCutEntry = when (this) {
    is SpeechCutEntry.Utterance -> copy(deleted = deleted)
    is SpeechCutEntry.Pause -> copy(deleted = deleted)
}

/** 格式化静音停顿时长胶囊，例如 `1200ms -> "[...1.2s]"`、`33900ms -> "[...33.9s]"`。 */
fun formatSpeechPauseLabel(durationMillis: Long): String {
    val seconds = (durationMillis.coerceAtLeast(100L) / 1000.0)
    return String.format(Locale.US, "[...%.1fs]", seconds)
}

/** 智能剪口播配置参数。 */
data class SpeechCutOptions(
    val minPauseMillis: Long = 600L,
    val keepPausePaddingMillis: Long = 120L,
    val customFillerWords: List<String> = emptyList(),
    val detectRepeats: Boolean = true,
) {
    fun sanitized(): SpeechCutOptions = copy(
        minPauseMillis = minPauseMillis.coerceAtLeast(1L),
        keepPausePaddingMillis = keepPausePaddingMillis.coerceAtLeast(0L),
        customFillerWords = customFillerWords.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
    )
}

/** 可直接入 [UndoStack] 的完整剪口播快照，支持一键撤销/重做。 */
data class SpeechCutSnapshot(
    val segments: List<ClipSegment>,
    val cues: List<SubtitleCue>,
    val document: SpeechCutDocument,
)

/** 执行一次剪口播删减后的完整结果（含已删条目快照，供 UI 切换「显示/隐藏已删片段」）。 */
data class SpeechCutApplyResult(
    val segments: List<ClipSegment>,
    val cues: List<SubtitleCue>,
    val document: SpeechCutDocument,
    val appliedCutRanges: List<ClipRange>,
    val removedDurationMillis: Long,
    val deletedEntries: List<SpeechCutEntry>,
)

// ───────────────────── 水词词库与规范化 ─────────────────────

private const val REPEAT_MAX_GAP_MILLIS = 4_000L
private const val SHORT_STAMMER_MAX_DURATION_MILLIS = 1_200L
private const val STUTTER_MAX_DURATION_MILLIS = 2_500L

private val BUILTIN_CN_FILLERS = listOf(
    // 多字口癖与连接水词
    "怎么说呢", "就是那个", "那个什么", "然后就是", "你知道吗",
    "那个啥", "那什么", "就是说", "然后呢", "怎么说", "怎么讲", "其实吧",
    "说实话", "老实说", "算是吧", "对对对", "好好好", "行行行",
    "哈哈哈", "呵呵呵", "嘿嘿嘿", "嗯嗯嗯", "呃呃呃", "额额额", "啊啊啊", "哦哦哦",
    "那个", "就是", "然后", "这个", "对吧", "其实", "嗯嗯", "啊啊", "呃呃", "额额", "哦哦",
    "哈哈", "呵呵", "嘿嘿", "嗯哼", "嗯呐", "哎呀", "哎哟",
    // 单字语气词
    "嗯", "啊", "呃", "额", "哦", "噢", "哎", "唉", "诶", "欸", "呐", "嘛", "吧",
    "呀", "哇", "哈", "呵", "嘿", "嘶", "唔", "喂", "咦",
)

private val BUILTIN_EN_FILLERS = listOf(
    "you know", "i mean", "sort of", "kind of", "uh huh",
    "actually", "basically", "literally", "okay", "right", "yeah", "well", "like",
    "yep", "mhm", "hmm", "umm", "uhh", "err", "ahh", "emm", "erm", "uhm",
    "um", "uh", "er", "ah", "hm", "mm", "em", "eh", "oh", "so", "ok",
)

private val ELONGATABLE_CN_FILLERS = setOf(
    '嗯', '啊', '呃', '额', '哦', '噢', '哎', '唉', '诶', '欸', '哈', '呵', '嘿', '唔', '嘶', '呀', '哇',
)

private val ELONGATABLE_EN_COLLAPSED = setOf(
    "em", "um", "uh", "er", "ah", "hm", "m", "eh", "oh", "erm", "uhm", "uhuh", "mhm",
)

private val DANGLING_HESITATION_CJK = setOf(
    '这', '那', '就', '我', '你', '他', '她', '它', '一', '是', '在', '有', '个', '的',
)

private val TRAILING_HESITATION_REGEX = Regex("""(\.{2,}|…+|—+|-+)\s*$""")

private val PUNCT_TO_SPACE_REGEX = Regex(
    """[\p{P}\p{S}\s]+""",
)

private data class FillerCandidate(
    val normalized: String,
    val display: String,
    val isCustom: Boolean,
    val asciiStart: Boolean,
    val asciiEnd: Boolean,
)

private data class FillerMatchResult(
    val isFiller: Boolean,
    val reason: String? = null,
)

private fun isAsciiWordChar(c: Char): Boolean =
    (c in 'a'..'z') || (c in 'A'..'Z') || (c in '0'..'9')

private fun isCjkChar(c: Char): Boolean {
    val code = c.code
    return code in 0x4E00..0x9FFF ||
        code in 0x3400..0x4DBF ||
        code in 0x3040..0x30FF ||
        code in 0xAC00..0xD7AF
}

private fun normalizeSpeechText(raw: String): String =
    PUNCT_TO_SPACE_REGEX.replace(raw.lowercase(Locale.ROOT), " ").trim()

/** 折叠连续重复字符：如 `"emmmm" -> "em"`、`"嗯嗯嗯" -> "嗯"`。 */
private fun collapseRepeatedChars(token: String): String {
    if (token.length <= 1) return token
    val sb = StringBuilder(token.length)
    var prev = '\u0000'
    for (ch in token) {
        if (ch != prev) {
            sb.append(ch)
            prev = ch
        }
    }
    return sb.toString()
}

private fun buildFillerCandidates(customFillerWords: List<String>): List<FillerCandidate> {
    val map = LinkedHashMap<String, FillerCandidate>()
    for (raw in customFillerWords) {
        val norm = normalizeSpeechText(raw)
        if (norm.isEmpty()) continue
        map[norm] = FillerCandidate(
            normalized = norm,
            display = raw.trim(),
            isCustom = true,
            asciiStart = isAsciiWordChar(norm.first()),
            asciiEnd = isAsciiWordChar(norm.last()),
        )
    }
    for (word in BUILTIN_CN_FILLERS + BUILTIN_EN_FILLERS) {
        val norm = normalizeSpeechText(word)
        if (norm.isEmpty() || norm in map) continue
        map[norm] = FillerCandidate(
            normalized = norm,
            display = word,
            isCustom = false,
            asciiStart = isAsciiWordChar(norm.first()),
            asciiEnd = isAsciiWordChar(norm.last()),
        )
    }
    // 按长度降序、自定义优先，避免短词抢占长短语（如 "就是" 抢占 "就是说"）
    return map.values.sortedWith(
        compareByDescending<FillerCandidate> { it.normalized.length }
            .thenByDescending { it.isCustom },
    )
}

private fun detectFillerUtterance(
    rawText: String,
    durationMillis: Long,
    candidates: List<FillerCandidate>,
): FillerMatchResult {
    val trimmed = rawText.trim()
    if (trimmed.isEmpty()) return FillerMatchResult(false)
    val norm = normalizeSpeechText(trimmed)
    if (norm.isEmpty()) {
        // 仅含标点/省略号的无内容碎片，按短语气停顿水词处理
        return FillerMatchResult(true, "无效标点碎片")
    }

    val matchedLabels = LinkedHashSet<String>()
    var matchedAnyCustom = false
    var pos = 0

    while (pos < norm.length) {
        while (pos < norm.length && norm[pos] == ' ') pos++
        if (pos >= norm.length) break

        var advanced = false
        for (cand in candidates) {
            val len = cand.normalized.length
            if (pos + len > norm.length) continue
            if (!norm.regionMatches(pos, cand.normalized, 0, len)) continue
            if (cand.asciiStart && pos > 0 && isAsciiWordChar(norm[pos - 1])) continue
            if (cand.asciiEnd && pos + len < norm.length && isAsciiWordChar(norm[pos + len])) continue
            matchedLabels += cand.display
            if (cand.isCustom) matchedAnyCustom = true
            pos += len
            advanced = true
            break
        }
        if (advanced) continue

        // 尝试拉长型语气词：如 "嗯嗯嗯"、"呃呃呃"、"emmmmm"、"ummmm"、"uhhh"
        val ch = norm[pos]
        if (ch in ELONGATABLE_CN_FILLERS) {
            var end = pos
            while (end < norm.length && norm[end] == ch) end++
            matchedLabels += norm.substring(pos, end)
            pos = end
            continue
        }
        if (ch in 'a'..'z') {
            var end = pos
            while (end < norm.length && isAsciiWordChar(norm[end])) end++
            val token = norm.substring(pos, end)
            if (collapseRepeatedChars(token) in ELONGATABLE_EN_COLLAPSED) {
                matchedLabels += token
                pos = end
                continue
            }
        }
        break
    }

    while (pos < norm.length && norm[pos] == ' ') pos++
    if (pos >= norm.length && matchedLabels.isNotEmpty()) {
        val prefix = if (matchedAnyCustom) "自定义水词" else "语气水词"
        return FillerMatchResult(true, "$prefix：${matchedLabels.take(3).joinToString("、")}")
    }

    // 短卡壳语气词：前部已命中水词，尾部仅余单个未说完的指示/代词或带省略号残片
    val leftover = norm.substring(pos).trim()
    val hasTrailingHesitation = TRAILING_HESITATION_REGEX.containsMatchIn(trimmed)
    if (matchedLabels.isNotEmpty() && leftover.isNotEmpty()) {
        val isSingleDanglingCjk = leftover.length == 1 && leftover[0] in DANGLING_HESITATION_CJK
        val isShortDanglingAscii = hasTrailingHesitation && leftover.length <= 2 && leftover.all { it in 'a'..'z' }
        if ((isSingleDanglingCjk && (hasTrailingHesitation || durationMillis <= SHORT_STAMMER_MAX_DURATION_MILLIS)) ||
            isShortDanglingAscii
        ) {
            return FillerMatchResult(true, "短卡壳语气词：$trimmed")
        }
    }

    // 句内单音节卡壳重复：如 "我我我"、"这、这"、"a-a-a"、"the the"
    if (durationMillis <= STUTTER_MAX_DURATION_MILLIS && isSingleUnitStutter(norm)) {
        return FillerMatchResult(true, "短卡壳重复：$trimmed")
    }

    return FillerMatchResult(false)
}

private fun isSingleUnitStutter(norm: String): Boolean {
    val parts = norm.split(' ').filter { it.isNotEmpty() }
    if (parts.isEmpty()) return false
    // 形式 1：标点/空格隔开的重复单字/极短虚词（至少 2 次），如 "我、我"、"这，这"、"the the"、"a-a"
    if (parts.size >= 2 && parts.all { it == parts[0] }) {
        val unit = parts[0]
        val isSingleCjk = unit.length == 1 && isCjkChar(unit[0])
        val isShortAscii = unit.length in 1..3 && unit.all { it in 'a'..'z' }
        if (isSingleCjk || isShortAscii) return true
    }
    // 形式 2：连续 3 次及以上同一单字，如 "我我我"、"这这这"、"那那那"（避开 "妈妈"、"谢谢" 等两字叠词）
    val compact = norm.replace(" ", "")
    if (compact.length >= 3 && compact.all { it == compact[0] }) {
        return true
    }
    return false
}

/** 为重复句 / 前缀重说检测构造规范化文本：去除标点，抹平 CJK 间多余空格，保留英文单词空格边界。 */
private fun normalizeForRepeat(raw: String): String {
    val spaced = normalizeSpeechText(raw)
    if (spaced.isEmpty()) return ""
    val sb = StringBuilder(spaced.length)
    var i = 0
    while (i < spaced.length) {
        val ch = spaced[i]
        if (ch == ' ') {
            val prev = sb.lastOrNull()
            val next = spaced.getOrNull(i + 1)
            if (prev != null && next != null && isAsciiWordChar(prev) && isAsciiWordChar(next)) {
                sb.append(' ')
            }
        } else {
            sb.append(ch)
        }
        i++
    }
    return sb.toString()
}

private fun isRepeatOrRestartPrefix(prevNorm: String, nextNorm: String): Boolean {
    if (prevNorm.isEmpty() || nextNorm.isEmpty()) return false
    if (prevNorm == nextNorm) return true
    if (prevNorm.length >= nextNorm.length) return false
    if (!nextNorm.startsWith(prevNorm)) return false

    // 英文/数字结尾必须落在单词边界上，防止 "we" 误判为 "weather" 的重复前缀
    val endsAscii = isAsciiWordChar(prevNorm.last())
    if (endsAscii && isAsciiWordChar(nextNorm[prevNorm.length])) return false

    val hasCjk = prevNorm.any(::isCjkChar)
    val minPrefixLen = if (hasCjk) 2 else 2
    if (prevNorm.length < minPrefixLen) return false
    // 过长段落通常为完整阐述而非口吃卡壳重说
    val maxPrefixLen = if (hasCjk) 24 else 48
    return prevNorm.length <= maxPrefixLen
}

// ───────────────────── 1. 构建文档与智能标注 ─────────────────────

/**
 * 将字幕列表与时间线总时长构建为剪映同款「文字流 + 内联停顿胶囊」文档。
 *
 * - 自动按时间排序并过滤无效字幕；
 * - 在片头、相邻字幕之间、片尾凡空白时长 `>= options.minPauseMillis` 处生成 [SpeechCutEntry.Pause]；
 * - 标注中英文水词/语气词/短卡壳（`isFiller` + `fillerReason`）以及相邻 4 秒内的重复句/重说前缀（`isRepeat`）。
 */
fun buildSpeechCutDocument(
    cues: List<SubtitleCue>,
    totalDurationMillis: Long,
    options: SpeechCutOptions = SpeechCutOptions(),
): SpeechCutDocument {
    val safeOptions = options.sanitized()
    val validCues = cues.asSequence()
        .filter { it.startMillis >= 0L && it.endMillis > it.startMillis && (it.source.isNotBlank() || it.translation.isNotBlank()) }
        .sortedWith(compareBy<SubtitleCue> { it.startMillis }.thenBy { it.endMillis })
        .toList()

    val effectiveTotal = maxOf(
        totalDurationMillis.coerceAtLeast(0L),
        validCues.maxOfOrNull { it.endMillis } ?: 0L,
    )
    // 尚未识别出语句不等于整条时间线都是静音，不能凭空生成可删除的整段停顿。
    if (validCues.isEmpty()) {
        return SpeechCutDocument(entries = emptyList(), totalDurationMillis = totalDurationMillis.coerceAtLeast(0L))
    }

    val fillerCandidates = buildFillerCandidates(safeOptions.customFillerWords)
    val rawUtterances = validCues.mapIndexed { idx, cue ->
        val primaryText = cue.source.trim().ifEmpty { cue.translation.trim() }
        val translationText = cue.translation.trim().takeIf { it.isNotEmpty() && cue.source.isNotBlank() }
        val match = detectFillerUtterance(
            rawText = primaryText,
            durationMillis = cue.endMillis - cue.startMillis,
            candidates = fillerCandidates,
        )
        SpeechCutEntry.Utterance(
            id = "utterance-$idx",
            startMillis = cue.startMillis,
            endMillis = cue.endMillis,
            text = primaryText,
            translation = translationText,
            isFiller = match.isFiller,
            isRepeat = false,
            fillerReason = match.reason,
            deleted = false,
        )
    }.toMutableList()

    // 重复句 / 口吃重说前缀检测：相邻 4 秒内规范化后相同或前句为后句的短重复前缀时，标记前句 isRepeat = true
    if (safeOptions.detectRepeats && rawUtterances.size >= 2) {
        val normalized = rawUtterances.map { normalizeForRepeat(it.text) }
        for (i in 0 until rawUtterances.lastIndex) {
            val prev = rawUtterances[i]
            val prevNorm = normalized[i]
            if (prevNorm.isEmpty()) continue
            var j = i + 1
            while (j < rawUtterances.size) {
                val next = rawUtterances[j]
                val gap = next.startMillis - prev.endMillis
                if (gap > REPEAT_MAX_GAP_MILLIS) break
                if (isRepeatOrRestartPrefix(prevNorm, normalized[j])) {
                    rawUtterances[i] = prev.copy(isRepeat = true)
                    break
                }
                // 仅跨越夹在重说之间的单个短水词（如「今天我们」「呃」「今天我们来聊聊…」），遇到正常句立即停止
                if (!next.isFiller) break
                j++
            }
        }
    }

    val entries = ArrayList<SpeechCutEntry>(rawUtterances.size * 2 + 1)
    var pauseIndex = 0
    var cursor = 0L

    for (utterance in rawUtterances) {
        if (utterance.startMillis > cursor) {
            val gap = utterance.startMillis - cursor
            if (gap >= safeOptions.minPauseMillis) {
                entries += SpeechCutEntry.Pause(
                    id = "pause-${pauseIndex++}",
                    startMillis = cursor,
                    endMillis = utterance.startMillis,
                )
            }
        }
        entries += utterance
        if (utterance.endMillis > cursor) {
            cursor = utterance.endMillis
        }
    }

    if (effectiveTotal > cursor && effectiveTotal - cursor >= safeOptions.minPauseMillis) {
        entries += SpeechCutEntry.Pause(
            id = "pause-${pauseIndex++}",
            startMillis = cursor,
            endMillis = effectiveTotal,
        )
    }

    return SpeechCutDocument(entries = entries, totalDurationMillis = effectiveTotal)
}

/** 调整气口参数后把已删快照接回新文档；保留历史 ID，并避免与重新生成的有效条目重名。 */
fun preserveDeletedSpeechCutEntries(
    rebuilt: SpeechCutDocument,
    deletedEntries: List<SpeechCutEntry>,
): SpeechCutDocument {
    val history = deletedEntries.filter { it.deleted }
    if (history.isEmpty()) return rebuilt
    val usedIds = history.mapTo(HashSet()) { it.id }
    val active = rebuilt.activeEntries.map { entry ->
        var id = entry.id
        var suffix = 0
        while (!usedIds.add(id)) {
            id = "${entry.id}-active-${++suffix}"
        }
        when (entry) {
            is SpeechCutEntry.Utterance -> entry.copy(id = id)
            is SpeechCutEntry.Pause -> entry.copy(id = id)
        }
    }
    return rebuilt.copy(entries = (history + active).sortedBy { it.startMillis })
}

// ───────────────────── 2. 关键词定位搜索 ─────────────────────

/**
 * 关键词定位搜索：忽略大小写，同时匹配语句原文与译文，按文档顺序返回命中的 `entry.id` 列表。
 */
fun searchSpeechCut(
    doc: SpeechCutDocument,
    query: String,
    includeDeleted: Boolean = true,
): List<String> {
    val needle = query.trim()
    if (needle.isEmpty()) return emptyList()
    return doc.entries.mapNotNull { entry ->
        if (entry !is SpeechCutEntry.Utterance) return@mapNotNull null
        if (!includeDeleted && entry.deleted) return@mapNotNull null
        val matchedText = entry.text.contains(needle, ignoreCase = true)
        val matchedTrans = entry.translation?.contains(needle, ignoreCase = true) == true
        if (matchedText || matchedTrans) entry.id else null
    }
}

// ───────────────────── 3. 删除区间合并与便捷收集 ─────────────────────

/** 规范化并合并重叠或首尾相连的删除区间，返回严格递增、互不相交的区间列表。 */
fun mergeCutRanges(ranges: List<ClipRange>): List<ClipRange> {
    if (ranges.isEmpty()) return emptyList()
    val sorted = ranges.asSequence()
        .map { ClipRange(it.startMillis.coerceAtLeast(0L), it.endMillis) }
        .filter { it.endMillis > it.startMillis }
        .sortedWith(compareBy<ClipRange> { it.startMillis }.thenBy { it.endMillis })
        .toList()
    if (sorted.size <= 1) return sorted

    val merged = ArrayList<ClipRange>(sorted.size)
    var current = sorted[0]
    for (i in 1 until sorted.size) {
        val next = sorted[i]
        if (next.startMillis <= current.endMillis) {
            current = ClipRange(current.startMillis, maxOf(current.endMillis, next.endMillis))
        } else {
            merged += current
            current = next
        }
    }
    merged += current
    return merged
}

private fun pauseCutRangeWithPadding(
    doc: SpeechCutDocument,
    entryIndex: Int,
    pause: SpeechCutEntry.Pause,
    safeOptions: SpeechCutOptions,
): ClipRange? {
    val dur = pause.durationMillis
    if (dur < safeOptions.minPauseMillis) return null
    val pad = safeOptions.keepPausePaddingMillis
    if (dur <= pad) return null

    val hasUtteranceBefore = doc.entries.subList(0, entryIndex).any { it is SpeechCutEntry.Utterance && !it.deleted }
    val hasUtteranceAfter = doc.entries.subList(entryIndex + 1, doc.entries.size).any { it is SpeechCutEntry.Utterance && !it.deleted }

    val (leftPad, rightPad) = when {
        hasUtteranceBefore && hasUtteranceAfter -> {
            val left = pad / 2L
            left to (pad - left)
        }
        !hasUtteranceBefore && hasUtteranceAfter -> 0L to pad
        hasUtteranceBefore && !hasUtteranceAfter -> pad to 0L
        else -> {
            val left = pad / 2L
            left to (pad - left)
        }
    }

    val cutStart = pause.startMillis + leftPad
    val cutEnd = pause.endMillis - rightPad
    return if (cutEnd > cutStart) ClipRange(cutStart, cutEnd) else null
}

/**
 * 收集文档中所有未删除静音停顿的删减区间，自动保留 `options.keepPausePaddingMillis` 防声音切秃。
 */
fun collectSilenceCutRanges(
    doc: SpeechCutDocument,
    options: SpeechCutOptions = SpeechCutOptions(),
): List<ClipRange> {
    val safeOptions = options.sanitized()
    val raw = ArrayList<ClipRange>()
    doc.entries.forEachIndexed { idx, entry ->
        if (entry is SpeechCutEntry.Pause && !entry.deleted) {
            pauseCutRangeWithPadding(doc, idx, entry, safeOptions)?.let { raw += it }
        }
    }
    return mergeCutRanges(raw)
}

/**
 * 收集文档中所有未删除的水词/口癖与重复口吃语句的删减区间。
 */
fun collectFillerCutRanges(doc: SpeechCutDocument): List<ClipRange> {
    val raw = doc.entries.mapNotNull { entry ->
        if (entry is SpeechCutEntry.Utterance && !entry.deleted && (entry.isFiller || entry.isRepeat)) {
            ClipRange(entry.startMillis, entry.endMillis)
        } else {
            null
        }
    }
    return mergeCutRanges(raw)
}

/**
 * 收集指定条目集合的删减区间（停顿条目自动套用 `keepPausePaddingMillis` 留白保护，语句条目删整句）。
 */
fun collectEntryCutRanges(
    doc: SpeechCutDocument,
    entryIds: Set<String>,
    options: SpeechCutOptions = SpeechCutOptions(),
): List<ClipRange> {
    if (entryIds.isEmpty()) return emptyList()
    val safeOptions = options.sanitized()
    val raw = ArrayList<ClipRange>(entryIds.size)
    doc.entries.forEachIndexed { idx, entry ->
        if (entry.id !in entryIds) return@forEachIndexed
        when (entry) {
            is SpeechCutEntry.Utterance -> {
                if (entry.endMillis > entry.startMillis) {
                    raw += ClipRange(entry.startMillis, entry.endMillis)
                }
            }
            is SpeechCutEntry.Pause -> {
                val relaxed = safeOptions.copy(minPauseMillis = 1L)
                pauseCutRangeWithPadding(doc, idx, entry, relaxed)?.let { raw += it }
            }
        }
    }
    return mergeCutRanges(raw)
}

// ───────────────────── 4. 时间线非破坏性删减与拆分 ─────────────────────

private fun timelineOffsetToSourceOffset(timelineOffsetMillis: Long, speed: Float): Long {
    if (timelineOffsetMillis <= 0L) return 0L
    val safeSpeed = sanitizeSpeed(speed)
    if (safeSpeed == 1f) return timelineOffsetMillis
    return (timelineOffsetMillis.toDouble() * safeSpeed.toDouble()).roundToLong().coerceAtLeast(0L)
}

private data class SegmentCutExecution(
    val segments: List<ClipSegment>,
    val effectiveCutRanges: List<ClipRange>,
)

private fun executeSpeechCutOnSegments(
    segments: List<ClipSegment>,
    cutRanges: List<ClipRange>,
): SegmentCutExecution {
    if (segments.isEmpty()) return SegmentCutExecution(emptyList(), emptyList())
    val mergedCuts = mergeCutRanges(cutRanges)
    if (mergedCuts.isEmpty()) return SegmentCutExecution(segments, emptyList())

    val result = ArrayList<ClipSegment>(segments.size)
    val effectiveCuts = ArrayList<ClipRange>(mergedCuts.size)
    var cursor = 0L

    for (segment in segments) {
        val segDuration = segment.durationMillis
        val segStart = cursor
        val segEnd = cursor + segDuration
        cursor = segEnd

        if (segDuration <= 0L) continue

        // 计算落在本片段内的局部删除区间（相对于 segStart）
        val localCuts = ArrayList<ClipRange>()
        for (cut in mergedCuts) {
            if (cut.endMillis <= segStart) continue
            if (cut.startMillis >= segEnd) break
            val localStart = (maxOf(cut.startMillis, segStart) - segStart).coerceIn(0L, segDuration)
            val localEnd = (minOf(cut.endMillis, segEnd) - segStart).coerceIn(localStart, segDuration)
            if (localEnd > localStart) {
                localCuts += ClipRange(localStart, localEnd)
            }
        }

        // 未受影响的片段原封不动保留
        if (localCuts.isEmpty()) {
            result += segment
            continue
        }

        // 由局部删除区间反推局部保留区间
        val keptLocal = ArrayList<ClipRange>(localCuts.size + 1)
        var keepCursor = 0L
        for (cut in localCuts) {
            if (cut.startMillis > keepCursor) {
                keptLocal += ClipRange(keepCursor, cut.startMillis)
            }
            if (cut.endMillis > keepCursor) {
                keepCursor = cut.endMillis
            }
        }
        if (keepCursor < segDuration) {
            keptLocal += ClipRange(keepCursor, segDuration)
        }

        if (keptLocal.isEmpty()) {
            effectiveCuts += ClipRange(segStart, segEnd)
            continue
        }

        when (segment) {
            is ClipSegment.Video -> {
                val speed = sanitizeSpeed(segment.speed)
                val segSourceStart = segment.inMillis
                val segSourceEnd = segment.outMillis
                val survivingParts = ArrayList<Pair<ClipRange, ClipRange>>(keptLocal.size)
                for (kept in keptLocal) {
                    val (newIn, newOut) = if (segment.reversed) {
                        val revOut = if (kept.startMillis == 0L) {
                            segSourceEnd
                        } else {
                            (segSourceEnd - timelineOffsetToSourceOffset(kept.startMillis, speed))
                                .coerceIn(segSourceStart, segSourceEnd)
                        }
                        val revIn = if (kept.endMillis == segDuration) {
                            segSourceStart
                        } else {
                            (segSourceEnd - timelineOffsetToSourceOffset(kept.endMillis, speed))
                                .coerceIn(segSourceStart, revOut)
                        }
                        revIn to revOut
                    } else {
                        val fwdIn = if (kept.startMillis == 0L) {
                            segSourceStart
                        } else {
                            (segSourceStart + timelineOffsetToSourceOffset(kept.startMillis, speed))
                                .coerceIn(segSourceStart, segSourceEnd)
                        }
                        val fwdOut = if (kept.endMillis == segDuration) {
                            segSourceEnd
                        } else {
                            (segSourceStart + timelineOffsetToSourceOffset(kept.endMillis, speed))
                                .coerceIn(fwdIn, segSourceEnd)
                        }
                        fwdIn to fwdOut
                    }
                    if (newOut <= newIn) continue
                    val outDuration = scaledDurationMillis(newOut - newIn, speed)
                    if (outDuration < MIN_VIDEO_MILLIS) continue
                    survivingParts += kept to ClipRange(newIn, newOut)
                }
                val survivingTimeline = survivingParts.map { (kept, _) ->
                    ClipRange(segStart + kept.startMillis, segStart + kept.endMillis)
                }
                for ((idx, pair) in survivingParts.withIndex()) {
                    val (kept, range) = pair
                    val outDuration = scaledDurationMillis(range.endMillis - range.startMillis, speed)
                    val keepFadeIn = kept.startMillis == 0L
                    val keepFadeOut = kept.endMillis == segDuration
                    val (vIn, vOut) = sanitizeFadePair(
                        if (keepFadeIn) segment.fadeInMillis else 0L,
                        if (keepFadeOut) segment.fadeOutMillis else 0L,
                        outDuration,
                    )
                    val (aIn, aOut) = sanitizeFadePair(
                        if (keepFadeIn) segment.audioFadeInMillis else 0L,
                        if (keepFadeOut) segment.audioFadeOutMillis else 0L,
                        outDuration,
                    )
                    result += segment.copy(
                        id = if (survivingParts.size == 1 && idx == 0) segment.id else UUID.randomUUID().toString(),
                        range = range,
                        fadeInMillis = vIn,
                        fadeOutMillis = vOut,
                        audioFadeInMillis = aIn,
                        audioFadeOutMillis = aOut,
                        transitionOut = if (idx == survivingParts.lastIndex) segment.transitionOut else null,
                    )
                }
                // 反算该段实际被裁除的时间轴区间（自动吸收因不足 MIN_VIDEO_MILLIS 被舍弃的残片）
                var remCursor = segStart
                for (keptRange in survivingTimeline) {
                    if (keptRange.startMillis > remCursor) {
                        effectiveCuts += ClipRange(remCursor, keptRange.startMillis)
                    }
                    if (keptRange.endMillis > remCursor) {
                        remCursor = keptRange.endMillis
                    }
                }
                if (remCursor < segEnd) {
                    effectiveCuts += ClipRange(remCursor, segEnd)
                }
            }
            is ClipSegment.Still -> {
                val remainingMillis = keptLocal.sumOf { it.endMillis - it.startMillis }
                if (remainingMillis >= ClipProject.MIN_STILL_MILLIS) {
                    result += segment.copy(
                        durationMillis = remainingMillis.coerceAtMost(ClipProject.MAX_STILL_MILLIS),
                    )
                    for (cut in localCuts) {
                        effectiveCuts += ClipRange(segStart + cut.startMillis, segStart + cut.endMillis)
                    }
                } else {
                    effectiveCuts += ClipRange(segStart, segEnd)
                }
            }
        }
    }

    return SegmentCutExecution(result, mergeCutRanges(effectiveCuts))
}

/**
 * 将项目时间轴上的删除区间 [cutRanges] 精确映射并应用到 [segments]：
 * - 未受删除区间影响的片段原样保留（包括 ID 与全部属性）；
 * - 受影响的 [ClipSegment.Video] 严格按 `speed` 缩放反算素材坐标，拆分为保留段或整段裁除，
 *   并按 [MIN_VIDEO_MILLIS] 过滤极短残片；
 * - 受影响的 [ClipSegment.Still] 扣除被删时长，剩余不足 [ClipProject.MIN_STILL_MILLIS] 时裁除。
 */
fun applySpeechCutToSegments(
    segments: List<ClipSegment>,
    cutRanges: List<ClipRange>,
): List<ClipSegment> = executeSpeechCutOnSegments(segments, cutRanges).segments

/**
 * 在口播语句/停顿边界 [timelineMillis] 处拆分时间线片段（对应剪映工具条的「拆分」按钮）。
 *
 * 若切点越界、落在接缝或会产生短于下限的碎片，原样返回 [segments]。
 */
fun splitSegmentsAtSpeechBoundary(
    segments: List<ClipSegment>,
    timelineMillis: Long,
): List<ClipSegment> {
    val located = resolvePlayheadSegment(segments, timelineMillis) ?: return segments
    val (index, offset) = located
    val target = segments.getOrNull(index) ?: return segments
    val halves = splitSegment(target, offset) ?: return segments
    return segments.toMutableList().apply {
        set(index, halves.first)
        add(index + 1, halves.second)
    }
}

// ───────────────────── 5. 剪后字幕与文档时间轴同步前移 ─────────────────────

private fun removedBefore(timestampMillis: Long, mergedCuts: List<ClipRange>): Long {
    var removed = 0L
    for (cut in mergedCuts) {
        if (cut.startMillis >= timestampMillis) break
        removed += minOf(timestampMillis, cut.endMillis) - cut.startMillis
    }
    return removed
}

/** 计算单个时间点在扣除 [cutRanges] 后前移对齐的新坐标。 */
fun reprojectTimelineMillisAfterCuts(
    timelineMillis: Long,
    cutRanges: List<ClipRange>,
): Long {
    if (timelineMillis <= 0L) return 0L
    val mergedCuts = mergeCutRanges(cutRanges)
    if (mergedCuts.isEmpty()) return timelineMillis
    return (timelineMillis - removedBefore(timelineMillis, mergedCuts)).coerceAtLeast(0L)
}

/**
 * 剪完口播后将剩余字幕时间轴同步前移对齐：
 * - 完整落入删除区间的字幕会被裁除；
 * - 位于删除区间之后的字幕整体前移对应被删时长；
 * - 与删除区间部分重叠的字幕截断重叠部分并前移对齐。
 */
fun reprojectCuesAfterCuts(
    cues: List<SubtitleCue>,
    cutRanges: List<ClipRange>,
): List<SubtitleCue> {
    if (cues.isEmpty()) return emptyList()
    val mergedCuts = mergeCutRanges(cutRanges)
    if (mergedCuts.isEmpty()) {
        return cues.sortedWith(compareBy<SubtitleCue> { it.startMillis }.thenBy { it.endMillis })
    }
    return cues.mapNotNull { cue ->
        if (cue.endMillis <= cue.startMillis) return@mapNotNull null
        val newStart = (cue.startMillis - removedBefore(cue.startMillis, mergedCuts)).coerceAtLeast(0L)
        val newEnd = (cue.endMillis - removedBefore(cue.endMillis, mergedCuts)).coerceAtLeast(newStart)
        if (newEnd <= newStart) null else cue.copy(startMillis = newStart, endMillis = newEnd)
    }.sortedWith(compareBy<SubtitleCue> { it.startMillis }.thenBy { it.endMillis })
}

/**
 * 在执行删减后同步更新 [SpeechCutDocument]：
 * - 保留的条目时间轴前移对齐；
 * - 被删除的条目以 `deleted = true` 快照保留在对应锚点位置，供 UI 切换「显示/隐藏已删片段」。
 */
fun reprojectDocumentAfterCuts(
    doc: SpeechCutDocument,
    cutRanges: List<ClipRange>,
    options: SpeechCutOptions = SpeechCutOptions(),
): SpeechCutDocument {
    val mergedCuts = mergeCutRanges(cutRanges)
    if (mergedCuts.isEmpty()) return doc
    val safeOptions = options.sanitized()
    val newTotal = (doc.totalDurationMillis - removedBefore(doc.totalDurationMillis, mergedCuts)).coerceAtLeast(0L)
    val usedIds = doc.entries.mapTo(HashSet(doc.entries.size)) { it.id }
    val updated = ArrayList<SpeechCutEntry>(doc.entries.size)

    fun allocateDeletedId(baseId: String): String {
        var idx = 1
        var candidate = "$baseId-del"
        while (!usedIds.add(candidate)) {
            candidate = "$baseId-del-${++idx}"
        }
        return candidate
    }

    for (entry in doc.entries) {
        if (entry.deleted) {
            val anchor = (entry.startMillis - removedBefore(entry.startMillis, mergedCuts)).coerceAtLeast(0L)
            val keptSpan = entry.durationMillis
            updated += when (entry) {
                is SpeechCutEntry.Utterance -> entry.copy(startMillis = anchor, endMillis = anchor + keptSpan)
                is SpeechCutEntry.Pause -> entry.copy(startMillis = anchor, endMillis = anchor + keptSpan)
            }
            continue
        }

        val removedAtStart = removedBefore(entry.startMillis, mergedCuts)
        val removedAtEnd = removedBefore(entry.endMillis, mergedCuts)
        val removedInside = (removedAtEnd - removedAtStart).coerceAtLeast(0L)
        val newStart = (entry.startMillis - removedAtStart).coerceAtLeast(0L)
        val newEnd = (entry.endMillis - removedAtEnd).coerceAtLeast(newStart)

        when (entry) {
            is SpeechCutEntry.Utterance -> {
                if (newEnd <= newStart) {
                    updated += entry.copy(
                        startMillis = newStart,
                        endMillis = newStart + entry.durationMillis,
                        deleted = true,
                    )
                } else {
                    updated += entry.copy(startMillis = newStart, endMillis = newEnd, deleted = false)
                }
            }
            is SpeechCutEntry.Pause -> {
                if (removedInside == 0L) {
                    updated += entry.copy(startMillis = newStart, endMillis = newEnd, deleted = false)
                } else {
                    val remaining = newEnd - newStart
                    if (remaining < safeOptions.minPauseMillis) {
                        // 静音已被裁切到阈值以下：保留已删停顿快照供 UI 切换显示
                        updated += entry.copy(
                            startMillis = newStart,
                            endMillis = newStart + removedInside,
                            deleted = true,
                        )
                    } else {
                        updated += entry.copy(
                            id = allocateDeletedId(entry.id),
                            startMillis = newStart,
                            endMillis = newStart + removedInside,
                            deleted = true,
                        )
                        updated += entry.copy(startMillis = newStart, endMillis = newEnd, deleted = false)
                    }
                }
            }
        }
    }

    return SpeechCutDocument(entries = updated, totalDurationMillis = newTotal)
}

/**
 * 一步执行剪口播删减：同步裁剪时间线片段、前移字幕时间轴，并产出含已删快照的新文档。
 */
fun applySpeechCut(
    segments: List<ClipSegment>,
    cues: List<SubtitleCue>,
    document: SpeechCutDocument,
    cutRanges: List<ClipRange>,
    options: SpeechCutOptions = SpeechCutOptions(),
): SpeechCutApplyResult {
    val mergedCuts = mergeCutRanges(cutRanges)
    if (mergedCuts.isEmpty()) {
        return SpeechCutApplyResult(
            segments = segments,
            cues = cues,
            document = document,
            appliedCutRanges = emptyList(),
            removedDurationMillis = 0L,
            deletedEntries = emptyList(),
        )
    }
    val beforeDuration = totalDurationMs(segments)
    val execution = executeSpeechCutOnSegments(segments, mergedCuts)
    val newSegments = execution.segments
    val effectiveCuts = execution.effectiveCutRanges.ifEmpty { mergedCuts }
    val afterDuration = totalDurationMs(newSegments)
    val newCues = reprojectCuesAfterCuts(cues, effectiveCuts)
    val prevDeletedIds = document.deletedEntries.map { it.id }.toSet()
    val newDoc = reprojectDocumentAfterCuts(document, effectiveCuts, options)
        .copy(totalDurationMillis = afterDuration)
    val newlyDeleted = newDoc.deletedEntries.filterNot { it.id in prevDeletedIds }

    return SpeechCutApplyResult(
        segments = newSegments,
        cues = newCues,
        document = newDoc,
        appliedCutRanges = effectiveCuts,
        removedDurationMillis = (beforeDuration - afterDuration).coerceAtLeast(0L),
        deletedEntries = newlyDeleted,
    )
}
