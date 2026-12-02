package com.liverec.desktop.ui.screens

import com.liverec.desktop.export.MediaPathLeases
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LibraryDeleteProtectionTest {
    @Test
    fun `confirm deletion refuses a session with a leased child and can retry after release`() {
        withSession { session, video ->
            val lease = requireNotNull(MediaPathLeases.tryAcquire(MediaPathLeases.Kind.EXPORT, listOf(video)))
            lease.use {
                assertNotNull(deleteSessionWithLease(session) { null })
                assertTrue(video.isFile)
            }
            assertNull(deleteSessionWithLease(session) { null })
            assertTrue(!session.exists())
        }
    }

    @Test
    fun `state recheck runs under exclusive lease and a blocked delete releases it`() {
        withSession { session, video ->
            val blocked = deleteSessionWithLease(session) {
                val conflicting = MediaPathLeases.tryAcquire(MediaPathLeases.Kind.SUBTITLE, listOf(video))
                conflicting?.close()
                assertNull(conflicting)
                "该场次正在录制中"
            }
            assertEquals("该场次正在录制中", blocked)
            assertTrue(video.isFile)
            requireNotNull(MediaPathLeases.tryAcquire(MediaPathLeases.Kind.SUBTITLE, listOf(video))).close()
        }
    }

    private fun withSession(block: (File, File) -> Unit) {
        val root = Files.createTempDirectory("library-delete-protection").toFile()
        try {
            val dir = File(root, "session").apply { mkdir() }
            val video = File(dir, "seg_000.flv").apply { writeText("synthetic") }
            block(dir, video)
        } finally {
            root.deleteRecursively()
        }
    }
}
