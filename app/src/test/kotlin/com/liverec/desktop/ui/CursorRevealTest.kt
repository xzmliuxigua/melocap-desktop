package com.liverec.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.liverec.desktop.ui.components.LocalRecordingPulseAllowed
import com.liverec.desktop.ui.components.appleCardSurface
import com.liverec.desktop.ui.components.computeRevealFalloff
import com.liverec.desktop.ui.components.cursorRevealGlass
import com.liverec.desktop.ui.components.desktopCanvasAtmosphere
import com.liverec.desktop.ui.components.luminous3dCard
import com.liverec.desktop.ui.components.resolveEffectiveRevealRadius
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.math.abs

@OptIn(ExperimentalComposeUiApi::class)
class CursorRevealTest {

    @Test
    fun `reveal falloff peaks at cursor decays smoothly and guards invalid numbers`() {
        assertEquals(1f, computeRevealFalloff(0f, 80f), 1e-5f)
        val near = computeRevealFalloff(20f, 80f)
        val mid = computeRevealFalloff(40f, 80f)
        val far = computeRevealFalloff(60f, 80f)
        assertTrue("Expected monotonic decay: $near > $mid > $far", near > mid && mid > far)
        assertEquals(0f, computeRevealFalloff(80f, 80f), 1e-5f)
        assertEquals(0f, computeRevealFalloff(120f, 80f), 1e-5f)
        assertEquals(0f, computeRevealFalloff(Float.NaN, 80f), 0f)
        assertEquals(0f, computeRevealFalloff(10f, 0f), 0f)
        assertEquals(0f, computeRevealFalloff(10f, -10f), 0f)
    }

    @Test
    fun `effective reveal radius adapts proportionally without flooding wide rows`() {
        val iconR = resolveEffectiveRevealRadius(28f, 28f, minRadiusPx = 30f, maxRadiusPx = 120f, factor = 0.46f)
        assertEquals(30f, iconR, 1e-3f)
        val navR = resolveEffectiveRevealRadius(180f, 38f, minRadiusPx = 42f, maxRadiusPx = 82f, factor = 0.46f)
        assertTrue("Nav row reveal radius should stay localized around cursor (got $navR)", navR in 75f..84f)
        val cardR = resolveEffectiveRevealRadius(420f, 180f, minRadiusPx = 80f, maxRadiusPx = 160f, factor = 0.42f)
        assertEquals(160f, cardR, 1e-3f)
    }

    @Test
    fun `cursorRevealGlass lights only around cursor without graying far edge and settles cleanly`() {
        for (dark in listOf(true, false)) {
            val w = 240
            val h = 56
            lateinit var scene: ImageComposeScene
            SwingUtilities.invokeAndWait {
                scene = ImageComposeScene(w, h, Density(1f)) {
                    LiveRecDesktopTheme(dark) {
                        CompositionLocalProvider(LocalRecordingPulseAllowed provides true) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(AppleColors.CardBackground)
                                    .padding(4.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(width = 232.dp, height = 48.dp)
                                        .cursorRevealGlass(
                                            shape = RoundedCornerShape(9.dp),
                                            minRadiusDp = 42.dp,
                                            maxRadiusDp = 64.dp,
                                            radiusFactor = 0.30f,
                                        ),
                                )
                            }
                        }
                    }
                }
            }

            var t = 1_000_000_000L
            fun render(): IntArray {
                t += 16_000_000L
                lateinit var pixels: IntArray
                SwingUtilities.invokeAndWait {
                    scene.render(t).use { image ->
                        image.encodeToData()!!.use { data ->
                            val bmp = ImageIO.read(data.bytes.inputStream())
                            pixels = bmp.getRGB(0, 0, w, h, null, 0, w)
                        }
                    }
                }
                return pixels
            }

            fun maxChannelDelta(a: Int, b: Int): Int {
                val dr = abs(((a ushr 16) and 0xFF) - ((b ushr 16) and 0xFF))
                val dg = abs(((a ushr 8) and 0xFF) - ((b ushr 8) and 0xFF))
                val db = abs((a and 0xFF) - (b and 0xFF))
                return maxOf(dr, dg, db)
            }

            try {
                repeat(4) { render() }
                val resting = render()

                // Hover near left side (x=24, y=28)
                SwingUtilities.invokeAndWait {
                    scene.sendPointerEvent(PointerEventType.Move, Offset(24f, 28f))
                }
                repeat(24) { render() }
                val hovered = render()
                val hoveredNext = render()

                val nearDelta = maxChannelDelta(resting[28 * w + 24], hovered[28 * w + 24])
                val farDelta = maxChannelDelta(resting[28 * w + 210], hovered[28 * w + 210])

                assertTrue("Expected visible light near cursor (dark=$dark, nearDelta=$nearDelta)", nearDelta >= 6)
                assertTrue(
                    "Far end of box must NOT turn gray (dark=$dark, nearDelta=$nearDelta, farDelta=$farDelta)",
                    farDelta <= 1,
                )
                assertArrayEquals("Settled reveal must stop redrawing (dark=$dark)", hovered, hoveredNext)

                SwingUtilities.invokeAndWait {
                    scene.sendPointerEvent(PointerEventType.Exit, Offset(238f, 54f))
                }
                repeat(28) { render() }
                val exited = render()
                assertArrayEquals("Reveal must settle back pixel-identically after exit (dark=$dark)", resting, exited)
            } finally {
                SwingUtilities.invokeAndWait { scene.close() }
            }
        }
    }

    @Test
    fun `glass cards and atmosphere render cleanly in both themes`() {
        for (dark in listOf(true, false)) {
            val w = 320
            val h = 160
            lateinit var scene: ImageComposeScene
            SwingUtilities.invokeAndWait {
                scene = ImageComposeScene(w, h, Density(1f)) {
                    LiveRecDesktopTheme(dark) {
                        CompositionLocalProvider(LocalRecordingPulseAllowed provides true) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(AppleColors.WindowBackground)
                                    .desktopCanvasAtmosphere()
                                    .padding(16.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(width = 132.dp, height = 110.dp)
                                        .appleCardSurface(elevated = true),
                                )
                                Box(
                                    modifier = Modifier
                                        .padding(start = 152.dp)
                                        .size(width = 132.dp, height = 110.dp)
                                        .luminous3dCard(allowMotion = true),
                                )
                            }
                        }
                    }
                }
            }
            var t = 1_000_000_000L
            fun render(): IntArray {
                t += 16_000_000L
                lateinit var pixels: IntArray
                SwingUtilities.invokeAndWait {
                    scene.render(t).use { image ->
                        image.encodeToData()!!.use { data ->
                            val bmp = ImageIO.read(data.bytes.inputStream())
                            pixels = bmp.getRGB(0, 0, w, h, null, 0, w)
                        }
                    }
                }
                return pixels
            }
            try {
                repeat(3) { render() }
                val resting = render()
                SwingUtilities.invokeAndWait {
                    scene.sendPointerEvent(PointerEventType.Move, Offset(40f, 36f))
                }
                repeat(20) { render() }
                val hoveredAppleCard = render()
                assertFalse("appleCardSurface should show localized edge/surface light on hover (dark=$dark)", resting.contentEquals(hoveredAppleCard))
            } finally {
                SwingUtilities.invokeAndWait { scene.close() }
            }
        }
    }
}
