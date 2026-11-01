package com.liverec.desktop.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleStyleTest {

    @Test
    fun `default subtitle style has expected values`() {
        val s = SubtitleStyle.DEFAULT
        assertEquals(1, s.sizeIndex)
        assertEquals(0, s.colorIndex)
        assertEquals("&H00FFFFFF", s.assPrimaryColour)
        assertEquals(24, s.assFontSize)
        assertEquals(32, s.assMarginV)
    }

    @Test
    fun `style color mapping matches ASS BGR hex format`() {
        assertEquals("&H00FFFFFF", SubtitleStyle(colorIndex = 0).assPrimaryColour)
        assertEquals("&H0000FFFF", SubtitleStyle(colorIndex = 1).assPrimaryColour)
        assertEquals("&H00FFFF00", SubtitleStyle(colorIndex = 2).assPrimaryColour)
        assertEquals("&H0058D130", SubtitleStyle(colorIndex = 3).assPrimaryColour)
    }

    @Test
    fun `sliceCuesForClip shifts timestamps relative to clip start`() {
        val originalCues = listOf(
            SubtitleBridge.Cue(startMillis = 5_000L, endMillis = 8_000L, source = "Hello", translation = "你好"),
            SubtitleBridge.Cue(startMillis = 15_000L, endMillis = 20_000L, source = "World", translation = "世界"),
            SubtitleBridge.Cue(startMillis = 35_000L, endMillis = 40_000L, source = "Bye", translation = "再见"),
        )

        // Clip from 10s to 30s (duration 20s)
        val sliced = sliceCuesForClip(originalCues, startMillis = 10_000L, durationMillis = 20_000L)
        assertEquals(1, sliced.size)
        val cue = sliced.first()
        assertEquals("World", cue.source)
        assertEquals(5_000L, cue.startMillis) // 15s - 10s = 5s
        assertEquals(10_000L, cue.endMillis)  // 20s - 10s = 10s

        val srtText = formatSrt(sliced)
        assertTrue(srtText.contains("00:00:05,000 --> 00:00:10,000"))
        assertTrue(srtText.contains("World"))
        assertTrue(srtText.contains("世界"))
    }
}
