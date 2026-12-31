package com.liverec.desktop.core

import com.sun.jna.platform.win32.Kernel32

/**
 * 基于 JNA `Kernel32.SetThreadExecutionState` 的 Windows 防睡眠实现（仅 `:app` 挂载）。
 */
object Win32SleepGuardBackend : SleepGuardBackend {
    private const val ES_CONTINUOUS = 0x80000000.toInt()
    private const val ES_SYSTEM_REQUIRED = 0x00000001

    override fun apply(enabled: Boolean) {
        val flags = if (enabled) ES_CONTINUOUS or ES_SYSTEM_REQUIRED else ES_CONTINUOUS
        Kernel32.INSTANCE.SetThreadExecutionState(flags)
    }
}
