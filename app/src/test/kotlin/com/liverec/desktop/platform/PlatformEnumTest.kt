package com.liverec.desktop.platform

import com.liverec.desktop.ui.theme.PlatformBrand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class PlatformEnumTest {

    @Test
    fun `PlatformId contains Xiaohongshu and Channels`() {
        val xhs = PlatformId.fromKey("xiaohongshu")
        assertNotNull("xiaohongshu must be resolved from key", xhs)
        assertEquals(PlatformId.XIAOHONGSHU, xhs)
        assertEquals("小红书", xhs?.displayName)

        val channels = PlatformId.fromKey("channels")
        assertNotNull("channels must be resolved from key", channels)
        assertEquals(PlatformId.CHANNELS, channels)
        assertEquals("视频号", channels?.displayName)
    }

    @Test
    fun `PlatformBrand has colors for all platforms`() {
        for (platform in PlatformId.entries) {
            val color = PlatformBrand.colorOf(platform)
            assertNotNull(color)
        }
    }
}
