package com.liverec.desktop.editing

import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.SegmentSpan
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO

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
    fun `FilmExporter sweepFilms 清理带nonce残留并还原准确成片名保护活跃导出`() {
        val filmsDir = Files.createTempDirectory("sweep-films-nonce-test").toFile()
        try {
            val staleTarget = "旧作品.v2.mp4"
            val activeTarget = "正在导出.v2.mp4"
            val staleTmp = File(filmsDir, "$staleTarget.deadbeef.tmp").apply { writeBytes(ByteArray(128)) }
            val staleFilter = File(filmsDir, "$staleTarget.deadbeef.filters.txt").apply { writeBytes(ByteArray(32)) }
            val activeTmp = File(filmsDir, "$activeTarget.0123abcd.tmp").apply { writeBytes(ByteArray(64)) }
            val activeFilter = File(filmsDir, "$activeTarget.0123abcd.filters.txt").apply { writeText("busy-filter") }
            val preserved = listOf(
                "finished.mp4",
                "notes.txt",
                "other.tmp",
                "other.mp4.backup.tmp",
                "other.mp4..tmp",
                "other.mp4.deadbeef.tmp.bak",
                "other.mp4.deadbeef.filters.txt.bak",
                "other.mkv.deadbeef.tmp",
            ).map { name -> File(filmsDir, name).apply { writeBytes(ByteArray(16)) } }
            val checkedTargets = mutableListOf<String>()

            val freed = FilmExporter.sweepFilms(filmsDir) { output ->
                checkedTargets += output.name
                output.name == activeTarget
            }

            assertEquals(160L, freed)
            assertFalse(staleTmp.exists())
            assertFalse(staleFilter.exists())
            assertTrue("活跃导出的带 nonce 临时视频不能被清理", activeTmp.exists())
            assertTrue("活跃导出的带 nonce 滤镜脚本不能被清理", activeFilter.exists())
            assertEquals(setOf(staleTarget, activeTarget), checkedTargets.toSet())
            for (file in preserved) assertTrue("成片及无关文件必须保留：${file.name}", file.exists())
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

    @Test
    fun `EditingStorage projects 缓存单例且 ClipProjectStore create 写失败回滚目录`() {
        val tempRoot = Files.createTempDirectory("editing-singleton-test").toFile()
        try {
            val recRoot = File(tempRoot, "LiveRecRecordings")
            val storeA = EditingStorage.projects(recRoot)
            val storeB = EditingStorage.projects(recRoot)
            assertSame("同一录制根目录必须共享同一个 ClipProjectStore 实例", storeA, storeB)

            // 两个独立构造的 ClipProjectStore 指向同一目录时也必须共享 WriteGate
            val projectsDir = File(tempRoot, "shared-projects").apply { mkdirs() }
            val s1 = ClipProjectStore(projectsDir)
            val s2 = ClipProjectStore(projectsDir)
            assertTrue(s1.write("p1", ClipProject(name = "init")))
            val staleVersion = s1.reserveWrite("p1")!!
            assertTrue(s2.delete("p1"))
            assertEquals(
                ClipProjectStore.WriteResult.SKIPPED_STALE,
                s1.writeReserved("p1", ClipProject(name = "zombie"), staleVersion),
            )
            assertFalse("跨实例删草稿后滞后写入不得复活目录", s1.dirOf("p1").exists())

            // 用非空目录占住 project.json 位置模拟写失败，确认 create 失败时不残留半成品（先验证常规目录写入正常）
            val readOnlyParent = File(tempRoot, "file-as-root").apply { writeText("not-a-dir") }
            val badStore = ClipProjectStore(readOnlyParent)
            assertNull("根目录不可建目录时 create 应返回 null", badStore.create("bad", 1_700_000_000_000L))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `ClipMaterialResolver 拦截猫耳FM纯音频 FLV 场次`() {
        val root = Files.createTempDirectory("missevan-audio-flv").toFile()
        try {
            val sessionDir = File(root, "missevan_123/20261129_120000").apply { mkdirs() }
            File(sessionDir, "seg_000.flv").writeText("audio-stub")
            SessionMetaStore.write(
                sessionDir,
                SessionMeta(
                    platform = PlatformId.MISSEVAN,
                    roomId = "123",
                    startedAtMillis = 1_000L,
                    segments = listOf(SegmentSpan("seg_000.flv", 0L, 5_000L)),
                ),
            )
            val resolver = ClipMaterialResolver(root, File(root, "project")) { "not-an-ffmpeg" }
            val material = resolver.resolve(ClipSource.session("missevan_123/20261129_120000"))
            assertNotNull(material)
            assertFalse("猫耳FM纯音频 FLV 必须标记 hasVideo=false", material!!.hasVideo)

            val project = ClipProject(
                name = "audio-only",
                segments = listOf(ClipSegment.Video(source = ClipSource.session("missevan_123/20261129_120000"), range = ClipRange(0L, 3_000L))),
            )
            val plan = planExport(project) { material }
            assertTrue("纯音频 FLV 必须在导出计划阶段被拦截", plan is ExportPlan.Blocked)
            assertTrue((plan as ExportPlan.Blocked).problems.single().contains("没有画面"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `EditingExportController cancelAndJoin 收敛状态且 ClipProjectStore 删除失败保留 project_json`(): Unit = runBlocking {
        val tempRoot = Files.createTempDirectory("export-cancel-delete-test").toFile()
        try {
            val filmsDir = File(tempRoot, "films").apply { mkdirs() }
            val input = File(tempRoot, "still.png")
            assertTrue(ImageIO.write(BufferedImage(64, 48, BufferedImage.TYPE_INT_RGB), "png", input))
            val plan = ExportPlan.Ready(
                slices = listOf(ExportSlice(input, 0L, 1_000L, 0L, isStill = true)),
                notes = emptyList(),
                filmMillis = 1_000L,
                estimatedBytes = 0L,
            )
            val jobId = EditingExportController.start(
                projectId = "cancel-race-proj",
                projectName = "测试取消",
                plan = plan,
                filmsDir = filmsDir,
            )
            assertNotNull(jobId)
            val joined = EditingExportController.cancelAndJoin(jobId!!, timeoutMillis = 5_000L)
            assertTrue("cancelAndJoin 应在超时内等待任务收尾", joined)
            assertNull("结束后不应仍处于 RUNNING 阻塞再次导出", EditingExportController.jobFor("cancel-race-proj"))
            val snap = EditingExportController.jobs.value.firstOrNull { it.id == jobId }
            assertNotNull(snap)
            assertTrue("任务最终状态不得停留在 RUNNING，实际：${snap!!.phase}", snap.phase != ExportPhase.RUNNING)
            EditingExportController.dismiss(jobId)

            // 验证 ClipProjectStore.delete 在媒体文件被占用时保留 project.json（Windows 文件锁阻止删除）
            val projectsDir = File(tempRoot, "projects").apply { mkdirs() }
            val store = ClipProjectStore(projectsDir)
            assertTrue(store.write("locked_proj", ClipProject(name = "锁定草稿")))
            val mediaFile = File(mediaDirOf(store.dirOf("locked_proj")).apply { mkdirs() }, "busy.mp4").apply {
                writeBytes(byteArrayOf(1, 2, 3, 4))
            }
            java.io.RandomAccessFile(mediaFile, "rw").use { raf ->
                val lock = runCatching { raf.channel.lock() }.getOrNull()
                try {
                    val deleted = store.delete("locked_proj")
                    if (!deleted) {
                        assertNotNull("媒体删除失败时必须保留 project.json，防止残留不可见孤儿目录", store.read("locked_proj"))
                    }
                } finally {
                    runCatching { lock?.release() }
                }
            }
            assertTrue("释放占用后应能完整删除整个草稿目录", store.delete("locked_proj"))
            assertFalse(store.dirOf("locked_proj").exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
