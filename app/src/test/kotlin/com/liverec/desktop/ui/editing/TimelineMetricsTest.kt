package com.liverec.desktop.ui.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineMetricsTest {
    @Test
    fun `缩放两端夹在 4 与 160`() {
        assertEquals(4f, TimelineMetrics.pxPerSecondForZoom(0f), 0.001f)
        assertEquals(160f, TimelineMetrics.pxPerSecondForZoom(1f), 0.001f)
        assertEquals(160f, TimelineMetrics.pxPerSecondForZoom(2f), 0.001f)
    }

    @Test
    fun `缩放映射可逆`() {
        for (px in listOf(4f, 12f, 24f, 60f, 160f)) {
            val zoom = TimelineMetrics.zoomForPxPerSecond(px)
            assertEquals(px, TimelineMetrics.pxPerSecondForZoom(zoom), 0.01f)
        }
    }

    @Test
    fun `默认缩放对应 24 像素每秒`() {
        val zoom = TimelineMetrics.zoomForPxPerSecond(TimelineMetrics.DEFAULT_PX_PER_SECOND)
        assertEquals(24f, TimelineMetrics.pxPerSecondForZoom(zoom), 0.01f)
    }

    @Test
    fun `适配把总时长铺满可视宽度`() {
        assertEquals(50f, TimelineMetrics.fitPxPerSecond(20_000L, 1000f), 0.01f)
        assertEquals(TimelineMetrics.MIN_PX_PER_SECOND, TimelineMetrics.fitPxPerSecond(600_000L, 1000f), 0.01f)
        assertEquals(160f, TimelineMetrics.fitPxPerSecond(1000L, 1000f), 0.01f)
    }

    @Test
    fun `空项目适配回默认值`() {
        assertEquals(TimelineMetrics.DEFAULT_PX_PER_SECOND, TimelineMetrics.fitPxPerSecond(0L, 1000f), 0.01f)
    }

    @Test
    fun `刻度步长随密度变大`() {
        assertEquals(1, TimelineMetrics.rulerStepSeconds(160f))
        assertEquals(5, TimelineMetrics.rulerStepSeconds(24f))
        assertEquals(10, TimelineMetrics.rulerStepSeconds(10f))
        assertEquals(30, TimelineMetrics.rulerStepSeconds(4f))
    }

    @Test
    fun `像素与毫秒互为逆运算`() {
        assertEquals(120f, TimelineMetrics.xForTime(5_000L, 24f), 0.01f)
        assertEquals(5_000L, TimelineMetrics.timeForX(120f, 24f))
    }

    @Test
    fun `负坐标夹到零`() {
        assertEquals(0L, TimelineMetrics.timeForX(-40f, 24f))
        assertEquals(0f, TimelineMetrics.xForTime(-100L, 24f), 0.001f)
    }

    @Test
    fun `吸附命中阈值内的最近边界`() {
        val candidates = listOf(0L, 8_000L, 16_000L)
        // 24px/s 下 6px ≈ 250ms
        assertEquals(8_000L, TimelineMetrics.snapTime(8_100L, candidates, 24f))
        assertEquals(8_000L, TimelineMetrics.snapTime(7_900L, candidates, 24f))
    }

    @Test
    fun `超出阈值不吸附`() {
        assertEquals(7_000L, TimelineMetrics.snapTime(7_000L, listOf(0L, 8_000L), 24f))
    }

    @Test
    fun `吸附结果不为负`() {
        assertEquals(0L, TimelineMetrics.snapTime(50L, listOf(-500L), 24f))
    }

    @Test
    fun `时间码按分秒格式化`() {
        assertEquals("00:00", TimelineMetrics.formatRulerLabel(0L))
        assertEquals("01:05", TimelineMetrics.formatRulerLabel(65_000L))
        assertEquals("90:00", TimelineMetrics.formatRulerLabel(5_400_000L))
    }

    @Test
    fun `半秒片段在最小缩放下仍有正宽度`() {
        val width = TimelineMetrics.xForTime(500L, TimelineMetrics.MIN_PX_PER_SECOND)
        assertTrue(width > 0f)
        assertTrue(TimelineMetrics.MIN_HIT_WIDTH_DP >= 8f)
    }

    @Test
    fun `单片段拖动始终返回插槽0且指示线在起点`() {
        val homeX = floatArrayOf(2f)
        val widths = listOf(100f)
        val target = TimelineMetrics.calculateDropTarget(homeX, widths, 0, 50f, gapPx = 2f, insetPx = 2f)
        assertEquals(0, target.slotIndex)
        assertEquals(2f, target.indicatorX, 0.01f)
    }

    @Test
    fun `3段拖动第1段跨过第2段中心返回插槽1`() {
        // 段0: 0..800 (center 400), 段1: 802..1202 (center 1002), 段2: 1204..1604 (center 1404)
        val homeX = floatArrayOf(0f, 802f, 1204f)
        val widths = listOf(800f, 400f, 400f)
        // 拖动第0段向右 650px: center = 400 + 650 = 1050 > 1002
        val target = TimelineMetrics.calculateDropTarget(homeX, widths, 0, 650f, gapPx = 2f, insetPx = 0f)
        assertEquals(1, target.slotIndex)
        // 插在段1与段2之间: 802 + 400 + 1 = 1203
        assertEquals(1203f, target.indicatorX, 0.01f)
    }

    @Test
    fun `3段拖动第1段跨过第3段中心返回插槽2`() {
        val homeX = floatArrayOf(0f, 802f, 1204f)
        val widths = listOf(800f, 400f, 400f)
        // 拖动第0段向右 1100px: center = 400 + 1100 = 1500 > 1404
        val target = TimelineMetrics.calculateDropTarget(homeX, widths, 0, 1100f, gapPx = 2f, insetPx = 0f)
        assertEquals(2, target.slotIndex)
        // 插在最后: 1204 + 400 + 1 = 1605
        assertEquals(1605f, target.indicatorX, 0.01f)
    }

    @Test
    fun `3段拖动第3段向左跨过第2段中心返回插槽1`() {
        val homeX = floatArrayOf(0f, 802f, 1204f)
        val widths = listOf(800f, 400f, 400f)
        // 第2段 center = 1404. 跨过段1 center (1002) 但在段0 center (400) 之右:
        // dx = -500 -> center = 1404 - 500 = 904. (400 < 904 < 1002)
        val target = TimelineMetrics.calculateDropTarget(homeX, widths, 2, -500f, gapPx = 2f, insetPx = 0f)
        assertEquals(1, target.slotIndex)
        // 插在段0与段1之间: 0 + 800 + 1 = 801
        assertEquals(801f, target.indicatorX, 0.01f)
    }

    @Test
    fun `3段拖动第3段向左跨过第1段中心返回插槽0`() {
        val homeX = floatArrayOf(0f, 802f, 1204f)
        val widths = listOf(800f, 400f, 400f)
        // dx = -1100 -> center = 1404 - 1100 = 304 < 400
        val target = TimelineMetrics.calculateDropTarget(homeX, widths, 2, -1100f, gapPx = 2f, insetPx = 0f)
        assertEquals(0, target.slotIndex)
        assertEquals(0f, target.indicatorX, 0.01f)
    }
}
