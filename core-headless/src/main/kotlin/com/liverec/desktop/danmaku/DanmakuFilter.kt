package com.liverec.desktop.danmaku

import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.MonitorConfig
import java.util.Locale

/**
 * 统一弹幕过滤引擎（播放器预览、剪辑工作台、ASS 导出与 Skia 硬压制共用）。
 *
 * 过滤流水线按确定顺序执行：
 * 1. 类型开关（聊天 / 礼物 / SC / 舰长 / 其它）
 * 2. 用户屏蔽（UID 精确匹配或用户名不区分大小写匹配）
 * 3. 关键词子串屏蔽（不区分大小写）
 * 4. 安全正则屏蔽（限制长度并阻断嵌套量词等 ReDoS 风险，非法正则安全忽略）
 * 5. 噪声与字数过滤（纯表情、纯标点符号、最小/最大长度）
 * 6. 重复弹幕滑动窗口折叠（复用 [collapseDuplicateDanmaku]）
 * 7. 1 秒滑动窗口密度限流（SC 豁免，避免高能期刷屏完全遮挡画面）
 */
object DanmakuFilter {

    private const val MAX_REGEX_LENGTH = DanmakuFilterConfig.MAX_REGEX_LENGTH
    private const val MAX_REGEX_GROUP_DEPTH = 16
    private const val MAX_REGEX_QUANTIFIER_BOUND = 100
    private const val MAX_REGEX_MATCH_TEXT_LENGTH = 512
    private const val MAX_REGEX_MATCH_STEPS = 10_000

    private class RegexStepBudgetExceeded : RuntimeException(null, null, false, false)

    private class RegexStepCounter(private val maxSteps: Int) {
        private var steps = 0

        fun consume() {
            if (++steps > maxSteps) throw RegexStepBudgetExceeded()
        }
    }

    private class BoundedCharSequence private constructor(
        private val delegate: CharSequence,
        private val counter: RegexStepCounter,
    ) : CharSequence {
        constructor(delegate: CharSequence, maxSteps: Int = MAX_REGEX_MATCH_STEPS) :
            this(delegate, RegexStepCounter(maxSteps))

        override val length: Int get() = delegate.length

        override fun get(index: Int): Char {
            counter.consume()
            return delegate[index]
        }

        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
            BoundedCharSequence(delegate.subSequence(startIndex, endIndex), counter)

        override fun toString(): String = delegate.toString()
    }

    private val COLLAPSED_SUFFIX_REGEX = Regex("""^(.+?)( \(x\d+\))$""")
    private val BRACKET_EMOTE_ONLY_REGEX = Regex("""^(?:\s*\[[^\[\]]{1,16}\]\s*)+$""")

    /** 按换行或中英文逗号解析关键词规则。 */
    fun parseKeywords(raw: String): List<String> = DanmakuFilterConfig.parseRuleList(raw)

    /** 按换行或中英文逗号解析屏蔽用户（用户名或 UID）规则。 */
    fun parseUsers(raw: String): List<String> = DanmakuFilterConfig.parseRuleList(raw)

    /** 按行解析正则规则（保留 `{m,n}` 中的逗号）。 */
    fun parseRegexes(raw: String): List<String> = DanmakuFilterConfig.parseRegexList(raw)

    /**
     * 安全编译单条用户正则：超长、含明显 ReDoS 风险（嵌套量词/反向引用/超大重复上限）或语法非法时返回 `null`。
     */
    fun compileSafeRegex(pattern: String): Regex? {
        val trimmed = pattern.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_REGEX_LENGTH) return null
        if (isPotentiallyDangerousRegex(trimmed)) return null
        return runCatching { Regex(trimmed, RegexOption.IGNORE_CASE) }.getOrNull()
    }

    /** 返回规则列表中所有无法安全编译的正则原文，便于设置页给出即时校验提示。 */
    fun findInvalidRegexes(patterns: List<String>): List<String> =
        patterns.map { it.trim() }.filter { it.isNotEmpty() && compileSafeRegex(it) == null }

    /**
     * 从旧版 [MonitorConfig] 顶层开关推导兼容的 [DanmakuFilterConfig]。
     */
    fun fromLegacy(monitorConfig: MonitorConfig): DanmakuFilterConfig =
        DanmakuFilterConfig(
            collapseDuplicates = monitorConfig.filterDuplicateDanmaku,
            allowGift = monitorConfig.recordDanmakuGift,
            allowSuperChat = monitorConfig.recordDanmakuSuperChat,
        ).sanitized()

    /**
     * 预编译的静态过滤规则（类型、用户、关键词、安全正则、表情/符号与字数长度）。
     */
    class CompiledFilter internal constructor(
        val config: DanmakuFilterConfig,
        private val blockedUserNamesLower: Set<String>,
        private val blockedUids: Set<Long>,
        private val blockedKeywords: List<String>,
        private val compiledRegexes: List<Regex>,
    ) {
        fun acceptsStatic(item: DanmakuItem): Boolean {
            if (!isKindAllowed(item.kind, config)) return false
            if (isUserBlocked(item, blockedUserNamesLower, blockedUids)) return false
            if (isKeywordBlocked(item.text, blockedKeywords)) return false
            if (isRegexBlocked(item.text, compiledRegexes)) return false
            if (config.filterEmoteOnly && isEmoteOnly(item)) return false
            if (config.filterSymbolOnly && isSymbolOnly(item)) return false
            if (config.minTextLength > 0 || config.maxTextLength > 0) {
                val trimmed = item.text.trim()
                val len = trimmed.codePointCount(0, trimmed.length)
                if (config.minTextLength > 0 && len < config.minTextLength) return false
                if (config.maxTextLength > 0 && len > config.maxTextLength) return false
            }
            return true
        }
    }

    /** 将配置预编译为可复用的 [CompiledFilter]，避免实时流逐条重复解析规则与编译正则。 */
    fun compile(config: DanmakuFilterConfig): CompiledFilter {
        val clean = config.sanitized()
        val blockedUserNamesLower = HashSet<String>(clean.blockedUsers.size)
        val blockedUids = HashSet<Long>()
        for (rawUser in clean.blockedUsers) {
            val lower = rawUser.lowercase(Locale.ROOT)
            blockedUserNamesLower += lower
            val uidCandidate = if (lower.startsWith("uid:")) rawUser.substring(4).trim() else rawUser
            uidCandidate.toLongOrNull()?.takeIf { it > 0L }?.let { blockedUids += it }
        }
        return CompiledFilter(
            config = clean,
            blockedUserNamesLower = blockedUserNamesLower,
            blockedUids = blockedUids,
            blockedKeywords = clean.blockedKeywords,
            compiledRegexes = clean.blockedRegexes.mapNotNull(::compileSafeRegex),
        )
    }

    /**
     * 面向实时弹幕流的有状态增量过滤器：
     * - 仅在配置变更时重新编译规则；
     * - 支持重复弹幕滑动窗口抑制（SC/礼物/舰长豁免）；
     * - 支持 1 秒滑动窗口密度限流（SC 豁免）。
     */
    class LiveStreamFilter(initialConfig: DanmakuFilterConfig = DanmakuFilterConfig()) {
        private var compiled: CompiledFilter = compile(initialConfig)
        private val recentChatByKey = LinkedHashMap<Pair<String, String>, Long>()
        private val rateWindow = ArrayDeque<Long>()

        fun updateConfig(config: DanmakuFilterConfig) {
            val clean = config.sanitized()
            if (clean != compiled.config) {
                compiled = compile(clean)
            }
        }

        fun reset() {
            recentChatByKey.clear()
            rateWindow.clear()
        }

        fun accept(item: DanmakuItem): Boolean {
            val current = compiled
            if (!current.acceptsStatic(item)) return false

            val now = item.atMillis
            val cfg = current.config

            val dupKey = if (cfg.collapseDuplicates && item.kind == DanmakuKind.CHAT) {
                val windowMs = cfg.duplicateWindowMillis
                val iter = recentChatByKey.entries.iterator()
                while (iter.hasNext()) {
                    val entry = iter.next()
                    if (now - entry.value > windowMs) iter.remove() else break
                }
                val normalizedText = item.text.trim().lowercase(Locale.ROOT)
                val emoteSig = if (item.emotes.isEmpty()) {
                    ""
                } else {
                    item.emotes.entries
                        .sortedBy { it.key }
                        .joinToString("\u0000") { "${it.key}=${it.value.url}" }
                }
                val key = normalizedText to emoteSig
                val prevAt = recentChatByKey[key]
                if (prevAt != null && now - prevAt <= windowMs) {
                    return false
                }
                key
            } else {
                null
            }

            if (cfg.maxPerSecond > 0 && item.kind != DanmakuKind.SUPER_CHAT) {
                while (rateWindow.isNotEmpty() && now - rateWindow.first() >= 1_000L) {
                    rateWindow.removeFirst()
                }
                if (rateWindow.size >= cfg.maxPerSecond) {
                    return false
                }
                rateWindow.addLast(now)
            }

            if (dupKey != null) {
                // 先删后插以维持时间戳单调递增顺序，确保过期清理遇到首个未过期项即可 break
                recentChatByKey.remove(dupKey)
                recentChatByKey[dupKey] = now
            }

            return true
        }
    }

    /**
     * 对弹幕列表执行完整过滤、可选去重折叠与可选密度限流。
     */
    fun apply(
        items: List<DanmakuItem>,
        config: DanmakuFilterConfig,
    ): List<DanmakuItem> {
        if (items.isEmpty()) return emptyList()
        val compiled = compile(config)
        val clean = compiled.config
        val stage1 = ArrayList<DanmakuItem>(items.size)
        for (item in items) {
            if (compiled.acceptsStatic(item)) {
                stage1 += item
            }
        }

        if (stage1.isEmpty()) return emptyList()

        val needTimeOrder = clean.collapseDuplicates || clean.maxPerSecond > 0
        var current: List<DanmakuItem> = if (needTimeOrder) {
            stage1.sortedBy { it.atMillis }
        } else {
            stage1
        }

        if (clean.collapseDuplicates) {
            current = collapseDuplicateDanmaku(current, windowMillis = clean.duplicateWindowMillis)
        }

        if (clean.maxPerSecond > 0) {
            current = limitDensityPerSecond(current, clean.maxPerSecond)
        }

        return current
    }

    private fun isKindAllowed(kind: DanmakuKind, config: DanmakuFilterConfig): Boolean = when (kind) {
        DanmakuKind.CHAT -> config.allowChat
        DanmakuKind.GIFT -> config.allowGift
        DanmakuKind.SUPER_CHAT -> config.allowSuperChat
        DanmakuKind.MEMBER -> config.allowMember
        DanmakuKind.OTHER -> config.allowOther
    }

    private fun isUserBlocked(
        item: DanmakuItem,
        blockedNamesLower: Set<String>,
        blockedUids: Set<Long>,
    ): Boolean {
        if (blockedNamesLower.isEmpty() && blockedUids.isEmpty()) return false
        if (item.uid > 0L && item.uid in blockedUids) return true
        if (item.user.isNotBlank() && item.user.trim().lowercase(Locale.ROOT) in blockedNamesLower) return true
        return false
    }

    private fun isKeywordBlocked(text: String, keywords: List<String>): Boolean {
        if (keywords.isEmpty() || text.isEmpty()) return false
        for (keyword in keywords) {
            if (text.contains(keyword, ignoreCase = true)) return true
        }
        return false
    }

    private fun isRegexBlocked(text: String, regexes: List<Regex>): Boolean {
        if (regexes.isEmpty() || text.isEmpty()) return false
        val bounded = if (text.length > MAX_REGEX_MATCH_TEXT_LENGTH) {
            text.substring(0, MAX_REGEX_MATCH_TEXT_LENGTH)
        } else {
            text
        }
        for (regex in regexes) {
            try {
                if (regex.containsMatchIn(BoundedCharSequence(bounded))) return true
            } catch (_: RegexStepBudgetExceeded) {
                // 超出字符访问预算的这条规则对当前弹幕按不匹配处理，继续评估其余规则。
                continue
            } catch (_: StackOverflowError) {
                // JVM 正则的递归深度也可能先于字符预算耗尽。
                continue
            }
        }
        return false
    }

    /** 判断一条弹幕是否仅由表情图 / `[表情]` / Unicode Emoji 组成且不含正文文字。 */
    fun isEmoteOnly(item: DanmakuItem): Boolean {
        val trimmed = item.text.trim()
        if (trimmed.isEmpty()) return false
        if (item.emotes.isNotEmpty()) {
            if (item.emotes.containsKey(trimmed) || item.emotes.containsKey(item.text)) return true
            COLLAPSED_SUFFIX_REGEX.matchEntire(trimmed)?.let { m ->
                if (item.emotes.containsKey(m.groupValues[1])) return true
            }
            var cursor = 0
            var matchedAny = false
            val remaining = StringBuilder(trimmed.length)
            while (cursor < trimmed.length) {
                if (trimmed[cursor] == '[') {
                    val close = trimmed.indexOf(']', cursor + 1)
                    if (close > cursor) {
                        val token = trimmed.substring(cursor, close + 1)
                        if (item.emotes.containsKey(token)) {
                            matchedAny = true
                            cursor = close + 1
                            continue
                        }
                    }
                }
                remaining.append(trimmed[cursor])
                cursor++
            }
            if (matchedAny && remaining.toString().isBlank()) return true
        }
        if (BRACKET_EMOTE_ONLY_REGEX.matches(trimmed)) return true
        return isPureUnicodeEmoji(trimmed)
    }

    /**
     * 判断一条弹幕是否为纯标点/符号/空白串（无任何汉字、字母或数字，如 `???`、`...`、`！！！`）。
     * 含数字/字母/汉字的弹幕（如 `666`、`哈哈`、`www`）以及表情弹幕不被判为纯符号。
     */
    fun isSymbolOnly(item: DanmakuItem): Boolean {
        if (item.emotes.isNotEmpty()) return false
        val text = item.text
        if (text.isBlank()) return true
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (Character.isLetterOrDigit(cp)) return false
            i += Character.charCount(cp)
        }
        if (isPureUnicodeEmoji(text.trim())) return false
        return true
    }

    private fun isPureUnicodeEmoji(text: String): Boolean {
        if (text.isEmpty()) return false
        var hasEmoji = false
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            when {
                Character.isWhitespace(cp) -> continue
                cp == 0xFE0F || cp == 0xFE0E || cp == 0x200D || cp == 0x20E3 -> continue
                isEmojiCodePoint(cp) -> hasEmoji = true
                else -> return false
            }
        }
        return hasEmoji
    }

    private fun isEmojiCodePoint(cp: Int): Boolean =
        cp in 0x1F300..0x1FAFF ||
            cp in 0x2600..0x27BF ||
            cp in 0x2300..0x23FF ||
            cp in 0x1F1E6..0x1F1FF

    /**
     * 1 秒滑动窗口密度限流：限制任意连续 1000ms 内的普通弹幕上限，醒目留言（SC）完全豁免。
     */
    private fun limitDensityPerSecond(
        items: List<DanmakuItem>,
        maxPerSecond: Int,
    ): List<DanmakuItem> {
        if (maxPerSecond <= 0 || items.isEmpty()) return items
        val result = ArrayList<DanmakuItem>(items.size)
        val window = ArrayDeque<Long>(maxPerSecond)
        for (item in items) {
            if (item.kind == DanmakuKind.SUPER_CHAT) {
                result += item
                continue
            }
            val t = item.atMillis
            while (window.isNotEmpty() && t - window.first() >= 1_000L) {
                window.removeFirst()
            }
            if (window.size < maxPerSecond) {
                window.addLast(t)
                result += item
            }
        }
        return result
    }

    private data class RegexGroupScan(
        val contentStart: Int,
        val branchStarts: MutableList<Int> = ArrayList(),
    )

    private data class FirstRegexAtom(
        val chars: Set<Char>? = null,
        val wildcard: Boolean = false,
        val unknown: Boolean = false,
    )

    /** 阻断紧邻的两个无界通配符，例如 `.*.*`、`.+.+` 及其混合形式。 */
    private fun hasAdjacentUnboundedWildcards(pattern: String): Boolean {
        var inCharClass = false
        var classStart = false
        var i = 0
        while (i < pattern.length) {
            val ch = pattern[i]
            if (ch == '\\') {
                i += if (i + 1 < pattern.length) 2 else 1
                continue
            }
            if (inCharClass) {
                if (ch == ']' && !classStart) inCharClass = false
                classStart = false
                i++
                continue
            }
            if (ch == '[') {
                inCharClass = true
                classStart = true
                i++
                continue
            }
            if (ch != '.') {
                i++
                continue
            }

            val quantifierEnd = unboundedQuantifierEnd(pattern, i + 1)
            if (quantifierEnd == null) {
                i++
                continue
            }
            val nextWildcard = quantifierEnd < pattern.length && pattern[quantifierEnd] == '.'
            if (nextWildcard && unboundedQuantifierEnd(pattern, quantifierEnd + 1) != null) return true
            i = quantifierEnd
        }
        return false
    }

    private fun unboundedQuantifierEnd(pattern: String, index: Int): Int? {
        if (index >= pattern.length) return null
        val end = when (pattern[index]) {
            '*', '+' -> index + 1
            '{' -> parseBraceQuantifier(pattern, index)?.takeIf { it.unbounded }?.nextIndex
            else -> null
        } ?: return null
        return if (end < pattern.length && (pattern[end] == '?' || pattern[end] == '+')) end + 1 else end
    }

    /** 对重复分组中的分支首字符做保守重叠判断，拒绝 `(a|aa)+` 等高回溯模式。 */
    private fun hasOverlappingAlternationQuantifier(pattern: String): Boolean {
        val groups = java.util.ArrayDeque<RegexGroupScan>()
        var inCharClass = false
        var classStart = false
        var i = 0
        while (i < pattern.length) {
            val ch = pattern[i]
            if (ch == '\\') {
                i += if (i + 1 < pattern.length) 2 else 1
                continue
            }
            if (inCharClass) {
                if (ch == ']' && !classStart) inCharClass = false
                classStart = false
                i++
                continue
            }
            when (ch) {
                '[' -> {
                    inCharClass = true
                    classStart = true
                    i++
                }
                '(' -> {
                    val contentStart = when {
                        pattern.startsWith("(?<=", i) || pattern.startsWith("(?<!", i) -> i + 4
                        pattern.startsWith("(?:", i) || pattern.startsWith("(?=", i) || pattern.startsWith("(?!", i) -> i + 3
                        else -> i + 1
                    }
                    groups.addLast(RegexGroupScan(contentStart))
                    i++
                }
                '|' -> {
                    groups.peekLast()?.branchStarts?.add(i + 1)
                    i++
                }
                ')' -> {
                    if (groups.isNotEmpty()) {
                        val group = groups.removeLast()
                        val quantifier = pattern.getOrNull(i + 1)
                        val repeats = quantifier == '*' || quantifier == '+' ||
                            (quantifier == '{' && parseBraceQuantifier(pattern, i + 1)?.let {
                                it.unbounded || it.maxRepeat > 1
                            } == true)
                        if (group.branchStarts.isNotEmpty() && repeats) {
                            val starts = listOf(group.contentStart) + group.branchStarts
                            val atoms = starts.mapIndexed { index, start ->
                                val end = if (index < group.branchStarts.size) group.branchStarts[index] - 1 else i
                                firstRegexAtom(pattern.substring(start, end))
                            }
                            for (left in atoms.indices) {
                                for (right in left + 1 until atoms.size) {
                                    if (firstAtomsOverlap(atoms[left], atoms[right])) return true
                                }
                            }
                        }
                    }
                    i++
                }
                else -> i++
            }
        }
        return false
    }

    private fun firstRegexAtom(branch: String): FirstRegexAtom? {
        var index = 0
        while (index < branch.length && branch[index] == '^') index++
        if (index >= branch.length) return null
        return when (val first = branch[index]) {
            '.' -> FirstRegexAtom(wildcard = true)
            '[' -> {
                val end = branch.indexOf(']', index + 1)
                if (end < 0 || branch.getOrNull(index + 1) == '^') return FirstRegexAtom(unknown = true)
                val chars = LinkedHashSet<Char>()
                var cursor = index + 1
                while (cursor < end) {
                    val startChar = branch[cursor]
                    if (startChar == '\\') return FirstRegexAtom(unknown = true)
                    if (cursor + 2 < end && branch[cursor + 1] == '-') {
                        val endChar = branch[cursor + 2]
                        if (endChar < startChar || endChar.code - startChar.code > 512) {
                            return FirstRegexAtom(unknown = true)
                        }
                        for (code in startChar.code..endChar.code) chars += code.toChar()
                        cursor += 3
                    } else {
                        chars += startChar
                        cursor++
                    }
                }
                FirstRegexAtom(chars = chars)
            }
            '\\' -> {
                if (index + 1 >= branch.length) return FirstRegexAtom(unknown = true)
                when (val escaped = branch[index + 1]) {
                    'd' -> FirstRegexAtom(chars = ('0'..'9').toSet())
                    'w' -> FirstRegexAtom(chars = (('a'..'z') + ('A'..'Z') + ('0'..'9') + '_').toSet())
                    's' -> FirstRegexAtom(chars = setOf(' ', '\t', '\n', '\r', '\u000B', '\u000C'))
                    'D', 'W', 'S', 'p', 'P', 'b', 'B', 'A', 'G', 'Z', 'z' -> FirstRegexAtom(unknown = true)
                    else -> FirstRegexAtom(chars = setOf(escaped))
                }
            }
            '*', '+', '?' -> null
            else -> FirstRegexAtom(chars = setOf(first))
        }
    }

    private fun firstAtomsOverlap(left: FirstRegexAtom?, right: FirstRegexAtom?): Boolean {
        if (left == null || right == null) return true
        if (left.wildcard || right.wildcard || left.unknown || right.unknown) return true
        val foldedRight = right.chars.orEmpty().mapTo(HashSet()) { it.uppercaseChar().lowercaseChar() }
        return left.chars.orEmpty().any { it.uppercaseChar().lowercaseChar() in foldedRight }
    }

    /**
     * 静态阻断高危 ReDoS 正则：
     * - 嵌套量词、相邻无界通配符与重复分组中首字符重叠的交替分支
     * - 反向引用（`\\1..\\9`）
     * - 过深分组嵌套或超大显式重复计数（`{1000}`）
     */
    fun isPotentiallyDangerousRegex(pattern: String): Boolean {
        if (hasAdjacentUnboundedWildcards(pattern) || hasOverlappingAlternationQuantifier(pattern)) return true
        val groupHasQuantifier = BooleanArray(MAX_REGEX_GROUP_DEPTH + 1)
        var depth = 0
        var inCharClass = false
        var charClassStart = false
        var lastClosedGroupHadQuantifier = false
        var i = 0

        while (i < pattern.length) {
            val ch = pattern[i]
            if (ch == '\\') {
                if (i + 1 < pattern.length) {
                    val next = pattern[i + 1]
                    if (!inCharClass && next in '1'..'9') return true
                    i += 2
                    lastClosedGroupHadQuantifier = false
                    continue
                }
                i++
                continue
            }

            if (inCharClass) {
                if (ch == ']' && !charClassStart) {
                    inCharClass = false
                }
                charClassStart = false
                i++
                continue
            }

            when (ch) {
                '[' -> {
                    inCharClass = true
                    charClassStart = true
                    lastClosedGroupHadQuantifier = false
                    if (i + 1 < pattern.length && pattern[i + 1] == '^') {
                        i++
                    }
                    i++
                }
                '(' -> {
                    if (depth >= MAX_REGEX_GROUP_DEPTH) return true
                    groupHasQuantifier[depth] = false
                    depth++
                    lastClosedGroupHadQuantifier = false
                    i++
                }
                ')' -> {
                    if (depth > 0) {
                        depth--
                        val hadQuant = groupHasQuantifier[depth]
                        lastClosedGroupHadQuantifier = hadQuant
                        if (depth > 0 && hadQuant) {
                            groupHasQuantifier[depth - 1] = true
                        }
                    } else {
                        lastClosedGroupHadQuantifier = false
                    }
                    i++
                }
                '+', '*' -> {
                    if (lastClosedGroupHadQuantifier) return true
                    if (depth > 0) groupHasQuantifier[depth - 1] = true
                    lastClosedGroupHadQuantifier = false
                    i++
                    if (i < pattern.length && (pattern[i] == '?' || pattern[i] == '+')) i++
                }
                '{' -> {
                    val parsed = parseBraceQuantifier(pattern, i)
                    if (parsed != null) {
                        val (nextIdx, maxRepeat, unbounded) = parsed
                        if (maxRepeat > MAX_REGEX_QUANTIFIER_BOUND) return true
                        val repeating = unbounded || maxRepeat > 1
                        if (repeating) {
                            if (lastClosedGroupHadQuantifier) return true
                            if (depth > 0) groupHasQuantifier[depth - 1] = true
                        }
                        lastClosedGroupHadQuantifier = false
                        i = nextIdx
                        if (i < pattern.length && (pattern[i] == '?' || pattern[i] == '+')) i++
                    } else {
                        lastClosedGroupHadQuantifier = false
                        i++
                    }
                }
                '?' -> {
                    lastClosedGroupHadQuantifier = false
                    i++
                }
                else -> {
                    lastClosedGroupHadQuantifier = false
                    i++
                }
            }
        }
        return false
    }

    private data class BraceQuantifier(
        val nextIndex: Int,
        val maxRepeat: Int,
        val unbounded: Boolean,
    )

    private fun parseBraceQuantifier(pattern: String, start: Int): BraceQuantifier? {
        var idx = start + 1
        var minVal = 0
        var hasMin = false
        while (idx < pattern.length && pattern[idx] in '0'..'9') {
            hasMin = true
            minVal = (minVal * 10 + (pattern[idx] - '0')).coerceAtMost(MAX_REGEX_QUANTIFIER_BOUND + 1)
            idx++
        }
        if (!hasMin || idx >= pattern.length) return null
        if (pattern[idx] == '}') {
            return BraceQuantifier(idx + 1, minVal, unbounded = false)
        }
        if (pattern[idx] != ',') return null
        idx++
        if (idx < pattern.length && pattern[idx] == '}') {
            return BraceQuantifier(idx + 1, minVal, unbounded = true)
        }
        var maxVal = 0
        var hasMax = false
        while (idx < pattern.length && pattern[idx] in '0'..'9') {
            hasMax = true
            maxVal = (maxVal * 10 + (pattern[idx] - '0')).coerceAtMost(MAX_REGEX_QUANTIFIER_BOUND + 1)
            idx++
        }
        if (!hasMax || idx >= pattern.length || pattern[idx] != '}') return null
        return BraceQuantifier(idx + 1, maxOf(minVal, maxVal), unbounded = false)
    }
}
