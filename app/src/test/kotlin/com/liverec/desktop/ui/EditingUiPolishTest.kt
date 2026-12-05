package com.liverec.desktop.ui

import androidx.compose.foundation.LocalContextMenuRepresentation
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.editing.ClipExportOptions
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.editing.ExportJob
import com.liverec.desktop.editing.ExportPhase
import com.liverec.desktop.editing.MaterialPart
import com.liverec.desktop.editing.TrimEdge
import com.liverec.desktop.editing.insertAtTime
import com.liverec.desktop.ui.components.AppleContextMenuRepresentation
import com.liverec.desktop.ui.components.DesktopDropOverlay
import com.liverec.desktop.ui.components.LocalWindowChromeActions
import com.liverec.desktop.ui.components.WindowCaptionButtons
import com.liverec.desktop.ui.components.WindowChromeActions
import com.liverec.desktop.ui.editing.CoverFrameCache
import com.liverec.desktop.ui.editing.EditorShortcut
import com.liverec.desktop.ui.editing.InspectorPanel
import com.liverec.desktop.ui.editing.InspectorTab
import com.liverec.desktop.ui.editing.MaterialItem
import com.liverec.desktop.ui.editing.MaterialLibraryPanel
import com.liverec.desktop.ui.editing.MaterialTab
import com.liverec.desktop.ui.editing.PreviewPanel
import com.liverec.desktop.ui.editing.SUPPORTED_VIDEO_EXTENSIONS
import com.liverec.desktop.ui.editing.deleteUnusedProjectMedia
import com.liverec.desktop.ui.editing.filterMaterials
import com.liverec.desktop.ui.editing.formatSpeedLabel
import com.liverec.desktop.ui.editing.formatStillSecondsInput
import com.liverec.desktop.ui.editing.materialIdOf
import com.liverec.desktop.ui.editing.parseStillDurationMillis
import com.liverec.desktop.ui.editing.sanitizeSecondsInput
import com.liverec.desktop.ui.player.SubtitleStylePanel
import com.liverec.desktop.ui.screens.DraftDeleteOutcome
import com.liverec.desktop.ui.screens.InlineTitleField
import com.liverec.desktop.ui.screens.applyResizeFromOrigin
import com.liverec.desktop.ui.screens.cancelExportsAndDeleteDraft
import com.liverec.desktop.ui.screens.clampThreeColumnWeights
import com.liverec.desktop.ui.screens.computeExternalDropSlot
import com.liverec.desktop.ui.screens.contiguousMaterialRanges
import com.liverec.desktop.ui.screens.editorRootKeyShortcuts
import com.liverec.desktop.ui.screens.latestExportJobFor
import com.liverec.desktop.ui.screens.resolveExternalDropPlacement
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.EditorTheme
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Locale
import javax.swing.SwingUtilities
import kotlin.math.abs

class EditingUiPolishTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `EditorTheme follows host light and dark themes with WCAG AA contrast and synced context menu`() {
        for (dark in listOf(false, true)) {
            var observedEditorDark: Boolean? = null
            var observedAppDark: Boolean? = null
            var contextMenuMatchesClass = false
            val ratios = mutableMapOf<String, Double>()

            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1, 1), 1f) {
                    LiveRecDesktopTheme(isDark = dark) {
                        EditorTheme {
                            val editorDark = EditorColors.isDark
                            val appDark = AppleColors.isDark
                            val ctxRep = LocalContextMenuRepresentation.current
                            val panel = EditorColors.Panel
                            val track = EditorColors.Track
                            val raised = EditorColors.Raised
                            val primary = EditorColors.TextPrimary
                            val secondary = EditorColors.TextSecondary
                            val accent = EditorColors.Accent
                            val onAccent = EditorColors.OnAccent
                            val danger = EditorColors.Danger
                            val snapGuide = EditorColors.SnapGuide
                            SideEffect {
                                observedEditorDark = editorDark
                                observedAppDark = appDark
                                contextMenuMatchesClass = ctxRep is AppleContextMenuRepresentation
                                ratios["textPrimary/panel"] = contrastRatio(primary, panel)
                                ratios["textSecondary/panel"] = contrastRatio(secondary, panel)
                                ratios["textSecondary/raised"] = contrastRatio(secondary, raised)
                                ratios["accent/panel"] = contrastRatio(accent, panel)
                                ratios["onAccent/accent"] = contrastRatio(onAccent, accent)
                                ratios["danger/panel"] = contrastRatio(danger, panel)
                                ratios["snapGuide/panel"] = contrastRatio(snapGuide, panel)
                                ratios["snapGuide/track"] = contrastRatio(snapGuide, track)
                            }
                        }
                    }
                }.use { it.render() }
            }

            assertEquals("EditorColors.isDark must follow LiveRecDesktopTheme($dark)", dark, observedEditorDark)
            assertEquals("LocalAppColors must not be forced dark in light mode", dark, observedAppDark)
            assertTrue("EditorTheme must provide AppleContextMenuRepresentation", contextMenuMatchesClass)
            for ((pair, ratio) in ratios) {
                assertTrue(
                    "dark=$dark $pair contrast must be >= 4.5:1 (actual ${String.format(Locale.ROOT, "%.2f", ratio)}:1)",
                    ratio >= 4.5,
                )
            }
        }
    }

    @Test
    fun `material catalog filtering deletion and extension coverage behave safely`() {
        assertTrue("m4v" in SUPPORTED_VIDEO_EXTENSIONS)
        assertTrue("ts" in SUPPORTED_VIDEO_EXTENSIONS)

        val projectDir = temp.newFolder("proj")
        val mediaDir = File(projectDir, "media").apply { mkdirs() }
        val extVideo = File(mediaDir, "20261129_120000_highlight.mp4").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val extSrt = File(mediaDir, "20261129_120000_highlight.srt").apply { writeText("1\n00:00:00,000 --> 00:00:01,000\nhi\n") }
        val recVideo = File(projectDir, "rec.flv").apply { writeBytes(byteArrayOf(9, 9)) }

        val extItem = MaterialItem(
            id = materialIdOf(ClipSource.file("media/${extVideo.name}")),
            tab = MaterialTab.EXTERNAL,
            source = ClipSource.file("media/${extVideo.name}"),
            title = "highlight",
            subtitle = "3 B",
            file = extVideo,
            coverFile = null,
        )
        val recItem = MaterialItem(
            id = materialIdOf(ClipSource.session("room/20261129")),
            tab = MaterialTab.RECORDING,
            source = ClipSource.session("room/20261129"),
            title = "晚安星野歌回",
            subtitle = "11-29 20:00",
            file = recVideo,
            coverFile = null,
        )

        assertEquals(listOf(recItem), filterMaterials(listOf(extItem, recItem), MaterialTab.RECORDING, "星野"))
        assertEquals(listOf(extItem), filterMaterials(listOf(extItem, recItem), MaterialTab.EXTERNAL, "HIGH"))
        assertTrue(filterMaterials(listOf(extItem, recItem), MaterialTab.IMAGE, "").isEmpty())

        // 录播与在轨使用中的外部素材一律拒绝删除
        assertFalse(deleteUnusedProjectMedia(projectDir, recItem, emptySet()))
        assertFalse(deleteUnusedProjectMedia(projectDir, extItem, setOf(extItem.id)))
        assertTrue(extVideo.exists())

        // 未被引用的外部素材及同名字幕侧车可安全清理
        assertTrue(deleteUnusedProjectMedia(projectDir, extItem, emptySet()))
        assertFalse(extVideo.exists())
        assertFalse(extSrt.exists())
    }

    @Test
    fun `still duration formatting and parsing preserve fractional seconds without truncation`() {
        assertEquals("3", formatStillSecondsInput(3_000L))
        assertEquals("2.65", formatStillSecondsInput(2_650L))
        assertEquals("1.5", formatStillSecondsInput(1_500L))
        assertEquals("12.34", sanitizeSecondsInput("ab12.3.4c"))
        assertEquals("0.5", sanitizeSecondsInput(".5"))
        assertEquals(2_650L, parseStillDurationMillis("2.65"))
        assertEquals(ClipProject.MIN_STILL_MILLIS, parseStillDurationMillis("0.2"))
        assertEquals(ClipProject.MAX_STILL_MILLIS, parseStillDurationMillis("9999"))
        assertNull(parseStillDurationMillis(""))
        assertNull(parseStillDurationMillis("0"))
        assertEquals("1x", formatSpeedLabel(1f))
        assertEquals("0.75x", formatSpeedLabel(0.75f))
        assertEquals("1.5x", formatSpeedLabel(1.5f))
    }

    @Test
    fun `contiguousMaterialRanges splits deleted middle segment gaps and latestExportJobFor picks newest`() {
        val f1 = File("seg_001.flv")
        val f3 = File("seg_003.flv")
        val f4 = File("seg_004.flv")
        val parts = listOf(
            MaterialPart(f1, 0L, 600_000L),
            MaterialPart(f3, 1_200_000L, 1_800_000L),
            MaterialPart(f4, 1_800_200L, 2_400_000L),
        )
        val ranges = contiguousMaterialRanges(parts)
        assertEquals(
            listOf(ClipRange(0L, 600_000L), ClipRange(1_200_000L, 2_400_000L)),
            ranges,
        )

        val segs = listOf(
            ClipSegment.Video("v1", ClipSource.session("a/1"), ClipRange(0L, 10_000L)),
            ClipSegment.Video("v2", ClipSource.session("a/2"), ClipRange(0L, 10_000L)),
        )
        assertEquals(0, computeExternalDropSlot(segs, 1_000L))
        assertEquals(1, computeExternalDropSlot(segs, 9_000L))
        assertEquals(2, computeExternalDropSlot(segs, 18_000L))

        val (m, p, i) = clampThreeColumnWeights(0.10f, 0.80f, 0.10f, 0.22f, 0.32f, 0.22f)
        assertTrue(m >= 0.219f && p >= 0.319f && i >= 0.219f)
        assertTrue(abs((m + p + i) - 1f) < 0.001f)

        val oldDone = ExportJob("j1", "p1", "demo", ExportPhase.COMPLETED, 1f, "old")
        val newFailed = ExportJob("j2", "p1", "demo", ExportPhase.FAILED, 0.3f, "new")
        val running = ExportJob("j3", "p1", "demo", ExportPhase.RUNNING, 0.5f)
        assertEquals("j2", latestExportJobFor(listOf(oldDone, newFailed), "p1")?.id)
        assertEquals("j3", latestExportJobFor(listOf(oldDone, running, newFailed), "p1")?.id)
    }

    @Test
    fun `resolveExternalDropPlacement snaps near seams and playhead when enabled and preserves raw time when disabled`() {
        val segs = listOf(
            ClipSegment.Video("v1", ClipSource.session("a/1"), ClipRange(0L, 10_000L)),
            ClipSegment.Video("v2", ClipSource.session("a/2"), ClipRange(0L, 10_000L)),
        )

        // 开启磁吸（24px/s，10px 阈值 ≈ 416ms）：靠近起点 0ms 时吸附至 0ms
        val nearStart = resolveExternalDropPlacement(
            segments = segs,
            rawTimeMs = 150L,
            playheadMs = 4_000L,
            pxPerSecond = 24f,
            magnetEnabled = true,
        )
        assertEquals(0L, nearStart.timeMs)
        assertEquals(0, nearStart.slotIndex)
        assertTrue(nearStart.snapped)

        // 靠近接缝 10_000ms 时精准吸附且槽位指向第 2 段前
        val nearSeam = resolveExternalDropPlacement(
            segments = segs,
            rawTimeMs = 9_800L,
            playheadMs = 4_000L,
            pxPerSecond = 24f,
            magnetEnabled = true,
        )
        assertEquals(10_000L, nearSeam.timeMs)
        assertEquals(1, nearSeam.slotIndex)
        assertTrue(nearSeam.snapped)

        // 靠近片段末尾 20_000ms 时精准吸附并落入末尾槽位
        val nearEnd = resolveExternalDropPlacement(
            segments = segs,
            rawTimeMs = 20_250L,
            playheadMs = 4_000L,
            pxPerSecond = 24f,
            magnetEnabled = true,
        )
        assertEquals(20_000L, nearEnd.timeMs)
        assertEquals(2, nearEnd.slotIndex)
        assertTrue(nearEnd.snapped)

        // 靠近片段内部播放头 4_000ms 时精准吸附，且真正 insertAtTime 会精确在 4_000ms 切开插入
        val nearPlayhead = resolveExternalDropPlacement(
            segments = segs,
            rawTimeMs = 4_200L,
            playheadMs = 4_000L,
            pxPerSecond = 24f,
            magnetEnabled = true,
        )
        assertEquals(4_000L, nearPlayhead.timeMs)
        assertEquals(0, nearPlayhead.slotIndex)
        assertTrue(nearPlayhead.snapped)
        val inserted = insertAtTime(
            segs,
            nearPlayhead.timeMs,
            ClipSegment.Still("st", ClipSource.file("media/banner.png"), durationMillis = 2_000L),
        )
        assertEquals(4, inserted.segments.size)
        assertEquals(1, inserted.insertedIndex)
        assertEquals(4_000L, inserted.segments[0].durationMillis)
        assertEquals(6_000L, inserted.segments[2].durationMillis)

        // 低缩放 4px/s 下阈值封顶 650ms：900ms 以外不乱吸，500ms 以内正常吸附
        val lowZoomFar = resolveExternalDropPlacement(
            segments = segs,
            rawTimeMs = 9_100L,
            playheadMs = 4_000L,
            pxPerSecond = 4f,
            magnetEnabled = true,
        )
        assertEquals(9_100L, lowZoomFar.timeMs)
        assertEquals(1, lowZoomFar.slotIndex)
        assertFalse(lowZoomFar.snapped)

        val lowZoomNear = resolveExternalDropPlacement(
            segments = segs,
            rawTimeMs = 9_500L,
            playheadMs = 4_000L,
            pxPerSecond = 4f,
            magnetEnabled = true,
        )
        assertEquals(10_000L, lowZoomNear.timeMs)
        assertEquals(1, lowZoomNear.slotIndex)
        assertTrue(lowZoomNear.snapped)

        // 关闭磁吸时，即使紧贴接缝或播放头也完全保留原始时刻
        val disabledNearSeam = resolveExternalDropPlacement(
            segments = segs,
            rawTimeMs = 9_950L,
            playheadMs = 4_000L,
            pxPerSecond = 24f,
            magnetEnabled = false,
        )
        assertEquals(9_950L, disabledNearSeam.timeMs)
        assertEquals(computeExternalDropSlot(segs, 9_950L), disabledNearSeam.slotIndex)
        assertFalse(disabledNearSeam.snapped)

        val disabledNearPlayhead = resolveExternalDropPlacement(
            segments = segs,
            rawTimeMs = 4_050L,
            playheadMs = 4_000L,
            pxPerSecond = 24f,
            magnetEnabled = false,
        )
        assertEquals(4_050L, disabledNearPlayhead.timeMs)
        assertEquals(computeExternalDropSlot(segs, 4_050L), disabledNearPlayhead.slotIndex)
        assertFalse(disabledNearPlayhead.snapped)

        // 开启磁吸但按住 Alt（altBypass = true）时，同样临时屏蔽外部拖放磁吸
        val altBypassNearSeam = resolveExternalDropPlacement(
            segments = segs,
            rawTimeMs = 9_950L,
            playheadMs = 4_000L,
            pxPerSecond = 24f,
            magnetEnabled = true,
            altBypass = true,
        )
        assertEquals(9_950L, altBypassNearSeam.timeMs)
        assertEquals(computeExternalDropSlot(segs, 9_950L), altBypassNearSeam.slotIndex)
        assertFalse(altBypassNearSeam.snapped)

        val altBypassNearPlayhead = resolveExternalDropPlacement(
            segments = segs,
            rawTimeMs = 4_050L,
            playheadMs = 4_000L,
            pxPerSecond = 24f,
            magnetEnabled = true,
            altBypass = true,
        )
        assertEquals(4_050L, altBypassNearPlayhead.timeMs)
        assertEquals(computeExternalDropSlot(segs, 4_050L), altBypassNearPlayhead.slotIndex)
        assertFalse(altBypassNearPlayhead.snapped)
    }

    @Test
    fun `applyResizeFromOrigin stays idempotent after clamping at boundaries and avoids 0_25x cumulative drift`() {
        val fullVideo = ClipSegment.Video("v1", ClipSource.session("a/1"), ClipRange(0L, 10_000L))
        val maxOutMap = mapOf(fullVideo.source to 10_000L)
        val snapshot = listOf(fullVideo)

        // 右缘撞到素材末尾上限 (+400ms) 后微幅回拉 (+200ms)，仍在边界外侧绝不误裁、且结果与起始快照完全一致
        val pushedPastMax = applyResizeFromOrigin(snapshot, 0, TrimEdge.RIGHT, 400L) { maxOutMap[it.source] ?: Long.MAX_VALUE }
        assertEquals(snapshot, pushedPastMax)
        val pulledOutsideMax = applyResizeFromOrigin(snapshot, 0, TrimEdge.RIGHT, 200L) { maxOutMap[it.source] ?: Long.MAX_VALUE }
        assertEquals(snapshot, pulledOutsideMax)

        // 真正回到边界内侧 (-150ms) 时精准裁到 9_850ms；重新拉回 0ms 时无损恢复快照
        val trimmedInside = applyResizeFromOrigin(snapshot, 0, TrimEdge.RIGHT, -150L) { maxOutMap[it.source] ?: Long.MAX_VALUE }!!
        assertEquals(9_850L, (trimmedInside[0] as ClipSegment.Video).outMillis)
        val restored = applyResizeFromOrigin(snapshot, 0, TrimEdge.RIGHT, 0L) { maxOutMap[it.source] ?: Long.MAX_VALUE }
        assertEquals(snapshot, restored)

        // 左缘撞到 0L 下限 (-300ms) 后回拉 (-100ms) 同样保持 0L 不变脏
        val leftClamped = applyResizeFromOrigin(snapshot, 0, TrimEdge.LEFT, -300L) { maxOutMap[it.source] ?: Long.MAX_VALUE }
        assertEquals(snapshot, leftClamped)
        val leftPulledOutside = applyResizeFromOrigin(snapshot, 0, TrimEdge.LEFT, -100L) { maxOutMap[it.source] ?: Long.MAX_VALUE }
        assertEquals(snapshot, leftPulledOutside)
        val leftTrimmedInside = applyResizeFromOrigin(snapshot, 0, TrimEdge.LEFT, 250L) { maxOutMap[it.source] ?: Long.MAX_VALUE }!!
        assertEquals(250L, (leftTrimmedInside[0] as ClipSegment.Video).inMillis)

        // 0.25x 慢放基于起始快照按累计净偏移重算，无多次微动舍入累积误差
        val slowSnap = listOf(
            ClipSegment.Video("v-slow", ClipSource.session("a/slow"), ClipRange(2_000L, 10_000L), speed = 0.25f),
        )
        val slowResized = applyResizeFromOrigin(slowSnap, 0, TrimEdge.RIGHT, 400L) { 20_000L }!!
        assertEquals(10_100L, (slowResized[0] as ClipSegment.Video).outMillis)
    }

    @Test
    fun `980x640 editor layout keeps window captions uncovered tabs unclipped and video controls reachable in both themes`() {
        val cacheDir = temp.newFolder("covers")
        val source1 = ClipSource.session("bili_1/s1")
        val videoSeg = ClipSegment.Video("v1", source1, ClipRange(12_000L, 84_000L), volume = 1.25f, muted = false, speed = 1.5f)
        val stillSeg = ClipSegment.Still("st1", ClipSource.file("media/banner.png"), durationMillis = 2_650L)
        val items = listOf(
            MaterialItem(
                id = materialIdOf(source1),
                tab = MaterialTab.RECORDING,
                source = source1,
                title = "晚安星野超长直播标题测试不截断提示",
                subtitle = "11-29 20:00 · 42 分钟",
                file = File(cacheDir, "s1.flv"),
                coverFile = null,
            ),
        )
        val cache = CoverFrameCache(cacheDir)
        val chrome = WindowChromeActions(isMaximized = false, onMinimize = {}, onToggleMaximize = {}, onClose = {})

        for (dark in listOf(false, true)) {
            var unexpectedStillCommits = 0
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(980, 640), 1f) {
                    LiveRecDesktopTheme(isDark = dark) {
                        CompositionLocalProvider(LocalWindowChromeActions provides chrome) {
                            EditorTheme {
                                Column(Modifier.fillMaxSize().background(EditorColors.Background)) {
                                    Row(
                                        Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Spacer(Modifier.weight(1f))
                                        WindowCaptionButtons()
                                    }
                                    Box(Modifier.weight(1f).fillMaxWidth()) {
                                        Row(Modifier.fillMaxSize().padding(12.dp)) {
                                            MaterialLibraryPanel(
                                                items = items,
                                                loading = false,
                                                addedIds = setOf(materialIdOf(source1)),
                                                coverCache = cache,
                                                onAdd = {},
                                                onImport = {},
                                                onDrag = { _, _ -> },
                                                onDragEnd = { _, _ -> },
                                                modifier = Modifier.weight(0.23f).fillMaxHeight(),
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            PreviewPanel(
                                                frameFlow = MutableStateFlow(null),
                                                playing = false,
                                                label = "第 1 段 · 00:48",
                                                playheadMsProvider = { 10_000L },
                                                totalMs = 48_000L,
                                                hasContent = true,
                                                onTogglePlay = {},
                                                modifier = Modifier.weight(0.53f).fillMaxHeight(),
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            InspectorPanel(
                                                segments = listOf(videoSeg, stillSeg),
                                                selectedIndex = 0,
                                                materialLabel = items.first().title,
                                                onJumpTo = {},
                                                onDelete = {},
                                                onStillDurationChangeById = { _, _ -> unexpectedStillCommits++ },
                                                onVideoTrimById = { _, _, _ -> },
                                                onVideoResetTrimById = {},
                                                onVideoAudioSpeedChangeById = { _, _, _, _ -> },
                                                canResetTrim = true,
                                                canSplit = true,
                                                onSplit = {},
                                                onMoveLeft = {},
                                                onMoveRight = {},
                                                modifier = Modifier.weight(0.24f).fillMaxHeight(),
                                            )
                                        }
                                        SubtitleStylePanel(
                                            style = SubtitleStyleConfig(),
                                            onChange = {},
                                            onSave = {},
                                            onCancel = {},
                                            modifier = Modifier.align(Alignment.CenterEnd),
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

                    // 1. 三个素材短标签与三个属性快捷按钮在 980px 下全部等分可见且宽度 > 10px（杜绝 TooltipBox 吞 weight 导致塌缩为 0）
                    for (label in listOf("录制", "视频", "图片", "分割", "前移", "后移")) {
                        val node = nodes.firstOrNull {
                            it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == label }
                        }
                        assertTrue("Expected '$label' node with width > 10f at 980x640, got ${node?.boundsInRoot}", node != null && node.boundsInRoot.width > 10f)
                    }

                    // 2. 属性栏视频控制（音量/倍速/区间精调）全部渲染
                    assertTrue("音量" in allTexts)
                    assertTrue("125%" in allTexts)
                    assertTrue("倍速" in allTexts)
                    assertTrue("1.5x" in allTexts)
                    assertTrue("素材区间" in allTexts)

                    // 3. 字幕样式浮层锚定在顶栏下方，绝不遮盖窗口最小化/关闭按钮
                    val closeBtn = nodes.first {
                        it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().contains("关闭窗口")
                    }
                    val styleHeader = nodes.first {
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == "字幕样式微调" }
                    }
                    assertTrue(
                        "SubtitleStylePanel (${styleHeader.boundsInRoot.top}) must sit below window caption buttons (${closeBtn.boundsInRoot.bottom})",
                        styleHeader.boundsInRoot.top >= closeBtn.boundsInRoot.bottom,
                    )
                }

                // 4. DesktopDropOverlay 支持工作台自定义文案
                TypographyScene(IntSize(980, 640), 1f) {
                    LiveRecDesktopTheme(isDark = dark) {
                        DesktopDropOverlay(
                            visible = true,
                            title = "松手导入到当前素材库",
                            subtitle = "批量导入测试",
                            hints = listOf("视频", "图片"),
                        )
                    }
                }.use { scene ->
                    scene.render()
                    val texts = scene.semanticsNodes().flatMap {
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text }
                    }
                    assertTrue("松手导入到当前素材库" in texts)
                }
            }
            assertEquals(0, unexpectedStillCommits)
        }
    }

    @Test
    fun `cancelExportsAndDeleteDraft awaits every cancel before deleting and aborts on timeout`() = runBlocking {
        val timeline = mutableListOf<String>()
        val okOutcome = cancelExportsAndDeleteDraft(
            runningJobIds = listOf("job-1", "job-2"),
            cancelAndJoin = { id ->
                delay(15)
                timeline += "joined:$id"
                true
            },
            deleteDraft = {
                timeline += "delete"
                true
            },
        )
        assertEquals(DraftDeleteOutcome.DELETED, okOutcome)
        assertEquals(listOf("joined:job-1", "joined:job-2", "delete"), timeline)

        var deleteCalledOnTimeout = false
        val timeoutOutcome = cancelExportsAndDeleteDraft(
            runningJobIds = listOf("job-stuck"),
            cancelAndJoin = { false },
            deleteDraft = {
                deleteCalledOnTimeout = true
                true
            },
        )
        assertEquals(DraftDeleteOutcome.CANCEL_TIMEOUT, timeoutOutcome)
        assertFalse("Must abort store.delete when cancelAndJoin times out", deleteCalledOnTimeout)

        val failedOutcome = cancelExportsAndDeleteDraft(
            runningJobIds = emptyList(),
            cancelAndJoin = { true },
            deleteDraft = { false },
        )
        assertEquals(DraftDeleteOutcome.DELETE_FAILED, failedOutcome)
    }

    @Test
    fun `Esc yields to InlineTitleField cancel and MaterialSearchField clear before root exit`() {
        // 1. InlineTitleField 按 Esc 取消重命名时，随后失焦/卸载绝不把草稿名称提交回去
        var renaming by mutableStateOf(true)
        var titleTextEditing by mutableStateOf(false)
        val committed = mutableListOf<String>()
        var canceled = 0
        val titleRootShortcuts = mutableListOf<EditorShortcut>()

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(400, 120), 1f) {
                LiveRecDesktopTheme(isDark = false) {
                    EditorTheme {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .focusable()
                                .editorRootKeyShortcuts(
                                    enabled = true,
                                    textEditing = titleTextEditing,
                                    onShortcut = { titleRootShortcuts += it },
                                ),
                        ) {
                            if (renaming) {
                                InlineTitleField(
                                    initial = "原始标题",
                                    onCommit = {
                                        committed += it
                                        renaming = false
                                        titleTextEditing = false
                                    },
                                    onCancel = {
                                        canceled++
                                        renaming = false
                                        titleTextEditing = false
                                    },
                                    onFocusChanged = { titleTextEditing = it },
                                )
                            }
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                val titleNode = scene.semanticsNodes().single {
                    it.config.getOrNull(SemanticsProperties.EditableText) != null
                }
                if (titleNode.config.getOrNull(SemanticsProperties.Focused) != true) {
                    titleNode.config.getOrNull(SemanticsActions.RequestFocus)?.action?.invoke()
                    scene.render()
                }
                assertTrue("InlineTitleField must gain focus on mount", titleTextEditing)
                assertTrue(
                    titleNode.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("误修改标题")) == true,
                )
                scene.render()

                scene.press(Key.Escape)
                assertEquals(1, canceled)
                assertFalse("InlineTitleField should close on Esc", renaming)
                assertTrue("Esc cancel must not trigger onCommit during blur/dispose", committed.isEmpty())
                assertTrue("Root must not steal Esc before InlineTitleField", titleRootShortcuts.isEmpty())
            }
        }

        // 2. MaterialSearchField 有搜索词时首次 Esc 只清空搜索，第二次空输入 Esc 才冒泡触发 EXIT_TEXT_EDIT
        val cacheDir = temp.newFolder("esc-search")
        val cache = CoverFrameCache(cacheDir)
        var searchTextEditing by mutableStateOf(false)
        val searchRootShortcuts = mutableListOf<EditorShortcut>()

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(340, 480), 1f) {
                LiveRecDesktopTheme(isDark = false) {
                    EditorTheme {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .focusable()
                                .editorRootKeyShortcuts(
                                    enabled = true,
                                    textEditing = searchTextEditing,
                                    onShortcut = {
                                        searchRootShortcuts += it
                                        if (it == EditorShortcut.EXIT_TEXT_EDIT) {
                                            searchTextEditing = false
                                        }
                                    },
                                ),
                        ) {
                            MaterialLibraryPanel(
                                items = emptyList(),
                                loading = false,
                                addedIds = emptySet(),
                                coverCache = cache,
                                onAdd = {},
                                onImport = {},
                                onDrag = { _, _ -> },
                                onDragEnd = { _, _ -> },
                                onTextEditingChange = { searchTextEditing = it },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                val searchNode = scene.semanticsNodes().single {
                    it.config.getOrNull(SemanticsProperties.EditableText) != null
                }
                scene.pointerTap(searchNode.boundsInRoot.center)
                if (scene.semanticsNodes().single { it.config.getOrNull(SemanticsProperties.EditableText) != null }
                        .config.getOrNull(SemanticsProperties.Focused) != true
                ) {
                    searchNode.config.getOrNull(SemanticsActions.RequestFocus)?.action?.invoke()
                    scene.render()
                }
                assertTrue("Search field must be focused", searchTextEditing)

                val focusedSearch = scene.semanticsNodes().single {
                    it.config.getOrNull(SemanticsProperties.EditableText) != null
                }
                assertTrue(
                    focusedSearch.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("星野")) == true,
                )
                scene.render()
                assertEquals(
                    "星野",
                    scene.semanticsNodes().single {
                        it.config.getOrNull(SemanticsProperties.EditableText) != null
                    }.config[SemanticsProperties.EditableText].text,
                )

                // 第一次 Esc：清空搜索词，根节点不得提前拦截或退出编辑态
                scene.press(Key.Escape)
                assertEquals(
                    "",
                    scene.semanticsNodes().single {
                        it.config.getOrNull(SemanticsProperties.EditableText) != null
                    }.config[SemanticsProperties.EditableText].text,
                )
                assertTrue("First Esc on non-empty search must stay in search field", searchRootShortcuts.isEmpty())
                assertTrue("First Esc must keep search focus", searchTextEditing)

                // 第二次 Esc：搜索框已空，事件冒泡到根部 .onKeyEvent 触发 EXIT_TEXT_EDIT
                scene.press(Key.Escape)
                assertEquals(listOf(EditorShortcut.EXIT_TEXT_EDIT), searchRootShortcuts)
                assertFalse("Second Esc on empty search must exit text editing", searchTextEditing)
            }
        }
    }

    @Test
    fun `switching directly between Still segments commits dirty input only to previous segment id`() {
        val stillA = ClipSegment.Still("st-a", ClipSource.file("media/a.png"), durationMillis = 3_000L)
        val stillB = ClipSegment.Still("st-b", ClipSource.file("media/b.png"), durationMillis = 5_000L)
        var selectedIndex by mutableIntStateOf(0)
        var textEditing by mutableStateOf(false)
        val committed = mutableListOf<Pair<String, Long>>()

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(340, 720), 1f) {
                LiveRecDesktopTheme(isDark = false) {
                    EditorTheme {
                        InspectorPanel(
                            segments = listOf(stillA, stillB),
                            selectedIndex = selectedIndex,
                            materialLabel = if (selectedIndex == 0) "图片A" else "图片B",
                            onJumpTo = {},
                            onDelete = {},
                            onStillDurationChange = {
                                error("Legacy callback must not fire when onStillDurationChangeById is set")
                            },
                            onStillDurationChangeById = { id, millis -> committed += id to millis },
                            onTextEditingChange = { textEditing = it },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                val inputA = scene.semanticsNodes().single {
                    it.config.getOrNull(SemanticsProperties.EditableText) != null
                }
                assertEquals("3", inputA.config[SemanticsProperties.EditableText].text)

                scene.pointerTap(inputA.boundsInRoot.center)
                if (scene.semanticsNodes().single { it.config.getOrNull(SemanticsProperties.EditableText) != null }
                        .config.getOrNull(SemanticsProperties.Focused) != true
                ) {
                    inputA.config.getOrNull(SemanticsActions.RequestFocus)?.action?.invoke()
                    scene.render()
                }
                assertTrue("Still A input must gain focus", textEditing)

                val focusedA = scene.semanticsNodes().single {
                    it.config.getOrNull(SemanticsProperties.EditableText) != null
                }
                assertTrue(
                    focusedA.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("8")) == true,
                )
                scene.render()
                assertTrue("Dirty input must not commit before switching/blurring", committed.isEmpty())

                // 不先失焦也不按回车，直接从 st-a 切换到 st-b
                selectedIndex = 1
                scene.render()

                assertEquals(
                    "Dirty text from Still A must commit ONLY to st-a and never overwrite st-b",
                    listOf("st-a" to 8_000L),
                    committed,
                )
                val inputB = scene.semanticsNodes().single {
                    it.config.getOrNull(SemanticsProperties.EditableText) != null
                }
                assertEquals("Still B input must show its own duration (5s)", "5", inputB.config[SemanticsProperties.EditableText].text)
                assertFalse("Text editing state must reset cleanly after old Still disposes", textEditing)
            }
        }
    }

    @Test
    fun `InspectorPanel separates overlay style editing and authoritative export controls without duplicate toggles`() {
        val seg = ClipSegment.Video("v1", ClipSource.session("a/1"), ClipRange(0L, 10_000L))
        var activeTab by mutableStateOf(InspectorTab.OVERLAY)
        var openedDanmakuSettings = 0

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(320, 620), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        InspectorPanel(
                            segments = listOf(seg),
                            selectedIndex = 0,
                            materialLabel = "测试片段",
                            onJumpTo = {},
                            onDelete = {},
                            activeTab = activeTab,
                            onSelectTab = { activeTab = it },
                            subtitleStyleDirty = true,
                            showSubtitlesPreview = false,
                            subtitlesStale = true,
                            danmakuStyle = DanmakuStyleConfig(),
                            danmakuFilter = DanmakuFilterConfig(collapseDuplicates = true),
                            exportOptions = ClipExportOptions(burnDanmaku = true),
                            onOpenDanmakuSettings = { openedDanmakuSettings++ },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                val overlayTexts = scene.semanticsNodes().flatMap {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text }
                }
                assertTrue("字幕弹幕页应保留字幕样式编辑入口", "保存样式" in overlayTexts && "恢复默认" in overlayTexts)
                assertTrue("预览字幕关闭时应给出提示", overlayTexts.any { it.contains("当前预览已关闭「字幕」叠加层") })
                assertFalse("字幕弹幕页不应重复放置显示弹幕开关", "显示弹幕" in overlayTexts)

                val scrollNode = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null
                }
                scrollNode.config[SemanticsActions.ScrollBy].action?.invoke(0f, 800f)
                scene.render()

                val adjustNode = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == "调整" }
                }
                scene.pointerDown(adjustNode.boundsInRoot.center)
                scene.pointerUp(adjustNode.boundsInRoot.center)
                scene.render()
                assertEquals(1, openedDanmakuSettings)

                val goExportNode = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == "去导出页" }
                }
                scene.pointerDown(goExportNode.boundsInRoot.center)
                scene.pointerUp(goExportNode.boundsInRoot.center)
                scene.render()
                assertEquals(InspectorTab.EXPORT, activeTab)

                val exportTexts = scene.semanticsNodes().flatMap {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text }
                }
                assertTrue("导出页作为唯一权威入口应保留字幕导出模式与烧录开关", "字幕导出模式" in exportTexts && "烧录高能弹幕" in exportTexts)
                assertTrue("字幕失效时导出页应提醒", exportTexts.any { it.contains("现有字幕已失效") })
            }
        }
    }

    private fun relativeLuminance(color: Color): Double {
        fun linear(channel: Float): Double {
            val value = channel.toDouble()
            return if (value <= 0.04045) value / 12.92 else Math.pow((value + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * linear(color.red) + 0.7152 * linear(color.green) + 0.0722 * linear(color.blue)
    }

    private fun contrastRatio(first: Color, second: Color): Double {
        val high = maxOf(relativeLuminance(first), relativeLuminance(second))
        val low = minOf(relativeLuminance(first), relativeLuminance(second))
        return (high + 0.05) / (low + 0.05)
    }
}
