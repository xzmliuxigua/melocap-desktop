package com.liverec.desktop.ui.player

import androidx.compose.foundation.layout.Row
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import com.liverec.desktop.player.PlaybackBoostSpeed
import com.liverec.desktop.player.PlaybackMirrorMode
import com.liverec.desktop.player.PlaybackNightFilter
import com.liverec.desktop.player.PlaybackNudgeStep
import com.liverec.desktop.player.PlaybackResizeMode
import com.liverec.desktop.player.PlaybackRotation
import com.liverec.desktop.player.PlaybackSleepTimer
import com.liverec.desktop.player.PlaybackTimeDisplayMode
import com.liverec.desktop.player.PlaybackWarmFilter
import com.liverec.desktop.player.PlaybackZoomLevel
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.swing.SwingUtilities

class PlayerSubtitleToolsTest {

    private fun collectTexts(scene: TypographyScene): List<String> =
        scene.semanticsNodes().flatMap { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        }

    @Test
    fun `导出成片无字幕时顶栏完全隐藏字幕与字幕样式入口`() {
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(640, 120), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    Row {
                        PlayerTopBarSubtitleActions(
                            allowSubtitleTools = false,
                            hasSubtitles = false,
                            subtitleEnabled = true,
                            subtitleAdjusting = false,
                            onOpenSubtitles = {},
                            onAdjustSubtitleStyle = {},
                            onToggleSubtitles = {},
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                val texts = collectTexts(scene)
                assertFalse(texts.contains("字幕"))
                assertFalse(texts.contains("字幕样式"))
                assertFalse(texts.contains("显示字幕"))
                assertFalse(texts.contains("隐藏字幕"))
            }
        }
    }

    @Test
    fun `导出成片存在历史字幕时仅保留被动显示隐藏字幕开关`() {
        var toggledCount = 0
        for (enabled in listOf(true, false)) {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(640, 120), 1f) {
                    LiveRecDesktopTheme(isDark = true) {
                        Row {
                            PlayerTopBarSubtitleActions(
                                allowSubtitleTools = false,
                                hasSubtitles = true,
                                subtitleEnabled = enabled,
                                subtitleAdjusting = false,
                                onOpenSubtitles = {},
                                onAdjustSubtitleStyle = {},
                                onToggleSubtitles = { toggledCount++ },
                            )
                        }
                    }
                }.use { scene ->
                    scene.render()
                    val texts = collectTexts(scene)
                    assertFalse(texts.contains("字幕"))
                    assertFalse(texts.contains("字幕样式"))
                    val expectedLabel = if (enabled) "隐藏字幕" else "显示字幕"
                    assertTrue(texts.contains(expectedLabel))
                    scene.click(expectedLabel)
                }
            }
        }
        assertTrue(toggledCount == 2)
    }

    @Test
    fun `录播媒体库入口保留完整字幕弹窗与字幕样式及开关按钮`() {
        var openedSubtitles = false
        var adjustedStyle = false
        var toggled = false
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(640, 120), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    Row {
                        PlayerTopBarSubtitleActions(
                            allowSubtitleTools = true,
                            hasSubtitles = true,
                            subtitleEnabled = true,
                            subtitleAdjusting = false,
                            onOpenSubtitles = { openedSubtitles = true },
                            onAdjustSubtitleStyle = { adjustedStyle = true },
                            onToggleSubtitles = { toggled = true },
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                val texts = collectTexts(scene)
                assertTrue(texts.contains("字幕"))
                assertTrue(texts.contains("字幕样式"))
                assertTrue(texts.contains("隐藏字幕"))
                scene.click("字幕")
                scene.click("字幕样式")
                scene.click("隐藏字幕")
            }
        }
        assertTrue(openedSubtitles)
        assertTrue(adjustedStyle)
        assertTrue(toggled)
    }

    @Test
    fun `PlayerSettingsSheet 禁用字幕样式回调时隐藏字幕视觉样式按钮`() {
        for (allowStyle in listOf(false, true)) {
            var openedStyle = false
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(540, 720), 1f) {
                    LiveRecDesktopTheme(isDark = true) {
                        PlayerSettingsSheet(
                            resizeMode = PlaybackResizeMode.FIT,
                            rotation = PlaybackRotation.ROTATION_0,
                            mirror = PlaybackMirrorMode.NORMAL,
                            zoom = PlaybackZoomLevel.ZOOM_100,
                            night = PlaybackNightFilter.OFF,
                            warm = PlaybackWarmFilter.OFF,
                            danmakuOn = false,
                            timeDisplay = PlaybackTimeDisplayMode.TOTAL,
                            nudgeStep = PlaybackNudgeStep.DEFAULT,
                            sleepTimer = PlaybackSleepTimer.OFF,
                            abRepeatActive = false,
                            onResizeMode = {},
                            onRotation = {},
                            onMirror = {},
                            onZoom = {},
                            onNight = {},
                            onWarm = {},
                            onDanmakuOn = {},
                            onTimeDisplay = {},
                            onNudgeStep = {},
                            onSleepTimer = {},
                            onClearAbRepeat = {},
                            onDismiss = {},
                            boostSpeed = PlaybackBoostSpeed.BOOST_2X,
                            onOpenSubtitleStyle = if (allowStyle) ({ openedStyle = true }) else null,
                            onOpenMediaInfo = {},
                            initialTab = PlayerSettingsTab.PLAYBACK,
                        )
                    }
                }.use { scene ->
                    scene.render()
                    val texts = collectTexts(scene)
                    assertTrue(texts.contains("视频属性信息"))
                    if (allowStyle) {
                        assertTrue(texts.contains("字幕视觉样式"))
                        scene.click("字幕视觉样式")
                    } else {
                        assertFalse(texts.contains("字幕视觉样式"))
                    }
                }
            }
            assertTrue(openedStyle == allowStyle)
        }
    }
}
