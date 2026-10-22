package com.liverec.desktop.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 剪映风格剪辑的纯逻辑层。
 *
 * 分割点和播放头映射出错时，用户看到的是「切了一刀却多出一段空的」或者
 * 「预览里画面跟时间线对不上」—— 都不会报错。
 */
class EditingLogicTest {

    private fun video(inMs: Long, outMs: Long) =
        ClipSegment.Video(id = "v-$inMs-$outMs", source = ClipSource.session("s"), range = ClipRange(inMs, outMs))

    @Test
    fun `splitSegment 在两端返回 null`() {
        val segment = video(0, 10_000)
        assertNull(splitSegment(segment, 0))
        assertNull(splitSegment(segment, -1))
        assertNull(splitSegment(segment, 10_000))
        assertNull(splitSegment(segment, 10_001))
    }

    @Test
    fun `splitSegment 中间切开且两半首尾相接`() {
        val segment = video(2_000, 12_000)
        val (first, second) = splitSegment(segment, 3_000)!!
        assertEquals(2_000L, (first as ClipSegment.Video).inMillis)
        assertEquals(5_000L, first.outMillis)
        assertEquals(5_000L, (second as ClipSegment.Video).inMillis)
        assertEquals(12_000L, second.outMillis)
        assertEquals(first.durationMillis + second.durationMillis, segment.durationMillis)
        // 分割后的两半必须拿到不同的 id，否则时间线重组时 key 冲突
        assertTrue(first.id != second.id)
    }

    @Test
    fun `splitSegment 也能切图片`() {
        val still = ClipSegment.Still(id = "s", source = ClipSource.file("media/p.png"), durationMillis = 6_000)
        val (first, second) = splitSegment(still, 2_000)!!
        assertEquals(2_000L, first.durationMillis)
        assertEquals(4_000L, second.durationMillis)
    }

    @Test
    fun `resolvePlayheadSegment 接缝归后一段`() {
        val segments = listOf(video(0, 1_000), video(0, 2_000))
        assertEquals(Pair(0, 500L), resolvePlayheadSegment(segments, 500))
        // 1000 是两段的接缝：归后一段的首帧
        assertEquals(Pair(1, 0L), resolvePlayheadSegment(segments, 1_000))
        assertEquals(Pair(1, 1_500L), resolvePlayheadSegment(segments, 2_500))
    }

    @Test
    fun `resolvePlayheadSegment 末尾归最后一段尾帧`() {
        val segments = listOf(video(0, 1_000), video(0, 2_000))
        assertEquals(Pair(1, 2_000L), resolvePlayheadSegment(segments, 3_000))
    }

    @Test
    fun `resolvePlayheadSegment 越界返回 null`() {
        val segments = listOf(video(0, 1_000))
        assertNull(resolvePlayheadSegment(emptyList(), 0))
        assertNull(resolvePlayheadSegment(segments, -1))
        assertNull(resolvePlayheadSegment(segments, 1_001))
    }

    @Test
    fun `reorderSegments 与 deleteSegment 越界原样返回`() {
        val segments = listOf(video(0, 1_000), video(0, 2_000), video(0, 3_000))
        assertEquals(segments, reorderSegments(segments, -1, 0))
        assertEquals(segments, reorderSegments(segments, 0, 3))
        assertEquals(segments, deleteSegment(segments, 5))
        assertEquals(segments, deleteSegment(segments, -1))
    }

    @Test
    fun `reorderSegments 后各段相对顺序保持`() {
        val a = video(0, 1_000)
        val b = video(0, 2_000)
        val c = video(0, 3_000)
        val out = reorderSegments(listOf(a, b, c), 2, 0)
        assertEquals(listOf(c, a, b), out)
    }

    @Test
    fun `deleteSegment 之后总时长减少`() {
        val segments = listOf(video(0, 1_000), video(0, 2_000))
        assertEquals(3_000L, totalDurationMs(segments))
        assertEquals(2_000L, totalDurationMs(deleteSegment(segments, 0)))
    }

    @Test
    fun `UndoStack 超容量丢最早的`() {
        val stack = UndoStack<Int>(capacity = 3)
        assertFalse(stack.canUndo)
        (1..5).forEach { stack.push(it) }
        assertEquals(5, stack.pop())
        assertEquals(4, stack.pop())
        assertEquals(3, stack.pop())
        assertNull(stack.pop())
        assertFalse(stack.canUndo)
    }

    @Test
    fun `UndoStack reset 清空`() {
        val stack = UndoStack<String>()
        stack.push("a")
        assertNotNull(stack.pop())
        stack.push("b")
        stack.reset()
        assertFalse(stack.canUndo)
    }
}
