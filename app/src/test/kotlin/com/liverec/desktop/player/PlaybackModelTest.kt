package com.liverec.desktop.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 播放器纯逻辑测试：A-B 状态机、书签、时钟格式化、atempo 链。
 *
 * 这些不碰文件、不碰进程，任何机器上都能跑，所以是回归的第一道防线。
 */
class PlaybackModelTest {

    // ------------------------------------------------------------ A-B 循环

    @Test
    fun `A-B 三段式：先标 A，再标 B，最后清除`() {
        var state = PlaybackAbRepeat()

        val first = stepAbRepeat(currentPositionMs = 10_000L, totalDurationMs = 100_000L, currentState = state)
        assertTrue(first is AbRepeatStepResult.StateChanged)
        state = (first as AbRepeatStepResult.StateChanged).newState
        assertEquals(10_000L, state.startMs)
        assertNull(state.endMs)
        assertTrue(state.isSettingEnd)

        val second = stepAbRepeat(currentPositionMs = 30_000L, totalDurationMs = 100_000L, currentState = state)
        state = (second as AbRepeatStepResult.StateChanged).newState
        assertEquals(10_000L, state.startMs)
        assertEquals(30_000L, state.endMs)
        assertTrue(state.isActive)

        val third = stepAbRepeat(currentPositionMs = 30_000L, totalDurationMs = 100_000L, currentState = state)
        state = (third as AbRepeatStepResult.StateChanged).newState
        assertTrue(state.isCleared)
    }

    @Test
    fun `终点在起点之前会被拒绝，且状态不变`() {
        val state = PlaybackAbRepeat(startMs = 20_000L, endMs = null)
        val result = stepAbRepeat(currentPositionMs = 5_000L, totalDurationMs = 100_000L, currentState = state)
        assertTrue(result is AbRepeatStepResult.Rejected)
        assertTrue((result as AbRepeatStepResult.Rejected).reason.contains("之后"))
    }

    @Test
    fun `区间短于 500 毫秒会被拒绝`() {
        val state = PlaybackAbRepeat(startMs = 20_000L, endMs = null)
        val result = stepAbRepeat(currentPositionMs = 20_300L, totalDurationMs = 100_000L, currentState = state)
        assertTrue(result is AbRepeatStepResult.Rejected)
        assertTrue((result as AbRepeatStepResult.Rejected).reason.contains("0.5"))
    }

    @Test
    fun `越过 B 点回跳 A，未越过不回跳`() {
        val state = PlaybackAbRepeat(startMs = 10_000L, endMs = 20_000L)
        assertEquals(10_000L, checkAbRepeatLoopTarget(20_000L, state))
        assertEquals(10_000L, checkAbRepeatLoopTarget(25_000L, state))
        assertNull(checkAbRepeatLoopTarget(19_999L, state))
        assertNull(checkAbRepeatLoopTarget(15_000L, PlaybackAbRepeat()))
    }

    // ------------------------------------------------------------ 书签

    @Test
    fun `书签按位置升序，1 秒内重复打点被忽略`() {
        var list = emptyList<PlaybackBookmark>()
        list = addBookmark(list, 30_000L)
        list = addBookmark(list, 10_000L)
        assertEquals(2, list.size)
        assertEquals(10_000L, list[0].positionMs)
        assertEquals(30_000L, list[1].positionMs)

        val afterDup = addBookmark(list, 10_400L)
        assertEquals(2, afterDup.size)
    }

    @Test
    fun `书签前后跳转`() {
        val list = listOf(
            PlaybackBookmark(positionMs = 10_000L),
            PlaybackBookmark(positionMs = 50_000L),
            PlaybackBookmark(positionMs = 90_000L),
        )
        assertEquals(50_000L, jumpBookmark(list, 20_000L, forward = true))
        assertEquals(10_000L, jumpBookmark(list, 20_000L, forward = false))
        assertNull(jumpBookmark(list, 95_000L, forward = true))
        assertNull(jumpBookmark(list, 5_000L, forward = false))
    }

    @Test
    fun `删除书签只删指定 id`() {
        val a = PlaybackBookmark(positionMs = 1_000L)
        val b = PlaybackBookmark(positionMs = 2_000L)
        val rest = removeBookmark(listOf(a, b), a.id)
        assertEquals(1, rest.size)
        assertEquals(b.id, rest[0].id)
    }

    @Test
    fun `章节文本导出格式`() {
        val list = listOf(
            PlaybackBookmark(positionMs = 65_000L, label = "开团"),
            PlaybackBookmark(positionMs = 5_000L, label = "开场"),
        )
        val text = formatBookmarkChapters(list)
        assertEquals("00:05 开场\n01:05 开团", text)
    }

    // ------------------------------------------------------------ 格式化

    @Test
    fun `时钟格式：不足一小时 mm ss，超过一小时 h mm ss`() {
        assertEquals("00:00", formatPlayerClock(0L))
        assertEquals("00:09", formatPlayerClock(9_800L))
        assertEquals("01:05", formatPlayerClock(65_000L))
        assertEquals("1:00:00", formatPlayerClock(3_600_000L))
        assertEquals("2:03:04", formatPlayerClock(7_384_000L))
        assertEquals("00:00", formatPlayerClock(-5_000L))
    }

    @Test
    fun `倍速标签`() {
        assertEquals("1.0×", formatSpeedLabel(1f))
        assertEquals("0.5×", formatSpeedLabel(0.5f))
        assertEquals("1.25×", formatSpeedLabel(1.25f))
        assertEquals("2.0×", formatSpeedLabel(2f))
    }

    // ------------------------------------------------------------ 状态

    @Test
    fun `播放相位与可控制判定`() {
        assertTrue(PlayerState(phase = PlaybackPhase.PLAYING).isPlaying)
        assertFalse(PlayerState(phase = PlaybackPhase.PAUSED).isPlaying)
        assertTrue(PlayerState(phase = PlaybackPhase.ENDED).canControl)
        assertFalse(PlayerState(phase = PlaybackPhase.PREPARING).canControl)
    }

    @Test
    fun `媒体宽高比`() {
        val info = MediaInfo(1920, 1080, 30.0, 0L, true, true, "h264", "aac")
        assertEquals(16f / 9f, info.aspectRatio, 0.001f)
        assertNotNull(MediaInfo.EMPTY)
        assertEquals(16f / 9f, MediaInfo.EMPTY.aspectRatio, 0.001f)
    }
}
