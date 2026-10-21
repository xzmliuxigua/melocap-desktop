package com.liverec.desktop.platform.douyu

import com.liverec.desktop.core.Http
import com.liverec.desktop.platform.QualityOption
import org.json.JSONObject
import java.security.MessageDigest

// ───────────────────────── 常量 ─────────────────────────

internal const val DOUYU_WEB_BASE = "https://www.douyu.com"

internal const val DOUYU_ENCRYPTION_PATH = "/wgapi/livenc/liveweb/websec/getEncryption"
internal const val DOUYU_PLAY_PATH = "/lapi/live/getH5PlayV1"

internal const val DOUYU_UA: String = Http.DESKTOP_UA
internal const val MAX_ENC_TIME = 1000

internal val DOUYU_QUALITY_LADDER: List<QualityOption> = listOf(
    QualityOption(16, "4K"),
    QualityOption(15, "2K"),
    QualityOption(0, "蓝光10M"),
    QualityOption(8, "蓝光8M"),
    QualityOption(4, "蓝光4M"),
    QualityOption(3, "超清"),
    QualityOption(2, "高清"),
    QualityOption(1, "流畅"),
)

// ───────────────────────── 房间号 ─────────────────────────

internal fun parseBareRoomId(input: String): String? {
    val text = input.trim()
    return text.takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }
}

private val ROOM_URL = Regex(
    """^(?:https?://)?(?:www\.|m\.)?douyu\.com/(\d+)(?:[/?#].*)?$""",
    RegexOption.IGNORE_CASE,
)

internal fun parseRoomIdFromUrl(input: String): String? {
    val text = input.trim()
    return ROOM_URL.matchEntire(text)?.groupValues?.get(1)
}

internal fun normalizeDouyuRoomId(input: String): String? =
    parseBareRoomId(input) ?: parseRoomIdFromUrl(input)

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
) {
    val isLiving: Boolean get() = showStatus == 1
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

internal data class DouyuStream(val url: String, val rate: Int)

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

    return DouyuPlayResult.Ok(
        DouyuStream(url = "${host.trimEnd('/')}/$path", rate = data.optInt("rate", -1)),
    )
}

internal fun douyuQualityLabel(code: Int): String? =
    DOUYU_QUALITY_LADDER.firstOrNull { it.code == code }?.label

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
