package com.liverec.desktop.platform.douyin

/**
 * 房间页结果的短 TTL 缓存。**开播查询和取流共用同一份。**
 *
 * ## 抖音为什么需要缓存：不是风控，是流量
 *
 * 抖音的问题在体积：主路径是 HTML SSR 房间页，实测 1.1 MB。
 * 监控轮询最短 60 秒、默认 300 秒，一个主播一小时就是 13–66 MB，
 * 五个主播一起监控直接上百 MB。
 *
 * 缓存 60 秒把「一次录制启动」从 2 次大页面（`checkLive` + `resolveStream`）
 * 压成 1 次，也把轮询频率和请求频率解耦开。
 */
internal object DouyinRoomCache {

    /** 缓存有效期：60 秒 */
    const val TTL_MILLIS = 60_000L

    /** 最多缓存几个房间 */
    const val MAX_ENTRIES = 16

    private val lock = Any()

    /** `accessOrder = true` ⇒ 命中会把它移到队尾，于是淘汰的是最久没用的那个。 */
    private val entries = LinkedHashMap<String, Entry>(MAX_ENTRIES, 0.75f, true)

    private class Entry(
        val room: DouyinRoom,
        val atMillis: Long,
        var streamServed: Boolean = false,
    )

    /**
     * 命中返回缓存的解析结果，未命中或已过期返回 null。**不抛异常。**
     * 只缓存「解析成功」的结果；若 [forStream] 为 true 且该条目已被取流消费过一次，
     * 再次取流时直接淘汰以强制重新拉页获取最新流地址。
     */
    fun lookup(roomId: String, nowMillis: Long, forStream: Boolean = false): DouyinRoom? = synchronized(lock) {
        val entry = entries[roomId] ?: return null
        val age = nowMillis - entry.atMillis
        if (age < 0 || age >= TTL_MILLIS) {
            entries.remove(roomId)
            return null
        }
        if (forStream) {
            if (entry.streamServed) {
                entries.remove(roomId)
                return null
            }
            entry.streamServed = true
        }
        entry.room
    }

    fun store(roomId: String, room: DouyinRoom, nowMillis: Long) {
        synchronized(lock) {
            entries[roomId] = Entry(room, nowMillis)
            while (entries.size > MAX_ENTRIES) {
                val oldest = entries.keys.firstOrNull() ?: break
                entries.remove(oldest)
            }
        }
    }

    fun clear() {
        synchronized(lock) { entries.clear() }
    }

    val size: Int get() = synchronized(lock) { entries.size }
}
