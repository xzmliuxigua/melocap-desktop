package com.liverec.desktop.ui

import androidx.compose.ui.graphics.Color
import com.sun.jna.Function
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Platform
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.ptr.IntByReference
import java.awt.Window

/**
 * 同步 Windows 10/11 原生标题栏外观（深浅色模式、Win11 圆角与标题栏配色）。
 *
 * 仅作用于本应用自身窗口句柄，不触碰系统全局主题或其它窗口；非 Windows 或旧版系统静默跳过。
 */
internal object WindowsWindowTheme {
    private const val DWMWA_USE_IMMERSIVE_DARK_MODE_BEFORE_20H1 = 19
    private const val DWMWA_USE_IMMERSIVE_DARK_MODE = 20
    private const val DWMWA_WINDOW_CORNER_PREFERENCE = 33
    private const val DWMWCP_DONOTROUND = 1
    private const val DWMWCP_ROUND = 2
    private const val DWMWA_CAPTION_COLOR = 35

    fun apply(
        window: Window,
        isDark: Boolean,
        captionColor: Color,
        roundedCorners: Boolean = true,
    ) {
        if (!Platform.isWindows() || !window.isDisplayable) return
        runCatching {
            val pointer = Native.getComponentPointer(window) ?: return
            val hwnd = WinDef.HWND(pointer)
            val dwmSet = NativeLibrary.getInstance("dwmapi")
                .getFunction("DwmSetWindowAttribute", Function.ALT_CONVENTION)

            val darkFlag = IntByReference(if (isDark) 1 else 0)
            val hr = dwmSet.invokeInt(arrayOf(hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE, darkFlag, 4))
            if (hr != 0) {
                dwmSet.invokeInt(arrayOf(hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE_BEFORE_20H1, darkFlag, 4))
            }

            // Windows 11 原生微圆角与外投影（全屏时关闭圆角避免四角露缝；Windows 10 返回非 0 直接忽略）
            val cornerPref = IntByReference(if (roundedCorners) DWMWCP_ROUND else DWMWCP_DONOTROUND)
            dwmSet.invokeInt(arrayOf(hwnd, DWMWA_WINDOW_CORNER_PREFERENCE, cornerPref, 4))

            // Windows 11 支持精确标题栏底色；Windows 10 不支持时返回非 0，直接忽略即可
            val colorRef = IntByReference(toColorRef(captionColor))
            dwmSet.invokeInt(arrayOf(hwnd, DWMWA_CAPTION_COLOR, colorRef, 4))
        }
    }

    /** 切换 Windows 11 原生窗口圆角偏好（无边框全屏时关闭，退出全屏后恢复）。 */
    fun setRoundedCorners(window: Window, rounded: Boolean) {
        if (!Platform.isWindows() || !window.isDisplayable) return
        runCatching {
            val pointer = Native.getComponentPointer(window) ?: return
            val hwnd = WinDef.HWND(pointer)
            val dwmSet = NativeLibrary.getInstance("dwmapi")
                .getFunction("DwmSetWindowAttribute", Function.ALT_CONVENTION)
            val cornerPref = IntByReference(if (rounded) DWMWCP_ROUND else DWMWCP_DONOTROUND)
            dwmSet.invokeInt(arrayOf(hwnd, DWMWA_WINDOW_CORNER_PREFERENCE, cornerPref, 4))
        }
    }

    internal fun toColorRef(color: Color): Int {
        val r = (color.red * 255f + 0.5f).toInt().coerceIn(0, 255)
        val g = (color.green * 255f + 0.5f).toInt().coerceIn(0, 255)
        val b = (color.blue * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (b shl 16) or (g shl 8) or r
    }
}
