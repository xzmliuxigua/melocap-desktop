package com.liverec.desktop.editing

import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.SegmentSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ClipMaterialResolverTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun prefersCleanSessionMp4WhenCleanAndBurnedVideosBothExist() {
        val root = temp.newFolder("recordings")
        val sessionDir = File(root, "session").apply { mkdirs() }
        val clean = File(sessionDir, "session.mp4").apply { writeText("clean") }
        File(sessionDir, "session.danmaku.mp4").writeText("burned")
        File(sessionDir, "seg_000.flv").writeText("raw")

        val material = resolver(root).resolve(ClipSource.session("session"))

        assertNotNull(material)
        assertEquals(listOf(clean), material!!.parts.map { it.file })
    }

    @Test
    fun prefersRawSegmentsOverBurnedVideoWhenCleanSessionVideoIsAbsent() {
        val root = temp.newFolder("recordings")
        val sessionDir = File(root, "session").apply { mkdirs() }
        val segment = File(sessionDir, "seg_000.flv").apply { writeText("raw") }
        File(sessionDir, "session.danmaku.mp4").writeText("burned")
        SessionMetaStore.write(
            sessionDir,
            SessionMeta(
                platform = PlatformId.BILIBILI,
                roomId = "test-room",
                startedAtMillis = 1L,
                segments = listOf(SegmentSpan(segment.name, startMillis = 0L, durationMillis = 1_000L)),
            ),
        )

        val material = resolver(root).resolve(ClipSource.session("session"))

        assertNotNull(material)
        assertEquals(listOf(segment), material!!.parts.map { it.file })
    }

    @Test
    fun fallsBackToBurnedVideoWhenItIsTheOnlySessionVideo() {
        val root = temp.newFolder("recordings")
        val sessionDir = File(root, "session").apply { mkdirs() }
        val burned = File(sessionDir, "session.danmaku.mp4").apply { writeText("burned") }

        val material = resolver(root).resolve(ClipSource.session("session"))

        assertNotNull(material)
        assertEquals(listOf(burned), material!!.parts.map { it.file })
    }

    @Test
    fun refreshesCachedBurnedFallbackWhenRawSegmentsAppear() {
        val root = temp.newFolder("recordings")
        val sessionDir = File(root, "session").apply { mkdirs() }
        val burned = File(sessionDir, "session.danmaku.mp4").apply { writeText("burned") }
        val resolver = resolver(root)
        val source = ClipSource.session("session")

        assertEquals(listOf(burned), resolver.resolve(source)!!.parts.map { it.file })

        val segment = File(sessionDir, "seg_000.flv").apply { writeText("raw") }
        SessionMetaStore.write(
            sessionDir,
            SessionMeta(
                platform = PlatformId.BILIBILI,
                roomId = "test-room",
                startedAtMillis = 1L,
                segments = listOf(SegmentSpan(segment.name, startMillis = 0L, durationMillis = 1_000L)),
            ),
        )

        assertEquals(listOf(segment), resolver.resolve(source)!!.parts.map { it.file })
    }

    private fun resolver(root: File) =
        ClipMaterialResolver(root, File(root, "project")) { "missing-ffmpeg" }
}
