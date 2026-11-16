package com.liverec.desktop.platform.douyin

import com.liverec.desktop.core.Http
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.QualityOption
import com.liverec.desktop.platform.StreamFormat
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

// ───────────────────────── 常量 ─────────────────────────

internal const val DOUYIN_LIVE_BASE = "https://live.douyin.com"
internal const val DOUYIN_REFLOW_BASE = "https://webcast.amemv.com"

/**
 * 抖音这条链路上唯一的请求头。
 * 主路径（HTML SSR）实测连 Cookie 都不需要，reflow 实测连 UA 之外什么都不需要。
 * 绝不能加 `a_bogus`。
 */
internal const val DOUYIN_UA: String = Http.DESKTOP_UA

/**
 * 开播判据：status == 2
 * ⚠️ 未开播房间（status=4）照样返回完整 flv_pull_url。所以不能只看有没有流地址。
 */
internal const val DOUYIN_STATUS_LIVE = 2

/** 页面解析时递归找 `roomStore` 的深度上限 */
private const val MAX_STORE_DEPTH = 32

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
) {
    val isLiving: Boolean get() = status == DOUYIN_STATUS_LIVE
}

/** 选中并解析好的一条流。 */
internal data class DouyinStream(
    val key: String,
    val level: Int?,
    val url: String,
    val format: StreamFormat,
)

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
    "ORIGIN" to 5,
    "FULL_HD1" to 4,
    "HD1" to 3,
    "SD2" to 2,
    "SD1" to 1,
)

internal fun douyinQualityLabel(code: Int): String? =
    DOUYIN_QUALITY_LADDER.firstOrNull { it.code == code }?.label

// ───────────────────────── 房间号 ─────────────────────────

internal const val DOUYIN_PREFIX_WEB = "web:"
internal const val DOUYIN_PREFIX_ROOM = "room:"

private const val ROOM_ID_MIN_DIGITS = 17
private const val MIN_BARE_DIGITS = 6
private const val MAX_BARE_DIGITS = 24

private fun Char.isAsciiDigit(): Boolean = this in '0'..'9'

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
            if (webRid != null) return DOUYIN_PREFIX_WEB + webRid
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

// ───────────────────────── HTML SSR 解析 ─────────────────────────

private val PACE_FRAGMENT = Regex("""self\.__pace_f\.push\(\[(\d+),"(\w+):([\s\S]*?)"\]\);?\s*</script>""")

internal fun parseSsrRoom(html: String): DouyinRoom? {
    for (match in PACE_FRAGMENT.findAll(html)) {
        val body = match.groupValues[3]
        if (!body.contains("roomStore")) continue

        val decoded = runCatching { JSONTokener("\"$body\"").nextValue() as? String }.getOrNull() ?: continue
        val root = runCatching { JSONTokener(decoded).nextValue() }.getOrNull() ?: continue

        findRoomStore(root)?.let { return it.toDouyinRoom() }
    }
    return null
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
    return room.toDouyinRoom()
}

private fun JSONObject.toDouyinRoom(): DouyinRoom {
    val owner = optJSONObject("owner")
    val avatarUrl = owner?.optJSONObject("avatar_thumb")?.optJSONArray("url_list")?.let { arr ->
        (0 until arr.length()).mapNotNull { i -> arr.optString(i).ifEmpty { null } }.firstOrNull()
    } ?: owner?.optJSONObject("avatar_medium")?.optJSONArray("url_list")?.let { arr ->
        (0 until arr.length()).mapNotNull { i -> arr.optString(i).ifEmpty { null } }.firstOrNull()
    }

    return DouyinRoom(
        roomId = stringOrNull("id_str"),
        status = optInt("status", 0),
        title = stringOrNull("title"),
        nickname = owner?.stringOrNull("nickname"),
        webRid = owner?.stringOrNull("web_rid"),
        flvPullUrl = optJSONObject("stream_url")?.optJSONObject("flv_pull_url").toStringMap(),
        hlsPullUrlMap = optJSONObject("stream_url")?.optJSONObject("hls_pull_url_map").toStringMap(),
        avatarUrl = avatarUrl,
    )
}

private fun JSONObject.stringOrNull(key: String): String? =
    if (isNull(key)) null else optString(key).ifEmpty { null }

private fun JSONObject?.toStringMap(): Map<String, String> {
    if (this == null) return emptyMap()
    val out = LinkedHashMap<String, String>()
    for (key in keys()) {
        optString(key).takeIf { it.isNotEmpty() }?.let { out[key] = it }
    }
    return out
}

// ───────────────────────── 选档 ─────────────────────────

internal fun pickDouyinStream(
    flvPullUrl: Map<String, String>,
    hlsPullUrlMap: Map<String, String>,
    requested: Int?,
): DouyinStream? {
    pickKey(flvPullUrl, requested)?.let { (key, url) ->
        return DouyinStream(key, DOUYIN_QUALITY_LEVELS[key], url, StreamFormat.FLV)
    }
    pickKey(hlsPullUrlMap, requested)?.let { (key, url) ->
        return DouyinStream(key, DOUYIN_QUALITY_LEVELS[key], url, StreamFormat.TS)
    }
    return null
}

private fun pickKey(urls: Map<String, String>, requested: Int?): Pair<String, String>? {
    if (urls.isEmpty()) return null

    val known = urls.keys.filter { it in DOUYIN_QUALITY_LEVELS }
    if (known.isEmpty()) {
        val key = urls.keys.sorted().first()
        return key to urls.getValue(key)
    }

    val key = if (requested == null || requested == QUALITY_AUTO) {
        known.maxByOrNull { DOUYIN_QUALITY_LEVELS.getValue(it) }!!
    } else {
        known.firstOrNull { DOUYIN_QUALITY_LEVELS.getValue(it) == requested }
            ?: known.filter { DOUYIN_QUALITY_LEVELS.getValue(it) <= requested }
                .maxByOrNull { DOUYIN_QUALITY_LEVELS.getValue(it) }
            ?: known.minByOrNull { DOUYIN_QUALITY_LEVELS.getValue(it) }!!
    }
    return key to urls.getValue(key)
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
