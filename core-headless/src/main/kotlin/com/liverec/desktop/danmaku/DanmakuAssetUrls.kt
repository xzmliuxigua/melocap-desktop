package com.liverec.desktop.danmaku

import com.liverec.desktop.recorder.RecordingStorage
import java.io.File
import java.net.URI
import java.util.Locale

/**
 * 纯 JVM 弹幕资源 URL 规范化、官方图床白名单与缓存目录工具（无 Compose / Skia 依赖）。
 * 供 `:core-headless` 协议解析、`BilibiliAvatarResolver` 与 `:app` `EmoteImages` 共同复用。
 */
object DanmakuAssetUrls {

    const val DANMAKU_CACHE_ROOT_DIR_NAME = "LiveRecDanmakuCache"
    const val MAX_CHAT_AVATAR_URLS = 512

    val BILIBILI_ASSET_HOSTS: Set<String> = setOf("hdslb.com", "biliimg.com", "bilivideo.com")

    val CHAT_AVATAR_HOSTS: Set<String> = setOf(
        "hdslb.com", "biliimg.com", "bilivideo.com",
        "douyinpic.com", "byteimg.com", "pstatp.com", "ibytedtos.com", "snssdk.com",
        "douyucdn.cn",
        "kwimgs.com", "yximgs.com", "kuaishou.com",
    )

    /** 弹幕头像等外部静态图缓存根目录：默认位于录制目录同级 `LiveRecDanmakuCache`，不占 C 盘也不混入录制目录。 */
    fun danmakuCacheRoot(recordingsRoot: File = RecordingStorage.root()): File {
        val abs = recordingsRoot.absoluteFile
        return File(abs.parentFile ?: abs, DANMAKU_CACHE_ROOT_DIR_NAME)
    }

    fun normalizeUrl(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return ""
        return when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            else -> ""
        }
    }

    fun isAllowedBilibiliAssetUrl(rawUrl: String): Boolean {
        val normalized = normalizeUrl(rawUrl)
        if (normalized.isEmpty()) return false
        return isAllowedHostUrl(normalized, BILIBILI_ASSET_HOSTS)
    }

    fun normalizeGiftIconUrl(rawUrl: String): String? =
        normalizeHostAllowlistedUrl(rawUrl, BILIBILI_ASSET_HOSTS)

    fun normalizeAvatarUrl(rawUrl: String): String? = normalizeGiftIconUrl(rawUrl)

    fun normalizeChatAvatarUrl(rawUrl: String): String? =
        normalizeHostAllowlistedUrl(rawUrl, CHAT_AVATAR_HOSTS)

    fun normalizeHostAllowlistedUrl(rawUrl: String, allowedHosts: Set<String>): String? {
        val normalized = normalizeUrl(rawUrl)
        if (normalized.isEmpty()) return null
        val parsed = try {
            URI(normalized)
        } catch (_: Exception) {
            return null
        }
        if (parsed.rawUserInfo != null) return null
        val host = parsed.host?.lowercase(Locale.ROOT) ?: return null
        if (allowedHosts.none { host == it || host.endsWith(".$it") }) return null
        val candidate = when {
            parsed.scheme.equals("https", ignoreCase = true) -> normalized
            parsed.scheme.equals("http", ignoreCase = true) -> {
                val port = if (parsed.port == -1) "" else ":${parsed.port}"
                buildString {
                    append("https://").append(host).append(port)
                    append(parsed.rawPath.orEmpty())
                    parsed.rawQuery?.let { append('?').append(it) }
                    parsed.rawFragment?.let { append('#').append(it) }
                }
            }
            else -> return null
        }
        if (!isAllowedHostUrl(candidate, allowedHosts)) return null
        return canonicalHttpsUrl(candidate)
    }

    fun isAllowedHostUrl(rawUrl: String, allowedHosts: Set<String>): Boolean {
        val parsed = try {
            URI(rawUrl)
        } catch (_: Exception) {
            return false
        }
        if (!parsed.scheme.equals("https", ignoreCase = true) || parsed.rawUserInfo != null) return false
        if (parsed.port != -1 && parsed.port != 443) return false
        val host = parsed.host?.lowercase(Locale.ROOT) ?: return false
        val authority = parsed.rawAuthority?.lowercase(Locale.ROOT) ?: return false
        if (authority != host && authority != "$host:443") return false
        return allowedHosts.any { host == it || host.endsWith(".$it") }
    }

    fun canonicalHttpsUrl(url: String): String? {
        return try {
            val uri = URI(url)
            val host = uri.host?.lowercase(Locale.ROOT) ?: return null
            buildString {
                append("https://").append(host)
                if (uri.port != -1 && uri.port != 443) append(':').append(uri.port)
                append(uri.rawPath.orEmpty())
                uri.rawQuery?.let { append('?').append(it) }
                uri.rawFragment?.let { append('#').append(it) }
            }
        } catch (_: Exception) {
            null
        }
    }
}
