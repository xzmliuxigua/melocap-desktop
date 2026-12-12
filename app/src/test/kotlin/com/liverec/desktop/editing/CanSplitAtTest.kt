package com.liverec.desktop.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 分割键的亮态必须等于它真的能不能切。
 *
 * 原先工具条用 `selectedIndex in segments.indices` 门控，但 `onSplit` 实际切的是
 * **播放头所在段** —— 选中 A、播放头在 B 时按钮亮着却切了 B；
 * 播放头贴在段首时按钮亮着却什么都切不出来。
 */
class CanSplitAtTest {
    private val source = ClipSource.session("bilibili_1/20260101_000000")
    private fun video(start: Long, end: Long) = ClipSegment.Video(source, start, end)
    private fun still(duration: Long) = ClipSegment.Still(source, duration)

    @Test
    fun `空时间线不能切`() {
        assertFalse(canSplitAt(emptyList(), 0L))
    }

    @Test
    fun `播放头在段中间可以切`() {
        assertTrue(canSplitAt(listOf(video(0, 8000)), 4000L))
    }

    @Test
    fun `播放头贴在段首不能切`() {
        assertFalse(canSplitAt(listOf(video(0, 8000)), 0L))
    }

    @Test
    fun `播放头贴在段尾不能切`() {
        assertFalse(canSplitAt(listOf(video(0, 8000)), 8000L))
    }

    @Test
    fun `播放头在总时长之外不能切`() {
        assertFalse(canSplitAt(listOf(video(0, 8000)), 99_000L))
    }

    @Test
    fun `图片段不足两秒时中间也切不开`() {
        // 1.5 秒的图片，任一切点都会留下不足 1 秒的半段
        assertFalse(canSplitAt(listOf(still(1500)), 700L))
    }

    @Test
    fun `图片段足够长时可以切`() {
        assertTrue(canSplitAt(listOf(still(4000)), 2000L))
    }

    @Test
    fun `多段时按播放头所在段判定`() {
        val list = listOf(video(0, 8000), video(8000, 16000))
        assertTrue(canSplitAt(list, 12_000L))
        assertFalse(canSplitAt(list, 8000L))
    }

    @Test
    fun `canSplitAt 与 splitSegmentAt 在倍速及边界下判定一致`() {
        val fast = ClipSegment.Video(source = source, range = ClipRange(0L, 12_000L), speed = 2.0f) // duration = 6000ms
        val slow = ClipSegment.Video(source = source, range = ClipRange(0L, 4_000L), speed = 0.5f)  // duration = 8000ms
        val stillSeg = still(3_000L)
        val segments = listOf(fast, slow, stillSeg)

        val probePoints = listOf(
            0L, 100L, 500L, 1_500L, 3_000L, 5_900L, 6_000L,
            6_200L, 6_600L, 10_000L, 13_900L, 14_000L,
            14_500L, 15_500L, 16_900L, 17_000L,
        )
        for (pos in probePoints) {
            val located = resolvePlayheadSegment(segments, pos)
            val expected = located != null && located.second > 0L &&
                located.second < segments[located.first].durationMillis &&
                splitSegment(segments[located.first], located.second) != null
            assertEquals("pos=$pos", expected, canSplitAt(segments, pos))
        }
    }

    @Test
    fun `canTrimSegmentAtPlayhead 在左右裁剪与倍速倒放下与 trimSegmentToPlayhead 一致`() {
        val seg0 = ClipSegment.Video(source = source, range = ClipRange(0L, 10_000L), speed = 2.0f, reversed = true) // dur=5000ms
        val seg1 = still(3_000L)
        val segments = listOf(seg0, seg1)

        val probes = listOf(0L, 200L, 600L, 2_500L, 4_400L, 4_900L, 5_000L, 5_500L, 6_500L, 7_500L, 8_000L)
        for (pos in probes) {
            assertEquals(
                "LEFT pos=$pos",
                trimSegmentToPlayhead(segments, pos, TrimEdge.LEFT) != null,
                canTrimSegmentAtPlayhead(segments, pos, TrimEdge.LEFT),
            )
            assertEquals(
                "RIGHT pos=$pos",
                trimSegmentToPlayhead(segments, pos, TrimEdge.RIGHT) != null,
                canTrimSegmentAtPlayhead(segments, pos, TrimEdge.RIGHT),
            )
        }
    }

    @Test
    fun `deleteSegmentsByIds 按集合批量移除并在空集或未命中时保持原列表`() {
        val s0 = video(0, 5_000)
        val s1 = video(5_000, 10_000)
        val s2 = still(2_000)
        val list = listOf(s0, s1, s2)

        assertSame(list, deleteSegmentsByIds(list, emptySet()))
        assertSame(list, deleteSegmentsByIds(list, setOf("non-existent")))

        val after = deleteSegmentsByIds(list, setOf(s0.id, s2.id))
        assertEquals(listOf(s1), after)
    }

    @Test
    fun `toggleSegmentsDisabledByIds 混合状态先统一禁用再统一启用`() {
        val s0 = ClipSegment.Video(source = source, range = ClipRange(0L, 4_000L), disabled = false)
        val s1 = ClipSegment.Video(source = source, range = ClipRange(4_000L, 8_000L), disabled = true)
        val s2 = ClipSegment.Still(source = source, durationMillis = 2_000L, disabled = false)
        val list = listOf(s0, s1, s2)
        val batch = setOf(s0.id, s1.id)

        val step1 = toggleSegmentsDisabledByIds(list, batch)
        assertTrue(step1[0].disabled)
        assertTrue(step1[1].disabled)
        assertFalse(step1[2].disabled)

        val step2 = toggleSegmentsDisabledByIds(step1, batch)
        assertFalse(step2[0].disabled)
        assertFalse(step2[1].disabled)
        assertFalse(step2[2].disabled)
    }

    @Test
    fun `toggleSegmentsMutedByIds 忽略图片段且在纯图片选区时无操作`() {
        val v0 = ClipSegment.Video(source = source, range = ClipRange(0L, 4_000L), muted = false)
        val v1 = ClipSegment.Video(source = source, range = ClipRange(4_000L, 8_000L), muted = true)
        val stillOnly = still(2_000L)
        val list = listOf(v0, stillOnly, v1)

        assertSame(list, toggleSegmentsMutedByIds(list, setOf(stillOnly.id)))

        val step1 = toggleSegmentsMutedByIds(list, setOf(v0.id, stillOnly.id, v1.id))
        assertTrue((step1[0] as ClipSegment.Video).muted)
        assertTrue((step1[2] as ClipSegment.Video).muted)
        assertEquals(stillOnly, step1[1])

        val step2 = toggleSegmentsMutedByIds(step1, setOf(v0.id, stillOnly.id, v1.id))
        assertFalse((step2[0] as ClipSegment.Video).muted)
        assertFalse((step2[2] as ClipSegment.Video).muted)
    }

    @Test
    fun `duplicateSegmentsByIds 按原顺序追加在最后选中段之后并分配全新唯一 ID`() {
        val s0 = ClipSegment.Video(source = source, range = ClipRange(0L, 3_000L), speed = 1.5f, reversed = true)
        val s1 = still(2_000L)
        val s2 = ClipSegment.Video(source = source, range = ClipRange(3_000L, 7_000L), muted = true, volume = 0.4f)
        val s3 = still(1_500L)
        val list = listOf(s0, s1, s2, s3)
        val oldIds = list.mapTo(HashSet()) { it.id }

        val updated = duplicateSegmentsByIds(list, setOf(s0.id, s2.id))
        assertEquals(6, updated.size)
        assertEquals(s0, updated[0])
        assertEquals(s1, updated[1])
        assertEquals(s2, updated[2])
        assertEquals(s3, updated[5])

        val copy0 = updated[3] as ClipSegment.Video
        val copy2 = updated[4] as ClipSegment.Video
        assertTrue(copy0.id !in oldIds)
        assertTrue(copy2.id !in oldIds)
        assertTrue(copy0.id != copy2.id)
        assertEquals(s0.range, copy0.range)
        assertEquals(1.5f, copy0.speed, 0.001f)
        assertTrue(copy0.reversed)
        assertEquals(s2.range, copy2.range)
        assertTrue(copy2.muted)
        assertEquals(0.4f, copy2.volume, 0.001f)
    }
}
