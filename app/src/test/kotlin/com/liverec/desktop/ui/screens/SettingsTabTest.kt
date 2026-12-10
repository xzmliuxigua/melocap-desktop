package com.liverec.desktop.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Assert.assertFalse
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.data.CleanupPolicy
import com.liverec.desktop.data.LiveTriggerMode
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.ReplayBufferStorageMode
import com.liverec.desktop.data.ReplayCleanupPolicy
import com.liverec.desktop.data.ReplayHotkeyAction
import com.liverec.desktop.data.SWITCH_ON
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.replay.ReplayPhase
import com.liverec.desktop.replay.ReplayRamPool
import com.liverec.desktop.replay.ReplaySession
import com.liverec.desktop.ui.Format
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

    @Test
    fun `instant replay settings collapse advanced controls by default and expand cleanly`() {
        val defaultTags = listOf(
            "settings-replay-guide-button",
            "settings-replay-duration-picker",
            "settings-replay-storage-mode",
            "settings-replay-hotkey-action",
            "settings-replay-auto-surge-switch",
            "settings-replay-surge-default-toggle",
            "settings-replay-surge-pre-dropdown",
            "settings-replay-surge-post-dropdown",
            "settings-replay-goto-storage",
            "settings-replay-advanced-toggle",
        )
        val advancedTags = listOf(
            "settings-replay-surge-smart-scoring",
            "settings-replay-surge-bitrate-lag",
            "settings-replay-surge-auto-bookmarks",
            "settings-replay-manual-incremental",
        )

        for (dark in listOf(false, true)) {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1060, 1480), 1f) {
                    LiveRecDesktopTheme(dark) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            SettingsScreen(
                                onOpenUsage = {},
                                configFlow = MutableStateFlow(MonitorConfig(replayAutoSaveOnDanmakuSurge = true)),
                                streamersFlow = MutableStateFlow(emptyList()),
                            )
                        }
                    }
                }.use { scene ->
                    scene.settle()
                    defaultTags.forEach { tag ->
                        assertTrue("Expected default tag '$tag' (dark=$dark)", scene.hasTag(tag))
                    }
                    advancedTags.forEach { tag ->
                        assertFalse("Advanced tag '$tag' should be collapsed by default (dark=$dark)", scene.hasTag(tag))
                    }
                    val texts = scene.allTexts()
                    listOf("即时回放 · 基础缓冲", "手动抓拍与全局热键", "弹幕刷屏自动抓拍", "即时回放高级微调").forEach { cardTitle ->
                        assertTrue("Expected sectioned card title '$cardTitle' (dark=$dark)", texts.any { it.contains(cardTitle) })
                    }
                    assertFalse("Must remove 3-tier 高灵敏 preset (dark=$dark)", texts.any { it == "高灵敏" })
                    assertFalse("Must remove 3-tier 高门槛 preset (dark=$dark)", texts.any { it == "高门槛" })
                    assertFalse("Must remove 单路缓存占用上限 (dark=$dark)", texts.any { it.contains("单路缓存占用上限") || it.contains("单路缓存上限") })
                    assertFalse("Must remove manual forward pre picker (dark=$dark)", scene.hasTag("settings-replay-forward-pre-picker"))
                    assertFalse(
                        "Replay cleanup controls must not live in Recording tab (dark=$dark)",
                        scene.hasTag("settings-replay-cleanup-enabled"),
                    )
                    scene.capture(if (dark) "replay-settings-collapsed-dark.png" else "replay-settings-collapsed-light.png")

                    scene.clickTag("settings-replay-advanced-toggle")
                    scene.settle()
                    advancedTags.forEach { tag ->
                        assertTrue("Advanced tag '$tag' should appear after expanding (dark=$dark)", scene.hasTag(tag))
                    }

                    scene.clickTag("settings-replay-advanced-toggle")
                    scene.settle()
                    advancedTags.forEach { tag ->
                        assertFalse("Advanced tag '$tag' should hide again after collapsing (dark=$dark)", scene.hasTag(tag))
                    }
                }
            }
        }

        // 展开态深色截图：使用足够高的画布让高级微调全部条目完整呈现在视口内
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1060, 2100), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                        SettingsScreen(
                            onOpenUsage = {},
                            configFlow = MutableStateFlow(MonitorConfig(replayAutoSaveOnDanmakuSurge = true)),
                            streamersFlow = MutableStateFlow(emptyList()),
                        )
                    }
                }
            }.use { scene ->
                scene.settle()
                scene.clickTag("settings-replay-advanced-toggle")
                scene.settle()
                advancedTags.forEach { tag ->
                    assertTrue("Expanded dark scene should show '$tag'", scene.hasTag(tag))
                }
                scene.capture("replay-settings-expanded-dark.png")

                scene.clickTag("settings-replay-advanced-toggle")
                scene.settle()
                advancedTags.forEach { tag ->
                    assertFalse("Expanded dark scene should collapse '$tag'", scene.hasTag(tag))
                }
            }
        }
    }

    @Test
    fun `instant replay guide dialog opens cleanly and links to full usage`() {
        var openedUsage = 0
        for (dark in listOf(false, true)) {
            val beforeUsage = openedUsage
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1060, 820), 1f) {
                    LiveRecDesktopTheme(dark) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            SettingsScreen(
                                onOpenUsage = { openedUsage++ },
                                configFlow = MutableStateFlow(MonitorConfig(replayAutoSaveOnDanmakuSurge = true)),
                                streamersFlow = MutableStateFlow(emptyList()),
                            )
                        }
                    }
                }.use { scene ->
                    scene.settle()
                    assertFalse("Guide dialog should be closed initially (dark=$dark)", scene.hasTag("settings-replay-guide-dialog"))

                    scene.clickTag("settings-replay-guide-button")
                    scene.settle()
                    assertTrue("Guide dialog should open after clicking guide button (dark=$dark)", scene.hasTag("settings-replay-guide-dialog"))

                    val texts = scene.allTexts()
                    listOf(
                        "即时回放使用说明",
                        "它是怎么工作的？",
                        "三种抓拍方式怎么选？",
                        "自动抓拍时间线",
                    ).forEach { expected ->
                        assertTrue("Guide dialog must contain '$expected' (dark=$dark)", texts.any { it.contains(expected) })
                    }
                    scene.capture(if (dark) "replay-guide-dialog-dark.png" else "replay-guide-dialog-light.png")

                    scene.click("我知道了")
                    scene.settle()
                    assertFalse("Guide dialog must close after clicking 我知道了 (dark=$dark)", scene.hasTag("settings-replay-guide-dialog"))
                    assertEquals("Dismissing guide dialog must not trigger onOpenUsage", beforeUsage, openedUsage)

                    scene.clickTag("settings-replay-guide-button")
                    scene.settle()
                    assertTrue("Guide dialog should reopen cleanly (dark=$dark)", scene.hasTag("settings-replay-guide-dialog"))

                    scene.click("查看完整使用方法")
                    scene.settle()
                    assertFalse("Guide dialog must close after clicking 查看完整使用方法 (dark=$dark)", scene.hasTag("settings-replay-guide-dialog"))
                    assertEquals("Clicking 查看完整使用方法 must increment openedUsage", beforeUsage + 1, openedUsage)
                }
            }
        }
        assertEquals(2, openedUsage)
    }

    @Test
    fun `instant replay cleanup lives in storage tab and quick jump switches tab`() {
        val cleanupTags = listOf(
            "settings-replay-cleanup-enabled",
            "settings-replay-cleanup-max-bytes",
            "settings-replay-cleanup-max-age",
            "settings-replay-cleanup-prefer-high-value",
            "settings-replay-cleanup-run-now",
        )
        val cleanupConfig = MonitorConfig(replayCleanup = ReplayCleanupPolicy(enabled = true))

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1060, 1260), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                        SettingsScreen(
                            onOpenUsage = {},
                            configFlow = MutableStateFlow(cleanupConfig),
                            streamersFlow = MutableStateFlow(emptyList()),
                        )
                    }
                }
            }.use { scene ->
                scene.settle()
                assertTrue("Recording tab must expose quick jump button", scene.hasTag("settings-replay-goto-storage"))
                assertFalse("Recording tab must not show replay cleanup controls", scene.hasTag("settings-replay-cleanup-enabled"))

                scene.clickTag("settings-replay-goto-storage")
                scene.settle()

                val texts = scene.allTexts()
                assertTrue("Quick jump must switch to Storage tab", texts.any { it.contains("存储与硬件 · ") })
                assertTrue("Storage tab must show replay cleanup section", texts.any { it.contains("即时回放空间清理") })
                cleanupTags.forEach { tag ->
                    assertTrue("Expected '$tag' after quick jump to Storage tab", scene.hasTag(tag))
                }
                assertFalse("Recording tab jump button should disappear after switching to Storage tab", scene.hasTag("settings-replay-goto-storage"))
            }
        }

        for (dark in listOf(false, true)) {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1060, 1180), 1f) {
                    LiveRecDesktopTheme(dark) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            SettingsScreen(
                                onOpenUsage = {},
                                configFlow = MutableStateFlow(cleanupConfig),
                                streamersFlow = MutableStateFlow(emptyList()),
                                initialTab = SettingsTab.STORAGE,
                            )
                        }
                    }
                }.use { scene ->
                    scene.settle()
                    val texts = scene.allTexts()
                    assertTrue("Storage tab must show 即时回放空间清理 (dark=$dark)", texts.any { it.contains("即时回放空间清理") })
                    cleanupTags.forEach { tag ->
                        assertTrue("Expected '$tag' on Storage tab (dark=$dark)", scene.hasTag(tag))
                    }
                    scene.capture(if (dark) "storage-replay-cleanup-dark.png" else "storage-replay-cleanup-light.png")
                }
            }
        }
    }

    @Test
    fun `usage screen documents instant replay and keeps flv notice at section four`() {
        val sections = usageSections()
        assertEquals(8, sections.size)
        assertTrue("Section 4 (index 3) must remain the FLV notice", sections[3].title.contains("黑的"))
        val replaySection = sections.firstOrNull { it.title.contains("即时回放") }
        assertNotNull("UsageScreen must contain an instant replay section", replaySection)
        assertTrue(
            "Instant replay usage section must contain at least 4 non-blank paragraphs",
            replaySection!!.body.count { it.isNotBlank() } >= 4,
        )
    }

    @Test
    fun `instant replay surge follow window dropdown text does not overflow across densities`() {
        val config = MonitorConfig(
            replayAutoSaveOnDanmakuSurge = true,
            replaySurgePreSeconds = MonitorConfig.REPLAY_SURGE_PRE_FOLLOW_WINDOW,
        )
        forEachTypographyAppearance(980, 720, { dark ->
            LiveRecDesktopTheme(dark) {
                Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                    SettingsScreen(
                        onOpenUsage = {},
                        configFlow = MutableStateFlow(config),
                        streamersFlow = MutableStateFlow(emptyList()),
                    )
                }
            }
        }) { scene, dark, scale ->
            scene.settle()
            val layout = scene.layout("跟随回溯时长")
            assertFalse(
                "跟随回溯时长 must not visually overflow at 980x720 (dark=$dark, scale=$scale)",
                layout.hasVisualOverflow,
            )
        }
    }

    @Test
    fun `instant replay guide dialog fits 980x640 window and clarifies cleanup protection`() {
        for (dark in listOf(false, true)) {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(980, 640), 1f) {
                    LiveRecDesktopTheme(dark) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            SettingsScreen(
                                onOpenUsage = {},
                                configFlow = MutableStateFlow(MonitorConfig(replayAutoSaveOnDanmakuSurge = true)),
                                streamersFlow = MutableStateFlow(emptyList()),
                            )
                        }
                    }
                }.use { scene ->
                    scene.settle()
                    scene.clickTag("settings-replay-guide-button")
                    scene.settle()
                    assertTrue(
                        "Guide dialog must open at 980x640 (dark=$dark)",
                        scene.hasTag("settings-replay-guide-dialog"),
                    )

                    val dismissBounds = scene.nodeWithText("我知道了").boundsInRoot
                    val usageBounds = scene.nodeWithText("查看完整使用方法").boundsInRoot
                    assertTrue(
                        "我知道了 button must remain inside 980x640 viewport (bounds=$dismissBounds, dark=$dark)",
                        dismissBounds.top >= 0f && dismissBounds.bottom <= 640f && dismissBounds.height > 0f,
                    )
                    assertTrue(
                        "查看完整使用方法 button must remain inside 980x640 viewport (bounds=$usageBounds, dark=$dark)",
                        usageBounds.top >= 0f && usageBounds.bottom <= 640f && usageBounds.height > 0f,
                    )

                    val dialogTexts = scene.nodeWithTag("settings-replay-guide-dialog").subtreeTexts()
                    val cleanupFaq = dialogTexts.firstOrNull { it.contains("开了自动清理会误删重要片段吗？") }
                    assertNotNull("Guide dialog must explain replay cleanup protection (dark=$dark)", cleanupFaq)
                    assertTrue(
                        "Cleanup FAQ must list permanent exemptions accurately (dark=$dark)",
                        cleanupFaq!!.contains("手动书签") &&
                            cleanupFaq.contains("剪辑草稿") &&
                            cleanupFaq.contains("永久保留") &&
                            cleanupFaq.contains("永久跳过"),
                    )
                    assertTrue(
                        "Cleanup FAQ must explain that manually saved replays are cleaned later rather than permanently exempt (dark=$dark)",
                        cleanupFaq.contains("手动保存") && cleanupFaq.contains("靠后清理"),
                    )
                    assertFalse(
                        "Guide dialog must not contain misleading permanent exemption wording for manual saves (dark=$dark)",
                        dialogTexts.any { it.contains("你手动存的") },
                    )
                }
            }
        }
    }

    @Test
    fun `quick jump auto scrolls replay cleanup section into 980x640 viewport and keeps storage card order`() {
        val bothCleanupEnabled = MonitorConfig(
            cleanup = CleanupPolicy(enabled = true),
            replayCleanup = ReplayCleanupPolicy(enabled = true),
        )
        var replayTopBeforeJump = 0f

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(980, 640), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                        SettingsScreen(
                            onOpenUsage = {},
                            configFlow = MutableStateFlow(bothCleanupEnabled),
                            streamersFlow = MutableStateFlow(emptyList()),
                            initialTab = SettingsTab.STORAGE,
                        )
                    }
                }
            }.use { scene ->
                scene.settle()
                val storageCardTop = scene.nodeWithText("文件存储与自动清理").positionInRoot.y
                replayTopBeforeJump = scene.nodeWithTag("settings-replay-cleanup-section").positionInRoot.y
                val ffmpegCardTop = scene.nodeWithText("FFmpeg 后处理与 GPU 硬件加速").positionInRoot.y

                assertTrue(
                    "文件存储与自动清理 ($storageCardTop) must appear above 即时回放空间清理 ($replayTopBeforeJump)",
                    storageCardTop < replayTopBeforeJump,
                )
                assertTrue(
                    "即时回放空间清理 ($replayTopBeforeJump) must appear above FFmpeg 后处理与 GPU 硬件加速 ($ffmpegCardTop)",
                    replayTopBeforeJump < ffmpegCardTop,
                )
            }
        }

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(980, 640), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                        SettingsScreen(
                            onOpenUsage = {},
                            configFlow = MutableStateFlow(bothCleanupEnabled),
                            streamersFlow = MutableStateFlow(emptyList()),
                            initialTab = SettingsTab.RECORDING,
                        )
                    }
                }
            }.use { scene ->
                scene.settle()
                scene.clickTag("settings-replay-goto-storage")
                scene.settle(10)

                val texts = scene.allTexts()
                assertTrue("Quick jump must switch to Storage tab", texts.any { it.contains("存储与硬件 · ") })
                val replaySection = scene.nodeWithTag("settings-replay-cleanup-section")
                val bounds = replaySection.boundsInRoot
                assertTrue(
                    "Replay cleanup section must auto-scroll into 980x640 viewport (bounds=$bounds)",
                    bounds.top < 640f && bounds.bottom > 0f && bounds.height > 80f,
                )
                assertTrue(
                    "Auto-scroll must move replay cleanup section upward (before=$replayTopBeforeJump, after=${replaySection.positionInRoot.y})",
                    replaySection.positionInRoot.y < replayTopBeforeJump,
                )
            }
        }
    }

    @Test
    fun `instant replay settings conditional branches update visible controls and states`() {
        // 1. 全局快捷键关闭：隐藏动作分段控件，副文案展示当前按键 Alt+F10
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1060, 1180), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                        SettingsScreen(
                            onOpenUsage = {},
                            configFlow = MutableStateFlow(MonitorConfig(replayHotkeyEnabled = false)),
                            streamersFlow = MutableStateFlow(emptyList()),
                        )
                    }
                }
            }.use { scene ->
                scene.settle()
                assertFalse(
                    "Hotkey action selector must hide when replayHotkeyEnabled is false",
                    scene.hasTag("settings-replay-hotkey-action"),
                )
                val texts = scene.allTexts()
                assertTrue(
                    "Disabled hotkey subtitle must still display configured hotkey Alt+F10",
                    texts.any { it.contains("已关闭") && it.contains("Alt+F10") },
                )
            }
        }

        // 2. 弹幕刷屏自动抓拍关闭：隐藏前置时长下拉，展开高级微调仅保留手动连存接续而非自动抓拍防误触
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1060, 1180), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                        SettingsScreen(
                            onOpenUsage = {},
                            configFlow = MutableStateFlow(MonitorConfig(replayAutoSaveOnDanmakuSurge = false)),
                            streamersFlow = MutableStateFlow(emptyList()),
                        )
                    }
                }
            }.use { scene ->
                scene.settle()
                assertFalse(
                    "Surge pre-duration dropdown must hide when replayAutoSaveOnDanmakuSurge is false",
                    scene.hasTag("settings-replay-surge-pre-dropdown"),
                )
                scene.clickTag("settings-replay-advanced-toggle")
                scene.settle()
                assertTrue(
                    "Manual incremental save switch must remain available when surge auto-save is off",
                    scene.hasTag("settings-replay-manual-incremental"),
                )
                assertFalse(
                    "Surge smart scoring switch must not appear when surge auto-save is off",
                    scene.hasTag("settings-replay-surge-smart-scoring"),
                )
            }
        }

        // 3. 自动抓拍开启但后置时长为 0：高级微调摘要显示 4/4，且展开后不显示安静收尾时间下拉
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1060, 1520), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                        SettingsScreen(
                            onOpenUsage = {},
                            configFlow = MutableStateFlow(
                                MonitorConfig(
                                    replayAutoSaveOnDanmakuSurge = true,
                                    replaySurgePostSeconds = 0,
                                ),
                            ),
                            streamersFlow = MutableStateFlow(emptyList()),
                        )
                    }
                }
            }.use { scene ->
                scene.settle()
                val texts = scene.allTexts()
                assertTrue(
                    "Advanced summary must reflect 4/4 enabled items when replaySurgePostSeconds == 0",
                    texts.any { it.contains("4/4") },
                )
                scene.clickTag("settings-replay-advanced-toggle")
                scene.settle()
                assertTrue(
                    "Surge smart scoring switch should appear after expanding advanced drawer",
                    scene.hasTag("settings-replay-surge-smart-scoring"),
                )
                assertFalse(
                    "Quiet tail dropdown must hide when replaySurgePostSeconds == 0",
                    scene.hasTag("settings-replay-surge-quiet-tail"),
                )
            }
        }

        // 4. 回放清理开启但空间上限与保留天数均为不限制：展示「不限制」暂未生效提示且立即清理按钮置灰
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1060, 1180), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                        SettingsScreen(
                            onOpenUsage = {},
                            configFlow = MutableStateFlow(
                                MonitorConfig(
                                    replayCleanup = ReplayCleanupPolicy(
                                        enabled = true,
                                        maxTotalBytes = 0L,
                                        maxAgeDays = 0,
                                    ),
                                ),
                            ),
                            streamersFlow = MutableStateFlow(emptyList()),
                            initialTab = SettingsTab.STORAGE,
                        )
                    }
                }
            }.use { scene ->
                scene.settle()
                val texts = scene.allTexts()
                assertTrue(
                    "Storage tab must warn when replay cleanup limits are both 「不限制」",
                    texts.any { it.contains("「不限制」") && it.contains("暂未生效") },
                )
                val runNowNode = scene.nodeWithTag("settings-replay-cleanup-run-now")
                assertNotNull(
                    "Run-now button must carry Disabled semantics when replay cleanup is ineffective",
                    runNowNode.config.getOrNull(SemanticsProperties.Disabled),
                )
            }
        }
    }

    @Test
    fun `manual forward capture post duration stays unique in manual card without pre picker`() {
        // 1. 自动抓拍关闭 + 全局快捷键为前瞻模式：手动卡片展示唯一往后续录时长，不再出现「前」选择器
        for (dark in listOf(false, true)) {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1060, 1360), 1f) {
                    LiveRecDesktopTheme(dark) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            SettingsScreen(
                                onOpenUsage = {},
                                configFlow = MutableStateFlow(
                                    MonitorConfig(
                                        replayAutoSaveOnDanmakuSurge = false,
                                        replayHotkeyEnabled = true,
                                        replayHotkeyAction = ReplayHotkeyAction.FORWARD_CAPTURE,
                                    ),
                                ),
                                streamersFlow = MutableStateFlow(emptyList()),
                            )
                        }
                    }
                }.use { scene ->
                    scene.settle()
                    assertFalse(
                        "Auto surge pre picker must remain hidden when auto surge is off (dark=$dark)",
                        scene.hasTag("settings-replay-surge-pre-dropdown"),
                    )
                    assertFalse(
                        "Manual forward pre picker must stay removed (dark=$dark)",
                        scene.hasTag("settings-replay-forward-pre-picker"),
                    )
                    assertEquals(
                        "Manual forward post picker must appear once in forward mode (dark=$dark)",
                        1,
                        scene.countTag("settings-replay-forward-post-picker"),
                    )
                    scene.capture(if (dark) "replay-settings-forward-dark.png" else "replay-settings-forward-light.png")

                    // 展开高级微调后仍然仅存在唯一一份往后续录时长控件（不重复）
                    scene.clickTag("settings-replay-advanced-toggle")
                    scene.settle()
                    assertEquals(
                        "Forward post picker must not duplicate across cards (dark=$dark)",
                        1,
                        scene.countTag("settings-replay-forward-post-picker"),
                    )
                }
            }
        }

        // 2. 自动抓拍关闭 + 快捷键处于即时回溯模式：手动抓拍卡片仍直接提供右键前瞻往后续录时长，无「前」且仅 1 份
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1060, 1360), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                        SettingsScreen(
                            onOpenUsage = {},
                            configFlow = MutableStateFlow(
                                MonitorConfig(
                                    replayAutoSaveOnDanmakuSurge = false,
                                    replayHotkeyEnabled = true,
                                    replayHotkeyAction = ReplayHotkeyAction.INSTANT_BACKTRACK,
                                ),
                            ),
                            streamersFlow = MutableStateFlow(emptyList()),
                        )
                    }
                }
            }.use { scene ->
                scene.settle()
                assertFalse(
                    "Forward pre picker must remain removed in backtrack mode",
                    scene.hasTag("settings-replay-forward-pre-picker"),
                )
                assertEquals(
                    "Right-click forward post picker should stay directly accessible in manual capture card",
                    1,
                    scene.countTag("settings-replay-forward-post-picker"),
                )
                scene.clickTag("settings-replay-advanced-toggle")
                scene.settle()
                assertEquals(
                    "Forward post picker count must remain 1 after expanding advanced card",
                    1,
                    scene.countTag("settings-replay-forward-post-picker"),
                )
            }
        }
    }

    @Test
    fun `advanced sub pickers for bitrate lag max and incremental overlap follow parent switches`() {
        // 两个父开关均开启：两个子时长选择器均可见
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1060, 1880), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                        SettingsScreen(
                            onOpenUsage = {},
                            configFlow = MutableStateFlow(
                                MonitorConfig(
                                    replayAutoSaveOnDanmakuSurge = true,
                                    replaySurgeBitrateLagCompensation = true,
                                    replayManualIncrementalSave = true,
                                ),
                            ),
                            streamersFlow = MutableStateFlow(emptyList()),
                        )
                    }
                }
            }.use { scene ->
                scene.settle()
                scene.clickTag("settings-replay-advanced-toggle")
                scene.settle()
                assertTrue(
                    "Bitrate lag max picker must show when bitrate lag compensation is enabled",
                    scene.hasTag("settings-replay-surge-bitrate-lag-max"),
                )
                assertTrue(
                    "Manual incremental overlap picker must show when manual incremental save is enabled",
                    scene.hasTag("settings-replay-manual-incremental-overlap"),
                )
            }
        }

        // 两个父开关均关闭：两个子时长选择器均隐藏
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1060, 1880), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                        SettingsScreen(
                            onOpenUsage = {},
                            configFlow = MutableStateFlow(
                                MonitorConfig(
                                    replayAutoSaveOnDanmakuSurge = true,
                                    replaySurgeBitrateLagCompensation = false,
                                    replayManualIncrementalSave = false,
                                ),
                            ),
                            streamersFlow = MutableStateFlow(emptyList()),
                        )
                    }
                }
            }.use { scene ->
                scene.settle()
                scene.clickTag("settings-replay-advanced-toggle")
                scene.settle()
                assertFalse(
                    "Bitrate lag max picker must hide when bitrate lag compensation is disabled",
                    scene.hasTag("settings-replay-surge-bitrate-lag-max"),
                )
                assertFalse(
                    "Manual incremental overlap picker must hide when manual incremental save is disabled",
                    scene.hasTag("settings-replay-manual-incremental-overlap"),
                )
            }
        }
    }

    @Test
    fun `surge fine tune sliders expose clickable numeric readouts`() {
        for (dark in listOf(false, true)) {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1060, 1680), 1f) {
                    LiveRecDesktopTheme(isDark = dark) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            SettingsScreen(
                                onOpenUsage = {},
                                configFlow = MutableStateFlow(MonitorConfig(replayAutoSaveOnDanmakuSurge = true)),
                                streamersFlow = MutableStateFlow(emptyList()),
                            )
                        }
                    }
                }.use { scene ->
                    scene.settle()
                    scene.clickTag("settings-replay-surge-default-toggle")
                    scene.settle()
                    assertTrue("Reset default button must appear (dark=$dark)", scene.hasTag("settings-replay-surge-reset-default"))
                    listOf(
                        "settings-replay-surge-window-slider-readout",
                        "settings-replay-surge-burst-slider-readout",
                        "settings-replay-surge-multiplier-slider-readout",
                    ).forEach { tag ->
                        assertTrue("Fine tune slider must expose editable readout '$tag' (dark=$dark)", scene.hasTag(tag))
                    }
                    assertFalse(
                        "Baseline floor slider must be removed (dark=$dark)",
                        scene.hasTag("settings-replay-surge-floor-slider-readout"),
                    )
                    assertFalse(
                        "Replay surge summary must not mention 保底 (dark=$dark)",
                        scene.allTexts().any { it.contains("保底") },
                    )
                    scene.capture(if (dark) "replay-surge-default-expanded-dark.png" else "replay-surge-default-expanded-light.png")

                    scene.clickTag("settings-replay-surge-window-slider-readout")
                    scene.settle()
                    assertTrue(
                        "Clicking window slider readout must reveal inline numeric input (dark=$dark)",
                        scene.hasTag("settings-replay-surge-window-slider-input"),
                    )
                }
            }
        }
    }

    @Test
    fun `instant replay storage mode switches between disk and ram updates copy and avoids manual gb cap`() {
        val safeRamText = Format.formatBytes(ReplayRamPool.detectSafeDirectMemoryCeilingBytes())
        val expectedDiskSubtitle = "每约 5 秒写入临时目录循环覆盖，几乎不占内存，适合长时间多路挂机"
        val expectedRamSubtitle = "挂机全程 0 写盘，按上方回溯缓存时长保留画面；已内置自动防爆内存保护（本机安全上限约 $safeRamText）"
        val expectedDiskFooter = "临时缓存放在录制目录同级的 LiveRecReplayBuffer，退出即清空；已保存回放归档在「录播媒体库」。"
        val expectedRamFooter = "当前为纯内存零写盘模式：挂机不读写硬盘，退出即自动释放内存；仅保存回放时临时封装 MP4 并归档在「录播媒体库」。"

        for (dark in listOf(false, true)) {
            val configState = MutableStateFlow(MonitorConfig(replayAutoSaveOnDanmakuSurge = true))
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1060, 1320), 1f) {
                    LiveRecDesktopTheme(dark) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            SettingsScreen(
                                onOpenUsage = {},
                                configFlow = configState,
                                streamersFlow = MutableStateFlow(emptyList()),
                                onUpdateConfig = { transform -> configState.value = transform(configState.value) },
                            )
                        }
                    }
                }.use { scene ->
                    scene.settle()
                    assertTrue("Expected settings-replay-storage-mode control (dark=$dark)", scene.hasTag("settings-replay-storage-mode"))
                    assertEquals(ReplayBufferStorageMode.DISK, configState.value.replayBufferStorageMode)

                    val diskTexts = scene.allTexts()
                    assertTrue("Disk mode must show disk subtitle (dark=$dark)", diskTexts.any { it == expectedDiskSubtitle })
                    assertTrue("Disk mode must show disk footer (dark=$dark)", diskTexts.any { it == expectedDiskFooter })
                    assertFalse(
                        "Must not show removed single-stream byte cap text (dark=$dark)",
                        diskTexts.any { it.contains("单路缓存上限") || it.contains("单路缓存占用上限") || it.contains("内存总上限") || it.contains("内存上限") },
                    )

                    scene.click(ReplayBufferStorageMode.RAM.displayName)
                    scene.settle()
                    assertEquals(
                        "Clicking RAM segment must update MonitorConfig.replayBufferStorageMode (dark=$dark)",
                        ReplayBufferStorageMode.RAM,
                        configState.value.replayBufferStorageMode,
                    )

                    val ramTexts = scene.allTexts()
                    assertTrue("RAM mode must show dynamic RAM subtitle with ceiling (dark=$dark)", ramTexts.any { it == expectedRamSubtitle })
                    assertTrue("RAM mode must show RAM footer notice (dark=$dark)", ramTexts.any { it == expectedRamFooter })
                    assertFalse(
                        "Must not add manual RAM GB cap dropdown in RAM mode (dark=$dark)",
                        ramTexts.any { it.contains("单路缓存上限") || it.contains("单路缓存占用上限") || it.contains("内存总上限") || it.contains("内存上限") },
                    )

                    scene.capture(if (dark) "replay-settings-ram-dark.png" else "replay-settings-ram-light.png")

                    // 展开高级微调确认单路缓存占用上限已彻底移除
                    scene.clickTag("settings-replay-advanced-toggle")
                    scene.settle()
                    val expandedTexts = scene.allTexts()
                    assertFalse(
                        "Expanded advanced card must not show 单路缓存占用上限 (dark=$dark)",
                        expandedTexts.any { it.contains("单路缓存占用上限") },
                    )
                    scene.clickTag("settings-replay-advanced-toggle")
                    scene.settle()

                    // 切回磁盘模式确认文案与配置同步还原
                    scene.click(ReplayBufferStorageMode.DISK.displayName)
                    scene.settle()
                    assertEquals(
                        "Clicking DISK segment must restore MonitorConfig.replayBufferStorageMode (dark=$dark)",
                        ReplayBufferStorageMode.DISK,
                        configState.value.replayBufferStorageMode,
                    )
                    val revertedTexts = scene.allTexts()
                    assertTrue("Reverting to disk mode must restore disk subtitle (dark=$dark)", revertedTexts.any { it == expectedDiskSubtitle })
                    assertTrue("Reverting to disk mode must restore disk footer (dark=$dark)", revertedTexts.any { it == expectedDiskFooter })
                }
            }
        }

        // 浅色/深色 × 1x/1.5x 缩放下验证纯内存模式关键文案零视觉溢出
        forEachTypographyAppearance(980, 1260, { dark ->
            LiveRecDesktopTheme(dark) {
                Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                    SettingsScreen(
                        onOpenUsage = {},
                        configFlow = MutableStateFlow(
                            MonitorConfig(
                                replayBufferStorageMode = ReplayBufferStorageMode.RAM,
                                replayAutoSaveOnDanmakuSurge = true,
                            ),
                        ),
                        streamersFlow = MutableStateFlow(emptyList()),
                    )
                }
            }
        }) { scene, dark, scale ->
            scene.settle()
            listOf(
                "缓冲存储方式" to true,
                ReplayBufferStorageMode.DISK.displayName to true,
                ReplayBufferStorageMode.RAM.displayName to true,
                expectedRamSubtitle to false,
                expectedRamFooter to false,
            ).forEach { (label, singleLine) ->
                scene.assertNoTextClipping(label, singleLine = singleLine, context = "dark=$dark, scale=$scale")
            }
        }
    }

    @Test
    fun `instant replay guide dialog and usage screen document ram zero-write mode`() {
        val replaySection = usageSections().firstOrNull { it.title.contains("即时回放") }
        assertNotNull("UsageScreen must have instant replay section", replaySection)
        val joinedUsage = replaySection!!.body.joinToString("\n")
        assertTrue("UsageScreen must mention 纯内存（零写盘）", joinedUsage.contains("纯内存（零写盘）"))
        assertTrue("UsageScreen must explain backtrack duration and anti-OOM guard", joinedUsage.contains("回溯缓存时长") && joinedUsage.contains("防爆内存保护"))
        assertTrue("UsageScreen must document per-room sensitivity configuration", joinedUsage.contains("配置主播设置"))
        assertFalse("UsageScreen must not mention 高灵敏", joinedUsage.contains("高灵敏"))
        assertFalse("UsageScreen must not mention 高门槛", joinedUsage.contains("高门槛"))

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1060, 820), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                        SettingsScreen(
                            onOpenUsage = {},
                            configFlow = MutableStateFlow(MonitorConfig()),
                            streamersFlow = MutableStateFlow(emptyList()),
                        )
                    }
                }
            }.use { scene ->
                scene.settle()
                scene.clickTag("settings-replay-guide-button")
                scene.settle()
                val dialogTexts = scene.nodeWithTag("settings-replay-guide-dialog").subtreeTexts()
                assertTrue(
                    "InstantReplayGuideDialog must mention 纯内存（零写盘）",
                    dialogTexts.any { it.contains("纯内存（零写盘）") },
                )
            }
        }
    }

    @Test
    fun `monitor replay controls switch usage label for ram mode and show spill warning`() {
        fun baseSession(storageMode: ReplayBufferStorageMode, spilled: Boolean) = ReplaySession(
            key = "bilibili:1001",
            platform = PlatformId.BILIBILI,
            roomInput = "1001",
            roomId = "1001",
            phase = ReplayPhase.BUFFERING,
            targetWindowSeconds = 120,
            bufferedMillis = 60_000L,
            bufferBytes = 128L * 1024 * 1024,
            kbps = 6000,
            storageMode = storageMode,
            ramSpilledToDisk = spilled,
        )

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(340, 480), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    Box(Modifier.width(300.dp).background(AppleColors.CardBackground).padding(12.dp)) {
                        MonitorReplayControls(
                            replaySession = baseSession(ReplayBufferStorageMode.DISK, spilled = false),
                            liveMode = LiveTriggerMode.INSTANT_REPLAY,
                            hotkeyLabel = null,
                            isReplayPinned = false,
                            allowReplayPulse = false,
                            onAction = {},
                        )
                    }
                }
            }.use { scene ->
                scene.settle()
                val texts = scene.allTexts()
                assertTrue("DISK mode must show 缓存占用", texts.any { it == "缓存占用" })
                assertFalse("DISK mode must not show 内存占用", texts.any { it == "内存占用" })
                assertFalse("DISK mode must not show RAM spill notice", scene.hasTag("monitor-replay-ram-spilled-notice"))
            }
        }

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(340, 480), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    Box(Modifier.width(300.dp).background(AppleColors.CardBackground).padding(12.dp)) {
                        MonitorReplayControls(
                            replaySession = baseSession(ReplayBufferStorageMode.RAM, spilled = true),
                            liveMode = LiveTriggerMode.INSTANT_REPLAY,
                            hotkeyLabel = null,
                            isReplayPinned = false,
                            allowReplayPulse = false,
                            onAction = {},
                        )
                    }
                }
            }.use { scene ->
                scene.settle()
                val texts = scene.allTexts()
                assertTrue("RAM mode must show 内存占用", texts.any { it == "内存占用" })
                assertFalse("RAM mode must not show 缓存占用", texts.any { it == "缓存占用" })
                assertTrue("Spilled RAM session must show amber warning notice", scene.hasTag("monitor-replay-ram-spilled-notice"))
                val noticeText = "内存接近本机安全上限，部分画面已自动回落磁盘保护"
                scene.assertNoTextClipping(noticeText, singleLine = false, context = "monitor-replay-ram-spilled")
            }
        }
    }

    @Test
    fun `replay shared surge settings stay accessible when global default is off but a replay room forces auto save on`() {
        val forcedReplayStreamer = Streamer(
            id = "bilibili:1001",
            platform = PlatformId.BILIBILI,
            roomInput = "1001",
            roomId = "1001",
            displayName = "单独强开回放直播间",
            liveMode = LiveTriggerMode.INSTANT_REPLAY,
            replayAutoSaveOnSurge = SWITCH_ON,
        )
        listOf(false, true).forEach { dark ->
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1060, 1520), 1f) {
                    LiveRecDesktopTheme(isDark = dark) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            SettingsScreen(
                                onOpenUsage = {},
                                configFlow = MutableStateFlow(MonitorConfig(replayAutoSaveOnDanmakuSurge = false)),
                                streamersFlow = MutableStateFlow(listOf(forcedReplayStreamer)),
                            )
                        }
                    }
                }.use { scene ->
                    scene.settle()
                    assertTrue(
                        "Per-room forced-on note must show when global default is off (dark=$dark)",
                        scene.hasTag("settings-replay-surge-per-room-note"),
                    )
                    val noteText = "全局默认已关闭，以下共享参数当前仅对 1 个单独开启自动抓拍的直播间生效"
                    assertTrue(
                        "Note text must report 1 room (dark=$dark)",
                        scene.allTexts().any { it == noteText },
                    )
                    scene.assertNoTextClipping(noteText, singleLine = false, context = "settings-per-room-note-$dark")
                    assertTrue(
                        "Surge pre-dropdown must remain visible for forced-on replay room (dark=$dark)",
                        scene.hasTag("settings-replay-surge-pre-dropdown"),
                    )
                    assertTrue(
                        "Surge post-dropdown must remain visible for forced-on replay room (dark=$dark)",
                        scene.hasTag("settings-replay-surge-post-dropdown"),
                    )
                    assertTrue(
                        "Surge default threshold toggle must remain visible for forced-on replay room (dark=$dark)",
                        scene.hasTag("settings-replay-surge-default-toggle"),
                    )
                    val collapsedTexts = scene.allTexts()
                    assertTrue(
                        "Card 4 collapsed summary must include surge assistance count when room forces auto-save on (dark=$dark)",
                        collapsedTexts.any { it.contains("智能辅助") && it.contains("防重复间隔") },
                    )
                    scene.clickTag("settings-replay-advanced-toggle")
                    scene.settle()
                    listOf(
                        "settings-replay-surge-smart-scoring",
                        "settings-replay-surge-bitrate-lag",
                        "settings-replay-surge-auto-bookmarks",
                        "settings-replay-surge-cooldown",
                        "settings-replay-manual-incremental",
                    ).forEach { tag ->
                        assertTrue(
                            "Card 4 control '$tag' must remain visible when replay room forces auto-save on (dark=$dark)",
                            scene.hasTag(tag),
                        )
                    }
                }
            }
        }

        // 非即时回放（例如全程录制）主播即使保留了 SWITCH_ON 历史字段，也不应触发共享激增设置露出（覆盖深浅双主题）
        val fullRecordStreamer = Streamer(
            id = "bilibili:1002",
            platform = PlatformId.BILIBILI,
            roomInput = "1002",
            roomId = "1002",
            displayName = "全程录制主播",
            liveMode = LiveTriggerMode.FULL_RECORD,
            replayAutoSaveOnSurge = SWITCH_ON,
        )
        listOf(false, true).forEach { dark ->
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1060, 1520), 1f) {
                    LiveRecDesktopTheme(isDark = dark) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            SettingsScreen(
                                onOpenUsage = {},
                                configFlow = MutableStateFlow(MonitorConfig(replayAutoSaveOnDanmakuSurge = false)),
                                streamersFlow = MutableStateFlow(listOf(fullRecordStreamer)),
                            )
                        }
                    }
                }.use { scene ->
                    scene.settle()
                    listOf(
                        "settings-replay-surge-per-room-note",
                        "settings-replay-surge-pre-dropdown",
                        "settings-replay-surge-post-dropdown",
                        "settings-replay-surge-default-toggle",
                    ).forEach { tag ->
                        assertFalse(
                            "FULL_RECORD room must keep '$tag' hidden when global auto-save is off (dark=$dark)",
                            scene.hasTag(tag),
                        )
                    }
                    val collapsedTexts = scene.allTexts()
                    assertTrue(
                        "FULL_RECORD summary must show manual incremental state (dark=$dark)",
                        collapsedTexts.any { it.contains("手动连存自动接续已开启") },
                    )
                    assertFalse(
                        "FULL_RECORD summary must not mention surge smart assistance (dark=$dark)",
                        collapsedTexts.any { it.contains("智能辅助") },
                    )
                    scene.clickTag("settings-replay-advanced-toggle")
                    scene.settle()
                    listOf(
                        "settings-replay-surge-smart-scoring",
                        "settings-replay-surge-bitrate-lag",
                        "settings-replay-surge-auto-bookmarks",
                        "settings-replay-surge-cooldown",
                    ).forEach { tag ->
                        assertFalse(
                            "FULL_RECORD room must keep surge control '$tag' hidden when global auto-save is off (dark=$dark)",
                            scene.hasTag(tag),
                        )
                    }
                    assertTrue(
                        "Manual incremental switch must still be shown (dark=$dark)",
                        scene.hasTag("settings-replay-manual-incremental"),
                    )
                }
            }
        }
    }

    private fun TypographyScene.settle(rounds: Int = 3) {
        repeat(rounds) { render() }
    }

    private fun TypographyScene.hasTag(tag: String): Boolean =
        semanticsNodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    private fun TypographyScene.countTag(tag: String): Int =
        semanticsNodes().count { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    private fun TypographyScene.nodeWithTag(tag: String): SemanticsNode =
        semanticsNodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
            ?: throw AssertionError("Expected semantics node with testTag '$tag'")

    private fun TypographyScene.nodeWithText(text: String): SemanticsNode =
        semanticsNodes().firstOrNull { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text } == text
        } ?: throw AssertionError("Expected semantics node with text '$text'")

    private fun SemanticsNode.subtreeTexts(): List<String> =
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            children.flatMap { it.subtreeTexts() }

    private fun TypographyScene.allTexts(): List<String> =
        semanticsNodes().flatMap { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        }

    private fun TypographyScene.assertNoTextClipping(
        text: String,
        singleLine: Boolean,
        context: String,
    ) {
        val layout = layout(text)
        val diag = "'$text' ($context, size=${layout.size}, lines=${layout.lineCount}, " +
            "overflowH=${layout.didOverflowHeight}, lastLineEnd=${layout.getLineEnd(layout.lineCount - 1)}/${text.length})"
        assertFalse("Height overflow on $diag", layout.didOverflowHeight)
        if (singleLine) {
            assertEquals("Expected single line on $diag", 1, layout.lineCount)
        }
        for (line in 0 until layout.lineCount) {
            assertFalse("Line $line ellipsized on $diag", layout.isLineEllipsized(line))
            assertTrue(
                "Line $line right (${layout.getLineRight(line)}) exceeds width (${layout.size.width}) on $diag",
                layout.getLineRight(line) <= layout.size.width + 1f,
            )
        }
        assertEquals(
            "Text must not truncate characters on $diag",
            text.length,
            layout.getLineEnd(layout.lineCount - 1),
        )
    }

    private fun TypographyScene.clickTag(tag: String) {
        val node = nodeWithTag(tag)
        val onClick = node.config.getOrNull(SemanticsActions.OnClick)
        if (onClick?.action != null) {
            assertTrue("'$tag' must be clickable", onClick.action?.invoke() == true)
            render()
        } else {
            pointerTap(node.boundsInRoot.center)
        }
    }
}
