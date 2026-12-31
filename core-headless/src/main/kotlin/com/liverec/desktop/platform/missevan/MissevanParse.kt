package com.liverec.desktop.platform.missevan

import org.json.JSONObject

/**
 * 猫耳FM（MissEvan，`fm.missevan.com`）直播详情与流地址纯解析逻辑。
 *
 * 接口：`GET https://fm.missevan.com/api/v2/live/{roomId}`
 * 需带 `Referer: https://fm.missevan.com/` 与浏览器 User-Agent，防止 CDN 403。
 */
sealed interface MissevanRoom {
    data class Living(
        val roomId: String,
        val title: String,
        val authorName: String,
        val avatarUrl: String?,
        val flvUrl: String?,
        val hlsUrl: String?,
        val liveStartAtMillis: Long = 0L,
    ) : MissevanRoom

    data class Offline(
        val roomId: String = "",
        val title: String = "",
        val authorName: String = "",
        val avatarUrl: String? = null,
    ) : MissevanRoom

    data class Unavailable(val reason: String) : MissevanRoom
    data class Unrecognized(val reason: String) : MissevanRoom
}

private val MISSEVAN_LIVE_URL = Regex(
    """(?:https?://)?(?:[a-zA-Z0-9.-]+\.)?missevan\.com/live/([0-9]+)""",
    RegexOption.IGNORE_CASE,
)

private val BARE_ID = Regex("""^[0-9]{4,12}$""")

/** 从数字房间号、网页链接或分享文案中提取猫耳FM房间号。 */
fun extractMissevanRoomId(input: String): String? {
    val trimmed = input.trim()
    if (trimmed.matches(BARE_ID)) return trimmed

    val match = MISSEVAN_LIVE_URL.find(trimmed)
    if (match != null) {
        return match.groupValues[1]
    }
    return null
}

fun normalizeMissevanRoomId(input: String): String? = extractMissevanRoomId(input)

/** 解析猫耳FM直播详情 JSON 响应。 */
fun parseMissevanRoom(jsonString: String): MissevanRoom {
    val root = try {
        JSONObject(jsonString)
    } catch (e: Exception) {
        return MissevanRoom.Unrecognized("响应非合法 JSON: ${e.message}")
    }

    val code = root.optInt("code", -1)
    if (code != 0) {
        val infoMsg = root.optString("info", "").trim()
        val reason = if (infoMsg.isNotEmpty()) infoMsg else "猫耳FM 错误码: $code"
        return MissevanRoom.Unavailable(reason)
    }

    val info = root.optJSONObject("info")
        ?: return MissevanRoom.Unrecognized("缺少 info 节点")

    val room = info.optJSONObject("room")
        ?: return MissevanRoom.Unrecognized("缺少 room 节点")

    val roomIdNum = room.optLong("room_id", 0L)
    val roomId = if (roomIdNum > 0L) roomIdNum.toString() else ""
    val title = room.optString("name", "").trim()

    val creator = info.optJSONObject("creator")
    val authorName = creator?.optString("username", "")?.trim().orEmpty()
    val avatarUrl = creator?.optString("iconurl", "")?.takeIf { it.isNotBlank() }

    val status = room.optJSONObject("status")
    val isOpen = status?.optInt("open", 0) == 1

    val channel = room.optJSONObject("channel")
    val flvPullUrl = channel?.optString("flv_pull_url", "")?.trim().orEmpty()
    val hlsPullUrl = channel?.optString("hls_pull_url", "")?.trim().orEmpty()

    if (!isOpen || (flvPullUrl.isEmpty() && hlsPullUrl.isEmpty())) {
        return MissevanRoom.Offline(
            roomId = roomId,
            title = title,
            authorName = authorName,
            avatarUrl = avatarUrl,
        )
    }

    val liveStartAtMillis = status.optLong("open_time", 0L)

    return MissevanRoom.Living(
        roomId = roomId,
        title = title,
        authorName = authorName,
        avatarUrl = avatarUrl,
        flvUrl = flvPullUrl.ifEmpty { null },
        hlsUrl = hlsPullUrl.ifEmpty { null },
        liveStartAtMillis = liveStartAtMillis,
    )
}
