package com.liverec.desktop.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoSubtitleFormatTest {

    private fun cue(start: Long, end: Long, src: String, dst: String = "") =
        SubtitleBridge.Cue(startMillis = start, endMillis = end, source = src, translation = dst)

    @Test
    fun `单语字幕不输出空的第二行`() {
        val srt = AutoSubtitleService.formatSrt(listOf(cue(0L, 2_400L, "你好")))
        assertEquals("1\n00:00:00,000 --> 00:00:02,400\n你好\n\n", srt)
    }

    @Test
    fun `双语时原文在上译文在下`() {
        val srt = AutoSubtitleService.formatSrt(listOf(cue(1_000L, 3_000L, "hello", "你好")))
        assertTrue(srt.contains("hello\n你好\n"))
    }

    @Test
    fun `编号从 1 开始连续`() {
        val srt = AutoSubtitleService.formatSrt(
            listOf(cue(0L, 1_000L, "a"), cue(1_000L, 2_000L, "b"), cue(2_000L, 3_000L, "c")),
        )
        assertTrue(srt.startsWith("1\n"))
        assertTrue(srt.contains("\n2\n"))
        assertTrue(srt.contains("\n3\n"))
    }

    @Test
    fun `时间码超过一小时也正确`() {
        val srt = AutoSubtitleService.formatSrt(listOf(cue(3_723_456L, 3_724_000L, "x")))
        assertTrue(srt.contains("01:02:03,456 --> 01:02:04,000"))
    }

    @Test
    fun `空字幕列表生成空串`() {
        assertEquals("", AutoSubtitleService.formatSrt(emptyList()))
    }

    @Test
    fun `毫秒不足三位时补零`() {
        val srt = AutoSubtitleService.formatSrt(listOf(cue(5L, 7L, "x")))
        assertTrue(srt.contains("00:00:00,005 --> 00:00:00,007"))
    }
}
