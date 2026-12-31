package com.liverec.desktop.editing

import com.liverec.desktop.translate.SubtitleCue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleEditsTest {

    @Test
    fun `syncSubtitleItems 复用相同内容字幕的稳定 ID`() {
        val initial = syncSubtitleItems(
            listOf(
                SubtitleCue(0L, 2_000L, "你好"),
                SubtitleCue(3_000L, 5_000L, "世界"),
            ),
        )
        val reSynced = syncSubtitleItems(
            listOf(
                SubtitleCue(0L, 2_000L, "你好"),
                SubtitleCue(3_000L, 5_000L, "世界"),
                SubtitleCue(6_000L, 8_000L, "新增"),
            ),
            existing = initial,
        )
        assertEquals(initial[0].id, reSynced[0].id)
        assertEquals(initial[1].id, reSynced[1].id)
        assertTrue(reSynced[2].id != initial[0].id && reSynced[2].id != initial[1].id)
    }

    @Test
    fun `修改文字与保留译文不改变 ID 与时间戳`() {
        val items = syncSubtitleItems(listOf(SubtitleCue(1_000L, 3_000L, "旧原文", "old")))
        val updated = updateCueText(items, items[0].id, "新原文", "new")
        assertEquals(items[0].id, updated[0].id)
        assertEquals(1_000L, updated[0].startMillis)
        assertEquals(3_000L, updated[0].endMillis)
        assertEquals("新原文", updated[0].source)
        assertEquals("new", updated[0].translation)
    }

    @Test
    fun `移动与裁剪边缘正确夹紧在时间线范围内且满足最小时长`() {
        val items = syncSubtitleItems(listOf(SubtitleCue(1_000L, 3_000L, "测试")))
        val id = items[0].id

        val movedLeft = moveCue(items, id, -5_000L, totalDurationMs = 10_000L)
        assertEquals(0L, movedLeft[0].startMillis)
        assertEquals(2_000L, movedLeft[0].endMillis)

        val movedRight = moveCue(items, id, 20_000L, totalDurationMs = 10_000L)
        assertEquals(8_000L, movedRight[0].startMillis)
        assertEquals(10_000L, movedRight[0].endMillis)

        val trimmedLeft = trimCue(items, id, TrimEdge.LEFT, 5_000L, totalDurationMs = 10_000L, minDurationMs = 200L)
        assertEquals(2_800L, trimmedLeft[0].startMillis)
        assertEquals(3_000L, trimmedLeft[0].endMillis)

        val trimmedRight = trimCue(items, id, TrimEdge.RIGHT, 20_000L, totalDurationMs = 6_000L, minDurationMs = 200L)
        assertEquals(1_000L, trimmedRight[0].startMillis)
        assertEquals(6_000L, trimmedRight[0].endMillis)
    }

    @Test
    fun `新增 删除 拆分 合并与整体偏移行为准确`() {
        val (added, created) = addCueAt(emptyList(), startMillis = 9_500L, durationMillis = 2_000L, source = "片尾", totalDurationMs = 10_000L)
        assertEquals(9_500L, created.startMillis)
        assertEquals(10_000L, created.endMillis)

        val longItems = syncSubtitleItems(listOf(SubtitleCue(0L, 4_000L, "你好 世界", "hello world")))
        assertFalse(canSplitCueAt(longItems[0], 50L))
        assertTrue(canSplitCueAt(longItems[0], 2_000L))
        val (splitList, rightId) = splitCueAt(longItems, longItems[0].id, 2_000L)
        assertNotNull(rightId)
        assertEquals(2, splitList.size)
        assertEquals(2_000L, splitList[0].endMillis)
        assertEquals(2_000L, splitList[1].startMillis)
        assertEquals("你好", splitList[0].source)
        assertEquals("世界", splitList[1].source)

        val (merged, keptId) = mergeWithNextCue(splitList, splitList[0].id)
        assertEquals(splitList[0].id, keptId)
        assertEquals(1, merged.size)
        assertEquals(0L, merged[0].startMillis)
        assertEquals(4_000L, merged[0].endMillis)
        assertTrue(merged[0].source.contains("你好") && merged[0].source.contains("世界"))

        val shifted = shiftAllCues(merged, 1_500L, totalDurationMs = 5_000L)
        assertEquals(1_000L, shifted[0].startMillis)
        assertEquals(5_000L, shifted[0].endMillis)

        // 组级夹紧：边界处不得挤压相邻字幕造成重叠
        val pair = syncSubtitleItems(
            listOf(SubtitleCue(200L, 1_200L, "A"), SubtitleCue(1_200L, 2_200L, "B")),
        )
        val shiftedPair = shiftAllCues(pair, -500L, totalDurationMs = 5_000L)
        assertEquals(0L, shiftedPair[0].startMillis)
        assertEquals(1_000L, shiftedPair[0].endMillis)
        assertEquals(1_000L, shiftedPair[1].startMillis)
        assertEquals(2_000L, shiftedPair[1].endMillis)

        val (_, invalidSplit) = splitCueAt(added, created.id, 9_510L)
        assertNull(invalidSplit)

        assertTrue(deleteCue(added, created.id).isEmpty())
    }

    @Test
    fun `重叠字幕自动分配多子轨且不超过上限`() {
        val items = syncSubtitleItems(
            listOf(
                SubtitleCue(0L, 5_000L, "A"),
                SubtitleCue(1_000L, 4_000L, "B"),
                SubtitleCue(2_000L, 3_000L, "C"),
                SubtitleCue(2_500L, 3_500L, "D"),
                SubtitleCue(6_000L, 8_000L, "E"),
            ),
        )
        val lanes = assignSubtitleLanes(items, maxLanes = 3)
        assertEquals(5, lanes.size)
        assertEquals(0, lanes[0].lane)
        assertEquals(1, lanes[1].lane)
        assertEquals(2, lanes[2].lane)
        assertTrue(lanes[3].lane in 0..2)
        assertEquals(0, lanes[4].lane)
    }

    @Test
    fun `SRT 导入导出与精确时间码解析互转无损`() {
        assertEquals(83_450L, parseSubtitleTimecode("00:01:23.450"))
        assertEquals(83_450L, parseSubtitleTimecode("01:23,45"))
        assertEquals(83_400L, parseSubtitleTimecode("０１：２３．４"))
        assertEquals("00:01:23.450", formatSubtitleTimecode(83_450L))
        assertNull(parseSubtitleTimecode("abc"))

        val items = syncSubtitleItems(
            listOf(
                SubtitleCue(1_000L, 2_500L, "第一句"),
                SubtitleCue(3_000L, 4_800L, "第二句"),
            ),
        )
        val srt = exportEditorItemsToSrt(items)
        val reimported = importSrtToEditorItems(srt)
        assertEquals(2, reimported.size)
        assertEquals("第一句", reimported[0].source)
        assertEquals(3_000L, reimported[1].startMillis)
        assertEquals(4_800L, reimported[1].endMillis)
    }
}
