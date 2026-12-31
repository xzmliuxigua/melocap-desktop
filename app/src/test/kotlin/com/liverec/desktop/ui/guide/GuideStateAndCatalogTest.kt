package com.liverec.desktop.ui.guide

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.liverec.desktop.danmaku.GiftMarkers
import com.liverec.desktop.data.ConfigTransfer
import com.liverec.desktop.data.MarkerSource
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.MonitorStore
import com.liverec.desktop.editing.SpeechCutEntry
import com.liverec.desktop.editing.SpeechCutOptions
import com.liverec.desktop.editing.buildSpeechCutDocument
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GuideStateAndCatalogTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val nonZhCnLanguages = AppLanguage.entries.filter { it != AppLanguage.ZH_CN }
    private val nonCjkLanguages = setOf(
        AppLanguage.EN,
        AppLanguage.KO,
        AppLanguage.ES,
        AppLanguage.FR,
        AppLanguage.DE,
        AppLanguage.RU,
    )
    private val placeholderRegex = Regex("""\{(\d+)\}""")
    private val hanRegex = Regex("""[\u4e00-\u9fff]""")

    @Test
    fun `shouldShowOverviewTour enforces first-launch boundary matrix`() {
        assertFalse(shouldShowOverviewTour(onboardingSeenAtMillis = 0L, overviewTourSeenAtMillis = 0L))
        assertTrue(shouldShowOverviewTour(onboardingSeenAtMillis = 1_700_000_000_000L, overviewTourSeenAtMillis = 0L))
        assertFalse(shouldShowOverviewTour(onboardingSeenAtMillis = 1_700_000_000_000L, overviewTourSeenAtMillis = 1_700_000_000_500L))
        assertTrue(shouldShowOverviewTour(onboardingSeenAtMillis = 1_700_000_000_000L, overviewTourSeenAtMillis = -1L))
        assertFalse(shouldShowOverviewTour(onboardingSeenAtMillis = -1L, overviewTourSeenAtMillis = 0L))
    }

    @Test
    fun `fresh install transitions from onboarding to overview tour once and persists completed tours`() = runBlocking {
        val file = File(tempFolder.newFolder("fresh"), "monitor.json")
        val store = MonitorStore(file)
        assertEquals(0L, store.onboardingSeenAtMillis.value)
        assertEquals(0L, store.overviewTourSeenAtMillis.value)
        assertFalse(shouldShowOverviewTour(store.onboardingSeenAtMillis.value, store.overviewTourSeenAtMillis.value))

        store.markOnboardingSeen(1_700_000_000_000L)
        store.flush()
        assertTrue(file.isFile)
        val rawAfterOnboarding = JSONObject(file.readText(Charsets.UTF_8))
        assertTrue("overviewTourSeenAtMillis key must be written explicitly", rawAfterOnboarding.has("overviewTourSeenAtMillis"))
        assertEquals(0L, rawAfterOnboarding.optLong("overviewTourSeenAtMillis", -1L))

        val reloadedFresh = MonitorStore(file)
        assertTrue(
            "Fresh user who accepted disclaimer but has not finished overview tour must still see it",
            shouldShowOverviewTour(reloadedFresh.onboardingSeenAtMillis.value, reloadedFresh.overviewTourSeenAtMillis.value),
        )

        reloadedFresh.markOverviewTourSeen(1_700_000_005_000L)
        reloadedFresh.markGuideTourCompleted(GuideTourId.OVERVIEW.storageKey)
        reloadedFresh.markGuideTourCompleted(GuideTourId.INSTANT_REPLAY.storageKey)
        reloadedFresh.flush()

        val reloadedDone = MonitorStore(file)
        assertFalse(shouldShowOverviewTour(reloadedDone.onboardingSeenAtMillis.value, reloadedDone.overviewTourSeenAtMillis.value))
        assertEquals(
            setOf(GuideTourId.OVERVIEW.storageKey, GuideTourId.INSTANT_REPLAY.storageKey),
            reloadedDone.completedGuideTourIds.value,
        )
    }

    @Test
    fun `legacy upgraded monitor json with onboarding seen does not auto-trigger overview tour`() {
        val file = File(tempFolder.newFolder("legacy"), "monitor.json")
        file.writeText(
            JSONObject()
                .put("version", 1)
                .put("onboardingSeenAtMillis", 1_690_000_000_000L)
                .put("config", JSONObject())
                .put("streamers", org.json.JSONArray())
                .toString(2),
            Charsets.UTF_8,
        )
        val store = MonitorStore(file)
        assertTrue(store.overviewTourSeenAtMillis.value > 0L)
        assertFalse(shouldShowOverviewTour(store.onboardingSeenAtMillis.value, store.overviewTourSeenAtMillis.value))
        assertTrue(store.completedGuideTourIds.value.isEmpty())
    }

    @Test
    fun `cross-device config export does not leak local guide state`() {
        val exported = ConfigTransfer.export(MonitorConfig(), emptyList(), 1_700_000_000_000L)
        assertFalse(exported.contains("overviewTourSeenAtMillis"))
        assertFalse(exported.contains("completedGuideTourIds"))
    }

    @Test
    fun `guide controller handles start next previous dismiss finish and directions`() {
        val navLog = mutableListOf<GuideDestination>()
        var overviewDismissCount = 0
        val completed = mutableListOf<GuideTourId>()
        val ended = mutableListOf<GuideTourId>()
        var openedHubCount = 0

        val controller = GuideController(
            onNavigate = { navLog += it },
            onOverviewDismissed = { overviewDismissCount++ },
            onTourCompleted = { completed += it },
            onOpenHubAfterFinish = { openedHubCount++ },
            onTourEnded = { ended += it },
        )

        assertFalse(controller.isActive)
        controller.start(GuideTourId.OVERVIEW, GuideStartSource.AUTO_FIRST_LAUNCH)
        assertTrue(controller.isActive)
        assertEquals(0, controller.stepIndex)
        assertEquals(1, controller.stepDirection)
        assertTrue(controller.isFirstStep)
        assertFalse(controller.isLastStep)

        controller.next()
        assertEquals(1, controller.stepIndex)
        assertEquals(1, controller.stepDirection)
        controller.previous()
        assertEquals(0, controller.stepIndex)
        assertEquals(-1, controller.stepDirection)

        // Direct step jumping: forward, backward, same index no-op, out-of-bounds no-op
        controller.jumpToStep(4)
        assertEquals(4, controller.stepIndex)
        assertEquals(1, controller.stepDirection)
        controller.jumpToStep(2)
        assertEquals(2, controller.stepIndex)
        assertEquals(-1, controller.stepDirection)
        controller.jumpToStep(2)
        assertEquals(2, controller.stepIndex)
        assertEquals(-1, controller.stepDirection)
        controller.jumpToStep(-1)
        assertEquals(2, controller.stepIndex)
        controller.jumpToStep(999)
        assertEquals(2, controller.stepIndex)

        controller.dismiss()
        assertFalse(controller.isActive)
        assertEquals(1, overviewDismissCount)
        assertTrue(completed.isEmpty())
        assertEquals(listOf(GuideTourId.OVERVIEW), ended)

        controller.start(GuideTourId.MULTIVIEW, GuideStartSource.SETTINGS_HUB)
        val steps = GuideCatalog.tourById(GuideTourId.MULTIVIEW).steps
        repeat(steps.size - 1) { controller.next() }
        assertTrue(controller.isLastStep)
        controller.finish(returnToHub = true)
        assertFalse(controller.isActive)
        assertEquals(1, overviewDismissCount)
        assertEquals(listOf(GuideTourId.MULTIVIEW), completed)
        assertEquals(listOf(GuideTourId.OVERVIEW, GuideTourId.MULTIVIEW), ended)
        assertEquals(1, openedHubCount)
        assertTrue(navLog.isNotEmpty())
    }

    @Test
    fun `catalog contains 1 auto overview tour plus 14 detailed feature tours with complete translations`() {
        assertTrue(GuideCatalog.overviewTour.isAutoOverview)
        assertEquals(8, GuideCatalog.overviewTour.steps.size)
        assertEquals(14, GuideCatalog.featureTours.size)
        assertEquals(4, GuideCategory.entries.size)
        assertTrue(GuideCatalog.featureTours.none { it.isAutoOverview })
        assertTrue(GuideCatalog.featureTours.all { it.category != null && it.steps.size >= 5 })

        val seenStepIds = HashSet<String>()
        val keys = LinkedHashSet<String>()
        keys += "第 {0} 步：{1}"
        GuideCategory.entries.forEach { keys += it.titleKey }
        GuideCatalog.allTours.forEach { tour ->
            keys += tour.titleKey
            keys += tour.summaryKey
            tour.steps.forEach { step ->
                assertTrue("Duplicate step id: ${step.id}", seenStepIds.add(step.id))
                keys += step.titleKey
                keys += step.descriptionKey
                step.tipKey?.let { keys += it }
            }
        }

        I18nCatalog.clearCacheForTest()
        val problems = mutableListOf<String>()
        for (lang in nonZhCnLanguages) {
            val table = I18nCatalog.tableFor(lang)
            for (k in keys) {
                val localized = table[k]
                if (localized.isNullOrEmpty()) {
                    problems += "[${lang.code}] missing guide key: $k"
                    continue
                }
                val expectedPh = placeholderRegex.findAll(k).map { it.groupValues[1] }.sorted().toList()
                val actualPh = placeholderRegex.findAll(localized).map { it.groupValues[1] }.sorted().toList()
                if (expectedPh != actualPh) {
                    problems += "[${lang.code}] placeholder mismatch for '$k' -> '$localized'"
                }
                if (lang in nonCjkLanguages && hanRegex.containsMatchIn(localized)) {
                    problems += "[${lang.code}] Han character leaked in '$k' -> '$localized'"
                }
            }
        }
        assertTrue("Guide catalog i18n issues:\n" + problems.take(25).joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun `player and clip editor tours enter real demo screens and spotlight real anchors`() {
        val playerSteps = GuideCatalog.tourById(GuideTourId.PLAYER_DEEP_DIVE).steps
        assertEquals(6, playerSteps.size)
        assertTrue(playerSteps.all { it.destination.demoMode == GuideDemoMode.PLAYER })
        assertTrue(playerSteps.all { it.targetAnchor?.name?.startsWith("PLAYER_") == true })

        val editorSteps = GuideCatalog.tourById(GuideTourId.CLIP_EDITOR_WORKBENCH).steps
        assertEquals(6, editorSteps.size)
        assertTrue(editorSteps.all { it.destination.demoMode == GuideDemoMode.CLIP_EDITOR })
        assertTrue(editorSteps.all { it.targetAnchor?.name?.startsWith("EDITOR_") == true })
    }

    @Test
    fun `demo fixtures populate real danmaku gift highlights bookmarks and speech cut entries`() {
        val player = GuideDemoFixtures.createDemoPlayerSession(AppLanguage.ZH_CN)
        val editor = GuideDemoFixtures.createDemoEditorSession(AppLanguage.ZH_CN)
        val backdrop = GuideDemoFixtures.demoBackdropBitmap()

        assertEquals(960, backdrop.width)
        assertEquals(540, backdrop.height)
        assertTrue(GiftMarkers.extractMarkers(player.danmaku, player.durationMillis, player.platform).size >= 2)
        assertTrue(player.bookmarks.size >= 3)
        assertTrue(player.bookmarks.any { it.source == MarkerSource.AUTO_PEAK })

        assertTrue(editor.giftMarkers.size >= 2)
        assertEquals(3, editor.project.segments.size)
        val doc = buildSpeechCutDocument(editor.subtitles, editor.project.durationMillis, SpeechCutOptions())
        assertTrue("Demo subtitles must include silence pause pill", doc.entries.any { it is SpeechCutEntry.Pause })
        assertTrue(
            "Demo subtitles must include filler utterance",
            doc.entries.any { it is SpeechCutEntry.Utterance && it.isFiller },
        )
        assertTrue(
            "Demo subtitles must include repeated adjacent utterance",
            doc.entries.any { it is SpeechCutEntry.Utterance && it.isRepeat },
        )
    }

    @Test
    fun `coachmark placement stays clamped inside 980x640 viewport for all target positions`() {
        val viewport = Size(980f, 640f)
        val card = Size(360f, 220f)
        val margin = 18f
        val gap = 16f

        val targets = listOf(
            null,
            Rect(20f, 20f, 120f, 64f),       // top-left corner
            Rect(840f, 12f, 968f, 52f),      // top-right corner
            Rect(16f, 560f, 180f, 628f),     // bottom-left corner
            Rect(780f, 560f, 968f, 628f),    // bottom-right corner
            Rect(320f, 240f, 660f, 400f),    // centered large card
            Rect(10f, 10f, 970f, 630f),      // almost full viewport
        )

        for (target in targets) {
            for (preferred in CoachmarkPlacement.entries) {
                val res = computeCoachmarkPlacement(viewport, card, target, preferred, margin, gap)
                assertTrue(
                    "Card left out of bounds: ${res.cardTopLeft} for target=$target preferred=$preferred",
                    res.cardTopLeft.x >= margin - 0.5f && res.cardTopLeft.x + card.width <= viewport.width - margin + 0.5f,
                )
                assertTrue(
                    "Card top out of bounds: ${res.cardTopLeft} for target=$target preferred=$preferred",
                    res.cardTopLeft.y >= margin - 0.5f && res.cardTopLeft.y + card.height <= viewport.height - margin + 0.5f,
                )
                if (target == null) {
                    assertEquals(CoachmarkPlacement.CENTER, res.resolvedPlacement)
                    assertNull(res.pointerAnchorOffset)
                } else if (res.resolvedPlacement != CoachmarkPlacement.CENTER) {
                    assertNotNull(res.pointerAnchorOffset)
                }
            }
        }
    }
}
