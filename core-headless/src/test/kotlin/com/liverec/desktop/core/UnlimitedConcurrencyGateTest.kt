package com.liverec.desktop.core

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UnlimitedConcurrencyGateTest {
    @Test fun `unlimited admits more than previous upper bounds and releases every slot`() = runTest {
        val gate = ConcurrencyGate { 0 }
        val hold = CompletableDeferred<Unit>()
        val jobs = List(24) { launch { gate.withSlot { hold.await() } } }
        runCurrent()
        assertEquals(24, gate.activeCount)
        hold.complete(Unit)
        jobs.joinAll()
        assertEquals(0, gate.activeCount)
    }

    @Test fun `cancelling running and waiting jobs does not leak slots`() = runTest {
        val gate = ConcurrencyGate { 1 }
        val first = launch { gate.withSlot { awaitCancellation() } }
        val waiter = launch { gate.withSlot { fail("must wait") } }
        runCurrent()
        waiter.cancelAndJoin()
        first.cancelAndJoin()
        assertEquals(0, gate.activeCount)
        gate.withSlot { assertEquals(1, gate.activeCount) }
        assertEquals(0, gate.activeCount)
    }
    @Test fun `switching to unlimited wakes all waiters without completing running work`() = runTest {
        var limit = 1
        val gate = ConcurrencyGate { limit }
        val hold = CompletableDeferred<Unit>()
        val jobs = List(12) { launch { gate.withSlot { hold.await() } } }
        runCurrent()
        assertEquals(1, gate.activeCount)
        limit = 0
        gate.notifyLimitChanged()
        runCurrent()
        assertEquals(12, gate.activeCount)
        limit = 2
        gate.notifyLimitChanged()
        val extra = launch { gate.withSlot { } }
        runCurrent()
        assertFalse(extra.isCompleted)
        hold.complete(Unit)
        jobs.joinAll()
        extra.join()
        assertEquals(0, gate.activeCount)
    }
}
