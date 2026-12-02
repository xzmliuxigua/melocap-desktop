package com.liverec.desktop.sniffer

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.win32.W32APIOptions
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class ProxySnapshot(
    val enabled: Boolean,
    val server: String?,
    val overrideList: String?,
)

data class UpstreamProxy(
    val host: String,
    val port: Int,
    val bypassPatterns: List<String> = emptyList(),
) {
    val displayAddress: String get() = "$host:$port"

    fun shouldBypass(rawHost: String): Boolean {
        val hostLower = rawHost.trim().trim('[', ']').lowercase(Locale.ROOT)
        if (hostLower.isEmpty()) return true
        if (hostLower == "localhost" || hostLower == "::1" || hostLower.startsWith("127.")) return true
        for (rawPattern in bypassPatterns) {
            val pattern = rawPattern.trim().lowercase(Locale.ROOT)
            if (pattern.isEmpty()) continue
            if (pattern == "<local>") {
                if (!hostLower.contains('.')) return true
                continue
            }
            if (wildcardMatch(hostLower, pattern)) return true
        }
        return false
    }

    companion object {
        private fun wildcardMatch(text: String, pattern: String): Boolean {
            if (!pattern.contains('*')) return text == pattern
            val regex = buildString {
                append('^')
                for (ch in pattern) {
                    when (ch) {
                        '*' -> append(".*")
                        '.', '+', '?', '^', '$', '(', ')', '[', ']', '{', '}', '|', '\\' -> {
                            append('\\')
                            append(ch)
                        }
                        else -> append(ch)
                    }
                }
                append('$')
            }
            return Regex(regex).matches(text)
        }
    }
}

interface SystemProxyBackend {
    fun readSnapshot(): ProxySnapshot
    fun applySnapshot(snapshot: ProxySnapshot)
}

object JnaWindowsProxyBackend : SystemProxyBackend {
    private const val TAG = "WindowsSystemProxy"
    private const val INTERNET_SETTINGS_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings"
    private const val INTERNET_OPTION_REFRESH = 37
    private const val INTERNET_OPTION_SETTINGS_CHANGED = 39

    private interface WinInetLib : Library {
        fun InternetSetOptionW(
            hInternet: Pointer?,
            dwOption: Int,
            lpBuffer: Pointer?,
            dwBufferLength: Int,
        ): Boolean
    }

    private val winInet: WinInetLib? by lazy {
        if (!Platform.isWindows()) null
        else runCatching {
            Native.load("wininet", WinInetLib::class.java, W32APIOptions.UNICODE_OPTIONS)
        }.getOrNull()
    }

    override fun readSnapshot(): ProxySnapshot {
        if (!Platform.isWindows()) return ProxySnapshot(false, null, null)
        val root = WinReg.HKEY_CURRENT_USER
        val enabled = runCatching {
            if (Advapi32Util.registryValueExists(root, INTERNET_SETTINGS_KEY, "ProxyEnable")) {
                Advapi32Util.registryGetIntValue(root, INTERNET_SETTINGS_KEY, "ProxyEnable") != 0
            } else false
        }.getOrDefault(false)
        val server = runCatching {
            if (Advapi32Util.registryValueExists(root, INTERNET_SETTINGS_KEY, "ProxyServer")) {
                Advapi32Util.registryGetStringValue(root, INTERNET_SETTINGS_KEY, "ProxyServer")
                    .takeIf { it.isNotBlank() }
            } else null
        }.getOrNull()
        val overrideList = runCatching {
            if (Advapi32Util.registryValueExists(root, INTERNET_SETTINGS_KEY, "ProxyOverride")) {
                Advapi32Util.registryGetStringValue(root, INTERNET_SETTINGS_KEY, "ProxyOverride")
                    .takeIf { it.isNotBlank() }
            } else null
        }.getOrNull()
        return ProxySnapshot(enabled = enabled, server = server, overrideList = overrideList)
    }

    override fun applySnapshot(snapshot: ProxySnapshot) {
        if (!Platform.isWindows()) return
        val root = WinReg.HKEY_CURRENT_USER
        Advapi32Util.registrySetIntValue(
            root,
            INTERNET_SETTINGS_KEY,
            "ProxyEnable",
            if (snapshot.enabled) 1 else 0,
        )
        if (snapshot.server.isNullOrBlank()) {
            if (Advapi32Util.registryValueExists(root, INTERNET_SETTINGS_KEY, "ProxyServer")) {
                runCatching { Advapi32Util.registryDeleteValue(root, INTERNET_SETTINGS_KEY, "ProxyServer") }
            }
        } else {
            Advapi32Util.registrySetStringValue(root, INTERNET_SETTINGS_KEY, "ProxyServer", snapshot.server)
        }
        if (snapshot.overrideList.isNullOrBlank()) {
            if (Advapi32Util.registryValueExists(root, INTERNET_SETTINGS_KEY, "ProxyOverride")) {
                runCatching { Advapi32Util.registryDeleteValue(root, INTERNET_SETTINGS_KEY, "ProxyOverride") }
            }
        } else {
            Advapi32Util.registrySetStringValue(root, INTERNET_SETTINGS_KEY, "ProxyOverride", snapshot.overrideList)
        }
        notifyInternetSettingsChanged()
    }

    private fun notifyInternetSettingsChanged() {
        runCatching {
            val lib = winInet ?: return
            lib.InternetSetOptionW(null, INTERNET_OPTION_SETTINGS_CHANGED, null, 0)
            lib.InternetSetOptionW(null, INTERNET_OPTION_REFRESH, null, 0)
        }.onFailure { e ->
            AppLog.w(TAG, "刷新 WinINet 代理通知失败：${e.message}")
        }
    }
}

/**
 * Windows 系统代理托管与四重防断网恢复器：
 * - 开启监听前先将原代理配置原子备份到 `~/.liverec/channels_proxy_backup.json`；
 * - 若原系统已有 Clash/VPN 等本地代理，自动解析为上游级联目标，保证其他软件不断网；
 * - 停止监听、窗口关闭、程序退出以及下次启动崩溃恢复均自动还原原代理并删除备份。
 */
class WindowsSystemProxyManager(
    private val backupFile: File = defaultBackupFile(),
    private val backend: SystemProxyBackend = JnaWindowsProxyBackend,
) {
    private val lock = Any()

    /** 返回开启监听前的原始系统代理快照（若已存在备份文件则优先读备份，避免二次重启串连到旧监听端口）。 */
    fun peekOriginalSnapshot(): ProxySnapshot = synchronized(lock) {
        if (backupFile.isFile) {
            readBackupFile() ?: backend.readSnapshot()
        } else {
            backend.readSnapshot()
        }
    }

    fun enableLocalProxy(port: Int): UpstreamProxy? = synchronized(lock) {
        val original = if (backupFile.isFile) {
            readBackupFile() ?: backend.readSnapshot()
        } else {
            backend.readSnapshot().also { writeBackupFile(it) }
        }
        val mergedOverride = mergeOverrideList(original.overrideList)
        backend.applySnapshot(
            ProxySnapshot(
                enabled = true,
                server = "127.0.0.1:$port",
                overrideList = mergedOverride,
            ),
        )
        AppLog.i(TAG, "已托管系统代理至 127.0.0.1:$port（已备份原代理配置）")
        parseUpstream(original, selfPort = port)
    }

    fun restoreBackupIfPresent(): Boolean = synchronized(lock) {
        if (!backupFile.isFile) return@synchronized false
        val original = readBackupFile()
        if (original != null) {
            runCatching {
                backend.applySnapshot(original)
                AppLog.i(
                    TAG,
                    "已还原 Windows 系统代理（enabled=${original.enabled}, server=${original.server ?: "无"}）",
                )
            }.onFailure { e ->
                AppLog.w(TAG, "还原系统代理失败：${e.message}")
                return@synchronized false
            }
        } else {
            // 备份文件损坏时兜底检查：若当前系统代理指向本地回环地址，则强制关闭以免残留死代理断网
            val current = runCatching { backend.readSnapshot() }.getOrNull()
            val server = current?.server?.trim().orEmpty()
            val looksLocalLoopback = server.startsWith("127.0.0.1:", ignoreCase = true) ||
                server.startsWith("http://127.0.0.1:", ignoreCase = true)
            if (current != null && current.enabled && looksLocalLoopback) {
                runCatching {
                    backend.applySnapshot(ProxySnapshot(enabled = false, server = null, overrideList = current.overrideList))
                    AppLog.w(TAG, "代理备份文件已损坏，检测到本机回环残留代理 ($server)，已自动关闭系统代理兜底防断网")
                }.onFailure { e ->
                    AppLog.w(TAG, "损坏备份兜底清理代理失败：${e.message}")
                    return@synchronized false
                }
            }
        }
        runCatching { backupFile.delete() }
        true
    }

    private fun writeBackupFile(snapshot: ProxySnapshot) {
        val json = JSONObject().apply {
            put("version", 1)
            put("enabled", snapshot.enabled)
            if (snapshot.server != null) put("server", snapshot.server)
            if (snapshot.overrideList != null) put("overrideList", snapshot.overrideList)
        }.toString(2)
        AtomicFiles.writeTextAtomic(backupFile, json, sync = true)
    }

    private fun readBackupFile(): ProxySnapshot? = runCatching {
        val obj = JSONObject(backupFile.readText(Charsets.UTF_8))
        ProxySnapshot(
            enabled = obj.optBoolean("enabled", false),
            server = if (obj.has("server") && !obj.isNull("server")) obj.optString("server").takeIf { it.isNotBlank() } else null,
            overrideList = if (obj.has("overrideList") && !obj.isNull("overrideList")) obj.optString("overrideList").takeIf { it.isNotBlank() } else null,
        )
    }.getOrNull()

    companion object {
        private const val TAG = "WindowsSystemProxy"
        const val BACKUP_FILE_NAME = "channels_proxy_backup.json"
        private const val DEFAULT_OVERRIDE = "localhost;127.*;10.*;172.16.*;192.168.*;<local>"

        fun defaultBackupFile(): File {
            val home = System.getProperty("user.home") ?: "."
            return File(File(home, ".liverec"), BACKUP_FILE_NAME)
        }

        fun mergeOverrideList(existing: String?): String {
            if (existing.isNullOrBlank()) return DEFAULT_OVERRIDE
            val tokens = existing.split(';')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toMutableList()
            for (req in listOf("localhost", "127.*", "<local>")) {
                if (tokens.none { it.equals(req, ignoreCase = true) }) {
                    tokens.add(req)
                }
            }
            return tokens.joinToString(";")
        }

        fun parseUpstream(snapshot: ProxySnapshot, selfPort: Int): UpstreamProxy? {
            if (!snapshot.enabled) return null
            val raw = snapshot.server?.trim().orEmpty()
            if (raw.isEmpty()) return null

            val candidate = if (raw.contains('=')) {
                val map = raw.split(';')
                    .mapNotNull { part ->
                        val idx = part.indexOf('=')
                        if (idx <= 0) null
                        else part.substring(0, idx).trim().lowercase(Locale.ROOT) to part.substring(idx + 1).trim()
                    }
                    .toMap()
                map["https"] ?: map["http"] ?: return null
            } else {
                raw
            }

            val stripped = candidate
                .removePrefix("https://")
                .removePrefix("http://")
                .substringBefore('/')
                .trim()
            val colon = stripped.lastIndexOf(':')
            if (colon <= 0 || colon >= stripped.lastIndex) return null
            val host = stripped.substring(0, colon).trim().trim('[', ']')
            val port = stripped.substring(colon + 1).trim().toIntOrNull() ?: return null
            if (host.isEmpty() || port !in 1..65535) return null
            if ((host == "127.0.0.1" || host.equals("localhost", ignoreCase = true)) && port == selfPort) {
                return null
            }
            val bypass = snapshot.overrideList
                ?.split(';')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?: emptyList()
            return UpstreamProxy(host = host, port = port, bypassPatterns = bypass)
        }
    }
}
