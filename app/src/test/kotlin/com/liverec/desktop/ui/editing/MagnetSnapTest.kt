package com.liverec.desktop.ui.editing

import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.editing.ClipSourceKind
import com.liverec.desktop.editing.TrimEdge
import com.liverec.desktop.editing.resizeSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 磁吸。
 *
 * 回归自：磁吸开关只影响「点击定位播放头」，拖片段、拉手柄全不参与，
 * 用户完全感觉不到它存在。现在覆盖裁剪与换位。
 */
class MagnetSnapTest {

    private fun video(id: String, inMs: Long, outMs: Long) = ClipSegment.Video(
        id = id,
        source = ClipSource(ClipSourceKind.SESSION, "room/session"),
        range = ClipRange(inMs, outMs),
    )

    // ── 裁剪吸附 ──

    @Test
    fun `边缘离候选足够近时吸过去`() {
        // 40px/s，阈值 12px = 300ms
        val snapped = MagnetSnap.snapEdge(
            edgeMillis = 5_100L,
            candidates = listOf(5_000L, 10_000L),
            pxPerSecond = 40f,
        )
        assertEquals(5_000L, snapped)
    }

    @Test
    fun `边缘离候选太远时不吸`() {
        val snapped = MagnetSnap.snapEdge(
            edgeMillis = 5_500L,
            candidates = listOf(5_000L),
            pxPerSecond = 40f,
        )
        assertEquals(5_500L, snapped)
    }

    @Test
    fun `多个候选时取最近的那个`() {
        val snapped = MagnetSnap.snapEdge(
            edgeMillis = 5_100L,
            candidates = listOf(4_800L, 5_200L),
            pxPerSecond = 40f,
        )
        assertEquals(5_200L, snapped)
    }

    @Test
    fun `缩放越大吸附距离越短`() {
        // 160px/s 下 12px 只有 75ms，5000 吸不到 4900
        val far = MagnetSnap.snapEdge(4_900L, listOf(5_000L), pxPerSecond = 160f)
        assertEquals(4_900L, far)
        // 4px/s 下 12px 有 3000ms，能吸到
        val near = MagnetSnap.snapEdge(4_900L, listOf(5_000L), pxPerSecond = 4f)
        assertEquals(5_000L, near)
    }

    @Test
    fun `自己的两端不在候选里_消除相邻接缝12px起步死区`() {
        val segments = listOf(video("a", 0, 5_000), video("b", 0, 3_000))
        val candidates = MagnetSnap.trimCandidates(segments, selfIndex = 0, playheadMs = 9_999L)
        // 片段 a 自身右界 5000（同时是 b 左界）必须剔除，仅保留 b 右界 8000 + 播放头 9999
        assertEquals(listOf(8_000L, 9_999L), candidates)
        assertFalse("不能包含自身右界 5000，否则起步被吸死 12px", 5_000L in candidates)
    }

    @Test
    fun `中间段裁剪剔除前后相邻自身接缝且支持排除播放头重叠原点`() {
        val segments = listOf(video("a", 0, 5_000), video("b", 0, 3_000), video("c", 0, 4_000))
        val candidates = MagnetSnap.trimCandidates(
            segments = segments,
            selfIndex = 1,
            playheadMs = 6_500L,
            excludeEdgeMillis = 8_000L,
        )
        assertEquals(listOf(0L, 12_000L, 6_500L), candidates)

        // 当播放头恰好停在当前拖动边原点（8000ms）时也被排除，消除起步粘死
        val noStick = MagnetSnap.trimCandidates(
            segments = segments,
            selfIndex = 1,
            playheadMs = 8_000L,
            excludeEdgeMillis = 8_000L,
        )
        assertEquals(listOf(0L, 12_000L), noStick)
    }

    @Test
    fun `snapEdgeDetailed 与 snapTimeDetailed 精确报告是否触发磁吸`() {
        val hit = MagnetSnap.snapEdgeDetailed(5_100L, listOf(5_000L), pxPerSecond = 40f)
        assertTrue(hit.snapped)
        assertEquals(5_000L, hit.millis)

        val miss = MagnetSnap.snapEdgeDetailed(5_500L, listOf(5_000L), pxPerSecond = 40f)
        assertFalse(miss.snapped)
        assertEquals(5_500L, miss.millis)

        val playheadHit = TimelineMetrics.snapTimeDetailed(8_050L, listOf(0L, 8_000L), pxPerSecond = 24f)
        assertTrue(playheadHit.snapped)
        assertEquals(8_000L, playheadHit.millis)
    }

    @Test
    fun `撞边界夹断后反向回拉在未回到边缘内侧前绝不误裁`() {
        // 满长 10 秒片段，maxOutMillis = 10_000，无法继续向右拉长
        val startSeg = video("full", 0L, 10_000L)
        var currentSeg: ClipSegment = startSeg
        val maxOut = 10_000L

        fun applyDragTotal(desiredTotalDeltaMs: Long) {
            val actualApplied = MagnetSnap.actualTrimAppliedMillis(
                startDurationMillis = startSeg.durationMillis,
                currentDurationMillis = currentSeg.durationMillis,
                edge = TrimEdge.RIGHT,
            )
            val deltaToApply = desiredTotalDeltaMs - actualApplied
            if (deltaToApply != 0L) {
                currentSeg = resizeSegment(currentSeg, TrimEdge.RIGHT, deltaToApply, maxOutMillis = maxOut)
            }
        }

        // 1. 向右误拉 +400ms（撞墙被夹在 10_000ms）
        applyDragTotal(400L)
        assertEquals(10_000L, currentSeg.durationMillis)

        // 2. 向左回拉 200ms（累计仍在边缘右侧 +200ms），绝不应误裁
        applyDragTotal(200L)
        assertEquals(10_000L, currentSeg.durationMillis)

        // 3. 继续向左进入片段内部 -150ms，此时精准裁到 9_850ms
        applyDragTotal(-150L)
        assertEquals(9_850L, currentSeg.durationMillis)
    }

    @Test
    fun `边缘绝对位置按前面片段累加`() {
        val segments = listOf(video("a", 0, 5_000), video("b", 0, 3_000))
        assertEquals(0L, MagnetSnap.edgeMillisOf(segments, 0, TrimEdge.LEFT))
        assertEquals(5_000L, MagnetSnap.edgeMillisOf(segments, 0, TrimEdge.RIGHT))
        assertEquals(5_000L, MagnetSnap.edgeMillisOf(segments, 1, TrimEdge.LEFT))
        assertEquals(8_000L, MagnetSnap.edgeMillisOf(segments, 1, TrimEdge.RIGHT))
    }

    // ── 换位吸附 ──

    @Test
    fun `换位时左缘吸到接缝`() {
        val snapped = MagnetSnap.snapDropX(
            draggedLeftPx = 201f,
            seams = listOf(0f, 200f, 500f),
        )
        assertEquals(200f, snapped, 0.001f)
    }

    @Test
    fun `换位时离接缝太远不吸`() {
        val snapped = MagnetSnap.snapDropX(
            draggedLeftPx = 240f,
            seams = listOf(0f, 200f, 500f),
        )
        assertEquals(240f, snapped, 0.001f)
    }

    @Test
    fun `落点接缝包含起点与其它块的右边界`() {
        // 三块：a 在 2、宽 100；b 在 104、宽 50；c 在 156、宽 80。gap = 2。
        val homeX = floatArrayOf(2f, 104f, 156f)
        val widths = listOf(100f, 50f, 80f)
        val seams = MagnetSnap.dropSeams(homeX, widths, draggingIndex = 1, gapPx = 2f, insetPx = 2f)
        // 自己的右边界（104+50）不进候选；a 的右边界 2+100+1=103，c 的 156+80+1=237
        assertEquals(listOf(2f, 103f, 237f), seams)
    }

    @Test
    fun `单块时只有起点可吸`() {
        val seams = MagnetSnap.dropSeams(floatArrayOf(2f), listOf(100f), draggingIndex = 0, gapPx = 2f, insetPx = 2f)
        assertEquals(listOf(2f), seams)
    }

    @Test
    fun `微小位移逐步拖过吸附点时能正常吸附并平滑脱离`() {
        // 候选点在 1000ms，40px/s 下 12px 阈值 = 300ms，吸附区间为 [700, 1300]
        val candidate = 1_000L
        val edgeStart = 500L
        var totalDragMs = 0f
        var appliedMs = 0L

        // 每次只拖 50ms（相当于单帧 2px）
        val stepMs = 50f
        val positions = mutableListOf<Long>()

        for (i in 1..20) { // 拖 1000ms，从 500 走到 1500
            totalDragMs += stepMs
            val rawEdge = edgeStart + totalDragMs.toLong()
            val targetEdge = MagnetSnap.snapEdge(rawEdge, listOf(candidate), pxPerSecond = 40f)
            val delta = targetEdge - (edgeStart + appliedMs)
            appliedMs += delta
            positions.add(edgeStart + appliedMs)
        }

        // 步进追踪：
        // 550, 600, 650 (未吸)
        assertEquals(550L, positions[0])
        assertEquals(600L, positions[1])
        assertEquals(650L, positions[2])
        // 700 到 1300 进入吸附死区，全部稳定锁在 1000ms
        assertEquals(1000L, positions[3]) // raw=700
        assertEquals(1000L, positions[9]) // raw=1000
        assertEquals(1000L, positions[15]) // raw=1300
        // 1350 顺利脱离磁吸，恢复跟随鼠标
        assertEquals(1350L, positions[16])
        assertEquals(1400L, positions[17])
        assertEquals(1500L, positions[19])
    }

    @Test
    fun `换位连续微动不锁死在接缝`() {
        val seam = 100f
        val homeX = 0f
        var total = 0f
        val stepPx = 1f
        val offsets = mutableListOf<Float>()

        // 拖动 200 步，每步 1px
        for (i in 1..200) {
            total += stepPx
            val rawLeft = homeX + total
            val effectiveLeft = MagnetSnap.snapDropX(rawLeft, listOf(seam), thresholdPx = 12f)
            val effectiveOffset = effectiveLeft - homeX
            offsets.add(effectiveOffset)
        }

        // 87px 时未吸（距离 13px > 12px）
        assertEquals(87f, offsets[86], 0.001f)
        // 88px 到 112px 锁在 100f
        assertEquals(100f, offsets[87], 0.001f)
        assertEquals(100f, offsets[99], 0.001f) // raw=100
        assertEquals(100f, offsets[111], 0.001f) // raw=112
        // 113px 脱离吸附
        assertEquals(113f, offsets[112], 0.001f)
        // 200px 正常到达
        assertEquals(200f, offsets[199], 0.001f)
    }

    // ── 低缩放封顶、优先级决胜、双边吸附、原位滞回、慢放防抖与 Alt 绕过 ──

    @Test
    fun `低缩放封顶 650ms_彻底消除 4px 每秒下 6 秒黑洞死区`() {
        assertEquals(650L, MagnetSnap.snapThresholdMillis(pxPerSecond = 4f))
        assertEquals(416L, MagnetSnap.snapThresholdMillis(pxPerSecond = 24f))
        assertEquals(62L, MagnetSnap.snapThresholdMillis(pxPerSecond = 160f))
        assertEquals(220L, MagnetSnap.snapThresholdMillis(pxPerSecond = 4f, thresholdPx = 7f, maxThresholdMillis = 220L))

        val seam = listOf(MagnetTarget(20_000L, priority = 2))
        // 4px/s 下 600ms 距离在 650ms 窗口内，可吸附
        val hit = MagnetSnap.snapTargetsDetailed(20_600L, seam, pxPerSecond = 4f)
        assertTrue(hit.snapped)
        assertEquals(20_000L, hit.millis)

        // 4px/s 下 900ms 距离超出 650ms 封顶（旧逻辑 12px=3000ms 会被吸死），绝不再出现大黑洞
        val miss = MagnetSnap.snapTargetsDetailed(20_900L, seam, pxPerSecond = 4f)
        assertFalse(miss.snapped)
        assertEquals(20_900L, miss.millis)
    }

    @Test
    fun `优先级决胜_极近窗口内接缝与播放头优先于弹幕波峰且与列表顺序无关`() {
        val peak = MagnetTarget(5_000L, priority = 0)
        val seamNear = MagnetTarget(5_020L, priority = 2)
        // 40px/s 下 thresholdMs=250，tieWindow = min(30, 250/4) = 30ms；距离差 15 - 5 = 10 <= 30ms，接缝胜出
        val resForward = MagnetSnap.snapTargetsDetailed(5_005L, listOf(peak, seamNear), pxPerSecond = 40f)
        val resReverse = MagnetSnap.snapTargetsDetailed(5_005L, listOf(seamNear, peak), pxPerSecond = 40f)
        assertTrue(resForward.snapped)
        assertEquals(5_020L, resForward.millis)
        assertEquals(5_020L, resReverse.millis)

        // 当接缝远超 tieWindow（95ms > 30ms）时，直接命中近处的弹幕波峰
        val seamFar = MagnetTarget(5_100L, priority = 2)
        val resPeak = MagnetSnap.snapTargetsDetailed(5_005L, listOf(peak, seamFar), pxPerSecond = 40f)
        assertTrue(resPeak.snapped)
        assertEquals(5_000L, resPeak.millis)
    }

    @Test
    fun `单段长录播从弹幕时间戳提取高能波峰中心且间距不小于 2000ms`() {
        val total = 90_000L
        val timestamps = mutableListOf<Long>()
        // 2_000ms 零星 1 条（不应提取）
        timestamps += 2_000L
        // 15_200..15_600 高潮波峰（8 条）
        repeat(8) { i -> timestamps += 15_200L + i * 50L }
        // 16_100..16_400 相邻次峰（6 条，距主峰 < 2000ms 应被抑制）
        repeat(6) { i -> timestamps += 16_100L + i * 50L }
        // 55_300..55_700 第二个高潮波峰（7 条）
        repeat(7) { i -> timestamps += 55_300L + i * 50L }

        val peaks = MagnetSnap.extractDanmakuPeakMillis(timestamps, totalMillis = total, minSeparationMillis = 2_000L)
        assertEquals(2, peaks.size)
        assertTrue("首个波峰中心应落在 15.2s..15.8s，实际=${peaks[0]}", peaks[0] in 15_100L..15_800L)
        assertTrue("第二个波峰中心应落在 55.2s..55.8s，实际=${peaks[1]}", peaks[1] in 55_100L..55_800L)
        assertTrue(peaks[1] - peaks[0] >= 2_000L)

        // 平坦均值流不应误提波峰
        val flat = (0 until 60).flatMap { sec -> List(4) { sec * 1_000L + it * 100L } }
        assertTrue(MagnetSnap.extractDanmakuPeakMillis(flat, totalMillis = 60_000L).isEmpty())
    }

    @Test
    fun `拖动片段换位_起点无 12px 死区_左缘右缘双向吸附接缝与播放头_脱离原位后允许回吸`() {
        // 3 段：[0..5000], [5000..8000], [8000..12000]，pxPerSecond = 40f
        val seamsMillis = listOf(0L, 5_000L, 8_000L, 12_000L)
        val pxPerSec = 40f
        val segWidthPx = TimelineMetrics.xForTime(3_000L, pxPerSec) // 120px
        val originLeftPx = TimelineMetrics.xForTime(5_000L, pxPerSec) // 200px

        // 1. 起拖仅微移 3px（hasLeftOrigin=false），即便播放头停在原位 5000ms，也不得被自身原位粘死
        val startMove = MagnetSnap.snapSegmentDrag(
            rawLeftPx = originLeftPx + 3f,
            segmentWidthPx = segWidthPx,
            seamsMillis = seamsMillis,
            draggingIndex = 1,
            playheadMs = 5_000L,
            pxPerSecond = pxPerSec,
            hasLeftOrigin = false,
        )
        assertFalse(startMove.snapped)
        assertEquals(originLeftPx + 3f, startMove.leftPx, 0.001f)

        // 2. 向右拖动使【右缘】靠近非相邻静止接缝 12000ms（x=480 -> left=360）
        val nearRightSeamLeft = TimelineMetrics.xForTime(12_000L, pxPerSec) - segWidthPx - 5f
        val snapRight = MagnetSnap.snapSegmentDrag(
            rawLeftPx = nearRightSeamLeft,
            segmentWidthPx = segWidthPx,
            seamsMillis = seamsMillis,
            draggingIndex = 1,
            playheadMs = 2_000L,
            pxPerSecond = pxPerSec,
            hasLeftOrigin = true,
        )
        assertTrue(snapRight.snapped)
        assertEquals(SnapEdgeSide.RIGHT, snapRight.matchedSide)
        assertEquals(12_000L, snapRight.guideTimeMillis)
        assertEquals(TimelineMetrics.xForTime(12_000L, pxPerSec) - segWidthPx, snapRight.leftPx, 0.01f)

        // 3. 向左拖动使【左缘】靠近非相邻接缝 0ms
        val nearZeroLeft = 4f
        val snapLeft = MagnetSnap.snapSegmentDrag(
            rawLeftPx = nearZeroLeft,
            segmentWidthPx = segWidthPx,
            seamsMillis = seamsMillis,
            draggingIndex = 1,
            playheadMs = 10_000L,
            pxPerSecond = pxPerSec,
            hasLeftOrigin = true,
        )
        assertTrue(snapLeft.snapped)
        assertEquals(SnapEdgeSide.LEFT, snapLeft.matchedSide)
        assertEquals(0L, snapLeft.guideTimeMillis)
        assertEquals(0f, snapLeft.leftPx, 0.01f)

        // 4. 【右缘】吸附当前播放头 10000ms
        val nearPlayheadRight = TimelineMetrics.xForTime(10_000L, pxPerSec) - segWidthPx + 4f
        val snapPlayhead = MagnetSnap.snapSegmentDrag(
            rawLeftPx = nearPlayheadRight,
            segmentWidthPx = segWidthPx,
            seamsMillis = seamsMillis,
            draggingIndex = 1,
            playheadMs = 10_000L,
            pxPerSecond = pxPerSec,
            hasLeftOrigin = true,
        )
        assertTrue(snapPlayhead.snapped)
        assertEquals(SnapEdgeSide.RIGHT, snapPlayhead.matchedSide)
        assertEquals(10_000L, snapPlayhead.guideTimeMillis)

        // 5. 拖离原位超过 12px 后拖回原位 5000ms 附近（hasLeftOrigin=true），允许回吸归位
        val returnOrigin = MagnetSnap.snapSegmentDrag(
            rawLeftPx = originLeftPx + 4f,
            segmentWidthPx = segWidthPx,
            seamsMillis = seamsMillis,
            draggingIndex = 1,
            playheadMs = 2_000L,
            pxPerSecond = pxPerSec,
            hasLeftOrigin = true,
        )
        assertTrue(returnOrigin.snapped)
        assertEquals(5_000L, returnOrigin.guideTimeMillis)
        assertEquals(originLeftPx, returnOrigin.leftPx, 0.01f)

        // 6. 低缩放 4px/s 下不出现 3000ms 黑洞：距 0ms 1000ms (4px) 不吸
        val lowZoomMiss = MagnetSnap.snapSegmentDrag(
            rawLeftPx = TimelineMetrics.xForTime(1_000L, 4f),
            segmentWidthPx = TimelineMetrics.xForTime(3_000L, 4f),
            seamsMillis = seamsMillis,
            draggingIndex = 1,
            playheadMs = 10_000L,
            pxPerSecond = 4f,
            hasLeftOrigin = true,
        )
        assertFalse(lowZoomMiss.snapped)
    }

    @Test
    fun `裁剪滞回归位_起拖无死区且拖出回拉可吸回起始边_慢放 0_25x 与 0_3x 零震荡`() {
        val segments = listOf(video("a", 0, 5_000), video("b", 0, 4_000))
        val edgeStart = 5_000L
        val peaks = listOf(2_500L)

        // 1. hasLeftOrigin=false 时 edgeStart 不在候选列表内（起拖无 12px 死区）
        val beforeLeave = MagnetSnap.trimTargets(
            segments = segments,
            selfIndex = 0,
            playheadMs = 5_000L,
            edgeStartMillis = edgeStart,
            hasLeftOrigin = false,
            danmakuPeaksMs = peaks,
        )
        assertFalse(beforeLeave.any { it.millis == edgeStart })
        assertTrue(beforeLeave.any { it.millis == 2_500L && it.priority == 0 })

        // 2. hasLeftOrigin=true 时允许以 priority >= 1 吸回原位
        val afterLeave = MagnetSnap.trimTargets(
            segments = segments,
            selfIndex = 0,
            playheadMs = 9_000L,
            edgeStartMillis = edgeStart,
            hasLeftOrigin = true,
            danmakuPeaksMs = peaks,
        )
        val originTarget = afterLeave.firstOrNull { it.millis == edgeStart }
        assertTrue(originTarget != null && originTarget.priority == 1)

        // 3. 慢放 0.25x / 0.3x 逐步拖动：时长单调无 ±2~4ms 震荡，且可精准归零
        for (speed in listOf(0.25f, 0.3f, 0.5f)) {
            val startSeg = ClipSegment.Video(
                id = "slow-$speed",
                source = ClipSource(ClipSourceKind.SESSION, "room/session"),
                range = ClipRange(1_000L, 2_000L),
                speed = speed,
            )
            var currentSeg: ClipSegment = startSeg
            var lastQuantized = 0L
            val durations = mutableListOf<Long>()
            // 逐毫秒向右拉 20ms，再逐毫秒向左回拉到原点
            val trajectory = (1L..20L).toList() + (19L downTo 0L).toList()
            for (desired in trajectory) {
                val applied = MagnetSnap.actualTrimAppliedMillis(
                    startDurationMillis = startSeg.durationMillis,
                    currentDurationMillis = currentSeg.durationMillis,
                    edge = TrimEdge.RIGHT,
                )
                val step = MagnetSnap.resolveTrimResizeStep(
                    desiredTotalDelta = desired,
                    actualApplied = applied,
                    inFlightDelta = 0L,
                    speed = speed,
                    lastDispatchedQuantizedDelta = lastQuantized,
                )
                if (step.deltaToApply != 0L) {
                    currentSeg = resizeSegment(currentSeg, TrimEdge.RIGHT, step.deltaToApply, maxOutMillis = 10_000L)
                    lastQuantized = step.quantizedDesiredDelta
                } else if (step.quantizedDesiredDelta != lastQuantized) {
                    lastQuantized = step.quantizedDesiredDelta
                }
                durations += currentSeg.durationMillis
            }
            // 前半段向右单调不减，终点精准回到初始时长
            val forward = durations.take(20)
            for (i in 1 until forward.size) {
                assertTrue("speed=$speed 向右拖动时长不应回弹震荡: $forward", forward[i] >= forward[i - 1])
            }
            assertEquals("speed=$speed 拖回原点应精确归位", startSeg.durationMillis, durations.last())
        }
    }

    @Test
    fun `Alt 修饰键临时屏蔽磁吸并在松开后恢复`() {
        assertTrue(MagnetSnap.isMagnetActive(magnetEnabled = true, altPressed = false))
        assertFalse(MagnetSnap.isMagnetActive(magnetEnabled = true, altPressed = true))
        assertFalse(MagnetSnap.isMagnetActive(magnetEnabled = false, altPressed = false))
        assertFalse(MagnetSnap.isMagnetActive(magnetEnabled = false, altPressed = true))
    }

    @Test
    fun `第 0 段左缘向左外拉恢复被裁片头时 clampNonNegative=false 保留负偏移不锁死在 0`() {
        val targets = listOf(MagnetTarget(5_000L, priority = 2))
        val clamped = MagnetSnap.snapTargetsDetailed(
            edgeMillis = -1_200L,
            targets = targets,
            pxPerSecond = 24f,
            clampNonNegative = true,
        )
        assertFalse(clamped.snapped)
        assertEquals(0L, clamped.millis)

        val unclamped = MagnetSnap.snapTargetsDetailed(
            edgeMillis = -1_200L,
            targets = targets,
            pxPerSecond = 24f,
            clampNonNegative = false,
        )
        assertFalse(unclamped.snapped)
        assertEquals(-1_200L, unclamped.millis)
    }

    @Test
    fun `quantizeTrimTotalDelta 对慢放按最小源步长量化且常速保持精确`() {
        assertEquals(123L, MagnetSnap.quantizeTrimTotalDelta(123L, 1f))
        assertEquals(-77L, MagnetSnap.quantizeTrimTotalDelta(-77L, 2f))
        // 0.25x -> 步长 4ms
        assertEquals(0L, MagnetSnap.quantizeTrimTotalDelta(1L, 0.25f))
        assertEquals(4L, MagnetSnap.quantizeTrimTotalDelta(3L, 0.25f))
        assertEquals(-8L, MagnetSnap.quantizeTrimTotalDelta(-7L, 0.25f))
        // 0.5x -> 步长 2ms
        assertEquals(2L, MagnetSnap.quantizeTrimTotalDelta(1L, 0.5f))
        assertEquals(4L, MagnetSnap.quantizeTrimTotalDelta(4L, 0.5f))
    }
}
