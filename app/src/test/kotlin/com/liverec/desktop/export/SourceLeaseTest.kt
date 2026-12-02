package com.liverec.desktop.export

import com.liverec.desktop.editing.EditingExportController
import com.liverec.desktop.postprocess.ConversionController
import com.liverec.desktop.postprocess.ConvertMode
import com.liverec.desktop.postprocess.ConvertPhase
import com.liverec.desktop.translate.SubtitleMediaLocks
import com.liverec.desktop.translate.SubtitleOptions
import com.liverec.desktop.translate.SubtitleResult
import com.liverec.desktop.translate.SubtitleService
import com.liverec.desktop.translate.SubtitleTaskQueue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID

class SourceLeaseTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `场次正在独占时不会接纳转换任务`() = runBlocking {
        val dir = temp.newFolder("deleting")
        val source = File(dir, "seg_001.flv").apply { writeText("first") }
        val mediaLock = SubtitleMediaLocks.forDir(dir)
        mediaLock.lock()
        try {
            checkNotNull(MediaPathLeases.tryAcquire(MediaPathLeases.Kind.EXCLUSIVE, listOf(dir))).use {
                val id = ConversionController.enqueue(File(dir, "."), ConvertMode.TRANSMUX)
                try {
                    assertEquals(ConvertPhase.FAILED, ConversionController.tasks.value.single { it.id == id }.phase)
                    assertEquals("first", source.readText())
                } finally {
                    ConversionController.remove(id)
                }
            }
        } finally {
            mediaLock.unlock()
        }
    }

    @Test
    fun `等待中的转换共享占用全场 取消后只有其它使用者还能阻止整批删源`() = runBlocking {
        val dir = temp.newFolder("converting")
        val files = listOf("seg_001.flv", "seg_002.flv").map { File(dir, it).apply { writeText("src") } }
        val mediaLock = SubtitleMediaLocks.forDir(dir)
        mediaLock.lock()
        val id = ConversionController.enqueue(dir, ConvertMode.TRANSMUX)
        try {
            MediaPathLeases.tryAcquire(MediaPathLeases.Kind.EXCLUSIVE, listOf(File(dir, "."))).use {
                assertNull("排队等字幕锁时也必须占用整场", it)
            }
            // 剪辑与转换可并行租读；取消转换后只占用最后一段也不能先删第一段。
            checkNotNull(EditingExportController.leaseInputs(listOf(files.last()))).use {
                ConversionController.cancel(id)
                withTimeout(3_000L) {
                    while (MediaPathLeases.busy(MediaPathLeases.Kind.CONVERSION, dir)) delay(10)
                }
                assertEquals(ConvertPhase.CANCELLED, ConversionController.tasks.value.single { it.id == id }.phase)
                assertNull(ConversionController.deleteIdleSourceSegments(dir, files))
                assertTrue(files.all { it.isFile })
            }
            assertEquals(6L, checkNotNull(ConversionController.deleteIdleSourceSegments(dir, files)))
            assertTrue(files.none { it.exists() })
        } finally {
            ConversionController.remove(id)
            mediaLock.unlock()
        }
    }

    @Test
    fun `转换失败与未启动都不留下场次占用`() = runBlocking {
        val missing = File(temp.root, "already-deleted")
        val refused = ConversionController.enqueue(missing, ConvertMode.TRANSMUX)
        try {
            assertEquals(ConvertPhase.FAILED, ConversionController.tasks.value.single { it.id == refused }.phase)
            assertTrue(canAcquireExclusive(missing))
            assertFalse(missing.exists())
        } finally {
            ConversionController.remove(refused)
        }

        // 空目录使真实转封装 worker 在调用外部进程前失败。
        val empty = temp.newFolder("no-segments")
        val failed = ConversionController.enqueue(empty, ConvertMode.TRANSMUX)
        try {
            withTimeout(3_000L) {
                while (ConversionController.tasks.value.single { it.id == failed }.phase != ConvertPhase.FAILED ||
                    !canAcquireExclusive(empty)
                ) delay(10)
            }
            assertTrue(empty.listFiles().orEmpty().isEmpty())
        } finally {
            ConversionController.remove(failed)
        }
    }

    @Test
    fun `独立剪辑按同 stem 占用 SRT 有无字幕都保护异扩展作品而不锁父目录`() {
        for (withSubtitle in listOf(true, false)) {
            val dir = temp.newFolder()
            val stem = "lease-${UUID.randomUUID()}"
            val source = File(dir, "$stem.mkv").apply { writeText("src") }
            val work = File(dir, "$stem.mp4").apply { writeText("film") }
            val srt = ExportLibrary.subtitleFileFor(source)
            if (withSubtitle) srt.writeText("captions")
            val item = checkNotNull(ExportLibrary.parse(work))
            checkNotNull(EditingExportController.leaseInputs(listOf(source))).use {
                assertTrue(canAcquireExclusive(File(dir, "unrelated.mp4")))
                assertFalse(ExportLibrary.deleteItem(item, isSubtitleBusy = { false }).deleted)
                assertEquals("film", work.readText())
                assertEquals(withSubtitle, srt.exists())
            }
            assertTrue(canAcquireExclusive(source, srt))
        }
    }

    @Test
    fun `独立字幕生成在取消前也预留不存在的 SRT`() = runBlocking {
        val video = temp.newFile("pending.mkv")
        val srt = ExportLibrary.subtitleFileFor(video)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val started = CompletableDeferred<Unit>()
        val stop = CompletableDeferred<Unit>()
        val queue = SubtitleTaskQueue(scope) { _, _, _ ->
            started.complete(Unit)
            stop.await()
            SubtitleResult(emptyList())
        }
        try {
            assertTrue(queue.submitForFile(video, SubtitleOptions()))
            withTimeout(3_000L) { started.await() }
            assertFalse(canAcquireExclusive(srt))
            assertTrue(canAcquireExclusive(File(video.parentFile, "unrelated.srt")))
            queue.cancelKey(video.canonicalPath)
            withTimeout(3_000L) { queue.awaitIdleKey(video.canonicalPath) }
            assertEquals("已取消", queue.jobs.value[video.canonicalPath]?.phase)
            assertTrue(canAcquireExclusive(video, srt))
            assertFalse(srt.exists())
        } finally {
            stop.complete(Unit)
            scope.cancel()
        }
    }

    @Test
    fun `独立字幕导入尊重异扩展作品对同名 SRT 的独占`() {
        val video = temp.newFile("existing.mkv")
        val sibling = temp.newFile("existing.mp4")
        val srt = ExportLibrary.subtitleFileFor(video).apply { writeText("previous captions") }
        val text = "1\n00:00:00,000 --> 00:00:01,000\nnew captions\n"
        checkNotNull(MediaPathLeases.tryAcquire(MediaPathLeases.Kind.EXCLUSIVE, listOf(sibling, srt))).use {
            assertThrows(IllegalStateException::class.java) {
                SubtitleService.importSrt(video.parentFile, text, video)
            }
            assertEquals("previous captions", srt.readText())
        }
        SubtitleService.importSrt(video.parentFile, text, video)
        assertTrue(srt.readText().contains("new captions"))
        assertTrue(canAcquireExclusive(video, srt))
    }

    private fun canAcquireExclusive(vararg paths: File): Boolean =
        MediaPathLeases.tryAcquire(MediaPathLeases.Kind.EXCLUSIVE, paths.toList()).use { it != null }
}
