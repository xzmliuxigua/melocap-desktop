package com.liverec.desktop.ui.components

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.ui.WindowsWindowTheme
import com.sun.jna.Function
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import java.awt.Component
import java.awt.Container
import java.awt.Dimension
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Windows 无边框 ComposeWindow 原生窗口操作桥接（JNA 5.6.0）：
 *
 * 1. **原生 DWM 拖拽交接 ([beginNativeDrag])**：
 *    `ComposeWindow` 内部存在顶层 Frame HWND 与 Skiko `SkiaLayer` 子画布 HWND，
 *    二者均归属 `AWT-Windows` 线程（而非 EDT）。直接从 EDT 调 `ReleaseCapture()` 无效，
 *    必须先通过 `GetGUIThreadInfo` 与子句柄遍历，跨线程 `SendMessageTimeout(WM_CANCELMODE)`
 *    在 `AWT-Windows` 线程上解除鼠标捕获，再向顶层 Frame 投递
 *    `WM_SYSCOMMAND(SC_MOVE | HTCAPTION, MAKELPARAM(cursorX, cursorY))` 交由 Windows DWM
 *    以显示器原生刷新率平滑拖动（零 Compose/Skiko 帧延迟）。
 * 2. **物理像素级边界计算与更新 ([setPhysicalWindowBounds])**：
 *    在 125% / 150% DPI 下，AWT `window.setBounds` 会分别对逻辑 `x` 与 `width` 取整，
 *    拖动左边或顶边时对侧锚定边缘会产生 1px 来回抖动；通过 Win32 物理像素坐标直接
 *    `SetWindowPos` 可保证锚定边缘 0px 抖动，并严格执行逻辑最小安全尺寸（980x640）。
 */
internal object WindowsNativeWindowOps {
    private const val TAG = "WindowsNativeWindowOps"
    internal const val EDGE_LEFT = 1
    internal const val EDGE_RIGHT = 2
    internal const val EDGE_TOP = 4
    internal const val EDGE_BOTTOM = 8

    private const val WM_CANCELMODE = 0x001F
    private const val WM_SYSCOMMAND = 0x0112
    private const val SC_MOVE_DRAG = 0xF012 // SC_MOVE (0xF010) | HTCAPTION (0x0002)
    private const val GUI_INMOVESIZE = 0x0002
    private const val SMTO_ABORTIFHUNG = 0x0002
    private const val SM_SWAPBUTTON = 23
    private const val VK_LBUTTON = 0x01
    private const val VK_RBUTTON = 0x02
    private const val SWP_NOSIZE = 0x0001
    private const val SWP_NOZORDER = 0x0004
    private const val SWP_NOACTIVATE = 0x0010
    private const val CANCEL_TIMEOUT_MS = 100
    private const val MAX_TRAVERSED_HWNDS = 64

    private val getDpiForWindowFn: Function? by lazy {
        if (!Platform.isWindows()) null
        else runCatching {
            NativeLibrary.getInstance("user32").getFunction("GetDpiForWindow", Function.ALT_CONVENTION)
        }.getOrNull()
    }

    private val getDpiForMonitorFn: Function? by lazy {
        if (!Platform.isWindows()) null
        else runCatching {
            NativeLibrary.getInstance("shcore").getFunction("GetDpiForMonitor", Function.ALT_CONVENTION)
        }.getOrNull()
    }

    internal const val WS_EX_DLGMODALFRAME = 0x00000001
    internal const val WS_EX_TOPMOST = 0x00000008
    internal const val WS_EX_WINDOWEDGE = 0x00000100
    internal const val WS_EX_CLIENTEDGE = 0x00000200
    internal const val WS_EX_STATICEDGE = 0x00020000

    internal const val FULLSCREEN_STRIP_STYLE_MASK =
        WinUser.WS_CAPTION or
            WinUser.WS_THICKFRAME or
            WinUser.WS_MINIMIZEBOX or
            WinUser.WS_MAXIMIZEBOX or
            WinUser.WS_SYSMENU or
            WinUser.WS_BORDER or
            WinUser.WS_DLGFRAME or
            WinUser.WS_MAXIMIZE

    internal const val FULLSCREEN_STRIP_EXSTYLE_MASK =
        WS_EX_DLGMODALFRAME or
            WS_EX_WINDOWEDGE or
            WS_EX_CLIENTEDGE or
            WS_EX_STATICEDGE

    internal val HWND_TOPMOST = WinDef.HWND(Pointer.createConstant(-1L))
    internal val HWND_NOTOPMOST = WinDef.HWND(Pointer.createConstant(-2L))

    /** 根据当前期望置顶状态选择 Win32 Z 序句柄（取消置顶必须传 `HWND_NOTOPMOST`，不可传 `HWND_TOP`）。 */
    internal fun resolveFullscreenInsertAfter(isTopMost: Boolean): WinDef.HWND =
        if (isTopMost) HWND_TOPMOST else HWND_NOTOPMOST

    /** 进入 Win32 无边框全屏前保存的不可变窗口状态快照，供退出全屏时精确还原。 */
    internal data class BorderlessFullscreenSnapshot(
        val style: Int,
        val exStyle: Int,
        val wasMaximized: Boolean,
        val placementFlags: Int,
        val placementShowCmd: Int,
        val minPosition: Point,
        val maxPosition: Point,
        val normalRect: Rectangle,
        val fallbackWindowRect: Rectangle,
        val hadPlacement: Boolean,
    )

    /**
     * 计算无边框全屏所需的 `GWL_STYLE` / `GWL_EXSTYLE`：
     * 剥离标题栏、边框与最大化位，保留 `WS_VISIBLE`、`WS_CLIPCHILDREN`、`WS_CLIPSIBLINGS`、
     * `WS_POPUP`、`WS_EX_TOPMOST`、`WS_EX_APPWINDOW` 等关键运行位。
     */
    internal fun computeBorderlessFullscreenStyles(style: Int, exStyle: Int): Pair<Int, Int> {
        val fsStyle = style and FULLSCREEN_STRIP_STYLE_MASK.inv()
        val fsExStyle = exStyle and FULLSCREEN_STRIP_EXSTYLE_MASK.inv()
        return fsStyle to fsExStyle
    }

    /**
     * 计算退出无边框全屏时应还原的 `GWL_STYLE` / `GWL_EXSTYLE`：
     * - 清除陈旧的 `WS_MAXIMIZE` / `WS_MINIMIZE`，交由随后的 `SetWindowPlacement` 统一恢复；
     * - 保留当前实时的 `WS_VISIBLE` 与 `WS_EX_TOPMOST`，确保全屏期间切换过的“窗口置顶”不被覆盖。
     */
    internal fun computeRestoredWindowStyles(
        savedStyle: Int,
        savedExStyle: Int,
        currentStyle: Int,
        currentExStyle: Int,
    ): Pair<Int, Int> {
        val clearStyleMask = WinUser.WS_MAXIMIZE or WinUser.WS_MINIMIZE or WinUser.WS_VISIBLE
        val restoredStyle = (savedStyle and clearStyleMask.inv()) or (currentStyle and WinUser.WS_VISIBLE)
        val restoredExStyle = (savedExStyle and WS_EX_TOPMOST.inv()) or (currentExStyle and WS_EX_TOPMOST)
        return restoredStyle to restoredExStyle
    }

    /**
     * 进入 Win32 原生无边框全屏（替代 AWT 独占全屏 `GraphicsDevice.setFullScreenWindow`）：
     * 在多屏场景下点击主屏不会触发 JDK `Win32FSWindowAdapter.windowDeactivated` 强制最小化，
     * 同时覆盖任务栏并完整保留“窗口置顶”与原显示器定位。
     */
    fun enterBorderlessFullscreen(window: Window): BorderlessFullscreenSnapshot? {
        if (!Platform.isWindows() || !window.isDisplayable) return null
        val hwnd = resolveHwnd(window) ?: return null
        val hMonitor = runCatching {
            User32.INSTANCE.MonitorFromWindow(hwnd, WinUser.MONITOR_DEFAULTTONEAREST)
        }.onFailure {
            AppLog.w(TAG, "获取全屏目标显示器失败：${it.message}", it)
        }.getOrNull() ?: return null
        val monitorInfo = WinUser.MONITORINFO().apply { cbSize = size() }
        val gotMonitor = runCatching {
            User32.INSTANCE.GetMonitorInfo(hMonitor, monitorInfo).booleanValue()
        }.getOrDefault(false)
        if (!gotMonitor) return null
        val rcMonitor = monitorInfo.rcMonitor
        val monX = rcMonitor.left
        val monY = rcMonitor.top
        val monW = rcMonitor.right - rcMonitor.left
        val monH = rcMonitor.bottom - rcMonitor.top
        if (monW <= 0 || monH <= 0) return null

        val style = User32.INSTANCE.GetWindowLong(hwnd, WinUser.GWL_STYLE)
        val exStyle = User32.INSTANCE.GetWindowLong(hwnd, WinUser.GWL_EXSTYLE)
        val wp = WinUser.WINDOWPLACEMENT().apply { length = size() }
        val hadPlacement = runCatching {
            User32.INSTANCE.GetWindowPlacement(hwnd, wp).booleanValue()
        }.getOrDefault(false)
        val fallbackRect = getPhysicalWindowRect(window) ?: run {
            val (sx, sy) = getDpiScale(window)
            val b = window.bounds
            Rectangle(
                (b.x * sx).roundToInt(),
                (b.y * sy).roundToInt(),
                (b.width * sx).roundToInt().coerceAtLeast(1),
                (b.height * sy).roundToInt().coerceAtLeast(1),
            )
        }

        val frame = window as? Frame
        val originalExtendedState = frame?.extendedState ?: 0
        val wasMaximized = (originalExtendedState and Frame.MAXIMIZED_BOTH) == Frame.MAXIMIZED_BOTH ||
            (style and WinUser.WS_MAXIMIZE) != 0 ||
            (hadPlacement && wp.showCmd == WinUser.SW_SHOWMAXIMIZED)

        val snapshot = BorderlessFullscreenSnapshot(
            style = style,
            exStyle = exStyle,
            wasMaximized = wasMaximized,
            placementFlags = if (hadPlacement) wp.flags else 0,
            placementShowCmd = if (hadPlacement) wp.showCmd else WinUser.SW_SHOWNORMAL,
            minPosition = if (hadPlacement) Point(wp.ptMinPosition.x, wp.ptMinPosition.y) else Point(0, 0),
            maxPosition = if (hadPlacement) Point(wp.ptMaxPosition.x, wp.ptMaxPosition.y) else Point(0, 0),
            normalRect = if (hadPlacement) {
                val rc = wp.rcNormalPosition
                Rectangle(rc.left, rc.top, rc.right - rc.left, rc.bottom - rc.top)
            } else {
                Rectangle(fallbackRect)
            },
            fallbackWindowRect = Rectangle(fallbackRect),
            hadPlacement = hadPlacement,
        )

        fun rollback() {
            runCatching {
                User32.INSTANCE.SetWindowLong(hwnd, WinUser.GWL_STYLE, style)
                User32.INSTANCE.SetWindowLong(hwnd, WinUser.GWL_EXSTYLE, exStyle)
                WindowsWindowTheme.setRoundedCorners(window, rounded = true)
                User32.INSTANCE.SetWindowPos(
                    hwnd,
                    resolveFullscreenInsertAfter(window.isAlwaysOnTop),
                    0,
                    0,
                    0,
                    0,
                    WinUser.SWP_NOMOVE or WinUser.SWP_NOSIZE or WinUser.SWP_NOOWNERZORDER or WinUser.SWP_FRAMECHANGED or SWP_NOACTIVATE,
                )
                if (frame != null && frame.extendedState != originalExtendedState) {
                    frame.extendedState = originalExtendedState
                }
            }.onFailure {
                AppLog.w(TAG, "回滚无边框全屏状态失败：${it.message}", it)
            }
        }

        return try {
            // 提前清除 AWT Maximized 状态，防止 WFramePeer 的 SW_RESTORE 在 SetWindowPos 之后把窗口缩回浮动尺寸
            if (frame != null && wasMaximized) {
                frame.extendedState = originalExtendedState and Frame.MAXIMIZED_BOTH.inv()
            }

            // 以 AWT window.isAlwaysOnTop 作为置顶唯一真值，避免与短暂残留的 WS_EX_TOPMOST 位竞态锁死置顶
            val isTopMost = window.isAlwaysOnTop
            val (fsStyle, fsExStyle) = computeBorderlessFullscreenStyles(style, exStyle)
            val effectiveFsExStyle = if (isTopMost) {
                fsExStyle or WS_EX_TOPMOST
            } else {
                fsExStyle and WS_EX_TOPMOST.inv()
            }

            User32.INSTANCE.SetWindowLong(hwnd, WinUser.GWL_STYLE, fsStyle)
            User32.INSTANCE.SetWindowLong(hwnd, WinUser.GWL_EXSTYLE, effectiveFsExStyle)
            WindowsWindowTheme.setRoundedCorners(window, rounded = false)

            val positioned = User32.INSTANCE.SetWindowPos(
                hwnd,
                resolveFullscreenInsertAfter(isTopMost),
                monX,
                monY,
                monW,
                monH,
                WinUser.SWP_NOOWNERZORDER or WinUser.SWP_FRAMECHANGED or WinUser.SWP_SHOWWINDOW,
            )
            if (!positioned) {
                AppLog.w(TAG, "进入无边框全屏 SetWindowPos 失败，回滚原窗口样式")
                rollback()
                return null
            }

            window.invalidate()
            window.validate()
            window.repaint()
            snapshot
        } catch (t: Throwable) {
            AppLog.w(TAG, "进入无边框全屏异常，已回滚原窗口样式：${t.message}", t)
            rollback()
            null
        }
    }

    /** 退出 Win32 原生无边框全屏，精确恢复原窗口样式、圆角、位置/最大化状态并保留最新置顶状态。 */
    fun exitBorderlessFullscreen(window: Window, snapshot: BorderlessFullscreenSnapshot): Boolean {
        if (!Platform.isWindows() || !window.isDisplayable) return false
        return runCatching {
            val hwnd = resolveHwnd(window) ?: return@runCatching false
            val currentStyle = User32.INSTANCE.GetWindowLong(hwnd, WinUser.GWL_STYLE)
            val isTopMost = window.isAlwaysOnTop
            val (restoredStyle, restoredExStyle) = computeRestoredWindowStyles(
                savedStyle = snapshot.style,
                savedExStyle = snapshot.exStyle,
                currentStyle = currentStyle,
                currentExStyle = if (isTopMost) WS_EX_TOPMOST else 0,
            )
            val insertAfter = resolveFullscreenInsertAfter(isTopMost)
            val noActivateFlag = if (window.isFocused) 0 else SWP_NOACTIVATE

            User32.INSTANCE.SetWindowLong(hwnd, WinUser.GWL_STYLE, restoredStyle)
            User32.INSTANCE.SetWindowLong(hwnd, WinUser.GWL_EXSTYLE, restoredExStyle)
            WindowsWindowTheme.setRoundedCorners(window, rounded = true)

            var restoredByPlacement = false
            if (snapshot.hadPlacement) {
                val wp = WinUser.WINDOWPLACEMENT().apply {
                    length = size()
                    flags = snapshot.placementFlags
                    showCmd = if (snapshot.wasMaximized) WinUser.SW_SHOWMAXIMIZED else WinUser.SW_SHOWNORMAL
                    ptMinPosition = WinDef.POINT(snapshot.minPosition.x, snapshot.minPosition.y)
                    ptMaxPosition = WinDef.POINT(snapshot.maxPosition.x, snapshot.maxPosition.y)
                    val r = snapshot.normalRect
                    rcNormalPosition = WinDef.RECT().apply {
                        left = r.x
                        top = r.y
                        right = r.x + r.width
                        bottom = r.y + r.height
                    }
                }
                restoredByPlacement = User32.INSTANCE.SetWindowPlacement(hwnd, wp).booleanValue()
            }
            if (!restoredByPlacement) {
                val fb = snapshot.fallbackWindowRect
                User32.INSTANCE.SetWindowPos(
                    hwnd,
                    insertAfter,
                    fb.x,
                    fb.y,
                    fb.width,
                    fb.height,
                    WinUser.SWP_NOOWNERZORDER or WinUser.SWP_FRAMECHANGED or noActivateFlag,
                )
            }

            User32.INSTANCE.SetWindowPos(
                hwnd,
                insertAfter,
                0,
                0,
                0,
                0,
                WinUser.SWP_NOMOVE or WinUser.SWP_NOSIZE or WinUser.SWP_NOOWNERZORDER or WinUser.SWP_FRAMECHANGED or noActivateFlag,
            )

            val frame = window as? Frame
            if (frame != null) {
                val nextState = if (snapshot.wasMaximized) {
                    frame.extendedState or Frame.MAXIMIZED_BOTH
                } else {
                    frame.extendedState and Frame.MAXIMIZED_BOTH.inv()
                }
                if (frame.extendedState != nextState) {
                    frame.extendedState = nextState
                }
            }

            window.invalidate()
            window.validate()
            window.repaint()
            true
        }.onFailure {
            AppLog.w(TAG, "退出无边框全屏异常：${it.message}", it)
        }.getOrDefault(false)
    }

    /**
     * 将物理屏幕坐标打包为 Win32 `LPARAM` (`MAKELPARAM(x, y)`)，
     * 正确保留多屏左侧/上方负坐标的 16 位补码表示。
     */
    internal fun packScreenPoint(x: Int, y: Int): Long =
        ((y and 0xFFFF).toLong() shl 16) or (x and 0xFFFF).toLong()

    /**
     * 将当前无边框窗口的拖拽控制权交接给 Windows 原生 DWM 移动循环。
     * 仅在 Windows 且窗口已显示、主鼠标按键仍处于按下状态时生效。
     */
    fun beginNativeDrag(window: Window): Boolean {
        if (!Platform.isWindows() || !window.isDisplayable) return false
        return runCatching {
            if (!isPrimaryMouseButtonDown()) return@runCatching false
            val frameHwnd = resolveHwnd(window) ?: return@runCatching false
            val awtThreadId = User32.INSTANCE.GetWindowThreadProcessId(frameHwnd, IntByReference())
            if (awtThreadId == 0) return@runCatching false

            releaseCaptureOnOwningThread(window, frameHwnd, awtThreadId)

            // 跨线程 WM_CANCELMODE 期间如果用户已松开按键，不再进入系统拖拽循环
            if (!isPrimaryMouseButtonDown()) return@runCatching false

            val cursor = WinDef.POINT()
            val lParam = if (User32.INSTANCE.GetCursorPos(cursor)) {
                WinDef.LPARAM(packScreenPoint(cursor.x, cursor.y))
            } else {
                WinDef.LPARAM(0L)
            }
            User32.INSTANCE.PostMessage(
                frameHwnd,
                WM_SYSCOMMAND,
                WinDef.WPARAM(SC_MOVE_DRAG.toLong()),
                lParam,
            )
            true
        }.getOrDefault(false)
    }

    /** 检查当前物理主鼠标按键是否仍处于按下状态（兼容左手鼠标按键交换）。 */
    fun isPrimaryMouseButtonDown(): Boolean {
        if (!Platform.isWindows()) return false
        return runCatching {
            val swapped = User32.INSTANCE.GetSystemMetrics(SM_SWAPBUTTON) != 0
            val vk = if (swapped) VK_RBUTTON else VK_LBUTTON
            (User32.INSTANCE.GetAsyncKeyState(vk).toInt() and 0x8000) != 0
        }.getOrDefault(false)
    }

    /** 查询指定窗口所在的 `AWT-Windows` 线程当前是否正处于 Win32 原生移动/缩放模态循环中。 */
    fun isInNativeMoveOrSize(window: Window?): Boolean {
        if (window == null || !Platform.isWindows() || !window.isDisplayable) return false
        return runCatching {
            val frameHwnd = resolveHwnd(window) ?: return@runCatching false
            val awtThreadId = User32.INSTANCE.GetWindowThreadProcessId(frameHwnd, IntByReference())
            if (awtThreadId == 0) return@runCatching false
            val info = WinUser.GUITHREADINFO().apply { cbSize = size() }
            if (!User32.INSTANCE.GetGUIThreadInfo(awtThreadId, info)) return@runCatching false
            (info.flags and GUI_INMOVESIZE) != 0
        }.getOrDefault(false)
    }

    /** 读取 Win32 物理屏幕像素坐标下的当前光标位置（零 AWT 锁与对象分配开销）。 */
    fun getPhysicalCursorPos(): Point? {
        if (!Platform.isWindows()) return null
        return runCatching {
            val pt = WinDef.POINT()
            if (User32.INSTANCE.GetCursorPos(pt)) Point(pt.x, pt.y) else null
        }.getOrNull()
    }

    /** 读取窗口在 Win32 物理屏幕像素坐标系下的矩形。 */
    fun getPhysicalWindowRect(window: Window): Rectangle? {
        if (!Platform.isWindows() || !window.isDisplayable) return null
        return runCatching {
            val frameHwnd = resolveHwnd(window) ?: return@runCatching null
            val rect = WinDef.RECT()
            if (!User32.INSTANCE.GetWindowRect(frameHwnd, rect)) return@runCatching null
            Rectangle(rect.left, rect.top, rect.right - rect.left, rect.bottom - rect.top)
        }.getOrNull()
    }

    /** Win32 显示器物理像素边界与可用工作区（已扣除任务栏区域）。 */
    internal data class PhysicalMonitorMetrics(
        val monitorRect: Rectangle,
        val workRect: Rectangle,
    )

    /** 枚举到的 Win32 显示器完整信息（含设备名与按显示器实测的 DPI 缩放，0.0 表示未知）。 */
    internal data class PhysicalMonitorInfo(
        val deviceName: String,
        val monitorRect: Rectangle,
        val workRect: Rectangle,
        val scaleX: Double = 0.0,
        val scaleY: Double = 0.0,
    )

    /** 枚举当前系统全部活跃的 Win32 物理显示器及其工作区与实时 DPI。 */
    fun enumeratePhysicalMonitors(): List<PhysicalMonitorInfo> {
        if (!Platform.isWindows()) return emptyList()
        val results = ArrayList<PhysicalMonitorInfo>()
        runCatching {
            val callback = WinUser.MONITORENUMPROC { hMonitor, _, _, _ ->
                runCatching {
                    val info = WinUser.MONITORINFOEX().apply { cbSize = size() }
                    if (!User32.INSTANCE.GetMonitorInfo(hMonitor, info).booleanValue()) return@runCatching
                    val mon = info.rcMonitor
                    val work = info.rcWork
                    val monW = mon.right - mon.left
                    val monH = mon.bottom - mon.top
                    val workW = work.right - work.left
                    val workH = work.bottom - work.top
                    if (monW <= 0 || monH <= 0 || workW <= 0 || workH <= 0) return@runCatching
                    val (sx, sy) = queryMonitorDpiScale(hMonitor)
                    results += PhysicalMonitorInfo(
                        deviceName = Native.toString(info.szDevice),
                        monitorRect = Rectangle(mon.left, mon.top, monW, monH),
                        workRect = Rectangle(work.left, work.top, workW, workH),
                        scaleX = sx,
                        scaleY = sy,
                    )
                }
                1
            }
            User32.INSTANCE.EnumDisplayMonitors(null, null, callback, WinDef.LPARAM(0L))
        }
        return results
    }

    /** 读取窗口当前重叠面积最大显示器对应的 Win32 设备名（如 `\\.\DISPLAY1`）。 */
    fun getWindowMonitorDeviceName(window: Window): String? {
        if (!Platform.isWindows() || !window.isDisplayable) return null
        return runCatching {
            val hwnd = resolveHwnd(window) ?: return@runCatching null
            val hMonitor = User32.INSTANCE.MonitorFromWindow(hwnd, WinUser.MONITOR_DEFAULTTONEAREST)
                ?: return@runCatching null
            val info = WinUser.MONITORINFOEX().apply { cbSize = size() }
            if (!User32.INSTANCE.GetMonitorInfo(hMonitor, info).booleanValue()) return@runCatching null
            Native.toString(info.szDevice).takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun queryMonitorDpiScale(hMonitor: WinUser.HMONITOR): Pair<Double, Double> {
        val fn = getDpiForMonitorFn ?: return 0.0 to 0.0
        return runCatching {
            val dpiX = IntByReference()
            val dpiY = IntByReference()
            val hr = fn.invokeInt(arrayOf(hMonitor, 0, dpiX, dpiY))
            if (hr == 0 && dpiX.value in 48..960 && dpiY.value in 48..960) {
                (dpiX.value / 96.0) to (dpiY.value / 96.0)
            } else {
                0.0 to 0.0
            }
        }.getOrDefault(0.0 to 0.0)
    }

    /** 读取窗口所在显示器的 Win32 实时物理边界与可用工作区（自动扣除任务栏）。 */
    fun getPhysicalMonitorMetrics(window: Window): PhysicalMonitorMetrics? {
        if (!Platform.isWindows() || !window.isDisplayable) return null
        return runCatching {
            val hwnd = resolveHwnd(window) ?: return@runCatching null
            val hMonitor = User32.INSTANCE.MonitorFromWindow(hwnd, WinUser.MONITOR_DEFAULTTONEAREST)
                ?: return@runCatching null
            val info = WinUser.MONITORINFO().apply { cbSize = size() }
            if (!User32.INSTANCE.GetMonitorInfo(hMonitor, info).booleanValue()) return@runCatching null
            val mon = info.rcMonitor
            val work = info.rcWork
            val monW = mon.right - mon.left
            val monH = mon.bottom - mon.top
            val workW = work.right - work.left
            val workH = work.bottom - work.top
            if (monW <= 0 || monH <= 0 || workW <= 0 || workH <= 0) return@runCatching null
            PhysicalMonitorMetrics(
                monitorRect = Rectangle(mon.left, mon.top, monW, monH),
                workRect = Rectangle(work.left, work.top, workW, workH),
            )
        }.getOrNull()
    }

    /** 仅移动窗口的 Win32 物理左上角坐标，不改写尺寸，避免干扰 AWT 内部逻辑宽高核算。 */
    fun movePhysicalWindow(window: Window, x: Int, y: Int): Boolean {
        if (!Platform.isWindows() || !window.isDisplayable) return false
        return runCatching {
            val frameHwnd = resolveHwnd(window) ?: return@runCatching false
            User32.INSTANCE.SetWindowPos(
                frameHwnd,
                null,
                x,
                y,
                0,
                0,
                SWP_NOSIZE or SWP_NOZORDER or SWP_NOACTIVATE,
            )
        }.getOrDefault(false)
    }

    /** 直接以 Win32 物理像素设置窗口位置与尺寸，避免 125%/150% DPI 左/顶边缩放对侧 1px 抖动。 */
    fun setPhysicalWindowBounds(window: Window, x: Int, y: Int, width: Int, height: Int): Boolean {
        if (!Platform.isWindows() || !window.isDisplayable) return false
        return runCatching {
            val frameHwnd = resolveHwnd(window) ?: return@runCatching false
            User32.INSTANCE.SetWindowPos(
                frameHwnd,
                null,
                x,
                y,
                width,
                height,
                SWP_NOZORDER or SWP_NOACTIVATE,
            )
        }.getOrDefault(false)
    }

    /** 优先通过 Win32 `GetDpiForWindow` 读取窗口实时 DPI 缩放因子，不可用时回退 AWT 变换。 */
    fun getWindowDpiScale(window: Window): Pair<Double, Double> {
        if (Platform.isWindows() && window.isDisplayable) {
            val dpi = runCatching {
                val hwnd = resolveHwnd(window) ?: return@runCatching 0
                getDpiForWindowFn?.invokeInt(arrayOf(hwnd)) ?: 0
            }.getOrDefault(0)
            if (dpi in 48..960) {
                val scale = dpi / 96.0
                return scale to scale
            }
        }
        return getDpiScale(window)
    }

    /** 读取窗口所在显示器的 DPI 缩放因子（1.0 / 1.25 / 1.5 / 2.0 等）。 */
    fun getDpiScale(window: Window): Pair<Double, Double> {
        val tx = runCatching { window.graphicsConfiguration?.defaultTransform }.getOrNull()
        val sx = tx?.scaleX?.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
        val sy = tx?.scaleY?.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
        return sx to sy
    }

    /** 将逻辑最小尺寸按当前显示器 DPI 向上取整换算为物理最小像素尺寸。 */
    internal fun computePhysicalMinSize(
        minLogicalW: Int,
        minLogicalH: Int,
        scaleX: Double,
        scaleY: Double,
    ): Dimension {
        val safeMinW = minLogicalW.coerceAtLeast(980)
        val safeMinH = minLogicalH.coerceAtLeast(640)
        val safeSx = if (scaleX.isFinite() && scaleX > 0.0) scaleX else 1.0
        val safeSy = if (scaleY.isFinite() && scaleY > 0.0) scaleY else 1.0
        return Dimension(
            ceil(safeMinW * safeSx).toInt().coerceAtLeast(safeMinW),
            ceil(safeMinH * safeSy).toInt().coerceAtLeast(safeMinH),
        )
    }

    /**
     * 计算窗口边缘/四角缩放后的目标矩形（同时适用于 Win32 物理像素与 AWT 逻辑坐标）：
     * - 拖动左边时保持 `x + width == startRect.x + startRect.width` 严格不变；
     * - 拖动顶边时保持 `y + height == startRect.y + startRect.height` 严格不变；
     * - 严格限制不小于 `minW x minH`。
     */
    internal fun computeResizedBounds(
        startRect: Rectangle,
        startCursor: Point,
        currentCursor: Point,
        edgeMask: Int,
        minW: Int,
        minH: Int,
    ): Rectangle {
        val dx = currentCursor.x - startCursor.x
        val dy = currentCursor.y - startCursor.y
        val anchorRight = startRect.x + startRect.width
        val anchorBottom = startRect.y + startRect.height

        var nx = startRect.x
        var ny = startRect.y
        var nw = startRect.width
        var nh = startRect.height

        if ((edgeMask and EDGE_LEFT) != 0) {
            nw = (startRect.width - dx).coerceAtLeast(minW)
            nx = anchorRight - nw
        }
        if ((edgeMask and EDGE_RIGHT) != 0) {
            nw = (startRect.width + dx).coerceAtLeast(minW)
        }
        if ((edgeMask and EDGE_TOP) != 0) {
            nh = (startRect.height - dy).coerceAtLeast(minH)
            ny = anchorBottom - nh
        }
        if ((edgeMask and EDGE_BOTTOM) != 0) {
            nh = (startRect.height + dy).coerceAtLeast(minH)
        }
        return Rectangle(nx, ny, nw, nh)
    }

    /**
     * 最大化状态下拖动标题栏脱离最大化时，计算还原后的浮动窗口边界：
     * 按鼠标按下点在最大化顶栏中的水平比例把浮动窗口平滑定位到光标下方，
     * 并钳制在目标显示器可用工作区内（避开任务栏）。
     */
    internal fun computeRestoredBoundsForDrag(
        maxBounds: Rectangle,
        screenWorkArea: Rectangle,
        pressScreen: Point,
        currentScreen: Point,
        floatingSize: Dimension,
        minSize: Dimension = Dimension(980, 640),
    ): Rectangle {
        val minW = minSize.width.coerceAtLeast(980)
        val minH = minSize.height.coerceAtLeast(640)
        val maxWorkW = (screenWorkArea.width - 16).coerceAtLeast(minW)
        val maxWorkH = (screenWorkArea.height - 16).coerceAtLeast(minH)
        val targetW = floatingSize.width.coerceIn(minW, maxWorkW)
        val targetH = floatingSize.height.coerceIn(minH, maxWorkH)

        val ratioX = if (maxBounds.width > 0) {
            ((pressScreen.x - maxBounds.x).toDouble() / maxBounds.width.toDouble()).coerceIn(0.12, 0.88)
        } else {
            0.5
        }
        val offsetY = (pressScreen.y - maxBounds.y).coerceIn(12, 48)
        val rawX = currentScreen.x - (targetW * ratioX).roundToInt()
        val rawY = currentScreen.y - offsetY

        val minX = screenWorkArea.x
        val maxX = (screenWorkArea.x + screenWorkArea.width - targetW).coerceAtLeast(minX)
        val minY = screenWorkArea.y
        val maxY = (screenWorkArea.y + screenWorkArea.height - 64).coerceAtLeast(minY)

        return Rectangle(
            rawX.coerceIn(minX, maxX),
            rawY.coerceIn(minY, maxY),
            targetW,
            targetH,
        )
    }

    /** 获取包含指定逻辑屏幕点的显示器可用工作区（已扣除任务栏区域）。 */
    fun getScreenWorkAreaForPoint(window: Window, screenPoint: Point): Rectangle {
        return runCatching {
            val ge = GraphicsEnvironment.getLocalGraphicsEnvironment()
            val targetGc = ge.screenDevices
                .asSequence()
                .map { it.defaultConfiguration }
                .firstOrNull { it.bounds.contains(screenPoint) }
                ?: window.graphicsConfiguration
                ?: ge.defaultScreenDevice.defaultConfiguration
            val bounds = targetGc.bounds
            val insets = Toolkit.getDefaultToolkit().getScreenInsets(targetGc)
            Rectangle(
                bounds.x + insets.left,
                bounds.y + insets.top,
                (bounds.width - insets.left - insets.right).coerceAtLeast(980),
                (bounds.height - insets.top - insets.bottom).coerceAtLeast(640),
            )
        }.getOrElse {
            val b = window.bounds
            Rectangle(b.x, b.y, b.width.coerceAtLeast(1280), b.height.coerceAtLeast(720))
        }
    }

    /**
     * 设置 Windows 顶层窗口整体不透明度（0.25..1.0），供极简悬浮画中画（PiP）使用：
     * 保持窗口 `transparent = false` 以维持 D3D11 60fps 硬件加速，通过 `WS_EX_LAYERED` + `LWA_ALPHA` 在 DWM 合成层零开销调透。
     */
    fun setWindowOpacity(window: Window, alpha01: Float): Boolean {
        if (!Platform.isWindows() || !window.isDisplayable) return false
        val hwnd = resolveHwnd(window) ?: return false
        val clamped = (if (alpha01.isFinite()) alpha01 else 1f).coerceIn(0.25f, 1f)
        val alphaByte = (clamped * 255f).roundToInt().coerceIn(64, 255).toByte()
        return runCatching {
            val exStyle = User32.INSTANCE.GetWindowLong(hwnd, WinUser.GWL_EXSTYLE)
            if ((exStyle and WinUser.WS_EX_LAYERED) == 0) {
                User32.INSTANCE.SetWindowLong(hwnd, WinUser.GWL_EXSTYLE, exStyle or WinUser.WS_EX_LAYERED)
            }
            User32.INSTANCE.SetLayeredWindowAttributes(hwnd, 0, alphaByte, WinUser.LWA_ALPHA)
        }.onFailure {
            AppLog.w(TAG, "设置窗口透明度失败：${it.message}")
        }.getOrDefault(false)
    }

    /**
     * 开关 Windows 顶层窗口鼠标穿透（`WS_EX_LAYERED | WS_EX_TRANSPARENT`），供极简悬浮画中画摸鱼盯盘使用。
     * 开启前须确保保留全局热键 / 托盘菜单 / 主窗按钮等多重逃生口以随时关闭穿透。
     */
    fun setWindowClickThrough(window: Window, enabled: Boolean): Boolean {
        if (!Platform.isWindows() || !window.isDisplayable) return false
        val hwnd = resolveHwnd(window) ?: return false
        return runCatching {
            val exStyle = User32.INSTANCE.GetWindowLong(hwnd, WinUser.GWL_EXSTYLE)
            val nextStyle = if (enabled) {
                exStyle or WinUser.WS_EX_LAYERED or WinUser.WS_EX_TRANSPARENT
            } else {
                exStyle and WinUser.WS_EX_TRANSPARENT.inv()
            }
            if (nextStyle != exStyle) {
                User32.INSTANCE.SetWindowLong(hwnd, WinUser.GWL_EXSTYLE, nextStyle)
                User32.INSTANCE.SetWindowPos(
                    hwnd,
                    null,
                    0,
                    0,
                    0,
                    0,
                    WinUser.SWP_NOMOVE or SWP_NOSIZE or SWP_NOZORDER or SWP_NOACTIVATE or WinUser.SWP_FRAMECHANGED,
                )
            }
            true
        }.onFailure {
            AppLog.w(TAG, "设置窗口鼠标穿透失败：${it.message}")
        }.getOrDefault(false)
    }

    private fun resolveHwnd(component: Component): WinDef.HWND? {
        if (!component.isDisplayable) return null
        val pointer = runCatching { Native.getComponentPointer(component) }.getOrNull() ?: return null
        if (Pointer.nativeValue(pointer) == 0L) return null
        return WinDef.HWND(pointer)
    }

    private fun releaseCaptureOnOwningThread(
        window: Window,
        frameHwnd: WinDef.HWND,
        awtThreadId: Int,
    ) {
        val seen = LinkedHashSet<Long>()
        val targets = ArrayList<WinDef.HWND>()

        fun addTarget(hwnd: WinDef.HWND?) {
            val ptr = hwnd?.pointer ?: return
            val addr = Pointer.nativeValue(ptr)
            if (addr != 0L && seen.add(addr) && targets.size < MAX_TRAVERSED_HWNDS) {
                targets.add(hwnd)
            }
        }

        // 1. 首先精准命中 AWT-Windows 线程当前持有捕获的窗口（典型为 SkiaLayer 子画布 HWND）
        val guiInfo = WinUser.GUITHREADINFO().apply { cbSize = size() }
        if (User32.INSTANCE.GetGUIThreadInfo(awtThreadId, guiInfo)) {
            addTarget(guiInfo.hwndCapture)
        }

        // 2. 遍历 Win32 子窗口链与 AWT 重量级子组件句柄
        collectChildHwnds(frameHwnd, ::addTarget)
        collectAwtComponentHwnds(window, ::addTarget)

        val resultOut = WinDef.DWORDByReference()
        val zeroW = WinDef.WPARAM(0L)
        val zeroL = WinDef.LPARAM(0L)
        for (target in targets) {
            User32.INSTANCE.SendMessageTimeout(
                target,
                WM_CANCELMODE,
                zeroW,
                zeroL,
                SMTO_ABORTIFHUNG,
                CANCEL_TIMEOUT_MS,
                resultOut,
            )
        }
        // 3. 最后对顶层 Frame 本身发送 WM_CANCELMODE 确保完全解除捕获
        User32.INSTANCE.SendMessageTimeout(
            frameHwnd,
            WM_CANCELMODE,
            zeroW,
            zeroL,
            SMTO_ABORTIFHUNG,
            CANCEL_TIMEOUT_MS,
            resultOut,
        )
    }

    private fun collectChildHwnds(parent: WinDef.HWND, add: (WinDef.HWND) -> Unit) {
        val stack = ArrayDeque<WinDef.HWND>()
        stack.addLast(parent)
        var visited = 0
        while (stack.isNotEmpty() && visited < MAX_TRAVERSED_HWNDS) {
            val current = stack.removeFirst()
            var child = User32.INSTANCE.GetWindow(current, WinDef.DWORD(WinUser.GW_CHILD.toLong()))
            while (child != null && child.pointer != null && Pointer.nativeValue(child.pointer) != 0L && visited < MAX_TRAVERSED_HWNDS) {
                visited++
                add(child)
                stack.addLast(child)
                child = User32.INSTANCE.GetWindow(child, WinDef.DWORD(WinUser.GW_HWNDNEXT.toLong()))
            }
        }
    }

    private fun collectAwtComponentHwnds(root: Component, add: (WinDef.HWND) -> Unit) {
        if (root !is Container) return
        val stack = ArrayDeque<Container>()
        stack.addLast(root)
        var visited = 0
        while (stack.isNotEmpty() && visited < MAX_TRAVERSED_HWNDS) {
            val container = stack.removeFirst()
            for (child in container.components) {
                visited++
                if (visited >= MAX_TRAVERSED_HWNDS) break
                resolveHwnd(child)?.let(add)
                if (child is Container) {
                    stack.addLast(child)
                }
            }
        }
    }
}
