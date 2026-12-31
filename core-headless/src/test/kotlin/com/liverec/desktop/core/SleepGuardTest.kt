package com.liverec.desktop.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 防睡眠的判据。
 *
 * [SleepGuard] 本身要调 Win32，在 JVM 上测不了；但「什么时候该阻止睡眠」是纯逻辑，
 * 而且它出错的代价很具体：开着录制却让电脑睡了，录制断得无声无息。
 */
class SleepGuardTest {

    @Test
    fun `开关开着且有录制时阻止睡眠`() {
        assertTrue(shouldPreventSleep(configEnabled = true, activeRecordings = 1))
        assertTrue(shouldPreventSleep(configEnabled = true, activeRecordings = 3))
    }

    @Test
    fun `没有录制时不阻止`() {
        // 没录制时抢着不让睡是纯打扰：用户关了监控想睡觉，
        // 结果 App 在托盘里把机器顶着不让睡
        assertFalse(shouldPreventSleep(configEnabled = true, activeRecordings = 0))
    }

    @Test
    fun `用户关掉开关后即使在录制也不阻止`() {
        assertFalse(shouldPreventSleep(configEnabled = false, activeRecordings = 2))
        assertFalse(shouldPreventSleep(configEnabled = false, activeRecordings = 0))
    }

    @Test
    fun `计数不会出现负数但仍然不应该阻止`() {
        // 防御性的：万一上游传进来一个非法值，也不能变成「阻止睡眠」
        assertFalse(shouldPreventSleep(configEnabled = true, activeRecordings = -1))
    }
}
