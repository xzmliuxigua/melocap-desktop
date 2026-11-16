package com.liverec.desktop.platform.kuaishou

/**
 * 房间页结果的短 TTL 缓存。取流和弹幕共用同一份。
 */
internal object KuaishouRoomCache {

    /**
     * 缓存有效期：60 秒。
     */
    const val TTL_MILLIS = 60_000L

    /**
     * 最多缓存几个房间。
     */
    const val MAX_ENTRIES = 16

    private val lock = Any()

    /** accessOrder = true ⇒ 命中会把它移到队尾，于是淘汰的是最久没用的那个。 */
    private val entries = LinkedHashMap<String, Entry>(MAX_ENTRIES, 0.75f, true)

    private class Entry(
        val room: KuaishouRoom,
        val atMillis: Long,
        var streamServed: Boolean = false,
    )

    /**
     * 命中返回缓存的解析结果，未命中或已过期返回 null。不抛异常。
     * 若 [forStream] 为 true 且该条目已被取流消费过一次，再次取流时直接淘汰以重取最新流地址。
     */
    fun lookup(roomId: String, nowMillis: Long, forStream: Boolean = false): KuaishouRoom? = synchronized(lock) {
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

    fun store(roomId: String, room: KuaishouRoom, nowMillis: Long) {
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
