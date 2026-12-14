package com.liverec.desktop.ui

import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.recorder.RecordingStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ShowcaseWorkspaceTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `showcase data stays isolated and setup preserves preview edits`() {
        val previousHome = System.getProperty("user.home")
        val previousShowcase = System.getProperty("liverec.showcase")
        val previousAssets = System.getProperty("liverec.showcase.assets")
        val previousRecordingRoot = RecordingStorage.root()
        val previewHome = temporaryFolder.newFolder("preview-home")
        val assets = temporaryFolder.newFolder("assets")
        File(assets, "ridge-broll.mp4").writeBytes(byteArrayOf(1, 2, 3))
        File(assets, "ridge-original.mp4").writeBytes(byteArrayOf(4, 5, 6))

        try {
            System.setProperty("user.home", previewHome.absolutePath)
            System.setProperty("liverec.showcase", "true")
            System.setProperty("liverec.showcase.assets", assets.absolutePath)
            RecordingStorage.setRootDirectory(File(previewHome, "LiveRecRecordings"))

            assertTrue(ShowcaseWorkspace.prepareIfEnabled())
            assertNotNull(SessionMetaStore.read(ShowcaseWorkspace.portraitSession()))
            assertTrue(ShowcaseWorkspace.completedConvertOutput().isFile)

            val editedVideo = File(ShowcaseWorkspace.landscapeSession(), "session.mp4")
            editedVideo.writeText("preview-only edit")
            assertTrue(ShowcaseWorkspace.prepareIfEnabled())
            assertEquals("preview-only edit", editedVideo.readText())
            assertTrue(File(previewHome, ".liverec/.melocap-ui-showcase-v1").isFile)
        } finally {
            restoreProperty("user.home", previousHome)
            restoreProperty("liverec.showcase", previousShowcase)
            restoreProperty("liverec.showcase.assets", previousAssets)
            RecordingStorage.setRootDirectory(previousRecordingRoot)
        }
    }

    private fun restoreProperty(name: String, value: String?) {
        if (value == null) System.clearProperty(name) else System.setProperty(name, value)
    }
}
