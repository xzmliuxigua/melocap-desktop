package com.liverec.desktop.ui.editing

import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.editing.ClipSourceKind
import com.liverec.desktop.editing.TrimEdge
import org.junit.Assert.assertEquals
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
    fun `自己的两端不在候选里`() {
        val segments = listOf(video("a", 0, 5_000), video("b", 0, 3_000))
        val candidates = MagnetSnap.trimCandidates(segments, selfIndex = 0, playheadMs = 9_999L)
        // 片段 b 的两端（5000 / 8000）+ 播放头 9999，不含片段 a 的 0 / 5000
        assertEquals(listOf(5_000L, 8_000L, 9_999L), candidates)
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
}
