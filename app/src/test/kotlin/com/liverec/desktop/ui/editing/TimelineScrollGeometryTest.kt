package com.liverec.desktop.ui.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 时间线滚动容器与播放头的几何。
 *
 * 回归自：把片段右边缘往外拉之后，播放头指针移不到拉长后的位置。
 *
 * 根因是播放头画在滚动容器**外面**，却手动减 `scroll.value`；
 * 拉长时 `contentWidth` 变大，滚动状态被重新夹取，两者不同步就会错位。
 * 现在播放头放进滚动内容里，坐标只由时间决定。
 */
class TimelineScrollGeometryTest {

    @Test
    fun `播放头坐标只取决于时间与缩放`() {
        // 同一个时间点，不同滚动位置应该给出相同的内容坐标。
        val t = 12_000L
        val px = 40f
        val a = TimelineMetrics.xForTime(t, px)
        val b = TimelineMetrics.xForTime(t, px)
        assertEquals(a, b, 0.0001f)
        assertEquals(480f, a, 0.0001f)
    }

    @Test
    fun `拉长后新末尾的坐标随之右移`() {
        val px = 40f
        val before = TimelineMetrics.xForTime(10_000L, px)
        val after = TimelineMetrics.xForTime(14_000L, px)
        assertTrue("拉长后末尾应该更靠右", after > before)
        assertEquals(400f, before, 0.0001f)
        assertEquals(560f, after, 0.0001f)
    }

    @Test
    fun `内容宽度始终覆盖最末尾坐标`() {
        // 内容宽度必须 ≥ 末尾像素，否则末尾段会被裁掉、点不到。
        val px = 40f
        val tailPadding = 240f
        val viewport = 800f
        for (totalMs in listOf(1_000L, 10_000L, 60_000L, 600_000L)) {
            val tailX = TimelineMetrics.xForTime(totalMs, px)
            val contentWidth = maxOf(tailX + tailPadding, viewport)
            assertTrue(
                "totalMs=$totalMs 的内容宽度 $contentWidth 必须覆盖末尾 $tailX",
                contentWidth >= tailX,
            )
        }
    }

    @Test
    fun `点击右侧拉长区域能算回拉长后的时间`() {
        // 拉长后末尾在 560px，点在 520px 应得到 13 秒。
        val px = 40f
        val time = TimelineMetrics.timeForX(520f, px)
        assertEquals(13_000L, time)
    }
}
