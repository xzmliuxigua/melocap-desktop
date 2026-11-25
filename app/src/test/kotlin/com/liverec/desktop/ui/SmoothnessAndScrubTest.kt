package com.liverec.desktop.ui

import androidx.compose.ui.unit.IntSize
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.accumulateSmoothScrollDelta
import com.liverec.desktop.ui.components.stepSmoothScroll
import com.liverec.desktop.ui.editing.CoverFrameCache
import com.liverec.desktop.ui.editing.LatestScrubQueue
import com.liverec.desktop.ui.editing.TimelineMetrics
import com.liverec.desktop.ui.editing.TimelineView
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.swing.SwingUtilities
import kotlin.math.abs

@OptIn(ExperimentalCoroutinesApi::class)
class SmoothnessAndScrubTest {

    @Test
    fun `smooth scroll physics converges monotonically at 60Hz and 180Hz`() {
        for (dt in listOf(1f / 60f, 1f / 180f)) {
            var remaining = 240f
            var total = 0f
            var prevAbs = Float.MAX_VALUE
            var frames = 0
            while (abs(remaining) > 0f && frames < 600) {
                val (step, next) = stepSmoothScroll(remaining, dt)
                assertTrue("Step must stay finite and non-negative for positive delta", step >= 0f && step.isFinite())
                assertTrue("Remaining distance must decay strictly", abs(next) < prevAbs)
                total += step
                prevAbs = abs(next)
                remaining = next
                frames++
            }
            assertEquals("Remaining should snap cleanly to zero (dt=$dt)", 0f, remaining, 0f)
            assertEquals("Total scrolled pixels must preserve target delta (dt=$dt)", 240f, total, 0.01f)
            assertTrue("Should settle comfortably within ~1s (dt=$dt, frames=$frames)", frames in 5..300)
        }

        val (nanStep, nanNext) = stepSmoothScroll(Float.NaN, 1f / 180f)
        assertEquals(0f, nanStep, 0f)
        assertEquals(0f, nanNext, 0f)
    }

    @Test
    fun `smooth scroll accumulator stacks same direction and brakes on reversal`() {
        val stacked = accumulateSmoothScrollDelta(120f, 80f)
        assertEquals(200f, stacked, 0.001f)

        val reversed = accumulateSmoothScrollDelta(200f, -64f)
        assertEquals(-64f, reversed, 0.001f)

        val clamped = accumulateSmoothScrollDelta(1750f, 500f, maxQueuedPx = 1800f)
        assertEquals(1800f, clamped, 0.001f)
    }

    @Test
    fun `latest scrub queue coalesces drag bursts and honors immediate seeks`() = runTest {
        val queue = LatestScrubQueue()
        val decoded = mutableListOf<Long>()
        val consumer = backgroundScope.launch {
            queue.consume(coalesceMillis = 60L) { decoded += it }
        }

        queue.request(100L)
        runCurrent()
        advanceTimeBy(20L)
        queue.request(200L)
        advanceTimeBy(20L)
        queue.request(350L)
        advanceTimeBy(30L)
        runCurrent()

        assertEquals("Rapid drag updates must coalesce to final position", listOf(350L), decoded)

        queue.request(900L, immediate = true)
        runCurrent()
        assertEquals("Immediate seek must execute without coalesce wait", listOf(350L, 900L), decoded)

        consumer.cancelAndJoin()
    }

    @Test
    fun `motion specs and timeline view render cleanly without layout crashes`() {
        assertNotNull(AppMotion.pageTransitionSpec())
        assertNotNull(AppMotion.tabFadeSpec())

        val cacheDir = kotlin.io.path.createTempDirectory("smooth-timeline-test").toFile()
        try {
            val segments = listOf(
                ClipSegment.Video(
                    id = "seg-1",
                    source = ClipSource.session("bili_1/s1"),
                    range = ClipRange(0L, 10_000L),
                ),
            )
            val cache = CoverFrameCache(File(cacheDir, "covers"))
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(960, 320), 1f) {
                    LiveRecDesktopTheme(isDark = true) {
                        TimelineView(
                            segments = segments,
                            selectedIndex = 0,
                            playheadMs = 2_000L,
                            pxPerSecond = TimelineMetrics.DEFAULT_PX_PER_SECOND,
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
                        )
                    }
                }.use { scene ->
                    scene.render()
                    scene.layout("第 1 段")
                }
            }
        } finally {
            cacheDir.deleteRecursively()
        }
    }
}
