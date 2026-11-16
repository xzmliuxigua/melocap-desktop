package com.liverec.desktop.platform.kuaishou

import java.util.concurrent.ConcurrentHashMap

/**
 * 快手按房间端点的限流冷却闸：某个房间被打过一次之后，接下来 30 分钟内不对该房间发请求；
 * 不影响其它独立房间的正常轮询。
 */
internal object KuaishouCooldown {

    /** 一次限流之后的静默时长：30 分钟。 */
    const val COOLDOWN_MILLIS: Long = 30 * 60 * 1000L

    private const val GLOBAL_KEY = ""
    private const val MAX_TRACKED_ROOMS = 256

    private val untilByRoom = ConcurrentHashMap<String, Long>()

    /** 还剩多久（毫秒）；没在冷却、或已经过期，都是 0 —— 不会是负数。 */
    fun remainingMillis(nowMillis: Long, roomId: String = GLOBAL_KEY): Long {
        val until = untilByRoom[roomId] ?: return 0L
        val left = until - nowMillis
        if (left <= 0L) {
            untilByRoom.remove(roomId, until)
            return 0L
        }
        return left
    }

    /**
     * 记下一次限流：从 nowMillis 起重新冷却该房间 30 分钟。
     */
    fun record(nowMillis: Long, roomId: String = GLOBAL_KEY) {
        if (untilByRoom.size >= MAX_TRACKED_ROOMS && !untilByRoom.containsKey(roomId)) {
            untilByRoom.entries.removeIf { it.value <= nowMillis }
        }
        untilByRoom[roomId] = nowMillis + COOLDOWN_MILLIS
    }

    /**
     * 解除指定房间冷却；未传 [roomId] 时清空全部记录。
     */
    fun clear(roomId: String? = null) {
        if (roomId == null) {
            untilByRoom.clear()
        } else {
            untilByRoom.remove(roomId)
        }
    }
}
