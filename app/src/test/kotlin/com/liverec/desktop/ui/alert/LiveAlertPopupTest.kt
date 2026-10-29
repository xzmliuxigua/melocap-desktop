package com.liverec.desktop.ui.alert

import com.liverec.desktop.data.Streamer
import com.liverec.desktop.platform.PlatformId
import org.junit.Assert.*
import org.junit.Test
import java.awt.Rectangle
import java.awt.Insets

class LiveAlertPopupTest {

    private fun streamer(
        id: String = "test-streamer",
        platform: PlatformId = PlatformId.BILIBILI,
        startAtMillis: Long = 0L,
    ) = Streamer(
        id = id,
        platform = platform,
        roomInput = "12345",
        roomId = "12345",
        displayName = "测试主播",
        lastLiveStartAtMillis = startAtMillis,
    )

    @Test
    fun testBoundsCalculation() {
        val bounds = Rectangle(0, 0, 1920, 1080)
        val insets = Insets(0, 0, 48, 0)
        val toast = LiveAlertPopupManager.calculateToastBounds(bounds, insets, 360, 138, 16)
        assertEquals(1544, toast.x)
        assertEquals(878, toast.y)
        assertEquals(360, toast.width)
        assertEquals(138, toast.height)
    }

    @Test
    fun testDismissCleansUp() {
        val s = streamer()
        // Verify dismiss can be called safely even when no dialogs are active
        LiveAlertPopupManager.dismiss(s)
        LiveAlertPopupManager.dismissAll()
        LiveAlertPopupManager.forgetDismissals(listOf(s.id))
    }

    // ──────────────────────── 场次记账 ────────────────────────

    @Test
    fun `B站换场次后自动重新可弹`() {
        // 有开播时间时，场次键能自己区分两场直播
        val first = streamer(startAtMillis = 1_000L)
        LiveAlertPopupManager.markSessionDismissed(first)
        assertTrue(LiveAlertPopupManager.isSessionDismissed(first))

        val next = first.copy(lastLiveStartAtMillis = 2_000L)
        assertFalse("新场次不该沿用上一场的已关闭记账", LiveAlertPopupManager.isSessionDismissed(next))
    }

    @Test
    fun `没有开播时间的平台 场次结束后忘掉记账 下一场还会提醒`() {
        // 抖音/虎牙/斗鱼/快手 的 LiveState.Living() 不带开播时间，
        // lastLiveStartAtMillis 恒为 0 —— 场次键区分不了两场直播。
        // 若不在下播时清掉，用户点过一次 × 之后这个房间本次运行内再也不会提醒。
        val s = streamer(platform = PlatformId.DOUYU)
        LiveAlertPopupManager.markSessionDismissed(s)
        assertTrue(LiveAlertPopupManager.isSessionDismissed(s))

        LiveAlertPopupManager.forgetDismissals(listOf(s.id))
        assertFalse("下播后记账没清掉，下一场直播不会再提醒", LiveAlertPopupManager.isSessionDismissed(s))
    }

    @Test
    fun `忘掉记账只影响点名的房间`() {
        val a = streamer(id = "a")
        val b = streamer(id = "b")
        LiveAlertPopupManager.markSessionDismissed(a)
        LiveAlertPopupManager.markSessionDismissed(b)

        LiveAlertPopupManager.forgetDismissals(listOf("a"))

        assertFalse(LiveAlertPopupManager.isSessionDismissed(a))
        assertTrue("b 没在下播名单里，记账不该被连带清掉", LiveAlertPopupManager.isSessionDismissed(b))

        LiveAlertPopupManager.forgetDismissals(listOf("b"))
    }
}
