package com.liverec.desktop.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import com.liverec.desktop.ui.theme.DarkAppColors
import com.liverec.desktop.ui.theme.LightAppColors
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.forEachTypographyAppearance
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import com.liverec.desktop.ui.theme.StatusColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopStatusTest {
    @Test
    fun `status tones keep stable labels icons and semantic colors`() {
        val expected = listOf(
            ToneCase(DesktopStatusTone.Neutral, "状态", Icons.Default.RemoveCircleOutline, StatusColors.Offline, StatusColors.OfflineBg),
            ToneCase(DesktopStatusTone.Info, "提示", Icons.Default.Info, StatusColors.Info, StatusColors.InfoBg),
            ToneCase(DesktopStatusTone.Good, "正常", Icons.Default.CheckCircle, StatusColors.Live, StatusColors.LiveBg),
            ToneCase(DesktopStatusTone.Warning, "需注意", Icons.Default.Warning, StatusColors.Queued, StatusColors.QueuedBg),
            ToneCase(DesktopStatusTone.Critical, "严重", Icons.Default.Error, StatusColors.Error, StatusColors.RecordingBg),
        )

        assertEquals(expected.map { it.tone }, DesktopStatusTone.entries)
        expected.forEach { case ->
            assertEquals(case.label, case.tone.label)
            assertEquals(case.icon, case.tone.icon)
            assertEquals(case.color, case.tone.color)
            assertEquals(case.background, case.tone.background)

            val model = DesktopStatusModel("本场录制中", case.tone, case.icon, "正在写入分段")
            assertEquals("本场录制中", model.label)
            assertEquals(case.tone, model.tone)
            assertEquals(case.icon, model.icon)
            assertEquals("正在写入分段", model.detail)
        }
    }

    @Test
    fun `feedback tones keep severity icon and status color contracts`() {
        val expected = listOf(
            DesktopFeedbackTone.Info to (Icons.Default.Info to StatusColors.Info),
            DesktopFeedbackTone.Success to (Icons.Default.CheckCircle to StatusColors.Live),
            DesktopFeedbackTone.Warning to (Icons.Default.Warning to StatusColors.Queued),
            DesktopFeedbackTone.Error to (Icons.Default.Error to StatusColors.Error),
        )

        assertEquals(expected.map { it.first }, DesktopFeedbackTone.entries)
        expected.forEach { (tone, contract) ->
            assertEquals(contract.first, tone.icon)
            assertEquals(contract.second, tone.color)
        }
    }

    @Test
    fun `loading panel exposes progress without retry or custom action`() = forEachPanelAppearance(
        state = DesktopContentState.Loading,
        onRetry = {},
        withAction = true,
    ) { scene, _, _ ->
        scene.layout("正在加载")
        assertTextAbsent(scene, "重试")
        assertTextAbsent(scene, "自定义操作")
    }

    @Test
    fun `empty panel exposes its copy and optional action but no retry`() = forEachPanelAppearance(
        state = DesktopContentState.Empty(Icons.Default.Info, "没有录制", "添加主播后，录制内容会显示在这里。"),
        withAction = true,
    ) { scene, _, _ ->
        scene.layout("没有录制")
        scene.layout("添加主播后，录制内容会显示在这里。")
        scene.layout("自定义操作")
        assertTextAbsent(scene, "重试")
    }

    @Test
    fun `error panel preserves full message and only exposes available retry and action`() {
        val error = "连接字幕服务失败：检查 LiveTranslator.exe 安装路径、协议标记和 SHA-256 校验结果后重试。"
        var retries = 0
        actions = 0
        forEachPanelAppearance(
            state = DesktopContentState.Error("字幕生成失败", error, retryLabel = "重新检查"),
            onRetry = { retries++ },
            withAction = true,
        ) { scene, _, _ ->
            scene.layout("字幕生成失败")
            scene.layout(error)
            scene.layout("重新检查")
            scene.layout("自定义操作")
            scene.click("重新检查")
            scene.click("自定义操作")
        }
        assertEquals(4, retries)
        assertEquals(4, actions)

        forEachPanelAppearance(
            state = DesktopContentState.Error("无法读取", error),
            withAction = false,
        ) { scene, _, _ ->
            scene.layout(error)
            assertTextAbsent(scene, "重试")
            assertTextAbsent(scene, "自定义操作")
        }
    }

    @Test
    fun `status badge uses tabular digits in its label and detail`() = forEachPanelAppearance(
        status = DesktopStatusModel("重试 2 次", DesktopStatusTone.Warning, Icons.Default.Warning, "将在 30 秒后再次尝试"),
    ) { scene, _, _ ->
        val styles = listOf("重试 2 次", "将在 30 秒后再次尝试").map { scene.layout(it).layoutInput.style }
        assertEquals(listOf("tnum", "tnum"), styles.map { it.fontFeatureSettings })
        assertEquals(listOf(DesktopFontFamily, DesktopFontFamily), styles.map { it.fontFamily })
    }

    @Test
    fun `status labels remain readable on their actual tinted surfaces in both themes`() {
        forEachTypographyAppearance(560, 440, { dark ->
            LiveRecDesktopTheme(dark) {
                Surface(color = AppleColors.CardBackground) {
                    Column {
                        DesktopStatusTone.entries.forEach { tone ->
                            DesktopStatusBadge(DesktopStatusModel("状态 ${tone.name}", tone, tone.icon))
                        }
                        StatusBadgePill("录制状态 00:01:30", StatusColors.Recording)
                    }
                }
            }
        }) { scene, dark, _ ->
            val surface = (if (dark) DarkAppColors else LightAppColors).cardBackground
            val ratios = DesktopStatusTone.entries.map { tone ->
                val foreground = scene.layout("状态 ${tone.name}").layoutInput.style.color
                tone.name to contrast(foreground, tone.background.compositeOver(surface))
            } + ("recording" to contrast(scene.layout("录制状态 00:01:30").layoutInput.style.color,
                StatusColors.Recording.copy(alpha = 0.12f).compositeOver(surface)))
            assertTrue("${if (dark) "dark" else "light"} badge label ratios: $ratios", ratios.all { it.second >= 4.5 })
        }
    }

    private fun contrast(a: Color, b: Color): Double {
        fun luminance(color: Color): Double {
            fun channel(c: Float): Double = if (c <= 0.04045f) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
            return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
        }
        val first = luminance(a)
        val second = luminance(b)
        return (maxOf(first, second) + 0.05) / (minOf(first, second) + 0.05)
    }

    @Test
    fun `legacy toast accepts an empty message and auto dismisses informational copy`() {
        val onDismiss: () -> Unit = { error("A null message must not be dismissed") }
        var dismissals = 0
        forEachTypographyAppearance(420, 160, content = { dark ->
            LiveRecDesktopTheme(dark) {
                AppToastHost(null, onDismiss)
                AppToastHost(message = "录制已完成", onDismiss = { dismissals++ }, autoHideMillis = 0L)
            }
        }) { scene, _, _ ->
            scene.layout("录制已完成")
            assertEquals(StatusColors.Info, scene.layout("关闭").layoutInput.style.color)
            assertEquals(1, dismissals)
            dismissals = 0
        }
    }

    @Test
    fun `error feedback keeps the full diagnostic and waits for explicit dismissal`() {
        val error = "写入录制文件失败：请检查目标路径、剩余空间和访问权限。".repeat(6)
        var dismissals = 0
        forEachTypographyAppearance(420, 360, content = { dark ->
            LiveRecDesktopTheme(dark) {
                AppFeedbackToastHost(
                    feedback = FeedbackMessage(DesktopFeedbackTone.Error, error),
                    onDismiss = { dismissals++ },
                    autoHideMillis = 0L,
                )
            }
        }) { scene, _, _ ->
            val layout = scene.layout(error)
            assertTrue("The diagnostic must span more than two lines", layout.lineCount > 2)
            assertFalse("The diagnostic must not be clipped or ellipsized", layout.hasVisualOverflow)
            assertEquals(StatusColors.Error, scene.layout("关闭").layoutInput.style.color)
            assertEquals(0, dismissals)
            scene.click("关闭")
            assertEquals(1, dismissals)
            dismissals = 0
        }
    }

    private data class ToneCase(
        val tone: DesktopStatusTone,
        val label: String,
        val icon: androidx.compose.ui.graphics.vector.ImageVector,
        val color: Color,
        val background: Color,
    )

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    private fun forEachPanelAppearance(
        state: DesktopContentState? = null,
        onRetry: (() -> Unit)? = null,
        withAction: Boolean = false,
        status: DesktopStatusModel? = null,
        check: (TypographyScene, Boolean, Float) -> Unit,
    ) {
        for (dark in listOf(false, true)) {
            for (scale in listOf(1f, 1.5f)) {
                val size = androidx.compose.ui.unit.IntSize((560 * scale).toInt(), (320 * scale).toInt())
                javax.swing.SwingUtilities.invokeAndWait {
                    TypographyScene(size, scale) {
                        LiveRecDesktopTheme(dark) {
                            Surface(color = AppleColors.WindowBackground) {
                                if (status != null) {
                                    DesktopStatusBadge(status)
                                } else {
                                    DesktopStatePanel(
                                        state = requireNotNull(state),
                                        modifier = Modifier.fillMaxSize(),
                                        onRetry = onRetry,
                                        action = if (withAction) {
                                            val panelAction: @Composable () -> Unit = {
                                                TextButton(onClick = { actions++ }) { Text("自定义操作") }
                                            }
                                            panelAction
                                        } else null,
                                    )
                                }
                            }
                        }
                    }.use { scene ->
                        scene.render()
                        check(scene, dark, scale)
                    }
                }
            }
        }
    }

    private var actions = 0

    private fun assertTextAbsent(scene: TypographyScene, text: String) {
        assertFalse("'$text' should not be exposed in this content state", runCatching { scene.layout(text) }.isSuccess)
    }
}
