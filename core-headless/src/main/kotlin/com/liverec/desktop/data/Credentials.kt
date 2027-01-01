package com.liverec.desktop.data

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.platform.PlatformId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File

/**
 * 各平台的登录凭据（例如 B站 的 SESSDATA / 抖音 Cookie 等）。
 *
 * 独立存放在用户目录的私有 credentials.json，不与监控列表混杂，防止导出配置时意外泄露。
 */
object Credentials {

    private const val FILE_NAME = "credentials.json"

    private val initLock = Any()

    @Volatile
    private var store: CredentialStore? = null

    /**
     * 供轻后台 `:daemon-headless` 挂载纯内存 Cookie 保管库使用；非空时优先于磁盘 `credentials.json`，
     * 避免后台进程读写或残留桌面端磁盘凭据。
     */
    @Volatile
    var inMemoryOverrideProvider: ((PlatformId) -> String?)? = null

    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    fun init(configFile: File? = null) {
        if (store != null) return
        synchronized(initLock) {
            if (store != null) return
            val target = configFile ?: run {
                val userHome = System.getProperty("user.home") ?: "."
                val dir = File(userHome, ".liverec").apply { mkdirs() }
                File(dir, FILE_NAME)
            }
            store = CredentialStore(target).also {
                it.load()
                if (it.hasAny()) AppLog.i(TAG, "载入 ${it.size()} 个平台的登录凭据")
            }
        }
    }

    fun initForTest(configFile: File) {
        synchronized(initLock) {
            val next = CredentialStore(configFile)
            next.load()
            store = next
            _revision.value += 1
        }
    }

    fun resetForTest() {
        synchronized(initLock) {
            store = null
            inMemoryOverrideProvider = null
            _revision.value += 1
        }
    }

    fun cookieFor(platform: PlatformId): String? =
        inMemoryOverrideProvider?.invoke(platform) ?: store?.cookieFor(platform)

    fun has(platform: PlatformId): Boolean = !cookieFor(platform).isNullOrBlank()

    fun set(platform: PlatformId, raw: String) {
        val current = store ?: return
        if (!current.set(platform, raw)) return
        AppLog.i(TAG, "已保存 ${platform.displayName} 的登录凭据")
        _revision.value += 1
    }

    fun clear(platform: PlatformId) {
        val current = store ?: return
        if (!current.clear(platform)) return
        AppLog.i(TAG, "已清除 ${platform.displayName} 的登录凭据")
        _revision.value += 1
    }

    fun maskedFor(platform: PlatformId): String? = cookieFor(platform)?.let(::masked)

    /** AI 分析用的 API Key。与平台 Cookie 分开存，但同一个文件。 */
    fun aiKey(): String? = store?.aiKey()

    /** 按配置 id 取 Key。每套配置各自一把。 */
    fun aiKeyFor(profileId: String): String? = store?.aiKeyFor(profileId)

    fun setAiKey(raw: String) {
        val current = store ?: return
        if (!current.setAiKey(raw)) return
        AppLog.i(TAG, "已保存 AI API Key")
        _revision.value += 1
    }

    fun setAiKeyFor(profileId: String, raw: String) {
        val current = store ?: return
        if (!current.setAiKeyFor(profileId, raw)) return
        AppLog.i(TAG, "已保存配置的 AI API Key")
        _revision.value += 1
    }

    fun clearAiKeyFor(profileId: String) {
        val current = store ?: return
        if (!current.setAiKeyFor(profileId, "")) return
        _revision.value += 1
    }
}

fun masked(cookie: String): String {
    val value = cookie.substringAfter('=', cookie)
    return if (value.length <= 4) MASK else MASK + value.takeLast(4)
}

fun sanitizeHttpCookieHeader(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val sb = StringBuilder(trimmed.length)
    var i = 0
    while (i < trimmed.length) {
        val cp = trimmed.codePointAt(i)
        val charCount = Character.charCount(cp)
        when {
            cp == '\r'.code || cp == '\n'.code -> {
                // 多行粘贴 Cookie 时将换行合并为分隔空格，避免 OkHttp Headers.checkValue 抛 IllegalArgumentException
                if (sb.isNotEmpty() && sb[sb.length - 1] != ' ') sb.append(' ')
            }
            cp == '\t'.code -> sb.append('\t')
            cp < 0x20 || cp == 0x7F -> {
                // 丢弃不可见控制字符
            }
            cp <= 0x7E -> sb.append(cp.toChar())
            else -> {
                val utf8 = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8)
                for (b in utf8) {
                    val v = b.toInt() and 0xFF
                    sb.append('%')
                    sb.append(HEX_UPPER[v ushr 4])
                    sb.append(HEX_UPPER[v and 0x0F])
                }
            }
        }
        i += charCount
    }
    return sb.toString().trim().takeIf { it.isNotEmpty() }
}

private val HEX_UPPER = charArrayOf(
    '0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'A', 'B', 'C', 'D', 'E', 'F',
)

fun normalizeCookie(platform: PlatformId, raw: String): String? {
    val text = sanitizeHttpCookieHeader(raw) ?: return null
    if (text.contains('=')) return text
    val field = when (platform) {
        PlatformId.BILIBILI -> "SESSDATA"
        else -> return text
    }
    return "$field=$text"
}

class CredentialStore(private val file: File) {

    private val stateLock = Any()

    @Volatile
    private var cookies: Map<PlatformId, String> = emptyMap()

    @Volatile
    private var aiKeyValue: String = ""

    /** 按配置 id 存的 Key。旧版单套 [aiKeyValue] 作为兼容保留。 */
    @Volatile
    private var aiKeysByProfile: Map<String, String> = emptyMap()

    fun aiKey(): String? = synchronized(stateLock) { aiKeyValue.takeIf { it.isNotBlank() } }

    fun aiKeyFor(profileId: String): String? = synchronized(stateLock) {
        aiKeysByProfile[profileId]?.takeIf { it.isNotBlank() }
            ?: aiKeyValue.takeIf { profileId.isBlank() && it.isNotBlank() }
    }

    fun setAiKey(raw: String): Boolean = synchronized(stateLock) {
        val cleaned = raw.trim()
        if (aiKeyValue == cleaned) return false
        aiKeyValue = cleaned
        writeToDisk()
        return true
    }

    fun setAiKeyFor(profileId: String, raw: String): Boolean = synchronized(stateLock) {
        if (profileId.isBlank()) return setAiKey(raw)
        val cleaned = raw.trim()
        val next = if (cleaned.isEmpty()) {
            aiKeysByProfile - profileId
        } else {
            aiKeysByProfile + (profileId to cleaned)
        }
        if (next == aiKeysByProfile) return false
        aiKeysByProfile = next
        writeToDisk()
        return true
    }

    fun cookieFor(platform: PlatformId): String? = synchronized(stateLock) { cookies[platform] }

    fun has(platform: PlatformId): Boolean = synchronized(stateLock) { cookies.containsKey(platform) }

    fun hasAny(): Boolean = synchronized(stateLock) { cookies.isNotEmpty() }

    fun size(): Int = synchronized(stateLock) { cookies.size }

    fun set(platform: PlatformId, raw: String): Boolean = synchronized(stateLock) {
        val normalized = normalizeCookie(platform, raw) ?: return clear(platform)
        if (cookies[platform] == normalized) return false
        cookies = cookies + (platform to normalized)
        writeToDisk()
        return true
    }

    fun clear(platform: PlatformId): Boolean = synchronized(stateLock) {
        if (!cookies.containsKey(platform)) return false
        cookies = cookies - platform
        writeToDisk()
        return true
    }

    fun load() = synchronized(stateLock) {
        if (!file.exists()) return@synchronized
        try {
            val root = JSONObject(file.readText())
            aiKeyValue = root.optString("aiApiKey").trim()
            val keyMap = root.optJSONObject("aiKeys")
            aiKeysByProfile = buildMap {
                if (keyMap != null) {
                    keyMap.keys().forEach { id ->
                        val value = keyMap.optString(id).trim()
                        if (value.isNotEmpty()) put(id, value)
                    }
                }
            }
            val map = root.optJSONObject("cookies") ?: JSONObject()
            cookies = buildMap {
                map.keys().forEach { key ->
                    val platform = PlatformId.fromKey(key) ?: return@forEach
                    val value = normalizeCookie(platform, map.optString(key)) ?: return@forEach
                    put(platform, value)
                }
            }
        } catch (e: java.io.IOException) {
            AppLog.w(TAG, "读取登录凭据失败（保留原文件不删除）：${e.message}")
        } catch (e: org.json.JSONException) {
            AppLog.e(TAG, "登录凭据文件损坏，已丢弃（重新粘贴即可）：${e.message}")
            cookies = emptyMap()
            aiKeyValue = ""
            aiKeysByProfile = emptyMap()
            runCatching { file.delete() }
        } catch (e: Exception) {
            AppLog.w(TAG, "加载登录凭据遇到异常（保留原文件）：${e.message}")
        }
    }

    private fun writeToDisk() {
        try {
            val json = JSONObject().apply {
                put("version", SCHEMA_VERSION)
                if (aiKeyValue.isNotBlank()) put("aiApiKey", aiKeyValue)
                if (aiKeysByProfile.isNotEmpty()) {
                    put(
                        "aiKeys",
                        JSONObject().apply {
                            aiKeysByProfile.entries.sortedBy { it.key }
                                .forEach { (id, value) -> put(id, value) }
                        },
                    )
                }
                put(
                    "cookies",
                    JSONObject().apply {
                        cookies.entries.sortedBy { it.key.key }
                            .forEach { (platform, cookie) -> put(platform.key, cookie) }
                    },
                )
            }
            AtomicFiles.writeTextAtomic(file, json.toString(2), sync = true)
        } catch (e: Exception) {
            AppLog.e(TAG, "保存登录凭据失败：${e.message}", e)
        }
    }

    private companion object {
        const val SCHEMA_VERSION = 1
    }
}

private const val MASK = "••••"
private const val TAG = "Credentials"
