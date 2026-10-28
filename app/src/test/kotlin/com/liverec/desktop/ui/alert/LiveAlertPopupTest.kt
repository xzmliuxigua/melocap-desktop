package com.liverec.desktop.ui.alert

import com.liverec.desktop.data.Streamer
import com.liverec.desktop.platform.PlatformId
import org.junit.Assert.*
import org.junit.Test
import java.awt.Rectangle
import java.awt.Insets

class LiveAlertPopupTest {

    @Test
    fun testBoundsCalculation() {
        val bounds = Rectangle(0, 0, 1920, 1080)
        val insets = Insets(0, 0, 48, 0)
        val toast = LiveAlertPopupManager.calculateToastBounds(bounds, insets, 360, 138, 16)
        assertEquals(1544, toast.x)
        assertEquals(878, toast.y)
        assertEquals(360, toast.width)
        assertEquals(138, toast.height)
    }

    @Test
    fun testDismissCleansUp() {
        val streamer = Streamer(
            id = "test-streamer",
            platform = PlatformId.BILIBILI,
            roomInput = "12345",
            roomId = "12345",
            displayName = "测试主播",
        )
        // Verify dismiss can be called safely even when no dialogs are active
        LiveAlertPopupManager.dismiss(streamer.id, "test-key")
        LiveAlertPopupManager.dismissAll()
    }
}
