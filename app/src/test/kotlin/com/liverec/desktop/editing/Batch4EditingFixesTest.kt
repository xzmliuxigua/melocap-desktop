package com.liverec.desktop.editing

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files

class Batch4EditingFixesTest {

    @Test
    fun `EditingStorage 保持与录制根目录同级兄弟结构`() {
        val tempRoot = Files.createTempDirectory("editing-storage-test").toFile()
        try {
            val recRoot = File(tempRoot, "LiveRecRecordings")
            val editingRoot = EditingStorage.root(recRoot)
            assertEquals(tempRoot.absoluteFile, editingRoot.parentFile)
            assertEquals("LiveRecEditing", editingRoot.name)
            assertEquals(File(editingRoot, "projects"), EditingStorage.projectsRoot(recRoot))
            assertEquals(File(editingRoot, "films"), EditingStorage.filmsRoot(recRoot))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `ClipProjectStore 拒绝越权 id 并在同秒创建时去重后缀`() {
        val tempDir = Files.createTempDirectory("clip-project-store-test").toFile()
        try {
            val store = ClipProjectStore(tempDir)
            assertNull(store.read("../escape"))
            assertFalse(store.write("../escape", ClipProject(name = "bad")))
            assertFalse(store.delete("../escape"))

            val now = 1_700_000_000_000L
            val firstId = store.create("项目一", now)
            val secondId = store.create("项目二", now)
            assertNotNull(firstId)
            assertNotNull(secondId)
            assertTrue("同秒创建的第二个项目必须分配不同 ID", firstId != secondId)
            assertEquals("${firstId}_2", secondId)
            assertEquals(2, store.list().size)

            assertTrue(store.delete(firstId!!))
            assertNull(store.read(firstId))
            assertEquals(1, store.list().size)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `FilmLibrary 清洗危险文件名并过滤半成品与非法日期`() {
        val clean = cleanFilmName("a/b\\c:..*?.mp4.")
        assertFalse(clean.contains('/'))
        assertFalse(clean.contains('\\'))
        assertFalse(clean.contains(".."))
        assertFalse(clean.endsWith("."))

        assertNull("13 月应被严格拒绝", stripStampPrefix("20261301_120000_foo"))

        val filmsDir = Files.createTempDirectory("film-library-test").toFile()
        try {
            val emptyFilm = File(filmsDir, "20261007_120000_空成片.mp4").apply { writeBytes(ByteArray(0)) }
            val readyFilm = File(filmsDir, "20261007_120001_正常成片.mp4").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            File(filmsDir, "20261007_120002_导出中.mp4.tmp").apply { writeBytes(byteArrayOf(1, 2)) }

            val list = listFilms(filmsDir)
            assertEquals(2, list.size)
            assertEquals(readyFilm.name, list[0].file.name)
            assertTrue(list[0].isPlayable)
            assertEquals(emptyFilm.name, list[1].file.name)
            assertFalse("0 字节成片应标记为不可播放", list[1].isPlayable)
        } finally {
            filmsDir.deleteRecursively()
        }
    }

    @Test
    fun `FilmExporter sweepFilms 只清理空闲残留不误删正在导出的产物`() {
        val filmsDir = Files.createTempDirectory("sweep-films-test").toFile()
        try {
            val staleTmp = File(filmsDir, "old.mp4.tmp").apply { writeBytes(ByteArray(128)) }
            val staleFilter = File(filmsDir, "old.mp4.filters.txt").apply { writeText("filter") }
            val activeTmp = File(filmsDir, "busy.mp4.tmp").apply { writeBytes(ByteArray(64)) }
            val activeFilter = File(filmsDir, "busy.mp4.filters.txt").apply { writeText("busy-filter") }
            val completed = File(filmsDir, "finished.mp4").apply { writeBytes(ByteArray(256)) }

            val freed = FilmExporter.sweepFilms(filmsDir) { output ->
                output.name == "busy.mp4"
            }

            assertTrue(freed > 0L)
            assertFalse(staleTmp.exists())
            assertFalse(staleFilter.exists())
            assertTrue("活跃导出中的 .mp4.tmp 不能被误删", activeTmp.exists())
            assertTrue("活跃导出中的 .mp4.filters.txt 不能被误删", activeFilter.exists())
            assertTrue("已完成成片不能被清理", completed.exists())
        } finally {
            filmsDir.deleteRecursively()
        }
    }

    @Test
    fun `ExternalMedia 原子拷贝拦截空文件并清理未完成副本`(): Unit = runBlocking {
        val projectsRoot = Files.createTempDirectory("external-media-test").toFile()
        try {
            val projectDir = File(projectsRoot, "proj1").apply { mkdirs() }
            val mediaDir = mediaDirOf(projectDir)

            val emptyResult = importExternalMedia(
                projectDir = projectDir,
                originalName = "empty.mp4",
                atMillis = 1_700_000_000_000L,
            ) { ByteArrayInputStream(ByteArray(0)) }
            assertNull(emptyResult)
            assertEquals(emptyList<File>(), mediaDir.listFiles().orEmpty().toList())

            val validResult = importExternalMedia(
                projectDir = projectDir,
                originalName = "clip.mp4",
                atMillis = 1_700_000_000_000L,
            ) { ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)) }
            assertNotNull(validResult)
            assertTrue(validResult!!.exists())

            val orphanCopy = File(mediaDir, "partial.mp4$COPYING_SUFFIX").apply { writeBytes(byteArrayOf(9, 9)) }
            val freed = sweepCopies(projectsRoot)
            assertEquals(2L, freed)
            assertFalse(orphanCopy.exists())
            assertTrue("正常素材应保留", validResult.exists())
        } finally {
            projectsRoot.deleteRecursively()
        }
    }

    @Test
    fun `TimelineEdits 与 splitSegment 严守最小时长并支持安全插段`() {
        val imgSrc = ClipSource.file("media/cover.png")
        val still = ClipSegment.Still(id = "s1", source = imgSrc, durationMillis = 1_500L)
        assertNull("图片任一半短于 MIN_STILL_MILLIS 应拒绝分割", splitSegment(still, 500L))

        val splitStill = splitSegment(ClipSegment.Still(id = "s2", source = imgSrc, durationMillis = 3_000L), 1_000L)
        assertNotNull(splitStill)
        assertEquals(1_000L, splitStill!!.first.durationMillis)
        assertEquals(2_000L, splitStill.second.durationMillis)
        assertTrue(splitStill.first.id != splitStill.second.id)

        val video = ClipSegment.Video(
            id = "v1",
            source = ClipSource.session("bili/20260101"),
            range = ClipRange(0L, 4_000L),
        )
        val insertedMiddle = insertAtTime(listOf(video), 1_000L, ClipSegment.Still(id = "ins", source = imgSrc, durationMillis = 2_000L))
        assertEquals(3, insertedMiddle.segments.size)
        assertEquals(1, insertedMiddle.insertedIndex)
        assertEquals(1_000L, insertedMiddle.segments[0].durationMillis)
        assertEquals(2_000L, insertedMiddle.segments[1].durationMillis)
        assertEquals(3_000L, insertedMiddle.segments[2].durationMillis)

        // 插入偏移不足 MIN_VIDEO_MILLIS 时不产生非法微片段，直接按位置插在整段前/后
        val insertedEdge = insertAtTime(listOf(video), 50L, ClipSegment.Still(id = "ins2", source = imgSrc, durationMillis = 1_500L))
        assertEquals(2, insertedEdge.segments.size)
        assertEquals(0, insertedEdge.insertedIndex)
    }
}
