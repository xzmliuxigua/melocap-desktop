package com.liverec.desktop.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTabTest {

    @Test
    fun `settings exposes recording gifts models storage platforms and general controls`() {
        val tabs = SettingsTab.entries
        assertEquals(setOf("RECORDING", "DANMAKU", "SUBTITLE", "AI", "STORAGE", "PLATFORMS", "GENERAL"), tabs.map { it.name }.toSet())
        val titles = tabs.map { it.title }.toSet()
        assertEquals("Each tab must have a unique title", tabs.size, titles.size)
        tabs.forEach {
            assertNotNull(it.icon)
            assertTrue(it.title.isNotBlank())
        }
    }
}
