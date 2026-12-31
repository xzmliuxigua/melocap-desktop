package com.liverec.desktop.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * 并发闸门。
 *
 * 这个类的错误全是**安静的**：多放一个任务进去不会报错，只是磁盘和 CPU 被同时挤爆；
 * 少放一个会表现为「队列卡住不动」；忘记释放则是运行一段时间后永久卡死。
 * 下面每条都钉一个。
 */
class ConcurrencyGateTest {

    @Test
    fun `limit 1 时第二个任务必须排队`() = runBlocking {
        val gate = ConcurrencyGate { 1 }
        val firstHolds = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val secondEntered = AtomicInteger(0)

        val first = launch {
            gate.withSlot {
                firstHolds.complete(Unit)
                releaseFirst.await()
            }
        }
        firstHolds.await()

        val second = launch {
            gate.withSlot { secondEntered.incrementAndGet() }
        }

        // 第一个还占着名额时，第二个必须进不去
        delay(150)
        assertEquals(0, secondEntered.get())
        assertEquals(1, gate.activeCount)

        releaseFirst.complete(Unit)
        withTimeout(5_000) { second.join() }
        assertEquals(1, secondEntered.get())
        first.join()
        assertEquals(0, gate.activeCount)
    }

    @Test
    fun `调大额度后排队的任务立刻放行`() = runBlocking {
        var limit = 1
        val gate = ConcurrencyGate { limit }
        val releaseHold = CompletableDeferred<Unit>()
        val firstHolds = CompletableDeferred<Unit>()
        val secondEntered = AtomicInteger(0)

        val first = launch {
            gate.withSlot {
                firstHolds.complete(Unit)
                releaseHold.await()
            }
        }
        firstHolds.await()

        val second = launch { gate.withSlot { secondEntered.incrementAndGet() } }
        delay(150)
        assertEquals(0, secondEntered.get())

        // 用户在设置里把「同时转换路数」从 1 改成 3
        limit = 3
        // 正在跑的那个任务不会重新取号，所以这里需要一次释放来唤醒等待者
        releaseHold.complete(Unit)
        withTimeout(5_000) { second.join() }
        assertEquals(1, secondEntered.get())
        first.join()
    }

    @Test
    fun `异常也要归还名额`() = runBlocking {
        val gate = ConcurrencyGate { 1 }
        val failed = async {
            runCatching {
                gate.withSlot<Unit> { throw IllegalStateException("模拟 FFmpeg 失败") }
            }
        }
        withTimeout(5_000) { failed.await() }
        assertEquals(0, gate.activeCount)

        // 名额已归还，下一个能立刻进去
        val entered = CompletableDeferred<Unit>()
        withTimeout(5_000) {
            gate.withSlot { entered.complete(Unit) }
        }
        assertTrue(entered.isCompleted)
        assertEquals(0, gate.activeCount)
    }

    @Test
    fun `并发上限不被突破`() = runBlocking {
        val gate = ConcurrencyGate { 3 }
        val peak = AtomicInteger(0)
        val live = AtomicInteger(0)

        val jobs = (1..24).map {
            launch {
                gate.withSlot {
                    val now = live.incrementAndGet()
                    peak.updateAndGet { p -> maxOf(p, now) }
                    delay(20)
                    live.decrementAndGet()
                }
            }
        }
        jobs.forEach { withTimeout(10_000) { it.join() } }

        assertTrue("峰值 ${peak.get()} 超过了上限 3", peak.get() <= 3)
        assertEquals(0, gate.activeCount)
    }
}
