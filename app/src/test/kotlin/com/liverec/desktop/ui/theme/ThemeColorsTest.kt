package com.liverec.desktop.ui.theme

import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties.Focused
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.components.DesktopFilterPill
import com.liverec.desktop.ui.components.DesktopSegmentedControl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import javax.swing.SwingUtilities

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

    @Test
    fun `both themes keep distinct ordered window sidebar card elevated and hover surfaces`() {
        val darkLevels = listOf(
            DarkAppColors.windowBackground,
            DarkAppColors.sidebarBackground,
            DarkAppColors.cardBackground,
            DarkAppColors.surfaceElevated,
            DarkAppColors.surfaceHover,
        ).map(::relativeLuminance)
        assertEquals(darkLevels.sorted(), darkLevels)
        assertEquals(darkLevels.size, darkLevels.distinct().size)

        val lightLevels = listOf(
            LightAppColors.surfaceHover,
            LightAppColors.surfaceElevated,
            LightAppColors.sidebarBackground,
            LightAppColors.windowBackground,
            LightAppColors.cardBackground,
        ).map(::relativeLuminance)
        assertEquals(lightLevels.sorted(), lightLevels)
        assertEquals(lightLevels.size, lightLevels.distinct().size)
    }

    @Test
    fun `selected and focused accents remain visible in both themes`() {
        for (dark in listOf(false, true)) {
            lateinit var checks: List<ContrastCheck>
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1, 1), 1f) {
                    LiveRecDesktopTheme(dark) {
                        // Match MacSidebarItem: row fill over sidebar over window, then ink/border.
                        val sidebarToken = AppleColors.SidebarBackground
                        val sidebar = sidebarToken.compositeOver(AppleColors.WindowBackground)
                        val resting = sidebarToken.compositeOver(sidebar)
                        val hovered = AppleColors.SurfaceHover.compositeOver(sidebar)
                        val selected = AppleColors.AccentSoft.compositeOver(sidebar)
                        val selectedInk = AppleColors.Accent.compositeOver(selected)
                        val focus = StatusColors.SurfaceBorderFocused
                        SideEffect {
                            checks = buildList {
                                add(ContrastCheck("selected label / fill", contrastRatio(selectedInk, selected), 4.5))
                                for ((state, row) in listOf("resting" to resting, "hovered" to hovered, "selected" to selected)) {
                                    val stroke = focus.compositeOver(row)
                                    add(ContrastCheck("$state focus / fill", contrastRatio(stroke, row), 3.0))
                                    add(ContrastCheck("$state focus / sidebar", contrastRatio(stroke, sidebar), 3.0))
                                }
                            }
                        }
                    }
                }.use { it.render() }
            }
            val theme = if (dark) "dark" else "light"
            val measurements = checks.joinToString { (pair, ratio, minimum) ->
                "$pair ${String.format(Locale.ROOT, "%.2f", ratio)}:1 (min $minimum:1)"
            }
            val evidence = "$theme sidebar: $measurements"
            println(evidence)
            assertTrue(evidence, checks.all { it.ratio >= it.minimum })
        }
    }

    private data class ContrastCheck(val pair: String, val ratio: Double, val minimum: Double)

    @Test
    fun `shared desktop typography keeps the UI font and tabular dynamic values`() {
        assertEquals(DesktopFontFamily, DesktopTypography.bodyMedium.fontFamily)
        assertEquals(DesktopFontFamily, DesktopTypography.labelMedium.fontFamily)
        assertEquals(DesktopFontFamily, TabularNumberStyle.fontFamily)
        assertEquals("tnum", TabularNumberStyle.fontFeatureSettings)
    }

    @Test
    fun `windows dwm caption colorref uses little endian bgr byte order`() {
        assertEquals(
            0x001B1413,
            com.liverec.desktop.ui.WindowsWindowTheme.toColorRef(DarkAppColors.sidebarBackground),
        )
        assertEquals(
            0x00F4EEEA,
            com.liverec.desktop.ui.WindowsWindowTheme.toColorRef(LightAppColors.sidebarBackground),
        )
    }

    @Test
    fun `sidebar items expose selected accessibility state`() {
        var selectedStates = emptyList<Boolean?>()
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(220, 120), 1f) {
                LiveRecDesktopTheme(true) {
                    androidx.compose.foundation.layout.Column {
                        com.liverec.desktop.ui.MacSidebarItem(
                            item = com.liverec.desktop.ui.NavItem.MONITOR,
                            selected = true,
                            badge = null,
                            badgeColor = AppleColors.SystemGreen,
                            onClick = {},
                        )
                        com.liverec.desktop.ui.MacSidebarItem(
                            item = com.liverec.desktop.ui.NavItem.ABOUT,
                            selected = false,
                            badge = null,
                            badgeColor = AppleColors.SystemGreen,
                            onClick = {},
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                selectedStates = scene.semanticsNodes()
                    .mapNotNull { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Selected) }
            }
        }
        assertEquals(listOf(true, false), selectedStates)
    }

    @Test
    fun `filter pills and segmented controls expose their selected choices`() {
        var selectedStates = emptyList<Boolean?>()
        var keyboardMovesFocus = false
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(360, 180), 1f) {
                LiveRecDesktopTheme(true) {
                    Column {
                        DesktopFilterPill(selected = true, onClick = {}, label = "全部")
                        DesktopFilterPill(selected = false, onClick = {}, label = "录制中")
                        DesktopSegmentedControl(
                            options = listOf("网格", "列表"),
                            selected = "网格",
                            labelFor = { it },
                            onSelect = {},
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                selectedStates = scene.semanticsNodes()
                    .mapNotNull { it.config.getOrNull(SemanticsProperties.Selected) }
                scene.press(Key.Tab)
                keyboardMovesFocus = scene.semanticsNodes().any { it.config.getOrNull(Focused) == true }
            }
        }
        assertEquals(listOf(true, false, true, false), selectedStates)
        assertTrue("Keyboard users must be able to focus toolbar choices", keyboardMovesFocus)
    }

    @Test
    fun `semantic warning success and danger text tokens meet WCAG AA contrast on cards in both themes`() {
        for (dark in listOf(false, true)) {
            val ratios = mutableMapOf<String, Double>()
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1, 1), 1f) {
                    LiveRecDesktopTheme(dark) {
                        val card = AppleColors.CardBackground
                        val warning = AppleColors.WarningText
                        val success = AppleColors.SuccessText
                        val danger = AppleColors.DangerText
                        SideEffect {
                            ratios["warning"] = contrastRatio(warning, card)
                            ratios["success"] = contrastRatio(success, card)
                            ratios["danger"] = contrastRatio(danger, card)
                        }
                    }
                }.use { it.render() }
            }
            for ((token, ratio) in ratios) {
                assertTrue(
                    "dark=$dark $token contrast must reach 4.5:1 (actual ${String.format(Locale.ROOT, "%.2f", ratio)}:1)",
                    ratio >= 4.5,
                )
            }
        }
    }

    private fun relativeLuminance(color: Color): Double {
        fun linear(channel: Float): Double {
            val value = channel.toDouble()
            return if (value <= 0.04045) value / 12.92 else Math.pow((value + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * linear(color.red) + 0.7152 * linear(color.green) + 0.0722 * linear(color.blue)
    }

    private fun contrastRatio(first: Color, second: Color): Double {
        val high = maxOf(relativeLuminance(first), relativeLuminance(second))
        val low = minOf(relativeLuminance(first), relativeLuminance(second))
        return (high + 0.05) / (low + 0.05)
    }
}
