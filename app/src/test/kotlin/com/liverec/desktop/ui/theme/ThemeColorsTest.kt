package com.liverec.desktop.ui.theme

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeColorsTest {

    @Test
    fun `dark theme surface hierarchy has ascending lightness`() {
        val dark = DarkAppColors
        assertTrue("Dark theme must be marked dark", dark.isDark)

        // Window background should be deeper than card background
        val windowRed = dark.windowBackground.red
        val cardRed = dark.cardBackground.red
        assertTrue(
            "Card surface ($cardRed) must be visibly lighter than window background ($windowRed)",
            cardRed > windowRed,
        )

        // Elevated surface should be lighter than card surface
        val elevatedRed = dark.surfaceElevated.red
        assertTrue(
            "Surface elevated ($elevatedRed) must be lighter than card ($cardRed)",
            elevatedRed > cardRed,
        )

        // Primary text must have strong contrast (> 0.8 red channel)
        assertTrue("Primary label must be high luminance", dark.labelPrimary.red > 0.85f)
    }

    @Test
    fun `light theme surface hierarchy is valid`() {
        val light = LightAppColors
        assertFalse("Light theme must not be dark", light.isDark)
        assertTrue("Light card should be bright white", light.cardBackground.red >= 0.98f)
    }
}
