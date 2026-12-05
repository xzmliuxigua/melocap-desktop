package com.liverec.desktop.ui.editing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.GiftHighlightMarker
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.translate.SubtitleCue
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.components.LocalWindowChromeActions
import com.liverec.desktop.ui.components.WindowChromeActions
import com.liverec.desktop.ui.screens.ClipEditorSplitLayout
import com.liverec.desktop.ui.screens.ClipEditorTopBar
import com.liverec.desktop.ui.screens.clampThreeColumnWeights
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.EditorTheme
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.imageio.ImageIO
import javax.swing.SwingUtilities

/**
 * 剪辑工作台「全览适配与界面无截断」专项测试：
 * - 验证 16 分 59 秒、4 小时及 12 小时录播的全览，以及极矮视口的纵向滚动范围；
 * - 验证 980x640 最小窗口与 1160x720 默认窗口下，预览控制区、属性区底部操作按钮（跳到此段/删除这一段）、
 *   素材库、时间线主轨+弹幕条+标尺+滚动条全部完整处于可视窗口内不被裁切；
 * - 在 `liverec.editor.captureDir` 属性指定时输出真实 Compose 渲染截图用于人工对比验收。
 */
class ClipEditorViewportTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `17分钟录播首次打开自动全览并显示小数倍率`() {
        val cacheDir = temp.newFolder("covers-autofit")
        val cache = CoverFrameCache(cacheDir)
        val total17m = 1_019_450L
        val segments = listOf(
            ClipSegment.Video("v1", ClipSource.session("bili_1/s1"), ClipRange(0L, total17m)),
        )
        val danmaku = (0 until 200).map { it * 5_000L }
        var fittedPx = 24f

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(980, 220), 1f) {
                LiveRecDesktopTheme(isDark = false) {
                    EditorTheme {
                        var px by remember { mutableFloatStateOf(TimelineMetrics.DEFAULT_PX_PER_SECOND) }
                        TimelineView(
                            segments = segments,
                            selectedIndex = 0,
                            playheadMs = 52_000L,
                            pxPerSecond = px,
                            magnetEnabled = true,
                            canUndo = false,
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
                            onZoomChange = {
                                px = it
                                fittedPx = it
                            },
                            onFit = { vp ->
                                val next = TimelineMetrics.fitPxPerSecond(total17m, (vp - 12f).coerceAtLeast(1f))
                                px = next
                                fittedPx = next
                            },
                            onToggleMagnet = {},
                            onSplit = {},
                            onDelete = {},
                            onUndo = {},
                            onRedo = {},
                            onTrackBounds = {},
                            danmakuTimestamps = danmaku,
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                val texts = scene.semanticsNodes().flatMap {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text }
                }
                // 适配后 1019.45 秒在 ~880px 视口中应缩放到 < 1 px/s，工具栏显示 0.xx px/s 而非卡在 4 px/s
                assertTrue("17分钟录播自动适配后应小于 1.2 px/s，实际=$fittedPx", fittedPx < 1.2f)
                assertTrue("工具栏应展示小数精度缩放标签，actual=$texts", texts.any { it.startsWith("0.") && it.endsWith("px/s") })
            }
        }
    }

    @Test
    fun `4小时录播一键适配`() = checkFitButton(4L)

    @Test
    fun `12小时录播在720像素可用宽度下一键适配且隐藏横滚条`() = checkFitButton(12L)

    private fun checkFitButton(hours: Long) {
        val cache = CoverFrameCache(temp.newFolder("covers-${hours}h-fit"))
        val totalMs = hours * 3_600_000L
        val segments = listOf(
            ClipSegment.Video("long", ClipSource.session("bili_1/long"), ClipRange(0L, totalMs)),
        )
        var fittedPx = TimelineMetrics.MAX_PX_PER_SECOND

        SwingUtilities.invokeAndWait {
            // 832px 减去两侧内边距 20、轨头 80、适配留白 12，正好余 720。
            TypographyScene(IntSize(832, 220), 1f) {
                LiveRecDesktopTheme(isDark = false) {
                    EditorTheme {
                        var px by remember { mutableFloatStateOf(TimelineMetrics.MAX_PX_PER_SECOND) }
                        TimelineView(
                            segments = segments,
                            selectedIndex = 0,
                            playheadMs = 1_800_000L,
                            pxPerSecond = px,
                            magnetEnabled = true,
                            canUndo = false,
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
                            onZoomChange = {
                                px = it
                                fittedPx = it
                            },
                            onFit = { vp ->
                                val next = TimelineMetrics.fitPxPerSecond(totalMs, TimelineMetrics.usableViewportPx(vp, 12f))
                                px = next
                                fittedPx = next
                            },
                            onToggleMagnet = {},
                            onSplit = {},
                            onDelete = {},
                            onUndo = {},
                            onRedo = {},
                            onTrackBounds = {},
                            danmakuTimestamps = emptyList(),
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                fun hasHorizontalBar() = scene.semanticsNodes().any {
                    it.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null
                }
                assertTrue("放大时应有可拖动横滚条", hasHorizontalBar())
                val fitButton = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == "适配" }
                }
                val point = fitButton.boundsInRoot.center
                scene.pointerDown(point)
                scene.pointerUp(point)
                scene.render()
                assertEquals(720f, TimelineMetrics.xForTime(totalMs, fittedPx), 0.0001f)
                assertFalse("全片适配后不应再有可拖动横滚条", hasHorizontalBar())
                assertTrue(TimelineMetrics.rulerStepSeconds(fittedPx) * fittedPx >= 68f)
            }
        }
    }

    @Test
    fun `超矮窗口中预览有高度且纵向滚动范围覆盖时间线底部`() {
        val timelineHeight = minTimelineHeightDp(hasDanmaku = true).toInt()
        // 204px 正好只够分隔条 + 时间线，80px 连时间线本身也放不下。
        for (height in listOf(timelineHeight + 8, 80)) {
            var stageHeight = 0
            var trackHeight = 0
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(980, height), 1f) {
                    LiveRecDesktopTheme(isDark = false) {
                        ClipEditorSplitLayout(hasDanmaku = true, stage = { size ->
                            Box(size.fillMaxWidth().onSizeChanged { stageHeight = it.height })
                        }) { size ->
                            Box(size.fillMaxWidth().onSizeChanged { trackHeight = it.height })
                        }
                    }
                }.use { scene ->
                    scene.render()
                    assertTrue("预览高度=$stageHeight", stageHeight > 0)
                    assertEquals(timelineHeight, trackHeight)
                    val range = scene.semanticsNodes().mapNotNull {
                        it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
                    }.first { it.maxValue() > 0f }
                    assertEquals((stageHeight + 8 + trackHeight - height).toFloat(), range.maxValue(), 0f)
                }
            }
        }
    }

    @Test
    fun `980x640最小窗口与1160x720窗口下剪辑工作台各区完整可见无底部裁切`() {
        val cacheDir = temp.newFolder("covers-viewport")
        val cache = CoverFrameCache(cacheDir)
        val total17m = 1_019_450L
        val source1 = ClipSource.session("bili_1/s1")
        val videoSeg = ClipSegment.Video("v1", source1, ClipRange(0L, total17m))
        val items = listOf(
            MaterialItem(
                id = materialIdOf(source1),
                tab = MaterialTab.RECORDING,
                source = source1,
                title = "17点瑞典烽火世界杯积分赛第二轮",
                subtitle = "2026-11-30 14:31:09",
                file = File(cacheDir, "s1.flv"),
                coverFile = null,
            ),
        )
        val danmaku = (0 until 240).map { it * 4_200L }
        val previewFrame = createTestPreviewFrame()
        val captureDir = (System.getProperty("liverec.editor.captureDir")
            ?: System.getenv("LIVEREC_EDITOR_CAPTURE_DIR"))?.let(::File)?.apply { mkdirs() }
        val chrome = WindowChromeActions(isMaximized = false, onMinimize = {}, onToggleMaximize = {}, onClose = {})

        for ((width, height) in listOf(980 to 640, 1160 to 720)) {
            for (dark in listOf(false, true)) {
                var jumpBtnBottom = Float.MAX_VALUE
                var deleteBtnBottom = Float.MAX_VALUE
                var trackBottom = Float.MAX_VALUE
                var labelBottom = Float.MAX_VALUE
                var inspectorMaxBottom = Float.MAX_VALUE
                var stageBottom = height.toFloat()
                var fittedPx = 24f
                var topControlsClear = false
                var noDuplicateTopButtons = false

                SwingUtilities.invokeAndWait {
                    TypographyScene(IntSize(width, height), 1f) {
                        LiveRecDesktopTheme(isDark = dark) {
                            CompositionLocalProvider(LocalWindowChromeActions provides chrome) {
                                EditorTheme {
                                    var px by remember { mutableFloatStateOf(TimelineMetrics.DEFAULT_PX_PER_SECOND) }
                                    val safeW = (width - 24f - 16f).coerceAtLeast(1f)
                                    val (mw, pw, iw) = clampThreeColumnWeights(
                                        material = 0.22f,
                                        preview = 0.54f,
                                        inspector = 0.24f,
                                        minMaterial = (200f / safeW).coerceIn(0.18f, 0.30f),
                                        minPreview = (300f / safeW).coerceIn(0.28f, 0.56f),
                                        minInspector = (200f / safeW).coerceIn(0.18f, 0.30f),
                                    )
                                    Column(Modifier.fillMaxSize().background(EditorColors.Background)) {
                                        ClipEditorTopBar(
                                            title = "17点瑞典烽火世界杯积分赛",
                                            subtitle = "1 段 · 16 分 59 秒",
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
                                            danmakuCount = danmaku.size,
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
                                        )
                                        HorizontalDivider(color = EditorColors.Divider, thickness = 0.8.dp)
                                        val splitSize = Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp)
                                        ClipEditorSplitLayout(true, splitSize, stage = { stageSize ->
                                            Row(
                                                modifier = stageSize.fillMaxWidth().padding(horizontal = 12.dp),
                                            ) {
                                                MaterialLibraryPanel(
                                                    items = items,
                                                    loading = false,
                                                    addedIds = setOf(materialIdOf(source1)),
                                                    coverCache = cache,
                                                    onAdd = {},
                                                    onImport = {},
                                                    onDrag = { _, _ -> },
                                                    onDragEnd = { _, _ -> },
                                                    modifier = Modifier.weight(mw).fillMaxHeight(),
                                                )
                                                VerticalSplitter(onDelta = {})
                                                PreviewPanel(
                                                    frameFlow = MutableStateFlow(previewFrame),
                                                    playing = false,
                                                    label = "第 1 段 · 16 分 59 秒",
                                                    playheadMsProvider = { 52_000L },
                                                    totalMs = total17m,
                                                    hasContent = true,
                                                    onTogglePlay = {},
                                                    modifier = Modifier.weight(pw).fillMaxHeight(),
                                                )
                                                VerticalSplitter(onDelta = {})
                                                InspectorPanel(
                                                    segments = listOf(videoSeg),
                                                    selectedIndex = 0,
                                                    materialLabel = items.first().title,
                                                    onJumpTo = {},
                                                    onDelete = {},
                                                    onVideoTrimById = { _, _, _ -> },
                                                    onVideoResetTrimById = {},
                                                    onVideoAudioSpeedChangeById = { _, _, _, _ -> },
                                                    canResetTrim = false,
                                                    canSplit = true,
                                                    onSplit = {},
                                                    onMoveLeft = {},
                                                    onMoveRight = {},
                                                    modifier = Modifier.weight(iw).fillMaxHeight(),
                                                )
                                            }
                                        }) { timelineSize ->
                                            TimelineView(
                                                segments = listOf(videoSeg),
                                                selectedIndex = 0,
                                                playheadMs = 52_000L,
                                                pxPerSecond = px,
                                                magnetEnabled = true,
                                                canUndo = false,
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
                                                onZoomChange = {
                                                    px = it
                                                    fittedPx = it
                                                },
                                                onFit = { vp ->
                                                    val next = TimelineMetrics.fitPxPerSecond(total17m, (vp - 12f).coerceAtLeast(1f))
                                                    px = next
                                                    fittedPx = next
                                                },
                                                onToggleMagnet = {},
                                                onSplit = {},
                                                onDelete = {},
                                                onUndo = {},
                                                onRedo = {},
                                                onTrackBounds = { rect -> trackBottom = rect.bottom },
                                                danmakuTimestamps = danmaku,
                                                playheadMsProvider = { 52_000L },
                                                modifier = timelineSize
                                                    .fillMaxWidth()
                                                    .padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }.use { scene ->
                        scene.render()
                        val nodes = scene.semanticsNodes()
                        val allTexts = nodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text } }
                        val jumpNode = nodes.firstOrNull {
                            it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == "跳到此段" }
                        }
                        val deleteNode = nodes.firstOrNull {
                            it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == "删除这一段" }
                        }
                        val previewLabelNode = nodes.firstOrNull {
                            it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == "第 1 段 · 16 分 59 秒" }
                        }
                        val inspectorHeader = nodes.firstOrNull {
                            it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == "属性" }
                        }
                        val timelineHeader = nodes.firstOrNull {
                            it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == "主轨" }
                        }
                        val toggleGroup = nodes.firstOrNull {
                            it.config.getOrNull(SemanticsProperties.TestTag) == "editor_view_toggle_group"
                        }
                        val exportBtn = nodes.firstOrNull {
                            it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == "导出成片" }
                        }
                        val minWinBtn = nodes.firstOrNull {
                            it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().contains("最小化窗口")
                        }
                        val closeWinBtn = nodes.firstOrNull {
                            it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().contains("关闭窗口")
                        }
                        topControlsClear = toggleGroup != null && exportBtn != null && minWinBtn != null && closeWinBtn != null &&
                            toggleGroup.boundsInRoot.width > 120f &&
                            toggleGroup.boundsInRoot.right <= exportBtn.boundsInRoot.left &&
                            exportBtn.boundsInRoot.right <= minWinBtn.boundsInRoot.left &&
                            closeWinBtn.boundsInRoot.right <= width.toFloat() &&
                            toggleGroup.boundsInRoot.bottom <= 54f
                        noDuplicateTopButtons = listOf("识别字幕", "烧录弹幕", "烧录字幕", "字幕样式", "显示弹幕").none { it in allTexts }
                        jumpBtnBottom = jumpNode?.boundsInRoot?.bottom ?: Float.MAX_VALUE
                        deleteBtnBottom = deleteNode?.boundsInRoot?.bottom ?: Float.MAX_VALUE
                        labelBottom = previewLabelNode?.boundsInRoot?.bottom ?: Float.MAX_VALUE
                        stageBottom = timelineHeader?.boundsInRoot?.top ?: height.toFloat()
                        inspectorMaxBottom = inspectorHeader?.let {
                            maxOf(jumpBtnBottom, deleteBtnBottom)
                        } ?: Float.MAX_VALUE

                        if (captureDir != null && !dark && width == 1160) {
                            val img = scene.snapshot()
                            ImageIO.write(img, "png", File(captureDir, "editor-after-${width}x${height}.png"))
                        }
                        if (captureDir != null && !dark && width == 980) {
                            val img = scene.snapshot()
                            ImageIO.write(img, "png", File(captureDir, "editor-after-${width}x${height}.png"))
                        }
                        if (captureDir != null && dark && width == 980) {
                            val img = scene.snapshot()
                            ImageIO.write(img, "png", File(captureDir, "editor-after-dark-${width}x${height}.png"))
                        }
                    }
                }

                assertTrue("[$width x $height dark=$dark] 顶栏开关组/导出/窗控不得挤爆重叠或截断", topControlsClear)
                assertTrue("[$width x $height dark=$dark] 顶栏与预览底栏不得再有重复按钮", noDuplicateTopButtons)
                assertTrue("[$width x $height dark=$dark] 跳到此段/删除这一段不得溢出上半区 ($inspectorMaxBottom vs $stageBottom)", inspectorMaxBottom <= stageBottom)
                assertTrue("[$width x $height dark=$dark] 右侧属性底部「跳到此段」必须完整可见 (bottom=$jumpBtnBottom)", jumpBtnBottom <= height.toFloat())
                assertTrue("[$width x $height dark=$dark] 右侧属性底部「删除这一段」必须完整可见 (bottom=$deleteBtnBottom)", deleteBtnBottom <= height.toFloat())
                assertTrue("[$width x $height dark=$dark] 预览底部提示必须完整可见 (bottom=$labelBottom)", labelBottom <= height.toFloat())
                assertTrue("[$width x $height dark=$dark] 时间线主轨底缘必须在窗口内 (trackBottom=$trackBottom)", trackBottom <= height - 6f)
                assertTrue("[$width x $height dark=$dark] 17 分钟视频应自动适配进一屏 (fittedPx=$fittedPx)", fittedPx < 1.5f)
            }
        }
    }

    @Test
    fun `980x640 顶栏集中开关组可联动显隐礼物高能、弹幕与字幕`() {
        val cacheDir = temp.newFolder("covers-toggles")
        val cache = CoverFrameCache(cacheDir)
        val totalMs = 60_000L
        val source1 = ClipSource.session("bili_1/s1")
        val videoSeg = ClipSegment.Video("v1", source1, ClipRange(0L, totalMs))
        val previewFrame = createTestPreviewFrame()
        val gifts = listOf(
            GiftHighlightMarker(
                id = "g1",
                atMillis = 18_000L,
                endMillis = 21_000L,
                clipStartMs = 12_000L,
                clipEndMs = 28_000L,
                title = "醒目礼物",
                subtitle = "50元",
                totalYuan = 50.0,
                eventCount = 1,
                hasMember = false,
                hasSuperChat = true,
                primaryKind = DanmakuKind.SUPER_CHAT,
                iconUrl = null,
            ),
        )
        val danmakuTimes = (1..20).map { it * 2_500L }
        val danmakuItems = listOf(DanmakuItem(5_000L, "高能来啦", user = "观众1", uid = 1L, kind = DanmakuKind.CHAT))
        val cues = listOf(SubtitleCue(1_000L, 10_000L, "测试实时字幕显示"))
        val chrome = WindowChromeActions(isMaximized = false, onMinimize = {}, onToggleMaximize = {}, onClose = {})

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(980, 640), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    CompositionLocalProvider(LocalWindowChromeActions provides chrome) {
                        EditorTheme {
                            var showGift by remember { mutableStateOf(true) }
                            var showDm by remember { mutableStateOf(true) }
                            var showSub by remember { mutableStateOf(true) }
                            Column(Modifier.fillMaxSize().background(EditorColors.Background)) {
                                ClipEditorTopBar(
                                    title = "精简开关联动测试",
                                    subtitle = "1 段 · 01:00",
                                    canRename = true,
                                    renamingTitle = false,
                                    onBack = {},
                                    onStartRename = {},
                                    onCommitRename = {},
                                    onCancelRename = {},
                                    onTitleFocusChanged = {},
                                    hasVideoSegment = true,
                                    onAiHighlightsClick = {},
                                    showGiftHighlights = showGift,
                                    giftHighlightCount = gifts.size,
                                    onToggleGiftHighlights = { showGift = !showGift },
                                    showDanmaku = showDm,
                                    danmakuCount = danmakuItems.size,
                                    danmakuPopoverOpen = false,
                                    onToggleDanmaku = { showDm = !showDm },
                                    onToggleDanmakuPopover = {},
                                    showSubtitles = showSub,
                                    subtitleCount = cues.size,
                                    onToggleSubtitles = { showSub = !showSub },
                                    canExport = true,
                                    exportRunning = false,
                                    planningExport = false,
                                    onExportClick = {},
                                )
                                ClipEditorSplitLayout(
                                    hasDanmaku = showDm,
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    hasGiftMarkers = showGift,
                                    stage = { stageSize ->
                                        PreviewPanel(
                                            frameFlow = MutableStateFlow(previewFrame),
                                            playing = false,
                                            label = "第 1 段 · 01:00",
                                            playheadMs = 5_000L,
                                            totalMs = totalMs,
                                            hasContent = true,
                                            onTogglePlay = {},
                                            subtitleCues = cues,
                                            showDanmaku = showDm,
                                            showSubtitles = showSub,
                                            danmakuItems = danmakuItems,
                                            modifier = stageSize.fillMaxWidth().padding(horizontal = 12.dp),
                                        )
                                    },
                                ) { timelineSize ->
                                    TimelineView(
                                        segments = listOf(videoSeg),
                                        selectedIndex = 0,
                                        playheadMs = 5_000L,
                                        pxPerSecond = 12f,
                                        magnetEnabled = true,
                                        canUndo = false,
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
                                        onZoomChange = {},
                                        onFit = {},
                                        onToggleMagnet = {},
                                        onSplit = {},
                                        onDelete = {},
                                        onUndo = {},
                                        onRedo = {},
                                        onTrackBounds = {},
                                        danmakuTimestamps = danmakuTimes,
                                        giftMarkers = gifts,
                                        showDanmaku = showDm,
                                        showGiftHighlights = showGift,
                                        modifier = timelineSize.fillMaxWidth().padding(horizontal = 12.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }.use { scene ->
                fun hasTag(tag: String) = scene.semanticsNodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                fun hasText(text: String) = scene.semanticsNodes().any {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == text }
                }
                fun clickTag(tag: String) {
                    val n = scene.semanticsNodes().first { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                    scene.pointerDown(n.boundsInRoot.center)
                    scene.pointerUp(n.boundsInRoot.center)
                    scene.render()
                }

                scene.render()
                assertTrue(hasTag("timeline_gift_strip"))
                assertTrue(hasTag("timeline_danmaku_strip"))
                assertTrue(hasTag("preview_danmaku_overlay"))
                assertTrue(hasTag("preview_subtitle_overlay"))
                assertTrue(hasText("主轨 · 高能"))

                // 1) 关闭「礼物高能」：隐藏 GiftMarkerStrip，轨头变为「主轨」
                clickTag("toggle_gift_highlights")
                assertFalse(hasTag("timeline_gift_strip"))
                assertTrue(hasTag("timeline_danmaku_strip"))
                assertTrue(hasText("主轨"))

                // 2) 关闭「弹幕」：隐藏预览弹幕叠层与 DanmakuDensityStrip
                clickTag("toggle_danmaku")
                assertFalse(hasTag("timeline_danmaku_strip"))
                assertFalse(hasTag("preview_danmaku_overlay"))
                assertTrue(hasTag("preview_subtitle_overlay"))

                // 3) 仅开启「礼物高能」（弹幕仍关）：只显示 GiftMarkerStrip，不显示 DanmakuDensityStrip
                clickTag("toggle_gift_highlights")
                assertTrue(hasTag("timeline_gift_strip"))
                assertFalse(hasTag("timeline_danmaku_strip"))
                assertTrue(hasText("主轨 · 高能"))

                // 4) 关闭「字幕」：隐藏预览字幕叠层
                clickTag("toggle_subtitles")
                assertFalse(hasTag("preview_subtitle_overlay"))
            }
        }
    }

    private fun createTestPreviewFrame(): ImageBitmap {
        val w = 320
        val h = 180
        val bytes = ByteArray(w * h * 4)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = (y * w + x) * 4
                bytes[idx] = (40 + x * 120 / w).toByte()
                bytes[idx + 1] = (90 + y * 100 / h).toByte()
                bytes[idx + 2] = (180 - x * 80 / w).toByte()
                bytes[idx + 3] = 255.toByte()
            }
        }
        val bmp = Bitmap()
        bmp.allocPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
        bmp.installPixels(bytes)
        return bmp.asComposeImageBitmap()
    }
}
