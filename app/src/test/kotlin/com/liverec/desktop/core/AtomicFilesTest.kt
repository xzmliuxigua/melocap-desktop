package com.liverec.desktop.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AtomicFilesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `writeTextAtomic overwrites existing target cleanly and leaves no tmp file`() {
        val dir = tempFolder.newFolder("atomic_write")
        val target = File(dir, "config.json")
        target.writeText("""{"version":1}""", Charsets.UTF_8)

        AtomicFiles.writeTextAtomic(target, """{"version":2,"name":"西瓜"}""", sync = true)

        assertEquals("""{"version":2,"name":"西瓜"}""", target.readText(Charsets.UTF_8))
        val leftovers = dir.listFiles().orEmpty().filter { it.name.endsWith(".tmp") }
        assertTrue("不应该残留临时文件：$leftovers", leftovers.isEmpty())
    }

    @Test
    fun `promoteTemp rejects collision when replaceExisting is false`() {
        val dir = tempFolder.newFolder("promote_no_replace")
        val target = File(dir, "existing.txt").apply { writeText("old") }
        val tmp = File(dir, "existing.txt.tmp").apply { writeText("new") }

        val ok = AtomicFiles.promoteTemp(tmp, target, replaceExisting = false)

        assertFalse(ok)
        assertEquals("old", target.readText())
        assertTrue(tmp.exists())
    }

    @Test
    fun `moveUnique produces distinct target names without overwriting existing files`() {
        val srcDir = tempFolder.newFolder("move_src")
        val dstDir = tempFolder.newFolder("move_dst")
        File(dstDir, "clip.mp4").writeText("first")

        val src1 = File(srcDir, "a.tmp").apply { writeText("second") }
        val moved1 = AtomicFiles.moveUnique(src1, dstDir, "clip", ".mp4")

        assertNotNull(moved1)
        assertEquals("clip_2.mp4", moved1!!.name)
        assertEquals("first", File(dstDir, "clip.mp4").readText())
        assertEquals("second", moved1.readText())
        assertFalse(src1.exists())

        val src2 = File(srcDir, "b.tmp").apply { writeText("third") }
        val moved2 = AtomicFiles.moveUnique(src2, dstDir, "clip", ".mp4")
        assertEquals("clip_3.mp4", moved2?.name)
        assertEquals("third", moved2?.readText())
    }

    @Test
    fun `moveUnique returns null cleanly when source does not exist`() {
        val src = File(tempFolder.root, "missing.mp4")
        val dstDir = tempFolder.newFolder("move_missing")
        assertNull(AtomicFiles.moveUnique(src, dstDir, "x", ".mp4"))
    }
}
