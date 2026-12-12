package com.liverec.desktop.ui.editing

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.editing.TrimEdge
import kotlin.math.abs
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.components.bucketPixelRange
import com.liverec.desktop.ui.components.windowedDensityBuckets
import com.liverec.desktop.ui.theme.EditorTheme
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import javax.swing.SwingUtilities

class TimelineMetricsTest {
    @Test
    fun `缩放两端夹在默认下限 0_04 与 160 并支持长视频动态下限`() {
        assertEquals(TimelineMetrics.MIN_PX_PER_SECOND, TimelineMetrics.pxPerSecondForZoom(0f), 0.001f)
        assertEquals(160f, TimelineMetrics.pxPerSecondForZoom(1f), 0.001f)
        assertEquals(160f, TimelineMetrics.pxPerSecondForZoom(2f), 0.001f)

        // 4 小时 (14,400s) 在 720px 视口下的动态下限 = 720 / 14400 = 0.05 px/s
        val min4h = TimelineMetrics.effectiveMinPxPerSecond(totalMillis = 14_400_000L, viewportPx = 720f)
        assertEquals(0.05f, min4h, 0.001f)
        assertEquals(0.05f, TimelineMetrics.pxPerSecondForZoom(0f, min4h), 0.001f)
        assertEquals(160f, TimelineMetrics.pxPerSecondForZoom(1f, min4h), 0.001f)

        // 短片 (30s) 在 720px 视口下仍守住 4 px/s 基线，不把缩放滑块锁在极高值
        assertEquals(4f, TimelineMetrics.effectiveMinPxPerSecond(totalMillis = 30_000L, viewportPx = 720f), 0.001f)
    }

    @Test
    fun `缩放映射可逆`() {
        for (px in listOf(0.04f, 0.5f, 4f, 12f, 24f, 60f, 160f)) {
            val zoom = TimelineMetrics.zoomForPxPerSecond(px)
            assertEquals(px, TimelineMetrics.pxPerSecondForZoom(zoom), 0.01f)
        }
        val min1h = TimelineMetrics.effectiveMinPxPerSecond(3_600_000L, 720f)
        for (px in listOf(min1h, 1f, 4f, 24f, 160f)) {
            val zoom = TimelineMetrics.zoomForPxPerSecond(px, min1h)
            assertEquals(px, TimelineMetrics.pxPerSecondForZoom(zoom, min1h), 0.01f)
        }
    }

    @Test
    fun `默认缩放对应 24 像素每秒`() {
        val zoom = TimelineMetrics.zoomForPxPerSecond(TimelineMetrics.DEFAULT_PX_PER_SECOND)
        assertEquals(24f, TimelineMetrics.pxPerSecondForZoom(zoom), 0.01f)
    }

    @Test
    fun `适配把任意时长完整装进可视宽度_覆盖 30 秒 17 分钟 1 小时 4 小时`() {
        // 30 秒短片在 1000px 下可适度放大铺满（33.33 px/s）
        assertEquals(33.333f, TimelineMetrics.fitPxPerSecond(30_000L, 1000f), 0.05f)
        // 超短视频上限封顶 160 px/s
        assertEquals(160f, TimelineMetrics.fitPxPerSecond(1_000L, 1000f), 0.01f)

        // 截图原案例：16分59秒 (1,019,450ms) 在 ~700px 视口下，fit 必须突破 4px/s 限制降到 ~0.686 px/s
        val fit17m = TimelineMetrics.fitPxPerSecond(1_019_450L, 700f)
        assertTrue("17 分钟视频 fit 后应小于 1 px/s 以便一屏看全，实际=$fit17m", fit17m < 1f)
        assertEquals(700f, TimelineMetrics.xForTime(1_019_450L, fit17m), 1f)

        // 1 小时与 4 小时录播在 720px 视口下同样能一屏装满全片
        val fit1h = TimelineMetrics.fitPxPerSecond(3_600_000L, 720f)
        assertEquals(720f, TimelineMetrics.xForTime(3_600_000L, fit1h), 1f)

        val fit4h = TimelineMetrics.fitPxPerSecond(14_400_000L, 720f)
        assertEquals(720f, TimelineMetrics.xForTime(14_400_000L, fit4h), 1f)
    }

    @Test
    fun `12小时录播适配720像素时滑块左端与全片末帧重合`() {
        val totalMs = 12L * 3_600_000L
        val fit = TimelineMetrics.fitPxPerSecond(totalMs, 720f)
        val min = TimelineMetrics.effectiveMinPxPerSecond(totalMs, 720f)
        assertEquals(1f / 60f, fit, 1e-8f)
        assertEquals("0.0167 px/s", TimelineMetrics.formatZoomScale(fit))
        assertEquals(fit, min, 0f)
        assertEquals(0f, TimelineMetrics.zoomForPxPerSecond(fit, min), 0f)
        assertEquals(fit, TimelineMetrics.pxPerSecondForZoom(0f, min), 0f)
        assertEquals(720f, TimelineMetrics.xForTime(totalMs, fit), 0.0001f)
        for (scale in listOf(fit, TimelineMetrics.ABSOLUTE_MIN_PX_PER_SECOND)) {
            assertTrue(TimelineMetrics.rulerStepSeconds(scale) * scale >= 68f)
        }
    }

    @Test
    fun `空项目适配回默认值`() {
        assertEquals(TimelineMetrics.DEFAULT_PX_PER_SECOND, TimelineMetrics.fitPxPerSecond(0L, 1000f), 0.01f)
    }

    @Test
    fun `刻度步长随密度平滑步进并覆盖 1m 至 1h 防止极小缩放标签重叠`() {
        assertEquals(1, TimelineMetrics.rulerStepSeconds(160f))
        assertEquals(5, TimelineMetrics.rulerStepSeconds(24f))
        assertEquals(10, TimelineMetrics.rulerStepSeconds(10f))
        assertEquals(30, TimelineMetrics.rulerStepSeconds(4f))
        // 17 分钟适配（~0.68 px/s）→ 120s (2 分钟间隔)，间距 ~82px >= 68px
        assertEquals(120, TimelineMetrics.rulerStepSeconds(0.68f))
        // 1 小时适配（0.2 px/s）→ 600s (10 分钟间隔)，间距 120px >= 68px
        assertEquals(600, TimelineMetrics.rulerStepSeconds(0.2f))
        // 4 小时适配（0.05 px/s）→ 1800s (30 分钟间隔)，间距 90px >= 68px
        assertEquals(1800, TimelineMetrics.rulerStepSeconds(0.05f))

        for (px in listOf(0.05f, 0.2f, 0.68f, 4f, 10f, 24f, 160f)) {
            val step = TimelineMetrics.rulerStepSeconds(px)
            assertTrue("px=$px 步长=$step 间距=${step * px} 应 >= 68px", step * px >= 68f)
        }
    }

    @Test
    fun `像素与毫秒互为逆运算`() {
        assertEquals(120f, TimelineMetrics.xForTime(5_000L, 24f), 0.01f)
        assertEquals(5_000L, TimelineMetrics.timeForX(120f, 24f))
    }

    @Test
    fun `负坐标夹到零`() {
        assertEquals(0L, TimelineMetrics.timeForX(-40f, 24f))
        assertEquals(0f, TimelineMetrics.xForTime(-100L, 24f), 0.001f)
    }

    @Test
    fun `吸附命中阈值内的最近边界`() {
        val candidates = listOf(0L, 8_000L, 16_000L)
        // 24px/s 下 6px ≈ 250ms
        assertEquals(8_000L, TimelineMetrics.snapTime(8_100L, candidates, 24f))
        assertEquals(8_000L, TimelineMetrics.snapTime(7_900L, candidates, 24f))
    }

    @Test
    fun `超出阈值不吸附`() {
        assertEquals(7_000L, TimelineMetrics.snapTime(7_000L, listOf(0L, 8_000L), 24f))
    }

    @Test
    fun `吸附结果不为负`() {
        assertEquals(0L, TimelineMetrics.snapTime(50L, listOf(-500L), 24f))
    }

    @Test
    fun `时间码按短时长分秒与超一小时时分秒格式化`() {
        assertEquals("00:00", TimelineMetrics.formatRulerLabel(0L))
        assertEquals("01:05", TimelineMetrics.formatRulerLabel(65_000L))
        assertEquals("59:59", TimelineMetrics.formatRulerLabel(3_599_000L))
        assertEquals("1:00:00", TimelineMetrics.formatRulerLabel(3_600_000L))
        assertEquals("1:30:00", TimelineMetrics.formatRulerLabel(5_400_000L))
        assertEquals("0.68 px/s", TimelineMetrics.formatZoomScale(0.684f))
        assertEquals("4.0 px/s", TimelineMetrics.formatZoomScale(4f))
        assertEquals("24 px/s", TimelineMetrics.formatZoomScale(24f))
    }

    @Test
    fun `半秒片段在最小缩放下仍有正宽度`() {
        val width = TimelineMetrics.xForTime(500L, TimelineMetrics.MIN_PX_PER_SECOND)
        assertTrue(width > 0f)
        assertTrue(TimelineMetrics.MIN_HIT_WIDTH_DP >= 8f)
    }

    @Test
    fun `单片段拖动始终返回插槽0且指示线在起点`() {
        val homeX = floatArrayOf(2f)
        val widths = listOf(100f)
        val target = TimelineMetrics.calculateDropTarget(homeX, widths, 0, 50f, gapPx = 2f, insetPx = 2f)
        assertEquals(0, target.slotIndex)
        assertEquals(2f, target.indicatorX, 0.01f)
    }

    @Test
    fun `3段拖动第1段跨过第2段中心返回插槽1`() {
        // 段0: 0..800 (center 400), 段1: 802..1202 (center 1002), 段2: 1204..1604 (center 1404)
        val homeX = floatArrayOf(0f, 802f, 1204f)
        val widths = listOf(800f, 400f, 400f)
        // 拖动第0段向右 650px: center = 400 + 650 = 1050 > 1002
        val target = TimelineMetrics.calculateDropTarget(homeX, widths, 0, 650f, gapPx = 2f, insetPx = 0f)
        assertEquals(1, target.slotIndex)
        // 插在段1与段2之间: 802 + 400 + 1 = 1203
        assertEquals(1203f, target.indicatorX, 0.01f)
    }

    @Test
    fun `3段拖动第1段跨过第3段中心返回插槽2`() {
        val homeX = floatArrayOf(0f, 802f, 1204f)
        val widths = listOf(800f, 400f, 400f)
        // 拖动第0段向右 1100px: center = 400 + 1100 = 1500 > 1404
        val target = TimelineMetrics.calculateDropTarget(homeX, widths, 0, 1100f, gapPx = 2f, insetPx = 0f)
        assertEquals(2, target.slotIndex)
        // 插在最后: 1204 + 400 + 1 = 1605
        assertEquals(1605f, target.indicatorX, 0.01f)
    }

    @Test
    fun `3段拖动第3段向左跨过第2段中心返回插槽1`() {
        val homeX = floatArrayOf(0f, 802f, 1204f)
        val widths = listOf(800f, 400f, 400f)
        // 第2段 center = 1404. 跨过段1 center (1002) 但在段0 center (400) 之右:
        // dx = -500 -> center = 1404 - 500 = 904. (400 < 904 < 1002)
        val target = TimelineMetrics.calculateDropTarget(homeX, widths, 2, -500f, gapPx = 2f, insetPx = 0f)
        assertEquals(1, target.slotIndex)
        // 插在段0与段1之间: 0 + 800 + 1 = 801
        assertEquals(801f, target.indicatorX, 0.01f)
    }

    @Test
    fun `3段拖动第3段向左跨过第1段中心返回插槽0`() {
        val homeX = floatArrayOf(0f, 802f, 1204f)
        val widths = listOf(800f, 400f, 400f)
        // dx = -1100 -> center = 1404 - 1100 = 304 < 400
        val target = TimelineMetrics.calculateDropTarget(homeX, widths, 2, -1100f, gapPx = 2f, insetPx = 0f)
        assertEquals(0, target.slotIndex)
        assertEquals(0f, target.indicatorX, 0.01f)
    }

    @Test
    fun `零累计漂移：200 段末尾坐标严格对齐总时长`() {
        val durations = List(200) { 3_000L }
        val pxPerSec = 24f
        val spans = TimelineMetrics.layoutSegmentSpans(durations, pxPerSec)
        assertEquals(200, spans.size)
        assertEquals(0f, spans.first().leftPx, 0.001f)
        // 每段右界严丝合缝贴合下一段左界，无累计 gap 漂移
        for (i in 0 until spans.lastIndex) {
            assertEquals(spans[i].rightPx, spans[i + 1].leftPx, 0.001f)
        }
        val expectedEnd = TimelineMetrics.xForTime(200L * 3_000L, pxPerSec)
        assertEquals(expectedEnd, spans.last().rightPx, 0.01f)
    }

    @Test
    fun `4 小时超长录播最大缩放 160px 每秒下视口虚拟化不溢出且单块宽度严格有界`() {
        val fourHoursMs = 4L * 3600L * 1000L // 14,400,000 ms
        val maxPx = TimelineMetrics.MAX_PX_PER_SECOND // 160 px/s -> 2,304,000 px >> 262,142 px
        val totalWidthPx = TimelineMetrics.xForTime(fourHoursMs, maxPx)
        assertEquals(2_304_000f, totalWidthPx, 1f)
        assertEquals(fourHoursMs, TimelineMetrics.timeForX(totalWidthPx, maxPx))

        // 单段 4 小时在 1000px 视口中裁切后宽度远小于 Compose 262,142px 硬上限
        val scrollPx = 1_152_000f // 滚到第 2 小时位置
        val slice = TimelineMetrics.clipBlockVisualSlice(
            contentLeftPx = 0f,
            contentWidthPx = totalWidthPx,
            gapPx = 2f,
            viewportStartPx = scrollPx,
            viewportWidthPx = 1000f,
        )!!
        assertEquals(0f, slice.screenLeftPx, 0f)
        assertEquals(1000f, slice.clippedWidthPx, 0f)
        assertFalse(slice.showsLeftEdge)
        assertFalse(slice.showsRightEdge)
        assertEquals(scrollPx - 1f, slice.tilePhasePx, 0f)
        val afterScroll = TimelineMetrics.clipBlockVisualSlice(0f, totalWidthPx, 2f, scrollPx + 13.5f, 1000f)!!
        assertEquals(13.5f, afterScroll.tilePhasePx - slice.tilePhasePx, 0f)

        // 1000 段 4 小时录播在视口内仅返回极少数可见段
        val manyDurations = List(1000) { fourHoursMs / 1000L }
        val spans = TimelineMetrics.layoutSegmentSpans(manyDurations, maxPx)
        val visible = TimelineMetrics.visibleSegmentIndices(spans, viewportStartPx = scrollPx, viewportWidthPx = 1000f)
        assertTrue("可见段数应很少，实际=${visible.count()}", visible.count() in 1..4)
    }

    @Test
    fun `4 小时长段最大缩放下可渲染且滚到中部左右边缘仍能选中`() {
        val fourHoursMs = 4L * 3600L * 1000L
        val cacheDir = Files.createTempDirectory("timeline-4h-virtualized").toFile()
        try {
            val segments = listOf(
                ClipSegment.Video(
                    id = "seg-4h",
                    source = ClipSource.session("bili_1/long_stream"),
                    range = ClipRange(0L, fourHoursMs),
                ),
            )
            val danmaku = (0 until 500).map { it * 28_000L }
            val cache = CoverFrameCache(File(cacheDir, "covers"))
            val selected = mutableListOf<Int>()
            val playhead = mutableStateOf(0L)
            var scroll = 0f
            var trackRect: Rect? = null
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(980, 260), 1f) {
                    LiveRecDesktopTheme(isDark = true) {
                        EditorTheme {
                            TimelineView(
                                segments = segments,
                                selectedIndex = 0,
                                pxPerSecond = TimelineMetrics.MAX_PX_PER_SECOND,
                                magnetEnabled = true,
                                canUndo = false,
                                canRedo = false,
                                canSplit = true,
                                segmentCovers = emptyMap(),
                                coverCache = cache,
                                onSelect = { selected.add(it) },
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
                                onTrackBounds = { trackRect = it },
                                onTrackScrollPx = { scroll = it },
                                danmakuTimestamps = danmaku,
                                playheadMsProvider = { playhead.value },
                                externalDropInsertIndex = 0,
                            )
                        }
                    }
                }.use { scene ->
                    scene.render()
                    scene.layout("第 1 段")
                    playhead.value = fourHoursMs / 2
                    scene.render()
                    val track = checkNotNull(trackRect)
                    assertTrue("播放头跳至中部后应已横滚，实际 scroll=$scroll", scroll > track.width)
                    for (x in listOf(track.left + 1f, track.right - 1f)) {
                        val point = Offset(x, track.center.y)
                        scene.pointerDown(point)
                        scene.pointerUp(point)
                    }
                    assertEquals(listOf(0, 0), selected)
                }
            }
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun `缩放锚定保持鼠标或播放头所指时间点屏幕位置不变`() {
        val fourHoursMs = 4L * 3600L * 1000L
        val oldPx = 24f
        val newPx = 160f
        val viewport = 1000f
        // 第 15 分钟 (900s) 在旧缩放下位于 21,600px，将其置于视口中心 500px
        val oldScroll = 21_100f
        val anchorInViewport = 500f
        val newContentWidth = TimelineMetrics.xForTime(fourHoursMs, newPx) + 240f

        val newScroll = TimelineMetrics.anchoredScrollPx(
            currentScrollPx = oldScroll,
            anchorViewportX = anchorInViewport,
            oldPxPerSecond = oldPx,
            newPxPerSecond = newPx,
            contentWidthPx = newContentWidth,
            viewportWidthPx = viewport,
        )
        val screenXAfter = TimelineMetrics.xForTime(900_000L, newPx) - newScroll
        assertEquals(anchorInViewport, screenXAfter, 0.5f)
    }

    @Test
    fun `播放与键盘微调触发视口自动跟随`() {
        val contentWidth = 10_000f
        val viewport = 1_000f
        // 播放到 950px (> 92%) 翻页到左侧 15%
        val flipped = TimelineMetrics.followPlayheadScrollPx(
            playheadX = 950f,
            currentScrollPx = 0f,
            viewportWidthPx = viewport,
            contentWidthPx = contentWidth,
            isPlaying = true,
        )
        assertEquals(800f, flipped, 0.5f)

        // 视口安全区内不乱滚
        val steady = TimelineMetrics.followPlayheadScrollPx(
            playheadX = 500f,
            currentScrollPx = 0f,
            viewportWidthPx = viewport,
            contentWidthPx = contentWidth,
            isPlaying = true,
        )
        assertEquals(0f, steady, 0.01f)

        // 键盘微调跳到左侧视野外时带回视口
        val backInView = TimelineMetrics.followPlayheadScrollPx(
            playheadX = 300f,
            currentScrollPx = 1_000f,
            viewportWidthPx = viewport,
            contentWidthPx = contentWidth,
            isPlaying = false,
        )
        assertEquals(50f, backInView, 0.5f)
    }

    @Test
    fun `视口级弹幕分桶在放大后保持高精全局时间戳且不误染冷清区为高能波峰`() {
        val oneHourMs = 3_600_000L
        // 全场 36000 条弹幕（均速 10 条/秒），其中第 10 分钟仅有 1 条冷清弹幕
        val timestamps = ArrayList<Long>(36_001)
        for (i in 0 until 36_000) {
            val t = (i * 100L)
            if (t !in 600_000L until 660_000L) timestamps.add(t)
        }
        timestamps.add(620_500L)
        timestamps.sort()

        val quietBuckets = windowedDensityBuckets(
            sortedTimestamps = timestamps,
            totalMillis = oneHourMs,
            windowStartMs = 600_000L,
            windowEndMs = 660_000L,
            viewportPx = 600,
        )
        assertTrue(quietBuckets.isNotEmpty())
        val hit = quietBuckets.single { it.count > 0 }
        assertTrue(hit.startMillis in 619_000L..621_000L)
        assertTrue("单条冷清弹幕不应被染红，实际 ratio=${hit.ratio}", hit.ratio < 0.75f)
    }

    @Test
    fun `外部快捷键缩小时按旧缩放滚动量计算锚点_末尾播放头绝不被甩出视口`() {
        // 复现盲审 #34-6：60s 工程滚动在末尾 scrollPx=5000、播放头在 55s、pxPerSecond 从 100 缩到 69.15
        val newScroll = TimelineMetrics.externalZoomScrollPx(
            rawScrollPx = 5_000f,
            playheadMs = 55_000L,
            totalMs = 60_000L,
            oldPxPerSecond = 100f,
            newPxPerSecond = 69.15f,
            tailPaddingPx = 240f,
            viewportWidthPx = 1_000f,
        )
        val screenXAfter = TimelineMetrics.xForTime(55_000L, 69.15f) - newScroll
        assertEquals(500f, screenXAfter, 0.5f)
    }

    @Test
    fun `弹幕局部视口非整秒尾桶按真实时间戳比例映射像素_与标尺严格对齐`() {
        // 复现盲审 #34-7：160px/s 下 1000px 视口 = 6,250ms，产出 6 个 1000ms 桶 + 1 个 250ms 尾桶
        val timestamps = listOf(500L, 5_500L, 6_100L)
        val buckets = windowedDensityBuckets(
            sortedTimestamps = timestamps,
            totalMillis = 60_000L,
            windowStartMs = 0L,
            windowEndMs = 6_250L,
            viewportPx = 1_000,
        )
        assertEquals(7, buckets.size)
        val (b0Start, b0End) = bucketPixelRange(buckets[0], 0L, 6_250L, 1_000f)
        val (b5Start, b5End) = bucketPixelRange(buckets[5], 0L, 6_250L, 1_000f)
        val (b6Start, b6End) = bucketPixelRange(buckets[6], 0L, 6_250L, 1_000f)
        assertEquals(0f, b0Start, 0.01f)
        assertEquals(160f, b0End, 0.01f)
        assertEquals(800f, b5Start, 0.01f)
        assertEquals(960f, b5End, 0.01f)
        assertEquals(960f, b6Start, 0.01f)
        assertEquals(1_000f, b6End, 0.01f)
    }

    @Test
    fun `播放头拖拽 contentX 夹紧到媒体总宽_拖过结尾回拉零卡顿`() {
        assertEquals(0f, TimelineMetrics.clampPlayheadContentX(-50f, 1_200f), 0.001f)
        assertEquals(450f, TimelineMetrics.clampPlayheadContentX(450f, 1_200f), 0.001f)
        assertEquals(1_200f, TimelineMetrics.clampPlayheadContentX(1_680f, 1_200f), 0.001f)
        assertEquals(0f, TimelineMetrics.clampPlayheadContentX(300f, 0f), 0.001f)
    }

    @Test
    fun `磁吸标签精简时间码按十分之一秒格式化且不产生 60 秒进位异常`() {
        assertEquals("00:00.0", TimelineMetrics.formatSnapGuideTime(0L))
        assertEquals("00:15.2", TimelineMetrics.formatSnapGuideTime(15_200L))
        assertEquals("01:05.4", TimelineMetrics.formatSnapGuideTime(65_430L))
        assertEquals("00:06.0", TimelineMetrics.formatSnapGuideTime(5_990L))
    }

    @Test
    fun `TimelineView 在双主题下兼容外部吸附高亮参数与 Alt 键事件流且不崩溃`() {
        val cacheDir = Files.createTempDirectory("timeline-snap-ui-test").toFile()
        try {
            val segments = listOf(
                ClipSegment.Video(
                    id = "seg-1",
                    source = ClipSource.session("bili_1/s1"),
                    range = ClipRange(0L, 10_000L),
                ),
                ClipSegment.Video(
                    id = "seg-2",
                    source = ClipSource.session("bili_1/s2"),
                    range = ClipRange(0L, 10_000L),
                ),
            )
            val danmaku = listOf(3_100L, 3_200L, 3_300L, 3_400L, 3_500L)
            val cache = CoverFrameCache(File(cacheDir, "covers"))
            for (dark in listOf(false, true)) {
                SwingUtilities.invokeAndWait {
                    TypographyScene(IntSize(980, 260), 1f) {
                        LiveRecDesktopTheme(isDark = dark) {
                            EditorTheme {
                                TimelineView(
                                    segments = segments,
                                    selectedIndex = 0,
                                    playheadMs = 10_000L,
                                    pxPerSecond = 24f,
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
                                    danmakuTimestamps = danmaku,
                                    playheadMsProvider = { 10_000L },
                                    externalDropInsertIndex = 1,
                                    externalDropTimeMs = 10_000L,
                                    externalDropSnapped = true,
                                )
                            }
                        }
                    }.use { scene ->
                        scene.render()
                        scene.layout("第 1 段")
                        scene.hover(240, 120)
                        scene.capture(if (dark) "timeline-snap-dark-980x260.png" else "timeline-snap-light-980x260.png")
                    }
                }
            }
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun `实机指针拖动标尺无 overSlop 累加漂移`() {
        val cacheDir = Files.createTempDirectory("timeline-ruler-drag-test").toFile()
        try {
            val segments = listOf(
                ClipSegment.Video(
                    id = "seg-1",
                    source = ClipSource.session("bili_1/s1"),
                    range = ClipRange(0L, 10_000L),
                ),
                ClipSegment.Video(
                    id = "seg-2",
                    source = ClipSource.session("bili_1/s2"),
                    range = ClipRange(0L, 10_000L),
                ),
            )
            val cache = CoverFrameCache(File(cacheDir, "covers"))
            val playhead = mutableStateOf(0L)
            var trackRect: Rect? = null
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(980, 220), 1f) {
                    LiveRecDesktopTheme(isDark = true) {
                        EditorTheme {
                            TimelineView(
                                segments = segments,
                                selectedIndex = 0,
                                playheadMs = playhead.value,
                                pxPerSecond = 24f,
                                magnetEnabled = false,
                                canUndo = false,
                                canRedo = false,
                                canSplit = true,
                                segmentCovers = emptyMap(),
                                coverCache = cache,
                                onSelect = {},
                                onSeek = { playhead.value = it },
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
                                onTrackBounds = { trackRect = it },
                                playheadMsProvider = { playhead.value },
                            )
                        }
                    }
                }.use { scene ->
                    scene.render()
                    val bounds = checkNotNull(trackRect) { "trackBounds 应已上报" }
                    // 无弹幕条时标尺位于主轨正上方 24dp，中线在 bounds.top - 12f
                    val rulerY = bounds.top - 12f
                    scene.pointerDown(Offset(bounds.left + 60f, rulerY))
                    scene.pointerMove(Offset(bounds.left + 90f, rulerY))
                    scene.pointerMove(Offset(bounds.left + 125f, rulerY))
                    scene.pointerMove(Offset(bounds.left + 160f, rulerY))
                    scene.pointerUp(Offset(bounds.left + 160f, rulerY))
                }
            }
            val expectedMs = TimelineMetrics.timeForX(160f, 24f)
            assertTrue(
                "拖动标尺后播放头应精准落点 $expectedMs (±40ms)，实际=${playhead.value}",
                abs(playhead.value - expectedMs) <= 40L,
            )
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun `实机拖动播放头红帽无吞 slop 滞后、贴缝磁吸且静止按 Alt 立即脱吸`() {
        val cacheDir = Files.createTempDirectory("timeline-playhead-drag-test").toFile()
        try {
            val segments = listOf(
                ClipSegment.Video(
                    id = "seg-1",
                    source = ClipSource.session("bili_1/s1"),
                    range = ClipRange(0L, 10_000L),
                ),
                ClipSegment.Video(
                    id = "seg-2",
                    source = ClipSource.session("bili_1/s2"),
                    range = ClipRange(0L, 10_000L),
                ),
            )
            val cache = CoverFrameCache(File(cacheDir, "covers"))
            val playhead = mutableStateOf(5_000L)
            val altBypass = mutableStateOf(false)
            var trackRect: Rect? = null
            var snappedWhileDragging = -1L
            var unsnappedAfterAlt = -1L
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(980, 220), 1f) {
                    LiveRecDesktopTheme(isDark = true) {
                        EditorTheme {
                            TimelineView(
                                segments = segments,
                                selectedIndex = 0,
                                playheadMs = playhead.value,
                                pxPerSecond = 24f,
                                magnetEnabled = true,
                                canUndo = false,
                                canRedo = false,
                                canSplit = true,
                                segmentCovers = emptyMap(),
                                coverCache = cache,
                                onSelect = {},
                                onSeek = { playhead.value = it },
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
                                onTrackBounds = { trackRect = it },
                                playheadMsProvider = { playhead.value },
                                altBypassOverride = altBypass.value,
                            )
                        }
                    }
                }.use { scene ->
                    scene.render()
                    val bounds = checkNotNull(trackRect) { "trackBounds 应已上报" }
                    // 播放头位于 5000ms -> x=120f；红帽位于标尺下沿（bounds.top - 6f）
                    val capY = bounds.top - 6f
                    val startX = bounds.left + 120f
                    val nearSeamX = bounds.left + 235f // 距 10_000ms (240px) 接缝 5px
                    scene.pointerDown(Offset(startX, capY))
                    scene.pointerMove(Offset(bounds.left + 160f, capY))
                    scene.pointerMove(Offset(nearSeamX, capY))
                    snappedWhileDragging = playhead.value
                    // 鼠标静止不动，仅切换 Alt 绕过磁吸应立即脱吸至真实坐标
                    altBypass.value = true
                    scene.render()
                    unsnappedAfterAlt = playhead.value
                    scene.pointerUp(Offset(nearSeamX, capY))
                }
            }
            assertEquals("靠近 10s 接缝 5px 时播放头红帽应精准吸到 10000ms", 10_000L, snappedWhileDragging)
            val expectedRawMs = TimelineMetrics.timeForX(235f, 24f)
            assertTrue(
                "拖动中途按住 Alt 静止鼠标也应立即脱吸回真实位置 $expectedRawMs (±40ms)，实际=$unsnappedAfterAlt",
                abs(unsnappedAfterAlt - expectedRawMs) <= 40L,
            )
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun `播放头停在接缝时下方轨道裁剪手柄不被红帽抓手劫持`() {
        val cacheDir = Files.createTempDirectory("timeline-trim-hit-test").toFile()
        try {
            val segments = listOf(
                ClipSegment.Video(
                    id = "seg-1",
                    source = ClipSource.session("bili_1/s1"),
                    range = ClipRange(0L, 10_000L),
                ),
                ClipSegment.Video(
                    id = "seg-2",
                    source = ClipSource.session("bili_1/s2"),
                    range = ClipRange(0L, 10_000L),
                ),
            )
            val cache = CoverFrameCache(File(cacheDir, "covers"))
            val playhead = mutableStateOf(10_000L)
            var trackRect: Rect? = null
            var seekCalls = 0
            var resizeOriginCalls = 0
            var lastResizeEdge: TrimEdge? = null
            var lastTotalDelta = 0L
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(980, 220), 1f) {
                    LiveRecDesktopTheme(isDark = false) {
                        EditorTheme {
                            TimelineView(
                                segments = segments,
                                selectedIndex = 0,
                                playheadMs = playhead.value,
                                pxPerSecond = 24f,
                                magnetEnabled = true,
                                canUndo = false,
                                canRedo = false,
                                canSplit = true,
                                segmentCovers = emptyMap(),
                                coverCache = cache,
                                onSelect = {},
                                onSeek = {
                                    seekCalls++
                                    playhead.value = it
                                },
                                onScrubStart = {},
                                onScrubEnd = {},
                                onMove = { _, _ -> },
                                onResizeStart = {},
                                onResize = { _, _, _ -> },
                                onResizeFromOrigin = { _, edge, totalDelta ->
                                    resizeOriginCalls++
                                    lastResizeEdge = edge
                                    lastTotalDelta = totalDelta
                                },
                                onResizeEnd = {},
                                onZoomChange = {},
                                onFit = {},
                                onToggleMagnet = {},
                                onSplit = {},
                                onDelete = {},
                                onUndo = {},
                                onRedo = {},
                                onTrackBounds = { trackRect = it },
                                playheadMsProvider = { playhead.value },
                            )
                        }
                    }
                }.use { scene ->
                    scene.render()
                    val bounds = checkNotNull(trackRect) { "trackBounds 应已上报" }
                    // 播放头停在 10_000ms (x=240px)；在第 0 段右裁剪手柄（236px, 轨道中线）向左拖 48px
                    val trackMidY = bounds.top + bounds.height / 2f
                    val handleX = bounds.left + 236f
                    scene.pointerDown(Offset(handleX, trackMidY))
                    scene.pointerMove(Offset(handleX - 24f, trackMidY))
                    scene.pointerMove(Offset(handleX - 48f, trackMidY))
                    scene.pointerUp(Offset(handleX - 48f, trackMidY))
                }
            }
            assertTrue("点击播放头竖线处的轨道裁剪手柄应触发裁剪而非被播放头劫持", resizeOriginCalls > 0)
            assertEquals("应命中断点左侧的右裁剪手柄", TrimEdge.RIGHT, lastResizeEdge)
            assertEquals("不应误触发播放头拖动 seek", 0, seekCalls)
            assertTrue("向左拖 48px (24px/s) 净偏移应接近 -2000ms，实际=$lastTotalDelta", abs(lastTotalDelta - (-2_000L)) <= 60L)
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun `stepZoomPxPerSecond 按恒定倍率缩放并夹紧在动态下限与最大值之间`() {
        val min4h = TimelineMetrics.effectiveMinPxPerSecond(totalMillis = 14_400_000L, viewportPx = 720f)
        val zoomedIn = TimelineMetrics.stepZoomPxPerSecond(20f, 1.18f, min4h)
        assertEquals(23.6f, zoomedIn, 0.01f)
        val zoomedBack = TimelineMetrics.stepZoomPxPerSecond(zoomedIn, 1f / 1.18f, min4h)
        assertEquals(20f, zoomedBack, 0.01f)

        assertEquals(TimelineMetrics.MAX_PX_PER_SECOND, TimelineMetrics.stepZoomPxPerSecond(150f, 1.18f, min4h), 0.001f)
        assertEquals(min4h, TimelineMetrics.stepZoomPxPerSecond(min4h * 1.05f, 1f / 1.18f, min4h), 0.001f)
        assertEquals(TimelineMetrics.DEFAULT_PX_PER_SECOND, TimelineMetrics.stepZoomPxPerSecond(0f, 1.18f, min4h), 0.001f)
        assertEquals(TimelineMetrics.DEFAULT_PX_PER_SECOND, TimelineMetrics.stepZoomPxPerSecond(Float.NaN, 1.18f, min4h), 0.001f)
    }

    @Test
    fun `calculateDropTargetByPointerX 拖长片段越过短片段中点即可换位且不卡死`() {
        val homeX = floatArrayOf(0f, 400f)
        val widths = listOf(400f, 60f)

        val stayBefore = TimelineMetrics.calculateDropTargetByPointerX(
            homeX = homeX,
            widthsPx = widths,
            draggingIndex = 0,
            pointerContentX = 420f,
        )
        assertEquals(0, stayBefore.slotIndex)

        val swapAfter = TimelineMetrics.calculateDropTargetByPointerX(
            homeX = homeX,
            widthsPx = widths,
            draggingIndex = 0,
            pointerContentX = 435f,
        )
        assertEquals(1, swapAfter.slotIndex)
        assertEquals(460f, swapAfter.indicatorX, 0.01f)

        val dragLeftStay = TimelineMetrics.calculateDropTargetByPointerX(
            homeX = homeX,
            widthsPx = widths,
            draggingIndex = 1,
            pointerContentX = 210f,
        )
        assertEquals(1, dragLeftStay.slotIndex)

        val dragLeftCross = TimelineMetrics.calculateDropTargetByPointerX(
            homeX = homeX,
            widthsPx = widths,
            draggingIndex = 1,
            pointerContentX = 190f,
        )
        assertEquals(0, dragLeftCross.slotIndex)
        assertEquals(0f, dragLeftCross.indicatorX, 0.01f)
    }
}
