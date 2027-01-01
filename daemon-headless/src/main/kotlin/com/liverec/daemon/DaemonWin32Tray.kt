package com.liverec.daemon

import com.liverec.desktop.core.AppLog
import com.sun.jna.Callback
import com.sun.jna.IntegerType
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.win32.StdCallLibrary
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * 轻后台常驻系统托盘控制器抽象（便于非 Windows 环境与单元测试解耦）。
 */
internal interface DaemonTrayController {
    val isVisible: Boolean
    fun show(language: String? = null)
    fun hide()
    fun refreshStatus()
    fun close()
}

internal object NoopDaemonTrayController : DaemonTrayController {
    override val isVisible: Boolean = false
    override fun show(language: String?) = Unit
    override fun hide() = Unit
    override fun refreshStatus() = Unit
    override fun close() = Unit
}

internal data class DaemonTraySnapshot(
    val activeRecordings: Int,
    val monitorRunning: Boolean,
    val monitoredRooms: Int,
)

internal data class DaemonUiLaunchSpec(
    val command: List<String>,
    val fallbackCommand: List<String> = emptyList(),
    val workDir: String? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("command", JSONArray(command))
        .put("fallbackCommand", JSONArray(fallbackCommand))
        .apply {
            if (!workDir.isNullOrBlank()) put("workDir", workDir)
        }

    companion object {
        const val ENV_KEY = "MELOCAP_UI_LAUNCH_JSON"

        fun fromJsonText(raw: String?): DaemonUiLaunchSpec? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                val cmd = readStringList(obj.optJSONArray("command"))
                if (cmd.isEmpty()) return null
                val fallback = readStringList(obj.optJSONArray("fallbackCommand"))
                val workDir = obj.optString("workDir", "").trim().takeIf { it.isNotEmpty() }
                DaemonUiLaunchSpec(command = cmd, fallbackCommand = fallback, workDir = workDir)
            }.getOrNull()
        }

        private fun readStringList(arr: JSONArray?): List<String> {
            if (arr == null) return emptyList()
            return buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "")
                    if (s.isNotEmpty()) add(s)
                }
            }
        }
    }
}

/**
 * 指针宽度整型（Windows x64 为 8 字节，x86 为 4 字节），对应 Win32 `WPARAM` / `LPARAM` / `LRESULT` / `UINT_PTR`。
 */
class WinPtrInt @JvmOverloads constructor(value: Long = 0L) :
    IntegerType(Native.POINTER_SIZE, value, false) {
    override fun toByte(): Byte = toLong().toByte()
    override fun toShort(): Short = toLong().toShort()
}

@Structure.FieldOrder("x", "y")
open class WinPoint : Structure() {
    @JvmField var x: Int = 0
    @JvmField var y: Int = 0
}

@Structure.FieldOrder("Data1", "Data2", "Data3", "Data4")
open class WinGuid : Structure() {
    @JvmField var Data1: Int = 0
    @JvmField var Data2: Short = 0
    @JvmField var Data3: Short = 0
    @JvmField var Data4: ByteArray = ByteArray(8)
}

@Structure.FieldOrder("hwnd", "message", "wParam", "lParam", "time", "pt")
open class WinMsg : Structure() {
    @JvmField var hwnd: Pointer? = null
    @JvmField var message: Int = 0
    @JvmField var wParam: WinPtrInt = WinPtrInt(0L)
    @JvmField var lParam: WinPtrInt = WinPtrInt(0L)
    @JvmField var time: Int = 0
    @JvmField var pt: WinPoint = WinPoint()
}

fun interface WinWndProc : Callback {
    fun invoke(hwnd: Pointer?, uMsg: Int, wParam: WinPtrInt?, lParam: WinPtrInt?): WinPtrInt
}

@Structure.FieldOrder(
    "cbSize",
    "style",
    "lpfnWndProc",
    "cbClsExtra",
    "cbWndExtra",
    "hInstance",
    "hIcon",
    "hCursor",
    "hbrBackground",
    "lpszMenuName",
    "lpszClassName",
    "hIconSm",
)
open class WinWndClassExW : Structure() {
    @JvmField var cbSize: Int = 0
    @JvmField var style: Int = 0
    @JvmField var lpfnWndProc: WinWndProc? = null
    @JvmField var cbClsExtra: Int = 0
    @JvmField var cbWndExtra: Int = 0
    @JvmField var hInstance: Pointer? = null
    @JvmField var hIcon: Pointer? = null
    @JvmField var hCursor: Pointer? = null
    @JvmField var hbrBackground: Pointer? = null
    @JvmField var lpszMenuName: WString? = null
    @JvmField var lpszClassName: WString? = null
    @JvmField var hIconSm: Pointer? = null

    init {
        cbSize = size()
    }
}

@Structure.FieldOrder(
    "cbSize",
    "hWnd",
    "uID",
    "uFlags",
    "uCallbackMessage",
    "hIcon",
    "szTip",
    "dwState",
    "dwStateMask",
    "szInfo",
    "uTimeoutOrVersion",
    "szInfoTitle",
    "dwInfoFlags",
    "guidItem",
    "hBalloonIcon",
)
open class WinNotifyIconDataW : Structure() {
    @JvmField var cbSize: Int = 0
    @JvmField var hWnd: Pointer? = null
    @JvmField var uID: Int = 0
    @JvmField var uFlags: Int = 0
    @JvmField var uCallbackMessage: Int = 0
    @JvmField var hIcon: Pointer? = null
    @JvmField var szTip: CharArray = CharArray(128)
    @JvmField var dwState: Int = 0
    @JvmField var dwStateMask: Int = 0
    @JvmField var szInfo: CharArray = CharArray(256)
    @JvmField var uTimeoutOrVersion: Int = 0
    @JvmField var szInfoTitle: CharArray = CharArray(64)
    @JvmField var dwInfoFlags: Int = 0
    @JvmField var guidItem: WinGuid = WinGuid()
    @JvmField var hBalloonIcon: Pointer? = null

    init {
        cbSize = size()
    }

    fun setTooltip(text: String) {
        szTip.fill('\u0000')
        val limit = minOf(text.length, szTip.size - 1)
        for (i in 0 until limit) {
            szTip[i] = text[i]
        }
    }
}

/**
 * 零 `java.desktop` 依赖的 Windows 原生系统托盘实现：
 * - 复用轻后台已有的轻量 JNA 核心直接调用 `Shell_NotifyIconW` / `TrackPopupMenuEx`，
 *   不加载 AWT/Swing/Skia，实测内存增量仅约 1~2 MB；
 * - 仅在主界面执行「退出界面（后台挂机）」调用 `/v1/tray/show` 时显示图标，
 *   主界面打开或重新接管后立即隐藏，杜绝双图标；
 * - 支持 `TaskbarCreated`（Explorer 重启自动补回图标）、实时悬浮提示、
 *   左键一键重开主界面、右键原生 Unicode 中文菜单与退出零残影清理。
 */
internal class DaemonWin32Tray(
    private val snapshotProvider: () -> DaemonTraySnapshot,
    private val recordingRootProvider: () -> File?,
    private val uiLaunchSpec: DaemonUiLaunchSpec?,
    private val onCheckNow: () -> Unit,
    private val onShutdownRequested: () -> Unit,
    private val iconCacheFile: File = File(System.getProperty("user.home"), ".liverec/daemon-tray.ico"),
) : DaemonTrayController {

    private interface Kernel32Tray : StdCallLibrary {
        fun GetModuleHandleW(lpModuleName: WString?): Pointer?
    }

    private interface User32Tray : StdCallLibrary {
        fun RegisterClassExW(wc: WinWndClassExW): Short
        fun UnregisterClassW(lpClassName: WString, hInstance: Pointer?): Boolean
        fun CreateWindowExW(
            dwExStyle: Int,
            lpClassName: WString,
            lpWindowName: WString,
            dwStyle: Int,
            x: Int,
            y: Int,
            nWidth: Int,
            nHeight: Int,
            hWndParent: Pointer?,
            hMenu: Pointer?,
            hInstance: Pointer?,
            lpParam: Pointer?,
        ): Pointer?
        fun DestroyWindow(hWnd: Pointer): Boolean
        fun DefWindowProcW(hWnd: Pointer?, uMsg: Int, wParam: WinPtrInt?, lParam: WinPtrInt?): WinPtrInt
        fun GetMessageW(lpMsg: WinMsg, hWnd: Pointer?, wMsgFilterMin: Int, wMsgFilterMax: Int): Int
        fun TranslateMessage(lpMsg: WinMsg): Boolean
        fun DispatchMessageW(lpMsg: WinMsg): WinPtrInt
        fun PostMessageW(hWnd: Pointer, msg: Int, wParam: WinPtrInt, lParam: WinPtrInt): Boolean
        fun PostQuitMessage(nExitCode: Int)
        fun RegisterWindowMessageW(lpString: WString): Int
        fun GetSystemMetrics(nIndex: Int): Int
        fun LoadImageW(hInst: Pointer?, name: WString, type: Int, cx: Int, cy: Int, fuLoad: Int): Pointer?
        fun LoadIconW(hInstance: Pointer?, lpIconName: Pointer): Pointer?
        fun DestroyIcon(hIcon: Pointer): Boolean
        fun CreatePopupMenu(): Pointer?
        fun AppendMenuW(hMenu: Pointer, uFlags: Int, uIDNewItem: WinPtrInt, lpNewItem: WString?): Boolean
        fun SetMenuDefaultItem(hMenu: Pointer, uItem: Int, fByPos: Int): Boolean
        fun TrackPopupMenuEx(hMenu: Pointer, uFlags: Int, x: Int, y: Int, hWnd: Pointer, lptpm: Pointer?): Int
        fun DestroyMenu(hMenu: Pointer): Boolean
        fun SetForegroundWindow(hWnd: Pointer): Boolean
        fun GetCursorPos(lpPoint: WinPoint): Boolean
        fun EndMenu(): Boolean
    }

    private interface Shell32Tray : StdCallLibrary {
        fun Shell_NotifyIconW(dwMessage: Int, lpData: WinNotifyIconDataW): Boolean
    }

    private val lifecycleLock = Any()
    private val closed = AtomicBoolean(false)
    private val desiredVisible = AtomicBoolean(false)
    private val iconAdded = AtomicBoolean(false)
    private val menuOpen = AtomicBoolean(false)
    private val languageRef = AtomicReference("zh")
    private val lastRenderedTooltip = AtomicReference<String?>(null)
    private val lastUiLaunchAtMs = AtomicLong(0L)

    @Volatile
    private var loopThread: Thread? = null

    @Volatile
    private var hwnd: Pointer? = null

    @Volatile
    private var hIcon: Pointer? = null

    @Volatile
    private var ownsLoadedIcon: Boolean = false

    @Volatile
    private var wmTaskbarCreated: Int = 0

    // 强引用回调防止消息循环运行期间被 GC 回收
    @Volatile
    private var wndProcRef: WinWndProc? = null

    @Volatile
    private var kernel32: Kernel32Tray? = null

    @Volatile
    private var user32: User32Tray? = null

    @Volatile
    private var shell32: Shell32Tray? = null

    override val isVisible: Boolean
        get() = desiredVisible.get() && !closed.get()

    override fun show(language: String?) {
        if (closed.get() || !isWindows()) return
        if (!language.isNullOrBlank()) {
            languageRef.set(language.trim().lowercase())
        }
        desiredVisible.set(true)
        if (!ensureLoopStarted()) {
            desiredVisible.set(false)
            return
        }
        postSync()
    }

    override fun hide() {
        desiredVisible.set(false)
        if (closed.get()) return
        if (menuOpen.get()) {
            user32?.let { u -> runCatching { u.EndMenu() } }
        }
        postSync()
    }

    override fun refreshStatus() {
        if (closed.get() || !desiredVisible.get()) return
        val tooltip = formatTooltip(snapshotProvider(), languageRef.get())
        if (tooltip == lastRenderedTooltip.get() && iconAdded.get()) return
        postSync()
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        desiredVisible.set(false)
        val t: Thread?
        val w: Pointer?
        val u: User32Tray?
        synchronized(lifecycleLock) {
            t = loopThread
            w = hwnd
            u = user32
        }
        if (w != null && u != null) {
            runCatching { u.PostMessageW(w, WM_CLOSE, WinPtrInt(0L), WinPtrInt(0L)) }
        }
        if (t != null && t !== Thread.currentThread()) {
            runCatching { t.join(2_000L) }
        }
    }

    private fun ensureLoopStarted(): Boolean {
        synchronized(lifecycleLock) {
            if (closed.get()) return false
            if (loopThread?.isAlive == true && hwnd != null) return true

            val readyLatch = CountDownLatch(1)
            val initOk = AtomicBoolean(false)
            val t = thread(isDaemon = true, name = "melocap-daemon-tray") {
                runMessageLoop(readyLatch, initOk)
            }
            loopThread = t
            runCatching { readyLatch.await(3L, TimeUnit.SECONDS) }
            return initOk.get()
        }
    }

    private fun postSync() {
        val w = hwnd ?: return
        val u = user32 ?: return
        runCatching { u.PostMessageW(w, WM_TRAY_SYNC, WinPtrInt(0L), WinPtrInt(0L)) }
    }

    private fun runMessageLoop(readyLatch: CountDownLatch, initOk: AtomicBoolean) {
        val k32 = runCatching { Native.load("kernel32", Kernel32Tray::class.java) }.getOrNull()
        val u32 = runCatching { Native.load("user32", User32Tray::class.java) }.getOrNull()
        val s32 = runCatching { Native.load("shell32", Shell32Tray::class.java) }.getOrNull()
        if (k32 == null || u32 == null || s32 == null) {
            AppLog.w(TAG, "加载 Windows 托盘系统库失败，轻后台将以无托盘模式继续运行")
            readyLatch.countDown()
            return
        }
        kernel32 = k32
        user32 = u32
        shell32 = s32

        val hInst = k32.GetModuleHandleW(null)
        val className = WString("MeloCapDaemonTrayWindow_${ProcessHandle.current().pid()}")
        wmTaskbarCreated = u32.RegisterWindowMessageW(WString("TaskbarCreated"))

        val proc = WinWndProc { hWnd, uMsg, wParam, lParam ->
            handleWindowMessage(u32, s32, hWnd, uMsg, wParam, lParam)
        }
        wndProcRef = proc

        val wc = WinWndClassExW().apply {
            lpfnWndProc = proc
            hInstance = hInst
            lpszClassName = className
        }
        val atom = u32.RegisterClassExW(wc)
        if (atom.toInt() == 0) {
            AppLog.w(TAG, "注册轻后台托盘窗口类失败")
            readyLatch.countDown()
            return
        }

        val createdHwnd = u32.CreateWindowExW(
            0,
            className,
            WString("MeloCapDaemonTray"),
            0,
            0,
            0,
            0,
            0,
            null,
            null,
            hInst,
            null,
        )
        if (createdHwnd == null) {
            AppLog.w(TAG, "创建轻后台托盘消息窗口失败")
            runCatching { u32.UnregisterClassW(className, hInst) }
            readyLatch.countDown()
            return
        }

        hwnd = createdHwnd
        loadTrayIcon(u32)
        initOk.set(true)
        readyLatch.countDown()

        syncTrayIcon(s32, createdHwnd, forceAdd = false)

        val msg = WinMsg()
        try {
            while (true) {
                val res = u32.GetMessageW(msg, null, 0, 0)
                if (res <= 0) {
                    if (res < 0) {
                        AppLog.w(TAG, "轻后台托盘消息循环异常退出")
                    }
                    break
                }
                u32.TranslateMessage(msg)
                u32.DispatchMessageW(msg)
            }
        } catch (e: Exception) {
            AppLog.w(TAG, "轻后台托盘消息循环异常：${e.message}")
        } finally {
            removeTrayIcon(s32, createdHwnd)
            val loadedIcon = hIcon
            if (loadedIcon != null && ownsLoadedIcon) {
                runCatching { u32.DestroyIcon(loadedIcon) }
            }
            hIcon = null
            ownsLoadedIcon = false
            hwnd = null
            runCatching { u32.UnregisterClassW(className, hInst) }
            wndProcRef = null
        }
    }

    private fun handleWindowMessage(
        u32: User32Tray,
        s32: Shell32Tray,
        hWnd: Pointer?,
        uMsg: Int,
        wParam: WinPtrInt?,
        lParam: WinPtrInt?,
    ): WinPtrInt {
        if (wmTaskbarCreated != 0 && uMsg == wmTaskbarCreated) {
            if (hWnd != null && desiredVisible.get() && !closed.get()) {
                iconAdded.set(false)
                syncTrayIcon(s32, hWnd, forceAdd = true)
            }
            return WinPtrInt(0L)
        }
        return when (uMsg) {
            WM_TRAY_SYNC -> {
                if (hWnd != null) {
                    syncTrayIcon(s32, hWnd, forceAdd = false)
                }
                WinPtrInt(0L)
            }
            WM_TRAY_CALLBACK -> {
                val mouseMsg = ((lParam?.toLong() ?: 0L).toInt()) and 0xFFFF
                when (mouseMsg) {
                    WM_LBUTTONUP, WM_LBUTTONDBLCLK -> launchMainUiAsync()
                    WM_RBUTTONUP, WM_CONTEXTMENU -> if (hWnd != null) showPopupMenu(u32, hWnd)
                }
                WinPtrInt(0L)
            }
            WM_CLOSE -> {
                if (hWnd != null) {
                    if (menuOpen.get()) {
                        runCatching { u32.EndMenu() }
                    }
                    removeTrayIcon(s32, hWnd)
                    u32.DestroyWindow(hWnd)
                }
                WinPtrInt(0L)
            }
            WM_DESTROY -> {
                u32.PostQuitMessage(0)
                WinPtrInt(0L)
            }
            else -> u32.DefWindowProcW(hWnd, uMsg, wParam, lParam)
        }
    }

    private fun loadTrayIcon(u32: User32Tray) {
        val icoPath = extractEmbeddedIcon()
        if (icoPath != null) {
            val cx = u32.GetSystemMetrics(SM_CXSMICON).takeIf { it > 0 } ?: 16
            val cy = u32.GetSystemMetrics(SM_CYSMICON).takeIf { it > 0 } ?: 16
            val loaded = u32.LoadImageW(
                null,
                WString(icoPath.absolutePath),
                IMAGE_ICON,
                cx,
                cy,
                LR_LOADFROMFILE,
            ) ?: u32.LoadImageW(
                null,
                WString(icoPath.absolutePath),
                IMAGE_ICON,
                0,
                0,
                LR_LOADFROMFILE or LR_DEFAULTSIZE,
            )
            if (loaded != null) {
                hIcon = loaded
                ownsLoadedIcon = true
                return
            }
        }
        hIcon = u32.LoadIconW(null, Pointer.createConstant(IDI_APPLICATION))
        ownsLoadedIcon = false
    }

    private fun extractEmbeddedIcon(): File? = runCatching {
        val bytes = DaemonWin32Tray::class.java.getResourceAsStream("/melocap.ico")?.use { it.readBytes() }
            ?: return null
        if (bytes.isEmpty()) return null
        iconCacheFile.parentFile?.mkdirs()
        if (!iconCacheFile.isFile || iconCacheFile.length() != bytes.size.toLong()) {
            val tmp = File(iconCacheFile.parentFile, "${iconCacheFile.name}.tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(iconCacheFile)) {
                iconCacheFile.writeBytes(bytes)
                tmp.delete()
            }
        }
        iconCacheFile
    }.getOrNull()

    private fun syncTrayIcon(s32: Shell32Tray, hWnd: Pointer, forceAdd: Boolean) {
        if (!desiredVisible.get() || closed.get()) {
            removeTrayIcon(s32, hWnd)
            return
        }
        val tooltip = formatTooltip(snapshotProvider(), languageRef.get())
        val nid = WinNotifyIconDataW().apply {
            this.hWnd = hWnd
            uID = TRAY_ICON_ID
            uFlags = NIF_MESSAGE or NIF_ICON or NIF_TIP
            uCallbackMessage = WM_TRAY_CALLBACK
            hIcon = this@DaemonWin32Tray.hIcon
            setTooltip(tooltip)
        }
        val addedNow = iconAdded.get()
        if (!addedNow || forceAdd) {
            val ok = s32.Shell_NotifyIconW(NIM_ADD, nid)
            if (ok) {
                iconAdded.set(true)
                lastRenderedTooltip.set(tooltip)
                AppLog.i(TAG, "轻后台系统托盘图标已接管显示")
            } else {
                AppLog.w(TAG, "轻后台系统托盘图标注册失败（Shell_NotifyIconW NIM_ADD=false）")
            }
        } else {
            val ok = s32.Shell_NotifyIconW(NIM_MODIFY, nid)
            if (ok) {
                lastRenderedTooltip.set(tooltip)
            } else {
                // Explorer 重启后偶发句柄失效时自动尝试重加
                if (s32.Shell_NotifyIconW(NIM_ADD, nid)) {
                    lastRenderedTooltip.set(tooltip)
                }
            }
        }
    }

    private fun removeTrayIcon(s32: Shell32Tray, hWnd: Pointer) {
        if (!iconAdded.compareAndSet(true, false)) return
        val nid = WinNotifyIconDataW().apply {
            this.hWnd = hWnd
            uID = TRAY_ICON_ID
        }
        runCatching { s32.Shell_NotifyIconW(NIM_DELETE, nid) }
        lastRenderedTooltip.set(null)
        AppLog.i(TAG, "轻后台系统托盘图标已隐藏移除")
    }

    private fun showPopupMenu(u32: User32Tray, hWnd: Pointer) {
        if (!menuOpen.compareAndSet(false, true)) return
        try {
            val hMenu = u32.CreatePopupMenu() ?: return
            try {
                val snap = snapshotProvider()
                val en = isEnglish(languageRef.get())
                val statusText = formatMenuHeader(snap, languageRef.get())
                u32.AppendMenuW(hMenu, MF_STRING or MF_GRAYED or MF_DISABLED, WinPtrInt(CMD_STATUS.toLong()), WString(statusText))
                u32.AppendMenuW(hMenu, MF_SEPARATOR, WinPtrInt(0L), null)

                val openUiLabel = if (en) "Open MeloCap" else "打开西瓜录制主界面"
                val openFlags = if (uiLaunchSpec != null) MF_STRING else (MF_STRING or MF_GRAYED or MF_DISABLED)
                u32.AppendMenuW(hMenu, openFlags, WinPtrInt(CMD_OPEN_UI.toLong()), WString(openUiLabel))
                if (uiLaunchSpec != null) {
                    u32.SetMenuDefaultItem(hMenu, CMD_OPEN_UI, 0)
                }

                if (snap.monitorRunning) {
                    val checkLabel = if (en) "Check All Streamers Now" else "立即检测全部主播"
                    u32.AppendMenuW(hMenu, MF_STRING, WinPtrInt(CMD_CHECK_NOW.toLong()), WString(checkLabel))
                }

                val openDirLabel = if (en) "Open Recording Folder" else "打开录制目录"
                u32.AppendMenuW(hMenu, MF_STRING, WinPtrInt(CMD_OPEN_DIR.toLong()), WString(openDirLabel))
                u32.AppendMenuW(hMenu, MF_SEPARATOR, WinPtrInt(0L), null)

                val exitLabel = formatExitLabel(snap, languageRef.get())
                u32.AppendMenuW(hMenu, MF_STRING, WinPtrInt(CMD_EXIT.toLong()), WString(exitLabel))

                val pt = WinPoint()
                u32.GetCursorPos(pt)
                u32.SetForegroundWindow(hWnd)
                val chosen = u32.TrackPopupMenuEx(
                    hMenu,
                    TPM_LEFTALIGN or TPM_BOTTOMALIGN or TPM_RIGHTBUTTON or TPM_NONOTIFY or TPM_RETURNCMD,
                    pt.x,
                    pt.y,
                    hWnd,
                    null,
                )
                // Microsoft KB135788：通知消息队列结束菜单跟踪状态，避免下次点击外部无法关闭菜单
                u32.PostMessageW(hWnd, WM_NULL, WinPtrInt(0L), WinPtrInt(0L))

                when (chosen) {
                    CMD_OPEN_UI -> launchMainUiAsync()
                    CMD_CHECK_NOW -> thread(isDaemon = true, name = "melocap-tray-checknow") {
                        runCatching { onCheckNow() }
                    }
                    CMD_OPEN_DIR -> openRecordingRootAsync()
                    CMD_EXIT -> thread(isDaemon = true, name = "melocap-tray-shutdown") {
                        AppLog.i(TAG, "用户从轻后台托盘点击彻底退出")
                        onShutdownRequested()
                    }
                }
            } finally {
                runCatching { u32.DestroyMenu(hMenu) }
            }
        } finally {
            menuOpen.set(false)
        }
    }

    private fun launchMainUiAsync() {
        val spec = uiLaunchSpec ?: run {
            AppLog.w(TAG, "未配置主界面启动方式，无法从轻后台托盘唤起主界面")
            return
        }
        val now = System.currentTimeMillis()
        val prev = lastUiLaunchAtMs.get()
        if (now - prev < UI_LAUNCH_DEBOUNCE_MS) return
        if (!lastUiLaunchAtMs.compareAndSet(prev, now)) return

        thread(isDaemon = true, name = "melocap-tray-launch-ui") {
            val resolved = resolveLaunchCommand(spec) ?: run {
                AppLog.w(TAG, "轻后台唤起主界面失败：启动目标文件已不存在")
                return@thread
            }
            runCatching {
                val pb = ProcessBuilder(resolved)
                    .redirectInput(ProcessBuilder.Redirect.from(File("NUL")))
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                spec.workDir?.let(::File)?.takeIf { it.isDirectory }?.let { pb.directory(it) }
                pb.start()
                AppLog.i(TAG, "已从轻后台托盘唤起主界面：${resolved.firstOrNull()}")
            }.onFailure { e ->
                AppLog.w(TAG, "轻后台唤起主界面失败：${e.message}")
            }
        }
    }

    private fun openRecordingRootAsync() {
        val dir = recordingRootProvider() ?: return
        thread(isDaemon = true, name = "melocap-tray-opendir") {
            runCatching {
                if (!dir.exists()) dir.mkdirs()
                ProcessBuilder("explorer.exe", dir.absolutePath)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
            }.onFailure { e ->
                AppLog.w(TAG, "轻后台打开录制目录失败：${e.message}")
            }
        }
    }

    companion object {
        private const val TAG = "DaemonWin32Tray"
        private const val TRAY_ICON_ID = 1001
        private const val UI_LAUNCH_DEBOUNCE_MS = 1_500L

        private const val WM_NULL = 0x0000
        private const val WM_DESTROY = 0x0002
        private const val WM_CLOSE = 0x0010
        private const val WM_CONTEXTMENU = 0x007B
        private const val WM_LBUTTONUP = 0x0202
        private const val WM_LBUTTONDBLCLK = 0x0203
        private const val WM_RBUTTONUP = 0x0205
        private const val WM_APP = 0x8000
        private const val WM_TRAY_CALLBACK = WM_APP + 1
        private const val WM_TRAY_SYNC = WM_APP + 2

        private const val NIM_ADD = 0x00000000
        private const val NIM_MODIFY = 0x00000001
        private const val NIM_DELETE = 0x00000002
        private const val NIF_MESSAGE = 0x00000001
        private const val NIF_ICON = 0x00000002
        private const val NIF_TIP = 0x00000004

        private const val IMAGE_ICON = 1
        private const val LR_LOADFROMFILE = 0x00000010
        private const val LR_DEFAULTSIZE = 0x00000040
        private const val SM_CXSMICON = 49
        private const val SM_CYSMICON = 50
        private const val IDI_APPLICATION = 32512L

        private const val MF_STRING = 0x00000000
        private const val MF_GRAYED = 0x00000001
        private const val MF_DISABLED = 0x00000002
        private const val MF_SEPARATOR = 0x00000800

        private const val TPM_LEFTALIGN = 0x0000
        private const val TPM_RIGHTBUTTON = 0x0002
        private const val TPM_BOTTOMALIGN = 0x0020
        private const val TPM_NONOTIFY = 0x0080
        private const val TPM_RETURNCMD = 0x0100

        private const val CMD_STATUS = 2000
        private const val CMD_OPEN_UI = 2001
        private const val CMD_CHECK_NOW = 2002
        private const val CMD_OPEN_DIR = 2003
        private const val CMD_EXIT = 2004

        internal fun isWindows(): Boolean =
            System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true)

        internal fun isEnglish(language: String?): Boolean =
            language?.trim()?.lowercase()?.startsWith("en") == true

        internal fun formatTooltip(snap: DaemonTraySnapshot, language: String?): String {
            val en = isEnglish(language)
            val detail = when {
                snap.activeRecordings > 0 && snap.monitorRunning && snap.monitoredRooms > 0 ->
                    if (en) "Recording ${snap.activeRecordings} · Watching ${snap.monitoredRooms}"
                    else "正在录制 ${snap.activeRecordings} 路 · 盯 ${snap.monitoredRooms} 人"
                snap.activeRecordings > 0 ->
                    if (en) "Recording ${snap.activeRecordings}"
                    else "正在录制 ${snap.activeRecordings} 路"
                snap.monitorRunning && snap.monitoredRooms > 0 ->
                    if (en) "Watching ${snap.monitoredRooms} streamers"
                    else "盯 ${snap.monitoredRooms} 人开播"
                else ->
                    if (en) "Standby" else "后台值守中"
            }
            val full = if (en) "MeloCap (Background) · $detail" else "西瓜录制（后台挂机）· $detail"
            return full.take(127)
        }

        internal fun formatMenuHeader(snap: DaemonTraySnapshot, language: String?): String {
            val en = isEnglish(language)
            return when {
                snap.activeRecordings > 0 && snap.monitorRunning && snap.monitoredRooms > 0 ->
                    if (en) "Background · Rec ${snap.activeRecordings} · Watch ${snap.monitoredRooms}"
                    else "轻后台挂机中 · 录 ${snap.activeRecordings} 路 · 盯 ${snap.monitoredRooms} 人"
                snap.activeRecordings > 0 ->
                    if (en) "Background · Recording ${snap.activeRecordings}"
                    else "轻后台挂机中 · 正在录制 ${snap.activeRecordings} 路"
                snap.monitorRunning && snap.monitoredRooms > 0 ->
                    if (en) "Background · Watching ${snap.monitoredRooms}"
                    else "轻后台挂机中 · 盯 ${snap.monitoredRooms} 人开播"
                else ->
                    if (en) "MeloCap Background Running"
                    else "西瓜录制 · 轻后台挂机中"
            }
        }

        internal fun formatExitLabel(snap: DaemonTraySnapshot, language: String?): String {
            val en = isEnglish(language)
            return if (snap.activeRecordings > 0) {
                if (en) "Exit Completely (${snap.activeRecordings} recording)"
                else "彻底退出程序（含 ${snap.activeRecordings} 路录制）"
            } else {
                if (en) "Exit Completely" else "彻底退出程序"
            }
        }

        internal fun resolveLaunchCommand(spec: DaemonUiLaunchSpec): List<String>? {
            if (isCommandTargetAvailable(spec.command)) return spec.command
            if (spec.fallbackCommand.isNotEmpty() && isCommandTargetAvailable(spec.fallbackCommand)) {
                return spec.fallbackCommand
            }
            return null
        }

        private fun isCommandTargetAvailable(cmd: List<String>): Boolean {
            if (cmd.isEmpty()) return false
            val exe = File(cmd[0])
            if (!exe.isFile) return false
            val jarIdx = cmd.indexOf("-jar")
            if (jarIdx >= 0 && jarIdx + 1 < cmd.size) {
                val jarFile = File(cmd[jarIdx + 1])
                if (!jarFile.isFile) return false
            }
            return true
        }
    }
}
