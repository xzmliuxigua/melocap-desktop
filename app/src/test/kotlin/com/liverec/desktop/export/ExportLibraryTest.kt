package com.liverec.desktop.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Test
import java.io.File
import java.util.Calendar
import java.util.TimeZone

/**
 * 导出作品库的纯函数：文件名解析、时间戳、同名避让、按天分组。
 * 这些东西出错都是**静默**的 —— 页面能开、卡片能列，只是分组和名字不对。
 */
class ExportLibraryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val zone = TimeZone.getTimeZone("Asia/Shanghai")

    private fun millis(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int): Long {
        val cal = Calendar.getInstance(zone)
        cal.clear()
        cal.set(y, mo - 1, d, h, mi, s)
        return cal.timeInMillis
    }

    private fun item(atMillis: Long, label: String = "主播") =
        ExportLibrary.Item(
            file = File("C:/x/${ExportLibrary.stampOf(atMillis, zone)}_$label.mp4"),
            atMillis = atMillis,
            label = label,
        )

    // ──────────────────── 文件名解析 ────────────────────

    @Test
    fun `解析时间前缀与主播名`() {
        val parsed = ExportLibrary.parse(File("20261022_143929_飞天狙想要努力变胖.mp4"), zone)
        assertNotNull(parsed)
        assertEquals("飞天狙想要努力变胖", parsed!!.label)
        assertEquals(millis(2026, 10, 22, 14, 39, 29), parsed.atMillis)
    }

    @Test
    fun `主播名里有下划线也不会被截断`() {
        // 只拿前两段当时间，剩下的全归主播名
        val parsed = ExportLibrary.parse(File("20261022_143929_小_A_大神.mp4"), zone)
        assertEquals("小_A_大神", parsed!!.label)
    }

    @Test
    fun `无主播名的成片也能解析`() {
        val parsed = ExportLibrary.parse(File("20261022_143950.mp4"), zone)
        assertNotNull(parsed)
        assertEquals("", parsed!!.label)
        assertEquals(millis(2026, 10, 22, 14, 39, 50), parsed.atMillis)
    }

    @Test
    fun `认不出时间时退回修改时间`() {
        val f = File("random_name.mp4")
        val parsed = ExportLibrary.parse(f, zone)
        assertNotNull("认不出时间也要列出来，不能藏起来", parsed)
        assertEquals(f.lastModified(), parsed!!.atMillis)
    }

    @Test
    fun `时间前缀格式化`() {
        assertEquals("20261022_143929", ExportLibrary.stampOf(millis(2026, 10, 22, 14, 39, 29), zone))
    }

    @Test
    fun `无效时间返回 null`() {
        assertNull(ExportLibrary.parseTimestamp("2026", "143929", zone))
        assertNull(ExportLibrary.parseTimestamp("abcdefgh", "143929", zone))
        // 只靠长度 + 数字校验：Calendar 会把 99:99:99 当成有效时间自动进位，
        // 拿它做「无效」的例子是错的。
        assertNull(ExportLibrary.parseTimestamp("2026102", "143929", zone))
        assertNull(ExportLibrary.parseTimestamp("20261022", "14392", zone))
    }

    // ──────────────────── 文件名洗消毒 ────────────────────

    @Test
    fun `Windows 非法字符被替换`() {
        assertEquals("a_b_c", ExportLibrary.sanitize("a\\b/c"))
        assertEquals("a_b", ExportLibrary.sanitize("a:b"))
        assertEquals("a_b", ExportLibrary.sanitize("a?b"))
    }

    @Test
    fun `空名字退回默认`() {
        assertEquals("未知主播", ExportLibrary.sanitize("   "))
    }

    // ──────────────────── 归档切片 ────────────────────

    @Test
    fun `切片用源直播时刻命名而不是导出时刻`() {
        // 开录 20:00，切的是片内 1:30 的那一段 —— 它发生在 20:01:30，
        // 而不是点下导出的那一瞬。用导出时刻的话，相册里所有切片
        // 会堆在同一分钟。
        val sessionDir = tempFolder.newFolder("session")
        File(sessionDir, "session.json").writeText(
            """{"platform":"bilibili","roomId":"23197314","startedAtMillis":${millis(2026, 10, 22, 20, 0, 0)},"anchorName":"飞天狙想要努力变胖"}"""
        )
        val clip = File(sessionDir, "clip_001.mp4").apply { writeBytes(ByteArray(2048)) }
        val rootDir = tempFolder.newFolder("export")

        val archived = ExportLibrary.archiveClip(clip, sessionDir, offsetInVideoMillis = 90_000L, rootDir = rootDir, zone = zone)

        assertNotNull(archived)
        assertEquals("20261022_200130_飞天狙想要努力变胖.mp4", archived!!.name)
        assertFalse("切片应被搬走，不是复制留下一份", clip.exists())
    }

    @Test
    fun `没有 session_json 时不动切片`() {
        // 认不出源直播时刻就不能瞎命名。切片留在录像目录里，
        // 宁可不归档也不能把用户的东西弄成一个错时间的名字。
        val sessionDir = tempFolder.newFolder("no_meta")
        val clip = File(sessionDir, "clip_001.mp4").apply { writeBytes(ByteArray(2048)) }
        val rootDir = tempFolder.newFolder("export_no_meta")

        val archived = ExportLibrary.archiveClip(clip, sessionDir, offsetInVideoMillis = 0L, rootDir = rootDir, zone = zone)

        assertNull(archived)
        assertTrue("归档失败时切片必须原地不动", clip.exists())
        assertTrue(rootDir.listFiles().isNullOrEmpty())
    }

    @Test
    fun `主播名缺失时用兜底名`() {
        val sessionDir = tempFolder.newFolder("session_no_name")
        File(sessionDir, "session.json").writeText(
            """{"platform":"bilibili","roomId":"23197314","startedAtMillis":${millis(2026, 10, 22, 20, 0, 0)}}"""
        )
        val clip = File(sessionDir, "clip_001.mp4").apply { writeBytes(ByteArray(2048)) }
        val rootDir = tempFolder.newFolder("export_fallback")

        val archived = ExportLibrary.archiveClip(
            clip, sessionDir, offsetInVideoMillis = 0L,
            fallbackAnchorName = "备用名", rootDir = rootDir, zone = zone,
        )

        assertEquals("20261022_200000_备用名.mp4", archived!!.name)
    }

    // ──────────────────── 按天分组 ────────────────────

    @Test
    fun `按自然日分组 跨午夜不同组`() {
        // 23:50 和 00:30 只差 40 分钟，但是两天
        val items = listOf(
            item(millis(2026, 10, 22, 23, 50, 0), "a"),
            item(millis(2026, 10, 23, 0, 30, 0), "b"),
        )
        val days = exportDaysOf(items, zone)

        assertEquals(2, days.size)
        // 降序：新的在前
        assertEquals(millis(2026, 10, 23, 0, 0, 0), days[0].dayStartMillis)
        assertEquals(millis(2026, 10, 22, 0, 0, 0), days[1].dayStartMillis)
    }

    @Test
    fun `同一天内按时间降序`() {
        val items = listOf(
            item(millis(2026, 10, 22, 9, 0, 0), "早"),
            item(millis(2026, 10, 22, 18, 0, 0), "晚"),
        )
        val days = exportDaysOf(items, zone)

        assertEquals(1, days.size)
        assertEquals(listOf("晚", "早"), days[0].items.map { it.label })
    }

    @Test
    fun `空列表不造组`() {
        assertTrue(exportDaysOf(emptyList(), zone).isEmpty())
    }

    @Test
    fun `日期标题 今天昨天`() {
        val now = millis(2026, 10, 29, 15, 0, 0)
        assertEquals("今天", exportDayLabel(millis(2026, 10, 29, 0, 0, 0), now, zone))
        assertEquals("昨天", exportDayLabel(millis(2026, 10, 28, 0, 0, 0), now, zone))
        assertEquals("10-22 周四", exportDayLabel(millis(2026, 10, 22, 0, 0, 0), now, zone))
    }
}
