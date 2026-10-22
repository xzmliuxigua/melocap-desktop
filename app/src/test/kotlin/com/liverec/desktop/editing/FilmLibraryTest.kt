package com.liverec.desktop.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * 成片库的文件名与列表。
 *
 * 这里出错的表现全是「文件明明在，但列表里没有 / 日期是假的 / 覆盖了上一版」，
 * 每一条都是用户会直接看见的。
 */
class FilmLibraryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    /** 2026-10-07 21:30:45 本地时间。 */
    private val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
        .parse("20261007_213045")!!.time

    @Test
    fun `文件名是时间戳加名字`() {
        assertEquals("20261007_213045_开场三分钟.mp4", filmFileName(stamp, "开场三分钟"))
    }

    @Test
    fun `名字为空时只剩时间戳`() {
        assertEquals("20261007_213045.mp4", filmFileName(stamp, "   "))
    }

    @Test
    fun `非法字符被替换成短横`() {
        assertEquals("20261007_213045_a-b-c.mp4", filmFileName(stamp, "a/b:c"))
    }

    @Test
    fun `名字末尾的点被去掉不会拼出双点`() {
        val name = filmFileName(stamp, "第一版.")
        assertFalse("不应出现 ..，实际：$name", name.contains(".."))
        assertTrue(name.endsWith("第一版.mp4"))
    }

    @Test
    fun `撞名时排到 _2 而不是覆盖`() {
        val dir = tempFolder.newFolder("films")
        val first = nextFilmFile(dir, stamp, "开场")
        File(dir, first.name).writeText("v1")

        val second = nextFilmFile(dir, stamp, "开场")
        assertEquals("20261007_213045_开场_2.mp4", second.name)

        File(dir, second.name).writeText("v2")
        assertEquals("20261007_213045_开场_3.mp4", nextFilmFile(dir, stamp, "开场").name)
    }

    @Test
    fun `目录不存在时列表为空而不是抛异常`() {
        val missing = File(tempFolder.root, "nope/films")
        assertTrue(listFilms(missing).isEmpty())
    }

    @Test
    fun `半成品 tmp 文件不进成片库`() {
        val dir = tempFolder.newFolder("films")
        File(dir, "20261007_213045_开场.mp4.tmp").writeText("半截")
        File(dir, "20261007_213045_开场.mp4").writeText("完整")
        val films = listFilms(dir)
        assertEquals(1, films.size)
        assertEquals("开场", films[0].name)
    }

    @Test
    fun `列表按导出时刻倒序`() {
        val dir = tempFolder.newFolder("films")
        val older = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).parse("20260101_000000")!!.time
        File(dir, filmFileName(older, "旧")).writeText("a")
        File(dir, filmFileName(stamp, "新")).writeText("b")

        val films = listFilms(dir)
        assertEquals(listOf("新", "旧"), films.map { it.name })
    }

    @Test
    fun `名字里的时间戳比文件修改时间优先`() {
        val dir = tempFolder.newFolder("films")
        val file = File(dir, filmFileName(stamp, "开场"))
        file.writeText("x")
        file.setLastModified(System.currentTimeMillis())

        val film = listFilms(dir).single()
        assertEquals(stamp, film.createdAtMillis)
    }

    @Test
    fun `零字节成片仍然列出来但标记为不可播`() {
        val dir = tempFolder.newFolder("films")
        File(dir, filmFileName(stamp, "没导成")).createNewFile()
        val film = listFilms(dir).single()
        assertFalse(film.isPlayable)
        assertEquals(0L, film.sizeBytes)
    }

    @Test
    fun `parseFilmName 拒绝十三月`() {
        assertNull(parseFilmName("20261301_000000_假日期.mp4"))
    }

    @Test
    fun `parseFilmName 拒绝非本程序命名的文件`() {
        assertNull(parseFilmName("我的视频.mp4"))
        assertNull(parseFilmName("2026_01_01_拍的开场.mp4"))
        assertNull(parseFilmName("20261007_213045_开场.avi"))
    }

    @Test
    fun `parseFilmName 认得出自己的命名`() {
        val parsed = parseFilmName("20261007_213045_开场三分钟.mp4")
        assertNotNull(parsed)
        assertEquals(stamp, parsed!!.first)
        assertEquals("开场三分钟", parsed.second)
    }

    @Test
    fun `只有时间戳没有名字也算认得出`() {
        val parsed = parseFilmName("20261007_213045.mp4")
        assertNotNull(parsed)
        assertEquals("", parsed!!.second)
    }

    @Test
    fun `没有名字的成片在卡片上显示时间戳而不是空白`() {
        val dir = tempFolder.newFolder("films")
        File(dir, "20261007_213045.mp4").writeText("x")
        assertEquals("20261007_213045", listFilms(dir).single().name)
    }
}
