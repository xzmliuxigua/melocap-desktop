package com.liverec.desktop.ui.editing

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.data.ClipEditorLayoutPrefs
import com.liverec.desktop.data.ConfigCodec
import com.liverec.desktop.data.ConfigTransfer
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.editing.ClipExportOptions
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.editing.SpeechCutOptions
import com.liverec.desktop.editing.buildSpeechCutDocument
import com.liverec.desktop.translate.SubtitleCue
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.components.LocalWindowChromeActions
import com.liverec.desktop.ui.components.WindowChromeActions
import com.liverec.desktop.ui.screens.ClipEditorTopBar
import com.liverec.desktop.ui.screens.editorRootKeyShortcuts
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.EditorTheme
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.json.JSONArray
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
import javax.swing.SwingUtilities
import kotlin.math.abs

class Batch5aClipEditorWorkbenchTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun testFrame(width: Int = 640, height: Int = 360): ImageBitmap {
        val bitmap = Bitmap().apply {
            allocPixels(ImageInfo(width, height, ColorType.N32, ColorAlphaType.PREMUL))
            erase(0xFF1F242D.toInt())
        }
        return bitmap.asComposeImageBitmap()
    }

    private fun sampleCues(): List<SubtitleCue> = listOf(
        SubtitleCue(0L, 4_000L, "开场欢迎大家来到直播间"),
        SubtitleCue(6_000L, 10_000L, "今天先把核心功能讲清楚"),
    )

    @Test
    fun `ClipEditorLayoutPrefs 本机编解码与跨端导入导出隔离正确`() {
        val bad = ClipEditorLayoutPrefs(
            leftCollapsed = true,
            inspectorCollapsed = false,
            stageFraction = Float.NaN,
            materialWeight = -1f,
            previewWeight = 5f,
            inspectorWeight = Float.POSITIVE_INFINITY,
        ).sanitized()
        assertTrue(bad.leftCollapsed)
        assertFalse(bad.inspectorCollapsed)
        assertEquals(ClipEditorLayoutPrefs.DEFAULT_STAGE_FRACTION, bad.stageFraction, 1e-4f)
        assertEquals(1f, bad.materialWeight + bad.previewWeight + bad.inspectorWeight, 1e-3f)

        val custom = ClipEditorLayoutPrefs(
            leftCollapsed = true,
            inspectorCollapsed = true,
            stageFraction = 0.66f,
            materialWeight = 0.25f,
            previewWeight = 0.50f,
            inspectorWeight = 0.25f,
        )
        val cfg = MonitorConfig(clipEditorLayout = custom)
        val json = JSONObject(ConfigCodec.encodeConfig(cfg).toString())
        assertTrue(json.has("clipEditorLayout"))
        assertEquals(custom, ConfigCodec.decodeConfig(json).clipEditorLayout)

        // 跨端导出必须剥离本机工作台布局；导入远端配置时必须保留本机设置
        val exported = JSONObject(ConfigTransfer.export(cfg, emptyList(), 1_700_000_000_000L))
        assertFalse(exported.getJSONObject("config").has("clipEditorLayout"))

        val incoming = ConfigTransfer.parse(
            JSONObject()
                .put("kind", ConfigTransfer.KIND)
                .put("version", ConfigTransfer.FORMAT_VERSION)
                .put(
                    "config",
                    JSONObject().put(
                        "clipEditorLayout",
                        JSONObject()
                            .put("leftCollapsed", false)
                            .put("inspectorCollapsed", false)
                            .put("stageFraction", 0.45),
                    ),
                )
                .put("streamers", JSONArray())
                .toString(),
        )!!
        val merged = ConfigTransfer.applyImportedConfig(cfg, incoming)
        assertEquals(custom, merged.clipEditorLayout)
    }

    @Test
    fun `PanelWeights 折叠让渡与非对称分隔条拖拽保持权重总和守恒`() {
        val (mOnly, pOnly, iOnly) = resolveVisibleThreeColumnWeights(
            material = 0.22f,
            preview = 0.54f,
            inspector = 0.24f,
            leftCollapsed = false,
            inspectorCollapsed = true,
        )
        assertEquals(0f, iOnly, 1e-4f)
        assertEquals(0.22f, mOnly, 1e-4f)
        assertEquals(0.78f, pOnly, 1e-4f)

        val (mBoth, pBoth, iBoth) = resolveVisibleThreeColumnWeights(
            material = 0.22f,
            preview = 0.54f,
            inspector = 0.24f,
            leftCollapsed = true,
            inspectorCollapsed = true,
        )
        assertEquals(0f, mBoth, 1e-4f)
        assertEquals(1f, pBoth, 1e-4f)
        assertEquals(0f, iBoth, 1e-4f)

        val (dm, dp, di) = dragLeftPanelSplitter(
            material = 0.22f,
            preview = 0.54f,
            inspector = 0.24f,
            delta = 0.12f,
            minMaterial = 0.18f,
            minPreview = 0.28f,
            minInspector = 0.18f,
            inspectorCollapsed = true,
        )
        assertEquals(1f, dm + dp + di, 1e-4f)
        assertEquals(0.24f, di, 1e-4f)
        assertTrue(dm in 0.18f..0.55f)
    }

    @Test
    fun `问号快捷键解析与文本编辑态屏蔽正确`() {
        assertEquals(
            EditorShortcut.SHOW_HELP,
            EditorShortcut.resolveKey(Key.Slash, ctrl = false, shift = true, textEditing = false),
        )
        assertEquals(
            EditorShortcut.SHOW_HELP,
            EditorShortcut.resolve("?", ctrl = false, shift = true, textEditing = false),
        )
        assertNull(
            EditorShortcut.resolveKey(Key.Slash, ctrl = false, shift = true, textEditing = true),
        )
        assertNull(
            EditorShortcut.resolveKey(Key.Slash, ctrl = true, shift = true, textEditing = false),
        )
    }

    @Test
    fun `顶栏隐藏禁用AI爆点占位并保持导出阻塞校验一致及支持问号速查`() {
        val badOptions = ClipExportOptions(
            burnDanmaku = true,
            includeNormalDanmaku = false,
            includeSuperChat = false,
            burnGiftBanners = false,
        )
        val reason = clipExportBlockingReason(badOptions)
        assertNotNull(reason)

        var helpToggled = 0
        var saveClicked = 0
        val chrome = WindowChromeActions(isMaximized = false, onMinimize = {}, onToggleMaximize = {}, onClose = {})
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(980, 120), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    CompositionLocalProvider(LocalWindowChromeActions provides chrome) {
                        EditorTheme {
                            ClipEditorTopBar(
                                title = "顶栏状态测试",
                                subtitle = "1 段 · 00:30",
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
                                canExport = reason == null,
                                exportRunning = false,
                                planningExport = false,
                                onExportClick = {},
                                dirty = true,
                                saveFailed = false,
                                onSaveStatusClick = { saveClicked++ },
                                shortcutHelpOpen = false,
                                onToggleShortcutHelp = { helpToggled++ },
                                exportBlockedReason = reason,
                            )
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                val nodes = scene.semanticsNodes()
                val texts = nodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text } }
                assertFalse("未开放 AI 爆点时不应渲染禁用占位按钮", texts.any { it.contains("AI 爆点") })
                assertTrue("应显示待保存状态胶囊", "待保存" in texts)

                val exportNode = nodes.first {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == "导出成片" }
                }
                assertTrue("导出前置条件不满足时顶栏按钮也必须禁用", exportNode.config.contains(SemanticsProperties.Disabled))

                val saveNode = nodes.first {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == "待保存" }
                }
                scene.pointerDown(saveNode.boundsInRoot.center)
                scene.pointerUp(saveNode.boundsInRoot.center)
                scene.render()
                assertEquals(1, saveClicked)

                val helpBtn = nodes.first { it.config.getOrNull(SemanticsProperties.TestTag) == "btn_shortcut_help" }
                scene.pointerDown(helpBtn.boundsInRoot.center)
                scene.pointerUp(helpBtn.boundsInRoot.center)
                scene.render()
                assertEquals(1, helpToggled)
            }
        }
    }

    @Test
    fun `PreviewPanel 窄宽播控严格居中且字幕编辑模式允许点击空白画面切播`() {
        val frameFlow = MutableStateFlow<ImageBitmap?>(testFrame())
        var playToggles = 0
        var dragUpdates = 0

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(360, 320), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        PreviewPanel(
                            frameFlow = frameFlow,
                            playing = false,
                            label = "第 1 段 · 00:10",
                            playheadMsProvider = { 2_000L },
                            totalMs = 10_000L,
                            hasContent = true,
                            onTogglePlay = { playToggles++ },
                            subtitleCues = sampleCues(),
                            subtitleStyle = SubtitleStyleConfig(posYPercent = 82),
                            subtitleAdjusting = true,
                            onSubtitlePositionChange = { _, _ -> dragUpdates++ },
                            onDanmakuStyleChange = {},
                            onDanmakuFilterChange = {},
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                val nodes = scene.semanticsNodes()
                val playBtn = nodes.first {
                    it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { d -> d == "播放" }
                }
                assertTrue(
                    "窄宽下播放按钮中心(${playBtn.boundsInRoot.center.x})应接近容器水平中心(180f)",
                    abs(playBtn.boundsInRoot.center.x - 180f) <= 10f,
                )

                // 点击视频画布顶部空白区域（避开底部字幕框）仍应可触发播放/暂停
                scene.pointerDown(Offset(180f, 48f))
                scene.pointerUp(Offset(180f, 48f))
                scene.render()
                assertEquals(1, playToggles)
                assertEquals(0, dragUpdates)
            }
        }
    }

    @Test
    fun `VerticalSplitter 聚焦时保留无障碍步进但不拦截空格播放快捷键`() {
        val triggered = mutableListOf<EditorShortcut>()
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(80, 240), 1f) {
                LiveRecDesktopTheme(isDark = false) {
                    EditorTheme {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .focusable()
                                .editorRootKeyShortcuts(
                                    enabled = true,
                                    textEditing = false,
                                    onShortcut = { triggered += it },
                                ),
                        ) {
                            VerticalSplitter(onDelta = {})
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                val nodes = scene.semanticsNodes()
                val splitter = nodes.first {
                    it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().contains("调整左右面板宽度")
                }
                assertNotNull(splitter.config.getOrNull(SemanticsActions.CustomActions))
                assertTrue(splitter.config[SemanticsActions.RequestFocus].action?.invoke() == true)
                scene.render()
                scene.press(Key.Spacebar)
                assertEquals(listOf(EditorShortcut.TOGGLE_PLAY), triggered)
            }
        }
    }

    @Test
    fun `MaterialLibrary与SpeechCut保留跨模式会话态且属性栏摘重修正撤销文案`() {
        val dir = temp.newFolder("batch5a-left")
        val source = ClipSource.session("bili/s1")
        val item = MaterialItem(
            id = materialIdOf(source),
            tab = MaterialTab.RECORDING,
            source = source,
            title = "测试场次录播",
            subtitle = "12-12 10:00",
            file = File(dir, "s1.flv"),
            coverFile = null,
        )
        val cache = CoverFrameCache(temp.newFolder("covers-b5a"))
        val doc = buildSpeechCutDocument(sampleCues(), 12_000L, SpeechCutOptions())
        var refreshCount = 0
        var undoCount = 0

        SwingUtilities.invokeAndWait {
            var showMaterials by mutableStateOf(true)
            TypographyScene(IntSize(340, 620), 1f) {
                val matState = remember { MaterialLibrarySessionState() }
                val speechState = remember { SpeechCutSessionState(initialSelectedEntryIds = setOf(doc.entries.first().id)) }
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        if (showMaterials) {
                            MaterialLibraryPanel(
                                items = listOf(item),
                                loading = false,
                                addedIds = setOf(item.id),
                                coverCache = cache,
                                onAdd = {},
                                onImport = {},
                                onRefresh = { refreshCount++ },
                                onDrag = { _, _ -> },
                                onDragEnd = { _, _ -> },
                                sessionState = matState,
                            )
                        } else {
                            SpeechCutPanel(
                                document = doc,
                                options = SpeechCutOptions(),
                                onOptionsChange = {},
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
                                canUndo = true,
                                onUndo = { undoCount++ },
                                sessionState = speechState,
                            )
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                var nodes = scene.semanticsNodes()
                val refreshNode = nodes.first {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == "刷新" }
                }
                scene.pointerDown(refreshNode.boundsInRoot.center)
                scene.pointerUp(refreshNode.boundsInRoot.center)
                scene.render()
                assertEquals(1, refreshCount)

                val searchInput = nodes.first { it.config.contains(SemanticsProperties.EditableText) }
                searchInput.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("测试场次"))
                scene.render()

                // 切到剪口播再切回素材库，检索词应完整保留，且选中操作条显示「撤销」而非「恢复」
                showMaterials = false
                scene.render()
                nodes = scene.semanticsNodes()
                val speechTexts = nodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text } }
                assertTrue("剪口播选中操作条应使用准确的「撤销」文案", "撤销" in speechTexts)
                assertFalse("剪口播选中操作条不应继续使用易混淆的「恢复」文案", "恢复" in speechTexts)
                val undoNode = nodes.first {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == "撤销" }
                }
                scene.pointerDown(undoNode.boundsInRoot.center)
                scene.pointerUp(undoNode.boundsInRoot.center)
                scene.render()
                assertEquals(1, undoCount)

                showMaterials = true
                scene.render()
                val restoredInput = scene.semanticsNodes().first { it.config.contains(SemanticsProperties.EditableText) }
                assertEquals("测试场次", restoredInput.config[SemanticsProperties.EditableText].text)
            }
        }

        // InspectorPanel 摘要置顶且无方向颠倒提示 / 重复裁左裁右行；TimelineToolChip 激活态亮起不再被 action 分支覆盖
        val seg = ClipSegment.Video("v1", source, ClipRange(0L, 10_000L))
        var collapsedInspector = 0
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(300, 560), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        Surface(color = EditorColors.Background, modifier = Modifier.fillMaxSize()) {
                            InspectorPanel(
                                segments = listOf(seg),
                                selectedIndex = 0,
                                materialLabel = "片段摘要测试",
                                onJumpTo = {},
                                onDelete = {},
                                onSplit = {},
                                onMoveLeft = {},
                                onMoveRight = {},
                                onTrimLeftToPlayhead = {},
                                onTrimRightToPlayhead = {},
                                onFreezeFrame = {},
                                onCollapse = { collapsedInspector++ },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                val nodes = scene.semanticsNodes()
                val texts = nodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text } }
                assertFalse("不应再展示与卡片顺序矛盾的下滑提示", texts.any { it.contains("下滑调区间") })
                assertFalse("不应在属性栏重复渲染时间线工具条的裁左按钮", "裁左" in texts)
                assertFalse("不应在属性栏重复渲染时间线工具条的裁右按钮", "裁右" in texts)
                assertTrue("核心片段摘要应在顶部展示", "片段 · 类型" in texts)

                val collapseNode = nodes.first {
                    it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { d -> d == "折叠属性检视栏" }
                }
                scene.pointerDown(collapseNode.boundsInRoot.center)
                scene.pointerUp(collapseNode.boundsInRoot.center)
                scene.render()
                assertEquals(1, collapsedInspector)
            }
        }

        // TimelineToolChip 在 action=true 且 checked=true 时激活态必须使用克制的高亮底色 AccentSoft（而非 Raised）
        var expectedAccentSoft = androidx.compose.ui.graphics.Color.Transparent
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(200, 80), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        expectedAccentSoft = EditorColors.AccentSoft
                        Box(modifier = Modifier.background(EditorColors.Panel)) {
                            TimelineToolChip(
                                label = "设入点",
                                checked = true,
                                onClick = {},
                                action = true,
                            )
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                val img = scene.snapshot()
                val node = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == "设入点" }
                }
                val b = node.boundsInRoot
                val cornerColor = androidx.compose.ui.graphics.Color(
                    img.getRGB(
                        (b.left.toInt() + 2).coerceIn(0, img.width - 1),
                        b.center.y.toInt().coerceIn(0, img.height - 1),
                    ),
                )
                assertTrue(
                    "已设入点处于 checked=true 且 action=true 时，背景应高亮 AccentSoft($expectedAccentSoft) 而非 Raised($cornerColor)",
                    colorNear(cornerColor, expectedAccentSoft),
                )
            }
        }
    }

    private fun colorNear(a: androidx.compose.ui.graphics.Color, b: androidx.compose.ui.graphics.Color): Boolean =
        abs(a.red - b.red) < 0.08f && abs(a.green - b.green) < 0.08f && abs(a.blue - b.blue) < 0.08f

    @Test
    fun `HorizontalSplitter 连续垂直拖动在状态重组后仍持续累加不回弹`() {
        var latestFraction = 0.50f
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(400, 400), 1f) {
                var fraction by remember { mutableStateOf(0.50f) }
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Box(modifier = Modifier.fillMaxWidth().height((400f * fraction).dp))
                            HorizontalSplitter(
                                onDelta = { dy ->
                                    fraction = (fraction + dy / 400f).coerceIn(0.30f, 0.78f)
                                    latestFraction = fraction
                                },
                            )
                            Box(modifier = Modifier.fillMaxWidth().weight(1f))
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                val splitter = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().contains("调整时间线高度")
                }
                val start = splitter.boundsInRoot.center
                scene.pointerDown(start)
                // 连续多步拖动：如果 onDelta 闭包过期或重组丢状态，会原地滞留甚至回弹。
                val steps = listOf(12f, 24f, 36f, 48f, 60f)
                var prev = latestFraction
                for (offsetY in steps) {
                    val target = Offset(start.x, start.y + offsetY)
                    scene.pointerMove(target, primaryPressed = true)
                    scene.render()
                    assertTrue(
                        "垂直拖动手势应单调累加，不得回弹：offset=$offsetY prev=$prev current=$latestFraction",
                        latestFraction >= prev,
                    )
                    prev = latestFraction
                }
                scene.pointerUp(Offset(start.x, start.y + steps.last()))
                scene.render()
                assertTrue("累计向下拖动 60px 后上方占比应明显增大（> 0.58f），实际=$latestFraction", latestFraction > 0.58f)
            }
        }
    }

    @Test
    fun `PanelWeights 在对侧折叠含高权重或 NaN 输入下严格守恒为 1`() {
        val (mLeft, pLeft, iLeft) = dragLeftPanelSplitter(
            material = 0.22f,
            preview = 0.38f,
            inspector = 0.40f,
            delta = 0.30f,
            minMaterial = 0.14f,
            minPreview = 0.24f,
            minInspector = 0.16f,
            inspectorCollapsed = true,
        )
        assertEquals(1f, mLeft + pLeft + iLeft, 1e-4f)
        assertEquals(0.40f, iLeft, 1e-4f)
        assertTrue(pLeft >= 0.24f - 1e-4f)

        val (mRight, pRight, iRight) = dragRightPanelSplitter(
            material = 0.40f,
            preview = 0.36f,
            inspector = 0.24f,
            delta = -0.30f,
            minMaterial = 0.14f,
            minPreview = 0.24f,
            minInspector = 0.16f,
            leftCollapsed = true,
        )
        assertEquals(1f, mRight + pRight + iRight, 1e-4f)
        assertEquals(0.40f, mRight, 1e-4f)
        assertTrue(pRight >= 0.24f - 1e-4f)

        val (mNan, pNan, iNan) = dragLeftPanelSplitter(
            material = Float.NaN,
            preview = 0.5f,
            inspector = Float.POSITIVE_INFINITY,
            delta = Float.NaN,
            minMaterial = 0.14f,
            minPreview = 0.24f,
            minInspector = 0.16f,
            inspectorCollapsed = true,
        )
        assertTrue(mNan.isFinite() && pNan.isFinite() && iNan.isFinite())
        assertEquals(1f, mNan + pNan + iNan, 1e-4f)

        val (mNanR, pNanR, iNanR) = dragRightPanelSplitter(
            material = Float.NEGATIVE_INFINITY,
            preview = Float.NaN,
            inspector = 0.3f,
            delta = 0.2f,
            minMaterial = 0.14f,
            minPreview = 0.24f,
            minInspector = 0.16f,
            leftCollapsed = true,
        )
        assertTrue(mNanR.isFinite() && pNanR.isFinite() && iNanR.isFinite())
        assertEquals(1f, mNanR + pNanR + iNanR, 1e-4f)

        // 未收起分支传入单个 NaN + 非默认有限对侧权重时也必须先归一化再偏移，禁止总和漂移出 1f
        val (mOpenNan, pOpenNan, iOpenNan) = dragLeftPanelSplitter(
            material = Float.NaN,
            preview = 0.50f,
            inspector = 0.30f,
            delta = 0.05f,
            minMaterial = 0.14f,
            minPreview = 0.24f,
            minInspector = 0.16f,
            inspectorCollapsed = false,
        )
        assertTrue(mOpenNan.isFinite() && pOpenNan.isFinite() && iOpenNan.isFinite())
        assertEquals(1f, mOpenNan + pOpenNan + iOpenNan, 1e-4f)

        val (mOpenNanR, pOpenNanR, iOpenNanR) = dragRightPanelSplitter(
            material = 0.30f,
            preview = Float.NaN,
            inspector = 0.26f,
            delta = -0.05f,
            minMaterial = 0.14f,
            minPreview = 0.24f,
            minInspector = 0.16f,
            leftCollapsed = false,
        )
        assertTrue(mOpenNanR.isFinite() && pOpenNanR.isFinite() && iOpenNanR.isFinite())
        assertEquals(1f, mOpenNanR + pOpenNanR + iOpenNanR, 1e-4f)
    }

    @Test
    fun `ClipEditorLayoutPrefs sanitized 支持新区间边界并严格满足幂等性`() {
        val boundarySamples = listOf(
            ClipEditorLayoutPrefs(materialWeight = 0.58f, previewWeight = 0.26f, inspectorWeight = 0.16f),
            ClipEditorLayoutPrefs(materialWeight = 0.14f, previewWeight = 0.70f, inspectorWeight = 0.16f),
            ClipEditorLayoutPrefs(materialWeight = 0.14f, previewWeight = 0.34f, inspectorWeight = 0.52f),
        )
        boundarySamples.forEach { sample ->
            val clean = sample.sanitized()
            assertEquals(sample.materialWeight, clean.materialWeight, 1e-4f)
            assertEquals(sample.previewWeight, clean.previewWeight, 1e-4f)
            assertEquals(sample.inspectorWeight, clean.inspectorWeight, 1e-4f)
            assertEquals(clean, clean.sanitized())
        }

        val dirtySamples = listOf(
            ClipEditorLayoutPrefs(materialWeight = 0.58f, previewWeight = 0.50f, inspectorWeight = 0.52f),
            ClipEditorLayoutPrefs(materialWeight = -0.5f, previewWeight = 2.0f, inspectorWeight = 0.10f),
            ClipEditorLayoutPrefs(materialWeight = Float.NaN, previewWeight = 0.30f, inspectorWeight = 0.80f),
            ClipEditorLayoutPrefs(materialWeight = 0.10f, previewWeight = 0.10f, inspectorWeight = 0.10f),
            ClipEditorLayoutPrefs(materialWeight = 0.45f, previewWeight = 0.25f, inspectorWeight = 0.45f),
        )
        dirtySamples.forEach { raw ->
            val once = raw.sanitized()
            val twice = once.sanitized()
            assertEquals("sanitized 必须严格幂等：$raw", once, twice)
            assertEquals(1f, once.materialWeight + once.previewWeight + once.inspectorWeight, 1e-4f)
            assertTrue(once.materialWeight in 0.14f..0.58f)
            assertTrue(once.previewWeight in 0.24f..0.76f)
            assertTrue(once.inspectorWeight in 0.16f..0.52f)
        }
    }
}
