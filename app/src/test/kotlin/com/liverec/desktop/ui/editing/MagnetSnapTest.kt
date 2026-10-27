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
}
