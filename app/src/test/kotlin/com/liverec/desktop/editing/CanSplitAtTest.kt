package com.liverec.desktop.editing

import org.junit.Assert.assertFalse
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
}
