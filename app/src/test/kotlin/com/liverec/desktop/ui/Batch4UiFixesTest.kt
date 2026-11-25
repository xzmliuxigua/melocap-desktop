package com.liverec.desktop.ui

import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.ui.alert.LiveAlertPopupManager
import com.liverec.desktop.ui.components.buildInspectorDensityBuckets
import com.liverec.desktop.ui.components.findDanmakuIndexForBucket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Insets
import java.awt.Rectangle
import java.util.Locale

class Batch4UiFixesTest {

    @Test
    fun `PlatformFilter 覆盖全八大平台并按固定顺序过滤`() {
        assertEquals(PlatformId.entries.toSet(), PLATFORM_TAB_ORDER.toSet())
        assertEquals(8, PLATFORM_TAB_ORDER.size)

        val emptyTabs = platformTabsOf(emptyMap(), 0)
        assertEquals(1, emptyTabs.size)
        assertNull(emptyTabs[0].platform)
        assertEquals("全部", emptyTabs[0].label)
        assertEquals(0, emptyTabs[0].count)

        val tabs = platformTabsOf(
            counts = mapOf(
                PlatformId.CHANNELS to 2,
                PlatformId.BILIBILI to 3,
                PlatformId.DOUYIN to 0,
            ),
            totalCount = 6,
        )
        assertEquals(listOf(null, PlatformId.BILIBILI, PlatformId.CHANNELS), tabs.map { it.platform })
        assertEquals(6, tabs.first().count)

        assertEquals(PlatformId.BILIBILI, resolveSelectedPlatform(tabs, PlatformId.BILIBILI))
        assertNull("选中平台被删空后应自动回退到「全部」", resolveSelectedPlatform(tabs, PlatformId.DOUYIN))
    }

    @Test
    fun `LiveAlertPopupManager calculateToastBounds 按栈序向上错开且不越出顶栏`() {
        val screen = Rectangle(0, 0, 1920, 1080)
        val insets = Insets(30, 0, 48, 0)

        val b0 = LiveAlertPopupManager.calculateToastBounds(screen, insets, stackIndex = 0)
        val b1 = LiveAlertPopupManager.calculateToastBounds(screen, insets, stackIndex = 1)
        val b2 = LiveAlertPopupManager.calculateToastBounds(screen, insets, stackIndex = 2)

        assertEquals(b0.x, b1.x)
        assertEquals(138 + 10, b0.y - b1.y)
        assertEquals(138 + 10, b1.y - b2.y)

        val bClamp = LiveAlertPopupManager.calculateToastBounds(screen, insets, stackIndex = 50)
        assertEquals(screen.y + insets.top + 16, bClamp.y)
    }

    @Test
    fun `DanmakuInspectorDialog 支持超两小时弹幕无截断分桶与索引定位`() {
        assertTrue(buildInspectorDensityBuckets(emptyList()).isEmpty())

        val timestamps = listOf(
            0L,
            5_000L,
            61L * 60_000L,
            180L * 60_000L,
            240L * 60_000L,
        )
        val buckets = buildInspectorDensityBuckets(timestamps, maxBuckets = 120)
        assertEquals(120, buckets.size)
        assertEquals(241L * 60_000L, buckets.last().endMillis)
        assertEquals(1, buckets.last().count)

        assertEquals(0, findDanmakuIndexForBucket(timestamps, buckets.first()))
        assertEquals(4, findDanmakuIndexForBucket(timestamps, buckets.last()))

        // 对没有直接落入的空桶，回退到首个 >= startMillis 的位置
        val middleEmptyBucket = buckets.first { it.startMillis > 62L * 60_000L && it.count == 0 }
        assertEquals(3, findDanmakuIndexForBucket(timestamps, middleEmptyBucket))
    }

    @Test
    fun `Format 在非英语 Locale 下保持 ASCII 格式化与负数钳位`() {
        val original = Locale.getDefault()
        try {
            for (locale in listOf(Locale.GERMANY, Locale.forLanguageTag("ar-EG"))) {
                Locale.setDefault(locale)
                assertEquals("0 秒", Format.formatDuration(-5_000L))
                assertEquals("1 小时 2 分", Format.formatDuration(3_720_000L))
                assertEquals("00:00:00", Format.formatClock(-1L))
                assertEquals("01:01:05", Format.formatClock(3_665_000L))
            }
        } finally {
            Locale.setDefault(original)
        }
    }
}
