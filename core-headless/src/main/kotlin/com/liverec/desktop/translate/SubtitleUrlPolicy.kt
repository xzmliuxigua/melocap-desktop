package com.liverec.desktop.translate

import java.net.URI

/**
 * 校验 OpenAI 兼容字幕服务 Base URL 安全性（纯 JVM，供 `ConfigCodec` 与 `SubtitleModelSettings` 共用）。
 */
fun isSafeSubtitleBaseUrl(value: String): Boolean {
    if (value.isEmpty()) return true
    if (value.length > 2048 || value.any { it <= ' ' }) return false
    return runCatching {
        val uri = URI(value)
        (uri.scheme == "http" || uri.scheme == "https") && !uri.host.isNullOrBlank() &&
            uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
            uri.rawPath.orEmpty().trimEnd('/') in setOf("", "/v1", "/v2", "/v3", "/api", "/api/v1", "/api/v2", "/openai/v1", "/compatible-mode/v1")
    }.getOrDefault(false)
}
