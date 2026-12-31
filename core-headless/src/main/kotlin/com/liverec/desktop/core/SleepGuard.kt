package com.liverec.desktop.core

/**
 * 平台防睡眠后端实现接口。`:core-headless` 零 JNA 依赖，由 `:app` 与 `:daemon-headless`
 * 各自挂载 Win32 `SetThreadExecutionState` 实现。
 */
fun interface SleepGuardBackend {
    fun apply(enabled: Boolean)
}

/**
 * 录制期间阻止系统进入睡眠。
 *
 * ## 为什么需要这个
 *
 * 电脑睡眠会断网，而断网对录制来说是**静默且不可逆**的：录制器会在下一次写入时失败，
 * 但已经写下去的部分是完好的，所以**没有任何一个地方会报错**。用户只会在事后发现
 * 某一场的文件少了一截。这正是「七乘二十四小时无人值守」最容易穿帮的方式。
 *
 * ## 为什么只阻止系统睡眠，不阻止屏幕息屏
 *
 * `ES_DISPLAY_REQUIRED` 会让显示器一直亮着。对一个挂机录制器而言那是纯浪费：
 * 屏幕熄掉不影响录制，只有系统睡眠才会。所以这里只要 `ES_SYSTEM_REQUIRED`。
 *
 * ## 状态属于线程，所以必须固定在一条线程上调
 *
 * `SetThreadExecutionState` 的状态**属于调用它的那个线程**，线程一退出状态就自动清掉。
 * 如果在任意协程里调，那个线程可能下一秒就被线程池回收，保护静默失效 —— 而表面上看不出任何异常。
 * 所以这里起一条专用守护线程，**所有** Win32 调用都在它上面执行。
 *
 * ## 失败是静默的，但不是无声的
 *
 * 调用失败（非 Windows、JNA 加载不了、权限不够）不会弹窗，但会写一条日志。
 * 这件事不值得打断录制，但用户排查「为什么睡着了」时需要能看到它。
 */
object SleepGuard {

    private const val TAG = "SleepGuard"

    /** 位标志：告诉系统这是一个持久设置，而不是一次性请求。 */
    private const val ES_CONTINUOUS = 0x80000000.toInt()

    /** 阻止系统睡眠。 */
    private const val ES_SYSTEM_REQUIRED = 0x00000001

    private val lock = Object()

    /** 守护线程上的当前状态，仅在 [lock] 内读写。 */
    private var applied = false

    @Volatile
    private var guardThread: Thread? = null

    @Volatile
    private var failed = false

    @Volatile
    private var backend: SleepGuardBackend = SleepGuardBackend { /* 默认无操作，由宿主进程注册实现 */ }

    fun registerBackend(newBackend: SleepGuardBackend) {
        backend = newBackend
        failed = false
    }

    /** 当前是否持有防睡眠保护（仅供日志与诊断使用）。 */
    val isActive: Boolean
        get() = synchronized(lock) { applied }

    /**
     * 开关防睡眠。可重复调用：已经处于目标状态时什么也不做。
     *
     * 这里不做引用计数。需要计数的是调用方（见 [shouldPreventSleep]）——
     * 因为「该不该阻止」是由录制会话数与用户配置共同决定的，放在这里只会把两件事搅在一起。
     */
    fun setPreventSleep(enabled: Boolean) {
        val updated = synchronized(lock) {
            if (enabled == applied) return
            val thread = ensureGuardThread()
            // 必须由守护线程自己去调 Win32：状态绑定在调用线程上。
            // 这里把工作交给它，并等它确认完成，否则调用方返回后状态可能还没生效。
            val done = thread.submit(enabled)
            if (done) {
                applied = enabled
            }
            done
        }
        if (!updated) {
            AppLog.w(TAG, "防睡眠守护线程响应超时，未能切换为 enabled=$enabled")
            return
        }
        if (enabled) {
            AppLog.i(TAG, "已开启防睡眠：录制期间系统不会睡眠（屏幕仍可息屏）")
        } else {
            AppLog.i(TAG, "已解除防睡眠，系统可正常睡眠")
        }
    }

    /** 进程退出时调用，把状态清干净。 */
    fun release() {
        runCatching { setPreventSleep(false) }
    }

    private fun ensureGuardThread(): GuardThread {
        (guardThread as? GuardThread)?.takeIf { it.isAlive }?.let { return it }
        val created = GuardThread()
        created.start()
        guardThread = created
        return created
    }

    /**
     * 守护线程：唯一一条真正调用 `SetThreadExecutionState` 的线程。
     *
     * 它必须一直存活 —— 一退出，它上面置的防睡眠状态就被系统自动清掉。
     * 平时挂在 `wait()` 上不占 CPU，不会影响录制性能。
     */
    private class GuardThread : Thread("LiveRec-SleepGuard") {
        private val queue = ArrayDeque<Boolean>()
        private var inFlight = false
        private val lock = Object()

        init {
            isDaemon = true
        }

        fun submit(enabled: Boolean): Boolean {
            synchronized(lock) {
                if (!isAlive) return false
                queue.addLast(enabled)
                lock.notifyAll()
                // 等它真正执行完。带超时以免万一卡住把调用方也拖死。
                val deadline = System.currentTimeMillis() + 2_000
                while (queue.isNotEmpty() || inFlight) {
                    val remaining = deadline - System.currentTimeMillis()
                    if (remaining <= 0) return false
                    lock.wait(remaining)
                }
                return true
            }
        }

        override fun run() {
            while (true) {
                val next: Boolean
                synchronized(lock) {
                    while (queue.isEmpty()) {
                        try {
                            lock.wait()
                        } catch (_: InterruptedException) {
                            return
                        }
                    }
                    next = queue.removeFirst()
                    inFlight = true
                }
                try {
                    apply(next)
                } finally {
                    synchronized(lock) {
                        inFlight = false
                        lock.notifyAll()
                    }
                }
            }
        }

        private fun apply(enabled: Boolean) {
            if (failed) return
            try {
                backend.apply(enabled)
            } catch (e: Throwable) {
                failed = true
                AppLog.w(TAG, "防睡眠调用失败，后续不再尝试：${e.message}")
            }
        }
    }
}

/**
 * 当前是否应该持有防睡眠保护。
 *
 * 抽成纯函数是为了能在 JVM 上测 —— [SleepGuard] 本身要调 Win32，测不了。
 *
 * 两个条件都必须满足：用户没关这个功能，**且**确实有活跃录制。
 * 没录制时抢着不让睡是纯打扰：用户关了监控想睡觉，
 * 结果 App 在托盘里把机器顶着不让睡。
 */
fun shouldPreventSleep(configEnabled: Boolean, activeRecordings: Int): Boolean =
    configEnabled && activeRecordings > 0
