package com.liverec.desktop.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import java.awt.Dimension
import java.awt.Insets
import java.awt.Point
import java.awt.Rectangle
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

class AwtTrayVisualTest {

    @Test
    fun `tray popup locates cleanly above bottom taskbar and handles edge bounds`() {
        val popup = Dimension(204, 152)
        val screen = Rectangle(0, 0, 1920, 1080)
        val bottomTaskbar = Insets(0, 0, 48, 0)

        // 1. Typical bottom-right tray click: cleanly centered around anchor or clamped within right edge, above taskbar
        val centered = computeTrayPopupLocation(
            anchor = Point(1750, 1052),
            popupSize = popup,
            screenBounds = screen,
            screenInsets = bottomTaskbar,
        )
        assertEquals(1750 - 102, centered.x)
        assertTrue("Popup bottom (${centered.y + popup.height}) must clear taskbar top (1032)", centered.y + popup.height <= 1032)
        assertEquals(1032 - 4 - popup.height, centered.y)

        val clampedRight = computeTrayPopupLocation(
            anchor = Point(1820, 1052),
            popupSize = popup,
            screenBounds = screen,
            screenInsets = bottomTaskbar,
        )
        assertEquals(1920 - 4 - popup.width, clampedRight.x)

        // 2. Mid-screen click above anchor directly preserves 10px gap
        val mid = computeTrayPopupLocation(
            anchor = Point(1600, 900),
            popupSize = popup,
            screenBounds = screen,
            screenInsets = bottomTaskbar,
        )
        assertEquals(900 - popup.height - 10, mid.y)

        // 3. Top taskbar click falls back below pointer cleanly
        val topTaskbar = Insets(40, 0, 0, 0)
        val top = computeTrayPopupLocation(
            anchor = Point(1700, 52),
            popupSize = popup,
            screenBounds = screen,
            screenInsets = topTaskbar,
        )
        assertEquals(52 + 10, top.y)

        // 4. Right edge clamp & multi-monitor negative X bounds
        val negScreen = Rectangle(-1920, 0, 1920, 1080)
        val negEdge = computeTrayPopupLocation(
            anchor = Point(-10, 900),
            popupSize = popup,
            screenBounds = negScreen,
            screenInsets = bottomTaskbar,
        )
        assertTrue(negEdge.x + popup.width <= -4)
        assertTrue(negEdge.x >= -1920 + 4)
    }

    @Test
    fun `custom painted tray menu and multi-res watermelon icon render cleanly in both themes`() {
        val sampleItems = listOf(
            TrayMenuEntry.Action("显示主窗口") {},
            TrayMenuEntry.Action("暂停监控") {},
            TrayMenuEntry.Separator,
            TrayMenuEntry.Action("退出程序", danger = true) {},
        )
        val captureDir = System.getProperty("font.captures")?.takeIf { it.isNotBlank() }?.let { File(it).apply { mkdirs() } }

        for (dark in listOf(false, true)) {
            val panel = TrayMenuSurfacePanel(supportsTranslucency = true)
            panel.updateState(
                statusText = if (dark) "正在录制 · 2 路" else "自动调度中 · 待机",
                statusColor = if (dark) Color(0xFF, 0x45, 0x3A) else Color(0x24, 0x8A, 0x3D),
                isDark = dark,
                items = sampleItems,
            )
            val pref = panel.preferredSize
            assertTrue("Minimum comfortable tray width expected", pref.width >= 188)
            assertTrue("Reasonable compact tray height expected", pref.height in 120..190)

            panel.setSize(pref.width, pref.height)
            val panelImg = BufferedImage(pref.width, pref.height, BufferedImage.TYPE_INT_ARGB)
            val pg = panelImg.createGraphics()
            panel.paint(pg)
            pg.dispose()

            val img = BufferedImage(pref.width, pref.height, BufferedImage.TYPE_INT_ARGB)
            val g = img.createGraphics()
            // Paint onto contrasting desktop backdrop sample in capture so shadow/border are visible
            g.color = if (dark) Color(0x12, 0x12, 0x15) else Color(0xEC, 0xEC, 0xF1)
            g.fillRect(0, 0, pref.width, pref.height)
            g.drawImage(panelImg, 0, 0, null)
            g.dispose()

            // Verify card center matches expected theme surface color
            val centerRgb = Color(img.getRGB(pref.width / 2, pref.height / 2))
            if (dark) {
                assertTrue("Dark tray card must stay dark (${centerRgb})", centerRgb.red < 55 && centerRgb.green < 55)
            } else {
                assertTrue("Light tray card must stay crisp white (${centerRgb})", centerRgb.red > 240 && centerRgb.green > 240)
            }

            if (captureDir != null) {
                val name = if (dark) "tray-menu-dark.png" else "tray-menu-light.png"
                ImageIO.write(img, "png", File(captureDir, name))
            }
        }

        val icon64 = AwtTray.watermelonIcon(64) as BufferedImage
        val icon24 = AwtTray.watermelonIcon(24) as BufferedImage
        assertEquals(64, icon64.width)
        assertEquals(24, icon24.width)
        // Center of the icon should show the bright red watermelon flesh (#FF453A) or rind/seed pixels rather than solid dark background
        var hasRedFlesh = false
        for (x in 16 until 48) {
            for (y in 16 until 48) {
                val c = Color(icon64.getRGB(x, y))
                if (c.red > 200 && c.green < 100 && c.blue < 90) {
                    hasRedFlesh = true
                    break
                }
            }
        }
        assertTrue("Tray icon must render vibrant red watermelon flesh", hasRedFlesh)

        if (captureDir != null) {
            ImageIO.write(icon64, "png", File(captureDir, "tray-icon-64.png"))
        }
    }
}
