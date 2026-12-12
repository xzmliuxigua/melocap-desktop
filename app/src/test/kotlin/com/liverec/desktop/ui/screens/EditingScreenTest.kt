package com.liverec.desktop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipProjectEntry
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.editing.EditingStorage
import com.liverec.desktop.editing.cleanProjectName
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.swing.SwingUtilities

class EditingScreenTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun `editing lists drafts without duplicating exported films or touching their files`() {
        val previousRoot = RecordingStorage.root()
        val root = temp.newFolder("recordings")
        val projectsRootKey = MediaScreenCache.rootKeyFor(EditingStorage.projectsRoot(root))
        MediaScreenCache.editingProjectsByRoot.remove(projectsRootKey)
        RecordingStorage.setRootDirectory(root)
        var scene: TypographyScene? = null
        try {
            val projectStore = EditingStorage.projects(root)
            val id = checkNotNull(projectStore.create("保留草稿甲", 1_795_176_000_000L))
            val exportRoot = ExportLibrary.root(root).apply { mkdirs() }
            // Sentinel is never played: this test guards output ownership, not media decoding.
            val film = File(exportRoot, "20261121_120000_已导出文件保留.mp4").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            val bytesBefore = film.readBytes()
            SwingUtilities.invokeAndWait {
                scene = TypographyScene(IntSize(719, 540), 1f) {
                    LiveRecDesktopTheme(false) {
                        Surface(color = AppleColors.WindowBackground) {
                            EditingScreen(onOpenEditor = {})
                        }
                    }
                }
            }
            var texts = emptyList<String>()
            val deadline = System.nanoTime() + 5_000_000_000L
            do {
                SwingUtilities.invokeAndWait {
                    scene!!.render()
                    texts = scene!!.semanticsNodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
                }
                if ("保留草稿甲" in texts) break
                Thread.sleep(10)
            } while (System.nanoTime() < deadline)
            assertTrue("Real project load must complete", "保留草稿甲" in texts)
            assertTrue("Keep project creation reachable", "新建剪辑" in texts)
            assertFalse("Exported works belong to 导出作品, not a duplicate section", texts.any { it == "成片" || it.contains("部成片") })
            assertFalse("Redundant section header should be removed", texts.any { it == "进行中的剪辑" || it == "0 段" })
            assertTrue("Header should count drafts only", "1 个草稿" in texts)
            assertArrayEquals("Removing a view must not delete or rewrite output", bytesBefore, film.readBytes())
            assertEquals("保留草稿甲", projectStore.read(id)?.name)
        } finally {
            SwingUtilities.invokeAndWait { scene?.close() }
            MediaScreenCache.editingProjectsByRoot.remove(projectsRootKey)
            RecordingStorage.setRootDirectory(previousRoot)
        }
    }

    @Test
    fun `editing 2-column project preview cards render cleanly in light and dark captures`() {
        val preview = createSynthetic16x9Bitmap()
        val project1 = ClipProjectEntry(
            id = "proj-1",
            project = ClipProject(
                name = "星野歌回高光合辑",
                segments = listOf(
                    ClipSegment.Video("s1", ClipSource.session("bili_1/s1"), ClipRange(0L, 125_000L)),
                    ClipSegment.Video("s2", ClipSource.session("bili_1/s2"), ClipRange(0L, 95_000L)),
                ),
                updatedAtMillis = 1_795_176_000_000L,
            ),
            updatedAtMillis = 1_795_176_000_000L,
        )
        val project2 = ClipProjectEntry(
            id = "proj-2",
            project = ClipProject(
                name = "待剪辑空草稿",
                segments = emptyList(),
                updatedAtMillis = 1_795_176_000_000L,
            ),
            updatedAtMillis = 1_795_176_000_000L,
        )
        for (dark in listOf(false, true)) {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(920, 420), 1f) {
                    LiveRecDesktopTheme(dark) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(AppleColors.WindowBackground)
                                .padding(20.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            EditingProjectCard(
                                entry = project1,
                                exporting = true,
                                onOpen = {},
                                onRename = {},
                                onDelete = {},
                                modifier = Modifier.weight(1f),
                                previewBitmap = preview,
                                allowDiskPreview = false,
                            )
                            EditingProjectCard(
                                entry = project2,
                                exporting = false,
                                onOpen = {},
                                onRename = {},
                                onDelete = {},
                                modifier = Modifier.weight(1f),
                                previewBitmap = null,
                                allowDiskPreview = false,
                            )
                        }
                    }
                }.use { scene ->
                    scene.render()
                    val texts = scene.semanticsNodes().flatMap {
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text }
                    }
                    assertTrue("星野歌回高光合辑" in texts)
                    assertTrue("待剪辑空草稿" in texts)
                    assertTrue("导出中" in texts)
                    assertTrue("2 段" in texts)
                    assertTrue("00:03:40" in texts)
                    assertTrue("待添加素材" in texts)
                    assertFalse("空草稿不应堆叠 0 段与 0 秒角标", texts.any { it == "0 段" || it == "00:00:00" })
                    scene.capture(if (dark) "editing-projects-dark.png" else "editing-projects-light.png")
                }
            }
        }
    }

    @Test
    fun `suggestNextUntitledName avoids collisions and cache waits for pending save`() {
        val entries = listOf(
            ClipProjectEntry("1", ClipProject("未命名剪辑"), 1L),
            ClipProjectEntry("2", ClipProject("未命名剪辑 2"), 2L),
            ClipProjectEntry("3", ClipProject("未命名剪辑 4"), 3L),
        )
        assertEquals("未命名剪辑", suggestNextUntitledName(emptyList(), "未命名剪辑"))
        assertEquals("未命名剪辑 3", suggestNextUntitledName(entries, "未命名剪辑"))
        assertEquals("示例标题", cleanProjectName("  示例标题  "))

        val previousRoot = RecordingStorage.root()
        val root = temp.newFolder("cache-sync-root")
        val projectsRootKey = MediaScreenCache.rootKeyFor(EditingStorage.projectsRoot(root))
        RecordingStorage.setRootDirectory(root)
        try {
            val store = EditingStorage.projects(root)
            val id = checkNotNull(store.create("原草稿名", 100L))
            val version = checkNotNull(store.reserveWrite(id))
            runBlocking {
                val saveJob = launch {
                    delay(80)
                    store.writeReserved(id, ClipProject(name = "剪完新名字", updatedAtMillis = 500L), version)
                }
                MediaScreenCache.registerPendingProjectSave(projectsRootKey, saveJob)
                MediaScreenCache.awaitPendingProjectSaves(projectsRootKey)
                assertEquals("剪完新名字", store.read(id)?.name)
            }
        } finally {
            MediaScreenCache.editingProjectsByRoot.remove(projectsRootKey)
            RecordingStorage.setRootDirectory(previousRoot)
        }
    }

    private fun createSynthetic16x9Bitmap(): ImageBitmap {
        val w = 160
        val h = 90
        val bytes = ByteArray(w * h * 4)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = (y * w + x) * 4
                val nx = x.toFloat() / w
                val ny = y.toFloat() / h
                val accent = ((nx * 90f) + (1f - ny) * 70f).toInt().coerceIn(0, 255)
                bytes[idx] = (55 + (nx * 60f).toInt()).coerceIn(0, 255).toByte()
                bytes[idx + 1] = (95 + accent / 2).coerceIn(0, 255).toByte()
                bytes[idx + 2] = (38 + (ny * 85f).toInt()).coerceIn(0, 255).toByte()
                bytes[idx + 3] = 255.toByte()
            }
        }
        val bmp = Bitmap()
        bmp.allocPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
        bmp.installPixels(bytes)
        return bmp.asComposeImageBitmap()
    }
}
