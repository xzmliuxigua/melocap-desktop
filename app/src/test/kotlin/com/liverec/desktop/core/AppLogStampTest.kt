package com.liverec.desktop.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Calendar
import java.util.TimeZone

/**
 * 日志时间戳必须能区分**不同的天**。
 *
 * 旧格式只有 `HH:mm:ss.SSS`，跨午夜之后日志里出现 `23:59:11` 后面跟着
 * `13:28:54` —— 看起来就是时间倒退，排查时会把两天的事件当成同一天的乱序。
 * 这不是假设—— 实际日志里有 6 处这样的“倒退”。
 */
class AppLogStampTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val zone = TimeZone.getTimeZone("Asia/Shanghai")

    private fun millis(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int, ms: Int = 0): Long {
        val cal = Calendar.getInstance(zone)
        cal.clear()
        cal.set(y, mo - 1, d, h, mi, s)
        cal.set(Calendar.MILLISECOND, ms)
        return cal.timeInMillis
    }

    @Test
    fun `时间戳带日期`() {
        val stamp = AppLog.formatStamp(millis(2026, 10, 29, 23, 59, 11, 826), zone)
        assertEquals("2026-10-29 23:59:11.826", stamp)
    }

    @Test
    fun `跨午夜的两行不会看起来像倒退`() {
        val before = AppLog.formatStamp(millis(2026, 10, 29, 23, 59, 52, 505), zone)
        val after = AppLog.formatStamp(millis(2026, 10, 30, 0, 0, 23, 819), zone)

        // 字典序就是时间序：日志按行读下去就是真实顺序
        assertTrue("新时间戳应在旧时间戳之后：$before -> $after", after > before)
    }

    @Test
    fun `同一天内仍然是毫秒精度`() {
        val a = AppLog.formatStamp(millis(2026, 10, 29, 10, 0, 0, 1), zone)
        val b = AppLog.formatStamp(millis(2026, 10, 29, 10, 0, 0, 999), zone)
        assertNotEquals(a, b)
        assertTrue(b > a)
    }

    @Test
    fun `异步落盘支持批量写入、readFile 刷盘与非阻塞清空`() {
        val logFile = File(tempFolder.newFolder("applog_async"), "test.log")
        AppLog.clear()
        AppLog.attachFile(logFile)
        try {
            AppLog.i("AsyncTest", "first-line")
            assertTrue("首行应立即出现在内存快照", AppLog.lines.value.any { it.contains("first-line") })
            repeat(40) { idx ->
                AppLog.i("AsyncTest", "burst-$idx")
            }
            AppLog.w("AsyncTest", "warn-line")

            assertTrue(AppLog.flush(2_000L))
            val onDisk = AppLog.readFile()
            assertTrue(onDisk.contains("first-line"))
            assertTrue(onDisk.contains("burst-39"))
            assertTrue(onDisk.contains("warn-line"))
            assertTrue(AppLog.lines.value.any { it.contains("burst-39") })

            AppLog.clear()
            assertTrue(AppLog.lines.value.isEmpty())
            assertEquals("", AppLog.readFile())

            AppLog.i("AsyncTest", "after-clear")
            assertTrue(AppLog.lines.value.any { it.contains("after-clear") })
            assertTrue(AppLog.readFile().contains("after-clear"))
        } finally {
            AppLog.attachFile(null)
            AppLog.clear()
        }
        assertFalse(logFile.exists() && !logFile.delete())
    }
}
