package com.liverec.desktop.ui.editing

import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipMaterialCatalogTest {
    @Test
    fun `视频扩展名归入外部视频`() {
        assertEquals(MaterialTab.EXTERNAL, catalogTabOf("a.mp4"))
        assertEquals(MaterialTab.EXTERNAL, catalogTabOf("a.MKV"))
        assertEquals(MaterialTab.EXTERNAL, catalogTabOf("a.webm"))
    }

    @Test
    fun `图片扩展名归入图片`() {
        assertEquals(MaterialTab.IMAGE, catalogTabOf("a.jpg"))
        assertEquals(MaterialTab.IMAGE, catalogTabOf("a.PNG"))
        assertEquals(MaterialTab.IMAGE, catalogTabOf("a.webp"))
    }

    @Test
    fun `未知扩展名返回 null`() {
        assertNull(catalogTabOf("a.txt"))
        assertNull(catalogTabOf("noext"))
    }

    @Test
    fun `项目 media 目录列出已导入文件`() {
        val dir = Files.createTempDirectory("media").toFile()
        val media = File(dir, "media").apply { mkdirs() }
        File(media, "20261024_120000_a.mp4").writeText("x")
        File(media, "20261024_120000_b.jpg").writeText("x")
        File(media, "note.txt").writeText("x")
        File(media, "20261024_120000_c.mp4.copying").writeText("x")

        val items = loadProjectMedia(dir)

        assertEquals(2, items.size)
        assertTrue(items.all { it.source.kind.name == "FILE" })
        assertTrue(items.first { it.tab == MaterialTab.IMAGE }.title.contains("b"))
    }

    @Test
    fun `已添加按来源判定`() {
        val source = ClipSource.session("bilibili_1/20260101_000000")
        val segments = listOf(ClipSegment.Video(source, 0L, 8000L))
        assertEquals(setOf(materialIdOf(source)), addedMaterialIds(segments))
    }

    @Test
    fun `同一场次的两段只算一个已添加`() {
        val source = ClipSource.session("bilibili_1/20260101_000000")
        val segments = listOf(
            ClipSegment.Video(source, 0L, 4000L),
            ClipSegment.Video(source, 4000L, 8000L),
        )
        assertEquals(1, addedMaterialIds(segments).size)
    }
}
