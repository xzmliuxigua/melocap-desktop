package com.liverec.desktop.editing

import org.jetbrains.skia.Surface
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FancyTextRendererTest {

    @After
    fun tearDown() {
        FancyTextSkiaRenderer.clearCaches()
    }

    @Test
    fun `karaoke char timings stay contiguous and keep emoji grapheme clusters intact`() {
        val text = "你好世界 Hello! 👨‍👩‍👧‍👦 100%"
        val spans = computeKaraokeCharTimings(text, 1_000L, 4_000L)
        assertTrue(spans.isNotEmpty())
        assertEquals(1_000L, spans.first().startMs)
        assertEquals(4_000L, spans.last().endMs)
        assertEquals(text, spans.joinToString("") { it.text })
        assertTrue("家庭 Emoji 应保持完整字素不撕裂", spans.any { it.text == "👨‍👩‍👧‍👦" })
        for (i in 0 until spans.lastIndex) {
            assertEquals(spans[i].endMs, spans[i + 1].startMs)
        }
    }

    @Test
    fun `all 7 fancy text presets rasterize non-empty PNG and render karaoke at 0 50 100 percent`() {
        assertEquals(7, FancyTextPreset.entries.size)
        for (preset in FancyTextPreset.entries) {
            FancyTextSkiaRenderer.renderOverlayPng(
                text = "高能名场面 Test!",
                preset = preset,
                fontSizePx = 44f,
                primaryColorArgb = 0xFFFFFFFF.toInt(),
                bgAlpha = 0.55f,
                maxWidthPx = 960,
            ).use { rendered ->
                assertTrue("预设 $preset 宽高应大于 10", rendered.width > 10 && rendered.height > 10)
                assertTrue("预设 $preset PNG 字节流应非空", rendered.pngBytes.size > 100)
                // PNG 文件头魔数 89 50 4E 47
                assertEquals(0x89.toByte(), rendered.pngBytes[0])
                assertEquals(0x50.toByte(), rendered.pngBytes[1])
                assertEquals(0x4E.toByte(), rendered.pngBytes[2])
                assertEquals(0x47.toByte(), rendered.pngBytes[3])
            }
        }

        Surface.makeRasterN32Premul(640, 180).use { surface ->
            for (mode in KaraokeMode.entries) {
                for (progress in listOf(0f, 0.5f, 1f)) {
                    surface.canvas.clear(0)
                    FancyTextSkiaRenderer.renderKaraokeSubtitleToCanvas(
                        canvas = surface.canvas,
                        cueText = "今天直播太精彩了！",
                        translationText = "Today's stream is awesome!",
                        progress = progress,
                        mode = mode,
                        preset = FancyTextPreset.VARIETY_YELLOW,
                        fontSizePx = 36f,
                        primaryColorArgb = 0xFFFFFFFF.toInt(),
                        highlightColorArgb = 0xFFFFD600.toInt(),
                        bgAlpha = 0.45f,
                        canvasWidth = 640,
                        canvasHeight = 180,
                        yAnchorFraction = 0.5f,
                    )
                }
            }
        }
    }
}
