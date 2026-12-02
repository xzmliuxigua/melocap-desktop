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
    fun `splitSegment 拒绝切出短于一秒的图片`() {
        // 1 秒下限是 sanitizeClipSegment 的护栏。切出 400ms 的话，内存里是 400/600，
        // 下次读盘会被各自抬到 1000，总长凭空空出一截。宁可当场拒绝
        val oneSecond = ClipSegment.Still(id = "s", source = ClipSource.file("media/p.png"), durationMillis = 1_000)
        assertNull(splitSegment(oneSecond, 400))
        assertNull(splitSegment(oneSecond, 600))

        val fiveSeconds = ClipSegment.Still(id = "s2", source = ClipSource.file("media/p.png"), durationMillis = 5_000)
        assertNull(splitSegment(fiveSeconds, 500))
        assertNull(splitSegment(fiveSeconds, 4_500))
        assertNotNull(splitSegment(fiveSeconds, 1_000))
        assertNotNull(splitSegment(fiveSeconds, 4_000))
    }

    @Test
    fun `点在第 2 段中间换算回同一位置`() {
        val segments = listOf(video(0, 1_000), video(0, 2_000), video(0, 3_000))
        // 时间线点击的换算：段起点 + 段内偏移
        val clicked = clipOffsetOf(segments, 1) + 800L
        assertEquals(Pair(1, 800L), resolvePlayheadSegment(segments, clicked))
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
    fun `UndoStack undo redo 往返`() {
        val stack = UndoStack<String>(capacity = 3)
        stack.push("a")
        stack.push("b")
        assertEquals("b", stack.undo("c"))
        assertEquals("c", stack.redo("b"))
        assertEquals("b", stack.undo("c"))
        assertEquals("a", stack.undo("b"))
        assertNull(stack.undo("a"))
    }

    @Test
    fun `UndoStack 超容量丢最早的`() {
        val stack = UndoStack<Int>(capacity = 3)
        assertFalse(stack.canUndo)
        (1..5).forEach { stack.push(it) }
        assertEquals(5, stack.undo(6))
        assertEquals(4, stack.undo(5))
        assertEquals(3, stack.undo(4))
        assertNull(stack.undo(3))
        assertFalse(stack.canUndo)
    }

    @Test
    fun `UndoStack push 清空 redo`() {
        val stack = UndoStack<Int>(capacity = 3)
        stack.push(1)
        assertEquals(1, stack.undo(2))
        assertTrue(stack.canRedo)
        stack.push(1)
        assertFalse(stack.canRedo)
        assertNull(stack.redo(2))
    }

    @Test
    fun `UndoStack reset 清空两个栈`() {
        val stack = UndoStack<String>()
        stack.push("a")
        assertNotNull(stack.undo("b"))
        stack.reset()
        assertFalse(stack.canUndo)
        assertFalse(stack.canRedo)
    }

    @Test
    fun `splitSegment 按倍速换算切点并保留音量静音与倍速`() {
        val fast = ClipSegment.Video(
            id = "v-fast",
            source = ClipSource.session("s"),
            range = ClipRange(2_000L, 12_000L),
            volume = 1.6f,
            muted = true,
            speed = 2.0f,
        )
        // 源时长 10s，2x 输出时长 5s；在输出 2s 处切开 -> 源时间 +4s = 6000ms
        val (first, second) = splitSegment(fast, 2_000L)!!
        val v1 = first as ClipSegment.Video
        val v2 = second as ClipSegment.Video
        assertEquals(2_000L, v1.inMillis)
        assertEquals(6_000L, v1.outMillis)
        assertEquals(6_000L, v2.inMillis)
        assertEquals(12_000L, v2.outMillis)
        assertEquals(2_000L, v1.durationMillis)
        assertEquals(3_000L, v2.durationMillis)
        assertEquals(1.6f, v1.volume, 0.001f)
        assertEquals(1.6f, v2.volume, 0.001f)
        assertTrue(v1.muted && v2.muted)
        assertEquals(2.0f, v1.speed, 0.001f)
        assertEquals(2.0f, v2.speed, 0.001f)
    }
}
