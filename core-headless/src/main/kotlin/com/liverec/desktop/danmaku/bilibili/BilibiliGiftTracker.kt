package com.liverec.desktop.danmaku.bilibili

/**
 * 单条弹幕连接的礼物状态，不跨连接共享。
 *
 * 数量/瓜子数用 Long 累加，避免持续 SEND_GIFT 溢出；对外增量仍符合 GiftMeta 的 Int 契约。
 * 连击与上舰通知共用一个有界表，且按超时清理，长时间录制也不会随礼物条数增长。
 * 默认使用单调时钟；测试可注入时钟，或直接传 `atMillis`，不依赖视频时间轴是否停顿。
 */
class BilibiliGiftTracker(
    private val maxEntries: Int = 512,
    private val comboTtlMillis: Long = 5 * 60_000L,
    private val guardWindowMillis: Long = 8_000L,
    private val clockMillis: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    data class ComboDelta(val deltaCount: Int, val deltaCoin: Int)

    private sealed interface Key {
        data class Combo(val id: String) : Key
        data class Guard(val uid: Long, val level: Int) : Key
    }

    private data class State(val count: Long, val coin: Long, val updatedAtMillis: Long)

    private val states = LinkedHashMap<Key, State>()

    init {
        require(maxEntries > 0)
        require(comboTtlMillis > 0L)
        require(guardWindowMillis > 0L)
    }

    /** SEND_GIFT 是实际单次赠送，原样放行；有连击标识时累计已发出的数量和原始瓜子数。 */
    @Synchronized
    fun recordSendGift(
        comboId: String?,
        count: Int,
        totalCoin: Int,
        atMillis: Long = clockMillis(),
    ) {
        prune(atMillis)
        val id = comboId?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val key = Key.Combo(id)
        val previous = states[key]
        putRecent(key, State(
            count = (previous?.count ?: 0L) + count.coerceAtLeast(1).toLong(),
            coin = (previous?.coin ?: 0L) + totalCoin.coerceAtLeast(0).toLong(),
            updatedAtMillis = atMillis,
        ))
    }

    /** 连击汇总仅补齐未发出的部分；没有可用标识时按独立礼物处理，不误吞消息。 */
    @Synchronized
    fun acceptComboSend(
        comboId: String?,
        comboNum: Int,
        comboTotalCoin: Int,
        atMillis: Long = clockMillis(),
    ): ComboDelta? {
        prune(atMillis)
        val count = comboNum.coerceAtLeast(1).toLong()
        val coin = comboTotalCoin.coerceAtLeast(0).toLong()
        val id = comboId?.trim()?.takeIf { it.isNotEmpty() }
            ?: return ComboDelta(count.toInt(), coin.toInt())
        val key = Key.Combo(id)
        val previous = states[key]
        val recordedCount = previous?.count ?: 0L
        val recordedCoin = previous?.coin ?: 0L
        if (count <= recordedCount) {
            // 活跃连击即使收到重复汇总也继续保留，但不更改已发出的计费数量。
            putRecent(key, State(recordedCount, recordedCoin, atMillis))
            return null
        }
        val delta = ComboDelta(
            deltaCount = (count - recordedCount).toInt(),
            deltaCoin = (coin - recordedCoin).coerceAtLeast(0L).toInt(),
        )
        // 汇总总价偶尔回退，不降低已经发出的金额，否则下次会重复补款。
        putRecent(key, State(count, maxOf(coin, recordedCoin), atMillis))
        return delta
    }

    /** GUARD_BUY / USER_TOAST_MSG 共用短窗；丢弃的重复包不延长本次购买的窗口。 */
    @Synchronized
    fun acceptGuard(uid: Long, guardLevel: Int, atMillis: Long = clockMillis()): Boolean {
        prune(atMillis)
        // 没有可靠身份或等级时无法判重，宁可保留，不把不同人的通知相互吞掉。
        if (uid <= 0L || guardLevel <= 0) return true
        val key = Key.Guard(uid, guardLevel)
        if (states.containsKey(key)) return false
        putRecent(key, State(0L, 0L, atMillis))
        return true
    }

    private fun prune(nowMillis: Long) {
        val iterator = states.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val ttl = if (entry.key is Key.Guard) guardWindowMillis else comboTtlMillis
            val elapsed = nowMillis - entry.value.updatedAtMillis
            if (elapsed < 0L || elapsed >= ttl) iterator.remove()
        }
    }

    private fun putRecent(key: Key, state: State) {
        states.remove(key)
        if (states.size >= maxEntries) {
            val iterator = states.entries.iterator()
            iterator.next()
            iterator.remove()
        }
        states[key] = state
    }
}
