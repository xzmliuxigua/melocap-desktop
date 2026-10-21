package com.liverec.desktop.danmaku.bilibili

import org.json.JSONObject

/**
 * 一次弹幕连接的身份：用哪个 uid 去认证，带哪条 Cookie 去取 token。
 * 必须统一维护，避免认证包 uid 与 token 取流 Cookie 不一致导致瞬间被断开。
 */
internal data class DanmakuIdentity(
    val uid: Long,
    val cookie: String?,
) {
    val anonymous: Boolean get() = uid <= 0L
}

internal fun navUidOf(navBody: JSONObject): Long {
    val data = navBody.optJSONObject("data") ?: return 0L
    if (!data.optBoolean("isLogin", false)) return 0L
    val uid = data.optLong("uid", 0L).takeIf { it > 0L } ?: data.optLong("mid", 0L)
    return if (uid > 0L) uid else 0L
}

internal fun danmakuIdentity(uid: Long, buvid3: String?, sessdata: String?): DanmakuIdentity {
    val loggedIn = uid > 0L
    return DanmakuIdentity(
        uid = if (loggedIn) uid else 0L,
        cookie = buildCookie(buvid3, if (loggedIn) sessdata else null),
    )
}

internal fun buildCookie(buvid3: String?, sessdata: String?): String? {
    val b3 = buvid3?.takeIf { it.isNotBlank() }
    val sd = sessdata?.takeIf { it.isNotBlank() }
    return when {
        b3 == null && sd == null -> null
        b3 == null -> sd
        sd == null -> "buvid3=$b3"
        else -> "buvid3=$b3; $sd"
    }
}

internal fun authBodyOf(realRoomId: Long, token: String, uid: Long): ByteArray = JSONObject().apply {
    put("uid", uid)
    put("roomid", realRoomId)
    put("protover", DanmakuProtocol.PROTOVER_ZLIB)
    put("platform", "web")
    put("type", 2)
    put("key", token)
}.toString().toByteArray(Charsets.UTF_8)
