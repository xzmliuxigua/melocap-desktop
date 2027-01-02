package com.liverec.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.liverec.desktop.ui.components.DockContainerState
import com.liverec.desktop.ui.components.DockPreset
import com.liverec.desktop.ui.components.DockScope
import com.liverec.desktop.ui.components.LocalRecordingPulseAllowed
import com.liverec.desktop.ui.components.computeDockCrossAttenuation
import com.liverec.desktop.ui.components.computeDockInfluence
import com.liverec.desktop.ui.components.desktopFluidScale
import com.liverec.desktop.ui.components.dockPointerTrack
import com.liverec.desktop.ui.components.resolveDockScale
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.imageio.ImageIO
import javax.swing.SwingUtilities

@OptIn(ExperimentalComposeUiApi::class)
class DockMotionTest {

    @Test
    fun `cosine dock influence peaks at center decays monotonically and guards invalid inputs`() {
        val radius = 100f
        val peak = computeDockInfluence(50f, 50f, radius)
        assertEquals(1f, peak, 1e-5f)

        val d25 = computeDockInfluence(75f, 50f, radius)
        val d50 = computeDockInfluence(100f, 50f, radius)
        val d75 = computeDockInfluence(125f, 50f, radius)
        val dEdge = computeDockInfluence(150f, 50f, radius)
        val dFar = computeDockInfluence(220f, 50f, radius)

        assertTrue("Expected monotonic decay: $peak > $d25 > $d50 > $d75 > $dEdge", peak > d25 && d25 > d50 && d50 > d75 && d75 > dEdge)
        assertEquals("Symmetry across center", d25, computeDockInfluence(25f, 50f, radius), 1e-5f)
        assertEquals("Boundary must reach zero", 0f, dEdge, 1e-5f)
        assertEquals("Outside radius must stay zero", 0f, dFar, 1e-5f)

        assertEquals(0f, computeDockInfluence(Float.NaN, 50f, radius), 0f)
        assertEquals(0f, computeDockInfluence(50f, Float.POSITIVE_INFINITY, radius), 0f)
        assertEquals(0f, computeDockInfluence(50f, 50f, 0f), 0f)
        assertEquals(0f, computeDockInfluence(50f, 50f, -20f), 0f)
    }

    @Test
    fun `cross axis attenuation isolates separate rows in multi-row filter bars`() {
        // Row 1 centered at y=20 (height=32, halfSpan=16), Row 2 centered at y=58
        assertEquals(1f, computeDockCrossAttenuation(20f, 20f, 32f, 4f), 1e-5f)
        assertEquals(1f, computeDockCrossAttenuation(36f, 20f, 32f, 4f), 1e-5f)
        val edge = computeDockCrossAttenuation(38f, 20f, 32f, 4f)
        assertTrue("Within slack band should attenuate softly: $edge", edge in 0.01f..0.99f)
        assertEquals("Second row pointer must not magnify first row", 0f, computeDockCrossAttenuation(58f, 20f, 32f, 4f), 1e-5f)
        assertEquals(0f, computeDockCrossAttenuation(Float.NaN, 20f, 32f, 4f), 0f)
    }

    @Test
    fun `resolveDockScale honors disabled and reduced motion flags`() {
        assertEquals(1f, resolveDockScale(1f, 1.24f, false, 0.94f, enabled = false, motionAllowed = true), 0f)
        assertEquals(1f, resolveDockScale(1f, 1.24f, false, 0.94f, enabled = true, motionAllowed = false), 0f)
        assertEquals(1.24f, resolveDockScale(1f, 1.24f, false, 0.94f, enabled = true, motionAllowed = true), 1e-5f)
        val pressed = resolveDockScale(1f, 1.24f, isPressed = true, pressedScale = 0.94f, enabled = true, motionAllowed = true)
        assertTrue("Pressed scale should compress relative to hovered peak ($pressed)", pressed < 1.24f && pressed > 1.0f)
    }

    @Test
    fun `dock container state propagates wave to adjacent neighbor and isolates distant items`() {
        val state = DockContainerState(DockPreset.SidebarCollapsed)
        val item0 = state.registerItem("a").apply { rootRect = Rect(10f, 10f, 60f, 46f) }
        val item1 = state.registerItem("b").apply { rootRect = Rect(10f, 50f, 60f, 86f) }
        val item4 = state.registerItem("e").apply { rootRect = Rect(10f, 170f, 60f, 206f) }

        state.pointerInRoot = Offset(35f, 28f)
        val inf0 = state.influenceFor(item0, radiusPx = 92f, crossSlackPx = 14f)
        val inf1 = state.influenceFor(item1, radiusPx = 92f, crossSlackPx = 14f)
        val inf4 = state.influenceFor(item4, radiusPx = 92f, crossSlackPx = 14f)

        assertEquals(1f, inf0, 1e-4f)
        assertTrue("Adjacent item should receive noticeable Dock wave ($inf1)", inf1 in 0.45f..0.85f)
        assertEquals("Distant item outside radius must remain undisturbed", 0f, inf4, 1e-5f)

        state.clearPointer()
        assertEquals(0f, state.influenceFor(item0, radiusPx = 92f, crossSlackPx = 14f), 0f)
    }

    @Test
    fun `horizontal dock toolbar magnifies hovered and neighbor buttons smoothly and respects reduced motion`() {
        for (allowMotion in listOf(true, false)) {
            val w = 220
            val h = 72
            var clicks = 0
            lateinit var scene: ImageComposeScene
            SwingUtilities.invokeAndWait {
                scene = ImageComposeScene(w, h, Density(1f)) {
                    LiveRecDesktopTheme(isDark = true) {
                        CompositionLocalProvider(LocalRecordingPulseAllowed provides allowMotion) {
                            DockScope(preset = DockPreset.FloatingBottomBar) { dock ->
                                Row(
                                    modifier = Modifier
                                        .padding(horizontal = 24.dp, vertical = 18.dp)
                                        .dockPointerTrack(dock),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    repeat(3) { idx ->
                                        val interaction = remember { MutableInteractionSource() }
                                        Box(
                                            modifier = Modifier
                                                .size(36.dp)
                                                .desktopFluidScale(
                                                    interaction,
                                                    hoverScale = 1.24f,
                                                    pressScale = 0.92f,
                                                    dockScaleCap = 1.24f,
                                                )
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(if (idx == 0) Color(0xFF22C55E) else Color(0xFF38BDF8))
                                                .clickable(interactionSource = interaction, indication = null) { clicks++ },
                                        )
                                    }
                                }
                            }
                        }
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
                            val bmp = ImageIO.read(data.bytes.inputStream())
                            pixels = bmp.getRGB(0, 0, w, h, null, 0, w)
                        }
                    }
                }
                return pixels
            }

            try {
                repeat(4) { renderFrame() }
                val resting = renderFrame()

                // Move cursor onto the first item (x=42, y=36)
                SwingUtilities.invokeAndWait {
                    scene.sendPointerEvent(PointerEventType.Move, Offset(42f, 36f))
                }
                val frame1 = renderFrame()
                val frameMid = renderFrame()
                repeat(32) { renderFrame() }
                val settled = renderFrame()
                val settledNext = renderFrame()

                if (allowMotion) {
                    assertFalse("Dock hover must visually magnify buttons", resting.contentEquals(settled))
                    assertFalse("Dock hover must animate smoothly across frames", frame1.contentEquals(settled))
                    assertArrayEquals("Dock spring must settle cleanly without idle redraws", settled, settledNext)
                } else {
                    assertArrayEquals("Reduced motion must disable Dock scaling", resting, settled)
                    assertArrayEquals("Reduced motion must not animate intermediate frames", frame1, frameMid)
                }

                // Verify click target still fires cleanly under Dock scaling
                SwingUtilities.invokeAndWait {
                    scene.sendPointerEvent(PointerEventType.Press, Offset(42f, 36f))
                    scene.sendPointerEvent(PointerEventType.Release, Offset(42f, 36f))
                }
                renderFrame()
                assertEquals("Dock pointer tracker must never swallow clicks", 1, clicks)

                // Move cursor out and verify return to resting state
                SwingUtilities.invokeAndWait {
                    scene.sendPointerEvent(PointerEventType.Exit, Offset(215f, 70f))
                }
                repeat(36) { renderFrame() }
                val afterExit = renderFrame()
                assertArrayEquals("After pointer exit, Dock must settle back to resting state", resting, afterExit)
            } finally {
                SwingUtilities.invokeAndWait { scene.close() }
            }
        }
    }

    @Test
    fun `collapsed sidebar renders macOS dock hover cleanly without crashes`() {
        val w = 84
        val h = 420
        var current by mutableStateOf(NavItem.MONITOR)
        lateinit var scene: ImageComposeScene
        SwingUtilities.invokeAndWait {
            scene = ImageComposeScene(w, h, Density(1f)) {
                LiveRecDesktopTheme(isDark = true) {
                    CompositionLocalProvider(LocalRecordingPulseAllowed provides true) {
                        MacSidebar(
                            selected = current,
                            onSelect = { current = it },
                            liveBadge = 2,
                            recordingBadge = 1,
                            convertingBadge = 0,
                            isMonitoring = true,
                            totalKbps = 4500,
                            diskFreeBytes = 100L,
                            diskTotalBytes = 200L,
                            diskRootPath = "D:/",
                            isLowDisk = false,
                            isDark = true,
                            expanded = false,
                        )
                    }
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
                        val bmp = ImageIO.read(data.bytes.inputStream())
                        pixels = bmp.getRGB(0, 0, w, h, null, 0, w)
                    }
                }
            }
            return pixels
        }
        try {
            repeat(5) { renderFrame() }
            val resting = renderFrame()
            SwingUtilities.invokeAndWait {
                scene.sendPointerEvent(PointerEventType.Move, Offset(35f, 120f))
            }
            repeat(24) { renderFrame() }
            val hovered = renderFrame()
            assertFalse("Collapsed sidebar Dock should visibly magnify on hover", resting.contentEquals(hovered))
            SwingUtilities.invokeAndWait {
                scene.sendPointerEvent(PointerEventType.Exit, Offset(82f, 410f))
            }
            repeat(30) { renderFrame() }
            val afterExit = renderFrame()
            assertArrayEquals("Collapsed sidebar should settle back cleanly after exit", resting, afterExit)
        } finally {
            SwingUtilities.invokeAndWait { scene.close() }
        }
    }
}
