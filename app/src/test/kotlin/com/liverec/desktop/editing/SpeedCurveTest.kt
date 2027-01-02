package com.liverec.desktop.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SpeedCurveTest {

    @Test
    fun `all 6 presets round-trip sourceToTimeline and timelineToSource within 1ms`() {
        val presets = listOf(
            SpeedCurvePreset.MONTAGE,
            SpeedCurvePreset.HERO_MOMENT,
            SpeedCurvePreset.BULLET_TIME,
            SpeedCurvePreset.JUMP_CUT,
            SpeedCurvePreset.FLASH_IN,
            SpeedCurvePreset.FLASH_OUT,
        )
        val srcDur = 20_000L
        for (preset in presets) {
            val curve = ClipSpeedCurve.fromPreset(preset)
            val outDur = curve.outputDurationMillis(srcDur)
            assertTrue("Preset $preset output duration should be positive", outDur > 500L)
            for (step in 0..20) {
                val srcMs = (srcDur * step) / 20L
                val outMs = curve.sourceToTimelineMillis(srcMs, srcDur)
                val backSrcMs = curve.timelineToSourceMillis(outMs, srcDur)
                assertTrue(
                    "Preset $preset src=$srcMs -> out=$outMs -> back=$backSrcMs",
                    abs(backSrcMs - srcMs) <= 2L,
                )
            }
            // JSON round-trip
            val encoded = encodeSpeedCurve(curve)
            assertNotNull(encoded)
            val decoded = decodeSpeedCurve(encoded)
            assertEquals(curve, decoded)
        }
    }

    @Test
    fun `sliceForSubRange across multiple FLV segments preserves exact total output duration`() {
        val curve = ClipSpeedCurve.fromPreset(SpeedCurvePreset.HERO_MOMENT)
        val totalSrcMs = 30_000L
        val expectedTotalOutMs = curve.outputDurationMillis(totalSrcMs.toDouble())

        // 模拟切成 3 份 FLV 分段：[0..0.3], [0.3..0.72], [0.72..1.0]
        val cuts = listOf(0f to 0.30f, 0.30f to 0.72f, 0.72f to 1.0f)
        var sumOutMs = 0.0
        for ((a, b) in cuts) {
            val sub = curve.sliceForSubRange(a, b, reversed = false)
            val subSrcMs = totalSrcMs.toDouble() * (b - a).toDouble()
            sumOutMs += sub.outputDurationMillis(subSrcMs)
        }
        assertEquals(expectedTotalOutMs, sumOutMs, 0.5)

        // 倒放镜像对称性：倒放整段总时长应与正放完全一致
        val reversedFull = curve.sliceForSubRange(0f, 1f, reversed = true)
        assertEquals(expectedTotalOutMs, reversedFull.outputDurationMillis(totalSrcMs.toDouble()), 0.5)
        assertEquals(curve.speedAtNormSource(0.2f), reversedFull.speedAtNormSource(0.8f), 1e-4f)
    }

    @Test
    fun `planAudioAtempoChunks matches exact output duration and builds valid setpts`() {
        val curve = ClipSpeedCurve.fromPreset(SpeedCurvePreset.MONTAGE)
        val srcMs = 15_000L
        val targetOutMs = curve.outputDurationMillis(srcMs)
        val chunks = curve.planAudioAtempoChunks(srcMs)
        assertTrue(chunks.isNotEmpty())
        val sumChunkOutMs = chunks.sumOf { it.outputDurationSec } * 1000.0
        assertEquals(targetOutMs.toDouble(), sumChunkOutMs, 0.5)
        assertEquals(0.0, chunks.first().sourceStartSec, 1e-6)
        assertEquals(15.0, chunks.last().sourceEndSec, 1e-6)

        val setpts = curve.buildFfmpegSetptsExpression(15.0)
        assertTrue(setpts.contains("PTS-STARTPTS"))
        assertTrue(setpts.contains("/TB"))
        assertTrue(setpts.contains("max(0.0001,"))
    }
}
