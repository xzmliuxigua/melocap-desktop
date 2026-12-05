package com.liverec.desktop.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.GiftHighlightMarker
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.postprocess.MediaTimelineMap
import com.liverec.desktop.postprocess.MediaTimelineSpan
import com.liverec.desktop.postprocess.SessionMediaTimeline
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.editing.CoverFrameCache
import com.liverec.desktop.ui.editing.TimelineView
import com.liverec.desktop.ui.theme.EditorTheme
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.swing.SwingUtilities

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

    @Test
    fun `TimelineView toggles gift highlights and danmaku strips cleanly with track head label`() {
        val cacheDir = tmp.newFolder("covers-gift-toggle")
        val cache = CoverFrameCache(cacheDir)
        val seg = ClipSegment.Video("v1", ClipSource.session("bili_1/s1"), ClipRange(0L, 60_000L))
        val gifts = listOf(
            GiftHighlightMarker(
                id = "g1",
                atMillis = 20_000L,
                endMillis = 23_000L,
                clipStartMs = 12_000L,
                clipEndMs = 30_000L,
                title = "醒目礼物",
                subtitle = "50元",
                totalYuan = 50.0,
                eventCount = 1,
                hasMember = false,
                hasSuperChat = true,
                primaryKind = DanmakuKind.SUPER_CHAT,
                iconUrl = null,
            ),
        )
        val danmaku = listOf(5_000L, 12_000L, 20_000L, 35_000L)
        var showGift by mutableStateOf(true)
        var showDanmaku by mutableStateOf(true)

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(900, 240), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        TimelineView(
                            segments = listOf(seg),
                            selectedIndex = 0,
                            playheadMs = 10_000L,
                            pxPerSecond = 12f,
                            magnetEnabled = true,
                            canUndo = false,
                            canRedo = false,
                            canSplit = true,
                            segmentCovers = emptyMap(),
                            coverCache = cache,
                            onSelect = {},
                            onSeek = {},
                            onScrubStart = {},
                            onScrubEnd = {},
                            onMove = { _, _ -> },
                            onResizeStart = {},
                            onResize = { _, _, _ -> },
                            onResizeEnd = {},
                            onZoomChange = {},
                            onFit = {},
                            onToggleMagnet = {},
                            onSplit = {},
                            onDelete = {},
                            onUndo = {},
                            onRedo = {},
                            onTrackBounds = {},
                            danmakuTimestamps = danmaku,
                            giftMarkers = gifts,
                            showDanmaku = showDanmaku,
                            showGiftHighlights = showGift,
                        )
                    }
                }
            }.use { scene ->
                fun hasTag(tag: String) = scene.semanticsNodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                fun hasText(label: String) = scene.semanticsNodes().any {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == label }
                }

                // 1) Both ON
                scene.render()
                assertTrue(hasTag("timeline_gift_strip"))
                assertTrue(hasTag("timeline_danmaku_strip"))
                assertTrue(hasText("主轨 · 高能"))

                // 2) Gift OFF, Danmaku ON
                showGift = false
                scene.render()
                assertFalse(hasTag("timeline_gift_strip"))
                assertTrue(hasTag("timeline_danmaku_strip"))
                assertTrue(hasText("主轨"))

                // 3) Gift ON, Danmaku OFF
                showGift = true
                showDanmaku = false
                scene.render()
                assertTrue(hasTag("timeline_gift_strip"))
                assertFalse(hasTag("timeline_danmaku_strip"))
                assertTrue(hasText("主轨 · 高能"))

                // 4) Both OFF
                showGift = false
                showDanmaku = false
                scene.render()
                assertFalse(hasTag("timeline_gift_strip"))
                assertFalse(hasTag("timeline_danmaku_strip"))
                assertTrue(hasText("主轨"))
            }
        }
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
