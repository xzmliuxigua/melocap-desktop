package com.liverec.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.data.MarkerSource
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SessionMarker
import com.liverec.desktop.data.SessionMarkerStore
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.recorder.SessionSummary
import com.liverec.desktop.ui.components.MediaViewSelector
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.LibraryStrings
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.i18n.appStringsFor
import com.liverec.desktop.ui.i18n.libraryStringsFor
import com.liverec.desktop.ui.i18n.localizedDurationText
import com.liverec.desktop.ui.i18n.monitorStringsFor
import com.liverec.desktop.ui.screens.LibraryWorkbench
import com.liverec.desktop.ui.screens.MediaScreenCache
import com.liverec.desktop.ui.screens.MediaViewMode
import com.liverec.desktop.ui.screens.RoomGroupRow
import com.liverec.desktop.ui.screens.SessionDetailSheet
import com.liverec.desktop.ui.screens.playbackRequestOf
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.File
import java.util.TimeZone
import javax.imageio.ImageIO
import javax.swing.SwingUtilities

class Batch3LibraryUiAndI18nTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val nonHanLocales = setOf(
        AppLanguage.EN,
        AppLanguage.KO,
        AppLanguage.ES,
        AppLanguage.FR,
        AppLanguage.DE,
        AppLanguage.RU,
    )

    private fun String.containsHanzi(): Boolean = any { ch -> ch in '\u4E00'..'\u9FFF' }

    private fun SemanticsNode.allText(): String =
        config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text }

    private fun SemanticsNode.hasTextSegment(segment: String): Boolean =
        config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == segment }

    private fun TypographyScene.findByTextSegment(segment: String): SemanticsNode =
        semanticsNodes().first { it.hasTextSegment(segment) }

    private fun TypographyScene.clickTextSegment(segment: String) {
        val node = semanticsNodes().first {
            it.hasTextSegment(segment) && it.config.getOrNull(SemanticsActions.OnClick) != null
        }
        assertTrue("Expected clickable node with text segment '$segment'", node.config[SemanticsActions.OnClick].action?.invoke() == true)
    }

    private fun SemanticsNode.subtree(): List<SemanticsNode> =
        listOf(this) + children.flatMap { it.subtree() }

    private fun TypographyScene.assertNoTextOverflow(text: String, context: String) {
        val node = semanticsNodes().firstOrNull {
            it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { seg -> seg.text == text } &&
                it.config.getOrNull(SemanticsActions.GetTextLayoutResult) != null
        }
        assertNotNull("$context missing text '$text'", node)
        val layouts = mutableListOf<TextLayoutResult>()
        node!!.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertTrue("$context missing TextLayoutResult for '$text'", layouts.isNotEmpty())
        val layout = layouts.firstOrNull { it.layoutInput.text.text == text } ?: layouts.first()
        val lastLine = (layout.lineCount - 1).coerceAtLeast(0)
        val clipped = layout.isLineEllipsized(lastLine) ||
            layout.didOverflowHeight ||
            layout.getLineRight(lastLine) > layout.size.width + 1.5f
        assertFalse(
            "$context clipped '$text' (ellipsized=${layout.isLineEllipsized(lastLine)}, right=${layout.getLineRight(lastLine)}, width=${layout.size.width})",
            clipped,
        )
    }

    private fun writeCoverImage(target: File, rgbTop: Int, rgbBottom: Int) {
        val img = BufferedImage(320, 180, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until 180) {
            val factor = y / 179f
            val r = (((rgbTop ushr 16) and 0xFF) * (1f - factor) + ((rgbBottom ushr 16) and 0xFF) * factor).toInt()
            val g = (((rgbTop ushr 8) and 0xFF) * (1f - factor) + ((rgbBottom ushr 8) and 0xFF) * factor).toInt()
            val b = ((rgbTop and 0xFF) * (1f - factor) + (rgbBottom and 0xFF) * factor).toInt()
            val pixel = (r shl 16) or (g shl 8) or b
            for (x in 0 until 320) img.setRGB(x, y, pixel)
        }
        ImageIO.write(img, "jpg", target)
    }

    @Test
    fun `all 9 languages have complete library strings and pure helpers support localization`() {
        val now = 1_795_510_000_000L
        val zone = TimeZone.getTimeZone("Asia/Shanghai")
        val sampleSummary = SessionSummary(
            dir = File("synthetic/bili_100/s1"),
            platformKey = "bilibili",
            roomId = "100",
            startedAtMillis = now - 3_600_000L,
            lastModifiedMillis = now,
            segmentCount = 2,
            totalBytes = 1_500_000_000L,
            occupiedBytes = 1_520_000_000L,
            meta = SessionMeta(
                platform = PlatformId.BILIBILI,
                roomId = "100",
                startedAtMillis = now - 3_600_000L,
                roomTitle = "Test Title",
                displayName = "Streamer",
                videoDurationMillis = 3_900_000L,
            ),
        )
        val group = RoomGroup("bilibili:100", "bilibili", "100", listOf(sampleSummary))

        for (lang in AppLanguage.entries) {
            val ls = libraryStringsFor(lang)
            val ms = monitorStringsFor(lang)
            val app = appStringsFor(lang)
            assertEquals(lang, ls.language)
            assertEquals(ls, app.library)
            assertEquals(ms.platformNames[PlatformId.XIAOHONGSHU], ls.platformNames[PlatformId.XIAOHONGSHU])
            assertEquals(ms.platformNames[PlatformId.CHANNELS], ls.platformNames[PlatformId.CHANNELS])

            // 反射遍历 LibraryStrings 所有 String 属性
            val reflectedStrings = LibraryStrings::class.java.declaredMethods
                .filter { it.parameterCount == 0 && it.returnType == String::class.java }
                .mapNotNull { m -> (m.invoke(ls) as? String)?.let { m.name to it } }
            assertTrue("${lang.code} must expose LibraryStrings fields", reflectedStrings.size >= 55)

            // 覆盖所有格式化 lambda 与纯助手输出
            val formattedSamples = listOf(
                ls.topbarSubtitle(2, 5, "1.2 GB", false),
                ls.topbarSubtitle(2, 5, "1.2 GB", true),
                ls.roomTopbarSubtitle("Bilibili", "100", ls.badgeSessionsCount(2), "800 MB"),
                ls.multiSelectCount(3),
                ls.multiSelectRemuxQueued(2),
                ls.multiSelectDeleteMessage(2, "1.2 GB"),
                ls.multiSelectDeleteSummary(2, 1),
                ls.badgeSessionsCount(2),
                ls.recentTimeLine("11-24 15:00", localizedDurationText(3_900_000L, ls)),
                ls.durationHoursMinutes(1, 5),
                ls.durationMinutesSeconds(5, 12),
                ls.durationSeconds(12),
                ls.roomCardIdentity("Streamer", "Bilibili", "100", 2),
                ls.badgeSegments(3),
                ls.badgeMarkersCount(2),
                ls.listMarkerSuffix(2),
                ls.markerJumpTooltip("02:05", "Highlight"),
                ls.statSegmentsValue(3),
                ls.pillMp4("480 MB"),
                ls.pillMkv("510 MB"),
                ls.pillBurned("520 MB"),
                ls.pillClips(2),
                ls.pillMarkers(4),
                ls.markersSectionTitle(2),
                ls.markerPlayTooltip("02:05"),
                ls.markerRenameSuccess("Replay"),
                ls.markerRemoveSuccess("Replay"),
                ls.markerNotFoundError(ls.markerActionRename),
                ls.markerWriteFailedError(ls.markerActionRename),
                ls.segmentsSectionTitle(3),
                ls.segmentItemLabel(2, "seg_001.flv"),
                ls.burnOptionCount(ls.burnLayerNormal, 120),
                ls.deleteDialogMessage("20261211", "1.2 GB"),
                localizedDurationText(125_000L, ls),
            )
            for ((name, text) in reflectedStrings) {
                assertTrue("${lang.code}.$name must not be blank", text.isNotBlank())
                if (lang in nonHanLocales) {
                    assertFalse("${lang.code}.$name leaked Hanzi: '$text'", text.containsHanzi())
                }
                if (lang == AppLanguage.JA) {
                    assertFalse("ja.$name leaked bare 'pixel': '$text'", text.contains("pixel"))
                }
            }
            for (sample in formattedSamples) {
                assertTrue("${lang.code} formatted sample must not be blank", sample.isNotBlank())
                if (lang in nonHanLocales) {
                    assertFalse("${lang.code} formatted sample leaked Hanzi: '$sample'", sample.containsHanzi())
                }
            }
            assertEquals(7, ls.weekdays.size)
            val jaSeg = ls.segmentItemLabel(2, "seg.flv")
            if (lang == AppLanguage.JA) {
                assertFalse("ja segmentItemLabel must not use Chinese calque", jaSeg.startsWith("第 "))
            }

            val tabs = platformTabsOf(
                counts = mapOf(PlatformId.BILIBILI to 2),
                totalCount = 2,
                allLabel = ls.platformFilterAll,
                platformLabel = { ls.platformNames[it] ?: it.displayName },
            )
            assertEquals(ls.platformFilterAll, tabs.first().label)
            assertTrue(roomGroupBadge(group, ls).isNotBlank())
            assertTrue(roomGroupRecentLine(group, ls).isNotBlank())
            assertEquals(ls.dayToday, dayLabel(dayStartOf(now, zone), now, zone, ls))
            assertTrue(roomLabelsOf(sampleSummary, emptyMap(), ls).sub.contains(ls.roomWord))
        }
    }

    @Test
    fun `view selector and 2-column room cards fit cleanly across all 9 languages at 980x640`() {
        val now = 1_795_510_000_000L
        val summary = SessionSummary(
            dir = File("synthetic/bilibili_23197314/s1"),
            platformKey = "bilibili",
            roomId = "23197314",
            startedAtMillis = now - 3_600_000L,
            lastModifiedMillis = now,
            segmentCount = 3,
            totalBytes = 4_200_000_000L,
            occupiedBytes = 4_250_000_000L,
            meta = SessionMeta(
                platform = PlatformId.BILIBILI,
                roomId = "23197314",
                startedAtMillis = now - 3_600_000L,
                roomTitle = "【2K 90FPS】Ranked Highlights",
                displayName = "FeiTianJu",
                videoDurationMillis = 5_910_000L,
            ),
        )
        val g1 = RoomGroup("bilibili:23197314", "bilibili", "23197314", listOf(summary))
        val g2 = RoomGroup("douyin:88401293", "douyin", "88401293", listOf(summary.copy(platformKey = "douyin", roomId = "88401293")))

        for (lang in AppLanguage.entries) {
            val strings = appStringsFor(lang)
            val ls = strings.library
            val isDark = lang == AppLanguage.RU || lang == AppLanguage.ZH_CN
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(740, 260), 1f) {
                    LiveRecDesktopTheme(isDark = isDark, language = lang) {
                        androidx.compose.foundation.layout.Column(
                            modifier = Modifier.fillMaxSize().background(AppleColors.WindowBackground).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            MediaViewSelector(MediaViewMode.Grid) {}
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                RoomGroupRow(
                                    group = g1,
                                    directory = emptyMap(),
                                    isLive = true,
                                    isKeepForever = true,
                                    allowMotion = false,
                                    allowDiskAvatarLookup = false,
                                    onClick = {},
                                    onInspectLatestDanmaku = {},
                                    modifier = Modifier.weight(1f),
                                )
                                RoomGroupRow(
                                    group = g2,
                                    directory = emptyMap(),
                                    isLive = false,
                                    isKeepForever = false,
                                    allowMotion = false,
                                    allowDiskAvatarLookup = false,
                                    onClick = {},
                                    onInspectLatestDanmaku = {},
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }.use { scene ->
                    scene.render()
                    scene.assertNoTextOverflow(ls.viewGrid, "MediaViewSelector(${lang.code})")
                    scene.assertNoTextOverflow(ls.viewList, "MediaViewSelector(${lang.code})")
                    val cardNode = scene.semanticsNodes().single {
                        it.config.getOrNull(SemanticsProperties.TestTag) == "library-room-card:${g1.key}"
                    }
                    assertTrue("${lang.code} room card height must stay compact", cardNode.size.height <= 148)
                    val cardIdentity = cardNode.subtree().joinToString(" ") { it.allText() }
                    assertTrue("${lang.code} card identity missing roomId", cardIdentity.contains(g1.roomId))
                    if (lang == AppLanguage.DE) scene.capture("batch3-rooms-de-light.png")
                    if (lang == AppLanguage.RU) scene.capture("batch3-rooms-ru-dark.png")
                }
            }
        }
    }

    @Test
    fun `detail popup closes on Esc expands segments and prevents action truncation in DE and RU`() {
        val now = 1_795_510_000_000L
        val segs = listOf(
            File(temp.root, "seg_000.flv").apply { writeBytes(ByteArray(2048)) },
            File(temp.root, "seg_001.flv").apply { writeBytes(ByteArray(4096)) },
            File(temp.root, "seg_002.flv").apply { writeBytes(ByteArray(1024)) },
        )
        val markers = listOf(
            SessionMarker(id = "m1", positionMillis = 125_000L, label = "Triple Kill", source = MarkerSource.LIVE),
            SessionMarker(id = "m2", positionMillis = 480_000L, label = "Chat Peak", source = MarkerSource.AUTO_PEAK),
        )
        val summary = SessionSummary(
            dir = temp.root,
            platformKey = "bilibili",
            roomId = "23197314",
            startedAtMillis = now - 3_600_000L,
            lastModifiedMillis = now,
            segmentCount = 3,
            totalBytes = 520_000_000L,
            occupiedBytes = 532_000_000L,
            mp4Bytes = 510_000_000L,
            meta = SessionMeta(
                platform = PlatformId.BILIBILI,
                roomId = "23197314",
                startedAtMillis = now - 3_600_000L,
                roomTitle = "Multi-segment Popup Polish Check",
                displayName = "FeiTianJu",
                videoDurationMillis = 1_845_000L,
            ),
        )

        // 1. Esc immediately after opening without clicking inside closes sheet, and segment drawer plays seg_001
        var dismissed = 0
        var playedSeg: File? = null
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(980, 680), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    SessionDetailSheet(
                        summary = summary,
                        directory = emptyMap(),
                        onDismiss = { dismissed++ },
                        onPlay = {},
                        onOpenFolder = {},
                        onInspectDanmaku = {},
                        onOpenClipDialog = {},
                        onRemuxMp4 = {},
                        onRemuxMkv = {},
                        onBurnDanmaku = {},
                        onOpenProperties = {},
                        onOpenExternal = {},
                        onDelete = {},
                        isKeepForever = true,
                        hasDanmakuOverride = true,
                        existingClipsOverride = 1,
                        allowMotion = false,
                        markersOverride = markers,
                        segmentsOverride = segs,
                        onPlaySegment = { playedSeg = it },
                    )
                }
            }.use { scene ->
                scene.render()
                val toggleNode = scene.semanticsNodes().single {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "session-detail-segments-toggle"
                }
                assertTrue(toggleNode.config[SemanticsActions.OnClick].action?.invoke() == true)
                scene.render()
                scene.capture("batch3-detail-segments-dark.png")
                val seg2Label = libraryStringsFor(AppLanguage.ZH_CN).segmentItemLabel(2, "seg_001.flv")
                assertTrue("Segment label '$seg2Label' must appear when expanded", scene.semanticsNodes().any { it.allText().contains(seg2Label) })
                val seg2Node = scene.semanticsNodes().single {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "session-detail-segment:seg_001.flv"
                }
                assertTrue(seg2Node.config[SemanticsActions.OnClick].action?.invoke() == true)
                scene.render()
                assertEquals("seg_001.flv", playedSeg?.name)
                scene.press(Key.Escape)
                assertEquals("Esc immediately after sheet open must close detail popup", 1, dismissed)
            }
        }

        // 1b. Editing marker then cancelling/committing must return focus to detail popup so Esc closes it
        val markerRoot = temp.newFolder("marker_focus_test")
        File(markerRoot, "seg_000.flv").writeBytes(ByteArray(1024))
        val added = SessionMarkerStore.add(markerRoot, 60_000L, "OldLabel", MarkerSource.PLAYBACK).marker
        var markerDismissed = 0
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(980, 680), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    SessionDetailSheet(
                        summary = summary.copy(dir = markerRoot, segmentCount = 1),
                        directory = emptyMap(),
                        onDismiss = { markerDismissed++ },
                        onPlay = {},
                        onOpenFolder = {},
                        onInspectDanmaku = {},
                        onOpenClipDialog = {},
                        onRemuxMp4 = {},
                        onRemuxMkv = {},
                        onBurnDanmaku = {},
                        onOpenProperties = {},
                        onOpenExternal = {},
                        onDelete = {},
                        allowMotion = false,
                        markersOverride = null,
                        segmentsOverride = segs,
                    )
                }
            }.use { scene ->
                scene.render()
                val markerRow = scene.semanticsNodes().single {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "session-detail-marker:${added.id}"
                }
                val renameDesc = appStringsFor(AppLanguage.ZH_CN).monitor.markerRenameDesc
                val renameNode = markerRow.subtree().first {
                    it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(renameDesc) == true
                }
                var renameTarget: SemanticsNode? = renameNode
                while (renameTarget != null && renameTarget.config.getOrNull(SemanticsActions.OnClick) == null) {
                    renameTarget = renameTarget.parent
                }
                assertNotNull("Rename action node must exist", renameTarget)
                renameTarget!!.config[SemanticsActions.OnClick].action?.invoke()
                scene.render()
                // First Esc exits marker inline edit without closing detail sheet
                scene.press(Key.Escape)
                scene.render()
                assertEquals("Esc while editing marker must only cancel edit", 0, markerDismissed)
                // Second Esc after focus restores to detail sheet must close detail popup
                scene.press(Key.Escape)
                scene.render()
                assertEquals("Esc after marker edit cancel must close detail popup", 1, markerDismissed)
            }
        }

        // 2. Light mode expanded segments capture + German/Russian layout fit verification
        for (lang in listOf(AppLanguage.ZH_CN, AppLanguage.DE, AppLanguage.RU)) {
            val strings = appStringsFor(lang)
            val ls = strings.library
            val isDark = lang != AppLanguage.ZH_CN
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(980, 680), 1f) {
                    LiveRecDesktopTheme(isDark = isDark, language = lang) {
                        SessionDetailSheet(
                            summary = summary,
                            directory = emptyMap(),
                            onDismiss = {},
                            onPlay = {},
                            onOpenFolder = {},
                            onInspectDanmaku = {},
                            onOpenClipDialog = {},
                            onRemuxMp4 = {},
                            onRemuxMkv = {},
                            onBurnDanmaku = {},
                            onOpenProperties = {},
                            onOpenExternal = {},
                            onDelete = {},
                            isKeepForever = true,
                            hasDanmakuOverride = true,
                            existingClipsOverride = 1,
                            allowMotion = false,
                            markersOverride = markers,
                            segmentsOverride = segs,
                        )
                    }
                }.use { scene ->
                    scene.render()
                    if (lang == AppLanguage.ZH_CN) {
                        val toggleNode = scene.semanticsNodes().single {
                            it.config.getOrNull(SemanticsProperties.TestTag) == "session-detail-segments-toggle"
                        }
                        assertTrue(toggleNode.config[SemanticsActions.OnClick].action?.invoke() == true)
                        scene.render()
                        scene.capture("batch3-detail-segments-light.png")
                    }
                    listOf(
                        ls.actionPlay,
                        ls.actionExternalPlayer,
                        ls.actionOpenFolder,
                        ls.actionDeleteSession,
                        ls.actionInspectDanmaku,
                        ls.actionHighlightClip,
                        ls.actionVideoProperties,
                        ls.actionRemuxMp4,
                        ls.actionRemuxMkv,
                        ls.actionBurnDanmaku,
                        ls.actionSpeechSubtitle,
                        ls.segmentsSectionTitle(3),
                    ).forEach { label ->
                        scene.assertNoTextOverflow(label, "DetailSheet(${lang.code})")
                    }
                    if (lang == AppLanguage.DE) scene.capture("batch3-detail-de-dark.png")
                    if (lang == AppLanguage.RU) scene.capture("batch3-detail-ru-dark.png")
                }
            }
        }
    }

    @Test
    fun `full library screen removes redundant chrome supports sorting multi-select and Esc navigation`() {
        val prevRoot = RecordingStorage.root()
        val fakeRoot = temp.newFolder("lib_root")
        val now = 1_795_510_000_000L
        val r1s1 = File(fakeRoot, "bilibili_23197314/20261211_210000").apply { mkdirs() }
        val r1s2 = File(fakeRoot, "bilibili_23197314/20261210_200000").apply { mkdirs() }
        val r2s1 = File(fakeRoot, "douyin_88401293/20261209_190000").apply { mkdirs() }
        File(r1s1, "seg_000.flv").writeBytes(ByteArray(4096))
        File(r1s1, "seg_001.flv").writeBytes(ByteArray(4096))
        File(r1s2, "seg_000.flv").writeBytes(ByteArray(2048))
        File(r2s1, "seg_000.flv").writeBytes(ByteArray(2048))
        writeCoverImage(RecordingStorage.coverJpgIn(r1s1), 0x264B7A, 0x101824)
        writeCoverImage(RecordingStorage.coverJpgIn(r1s2), 0x4A2B5F, 0x161220)
        writeCoverImage(RecordingStorage.coverJpgIn(r2s1), 0x225B47, 0x10201B)

        SessionMetaStore.write(
            r1s1,
            SessionMeta(PlatformId.BILIBILI, "23197314", now - 2_000_000L, roomTitle = "晚间冲分高能局", displayName = "飞天狙想要努力变胖", videoDurationMillis = 5_400_000L),
        )
        SessionMetaStore.write(
            r1s2,
            SessionMeta(PlatformId.BILIBILI, "23197314", now - 88_000_000L, roomTitle = "双排整活歌会", displayName = "飞天狙想要努力变胖", videoDurationMillis = 2_100_000L),
        )
        SessionMetaStore.write(
            r2s1,
            SessionMeta(PlatformId.DOUYIN, "88401293", now - 172_000_000L, roomTitle = "凌晨深夜电台", displayName = "林间小鹿鹿", videoDurationMillis = 1_500_000L),
        )
        SessionMarkerStore.add(r1s1, 180_000L, "极限翻盘", MarkerSource.LIVE)

        MediaScreenCache.librarySessionsByRoot.clear()
        RecordingStorage.setRootDirectory(fakeRoot)
        try {
            for (dark in listOf(true, false)) {
                var scene: TypographyScene? = null
                try {
                    SwingUtilities.invokeAndWait {
                        scene = TypographyScene(IntSize(1160, 720), 1f) {
                            LiveRecDesktopTheme(isDark = dark) {
                                Surface(color = AppleColors.WindowBackground) {
                                    LibraryWorkbench(
                                        config = MonitorConfig(),
                                        keepForeverRoomKeys = setOf("bilibili:23197314"),
                                        activeSessionKeys = emptySet(),
                                        allowMotion = false,
                                        resolveRoomAvatars = false,
                                    )
                                }
                            }
                        }
                    }
                    // 等待后台 IO 加载完会话列表
                    var loaded = false
                    val deadline = System.nanoTime() + 6_000_000_000L
                    do {
                        SwingUtilities.invokeAndWait {
                            scene!!.render()
                            loaded = scene!!.semanticsNodes().any {
                                it.config.getOrNull(SemanticsProperties.TestTag) == "library-room-card:bilibili:23197314"
                            }
                        }
                        if (loaded) break
                        Thread.sleep(20)
                    } while (System.nanoTime() < deadline)
                    assertTrue("Level 1 library cards must load", loaded)

                    SwingUtilities.invokeAndWait {
                        scene!!.render()
                        val texts = scene!!.semanticsNodes().flatMap {
                            it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { a -> a.text }
                        }
                        assertFalse("Bottom static path must be removed", texts.any { it.startsWith("存放位置：") })
                        scene!!.capture(if (dark) "batch3-library-shell-dark-1160.png" else "batch3-library-shell-light-1160.png")

                        // 点进 B站 主播进入二级页面
                        val roomNode = scene!!.semanticsNodes().single {
                            it.config.getOrNull(SemanticsProperties.TestTag) == "library-room-card:bilibili:23197314"
                        }
                        val clickableRoom = roomNode.subtree().firstNotNullOf {
                            it.config.getOrNull(SemanticsActions.OnClick)
                        }
                        clickableRoom.action?.invoke()
                        repeat(6) { scene!!.render() }

                        val level2Texts = scene!!.semanticsNodes().flatMap {
                            it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { a -> a.text }
                        }
                        assertFalse("Legacy RoomBackBar must be gone", level2Texts.contains("返回房间列表"))
                        assertFalse("Level 1 platform pills must stay hidden inside Level 2", level2Texts.any { it.startsWith("抖音 ") })
                        assertTrue("TopBar must show streamer name in Level 2", level2Texts.contains("飞天狙想要努力变胖"))
                        assertTrue("TopBar must show back button in Level 2", level2Texts.contains("返回"))
                        assertTrue("Level 2 must show sort selector", level2Texts.contains("最近录制"))
                        assertTrue("Level 2 must show multi-select toggle", level2Texts.contains("多选"))
                        scene!!.capture(if (dark) "batch3-library-room-dark-1160.png" else "batch3-library-room-light-1160.png")

                        if (dark) {
                            // 切换多选与列表模式截屏查验
                            scene!!.click("多选")
                            scene!!.click("全选")
                            scene!!.render()
                            scene!!.capture("batch3-library-multiselect-dark.png")

                            scene!!.click("列表")
                            scene!!.render()
                            scene!!.capture("batch3-library-list-dark.png")

                            // Esc 先退出多选，再退回一级房间列表
                            scene!!.press(Key.Escape)
                            scene!!.press(Key.Escape)
                            scene!!.render()
                            assertTrue(
                                "Esc inside Level 2 must return to Level 1 room grid",
                                scene!!.semanticsNodes().any {
                                    it.config.getOrNull(SemanticsProperties.TestTag) == "library-room-card:douyin:88401293"
                                },
                            )
                        }
                    }
                } finally {
                    SwingUtilities.invokeAndWait { scene?.close() }
                }
            }
        } finally {
            MediaScreenCache.librarySessionsByRoot.clear()
            RecordingStorage.setRootDirectory(prevRoot)
        }
    }

    @Test
    fun `narrow 980x640 DE and RU render cleanly, Esc clears search before exit, empty clip-only play warns safely`() {
        val prevRoot = RecordingStorage.root()
        val fakeRoot = temp.newFolder("lib_narrow_root")
        val now = 1_795_510_000_000L
        val r1Short = File(fakeRoot, "bilibili_23197314/20261211_210000").apply { mkdirs() }
        val r1Long = File(fakeRoot, "bilibili_23197314/20261209_200000").apply { mkdirs() }
        val r1ClipOnly = File(fakeRoot, "bilibili_23197314/20261208_180000").apply { mkdirs() }
        File(r1Short, "seg_000.flv").writeBytes(ByteArray(2048))
        File(r1Long, "seg_000.flv").writeBytes(ByteArray(4096))
        val clipFile = RecordingStorage.clipIn(r1ClipOnly, 1).apply { writeBytes(ByteArray(1024)) }
        writeCoverImage(RecordingStorage.coverJpgIn(r1Short), 0x264B7A, 0x101824)
        writeCoverImage(RecordingStorage.coverJpgIn(r1Long), 0x4A2B5F, 0x161220)

        SessionMetaStore.write(
            r1Short,
            SessionMeta(PlatformId.BILIBILI, "23197314", now - 3_600_000L, roomTitle = "ShortRecentSession", displayName = "FeiTianJu", videoDurationMillis = 600_000L),
        )
        SessionMetaStore.write(
            r1Long,
            SessionMeta(PlatformId.BILIBILI, "23197314", now - 172_800_000L, roomTitle = "LongestOlderSession", displayName = "FeiTianJu", videoDurationMillis = 7_200_000L),
        )
        SessionMetaStore.write(
            r1ClipOnly,
            SessionMeta(PlatformId.BILIBILI, "23197314", now - 259_200_000L, roomTitle = "ClipOnlyArchive", displayName = "FeiTianJu", videoDurationMillis = 120_000L),
        )
        assertTrue(
            "Clip-only session must produce empty playback request",
            playbackRequestOf(
                SessionSummary(
                    r1ClipOnly,
                    "bilibili",
                    "23197314",
                    now - 259_200_000L,
                    now,
                    0,
                    0L,
                    1024L,
                    clips = listOf(clipFile),
                ),
            ).files.isEmpty(),
        )

        MediaScreenCache.librarySessionsByRoot.clear()
        RecordingStorage.setRootDirectory(fakeRoot)
        try {
            // 1. Verify DE & RU Level 1 and Level 2 TopBar + controls at 980x640 narrow desktop size
            for (lang in listOf(AppLanguage.DE, AppLanguage.RU)) {
                val strings = appStringsFor(lang)
                val ls = strings.library
                var scene: TypographyScene? = null
                try {
                    SwingUtilities.invokeAndWait {
                        scene = TypographyScene(IntSize(980, 640), 1f) {
                            LiveRecDesktopTheme(isDark = lang == AppLanguage.RU, language = lang) {
                                Surface(color = AppleColors.WindowBackground) {
                                    LibraryWorkbench(
                                        config = MonitorConfig(),
                                        allowMotion = false,
                                        resolveRoomAvatars = false,
                                    )
                                }
                            }
                        }
                    }
                    var loaded = false
                    val deadline = System.nanoTime() + 6_000_000_000L
                    do {
                        SwingUtilities.invokeAndWait {
                            scene!!.render()
                            loaded = scene!!.semanticsNodes().any {
                                it.config.getOrNull(SemanticsProperties.TestTag) == "library-room-card:bilibili:23197314"
                            }
                        }
                        if (loaded) break
                        Thread.sleep(20)
                    } while (System.nanoTime() < deadline)
                    assertTrue("${lang.code} 980x640 cards must load", loaded)

                    SwingUtilities.invokeAndWait {
                        val roomNode = scene!!.semanticsNodes().single {
                            it.config.getOrNull(SemanticsProperties.TestTag) == "library-room-card:bilibili:23197314"
                        }
                        roomNode.subtree().firstNotNullOf { it.config.getOrNull(SemanticsActions.OnClick) }.action?.invoke()
                        repeat(4) { scene!!.render() }
                        scene!!.assertNoTextOverflow(strings.actionBack, "Narrow980(${lang.code})")
                        scene!!.assertNoTextOverflow(ls.sortRecent, "Narrow980(${lang.code})")
                        scene!!.assertNoTextOverflow(ls.multiSelectEnter, "Narrow980(${lang.code})")
                        scene!!.assertNoTextOverflow(ls.actionRecoverSegments, "Narrow980(${lang.code})")
                        scene!!.capture(if (lang == AppLanguage.DE) "batch3-library-narrow-de-980.png" else "batch3-library-narrow-ru-980.png")
                    }
                } finally {
                    SwingUtilities.invokeAndWait { scene?.close() }
                }
            }

            // 2. Verify search Esc clears query before exiting Level 2, detail reopen via Enter, clip-only warning, DURATION sort & disappearing target unlock
            val playRequests = mutableListOf<String>()
            var scene: TypographyScene? = null
            try {
                SwingUtilities.invokeAndWait {
                    scene = TypographyScene(IntSize(1020, 680), 1f) {
                        LiveRecDesktopTheme(isDark = true, language = AppLanguage.ZH_CN) {
                            Surface(color = AppleColors.WindowBackground) {
                                LibraryWorkbench(
                                    config = MonitorConfig(),
                                    onRequestPlay = { playRequests += it.sessionDir?.name ?: "" },
                                    allowMotion = false,
                                    resolveRoomAvatars = false,
                                )
                            }
                        }
                    }
                }
                var loaded = false
                val deadline = System.nanoTime() + 6_000_000_000L
                do {
                    SwingUtilities.invokeAndWait {
                        scene!!.render()
                        loaded = scene!!.semanticsNodes().any {
                            it.config.getOrNull(SemanticsProperties.TestTag) == "library-room-card:bilibili:23197314"
                        }
                    }
                    if (loaded) break
                    Thread.sleep(20)
                } while (System.nanoTime() < deadline)
                assertTrue(loaded)

                SwingUtilities.invokeAndWait {
                    val roomNode = scene!!.semanticsNodes().single {
                        it.config.getOrNull(SemanticsProperties.TestTag) == "library-room-card:bilibili:23197314"
                    }
                    roomNode.subtree().firstNotNullOf { it.config.getOrNull(SemanticsActions.OnClick) }.action?.invoke()
                    repeat(4) { scene!!.render() }
                    scene!!.click("列表")
                    repeat(3) { scene!!.render() }

                    // Focus search field & enter text -> debounce filters list -> first Esc clears search, second Esc exits to Level 1
                    val searchField = scene!!.semanticsNodes().first {
                        it.config.getOrNull(SemanticsActions.SetText) != null
                    }
                    searchField.config.getOrNull(SemanticsActions.RequestFocus)?.action?.invoke()
                    scene!!.render()
                    searchField.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("ClipOnly"))
                    scene!!.render()
                }
                repeat(12) {
                    Thread.sleep(20)
                    SwingUtilities.invokeAndWait { scene!!.render() }
                }
                SwingUtilities.invokeAndWait {
                    assertTrue(
                        "Debounced search should filter out non-matching session",
                        scene!!.semanticsNodes().none { it.hasTextSegment("ShortRecentSession") },
                    )
                    scene!!.press(Key.Escape)
                    repeat(3) { scene!!.render() }
                }
                repeat(4) {
                    Thread.sleep(16)
                    SwingUtilities.invokeAndWait { scene!!.render() }
                }
                SwingUtilities.invokeAndWait {
                    val clearedField = scene!!.semanticsNodes().first {
                        it.config.getOrNull(SemanticsActions.SetText) != null
                    }
                    assertEquals(
                        "First Esc must clear search text",
                        "",
                        clearedField.config.getOrNull(SemanticsProperties.EditableText)?.text,
                    )
                    assertTrue(
                        "First Esc while search field has text must stay in Level 2",
                        scene!!.semanticsNodes().any { it.allText() == "最近录制" },
                    )
                    assertTrue(
                        "Clearing search must restore filtered session",
                        scene!!.semanticsNodes().any { it.hasTextSegment("ShortRecentSession") },
                    )

                    // Second Esc exits Level 2 to Level 1, then re-enter for remaining checks
                    scene!!.press(Key.Escape)
                    repeat(4) { scene!!.render() }
                    assertTrue(
                        "Second Esc must exit Level 2 back to Level 1",
                        scene!!.semanticsNodes().any {
                            it.config.getOrNull(SemanticsProperties.TestTag) == "library-room-card:bilibili:23197314"
                        },
                    )
                    val roomNodeAgain = scene!!.semanticsNodes().single {
                        it.config.getOrNull(SemanticsProperties.TestTag) == "library-room-card:bilibili:23197314"
                    }
                    roomNodeAgain.subtree().firstNotNullOf { it.config.getOrNull(SemanticsActions.OnClick) }.action?.invoke()
                    repeat(4) { scene!!.render() }

                    // Multi-select on clip-only session alone keeps Remux MP4 disabled
                    scene!!.click("多选")
                    repeat(2) { scene!!.render() }
                    scene!!.clickTextSegment("ClipOnlyArchive")
                    scene!!.render()
                    val remuxBtn = scene!!.semanticsNodes().first {
                        it.allText() == "转 MP4"
                    }
                    var remuxDisabled = false
                    var cursor: SemanticsNode? = remuxBtn
                    while (cursor != null) {
                        if (SemanticsProperties.Disabled in cursor.config) {
                            remuxDisabled = true
                            break
                        }
                        cursor = cursor.parent
                    }
                    assertTrue("Remux MP4 must stay disabled when selected sessions have 0 FLV segments", remuxDisabled)
                    scene!!.press(Key.Escape) // exits selectionMode
                    repeat(3) { scene!!.render() }
                }
                repeat(4) {
                    Thread.sleep(16)
                    SwingUtilities.invokeAndWait { scene!!.render() }
                }
                SwingUtilities.invokeAndWait {
                    // Switch to DURATION sort -> longest 2h session moves above recent 10m session
                    scene!!.click("最近录制")
                    scene!!.click("时长最长")
                    repeat(3) { scene!!.render() }
                    val longNode = scene!!.findByTextSegment("LongestOlderSession")
                    val shortNode = scene!!.findByTextSegment("ShortRecentSession")
                    assertTrue(
                        "DURATION sort must place longer session before shorter recent session",
                        longNode.boundsInRoot.top < shortNode.boundsInRoot.top,
                    )

                    // Click ClipOnlyArchive -> detail popup -> click Play -> stays safe with toast, onRequestPlay not invoked
                    scene!!.clickTextSegment("ClipOnlyArchive")
                    repeat(3) { scene!!.render() }
                    assertTrue(scene!!.semanticsNodes().any { it.allText() == "播放" })
                    scene!!.click("播放")
                    scene!!.render()
                }
                repeat(8) {
                    Thread.sleep(20)
                    SwingUtilities.invokeAndWait { scene!!.render() }
                }
                SwingUtilities.invokeAndWait {
                    assertTrue("Playing clip-only empty archive must not invoke player", playRequests.isEmpty())
                    // Close detail via Esc, focus returned card -> Enter reopens detail -> Esc closes again
                    scene!!.press(Key.Escape)
                    repeat(3) { scene!!.render() }
                }
                repeat(4) {
                    Thread.sleep(16)
                    SwingUtilities.invokeAndWait { scene!!.render() }
                }
                SwingUtilities.invokeAndWait {
                    assertTrue("Detail popup must close on Esc", scene!!.semanticsNodes().none { it.allText() == "删除本场" })
                    scene!!.press(Key.Enter)
                    repeat(3) { scene!!.render() }
                    assertTrue("Enter on restored card focus must reopen detail popup", scene!!.semanticsNodes().any { it.allText() == "删除本场" })
                    scene!!.press(Key.Escape)
                    repeat(3) { scene!!.render() }
                }
                repeat(4) {
                    Thread.sleep(16)
                    SwingUtilities.invokeAndWait { scene!!.render() }
                }
                SwingUtilities.invokeAndWait {
                    // Open ShortRecentSession detail, delete folder externally & refresh -> detail closes and Esc unlocks back to Level 1
                    scene!!.clickTextSegment("ShortRecentSession")
                    repeat(3) { scene!!.render() }
                    assertTrue(scene!!.semanticsNodes().any { it.allText() == "删除本场" })
                    r1Short.deleteRecursively()
                    val refreshDesc = libraryStringsFor(AppLanguage.ZH_CN).actionRefresh
                    val refreshIcon = scene!!.semanticsNodes().first {
                        it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(refreshDesc) == true
                    }
                    var refreshBtn: SemanticsNode? = refreshIcon
                    while (refreshBtn != null && refreshBtn.config.getOrNull(SemanticsActions.OnClick) == null) {
                        refreshBtn = refreshBtn.parent
                    }
                    refreshBtn!!.config[SemanticsActions.OnClick].action?.invoke()
                }
                val disappearDeadline = System.nanoTime() + 4_000_000_000L
                var detailCleared = false
                do {
                    SwingUtilities.invokeAndWait {
                        scene!!.render()
                        detailCleared = scene!!.semanticsNodes().none { it.allText() == "删除本场" }
                    }
                    if (detailCleared) break
                    Thread.sleep(20)
                } while (System.nanoTime() < disappearDeadline)
                assertTrue("Disappeared target session must clear stale detail popup", detailCleared)
                SwingUtilities.invokeAndWait {
                    scene!!.press(Key.Escape)
                    scene!!.render()
                    assertTrue(
                        "Esc after disappearing detail target must still exit Level 2 back to Level 1",
                        scene!!.semanticsNodes().any {
                            it.config.getOrNull(SemanticsProperties.TestTag) == "library-room-card:bilibili:23197314"
                        },
                    )
                }
            } finally {
                SwingUtilities.invokeAndWait { scene?.close() }
            }
        } finally {
            MediaScreenCache.librarySessionsByRoot.clear()
            RecordingStorage.setRootDirectory(prevRoot)
        }
    }
}
