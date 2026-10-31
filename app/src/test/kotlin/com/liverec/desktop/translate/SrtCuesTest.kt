package com.liverec.desktop.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SrtCuesTest {

    @Test
    fun `解析标准双语 srt`() {
        val srt = """
            1
            00:00:01,500 --> 00:00:03,000
            你好
            Hello

            2
            00:00:04,000 --> 00:00:05,250
            再见
            Bye
        """.trimIndent()

        val cues = parseSrt(srt)
        assertEquals(2, cues.size)
        assertEquals(1_500L, cues[0].startMillis)
        assertEquals(3_000L, cues[0].endMillis)
        assertEquals("你好", cues[0].source)
        assertEquals("Hello", cues[0].translation)
    }

    @Test
    fun `没有序号也能解析`() {
        val srt = """
            00:00:02,000 --> 00:00:04,000
            只有原文
        """.trimIndent()
        val cues = parseSrt(srt)
        assertEquals(1, cues.size)
        assertEquals("只有原文", cues[0].source)
        assertEquals("", cues[0].translation)
    }

    @Test
    fun `句点毫秒与短毫秒都能解析`() {
        val srt = """
            1
            00:00:01.5 --> 00:00:02.25
            a
        """.trimIndent()
        val cues = parseSrt(srt)
        assertEquals(1, cues.size)
        assertEquals(1_500L, cues[0].startMillis)
        assertEquals(2_250L, cues[0].endMillis)
    }

    @Test
    fun `CRLF 与 BOM 不影响解析`() {
        val srt = "﻿1\r\n00:00:01,000 --> 00:00:02,000\r\n你好\r\n\r\n"
        val cues = parseSrt(srt)
        assertEquals(1, cues.size)
        assertEquals("你好", cues[0].source)
    }

    @Test
    fun `时间轴倒挂的条目被丢弃`() {
        val srt = "1\n00:00:05,000 --> 00:00:02,000\nbad\n"
        assertTrue(parseSrt(srt).isEmpty())
    }

    @Test
    fun `空文本返回空列表`() {
        assertTrue(parseSrt("").isEmpty())
        assertTrue(parseSrt("   \n\n  ").isEmpty())
    }

    @Test
    fun `没有字幕文件时返回空列表`() {
        val dir = java.nio.file.Files.createTempDirectory("srtcues").toFile()
        try {
            assertTrue(loadCuesFor(null, dir).isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }
}
