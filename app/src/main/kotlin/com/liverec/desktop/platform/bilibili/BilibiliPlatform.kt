package com.liverec.desktop.platform.bilibili

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.data.Credentials
import com.liverec.desktop.platform.CredentialCheck
import com.liverec.desktop.platform.HttpStatusException
import com.liverec.desktop.platform.LivePlatform
import com.liverec.desktop.platform.LiveState
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.QualityOption
import com.liverec.desktop.platform.RoomInfo
import com.liverec.desktop.platform.RoomUnavailableException
import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.platform.StreamNotAvailableException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * B站直播取流。
 *
 * 链路：
 * ```
 * room_init?id={短号}   → data.room_id（真实房间号） / data.live_status
 * getRoomPlayInfo       → data.playurl_info.playurl.stream[]
 *                            [].protocol_name = "http_stream" | "http_hls"
 *                            [].format[].format_name = "flv" | "ts" | "fmp4"
 *                            [].format[].codec[].base_url     ← 在 codec 层！
 *                            [].format[].codec[].url_info[]   ← 只有 host/extra/stream_ttl
 * 拼 URL                = url_info.host + codec.base_url + "?" + url_info.extra
 * ```
 */
class BilibiliPlatform(
    private val client: OkHttpClient = Http.client,
    private val canDecode: (String) -> Boolean = { true }, // 桌面端默认具备解码能力 (FFmpeg/硬件加速)
) : LivePlatform {

    override val id: PlatformId = PlatformId.BILIBILI

    override val qualityOptions: List<QualityOption> = listOf(
        QualityOption(QUALITY_AUTO, "自动（最高可用）"),
        QualityOption(30000, "杜比"),
        QualityOption(20000, "4K"),
        QualityOption(15000, "2K"),
        QualityOption(10000, "原画"),
        QualityOption(400, "蓝光"),
        QualityOption(250, "超清"),
        QualityOption(150, "高清"),
        QualityOption(80, "流畅"),
    )

    override suspend fun normalizeRoomId(input: String): String? = withContext(Dispatchers.IO) {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return@withContext null

        parseSpaceMid(trimmed)?.let { mid ->
            return@withContext try {
                roomIdByMid(mid)
            } catch (e: RoomUnavailableException) {
                throw RoomUnavailableException(CERTAIN_NO_ROOM_MESSAGE)
            }
        }

        val digits = parseBilibiliLiveDigits(trimmed) ?: return@withContext null

        val asRoom = try {
            roomInitStatus(digits)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "探测 $digits 是不是房间号失败，按房间号处理：${e.message}", e)
            return@withContext digits
        }
        return@withContext when (asRoom) {
            is RoomInitResult.Ok -> digits
            is RoomInitResult.Unavailable -> roomIdByMid(digits)
            is RoomInitResult.RateLimited, is RoomInitResult.Failed -> digits
        }
    }

    private fun roomIdByMid(mid: String): String? {
        val body = try {
            getJson("$ROOM_INFO_OLD_URL?mid=$mid")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "按 mid $mid 查直播间失败：${e.message}", e)
            return null
        }
        return roomIdFromMidResponse(body)
    }

    override suspend fun checkLive(roomId: String): LiveState = withContext(Dispatchers.IO) {
        try {
            when (val init = roomInitStatus(roomId)) {
                is RoomInitResult.Ok -> liveStateFromRoomInit(init.data)
                is RoomInitResult.Unavailable -> LiveState.Unavailable(init.reason)
                is RoomInitResult.RateLimited -> LiveState.RateLimited()
                is RoomInitResult.Failed -> {
                    val detail = init.message.takeIf { it.isNotBlank() }?.let { "：$it" } ?: ""
                    LiveState.Failure("B站接口返回 code=${init.code}$detail")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpStatusException) {
            if (e.code == 444 || e.code == 429) {
                LiveState.RateLimited()
            } else {
                LiveState.Failure("HTTP ${e.code}", e)
            }
        } catch (e: IOException) {
            LiveState.Failure("网络异常：${e.message}", e)
        } catch (e: Exception) {
            LiveState.Failure("查询失败：${e.message}", e)
        }
    }

    override suspend fun resolveStream(roomId: String, quality: Int?): StreamInfo =
        withContext(Dispatchers.IO) {
            val init = roomInitStatus(roomId)
            val realRoomId = when (init) {
                is RoomInitResult.Ok -> init.data.optLong("room_id").takeIf { it > 0 }
                    ?: throw IOException("拿不到房间 $roomId 的真实 room_id")
                is RoomInitResult.Unavailable -> throw StreamNotAvailableException(init.reason)
                is RoomInitResult.RateLimited -> throw IOException("被B站限流 code=${init.code}")
                is RoomInitResult.Failed -> throw IOException("room_init 失败 code=${init.code}：${init.message}")
            }

            val requestedExplicitQn = quality?.takeIf { it > 0 }
            val queryQn = requestedExplicitQn ?: ORIGINAL_QN
            val body = getJson(
                "$PLAY_INFO_URL?room_id=$realRoomId&protocol=0,1&format=0,1,2&codec=0,1" +
                    "&qn=$queryQn&platform=web&ptype=8&dolby=5&panorama=1"
            )
            val playCode = body.optInt("code", -1)
            if (playCode != 0) {
                val msg = body.optString("message")
                if (playCode == 60004) throw StreamNotAvailableException("房间 $roomId 不存在：$msg")
                throw IOException("getRoomPlayInfo 失败 code=$playCode${if (msg.isBlank()) "" else "：$msg"}")
            }
            val data = body.optJSONObject("data") ?: throw IOException("响应缺少 data")
            val title = data.optJSONObject("room_info")?.optString("title")?.takeIf { it.isNotBlank() }

            val streams = data.optJSONObject("playurl_info")
                ?.optJSONObject("playurl")
                ?.optJSONArray("stream")
                ?: throw StreamNotAvailableException("响应缺少 stream 列表（房间未开播）")

            for (tier in BILIBILI_STREAM_TIERS) {
                pickStream(
                    streams = streams,
                    tier = tier,
                    expectedQn = queryQn,
                    requestedQnCap = requestedExplicitQn,
                )?.let { picked ->
                    AppLog.i(TAG, "取到 ${tier.logLabel} 流（${picked.codecName} ${picked.label}），长度 ${picked.url.length}")
                    return@withContext StreamInfo(
                        url = picked.url,
                        format = tier.outputFormat,
                        headers = streamHeaders(),
                        expiresAtMillis = System.currentTimeMillis() + STREAM_TTL_MILLIS,
                        qualityLabel = picked.label,
                        roomTitle = title,
                    )
                }
            }
            throw StreamNotAvailableException("没有可用的 FLV / TS / fMP4(AVC/HEVC) 流（可能只有 AV1 或需要登录）")
        }

    override suspend fun verifyCredential(): CredentialCheck = withContext(Dispatchers.IO) {
        if (cookieHeader() == null) return@withContext CredentialCheck.NotSet
        try {
            parseNavResponse(getJson(NAV_URL))
        } catch (e: HttpStatusException) {
            CredentialCheck.Failed("HTTP ${e.code}")
        } catch (e: IOException) {
            CredentialCheck.Failed("网络异常：${e.message ?: e.javaClass.simpleName}")
        } catch (e: Exception) {
            CredentialCheck.Failed("验证失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun pickStream(
        streams: JSONArray,
        tier: BilibiliStreamTier,
        expectedQn: Int,
        requestedQnCap: Int?,
    ): StreamCandidate? {
        val candidates = tierCandidatesIn(streams, tier)
        val best = pickBestCandidate(candidates, canDecode, requestedQnCap) ?: return null

        if (best.achievedQn > 0 && best.achievedQn < expectedQn) {
            AppLog.w(
                TAG,
                "请求 ${qnLabel(expectedQn)}（qn=$expectedQn），" +
                    "服务端只给了 ${qnLabel(best.achievedQn)}（qn=${best.achievedQn}）。" +
                    "在设置页设置 SESSDATA 后可获取更高画质",
            )
        }
        if (candidates.size > 1) {
            AppLog.i(
                TAG,
                "房间提供 ${candidates.size} 条编码，选定 ${best.codecName}" +
                    "（${best.label} ${best.achievedQn}）：" +
                    candidates.joinToString("，") { "${it.codecName}=${it.achievedQn}" },
            )
        }
        return best
    }

    override suspend fun roomInfo(roomId: String): RoomInfo? = withContext(Dispatchers.IO) {
        val title = fetchOrNull("$ROOM_INFO_URL?room_id=$roomId") { body ->
            if (body.optInt("code", -1) != 0) return@fetchOrNull null
            body.optJSONObject("data")?.optString("title")?.takeIf { it.isNotBlank() }
        }
        val anchor = fetchOrNull("$ANCHOR_INFO_URL?roomid=$roomId", ::anchorFromResponse)

        if (title == null && anchor == null) null else RoomInfo(title, anchor?.uname, anchor?.face)
    }

    private fun <T> fetchOrNull(url: String, parse: (JSONObject) -> T?): T? = try {
        parse(getJson(url))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private fun roomInitStatus(roomId: String): RoomInitResult =
        parseBilibiliRoomInit(getJson("$ROOM_INIT_URL?id=$roomId"), roomId)

    private fun getJson(url: String): JSONObject {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", Http.DESKTOP_UA)
            .header("Referer", "https://live.bilibili.com/")
            .header("Accept", "application/json, text/plain, */*")
        cookieHeader()?.let { builder.header("Cookie", it) }

        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code, url)
            val text = response.body?.string() ?: ""
            return try {
                JSONObject(text)
            } catch (e: Exception) {
                throw IOException("响应不是合法 JSON（前 120 字符）：${text.take(120)}", e)
            }
        }
    }

    private fun cookieHeader(): String? =
        Credentials.cookieFor(PlatformId.BILIBILI)?.takeIf { it.isNotBlank() }

    private fun streamHeaders(): Map<String, String> = buildMap {
        put("User-Agent", Http.DESKTOP_UA)
        put("Referer", "https://live.bilibili.com/")
        put("Origin", "https://live.bilibili.com")
        cookieHeader()?.let { put("Cookie", it) }
    }

    private companion object {
        const val TAG = "Bilibili"
        const val ROOM_INIT_URL = "https://api.live.bilibili.com/room/v1/Room/room_init"
        const val ROOM_INFO_URL = "https://api.live.bilibili.com/room/v1/Room/get_info"
        const val ANCHOR_INFO_URL =
            "https://api.live.bilibili.com/live_user/v1/UserInfo/get_anchor_in_room"
        const val ROOM_INFO_OLD_URL = "https://api.live.bilibili.com/room/v1/Room/getRoomInfoOld"
        const val PLAY_INFO_URL =
            "https://api.live.bilibili.com/xlive/web-room/v2/index/getRoomPlayInfo"
        const val NAV_URL = "https://api.bilibili.com/x/web-interface/nav"
        const val ORIGINAL_QN = 10000
        const val STREAM_TTL_MILLIS = 45L * 60 * 1000
    }
}

internal sealed interface RoomInitResult {
    data class Ok(val data: JSONObject) : RoomInitResult
    data class Unavailable(val reason: String) : RoomInitResult
    data class RateLimited(val code: Int, val message: String) : RoomInitResult
    data class Failed(val code: Int, val message: String) : RoomInitResult
}

internal fun parseBilibiliRoomInit(body: JSONObject, roomId: String): RoomInitResult {
    val code = body.optInt("code", -1)
    val message = body.optString("message")
    return when (code) {
        0 -> body.optJSONObject("data")
            ?.let { RoomInitResult.Ok(it) }
            ?: RoomInitResult.Failed(0, "响应缺少 data")
        60004 -> RoomInitResult.Unavailable("房间 $roomId 不存在")
        -412, -352 -> RoomInitResult.RateLimited(code, message)
        else -> RoomInitResult.Failed(code, message)
    }
}

private val BILIBILI_LIVE_URL_REGEX = Regex(
    """(?:https?://)?live\.bilibili\.com/(?:h5/)?(\d+)(?![0-9A-Za-z])""",
    RegexOption.IGNORE_CASE,
)
private val BILIBILI_FALLBACK_DIGITS_REGEX = Regex("""(\d{3,})""")

internal fun parseBilibiliLiveDigits(trimmed: String): String? {
    BILIBILI_LIVE_URL_REGEX.find(trimmed)?.groupValues?.get(1)?.let { digits ->
        if ((digits.toLongOrNull() ?: 0L) > 0L) return digits
    }
    if (trimmed.all { it.isDigit() } && (trimmed.toLongOrNull() ?: 0L) > 0L) {
        return trimmed
    }
    return BILIBILI_FALLBACK_DIGITS_REGEX.find(trimmed)?.groupValues?.get(1)
        ?.takeIf { (it.toLongOrNull() ?: 0L) > 0L }
}

fun normalizeStreamUrl(raw: String): String = when {
    raw.startsWith("https://", ignoreCase = true) -> raw
    raw.startsWith("http://", ignoreCase = true) -> raw
    raw.startsWith("//") -> "https:$raw"
    raw.contains("://") -> raw
    else -> "https://$raw"
}

fun qnLabel(qn: Int): String = when (qn) {
    30000 -> "杜比"
    20000 -> "4K"
    15000 -> "2K"
    10000 -> "原画"
    400 -> "蓝光"
    250 -> "超清"
    150 -> "高清"
    80 -> "流畅"
    else -> "qn=$qn"
}

data class StreamCandidate(
    val url: String,
    val label: String,
    val achievedQn: Int,
    val codecName: String,
)

internal fun isFlvMuxCompatibleCodec(codecName: String): Boolean =
    codecName.equals("avc", ignoreCase = true) || codecName.equals("hevc", ignoreCase = true)

private data class BilibiliStreamTier(
    val protocolName: String,
    val formatName: String,
    val outputFormat: StreamFormat,
    val logLabel: String,
    val codecFilter: (String) -> Boolean = { true },
)

private val BILIBILI_STREAM_TIERS = listOf(
    BilibiliStreamTier("http_stream", "flv", StreamFormat.FLV, "FLV"),
    BilibiliStreamTier("http_hls", "ts", StreamFormat.TS, "HLS/TS"),
    BilibiliStreamTier("http_hls", "fmp4", StreamFormat.TS, "HLS/fMP4", ::isFlvMuxCompatibleCodec),
)

private fun tierCandidatesIn(streams: JSONArray, tier: BilibiliStreamTier): List<StreamCandidate> =
    streamCandidatesIn(streams, tier.protocolName, tier.formatName)
        .filter { tier.codecFilter(it.codecName) }

internal fun selectBilibiliStream(
    streams: JSONArray,
    canDecode: (String) -> Boolean,
    requestedQnCap: Int? = null,
): Pair<StreamFormat, StreamCandidate>? {
    for (tier in BILIBILI_STREAM_TIERS) {
        val picked = pickBestCandidate(tierCandidatesIn(streams, tier), canDecode, requestedQnCap)
        if (picked != null) return tier.outputFormat to picked
    }
    return null
}

fun streamCandidatesIn(
    streams: JSONArray,
    protocolName: String,
    formatName: String,
): List<StreamCandidate> {
    val out = mutableListOf<StreamCandidate>()
    for (i in 0 until streams.length()) {
        val stream = streams.optJSONObject(i) ?: continue
        if (stream.optString("protocol_name") != protocolName) continue

        val formats = stream.optJSONArray("format") ?: continue
        for (j in 0 until formats.length()) {
            val format = formats.optJSONObject(j) ?: continue
            if (format.optString("format_name") != formatName) continue

            val codecs = format.optJSONArray("codec") ?: continue
            for (k in 0 until codecs.length()) {
                val codec = codecs.optJSONObject(k) ?: continue
                val baseUrl = codec.optString("base_url").takeIf { it.isNotEmpty() } ?: continue
                val urlInfos = codec.optJSONArray("url_info") ?: continue
                var pickedHost: String? = null
                var pickedExtra = ""
                for (u in 0 until urlInfos.length()) {
                    val info = urlInfos.optJSONObject(u) ?: continue
                    val h = info.optString("host").takeIf { it.isNotEmpty() } ?: continue
                    pickedHost = h
                    pickedExtra = info.optString("extra")
                    break
                }
                val host = pickedHost ?: continue
                val cleanExtra = pickedExtra.trimStart('?', '&')

                val url = normalizeStreamUrl(
                    buildString {
                        append(host)
                        append(baseUrl)
                        if (cleanExtra.isNotEmpty()) {
                            when {
                                baseUrl.endsWith('?') || baseUrl.endsWith('&') -> Unit
                                baseUrl.contains('?') -> append('&')
                                else -> append('?')
                            }
                            append(cleanExtra)
                        }
                    }
                )
                val achievedQn = codec.optInt("current_qn", 0)
                out += StreamCandidate(
                    url = url,
                    label = achievedQn.takeIf { it > 0 }?.let(::qnLabel) ?: formatName,
                    achievedQn = achievedQn,
                    codecName = codec.optString("codec_name"),
                )
            }
        }
    }
    return out
}

fun pickBestCandidate(
    candidates: List<StreamCandidate>,
    canDecode: (String) -> Boolean,
    requestedQn: Int? = null,
): StreamCandidate? {
    if (candidates.isEmpty()) return null
    val decodable = candidates.filter { canDecode(it.codecName) }
    val basePool = decodable.ifEmpty { candidates }
    val pool = if (requestedQn != null && requestedQn > 0) {
        val withinCap = basePool.filter { it.achievedQn in 1..requestedQn }
        if (withinCap.isNotEmpty()) {
            withinCap
        } else {
            val minKnown = basePool.filter { it.achievedQn > 0 }.minByOrNull { it.achievedQn }
            if (minKnown != null) listOf(minKnown) else basePool
        }
    } else {
        basePool
    }
    return pool.maxWithOrNull(
        compareBy({ it.achievedQn }, { -compatibilityRank(it.codecName) })
    )
}

fun compatibilityRank(codecName: String): Int = when (codecName.lowercase()) {
    "avc" -> 0
    "hevc" -> 1
    "av1" -> 2
    else -> 3
}

fun parseSpaceMid(input: String): String? =
    SPACE_MID_REGEX.find(input.trim())?.groupValues?.get(1)

private val SPACE_MID_REGEX = Regex("""(?:space\.bilibili\.com/|/space/)(\d+)""")

const val AMBIGUOUS_NO_ROOM_MESSAGE =
    "查不到这个号的直播间。可能号码抄错了，也可能这位主播还没有直播间。"

const val CERTAIN_NO_ROOM_MESSAGE = "这位主播还没有直播间，录不了。"

fun roomIdFromMidResponse(body: JSONObject): String? {
    if (body.optInt("code", -1) != 0) return null

    val data = body.optJSONObject("data") ?: return null
    if (data.optInt("roomStatus", 0) == 0) {
        throw RoomUnavailableException(AMBIGUOUS_NO_ROOM_MESSAGE)
    }
    return data.optLong("roomid", 0L).takeIf { it > 0 }?.toString()
}

fun liveStateFromRoomInit(data: JSONObject): LiveState =
    when (data.optInt("live_status", 0)) {
        1 -> LiveState.Living(liveStartAtMillis = liveStartMillis(data.optLong("live_time")))
        else -> LiveState.Offline
    }

fun liveStartMillis(liveTimeSeconds: Long): Long =
    if (liveTimeSeconds > 0) liveTimeSeconds * 1000 else 0L

data class BilibiliAnchor(val uname: String?, val face: String?)

fun anchorFromResponse(body: JSONObject): BilibiliAnchor? {
    if (body.optInt("code", -1) != 0) return null
    val info = body.optJSONObject("data")?.optJSONObject("info") ?: return null
    val uname = info.optString("uname").trim().takeIf { it.isNotEmpty() }
    val face = info.optString("face").trim().takeIf { it.isNotEmpty() }
    return if (uname == null && face == null) null else BilibiliAnchor(uname, face)
}

fun anchorNameFromResponse(body: JSONObject): String? = anchorFromResponse(body)?.uname

fun parseNavResponse(body: JSONObject): CredentialCheck =
    when (val code = body.optInt("code", -1)) {
        0 -> {
            val data = body.optJSONObject("data")
            if (data?.optBoolean("isLogin") != true) {
                CredentialCheck.NotLoggedIn
            } else {
                CredentialCheck.Valid(
                    who = data.optString("uname").takeIf { it.isNotBlank() },
                    note = vipNote(data),
                )
            }
        }
        -101 -> CredentialCheck.NotLoggedIn
        else -> CredentialCheck.Failed(
            buildString {
                append("B站 返回 code=").append(code)
                body.optString("message").takeIf { it.isNotBlank() }?.let {
                    append("：").append(it)
                }
            }
        )
    }

fun vipNote(data: JSONObject?): String? {
    if (data == null) return null
    if (data.optInt("vipStatus", 0) != 1) return null
    val labelObj = data.optJSONObject("vip_label")
    val text = labelObj?.optString("text")?.takeIf { it.isNotBlank() }
        ?: data.optString("vip_label").takeIf { it.isNotBlank() && !it.startsWith("{") }
    return text ?: "大会员"
}
