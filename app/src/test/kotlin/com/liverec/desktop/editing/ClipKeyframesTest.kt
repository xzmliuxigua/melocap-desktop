package com.liverec.desktop.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipKeyframesTest {

    @Test
    fun `evaluate supports 0 1 and multi-point interpolation with all easings`() {
        assertEquals(1.5f, ClipKeyframes.EMPTY.evaluate(KeyframeProperty.SCALE, 500L, 1.5f), 1e-4f)

        val single = ClipKeyframes.EMPTY.withPoint(KeyframeProperty.SCALE, 1000L, 2.0f)
        assertEquals(2.0f, single.evaluate(KeyframeProperty.SCALE, 0L, 1.0f), 1e-4f)
        assertEquals(2.0f, single.evaluate(KeyframeProperty.SCALE, 5000L, 1.0f), 1e-4f)

        val linear = ClipKeyframes.EMPTY
            .withPoint(KeyframeProperty.OPACITY, 1_000L, 0.0f, KeyframeEasing.LINEAR)
            .withPoint(KeyframeProperty.OPACITY, 3_000L, 1.0f, KeyframeEasing.LINEAR)
        assertEquals(0.0f, linear.evaluate(KeyframeProperty.OPACITY, 500L, 0.5f), 1e-4f)
        assertEquals(0.5f, linear.evaluate(KeyframeProperty.OPACITY, 2_000L, 0.5f), 1e-4f)
        assertEquals(1.0f, linear.evaluate(KeyframeProperty.OPACITY, 4_000L, 0.5f), 1e-4f)

        val easeIn = ClipKeyframes.EMPTY
            .withPoint(KeyframeProperty.OPACITY, 0L, 0f, KeyframeEasing.EASE_IN)
            .withPoint(KeyframeProperty.OPACITY, 1_000L, 1f)
        assertEquals(0.25f, easeIn.evaluate(KeyframeProperty.OPACITY, 500L, 1f), 1e-4f)

        val easeOut = ClipKeyframes.EMPTY
            .withPoint(KeyframeProperty.OPACITY, 0L, 0f, KeyframeEasing.EASE_OUT)
            .withPoint(KeyframeProperty.OPACITY, 1_000L, 1f)
        assertEquals(0.75f, easeOut.evaluate(KeyframeProperty.OPACITY, 500L, 1f), 1e-4f)

        val easeInOut = ClipKeyframes.EMPTY
            .withPoint(KeyframeProperty.OPACITY, 0L, 0f, KeyframeEasing.EASE_IN_OUT)
            .withPoint(KeyframeProperty.OPACITY, 1_000L, 1f)
        assertEquals(0.5f, easeInOut.evaluate(KeyframeProperty.OPACITY, 500L, 1f), 1e-4f)
        assertTrue(easeInOut.evaluate(KeyframeProperty.OPACITY, 250L, 1f) < 0.25f)
    }

    @Test
    fun `splitAt and trimRange preserve exact boundary values`() {
        val kf = ClipKeyframes.EMPTY
            .withPoint(KeyframeProperty.SCALE, 0L, 1.0f, KeyframeEasing.LINEAR)
            .withPoint(KeyframeProperty.SCALE, 4_000L, 2.0f, KeyframeEasing.LINEAR)

        val (left, right) = kf.splitAt(1_000L, 4_000L)
        assertEquals(1.25f, left.evaluate(KeyframeProperty.SCALE, 1_000L, 1f), 1e-4f)
        assertEquals(1.25f, right.evaluate(KeyframeProperty.SCALE, 0L, 1f), 1e-4f)
        assertEquals(2.0f, right.evaluate(KeyframeProperty.SCALE, 3_000L, 1f), 1e-4f)

        val trimmed = kf.trimRange(1_000L, 2_000L)
        assertEquals(1.25f, trimmed.evaluate(KeyframeProperty.SCALE, 0L, 1f), 1e-4f)
        assertEquals(1.75f, trimmed.evaluate(KeyframeProperty.SCALE, 2_000L, 1f), 1e-4f)
    }

    @Test
    fun `hasNonZeroVolume prevents muting when base volume is zero but keyframes rise`() {
        assertFalse(ClipKeyframes.EMPTY.hasNonZeroVolume(0f))
        val rising = ClipKeyframes.EMPTY
            .withPoint(KeyframeProperty.VOLUME, 0L, 0f)
            .withPoint(KeyframeProperty.VOLUME, 1_000L, 1.2f)
        assertTrue(rising.hasNonZeroVolume(0f))
    }

    @Test
    fun `ffmpeg scalar expression uses strict half-open intervals without between doubling`() {
        val pts = listOf(
            KeyframePoint(0L, 1.0f, KeyframeEasing.LINEAR),
            KeyframePoint(2_000L, 2.0f, KeyframeEasing.EASE_IN_OUT),
            KeyframePoint(4_000L, 1.0f, KeyframeEasing.LINEAR),
        )
        val expr = KeyframeFfmpegCompiler.buildScalarExpression(pts, fallback = 1.0f, timeVar = "t")
        assertFalse("不得使用闭区间 between 防止边界值翻倍", expr.contains("between("))
        assertTrue(expr.contains("lt(t,0)"))
        assertTrue(expr.contains("gte(t,0)*lt(t,2)"))
        assertTrue(expr.contains("gte(t,2)*lt(t,4)"))
        assertTrue(expr.contains("gte(t,4)"))

        // JSON 往返
        val kf = ClipKeyframes(mapOf(KeyframeProperty.SCALE to pts))
        val json = encodeKeyframes(kf)
        assertNotNull(json)
        val decoded = decodeKeyframes(json)
        assertEquals(3, decoded.points(KeyframeProperty.SCALE).size)
        assertEquals(KeyframeEasing.EASE_IN_OUT, decoded.points(KeyframeProperty.SCALE)[1].easing)
    }
}
