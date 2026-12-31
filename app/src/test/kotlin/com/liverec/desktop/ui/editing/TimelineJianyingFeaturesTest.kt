package com.liverec.desktop.ui.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineJianyingFeaturesTest {

    @Test
    fun `rulerSubdivisions 在高倍率缩放下提供亚秒细刻度`() {
        assertEquals(10, TimelineMetrics.rulerSubdivisions(pxPerSecond = 140f, stepSeconds = 1))
        assertEquals(5, TimelineMetrics.rulerSubdivisions(pxPerSecond = 80f, stepSeconds = 1))
        assertEquals(2, TimelineMetrics.rulerSubdivisions(pxPerSecond = 24f, stepSeconds = 1))
        assertEquals(4, TimelineMetrics.rulerSubdivisions(pxPerSecond = 50f, stepSeconds = 2))
        assertEquals(5, TimelineMetrics.rulerSubdivisions(pxPerSecond = 20f, stepSeconds = 5))
    }

    @Test
    fun `formatPreciseTimecode 正确区分小时以内与跨小时格式`() {
        assertEquals("00:00.0", TimelineMetrics.formatPreciseTimecode(0L))
        assertEquals("01:23.5", TimelineMetrics.formatPreciseTimecode(83_460L))
        assertEquals("1:02:03.4", TimelineMetrics.formatPreciseTimecode(3_723_400L))
    }

    @Test
    fun `subtitleSnapTargets 正确赋予定位优先级（接缝与播放头优先于字幕边与弹幕峰值）`() {
        val targets = MagnetSnap.subtitleSnapTargets(
            seamsMillis = listOf(0L, 10_000L),
            playheadMs = 5_000L,
            otherSubtitleEdgesMs = listOf(5_015L, 8_000L),
            danmakuPeaksMs = listOf(5_020L, 15_000L),
        )
        val snapped = MagnetSnap.snapTargetsDetailed(
            edgeMillis = 5_010L,
            targets = targets,
            pxPerSecond = 24f,
        )
        assertTrue(snapped.snapped)
        assertEquals(5_000L, snapped.millis)
    }

    @Test
    fun `subtitleTrackHeightDp 按重叠子轨数稳步扩展且不超过上限`() {
        assertEquals(34f, subtitleTrackHeightDp(0).value, 0.01f)
        assertEquals(34f, subtitleTrackHeightDp(1).value, 0.01f)
        assertEquals(68f, subtitleTrackHeightDp(2).value, 0.01f)
        assertEquals(102f, subtitleTrackHeightDp(3).value, 0.01f)
        assertEquals(102f, subtitleTrackHeightDp(9).value, 0.01f)
    }
}
