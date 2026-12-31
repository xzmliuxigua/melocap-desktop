package com.liverec.desktop.translate

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException

/**
 * 校验并拼接 OpenAI 兼容服务端地址，防止凭据走公网明文 HTTP 发出。
 *
 * 公网地址强制要求 https://，仅本机回环、局域网 RFC1918 网段、CGNAT、
 * 单标签主机名以及 `.local`/`.lan`/`.internal`/`.home.arpa` 放行 http://（支持 Ollama / LM Studio / vLLM）。
 */
object EndpointUrlPolicy {

    val DEFAULT_STRIP_SUFFIXES = listOf("/chat/completions", "/audio/transcriptions")

    fun resolve(
        rawBaseUrl: String,
        path: String,
        providerName: String,
        stripSuffixes: List<String> = DEFAULT_STRIP_SUFFIXES,
    ): String {
        val rawTrimmed = rawBaseUrl.trim()
        val parsedInput = if (rawTrimmed.startsWith("http://", ignoreCase = true) ||
            rawTrimmed.startsWith("https://", ignoreCase = true)
        ) {
            rawTrimmed.toHttpUrlOrNull()
        } else {
            null
        }
        val normalizedPath = if (path.startsWith('/')) path else "/$path"
        val parsed = if (parsedInput != null) {
            var encodedPath = parsedInput.encodedPath.trimEnd('/')
            for (suffix in stripSuffixes) {
                val cleanSuffix = suffix.trimEnd('/')
                if (encodedPath.endsWith(cleanSuffix, ignoreCase = true)) {
                    encodedPath = encodedPath.substring(0, encodedPath.length - cleanSuffix.length).trimEnd('/')
                    break
                }
            }
            val combinedPath = (encodedPath + normalizedPath).let { if (it.startsWith('/')) it else "/$it" }
            parsedInput.newBuilder().encodedPath(combinedPath).build()
        } else {
            null
        }
        if (parsed == null) {
            throw IOException(
                "$providerName 服务地址无效（当前为「${rawBaseUrl.trim()}」）：" +
                    "请填写以 https:// 开头的公网地址，或局域网/本机 http:// 地址（如 http://127.0.0.1:11434/v1）",
            )
        }

        if (parsed.scheme == "http" && !isLocalOrPrivateHost(parsed.host)) {
            throw IOException(
                "$providerName 出于安全考虑，公网地址必须使用 https://（仅本机、局域网 IP 或 .local 等内网主机允许使用 http://，当前为「${parsed.host}」）",
            )
        }
        return parsed.toString()
    }

    fun isLocalOrPrivateUrl(url: String): Boolean {
        val host = url.toHttpUrlOrNull()?.host ?: return false
        return isLocalOrPrivateHost(host)
    }

    fun isLocalOrPrivateHost(rawHost: String): Boolean {
        val host = rawHost.trim().trimStart('[').trimEnd(']').lowercase()
        if (host.isEmpty()) return false

        if (host == "localhost" || host.endsWith(".localhost")) return true
        if (host.endsWith(".local") || host.endsWith(".lan") ||
            host.endsWith(".internal") || host.endsWith(".home.arpa")
        ) {
            return true
        }

        if (!host.contains('.') && !host.contains(':')) return true

        parseIpv4(host)?.let { (a, b, _, _) ->
            return when {
                a == 127 -> true
                a == 10 -> true
                a == 172 && b in 16..31 -> true
                a == 192 && b == 168 -> true
                a == 169 && b == 254 -> true
                a == 100 && b in 64..127 -> true
                else -> false
            }
        }

        if (host.contains(':')) {
            return isLocalOrPrivateIpv6(host)
        }

        return false
    }

    private fun parseIpv4(host: String): IntArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val out = IntArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty() || part.length > 3 || !part.all { it in '0'..'9' }) return null
            val v = part.toIntOrNull() ?: return null
            if (v !in 0..255) return null
            out[i] = v
        }
        return out
    }

    private fun isLocalOrPrivateIpv6(host: String): Boolean {
        val bare = host.substringBefore('%')
        if (bare == "::1" || bare == "0:0:0:0:0:0:0:1") return true
        val firstHextet = bare.substringBefore(':').toIntOrNull(16) ?: return false
        return (firstHextet and 0xfe00) == 0xfc00 || (firstHextet and 0xffc0) == 0xfe80
    }
}
