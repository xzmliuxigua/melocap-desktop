package com.liverec.desktop.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 首次启动向导的判据。
 *
 * 这里测的是**两种「用户看到的东西和实际状态不一致」**，各自代价不对称：
 *
 * - **该弹没弹** → 用户没看过免责声明就开始录别人的直播了，事后没有依据；
 * - **不该弹弹了** → 每次开 App 都糊一脸，用户最终会无脑点掉，等于没弹。
 *
 * 第二条更烦人，但第一条更严重。所以「拿不准的时候」一律倒向**弹**。
 */
class OnboardingTest {

    @Test
    fun `没有记录时要弹`() {
        assertTrue(shouldShowOnboarding(0L))
    }

    @Test
    fun `看过之后不再弹`() {
        assertFalse(shouldShowOnboarding(1_700_000_000_000L))
    }

    @Test
    fun `负数时间戳当成没看过`() {
        // 时间戳是从文件里读回来的，而文件可以被手改、被别的版本写坏。
        // 任何非正数只能理解成「没有记录」——反过来当成「看过」的话，
        // 一个坏掉的文件就能让用户永远看不到免责声明，而且是静默的
        assertTrue(shouldShowOnboarding(-1L))
    }

    @Test
    fun `弹出边界在零这个值上`() {
        assertTrue("0 是最后一个会弹的值", shouldShowOnboarding(0L))
        assertFalse("1 是第一个不会弹的值", shouldShowOnboarding(1L))
    }
}
