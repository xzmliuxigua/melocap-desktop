package com.liverec.desktop.ui.player

import org.junit.Assert.*
import org.junit.Test

class TimelineGeometryTest {

    @Test
    fun `layoutTimeline with empty spans or zero totalMillis returns empty`() {
        assertTrue(layoutTimeline(emptyList(), 10_000L, 500f).isEmpty())
        assertTrue(layoutTimeline(listOf(TimelineSpan(0, 1000)), 0L, 500f).isEmpty())
        assertTrue(layoutTimeline(listOf(TimelineSpan(0, 1000)), 10_000L, 0f).isEmpty())
    }

    @Test
    fun `layoutTimeline proportionally maps spans across width`() {
        val spans = listOf(
            TimelineSpan(0, 2500),
            TimelineSpan(5000, 10000),
        )
        val rects = layoutTimeline(spans, 10_000L, 1000f)
        assertEquals(2, rects.size)

        // 第 1 段：0 ~ 25% -> 0 ~ 250px
        assertEquals(0, rects[0].index)
        assertEquals(0f, rects[0].leftPx, 0.01f)
        assertEquals(250f, rects[0].rightPx, 0.01f)
        assertEquals(250f, rects[0].widthPx, 0.01f)

        // 第 2 段：50% ~ 100% -> 500 ~ 1000px
        assertEquals(1, rects[1].index)
        assertEquals(500f, rects[1].leftPx, 0.01f)
        assertEquals(1000f, rects[1].rightPx, 0.01f)
        assertEquals(500f, rects[1].widthPx, 0.01f)
    }

    @Test
    fun `timeAtX and xOfTime invert each other accurately`() {
        val totalMs = 60_000L
        val widthPx = 1200f

        val t = 15_000L
        val x = xOfTime(t, totalMs, widthPx)
        assertEquals(300f, x, 0.01f)

        val inverted = timeAtX(x, totalMs, widthPx)
        assertEquals(t, inverted)
    }

    @Test
    fun `timeAtX clamps out of bounds inputs`() {
        assertEquals(0L, timeAtX(-50f, 10_000L, 500f))
        assertEquals(10_000L, timeAtX(600f, 10_000L, 500f))
    }

    @Test
    fun `spanIndexAtTime identifies correct span index`() {
        val spans = listOf(
            TimelineSpan(1000, 3000),
            TimelineSpan(5000, 8000),
        )

        assertNull(spanIndexAtTime(spans, 500))
        assertEquals(0, spanIndexAtTime(spans, 1000))
        assertEquals(0, spanIndexAtTime(spans, 2000))
        assertNull(spanIndexAtTime(spans, 4000))
        assertEquals(1, spanIndexAtTime(spans, 5000))
        assertEquals(1, spanIndexAtTime(spans, 8000))
        assertNull(spanIndexAtTime(spans, 9000))
    }
}
