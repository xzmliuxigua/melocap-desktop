package com.liverec.desktop.ui

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import com.liverec.desktop.StartupUpdateDialog
import com.liverec.desktop.core.RemoteUpdateInfo
import com.liverec.desktop.ui.screens.SystemLogViewport
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.assertEquals
import org.junit.Test

class DesktopTextTypographyTest {
    @Test
    fun mixedSystemLogUsesTheUiTypefaceAndKeepsTabularTimeDigits() {
        val line = "2026-11-20 09:18:37.092 I/Recorder GOP 关键帧对齐 · 录制 01:23:45"
        forEachTypographyAppearance(720, 245, content = { dark ->
            LiveRecDesktopTheme(dark) {
                SystemLogViewport(logLines = listOf(line), logListState = rememberLazyListState())
            }
        }) { scene, _, _ ->
            val style = scene.layout(line).layoutInput.style
            assertEquals(DesktopFontFamily, style.fontFamily)
            assertEquals("tnum", style.fontFeatureSettings)
            assertEquals(11.sp, style.fontSize)
        }
    }

    @Test
    fun startupUpdateDialogUsesTheSelectedAppThemeAndRemainsDismissible() {
        val message = "更新说明：关键帧 GOP · 录制 01:23:45"
        val update = RemoteUpdateInfo(versionCode = 101, versionName = "1.0.1", title = "版本更新", message = message)
        var dismissals = 0
        forEachTypographyAppearance(640, 420, content = { dark ->
            StartupUpdateDialog(update, themeMode = if (dark) "dark" else "light", onDismiss = { dismissals++ })
        }) { scene, dark, scale ->
            scene.capture(typographyCaptureName("startup-update", dark, scale))
            for (text in listOf("版本更新", "最新版本：1.0.1", message, "稍后提醒", "去看看新视频")) {
                assertEquals("App font for '$text'", DesktopFontFamily, scene.layout(text).layoutInput.style.fontFamily)
            }
            val versionStyle = scene.layout("最新版本：1.0.1").layoutInput.style
            assertEquals(if (dark) AppleColors.AccentDark else AppleColors.SystemGreen, versionStyle.color)
            val before = dismissals
            scene.click("稍后提醒")
            assertEquals(before + 1, dismissals)
        }
    }
}
