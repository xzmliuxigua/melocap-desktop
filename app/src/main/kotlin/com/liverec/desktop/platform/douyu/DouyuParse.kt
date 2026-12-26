package com.liverec.desktop.platform.douyu

import com.liverec.desktop.core.Http
import com.liverec.desktop.platform.CredentialCheck
import com.liverec.desktop.platform.QualityOption
import org.json.JSONObject
import java.net.URLDecoder
import java.security.MessageDigest

// ───────────────────────── 常量 ─────────────────────────

internal const val DOUYU_WEB_BASE = "https://www.douyu.com"
internal const val DOUYU_MOBILE_BASE = "https://m.douyu.com"
internal const val DOUYU_REFERER = "$DOUYU_WEB_BASE/"
internal const val DOUYU_MOBILE_REFERER = "$DOUYU_MOBILE_BASE/"

internal const val DOUYU_ENCRYPTION_PATH = "/wgapi/livenc/liveweb/websec/getEncryption"
internal const val DOUYU_PLAY_PATH = "/lapi/live/getH5PlayV1"
internal const val DOUYU_VERIFY_PATH = "/wgapi/livenc/liveweb/follow/list?page=1&limit=1"
internal const val DOUYU_PLAY_VER = "Douyu_new"

internal const val DOUYU_UA: String = Http.DESKTOP_UA
internal const val DOUYU_MOBILE_UA: String =
    "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 " +
        "(KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
internal const val MAX_ENC_TIME = 4096

internal val DOUYU_PREFERRED_CDNS: List<String> = listOf(
    "hw-h5",
    "ws-h5",
    "tct-h5",
    "ali-h5",
)

internal val DOUYU_QUALITY_LADDER: List<QualityOption> = listOf(
    QualityOption(16, "4K"),
    QualityOption(15, "2K"),
    QualityOption(0, "原画"),
    QualityOption(8, "蓝光8M"),
    QualityOption(4, "蓝光4M"),
    QualityOption(3, "超清"),
    QualityOption(2, "高清"),
    QualityOption(1, "流畅"),
)

// ───────────────────────── Cookie & dy_did ─────────────────────────

internal fun extractDouyuCookieValue(cookie: String?, key: String): String? {
    val text = cookie?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    for (segment in text.split(';')) {
        val eq = segment.indexOf('=')
        if (eq <= 0) continue
        val name = segment.substring(0, eq).trim()
        if (!name.equals(key, ignoreCase = true)) continue
        val value = segment.substring(eq + 1).trim().removeSurrounding("\"").trim()
        if (value.isNotEmpty()) return value
    }
    return null
}

/**
 * 从斗鱼 Cookie 中大小写不敏感提取 `dy_did`，确保 `getEncryption` 与 `getH5PlayV1`
 * 复用与登录态绑定的同一设备 ID。
 */
internal fun extractDouyuDid(cookie: String?): String? =
    extractDouyuCookieValue(cookie, "dy_did")
        ?.takeIf { value -> value.none { it.isWhitespace() } }

/**
 * 斗鱼 CDN 拉流请求头：补齐防盗链 `Referer` 与 `User-Agent`，严禁携带 `Cookie`。
 */
internal fun douyuCdnHeaders(): Map<String, String> = mapOf(
    "User-Agent" to DOUYU_UA,
    "Referer" to DOUYU_REFERER,
)

// ───────────────────────── 房间号 ─────────────────────────

internal data class DouyuInputRef(
    val candidate: String,
    val isNumeric: Boolean,
    val fromQueryRid: Boolean = false,
)

internal fun parseBareRoomId(input: String): String? {
    val text = input.trim()
    return text.takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }
}

private val DOUYU_EMBEDDED_URL = Regex(
    """(?:https?://)?(?:www\.|m\.|v\.)?douyu\.com(?:/[^\s"'<>()\[\],;!，。！？、）】]*)?""",
    RegexOption.IGNORE_CASE,
)
private val QUERY_RID_REGEX = Regex("""(?:[?&])rid=(\d+)(?:[&#]|$)""", RegexOption.IGNORE_CASE)
private val VANITY_SLUG_REGEX = Regex("""^[A-Za-z0-9_-]{2,32}$""")
private val RESERVED_DOUYU_SEGMENTS = setOf(
    "directory", "search", "member", "cms", "video", "show", "topic",
    "client", "download", "cate", "lapi", "wgapi", "betard", "room",
    "api", "pages", "activity", "rank", "home", "index", "login",
)

private val MOBILE_ROOMINFO_RID_REGEX = Regex(
    """"roomInfo"\s*:\s*\{[^{}]{0,400}?"rid"\s*:\s*"?(\d{2,12})"?""",
)
private val DOLLAR_ROOM_ID_REGEX = Regex("""\${'$'}ROOM\.room_id\s*=\s*(\d{2,12})""")
private val JSON_ROOM_ID_REGEX = Regex(""""room_id"\s*:\s*"?(\d{2,12})"?""")
private val DATA_ROOM_ID_REGEX = Regex("""data-room-id=["'](\d{2,12})["']""", RegexOption.IGNORE_CASE)
private val BETARD_LINK_RID_REGEX = Regex("""betard/(\d{2,12})""", RegexOption.IGNORE_CASE)

/**
 * 解析斗鱼直播间输入（兼容纯数字房间号/靓号、PC/移动端链接、`/beta/<id>`、`/room/share/<id>`、
 * 专题页 `/topic/xxx?rid=<id>`、字母靓号 `/yjj` 以及含链接的分享文案）。
 */
internal fun parseDouyuInputRef(input: String): DouyuInputRef? {
    val text = input.trim()
    if (text.isEmpty()) return null
    parseBareRoomId(text)?.let { return DouyuInputRef(candidate = it, isNumeric = true) }

    val urlMatch = DOUYU_EMBEDDED_URL.find(text)?.value ?: return null
    val queryRid = QUERY_RID_REGEX.find(urlMatch)?.groupValues?.get(1)
    if (!queryRid.isNullOrEmpty()) {
        return DouyuInputRef(candidate = queryRid, isNumeric = true, fromQueryRid = true)
    }

    val afterHost = urlMatch
        .substringAfter("douyu.com", missingDelimiterValue = "")
        .substringBefore('#')
        .substringBefore('?')
        .trim('/')
    if (afterHost.isEmpty()) return null

    val segments = afterHost.split('/').filter { it.isNotEmpty() }
    if (segments.isEmpty()) return null

    val rawCandidate = when {
        segments[0].equals("beta", ignoreCase = true) -> segments.getOrNull(1)
        segments[0].equals("room", ignoreCase = true) && segments.getOrNull(1).equals("share", ignoreCase = true) ->
            segments.getOrNull(2)
        segments[0].equals("topic", ignoreCase = true) -> null
        else -> segments[0]
    }?.trim()?.takeIf { it.isNotEmpty() } ?: return null

    if (rawCandidate.all { it in '0'..'9' }) {
        return DouyuInputRef(candidate = rawCandidate, isNumeric = true)
    }
    val lower = rawCandidate.lowercase()
    if (lower in RESERVED_DOUYU_SEGMENTS || lower.startsWith("g_")) return null
    if (!VANITY_SLUG_REGEX.matches(rawCandidate)) return null
    return DouyuInputRef(candidate = rawCandidate, isNumeric = false)
}

internal fun parseRoomIdFromUrl(input: String): String? =
    parseDouyuInputRef(input)?.takeIf { it.isNumeric }?.candidate

internal fun normalizeDouyuRoomId(input: String): String? =
    parseBareRoomId(input) ?: parseRoomIdFromUrl(input)

/**
 * 从斗鱼移动端或桌面端房间页 HTML 中反查真实数字 `room_id`（用于靓号如 `/6657` -> `6979222` 或字母靓号）。
 */
internal fun parseDouyuRealRoomIdFromHtml(html: String): String? {
    if (html.isBlank()) return null
    val candidates = listOf(
        MOBILE_ROOMINFO_RID_REGEX,
        DOLLAR_ROOM_ID_REGEX,
        JSON_ROOM_ID_REGEX,
        DATA_ROOM_ID_REGEX,
        BETARD_LINK_RID_REGEX,
    )
    for (regex in candidates) {
        val id = regex.find(html)?.groupValues?.get(1)?.trim()
        if (!id.isNullOrEmpty() && id != "0" && id.all { it in '0'..'9' }) {
            return id
        }
    }
    return null
}

// ───────────────────────── 状态查询 ─────────────────────────

internal data class DouyuRoomInfo(
    val roomId: String,
    val showStatus: Int,
    val ownerUid: String?,
    val nickname: String?,
    val roomName: String?,
    val categoryName: String?,
    val qualityTypes: List<Int>,
    val avatarUrl: String? = null,
    val videoLoop: Int = 0,
) {
    /** 仅当 `show_status == 1` 且非视频轮播（`videoLoop != 1`）时视为真实开播。 */
    val isLiving: Boolean get() = showStatus == 1 && videoLoop != 1
}

internal fun parseDouyuAvatarUrl(room: JSONObject): String? {
    val avatarObj = room.optJSONObject("avatar")
    if (avatarObj != null) {
        val url = avatarObj.optString("big").takeIf { it.isNotEmpty() }
            ?: avatarObj.optString("middle").takeIf { it.isNotEmpty() }
            ?: avatarObj.optString("small").takeIf { it.isNotEmpty() }
        if (url != null) return url
    }
    val avatarStr = room.optString("avatar").trim().takeIf { it.isNotEmpty() && !it.startsWith("{") }
    if (avatarStr != null) return avatarStr
    val ownerAvatar = room.optString("owner_avatar").trim().takeIf { it.isNotEmpty() }
    if (ownerAvatar != null) return ownerAvatar
    return room.optString("avatar_mid").trim().takeIf { it.isNotEmpty() }
        ?: room.optString("avatar_thumb").trim().takeIf { it.isNotEmpty() }
}

internal fun parseRoomInfo(text: String): DouyuRoomInfo? {
    val json = parseJsonOrNull(text) ?: return null
    val room = json.optJSONObject("room") ?: return null
    val roomId = room.optString("room_id").takeIf { it.isNotEmpty() } ?: return null

    return DouyuRoomInfo(
        roomId = roomId,
        showStatus = room.optInt("show_status", 0),
        ownerUid = room.optString("owner_uid").takeIf { it.isNotEmpty() },
        nickname = room.optString("nickname").takeIf { it.isNotEmpty() },
        roomName = room.optString("room_name").takeIf { it.isNotEmpty() },
        categoryName = room.optString("second_lvl_name").takeIf { it.isNotEmpty() },
        qualityTypes = room.optJSONArray("multirates").mapObjects { it.optInt("type", -1) }
            .filter { it >= 0 },
        avatarUrl = parseDouyuAvatarUrl(room),
        videoLoop = room.optInt("videoLoop", 0),
    )
}

// ───────────────────────── 取流：第 ① 步 ─────────────────────────

internal data class DouyuEncryption(
    val key: String,
    val randStr: String,
    val encTime: Int,
    val isSpecial: Int,
    val encData: String,
    val expireAtSeconds: Long,
)

internal fun parseEncryption(text: String): DouyuEncryption? {
    val data = parseJsonOrNull(text)?.optJSONObject("data") ?: return null
    val key = data.optString("key").takeIf { it.isNotEmpty() } ?: return null
    val randStr = data.optString("rand_str").takeIf { it.isNotEmpty() } ?: return null
    val encData = data.optString("enc_data").takeIf { it.isNotEmpty() } ?: return null
    val encTime = data.optInt("enc_time", -1)
    if (encTime < 0 || encTime > MAX_ENC_TIME) return null

    return DouyuEncryption(
        key = key,
        randStr = randStr,
        encTime = encTime,
        isSpecial = data.optInt("is_special", 0),
        encData = encData,
        expireAtSeconds = data.optLong("expire_at", 0L).takeIf { it > 0L } ?: 0L,
    )
}

// ───────────────────────── 取流：第 ② 步（签名） ─────────────────────────

internal fun douyuAuth(
    randStr: String,
    key: String,
    encTime: Int,
    isSpecial: Int,
    rid: String,
    tt: Long,
): String {
    var f = randStr
    repeat(encTime) { f = md5Hex(f + key) }
    val suffix = if (isSpecial == 1) "" else "$rid$tt"
    return md5Hex(f + key + suffix)
}

// ───────────────────────── 取流：第 ③ 步 ─────────────────────────

internal data class DouyuMultiRate(
    val name: String,
    val rate: Int,
    val bit: Int = 0,
    val highBit: Int = 0,
)

internal data class DouyuCdnNode(
    val cdn: String,
    val name: String,
)

internal data class DouyuStream(
    val url: String,
    val rate: Int,
    val rtmpCdn: String? = null,
    val streamStatus: Int? = null,
    val multirates: List<DouyuMultiRate> = emptyList(),
    val cdnsWithName: List<DouyuCdnNode> = emptyList(),
)

internal sealed interface DouyuPlayResult {
    data class Ok(val stream: DouyuStream) : DouyuPlayResult
    data class Unavailable(val reason: String) : DouyuPlayResult
    data class ApiError(val error: Int, val reason: String) : DouyuPlayResult
}

internal fun parsePlayResponse(text: String): DouyuPlayResult {
    val json = parseJsonOrNull(text)
        ?: return DouyuPlayResult.ApiError(-1, "响应不是 JSON：${text.take(120)}")

    val error = json.optInt("error", 0)
    if (error != 0) {
        val msg = json.optString("msg").takeIf { it.isNotEmpty() } ?: "无 msg"
        return when (error) {
            -3 -> DouyuPlayResult.Unavailable("房间不存在")
            -4 -> DouyuPlayResult.Unavailable("房间被封禁")
            -5 -> DouyuPlayResult.Unavailable("房间未开播")
            else -> DouyuPlayResult.ApiError(error, msg)
        }
    }

    val data = json.optJSONObject("data")
        ?: return DouyuPlayResult.ApiError(-1, "error=0 但没有 data")
    val host = data.optString("rtmp_url").takeIf { it.isNotEmpty() }
    val path = data.optString("rtmp_live").takeIf { it.isNotEmpty() }
    if (host == null || path == null) {
        return DouyuPlayResult.ApiError(-1, "error=0 但地址字段不全")
    }

    val rtmpCdn = data.optString("rtmp_cdn").trim().takeIf { it.isNotEmpty() }
        ?: data.optString("selected_cdn").trim().takeIf { it.isNotEmpty() }
    val streamStatus = if (data.has("streamStatus") && !data.isNull("streamStatus")) {
        data.optInt("streamStatus")
    } else {
        null
    }
    val multirates = data.optJSONArray("multirates").mapObjects { item ->
        val name = item.optString("name").trim()
        val rate = item.optInt("rate", -1)
        if (rate < 0 || name.isEmpty()) {
            null
        } else {
            DouyuMultiRate(
                name = name,
                rate = rate,
                bit = item.optInt("bit", 0).coerceAtLeast(0),
                highBit = item.optInt("highBit", 0),
            )
        }
    }.filterNotNull()
    val cdnsWithName = data.optJSONArray("cdnsWithName").mapObjects { item ->
        val cdn = item.optString("cdn").trim()
        if (cdn.isEmpty()) {
            null
        } else {
            DouyuCdnNode(
                cdn = cdn,
                name = item.optString("name").trim(),
            )
        }
    }.filterNotNull()

    return DouyuPlayResult.Ok(
        DouyuStream(
            url = "${host.trimEnd('/')}/$path",
            rate = data.optInt("rate", -1),
            rtmpCdn = rtmpCdn,
            streamStatus = streamStatus,
            multirates = multirates,
            cdnsWithName = cdnsWithName,
        ),
    )
}

internal fun douyuQualityLabel(
    code: Int,
    multirates: List<DouyuMultiRate> = emptyList(),
): String? =
    multirates.firstOrNull { it.rate == code }?.name?.takeIf { it.isNotBlank() }
        ?: DOUYU_QUALITY_LADDER.firstOrNull { it.code == code }?.label

internal fun isDouyuScdn(cdn: String?): Boolean {
    val normalized = cdn?.trim()?.lowercase() ?: return false
    return normalized.contains("scdn")
}

internal fun pickPreferredNonScdnCdns(cdnsWithName: List<DouyuCdnNode>): List<String> {
    val nonScdn = LinkedHashMap<String, String>()
    for (node in cdnsWithName) {
        val clean = node.cdn.trim()
        if (clean.isEmpty() || isDouyuScdn(clean)) continue
        nonScdn.putIfAbsent(clean.lowercase(), clean)
    }
    if (nonScdn.isEmpty()) return emptyList()

    val ordered = ArrayList<String>(nonScdn.size)
    for (preferred in DOUYU_PREFERRED_CDNS) {
        nonScdn.remove(preferred)?.let { ordered += it }
    }
    ordered += nonScdn.values
    return ordered
}

internal fun pickPreferredNonScdnCdn(cdnsWithName: List<DouyuCdnNode>): String? =
    pickPreferredNonScdnCdns(cdnsWithName).firstOrNull()

internal fun isDouyuAnonymousDowngrade(
    requestedRate: Int,
    actualRate: Int,
    multirates: List<DouyuMultiRate>,
    hasCookie: Boolean,
): Boolean {
    if (hasCookie) return false
    if (actualRate <= 0 || actualRate == requestedRate) return false
    if (requestedRate == 0) {
        val originBit = multirates.firstOrNull { it.rate == 0 }?.bit ?: 0
        val actualBit = multirates.firstOrNull { it.rate == actualRate }?.bit ?: 0
        return actualRate == 4 || (originBit > 0 && actualBit > 0 && actualBit < originBit) || actualRate in 1..4
    }
    val requestedBit = multirates.firstOrNull { it.rate == requestedRate }?.bit ?: 0
    val actualBit = multirates.firstOrNull { it.rate == actualRate }?.bit ?: 0
    if (requestedBit > 0 && actualBit > 0) return actualBit < requestedBit
    return requestedRate > actualRate && actualRate in 1..4
}

private val QUERY_EXPIRE_ZERO = Regex("""(?:^|[?&])expire=0(?:&|$)""")
private val QUERY_EXPIRE_300 = Regex("""(?:^|[?&])expire=300(?:&|$)""")

/**
 * 规避斗鱼网宿（`ws-h5`）匿名流约 5 分钟断流（`expire=300`）：
 * 实测替换 `expire=300` 会破坏 `wsAuth` 签名触发 HTTP 403，必须原样保留所有既有参数并在末尾追加 `&expire=0`。
 */
internal fun patchDouyuWsExpireUrl(
    url: String,
    rtmpCdn: String?,
    hasCookie: Boolean,
): String {
    if (url.isBlank()) return url
    val query = url.substringAfter('?', "").substringBefore('#')
    if (QUERY_EXPIRE_ZERO.containsMatchIn(query)) return url

    val cdnLower = rtmpCdn?.trim()?.lowercase().orEmpty()
    val isWsCdn = cdnLower == "ws-h5" ||
        cdnLower.startsWith("ws") ||
        query.contains("fcdn=ws", ignoreCase = true) ||
        (url.contains("ws1", ignoreCase = true) && url.contains("douyucdn", ignoreCase = true))
    val hasExpire300 = QUERY_EXPIRE_300.containsMatchIn(query)

    if (!hasExpire300 && (hasCookie || !isWsCdn)) return url

    val hashIdx = url.indexOf('#')
    val base = if (hashIdx >= 0) url.substring(0, hashIdx) else url
    val fragment = if (hashIdx >= 0) url.substring(hashIdx) else ""
    val sep = when {
        '?' !in base -> "?"
        base.endsWith('?') || base.endsWith('&') -> ""
        else -> "&"
    }
    return "$base${sep}expire=0$fragment"
}

// ───────────────────────── 登录态校验 ─────────────────────────

internal fun parseDouyuVerifyResponse(text: String, cookie: String): CredentialCheck {
    val json = parseJsonOrNull(text)
        ?: return CredentialCheck.Failed("斗鱼响应非 JSON（可能被拦截）")

    val hasError = json.has("error") && !json.isNull("error")
    val hasCode = json.has("code") && !json.isNull("code")
    if (!hasError && !hasCode) {
        return CredentialCheck.Failed("斗鱼登录校验响应缺少 error/code 字段")
    }
    val code = if (hasError) json.optInt("error", -1) else json.optInt("code", -1)
    val msg = json.optString("msg").ifBlank { json.optString("message") }.trim()

    if (code == 0) {
        val data = json.optJSONObject("data")
        val whoFromResp = data?.optString("nickname")?.trim()?.takeIf { it.isNotEmpty() }
            ?: data?.optString("uname")?.trim()?.takeIf { it.isNotEmpty() }
            ?: data?.optString("username")?.trim()?.takeIf { it.isNotEmpty() }
            ?: data?.optJSONObject("user_info")?.optString("nickname")?.trim()?.takeIf { it.isNotEmpty() }
        val whoFromCookie = decodeDouyuCookieText(extractDouyuCookieValue(cookie, "acf_nickname"))
            ?: decodeDouyuCookieText(extractDouyuCookieValue(cookie, "acf_username"))
            ?: extractDouyuCookieValue(cookie, "acf_uid")?.let { "UID $it" }
        val note = if (extractDouyuDid(cookie) == null) {
            "Cookie 缺少 dy_did，高画质可能受限"
        } else {
            null
        }
        return CredentialCheck.Valid(who = whoFromResp ?: whoFromCookie, note = note)
    }

    if (code == -1 || code == -99 || code == 1001 ||
        "登录" in msg || "登陆" in msg || "token" in msg.lowercase() || "过期" in msg
    ) {
        return CredentialCheck.NotLoggedIn
    }

    return CredentialCheck.Failed(
        buildString {
            append("斗鱼返回 error=").append(code)
            if (msg.isNotEmpty()) append("：").append(msg)
        },
    )
}

private fun decodeDouyuCookieText(raw: String?): String? {
    val clean = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return runCatching { URLDecoder.decode(clean, "UTF-8").trim() }
        .getOrDefault(clean)
        .takeIf { it.isNotEmpty() }
}

// ───────────────────────── 小工具 ─────────────────────────

private fun parseJsonOrNull(text: String): JSONObject? =
    try {
        JSONObject(text)
    } catch (e: Exception) {
        null
    }

private inline fun <T> org.json.JSONArray?.mapObjects(transform: (JSONObject) -> T): List<T> {
    if (this == null) return emptyList()
    val out = ArrayList<T>(length())
    for (i in 0 until length()) {
        optJSONObject(i)?.let { out += transform(it) }
    }
    return out
}

private fun md5Hex(text: String): String =
    MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
