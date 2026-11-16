package com.liverec.desktop.platform.xiaohongshu

import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.platform.extractBalancedJsObject
import com.liverec.desktop.platform.sanitizeJsObjectLiterals
import org.json.JSONObject
import java.util.regex.Pattern

private val XHS_LIVESTREAM_PATH_PATTERN = Pattern.compile("""/livestream(?:/[^/?#]+)*/([^/?#]+)""")
private val XHS_ROOM_ID_PARAM_PATTERN = Pattern.compile("""[?&]room_id=([^&#]+)""")
private val XHS_STATE_MARKER = Regex("""window\.__INITIAL_STATE__\s*=\s*\{""")
private val XHS_SHORT_LINK_PATTERN = Regex(
    """(?:https?://)?(?:[A-Za-z0-9-]+\.)*xhslink\.com/[A-Za-z0-9_/?=&%.-]+""",
    RegexOption.IGNORE_CASE,
)

/**
 * 小红书直播取流的真实数据在 SSR 页面的 `window.__INITIAL_STATE__` 里。
 *
 * 早年接的 `redelight.cn/api/.../share_info` 是第三方站点，需要登录态，
 * 一直返回 `{"code":-101,"msg":"无登录信息"}` —— 那个接口从来没能用过。
 * 现在改成直接抓直播间页面的 SSR 数据，不需要任何登录。
 *
 * 实测页面结构（2026-10-31）：
 * ```
 * liveStream.pageStatus = "success" | "error"
 * liveStream.roomData.roomInfo.pullConfig = "{\"h264\":[{\"master_url\":\"...\"}]}"
 * liveStream.roomData.roomInfo.roomTitle / .roomId / .status
 * liveStream.roomData.hostInfo.nickName
 * ```
 * 未开播时 `pageStatus="error"`、`roomData.roomInfo` 缺失。
 */

fun isXhsShortLink(input: String): Boolean {
    val trimmed = input.trim()
    return trimmed.contains("xhslink.com", ignoreCase = true)
}

/**
 * 从分享文案或输入串中提取干净的小红书短链 URL；若缺协议前缀则补 `https://`。
 */
fun extractXhsShortUrl(input: String): String? {
    val raw = XHS_SHORT_LINK_PATTERN.find(input.trim())?.value ?: return null
    val clean = raw.trimEnd('.', ',', ';', ':', '!', '?', '\'', '"', ')', ']', '}')
    if (!clean.contains('/')) return null
    return if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
        clean
    } else {
        "https://$clean"
    }
}

fun extractXhsRoomId(input: String): String? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return null

    // 短链本身无法静态正则取到真实 roomId，必须先跟随重定向。
    if (isXhsShortLink(trimmed)) return null

    // 1. 从 URL 路径提取，如 /livestream/{shareId}/{roomId} 或 /livestream/{roomId}
    // 注意：路径里可能有 shareId 那一段，取**最后**一段才是 roomId。
    val pathMatcher = XHS_LIVESTREAM_PATH_PATTERN.matcher(trimmed)
    var lastPathId: String? = null
    while (pathMatcher.find()) {
        val id = pathMatcher.group(1)
        if (!id.isNullOrBlank()) lastPathId = id
    }
    if (lastPathId != null) return lastPathId

    // 2. 从 Query 参数提取，如 ?room_id={roomId}
    val paramMatcher = XHS_ROOM_ID_PARAM_PATTERN.matcher(trimmed)
    if (paramMatcher.find()) {
        val id = paramMatcher.group(1)
        if (!id.isNullOrBlank()) return id
    }

    // 3. 包含 / 或 ? 但没匹配上，说明不是可识别的直播间 URL
    if (trimmed.contains("/") || trimmed.contains("?")) return null

    // 4. 纯 ID
    if (trimmed.matches(Regex("^[a-zA-Z0-9_-]{4,64}$"))) return trimmed

    return null
}

/**
 * 从 SSR 页面 HTML 里抽出 `window.__INITIAL_STATE__` 对象。
 *
 * 那个对象是 JS 字面量而非严格 JSON：里面会有裸 `undefined`，
 * 直接喂给 `JSONObject` 会炸。这里先做最小替换。
 */
fun extractXhsInitialState(html: String): JSONObject? {
    val match = XHS_STATE_MARKER.find(html) ?: return null
    val braceAt = match.range.last
    val raw = extractBalancedJsObject(html, braceAt) ?: return null
    val normalized = sanitizeJsObjectLiterals(raw)
    return runCatching { JSONObject(normalized) }.getOrNull()
}

/**
 * 从 SSR 页面解析直播流。未开播 / 页面无效一律返回 null。
 */
fun parseXhsPageStream(html: String, roomId: String): StreamInfo? {
    val root = extractXhsInitialState(html) ?: return null
    val live = root.optJSONObject("liveStream") ?: return null

    // pageStatus 是「页面本身是否取到直播间」；liveStatus 是「直播业务状态」。
    // 实测未开播时 pageStatus=error 且 roomData 缺失。
    if (live.optString("pageStatus") == "error") return null

    val roomData = live.optJSONObject("roomData") ?: return null
    val roomInfo = roomData.optJSONObject("roomInfo") ?: return null

    val streamUrl = pickXhsStreamUrl(roomInfo) ?: return null

    val hostInfo = roomData.optJSONObject("hostInfo")
    val anchorName = hostInfo?.optString("nickName")?.takeIf { it.isNotBlank() }
        ?: "小红书主播"

    val roomTitle = roomInfo.optString("roomTitle").takeIf { it.isNotBlank() } ?: anchorName

    val format = if (streamUrl.contains(".m3u8", ignoreCase = true)) StreamFormat.TS else StreamFormat.FLV
    val resolvedRoomId = roomInfo.optString("roomId").takeIf { it.isNotBlank() }
        ?: extractXhsRoomId(roomId)
        ?: roomId
    val referer = if (resolvedRoomId.startsWith("http://", ignoreCase = true) ||
        resolvedRoomId.startsWith("https://", ignoreCase = true)
    ) {
        "https://www.xiaohongshu.com/"
    } else {
        "https://www.xiaohongshu.com/livestream/$resolvedRoomId"
    }

    return StreamInfo(
        url = streamUrl,
        format = format,
        headers = mapOf(
            "User-Agent" to XHS_MOBILE_UA,
            "Referer" to referer,
        ),
        roomTitle = roomTitle,
        anchorName = anchorName,
    )
}

/**
 * 从 `pullConfig` 里挑一条流地址。优先 FLV —— 录制器就是按 FLV 写的，
 * 拿 m3u8 还得走另一条解封装路径。
 */
private fun pickXhsStreamUrl(roomInfo: JSONObject): String? {
    val pullConfigRaw = roomInfo.optString("pullConfig")
    if (pullConfigRaw.isBlank()) return null

    val pullConfig = runCatching { JSONObject(pullConfigRaw) }.getOrNull() ?: return null

    for (codec in listOf("h264", "h265")) {
        val arr = pullConfig.optJSONArray(codec) ?: continue
        // 第一遍找 FLV：录制器原生按 FLV 处理，无需转封装。
        for (i in 0 until arr.length()) {
            val url = arr.optJSONObject(i)?.optString("master_url").orEmpty()
            if (url.contains(".flv", ignoreCase = true)) return url
        }
        // 没有 FLV 就退回第一个可用地址（通常是 m3u8）。
        for (i in 0 until arr.length()) {
            val url = arr.optJSONObject(i)?.optString("master_url").orEmpty()
            if (url.isNotBlank()) return url
        }
    }
    return null
}

/** 抓 SSR 页面时用的 UA。桌面 UA 会拿到空壳 SPA，必须用移动端 UA。 */
internal const val XHS_MOBILE_UA =
    "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 " +
        "(KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
