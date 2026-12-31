package com.liverec.desktop.ui.guide

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.MonitorStore
import com.liverec.desktop.editing.EditingStorage
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.components.LocalModalBlurTracker
import com.liverec.desktop.ui.components.ModalBlurTracker
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.player.PlayerScreen
import com.liverec.desktop.ui.screens.ClipEditorScreen
import com.liverec.desktop.ui.screens.SettingsScreen
import com.liverec.desktop.ui.screens.SettingsTab
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.swing.SwingUtilities

class GuideOverlayUiTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun withIsolatedMonitorStore(block: (File) -> Unit) {
        val hostStoreField = MonitorHost::class.java.getDeclaredField("_store").apply { isAccessible = true }
        val storageRootField = RecordingStorage::class.java.getDeclaredField("customRoot").apply { isAccessible = true }
        val previousStore = hostStoreField.get(MonitorHost)
        val previousRoot = storageRootField.get(RecordingStorage)

        val isolatedDir = tempFolder.newFolder("guide-isolated-store")
        val recordingsDir = File(isolatedDir, "recordings").apply { mkdirs() }
        val isolatedStore = MonitorStore(File(isolatedDir, "monitor.json"))
        isolatedStore.updateConfig {
            it.copy(recordingRootPath = recordingsDir.absolutePath)
        }
        runBlocking { isolatedStore.flush() }
        hostStoreField.set(MonitorHost, isolatedStore)
        RecordingStorage.setRootDirectory(recordingsDir)
        try {
            block(recordingsDir)
        } finally {
            runBlocking { isolatedStore.flush() }
            hostStoreField.set(MonitorHost, previousStore)
            storageRootField.set(RecordingStorage, previousRoot)
        }
    }

    private fun TypographyScene.settle(frames: Int = 8) {
        repeat(frames) { render() }
    }

    private fun TypographyScene.hasTag(tag: String): Boolean =
        semanticsNodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    private fun TypographyScene.nodeWithTag(tag: String): SemanticsNode =
        semanticsNodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
            ?: error("Node with testTag='$tag' not found. All texts=${allTexts().take(30)}")

    private fun TypographyScene.clickTag(tag: String) {
        val node = nodeWithTag(tag)
        val action = node.config.getOrNull(SemanticsActions.OnClick)
            ?: node.children.firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.OnClick) }
            ?: error("Node with testTag='$tag' is not clickable")
        assertTrue("Node with testTag='$tag' click failed", action.action?.invoke() == true)
        render()
    }

    private fun TypographyScene.setTextByTag(tag: String, text: String) {
        val node = nodeWithTag(tag)
        val action = node.config.getOrNull(SemanticsActions.SetText)
            ?: node.children.firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.SetText) }
            ?: error("Node with testTag='$tag' does not support SetText")
        assertTrue("Node with testTag='$tag' SetText failed", action.action?.invoke(AnnotatedString(text)) == true)
        render()
    }

    private fun TypographyScene.allTexts(): List<String> =
        semanticsNodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text } }

    @Test
    fun `anchored spotlight tour renders inside 980x640 and steps forward back and finishes`() {
        for (dark in listOf(false, true)) {
            val completed = mutableListOf<GuideTourId>()
            var overviewDismissed = 0

            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(980, 640), 1f) {
                    val registry = remember { GuideAnchorRegistry() }
                    val controller = remember {
                        GuideController(
                            onNavigate = {},
                            onOverviewDismissed = { overviewDismissed++ },
                            onTourCompleted = { completed += it },
                        ).also {
                            it.start(GuideTourId.MULTIVIEW, GuideStartSource.SETTINGS_HUB)
                        }
                    }
                    LiveRecDesktopTheme(dark) {
                        CompositionLocalProvider(LocalGuideAnchorRegistry provides registry) {
                            Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .padding(start = 220.dp, top = 80.dp)
                                        .size(160.dp, 44.dp)
                                        .background(AppleColors.CardBackground)
                                        .guideAnchor(GuideAnchorId.MULTIVIEW_TOP_BAR),
                                ) {
                                    Text("监控室顶栏", Modifier.align(Alignment.Center))
                                }
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .size(480.dp, 260.dp)
                                        .background(AppleColors.CardBackground)
                                        .guideAnchor(GuideAnchorId.MULTIVIEW_CANVAS),
                                )
                                GuideOverlayHost(controller = controller, registry = registry)
                            }
                        }
                    }
                }.use { scene ->
                    scene.settle(12)
                    assertTrue("Overlay must be visible (dark=$dark)", scene.hasTag("guide-overlay-root"))
                    val cardBounds = scene.nodeWithTag("guide-coachmark-card").boundsInRoot
                    assertTrue(
                        "Coachmark card must fit inside 980x640 (bounds=$cardBounds, dark=$dark)",
                        cardBounds.left >= 0f && cardBounds.top >= 0f && cardBounds.right <= 980f && cardBounds.bottom <= 640f,
                    )
                    assertFalse("Previous button hidden on step 1 (dark=$dark)", scene.hasTag("guide-prev-action"))

                    scene.clickTag("guide-primary-action")
                    scene.settle(12)
                    assertTrue("Previous button visible on step 2 (dark=$dark)", scene.hasTag("guide-prev-action"))
                    scene.capture(if (dark) "guide-spotlight-dark.png" else "guide-spotlight-light.png")

                    scene.clickTag("guide-prev-action")
                    scene.settle(12)
                    assertFalse("Previous button hidden after stepping back (dark=$dark)", scene.hasTag("guide-prev-action"))

                    scene.clickTag("guide-step-dot-2")
                    scene.settle(12)
                    assertTrue("Step indicator must jump to 3 / 6 (dark=$dark)", scene.allTexts().any { it == "3 / 6" })
                    assertTrue("Previous button visible after jumping forward (dark=$dark)", scene.hasTag("guide-prev-action"))

                    scene.clickTag("guide-step-dot-5")
                    scene.settle(12)
                    assertTrue("Step indicator must jump to 6 / 6 (dark=$dark)", scene.allTexts().any { it == "6 / 6" })
                    assertTrue(scene.allTexts().any { it == "完成引导" })
                    scene.clickTag("guide-primary-action")
                    scene.settle(12)

                    assertFalse("Overlay should close after finishing (dark=$dark)", scene.hasTag("guide-overlay-root"))
                    assertEquals(listOf(GuideTourId.MULTIVIEW), completed)
                    assertEquals(0, overviewDismissed)
                }
            }
        }
    }

    @Test
    fun `missing target anchor falls back cleanly to centered coachmark at 980x640`() {
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(980, 640), 1f) {
                val registry = remember { GuideAnchorRegistry() }
                val controller = remember {
                    GuideController(
                        onNavigate = {},
                        onOverviewDismissed = {},
                        onTourCompleted = {},
                    ).also {
                        it.start(GuideTourId.OVERVIEW, GuideStartSource.AUTO_FIRST_LAUNCH)
                    }
                }
                LiveRecDesktopTheme(isDark = true) {
                    CompositionLocalProvider(LocalGuideAnchorRegistry provides registry) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            GuideOverlayHost(controller = controller, registry = registry)
                        }
                    }
                }
            }.use { scene ->
                scene.settle(12)
                val cardBounds = scene.nodeWithTag("guide-coachmark-card").boundsInRoot
                assertTrue(
                    "Centered fallback card must stay inside 980x640 (bounds=$cardBounds)",
                    cardBounds.left > 200f && cardBounds.right < 780f && cardBounds.top > 80f && cardBounds.bottom < 560f,
                )
            }
        }
    }

    @Test
    fun `settings top bar opens guide hub dialog and launches chosen tour`() {
        for (dark in listOf(false, true)) {
            val started = mutableListOf<Pair<GuideTourId, GuideStartSource>>()
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(980, 640), 1f) {
                    LiveRecDesktopTheme(dark) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            SettingsScreen(
                                configFlow = MutableStateFlow(MonitorConfig()),
                                streamersFlow = MutableStateFlow(emptyList()),
                                completedGuideTourIds = setOf(GuideTourId.OVERVIEW.storageKey),
                                onStartGuideTour = { id, src -> started += id to src },
                            )
                        }
                    }
                }.use { scene ->
                    scene.settle(10)
                    assertTrue("Settings top bar must expose guide hub trigger", scene.hasTag("settings-open-guide-hub"))
                    scene.clickTag("settings-open-guide-hub")
                    scene.settle(10)
                    assertTrue("Guide hub dialog must open", scene.hasTag("guide-hub-dialog"))
                    scene.capture(if (dark) "guide-hub-dark.png" else "guide-hub-light.png")

                    scene.setTextByTag("guide-hub-search", "视频号")
                    scene.settle(8)
                    assertTrue(
                        "Deep step search must match sniffer_and_channels (dark=$dark)",
                        scene.hasTag("guide-tour-tile-${GuideTourId.SNIFFER_AND_CHANNELS.storageKey}"),
                    )
                    assertFalse(
                        "Search must filter out unrelated danmaku tour (dark=$dark)",
                        scene.hasTag("guide-tour-tile-${GuideTourId.DANMAKU.storageKey}"),
                    )
                    scene.setTextByTag("guide-hub-search", "")
                    scene.settle(8)

                    scene.clickTag("guide-tour-tile-${GuideTourId.DANMAKU.storageKey}")
                    scene.settle(10)
                    assertFalse("Guide hub dialog must close after choosing a tour", scene.hasTag("guide-hub-dialog"))
                    assertEquals(listOf(GuideTourId.DANMAKU to GuideStartSource.SETTINGS_HUB), started)
                }
            }
        }
    }

    @Test
    fun `general settings tab embeds guide hub section with replay overview action`() {
        val started = mutableListOf<Pair<GuideTourId, GuideStartSource>>()
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(980, 960), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                        SettingsScreen(
                            configFlow = MutableStateFlow(MonitorConfig()),
                            streamersFlow = MutableStateFlow(emptyList()),
                            initialTab = SettingsTab.GENERAL,
                            completedGuideTourIds = setOf(GuideTourId.SUBTITLE.storageKey),
                            onStartGuideTour = { id, src -> started += id to src },
                        )
                    }
                }
            }.use { scene ->
                scene.settle(10)
                assertTrue(scene.allTexts().any { it.contains("新手与功能引导") })
                assertTrue(scene.hasTag("guide-replay-overview"))
                scene.clickTag("guide-replay-overview")
                scene.settle(8)
                assertEquals(listOf(GuideTourId.OVERVIEW to GuideStartSource.SETTINGS_HUB), started)
            }
        }
    }

    @Test
    fun `spotlight tracks delayed anchor movement after step start`() {
        SwingUtilities.invokeAndWait {
            var targetTopDp by mutableStateOf(80.dp)
            TypographyScene(IntSize(980, 640), 1f) {
                val registry = remember { GuideAnchorRegistry() }
                val controller = remember {
                    GuideController(
                        onNavigate = {},
                        onOverviewDismissed = {},
                        onTourCompleted = {},
                    ).also {
                        it.start(GuideTourId.MULTIVIEW, GuideStartSource.SETTINGS_HUB)
                    }
                }
                LiveRecDesktopTheme(isDark = true) {
                    CompositionLocalProvider(LocalGuideAnchorRegistry provides registry) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(start = 220.dp, top = targetTopDp)
                                    .size(160.dp, 44.dp)
                                    .background(AppleColors.CardBackground)
                                    .guideAnchor(GuideAnchorId.MULTIVIEW_LAYOUT_PICKER),
                            ) {
                                Text("布局切换", Modifier.align(Alignment.Center))
                            }
                            GuideOverlayHost(controller = controller, registry = registry)
                        }
                    }
                }
            }.use { scene ->
                scene.settle(12)
                val initialBounds = scene.nodeWithTag("guide-coachmark-card").boundsInRoot
                assertTrue(
                    "Card should appear below top anchor at 80dp (bounds=$initialBounds)",
                    initialBounds.top > 120f && initialBounds.bottom <= 640f,
                )

                // Simulate delayed scroll/layout shift relocating the anchor down to 420dp
                targetTopDp = 420.dp
                scene.settle(12)
                val movedBounds = scene.nodeWithTag("guide-coachmark-card").boundsInRoot
                assertTrue(
                    "Card must follow shifted anchor and flip above 420dp inside 980x640 (bounds=$movedBounds)",
                    movedBounds.bottom < 430f && movedBounds.top >= 0f && movedBounds.right <= 980f,
                )
            }
        }
    }

    @Test
    fun `subtitle tour falls back to disabled module anchor when subtitle module is off`() {
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(980, 640), 1f) {
                val registry = remember { GuideAnchorRegistry() }
                val controller = remember {
                    GuideController(
                        onNavigate = {},
                        onOverviewDismissed = {},
                        onTourCompleted = {},
                    ).also {
                        it.start(GuideTourId.SUBTITLE, GuideStartSource.SETTINGS_HUB)
                    }
                }
                LiveRecDesktopTheme(isDark = true) {
                    CompositionLocalProvider(LocalGuideAnchorRegistry provides registry) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(start = 24.dp, top = 40.dp)
                                    .size(220.dp, 88.dp)
                                    .background(AppleColors.CardBackground)
                                    .guideAnchor(GuideAnchorId.SETTINGS_SECTION_SUBTITLE_MAIN),
                            ) {
                                Text("内置字幕模块已卸载关闭", Modifier.align(Alignment.Center))
                            }
                            GuideOverlayHost(controller = controller, registry = registry)
                        }
                    }
                }
            }.use { scene ->
                scene.settle(12)
                val cardBounds = scene.nodeWithTag("guide-coachmark-card").boundsInRoot
                assertTrue(
                    "Card must anchor near top-left fallback instead of centering (bounds=$cardBounds)",
                    cardBounds.left < 180f && cardBounds.top >= 120f && cardBounds.right <= 980f && cardBounds.bottom <= 640f,
                )
            }
        }
    }

    @Test
    fun `player deep dive tour runs inside real demo PlayerScreen at 980x640 without mutating config`() {
        withIsolatedMonitorStore {
            val configBefore = MonitorHost.store.config.value
            val completed = mutableListOf<GuideTourId>()
            val ended = mutableListOf<GuideTourId>()

            SwingUtilities.invokeAndWait {
                val demo = GuideDemoFixtures.createDemoPlayerSession(AppLanguage.ZH_CN)
                TypographyScene(IntSize(980, 640), 1f) {
                    val registry = remember { GuideAnchorRegistry() }
                    val blurTracker = remember { ModalBlurTracker() }
                    val controller = remember {
                        GuideController(
                            onNavigate = {},
                            onOverviewDismissed = {},
                            onTourCompleted = { completed += it },
                            onTourEnded = { ended += it },
                        ).also {
                            it.start(GuideTourId.PLAYER_DEEP_DIVE, GuideStartSource.SETTINGS_HUB)
                        }
                    }
                    val stepDest = controller.currentStep?.destination
                    LiveRecDesktopTheme(isDark = true) {
                        CompositionLocalProvider(
                            LocalGuideAnchorRegistry provides registry,
                            LocalModalBlurTracker provides blurTracker,
                        ) {
                            Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                                PlayerScreen(
                                    files = emptyList(),
                                    sessionDir = null,
                                    title = demo.title,
                                    subtitle = demo.subtitle,
                                    startAtMillis = demo.initialPositionMillis,
                                    allowSubtitleTools = true,
                                    onBack = {},
                                    demoSession = demo,
                                    forceDensityOpen = stepDest?.playerOpenDensity == true,
                                    forceClipBarOpen = stepDest?.playerOpenClipBar == true,
                                )
                                GuideOverlayHost(controller = controller, registry = registry)
                            }
                        }
                    }
                }.use { scene ->
                    scene.settle(12)
                    assertTrue("Real bookmark button must mount inside demo PlayerScreen", scene.hasTag("player-bookmark-button"))
                    assertTrue("Real danmaku toggle must mount inside demo PlayerScreen", scene.hasTag("player-danmaku-toggle"))

                    val totalSteps = GuideCatalog.tourById(GuideTourId.PLAYER_DEEP_DIVE).steps.size
                    repeat(totalSteps) { stepIdx ->
                        val cardBounds = scene.nodeWithTag("guide-coachmark-card").boundsInRoot
                        assertTrue(
                            "Coachmark card must fit inside 980x640 at step ${stepIdx + 1} (bounds=$cardBounds)",
                            cardBounds.left >= 0f && cardBounds.top >= 0f && cardBounds.right <= 980f && cardBounds.bottom <= 640f,
                        )
                        assertTrue(
                            "Player controls must remain visible at step ${stepIdx + 1}",
                            scene.hasTag("player-bookmark-button"),
                        )
                        scene.clickTag("guide-primary-action")
                        scene.settle(12)
                    }
                    assertFalse("Overlay must close after completing demo player tour", scene.hasTag("guide-overlay-root"))
                }
            }

            assertEquals(listOf(GuideTourId.PLAYER_DEEP_DIVE), completed)
            assertEquals(listOf(GuideTourId.PLAYER_DEEP_DIVE), ended)
            assertEquals("Demo player tour must not mutate user config", configBefore, MonitorHost.store.config.value)
        }
    }

    @Test
    fun `clip editor workbench tour runs inside real demo ClipEditorScreen at 980x640 with zero disk writes`() {
        withIsolatedMonitorStore { recordingsDir ->
            val demoDir = File(EditingStorage.projectsRoot(recordingsDir), GuideDemoFixtures.DEMO_EDITOR_PROJECT_ID)
            assertFalse("Precondition: demo project dir must not exist", demoDir.exists())
            val completed = mutableListOf<GuideTourId>()
            val ended = mutableListOf<GuideTourId>()

            SwingUtilities.invokeAndWait {
                val demo = GuideDemoFixtures.createDemoEditorSession(AppLanguage.ZH_CN)
                TypographyScene(IntSize(980, 640), 1f) {
                    val registry = remember { GuideAnchorRegistry() }
                    val blurTracker = remember { ModalBlurTracker() }
                    val controller = remember {
                        GuideController(
                            onNavigate = {},
                            onOverviewDismissed = {},
                            onTourCompleted = { completed += it },
                            onTourEnded = { ended += it },
                        ).also {
                            it.start(GuideTourId.CLIP_EDITOR_WORKBENCH, GuideStartSource.SETTINGS_HUB)
                        }
                    }
                    LiveRecDesktopTheme(isDark = true) {
                        CompositionLocalProvider(
                            LocalGuideAnchorRegistry provides registry,
                            LocalModalBlurTracker provides blurTracker,
                        ) {
                            Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                                ClipEditorScreen(
                                    projectId = demo.projectId,
                                    onBack = {},
                                    demoSession = demo,
                                    guideForceSpeechCut = controller.currentStep?.destination?.editorOpenSpeechCut == true,
                                )
                                GuideOverlayHost(controller = controller, registry = registry)
                            }
                        }
                    }
                }.use { scene ->
                    scene.settle(12)
                    assertTrue("Timeline danmaku strip must mount on frame 0 in demo mode", scene.hasTag("timeline_danmaku_strip"))
                    assertTrue("Timeline gift strip must mount on frame 0 in demo mode", scene.hasTag("timeline_gift_strip"))
                    assertTrue("Shortcut help button must mount in demo ClipEditorScreen", scene.hasTag("btn_shortcut_help"))

                    // Jump directly to Step 4 (Speech Cut)
                    scene.clickTag("guide-step-dot-3")
                    scene.settle(12)
                    val texts = scene.allTexts()
                    assertTrue(
                        "Step 4 must reveal Speech Cut controls (去气口/去水词), texts=${texts.filter { it.contains("去") }.take(10)}",
                        texts.any { it.contains("去气口") } && texts.any { it.contains("去水词") },
                    )
                    val step4Bounds = scene.nodeWithTag("guide-coachmark-card").boundsInRoot
                    assertTrue(
                        "Step 4 coachmark card must stay inside 980x640 (bounds=$step4Bounds)",
                        step4Bounds.left >= 0f && step4Bounds.top >= 0f && step4Bounds.right <= 980f && step4Bounds.bottom <= 640f,
                    )

                    // Finish from Step 6
                    scene.clickTag("guide-step-dot-5")
                    scene.settle(12)
                    scene.clickTag("guide-primary-action")
                    scene.settle(12)
                    assertFalse("Overlay must close after finishing demo editor tour", scene.hasTag("guide-overlay-root"))
                }
            }

            assertEquals(listOf(GuideTourId.CLIP_EDITOR_WORKBENCH), completed)
            assertEquals(listOf(GuideTourId.CLIP_EDITOR_WORKBENCH), ended)
            assertFalse("Demo editor tour must never write __guide_demo_project__ to disk", demoDir.exists())
            val sharedCoversDir = File(EditingStorage.projectsRoot(recordingsDir).parentFile, ".cache/covers")
            assertFalse("Demo editor tour must never create .cache/covers or extract demo covers", sharedCoversDir.exists())
        }
    }
}
