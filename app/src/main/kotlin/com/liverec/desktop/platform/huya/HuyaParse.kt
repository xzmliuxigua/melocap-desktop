package com.liverec.desktop.platform.huya

import com.liverec.desktop.platform.CredentialCheck
import com.liverec.desktop.platform.LiveState
import com.liverec.desktop.platform.QualityOption
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest

// ───────────────────────── 接口地址 ─────────────────────────

internal const val HUYA_WEB_BASE = "https://www.huya.com/"
internal const val HUYA_PROFILE_ROOM_URL =
    "https://mp.huya.com/cache.php?m=Live&do=profileRoom&roomid="
internal const val HUYA_CHECK_LOGIN_URL =
    "https://www.huya.com/udb_web/checkLogin.php"

internal const val HUYA_QUALITY_ORIGIN = 0
internal const val HUYA_RATIO_2K_HDR = 14100
internal const val HUYA_RATIO_2K = 14000
internal const val HUYA_RATIO_HDR_10M = 4200

private const val HUYA_IMGPLUS_SUFFIX = "-imgplus"
private const val HUYA_HDR_COMPATIBLE_MASK = 0x6000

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

private val PROFILE_ROOM_REGEX = Regex(""""profileRoom"\s*:\s*"?([1-9]\d{2,})"?""")

// ───────────────────────── 网页 hyPlayerConfig / TT_ROOM_DATA 回退解析 ─────────────────────────

internal data class HuyaWebPageSnapshot(
    val liveState: LiveState,
    val presenterUid: Long?,
    val profileRoom: String?,
    val roomTitle: String?,
    val anchorName: String?,
    val avatarUrl: String?,
    val tiers: List<HuyaQualityTier>,
    val candidates: List<HuyaStreamCandidate>,
)

private val TT_ROOM_DATA_MARKER = Regex("""\bTT_ROOM_DATA\s*=\s*""")
private val HY_PLAYER_CONFIG_MARKER = Regex("""\bhyPlayerConfig\s*=\s*""")
private val STREAM_PROP_REGEX = Regex("""(?:^|[,{\s])(?:"stream"|'stream'|stream)\s*:\s*""")

/**
 * 从 `www.huya.com/<roomId>` HTML 提取新版内联 JSON（`stream: {"data":[...]}`）或旧版 Base64 `stream: "..."`
 * 与 `TT_ROOM_DATA`，作为 `mp.huya.com` 限流/异常时的完整回退数据源。
 */
internal fun parseHuyaWebPageSnapshot(html: String): HuyaWebPageSnapshot? {
    if (html.isBlank()) return null

    val ttRoomJson = extractAssignedJsonObject(html, TT_ROOM_DATA_MARKER)
    val streamJson = extractHyPlayerStreamJson(html)
    val profileRoom = parseProfileRoomFromPage(html)

    if (ttRoomJson == null && streamJson == null) return null

    val firstData = streamJson?.optJSONArray("data")?.optJSONObject(0)
    val gameLiveInfo = firstData?.optJSONObject("gameLiveInfo")

    val uid = parsePositiveLong(gameLiveInfo?.opt("uid"))
        ?: parsePositiveLong(ttRoomJson?.opt("id"))
        ?: parsePositiveLong(ttRoomJson?.opt("liveChannel"))
        ?: parsePositiveLong(ttRoomJson?.opt("channel"))

    val nick = gameLiveInfo?.optString("nick")?.trim()?.takeIf { it.isNotEmpty() }
    val title = gameLiveInfo?.optString("introduction")?.trim()?.takeIf { it.isNotEmpty() }
        ?: gameLiveInfo?.optString("roomName")?.trim()?.takeIf { it.isNotEmpty() }
        ?: nick
    val avatar = gameLiveInfo?.optString("avatar180")?.trim()?.takeIf { it.isNotEmpty() }
        ?: gameLiveInfo?.optString("avatar")?.trim()?.takeIf { it.isNotEmpty() }

    val candidates = parseWebStreamCandidates(firstData)
    val nominalBitRate = gameLiveInfo?.optInt("bitRate", 0) ?: 0
    val tiers = parseWebQualityTiers(streamJson, nominalBitRate)

    val liveState = when {
        ttRoomJson != null -> {
            val state = ttRoomJson.optString("state").trim().uppercase()
            val isReplay = ttRoomJson.optBoolean("isReplay", false) || state == "REPLAY"
            val isOn = ttRoomJson.optBoolean("isOn", false) || state == "ON"
            val isOff = ttRoomJson.optBoolean("isOff", false) || state == "OFF"
            when {
                isReplay -> LiveState.Offline
                isOn -> LiveState.Living()
                isOff -> LiveState.Offline
                candidates.isNotEmpty() -> LiveState.Living()
                else -> LiveState.Offline
            }
        }
        candidates.isNotEmpty() -> LiveState.Living()
        else -> LiveState.Offline
    }

    return HuyaWebPageSnapshot(
        liveState = liveState,
        presenterUid = uid,
        profileRoom = profileRoom,
        roomTitle = title,
        anchorName = nick,
        avatarUrl = avatar,
        tiers = tiers,
        candidates = candidates,
    )
}

private fun extractAssignedJsonObject(html: String, marker: Regex): JSONObject? {
    val m = marker.find(html) ?: return null
    val slice = extractBalancedJsonObject(html, m.range.last + 1) ?: return null
    return try {
        JSONObject(slice)
    } catch (_: Exception) {
        null
    }
}

private fun extractHyPlayerStreamJson(html: String): JSONObject? {
    for (cfgMatch in HY_PLAYER_CONFIG_MARKER.findAll(html)) {
        val cfgStart = cfgMatch.range.last + 1
        val searchEnd = minOf(html.length, cfgStart + 200_000)
        val region = html.substring(cfgStart, searchEnd)
        val streamMatch = STREAM_PROP_REGEX.find(region) ?: continue
        var pos = cfgStart + streamMatch.range.last + 1
        while (pos < html.length && html[pos].isWhitespace()) pos++
        if (pos >= html.length) continue

        val rawJsonText = when (html[pos]) {
            '{' -> extractBalancedJsonObject(html, pos)
            '"', '\'' -> {
                val quote = html[pos]
                val end = findClosingJsString(html, pos, quote)
                if (end > pos + 1) {
                    val encoded = html.substring(pos + 1, end).trim()
                    if (encoded.isNotEmpty() && !encoded.equals("null", ignoreCase = true)) {
                        base64DecodeToString(encoded)
                    } else {
                        null
                    }
                } else {
                    null
                }
            }
            else -> null
        } ?: continue

        val parsed = try {
            JSONObject(rawJsonText)
        } catch (_: Exception) {
            null
        }
        if (parsed != null) return parsed
    }
    return null
}

internal fun extractBalancedJsonObject(text: String, startIndex: Int): String? {
    var i = startIndex
    while (i < text.length && text[i].isWhitespace()) i++
    if (i >= text.length || text[i] != '{') return null
    val start = i
    var depth = 0
    var inString = false
    var escaped = false
    while (i < text.length) {
        val ch = text[i]
        if (inString) {
            if (escaped) {
                escaped = false
            } else if (ch == '\\') {
                escaped = true
            } else if (ch == '"') {
                inString = false
            }
        } else {
            when (ch) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return text.substring(start, i + 1)
                }
            }
        }
        i++
    }
    return null
}

private fun findClosingJsString(text: String, openQuoteIndex: Int, quote: Char): Int {
    var i = openQuoteIndex + 1
    var escaped = false
    while (i < text.length) {
        val ch = text[i]
        if (escaped) {
            escaped = false
        } else if (ch == '\\') {
            escaped = true
        } else if (ch == quote) {
            return i
        }
        i++
    }
    return -1
}

private fun parsePositiveLong(raw: Any?): Long? = when (raw) {
    is Number -> raw.toLong().takeIf { it > 0L }
    is String -> raw.trim().toLongOrNull()?.takeIf { it > 0L }
    else -> null
}

private fun parseWebStreamCandidates(firstData: JSONObject?): List<HuyaStreamCandidate> {
    val list = firstData?.optJSONArray("gameStreamInfoList") ?: return emptyList()
    val collected = mutableListOf<HuyaStreamCandidate>()
    for (i in 0 until list.length()) {
        val item = list.optJSONObject(i) ?: continue
        val flvUrl = item.optString("sFlvUrl").trim()
        val streamName = item.optString("sStreamName").trim()
        val webRate = item.optInt("iWebPriorityRate", 0)
        val pcRate = item.optInt("iPCPriorityRate", 0)
        val effectiveRate = when {
            webRate >= 0 -> webRate
            pcRate > 0 -> pcRate
            else -> -1
        }
        if (flvUrl.isBlank() || streamName.isBlank() || effectiveRate < 0) continue
        collected += HuyaStreamCandidate(
            cdnType = item.optString("sCdnType").trim(),
            streamName = streamName,
            flvUrl = normalizeHuyaUrlPrefix(flvUrl),
            flvUrlSuffix = item.optString("sFlvUrlSuffix").trim().ifBlank { "flv" },
            flvAntiCode = item.optString("sFlvAntiCode"),
            hlsUrl = normalizeHuyaUrlPrefix(item.optString("sHlsUrl")),
            webPriorityRate = effectiveRate,
            lineIndex = item.optInt("iLineIndex", Int.MAX_VALUE),
            isHevcSupport = item.optInt("iIsHEVCSupport", 0) != 0,
            rawUrl = null,
            fromWup = false,
        )
    }
    return deduplicateStreamCandidates(collected)
}

private fun parseWebQualityTiers(streamJson: JSONObject?, nominalBitRate: Int): List<HuyaQualityTier> {
    val arr = streamJson?.optJSONArray("vMultiStreamInfo") ?: return emptyList()
    val byCode = LinkedHashMap<Int, HuyaQualityTier>()
    for (i in 0 until arr.length()) {
        val entry = arr.optJSONObject(i) ?: continue
        val code = if (entry.has("iBitRate")) entry.optInt("iBitRate", -1) else -1
        val label = entry.optString("sDisplayName").trim()
        if (code < 0 || label.isEmpty()) continue
        val nominal = when {
            code > 0 -> code
            nominalBitRate > 0 -> nominalBitRate
            else -> inferBitRateFromLabel(label)
        }
        byCode.putIfAbsent(
            code,
            HuyaQualityTier(
                bitRate = code,
                label = label,
                nominalBitRate = nominal,
                codecType = entry.optInt("iCodecType", 0),
                compatibleFlag = entry.optInt("iCompatibleFlag", 0),
            ),
        )
    }
    return byCode.values.sortedWith(
        compareByDescending<HuyaQualityTier> { if (it.bitRate == 0) Int.MAX_VALUE else it.bitRate },
    )
}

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

    return when (val raw = data.optString("liveStatus").trim().uppercase()) {
        "ON" -> LiveState.Living()
        "OFF", "REPLAY" -> LiveState.Offline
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

// ───────────────────────── 登录态校验 ─────────────────────────

internal fun parseHuyaCheckLoginResponse(json: JSONObject): CredentialCheck {
    if (!json.has("isLogined")) {
        return CredentialCheck.Failed("虎牙登录校验响应缺少 isLogined 字段")
    }
    val rawFlag = json.opt("isLogined")
    val loggedIn = when (rawFlag) {
        is Boolean -> rawFlag
        is Number -> rawFlag.toInt() != 0
        is String -> rawFlag.equals("true", ignoreCase = true) || rawFlag == "1"
        else -> false
    }
    if (!loggedIn) return CredentialCheck.NotLoggedIn

    val uid = json.optLong("uid", 0L).takeIf { it > 0L }
    val nick = json.optString("userNick").trim().takeIf { it.isNotEmpty() }
    val userName = json.optString("userName").trim().takeIf { it.isNotEmpty() }
    val who = nick ?: userName ?: uid?.toString()
    val note = uid?.takeIf { who != it.toString() }?.let { "UID $it" }
    return CredentialCheck.Valid(who = who, note = note)
}

// ───────────────────────── 画质档位 ─────────────────────────

internal data class HuyaQualityTier(
    val bitRate: Int,
    val label: String,
    val nominalBitRate: Int = 0,
    val codecType: Int = 0,
    val compatibleFlag: Int = 0,
) {
    val isOriginMainStream: Boolean get() = bitRate == HUYA_QUALITY_ORIGIN

    fun effectiveBitRate(): Int = when {
        bitRate > 0 -> bitRate
        nominalBitRate > 0 -> nominalBitRate
        else -> inferBitRateFromLabel(label)
    }

    val requiresHevc: Boolean
        get() = requiresHuyaHevcCodec(bitRate.takeIf { it > 0 }, label, compatibleFlag)
}

internal data class HuyaQualitySelection(
    val ratio: Int?,
    val label: String?,
    val isOriginMainStream: Boolean,
    val requiresHevc: Boolean,
)

private val MEGABIT_LABEL_REGEX = Regex("""(\d{1,3})\s*[Mm]""")

private fun inferBitRateFromLabel(label: String): Int {
    val match = MEGABIT_LABEL_REGEX.find(label) ?: return 0
    val mbps = match.groupValues[1].toIntOrNull() ?: return 0
    return if (mbps in 1..100) mbps * 1000 else 0
}

internal fun requiresHuyaHevcCodec(
    ratio: Int?,
    label: String? = null,
    compatibleFlag: Int = 0,
): Boolean {
    if (ratio == HUYA_RATIO_2K_HDR || ratio == HUYA_RATIO_HDR_10M) return true
    if (label != null && label.contains("HDR", ignoreCase = true)) return true
    if ((compatibleFlag and HUYA_HDR_COMPATIBLE_MASK) != 0) return true
    return false
}

internal fun parseWupQualityTiers(
    bitRates: List<HuyaWupBitRateInfo>,
    settingBitRate: Int = 0,
): List<HuyaQualityTier> {
    if (bitRates.isEmpty()) return emptyList()
    val byCode = LinkedHashMap<Int, HuyaQualityTier>()
    for (entry in bitRates) {
        val code = entry.bitRate
        val label = entry.displayName.trim()
        if (code < 0 || label.isEmpty()) continue
        val nominal = when {
            entry.nominalBitRate > 0 -> entry.nominalBitRate
            code == HUYA_QUALITY_ORIGIN && settingBitRate > 0 -> settingBitRate
            else -> inferBitRateFromLabel(label)
        }
        byCode.putIfAbsent(
            code,
            HuyaQualityTier(
                bitRate = code,
                label = label,
                nominalBitRate = nominal,
                codecType = entry.codecType,
                compatibleFlag = entry.compatibleFlag,
            ),
        )
    }
    return byCode.values.sortedWith(
        compareByDescending<HuyaQualityTier> { if (it.bitRate == 0) Int.MAX_VALUE else it.bitRate },
    )
}

internal fun parseMpQualityTiers(json: JSONObject): List<HuyaQualityTier> {
    val data = json.optJSONObject("data") ?: return emptyList()
    val rateArray = data.optJSONObject("stream")
        ?.optJSONObject("flv")
        ?.optJSONArray("rateArray")
        ?: return emptyList()
    val nominalFromLive = data.optJSONObject("liveData")?.optInt("bitRate", 0) ?: 0

    val byCode = LinkedHashMap<Int, HuyaQualityTier>()
    for (i in 0 until rateArray.length()) {
        val entry = rateArray.optJSONObject(i) ?: continue
        val code = if (entry.has("iBitRate")) entry.optInt("iBitRate", -1) else -1
        val label = entry.optString("sDisplayName").trim()
        if (code < 0 || label.isEmpty()) continue
        val nominal = when {
            code > 0 -> code
            nominalFromLive > 0 -> nominalFromLive
            else -> inferBitRateFromLabel(label)
        }
        byCode.putIfAbsent(
            code,
            HuyaQualityTier(
                bitRate = code,
                label = label,
                nominalBitRate = nominal,
                codecType = entry.optInt("iCodecType", 0),
                compatibleFlag = entry.optInt("iCompatibleFlag", 0),
            ),
        )
    }
    return byCode.values.sortedWith(
        compareByDescending<HuyaQualityTier> { if (it.bitRate == 0) Int.MAX_VALUE else it.bitRate },
    )
}

/**
 * 解析 `mp.huya.com` 的清晰度列表；完整保留 `iBitRate == 0` 原画主干档并置顶。
 */
internal fun parseQualityOptions(json: JSONObject): List<QualityOption> =
    parseMpQualityTiers(json).map { QualityOption(it.bitRate, it.label) }

internal fun qualityCodeFor(available: List<QualityOption>, requested: Int?): Int? {
    if (requested == null || requested <= 0) return null
    if (available.isEmpty()) return requested

    available.firstOrNull { it.code == requested }?.let { return it.code }
    val positive = available.filter { it.code > 0 }
    return positive.filter { it.code <= requested }.maxByOrNull { it.code }?.code
        ?: positive.minByOrNull { it.code }?.code
}

internal fun selectHuyaQuality(
    available: List<HuyaQualityTier>,
    requested: Int?,
    fallbackLabelOf: (Int) -> String? = ::huyaDefaultQualityLabel,
): HuyaQualitySelection {
    // 1. 自动（null）或显式选「原画」(0)：命中 iBitRate=0 主干原画流，不附 ratio
    if (requested == null || requested <= HUYA_QUALITY_ORIGIN) {
        val origin = available.firstOrNull { it.isOriginMainStream }
        val label = origin?.label ?: available.firstOrNull()?.label ?: fallbackLabelOf(HUYA_QUALITY_ORIGIN)
        return HuyaQualitySelection(
            ratio = null,
            label = label,
            isOriginMainStream = true,
            requiresHevc = origin?.requiresHevc == true,
        )
    }

    // 2. 无档位表时直接透传用户指定的 ratio，同时按规则判断 HDR 档是否需要 HEVC
    if (available.isEmpty()) {
        val label = fallbackLabelOf(requested)
        return HuyaQualitySelection(
            ratio = requested,
            label = label,
            isOriginMainStream = false,
            requiresHevc = requiresHuyaHevcCodec(requested, label),
        )
    }

    // 3. 精确匹配 iBitRate == requested
    available.firstOrNull { it.bitRate == requested }?.let { tier ->
        return HuyaQualitySelection(
            ratio = tier.bitRate.takeIf { it > 0 },
            label = tier.label,
            isOriginMainStream = tier.isOriginMainStream,
            requiresHevc = tier.requiresHevc,
        )
    }

    // 4. 若 iBitRate=0 原画主干流的标称码率正好等于用户指定档位（如 333003 的 蓝光20M(iBitRate=0, nominal=20000)），
    //    直接命中主干原画流而非错降到蓝光8M
    available.firstOrNull { it.isOriginMainStream && it.effectiveBitRate() == requested }?.let { origin ->
        return HuyaQualitySelection(
            ratio = null,
            label = origin.label,
            isOriginMainStream = true,
            requiresHevc = origin.requiresHevc,
        )
    }

    // 5. 在不高于请求上限的可用档位中挑最高有效码率；若全部高于上限则挑最低可用档
    val withinCap = available.filter { tier ->
        val eff = tier.effectiveBitRate()
        eff in 1..requested
    }
    val chosen = withinCap.maxWithOrNull(
        compareBy<HuyaQualityTier>({ it.effectiveBitRate() }, { if (it.isOriginMainStream) 1 else 0 }),
    ) ?: available.filter { it.bitRate > 0 }.minByOrNull { it.bitRate }
        ?: available.first()

    val ratio = chosen.bitRate.takeIf { it > 0 }
    return HuyaQualitySelection(
        ratio = ratio,
        label = chosen.label,
        isOriginMainStream = chosen.isOriginMainStream,
        requiresHevc = chosen.requiresHevc || requiresHuyaHevcCodec(ratio, chosen.label, chosen.compatibleFlag),
    )
}

internal fun huyaDefaultQualityLabel(code: Int): String? = when (code) {
    HUYA_QUALITY_ORIGIN -> "原画"
    20000 -> "蓝光20M"
    HUYA_RATIO_2K_HDR -> "2K HDR"
    HUYA_RATIO_2K -> "2K"
    10000 -> "蓝光10M"
    8000 -> "蓝光8M"
    HUYA_RATIO_HDR_10M -> "HDR(10M)"
    4000 -> "蓝光4M"
    2000 -> "超清"
    500 -> "流畅"
    else -> null
}

// ───────────────────────── CDN 线路与安全去 -imgplus 策略 ─────────────────────────

internal data class HuyaStreamCandidate(
    val cdnType: String,
    val streamName: String,
    val flvUrl: String,
    val flvUrlSuffix: String = "flv",
    val flvAntiCode: String = "",
    val hlsUrl: String = "",
    val webPriorityRate: Int = 0,
    val lineIndex: Int = Int.MAX_VALUE,
    val isHevcSupport: Boolean = false,
    val rawUrl: String? = null,
    val fromWup: Boolean = false,
) {
    fun baseFlvPath(effectiveStreamName: String = streamName): String {
        val cleanStream = effectiveStreamName.trim()
        if (rawUrl != null && cleanStream == streamName) {
            val base = rawUrl.substringBefore('?')
            if (base.isNotBlank()) return base
        }
        val normalizedHostPath = normalizeHuyaUrlPrefix(flvUrl).trimEnd('/')
        val suffix = flvUrlSuffix.ifBlank { "flv" }
        return "$normalizedHostPath/$cleanStream.$suffix"
    }

    fun fallbackRawUrl(): String {
        if (!rawUrl.isNullOrBlank()) return rawUrl
        val path = baseFlvPath(streamName)
        return if (flvAntiCode.isBlank()) path else "$path?$flvAntiCode"
    }
}

internal data class HuyaLineChoice(
    val candidate: HuyaStreamCandidate,
    val effectiveStreamName: String,
    val imgplusStripped: Boolean,
)

private fun normalizeHuyaUrlPrefix(raw: String): String {
    val trimmed = raw.trim()
    return if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
}

internal fun extractUrlHost(url: String): String? {
    val normalized = normalizeHuyaUrlPrefix(url)
        .substringBefore('?')
        .substringBefore('#')
        .trim()
    if (normalized.isBlank()) return null
    val withScheme = if ("://" in normalized) normalized else "http://$normalized"
    return runCatching { URI(withScheme).host }.getOrNull()?.takeIf { it.isNotBlank() }
}

internal fun stripImgplusSuffix(streamName: String): String {
    if (!streamName.endsWith(HUYA_IMGPLUS_SUFFIX)) return streamName
    val stripped = streamName.removeSuffix(HUYA_IMGPLUS_SUFFIX)
    return if (stripped.isNotBlank()) stripped else streamName
}

/**
 * 判定是否为「非赛事专网的常规 HS 线路」。
 *
 * 实盘结论（#342）：
 * - 常规房 `HS`（`hs.flv.huya.com`）剥离 `-imgplus` 可满速直拉 20M/30M 主播真原画；
 * - `TX`/`AL` 剥离 `-imgplus` 会限速欠载；
 * - 赛事专网 `hs-game`/`al-game` 及 `HS24` 剥离 `-imgplus` 同样限速。
 */
internal fun isRegularNonEsportsHsLine(candidate: HuyaStreamCandidate): Boolean {
    if (!candidate.cdnType.equals("HS", ignoreCase = true)) return false
    if (candidate.webPriorityRate < 0) return false
    if (candidate.streamName.isBlank()) return false
    val host = extractUrlHost(candidate.flvUrl)?.lowercase() ?: return false
    if ("-game" in host) return false
    return host == "hs.flv.huya.com" || (host.startsWith("hs.") && host.endsWith(".huya.com"))
}

internal fun isLocallyResignableAntiCode(antiCode: String): Boolean {
    if (antiCode.isBlank()) return false
    val raw = rawQueryPairsFromQuery(antiCode).toMap()
    val ctype = raw["ctype"] ?: return false
    val platformId = raw["t"] ?: defaultPlatformIdForCtype(ctype) ?: return false
    if (platformId == "103") return false
    if (raw["wsTime"].isNullOrBlank() || raw["fs"].isNullOrBlank()) return false
    val fmRaw = raw["fm"] ?: return false
    val fm = percentDecode(fmRaw)
    val fmDecoded = base64DecodeToString(fm) ?: return false
    return fmDecoded.isNotEmpty()
}

internal fun isLocallyResignableUrl(url: String): Boolean =
    isLocallyResignableAntiCode(url.substringAfter('?', ""))

internal fun wupStreamsToCandidates(streams: List<HuyaWupStreamInfo>): List<HuyaStreamCandidate> =
    streams.mapNotNull { s ->
        val effectiveRate = when {
            s.webPriorityRate >= 0 -> s.webPriorityRate
            s.pcPriorityRate > 0 -> s.pcPriorityRate
            else -> -1
        }
        if (s.flvUrl.isBlank() || s.streamName.isBlank() || effectiveRate < 0) return@mapNotNull null
        HuyaStreamCandidate(
            cdnType = s.cdnType.trim(),
            streamName = s.streamName.trim(),
            flvUrl = normalizeHuyaUrlPrefix(s.flvUrl),
            flvUrlSuffix = s.flvUrlSuffix.ifBlank { "flv" },
            flvAntiCode = s.flvAntiCode,
            hlsUrl = normalizeHuyaUrlPrefix(s.hlsUrl),
            webPriorityRate = effectiveRate,
            lineIndex = s.lineIndex,
            isHevcSupport = s.isHevcSupport,
            rawUrl = null,
            fromWup = true,
        )
    }

internal fun parseMpStreamCandidates(json: JSONObject): List<HuyaStreamCandidate> {
    val streamObj = json.optJSONObject("data")?.optJSONObject("stream") ?: return emptyList()
    val collected = mutableListOf<HuyaStreamCandidate>()

    val baseList = streamObj.optJSONArray("baseSteamInfoList")
    if (baseList != null) {
        for (i in 0 until baseList.length()) {
            val item = baseList.optJSONObject(i) ?: continue
            val flvUrl = item.optString("sFlvUrl").trim()
            val streamName = item.optString("sStreamName").trim()
            val rate = item.optInt("iWebPriorityRate", 0)
            if (flvUrl.isBlank() || streamName.isBlank() || rate < 0) continue
            collected += HuyaStreamCandidate(
                cdnType = item.optString("sCdnType").trim(),
                streamName = streamName,
                flvUrl = normalizeHuyaUrlPrefix(flvUrl),
                flvUrlSuffix = item.optString("sFlvUrlSuffix").trim().ifBlank { "flv" },
                flvAntiCode = item.optString("sFlvAntiCode"),
                hlsUrl = normalizeHuyaUrlPrefix(item.optString("sHlsUrl")),
                webPriorityRate = rate,
                lineIndex = item.optInt("iLineIndex", Int.MAX_VALUE),
                isHevcSupport = item.optInt("iIsHEVCSupport", 0) != 0,
                rawUrl = null,
                fromWup = false,
            )
        }
    }

    val multiLine = streamObj.optJSONObject("flv")?.optJSONArray("multiLine")
    if (multiLine != null) {
        for (i in 0 until multiLine.length()) {
            val line = multiLine.optJSONObject(i) ?: continue
            val rawUrl = line.optString("url").trim()
            if (rawUrl.isBlank()) continue
            val rate = line.optInt("webPriorityRate", 0)
            if (rate < 0) continue
            val withoutQuery = rawUrl.substringBefore('?')
            val antiCode = rawUrl.substringAfter('?', "")
            val lastSlash = withoutQuery.lastIndexOf('/')
            val flvUrl = if (lastSlash > 0) withoutQuery.substring(0, lastSlash) else withoutQuery
            val fileName = if (lastSlash >= 0) withoutQuery.substring(lastSlash + 1) else ""
            val streamName = if ('.' in fileName) fileName.substringBeforeLast('.') else fileName
            val suffix = if ('.' in fileName) fileName.substringAfterLast('.') else "flv"
            collected += HuyaStreamCandidate(
                cdnType = line.optString("cdnType").trim(),
                streamName = streamName,
                flvUrl = normalizeHuyaUrlPrefix(flvUrl),
                flvUrlSuffix = suffix.ifBlank { "flv" },
                flvAntiCode = antiCode,
                hlsUrl = "",
                webPriorityRate = rate,
                lineIndex = line.optInt("lineIndex", Int.MAX_VALUE),
                isHevcSupport = false,
                rawUrl = rawUrl,
                fromWup = false,
            )
        }
    }

    return deduplicateStreamCandidates(collected)
}

internal fun mergeStreamCandidates(
    wupCandidates: List<HuyaStreamCandidate>,
    mpCandidates: List<HuyaStreamCandidate>,
): List<HuyaStreamCandidate> = deduplicateStreamCandidates(wupCandidates + mpCandidates)

private fun deduplicateStreamCandidates(candidates: List<HuyaStreamCandidate>): List<HuyaStreamCandidate> {
    val byKey = LinkedHashMap<String, HuyaStreamCandidate>()
    for (candidate in candidates) {
        if (candidate.webPriorityRate < 0 || candidate.flvUrl.isBlank()) continue
        val key = "${candidate.cdnType.uppercase()}|${candidate.flvUrl.trimEnd('/').lowercase()}|${candidate.streamName}"
        val existing = byKey[key]
        if (existing == null) {
            byKey[key] = candidate
        } else {
            // 优先保留 WUP 节点，其次保留可本地重签或更高优先级的节点；
            // 同时在 WUP 节点缺少 antiCode 时补齐合并源中的 antiCode，方便离线备用线本地重签。
            val replace = when {
                candidate.fromWup && !existing.fromWup -> true
                !candidate.fromWup && existing.fromWup -> false
                isLocallyResignableAntiCode(candidate.flvAntiCode) &&
                    !isLocallyResignableAntiCode(existing.flvAntiCode) -> true
                candidate.webPriorityRate > existing.webPriorityRate -> true
                else -> false
            }
            val winner = if (replace) candidate else existing
            val other = if (replace) existing else candidate
            val shouldInheritAntiCode =
                (winner.flvAntiCode.isBlank() && other.flvAntiCode.isNotBlank()) ||
                    (!isLocallyResignableAntiCode(winner.flvAntiCode) &&
                        isLocallyResignableAntiCode(other.flvAntiCode))
            byKey[key] = if (shouldInheritAntiCode) {
                winner.copy(
                    flvAntiCode = other.flvAntiCode,
                    rawUrl = winner.rawUrl ?: other.rawUrl,
                )
            } else {
                winner
            }
        }
    }
    return byKey.values.toList()
}

private fun cdnPreferenceOrder(cdnType: String): Int = when (cdnType.uppercase()) {
    "AL" -> 4
    "TX" -> 3
    "HS" -> 2
    "HW" -> 1
    else -> 0
}

private fun candidateHostKey(candidate: HuyaStreamCandidate): String? =
    extractUrlHost(candidate.flvUrl)?.lowercase()

private fun compareRegularCandidates(
    preferLocallyResignable: Boolean,
    penalizedHosts: Map<String, Long> = emptyMap(),
): Comparator<HuyaStreamCandidate> = Comparator { a, b ->
    if (penalizedHosts.isNotEmpty()) {
        val aPenalty = candidateHostKey(a)?.let(penalizedHosts::get)
        val bPenalty = candidateHostKey(b)?.let(penalizedHosts::get)
        val aPenalized = aPenalty != null
        val bPenalized = bPenalty != null
        if (aPenalized != bPenalized) {
            return@Comparator if (aPenalized) 1 else -1
        }
        // 当全部节点均处于冷却期时，优先轮转最早失败的节点，避免死磕刚失败的节点
        if (aPenalty != null && bPenalty != null && aPenalty != bPenalty) {
            return@Comparator aPenalty.compareTo(bPenalty)
        }
    }
    if (preferLocallyResignable) {
        val aResign = if (isLocallyResignableAntiCode(a.flvAntiCode)) 1 else 0
        val bResign = if (isLocallyResignableAntiCode(b.flvAntiCode)) 1 else 0
        if (aResign != bResign) return@Comparator bResign.compareTo(aResign)
    }
    if (a.webPriorityRate != b.webPriorityRate) {
        return@Comparator b.webPriorityRate.compareTo(a.webPriorityRate)
    }
    val aCdn = cdnPreferenceOrder(a.cdnType)
    val bCdn = cdnPreferenceOrder(b.cdnType)
    if (aCdn != bCdn) return@Comparator bCdn.compareTo(aCdn)
    a.lineIndex.compareTo(b.lineIndex)
}

/**
 * 依据实盘发现选定最优线路与是否剥离 `-imgplus`：
 * - 仅当选中原画主干流（`selection.isOriginMainStream && selection.ratio == null && !selection.requiresHevc`）
 *   且存在未处于故障冷却期的常规非赛事 `HS` 线路时，优先该 `HS` 线路并剥离末尾 `-imgplus`；
 * - 其余情况（无常规 `HS`、`HS` 处于故障冷却期、赛事 `al-game`/`hs-game`、或显式选压码率/HDR 档）
 *   保留原流名并按健康度与高优先级选线。
 */
internal fun selectHuyaStreamLine(
    candidates: List<HuyaStreamCandidate>,
    selection: HuyaQualitySelection,
    preferLocallyResignable: Boolean = false,
    penalizedHosts: Map<String, Long> = emptyMap(),
): HuyaLineChoice? {
    val usable = candidates.filter { it.webPriorityRate >= 0 && it.flvUrl.isNotBlank() }
    if (usable.isEmpty()) return null

    val allowOriginStrip = selection.isOriginMainStream &&
        selection.ratio == null &&
        !selection.requiresHevc

    if (allowOriginStrip) {
        val regularHsPool = usable.filter { line ->
            isRegularNonEsportsHsLine(line) &&
                stripImgplusSuffix(line.streamName) != line.streamName &&
                (!preferLocallyResignable || isLocallyResignableAntiCode(line.flvAntiCode)) &&
                (candidateHostKey(line)?.let(penalizedHosts::containsKey) != true)
        }
        val chosenHs = regularHsPool
            .sortedWith(compareRegularCandidates(preferLocallyResignable, penalizedHosts))
            .firstOrNull()
        if (chosenHs != null) {
            val stripped = stripImgplusSuffix(chosenHs.streamName)
            return HuyaLineChoice(
                candidate = chosenHs,
                effectiveStreamName = stripped,
                imgplusStripped = true,
            )
        }
    }

    val best = usable.sortedWith(compareRegularCandidates(preferLocallyResignable, penalizedHosts)).first()
    return HuyaLineChoice(
        candidate = best,
        effectiveStreamName = best.streamName,
        imgplusStripped = false,
    )
}

/**
 * 按「健康度 > 可本地重签 > 优先级 > CDN 偏好」选出与主线不同主机的备用 CDN 候选列表（按 host 去重），
 * 供录制器在主线遇 HTTP 403 / 0 秒秒断时同轮零退避切换。
 */
internal fun orderHuyaFallbackCandidates(
    primary: HuyaStreamCandidate,
    allCandidates: List<HuyaStreamCandidate>,
    preferLocallyResignable: Boolean = false,
    penalizedHosts: Map<String, Long> = emptyMap(),
    maxCount: Int = 3,
): List<HuyaStreamCandidate> {
    if (maxCount <= 0) return emptyList()
    val primaryHost = candidateHostKey(primary)
    val seenHosts = HashSet<String>()
    if (primaryHost != null) seenHosts.add(primaryHost)

    val sorted = allCandidates
        .asSequence()
        .filter { it.webPriorityRate >= 0 && it.flvUrl.isNotBlank() && it !== primary }
        .sortedWith(compareRegularCandidates(preferLocallyResignable, penalizedHosts))
        .toList()

    val out = ArrayList<HuyaStreamCandidate>(minOf(maxCount, sorted.size))
    for (candidate in sorted) {
        val host = candidateHostKey(candidate)
        if (host != null && !seenHosts.add(host)) continue
        out += candidate
        if (out.size >= maxCount) break
    }
    return out
}

/**
 * 从 `mp.huya.com` 的 `flv.multiLine` 中挑一条最优线路。
 * 优先选择可本地重签（非 `t=103`）线路，避免掉入 4–8 秒即断的不可重签线路。
 */
internal fun pickStreamLine(flv: JSONObject?): JSONObject? {
    val lines = flv?.optJSONArray("multiLine") ?: return null

    var best: JSONObject? = null
    var bestResignable = false
    var bestRate = Int.MIN_VALUE
    var bestIndex = Int.MAX_VALUE

    for (i in 0 until lines.length()) {
        val line = lines.optJSONObject(i) ?: continue
        val url = line.optString("url")
        if (url.isBlank()) continue

        val rate = line.optInt("webPriorityRate", Int.MIN_VALUE)
        if (rate < 0) continue

        val resignable = isLocallyResignableUrl(url)
        val index = line.optInt("lineIndex", Int.MAX_VALUE)
        val better = best == null ||
            (resignable && !bestResignable) ||
            (resignable == bestResignable && (rate > bestRate || (rate == bestRate && index < bestIndex)))
        if (better) {
            best = line
            bestResignable = resignable
            bestRate = rate
            bestIndex = index
        }
    }
    return best
}

// ───────────────────────── URL 查询串拼接 ─────────────────────────

internal fun appendStreamQueryParams(
    url: String,
    ratio: Int?,
    codec: String?,
): String {
    val extra = mutableListOf<String>()
    if (ratio != null && ratio > 0 && queryValue(url, "ratio") == null) {
        extra += "ratio=$ratio"
    }
    if (!codec.isNullOrBlank() && queryValue(url, "codec") == null) {
        extra += "codec=$codec"
    }
    if (extra.isEmpty()) return url
    val sep = if ('?' in url) '&' else '?'
    return url + sep + extra.joinToString("&")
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
    for (rawCh in input) {
        if (rawCh == '=') break
        if (rawCh == '\n' || rawCh == '\r') continue
        val ch = when (rawCh) {
            '-' -> '+'
            '_' -> '/'
            else -> rawCh
        }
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

internal fun renderAnticodeTemplate(
    fmDecoded: String,
    clacUid: Long,
    streamName: String,
    secretHash: String,
    wsTime: String,
): String? {
    if ("\$0" in fmDecoded && "\$1" in fmDecoded && "\$2" in fmDecoded && "\$3" in fmDecoded) {
        return fmDecoded
            .replace("\$0", clacUid.toString())
            .replace("\$1", streamName)
            .replace("\$2", secretHash)
            .replace("\$3", wsTime)
    }
    val prefix = fmDecoded.substringBefore('_').takeIf { it.isNotEmpty() } ?: return null
    return "${prefix}_${clacUid}_${streamName}_${secretHash}_$wsTime"
}

private fun defaultPlatformIdForCtype(ctype: String): String? = when (ctype.lowercase()) {
    "huya_pc_exe" -> "0"
    "huya_webh5", "huya_live" -> "100"
    else -> null
}

private val CORE_ANTICODE_KEYS = setOf(
    "wssecret", "wstime", "seqid", "ctype", "ver", "fs", "fm", "t", "u", "ratio", "codec",
)

/**
 * 基于任意 anti-code（包括 WUP `getCdnTokenInfoEx` 返回的 `sFlvToken` 或线路原 `sFlvAntiCode`）
 * 与真实拉流 `streamName`（若已剥离 `-imgplus`，此处必须传剥离后的流名）重算长租约签名。
 *
 * 同时透传服务端下发的扩展防盗链参数（如 `txyp`、`ct`、`sphd*` 等），避免严格 CDN 节点因缺参 403。
 */
internal fun buildAnticodeFromParams(
    antiCode: String,
    streamName: String,
    presenterUid: Long,
    nowMillis: Long,
): String? {
    if (antiCode.isBlank() || streamName.isBlank()) return null
    val rawPairs = rawQueryPairsFromQuery(antiCode)
    val raw = rawPairs.toMap()

    val wsTimeRaw = raw["wsTime"] ?: return null
    val ctype = raw["ctype"] ?: return null
    val platformId = raw["t"] ?: defaultPlatformIdForCtype(ctype) ?: return null
    val fs = raw["fs"] ?: return null
    val fmRaw = raw["fm"] ?: return null
    val fm = percentDecode(fmRaw)
    val fmDecoded = base64DecodeToString(fm)?.takeIf { it.isNotEmpty() } ?: return null

    if (platformId == "103") return null

    val wsTime = rewriteExpiryIfShort(wsTimeRaw, nowMillis) ?: return null
    val seqId = presenterUid + nowMillis
    val secretHash = md5Hex("$seqId|$ctype|$platformId")
    val clacUid = rotl64(presenterUid)
    val secretPlain = renderAnticodeTemplate(
        fmDecoded = fmDecoded,
        clacUid = clacUid,
        streamName = streamName,
        secretHash = secretHash,
        wsTime = wsTime,
    ) ?: return null
    val wsSecret = md5Hex(secretPlain)

    val out = mutableListOf(
        "wsSecret=$wsSecret",
        "wsTime=$wsTime",
        "seqid=$seqId",
        "ctype=$ctype",
        "ver=1",
        "fs=$fs",
        "fm=${URLEncoder.encode(fm, "UTF-8")}",
        "t=$platformId",
        "u=$clacUid",
    )
    val seenExtra = HashSet<String>()
    for ((k, v) in rawPairs) {
        val lk = k.lowercase()
        if (lk in CORE_ANTICODE_KEYS || v.isBlank() || !seenExtra.add(lk)) continue
        out += "$k=$v"
    }
    return out.joinToString("&")
}

internal fun huyaStreamUserAgentForUrl(url: String, desktopUa: String, mobileUa: String): String =
    when (queryValue(url, "ctype")?.lowercase()) {
        "huya_pc_exe", "huya_live", "huya_webh5" -> desktopUa
        else -> mobileUa
    }

internal fun buildAnticodeQuery(
    originalUrl: String,
    presenterUid: Long,
    nowMillis: Long,
): String? {
    val streamName = streamNameOf(originalUrl) ?: return null
    val antiCode = originalUrl.substringAfter('?', "")
    return buildAnticodeFromParams(antiCode, streamName, presenterUid, nowMillis)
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

private fun rawQueryPairsFromQuery(query: String): List<Pair<String, String>> {
    val trimmed = query.trimStart('?')
    if (trimmed.isEmpty()) return emptyList()
    return trimmed.split('&').mapNotNull { part ->
        val i = part.indexOf('=')
        if (i <= 0) null else part.substring(0, i) to part.substring(i + 1)
    }
}

private fun rawQueryPairs(url: String): List<Pair<String, String>> =
    rawQueryPairsFromQuery(url.substringAfter('?', ""))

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
