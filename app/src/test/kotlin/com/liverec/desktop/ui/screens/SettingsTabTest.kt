package com.liverec.desktop.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTabTest {

    @Test
    fun `settings has exactly 4 organized tabs with distinct titles and icons`() {
        val tabs = SettingsTab.entries
        assertEquals(4, tabs.size)
        val titles = tabs.map { it.title }.toSet()
        assertEquals("Each tab must have a unique title", 4, titles.size)
        tabs.forEach {
            assertNotNull(it.icon)
            assertTrue(it.title.isNotBlank())
        }
    }
}
