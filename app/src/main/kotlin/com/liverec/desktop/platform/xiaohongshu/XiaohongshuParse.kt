package com.liverec.desktop.platform.xiaohongshu

import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import org.json.JSONObject
import java.util.regex.Pattern

private val XHS_LIVESTREAM_PATH_PATTERN = Pattern.compile("""/livestream(?:/[^/?#]+)*/([^/?#]+)""")
private val XHS_ROOM_ID_PARAM_PATTERN = Pattern.compile("""[?&]room_id=([^&#]+)""")

fun isXhsShortLink(input: String): Boolean {
    val trimmed = input.trim()
    return trimmed.contains("xhslink.com", ignoreCase = true)
}

fun extractXhsRoomId(input: String): String? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return null

    // 1. 如果是短链格式，短链本身无法静态正则取到真实 roomId，返回 null 或短链等待解析
    if (isXhsShortLink(trimmed)) {
        return null
    }

    // 2. 从 URL 路径提取，如 /hina/livestream/{roomId} 或 /livestream/xxx/{roomId}
    val pathMatcher = XHS_LIVESTREAM_PATH_PATTERN.matcher(trimmed)
    if (pathMatcher.find()) {
        val id = pathMatcher.group(1)
        if (!id.isNullOrBlank()) return id
    }

    // 3. 从 Query 参数提取，如 ?room_id={roomId}
    val paramMatcher = XHS_ROOM_ID_PARAM_PATTERN.matcher(trimmed)
    if (paramMatcher.find()) {
        val id = paramMatcher.group(1)
        if (!id.isNullOrBlank()) return id
    }

    // 4. 如果是包含 / 的非直播间 URL，不作为合法纯 ID
    if (trimmed.contains("/") || trimmed.contains("?")) {
        return null
    }

    // 5. 纯字符 ID (如 65b1234abcd，字母数字组合或纯数字)
    if (trimmed.matches(Regex("^[a-zA-Z0-9_-]{4,64}$"))) {
        return trimmed
    }

    return null
}

fun buildXhsShareInfoUrl(roomId: String): String {
    return "https://www.redelight.cn/api/sns/red/live/app/v1/ecology/outside/share_info?room_id=$roomId"
}

fun parseXhsStreamInfo(jsonText: String, roomId: String): StreamInfo? {
    val root = try {
        JSONObject(jsonText)
    } catch (_: Exception) {
        return null
    }

    val data = root.optJSONObject("data") ?: return null

    // 检查开播状态：live_status == 1 为开播中
    val liveStatus = data.optInt("live_status", -1)
    if (liveStatus == 0) {
        return null
    }

    // 寻找流地址（优先 FLV，次选 HLS/m3u8）
    val mediaUrl = data.optString("media_url").takeIf { it.isNotBlank() }
    val flvUrl = data.optString("flv_url").takeIf { it.isNotBlank() }
    val hlsUrl = data.optString("hls_url").takeIf { it.isNotBlank() }

    val streamUrl = mediaUrl ?: flvUrl ?: hlsUrl ?: run {
        // 尝试从 play_urls 数组寻找
        val playUrls = data.optJSONArray("play_urls") ?: data.optJSONArray("playUrls")
        if (playUrls != null && playUrls.length() > 0) {
            val first = playUrls.optJSONObject(0)
            first?.optString("url")?.takeIf { it.isNotBlank() }
        } else null
    } ?: return null

    val hostInfo = data.optJSONObject("host_info")
    val anchorName = hostInfo?.optString("nickname")?.takeIf { it.isNotBlank() }
        ?: data.optString("anchor_name").takeIf { it.isNotBlank() }
        ?: "小红书主播"

    val roomTitle = data.optString("title").takeIf { it.isNotBlank() }
        ?: data.optString("room_title").takeIf { it.isNotBlank() }
        ?: anchorName

    val format = if (streamUrl.contains(".m3u8", ignoreCase = true)) {
        StreamFormat.TS
    } else {
        StreamFormat.FLV
    }

    return StreamInfo(
        url = streamUrl,
        format = format,
        headers = mapOf(
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:122.0) Gecko/20100101 Firefox/122.0",
            "Referer" to "https://www.redelight.cn/hina/livestream/$roomId",
        ),
        roomTitle = roomTitle,
        anchorName = anchorName,
    )
}
