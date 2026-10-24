package com.liverec.desktop.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineEditsTest {
    private val source = ClipSource.session("bilibili_1/20260101_000000")

    private fun video(start: Long, end: Long) = ClipSegment.Video(source, start, end)
    private fun still(duration: Long) = ClipSegment.Still(source, duration)

    @Test
    fun `插入到空时间线成为第一段`() {
        val result = insertAtTime(emptyList(), 0L, video(0, 8000))
        assertEquals(1, result.segments.size)
        assertEquals(0, result.insertedIndex)
    }

    @Test
    fun `插入到两段之间按边界落入`() {
        val list = listOf(video(0, 8000), video(8000, 16000))
        val result = insertAtTime(list, 8000L, video(0, 1000))
        assertEquals(3, result.segments.size)
        assertEquals(1, result.insertedIndex)
    }

    @Test
    fun `插入到片段中间会先拆开再插入`() {
        val list = listOf(video(0, 8000))
        val result = insertAtTime(list, 4000L, video(0, 1000))
        assertEquals(3, result.segments.size)
        assertEquals(1, result.insertedIndex)
        assertEquals(4000L, (result.segments[0] as ClipSegment.Video).outMillis)
        assertEquals(4000L, (result.segments[2] as ClipSegment.Video).inMillis)
    }

    @Test
    fun `插入点太靠近边缘时退回到边界`() {
        // 落点距段首只有 50ms，拆开会留下短于 MIN_VIDEO_MILLIS 的残段 —— 退回到段首
        val list = listOf(video(0, 8000))
        val result = insertAtTime(list, 50L, video(0, 1000))
        assertEquals(2, result.segments.size)
        assertEquals(0, result.insertedIndex)
    }

    @Test
    fun `图片拆不开时退回到边界`() {
        val list = listOf(still(3000))
        val result = insertAtTime(list, 500L, video(0, 1000))
        assertEquals(2, result.segments.size)
        assertEquals(0, result.insertedIndex)
        assertEquals(3000L, result.segments[1].durationMillis)
    }

    @Test
    fun `插入超过总时长时追加到末尾`() {
        val list = listOf(video(0, 8000))
        val result = insertAtTime(list, 99_000L, video(0, 1000))
        assertEquals(2, result.segments.size)
        assertEquals(1, result.insertedIndex)
    }

    @Test
    fun `插入到播放头等于总时长时追加而不是分割`() {
        val list = listOf(video(0, 8000))
        val result = insertAtTime(list, 8000L, video(0, 1000))
        assertEquals(2, result.segments.size)
        assertEquals(8000L, (result.segments[0] as ClipSegment.Video).outMillis)
    }

    @Test
    fun `视频右边缘外扩`() {
        val resized = resizeSegment(video(2000, 8000), TrimEdge.RIGHT, 3000L)
        assertEquals(2000L, (resized as ClipSegment.Video).inMillis)
        assertEquals(11_000L, resized.outMillis)
    }

    @Test
    fun `视频左边缘夹在素材零点`() {
        val resized = resizeSegment(video(2000, 8000), TrimEdge.LEFT, -5000L) as ClipSegment.Video
        assertEquals(0L, resized.inMillis)
    }

    @Test
    fun `视频最短 100 毫秒`() {
        val resized = resizeSegment(video(2000, 8000), TrimEdge.LEFT, 9000L) as ClipSegment.Video
        assertEquals(7900L, resized.inMillis)
        assertEquals(100L, resized.durationMillis)
    }

    @Test
    fun `图片最短 1 秒最长 10 分钟`() {
        assertEquals(1000L, resizeSegment(still(3000), TrimEdge.RIGHT, -9000L).durationMillis)
        assertEquals(600_000L, resizeSegment(still(3000), TrimEdge.RIGHT, 9_000_000L).durationMillis)
        assertEquals(1000L, resizeSegment(still(3000), TrimEdge.LEFT, 9000L).durationMillis)
    }

    @Test
    fun `裁剪保留片段 id`() {
        val original = video(2000, 8000)
        val resized = resizeSegment(original, TrimEdge.RIGHT, 1000L)
        assertEquals(original.id, resized.id)
        assertTrue(resized.durationMillis > original.durationMillis)
    }
}
