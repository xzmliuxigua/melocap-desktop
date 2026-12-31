package com.liverec.daemon

import com.liverec.desktop.data.sanitizeHttpCookieHeader
import com.liverec.desktop.platform.PlatformId
import java.util.concurrent.ConcurrentHashMap

/**
 * 轻后台纯内存 Cookie 保管库（安全边界）：
 * - 绝不写入 `daemon.json`、配置快照或日志；
 * - `GET /v1/monitor/config` 一律返回 [MASK] (`"***"`)；
 * - `PUT /v1/monitor/config` 收到 [MASK] 时保留既有 Cookie，收到空串或 `clearCookies=true` 时清除；
 * - 桌面端重开接管后立即调用 [clearAll] 清空后台残留敏感 Cookie。
 */
internal object DaemonCookieVault {
    const val MASK = "***"

    private val cookies = ConcurrentHashMap<PlatformId, String>()

    fun cookieFor(platform: PlatformId): String? = cookies[platform]

    fun hasAny(): Boolean = cookies.isNotEmpty()

    fun maskedSnapshot(): Map<String, String> = buildMap {
        cookies.entries.sortedBy { it.key.key }.forEach { (platform, value) ->
            if (value.isNotBlank()) put(platform.key, MASK)
        }
    }

    /**
     * 按脱敏规则合并平台 Cookie：
     * - `clearCookies == true`：先全部清空；
     * - 某平台值等于 `"***"`：保留既有 Cookie（若无则忽略）；
     * - 某平台值为空/空白：删除该平台 Cookie；
     * - 其他值：经 `sanitizeHttpCookieHeader` 清洗后存入内存，非法则忽略并移除。
     */
    fun applyUpdate(incoming: Map<String, String>?, clearCookies: Boolean) {
        if (clearCookies) {
            cookies.clear()
        }
        if (incoming == null) return
        for ((platformKey, rawValue) in incoming) {
            val platform = PlatformId.fromKey(platformKey.trim().lowercase()) ?: continue
            val trimmed = rawValue.trim()
            when {
                trimmed == MASK -> Unit // 保留既有 Cookie
                trimmed.isEmpty() -> cookies.remove(platform)
                else -> {
                    val clean = sanitizeHttpCookieHeader(trimmed)
                    if (clean.isNullOrBlank()) {
                        cookies.remove(platform)
                    } else {
                        cookies[platform] = clean
                    }
                }
            }
        }
    }

    fun clearAll() {
        cookies.clear()
    }
}
