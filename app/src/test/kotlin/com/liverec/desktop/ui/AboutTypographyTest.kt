package com.liverec.desktop.ui

import androidx.compose.material3.Surface
import com.liverec.desktop.core.AppVersion
import com.liverec.desktop.ui.screens.AboutScreen
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class AboutTypographyTest {
    @Test
    fun mixedPropertyValuesUseTheUiTypefaceAndKeepTabularDigits() = forEachAppearance { scene, dark, scale ->
        val labelStyle = scene.layout("架构与规范").layoutInput.style
        val architectureStyle = scene.layout("GOP 关键帧对齐 · 时间戳归零 · 双端协议契约一致").layoutInput.style
        val versionStyle = scene.layout(AppVersion.NAME).layoutInput.style
        scene.capture(typographyCaptureName("about", dark, scale))

        assertNotNull("The UI label must resolve a font family", labelStyle.fontFamily)
        assertEquals("Mixed Chinese/Latin descriptions must not switch to a code font", labelStyle.fontFamily, architectureStyle.fontFamily)
        assertEquals("Version numbers must keep the surrounding UI typeface", labelStyle.fontFamily, versionStyle.fontFamily)
        assertEquals("tnum", versionStyle.fontFeatureSettings)
    }

    @Test
    fun runtimeDescriptionUsesTheSameUiTypefaceAsItsLabel() = forEachAppearance { scene, _, _ ->
        val labelStyle = scene.layout("运行时环境").layoutInput.style
        val runtimeStyle = scene.layout("Java ${System.getProperty("java.version")} · Skia GPU 加速").layoutInput.style

        assertNotNull("The UI label must resolve a font family", labelStyle.fontFamily)
        assertEquals("The runtime sentence must not mix a Latin code font with CJK fallback", labelStyle.fontFamily, runtimeStyle.fontFamily)
    }

    private fun forEachAppearance(check: (TypographyScene, Boolean, Float) -> Unit) =
        forEachTypographyAppearance(1000, 1300, content = { dark ->
            LiveRecDesktopTheme(dark) {
                Surface(color = AppleColors.WindowBackground) { AboutScreen(onOpenUsage = {}) }
            }
        }, check = check)
}
