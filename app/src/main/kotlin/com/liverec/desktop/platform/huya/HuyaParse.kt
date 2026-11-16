package com.liverec.desktop.platform.huya

import com.liverec.desktop.platform.LiveState
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.QualityOption
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import java.security.MessageDigest

// ───────────────────────── 接口地址 ─────────────────────────

internal const val HUYA_WEB_BASE = "https://www.huya.com/"
internal const val HUYA_PROFILE_ROOM_URL =
    "https://mp.huya.com/cache.php?m=Live&do=profileRoom&roomid="

// ───────────────────────── 房间号 / 主播名 ─────────────────────────

private val HUYA_URL_REGEX = Regex("""huya\.com/([A-Za-z0-9_\-/]*)""", RegexOption.IGNORE_CASE)
private val HOST_SLUG_CHARS = Regex("""[A-Za-z0-9_\-]{2,32}""")

internal fun parseBareRoomId(input: String): String? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return null
    val candidate = HUYA_URL_REGEX.find(trimmed)?.let { pathSegment(it.groupValues[1]) } ?: trimmed
    return candidate.takeIf { it.length >= 3 && it.all(Char::isDigit) }
}

internal fun parseHostSlug(input: String): String? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return null

    val match = HUYA_URL_REGEX.find(trimmed)
    val raw = if (match != null) match.groupValues[1] else trimmed
    val segment = pathSegment(raw) ?: return null

    if (match == null && segment.all(Char::isDigit)) return null

    return segment
}

private fun pathSegment(raw: String): String? {
    val segment = raw
        .substringBefore('?')
        .substringBefore('#')
        .trim('/')
        .substringAfterLast('/')
    if (segment.isEmpty()) return null
    if (!HOST_SLUG_CHARS.matches(segment)) return null
    if (segment.all(Char::isDigit) && segment.length < 3) return null
    return segment
}

internal fun parseProfileRoomFromPage(html: String): String? =
    PROFILE_ROOM_REGEX.find(html)?.groupValues?.get(1)

private val PROFILE_ROOM_REGEX = Regex(""""profileRoom"\s*:\s*([1-9]\d{2,})""")

// ───────────────────────── 开播状态 ─────────────────────────

internal const val HUYA_STATUS_OK = 200
internal const val HUYA_STATUS_NO_SUCH_ROOM = 422

internal fun shouldRetryBareIdAsUid(state: LiveState): Boolean = state is LiveState.Unavailable

internal fun parseLiveStatus(json: JSONObject): LiveState {
    val status = json.optInt("status", 0)
    val message = json.optString("message").takeIf { it.isNotBlank() }

    if (status == HUYA_STATUS_NO_SUCH_ROOM) {
        return LiveState.Unavailable(message ?: "房间不存在")
    }
    if (status != HUYA_STATUS_OK) {
        return LiveState.Failure("接口返回 status=$status" + (message?.let { "：$it" } ?: ""))
    }

    val data = json.optJSONObject("data")
        ?: return LiveState.Failure("接口返回 200，但响应里没有 data 对象")

    return when (val raw = data.optString("liveStatus")) {
        "ON" -> LiveState.Living()
        "OFF" -> LiveState.Offline
        "" -> LiveState.Failure("响应里没有 liveStatus 字段")
        else -> LiveState.Failure("没见过的 liveStatus：$raw")
    }
}

internal fun parsePresenterUid(json: JSONObject): Long? {
    val data = json.optJSONObject("data") ?: return null
    val uid = data.optJSONObject("profileInfo")?.optLong("uid", 0L)?.takeIf { it > 0L }
        ?: data.optJSONObject("liveData")?.optLong("uid", 0L)?.takeIf { it > 0L }
    return uid
}

internal fun parseRoomTitle(json: JSONObject): String? {
    val live = json.optJSONObject("data")?.optJSONObject("liveData") ?: return null
    return live.optString("roomName").trim().takeIf { it.isNotEmpty() }
        ?: live.optString("nick").trim().takeIf { it.isNotEmpty() }
}

internal fun parseAnchorName(json: JSONObject): String? =
    json.optJSONObject("data")?.optJSONObject("liveData")
        ?.optString("nick")?.trim()?.takeIf { it.isNotEmpty() }

internal fun parseAvatarUrl(json: JSONObject): String? {
    val data = json.optJSONObject("data") ?: return null
    val liveData = data.optJSONObject("liveData")
    val profileInfo = data.optJSONObject("profileInfo")
    return liveData?.optString("avatar180")?.trim()?.takeIf { it.isNotEmpty() }
        ?: profileInfo?.optString("avatar180")?.trim()?.takeIf { it.isNotEmpty() }
        ?: liveData?.optString("avatar")?.trim()?.takeIf { it.isNotEmpty() }
        ?: profileInfo?.optString("avatar")?.trim()?.takeIf { it.isNotEmpty() }
}

// ───────────────────────── 画质档位 ─────────────────────────

internal fun parseQualityOptions(json: JSONObject): List<QualityOption> {
    val rateArray = json.optJSONObject("data")
        ?.optJSONObject("stream")
        ?.optJSONObject("flv")
        ?.optJSONArray("rateArray")
        ?: return emptyList()

    val byCode = LinkedHashMap<Int, String>()
    for (i in 0 until rateArray.length()) {
        val entry = rateArray.optJSONObject(i) ?: continue
        val code = entry.optInt("iBitRate", 0)
        val label = entry.optString("sDisplayName").trim()
        if (code <= 0 || label.isEmpty()) continue
        byCode.putIfAbsent(code, label)
    }
    return byCode.entries.sortedByDescending { it.key }.map { QualityOption(it.key, it.value) }
}

internal fun qualityCodeFor(available: List<QualityOption>, requested: Int?): Int? {
    val want = requested?.takeIf { it > 0 } ?: return null
    if (available.isEmpty()) return want

    available.firstOrNull { it.code == want }?.let { return it.code }
    return available.filter { it.code <= want }.maxByOrNull { it.code }?.code
        ?: available.minByOrNull { it.code }?.code
}

// ───────────────────────── CDN 线路 ─────────────────────────

internal fun pickStreamLine(flv: JSONObject?): JSONObject? {
    val lines = flv?.optJSONArray("multiLine") ?: return null

    var best: JSONObject? = null
    var bestRate = Int.MIN_VALUE
    var bestIndex = Int.MAX_VALUE

    for (i in 0 until lines.length()) {
        val line = lines.optJSONObject(i) ?: continue
        if (line.optString("url").isBlank()) continue

        val rate = line.optInt("webPriorityRate", Int.MIN_VALUE)
        if (rate < 0) continue

        val index = line.optInt("lineIndex", Int.MAX_VALUE)
        if (rate > bestRate || (rate == bestRate && index < bestIndex)) {
            best = line
            bestRate = rate
            bestIndex = index
        }
    }
    return best
}

// ───────────────────────── 反签名（anti-code） ─────────────────────────

internal const val ANTICODE_MIN_TTL_SECONDS = 20 * 60L

internal fun rotl64(value: Long): Long {
    val low = value and 0xFFFFFFFFL
    val high = value and HIGH_BITS_MASK
    return (((low shl 8) or (low shr 24)) and 0xFFFFFFFFL) or high
}

private const val HIGH_BITS_MASK = -4294967296L // 0xFFFFFFFF00000000

internal fun base64DecodeToString(input: String): String? {
    val out = ByteArrayOutputStream(input.length * 3 / 4 + 3)
    var buffer = 0
    var bits = 0
    for (ch in input) {
        if (ch == '=') break
        if (ch == '\n' || ch == '\r') continue
        val value = BASE64_ALPHABET.indexOf(ch)
        if (value < 0) return null
        buffer = (buffer shl 6) or value
        bits += 6
        if (bits >= 8) {
            bits -= 8
            out.write((buffer shr bits) and 0xFF)
        }
    }
    return String(out.toByteArray(), Charsets.UTF_8)
}

private const val BASE64_ALPHABET =
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

internal fun anticodeSecretPrefix(fm: String): String? =
    base64DecodeToString(fm)?.substringBefore('_')?.takeIf { it.isNotEmpty() }

internal fun buildAnticodeQuery(
    originalUrl: String,
    presenterUid: Long,
    nowMillis: Long,
): String? {
    val raw = rawQueryPairs(originalUrl).toMap()

    val wsTimeRaw = raw["wsTime"] ?: return null
    val ctype = raw["ctype"] ?: return null
    val platformId = raw["t"] ?: return null
    val fs = raw["fs"] ?: return null
    val fmRaw = raw["fm"] ?: return null
    val fm = percentDecode(fmRaw)
    val prefix = anticodeSecretPrefix(fm) ?: return null
    val streamName = streamNameOf(originalUrl) ?: return null

    if (platformId == "103") return null

    val wsTime = rewriteExpiryIfShort(wsTimeRaw, nowMillis) ?: return null
    val seqId = presenterUid + nowMillis
    val secretHash = md5Hex("$seqId|$ctype|$platformId")
    val clacUid = rotl64(presenterUid)
    val wsSecret = md5Hex("${prefix}_${clacUid}_${streamName}_${secretHash}_$wsTime")

    return listOf(
        "wsSecret=$wsSecret",
        "wsTime=$wsTime",
        "seqid=$seqId",
        "ctype=$ctype",
        "ver=1",
        "fs=$fs",
        "fm=${URLEncoder.encode(fm, "UTF-8")}",
        "t=$platformId",
        "u=$clacUid",
    ).joinToString("&")
}

internal fun rewriteExpiryIfShort(wsTimeRaw: String, nowMillis: Long): String? {
    val seconds = wsTimeRaw.toLongOrNull(16) ?: return null
    val nowSeconds = nowMillis / 1000
    if (seconds - nowSeconds >= ANTICODE_MIN_TTL_SECONDS) return wsTimeRaw
    return (nowSeconds + 24 * 60 * 60).toString(16)
}

private fun streamNameOf(url: String): String? {
    val path = url.substringBefore('?')
    val file = path.substringAfterLast('/')
    if (file.isEmpty() || '.' !in file) return null
    return file.substringBeforeLast('.')
}

private fun rawQueryPairs(url: String): List<Pair<String, String>> {
    val query = url.substringAfter('?', "")
    if (query.isEmpty()) return emptyList()
    return query.split('&').mapNotNull { part ->
        val i = part.indexOf('=')
        if (i <= 0) null else part.substring(0, i) to part.substring(i + 1)
    }
}

internal fun queryValue(url: String, key: String): String? =
    rawQueryPairs(url).firstOrNull { it.first == key }?.second

private fun percentDecode(input: String): String {
    if ('%' !in input) return input
    val out = ByteArrayOutputStream(input.length)
    var i = 0
    while (i < input.length) {
        val ch = input[i]
        if (ch == '%' && i + 2 < input.length) {
            val value = input.substring(i + 1, i + 3).toIntOrNull(16)
            if (value != null) {
                out.write(value)
                i += 3
                continue
            }
        }
        out.write(ch.toString().toByteArray(Charsets.UTF_8))
        i++
    }
    return String(out.toByteArray(), Charsets.UTF_8)
}

private fun md5Hex(text: String): String {
    val digest = MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8))
    val sb = StringBuilder(digest.size * 2)
    for (byte in digest) {
        val value = byte.toInt() and 0xFF
        sb.append(HEX_DIGITS[value ushr 4]).append(HEX_DIGITS[value and 0x0F])
    }
    return sb.toString()
}

private const val HEX_DIGITS = "0123456789abcdef"

// ───────────────────────── 有效期 ─────────────────────────

private const val MAX_PLAUSIBLE_EPOCH_SECONDS = 4_102_444_800L

internal fun parseExpiry(wsTime: String?): Long {
    val raw = wsTime?.trim().orEmpty()
    if (raw.isEmpty()) return 0L

    val seconds = raw.toLongOrNull(16) ?: return 0L
    if (seconds <= 0L || seconds > MAX_PLAUSIBLE_EPOCH_SECONDS) return 0L
    return seconds * 1000L
}
