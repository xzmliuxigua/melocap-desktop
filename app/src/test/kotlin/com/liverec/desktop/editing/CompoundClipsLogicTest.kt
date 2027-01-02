package com.liverec.desktop.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompoundClipsLogicTest {

    private fun seg(id: String, durMs: Long = 5_000L): ClipSegment.Video =
        ClipSegment.Video(
            id = id,
            source = ClipSource.session("room/seg_$id.flv"),
            range = ClipRange(0L, durMs),
        )

    @Test
    fun `pack non-contiguous segments gathers them and remaps connected clips`() {
        val s1 = seg("s1", 4_000L)
        val s2 = seg("s2", 4_000L)
        val s3 = seg("s3", 4_000L)
        val audioAnchoredToS3 = ClipAudioSegment(
            id = "a1",
            source = ClipSource.file("media/bgm.wav"),
            range = ClipRange(0L, 2_000L),
            startAtMillis = 8_500L, // s3 starts at 8000, offset 500
            anchorSegmentId = "s3",
            anchorOffsetMillis = 500L,
        )
        val project = ClipProject(
            name = "test",
            segments = listOf(s1, s2, s3),
            audioSegments = listOf(audioAnchoredToS3),
        )

        val result = CompoundClipsLogic.pack(project, emptyList(), setOf("s1", "s3"), name = "精彩合集")
        assertNotNull(result.created)
        assertEquals(listOf("s1", "s3", "s2"), result.segments.map { it.id })
        assertEquals(listOf("s1", "s3"), result.created!!.segmentIds)
        assertEquals("精彩合集", result.created!!.name)
        // s3 聚拢后起始时间变为 4000ms，关联音频同步迁移到 4500ms
        assertEquals(4_500L, result.project.audioSegments.first().startAtMillis)
        assertEquals(0..1, CompoundClipsLogic.memberIndexRange(result.created!!, result.segments))
    }

    @Test
    fun `split collapsed vs expanded compound clip behaves as expected`() {
        val cCollapsed = ClipCompoundClip(id = "c1", name = "合集", segmentIds = listOf("s1", "s2", "s3"), collapsed = true)
        val splitCollapsed = CompoundClipsLogic.splitCompoundAtSegmentSplit(
            compounds = listOf(cCollapsed),
            oldSegmentId = "s2",
            leftSegmentId = "s2_L",
            rightSegmentId = "s2_R",
            splitCollapsedCompound = true,
        )
        assertEquals(2, splitCollapsed.size)
        assertEquals(listOf("s1", "s2_L"), splitCollapsed[0].segmentIds)
        assertEquals(listOf("s2_R", "s3"), splitCollapsed[1].segmentIds)

        val cExpanded = cCollapsed.copy(collapsed = false)
        val splitExpanded = CompoundClipsLogic.splitCompoundAtSegmentSplit(
            compounds = listOf(cExpanded),
            oldSegmentId = "s2",
            leftSegmentId = "s2_L",
            rightSegmentId = "s2_R",
            splitCollapsedCompound = true,
        )
        assertEquals(1, splitExpanded.size)
        assertEquals(listOf("s1", "s2_L", "s2_R", "s3"), splitExpanded[0].segmentIds)
    }

    @Test
    fun `reconcile handles split delete unpack and JSON round-trip`() {
        val s1 = seg("s1", 6_000L)
        val s2 = seg("s2", 4_000L)
        val comp = ClipCompoundClip(id = "c1", name = "组合 A", segmentIds = listOf("s1", "s2"), collapsed = true, colorHex = "#aabbcc")

        // 模拟 s1 拆成 s1_L + s1_R
        val s1L = s1.copy(id = "s1_L", range = ClipRange(0L, 3_000L))
        val s1R = s1.copy(id = "s1_R", range = ClipRange(3_000L, 6_000L))
        val afterSplit = CompoundClipsLogic.reconcileAfterSegmentsChanged(
            oldSegments = listOf(s1, s2),
            newSegments = listOf(s1L, s1R, s2),
            compounds = listOf(comp),
        )
        assertEquals(1, afterSplit.size)
        assertEquals(listOf("s1_L", "s1_R", "s2"), afterSplit[0].segmentIds)

        // 删除全部成员后自动清空复合
        val afterDeleteAll = CompoundClipsLogic.reconcileAfterSegmentsChanged(
            oldSegments = listOf(s1L, s1R, s2),
            newSegments = emptyList(),
            compounds = afterSplit,
        )
        assertTrue(afterDeleteAll.isEmpty())

        // 解包
        assertTrue(CompoundClipsLogic.unpack(afterSplit, "c1").isEmpty())
        assertNull(CompoundClipsLogic.findBySegmentId(emptyList(), "s1_L"))

        // JSON 往返
        val encoded = encodeCompoundClips(afterSplit)
        val decoded = decodeCompoundClips(encoded)
        assertEquals(1, decoded.size)
        assertEquals("组合 A", decoded[0].name)
        assertEquals("#AABBCC", decoded[0].colorHex)
        assertEquals(listOf("s1_L", "s1_R", "s2"), decoded[0].segmentIds)
    }
}
