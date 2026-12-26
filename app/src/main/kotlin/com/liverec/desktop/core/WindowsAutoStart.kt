package com.liverec.desktop.core

import com.sun.jna.Platform
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import java.io.File

/**
 * Windows 当前用户开机自启动管理（写入 `HKCU\Software\Microsoft\Windows\CurrentVersion\Run`）。
 *
 * - 无需管理员权限（与 Inno Setup `PrivilegesRequired=lowest` 完全一致）；
 * - 仅在安装包/便携包生成的原生可执行程序（`jpackage.app-path` 指向 `.exe` 且非 `java.exe`/`javaw.exe`）下允许写入，
 *   防止开发调试期间把临时 JAR 或脚本写进用户的真实注册表；
 * - 启动参数固定追加 `--minimized`，开机后静默驻留 Windows 系统托盘。
 */
object WindowsAutoStart {

    private const val TAG = "WindowsAutoStart"

    const val RUN_REGISTRY_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    const val VALUE_NAME = "MeloCap"
    const val MINIMIZED_ARG = "--minimized"

    sealed interface Availability {
        data class Supported(val exePath: String) : Availability
        data class Unsupported(val reason: String) : Availability
    }

    internal interface RegistryBackend {
        fun readValue(keyPath: String, valueName: String): String?
        fun writeValue(keyPath: String, valueName: String, value: String)
        fun deleteValue(keyPath: String, valueName: String)
    }

    private object Win32RegistryBackend : RegistryBackend {
        private val root = WinReg.HKEY_CURRENT_USER

        override fun readValue(keyPath: String, valueName: String): String? {
            if (!Platform.isWindows()) return null
            return if (Advapi32Util.registryValueExists(root, keyPath, valueName)) {
                Advapi32Util.registryGetStringValue(root, keyPath, valueName)
            } else {
                null
            }
        }

        override fun writeValue(keyPath: String, valueName: String, value: String) {
            if (!Platform.isWindows()) return
            if (!Advapi32Util.registryKeyExists(root, keyPath)) {
                Advapi32Util.registryCreateKey(root, keyPath)
            }
            Advapi32Util.registrySetStringValue(root, keyPath, valueName, value)
        }

        override fun deleteValue(keyPath: String, valueName: String) {
            if (!Platform.isWindows()) return
            if (Advapi32Util.registryValueExists(root, keyPath, valueName)) {
                Advapi32Util.registryDeleteValue(root, keyPath, valueName)
            }
        }
    }

    fun availability(): Availability = resolvePackagedExecutable()

    internal fun resolvePackagedExecutable(
        appPathProperty: String? = System.getProperty("jpackage.app-path"),
        isWindows: Boolean = Platform.isWindows(),
    ): Availability {
        if (!isWindows) {
            return Availability.Unsupported("仅 Windows 桌面端支持开机自启动")
        }
        val raw = appPathProperty?.trim().orEmpty()
        if (raw.isEmpty()) {
            return Availability.Unsupported("当前为开发/脚本调试运行，仅安装包版 MeloCap.exe 支持开机自启动")
        }
        val file = File(raw)
        if (!file.isFile) {
            return Availability.Unsupported("未找到可执行程序文件：$raw")
        }
        val lowerName = file.name.lowercase()
        if (!lowerName.endsWith(".exe") || lowerName == "java.exe" || lowerName == "javaw.exe") {
            return Availability.Unsupported("当前启动载体不是打包版 MeloCap.exe")
        }
        val resolvedPath = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
        return Availability.Supported(resolvedPath)
    }

    internal fun formatRunCommand(exePath: String): String =
        "\"${exePath.trim()}\" $MINIMIZED_ARG"

    internal fun parseRunExecutable(commandLine: String?): String? {
        val trimmed = commandLine?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return if (trimmed.startsWith("\"")) {
            val endQuote = trimmed.indexOf('"', startIndex = 1)
            if (endQuote > 1) trimmed.substring(1, endQuote).trim().takeIf { it.isNotEmpty() } else null
        } else {
            trimmed.substringBefore(' ').trim().takeIf { it.isNotEmpty() }
        }
    }

    fun hasMinimizedArg(args: Array<String>): Boolean =
        args.any { it.equals(MINIMIZED_ARG, ignoreCase = true) }

    fun isEnabled(): Boolean = isEnabled(Win32RegistryBackend)

    internal fun isEnabled(backend: RegistryBackend): Boolean = runCatching {
        !backend.readValue(RUN_REGISTRY_KEY, VALUE_NAME).isNullOrBlank()
    }.getOrDefault(false)

    fun setEnabled(enabled: Boolean): Result<Boolean> =
        setEnabled(enabled = enabled, availability = availability(), backend = Win32RegistryBackend)

    internal fun setEnabled(
        enabled: Boolean,
        availability: Availability,
        backend: RegistryBackend,
    ): Result<Boolean> = runCatching {
        val supported = when (availability) {
            is Availability.Supported -> availability
            is Availability.Unsupported -> throw IllegalStateException(availability.reason)
        }
        if (enabled) {
            val cmd = formatRunCommand(supported.exePath)
            backend.writeValue(RUN_REGISTRY_KEY, VALUE_NAME, cmd)
            AppLog.i(TAG, "已开启开机自启动：$cmd")
            true
        } else {
            backend.deleteValue(RUN_REGISTRY_KEY, VALUE_NAME)
            AppLog.i(TAG, "已关闭开机自启动")
            false
        }
    }.onFailure { e ->
        AppLog.w(TAG, "更新开机自启动注册表失败（enabled=$enabled）：${e.message}", e)
    }

    /**
     * 启动时核对本机开机自启注册表与当前配置：
     * 仅在打包版 `MeloCap.exe` 运行时操作注册表，避免开发模式改动用户已安装版本的自启项；
     * 若软件更换了安装目录且配置开启了自启，自动修正注册表路径。
     */
    fun syncWithConfig(enabled: Boolean) {
        syncWithConfig(enabled = enabled, availability = availability(), backend = Win32RegistryBackend)
    }

    internal fun syncWithConfig(
        enabled: Boolean,
        availability: Availability,
        backend: RegistryBackend,
    ) {
        val supported = availability as? Availability.Supported ?: return
        runCatching {
            val current = backend.readValue(RUN_REGISTRY_KEY, VALUE_NAME)
            if (enabled) {
                val expected = formatRunCommand(supported.exePath)
                if (current != expected) {
                    backend.writeValue(RUN_REGISTRY_KEY, VALUE_NAME, expected)
                    AppLog.i(TAG, "已同步开机自启动路径：$expected")
                }
            } else if (!current.isNullOrBlank()) {
                backend.deleteValue(RUN_REGISTRY_KEY, VALUE_NAME)
                AppLog.i(TAG, "启动核对：已清理未启用的开机自启动注册表项")
            }
        }.onFailure { e ->
            AppLog.w(TAG, "启动同步开机自启动注册表失败：${e.message}")
        }
    }
}
