package com.liverec.desktop.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.awt.GraphicsEnvironment

class AwtTrayTest {

    @Test
    fun `watermelon icon generates valid image with expected dimensions`() {
        val size = 64
        val img = AwtTray.watermelonIcon(size)
        assertNotNull(img)
        assertEquals(size, img.getWidth(null))
        assertEquals(size, img.getHeight(null))
    }

    @Test
    fun `awt tray lifecycle and update succeed when environment allows`() {
        if (GraphicsEnvironment.isHeadless()) return

        var activated = false
        val tray = AwtTray(
            iconImage = AwtTray.watermelonIcon(16),
            tooltip = "Test Tooltip",
            onActivate = { activated = true },
        )

        var clicked = false
        tray.update(
            tooltip = "Updated Tooltip",
            items = listOf(
                "测试项" to { clicked = true },
                null,
                "退出" to {},
            ),
        )

        tray.remove()
    }
}
