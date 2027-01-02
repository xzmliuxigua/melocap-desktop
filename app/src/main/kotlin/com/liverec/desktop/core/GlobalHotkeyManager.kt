package com.liverec.desktop.core

import com.sun.jna.Platform
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.LPARAM
import com.sun.jna.platform.win32.WinDef.WPARAM
import com.sun.jna.platform.win32.WinUser.MSG
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

const val MOD_ALT = 0x0001
const val MOD_CONTROL = 0x0002
const val MOD_SHIFT = 0x0004
const val MOD_WIN = 0x0008
const val MOD_NOREPEAT = 0x4000

private const val HOTKEY_MODIFIER_MASK = 0x000F

data class HotkeySpec(val modifiers: Int, val vkCode: Int, val displayText: String)

sealed interface HotkeyStatus {
    data object Disabled : HotkeyStatus
    data class Registered(val spec: HotkeySpec) : HotkeyStatus
    data class Conflict(val spec: HotkeySpec, val reason: String) : HotkeyStatus
    data class Invalid(val raw: String, val reason: String) : HotkeyStatus
    data class Unsupported(val reason: String) : HotkeyStatus
}

/** 纯 JVM 解析器；按键录制不加载 user32，也不实际抢占快捷键。 */
object HotkeyParser {
    private data class Key(val vkCode: Int, val name: String, val allowBare: Boolean = false)

    private val keys = buildList {
        for (number in 1..24) add(Key(0x70 + number - 1, "F$number", allowBare = true))
        for (letter in 'A'..'Z') add(Key(letter.code, letter.toString()))
        for (digit in '0'..'9') add(Key(digit.code, digit.toString()))
        for (number in 0..9) add(Key(0x60 + number, "Num$number"))
        add(Key(0x2D, "Insert"))
        add(Key(0x2E, "Delete"))
        add(Key(0x24, "Home"))
        add(Key(0x23, "End"))
        add(Key(0x21, "PageUp"))
        add(Key(0x22, "PageDown"))
        add(Key(0x13, "Pause", allowBare = true))
        add(Key(0x2C, "PrintScreen", allowBare = true))
        add(Key(0x20, "Space"))
        add(Key(0xBD, "Minus"))
        add(Key(0xBB, "Equals"))
        add(Key(0xDB, "BracketLeft"))
        add(Key(0xDD, "BracketRight"))
        add(Key(0xC0, "Backquote"))
    }
    private val keysByVk = keys.associateBy { it.vkCode }
    private val keysByName = buildMap {
        HotkeyParser.keys.forEach { put(it.name.uppercase(Locale.ROOT), it) }
        mapOf(
            "INS" to 0x2D, "DEL" to 0x2E,
            "PGUP" to 0x21, "PGDN" to 0x22, "PRTSC" to 0x2C,
            "-" to 0xBD, "=" to 0xBB, "[" to 0xDB, "]" to 0xDD, "`" to 0xC0,
        ).forEach { (alias, vkCode) -> put(alias, keysByVk.getValue(vkCode)) }
    }

    fun parse(raw: String): HotkeySpec? {
        var modifiers = 0
        var key: Key? = null
        for (part in raw.split('+')) {
            val token = part.trim().uppercase(Locale.ROOT)
            val modifier = when (token) {
                "CTRL", "CONTROL" -> MOD_CONTROL
                "ALT" -> MOD_ALT
                "SHIFT" -> MOD_SHIFT
                "WIN", "META" -> MOD_WIN
                else -> 0
            }
            if (modifier != 0) {
                modifiers = modifiers or modifier
            } else {
                if (key != null) return null
                key = keysByName[token] ?: return null
            }
        }
        return makeSpec(modifiers, key?.vkCode ?: return null)
    }

    /** MOD_NOREPEAT 仅属于注册选项，不展示为用户选择的修饰键。 */
    fun format(modifiers: Int, vkCode: Int): String = buildList {
        if (modifiers and MOD_CONTROL != 0) add("Ctrl")
        if (modifiers and MOD_ALT != 0) add("Alt")
        if (modifiers and MOD_SHIFT != 0) add("Shift")
        if (modifiers and MOD_WIN != 0) add("Win")
        add(keysByVk[vkCode]?.name ?: "VK_0x${vkCode.toString(16).uppercase(Locale.ROOT)}")
    }.joinToString("+")

    fun fromAwtKeyEvent(keyCode: Int, modifiersEx: Int): HotkeySpec? = fromComposeKey(
        keyCode = keyCode,
        isCtrl = modifiersEx and InputEvent.CTRL_DOWN_MASK != 0,
        isAlt = modifiersEx and InputEvent.ALT_DOWN_MASK != 0,
        isShift = modifiersEx and InputEvent.SHIFT_DOWN_MASK != 0,
        isMeta = modifiersEx and InputEvent.META_DOWN_MASK != 0,
    )

    /** 桌面 Compose 的录制器可直接传入 AWT VK 键码，无需依赖 Compose 类型。 */
    fun fromComposeKey(
        keyCode: Int,
        isCtrl: Boolean,
        isAlt: Boolean,
        isShift: Boolean,
        isMeta: Boolean,
    ): HotkeySpec? {
        val vkCode = awtToWin32(keyCode) ?: return null
        var modifiers = 0
        if (isCtrl) modifiers = modifiers or MOD_CONTROL
        if (isAlt) modifiers = modifiers or MOD_ALT
        if (isShift) modifiers = modifiers or MOD_SHIFT
        if (isMeta) modifiers = modifiers or MOD_WIN
        return makeSpec(modifiers, vkCode)
    }

    private fun makeSpec(modifiers: Int, vkCode: Int): HotkeySpec? {
        val key = keysByVk[vkCode] ?: return null
        val normalized = modifiers and HOTKEY_MODIFIER_MASK
        if (normalized == 0 && !key.allowBare) return null
        return HotkeySpec(normalized, vkCode, format(normalized, vkCode))
    }

    private fun awtToWin32(keyCode: Int): Int? = when (keyCode) {
        KeyEvent.VK_CONTROL, KeyEvent.VK_ALT, KeyEvent.VK_SHIFT,
        KeyEvent.VK_META, KeyEvent.VK_WINDOWS, KeyEvent.VK_ALT_GRAPH -> null
        in KeyEvent.VK_A..KeyEvent.VK_Z,
        in KeyEvent.VK_0..KeyEvent.VK_9,
        in KeyEvent.VK_NUMPAD0..KeyEvent.VK_NUMPAD9 -> keyCode
        in KeyEvent.VK_F1..KeyEvent.VK_F12 -> 0x70 + keyCode - KeyEvent.VK_F1
        // AWT 的 F13 从 0xF000 开始，不与 F1..F12 连续。
        in KeyEvent.VK_F13..KeyEvent.VK_F24 -> 0x7C + keyCode - KeyEvent.VK_F13
        KeyEvent.VK_INSERT -> 0x2D
        KeyEvent.VK_DELETE -> 0x2E
        KeyEvent.VK_HOME -> 0x24
        KeyEvent.VK_END -> 0x23
        KeyEvent.VK_PAGE_UP -> 0x21
        KeyEvent.VK_PAGE_DOWN -> 0x22
        KeyEvent.VK_PAUSE -> 0x13
        KeyEvent.VK_PRINTSCREEN -> 0x2C
        KeyEvent.VK_SPACE -> 0x20
        KeyEvent.VK_MINUS -> 0xBD
        KeyEvent.VK_EQUALS -> 0xBB
        KeyEvent.VK_OPEN_BRACKET -> 0xDB
        KeyEvent.VK_CLOSE_BRACKET -> 0xDD
        KeyEvent.VK_BACK_QUOTE -> 0xC0
        else -> null
    }
}

data class HotkeyBinding(
    val id: String,
    val enabled: Boolean,
    val hotkeyText: String,
    val onTriggered: () -> Unit,
)

/**
 * RegisterHotKey 的注册、热重绑和注销全部归属同一 Win32 守护线程。
 * 支持单绑定（兼容旧版 `update(enabled, hotkeyText)` 与 `status`）以及多绑定（`updateBindings` 与 `statuses`）。
 * 全部异步应用；close 后的更新不再生效。
 */
class GlobalHotkeyManager(private val onTriggered: () -> Unit = {}) : AutoCloseable {
    private val lock = Any()
    private val mutableStatus = MutableStateFlow<HotkeyStatus>(HotkeyStatus.Disabled)
    val status: StateFlow<HotkeyStatus> = mutableStatus.asStateFlow()

    private val mutableStatuses = MutableStateFlow<Map<String, HotkeyStatus>>(emptyMap())
    val statuses: StateFlow<Map<String, HotkeyStatus>> = mutableStatuses.asStateFlow()

    private data class DesiredEntry(
        val id: String,
        val win32Id: Int,
        val desiredStatus: HotkeyStatus,
        val onTriggered: () -> Unit,
    )

    // 仅在 lock 内访问；Registered 表示期望配置，不代表系统已经注册成功。
    private var requestedEntries: LinkedHashMap<String, DesiredEntry> = linkedMapOf(
        DEFAULT_BINDING_ID to DesiredEntry(DEFAULT_BINDING_ID, HOTKEY_ID, HotkeyStatus.Disabled, onTriggered),
    )
    private val win32IdByBindingId = LinkedHashMap<String, Int>().apply {
        put(DEFAULT_BINDING_ID, HOTKEY_ID)
    }
    private var nextWin32Id = HOTKEY_ID + 1
    private var revision = 0L
    private var closed = false
    private var messageThread: MessageThread? = null
    private val callbacks = Executors.newSingleThreadExecutor { task ->
        Thread(task, "MeloCap-HotkeyCallback").apply { isDaemon = true }
    }

    fun update(enabled: Boolean, hotkeyText: String) {
        updateBinding(
            HotkeyBinding(
                id = DEFAULT_BINDING_ID,
                enabled = enabled,
                hotkeyText = hotkeyText,
                onTriggered = onTriggered,
            ),
        )
    }

    fun updateBinding(binding: HotkeyBinding) {
        synchronized(lock) {
            if (closed) return
            val merged = requestedEntries.values.map { cur ->
                if (cur.id == binding.id) binding
                else HotkeyBinding(
                    id = cur.id,
                    enabled = cur.desiredStatus !is HotkeyStatus.Disabled,
                    hotkeyText = when (val st = cur.desiredStatus) {
                        is HotkeyStatus.Registered -> st.spec.displayText
                        is HotkeyStatus.Invalid -> st.raw
                        is HotkeyStatus.Conflict -> st.spec.displayText
                        else -> ""
                    },
                    onTriggered = cur.onTriggered,
                )
            }.let { list ->
                if (list.any { it.id == binding.id }) list else list + binding
            }
            applyBindingsLocked(merged)
        }
    }

    /** 原子替换/合并一组绑定（保留未在列表中提及的其他已有绑定，如即时回放主键）。 */
    fun updateBindings(bindings: List<HotkeyBinding>, replaceAll: Boolean = false) {
        synchronized(lock) {
            if (closed) return
            val merged = if (replaceAll) {
                bindings
            } else {
                val incomingById = bindings.associateBy { it.id }
                val existing = requestedEntries.values.mapNotNull { cur ->
                    if (cur.id in incomingById) null
                    else HotkeyBinding(
                        id = cur.id,
                        enabled = cur.desiredStatus !is HotkeyStatus.Disabled,
                        hotkeyText = when (val st = cur.desiredStatus) {
                            is HotkeyStatus.Registered -> st.spec.displayText
                            is HotkeyStatus.Invalid -> st.raw
                            is HotkeyStatus.Conflict -> st.spec.displayText
                            else -> ""
                        },
                        onTriggered = cur.onTriggered,
                    )
                }
                existing + bindings
            }
            applyBindingsLocked(merged)
        }
    }

    private fun applyBindingsLocked(bindings: List<HotkeyBinding>) {
        if (!Platform.isWindows()) {
            val unsup = HotkeyStatus.Unsupported("当前系统不支持 Windows 全局快捷键")
            val map = bindings.associate { it.id to unsup }
            mutableStatuses.value = map
            mutableStatus.value = map[DEFAULT_BINDING_ID] ?: unsup
            return
        }

        val nextEntries = LinkedHashMap<String, DesiredEntry>(bindings.size)
        val claimedSpecs = HashMap<Pair<Int, Int>, String>()
        for (b in bindings) {
            val winId = win32IdByBindingId.getOrPut(b.id) {
                val allocated = nextWin32Id
                nextWin32Id = (nextWin32Id + 1).coerceAtMost(0xBFFE)
                allocated
            }
            val parsedStatus: HotkeyStatus = when {
                !b.enabled || b.hotkeyText.isBlank() -> HotkeyStatus.Disabled
                else -> {
                    val spec = HotkeyParser.parse(b.hotkeyText)
                    if (spec == null) {
                        HotkeyStatus.Invalid(
                            b.hotkeyText,
                            "快捷键格式无效：请选择一个主键；普通按键必须搭配 Ctrl、Alt、Shift 或 Win",
                        )
                    } else {
                        val keyPair = spec.modifiers to spec.vkCode
                        val existingOwner = claimedSpecs.putIfAbsent(keyPair, b.id)
                        if (existingOwner != null && existingOwner != b.id) {
                            HotkeyStatus.Conflict(spec, "快捷键 ${spec.displayText} 与应用内其他热键冲突，请换一个组合键")
                        } else {
                            HotkeyStatus.Registered(spec)
                        }
                    }
                }
            }
            nextEntries[b.id] = DesiredEntry(b.id, winId, parsedStatus, b.onTriggered)
        }

        requestedEntries = nextEntries
        revision++
        val anyWantsRegister = nextEntries.values.any { it.desiredStatus is HotkeyStatus.Registered }
        if (messageThread == null && !anyWantsRegister) {
            val statusMap = nextEntries.mapValues { it.value.desiredStatus }
            mutableStatuses.value = statusMap
            mutableStatus.value = statusMap[DEFAULT_BINDING_ID] ?: HotkeyStatus.Disabled
            return
        }

        try {
            val thread = messageThread?.takeIf { it.isAlive } ?: MessageThread().also {
                messageThread = it
                it.start()
            }
            check(!thread.stopping) { "全局快捷键线程正在停止，请稍后重试" }
            check(thread.ready.await(START_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                "启动全局快捷键消息线程超时"
            }
            thread.failure?.let { throw IllegalStateException("无法启动全局快捷键线程", it) }
            check(thread.isAlive && thread.nativeThreadId != 0) { "全局快捷键消息线程已退出" }
            if (User32.INSTANCE.PostThreadMessage(thread.nativeThreadId, WM_UPDATE, WPARAM(0), LPARAM(0)) == 0) {
                val errorCode = Kernel32.INSTANCE.GetLastError()
                error("投递快捷键更新失败（Windows 错误 $errorCode）")
            }
        } catch (error: Throwable) {
            if (error is InterruptedException) Thread.currentThread().interrupt()
            messageThread?.let { requestStop(it) }
            val unsup = HotkeyStatus.Unsupported("全局快捷键服务不可用：${error.message}")
            val statusMap = nextEntries.mapValues { unsup }
            mutableStatuses.value = statusMap
            mutableStatus.value = unsup
            AppLog.w(TAG, "全局快捷键更新失败", error)
        }
    }

    override fun close() {
        val thread = synchronized(lock) {
            if (closed) return
            closed = true
            requestedEntries = LinkedHashMap()
            revision++
            val activeThread = messageThread?.takeIf { it.isAlive }
            if (activeThread != null) {
                requestStop(activeThread)
            } else {
                messageThread = null
                mutableStatus.value = HotkeyStatus.Disabled
                mutableStatuses.value = emptyMap()
            }
            activeThread
        }
        callbacks.shutdownNow()
        if (thread != null && thread !== Thread.currentThread()) {
            try {
                // 不持有 lock 等待，否则线程 finally 无法完成注销。
                thread.join(CLOSE_TIMEOUT_MS)
                if (thread.isAlive) {
                    synchronized(lock) {
                        if (thread.isAlive) {
                            mutableStatus.value = HotkeyStatus.Unsupported("全局快捷键线程关闭超时，正在等待系统释放")
                            AppLog.w(TAG, "全局快捷键消息线程未在限定时间内退出")
                        }
                    }
                }
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                AppLog.w(TAG, "等待全局快捷键线程退出时被中断", error)
            }
        }
    }

    /** 在 lock 内调用。尚未建好队列的线程会在启动后看到 stopping 并自行退出。 */
    private fun requestStop(thread: MessageThread) {
        thread.stopping = true
        if (thread.ready.count != 0L || thread.nativeThreadId == 0 || thread.failure != null) return
        runCatching {
            if (User32.INSTANCE.PostThreadMessage(thread.nativeThreadId, WM_QUIT, WPARAM(0), LPARAM(0)) == 0) {
                val errorCode = Kernel32.INSTANCE.GetLastError()
                AppLog.w(TAG, "投递全局快捷键退出消息失败（Windows 错误 $errorCode）")
            }
        }.onFailure { AppLog.w(TAG, "无法通知全局快捷键线程退出", it) }
    }

    private inner class MessageThread : Thread("MeloCap-GlobalHotkey") {
        val ready = CountDownLatch(1)
        @Volatile var nativeThreadId = 0
        @Volatile var stopping = false
        @Volatile var failure: Throwable? = null
        private val registeredByWinId = LinkedHashMap<Int, Pair<String, HotkeySpec>>()

        init {
            isDaemon = true
        }

        override fun run() {
            var user32: User32? = null
            try {
                val api = User32.INSTANCE
                user32 = api
                val message = MSG()
                nativeThreadId = Kernel32.INSTANCE.GetCurrentThreadId()
                api.PeekMessage(message, null, 0, 0, PM_NOREMOVE)
                ready.countDown()
                while (!stopping) {
                    val result = api.GetMessage(message, null, 0, 0)
                    if (result == 0) break // WM_QUIT
                    if (result == -1) {
                        val errorCode = Kernel32.INSTANCE.GetLastError()
                        error("读取全局快捷键消息失败（Windows 错误 $errorCode）")
                    }
                    synchronized(lock) {
                        if (!closed && !stopping) {
                            when (message.message) {
                                WM_UPDATE -> applyRequested(api)
                                WM_HOTKEY -> dispatchTrigger(message)
                            }
                        }
                    }
                }
            } catch (error: Throwable) {
                failure = error
                ready.countDown()
                synchronized(lock) {
                    if (!closed) {
                        val unsup = HotkeyStatus.Unsupported("全局快捷键服务不可用：${error.message}")
                        mutableStatus.value = unsup
                        mutableStatuses.value = requestedEntries.mapValues { unsup }
                    }
                }
                AppLog.w(TAG, "全局快捷键消息线程异常退出", error)
            } finally {
                ready.countDown()
                synchronized(lock) {
                    runCatching { user32?.let { unregisterAll(it) } }
                        .onFailure { AppLog.w(TAG, "退出时注销全局快捷键失败，线程退出后由系统释放", it) }
                    registeredByWinId.clear()
                    nativeThreadId = 0
                    if (messageThread === this) {
                        messageThread = null
                        if (closed) {
                            mutableStatus.value = HotkeyStatus.Disabled
                            mutableStatuses.value = emptyMap()
                        } else if (mutableStatus.value !is HotkeyStatus.Unsupported) {
                            val unsup = HotkeyStatus.Unsupported("全局快捷键消息线程已停止，请重新设置快捷键")
                            mutableStatus.value = unsup
                            mutableStatuses.value = requestedEntries.mapValues { unsup }
                        }
                    }
                }
            }
        }

        /** 由消息线程在 lock 内执行，连续更新合并为最新配置，仅增量注销/注册变更项。 */
        private fun applyRequested(user32: User32) {
            val desiredByWinId = requestedEntries.values.associateBy { it.win32Id }

            // 1. 先注销已删除或键位变更的绑定，避免同组热键互换时假冲突
            val toUnregister = registeredByWinId.entries.filter { (winId, pair) ->
                val targetSpec = (desiredByWinId[winId]?.desiredStatus as? HotkeyStatus.Registered)?.spec
                targetSpec == null || targetSpec != pair.second
            }.map { it.key }
            for (winId in toUnregister) {
                unregisterOne(user32, winId)
            }

            // 2. 逐条应用目标状态
            val nextStatuses = LinkedHashMap<String, HotkeyStatus>(requestedEntries.size)
            for (entry in requestedEntries.values) {
                val spec = (entry.desiredStatus as? HotkeyStatus.Registered)?.spec
                if (spec == null) {
                    nextStatuses[entry.id] = entry.desiredStatus
                    continue
                }
                val already = registeredByWinId[entry.win32Id]?.second
                if (already == spec) {
                    nextStatuses[entry.id] = HotkeyStatus.Registered(spec)
                    continue
                }
                if (user32.RegisterHotKey(null, entry.win32Id, spec.modifiers or MOD_NOREPEAT, spec.vkCode)) {
                    registeredByWinId[entry.win32Id] = entry.id to spec
                    nextStatuses[entry.id] = HotkeyStatus.Registered(spec)
                    AppLog.i(TAG, "全局快捷键 [${entry.id}] 已生效：${spec.displayText}")
                } else {
                    val errorCode = Kernel32.INSTANCE.GetLastError()
                    val reason = if (errorCode == ERROR_HOTKEY_ALREADY_REGISTERED) {
                        "快捷键 ${spec.displayText} 已被其他程序占用（如 NVIDIA App / 录屏软件），请换一个组合键"
                    } else {
                        "无法注册快捷键 ${spec.displayText}（Windows 错误 $errorCode），请换一个组合键"
                    }
                    nextStatuses[entry.id] = HotkeyStatus.Conflict(spec, reason)
                    AppLog.w(TAG, reason)
                }
            }
            mutableStatuses.value = nextStatuses
            mutableStatus.value = nextStatuses[DEFAULT_BINDING_ID] ?: HotkeyStatus.Disabled
        }

        private fun unregisterOne(user32: User32, winId: Int) {
            val existing = registeredByWinId.remove(winId) ?: return
            if (!user32.UnregisterHotKey(null, winId)) {
                val errorCode = Kernel32.INSTANCE.GetLastError()
                AppLog.w(TAG, "注销快捷键 ${existing.second.displayText} 失败（Windows 错误 $errorCode）")
            }
        }

        private fun unregisterAll(user32: User32) {
            registeredByWinId.keys.toList().forEach { unregisterOne(user32, it) }
        }

        private fun dispatchTrigger(message: MSG) {
            val winId = message.wParam.toInt()
            val reg = registeredByWinId[winId] ?: return
            val (bindingId, spec) = reg
            val entry = requestedEntries[bindingId] ?: return
            if ((entry.desiredStatus as? HotkeyStatus.Registered)?.spec != spec) return
            val payload = message.lParam.toLong()
            if ((payload and HOTKEY_MODIFIER_MASK.toLong()).toInt() != spec.modifiers ||
                ((payload ushr 16) and 0xFFFF).toInt() != spec.vkCode
            ) return
            val eventRevision = revision
            val callback = entry.onTriggered
            callbacks.execute {
                val active = synchronized(lock) {
                    !closed && !stopping && messageThread === this && revision == eventRevision &&
                        (mutableStatuses.value[bindingId] as? HotkeyStatus.Registered)?.spec == spec
                }
                if (active) {
                    runCatching { callback() }
                        .onFailure { AppLog.w(TAG, "全局快捷键 [$bindingId] 回调执行失败", it) }
                }
            }
        }
    }

    companion object {
        const val DEFAULT_BINDING_ID = "replay"
        private const val TAG = "GlobalHotkeyManager"
        private const val HOTKEY_ID = 0x4D43
        private const val WM_HOTKEY = 0x0312
        private const val WM_UPDATE = 0x8001 // WM_APP + 1
        private const val WM_QUIT = 0x0012
        private const val PM_NOREMOVE = 0x0000
        private const val ERROR_HOTKEY_ALREADY_REGISTERED = 1409
        private const val START_TIMEOUT_MS = 2_000L
        private const val CLOSE_TIMEOUT_MS = 1_000L
    }
}
