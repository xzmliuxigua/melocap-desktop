package com.liverec.desktop.platform.kuaishou

import com.liverec.desktop.core.Http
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

internal fun sanitizeJsLiterals(text: String): String {
    val out = StringBuilder(text.length)
    var inString = false
    var escaped = false
    var i = 0
    while (i < text.length) {
        val c = text[i]

        if (inString) {
            out.append(c)
            when {
                escaped -> escaped = false
                c == '\\' -> escaped = true
                c == '"' -> inString = false
            }
            i++
            continue
        }

        if (c == '"') {
            inString = true
            out.append(c)
            i++
            continue
        }

        val literal = when {
            text.startsWith("undefined", i) -> "undefined"
            text.startsWith("NaN", i) -> "NaN"
            else -> null
        }
        val end = if (literal == null) -1 else i + literal.length
        if (literal != null && (end >= text.length || !isIdentChar(text[end]))) {
            out.append("null")
            i = end
            continue
        }

        out.append(c)
        i++
    }
    return out.toString()
}

private fun isIdentChar(c: Char): Boolean =
    c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_' || c == '$'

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
)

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
        qualities = qualities.sortedByDescending { it.level },
        needLoginToWatchHd = play.optJSONObject("config")?.optBoolean("needLoginToWatchHD", false) == true,
        webSocket = parseWebSocketInfo(play.optJSONObject("websocketInfo")),
        avatarUrl = avatarUrl,
        liveStreamId = liveStream?.optString("id")?.takeIf { it.isNotEmpty() },
    )
}

internal fun extractRepresentations(liveStream: JSONObject?): List<KuaishouRepresentation> {
    val playUrls = liveStream?.opt(PLAY_URLS) ?: return emptyList()
    if (playUrls === JSONObject.NULL) return emptyList()

    val container = when (playUrls) {
        is JSONObject -> playUrls.optJSONObject(H264)
        is JSONArray -> playUrls.optJSONObject(0)
        else -> null
    } ?: return emptyList()

    val reps = container.optJSONObject("adaptationSet")
        ?.optJSONArray("representation")
        ?: return emptyList()

    val out = ArrayList<KuaishouRepresentation>(reps.length())
    for (i in 0 until reps.length()) {
        val o = reps.optJSONObject(i) ?: continue
        val level = o.optInt("level", -1)
        val url = o.optString("url")
        if (level < 0 || url.isEmpty()) continue
        out += KuaishouRepresentation(
            level = level,
            url = url,
            bitrate = o.optInt("bitrate", 0),
            hidden = o.optBoolean("hidden", false),
        )
    }
    return out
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

internal fun pickKuaishouRepresentation(
    qualities: List<KuaishouRepresentation>,
    requested: Int?,
): KuaishouRepresentation? {
    if (qualities.isEmpty()) return null
    val code = kuaishouQualityFor(qualities.map { it.level }, requested)
    return if (code == null) qualities.maxByOrNull { it.level }
    else qualities.firstOrNull { it.level == code }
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
