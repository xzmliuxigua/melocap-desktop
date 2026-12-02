package com.liverec.desktop.ui.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 片段块的「视觉宽」与「命中宽」是两件事。
 *
 * 视觉必须等比（0.5 秒在 4px/s 下就是 2px），但命中区不能跟着缩 ——
 * 否则窄片段点不中，两端的手柄还会被父级约束压成同一条线。
 */
class ClipHitGeometryTest {
    private val handle = 8f
    private val minHit = TimelineMetrics.MIN_HIT_WIDTH_DP

    @Test
    fun `宽片段命中区等于视觉宽`() {
        val g = TimelineMetrics.clipHitGeometry(
            visualLeftPx = 100f,
            visualWidthPx = 200f,
            minHitPx = minHit,
            handlePx = handle,
        )
        assertEquals(200f, g.hitWidthPx, 0.01f)
        assertEquals(100f, g.hitLeftPx, 0.01f)
    }

    @Test
    fun `窄片段命中区放宽到最小宽度并居中`() {
        val g = TimelineMetrics.clipHitGeometry(
            visualLeftPx = 50f,
            visualWidthPx = 2f,
            minHitPx = minHit,
            handlePx = handle,
        )
        assertEquals(minHit, g.hitWidthPx, 0.01f)
        // 视觉区间 50..52，中心 51；命中区 14 宽 ⟹ 44..58
        assertEquals(51f - minHit / 2f, g.hitLeftPx, 0.01f)
    }

    @Test
    fun `窄片段左右手柄不重叠`() {
        val g = TimelineMetrics.clipHitGeometry(
            visualLeftPx = 50f,
            visualWidthPx = 2f,
            minHitPx = minHit,
            handlePx = handle,
        )
        assertTrue(
            "左手柄右端 ${g.leftHandlePx + g.handleWidthPx} 必须不越过右手柄左端 ${g.rightHandlePx}",
            g.leftHandlePx + g.handleWidthPx <= g.rightHandlePx + 0.01f,
        )
    }

    @Test
    fun `宽片段手柄贴在命中区内侧两端`() {
        val g = TimelineMetrics.clipHitGeometry(
            visualLeftPx = 100f,
            visualWidthPx = 200f,
            minHitPx = minHit,
            handlePx = handle,
        )
        assertEquals(100f, g.leftHandlePx, 0.01f)
        assertEquals(100f + 200f - handle, g.rightHandlePx, 0.01f)
    }

    @Test
    fun `命中区恰好等于两手柄宽时手柄相接不重叠`() {
        val g = TimelineMetrics.clipHitGeometry(
            visualLeftPx = 0f,
            visualWidthPx = 16f,
            minHitPx = 16f,
            handlePx = handle,
        )
        assertEquals(0f, g.leftHandlePx, 0.01f)
        assertEquals(8f, g.rightHandlePx, 0.01f)
    }

    @Test
    fun `长片段中部的命中框与绘制块覆盖同一整个视口`() {
        val scroll = 1_152_000f
        val viewport = 720f
        val width = 2_304_000f
        val hit = TimelineMetrics.clipHitGeometry(0f, width, minHit, handle)
        val visible = TimelineMetrics.viewportSlice(hit.hitLeftPx, hit.hitWidthPx, scroll, viewport)
        val drawn = TimelineMetrics.clipBlockVisualSlice(0f, width, 2f, scroll, viewport)!!
        assertEquals(0f, visible.leftPx, 0f)
        assertEquals(viewport, visible.rightPx, 0f)
        assertEquals(drawn.screenLeftPx, visible.leftPx, 0f)
        assertEquals(drawn.clippedWidthPx, visible.widthPx, 0f)
    }

    @Test
    fun `仅预取或刚贴边的片段不会占据视口内的像素`() {
        val span = SegmentSpanPx(900f, 100f)
        assertTrue(0 in TimelineMetrics.visibleSegmentIndices(listOf(span), 1000f, 720f))
        assertEquals(0f, TimelineMetrics.viewportSlice(900f, 100f, 1000f, 720f).widthPx, 0f)
        assertNull(TimelineMetrics.clipBlockVisualSlice(900f, 100f, 0f, 1000f, 720f))
        val sliver = TimelineMetrics.clipBlockVisualSlice(1719f, 10f, 0f, 1000f, 720f)!!
        assertEquals(719f, sliver.screenLeftPx, 0f)
        assertEquals(1f, sliver.clippedWidthPx, 0f)
    }

    @Test
    fun `手柄宽度原样回传`() {
        val g = TimelineMetrics.clipHitGeometry(0f, 40f, minHit, handle)
        assertEquals(handle, g.handleWidthPx, 0.01f)
    }
}
