package com.liverec.desktop.ui.i18n

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.editing.ClipExportOptions
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.components.AiHighlightsComingSoon
import com.liverec.desktop.ui.components.LocalWindowChromeActions
import com.liverec.desktop.ui.components.WindowChromeActions
import com.liverec.desktop.ui.components.localizeBuiltInSubtitleMessage
import com.liverec.desktop.ui.components.localizeSnifferBadge
import com.liverec.desktop.ui.components.localizeSnifferDynamicMessage
import com.liverec.desktop.ui.editing.PreviewPanel
import com.liverec.desktop.ui.editing.clipExportBlockingReason
import com.liverec.desktop.ui.editing.localizeEditorSubtitleMessage
import com.liverec.desktop.ui.editing.localizeEditorSubtitleStage
import com.liverec.desktop.ui.editing.localizeFillerReason
import com.liverec.desktop.ui.player.PlayerAdjustSidebar
import com.liverec.desktop.ui.player.PlayerSettingsTab
import com.liverec.desktop.ui.player.localizePlayerControllerText
import com.liverec.desktop.ui.screens.AboutScreen
import com.liverec.desktop.ui.screens.ClipEditorTopBar
import com.liverec.desktop.ui.screens.ConversionWorkbench
import com.liverec.desktop.ui.screens.SettingsScreen
import com.liverec.desktop.ui.screens.SettingsTab
import com.liverec.desktop.ui.screens.UsageScreen
import com.liverec.desktop.ui.screens.usageSections
import com.liverec.desktop.ui.theme.EditorTheme
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.swing.SwingUtilities

class I18nCatalogTest {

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
    fun registeredBundlesLoadAndMatchKeySetsAcrossAll8Languages() {
        I18nCatalog.clearCacheForTest()
        assertTrue(I18nCatalog.REGISTERED_BUNDLES.isNotEmpty())
        for (bundle in I18nCatalog.REGISTERED_BUNDLES) {
            val enBundle = I18nCatalog.loadSingleBundle(bundle, AppLanguage.EN)
            assertNotNull("Missing bundle ${bundle}_en.json", enBundle)
            assertTrue("Empty bundle ${bundle}_en.json", enBundle!!.isNotEmpty())

            for (lang in nonZhCnLanguages) {
                val loaded = I18nCatalog.loadSingleBundle(bundle, lang)
                assertNotNull("Missing bundle ${bundle}_${lang.code}.json", loaded)
                val missing = enBundle.keys - loaded!!.keys
                val extra = loaded.keys - enBundle.keys
                assertTrue(
                    "Bundle $bundle key mismatch for ${lang.code}: missing=${missing.take(5)}, extra=${extra.take(5)}",
                    missing.isEmpty() && extra.isEmpty(),
                )
            }
        }
    }

    @Test
    fun allTrCallSitesInMainSourcesHaveTranslationsInAll8Languages() {
        I18nCatalog.clearCacheForTest()
        val kotlinRoot = locateMainKotlinRoot()
        val keys = scanTrCallSiteKeys(kotlinRoot)
        assertTrue("Expected tr(...) keys under ${kotlinRoot.absolutePath}", keys.isNotEmpty())

        val failures = mutableListOf<String>()
        for (lang in nonZhCnLanguages) {
            val table = I18nCatalog.tableFor(lang)
            for (key in keys) {
                if (table[key].isNullOrEmpty()) {
                    failures += "[${lang.code}] missing key: $key"
                }
            }
        }
        assertTrue(
            "Found ${failures.size} missing i18n keys:\n" + failures.take(25).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun allTranslationsPreservePlaceholdersAndAvoidChineseLeaksInNonCjkLocales() {
        I18nCatalog.clearCacheForTest()
        val issues = mutableListOf<String>()
        for (lang in nonZhCnLanguages) {
            val table = I18nCatalog.tableFor(lang)
            assertTrue("Empty translation table for ${lang.code}", table.isNotEmpty())
            for ((zhKey, localized) in table) {
                val expectedPlaceholders = placeholderRegex.findAll(zhKey).map { it.groupValues[1] }.sorted().toList()
                val actualPlaceholders = placeholderRegex.findAll(localized).map { it.groupValues[1] }.sorted().toList()
                if (expectedPlaceholders != actualPlaceholders) {
                    issues += "[${lang.code}] placeholder mismatch for '$zhKey' -> '$localized'"
                }
                if (lang in nonCjkLanguages && hanRegex.containsMatchIn(localized)) {
                    issues += "[${lang.code}] Han character leaked in '$zhKey' -> '$localized'"
                }
            }
        }
        assertTrue(
            "Found ${issues.size} i18n quality issues:\n" + issues.take(25).joinToString("\n"),
            issues.isEmpty(),
        )
    }

    @Test
    fun formatIsSinglePassAndZhCnIsPassThrough() {
        assertEquals("示例文案", I18nCatalog.tr(AppLanguage.ZH_CN, "示例文案"))
        assertEquals(
            "产物：{1} (2 MB) · 2026",
            I18nCatalog.format(AppLanguage.ZH_CN, "产物：{0} ({1}) · {2}", "{1}", "2 MB", "2026"),
        )
        assertEquals(
            "Output: {1} (2 MB) · 2026",
            I18nCatalog.format(AppLanguage.EN, "产物：{0} ({1}) · {2}", "{1}", "2 MB", "2026"),
        )
    }

    @Test
    fun usageSectionsFullyLocalizedAcrossAll9Languages() {
        val zh = usageSections(AppLanguage.ZH_CN)
        assertEquals(8, zh.size)
        for (lang in nonZhCnLanguages) {
            val localized = usageSections(lang)
            assertEquals(zh.size, localized.size)
            for (i in zh.indices) {
                assertFalse(
                    "[${lang.code}] Usage section $i title stayed Simplified Chinese: ${localized[i].title}",
                    localized[i].title == zh[i].title,
                )
                assertEquals(zh[i].body.size, localized[i].body.size)
                for (j in zh[i].body.indices) {
                    assertFalse(
                        "[${lang.code}] Usage section $i para $j stayed Simplified Chinese",
                        localized[i].body[j] == zh[i].body[j],
                    )
                }
            }
        }
    }

    @Test
    fun coreScreensRenderLocalizedCopyInEnglishAndGerman() {
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1024, 680), 1f) {
                LiveRecDesktopTheme(isDark = true, language = AppLanguage.EN) {
                    ConversionWorkbench(
                        tasks = emptyList(),
                        maxConcurrent = 2,
                        onConcurrencyChange = {},
                        onCancelAll = {},
                        onClearHistory = {},
                        onRemove = {},
                        onCancel = {},
                        onRetry = {},
                        onOpenFolder = {},
                        onPlayOutput = {},
                    )
                }
            }.use { scene ->
                scene.render()
                val texts = collectAllTexts(scene)
                assertTrue("Expected English empty state in ConversionWorkbench: $texts", "No background tasks" in texts)
                assertTrue("Expected English CTA in ConversionWorkbench: $texts", "Open Library" in texts)
            }

            TypographyScene(IntSize(1024, 680), 1f) {
                LiveRecDesktopTheme(isDark = false, language = AppLanguage.DE) {
                    AboutScreen(onOpenUsage = {})
                }
            }.use { scene ->
                scene.render()
                val texts = collectAllTexts(scene)
                assertTrue("Expected German title in AboutScreen: $texts", "Über MeloCap" in texts)
                assertTrue("Expected German update label in AboutScreen: $texts", "Nach Updates suchen" in texts)
            }

            TypographyScene(IntSize(960, 640), 1f) {
                LiveRecDesktopTheme(isDark = true, language = AppLanguage.EN) {
                    UsageScreen(onBack = {})
                }
            }.use { scene ->
                scene.render()
                val texts = collectAllTexts(scene)
                assertTrue("Expected English User Guide title: $texts", "User Guide" in texts)
            }

            TypographyScene(IntSize(640, 420), 1f) {
                LiveRecDesktopTheme(isDark = true, language = AppLanguage.EN) {
                    AiHighlightsComingSoon()
                }
            }.use { scene ->
                scene.render()
                val texts = collectAllTexts(scene)
                assertTrue("Expected English Coming Soon: $texts", "Coming Soon" in texts)
            }
        }
    }

    @Test
    fun playerAdjustSidebarAndControllerTextsLocalizeCleanly() {
        assertEquals("A-B repeat off", localizePlayerControllerText(AppLanguage.EN, "AB 循环已关闭"))
        assertEquals(
            "Bookmarked 01:23 (3 total)",
            localizePlayerControllerText(AppLanguage.EN, "已加标签 01:23（共 3 个）"),
        )
        assertEquals(
            "Unable to decode media stream: seg01.flv",
            localizePlayerControllerText(AppLanguage.EN, "无法解码媒体流：seg01.flv"),
        )

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(420, 760), 1f) {
                LiveRecDesktopTheme(isDark = true, language = AppLanguage.EN) {
                    PlayerAdjustSidebar(
                        danmakuOn = true,
                        danmakuStyle = DanmakuStyleConfig(),
                        danmakuFilter = DanmakuFilterConfig(),
                        onDanmakuOn = {},
                        onDanmakuStyleChange = {},
                        onDanmakuFilterChange = {},
                        onStartChatAdjust = {},
                        giftBannersOn = true,
                        onGiftBannersOn = {},
                        hasGiftBanners = true,
                        superChatOn = true,
                        onSuperChatOn = {},
                        hasSuperChat = true,
                        filteredDanmakuCount = 12,
                        rawDanmakuCount = 20,
                        allowSubtitleTools = true,
                        subtitleEnabled = true,
                        onSubtitleEnabled = {},
                        subtitleStyle = SubtitleStyleConfig(),
                        onSubtitleStyleChange = {},
                        onSaveSubtitleStyle = {},
                        onResetSubtitleDraft = {},
                        subtitleDirty = false,
                        onOpenSubtitleManager = {},
                        activeTab = PlayerSettingsTab.DANMAKU,
                        onActiveTabChange = {},
                        onDismiss = {},
                    )
                }
            }.use { scene ->
                scene.render()
                val texts = collectAllTexts(scene)
                assertTrue("Expected English PlayerAdjustSidebar title: $texts", "Danmaku & Subtitles" in texts)
                assertTrue("Expected English Filters tab: $texts", "Filters" in texts)
                assertTrue("Expected English Subtitles tab: $texts", "Subtitles" in texts)
            }
        }
    }

    @Test
    fun settingsScreenAndSubtitleRuntimeMessagesLocalizeCleanly() {
        val readyEn = localizeBuiltInSubtitleMessage(
            AppLanguage.EN,
            "内置本地语音识别已就绪（引擎：sherpa-onnx-offline.exe · 模型：SenseVoice）",
        )
        assertFalse("Expected English localized subtitle runtime message: $readyEn", hanRegex.containsMatchIn(readyEn))
        assertTrue("Expected runtime name preserved: $readyEn", "sherpa-onnx-offline.exe" in readyEn)

        val phaseDe = localizeBuiltInSubtitleMessage(AppLanguage.DE, "翻译字幕 (2/5)")
        assertFalse("Expected German localized phase: $phaseDe", hanRegex.containsMatchIn(phaseDe))
        assertTrue("Expected progress counters preserved: $phaseDe", "2/5" in phaseDe)

        val cfgFlow = MutableStateFlow(MonitorConfig())
        val streamersFlow = MutableStateFlow(emptyList<com.liverec.desktop.data.Streamer>())
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1080, 720), 1f) {
                LiveRecDesktopTheme(isDark = true, language = AppLanguage.EN) {
                    SettingsScreen(
                        configFlow = cfgFlow,
                        streamersFlow = streamersFlow,
                        initialTab = SettingsTab.RECORDING,
                        onUpdateConfig = {},
                    )
                }
            }.use { scene ->
                scene.render()
                val texts = collectAllTexts(scene)
                assertTrue("Expected English Settings header: $texts", texts.any { it.contains("Settings", ignoreCase = true) })
                assertFalse("Unexpected Chinese tab label in English SettingsScreen: $texts", "录制与并发" in texts)
            }
        }
    }

    @Test
    fun editorAndSnifferComponentsLocalizeCleanly() {
        val stageEn = localizeEditorSubtitleStage(AppLanguage.EN, "提取音频")
        assertFalse("Expected English stage: $stageEn", hanRegex.containsMatchIn(stageEn))

        val subMsgEn = localizeEditorSubtitleMessage(AppLanguage.EN, "第 2/5 段已复用录播字幕（18 条）")
        assertFalse("Expected English subtitle progress: $subMsgEn", hanRegex.containsMatchIn(subMsgEn))
        assertTrue("Expected counters preserved: $subMsgEn", "2/5" in subMsgEn && "18" in subMsgEn)

        val fillerDe = localizeFillerReason(AppLanguage.DE, "语气水词：嗯")
        assertFalse("Expected German filler reason: $fillerDe", hanRegex.containsMatchIn(fillerDe.removeSuffix("嗯")))

        val blockEn = clipExportBlockingReason(
            ClipExportOptions(
                burnDanmaku = true,
                includeNormalDanmaku = false,
                includeSuperChat = false,
                burnGiftBanners = false,
            ),
            AppLanguage.EN,
        )
        assertNotNull(blockEn)
        assertFalse("Expected English export blocking reason: $blockEn", hanRegex.containsMatchIn(blockEn!!))

        val badgeEn = localizeSnifferBadge(AppLanguage.EN, "1080P·合流")
        assertFalse("Expected English sniffer badge: $badgeEn", hanRegex.containsMatchIn(badgeEn))
        assertTrue("Expected resolution preserved: $badgeEn", "1080P" in badgeEn)

        val snifferProbeEn = localizeSnifferDynamicMessage(
            AppLanguage.EN,
            "探测成功：视频 (1080P·合流) · 大小：42.5 MB · 文件名：demo.mp4",
        )
        assertFalse("Expected English sniffer probe: $snifferProbeEn", hanRegex.containsMatchIn(snifferProbeEn))
        assertTrue("Expected filename preserved: $snifferProbeEn", "demo.mp4" in snifferProbeEn)

        val snifferErrDe = localizeSnifferDynamicMessage(AppLanguage.DE, "图片请求失败（HTTP 403）")
        assertFalse("Expected German sniffer error: $snifferErrDe", hanRegex.containsMatchIn(snifferErrDe))
        assertTrue("Expected HTTP code preserved: $snifferErrDe", "403" in snifferErrDe)

        val chrome = WindowChromeActions(
            onMinimize = {},
            onToggleMaximize = {},
            onClose = {},
            isMaximized = false,
        )
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1080, 96), 1f) {
                LiveRecDesktopTheme(isDark = true, language = AppLanguage.EN) {
                    CompositionLocalProvider(LocalWindowChromeActions provides chrome) {
                        EditorTheme {
                            ClipEditorTopBar(
                                title = "Demo Cut",
                                subtitle = "1 clip · 00:30",
                                canRename = true,
                                renamingTitle = false,
                                onBack = {},
                                onStartRename = {},
                                onCommitRename = {},
                                onCancelRename = {},
                                onTitleFocusChanged = {},
                                hasVideoSegment = true,
                                onAiHighlightsClick = {},
                                showGiftHighlights = false,
                                giftHighlightCount = 0,
                                onToggleGiftHighlights = {},
                                showDanmaku = true,
                                danmakuCount = 0,
                                danmakuPopoverOpen = false,
                                onToggleDanmaku = {},
                                onToggleDanmakuPopover = {},
                                showSubtitles = true,
                                subtitleCount = 0,
                                onToggleSubtitles = {},
                                canExport = true,
                                exportRunning = false,
                                planningExport = false,
                                onExportClick = {},
                                dirty = true,
                                saveFailed = false,
                                onSaveStatusClick = {},
                                shortcutHelpOpen = false,
                                onToggleShortcutHelp = {},
                                exportBlockedReason = null,
                            )
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                val texts = collectAllTexts(scene)
                assertTrue("Expected English export CTA in ClipEditorTopBar: $texts", "Export Video" in texts)
                assertTrue("Expected English unsaved pill in ClipEditorTopBar: $texts", "Unsaved" in texts)
                assertFalse("Unexpected Chinese label in English ClipEditorTopBar: $texts", "导出成片" in texts)
            }

            TypographyScene(IntSize(480, 320), 1f) {
                LiveRecDesktopTheme(isDark = true, language = AppLanguage.EN) {
                    EditorTheme {
                        PreviewPanel(
                            frameFlow = MutableStateFlow(null),
                            playing = false,
                            label = "",
                            playheadMsProvider = { 0L },
                            totalMs = 0L,
                            hasContent = false,
                            onTogglePlay = {},
                            onDanmakuStyleChange = {},
                            onDanmakuFilterChange = {},
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                val texts = collectAllTexts(scene)
                assertFalse("Unexpected Chinese empty hint in English PreviewPanel: $texts", texts.any { hanRegex.containsMatchIn(it) })
            }
        }
    }

    private fun collectAllTexts(scene: TypographyScene): Set<String> =
        scene.semanticsNodes()
            .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
            .map { it.text }
            .toSet()

    private fun locateMainKotlinRoot(): File {
        val candidates = listOf(
            File("src/main/kotlin"),
            File("app/src/main/kotlin"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate src/main/kotlin from ${File(".").absolutePath}")
    }

    private fun scanTrCallSiteKeys(root: File): Set<String> {
        val patTr = Regex("""(?<![A-Za-z0-9_])tr\s*\(\s*"((?:[^"\\]|\\.)*)"""")
        val patCat = Regex("""I18nCatalog\.(?:tr|format)\s*\(\s*[^,]+,\s*"((?:[^"\\]|\\.)*)"""")
        val keys = LinkedHashSet<String>()
        root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val text = file.readText(Charsets.UTF_8)
                patTr.findAll(text).forEach { keys += unescapeKotlinLiteral(it.groupValues[1]) }
                patCat.findAll(text).forEach { keys += unescapeKotlinLiteral(it.groupValues[1]) }
            }
        return keys
    }

    private fun unescapeKotlinLiteral(raw: String): String {
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (ch == '\\' && i + 1 < raw.length) {
                when (val nxt = raw[i + 1]) {
                    'n' -> sb.append('\n')
                    't' -> sb.append('\t')
                    'r' -> sb.append('\r')
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    '$' -> sb.append('$')
                    else -> {
                        sb.append('\\')
                        sb.append(nxt)
                    }
                }
                i += 2
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }
}
