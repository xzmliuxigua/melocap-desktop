package com.liverec.desktop.ui

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import com.liverec.desktop.ui.theme.AppleColors
import org.junit.Assert.*
import org.junit.Test
import javax.imageio.ImageIO
import javax.swing.SwingUtilities

@OptIn(ExperimentalComposeUiApi::class)
class SidebarHoverTest {
    @Test fun `hover and exit settle immediately without fading frames in either theme`() {
        for (dark in listOf(false, true)) {
            lateinit var scene: ImageComposeScene
            SwingUtilities.invokeAndWait {
                scene = ImageComposeScene(180, 48, Density(1f)) {
                    LiveRecDesktopTheme(dark) {
                        MacSidebarItem(NavItem.LIBRARY, false, null, AppleColors.SystemGreen, {})
                    }
                }
            }
            fun frame(): IntArray {
                lateinit var pixels: IntArray
                SwingUtilities.invokeAndWait {
                    scene.render(System.nanoTime()).use { image ->
                        image.encodeToData()!!.use { data ->
                            val bitmap = ImageIO.read(data.bytes.inputStream())
                            pixels = bitmap.getRGB(0, 0, 180, 48, null, 0, 180)
                        }
                    }
                }
                return pixels
            }
            fun move(x: Float, y: Float) {
                SwingUtilities.invokeAndWait { scene.sendPointerEvent(PointerEventType.Move, Offset(x, y)) }
                frame() // Dispatch/recompose the new hover state before comparing paint frames.
                Thread.sleep(10)
            }
            try {
                frame(); Thread.sleep(180); val resting = frame()
                move(60f, 20f)
                val entered = frame()
                Thread.sleep(180)
                val settled = frame()
                assertFalse("Hover should visibly distinguish the item", resting.contentEquals(settled))
                assertArrayEquals("Hover must not keep repainting intermediate colors (dark=$dark)", settled, entered)
                move(250f, 70f)
                val exited = frame()
                Thread.sleep(180)
                assertArrayEquals("Exit must not fade (dark=$dark)", frame(), exited)
            } finally { SwingUtilities.invokeAndWait { scene.close() } }
        }
    }
}
