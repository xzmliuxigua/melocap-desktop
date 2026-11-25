package com.liverec.desktop.translate

import com.liverec.desktop.core.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import java.io.IOException
import java.util.concurrent.TimeUnit

/** 免密翻译通道语言代码映射。 */
object TranslationLanguageCodes {
    fun googleLangCode(code: String): String = when (code.trim()) {
        "zh-Hans", "zh-CN", "zh_CN", "zh" -> "zh-CN"
        "zh-Hant", "zh-TW", "zh_TW", "zh-HK" -> "zh-TW"
        "pt-BR", "pt-PT" -> "pt"
        "" -> "zh-CN"
        else -> code.trim()
    }

    fun microsoftLangCode(code: String): String = when (code.trim()) {
        "zh-CN", "zh_CN", "zh", "" -> "zh-Hans"
        "zh-TW", "zh_TW" -> "zh-Hant"
        else -> code.trim()
    }
}

/** 微软免费翻译（Edge 免密接口）。 */
object MicrosoftFreeTranslator {

    private const val TRANSLATE_URL = "https://edge.microsoft.com/translate/translatetext"
    private const val BROWSER_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36 Edg/120.0.0.0"

    private val client: OkHttpClient by lazy {
        Http.client.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    suspend fun translateBatch(
        lines: List<String>,
        targetLang: String,
        httpClient: OkHttpClient = client,
    ): List<String> = withContext(Dispatchers.IO) {
        if (lines.isEmpty()) return@withContext emptyList()
        val target = TranslationLanguageCodes.microsoftLangCode(targetLang)
        val url = "$TRANSLATE_URL?to=$target&isEnterpriseClient=false"
        val payload = JSONArray().apply { lines.forEach { put(it) } }.toString()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_UA)
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("微软翻译 HTTP ${resp.code}: ${raw.take(200)}")
            }
            parseBatchResponse(raw, lines.size)
        }
    }

    internal fun parseBatchResponse(raw: String, expectedCount: Int): List<String> {
        val json = JSONArray(raw)
        return List(expectedCount) { i ->
            val item = json.optJSONObject(i)
            val text = item
                ?.optJSONArray("translations")
                ?.optJSONObject(0)
                ?.opt("text")
            if (text is String) text else ""
        }
    }

    suspend fun testConnection(targetLang: String): Result<String> = runCatching {
        val start = System.currentTimeMillis()
        val reply = translateBatch(listOf("ping"), targetLang).firstOrNull().orEmpty().trim()
        val costMs = System.currentTimeMillis() - start
        buildString {
            append("微软免费翻译连接成功（无需 Key，${costMs}ms）")
            if (reply.isNotBlank()) append(" · 测试：$reply")
        }
    }
}

/** 谷歌免费翻译（GTX 网页通道，无需 API Key）。 */
object GoogleFreeTranslator {

    private const val BROWSER_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36 Edg/120.0.0.0"

    private val client: OkHttpClient by lazy {
        Http.client.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    suspend fun translateSingle(
        text: String,
        sourceLang: String = "auto",
        targetLang: String,
        httpClient: OkHttpClient = client,
    ): String = withContext(Dispatchers.IO) {
        val url = HttpUrl.Builder()
            .scheme("https")
            .host("translate.googleapis.com")
            .addPathSegments("translate_a/single")
            .addQueryParameter("client", "gtx")
            .addQueryParameter(
                "sl",
                if (sourceLang.isBlank() || sourceLang == "auto") "auto" else TranslationLanguageCodes.googleLangCode(sourceLang),
            )
            .addQueryParameter("tl", TranslationLanguageCodes.googleLangCode(targetLang))
            .addQueryParameter("dt", "t")
            .addQueryParameter("q", text)
            .build()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_UA)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException(errorMessage(resp.code, raw))
            }
            parseResponse(raw)
        }
    }

    internal fun parseResponse(raw: String): String {
        val json = JSONArray(raw)
        val segments = json.optJSONArray(0) ?: throw IOException("谷歌翻译（免费）响应解析失败")
        val builder = StringBuilder()
        for (i in 0 until segments.length()) {
            val piece = segments.optJSONArray(i)?.opt(0)
            if (piece is String) builder.append(piece)
        }
        if (builder.isEmpty()) throw IOException("谷歌翻译（免费）响应解析失败")
        return builder.toString()
    }

    private fun errorMessage(code: Int, body: String): String = when (code) {
        429 -> "谷歌翻译（免费）已被限流（HTTP 429），请稍后再试，或改用「微软翻译」/「Gemini」"
        403 -> "谷歌翻译（免费）端点拒绝访问（HTTP 403），建议改用「微软翻译」或配置 API Key 引擎"
        else -> "谷歌翻译（免费）HTTP $code: ${body.take(200)}"
    }

    suspend fun testConnection(targetLang: String): Result<String> = runCatching {
        val start = System.currentTimeMillis()
        val reply = translateSingle("hello", "auto", targetLang)
        val costMs = System.currentTimeMillis() - start
        "谷歌翻译（免费）连接成功（无需 Key，${costMs}ms） · 测试：$reply"
    }
}
