package com.liverec.desktop.danmaku.douyu

import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind

/**
 * 斗鱼弹幕的报文层：上行包 + 「一条报文 → 一条弹幕」。
 */
internal object DouyuProtocol {

    val HOSTS = listOf("danmuproxy.douyu.com", "danmu.douyu.com")
    const val PORT = 8601
    const val CONNECT_TIMEOUT_MILLIS = 10_000

    const val TYPE_CHAT = "chatmsg"
    const val TYPE_GIFT = "dgb"
    const val TYPE_LOGIN_RES = "loginres"
    const val TYPE_MRKL = "mrkl"
    const val TYPE_PING_REQ = "pingreq"

    const val HEARTBEAT_INTERVAL_MILLIS = 45_000L
    const val SILENT_WARN_MILLIS = 60_000L

    fun host(attempt: Int): String = HOSTS[attempt.coerceAtLeast(0) % HOSTS.size]

    fun loginPacket(roomId: String): ByteArray =
        DouyuPacket.encode(Stt.encode("type" to "loginreq", "roomid" to roomId))

    fun joinGroupPacket(roomId: String): ByteArray =
        DouyuPacket.encode(Stt.encode("type" to "joingroup", "rid" to roomId, "gid" to "-9999"))

    fun heartbeatPacket(): ByteArray = DouyuPacket.encode(Stt.encode("type" to "mrkl"))

    fun toItem(map: Map<String, String>, atMillis: Long): DanmakuItem? = when (map["type"]) {
        TYPE_CHAT -> {
            val text = map["txt"].orEmpty()
            if (text.isEmpty()) null
            else DanmakuItem(
                atMillis = atMillis,
                text = text,
                user = map["nn"].orEmpty(),
                uid = map["uid"]?.toLongOrNull() ?: 0L,
                kind = DanmakuKind.CHAT,
                medalName = map.medalOrNull(),
                medalLevel = map["bl"]?.toIntOrNull() ?: 0,
                userFaceUrl = map.avatarUrlOrNull(),
            )
        }

        TYPE_GIFT -> {
            val gift = map["gfn"].orEmpty()
            val count = map["gfcnt"]?.toIntOrNull() ?: 0
            val user = map["nn"].orEmpty()
            if (gift.isEmpty() || user.isEmpty()) null
            else DanmakuItem(
                atMillis = atMillis,
                text = if (count > 0) "送出 $gift ×$count" else "送出 $gift",
                user = user,
                uid = map["uid"]?.toLongOrNull() ?: 0L,
                kind = DanmakuKind.GIFT,
                medalName = map.medalOrNull(),
                medalLevel = map["bl"]?.toIntOrNull() ?: 0,
                price = DanmakuItem.PRICE_UNKNOWN,
                userFaceUrl = map.avatarUrlOrNull(),
            )
        }

        else -> null
    }

    private fun Map<String, String>.medalOrNull(): String? =
        this["bnn"]?.takeIf { it.isNotEmpty() }

    private fun Map<String, String>.avatarUrlOrNull(): String? {
        val raw = this["ic"]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val candidate = when {
            raw.startsWith("https://", ignoreCase = true) ||
                raw.startsWith("http://", ignoreCase = true) ||
                raw.startsWith("//") -> raw
            raw.contains("..") -> return null
            else -> {
                val clean = raw.trimStart('/')
                if (clean.endsWith(".jpg", ignoreCase = true) ||
                    clean.endsWith(".png", ignoreCase = true) ||
                    clean.endsWith(".webp", ignoreCase = true)
                ) {
                    "https://apic.douyucdn.cn/upload/$clean"
                } else {
                    "https://apic.douyucdn.cn/upload/${clean}_small.jpg"
                }
            }
        }
        return com.liverec.desktop.danmaku.EmoteImages.normalizeChatAvatarUrl(candidate)
    }
}
