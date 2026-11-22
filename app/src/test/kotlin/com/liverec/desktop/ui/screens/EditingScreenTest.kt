package com.liverec.desktop.ui.screens

import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import com.liverec.desktop.editing.EditingStorage
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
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
                            EditingScreen(onOpenEditor = {}, onRequestPlay = { error("Draft page must not invoke output playback") })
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
            assertTrue("Header should count drafts only", "1 个草稿" in texts)
            assertArrayEquals("Removing a view must not delete or rewrite output", bytesBefore, film.readBytes())
            assertEquals("保留草稿甲", projectStore.read(id)?.name)
        } finally {
            SwingUtilities.invokeAndWait { scene?.close() }
            RecordingStorage.setRootDirectory(previousRoot)
        }
    }
}
