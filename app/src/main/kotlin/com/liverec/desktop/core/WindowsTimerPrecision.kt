package com.liverec.desktop.core

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Platform
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Windows 高精度多媒体计时器租约管理器（`winmm.dll` `timeBeginPeriod(1)`）：
 *
 * - Windows 10 2004+ / Windows 11 的系统时钟精度为进程独立，未主动请求 1ms 精度时，
 *   `Thread.sleep` / `Object.wait` / `LockSupport.parkNanos` 会被强制量化到 **15.625ms** 边界，
 *   直接导致 30fps/60fps 视频播放出现 `31ms ↔ 47ms` 或 `15.6ms ↔ 31.2ms` 肉眼抽搐；
 * - 本管理器采用引用计数租约（[Lease]）：仅在监控室活跃或内置播放器实际播放时激活 1ms 精度，
 *   全部释放后自动调 `timeEndPeriod(1)` 归还系统，最小化托盘待机零额外功耗；
 * - 重复调用 `Lease.close()` 完全幂等，并在 JVM 退出钩子与 [shutdown] 中兜底归还。
 */
object WindowsTimerPrecision {
    private const val TAG = "TimerPrecision"
    private const val PERIOD_MS = 1
    private const val TIMERR_NOERROR = 0

    internal interface Backend {
        fun beginPeriod(periodMs: Int): Boolean
        fun endPeriod(periodMs: Int): Boolean
    }

    private interface WinMmLibrary : Library {
        fun timeBeginPeriod(uPeriod: Int): Int
        fun timeEndPeriod(uPeriod: Int): Int
    }

    private object Win32Backend : Backend {
        private val winmm: WinMmLibrary? by lazy {
            if (!Platform.isWindows()) null
            else runCatching { Native.load("winmm", WinMmLibrary::class.java) }.getOrNull()
        }

        override fun beginPeriod(periodMs: Int): Boolean {
            val lib = winmm ?: return false
            return runCatching { lib.timeBeginPeriod(periodMs) == TIMERR_NOERROR }.getOrDefault(false)
        }

        override fun endPeriod(periodMs: Int): Boolean {
            val lib = winmm ?: return false
            return runCatching { lib.timeEndPeriod(periodMs) == TIMERR_NOERROR }.getOrDefault(false)
        }
    }

    interface Lease : AutoCloseable {
        override fun close()
    }

    private val lock = Any()
    private var backend: Backend = Win32Backend
    private var activeCount = 0
    private var periodApplied = false
    private var shutdownHookInstalled = false

    val isActive: Boolean
        get() = synchronized(lock) { periodApplied }

    internal val activeLeaseCount: Int
        get() = synchronized(lock) { activeCount }

    /**
     * 申请 1ms 计时器精度租约。调用方负责在停止播放/退出时调用 [Lease.close]。
     */
    fun acquire(reason: String = "playback"): Lease {
        synchronized(lock) {
            installShutdownHookLocked()
            activeCount++
            if (activeCount == 1 && !periodApplied) {
                periodApplied = runCatching { backend.beginPeriod(PERIOD_MS) }.getOrDefault(false)
                if (periodApplied) {
                    AppLog.i(TAG, "已开启 Windows ${PERIOD_MS}ms 高精度多媒体计时器（触发源：$reason）")
                }
            }
        }
        val released = AtomicBoolean(false)
        return object : Lease {
            override fun close() {
                if (!released.compareAndSet(false, true)) return
                releaseOne()
            }
        }
    }

    private fun releaseOne() {
        synchronized(lock) {
            if (activeCount > 0) activeCount--
            if (activeCount == 0 && periodApplied) {
                runCatching { backend.endPeriod(PERIOD_MS) }
                periodApplied = false
                AppLog.i(TAG, "已归还 Windows ${PERIOD_MS}ms 多媒体计时器精度")
            }
        }
    }

    /** 进程安全退出前兜底归还（即使存在遗漏未关闭的租约）。 */
    fun shutdown() {
        synchronized(lock) {
            activeCount = 0
            if (periodApplied) {
                runCatching { backend.endPeriod(PERIOD_MS) }
                periodApplied = false
            }
        }
    }

    private fun installShutdownHookLocked() {
        if (shutdownHookInstalled) return
        shutdownHookInstalled = true
        runCatching {
            Runtime.getRuntime().addShutdownHook(
                Thread({ shutdown() }, "melocap-timer-precision-shutdown"),
            )
        }
    }

    internal fun installBackendForTest(customBackend: Backend?) {
        synchronized(lock) {
            if (periodApplied) {
                runCatching { backend.endPeriod(PERIOD_MS) }
                periodApplied = false
            }
            activeCount = 0
            backend = customBackend ?: Win32Backend
        }
    }
}
