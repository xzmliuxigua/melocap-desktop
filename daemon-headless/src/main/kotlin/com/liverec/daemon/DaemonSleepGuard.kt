package com.liverec.daemon

import com.liverec.desktop.core.SleepGuardBackend
import com.sun.jna.Native
import com.sun.jna.win32.StdCallLibrary

/**
 * 轻后台专用最小 Win32 防休眠实现（仅依赖 `jna` 核心，不引入 `jna-platform`）。
 */
internal object DaemonSleepGuardBackend : SleepGuardBackend {
    private const val ES_CONTINUOUS = 0x80000000.toInt()
    private const val ES_SYSTEM_REQUIRED = 0x00000001

    private interface Kernel32Minimal : StdCallLibrary {
        fun SetThreadExecutionState(esFlags: Int): Int
    }

    private val kernel32: Kernel32Minimal? by lazy {
        if (!System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true)) {
            null
        } else {
            runCatching {
                Native.load("kernel32", Kernel32Minimal::class.java)
            }.getOrNull()
        }
    }

    override fun apply(enabled: Boolean) {
        val lib = kernel32 ?: return
        val flags = if (enabled) ES_CONTINUOUS or ES_SYSTEM_REQUIRED else ES_CONTINUOUS
        lib.SetThreadExecutionState(flags)
    }
}
