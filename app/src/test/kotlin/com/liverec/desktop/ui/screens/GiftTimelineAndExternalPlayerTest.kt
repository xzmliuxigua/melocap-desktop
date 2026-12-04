package com.liverec.desktop.ui.screens

import com.liverec.desktop.postprocess.MediaTimelineMap
import com.liverec.desktop.postprocess.MediaTimelineSpan
import com.liverec.desktop.postprocess.SessionMediaTimeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GiftTimelineAndExternalPlayerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `external player does not attach ASS to burned output`() {
        val ass = File("danmaku.ass")

        assertNull(externalPlayerAssFor(File("session.danmaku.mp4"), ass))
        assertSame(ass, externalPlayerAssFor(File("session.mp4"), ass))
        assertSame(ass, externalPlayerAssFor(File("seg_001.flv"), ass))
    }

    @Test
    fun `inspector maps focus and clip range across deleted segment gap`() {
        val video = gapVideo()

        val timing = resolveInspectorPlaybackTiming(
            primaryFile = video,
            sourceFocusMs = 150_000L,
            sourceStartMs = 140_000L,
            sourceEndMs = 170_000L,
        )

        assertEquals(180_000L, timing.durationMillis)
        assertEquals(90_000L, timing.focusMillis)
        assertEquals(80_000L, timing.clipStartMillis)
        assertEquals(110_000L, timing.clipEndMillis)
    }

    @Test
    fun `inspector clamps gap and end-boundary ranges to valid media window`() {
        val video = gapVideo()

        val inGap = resolveInspectorPlaybackTiming(
            primaryFile = video,
            sourceFocusMs = 90_000L,
            sourceStartMs = 60_000L,
            sourceEndMs = 120_000L,
        )
        assertEquals(60_000L, inGap.focusMillis)
        assertTrue(inGap.clipStartMillis!! <= inGap.clipEndMillis!!)
        assertTrue(inGap.clipEndMillis!! - inGap.clipStartMillis!! >= 1_000L)
        assertTrue(inGap.clipEndMillis!! <= inGap.durationMillis)

        val atEnd = resolveInspectorPlaybackTiming(
            primaryFile = video,
            sourceFocusMs = 240_000L,
            sourceStartMs = 230_000L,
            sourceEndMs = 250_000L,
        )
        assertEquals(180_000L, atEnd.focusMillis)
        assertEquals(170_000L, atEnd.clipStartMillis)
        assertEquals(180_000L, atEnd.clipEndMillis)
        assertTrue(atEnd.clipStartMillis!! <= atEnd.clipEndMillis!!)
    }

    @Test
    fun `inspector preserves source timing when there is no timeline sidecar`() {
        val video = tmp.newFile("plain.mp4")

        val timing = resolveInspectorPlaybackTiming(
            primaryFile = video,
            sourceFocusMs = 150_000L,
            sourceStartMs = 140_000L,
            sourceEndMs = 170_000L,
            fallbackDurationMs = 240_000L,
        )

        assertEquals(240_000L, timing.durationMillis)
        assertEquals(150_000L, timing.focusMillis)
        assertEquals(140_000L, timing.clipStartMillis)
        assertEquals(170_000L, timing.clipEndMillis)
    }

    private fun gapVideo(): File {
        val video = tmp.newFile("session.mp4")
        val timeline = MediaTimelineMap(
            spans = listOf(
                MediaTimelineSpan("seg_000.flv", 0L, 60_000L, 0L, 60_000L),
                MediaTimelineSpan("seg_002.flv", 120_000L, 240_000L, 60_000L, 180_000L),
            ),
        )
        assertTrue(SessionMediaTimeline.write(video, timeline))
        return video
    }
}
