package com.liverec.desktop.analysis

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.data.Credentials
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 爆点分析的 LLM 客户端。走标准 OpenAI 兼容 `POST {baseUrl}/chat/completions`。
 *
 * 为什么用这个协议而不是某一家专用 SDK：用户已经在「西瓜翻译」里配好了
 * DeepSeek / 硅基流动 / 任意中转站，同一套 Key 直接能用，不需要用户再注册一个帐号。
 */
object AiClient {

    private const val TAG = "AiClient"
    private const val TIMEOUT_SECONDS = 90L

    sealed interface Result {
        data class Ok(val items: List<HighlightSuggestion>) : Result
        data class Failed(val message: String, val raw: String = "") : Result
    }

    val hasKey: Boolean get() = Credentials.aiKey() != null

    /**
     * 跑一次分析。调用方负责在后台线程。
     *
     * 失败一律返回 [Result.Failed] 并带着可读的中文原因，**不抛异常**。
     * 用户点了「分析」就应该看到一句话，而不是界面卡死。
     */
    suspend fun analyze(
        baseUrl: String,
        model: String,
        prompt: String,
        totalMillis: Long,
    ): Result = withContext(Dispatchers.IO) {
        val key = Credentials.aiKey()
            ?: return@withContext Result.Failed("还没填 AI API Key，去「设置 → AI 分析」填一个")

        val endpoint = buildEndpoint(baseUrl)
        val payload = JSONObject().apply {
            put("model", model)
            put("temperature", 0.3)
            put(
                "messages",
                JSONArray().apply {
                    put(
                        JSONObject().apply {
                            put("role", "user")
                            put("content", prompt)
                        },
                    )
                },
            )
        }

        val request = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer $key")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        try {
            Http.client.newBuilder()
                .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()
                .newCall(request)
                .execute()
                .use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val hint = when (response.code) {
                            401, 403 -> "Key 无效或已过期"
                            429 -> "调用太频繁，稍后再试"
                            in 500..599 -> "服务端出错，稍后再试"
                            else -> "HTTP ${response.code}"
                        }
                        AppLog.w(TAG, "AI 分析失败：$hint ${body.take(200)}")
                        return@use Result.Failed(hint, body.take(500))
                    }
                    val text = runCatching {
                        JSONObject(body)
                            .optJSONArray("choices")
                            ?.optJSONObject(0)
                            ?.optJSONObject("message")
                            ?.optString("content")
                            .orEmpty()
                    }.getOrElse { "" }
                    if (text.isBlank()) {
                        return@use Result.Failed("模型返回了空内容", body.take(500))
                    }
                    val items = parseHighlights(text, totalMillis)
                    if (items.isEmpty()) {
                        Result.Failed("模型的输出里没找到可用的切片建议", text.take(800))
                    } else {
                        Result.Ok(items)
                    }
                }
        } catch (e: Exception) {
            AppLog.w(TAG, "AI 分析异常：${e.message}", e)
            Result.Failed("连不上服务：${e.message ?: e.javaClass.simpleName}")
        }
    }

    /**
     * 补齐 `/chat/completions`。用户常见的几种写法都要能认：
     * `https://api.deepseek.com`、`https://api.deepseek.com/v1`、以及已经带上路径的完整地址。
     */
    internal fun buildEndpoint(baseUrl: String): String {
        var base = baseUrl.trim().trimEnd('/')
        if (base.isEmpty()) base = "https://api.deepseek.com/v1"
        if (base.endsWith("/chat/completions")) return base
        return "$base/chat/completions"
    }
}
