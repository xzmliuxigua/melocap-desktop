package com.liverec.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
            assertEquals(if (dark) AppleColors.AccentDark else AppleColors.AccentLight, versionStyle.color)
            val before = dismissals
            scene.click("稍后提醒")
            assertEquals(before + 1, dismissals)
        }
    }

    @Test
    fun plainTextsInheritDesktopFontFamilyAcrossWeightsAndCaptureChineseSample() {
        val sample = "移动端与跨设备数据互通（备份与同步）"
        forEachTypographyAppearance(480, 180, content = { dark ->
            LiveRecDesktopTheme(dark) {
                Column(
                    modifier = Modifier.fillMaxSize().background(AppleColors.CardBackground).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(sample)
                    Text("双端主播与监控配置互通 · Medium", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("清除凭据 · 从文件导入 · SemiBold", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                    Text("备份与同步 · Bold", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
        }) { scene, dark, scale ->
            assertEquals(DesktopFontFamily, scene.layout(sample).layoutInput.style.fontFamily)
            assertEquals(DesktopFontFamily, scene.layout("清除凭据 · 从文件导入 · SemiBold").layoutInput.style.fontFamily)
            if (!dark && scale == 1f) {
                scene.capture("typography-chinese-check.png")
            }
        }
    }
}
