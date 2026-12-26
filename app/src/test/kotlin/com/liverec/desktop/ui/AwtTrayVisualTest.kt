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
        val popup = Dimension(280, 320)
        val screen = Rectangle(0, 0, 1920, 1080)
        val bottomTaskbar = Insets(0, 0, 48, 0)

        // 1. Typical bottom-right tray click: cleanly centered around anchor or clamped within right edge, above taskbar
        val centered = computeTrayPopupLocation(
            anchor = Point(1750, 1052),
            popupSize = popup,
            screenBounds = screen,
            screenInsets = bottomTaskbar,
        )
        assertEquals(1750 - 140, centered.x)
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
    fun `keyboard navigation skips separators section headers and disabled items`() {
        var invoked = ""
        val panel = TrayMenuSurfacePanel(supportsTranslucency = true) { it() }
        panel.updateState(
            header = TrayHeaderInfo("西瓜录制", "监控 3 位主播 · 待机", "监控中", Color(0x24, 0x8A, 0x3D)),
            isDark = true,
            items = listOf(
                TrayMenuEntry.SectionHeader("快捷控制"),
                TrayMenuEntry.Action("显示主窗口", icon = TrayMenuIcon.WINDOW) { invoked = "show" },
                TrayMenuEntry.Action("立即检测全部主播", icon = TrayMenuIcon.REFRESH, enabled = false) { invoked = "disabled" },
                TrayMenuEntry.Separator,
                TrayMenuEntry.Action("退出程序", icon = TrayMenuIcon.POWER, danger = true) { invoked = "exit" },
            ),
        )
        panel.moveSelection(1)
        assertEquals(1, panel.activeActionIndexForTest())
        panel.moveSelection(1)
        assertEquals(4, panel.activeActionIndexForTest())
        assertTrue(panel.invokeSelected())
        assertEquals("exit", invoked)
    }

    @Test
    fun `dynamic menu update preserves selected item by label and ignores non-left mouse releases`() {
        var invoked = ""
        val panel = TrayMenuSurfacePanel(supportsTranslucency = true) { it() }
        val baseItems = listOf(
            TrayMenuEntry.Action("显示主窗口", icon = TrayMenuIcon.WINDOW) { invoked = "show" },
            TrayMenuEntry.Action("暂停监控", icon = TrayMenuIcon.PAUSE) { invoked = "pause" },
            TrayMenuEntry.Action("退出程序", icon = TrayMenuIcon.POWER, danger = true) { invoked = "exit" },
        )
        panel.updateState(
            header = TrayHeaderInfo("西瓜录制", "自动调度中 · 待机", "监控中", Color(0x24, 0x8A, 0x3D)),
            isDark = true,
            items = baseItems,
        )
        // Highlight "暂停监控" (index 1)
        panel.moveSelection(1)
        panel.moveSelection(1)
        assertEquals(1, panel.activeActionIndexForTest())

        // Insert a live recording section at top -> selection must track "暂停监控" (now index 4) instead of sliding
        val updatedItems = listOf(
            TrayMenuEntry.SectionHeader("正在录制 (1)"),
            TrayMenuEntry.Action("测试主播", icon = TrayMenuIcon.RECORDING_DOT) {},
            TrayMenuEntry.Separator,
        ) + baseItems
        panel.updateState(
            header = TrayHeaderInfo("西瓜录制", "正在录制 · 1 路", "录制 1 路", Color(0xFF, 0x45, 0x3A)),
            isDark = true,
            items = updatedItems,
        )
        assertEquals(4, panel.activeActionIndexForTest())

        // Right-click release or drag-in left-release without matching press must NOT trigger action
        val size = panel.preferredSize
        panel.setSize(size.width, size.height)
        val exitPoint = Point(size.width / 2, size.height - 25)
        val rightRelease = java.awt.event.MouseEvent(
            panel,
            java.awt.event.MouseEvent.MOUSE_RELEASED,
            System.currentTimeMillis(),
            0,
            exitPoint.x,
            exitPoint.y,
            1,
            false,
            java.awt.event.MouseEvent.BUTTON3,
        )
        panel.mouseListeners.forEach { it.mouseReleased(rightRelease) }
        assertEquals("", invoked)

        val strayLeftRelease = java.awt.event.MouseEvent(
            panel,
            java.awt.event.MouseEvent.MOUSE_RELEASED,
            System.currentTimeMillis(),
            0,
            exitPoint.x,
            exitPoint.y,
            1,
            false,
            java.awt.event.MouseEvent.BUTTON1,
        )
        panel.mouseListeners.forEach { it.mouseReleased(strayLeftRelease) }
        assertEquals("", invoked)
    }

    @Test
    fun `tray menu font resolves glyph-complete font for Korean Japanese Russian and CJK`() {
        val samples = listOf(
            "西瓜录制 隐藏到托盘 多画面监控室",
            "西瓜錄製 隱藏到系統匣 多畫面監控室",
            "MeloCap 트레이로 숨기기 멀티뷰 스튜디오 녹화 중",
            "MeloCap トレイに隠す マルチビュー 録画中",
            "MeloCap Свернуть в трей Мультиэкран Идёт запись",
            "MeloCap In Infoleiste ausblenden Réduire dans la barre",
        )
        for (sample in samples) {
            val font = AwtTray.resolveMenuFont(12.5f, java.awt.Font.PLAIN, sample)
            assertEquals(
                "Font ${font.family} must display all glyphs in: $sample",
                -1,
                font.canDisplayUpTo(sample),
            )
        }
    }

    @Test
    fun `custom painted tray menu and multi-res watermelon icon with status badge render cleanly in both themes`() {
        val captureDir = System.getProperty("font.captures")?.takeIf { it.isNotBlank() }?.let { File(it).apply { mkdirs() } }

        val richRecordingItems = listOf(
            TrayMenuEntry.SectionHeader("正在录制 (2)"),
            TrayMenuEntry.Action("某位超长名字测试主播的深夜杂谈直播间", icon = TrayMenuIcon.RECORDING_DOT, badgeText = "查看", badgeTone = TrayBadgeTone.RECORDING) {},
            TrayMenuEntry.Action("飞天狙想要努力变胖", icon = TrayMenuIcon.RECORDING_DOT, badgeText = "查看", badgeTone = TrayBadgeTone.RECORDING) {},
            TrayMenuEntry.Separator,
            TrayMenuEntry.Action("隐藏到托盘", icon = TrayMenuIcon.WINDOW) {},
            TrayMenuEntry.Action("多画面监控室", icon = TrayMenuIcon.MULTIVIEW, badgeText = "独立窗", badgeTone = TrayBadgeTone.ACCENT) {},
            TrayMenuEntry.Action("暂停监控", icon = TrayMenuIcon.PAUSE, badgeText = "运行中", badgeTone = TrayBadgeTone.LIVE) {},
            TrayMenuEntry.Action("立即检测全部主播", icon = TrayMenuIcon.REFRESH, badgeText = "8") {},
            TrayMenuEntry.Separator,
            TrayMenuEntry.Action("保存即时回放", icon = TrayMenuIcon.REPLAY, badgeText = "Alt+F10", badgeTone = TrayBadgeTone.ACCENT) {},
            TrayMenuEntry.Separator,
            TrayMenuEntry.Action("打开录制目录", icon = TrayMenuIcon.FOLDER) {},
            TrayMenuEntry.Action("打开设置", icon = TrayMenuIcon.SETTINGS) {},
            TrayMenuEntry.Separator,
            TrayMenuEntry.Action("退出程序", icon = TrayMenuIcon.POWER, badgeText = "含 2 路录制", badgeTone = TrayBadgeTone.WARNING, danger = true) {},
        )

        val standbyItems = listOf(
            TrayMenuEntry.Action("显示主窗口", icon = TrayMenuIcon.WINDOW) {},
            TrayMenuEntry.Action("多画面监控室", icon = TrayMenuIcon.MULTIVIEW) {},
            TrayMenuEntry.Action("暂停监控", icon = TrayMenuIcon.PAUSE, badgeText = "运行中", badgeTone = TrayBadgeTone.LIVE) {},
            TrayMenuEntry.Action("立即检测全部主播", icon = TrayMenuIcon.REFRESH, badgeText = "6") {},
            TrayMenuEntry.Separator,
            TrayMenuEntry.Action("打开录制目录", icon = TrayMenuIcon.FOLDER) {},
            TrayMenuEntry.Action("打开设置", icon = TrayMenuIcon.SETTINGS) {},
            TrayMenuEntry.Separator,
            TrayMenuEntry.Action("退出程序", icon = TrayMenuIcon.POWER, danger = true) {},
        )

        for (dark in listOf(false, true)) {
            val panel = TrayMenuSurfacePanel(supportsTranslucency = true)
            panel.updateState(
                header = TrayHeaderInfo(
                    appName = "西瓜录制",
                    subtitle = if (dark) "录制 2 路 · 回放 1 路" else "监控 6 位主播 · 2 位在线",
                    statusBadge = if (dark) "录制 2 路" else "监控中",
                    statusColor = if (dark) Color(0xFF, 0x45, 0x3A) else Color(0x24, 0x8A, 0x3D),
                ),
                isDark = dark,
                items = if (dark) richRecordingItems else standbyItems,
            )
            // Simulate keyboard hover on one row so capture also verifies hover highlight aesthetics
            panel.moveSelection(1)

            val pref = panel.preferredSize
            assertTrue("Minimum comfortable tray width expected, got ${pref.width}", pref.width in 270..365)
            assertTrue("Reasonable tray height expected, got ${pref.height}", pref.height in 260..600)

            panel.setSize(pref.width, pref.height)
            val panelImg = BufferedImage(pref.width, pref.height, BufferedImage.TYPE_INT_ARGB)
            val pg = panelImg.createGraphics()
            panel.paint(pg)
            pg.dispose()

            val img = BufferedImage(pref.width, pref.height, BufferedImage.TYPE_INT_ARGB)
            val g = img.createGraphics()
            g.color = if (dark) Color(0x12, 0x12, 0x15) else Color(0xEC, 0xEC, 0xF1)
            g.fillRect(0, 0, pref.width, pref.height)
            g.drawImage(panelImg, 0, 0, null)
            g.dispose()

            // Verify card body matches expected theme surface color
            val sampleRgb = Color(img.getRGB(pref.width / 2, pref.height - 40))
            if (dark) {
                assertTrue("Dark tray card must stay dark ($sampleRgb)", sampleRgb.red < 55 && sampleRgb.green < 55)
            } else {
                assertTrue("Light tray card must stay crisp white ($sampleRgb)", sampleRgb.red > 238 && sampleRgb.green > 238)
            }

            if (captureDir != null) {
                val name = if (dark) "tray-menu-dark.png" else "tray-menu-light.png"
                ImageIO.write(img, "png", File(captureDir, name))
            }
        }

        val icon64 = AwtTray.watermelonIcon(64) as BufferedImage
        val iconRec64 = AwtTray.watermelonIcon(64, TrayIconBadge.RECORDING) as BufferedImage
        val icon24 = AwtTray.watermelonIcon(24) as BufferedImage
        assertEquals(64, icon64.width)
        assertEquals(24, icon24.width)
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

        // Verify bottom-right recording dot badge renders distinct red pixels
        val badgePixel = Color(iconRec64.getRGB(50, 50))
        assertTrue("Recording tray icon badge must render vivid red dot at bottom-right ($badgePixel)", badgePixel.red > 210 && badgePixel.green < 90)

        if (captureDir != null) {
            ImageIO.write(icon64, "png", File(captureDir, "tray-icon-64.png"))
            ImageIO.write(iconRec64, "png", File(captureDir, "tray-icon-rec-64.png"))
        }
    }
}
