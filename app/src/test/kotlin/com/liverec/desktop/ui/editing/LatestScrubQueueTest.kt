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
        advanceTimeBy(100); runCurrent()
        assertEquals(listOf(900L), frames)
    }
}
