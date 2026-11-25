package com.liverec.desktop.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Assert.assertFalse
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.forEachTypographyAppearance
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import com.liverec.desktop.ui.components.FeedbackMessage
import com.liverec.desktop.ui.components.DesktopFeedbackTone
import kotlinx.coroutines.flow.MutableStateFlow
import javax.swing.SwingUtilities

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

    @Test fun `compact category picker opens from keyboard and retains every category`() {
        val visited = mutableListOf<SettingsTab>()
        forEachTypographyAppearance(719, 400, { dark ->
            LiveRecDesktopTheme(dark) {
                var current by remember { mutableStateOf(SettingsTab.RECORDING) }
                SettingsCategoryPicker(current, onSelect = { current = it; visited += it })
            }
        }) { scene, _, _ ->
            scene.press(Key.Tab)
            scene.press(Key.Enter)
            SettingsTab.entries.forEach { scene.layout(it.title) }
            scene.click(SettingsTab.GENERAL.title)
            scene.layout("分类：${SettingsTab.GENERAL.title}")
            scene.click("分类：${SettingsTab.GENERAL.title}")
            scene.click(SettingsTab.AI.title)
            scene.layout("分类：${SettingsTab.AI.title}")
        }
        assertEquals(List(4) { listOf(SettingsTab.GENERAL, SettingsTab.AI) }.flatten(), visited)
    }

    @Test fun `actionable failure remains readable until explicitly closed`() {
        var dismissals = 0
        val text = "合成错误：媒体目录没有访问权限。请检查目录后重试。".repeat(3)
        forEachTypographyAppearance(719, 400, { dark ->
            LiveRecDesktopTheme(dark) {
                SettingsFeedbackPanel(FeedbackMessage(DesktopFeedbackTone.Error, text, true), { dismissals++ })
            }
        }) { scene, _, _ ->
            val before = dismissals
            repeat(12) { scene.render() }
            val layout = scene.layout(text)
            assertFalse(layout.hasVisualOverflow)
            assertEquals(before, dismissals)
            scene.click("关闭提示")
        }
        assertEquals(4, dismissals)
    }

    @Test fun `credential input masks fixture characters without changing stored input`() {
        forEachTypographyAppearance(719, 200, { dark ->
            LiveRecDesktopTheme(dark) { SettingsCredentialInput("synthetic-cookie-123", {}) }
        }) { scene, _, _ ->
            assertTrue(scene.semanticsNodes().any { it.config.getOrNull(SemanticsProperties.Password) != null })
        }
    }

    @Test
    fun `settings full layout renders cleanly in light and dark captures`() {
        for (dark in listOf(false, true)) {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1060, 720), 1f) {
                    LiveRecDesktopTheme(dark) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            SettingsScreen(
                                onOpenUsage = {},
                                configFlow = MutableStateFlow(MonitorConfig()),
                                streamersFlow = MutableStateFlow(emptyList()),
                            )
                        }
                    }
                }.use { scene ->
                    scene.render()
                    val texts = scene.semanticsNodes().flatMap {
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text }
                    }
                    assertTrue(texts.any { it.contains("系统设置") })
                    scene.capture(if (dark) "settings-layout-dark.png" else "settings-layout-light.png")
                }
            }
        }
    }
}
