package com.liverec.desktop.data

import java.util.UUID

/**
 * 一套 AI 接入配置。
 *
 * 为什么要存多套：用户手上往往同时有 DeepSeek、硅基流动、
 * 中转站、本地 Ollama 几度 Key，每次想换一个都要重填
 * URL / 模型名 / Key 三个字段，很容易漏填。
 * 存成名单后只需下拉切换。
 */
data class AiProfile(
    val id: String = UUID.randomUUID().toString(),
    /** 给用户看的名字，如「DeepSeek」「硅基流动」。 */
    val name: String = "新配置",
    val protocol: AiProtocol = AiProtocol.OPENAI,
    val baseUrl: String = DEFAULT_BASE_URL,
    val model: String = DEFAULT_MODEL,
    /**
     * 自定义请求头，仅 [AiProtocol.CUSTOM] 下生效。
     *
     * 每行一个 `Header名: 值`；值里出现 `{key}` 时换成 API Key。
     * 这是兜底手段：专有网关的鉴权形式千奇百怪，
     * 没法一一写死。
     */
    val customHeaders: String = "",
    /** 是否为本地模型（Ollama / vLLM 等），本地时允许不填 Key。 */
    val localNoKey: Boolean = false,
) {
    val displayName: String get() = name.ifBlank { baseUrl.ifBlank { "未命名配置" } }

    /** 展示用的简写，不含 Key。 */
    val summary: String get() = "${protocol.label} · $model"

    fun sanitized(): AiProfile = copy(
        name = name.trim().ifBlank { "未命名配置" },
        baseUrl = baseUrl.trim().ifBlank { protocol.defaultBaseUrl },
        model = model.trim().ifBlank { protocol.defaultModel },
        customHeaders = customHeaders.trim(),
    )

    companion object {
        const val DEFAULT_BASE_URL = "https://api.deepseek.com/v1"
        const val DEFAULT_MODEL = "deepseek-chat"

        /** 初始配置：对应以前的单套默认值。 */
        fun default(): AiProfile = AiProfile(
            name = "DeepSeek",
            protocol = AiProtocol.OPENAI,
            baseUrl = DEFAULT_BASE_URL,
            model = DEFAULT_MODEL,
        )
    }
}

/** 上游接口协议。 */
enum class AiProtocol(
    val key: String,
    val label: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    /** 是否需要 API Key。 */
    val needsKey: Boolean = true,
) {
    OPENAI(
        key = "openai",
        label = "OpenAI 兼容",
        defaultBaseUrl = "https://api.deepseek.com/v1",
        defaultModel = "deepseek-chat",
    ),
    ANTHROPIC(
        key = "anthropic",
        label = "Anthropic",
        defaultBaseUrl = "https://api.anthropic.com/v1",
        defaultModel = "claude-sonnet-5-5",
    ),
    GEMINI(
        key = "gemini",
        label = "Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        defaultModel = "gemini-2.5-flash",
    ),
    CUSTOM(
        key = "custom",
        label = "自定义请求头",
        defaultBaseUrl = "",
        defaultModel = "",
    ),
    ;

    companion object {
        fun fromKey(raw: String): AiProtocol =
            entries.firstOrNull { it.key == raw.trim().lowercase() } ?: OPENAI
    }
}
