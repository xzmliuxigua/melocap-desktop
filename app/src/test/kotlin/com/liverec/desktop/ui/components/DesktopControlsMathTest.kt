package com.liverec.desktop.ui.components

import com.liverec.desktop.data.DANMAKU_OFF
import com.liverec.desktop.data.SEGMENT_INHERIT
import com.liverec.desktop.data.SWITCH_ON
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.ui.screens.compactDisplayBadgesOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopControlsMathTest {

    @Test
    fun `resolveSegmentedIndex clamps out-of-range and empty indices safely`() {
        assertEquals(0, resolveSegmentedIndex(size = 0, rawIndex = -1))
        assertEquals(0, resolveSegmentedIndex(size = 4, rawIndex = -1))
        assertEquals(0, resolveSegmentedIndex(size = 4, rawIndex = 0))
        assertEquals(2, resolveSegmentedIndex(size = 4, rawIndex = 2))
        assertEquals(3, resolveSegmentedIndex(size = 4, rawIndex = 99))
    }

    @Test
    fun `empty dropdown cannot open an empty menu`() {
        assertFalse(canOpenDropdown(emptyList<Any>(), enabled = true))
        assertFalse(canOpenDropdown(listOf("A"), enabled = false))
        assertTrue(canOpenDropdown(listOf("A"), enabled = true))
    }

    @Test
    fun `isDrillForwardTransition identifies push vs pop transitions`() {
        assertTrue(isDrillForwardTransition(fromOpen = false, toOpen = true))
        assertFalse(isDrillForwardTransition(fromOpen = true, toOpen = false))
        assertFalse(isDrillForwardTransition(fromOpen = false, toOpen = false))
    }

    @Test
    fun `compactDisplayBadgesOf collapses pure defaults and highlights overrides`() {
        val defaultStreamer = Streamer(
            id = "1",
            platform = PlatformId.BILIBILI,
            roomInput = "123",
            roomId = "123",
            segmentMinutes = SEGMENT_INHERIT,
        )
        val defaultBadges = compactDisplayBadgesOf(defaultStreamer)
        assertEquals(listOf("自动录 · 默认策略"), defaultBadges.map { it.text })

        val customStreamer = defaultStreamer.copy(
            autoRecord = false,
            segmentMinutes = 60,
            recordDanmaku = DANMAKU_OFF,
            autoConvertToMp4 = SWITCH_ON,
            keepForever = true,
        )
        val customBadges = compactDisplayBadgesOf(customStreamer)
        assertEquals(
            listOf("永久保留", "仅检测提醒", "60m分段", "弹幕:关", "自动转MP4"),
            customBadges.map { it.text },
        )
    }
}
