package com.liverec.desktop.ui

import com.liverec.desktop.core.Author
import org.junit.Assert.*
import org.junit.Test

class NavigationAndAboutTest {

    @Test
    fun `作者信息与手机版严格对齐`() {
        assertEquals("刘西瓜皮皮", Author.NAME)
        assertEquals("https://space.bilibili.com/1366321010", Author.BILIBILI_HOME)
        assertFalse("主页链接不应带跟踪参数", Author.BILIBILI_HOME.contains("?"))
    }

    @Test
    fun `导航菜单移除大盘并包含关于`() {
        val titles = NavItem.entries.map { it.title }
        assertEquals(
            listOf("主播监控", "录播媒体库", "剪辑专区", "导出作品", "转码队列", "监控室", "系统设置", "关于"),
            titles,
        )
        assertFalse("菜单不应再包含录制大盘", titles.contains("录制大盘"))
        assertTrue("菜单应包含主播监控", titles.contains("主播监控"))
        assertTrue("菜单应包含录播媒体库", titles.contains("录播媒体库"))
        assertTrue("菜单应包含剪辑专区", titles.contains("剪辑专区"))
        assertTrue("菜单应包含转码队列", titles.contains("转码队列"))
        assertTrue("菜单应包含系统设置", titles.contains("系统设置"))
        assertTrue("菜单应包含关于", titles.contains("关于"))
        assertEquals(NavItem.ABOUT, NavItem.valueOf("ABOUT"))
    }

    @Test
    fun `作者头像资源存在且可被类加载器读取`() {
        val stream = Author::class.java.classLoader.getResourceAsStream("author_avatar.jpg")
        assertNotNull("author_avatar.jpg 必须存在于 resources 中", stream)
        stream?.use {
            val bytes = it.readBytes()
            assertTrue("头像字节数必须大于 1KB", bytes.size > 1024)
        }
    }

    @Test
    fun `多屏幕右下角弹窗坐标计算准确`() {
        // 主屏：1920x1080，底部任务栏 40px
        val primaryBounds = java.awt.Rectangle(0, 0, 1920, 1080)
        val primaryInsets = java.awt.Insets(0, 0, 40, 0)
        val toast1 = com.liverec.desktop.ui.alert.LiveAlertPopupManager.calculateToastBounds(
            screenBounds = primaryBounds,
            insets = primaryInsets,
            toastWidth = 360,
            toastHeight = 138,
            margin = 16,
        )
        // x = 1920 - 360 - 16 = 1544
        // y = 1080 - 40 - 138 - 16 = 886
        assertEquals(1544, toast1.x)
        assertEquals(886, toast1.y)
        assertEquals(360, toast1.width)
        assertEquals(138, toast1.height)

        // 副屏：右侧扩展屏 [1920, 0, 2560, 1440]，底部任务栏 48px
        val secondaryBounds = java.awt.Rectangle(1920, 0, 2560, 1440)
        val secondaryInsets = java.awt.Insets(0, 0, 48, 0)
        val toast2 = com.liverec.desktop.ui.alert.LiveAlertPopupManager.calculateToastBounds(
            screenBounds = secondaryBounds,
            insets = secondaryInsets,
            toastWidth = 360,
            toastHeight = 138,
            margin = 16,
        )
        // x = 1920 + 2560 - 360 - 16 = 4104
        // y = 0 + 1440 - 48 - 138 - 16 = 1238
        assertEquals(4104, toast2.x)
        assertEquals(1238, toast2.y)
        assertEquals(360, toast2.width)
        assertEquals(138, toast2.height)
    }

    @Test
    fun `主题配置序列化与反序列化正常`() {
        val configDark = com.liverec.desktop.data.MonitorConfig(themeMode = "dark")
        val jsonDark = com.liverec.desktop.data.ConfigCodec.encodeConfig(configDark)
        assertEquals("dark", com.liverec.desktop.data.ConfigCodec.decodeConfig(jsonDark).themeMode)

        val configLight = com.liverec.desktop.data.MonitorConfig(themeMode = "light")
        val jsonLight = com.liverec.desktop.data.ConfigCodec.encodeConfig(configLight)
        assertEquals("light", com.liverec.desktop.data.ConfigCodec.decodeConfig(jsonLight).themeMode)
    }

    @Test
    fun `西瓜录制官方图标Painter正常创建`() {
        val painter = com.liverec.desktop.ui.components.WatermelonIcon.asPainter()
        assertNotNull(painter)
        assertTrue(painter.intrinsicSize.width > 0f)
        assertTrue(painter.intrinsicSize.height > 0f)
    }
}
