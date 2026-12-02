package com.liverec.desktop.ui.editing

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LatestScrubQueueTest {
    @Test fun `drag updates decode continuously and keep final position after release`() = runTest {
        val queue = LatestScrubQueue()
        val frames = mutableListOf<Long>()
        val consumer = backgroundScope.launch { queue.consume { delay(20); if (queue.isLatest(it)) frames += it } }
        queue.request(100)
        runCurrent(); advanceTimeBy(21); runCurrent()
        assertEquals(listOf(100L), frames)
        queue.request(200); queue.request(300); queue.request(400)
        runCurrent(); advanceTimeBy(21); runCurrent()
        assertEquals(listOf(100L, 400L), frames)
        assertTrue(queue.isLatest(400))
        consumer.cancelAndJoin()
    }

    @Test fun `obsolete decode never overwrites newer target and clear discards pending work`() = runTest {
        val queue = LatestScrubQueue()
        val frames = mutableListOf<Long>()
        backgroundScope.launch { queue.consume { delay(50); if (queue.isLatest(it)) frames += it } }
        queue.request(100); runCurrent()
        queue.request(900)
        advanceTimeBy(101); runCurrent()
        assertEquals(listOf(900L), frames)
        queue.request(1000); queue.clear()
        assertTrue(queue.isCleared())
        advanceTimeBy(100); runCurrent()
        assertEquals(listOf(900L), frames)
    }

    @Test fun `continuous drag renders intermediate frames and skips extra coalesce wait between back-to-back targets`() = runTest {
        val queue = LatestScrubQueue()
        val started = mutableListOf<Pair<Long, Long>>()
        val rendered = mutableListOf<Long>()
        val consumer = backgroundScope.launch {
            queue.consume(coalesceMillis = 60L) { target ->
                started += target to currentTime
                delay(100L)
                if (!queue.isCleared()) {
                    rendered += target
                }
            }
        }

        // t=0 发起首次拖动，等待 60ms 初始合并窗口
        queue.request(100L)
        runCurrent()
        advanceTimeBy(30L)
        queue.request(200L)
        advanceTimeBy(30L)
        runCurrent()

        // t=60 应该开始解码合并后的 200L
        assertEquals(listOf(200L to 60L), started)

        // 在解码 200L（耗时 100ms）期间持续拖动，推进到 500L
        advanceTimeBy(40L)
        queue.request(350L)
        advanceTimeBy(40L)
        queue.request(500L)

        // t=160 解完 200L：不仅 200L 正常上屏（拖动不冻结），而且应零延迟立刻开解 500L（不等第二个 60ms）
        advanceTimeBy(20L)
        runCurrent()
        assertEquals(listOf(200L), rendered)
        assertEquals(listOf(200L to 60L, 500L to 160L), started)

        // t=260 解完 500L，最终停靠帧准确落地
        advanceTimeBy(100L)
        runCurrent()
        assertEquals(listOf(200L, 500L), rendered)
        assertFalse(queue.isCleared())
        consumer.cancelAndJoin()
    }

    @Test fun `immediate request wakes sleeping coalesce window without waiting full delay`() = runTest {
        val queue = LatestScrubQueue()
        val started = mutableListOf<Pair<Long, Long>>()
        val consumer = backgroundScope.launch {
            queue.consume(coalesceMillis = 90L) { target ->
                started += target to currentTime
            }
        }

        queue.request(100L, immediate = false)
        runCurrent()
        advanceTimeBy(15L)
        // 松手触发 immediate 请求，应在 t=15 立即唤醒解码，而非等到 t=90
        queue.request(750L, immediate = true)
        runCurrent()

        assertEquals(listOf(750L to 15L), started)
        consumer.cancelAndJoin()
    }
}
