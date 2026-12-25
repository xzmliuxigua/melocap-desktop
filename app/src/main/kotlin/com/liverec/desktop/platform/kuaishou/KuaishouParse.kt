package com.liverec.desktop.platform.kuaishou

import com.liverec.desktop.core.Http
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.QualityOption
import org.json.JSONArray
import org.json.JSONObject

// ───────────────────────── 常量 ─────────────────────────

internal const val KUAISHOU_WEB_BASE = "https://live.kuaishou.com"

internal const val KUAISHOU_UA: String = Http.DESKTOP_UA

internal val KUAISHOU_QUALITY_LADDER: List<QualityOption> = listOf(
    QualityOption(250, "2K"),
    QualityOption(130, "蓝光 质臻"),
    QualityOption(70, "蓝光 4M"),
    QualityOption(50, "超清"),
    QualityOption(30, "高清"),
)

internal fun kuaishouQualityLabel(code: Int): String? =
    KUAISHOU_QUALITY_LADDER.firstOrNull { it.code == code }?.label

internal const val ERROR_TYPE_RATE_LIMITED = 2

private const val H264 = "h264"
private const val HEVC = "hevc"
private const val AV1 = "av1"
private const val PLAY_URLS = "playUrls"

internal const val INITIAL_STATE_MARKER = "window.__INITIAL_STATE__"

// ───────────────────────── 房间号 ─────────────────────────

private fun isKuaishouIdChar(c: Char): Boolean =
    c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_' || c == '-'

internal fun parseBareKuaishouId(input: String): String? {
    val text = input.trim()
    if (text.isEmpty()) return null
    if (!text.all(::isKuaishouIdChar)) return null
    if (text.none { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }) return null
    return text
}

private val ROOM_URL = Regex(
    """^(?:https?://)?(?:live\.|www\.|m\.)?kuaishou\.com/u/([A-Za-z0-9_-]+)(?:[/?#].*)?$""",
    RegexOption.IGNORE_CASE,
)

internal fun parseKuaishouIdFromUrl(input: String): String? =
    ROOM_URL.matchEntire(input.trim())?.groupValues?.get(1)

internal fun normalizeKuaishouRoomId(input: String): String? =
    parseBareKuaishouId(input) ?: parseKuaishouIdFromUrl(input)

// ───────────────────────── 状态块抽取 ─────────────────────────

internal fun sanitizeJsLiterals(text: String): String =
    com.liverec.desktop.platform.sanitizeJsObjectLiterals(text)

internal fun extractInitialState(html: String): String? {
    val at = html.indexOf(INITIAL_STATE_MARKER)
    if (at < 0) return null

    var i = at + INITIAL_STATE_MARKER.length
    while (i < html.length && html[i].isWhitespace()) i++
    if (i >= html.length || html[i] != '=') return null
    i++
    while (i < html.length && html[i].isWhitespace()) i++
    if (i >= html.length || html[i] != '{') return null

    val start = i
    var depth = 0
    var inString = false
    var escaped = false
    while (i < html.length) {
        val c = html[i]
        when {
            escaped -> escaped = false
            c == '\\' -> escaped = true
            inString -> if (c == '"') inString = false
            c == '"' -> inString = true
            c == '{' -> depth++
            c == '}' -> {
                depth--
                if (depth == 0) return html.substring(start, i + 1)
            }
        }
        i++
    }
    return null
}

// ───────────────────────── 页面解析 ─────────────────────────

internal data class KuaishouRepresentation(
    val level: Int,
    val url: String,
    val bitrate: Int,
    val hidden: Boolean,
    val codec: String = H264,
    val name: String? = null,
)

internal val KUAISHOU_REP_ORDER: Comparator<KuaishouRepresentation> =
    compareByDescending<KuaishouRepresentation> { it.level }
        .thenByDescending { it.bitrate }
        .thenByDescending { kuaishouCodecPriority(it.codec) }

private fun normalizeKuaishouCodec(raw: String?): String {
    val value = raw?.trim()?.lowercase().orEmpty()
    return when {
        value.isEmpty() -> H264
        "hevc" in value || "265" in value || "hvc1" in value || "hev1" in value -> HEVC
        "av1" in value || "av01" in value -> AV1
        "264" in value || "avc" in value -> H264
        else -> value
    }
}

private fun kuaishouCodecPriority(codec: String): Int = when (normalizeKuaishouCodec(codec)) {
    H264 -> 2
    HEVC -> 1
    else -> 0
}

internal data class KuaishouWebSocketInfo(
    val token: String?,
    val addresses: List<String>,
) {
    val usable: Boolean get() = !token.isNullOrEmpty() && addresses.isNotEmpty()
}

internal sealed interface KuaishouRoom {

    data class Living(
        val roomId: String,
        val authorName: String?,
        val qualities: List<KuaishouRepresentation>,
        val needLoginToWatchHd: Boolean,
        val webSocket: KuaishouWebSocketInfo?,
        val avatarUrl: String? = null,
        /** 直播流 ID（liveStream.id），弹幕进房握手必需。 */
        val liveStreamId: String? = null,
    ) : KuaishouRoom

    data class Offline(
        val roomId: String,
        val authorName: String? = null,
        val avatarUrl: String? = null,
    ) : KuaishouRoom

    data class RateLimited(val title: String?) : KuaishouRoom

    data class Unavailable(val type: Int, val title: String?) : KuaishouRoom

    data class Unrecognized(val reason: String) : KuaishouRoom
}

internal fun parseKuaishouPage(html: String): KuaishouRoom {
    val raw = extractInitialState(html)
        ?: return KuaishouRoom.Unrecognized("页面里没有 $INITIAL_STATE_MARKER")

    val json = try {
        JSONObject(sanitizeJsLiterals(raw))
    } catch (e: Exception) {
        return KuaishouRoom.Unrecognized("状态块不是合法 JSON（${raw.length} 字符）：${e.message}")
    }

    val play = json.optJSONObject("liveroom")
        ?.optJSONArray("playList")
        ?.optJSONObject(0)
        ?: return KuaishouRoom.Unrecognized("状态块里没有 liveroom.playList[0]")

    return parsePlayEntry(play)
}

private fun parsePlayEntry(play: JSONObject): KuaishouRoom {
    val author = play.optJSONObject("author")
    val roomId = author?.optString("id").orEmpty()
    val authorName = author?.optString("name")?.takeIf { it.isNotEmpty() }
    val avatarUrl = author?.optString("avatar")?.takeIf { it.isNotEmpty() }
        ?: author?.optString("headUrl")?.takeIf { it.isNotEmpty() }
        ?: author?.optString("headurl")?.takeIf { it.isNotEmpty() }

    play.optJSONObject("errorType")?.let { errorType ->
        val type = errorType.optInt("type", -1)
        val title = errorType.optString("title").takeIf { it.isNotEmpty() }
        if (type > 0) {
            return if (type == ERROR_TYPE_RATE_LIMITED) KuaishouRoom.RateLimited(title)
            else KuaishouRoom.Unavailable(type, title)
        }
    }

    val liveStream = play.optJSONObject("liveStream")
    val qualities = extractRepresentations(liveStream)
    if (!play.optBoolean("isLiving", false) || qualities.isEmpty()) {
        return KuaishouRoom.Offline(roomId, authorName, avatarUrl)
    }

    return KuaishouRoom.Living(
        roomId = roomId,
        authorName = authorName,
        qualities = qualities.sortedWith(KUAISHOU_REP_ORDER),
        needLoginToWatchHd = play.optJSONObject("config")?.optBoolean("needLoginToWatchHD", false) == true,
        webSocket = parseWebSocketInfo(play.optJSONObject("websocketInfo")),
        avatarUrl = avatarUrl,
        liveStreamId = liveStream?.optString("id")?.takeIf { it.isNotEmpty() },
    )
}

internal fun extractRepresentations(liveStream: JSONObject?): List<KuaishouRepresentation> {
    val playUrls = liveStream?.opt(PLAY_URLS) ?: return emptyList()
    if (playUrls === JSONObject.NULL) return emptyList()

    val containers = ArrayList<Pair<String?, JSONObject>>()
    when (playUrls) {
        is JSONObject -> {
            playUrls.optJSONObject(H264)?.let { containers += H264 to it }
            for (key in playUrls.keys()) {
                if (key == H264) continue
                playUrls.optJSONObject(key)?.let { containers += key to it }
            }
        }
        is JSONArray -> {
            for (i in 0 until playUrls.length()) {
                val entry = playUrls.optJSONObject(i) ?: continue
                if (entry.has("adaptationSet")) {
                    val codecHint = entry.optString("codec").ifBlank { entry.optString("type") }.ifBlank { null }
                    containers += codecHint to entry
                } else {
                    for (key in entry.keys()) {
                        entry.optJSONObject(key)?.let { containers += key to it }
                    }
                }
            }
        }
        else -> return emptyList()
    }

    val out = ArrayList<KuaishouRepresentation>()
    for ((containerCodecKey, container) in containers) {
        val containerCodec = normalizeKuaishouCodec(
            containerCodecKey
                ?: container.optString("codec").ifBlank { container.optString("type") },
        )
        if (containerCodec == AV1) continue

        val adaptationSets: List<JSONObject> = when (val rawSet = container.opt("adaptationSet")) {
            is JSONObject -> listOf(rawSet)
            is JSONArray -> (0 until rawSet.length()).mapNotNull { rawSet.optJSONObject(it) }
            else -> emptyList()
        }
        for (setObj in adaptationSets) {
            val reps = setObj.optJSONArray("representation") ?: continue
            for (i in 0 until reps.length()) {
                val o = reps.optJSONObject(i) ?: continue
                val level = o.optInt("level", -1)
                val url = o.optString("url").ifBlank { o.optString("backupUrl") }
                if (level < 0 || url.isEmpty()) continue
                val itemCodec = normalizeKuaishouCodec(
                    o.optString("codec").ifBlank { o.optString("videoCodec") }.ifBlank { containerCodec },
                )
                if (itemCodec == AV1) continue
                out += KuaishouRepresentation(
                    level = level,
                    url = url,
                    bitrate = o.optInt("bitrate", 0).coerceAtLeast(0),
                    hidden = o.optBoolean("hidden", false),
                    codec = itemCodec,
                    name = o.optString("name").takeIf { it.isNotBlank() },
                )
            }
        }
    }
    return out.sortedWith(KUAISHOU_REP_ORDER).distinctBy { it.url }
}

private fun parseWebSocketInfo(json: JSONObject?): KuaishouWebSocketInfo? {
    if (json == null) return null
    val addresses = json.optJSONArray("webSocketAddresses").mapStrings()
    return KuaishouWebSocketInfo(
        token = json.optString("token").takeIf { it.isNotEmpty() },
        addresses = addresses,
    )
}

// ───────────────────────── 签名过期 ─────────────────────────

internal fun parseKuaishouExpiresAtMillis(url: String): Long {
    val seconds = EXPIRY_PARAM.find(url)?.groupValues?.get(1)?.toLongOrNull(16) ?: return 0L
    if (seconds <= 0L || seconds > MAX_PLAUSIBLE_EPOCH_SECONDS) return 0L
    return seconds * 1000L
}

private val EXPIRY_PARAM = Regex("""(?:txTime|wsTime|ty_Time|bd_Time)=([0-9a-fA-F]+)""")
private const val MAX_PLAUSIBLE_EPOCH_SECONDS = 4_102_444_800L

// ───────────────────────── 压档 ─────────────────────────

internal fun kuaishouQualityFor(available: List<Int>, requested: Int?): Int? {
    val want = requested?.takeIf { it > 0 } ?: return null
    if (available.isEmpty()) return want
    available.firstOrNull { it == want }?.let { return it }
    return available.filter { it <= want }.maxOrNull()
        ?: available.minOrNull()
}

/**
 * 快手选档策略：
 * - 自动档（`requested == null` 或 `QUALITY_AUTO`）：优先非隐藏档（若全部隐藏则回退全量），
 *   按 `(level, bitrate)` 联合降序择优，仅当两者完全相同时优先 `h264 > hevc`。
 * - 指定档位（`requested > 0`）：先在非隐藏档找精确匹配；若仅隐藏档提供该精确档位且其
 *   `(level, bitrate)` 严格高于可见档最优值（或无可见档），允许命中该指定隐藏档；
 *   否则在可见池（无可见则全量）中按不高于目标的最高档回退，并在该档内按 `(bitrate, h264 > hevc)` 择优。
 */
internal fun pickKuaishouRepresentation(
    qualities: List<KuaishouRepresentation>,
    requested: Int?,
): KuaishouRepresentation? {
    if (qualities.isEmpty()) return null
    val visible = qualities.filter { !it.hidden }
    val pool = visible.ifEmpty { qualities }

    val want = requested?.takeIf { it != QUALITY_AUTO && it > 0 }
        ?: return pool.sortedWith(KUAISHOU_REP_ORDER).firstOrNull()

    val visibleExact = visible.filter { it.level == want }
    if (visibleExact.isNotEmpty()) {
        return visibleExact.sortedWith(KUAISHOU_REP_ORDER).first()
    }

    val hiddenExact = qualities.filter { it.hidden && it.level == want }
    if (hiddenExact.isNotEmpty()) {
        val bestHidden = hiddenExact.sortedWith(KUAISHOU_REP_ORDER).first()
        val bestVisible = visible.sortedWith(KUAISHOU_REP_ORDER).firstOrNull()
        val hiddenIsStrictlyHigher = bestVisible == null ||
            bestHidden.level > bestVisible.level ||
            (bestHidden.level == bestVisible.level && bestHidden.bitrate > bestVisible.bitrate)
        if (hiddenIsStrictlyHigher) return bestHidden
    }

    val code = kuaishouQualityFor(pool.map { it.level }.distinct(), want) ?: return null
    return pool.filter { it.level == code }.sortedWith(KUAISHOU_REP_ORDER).firstOrNull()
}

// ───────────────────────── 小工具 ─────────────────────────

private fun JSONArray?.mapStrings(): List<String> {
    if (this == null) return emptyList()
    val out = ArrayList<String>(length())
    for (i in 0 until length()) {
        optString(i).takeIf { it.isNotEmpty() }?.let { out += it }
    }
    return out
}
