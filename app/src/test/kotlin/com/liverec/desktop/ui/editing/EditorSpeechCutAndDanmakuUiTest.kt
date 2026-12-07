package com.liverec.desktop.ui.editing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.danmaku.GiftHighlightMarker
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.editing.EditingExportController
import com.liverec.desktop.editing.EditorSubtitleProgress
import com.liverec.desktop.editing.EditorSubtitleScope
import com.liverec.desktop.editing.ExportSlice
import com.liverec.desktop.editing.FilmExporter
import com.liverec.desktop.editing.QuickClipExportRequest
import com.liverec.desktop.editing.SpeechCutEntry
import com.liverec.desktop.editing.SpeechCutOptions
import com.liverec.desktop.editing.TrimEdge
import com.liverec.desktop.editing.UndoStack
import com.liverec.desktop.editing.applySpeechCut
import com.liverec.desktop.editing.buildSpeechCutDocument
import com.liverec.desktop.editing.collectFillerCutRanges
import com.liverec.desktop.editing.collectSilenceCutRanges
import com.liverec.desktop.editing.clearProjectSubtitles
import com.liverec.desktop.editing.loadProjectSubtitles
import com.liverec.desktop.editing.projectSubtitlesFile
import com.liverec.desktop.editing.saveProjectSubtitles
import com.liverec.desktop.postprocess.DanmakuOverlaySpec
import com.liverec.desktop.translate.SubtitleCue
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.screens.ClipEditorSplitLayout
import com.liverec.desktop.ui.screens.ClipEditorTopBar
import com.liverec.desktop.ui.screens.EditorSubtitlePersistenceCoordinator
import com.liverec.desktop.ui.screens.EditorUndoSnapshot
import com.liverec.desktop.ui.screens.clampThreeColumnWeights
import com.liverec.desktop.ui.screens.prepareEditorSpeechCut
import com.liverec.desktop.ui.screens.resolveEditorSubtitleExportMode
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.EditorTheme
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.imageio.ImageIO
import javax.swing.SwingUtilities

/**
 * Wave 2 Part A 专项测试：
 * - 「智能剪口播」面板（搜索定位、一键去气口、一键去水词、显示/隐藏已删防二次删减、识别范围菜单、实时进度取消、多选与情境操作条）；
 * - PreviewPanel 「显示弹幕」开关与 `ContentScale.Fit` 真实视频矩形 `(dx, dy, dw, dh)` 1:1 弹幕/SC 等比校验；
 * - DanmakuControlPanel 样式/过滤实时回调、无效/高危正则实时标红提醒与 SC 限流豁免标注；
 * - FilmExporter & EditingExportController 样式/过滤透传、QuickClip 指纹区分、单次过滤防重复以及 UndoStack 字幕同步；
 * - 支持在 `liverec.editor.captureDir` 启用时输出暗黑主题工作台高清渲染截图供人工验收。
 */
class EditorSpeechCutAndDanmakuUiTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun sampleCues(): List<SubtitleCue> = listOf(
        SubtitleCue(1_800L, 4_200L, "大家好欢迎来到今天的直播间"),
        SubtitleCue(4_400L, 5_100L, "嗯嗯嗯"),
        SubtitleCue(6_900L, 9_400L, "今天我们来聊聊咖啡冲煮技巧"),
        SubtitleCue(9_600L, 11_000L, "今天我们来"),
        SubtitleCue(11_200L, 14_500L, "今天我们来聊聊手冲咖啡水温控制"),
        SubtitleCue(17_200L, 20_500L, "记得点赞收藏下期继续分享"),
    )

    private fun sampleDanmaku(): List<DanmakuItem> = listOf(
        DanmakuItem(1_000L, "前排打卡！手冲教程太干货了", user = "观众A", uid = 101L, kind = DanmakuKind.CHAT),
        DanmakuItem(2_200L, "666666 终于等到这期", user = "观众B", uid = 102L, kind = DanmakuKind.CHAT),
        DanmakuItem(3_500L, "水温 92 度确实很稳", user = "观众C", uid = 103L, kind = DanmakuKind.CHAT),
        DanmakuItem(4_200L, "送出 鲜花 x5", user = "观众D", uid = 104L, kind = DanmakuKind.GIFT),
        DanmakuItem(
            atMillis = 1_500L,
            text = "主播讲得太清楚了！能不能顺便分享一下磨豆机刻度？",
            user = "咖啡重度爱好者",
            uid = 201L,
            kind = DanmakuKind.SUPER_CHAT,
            price = 50,
            holdMillis = 30_000L,
        ),
    )

    @Test
    fun `SpeechCutPanel 支持一键去气口、一键去水词、关键词搜索定位与点击跳转`() {
        val doc = buildSpeechCutDocument(sampleCues(), totalDurationMillis = 24_000L, options = SpeechCutOptions())
        val silenceRanges = collectSilenceCutRanges(doc, SpeechCutOptions())
        val fillerRanges = collectFillerCutRanges(doc)
        assertTrue("示例口播应检出静音停顿", silenceRanges.isNotEmpty())
        assertTrue("示例口播应检出水词与重复口吃", fillerRanges.isNotEmpty())

        var silenceClicked = false
        var fillerClicked = false
        var lastSeek = -1L

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(340, 620), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        SpeechCutPanel(
                            document = doc,
                            options = SpeechCutOptions(),
                            onOptionsChange = {},
                            playheadMsProvider = { 7_200L },
                            hasSegments = true,
                            hasSubtitles = true,
                            selectedSegment = SpeechCutSelectedSegmentInfo("seg-1", 0, 24_000L, isVideo = true),
                            recognitionProgress = null,
                            onRecognize = { _, _ -> },
                            onCancelRecognition = {},
                            onSeek = { lastSeek = it },
                            onCutSilences = { silenceClicked = true },
                            onCutFillers = { fillerClicked = true },
                            onDeleteEntries = {},
                            onSplitAtMillis = {},
                            canUndo = true,
                            onUndo = {},
                            initialSearchQuery = "咖啡",
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                val nodes = scene.semanticsNodes()
                val texts = nodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text } }

                assertTrue("应显示关键词命中计数 1/2，actual=$texts", texts.any { it == "1/2" })
                assertTrue("应显示内联静音胶囊，actual=$texts", texts.any { it.startsWith("[...") && it.endsWith("s]") })

                // 点击「去气口」与「去水词」按钮
                val silenceNode = nodes.first {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text.startsWith("去气口") }
                }
                scene.pointerDown(silenceNode.boundsInRoot.center)
                scene.pointerUp(silenceNode.boundsInRoot.center)
                scene.render()
                assertTrue("点击去气口应触发回调", silenceClicked)

                val fillerNode = nodes.first {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text.startsWith("去水词") }
                }
                scene.pointerDown(fillerNode.boundsInRoot.center)
                scene.pointerUp(fillerNode.boundsInRoot.center)
                scene.render()
                assertTrue("点击去水词应触发回调", fillerClicked)

                // 点击「下一处命中」跳转到第 2 条含「咖啡」语句（11_200ms）
                val nextMatchNode = nodes.first {
                    it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { d -> d == "下一处命中" }
                }
                scene.pointerDown(nextMatchNode.boundsInRoot.center)
                scene.pointerUp(nextMatchNode.boundsInRoot.center)
                scene.render()
                assertEquals("下一处命中应将播放头定位到第二处咖啡语句起点", 11_200L, lastSeek)
            }
        }
    }

    @Test
    fun `SpeechCutPanel 空字幕给出识别指引且失效字幕禁用剪辑并提供重识`() {
        var staleSilenceCut = false
        var staleFillerCut = false
        var quickRecognizeScope: EditorSubtitleScope? = null
        var quickRecognizeForce = false
        val staleDoc = buildSpeechCutDocument(sampleCues(), 24_000L)

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(360, 640), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        SpeechCutPanel(
                            document = staleDoc,
                            options = SpeechCutOptions(),
                            onOptionsChange = {},
                            playheadMsProvider = { 0L },
                            hasSegments = true,
                            hasSubtitles = true,
                            selectedSegment = null,
                            recognitionProgress = null,
                            onRecognize = { scope, force ->
                                quickRecognizeScope = scope
                                quickRecognizeForce = force
                            },
                            onCancelRecognition = {},
                            onSeek = {},
                            onCutSilences = { staleSilenceCut = true },
                            onCutFillers = { staleFillerCut = true },
                            onDeleteEntries = {},
                            onSplitAtMillis = {},
                            canUndo = false,
                            onUndo = {},
                            subtitlesStale = true,
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                var nodes = scene.semanticsNodes()
                val texts = nodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text } }
                assertTrue(
                    "应清楚提示字幕时间戳已失效，actual=$texts",
                    texts.any { it.contains("时间线已手动调整，现有字幕时间戳已失效") && it.contains("再剪口播或烧录") },
                )
                for (prefix in listOf("去气口", "去水词")) {
                    val cutNode = nodes.first {
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text.startsWith(prefix) }
                    }
                    scene.pointerDown(cutNode.boundsInRoot.center)
                    scene.pointerUp(cutNode.boundsInRoot.center)
                    scene.render()
                }
                assertFalse("字幕失效时不得执行去气口", staleSilenceCut)
                assertFalse("字幕失效时不得执行去水词", staleFillerCut)

                nodes = scene.semanticsNodes()
                val recognizeButton = nodes.first {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == "重新识别" }
                }
                scene.pointerDown(recognizeButton.boundsInRoot.center)
                scene.pointerUp(recognizeButton.boundsInRoot.center)
                scene.render()
                assertEquals(EditorSubtitleScope.All, quickRecognizeScope)
                assertTrue("快捷入口应强制重新识别", quickRecognizeForce)
            }

            val emptyDoc = buildSpeechCutDocument(emptyList(), totalDurationMillis = 24_000L)
            var emptyCutCalled = false
            TypographyScene(IntSize(360, 640), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        SpeechCutPanel(
                            document = emptyDoc,
                            options = SpeechCutOptions(),
                            onOptionsChange = {},
                            playheadMsProvider = { 0L },
                            hasSegments = true,
                            hasSubtitles = false,
                            selectedSegment = null,
                            recognitionProgress = null,
                            onRecognize = { _, _ -> },
                            onCancelRecognition = {},
                            onSeek = {},
                            onCutSilences = { emptyCutCalled = true },
                            onCutFillers = { emptyCutCalled = true },
                            onDeleteEntries = {},
                            onSplitAtMillis = {},
                            canUndo = false,
                            onUndo = {},
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                var nodes = scene.semanticsNodes()
                var texts = nodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text } }
                assertTrue("空字幕时应提示先识别口播内容，actual=$texts", texts.any { it.contains("请先点击上方「识别字幕」识别口播内容") })
                for (prefix in listOf("去气口", "去水词")) {
                    val cutNode = nodes.first {
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text.startsWith(prefix) }
                    }
                    scene.pointerDown(cutNode.boundsInRoot.center)
                    scene.pointerUp(cutNode.boundsInRoot.center)
                    scene.render()
                }
                assertFalse("空字幕时不得执行自动剪切", emptyCutCalled)
            }
        }
    }

    @Test
    fun `SpeechCutPanel 显示已删开关切换可见性且已删条目禁止二次裁除`() {
        val segs = listOf(ClipSegment.Video("v1", ClipSource.session("bili/s1"), ClipRange(0L, 24_000L)))
        val cues = sampleCues()
        val initialDoc = buildSpeechCutDocument(cues, 24_000L)
        val fillerRanges = collectFillerCutRanges(initialDoc)
        val afterCut = applySpeechCut(segs, cues, initialDoc, fillerRanges)
        val deletedUtterance = afterCut.document.deletedEntries.filterIsInstance<SpeechCutEntry.Utterance>().first()
        var deleteCalled = false

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(340, 620), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        SpeechCutPanel(
                            document = afterCut.document,
                            options = SpeechCutOptions(),
                            onOptionsChange = {},
                            playheadMsProvider = { 0L },
                            hasSegments = true,
                            hasSubtitles = true,
                            selectedSegment = SpeechCutSelectedSegmentInfo("v1", 0, afterCut.document.totalDurationMillis, true),
                            recognitionProgress = null,
                            onRecognize = { _, _ -> },
                            onCancelRecognition = {},
                            onSeek = {},
                            onCutSilences = {},
                            onCutFillers = {},
                            onDeleteEntries = { deleteCalled = true },
                            onSplitAtMillis = {},
                            canUndo = true,
                            onUndo = {},
                            initialShowDeleted = false,
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                val hiddenTexts = scene.semanticsNodes().flatMap {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text }
                }
                assertFalse("隐藏已删时不应显示已删水词", hiddenTexts.any { it == deletedUtterance.text })

                // 点击眼睛按钮显示已删条目
                val eyeBtn = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { d -> d == "显示已删片段" }
                }
                scene.pointerDown(eyeBtn.boundsInRoot.center)
                scene.pointerUp(eyeBtn.boundsInRoot.center)
                scene.render()

                val revealedNodes = scene.semanticsNodes()
                val deletedNode = revealedNodes.firstOrNull {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == deletedUtterance.text }
                }
                assertNotNull("开启显示已删后应呈现已删条目", deletedNode)

                // 选中该已删条目并尝试点击「删除该段」——应被禁用，不可二次裁除
                scene.pointerDown(deletedNode!!.boundsInRoot.center)
                scene.pointerUp(deletedNode.boundsInRoot.center)
                scene.render()

                val deleteAction = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == "删除该段" }
                }
                scene.pointerDown(deleteAction.boundsInRoot.center)
                scene.pointerUp(deleteAction.boundsInRoot.center)
                scene.render()
                assertFalse("已删条目不应允许二次删除", deleteCalled)
            }
        }
    }

    @Test
    fun `SpeechCutPanel 识别范围菜单、进度取消与多选工具逻辑正常`() {
        val visibleIds = listOf("u0", "p0", "u1", "u2")
        val (ctrlSel, anchor1) = computeMultiSelectEntryIds(visibleIds, setOf("u0"), "u0", "u2", ctrlPressed = true, shiftPressed = false)
        assertEquals(setOf("u0", "u2"), ctrlSel)
        assertEquals("u2", anchor1)
        val (shiftSel, _) = computeMultiSelectEntryIds(visibleIds, setOf("u0"), "u0", "u2", ctrlPressed = false, shiftPressed = true)
        assertEquals(setOf("u0", "p0", "u1", "u2"), shiftSel)
        assertEquals(2, nextSearchMatchIndex(0, 3, -1))
        assertEquals(0, nextSearchMatchIndex(2, 3, 1))

        val doc = buildSpeechCutDocument(sampleCues(), 24_000L)
        var cancelled = false
        var errorDismissed = false

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(340, 620), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        SpeechCutPanel(
                            document = doc,
                            options = SpeechCutOptions(),
                            onOptionsChange = {},
                            playheadMsProvider = { 0L },
                            hasSegments = true,
                            hasSubtitles = true,
                            selectedSegment = null,
                            recognitionProgress = EditorSubtitleProgress("语音识别", 1, 3, 0.45f, "正在识别第 2/3 段语音…"),
                            recognitionError = "尚未导入离线语音模型",
                            onDismissRecognitionError = { errorDismissed = true },
                            onRecognize = { _, _ -> },
                            onCancelRecognition = { cancelled = true },
                            onSeek = {},
                            onCutSilences = {},
                            onCutFillers = {},
                            onDeleteEntries = {},
                            onSplitAtMillis = {},
                            canUndo = false,
                            onUndo = {},
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                val nodes = scene.semanticsNodes()
                val texts = nodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text } }
                assertTrue("应展示实时阶段与进度百分比，actual=$texts", texts.any { it.contains("语音识别") && it.contains("45%") })
                assertTrue("配置告警应引导前往设置 → 语音字幕，actual=$texts", texts.any { it.contains("设置 → 语音字幕") })

                val cancelBtn = nodes.first {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == "取消" }
                }
                scene.pointerDown(cancelBtn.boundsInRoot.center)
                scene.pointerUp(cancelBtn.boundsInRoot.center)
                scene.render()
                assertTrue("点击取消应触发 onCancelRecognition", cancelled)

                val dismissBtn = nodes.first {
                    it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { d -> d == "关闭提示" }
                }
                scene.pointerDown(dismissBtn.boundsInRoot.center)
                scene.pointerUp(dismissBtn.boundsInRoot.center)
                scene.render()
                assertTrue("点击关闭告警应触发 onDismissRecognitionError", errorDismissed)
            }
        }
    }

    @Test
    fun `PreviewPanel 真实画面矩形与 1比1 弹幕参数严格对齐烧录公式`() {
        // 1) Letterbox 场景：16:9 (1920x1080) 放入 600x500 容器 -> dw=600, dh=337.5, dx=0, dy=81.25
        val letterbox = computePreviewVideoContentRect(600f, 500f, 1920, 1080)
        assertEquals(0f, letterbox.left, 0.01f)
        assertEquals(81.25f, letterbox.top, 0.01f)
        assertEquals(600f, letterbox.width, 0.01f)
        assertEquals(337.5f, letterbox.height, 0.01f)

        // 2) Pillarbox 场景：9:16 竖屏 (1080x1920) 放入 640x360 容器 -> dh=360, dw=202.5, dx=218.75, dy=0
        val pillarbox = computePreviewVideoContentRect(640f, 360f, 1080, 1920)
        assertEquals(218.75f, pillarbox.left, 0.01f)
        assertEquals(0f, pillarbox.top, 0.01f)
        assertEquals(202.5f, pillarbox.width, 0.01f)
        assertEquals(360f, pillarbox.height, 0.01f)

        // 3) 多档 fontScale / areaRatio / opacity / speedFactor 与 1080p/4K 硬压制比例 1:1 校验
        val scales = listOf(0.6f, 1.0f, 1.4f, 1.8f)
        val areas = listOf(0.25f, 0.50f, 0.75f, 1.00f)
        for (scale in scales) {
            for (area in areas) {
                val style = DanmakuStyleConfig(
                    fontScale = scale,
                    opacity = 0.72f,
                    areaRatio = area,
                    speedFactor = 1.25f,
                )
                val preview = computePreviewDanmakuMetrics(600f, 500f, 1920, 1080, style)
                val burnH = 2160f // 4K
                val burnFont = DanmakuLayout.fontSizeFor(burnH, scale)
                val burnLaneH = burnFont * DanmakuLayout.LANE_SPACING
                val burnTop = DanmakuLayout.topMarginFor(burnFont)
                val burnLanes = DanmakuLayout.laneCountFor(burnH, burnLaneH, area, burnTop)

                assertEquals("fontSize/dh 比例必须与 4K 硬压制严格一致", burnFont / burnH, preview.fontSizePx / preview.rect.height, 0.0005f)
                assertEquals("topMargin/dh 比例必须一致", burnTop / burnH, preview.topMarginPx / preview.rect.height, 0.0005f)
                assertEquals("轨道数在缩放视口下必须与硬压制完全一致", burnLanes, preview.laneCount)
                assertEquals("描边宽度比例必须一致", DanmakuLayout.outlineWidthFor(preview.fontSizePx), preview.outlineWidthPx, 0.001f)
                assertEquals("滚动耗时必须严格走 travelMillisFor", DanmakuLayout.travelMillisFor(1.25f), preview.travelMillis)
                assertEquals("主透明度与描边系数一致", 0.72f * DanmakuLayout.OUTLINE_ALPHA_FACTOR, preview.outlineAlpha, 0.0001f)
                val expectedSc = DanmakuLayout.superChatMetricsFor(preview.rect.width, preview.rect.height, scale)
                assertEquals("SC 卡片宽度与统一公式一致", expectedSc.cardWidth, preview.superChat.cardWidth, 0.001f)
            }
        }
    }

    @Test
    fun `PreviewPanel 去除底部显示弹幕重复按钮并支持字幕与弹幕独立显隐`() {
        val frameFlow = MutableStateFlow<ImageBitmap?>(createTestPreviewFrame(640, 360))
        var popoverOpen = false

        SwingUtilities.invokeAndWait {
            var showDanmakuState by mutableStateOf(true)
            var showSubtitlesState by mutableStateOf(true)
            TypographyScene(IntSize(620, 420), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        var popState by remember { mutableStateOf(popoverOpen) }
                        PreviewPanel(
                            frameFlow = frameFlow,
                            playing = false,
                            label = "第 1 段 · 00:24",
                            playheadMsProvider = { 3_000L },
                            totalMs = 24_000L,
                            hasContent = true,
                            onTogglePlay = {},
                            subtitleCues = sampleCues(),
                            showDanmaku = showDanmakuState,
                            showSubtitles = showSubtitlesState,
                            danmakuItems = sampleDanmaku(),
                            danmakuStyle = DanmakuStyleConfig(),
                            danmakuFilter = DanmakuFilterConfig(),
                            onDanmakuStyleChange = {},
                            onDanmakuFilterChange = {},
                            danmakuPopoverExpanded = popState,
                            onDanmakuPopoverExpandedChange = {
                                popState = it
                                popoverOpen = it
                            },
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                var nodes = scene.semanticsNodes()
                val texts = nodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text } }
                assertFalse("PreviewPanel 底栏不得再出现重复的「显示弹幕」按钮", "显示弹幕" in texts)
                assertTrue("应显示弹幕叠层", nodes.any { it.config.getOrNull(SemanticsProperties.TestTag) == "preview_danmaku_overlay" })
                assertTrue("应显示字幕叠层", nodes.any { it.config.getOrNull(SemanticsProperties.TestTag) == "preview_subtitle_overlay" })
                assertTrue("预览 SC 应渲染网页版电池文案", "500电池" in texts)
                assertFalse("预览 SC 不应再出现旧 ¥ 价格格式", texts.any { it.contains("¥") })

                showDanmakuState = false
                scene.render()
                nodes = scene.semanticsNodes()
                val hiddenTexts = nodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text } }
                assertFalse("关闭 showDanmaku 后应隐藏弹幕叠层", nodes.any { it.config.getOrNull(SemanticsProperties.TestTag) == "preview_danmaku_overlay" })
                assertFalse("关闭 showDanmaku 后应隐藏网页版 SC 卡片", "500电池" in hiddenTexts)
                assertTrue("关闭弹幕不应影响字幕叠层", nodes.any { it.config.getOrNull(SemanticsProperties.TestTag) == "preview_subtitle_overlay" })

                showSubtitlesState = false
                scene.render()
                nodes = scene.semanticsNodes()
                assertFalse("关闭 showSubtitles 后应隐藏字幕叠层", nodes.any { it.config.getOrNull(SemanticsProperties.TestTag) == "preview_subtitle_overlay" })

                val tuneNode = nodes.first {
                    it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { d -> d == "弹幕样式与过滤设置" }
                }
                scene.pointerDown(tuneNode.boundsInRoot.center)
                scene.pointerUp(tuneNode.boundsInRoot.center)
                scene.render()
                assertTrue("点击设置按钮后应打开弹幕控制浮层状态", popoverOpen)
            }
        }
    }

    @Test
    fun `DanmakuControlPanel 样式与过滤控件更新配置并标红无效高危正则`() {
        var latestStyle = DanmakuStyleConfig()
        var latestFilter = DanmakuFilterConfig(blockedRegexes = listOf("(a+)+", "[unclosed"))

        SwingUtilities.invokeAndWait {
            // 1) 样式 Tab 交互测试
            TypographyScene(IntSize(400, 520), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        var st by remember { mutableStateOf(latestStyle) }
                        DanmakuControlPanel(
                            style = st,
                            filter = latestFilter,
                            onStyleChange = {
                                st = it
                                latestStyle = it
                            },
                            onFilterChange = {},
                            initialTab = DanmakuControlTab.STYLE,
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                val nodes = scene.semanticsNodes()
                for (chipText in listOf("125%", "65%", "半屏", "1.25x")) {
                    val chip = nodes.first {
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == chipText }
                    }
                    scene.pointerDown(chip.boundsInRoot.center)
                    scene.pointerUp(chip.boundsInRoot.center)
                    scene.render()
                }
                assertEquals(1.25f, latestStyle.fontScale, 0.001f)
                assertEquals(0.65f, latestStyle.opacity, 0.001f)
                assertEquals(0.50f, latestStyle.areaRatio, 0.001f)
                assertEquals(1.25f, latestStyle.speedFactor, 0.001f)
            }

            // 2) 过滤 Tab 无效/高危正则实时提醒 + SC 豁免标注 + 密度/窗口预设更新
            TypographyScene(IntSize(400, 760), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        var fl by remember { mutableStateOf(latestFilter) }
                        DanmakuControlPanel(
                            style = latestStyle,
                            filter = fl,
                            onStyleChange = {},
                            onFilterChange = {
                                fl = it
                                latestFilter = it
                            },
                            initialTab = DanmakuControlTab.FILTER,
                            maxHeight = 760.dp,
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                val nodes = scene.semanticsNodes()
                val texts = nodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text } }
                assertTrue("应实时标红提示无效或高危正则，actual=$texts", texts.any { it.contains("无效或高危正则") && it.contains("(a+)+") })
                assertTrue("每秒密度上限必须明确标注 SC 醒目留言豁免，actual=$texts", texts.any { it.contains("SC 醒目留言豁免") })

                val winChip = nodes.first {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == "5s" }
                }
                scene.pointerDown(winChip.boundsInRoot.center)
                scene.pointerUp(winChip.boundsInRoot.center)
                scene.render()
                assertEquals(5_000L, latestFilter.duplicateWindowMillis)

                val densityChip = nodes.first {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == "10/s" }
                }
                scene.pointerDown(densityChip.boundsInRoot.center)
                scene.pointerUp(densityChip.boundsInRoot.center)
                scene.render()
                assertEquals(10, latestFilter.maxPerSecond)
            }
        }
    }

    @Test
    fun `Export 与 QuickClip 样式过滤透传、指纹去重与单次过滤不叠加`() {
        val dummyVideo = temp.newFile("sample.mp4").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val baseReq = QuickClipExportRequest(
            title = "测试切片",
            files = listOf(dummyVideo),
            ranges = listOf(ClipRange(0L, 10_000L)),
            burnDanmaku = true,
            burnSuperChat = true,
            danmakuStyle = DanmakuStyleConfig(fontScale = 1.0f, opacity = 0.85f),
            danmakuFilter = DanmakuFilterConfig(blockedKeywords = listOf("剧透")),
        )
        val changedStyleReq = baseReq.copy(danmakuStyle = DanmakuStyleConfig(fontScale = 1.4f, opacity = 0.85f))
        val changedFilterReq = baseReq.copy(danmakuFilter = DanmakuFilterConfig(blockedKeywords = listOf("广告")))

        assertNotEquals(
            "修改弹幕样式后 QuickClip 去重指纹必须不同",
            EditingExportController.quickClipFingerprint(baseReq),
            EditingExportController.quickClipFingerprint(changedStyleReq),
        )
        assertNotEquals(
            "修改弹幕过滤后 QuickClip 去重指纹必须不同",
            EditingExportController.quickClipFingerprint(baseReq),
            EditingExportController.quickClipFingerprint(changedFilterReq),
        )

        // 显式 null 时回退到 configSnapshot（未初始化 MonitorHost 场景）
        val customCfg = MonitorConfig(
            danmakuStyle = DanmakuStyleConfig(fontScale = 1.35f, opacity = 0.70f),
            danmakuFilter = DanmakuFilterConfig(blockedKeywords = listOf("刷屏"), maxPerSecond = 8),
        )
        assertEquals(1.35f, EditingExportController.resolveDanmakuStyle(null, customCfg).fontScale, 0.001f)
        assertEquals(listOf("刷屏"), EditingExportController.resolveDanmakuFilter(null, customCfg).blockedKeywords)

        // 验证 QuickClip 慢速弹幕回溯窗口与 FilmExporter 单次过滤（SC 豁免密度上限、不二次折叠）
        val slowTravel = DanmakuLayout.travelMillisFor(0.6f)
        val rawItems = listOf(
            DanmakuItem(1_000L, "提前进屏的慢速弹幕", user = "u1", uid = 1L, kind = DanmakuKind.CHAT),
            DanmakuItem(11_000L, "重复刷屏", user = "u2", uid = 2L, kind = DanmakuKind.CHAT),
            DanmakuItem(11_200L, "重复刷屏", user = "u3", uid = 3L, kind = DanmakuKind.CHAT),
            DanmakuItem(11_400L, "屏蔽剧透词", user = "u4", uid = 4L, kind = DanmakuKind.CHAT),
            DanmakuItem(11_500L, "保留SC", user = "u5", uid = 5L, kind = DanmakuKind.SUPER_CHAT, price = 100, holdMillis = 30_000L),
        )
        val sliced = EditingExportController.sliceDanmakuForQuickClip(
            danmaku = rawItems,
            startMs = 10_000L,
            endMs = 20_000L,
            includeNormal = true,
            includeSuperChat = true,
            travelMillis = slowTravel,
        )
        assertTrue("慢速模式下 1000ms 入屏弹幕在 10000ms 切片起点仍应保留", sliced.any { it.text == "提前进屏的慢速弹幕" })

        val spec = DanmakuOverlaySpec(
            items = sliced,
            includeNormal = true,
            includeSuperChat = true,
            style = DanmakuStyleConfig(fontScale = 1.25f, opacity = 0.8f),
            filter = DanmakuFilterConfig(blockedKeywords = listOf("剧透"), collapseDuplicates = true, maxPerSecond = 1),
        )
        val resolved = FilmExporter.resolveFilmDanmakuOverlaySpec(
            burnDanmakuOverlay = spec,
            burnDanmaku = true,
            burnDanmakuFile = null,
            slices = listOf(ExportSlice(dummyVideo, 0L, 10_000L, 0L)),
            danmakuStyle = spec.style,
            danmakuFilter = spec.filter,
            durationOf = { 10_000L },
        )
        assertNotNull(resolved)
        assertEquals("下游 spec 必须清掉 filter 杜绝二次过滤", null, resolved!!.filter)
        assertEquals(1.25f, resolved.effectiveStyle.fontScale, 0.001f)
        assertFalse("关键词命中弹幕应被过滤", resolved.items.any { it.text.contains("剧透") })
        assertTrue("重复弹幕应仅折叠一次为 (x2)", resolved.items.any { it.text == "重复刷屏 (x2)" })
        assertTrue("SC 必须豁免每秒密度上限", resolved.items.any { it.kind == DanmakuKind.SUPER_CHAT && it.text == "保留SC" })
    }

    @Test
    fun `UndoStack 同步恢复时间线片段与项目字幕并持久化落盘`() {
        val projectDir = temp.newFolder("proj-undo-sub")
        val initialSegments = listOf(ClipSegment.Video("v1", ClipSource.session("bili/s1"), ClipRange(0L, 24_000L)))
        val initialProject = ClipProject(name = "口播剪辑", segments = initialSegments)
        val initialCues = sampleCues()
        saveProjectSubtitles(projectDir, initialCues)
        assertEquals(initialCues, loadProjectSubtitles(projectDir))

        val initialDoc = buildSpeechCutDocument(initialCues, 24_000L)
        val undo = UndoStack<EditorUndoSnapshot>(capacity = 20)
        val snapBefore = EditorUndoSnapshot(initialProject, initialCues, initialDoc)

        val cutResult = applySpeechCut(initialSegments, initialCues, initialDoc, collectFillerCutRanges(initialDoc))
        assertTrue("去水词应缩短时间线并更新字幕", cutResult.removedDurationMillis > 0L)
        undo.push(snapBefore)
        saveProjectSubtitles(projectDir, cutResult.cues)
        assertEquals(cutResult.cues, loadProjectSubtitles(projectDir))

        val afterSnap = EditorUndoSnapshot(
            project = initialProject.copy(segments = cutResult.segments),
            projectSubtitles = cutResult.cues,
            speechCutDoc = cutResult.document,
        )
        val undone = undo.undo(afterSnap)
        assertNotNull(undone)
        assertEquals(initialSegments, undone!!.project.segments)
        assertEquals(initialCues, undone.projectSubtitles)
        saveProjectSubtitles(projectDir, undone.projectSubtitles!!)
        assertEquals(initialCues, loadProjectSubtitles(projectDir))

        val redone = undo.redo(undone)
        assertNotNull(redone)
        assertEquals(cutResult.segments, redone!!.project.segments)
        assertEquals(cutResult.cues, redone.projectSubtitles)
    }

    @Test
    fun `撤销恢复null字幕会清除磁盘文件且关闭烧录沿用全局字幕模式`() = runBlocking {
        val projectDir = temp.newFolder("proj-undo-null-sub")
        val project = ClipProject(name = "撤销空字幕")
        val cues = listOf(SubtitleCue(0L, 1_000L, "已保存字幕"))
        val file = projectSubtitlesFile(projectDir)
        saveProjectSubtitles(projectDir, cues)
        assertTrue(file.isFile)

        assertTrue(clearProjectSubtitles(projectDir))
        assertFalse("直接清理应删除 editor_subtitles.jsonl", file.exists())
        saveProjectSubtitles(projectDir, cues)

        val guarded = prepareEditorSpeechCut(
            segments = listOf(ClipSegment.Video("guard", ClipSource.file("media/guard.mp4"), ClipRange(0L, 24_000L))),
            cues = cues,
            document = buildSpeechCutDocument(cues, 24_000L),
            cutRanges = listOf(ClipRange(0L, 24_000L)),
        )
        assertNull("批量删减不得清空整条时间线", guarded.result)
        assertTrue(guarded.warning.orEmpty().contains("清空全部时间线"))

        val nullSubtitleSnapshot = EditorUndoSnapshot(
            project = project,
            projectSubtitles = null,
            speechCutDoc = null,
            timelineRevision = 5L,
            subtitlesTimelineRevision = null,
        )
        val currentSnapshot = EditorUndoSnapshot(
            project = project,
            projectSubtitles = cues,
            speechCutDoc = null,
            timelineRevision = 6L,
            subtitlesTimelineRevision = 6L,
        )
        val undo = UndoStack<EditorUndoSnapshot>()
        undo.push(nullSubtitleSnapshot)
        val restored = undo.undo(currentSnapshot)
        assertNotNull(restored)
        val restoredSnapshot = requireNotNull(restored)
        assertNull("撤销应恢复没有项目级字幕的 null 状态", restoredSnapshot.projectSubtitles)

        val persister = EditorSubtitlePersistenceCoordinator(projectDir)
        assertTrue(persister.persist(persister.reserve(restoredSnapshot.projectSubtitles)))
        assertFalse("撤销回 null 后应删除 editor_subtitles.jsonl", file.exists())

        assertEquals("关闭局部烧录开关时，全局 none 必须生效", "none", resolveEditorSubtitleExportMode("none", false))
        assertEquals("关闭局部烧录开关时，全局 soft 必须生效", "soft", resolveEditorSubtitleExportMode("soft", false))
        assertEquals("显式打开烧录开关仍覆盖为 burn", "burn", resolveEditorSubtitleExportMode("none", true))
    }

    @Test
    fun `渲染暗黑主题剪辑工作台剪口播与1比1弹幕预览及控制面板截图`() {
        val captureDir = (System.getProperty("liverec.editor.captureDir")
            ?: System.getenv("LIVEREC_EDITOR_CAPTURE_DIR"))?.let(::File)?.apply { mkdirs() }
        val cacheDir = temp.newFolder("covers-capture")
        val cache = CoverFrameCache(cacheDir)
        val source1 = ClipSource.session("bili_1/s1")
        val seg1 = ClipSegment.Video("v1", source1, ClipRange(0L, 24_000L))
        val cues = sampleCues()
        val rawDoc = buildSpeechCutDocument(cues, 24_000L)
        // 预先演示删除一条水词以在「显示已删」开启状态下呈现删除线视觉效果
        val cutDemo = applySpeechCut(listOf(seg1), cues, rawDoc, listOf(ClipRange(4_400L, 5_100L)))
        val demoDoc = cutDemo.document
        val firstUtteranceId = demoDoc.utterances.first { !it.deleted }.id
        val demoDanmaku = sampleDanmaku()
        val demoTimestamps = demoDanmaku.map { it.atMillis } + (0..36).map { it * 600L }
        val demoGiftMarkers = listOf(
            GiftHighlightMarker(
                id = "g1",
                atMillis = 8_200L,
                endMillis = 10_200L,
                clipStartMs = 4_200L,
                clipEndMs = 14_200L,
                title = "醒目礼物 x1",
                subtitle = "50元 · 观众D",
                totalYuan = 50.0,
                eventCount = 1,
                hasMember = false,
                hasSuperChat = true,
                primaryKind = DanmakuKind.SUPER_CHAT,
                iconUrl = null,
            ),
            GiftHighlightMarker(
                id = "g2",
                atMillis = 18_500L,
                endMillis = 20_500L,
                clipStartMs = 14_500L,
                clipEndMs = 22_500L,
                title = "舰长开通",
                subtitle = "138元 · 观众E",
                totalYuan = 138.0,
                eventCount = 1,
                hasMember = true,
                hasSuperChat = false,
                primaryKind = DanmakuKind.MEMBER,
                iconUrl = null,
            ),
        )
        val previewFrame = createTestPreviewFrame(640, 360)

        SwingUtilities.invokeAndWait {
            // 截图 1：完整暗黑剪辑工作台（精简顶栏 + 礼物高能/弹幕/字幕集中开关组 + 剪口播 + 1:1 弹幕/SC/字幕预览 + 礼物高能时间线）
            TypographyScene(IntSize(1280, 760), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        var px by remember { mutableFloatStateOf(TimelineMetrics.DEFAULT_PX_PER_SECOND) }
                        var showGiftHighlights by remember { mutableStateOf(true) }
                        var showDanmaku by remember { mutableStateOf(true) }
                        var showSubtitles by remember { mutableStateOf(true) }
                        val safeW = (1280f - 24f - 16f)
                        val (mw, pw, iw) = clampThreeColumnWeights(
                            material = 0.27f,
                            preview = 0.50f,
                            inspector = 0.23f,
                            minMaterial = 240f / safeW,
                            minPreview = 360f / safeW,
                            minInspector = 210f / safeW,
                        )
                        Column(Modifier.fillMaxSize().background(EditorColors.Background)) {
                            ClipEditorTopBar(
                                title = "手冲咖啡精华剪辑",
                                subtitle = "2 段 · 00:23",
                                canRename = true,
                                renamingTitle = false,
                                onBack = {},
                                onStartRename = {},
                                onCommitRename = {},
                                onCancelRename = {},
                                onTitleFocusChanged = {},
                                hasVideoSegment = true,
                                onAiHighlightsClick = {},
                                showGiftHighlights = showGiftHighlights,
                                giftHighlightCount = demoGiftMarkers.size,
                                onToggleGiftHighlights = { showGiftHighlights = !showGiftHighlights },
                                showDanmaku = showDanmaku,
                                danmakuCount = demoDanmaku.size,
                                danmakuPopoverOpen = false,
                                onToggleDanmaku = { showDanmaku = !showDanmaku },
                                onToggleDanmakuPopover = {},
                                showSubtitles = showSubtitles,
                                subtitleCount = cutDemo.cues.size,
                                onToggleSubtitles = { showSubtitles = !showSubtitles },
                                canExport = true,
                                exportRunning = false,
                                planningExport = false,
                                onExportClick = {},
                            )
                            HorizontalDivider(color = EditorColors.Divider, thickness = 0.8.dp)

                            val splitMod = Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp)
                            ClipEditorSplitLayout(
                                hasDanmaku = showDanmaku,
                                modifier = splitMod,
                                hasGiftMarkers = showGiftHighlights,
                                stage = { stageSize ->
                                Row(modifier = stageSize.fillMaxWidth().padding(horizontal = 12.dp)) {
                                    Surface(
                                        color = EditorColors.Panel,
                                        shape = AppDimens.RadiusCard,
                                        modifier = Modifier
                                            .weight(mw)
                                            .fillMaxHeight()
                                            .border(0.8.dp, EditorColors.Divider, AppDimens.RadiusCard),
                                    ) {
                                        Column(Modifier.fillMaxSize()) {
                                            EditorLeftPanelModeSwitch(
                                                mode = EditorLeftPanelMode.SPEECH_CUT,
                                                onModeChange = {},
                                                subtitleCount = cutDemo.cues.size,
                                                modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 10.dp),
                                            )
                                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                                SpeechCutPanel(
                                                    document = demoDoc,
                                                    options = SpeechCutOptions(),
                                                    onOptionsChange = {},
                                                    playheadMsProvider = { 7_000L },
                                                    hasSegments = true,
                                                    hasSubtitles = true,
                                                    selectedSegment = SpeechCutSelectedSegmentInfo("v1", 0, demoDoc.totalDurationMillis, true),
                                                    recognitionProgress = null,
                                                    onRecognize = { _, _ -> },
                                                    onCancelRecognition = {},
                                                    onSeek = {},
                                                    onCutSilences = {},
                                                    onCutFillers = {},
                                                    onDeleteEntries = {},
                                                    onSplitAtMillis = {},
                                                    canUndo = true,
                                                    onUndo = {},
                                                    embedded = true,
                                                    initialShowDeleted = true,
                                                    initialSelectedEntryIds = setOf(firstUtteranceId),
                                                    initialSearchQuery = "咖啡",
                                                )
                                            }
                                        }
                                    }
                                    VerticalSplitter(onDelta = {})
                                    PreviewPanel(
                                        frameFlow = MutableStateFlow(previewFrame),
                                        playing = false,
                                        label = "第 1 段 · 00:23",
                                        playheadMsProvider = { 4_600L },
                                        totalMs = demoDoc.totalDurationMillis,
                                        hasContent = true,
                                        onTogglePlay = {},
                                        subtitleCues = cutDemo.cues,
                                        showDanmaku = showDanmaku,
                                        showSubtitles = showSubtitles,
                                        danmakuItems = demoDanmaku,
                                        danmakuStyle = DanmakuStyleConfig(fontScale = 1.0f, opacity = 0.88f, areaRatio = 0.75f),
                                        danmakuFilter = DanmakuFilterConfig(),
                                        modifier = Modifier.weight(pw).fillMaxHeight(),
                                    )
                                    VerticalSplitter(onDelta = {})
                                    InspectorPanel(
                                        segments = cutDemo.segments,
                                        selectedIndex = 0,
                                        materialLabel = "手冲咖啡直播回放",
                                        onJumpTo = {},
                                        onDelete = {},
                                        onVideoTrimById = { _, _, _ -> },
                                        onVideoResetTrimById = {},
                                        onVideoAudioSpeedChangeById = { _, _, _, _ -> },
                                        canResetTrim = true,
                                        canSplit = true,
                                        onSplit = {},
                                        onMoveLeft = {},
                                        onMoveRight = {},
                                        selectedSegmentHasSubtitles = true,
                                        onRecognizeSegmentSubtitles = { _, _ -> },
                                        onOpenDanmakuSettings = {},
                                        modifier = Modifier.weight(iw).fillMaxHeight(),
                                    )
                                }
                            }) { timelineSize ->
                                TimelineView(
                                    segments = cutDemo.segments,
                                    selectedIndex = 0,
                                    playheadMs = 4_600L,
                                    pxPerSecond = px,
                                    magnetEnabled = true,
                                    canUndo = true,
                                    canRedo = false,
                                    canSplit = true,
                                    segmentCovers = emptyMap(),
                                    coverCache = cache,
                                    onSelect = {},
                                    onSeek = {},
                                    onScrubStart = {},
                                    onScrubEnd = {},
                                    onMove = { _, _ -> },
                                    onResizeStart = {},
                                    onResize = { _, _, _ -> },
                                    onResizeEnd = {},
                                    onZoomChange = { px = it },
                                    onFit = { vp ->
                                        px = TimelineMetrics.fitPxPerSecond(demoDoc.totalDurationMillis, (vp - 12f).coerceAtLeast(1f))
                                    },
                                    onToggleMagnet = {},
                                    onSplit = {},
                                    onDelete = {},
                                    onUndo = {},
                                    onRedo = {},
                                    onTrackBounds = {},
                                    danmakuTimestamps = demoTimestamps,
                                    playheadMsProvider = { 4_600L },
                                    giftMarkers = demoGiftMarkers,
                                    showDanmaku = showDanmaku,
                                    showGiftHighlights = showGiftHighlights,
                                    modifier = timelineSize.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
                                )
                            }
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                val texts = scene.semanticsNodes().flatMap {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text }
                }
                assertTrue("工作台应呈现剪口播、片段字幕与集中开关组", texts.any { it == "智能剪口播" } && texts.any { it == "片段字幕" } && texts.any { it == "礼物高能" } && texts.any { it == "弹幕" } && texts.any { it == "字幕" })
                assertTrue("主轨轨头应标明高能", texts.any { it == "主轨 · 高能" })
                assertTrue("剪辑预览区应渲染网页版 SC 电池卡片", texts.any { it == "500电池" } && texts.any { it == "咖啡重度爱好者" })
                assertFalse("底栏与顶栏不得再出现重复按钮", texts.any { it in listOf("显示弹幕", "烧录弹幕", "烧录字幕", "字幕样式") })
                if (captureDir != null) {
                    ImageIO.write(scene.snapshot(), "png", File(captureDir, "clip-editor-speech-cut-and-danmaku.png"))
                }
            }

            // 截图 2：弹幕样式与过滤控制面板（样式 Tab + 过滤 Tab + 实时无效正则告警 + 1:1 预览对照）
            TypographyScene(IntSize(1180, 620), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(EditorColors.Background)
                                .padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PreviewPanel(
                                frameFlow = MutableStateFlow(previewFrame),
                                playing = false,
                                label = "1:1 等比预览 · 字号 125% · 透明度 85% · 3/4 屏",
                                playheadMsProvider = { 4_600L },
                                totalMs = 24_000L,
                                hasContent = true,
                                onTogglePlay = {},
                                showDanmaku = true,
                                danmakuItems = demoDanmaku,
                                danmakuStyle = DanmakuStyleConfig(fontScale = 1.25f, opacity = 0.85f, areaRatio = 0.75f, speedFactor = 1.0f),
                                danmakuFilter = DanmakuFilterConfig(),
                                onDanmakuStyleChange = {},
                                onDanmakuFilterChange = {},
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                            DanmakuControlPanel(
                                style = DanmakuStyleConfig(fontScale = 1.25f, opacity = 0.85f, areaRatio = 0.75f, speedFactor = 1.0f),
                                filter = DanmakuFilterConfig(),
                                onStyleChange = {},
                                onFilterChange = {},
                                initialTab = DanmakuControlTab.STYLE,
                                maxHeight = 600.dp,
                                modifier = Modifier.width(348.dp).fillMaxHeight(),
                            )
                            DanmakuControlPanel(
                                style = DanmakuStyleConfig(),
                                filter = DanmakuFilterConfig(
                                    blockedKeywords = listOf("剧透", "广告"),
                                    blockedRegexes = listOf("^6{5,}$", "(a+)+"),
                                    blockedUsers = listOf("刷屏号", "10086"),
                                    collapseDuplicates = true,
                                    duplicateWindowMillis = 5_000L,
                                    filterEmoteOnly = true,
                                    maxPerSecond = 10,
                                ),
                                onStyleChange = {},
                                onFilterChange = {},
                                initialTab = DanmakuControlTab.FILTER,
                                maxHeight = 600.dp,
                                modifier = Modifier.width(348.dp).fillMaxHeight(),
                            )
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                if (captureDir != null) {
                    ImageIO.write(scene.snapshot(), "png", File(captureDir, "clip-editor-danmaku-control-popover.png"))
                }
            }
        }
    }

    @Test
    fun `DanmakuControlPanel 对齐 15秒预设并支持点击时间窗读数直输小数秒与钳位`() {
        assertEquals(500L, parseDanmakuDuplicateWindowMillis("0.1"))
        assertEquals(1_500L, parseDanmakuDuplicateWindowMillis("１．５"))
        assertEquals(2_500L, parseDanmakuDuplicateWindowMillis("2.5"))
        assertEquals(2_500L, parseDanmakuDuplicateWindowMillis("２。５"))
        assertEquals(15_000L, parseDanmakuDuplicateWindowMillis("28"))
        assertNull(parseDanmakuDuplicateWindowMillis(""))
        assertNull(parseDanmakuDuplicateWindowMillis("-1"))
        assertNull(parseDanmakuDuplicateWindowMillis("－１"))

        var latestFilter = DanmakuFilterConfig(collapseDuplicates = true, duplicateWindowMillis = 3_000L)
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(400, 760), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        var fl by remember { mutableStateOf(latestFilter) }
                        DanmakuControlPanel(
                            style = DanmakuStyleConfig(),
                            filter = fl,
                            onStyleChange = {},
                            onFilterChange = {
                                fl = it
                                latestFilter = it
                            },
                            initialTab = DanmakuControlTab.FILTER,
                            maxHeight = 760.dp,
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                // 1) 验证 15s 预设胶囊补齐且可点选
                val chip15s = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == "15s" }
                }
                scene.pointerDown(chip15s.boundsInRoot.center)
                scene.pointerUp(chip15s.boundsInRoot.center)
                scene.render()
                assertEquals(15_000L, latestFilter.duplicateWindowMillis)

                // 2) 点击读数进入直输，输入 2.5 并按 Enter 提交
                val readout = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "danmaku-dup-window-readout"
                }
                scene.pointerDown(readout.boundsInRoot.center)
                scene.pointerUp(readout.boundsInRoot.center)
                scene.render()

                val input = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "danmaku-dup-window-input"
                }
                input.config.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString("2.5"))
                scene.render()
                scene.press(Key.Enter)
                assertEquals(2_500L, latestFilter.duplicateWindowMillis)

                val texts = scene.semanticsNodes().flatMap {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text }
                }
                assertTrue("提交 2.5 后读数应显示 2.5s，actual=$texts", "2.5s" in texts)
            }
        }
    }

    @Test
    fun `SpeechCutPanel 静音阈值与呼吸留白支持自定义精确值与边界钳位`() {
        assertEquals(200L, parseSpeechCutSilenceThresholdMillis("0.05"))
        assertEquals(200L, parseSpeechCutSilenceThresholdMillis("0.2"))
        assertEquals(1_500L, parseSpeechCutSilenceThresholdMillis("１．５"))
        assertEquals(2_500L, parseSpeechCutSilenceThresholdMillis("2.5"))
        assertEquals(5_000L, parseSpeechCutSilenceThresholdMillis("9.0"))
        assertNull(parseSpeechCutSilenceThresholdMillis(""))

        assertEquals(0L, parseSpeechCutPaddingMillis("0"))
        assertEquals(150L, parseSpeechCutPaddingMillis("１５０"))
        assertEquals(350L, parseSpeechCutPaddingMillis("350"))
        assertEquals(500L, parseSpeechCutPaddingMillis("999"))
        assertNull(parseSpeechCutPaddingMillis(""))

        val doc = buildSpeechCutDocument(sampleCues(), totalDurationMillis = 24_000L, options = SpeechCutOptions())
        var latestOptions = SpeechCutOptions(minPauseMillis = 600L, keepPausePaddingMillis = 120L)

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(360, 640), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        var opts by remember { mutableStateOf(latestOptions) }
                        SpeechCutPanel(
                            document = doc,
                            options = opts,
                            onOptionsChange = {
                                opts = it
                                latestOptions = it
                            },
                            playheadMsProvider = { 0L },
                            hasSegments = true,
                            hasSubtitles = true,
                            selectedSegment = null,
                            recognitionProgress = null,
                            onRecognize = { _, _ -> },
                            onCancelRecognition = {},
                            onSeek = {},
                            onCutSilences = {},
                            onCutFillers = {},
                            onDeleteEntries = {},
                            onSplitAtMillis = {},
                            canUndo = false,
                            onUndo = {},
                        )
                    }
                }
            }.use { scene ->
                fun clickTag(tag: String) {
                    val node = scene.semanticsNodes().first {
                        it.config.getOrNull(SemanticsProperties.TestTag) == tag
                    }
                    scene.pointerDown(node.boundsInRoot.center)
                    scene.pointerUp(node.boundsInRoot.center)
                    scene.render()
                }

                scene.render()
                // 打开阈值/留白下拉
                val tuneChip = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == "0.6s" }
                }
                scene.pointerDown(tuneChip.boundsInRoot.center)
                scene.pointerUp(tuneChip.boundsInRoot.center)
                scene.render()

                // 1) 自定义静音阈值 -> 输入 2.5 并应用
                clickTag("speech-cut-threshold-custom-chip")
                val thInput = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "speech-cut-threshold-input"
                }
                thInput.config.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString("2.5"))
                scene.render()
                clickTag("speech-cut-threshold-apply")
                assertEquals(2_500L, latestOptions.minPauseMillis)

                // 2) 自定义呼吸留白 -> 输入 350 并应用
                clickTag("speech-cut-padding-custom-chip")
                val padInput = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "speech-cut-padding-input"
                }
                padInput.config.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString("350"))
                scene.render()
                clickTag("speech-cut-padding-apply")
                assertEquals(350L, latestOptions.keepPausePaddingMillis)
            }
        }
    }

    @Test
    fun `InspectorPanel 视频切片支持 0_1s 1s 5s 步长切换、时间码秒数直输与区间防倒挂约束`() {
        assertEquals(12_500L, parseVideoTrimMillis("12.5"))
        assertEquals(1_500L, parseVideoTrimMillis("１．５"))
        assertEquals(12_500L, parseVideoTrimMillis("12.5s"))
        assertEquals(90_000L, parseVideoTrimMillis("01:30"))
        assertEquals(90_000L, parseVideoTrimMillis("０１：３０"))
        assertEquals(3_723_500L, parseVideoTrimMillis("01:02:03.5"))
        assertEquals(3_723_500L, parseVideoTrimMillis("０１：０２：０３．５"))
        assertEquals("01:30.5", sanitizeVideoTrimInput("０１：３０．５"))
        assertEquals(3_500L, parseStillDurationMillis("３．５"))
        assertEquals("3.5", sanitizeSecondsInput("３．５"))
        assertNull(parseVideoTrimMillis(""))
        assertNull(parseVideoTrimMillis("-5"))
        assertNull(parseVideoTrimMillis("－５"))
        assertNull(parseVideoTrimMillis("01:75"))

        val seg2x = ClipSegment.Video(
            id = "v-speed",
            source = ClipSource.session("bili/s1"),
            range = ClipRange(10_000L, 20_000L),
            speed = 2f,
        )
        // 2x 倍速下 minSource = 200ms：入点试图设到 25s 时必须钳位到 19_800ms（delta = +9_800ms）
        assertEquals(9_800L, computeVideoTrimTargetDeltaMillis(seg2x, TrimEdge.LEFT, 25_000L))
        // 出点试图设到 5s 时必须钳位到 10_200ms（delta = -9_800ms）
        assertEquals(-9_800L, computeVideoTrimTargetDeltaMillis(seg2x, TrimEdge.RIGHT, 5_000L))
        // 出点超源素材总长 30s 时必须钳位到 30s（delta = +10_000ms）
        assertEquals(10_000L, computeVideoTrimTargetDeltaMillis(seg2x, TrimEdge.RIGHT, 99_000L, maxSourceMillis = 30_000L))

        val maxSourceMs = 60_000L
        var currentSeg = ClipSegment.Video(
            id = "v1",
            source = ClipSource.session("bili/s1"),
            range = ClipRange(10_000L, 30_000L),
        )
        val trimEvents = mutableListOf<Triple<String, TrimEdge, Long>>()

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(280, 720), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        var segState by remember { mutableStateOf(currentSeg) }
                        InspectorPanel(
                            segments = listOf(segState),
                            selectedIndex = 0,
                            materialLabel = "测试视频",
                            onJumpTo = {},
                            onDelete = {},
                            onVideoTrimById = { id, edge, delta ->
                                trimEvents += Triple(id, edge, delta)
                                val nextRange = when (edge) {
                                    TrimEdge.LEFT -> ClipRange(
                                        (segState.inMillis + delta).coerceIn(0L, segState.outMillis - 100L),
                                        segState.outMillis,
                                    )
                                    TrimEdge.RIGHT -> ClipRange(
                                        segState.inMillis,
                                        (segState.outMillis + delta).coerceIn(segState.inMillis + 100L, maxSourceMs),
                                    )
                                }
                                segState = segState.copy(range = nextRange)
                                currentSeg = segState
                            },
                            onVideoResetTrimById = {},
                            onVideoAudioSpeedChangeById = { _, _, _, _ -> },
                            canResetTrim = true,
                        )
                    }
                }
            }.use { scene ->
                fun clickTag(tag: String) {
                    val node = scene.semanticsNodes().first {
                        it.config.getOrNull(SemanticsProperties.TestTag) == tag
                    }
                    scene.pointerDown(node.boundsInRoot.center)
                    scene.pointerUp(node.boundsInRoot.center)
                    scene.render()
                }

                scene.render()
                // 1) 切 0.1s 步长，点入点 + 步进 -> 10_100ms
                clickTag("inspector-trim-step-0.1s")
                clickTag("inspector-trim-in-plus")
                assertEquals(10_100L, currentSeg.inMillis)
                assertEquals(100L, trimEvents.last().third)

                // 2) 切 5s 步长，点出点 − 步进 -> 25_000ms
                clickTag("inspector-trim-step-5s")
                clickTag("inspector-trim-out-minus")
                assertEquals(25_000L, currentSeg.outMillis)
                assertEquals(-5_000L, trimEvents.last().third)

                // 3) 直接向入点输入 15.5 秒并按 Enter -> 15_500ms
                val inInput = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "inspector-trim-in-input"
                }
                scene.pointerDown(inInput.boundsInRoot.center)
                scene.pointerUp(inInput.boundsInRoot.center)
                scene.render()
                inInput.config.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString("15.5"))
                scene.render()
                scene.press(Key.Enter)
                assertEquals(15_500L, currentSeg.inMillis)

                // 4) 入点试图输入 40 秒（>= 出点 25s），必须被钳位到 24_900ms，绝不倒挂
                val inInputClamp = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "inspector-trim-in-input"
                }
                inInputClamp.config.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString("40"))
                scene.render()
                scene.press(Key.Enter)
                assertEquals(24_900L, currentSeg.inMillis)
                assertTrue("入点必须严格小于出点", currentSeg.inMillis < currentSeg.outMillis)

                // 5) 未做输入仅聚焦再失焦（dirtyInput == false）绝不触发多余回调
                val countBeforeBlur = trimEvents.size
                val outInput = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "inspector-trim-out-input"
                }
                scene.pointerDown(outInput.boundsInRoot.center)
                scene.pointerUp(outInput.boundsInRoot.center)
                scene.render()
                clickTag("inspector-trim-step-1s")
                assertEquals("未修改内容时失焦不得误提交回调", countBeforeBlur, trimEvents.size)
            }
        }
    }

    private fun createTestPreviewFrame(w: Int, h: Int): ImageBitmap {
        val bytes = ByteArray(w * h * 4)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = (y * w + x) * 4
                val vignette = 1f - 0.35f * (kotlin.math.abs(x - w / 2f) / (w / 2f))
                bytes[idx] = ((68 + x * 70 / w) * vignette).toInt().coerceIn(0, 255).toByte()      // B
                bytes[idx + 1] = ((52 + y * 95 / h) * vignette).toInt().coerceIn(0, 255).toByte()  // G
                bytes[idx + 2] = ((44 + (w - x) * 80 / w) * vignette).toInt().coerceIn(0, 255).toByte() // R
                bytes[idx + 3] = 255.toByte()
            }
        }
        val bmp = Bitmap()
        bmp.allocPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
        bmp.installPixels(bytes)
        return bmp.asComposeImageBitmap()
    }
}
