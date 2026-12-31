package com.liverec.desktop.ui
import com.liverec.desktop.data.localizedTitle

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.ConfigCodec
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.monitor.RoomStatus
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecorderStats
import com.liverec.desktop.recorder.RecordingSession
import com.liverec.desktop.ui.components.AppFeedbackToastHost
import com.liverec.desktop.ui.components.DesktopFeedbackTone
import com.liverec.desktop.ui.components.DesktopTextField
import com.liverec.desktop.ui.components.FeedbackMessage
import com.liverec.desktop.ui.components.LocalIsWindowResizing
import com.liverec.desktop.ui.components.TooltipGroupCoordinator
import com.liverec.desktop.ui.components.WindowResizeFreezeHost
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.appStringsFor
import com.liverec.desktop.ui.screens.MonitorWorkbench
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import javax.swing.SwingUtilities
import kotlin.math.abs

class Batch1ShellAndI18nTest {

    @Test
    fun `config persists all 9 supported languages and sanitizes unknown values`() {
        assertEquals(9, AppLanguage.entries.size)
        for (lang in AppLanguage.entries) {
            val encoded = ConfigCodec.encodeConfig(MonitorConfig(appLanguage = lang.code))
            val decoded = ConfigCodec.decodeConfig(encoded)
            assertEquals("Round-trip failed for ${lang.code}", lang.code, decoded.appLanguage)

            val strings = appStringsFor(lang)
            assertTrue(strings.appName.isNotBlank())
            for (item in NavItem.entries) {
                assertTrue("${lang.code} missing nav title for $item", item.localizedTitle(strings).isNotBlank())
            }
            assertTrue(strings.onboardingCta.isNotBlank())
            assertTrue(strings.dropHintsEditor.size == 3)
        }

        val unknownJson = ConfigCodec.encodeConfig(MonitorConfig()).apply {
            put("appLanguage", "xx-UNKNOWN")
        }
        assertEquals(MonitorConfig.DEFAULT_APP_LANGUAGE, ConfigCodec.decodeConfig(unknownJson).appLanguage)
    }

    @Test
    fun `tooltip group coordinator enforces initial delay and zero-delay adjacent switch`() {
        TooltipGroupCoordinator.resetForTest()
        try {
            var now = 10_000L
            TooltipGroupCoordinator.clockMillis = { now }

            assertEquals(TooltipGroupCoordinator.INITIAL_DELAY_MS, TooltipGroupCoordinator.delayMillisForOpen())
            TooltipGroupCoordinator.markClosed(now)

            now += 150L
            assertEquals("Adjacent hover within 320ms must open instantly", 0L, TooltipGroupCoordinator.delayMillisForOpen())

            now += TooltipGroupCoordinator.INSTANT_WINDOW_MS + 50L
            assertEquals(
                "Hover after cooldown window must restore initial delay",
                TooltipGroupCoordinator.INITIAL_DELAY_MS,
                TooltipGroupCoordinator.delayMillisForOpen(),
            )
        } finally {
            TooltipGroupCoordinator.resetForTest()
        }
    }

    @Test
    fun `desktop text field keeps zero pixel text displacement when focused`() {
        SwingUtilities.invokeAndWait {
            var textValue by mutableStateOf("21452505")
            TypographyScene(IntSize(440, 160), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    Box(Modifier.fillMaxSize().background(AppleColors.CardBackground).padding(20.dp)) {
                        DesktopTextField(
                            value = textValue,
                            onValueChange = { textValue = it },
                            label = "房间号",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                val textNodeBefore = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.EditableText)?.text == "21452505"
                }
                val beforeBounds = textNodeBefore.boundsInRoot

                scene.pointerTap(Offset(beforeBounds.left + 20f, (beforeBounds.top + beforeBounds.bottom) * 0.5f))
                val textNodeAfter = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.EditableText)?.text == "21452505"
                }
                val afterBounds = textNodeAfter.boundsInRoot

                assertTrue(
                    "Focused field must be marked focused",
                    textNodeAfter.config.getOrNull(SemanticsProperties.Focused) == true,
                )
                assertTrue(
                    "Text box must not shift horizontally on focus (before=$beforeBounds, after=$afterBounds)",
                    abs(beforeBounds.left - afterBounds.left) < 0.01f &&
                        abs(beforeBounds.right - afterBounds.right) < 0.01f,
                )
                assertTrue(
                    "Text box must not shift vertically on focus (before=$beforeBounds, after=$afterBounds)",
                    abs(beforeBounds.top - afterBounds.top) < 0.01f &&
                        abs(beforeBounds.bottom - afterBounds.bottom) < 0.01f,
                )
            }
        }
    }

    @Test
    fun `onboarding cta stays visible inside 980x640 viewport without scrolling`() {
        for (dark in listOf(false, true)) {
            SwingUtilities.invokeAndWait {
                var doneClicks = 0
                TypographyScene(IntSize(980, 640), 1f) {
                    LiveRecDesktopTheme(isDark = dark) {
                        OnboardingScreen(onDone = { doneClicks++ })
                    }
                }.use { scene ->
                    scene.render()
                    val ctaNode = scene.semanticsNodes().firstOrNull {
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { t -> t.text == "我知道了，开始使用" }
                    }
                    assertNotNull("Onboarding CTA must render", ctaNode)
                    val bounds = ctaNode!!.boundsInRoot
                    assertTrue(
                        "CTA button must stay inside 980x640 without scrolling (bounds=$bounds)",
                        bounds.top >= 0f && bounds.bottom <= 640f && bounds.height > 20f,
                    )
                    scene.click("我知道了，开始使用")
                    assertEquals(1, doneClicks)
                    scene.capture(if (dark) "batch1-onboarding-980x640-dark.png" else "batch1-onboarding-980x640-light.png")
                }
            }
        }
    }

    @Test
    fun `semantic info text meets WCAG AA contrast on card and sidebar in both themes`() {
        fun luminance(c: Color): Double {
            fun ch(v: Float): Double = if (v <= 0.04045f) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
            return 0.2126 * ch(c.red) + 0.7152 * ch(c.green) + 0.0722 * ch(c.blue)
        }
        fun ratio(a: Color, b: Color): Double {
            val l1 = luminance(a)
            val l2 = luminance(b)
            return (maxOf(l1, l2) + 0.05) / (minOf(l1, l2) + 0.05)
        }

        for (dark in listOf(false, true)) {
            var cardRatio = 0.0
            var sidebarRatio = 0.0
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1, 1), 1f) {
                    LiveRecDesktopTheme(dark) {
                        val ink = AppleColors.InfoText
                        val card = AppleColors.CardBackground
                        val sidebar = AppleColors.SidebarBackground.compositeOver(AppleColors.WindowBackground)
                        SideEffect {
                            cardRatio = ratio(ink, card)
                            sidebarRatio = ratio(ink, sidebar)
                        }
                    }
                }.use { it.render() }
            }
            assertTrue(
                "dark=$dark InfoText card contrast=${String.format(Locale.ROOT, "%.2f", cardRatio)}:1",
                cardRatio >= 4.5,
            )
            assertTrue(
                "dark=$dark InfoText sidebar contrast=${String.format(Locale.ROOT, "%.2f", sidebarRatio)}:1",
                sidebarRatio >= 4.5,
            )
        }
    }

    @Test
    fun `renders multilingual shell and opaque toast previews for visual inspection`() {
        val sampleLanguages = listOf(
            AppLanguage.ZH_CN,
            AppLanguage.ZH_TW,
            AppLanguage.EN,
            AppLanguage.JA,
            AppLanguage.KO,
            AppLanguage.ES,
            AppLanguage.FR,
            AppLanguage.DE,
            AppLanguage.RU,
        )
        val streamers = listOf(
            Streamer("s1", PlatformId.BILIBILI, "21452505", "21452505", "晚安星野"),
            Streamer("s2", PlatformId.DOUYIN, "88401293", "88401293", "林间小鹿鹿", autoRecord = false),
        )
        val statuses = mapOf(
            "s1" to RoomStatus("s1", MonitorPhase.RECORDING),
            "s2" to RoomStatus("s2", MonitorPhase.WATCH_ONLY),
        )
        val sessions = listOf(
            RecordingSession(
                key = streamers[0].sessionKey,
                platform = streamers[0].platform,
                roomInput = streamers[0].roomInput,
                phase = Phase.RECORDING,
                qualityLabel = "原画",
                stats = RecorderStats(outputDurationMillis = 3_620_000L, kbps = 6800, bytesTotal = 2_400_000_000L),
            ),
        )
        val directory = mapOf(
            streamers[0].sessionKey to RoomDirectory.Entry("深夜杂谈 · 1080P", "晚安星野", fetchedAtMillis = System.currentTimeMillis()),
        )

        for (lang in sampleLanguages) {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1160, 720), 1f) {
                    LiveRecDesktopTheme(isDark = true, language = lang) {
                        Row(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            MacSidebar(
                                selected = NavItem.MONITOR,
                                onSelect = {},
                                liveBadge = 2,
                                recordingBadge = 1,
                                convertingBadge = 1,
                                isMonitoring = true,
                                totalKbps = 6800,
                                diskFreeBytes = 399_200_000_000L,
                                diskTotalBytes = 1_000_000_000_000L,
                                diskRootPath = "E:\\Recordings",
                                isLowDisk = false,
                                isDark = true,
                                modifier = Modifier.width(196.dp).fillMaxHeight(),
                            )
                            Box(Modifier.width(0.8.dp).fillMaxHeight().background(AppleColors.HairlineBorder))
                            Box(Modifier.weight(1f).fillMaxHeight()) {
                                MonitorWorkbench(
                                    streamers = streamers,
                                    statuses = statuses,
                                    activeSessions = sessions,
                                    directory = directory,
                                    config = MonitorConfig(),
                                    isMonitoring = true,
                                    allowRecordingPulse = false,
                                    onAdd = {},
                                    onBatchCheck = {},
                                    onManualRecord = {},
                                    onSniffer = {},
                                    onToggleScheduling = {},
                                    onRoomAction = { _, _ -> },
                                    onOpenSettings = {},
                                    wideThreshold = 820.dp,
                                )
                            }
                        }
                    }
                }.use { scene ->
                    scene.render()
                    val strings = appStringsFor(lang)
                    val nodes = scene.semanticsNodes()
                    for (item in NavItem.entries) {
                        val title = item.localizedTitle(strings)
                        val navNode = nodes.firstOrNull { node ->
                            node.boundsInRoot.right <= 200f &&
                                node.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text == title &&
                                node.config.getOrNull(SemanticsActions.GetTextLayoutResult) != null
                        }
                        assertNotNull("Nav item '$title' for ${lang.code} must render inside sidebar", navNode)
                        val layouts = mutableListOf<TextLayoutResult>()
                        navNode!!.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
                        assertTrue("Nav item '$title' for ${lang.code} must expose text layout", layouts.isNotEmpty())
                        assertFalse(
                            "Nav item '$title' for ${lang.code} must not truncate visually",
                            layouts.first().hasVisualOverflow,
                        )
                    }
                    scene.capture("batch1-shell-${lang.code}-dark.png")
                }
            }
        }

        // 专门验证 Toast 在高对比底图文字上方不透明防穿底效果
        for (dark in listOf(false, true)) {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(760, 220), 1f) {
                    LiveRecDesktopTheme(isDark = dark) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground).padding(20.dp)) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                repeat(4) { idx ->
                                    Text(
                                        "底层高干扰参考文字 #$idx：如果 Toast 底板半透明穿底，这排文字会直接透过去污染提示文本可读性！",
                                        fontSize = 14.sp,
                                        color = AppleColors.LabelPrimary,
                                    )
                                }
                            }
                            Column(
                                modifier = Modifier.align(Alignment.BottomCenter),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                AppFeedbackToastHost(
                                    feedback = FeedbackMessage(
                                        DesktopFeedbackTone.Success,
                                        "弹幕激增！已自动保存「晚安星野」3 分 12 秒 高能回放",
                                    ),
                                    onDismiss = {},
                                    actionLabel = "查看录播",
                                    onAction = {},
                                    outerPaddingVertical = 0.dp,
                                )
                                AppFeedbackToastHost(
                                    feedback = FeedbackMessage(
                                        DesktopFeedbackTone.Warning,
                                        "磁盘剩余空间低于 10 GB，建议及时清理旧场次",
                                    ),
                                    onDismiss = {},
                                    outerPaddingVertical = 0.dp,
                                )
                            }
                        }
                    }
                }.use { scene ->
                    scene.render()
                    scene.capture(if (dark) "batch1-toast-opaque-dark.png" else "batch1-toast-opaque-light.png")
                }
            }
        }
    }

    @Test
    fun `window resize freeze host ignores first layout and settles back to false after resize stops`() {
        var targetWidth by mutableStateOf(400.dp)
        var observedResizing = true
        lateinit var scene: TypographyScene
        SwingUtilities.invokeAndWait {
            scene = TypographyScene(IntSize(900, 400), 1f) {
                WindowResizeFreezeHost(
                    modifier = Modifier.size(targetWidth, 240.dp),
                    settleDelayMs = 80L,
                ) {
                    val resizing = LocalIsWindowResizing.current
                    SideEffect { observedResizing = resizing }
                }
            }
            scene.render()
        }
        try {
            assertFalse("First layout must not mark window as resizing", observedResizing)

            SwingUtilities.invokeAndWait {
                targetWidth = 640.dp
                scene.render()
                scene.render()
            }
            assertTrue("Size change after first layout must activate LocalIsWindowResizing", observedResizing)

            val deadline = System.nanoTime() + 1_500_000_000L
            while (observedResizing && System.nanoTime() < deadline) {
                Thread.sleep(25L)
                SwingUtilities.invokeAndWait { scene.render() }
            }
            assertFalse("LocalIsWindowResizing must settle back to false after settleDelayMs", observedResizing)
        } finally {
            SwingUtilities.invokeAndWait { scene.close() }
        }
    }
}
