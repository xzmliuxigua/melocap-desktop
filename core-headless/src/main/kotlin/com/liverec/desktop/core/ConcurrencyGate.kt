package com.liverec.desktop.core

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 容量随时可变的并发闸门。
 *
 * 为什么不是 `Semaphore`：它的容量在构造时就定死了，而这里的额度来自用户设置
 * （「同时转换路数」），用户改这个值时很可能已经有任务在跑。重建一个新对象也不行 ——
 * 换容量那一刻在跑的任务仍持有旧对象的名额，新对象又会放出全额名额，实际并发会短暂翻倍。
 *
 * [limitProvider] 在**每次取号时**现读，所以设置改完立刻生效：已经拿到名额的任务不受影响，
 * 之后排队的任务按新额度放行。
 */
class ConcurrencyGate(private val limitProvider: () -> Int) {

    private val lock = Mutex()
    private val changes = MutableStateFlow(0L)
    @Volatile private var active = 0

    /** 当前持有名额的数量。仅用于测试与观测。 */
    val activeCount: Int get() = active

    private fun limit(): Int = limitProvider().let { if (it == 0) Int.MAX_VALUE else it.coerceAtLeast(1) }

    /** 广播额度变化，放开限制时不必等待某个在途任务结束。 */
    fun notifyLimitChanged() { changes.update { it + 1 } }

    suspend fun acquire() {
        while (true) {
            val observed = changes.value
            val acquired = lock.withLock {
                if (active < limit()) {
                    active++
                    true
                } else {
                    false
                }
            }
            if (acquired) return
            // 必须在锁外等：持锁等待的话释放方拿不到锁，双方一起卡死
            changes.first { it != observed }
        }
    }

    suspend fun release() {
        lock.withLock { if (active > 0) active-- }
        notifyLimitChanged()
    }

    /** 取号执行，无论成功失败都归还名额。 */
    suspend fun <T> withSlot(block: suspend () -> T): T {
        acquire()
        try {
            return block()
        } finally {
            withContext(NonCancellable) { release() }
        }
    }
}
