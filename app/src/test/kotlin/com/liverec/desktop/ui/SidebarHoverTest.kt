package com.liverec.desktop.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.runtime.CompositionLocalProvider
import com.liverec.desktop.ui.components.LocalRecordingPulseAllowed
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import com.liverec.desktop.ui.theme.AppleColors
import org.junit.Assert.*
import org.junit.Test
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.math.abs

@OptIn(ExperimentalComposeUiApi::class)
class SidebarHoverTest {
    @Test fun `hover and exit transition fluidly and settle cleanly in either theme`() {
        for (dark in listOf(false, true)) {
            lateinit var scene: ImageComposeScene
            SwingUtilities.invokeAndWait {
                scene = ImageComposeScene(180, 48, Density(1f)) {
                    LiveRecDesktopTheme(dark) {
                        CompositionLocalProvider(LocalRecordingPulseAllowed provides true) {
                            MacSidebarItem(NavItem.LIBRARY, false, null, AppleColors.SystemGreen, {})
                        }
                    }
                }
            }
            var t = 1_000_000_000L
            fun frame(): IntArray {
                t += 16_000_000L
                lateinit var pixels: IntArray
                SwingUtilities.invokeAndWait {
                    scene.render(t).use { image ->
                        image.encodeToData()!!.use { data ->
                            val bitmap = ImageIO.read(data.bytes.inputStream())
                            pixels = bitmap.getRGB(0, 0, 180, 48, null, 0, 180)
                        }
                    }
                }
                return pixels
            }
            try {
                repeat(4) { frame() }
                val resting = frame()

                SwingUtilities.invokeAndWait { scene.sendPointerEvent(PointerEventType.Move, Offset(60f, 20f)) }
                val firstHoverFrame = frame()
                val secondHoverFrame = frame()
                repeat(32) { frame() }
                val settled = frame()
                val settledAfter = frame()

                assertFalse("Hover should visibly distinguish the item (dark=$dark)", resting.contentEquals(settled))
                assertFalse(
                    "Hover should glide across intermediate frames rather than snapping rigidly (dark=$dark)",
                    firstHoverFrame.contentEquals(settled) && secondHoverFrame.contentEquals(settled),
                )
                assertArrayEquals("Settled hover must stop repainting (dark=$dark)", settled, settledAfter)

                SwingUtilities.invokeAndWait { scene.sendPointerEvent(PointerEventType.Move, Offset(250f, 70f)) }
                val firstExitFrame = frame()
                repeat(36) { frame() }
                val exited = frame()
                val exitedAfter = frame()

                assertFalse("Exit should animate smoothly back to rest (dark=$dark)", firstExitFrame.contentEquals(exited))
                assertArrayEquals("Exit must settle cleanly with zero residual drift (dark=$dark)", resting, exited)
                assertArrayEquals("Settled rest must stop repainting (dark=$dark)", exited, exitedAfter)
            } finally { SwingUtilities.invokeAndWait { scene.close() } }
        }
    }

    @Test fun `sidebar selection indicator glides smoothly across intermediate positions`() {
        val w = 210
        val h = 420
        var current by mutableStateOf(NavItem.MONITOR)
        lateinit var scene: ImageComposeScene
        SwingUtilities.invokeAndWait {
            scene = ImageComposeScene(w, h, Density(1f)) {
                LiveRecDesktopTheme(true) {
                    MacSidebar(
                        selected = current,
                        onSelect = { current = it },
                        liveBadge = 0,
                        recordingBadge = 0,
                        convertingBadge = 0,
                        isMonitoring = false,
                        totalKbps = 0,
                        diskFreeBytes = 100L,
                        diskTotalBytes = 200L,
                        diskRootPath = "D:/",
                        isLowDisk = false,
                        isDark = true,
                    )
                }
            }
        }

        var t = 1_000_000_000L
        fun renderFrame(): IntArray {
            t += 16_000_000L
            lateinit var pixels: IntArray
            SwingUtilities.invokeAndWait {
                scene.render(t).use { image ->
                    image.encodeToData()!!.use { data ->
                        val bitmap = ImageIO.read(data.bytes.inputStream())
                        pixels = bitmap.getRGB(0, 0, w, h, null, 0, w)
                    }
                }
            }
            return pixels
        }

        fun greenIndicatorCentroidY(pixels: IntArray): Double {
            var ySum = 0.0
            var count = 0
            for (y in 45 until 310) {
                for (x in 0 until w) {
                    val rgb = pixels[y * w + x]
                    val r = (rgb ushr 16) and 0xFF
                    val g = (rgb ushr 8) and 0xFF
                    val b = rgb and 0xFF
                    if (g > r + 40 && g > b + 20) {
                        ySum += y
                        count++
                    }
                }
            }
            assertTrue("Expected bright green indicator pixels in nav area, got $count", count > 20)
            return ySum / count
        }

        fun countBrightGreenPixels(pixels: IntArray, yRange: IntRange): Int {
            var count = 0
            for (y in yRange) {
                for (x in 0 until w) {
                    val rgb = pixels[y * w + x]
                    val r = (rgb ushr 16) and 0xFF
                    val g = (rgb ushr 8) and 0xFF
                    val b = rgb and 0xFF
                    if (g > r + 40 && g > b + 20) count++
                }
            }
            return count
        }

        try {
            repeat(5) { renderFrame() }
            val startY = greenIndicatorCentroidY(renderFrame())

            // Simulate clicking EXPORT: mouse press must NOT flash a green focus box on EXPORT before release/glide
            val exportTargetY = (startY + 111.0).toFloat()
            val exportBand = (exportTargetY.toInt() - 16)..(exportTargetY.toInt() + 16)
            SwingUtilities.invokeAndWait {
                scene.sendPointerEvent(PointerEventType.Move, Offset(100f, exportTargetY))
            }
            renderFrame()
            SwingUtilities.invokeAndWait {
                scene.sendPointerEvent(PointerEventType.Press, Offset(100f, exportTargetY))
            }
            val pressFrame1 = renderFrame()
            val pressFrame2 = renderFrame()
            assertEquals(
                "Pressing EXPORT must not flash a green border on EXPORT before sliding arrives",
                0,
                countBrightGreenPixels(pressFrame1, exportBand) + countBrightGreenPixels(pressFrame2, exportBand),
            )

            SwingUtilities.invokeAndWait {
                scene.sendPointerEvent(PointerEventType.Release, Offset(100f, exportTargetY))
            }
            renderFrame()
            assertEquals("Releasing pointer on EXPORT must select EXPORT", NavItem.EXPORT, current)

            val frames = List(30) { greenIndicatorCentroidY(renderFrame()) }
            val midFrames = frames.subList(2, 9)
            val prevEndY = frames[28]
            val endY = frames[29]

            assertTrue("Indicator should move downward to EXPORT (start=$startY, end=$endY)", endY > startY + 70.0)
            assertTrue(
                "Indicator should glide smoothly through intermediate positions rather than teleporting (start=$startY, mid=$midFrames, end=$endY)",
                midFrames.any { it > startY + 10.0 && it < endY - 10.0 },
            )
            assertTrue("Indicator should settle without oscillation (prevEnd=$prevEndY, end=$endY)", abs(endY - prevEndY) < 1.0)
        } finally {
            SwingUtilities.invokeAndWait { scene.close() }
        }
    }
}
