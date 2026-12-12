package com.liverec.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipProjectEntry
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.editing.EditingStorage
import com.liverec.desktop.editing.ExportJob
import com.liverec.desktop.editing.ExportPhase
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.editingStringsFor
import com.liverec.desktop.ui.screens.EditingProjectCard
import com.liverec.desktop.ui.screens.EditingScreen
import com.liverec.desktop.ui.screens.MediaScreenCache
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.swing.SwingUtilities

class Batch4EditingHomeUiAndI18nTest {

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

    private fun TypographyScene.allTexts(): List<String> =
        semanticsNodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text } }

    private fun TypographyScene.findByTag(tag: String): SemanticsNode? =
        semanticsNodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    private fun TypographyScene.assertNoVisualOverflow(text: String, context: String) {
        val node = semanticsNodes().firstOrNull { n ->
            n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true &&
                n.config.getOrNull(SemanticsActions.GetTextLayoutResult) != null
        } ?: semanticsNodes().firstOrNull { n ->
            n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true
        }
        assertNotNull("$context: missing text '$text'", node)
        val action = node!!.config.getOrNull(SemanticsActions.GetTextLayoutResult)
        if (action != null) {
            val out = mutableListOf<TextLayoutResult>()
            assertTrue("$context: layout result failed for '$text'", action.action?.invoke(out) == true)
            val result = out.firstOrNull { it.layoutInput.text.text == text } ?: out.first()
            val lastLine = (result.lineCount - 1).coerceAtLeast(0)
            val clipped = result.isLineEllipsized(lastLine) ||
                result.didOverflowHeight ||
                result.getLineRight(lastLine) > result.size.width + 1.5f
            assertFalse(
                "$context: '$text' clipped (ellipsized=${result.isLineEllipsized(lastLine)}, right=${result.getLineRight(lastLine)}, width=${result.size.width})",
                clipped,
            )
        }
        assertTrue("$context: '$text' bounds collapsed", node.boundsInRoot.width > 1f && node.boundsInRoot.height > 1f)
    }

    @Test
    fun `EditingStrings covers all 9 languages cleanly with zero Hanzi leakage`() {
        assertEquals(9, AppLanguage.entries.size)
        for (lang in AppLanguage.entries) {
            val es = editingStringsFor(lang)
            val samples = listOf(
                es.screenTitle,
                es.draftCountSubtitle(3),
                es.actionRefresh,
                es.actionRefreshing,
                es.actionRefreshTooltip,
                es.actionNewProject,
                es.searchPlaceholder,
                es.emptyTitle,
                es.emptySubtitle,
                es.noMatchTitle,
                es.noMatchSubtitle,
                es.actionClearSearch,
                es.loadErrorTitle,
                es.loadErrorSubtitle,
                es.actionRetry,
                es.previewAwaitMedia,
                es.previewLoading,
                es.previewUnavailable,
                es.hoverOpenEditor,
                es.statusExportingPct(64),
                es.statusExporting,
                es.statusExportingTooltip,
                es.statusExportCompleted,
                es.statusExportCompletedTooltip,
                es.statusExportFailed,
                es.statusExportFailedTooltip("ffmpeg error"),
                es.segmentCountBadge(4),
                es.updatedAtLabel("12-12 20:00"),
                es.actionMoreTooltip,
                es.menuOpenEditor,
                es.menuRename,
                es.menuGoToExports,
                es.menuGoToQueue,
                es.menuDeleteDraft,
                es.menuCancelExportAndDelete,
                es.newDialogTitle,
                es.newFieldLabel,
                es.defaultProjectBaseName,
                es.newDialogCreating,
                es.newDialogConfirm,
                es.renameDialogTitle,
                es.renameFieldLabel,
                es.renameDialogConfirm,
                es.deleteDialogTitle,
                es.deleteDialogExportingTitle,
                es.deleteDialogMessage("Demo", "128 MB"),
                es.deleteDialogMessage("Demo", null),
                es.deleteDialogExportingMessage("Demo", "128 MB"),
                es.deleteDialogExportingMessage("Demo", null),
                es.deleteDialogConfirm,
                es.deleteDialogCancelingConfirm,
                es.deleteDialogDeletingConfirm,
                es.toastCreateFailed,
                es.toastRenamed,
                es.toastRenameFailed,
                es.toastDeleted("Demo"),
                es.toastCanceledAndDeleted,
                es.toastCancelTimeout,
                es.toastDeleteFailed,
            )
            samples.forEach { sample ->
                assertTrue("${lang.code} produced blank string", sample.isNotBlank())
                if (lang in nonHanLocales) {
                    assertFalse("${lang.code} leaked Hanzi in '$sample'", sample.containsHanzi())
                }
            }
            assertFalse(
                "${lang.code} statusExporting and statusExportCompleted must stay distinct",
                es.statusExporting == es.statusExportCompleted,
            )
        }
    }

    @Test
    fun `editingPreviewKey remains stable when updatedAtMillis changes or draft is renamed`() {
        val seg = ClipSegment.Video("s1", ClipSource.session("bili_1/s1"), ClipRange(5_000L, 65_000L))
        val a = ClipProjectEntry("p1", ClipProject("旧名", listOf(seg), updatedAtMillis = 100L), updatedAtMillis = 100L)
        val b = ClipProjectEntry("p1", ClipProject("新名", listOf(seg), updatedAtMillis = 999L), updatedAtMillis = 999L)
        assertEquals(
            MediaScreenCache.editingPreviewKey("root", a),
            MediaScreenCache.editingPreviewKey("root", b),
        )
    }

    @Test
    fun `empty stage and 6-draft grid with search render cleanly in light and dark captures`() {
        val previousRoot = RecordingStorage.root()
        val emptyRoot = temp.newFolder("empty-editing-root")
        val emptyRootKey = MediaScreenCache.rootKeyFor(EditingStorage.projectsRoot(emptyRoot))
        try {
            RecordingStorage.setRootDirectory(emptyRoot)
            MediaScreenCache.editingProjectsByRoot.remove(emptyRootKey)

            for (dark in listOf(false, true)) {
                SwingUtilities.invokeAndWait {
                    TypographyScene(IntSize(1160, 720), 1f) {
                        LiveRecDesktopTheme(isDark = dark) {
                            Row(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                                Box(Modifier.width(196.8.dp).fillMaxHeight().background(AppleColors.SidebarBackground))
                                Box(Modifier.width(0.8.dp).fillMaxHeight().background(AppleColors.HairlineBorder))
                                Box(Modifier.weight(1f).fillMaxHeight()) {
                                    EditingScreen(onOpenEditor = {})
                                }
                            }
                        }
                    }.use { scene ->
                        val deadline = System.nanoTime() + 5_000_000_000L
                        var texts = emptyList<String>()
                        do {
                            scene.render()
                            texts = scene.allTexts()
                            if ("还没有剪辑草稿" in texts) break
                            Thread.sleep(10)
                        } while (System.nanoTime() < deadline)
                        assertTrue("Empty state should render localized heading", "还没有剪辑草稿" in texts)
                        assertFalse("Legacy section header must not exist on empty view", "进行中的剪辑" in texts)
                        assertTrue("Zero draft count must show cleanly", "0 个草稿" in texts)
                        scene.capture(if (dark) "batch4-editing-empty-dark.png" else "batch4-editing-empty-light.png")
                    }
                }
            }

            // Populate 6 drafts so search field triggers automatically and grid scrolls smoothly
            val gridRoot = temp.newFolder("grid-editing-root")
            val gridRootKey = MediaScreenCache.rootKeyFor(EditingStorage.projectsRoot(gridRoot))
            RecordingStorage.setRootDirectory(gridRoot)
            MediaScreenCache.editingProjectsByRoot.remove(gridRootKey)
            val store = EditingStorage.projects(gridRoot)
            listOf(
                "Hiiro 歌回精华" to 1_795_200_000_000L,
                "星野高能翻车合集" to 1_795_190_000_000L,
                "Apex 双排吃鸡剪辑" to 1_795_180_000_000L,
                "猫耳声优电台节选" to 1_795_170_000_000L,
                "周末联机名场面" to 1_795_160_000_000L,
                "未命名剪辑" to 1_795_150_000_000L,
            ).forEach { (name, ts) ->
                store.create(name, ts)
            }

            for (dark in listOf(false, true)) {
                SwingUtilities.invokeAndWait {
                    TypographyScene(IntSize(1160, 720), 1f) {
                        LiveRecDesktopTheme(isDark = dark) {
                            Row(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                                Box(Modifier.width(196.8.dp).fillMaxHeight().background(AppleColors.SidebarBackground))
                                Box(Modifier.width(0.8.dp).fillMaxHeight().background(AppleColors.HairlineBorder))
                                Box(Modifier.weight(1f).fillMaxHeight()) {
                                    EditingScreen(onOpenEditor = {})
                                }
                            }
                        }
                    }.use { scene ->
                        val deadline = System.nanoTime() + 5_000_000_000L
                        var texts = emptyList<String>()
                        do {
                            scene.render()
                            texts = scene.allTexts()
                            if ("Hiiro 歌回精华" in texts) break
                            Thread.sleep(10)
                        } while (System.nanoTime() < deadline)
                        assertTrue("Search field should appear at >= 6 drafts", texts.any { it.contains("搜索草稿") })
                        assertTrue("6 个草稿" in texts)

                        val searchNode = scene.semanticsNodes().firstOrNull {
                            it.config.getOrNull(SemanticsActions.SetText) != null
                        }
                        assertNotNull("Expected search text field", searchNode)
                        searchNode!!.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("Apex"))
                        scene.render()
                        val filteredTexts = scene.allTexts()
                        assertTrue("Apex 双排吃鸡剪辑" in filteredTexts)
                        assertFalse("Hiiro 歌回精华" in filteredTexts)

                        searchNode.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(""))
                        scene.render()
                        scene.capture(if (dark) "batch4-editing-grid-dark.png" else "batch4-editing-grid-light.png")
                    }
                }
            }
            MediaScreenCache.editingProjectsByRoot.remove(gridRootKey)
        } finally {
            MediaScreenCache.editingProjectsByRoot.remove(emptyRootKey)
            RecordingStorage.setRootDirectory(previousRoot)
        }
    }

    @Test
    fun `narrow 980x640 window and all 9 languages keep titles intact and open clean card menu and dialogs`() {
        val previousRoot = RecordingStorage.root()
        val root = temp.newFolder("i18n-980-root")
        val rootKey = MediaScreenCache.rootKeyFor(EditingStorage.projectsRoot(root))
        RecordingStorage.setRootDirectory(root)
        try {
            val store = EditingStorage.projects(root)
            val p1 = checkNotNull(store.create("Late Night Live Highlight Cut Vol.1", 1_795_200_000_000L))
            val p2 = checkNotNull(store.create("Talk Show Replay Session #08", 1_795_180_000_000L))

            for (lang in AppLanguage.entries) {
                val es = editingStringsFor(lang)
                SwingUtilities.invokeAndWait {
                    TypographyScene(IntSize(980, 640), 1f) {
                        LiveRecDesktopTheme(isDark = false, language = lang) {
                            Row(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                                Box(Modifier.width(196.8.dp).fillMaxHeight().background(AppleColors.SidebarBackground))
                                Box(Modifier.width(0.8.dp).fillMaxHeight().background(AppleColors.HairlineBorder))
                                Box(Modifier.weight(1f).fillMaxHeight()) {
                                    EditingScreen(onOpenEditor = {})
                                }
                            }
                        }
                    }.use { scene ->
                        val deadline = System.nanoTime() + 5_000_000_000L
                        do {
                            scene.render()
                            if (scene.findByTag("editing-project-card:$p1") != null) break
                            Thread.sleep(10)
                        } while (System.nanoTime() < deadline)

                        scene.assertNoVisualOverflow(es.screenTitle, "${lang.code} screenTitle")
                        scene.assertNoVisualOverflow(es.draftCountSubtitle(2), "${lang.code} draftCount")
                        scene.assertNoVisualOverflow(es.actionNewProject, "${lang.code} newProjectBtn")

                        val card1 = scene.findByTag("editing-project-card:$p1")
                        val card2 = scene.findByTag("editing-project-card:$p2")
                        assertNotNull("${lang.code} card1 missing", card1)
                        assertNotNull("${lang.code} card2 missing", card2)
                        val b1 = card1!!.boundsInRoot
                        val b2 = card2!!.boundsInRoot
                        val leftCard = if (b1.left <= b2.left) b1 else b2
                        val rightCard = if (b1.left <= b2.left) b2 else b1
                        assertTrue(
                            "${lang.code} 980x640 must preserve clean 2-column row (b1=$b1, b2=$b2)",
                            kotlin.math.abs(b1.top - b2.top) < 6f &&
                                rightCard.left > leftCard.right,
                        )
                        if (lang in setOf(AppLanguage.DE, AppLanguage.RU, AppLanguage.FR)) {
                            scene.capture("batch4-editing-narrow-${lang.code}-980.png")
                        }
                        if (lang == AppLanguage.DE) {
                            val moreBtn = scene.findByTag("editing-project-more:$p1")
                            assertNotNull("More menu button missing in DE", moreBtn)
                            moreBtn!!.config[SemanticsActions.OnClick].action?.invoke()
                            scene.render()
                            val menuTexts = scene.allTexts()
                            assertTrue("DE more menu should localize Rename", es.menuRename in menuTexts)
                            assertTrue("DE more menu should localize Delete", es.menuDeleteDraft in menuTexts)
                            scene.capture("batch4-editing-menu-de-light.png")

                            scene.click(es.menuRename)
                            val dialogTexts = scene.allTexts()
                            assertTrue("DE rename dialog title missing", es.renameDialogTitle in dialogTexts)
                            assertTrue("DE rename confirm missing", es.renameDialogConfirm in dialogTexts)
                            scene.capture("batch4-editing-rename-de-light.png")
                        }
                    }
                }
            }

            // Additional showcase render for 2-column cards with completed / failed / running exports & menu
            val preview = createSynthetic16x9Bitmap()
            val cardCompleted = ClipProjectEntry(
                id = "c1",
                project = ClipProject(
                    name = "夜聊翻唱精华剪辑版",
                    segments = listOf(
                        ClipSegment.Video("s1", ClipSource.session("bili_1/s1"), ClipRange(0L, 185_000L)),
                        ClipSegment.Video("s2", ClipSource.session("bili_1/s2"), ClipRange(0L, 95_000L)),
                    ),
                    updatedAtMillis = 1_795_200_000_000L,
                ),
                updatedAtMillis = 1_795_200_000_000L,
            )
            val cardFailed = ClipProjectEntry(
                id = "c2",
                project = ClipProject(
                    name = "超长直播高能全程版 · 待重新压制",
                    segments = listOf(
                        ClipSegment.Video("s3", ClipSource.session("bili_2/s3"), ClipRange(0L, 3_670_000L)),
                    ),
                    updatedAtMillis = 1_795_180_000_000L,
                ),
                updatedAtMillis = 1_795_180_000_000L,
            )
            for (dark in listOf(false, true)) {
                SwingUtilities.invokeAndWait {
                    TypographyScene(IntSize(960, 440), 1f) {
                        LiveRecDesktopTheme(isDark = dark) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(AppleColors.WindowBackground)
                                    .padding(20.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                EditingProjectCard(
                                    entry = cardCompleted,
                                    exporting = false,
                                    exportJob = ExportJob("j1", "c1", "夜聊翻唱精华剪辑版", ExportPhase.COMPLETED, 1f, "已完成", File("E:/out.mp4")),
                                    onOpen = {},
                                    onRename = {},
                                    onDelete = {},
                                    previewBitmap = preview,
                                    allowDiskPreview = false,
                                    modifier = Modifier.weight(1f),
                                )
                                EditingProjectCard(
                                    entry = cardFailed,
                                    exporting = false,
                                    exportJob = ExportJob("j2", "c2", "超长直播高能全程版", ExportPhase.FAILED, 0.3f, "FFmpeg 退出码 -1", null),
                                    onOpen = {},
                                    onRename = {},
                                    onDelete = {},
                                    previewBitmap = preview,
                                    allowDiskPreview = false,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }.use { scene ->
                        scene.render()
                        val texts = scene.allTexts()
                        assertTrue("已导出" in texts)
                        assertTrue("导出失败" in texts)
                        assertTrue("00:04:40" in texts)
                        assertTrue("01:01:10" in texts)
                        scene.capture(if (dark) "batch4-editing-badges-dark.png" else "batch4-editing-badges-light.png")
                    }
                }
            }
        } finally {
            MediaScreenCache.editingProjectsByRoot.remove(rootKey)
            RecordingStorage.setRootDirectory(previousRoot)
        }
    }

    private fun createSynthetic16x9Bitmap(): ImageBitmap {
        val w = 160
        val h = 90
        val bytes = ByteArray(w * h * 4)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = (y * w + x) * 4
                val nx = x.toFloat() / w
                val ny = y.toFloat() / h
                bytes[idx] = (75 + (nx * 80f).toInt()).coerceIn(0, 255).toByte()
                bytes[idx + 1] = (120 + (ny * 75f).toInt()).coerceIn(0, 255).toByte()
                bytes[idx + 2] = (50 + ((1f - nx) * 90f).toInt()).coerceIn(0, 255).toByte()
                bytes[idx + 3] = 255.toByte()
            }
        }
        val bmp = Bitmap()
        bmp.allocPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
        bmp.installPixels(bytes)
        return bmp.asComposeImageBitmap()
    }
}
