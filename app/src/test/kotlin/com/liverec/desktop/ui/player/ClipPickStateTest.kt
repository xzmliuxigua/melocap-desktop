package com.liverec.desktop.ui.player

import com.liverec.desktop.editing.ClipRange
import org.junit.Assert.*
import org.junit.Test

class ClipPickStateTest {

    @Test
    fun `first mark sets pendingStart`() {
        val state = ClipPickState()
        val s1 = state.markedAt(5000L)
        assertEquals(5000L, s1.pendingStart)
        assertTrue(s1.ranges.isEmpty())
        assertNull(s1.message)
    }

    @Test
    fun `second mark creates ClipRange if valid`() {
        val s1 = ClipPickState().markedAt(2000L)
        val s2 = s1.markedAt(8000L)
        assertNull(s2.pendingStart)
        assertEquals(1, s2.ranges.size)
        assertEquals(2000L, s2.ranges[0].startMillis)
        assertEquals(8000L, s2.ranges[0].endMillis)
        assertNull(s2.message)
    }

    @Test
    fun `second mark earlier than start is rejected with message`() {
        val s1 = ClipPickState().markedAt(5000L)
        val s2 = s1.markedAt(3000L)
        assertEquals(5000L, s2.pendingStart)
        assertTrue(s2.ranges.isEmpty())
        assertNotNull(s2.message)
    }

    @Test
    fun `second mark less than min clip duration is rejected`() {
        val s1 = ClipPickState().markedAt(5000L)
        val s2 = s1.markedAt(5500L)
        assertEquals(5000L, s2.pendingStart)
        assertTrue(s2.ranges.isEmpty())
        assertNotNull(s2.message)
    }

    @Test
    fun `undone clears pending start first if present`() {
        val s1 = ClipPickState(ranges = listOf(ClipRange(1000, 3000)), pendingStart = 5000)
        val s2 = s1.undone()
        assertNull(s2.pendingStart)
        assertEquals(1, s2.ranges.size)
    }

    @Test
    fun `undone drops last range if no pending start`() {
        val s1 = ClipPickState(ranges = listOf(ClipRange(1000, 3000), ClipRange(4000, 6000)))
        val s2 = s1.undone()
        assertEquals(1, s2.ranges.size)
        assertEquals(1000L, s2.ranges[0].startMillis)
    }

    @Test
    fun `removeAt removes specific range index`() {
        val s1 = ClipPickState(ranges = listOf(ClipRange(1000, 2000), ClipRange(3000, 4000), ClipRange(5000, 6000)))
        val s2 = s1.removeAt(1)
        assertEquals(2, s2.ranges.size)
        assertEquals(1000L, s2.ranges[0].startMillis)
        assertEquals(5000L, s2.ranges[1].startMillis)
    }

    @Test
    fun `finish without ranges fails with message`() {
        var called = false
        val s = ClipPickState().finish { called = true }
        assertFalse(called)
        assertNotNull(s.message)
    }

    @Test
    fun `finish with ranges invokes onDone`() {
        var result: List<ClipRange>? = null
        val initial = ClipPickState(ranges = listOf(ClipRange(1000, 3000)))
        val s = initial.finish { result = it }
        assertNotNull(result)
        assertEquals(1, result?.size)
        assertNull(s.message)
    }
}
