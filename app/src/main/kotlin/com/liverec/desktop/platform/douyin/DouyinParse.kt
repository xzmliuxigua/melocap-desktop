package com.liverec.desktop.platform.douyin

import com.liverec.desktop.core.Http
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.QualityOption
import com.liverec.desktop.platform.StreamFormat
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

// ───────────────────────── 常量 ─────────────────────────

internal const val DOUYIN_LIVE_BASE = "https://live.douyin.com"
internal const val DOUYIN_REFERER = "$DOUYIN_LIVE_BASE/"
internal const val DOUYIN_REFLOW_BASE = "https://webcast.amemv.com"

/**
 * 抖音取流与页面请求 UA。
 * 绝不能加 `a_bogus`。
 */
internal const val DOUYIN_UA: String = Http.DESKTOP_UA

/**
 * 开播判据：status == 2（且不能是回放/已下播垫片）。
 * ⚠️ 未开播房间（status=4）或下播回放房照样可能返回完整 flv_pull_url，不能只看有没有流地址。
 */
internal const val DOUYIN_STATUS_LIVE = 2

internal const val DOUYIN_KEY_REAL_ORIGIN = "real_origin"

/** 页面解析时递归找 `roomStore` 的深度上限 */
private const val MAX_STORE_DEPTH = 32

/** 房间来源，用于日志诊断与 SSR→reflow 合并判定。 */
internal enum class DouyinRoomSourceKind {
    SSR,
    REFLOW,
    MERGED,
    UNKNOWN,
}

/** 单个流候选的 `sdk_params` 元数据。 */
internal data class DouyinSdkParams(
    val vbitrate: Long = 0L,
    val vCodec: String? = null,
    val resolution: String? = null,
    val fps: Double? = null,
    val drType: String? = null,
) {
    val isEmpty: Boolean
        get() = vbitrate <= 0L && vCodec == null && resolution == null && fps == null && drType == null

    fun mergeFallback(fallback: DouyinSdkParams): DouyinSdkParams = DouyinSdkParams(
        vbitrate = if (vbitrate > 0L) vbitrate else fallback.vbitrate,
        vCodec = vCodec ?: fallback.vCodec,
        resolution = resolution ?: fallback.resolution,
        fps = fps ?: fallback.fps,
        drType = drType ?: fallback.drType,
    )
}

/** 流候选来源分类。 */
internal enum class DouyinStreamOrigin(val logName: String) {
    REAL_ORIGIN("real_origin"),
    STREAM_DATA("stream_data"),
    FLV_PULL_URL("flv_pull_url"),
    HLS_PULL_URL("hls_pull_url"),
}

/** 一条解析后的候选流。 */
internal data class DouyinStreamCandidate(
    val key: String,
    val level: Int?,
    val url: String,
    val format: StreamFormat,
    val origin: DouyinStreamOrigin,
    val isBackup: Boolean = false,
    val isColdHls: Boolean = false,
    val sdkParams: DouyinSdkParams = DouyinSdkParams(),
    val disabled: Boolean = false,
) {
    val isRealOriginDerived: Boolean get() = origin == DouyinStreamOrigin.REAL_ORIGIN

    fun toDouyinStream(): DouyinStream = DouyinStream(
        key = key,
        level = level,
        url = url,
        format = format,
        origin = origin,
        isBackup = isBackup,
        sdkParams = sdkParams,
    )
}

/**
 * 一次「取房间」的结果。
 */
internal data class DouyinRoom(
    val roomId: String?,
    val status: Int,
    val title: String?,
    val nickname: String?,
    val webRid: String?,
    val flvPullUrl: Map<String, String>,
    val hlsPullUrlMap: Map<String, String>,
    val avatarUrl: String? = null,
    val streamCandidates: List<DouyinStreamCandidate> = emptyList(),
    val isReplay: Boolean = false,
    val finishReason: Int = 0,
    val finishTime: Long = 0L,
    val lastPingTime: Long? = null,
    val source: DouyinRoomSourceKind = DouyinRoomSourceKind.UNKNOWN,
) {
    /**
     * 下播/回放严格按房间状态字段判定：
     * `status != 2 || is_replay == true || finish_reason != 0 || (finish_time > 0 && (last_ping_time == null || finish_time > last_ping_time))`
     * 绝不把正常直播 URL 中的 `rtm_expr_tag=reflow_room_info` 当成回放拒收。
     */
    val isReplayOrFinished: Boolean
        get() = isReplay ||
            finishReason != 0 ||
            (finishTime > 0L && (lastPingTime == null || finishTime > lastPingTime))

    val isLiving: Boolean
        get() = status == DOUYIN_STATUS_LIVE && !isReplayOrFinished
}

/** 选中并解析好的一条流。 */
internal data class DouyinStream(
    val key: String,
    val level: Int?,
    val url: String,
    val format: StreamFormat,
    val origin: DouyinStreamOrigin = DouyinStreamOrigin.FLV_PULL_URL,
    val isBackup: Boolean = false,
    val sdkParams: DouyinSdkParams = DouyinSdkParams(),
) {
    val isRealOriginDerived: Boolean get() = origin == DouyinStreamOrigin.REAL_ORIGIN
}

/**
 * 画质阶梯，从高到低。
 */
internal val DOUYIN_QUALITY_LADDER: List<QualityOption> = listOf(
    QualityOption(5, "原画"),
    QualityOption(4, "蓝光"),
    QualityOption(3, "超清"),
    QualityOption(2, "高清"),
    QualityOption(1, "标清"),
)

internal val DOUYIN_QUALITY_LEVELS: Map<String, Int> = mapOf(
    DOUYIN_KEY_REAL_ORIGIN to 5,
    "ORIGION" to 5,
    "ORIGIN" to 5,
    "origin" to 5,
    "XUHD" to 4,
    "xuhd" to 4,
    "UHD" to 4,
    "uhd" to 4,
    "FULL_HD1" to 4,
    "FHD" to 4,
    "fhd" to 4,
    "HDR" to 4,
    "hdr" to 4,
    "HD1" to 3,
    "hd" to 3,
    "SD2" to 2,
    "sd" to 2,
    "SD1" to 1,
    "ld" to 1,
    "md" to 1,
)

private val DOUYIN_QUALITY_LEVELS_LOWER: Map<String, Int> =
    DOUYIN_QUALITY_LEVELS.entries.associate { (k, v) -> k.lowercase() to v }

internal fun douyinQualityLevelOf(key: String): Int? =
    DOUYIN_QUALITY_LEVELS[key] ?: DOUYIN_QUALITY_LEVELS_LOWER[key.lowercase()]

internal fun douyinQualityLabel(code: Int): String? =
    DOUYIN_QUALITY_LADDER.firstOrNull { it.code == code }?.label

// ───────────────────────── 房间号 ─────────────────────────

internal const val DOUYIN_PREFIX_WEB = "web:"
internal const val DOUYIN_PREFIX_ROOM = "room:"

private const val ROOM_ID_MIN_DIGITS = 17
private const val MIN_BARE_DIGITS = 6
private const val MAX_BARE_DIGITS = 24

internal fun Char.isAsciiDigit(): Boolean = this in '0'..'9'

private fun Char.isAsciiHexDigit(): Boolean =
    this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

private fun Byte.isAsciiHexByte(): Boolean {
    val c = toInt() and 0xFF
    return (c in '0'.code..'9'.code) || (c in 'a'.code..'f'.code) || (c in 'A'.code..'F'.code)
}

private fun Byte.isAsciiLetterByte(): Boolean {
    val c = toInt() and 0xFF
    return (c in 'a'.code..'z'.code) || (c in 'A'.code..'Z'.code)
}

private val DOUYIN_LIVE_URL = Regex(
    """(?:https?://)?(?:live|www|m)\.douyin\.com/(\d{6,24})(?![0-9A-Za-z])""",
    RegexOption.IGNORE_CASE,
)

private val DOUYIN_SHORT_LINK = Regex(
    """(?:https?://)?v\.douyin\.com/[A-Za-z0-9_-]{4,}/?""",
    RegexOption.IGNORE_CASE,
)

internal fun normalizeDouyinRoomId(input: String): String? {
    val text = input.trim()
    if (text.isEmpty()) return null

    if (text.startsWith(DOUYIN_PREFIX_WEB) || text.startsWith(DOUYIN_PREFIX_ROOM)) {
        val digits = text.substringAfter(':')
        return if (digits.length in MIN_BARE_DIGITS..MAX_BARE_DIGITS && digits.all { it.isAsciiDigit() }) {
            text
        } else {
            null
        }
    }

    DOUYIN_LIVE_URL.find(text)?.groupValues?.get(1)?.let { return DOUYIN_PREFIX_WEB + it }

    if (text.length in MIN_BARE_DIGITS..MAX_BARE_DIGITS && text.all { it.isAsciiDigit() }) {
        return if (text.length >= ROOM_ID_MIN_DIGITS) DOUYIN_PREFIX_ROOM + text else DOUYIN_PREFIX_WEB + text
    }
    return null
}

internal fun douyinShortLinkIn(input: String): String? {
    val url = DOUYIN_SHORT_LINK.find(input)?.value ?: return null
    return if (url.startsWith("http", ignoreCase = true)) url else "https://$url"
}

private const val MAX_SHORT_LINK_HOPS = 3

internal fun resolveDouyinRoomId(
    input: String,
    locationOf: (String) -> String?,
    landingOf: (String) -> String?,
): String? {
    normalizeDouyinRoomId(input)?.let { return it }

    var current = douyinShortLinkIn(input) ?: return null
    repeat(MAX_SHORT_LINK_HOPS) {
        val rawNext = locationOf(current)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val next = resolveRelativeUrl(current, rawNext)
        normalizeDouyinRoomId(next)?.let { return it }
        if (douyinSessionRoomIdIn(next) != null) {
            val webRid = landingOf(next)?.let { douyinWebRidIn(it) }
            return webRid?.let { DOUYIN_PREFIX_WEB + it }
        }
        current = next
    }
    return null
}

private fun resolveRelativeUrl(base: String, location: String): String =
    runCatching { java.net.URI(base).resolve(location).toString() }.getOrDefault(location)

internal fun douyinSessionRoomIdIn(location: String): String? =
    DOUYIN_SESSION_LANDING.find(location)?.groupValues?.get(1)

private val DOUYIN_SESSION_LANDING = Regex(
    """(?:https?://)?(?:webcast\.amemv\.com/(?:douyin/)?webcast/reflow/|(?:www\.)?iesdouyin\.com/share/live/)(\d{6,24})(?![0-9A-Za-z])""",
    RegexOption.IGNORE_CASE,
)

internal fun douyinWebRidIn(html: String): String? =
    DOUYIN_WEB_RID.find(html)?.groupValues?.get(1)

private val DOUYIN_WEB_RID = Regex("""\\{0,3}"webRid\\{0,3}"\\{0,3}:\\{0,3}"(\d{6,24})(?![0-9A-Za-z])""")

// ───────────────────────── URL / 编码工具 ─────────────────────────

/** 识别 URL 查询串中是否带有 `only_audio=1`（或 `only_audio=true`）。 */
internal fun isAudioOnlyStreamUrl(url: String): Boolean {
    val beforeHash = url.substringBefore('#')
    val qIdx = beforeHash.indexOf('?')
    if (qIdx < 0 || qIdx + 1 >= beforeHash.length) return false
    val query = beforeHash.substring(qIdx + 1)
    for (part in query.split('&')) {
        if (part.isEmpty()) continue
        val eq = part.indexOf('=')
        if (eq <= 0) continue
        val k = part.substring(0, eq)
        val v = part.substring(eq + 1)
        if (k.equals("only_audio", ignoreCase = true) &&
            (v == "1" || v.equals("true", ignoreCase = true))
        ) {
            return true
        }
    }
    return false
}

/**
 * 严谨剥离 URL 查询参数中的 `only_audio=1`（覆盖唯一/首/中/尾位置及重复出现），
 * 且**原样保留**其他所有签名参数（`expire`/`sign`/`wsSecret`/`wsTime` 等绝不重编码）。
 *
 * 若原 URL 不含 `only_audio=1` 或非法则返回 null。
 */
internal fun stripOnlyAudioParam(url: String): String? {
    val trimmed = url.trim()
    if (trimmed.isEmpty() || trimmed.toHttpUrlOrNull() == null) return null

    val hashIdx = trimmed.indexOf('#')
    val beforeHash = if (hashIdx >= 0) trimmed.substring(0, hashIdx) else trimmed
    val fragment = if (hashIdx >= 0) trimmed.substring(hashIdx) else ""

    val qIdx = beforeHash.indexOf('?')
    if (qIdx < 0) return null

    val base = beforeHash.substring(0, qIdx)
    val query = beforeHash.substring(qIdx + 1)
    val kept = ArrayList<String>()
    var removed = false

    for (part in query.split('&')) {
        if (part.isEmpty()) continue
        val eq = part.indexOf('=')
        val isOnlyAudio = if (eq > 0) {
            val k = part.substring(0, eq)
            val v = part.substring(eq + 1)
            k.equals("only_audio", ignoreCase = true) &&
                (v == "1" || v.equals("true", ignoreCase = true))
        } else {
            false
        }
        if (isOnlyAudio) {
            removed = true
        } else {
            kept.add(part)
        }
    }

    if (!removed) return null
    val rebuilt = if (kept.isEmpty()) {
        base + fragment
    } else {
        "$base?${kept.joinToString("&")}$fragment"
    }
    return rebuilt.takeIf { it.toHttpUrlOrNull() != null }
}

internal fun isOr4Url(url: String): Boolean {
    val path = url.substringBefore('?').substringBefore('#')
    return path.contains("_or4.", ignoreCase = true) || path.contains("_or4/", ignoreCase = true)
}

internal fun isHdDowngradeUrl(url: String): Boolean {
    val path = url.substringBefore('?').substringBefore('#')
    return path.contains("_hd.", ignoreCase = true) || path.contains("_hd/", ignoreCase = true)
}

internal fun isColdDouyinHls(url: String, format: StreamFormat): Boolean {
    if (format != StreamFormat.TS) return false
    val host = url.toHttpUrlOrNull()?.host?.lowercase()
    return if (host != null) {
        host.startsWith("pull-cold-") || host.contains(".pull-cold-")
    } else {
        url.contains("pull-cold-", ignoreCase = true)
    }
}

internal fun normalizeDouyinVCodec(raw: String?): String? {
    val v = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
    return when (v) {
        "264", "h264", "h.264", "avc", "avc1" -> "avc"
        "265", "h265", "h.265", "hevc", "hvc1", "hev1", "bytevc1" -> "hevc"
        else -> v
    }
}

private fun isExcludedDouyinStreamKey(key: String): Boolean =
    key.equals("ao", ignoreCase = true) || key.equals("auto", ignoreCase = true)

// ───────────────────────── HTML SSR React Flight 解析 ─────────────────────────

private const val PACE_PUSH_PREFIX = "self.__pace_f.push("

/** React Flight 带有 `<hexByteLen>,` 前缀的二进制块标签（跳过以防内部字节干扰切片）。 */
private val FLIGHT_BINARY_TAGS = setOf(
    'A', 'O', 'o', 'U', 'S', 's', 'L', 'l', 'G', 'g', 'M', 'm', 'V', 'v', 'r',
)

internal data class ParsedFlightStream(
    val textChunks: Map<String, String>,
    val jsonRows: List<String>,
)

/**
 * 收集全页 `self.__pace_f.push([<num>, "<payload>"])` 字符串载荷并按原顺序解码。
 */
internal fun extractPacePushPayloads(html: String): List<String> {
    val payloads = ArrayList<String>()
    var searchFrom = 0
    val n = html.length

    while (searchFrom < n) {
        val start = html.indexOf(PACE_PUSH_PREFIX, searchFrom)
        if (start < 0) break
        var i = start + PACE_PUSH_PREFIX.length

        while (i < n && html[i].isWhitespace()) i++
        if (i >= n || html[i] != '[') {
            searchFrom = start + PACE_PUSH_PREFIX.length
            continue
        }
        i++ // '['

        while (i < n && html[i].isWhitespace()) i++
        val digitStart = i
        while (i < n && html[i].isAsciiDigit()) i++
        if (i == digitStart) {
            searchFrom = i
            continue
        }

        while (i < n && html[i].isWhitespace()) i++
        if (i >= n || html[i] != ',') {
            searchFrom = i
            continue
        }
        i++ // ','

        while (i < n && html[i].isWhitespace()) i++
        if (i >= n || html[i] != '"') {
            searchFrom = i
            continue
        }
        val quoteStart = i
        val quoteEnd = findJsStringEnd(html, quoteStart)
        if (quoteEnd < 0) {
            searchFrom = quoteStart + 1
            continue
        }
        val rawInner = html.substring(quoteStart + 1, quoteEnd)
        payloads.add(decodeJsStringLiteral(rawInner))
        searchFrom = quoteEnd + 1
    }
    return payloads
}

private fun findJsStringEnd(text: String, openQuoteIdx: Int): Int {
    var i = openQuoteIdx + 1
    val n = text.length
    while (i < n) {
        when (text[i]) {
            '\\' -> i += 2
            '"' -> return i
            else -> i++
        }
    }
    return -1
}

private fun decodeJsStringLiteral(raw: String): String {
    if (raw.indexOf('\\') < 0) return raw
    val sb = StringBuilder(raw.length)
    var i = 0
    val n = raw.length
    while (i < n) {
        val c = raw[i]
        if (c != '\\' || i + 1 >= n) {
            sb.append(c)
            i++
            continue
        }
        when (val next = raw[i + 1]) {
            '"' -> { sb.append('"'); i += 2 }
            '\\' -> { sb.append('\\'); i += 2 }
            '/' -> { sb.append('/'); i += 2 }
            '\'' -> { sb.append('\''); i += 2 }
            'b' -> { sb.append('\b'); i += 2 }
            'f' -> { sb.append('\u000C'); i += 2 }
            'n' -> { sb.append('\n'); i += 2 }
            'r' -> { sb.append('\r'); i += 2 }
            't' -> { sb.append('\t'); i += 2 }
            '0' -> { sb.append('\u0000'); i += 2 }
            '\n' -> { i += 2 }
            '\r' -> { i += if (i + 2 < n && raw[i + 2] == '\n') 3 else 2 }
            'u' -> {
                if (i + 5 < n) {
                    val code = raw.substring(i + 2, i + 6).toIntOrNull(16)
                    if (code != null) {
                        sb.append(code.toChar())
                        i += 6
                        continue
                    }
                }
                sb.append('u')
                i += 2
            }
            'x' -> {
                if (i + 3 < n) {
                    val code = raw.substring(i + 2, i + 4).toIntOrNull(16)
                    if (code != null) {
                        sb.append(code.toChar())
                        i += 4
                        continue
                    }
                }
                sb.append('x')
                i += 2
            }
            else -> { sb.append(next); i += 2 }
        }
    }
    return sb.toString()
}

/**
 * 解析拼接后的 React Flight 文本流：
 * - `<hexId>:T<hexUtf8ByteLen>,<payload>`：严格按 **UTF-8 字节长度** 切片，绝不依赖 `\n` 分隔；
 * - `<hexId>:{...}` / `<hexId>:[...]`（含带前导标签的行）：按平衡 JSON 边界切片，兼容块间无 `\n`；
 * - 其余行按 `\n` 切片；构建 `chunkId -> text` 索引表。
 */
internal fun parseReactFlightStream(concatenated: String): ParsedFlightStream {
    if (concatenated.isEmpty()) return ParsedFlightStream(emptyMap(), emptyList())
    val bytes = concatenated.toByteArray(Charsets.UTF_8)
    val len = bytes.size
    val textChunks = LinkedHashMap<String, String>()
    val jsonRows = ArrayList<String>()

    var pos = 0
    while (pos < len) {
        while (pos < len && (bytes[pos] == '\n'.code.toByte() || bytes[pos] == '\r'.code.toByte())) {
            pos++
        }
        if (pos >= len) break

        // 1. 解析 <hexId>:
        val idStart = pos
        while (pos < len && bytes[pos].isAsciiHexByte()) pos++
        if (pos == idStart || pos >= len || bytes[pos] != ':'.code.toByte()) {
            // 未知前缀行：跳到下一行
            while (pos < len && bytes[pos] != '\n'.code.toByte()) pos++
            if (pos < len) pos++
            continue
        }
        val chunkId = String(bytes, idStart, pos - idStart, Charsets.US_ASCII).lowercase()
        pos++ // skip ':'
        if (pos >= len) break

        // 2. 处理 `<hexId>:T<hexUtf8ByteLen>,<payload>` 与二进制定长块
        val tagByte = bytes[pos].toInt() and 0xFF
        val tagChar = tagByte.toChar()
        if (tagChar == 'T' || tagChar in FLIGHT_BINARY_TAGS) {
            val lenStart = pos + 1
            var cursor = lenStart
            while (cursor < len && bytes[cursor].isAsciiHexByte()) cursor++
            if (cursor > lenStart && cursor < len && bytes[cursor] == ','.code.toByte()) {
                val hexLenStr = String(bytes, lenStart, cursor - lenStart, Charsets.US_ASCII)
                val byteLen = hexLenStr.toLongOrNull(16)
                val payloadStart = cursor + 1
                if (byteLen != null && byteLen >= 0L && byteLen <= (len - payloadStart).toLong()) {
                    val count = byteLen.toInt()
                    if (tagChar == 'T') {
                        val payload = String(bytes, payloadStart, count, Charsets.UTF_8)
                        textChunks[chunkId] = payload
                        if (payload.contains("roomStore")) {
                            jsonRows.add(payload)
                        }
                    }
                    pos = payloadStart + count
                    continue
                }
            }
        }

        // 3. 处理可选字母行标签（如 I, HL, E, H, D, N 等）后接 JSON 对象/数组
        val tagStart = pos
        var afterTag = pos
        while (afterTag < len && bytes[afterTag].isAsciiLetterByte() && afterTag - tagStart < 4) {
            afterTag++
        }
        val jsonStart = when {
            bytes[pos] == '{'.code.toByte() || bytes[pos] == '['.code.toByte() -> pos
            afterTag < len && (bytes[afterTag] == '{'.code.toByte() || bytes[afterTag] == '['.code.toByte()) -> afterTag
            else -> -1
        }
        if (jsonStart >= 0) {
            val jsonEnd = findBalancedJsonEnd(bytes, jsonStart)
            if (jsonEnd > jsonStart) {
                val payload = String(bytes, jsonStart, jsonEnd - jsonStart, Charsets.UTF_8)
                jsonRows.add(payload)
                if (jsonStart == pos) {
                    textChunks.putIfAbsent(chunkId, payload)
                }
                pos = jsonEnd
                continue
            }
        }

        // 4. 普通行（包括 JSON 字符串值 `<hexId>:"..."`）按 `\n` 切片
        val lineStart = pos
        while (pos < len && bytes[pos] != '\n'.code.toByte()) pos++
        val lineEnd = if (pos > lineStart && bytes[pos - 1] == '\r'.code.toByte()) pos - 1 else pos
        val lineText = String(bytes, lineStart, lineEnd - lineStart, Charsets.UTF_8)
        if (lineText.startsWith('"') && lineText.endsWith('"') && lineText.length >= 2) {
            val decoded = runCatching { JSONTokener(lineText).nextValue() as? String }.getOrNull()
            if (decoded != null) {
                textChunks.putIfAbsent(chunkId, decoded)
                if (decoded.contains("roomStore")) jsonRows.add(decoded)
            }
        } else if (lineText.contains("roomStore")) {
            jsonRows.add(lineText)
        }
        if (pos < len) pos++ // skip '\n'
    }

    return ParsedFlightStream(textChunks, jsonRows)
}

/** 在 UTF-8 字节数组中定位 JSON 对象 `{...}` 或数组 `[...]` 的精确闭合下标（ASCII 控制符在 UTF-8 中绝不与多字节码冲突）。 */
private fun findBalancedJsonEnd(bytes: ByteArray, start: Int): Int {
    if (start >= bytes.size) return -1
    val first = bytes[start].toInt() and 0xFF
    if (first != '{'.code && first != '['.code) return -1

    var depth = 0
    var inString = false
    var escaped = false
    var i = start
    val n = bytes.size

    while (i < n) {
        val b = bytes[i].toInt() and 0xFF
        if (inString) {
            if (escaped) {
                escaped = false
            } else if (b == '\\'.code) {
                escaped = true
            } else if (b == '"'.code) {
                inString = false
            }
        } else {
            when (b) {
                '"'.code -> inString = true
                '{'.code, '['.code -> depth++
                '}'.code, ']'.code -> {
                    depth--
                    if (depth == 0) return i + 1
                    if (depth < 0) return -1
                }
            }
        }
        i++
    }
    return -1
}

/** 若字段值为 React Flight 跨片引用 `"$<hexId>"`，则从索引表解引用。 */
internal fun resolveFlightRef(raw: String?, textChunks: Map<String, String>): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (trimmed.length >= 2 && trimmed[0] == '$') {
        val ref = trimmed.substring(1)
        if (ref.all { it.isAsciiHexDigit() }) {
            textChunks[ref.lowercase()]?.let { return it }
        }
    }
    return trimmed
}

internal fun parseSsrRoom(html: String): DouyinRoom? {
    val payloads = extractPacePushPayloads(html)
    if (payloads.isEmpty()) return null

    val flight = parseReactFlightStream(payloads.joinToString(separator = ""))
    val rooms = ArrayList<DouyinRoom>()

    for (row in flight.jsonRows) {
        if (!row.contains("roomStore")) continue
        val root = runCatching { JSONTokener(row).nextValue() }.getOrNull() ?: continue
        findRoomStore(root)?.let { roomJson ->
            rooms.add(roomJson.toDouyinRoom(flight.textChunks, DouyinRoomSourceKind.SSR))
        }
    }

    // 兜底：若某个独立 push 含 roomStore 但未被 Flight 行解析命中，单独再试一次
    if (rooms.isEmpty()) {
        for (payload in payloads) {
            if (!payload.contains("roomStore")) continue
            val colon = payload.indexOf(':')
            val candidateJson = if (colon > 0 && colon + 1 < payload.length) {
                payload.substring(colon + 1)
            } else {
                payload
            }
            val root = runCatching { JSONTokener(candidateJson).nextValue() }.getOrNull() ?: continue
            findRoomStore(root)?.let { roomJson ->
                rooms.add(roomJson.toDouyinRoom(flight.textChunks, DouyinRoomSourceKind.SSR))
            }
        }
    }

    return rooms.maxByOrNull { scoreParsedRoom(it) }
}

private fun scoreParsedRoom(room: DouyinRoom): Int {
    var score = 0
    if (room.isLiving) score += 1_000
    if (room.streamCandidates.isNotEmpty()) score += 100 + room.streamCandidates.size.coerceAtMost(50)
    if (room.flvPullUrl.isNotEmpty()) score += 20
    if (room.hlsPullUrlMap.isNotEmpty()) score += 10
    if (room.roomId != null) score += 5
    if (room.status != 0) score += 2
    return score
}

private fun findRoomStore(node: Any?, depth: Int = 0): JSONObject? {
    if (node == null || depth > MAX_STORE_DEPTH) return null
    when (node) {
        is JSONObject -> {
            node.optJSONObject("roomStore")?.let { store ->
                store.optJSONObject("roomInfo")?.optJSONObject("room")?.let { return it }
            }
            for (key in node.keys()) {
                findRoomStore(node.opt(key), depth + 1)?.let { return it }
            }
        }
        is JSONArray -> {
            for (i in 0 until node.length()) {
                findRoomStore(node.opt(i), depth + 1)?.let { return it }
            }
        }
    }
    return null
}

// ───────────────────────── reflow 解析 ─────────────────────────

internal fun parseReflowRoom(json: String): DouyinRoom? {
    val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
    val room = root.optJSONObject("data")?.optJSONObject("room") ?: return null
    return room.toDouyinRoom(emptyMap(), DouyinRoomSourceKind.REFLOW)
}

private fun JSONObject.toDouyinRoom(
    flightChunks: Map<String, String>,
    source: DouyinRoomSourceKind,
): DouyinRoom {
    val owner = optJSONObject("owner")
    val avatarUrl = owner?.optJSONObject("avatar_thumb")?.optJSONArray("url_list")?.let { arr ->
        (0 until arr.length()).mapNotNull { i -> arr.optString(i).ifEmpty { null } }.firstOrNull()
    } ?: owner?.optJSONObject("avatar_medium")?.optJSONArray("url_list")?.let { arr ->
        (0 until arr.length()).mapNotNull { i -> arr.optString(i).ifEmpty { null } }.firstOrNull()
    }

    val streamUrl = optJSONObject("stream_url")
    val flvPullUrl = streamUrl?.optJSONObject("flv_pull_url").toStringMap()
    val hlsPullUrlMap = streamUrl?.optJSONObject("hls_pull_url_map").toStringMap()
    val streamCandidates = extractStreamDataCandidates(streamUrl, flightChunks)

    return DouyinRoom(
        roomId = stringOrNull("id_str"),
        status = optIntFlex("status", 0),
        title = stringOrNull("title"),
        nickname = owner?.stringOrNull("nickname"),
        webRid = owner?.stringOrNull("web_rid"),
        flvPullUrl = flvPullUrl,
        hlsPullUrlMap = hlsPullUrlMap,
        avatarUrl = avatarUrl,
        streamCandidates = streamCandidates,
        isReplay = optBooleanFlex("is_replay"),
        finishReason = optIntFlex("finish_reason", 0),
        finishTime = optLongFlex("finish_time", 0L),
        lastPingTime = optLongOrNull("last_ping_time"),
        source = source,
    )
}

// ───────────────────────── stream_data 全量解析 ─────────────────────────

private data class QualityOptionMeta(
    val sdkKey: String,
    val vBitRate: Long,
    val disable: Int,
    val vCodec: String?,
    val resolution: String?,
    val fps: Double?,
)

private fun extractStreamDataCandidates(
    streamUrl: JSONObject?,
    flightChunks: Map<String, String>,
): List<DouyinStreamCandidate> {
    if (streamUrl == null) return emptyList()

    val pullDataNodes = ArrayList<JSONObject>()
    val liveCore = streamUrl.optJSONObject("live_core_sdk_data")
    liveCore?.optJSONObject("pull_data")?.let { pullDataNodes.add(it) }
    collectPullDatasMap(liveCore?.optJSONObject("pull_datas"), pullDataNodes)
    collectPullDatasMap(streamUrl.optJSONObject("pull_datas"), pullDataNodes)

    if (pullDataNodes.isEmpty()) return emptyList()

    val allParsed = ArrayList<DouyinStreamCandidate>()
    for (pullData in pullDataNodes) {
        allParsed.addAll(parseSinglePullData(pullData, flightChunks))
    }

    return finalizeStreamDataCandidates(allParsed)
}

private fun collectPullDatasMap(pullDatas: JSONObject?, out: MutableList<JSONObject>) {
    if (pullDatas == null) return
    for (key in pullDatas.keys()) {
        pullDatas.optJSONObject(key)?.let { out.add(it) }
    }
}

private fun parseSinglePullData(
    pullData: JSONObject,
    flightChunks: Map<String, String>,
): List<DouyinStreamCandidate> {
    val qualityMeta = parseOptionsQualities(pullData.optJSONObject("options"))
    val streamDataObj = decodeStreamDataObject(pullData.opt("stream_data"), flightChunks) ?: return emptyList()
    val dataObj = streamDataObj.optJSONObject("data") ?: return emptyList()

    val out = ArrayList<DouyinStreamCandidate>()

    // 1. 直接遍历 stream_data.data（不依赖易隐藏 origin 的 options.qualities）
    for (rawKey in dataObj.keys()) {
        val node = dataObj.optJSONObject(rawKey) ?: continue
        val keyLower = rawKey.lowercase()

        // ao 仅用于精准剥离 only_audio=1 派生 real_origin，绝不把原始 ao 放进常规视频候选
        if (keyLower == "ao") {
            extractRealOriginFromAoNode(node, out)
            continue
        }
        if (isExcludedDouyinStreamKey(rawKey)) continue

        val meta = qualityMeta[keyLower]
        val disabled = (meta?.disable ?: 0) > 0
        val metaFallback = DouyinSdkParams(
            vbitrate = meta?.vBitRate ?: 0L,
            vCodec = meta?.vCodec,
            resolution = meta?.resolution,
            fps = meta?.fps,
        )

        val mainNode = node.optJSONObject("main")
        val backupNode = node.optJSONObject("backup")

        val mainSdkRaw = mainNode?.let { parseSdkParams(it.opt("sdk_params")) } ?: DouyinSdkParams()
        val mainSdk = mainSdkRaw.mergeFallback(metaFallback)
        val backupSdkRaw = backupNode?.let { parseSdkParams(it.opt("sdk_params")) } ?: DouyinSdkParams()
        // backup 缺 sdk_params 时继承 main，再兜底 options.qualities
        val backupSdk = backupSdkRaw.mergeFallback(mainSdk)

        val level = douyinQualityLevelOf(rawKey)

        if (mainNode != null) {
            appendStreamNodeCandidates(rawKey, level, mainNode, isBackup = false, mainSdk, disabled, out)
        }
        if (backupNode != null) {
            appendStreamNodeCandidates(rawKey, level, backupNode, isBackup = true, backupSdk, disabled, out)
        }
    }

    return out
}

private fun extractRealOriginFromAoNode(
    aoNode: JSONObject,
    out: MutableList<DouyinStreamCandidate>,
) {
    val mainNode = aoNode.optJSONObject("main")
    val backupNode = aoNode.optJSONObject("backup")
    val mainSdk = mainNode?.let { parseSdkParams(it.opt("sdk_params")) } ?: DouyinSdkParams()
    val backupSdk = (backupNode?.let { parseSdkParams(it.opt("sdk_params")) } ?: DouyinSdkParams())
        .mergeFallback(mainSdk)

    fun addFrom(branch: JSONObject?, isBackup: Boolean, sdk: DouyinSdkParams) {
        val rawFlv = branch?.stringOrNull("flv") ?: return
        val stripped = stripOnlyAudioParam(rawFlv) ?: return
        if (isAudioOnlyStreamUrl(stripped)) return
        out.add(
            DouyinStreamCandidate(
                key = DOUYIN_KEY_REAL_ORIGIN,
                level = 5,
                url = stripped,
                format = StreamFormat.FLV,
                origin = DouyinStreamOrigin.REAL_ORIGIN,
                isBackup = isBackup,
                isColdHls = false,
                sdkParams = sdk,
                disabled = false,
            ),
        )
    }

    addFrom(mainNode, isBackup = false, mainSdk)
    addFrom(backupNode, isBackup = true, backupSdk)
}

private fun appendStreamNodeCandidates(
    key: String,
    level: Int?,
    branch: JSONObject,
    isBackup: Boolean,
    sdkParams: DouyinSdkParams,
    disabled: Boolean,
    out: MutableList<DouyinStreamCandidate>,
) {
    branch.stringOrNull("flv")?.let { flvUrl ->
        if (!isAudioOnlyStreamUrl(flvUrl) && flvUrl.toHttpUrlOrNull() != null) {
            out.add(
                DouyinStreamCandidate(
                    key = key,
                    level = level,
                    url = flvUrl,
                    format = StreamFormat.FLV,
                    origin = DouyinStreamOrigin.STREAM_DATA,
                    isBackup = isBackup,
                    isColdHls = false,
                    sdkParams = sdkParams,
                    disabled = disabled,
                ),
            )
        }
    }
    branch.stringOrNull("hls")?.let { hlsUrl ->
        if (!isAudioOnlyStreamUrl(hlsUrl) && hlsUrl.toHttpUrlOrNull() != null) {
            out.add(
                DouyinStreamCandidate(
                    key = key,
                    level = level,
                    url = hlsUrl,
                    format = StreamFormat.TS,
                    origin = DouyinStreamOrigin.STREAM_DATA,
                    isBackup = isBackup,
                    isColdHls = isColdDouyinHls(hlsUrl, StreamFormat.TS),
                    sdkParams = sdkParams,
                    disabled = disabled,
                ),
            )
        }
    }
}

/**
 * 汇总 `stream_data` 候选：
 * - 若常规视频档存在可用项（`disable == 0`），跳过 `disable > 0`；
 * - 若全部常规视频档均被 `disable > 0`，保留这些视频档（绝不降到 `ao`）；
 * - 按 `(origin, url)` 去重，保留元数据更完整的一条。
 */
internal fun finalizeStreamDataCandidates(raw: List<DouyinStreamCandidate>): List<DouyinStreamCandidate> {
    if (raw.isEmpty()) return emptyList()

    val realOrigins = raw.filter { it.origin == DouyinStreamOrigin.REAL_ORIGIN && !isAudioOnlyStreamUrl(it.url) }
    val regularVideos = raw.filter {
        it.origin != DouyinStreamOrigin.REAL_ORIGIN &&
            !isExcludedDouyinStreamKey(it.key) &&
            !isAudioOnlyStreamUrl(it.url)
    }

    val enabledVideos = regularVideos.filter { !it.disabled }
    val effectiveVideos = if (enabledVideos.isNotEmpty()) {
        enabledVideos
    } else {
        // 全禁时保留全部常规视频档，绝不降到 ao
        regularVideos.map { it.copy(disabled = false) }
    }

    val merged = LinkedHashMap<Pair<DouyinStreamOrigin, String>, DouyinStreamCandidate>()
    for (c in realOrigins + effectiveVideos) {
        val dedupKey = c.origin to c.url
        val prev = merged[dedupKey]
        if (prev == null || candidateMetadataRichness(c) > candidateMetadataRichness(prev)) {
            merged[dedupKey] = c
        }
    }
    return merged.values.toList()
}

private fun candidateMetadataRichness(c: DouyinStreamCandidate): Int {
    var score = 0
    if (c.sdkParams.vbitrate > 0L) score += 10
    if (c.sdkParams.vCodec != null) score += 4
    if (c.sdkParams.resolution != null) score += 4
    if (c.sdkParams.fps != null) score += 2
    if (c.sdkParams.drType != null) score += 1
    if (!c.isBackup) score += 2
    return score
}

private fun parseOptionsQualities(options: JSONObject?): Map<String, QualityOptionMeta> {
    val arr = options?.optJSONArray("qualities") ?: return emptyMap()
    val map = LinkedHashMap<String, QualityOptionMeta>()
    for (i in 0 until arr.length()) {
        val item = arr.optJSONObject(i) ?: continue
        val sdkKey = item.stringOrNull("sdk_key")?.lowercase() ?: continue
        map[sdkKey] = QualityOptionMeta(
            sdkKey = sdkKey,
            vBitRate = item.optLongFlex("v_bit_rate", 0L),
            disable = item.optIntFlex("disable", 0),
            vCodec = normalizeDouyinVCodec(item.stringOrNull("v_codec") ?: item.stringOrNull("VCodec")),
            resolution = item.stringOrNull("resolution"),
            fps = item.optDoubleOrNull("fps"),
        )
    }
    return map
}

private fun decodeStreamDataObject(raw: Any?, flightChunks: Map<String, String>): JSONObject? = when (raw) {
    is JSONObject -> raw
    is String -> {
        val resolved = resolveFlightRef(raw, flightChunks) ?: return null
        runCatching { JSONObject(resolved) }.getOrNull()
    }
    else -> null
}

internal fun parseSdkParams(raw: Any?): DouyinSdkParams {
    val obj = when (raw) {
        is JSONObject -> raw
        is String -> {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return DouyinSdkParams()
            runCatching { JSONObject(trimmed) }.getOrNull() ?: return DouyinSdkParams()
        }
        else -> return DouyinSdkParams()
    }

    val vbitrate = obj.optLongFlex("vbitrate", 0L)
        .takeIf { it > 0L }
        ?: obj.optLongFlex("v_bit_rate", 0L).takeIf { it > 0L }
        ?: obj.optLongFlex("VBitrate", 0L)

    val vCodec = normalizeDouyinVCodec(
        obj.stringOrNull("VCodec")
            ?: obj.stringOrNull("vcodec")
            ?: obj.stringOrNull("v_codec"),
    )
    val resolution = obj.stringOrNull("resolution") ?: obj.stringOrNull("Resolution")
    val fps = obj.optDoubleOrNull("fps") ?: obj.optDoubleOrNull("FPS")
    val drType = obj.stringOrNull("drType") ?: obj.stringOrNull("dr_type")

    return DouyinSdkParams(
        vbitrate = vbitrate.coerceAtLeast(0L),
        vCodec = vCodec,
        resolution = resolution,
        fps = fps,
        drType = drType,
    )
}

// ───────────────────────── JSON 容错读值工具 ─────────────────────────

private fun JSONObject.stringOrNull(key: String): String? =
    if (isNull(key)) null else optString(key).trim().ifEmpty { null }

private fun JSONObject.optBooleanFlex(key: String): Boolean {
    if (isNull(key)) return false
    return when (val v = opt(key)) {
        is Boolean -> v
        is Number -> v.toInt() != 0
        is String -> v.trim().let { it.equals("true", ignoreCase = true) || it == "1" }
        else -> false
    }
}

private fun JSONObject.optIntFlex(key: String, defaultValue: Int): Int {
    if (isNull(key)) return defaultValue
    return when (val v = opt(key)) {
        is Number -> v.toInt()
        is String -> v.trim().toIntOrNull() ?: v.trim().toDoubleOrNull()?.toInt() ?: defaultValue
        else -> defaultValue
    }
}

private fun JSONObject.optLongFlex(key: String, defaultValue: Long): Long {
    if (isNull(key)) return defaultValue
    return when (val v = opt(key)) {
        is Number -> v.toLong()
        is String -> v.trim().toLongOrNull() ?: v.trim().toDoubleOrNull()?.toLong() ?: defaultValue
        else -> defaultValue
    }
}

private fun JSONObject.optLongOrNull(key: String): Long? {
    if (!has(key) || isNull(key)) return null
    return when (val v = opt(key)) {
        is Number -> v.toLong()
        is String -> v.trim().toLongOrNull() ?: v.trim().toDoubleOrNull()?.toLong()
        else -> null
    }
}

private fun JSONObject.optDoubleOrNull(key: String): Double? {
    if (!has(key) || isNull(key)) return null
    val parsed = when (val v = opt(key)) {
        is Number -> v.toDouble()
        is String -> v.trim().toDoubleOrNull()
        else -> null
    }
    return parsed?.takeIf { it.isFinite() && it > 0.0 }
}

private fun JSONObject?.toStringMap(): Map<String, String> {
    if (this == null) return emptyMap()
    val out = LinkedHashMap<String, String>()
    for (key in keys()) {
        optString(key).trim().takeIf { it.isNotEmpty() }?.let { out[key] = it }
    }
    return out
}

// ───────────────────────── 选档与有序候选链 ─────────────────────────

/**
 * 构建单个房间的有序流候选链：
 * - 选「自动(`null`/`QUALITY_AUTO`)」或「原画(`5`)」：
 *   - 若 `origin.main.flv` 存在且原生不含 `_or4.`：`origin.main` 排第一；
 *   - 若 `origin` 含 `_or4.`（或无非 `_or4` 原画）：按
 *     `real_origin (ao.main -> ao.backup)` → `origin.main` → `origin.backup` → `xuhd` → `uhd` →
 *     `flv_pull_url(ORIGION/ORIGIN/FULL_HD1)` → 其余低档 FLV → 非冷节点 HLS → `pull-cold-*` 冷节点 HLS 排序。
 * - 选「蓝光(`4`)」：跳过 `real_origin` 与 `origin`，锁定 `uhd`/`FULL_HD1`（~8M）。
 * - 选「超清(`3`)/高清(`2`)/标清(`1`)」：跳过 `real_origin`，就近映射 `hd`/`sd`/`ld,md`。
 */
internal fun rankDouyinStreamCandidates(
    room: DouyinRoom,
    requested: Int?,
): List<DouyinStreamCandidate> {
    val all = buildPoolFromRoom(room)
    return rankCandidatePool(all, requested)
}

internal fun pickDouyinStream(
    room: DouyinRoom,
    requested: Int?,
): DouyinStream? = rankDouyinStreamCandidates(room, requested).firstOrNull()?.toDouyinStream()

/**
 * 表层 `flv_pull_url` + `hls_pull_url_map` 选档入口（兼容已有单测调用）。
 */
internal fun pickDouyinStream(
    flvPullUrl: Map<String, String>,
    hlsPullUrlMap: Map<String, String>,
    requested: Int?,
): DouyinStream? {
    val pool = ArrayList<DouyinStreamCandidate>(flvPullUrl.size + hlsPullUrlMap.size)
    appendPullMapCandidates(flvPullUrl, StreamFormat.FLV, DouyinStreamOrigin.FLV_PULL_URL, pool)
    appendPullMapCandidates(hlsPullUrlMap, StreamFormat.TS, DouyinStreamOrigin.HLS_PULL_URL, pool)
    return rankCandidatePool(pool, requested).firstOrNull()?.toDouyinStream()
}

private fun buildPoolFromRoom(room: DouyinRoom): List<DouyinStreamCandidate> {
    val pool = ArrayList<DouyinStreamCandidate>(
        room.streamCandidates.size + room.flvPullUrl.size + room.hlsPullUrlMap.size,
    )
    val effectiveStreamData = finalizeStreamDataCandidates(room.streamCandidates)
    pool.addAll(effectiveStreamData)
    appendPullMapCandidates(room.flvPullUrl, StreamFormat.FLV, DouyinStreamOrigin.FLV_PULL_URL, pool)
    appendPullMapCandidates(room.hlsPullUrlMap, StreamFormat.TS, DouyinStreamOrigin.HLS_PULL_URL, pool)
    return pool
}

private fun appendPullMapCandidates(
    urls: Map<String, String>,
    format: StreamFormat,
    origin: DouyinStreamOrigin,
    out: MutableList<DouyinStreamCandidate>,
) {
    for ((key, url) in urls) {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) continue
        if (isExcludedDouyinStreamKey(key) || isAudioOnlyStreamUrl(trimmed)) continue
        out.add(
            DouyinStreamCandidate(
                key = key,
                level = douyinQualityLevelOf(key),
                url = trimmed,
                format = format,
                origin = origin,
                isBackup = false,
                isColdHls = isColdDouyinHls(trimmed, format),
            ),
        )
    }
}

private fun rankCandidatePool(
    pool: List<DouyinStreamCandidate>,
    requested: Int?,
): List<DouyinStreamCandidate> {
    if (pool.isEmpty()) return emptyList()

    val wantsOriginOrAuto = requested == null || requested == QUALITY_AUTO || requested == 5
    val filtered = if (wantsOriginOrAuto) {
        pool
    } else {
        // 非自动/原画档绝不走 ao 派生的 real_origin
        val nonRealOrigin = pool.filter { !it.isRealOriginDerived }
        if (requested == 4) {
            // 蓝光(4)：跳过 real_origin 和 origin（仅当完全无 <=4 档时才兜底保留）
            val upToBluRay = nonRealOrigin.filter { it.level != null && it.level <= 4 }
            if (upToBluRay.isNotEmpty()) upToBluRay else nonRealOrigin
        } else {
            nonRealOrigin
        }
    }
    if (filtered.isEmpty()) return emptyList()

    val hasNativeNonOr4OriginMainFlv = filtered.any {
        it.origin == DouyinStreamOrigin.STREAM_DATA &&
            it.key.equals("origin", ignoreCase = true) &&
            !it.isBackup &&
            it.format == StreamFormat.FLV &&
            !isOr4Url(it.url)
    }

    val comparator = if (wantsOriginOrAuto) {
        autoOrOriginComparator(hasNativeNonOr4OriginMainFlv)
    } else {
        requestedLevelComparator(requested!!)
    }

    val sorted = filtered.sortedWith(comparator)
    // 按 URL 去重（保留排序最靠前者）
    val dedup = LinkedHashMap<String, DouyinStreamCandidate>(sorted.size)
    for (c in sorted) {
        dedup.putIfAbsent(c.url, c)
    }
    return dedup.values.toList()
}

private fun autoOrOriginComparator(hasNativeNonOr4OriginMainFlv: Boolean): Comparator<DouyinStreamCandidate> =
    Comparator { a, b ->
        // 1. 冷节点 HLS 永远降权到所有正常流之后
        val coldCmp = a.isColdHls.compareTo(b.isColdHls)
        if (coldCmp != 0) return@Comparator coldCmp

        // 2. FLV 优先于 HLS
        val fmtCmp = transportRank(a.format).compareTo(transportRank(b.format))
        if (fmtCmp != 0) return@Comparator fmtCmp

        // 3. 档位与线路主优先级
        val rankCmp = autoQualityRank(a, hasNativeNonOr4OriginMainFlv)
            .compareTo(autoQualityRank(b, hasNativeNonOr4OriginMainFlv))
        if (rankCmp != 0) return@Comparator rankCmp

        // 4. main 优先于 backup
        val backupCmp = a.isBackup.compareTo(b.isBackup)
        if (backupCmp != 0) return@Comparator backupCmp

        // 5. 同档位内高码率优先
        val bitrateCmp = b.sdkParams.vbitrate.compareTo(a.sdkParams.vbitrate)
        if (bitrateCmp != 0) return@Comparator bitrateCmp

        // 6. 稳定键名次序
        a.key.compareTo(b.key)
    }

/**
 * 自动/原画模式下的精细档位排序值（越小越优先）。
 */
private fun autoQualityRank(c: DouyinStreamCandidate, hasNativeNonOr4OriginMainFlv: Boolean): Int {
    val keyLower = c.key.lowercase()
    return when (c.origin) {
        DouyinStreamOrigin.REAL_ORIGIN -> {
            if (hasNativeNonOr4OriginMainFlv) 15 else 0
        }
        DouyinStreamOrigin.STREAM_DATA -> when (keyLower) {
            "origin" -> when {
                hasNativeNonOr4OriginMainFlv && !c.isBackup && !isOr4Url(c.url) -> 0
                hasNativeNonOr4OriginMainFlv && !isOr4Url(c.url) -> 5
                else -> 10
            }
            "xuhd" -> 30
            "uhd" -> 40
            "fhd" -> 45
            "hdr" -> 48
            "hd" -> 60
            "sd" -> 70
            "ld" -> 80
            "md" -> 85
            else -> unknownKeyAutoRank(c.level)
        }
        DouyinStreamOrigin.FLV_PULL_URL, DouyinStreamOrigin.HLS_PULL_URL -> when (keyLower) {
            "origion", "origin" -> 20
            "xuhd" -> 50
            "uhd", "full_hd1" -> 52
            "fhd" -> 54
            "hdr" -> 56
            "hd1", "hd" -> 65
            "sd2", "sd" -> 75
            "sd1", "ld" -> 88
            "md" -> 90
            else -> unknownKeyAutoRank(c.level) + 2
        }
    }
}

/** 未知键不被白名单静默丢弃：在自动/原画下置于已知原画之后、蓝光(4)之前，便于自动接住抖音新增高画质键。 */
private fun unknownKeyAutoRank(level: Int?): Int = when (level) {
    5 -> 22
    4 -> 49
    3 -> 62
    2 -> 72
    1 -> 86
    else -> 25
}

private fun requestedLevelComparator(requested: Int): Comparator<DouyinStreamCandidate> =
    Comparator { a, b ->
        // 1. 冷节点 HLS 永远降权
        val coldCmp = a.isColdHls.compareTo(b.isColdHls)
        if (coldCmp != 0) return@Comparator coldCmp

        // 2. 与目标画质的距离（精确命中 > 就近向下 > 就近向上 > 未知键）
        val distCmp = levelDistanceRank(a.level, requested).compareTo(levelDistanceRank(b.level, requested))
        if (distCmp != 0) return@Comparator distCmp

        // 3. FLV 优先于 HLS
        val fmtCmp = transportRank(a.format).compareTo(transportRank(b.format))
        if (fmtCmp != 0) return@Comparator fmtCmp

        // 4. 同画质档内子排序（蓝光(4)锁定 uhd/FULL_HD1；标清(1)优先 ld > md > SD1）
        val subCmp = requestedSubRank(a, requested).compareTo(requestedSubRank(b, requested))
        if (subCmp != 0) return@Comparator subCmp

        // 5. main 优先于 backup
        val backupCmp = a.isBackup.compareTo(b.isBackup)
        if (backupCmp != 0) return@Comparator backupCmp

        // 6. 码率较高优先
        val bitrateCmp = b.sdkParams.vbitrate.compareTo(a.sdkParams.vbitrate)
        if (bitrateCmp != 0) return@Comparator bitrateCmp

        a.key.compareTo(b.key)
    }

private fun levelDistanceRank(level: Int?, requested: Int): Int {
    if (level == null) return 90
    return when {
        level == requested -> 0
        level < requested -> 10 + (requested - level) // 越接近 requested 越小
        else -> 40 + (level - requested)              // 无更低档时才就近向上
    }
}

private fun requestedSubRank(c: DouyinStreamCandidate, requested: Int): Int {
    val keyLower = c.key.lowercase()
    val sourceBias = when (c.origin) {
        DouyinStreamOrigin.STREAM_DATA -> 0
        DouyinStreamOrigin.FLV_PULL_URL, DouyinStreamOrigin.HLS_PULL_URL -> 2
        DouyinStreamOrigin.REAL_ORIGIN -> 50
    }
    val keyOrder = when {
        requested == 4 && c.level == 4 -> when (keyLower) {
            "uhd" -> 0
            "full_hd1" -> 1
            "xuhd" -> 4
            "fhd" -> 6
            "hdr" -> 8
            else -> 10
        }
        c.level == 1 -> when (keyLower) {
            "ld" -> 0
            "md" -> 4
            "sd1" -> 6
            else -> 10
        }
        else -> when (keyLower) {
            "origin", "origion" -> 0
            "xuhd" -> 1
            "uhd", "full_hd1" -> 2
            "fhd" -> 3
            "hdr" -> 4
            "hd", "hd1" -> 0
            "sd", "sd2" -> 0
            else -> 10
        }
    }
    return keyOrder * 10 + sourceBias
}

private fun transportRank(format: StreamFormat): Int = when (format) {
    StreamFormat.FLV -> 0
    StreamFormat.TS -> 1
    StreamFormat.RTMP -> 2
}

// ───────────────────────── 降级桶 / 补全判定与房间合并 ─────────────────────────

/**
 * 判定房间是否落入匿名 `ttwid` 720p `_hd` 降级分桶：
 * 开播状态下，存在 `origin` 档且全部 `origin` 流 URL 命中 `_hd.`/`_hd/`，且无可用 `uhd`/`xuhd` 档。
 */
internal fun isDouyinHdDowngradeBucket(room: DouyinRoom): Boolean {
    if (!room.isLiving) return false
    val effective = finalizeStreamDataCandidates(room.streamCandidates)
    val hasUhdOrXuhd = effective.any {
        it.key.equals("uhd", ignoreCase = true) || it.key.equals("xuhd", ignoreCase = true)
    }
    if (hasUhdOrXuhd) return false

    val originCandidates = effective.filter {
        it.origin == DouyinStreamOrigin.STREAM_DATA && it.key.equals("origin", ignoreCase = true)
    }
    if (originCandidates.isNotEmpty()) {
        return originCandidates.all { isHdDowngradeUrl(it.url) }
    }

    val pullOriginUrls = buildList {
        room.flvPullUrl.forEach { (k, u) ->
            if (k.equals("ORIGIN", ignoreCase = true) || k.equals("ORIGION", ignoreCase = true)) add(u)
        }
        room.hlsPullUrlMap.forEach { (k, u) ->
            if (k.equals("ORIGIN", ignoreCase = true) || k.equals("ORIGION", ignoreCase = true)) add(u)
        }
    }
    return pullOriginUrls.isNotEmpty() && pullOriginUrls.all { isHdDowngradeUrl(it) }
}

/** 仅在重试结果确有画质升级（跳出 `_hd` 降级桶或出现 `uhd`/`xuhd`/更高码率）时采纳。 */
internal fun isDouyinQualityUpgrade(before: DouyinRoom, after: DouyinRoom): Boolean {
    if (!after.isLiving) return false
    if (isDouyinHdDowngradeBucket(before) && !isDouyinHdDowngradeBucket(after)) {
        val afterPool = rankDouyinStreamCandidates(after, requested = null)
        if (afterPool.isNotEmpty()) return true
    }
    val beforeHasUhd = before.streamCandidates.any {
        !it.disabled && (it.key.equals("uhd", ignoreCase = true) || it.key.equals("xuhd", ignoreCase = true))
    }
    val afterHasUhd = after.streamCandidates.any {
        !it.disabled && (it.key.equals("uhd", ignoreCase = true) || it.key.equals("xuhd", ignoreCase = true))
    }
    if (!beforeHasUhd && afterHasUhd) return true

    val beforeMaxBitrate = before.streamCandidates.maxOfOrNull { it.sdkParams.vbitrate } ?: 0L
    val afterMaxBitrate = after.streamCandidates.maxOfOrNull { it.sdkParams.vbitrate } ?: 0L
    return afterMaxBitrate > beforeMaxBitrate && afterMaxBitrate > 0L
}

/**
 * SSR 拿到开播 19 位 `roomId` 但缺失有效 `stream_data` 或缺失原画档时，需要补调一次 `reflow/info`。
 */
internal fun needsReflowSupplement(room: DouyinRoom): Boolean {
    if (!room.isLiving) return false
    val rid = room.roomId ?: return false
    if (rid.length !in ROOM_ID_MIN_DIGITS..MAX_BARE_DIGITS || !rid.all { it.isAsciiDigit() }) return false

    val effective = finalizeStreamDataCandidates(room.streamCandidates)
    val hasValidStreamData = effective.isNotEmpty()
    val hasOrigin = effective.any { it.level == 5 } ||
        room.flvPullUrl.keys.any { douyinQualityLevelOf(it) == 5 } ||
        room.hlsPullUrlMap.keys.any { douyinQualityLevelOf(it) == 5 }

    return !hasValidStreamData || !hasOrigin
}

/** 合并 SSR 主结果与 `reflow/info` 补全结果，保留更完整的流列表与房间信息。 */
internal fun mergeDouyinRooms(primary: DouyinRoom, supplement: DouyinRoom): DouyinRoom {
    val mergedFlv = LinkedHashMap<String, String>(primary.flvPullUrl)
    for ((k, v) in supplement.flvPullUrl) {
        mergedFlv.putIfAbsent(k, v)
    }
    val mergedHls = LinkedHashMap<String, String>(primary.hlsPullUrlMap)
    for ((k, v) in supplement.hlsPullUrlMap) {
        mergedHls.putIfAbsent(k, v)
    }
    val mergedCandidates = finalizeStreamDataCandidates(primary.streamCandidates + supplement.streamCandidates)
    val enriched = mergedCandidates.size > primary.streamCandidates.size ||
        mergedFlv.size > primary.flvPullUrl.size ||
        mergedHls.size > primary.hlsPullUrlMap.size

    return primary.copy(
        roomId = primary.roomId ?: supplement.roomId,
        title = primary.title ?: supplement.title,
        nickname = primary.nickname ?: supplement.nickname,
        webRid = primary.webRid ?: supplement.webRid,
        avatarUrl = primary.avatarUrl ?: supplement.avatarUrl,
        flvPullUrl = mergedFlv,
        hlsPullUrlMap = mergedHls,
        streamCandidates = mergedCandidates,
        source = if (enriched) DouyinRoomSourceKind.MERGED else primary.source,
    )
}

// ───────────────────────── 过期时刻 ─────────────────────────

internal fun parseDouyinExpiresAtMillis(url: String): Long {
    val seconds = EXPIRE_PARAM.find(url)?.groupValues?.get(1)?.toLongOrNull()
        ?: AUTH_KEY_PARAM.find(url)?.groupValues?.get(1)?.toLongOrNull()
        ?: return 0L
    if (seconds <= 0L || seconds > MAX_PLAUSIBLE_EPOCH_SECONDS) return 0L
    return seconds * 1000L
}

private val EXPIRE_PARAM = Regex("""[?&]expire=(\d{1,20})""")
private val AUTH_KEY_PARAM = Regex("""[?&]auth_key=(\d{1,20})-""")

private const val MAX_PLAUSIBLE_EPOCH_SECONDS = 4_102_444_800L
