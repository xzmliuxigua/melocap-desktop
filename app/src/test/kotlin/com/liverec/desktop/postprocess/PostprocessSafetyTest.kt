package com.liverec.desktop.postprocess

import com.liverec.desktop.data.CleanupCandidate
import com.liverec.desktop.recorder.RecordingCleaner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class PostprocessSafetyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `assFilterFor escapes Windows drive colon, single quotes, brackets, commas, and semicolons`() {
        val file = File("""C:\Users\O'Brien\sub [1],a;b\danmaku.ass""")
        val filter = FFmpegEngine.assFilterFor(file)

        assertTrue(filter.startsWith("ass="))
        assertFalse("Windows 反斜杠应统一转斜杠", filter.contains("\\C") || filter.contains("/\\"))
        assertTrue(filter.contains("""\\:"""))
        assertTrue(filter.contains("""\\\'"""))
        assertTrue(filter.contains("""\[1\]"""))
        assertTrue(filter.contains("""\,a\;b"""))
    }

    @Test
    fun `shouldDeleteSourceSegments refuses missing, empty, invalid, or severely truncated outputs`() {
        assertFalse(
            ConversionController.shouldDeleteSourceSegments(
                metaDurationMillis = 60_000L,
                outputExists = false,
                outputBytes = 1024L,
                outputHasStream = true,
                outputDurationMillis = 60_000L,
            )
        )
        assertFalse(
            ConversionController.shouldDeleteSourceSegments(
                metaDurationMillis = 60_000L,
                outputExists = true,
                outputBytes = 0L,
                outputHasStream = true,
                outputDurationMillis = 60_000L,
            )
        )
        assertFalse(
            ConversionController.shouldDeleteSourceSegments(
                metaDurationMillis = 60_000L,
                outputExists = true,
                outputBytes = 2048L,
                outputHasStream = false,
                outputDurationMillis = 60_000L,
            )
        )
        assertFalse(
            ConversionController.shouldDeleteSourceSegments(
                metaDurationMillis = 60_000L,
                outputExists = true,
                outputBytes = 2048L,
                outputHasStream = true,
                outputDurationMillis = 15_000L,
            )
        )
        assertTrue(
            ConversionController.shouldDeleteSourceSegments(
                metaDurationMillis = 60_000L,
                outputExists = true,
                outputBytes = 2048L,
                outputHasStream = true,
                outputDurationMillis = 59_000L,
            )
        )
    }

    @Test
    fun `RecordingCleaner refuses paths outside rootDir and unlinks symlinks without deleting target`() {
        val sandbox = tempFolder.newFolder("cleaner_sandbox")
        val recRoot = File(sandbox, "recordings").apply { mkdirs() }
        val outsideDir = File(sandbox, "outside_keep").apply { mkdirs() }
        val preciousFile = File(outsideDir, "precious.txt").apply { writeText("do-not-delete") }

        val doomedSession = File(recRoot, "anchor/20261114_100000").apply { mkdirs() }
        val insideFile = File(doomedSession, "seg_000.flv").apply { writeText("12345") }

        val linkedChild = File(doomedSession, "linked_out").toPath()
        val symlinkCreated = runCatching {
            Files.createSymbolicLink(linkedChild, outsideDir.toPath())
            true
        }.getOrDefault(false)

        val report = RecordingCleaner.deleteSessions(
            rootDir = recRoot,
            doomed = listOf(
                CleanupCandidate(
                    path = doomedSession.absolutePath,
                    startedAtMillis = 1_000L,
                    sizeBytes = 5L,
                    active = false,
                    hasClips = false,
                ),
                CleanupCandidate(
                    path = outsideDir.absolutePath,
                    startedAtMillis = 1_000L,
                    sizeBytes = 13L,
                    active = false,
                    hasClips = false,
                ),
            ),
        )

        assertTrue("外部目录必须被边界检查拒绝删除", outsideDir.absolutePath in report.failures)
        assertTrue(outsideDir.exists())
        assertTrue(preciousFile.exists())
        assertEquals("do-not-delete", preciousFile.readText())
        assertFalse(insideFile.exists())
        assertFalse(doomedSession.exists())
        if (symlinkCreated) {
            assertFalse(Files.exists(linkedChild))
        }
    }
}
