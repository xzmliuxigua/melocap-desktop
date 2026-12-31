package com.liverec.desktop.translate

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.data.SubtitleModelConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 字幕大模型与免密翻译管线。
 *
 * 支持 OpenAI Chat Completions 兼容协议（DeepSeek、智谱 GLM、Gemini、硅基流动、
 * 阿里云百炼、本机/局域网 Ollama 开源预设、腾讯混元及任意兼容端点），以及微软/谷歌免密通道。
 */
object SubtitleTranslator {

    private const val TAG = "SubtitleTranslator"
    private const val BATCH_SIZE = 25
    private const val TIMEOUT_SECONDS = 60L
    private const val PROBE_TIMEOUT_SECONDS = 15L
    private const val PROBE_CONCURRENCY = 4
    private val LINE_INDEX_REGEX = Regex("^\\s*(?:\\[(\\d+)]|(\\d+)[.)、:])\\s*(.+?)\\s*$")
    private val THINK_BLOCK_REGEX = Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE)
    private val UNCLOSED_THINK_REGEX = Regex("<think>[\\s\\S]*$", RegexOption.IGNORE_CASE)

    fun defaultModelFor(provider: String): String =
        EngineCatalog.defaultModelForTranslation(provider)

    fun resolveTranslationModel(cfg: SubtitleModelConfig): String {
        val canonical = ModelPresets.canonicalTranslationId(cfg.translationProvider)
        val slot = cfg.engineConfigs[canonical] ?: cfg.engineConfigs[cfg.translationProvider.uppercase()]
        return cfg.translationModel.trim()
            .ifBlank { slot?.model?.trim().orEmpty() }
            .ifBlank { defaultModelFor(canonical) }
    }

    fun resolveTranslationEndpoint(provider: String, customBaseUrl: String): String {
        val custom = customBaseUrl.trim().trimEnd('/')
        if (custom.isNotEmpty()) {
            return when {
                custom.endsWith("/chat/completions") -> custom
                custom.endsWith("/v1") || custom.endsWith("/v4") || custom.endsWith("/openai") ->
                    "$custom/chat/completions"
                else -> "$custom/v1/chat/completions"
            }
        }
        return when (ModelPresets.canonicalTranslationId(provider)) {
            "ZHIPU" -> "https://open.bigmodel.cn/api/paas/v4/chat/completions"
            "DEEPSEEK" -> "https://api.deepseek.com/v1/chat/completions"
            "GEMINI" -> "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions"
            "SILICONFLOW" -> "https://api.siliconflow.cn/v1/chat/completions"
            "ALIDASHSCOPE" -> "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions"
            "HUNYUAN" -> "https://api.hunyuan.cloud.tencent.com/v1/chat/completions"
            "HY_MT3", "SAKURA", "TRANSLATE_GEMMA", "SEED_X", "QWEN_LOCAL" -> "http://127.0.0.1:11434/v1/chat/completions"
            "NLLB_200" -> "http://127.0.0.1:8000/v1/chat/completions"
            else -> ""
        }
    }

    fun resolveModelsEndpoint(provider: String, customBaseUrl: String): String {
        val chatEndpoint = resolveTranslationEndpoint(provider, customBaseUrl)
        if (chatEndpoint.isBlank()) return ""
        return chatEndpoint.removeSuffix("/chat/completions").trimEnd('/') + "/models"
    }

    private fun languageDisplayName(targetLang: String): String = when (targetLang.trim().lowercase()) {
        "zh", "zh-cn", "zh-hans" -> "简体中文"
        "zh-tw", "zh-hant" -> "繁體中文"
        "en" -> "English"
        "ja" -> "日本語"
        "ko" -> "한국어"
        else -> targetLang.ifBlank { "简体中文" }
    }

    fun mergeGlossaryPrompts(storePrompt: String, legacyPrompt: String): String {
        val cleanStore = storePrompt.trim()
        val cleanLegacy = legacyPrompt.trim()
        return when {
            cleanStore.isNotEmpty() && cleanLegacy.isNotEmpty() && cleanStore != cleanLegacy ->
                "$cleanStore\n$cleanLegacy"
            cleanStore.isNotEmpty() -> cleanStore
            else -> cleanLegacy
        }
    }

    fun buildTranslationMessages(
        lines: List<String>,
        targetLang: String,
        glossaryPrompt: String,
    ): JSONArray {
        val langName = languageDisplayName(targetLang)
        val systemPrompt = buildString {
            append("你是一位精通直播字幕口语化表达的专业译者。请将输入的带编号台词逐条准确翻译为「")
            append(langName)
            append("」。\n要求：\n")
            append("1. 严格保持每行 `[序号] 译文` 的格式，总行数与序号必须与输入完全一致，不要合并、拆分或遗漏条目，也不要输出多余解释。\n")
            append("2. 若某行本来就已是目标语言且无需修改，也请保留 `[序号]` 并原样输出该行。")
            if (glossaryPrompt.isNotBlank()) {
                append("\n3. 专有名词术语表（请优先遵循）：\n").append(glossaryPrompt.trim())
            }
        }
        val userPrompt = lines.mapIndexed { index, text ->
            "[${index + 1}] ${text.replace('\n', ' ').trim()}"
        }.joinToString("\n")

        return JSONArray().apply {
            put(JSONObject().apply { put("role", "system"); put("content", systemPrompt) })
            put(JSONObject().apply { put("role", "user"); put("content", userPrompt) })
        }
    }

    fun parseTranslatedLines(replyContent: String, expectedCount: Int): List<String> {
        if (expectedCount <= 0) return emptyList()
        val withoutThink = UNCLOSED_THINK_REGEX.replace(THINK_BLOCK_REGEX.replace(replyContent, ""), "")
        val cleaned = withoutThink
            .trim()
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        if (cleaned.isEmpty()) return List(expectedCount) { "" }

        val indexed = Array(expectedCount) { "" }
        val nonEmptyLines = ArrayList<String>()
        var matchedByIndex = 0

        for (rawLine in cleaned.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("```")) continue
            nonEmptyLines += trimmed
            val match = LINE_INDEX_REGEX.find(trimmed) ?: continue
            val idxStr = match.groupValues[1].ifEmpty { match.groupValues[2] }
            val num = idxStr.toIntOrNull() ?: continue
            if (num in 1..expectedCount) {
                indexed[num - 1] = match.groupValues[3].trim()
                matchedByIndex++
            }
        }

        if (matchedByIndex > 0) {
            return indexed.toList()
        }

        if (nonEmptyLines.size == expectedCount) {
            return nonEmptyLines
        }

        return List(expectedCount) { i -> nonEmptyLines.getOrElse(i) { "" } }
    }

    suspend fun translateCues(
        cues: List<SubtitleCue>,
        cfg: SubtitleModelConfig,
        apiKey: String,
        onProgress: (String, Float) -> Unit = { _, _ -> },
    ): List<SubtitleCue> = translateCuesWithWarnings(cues, cfg, apiKey, onProgress).first

    suspend fun translateCuesWithWarnings(
        cues: List<SubtitleCue>,
        cfg: SubtitleModelConfig,
        apiKey: String,
        onProgress: (String, Float) -> Unit = { _, _ -> },
    ): Pair<List<SubtitleCue>, List<String>> {
        if (cues.isEmpty() || !cfg.enableTranslation) return cues to emptyList()
        val canonical = ModelPresets.canonicalTranslationId(cfg.translationProvider)
        if (canonical == "NONE") return cues to emptyList()

        val targetIndices = cues.indices.filter { cues[it].source.isNotBlank() && cues[it].translation.isBlank() }
        if (targetIndices.isEmpty()) return cues to emptyList()

        return when (canonical) {
            "MICROSOFT" -> translateWithMicrosoft(cues, targetIndices, cfg.targetLang, onProgress)
            "GOOGLE_FREE" -> translateWithGoogleFree(cues, targetIndices, cfg.targetLang, onProgress)
            else -> translateWithLlm(cues, targetIndices, cfg, canonical, apiKey, onProgress)
        }
    }

    private suspend fun translateWithMicrosoft(
        cues: List<SubtitleCue>,
        targetIndices: List<Int>,
        targetLang: String,
        onProgress: (String, Float) -> Unit,
    ): Pair<List<SubtitleCue>, List<String>> {
        val result = cues.toMutableList()
        val warnings = mutableListOf<String>()
        val chunks = targetIndices.chunked(BATCH_SIZE)
        chunks.forEachIndexed { idx, chunk ->
            onProgress("翻译字幕 (${idx + 1}/${chunks.size})", 0.85f + 0.14f * (idx.toFloat() / chunks.size.coerceAtLeast(1)))
            val lines = chunk.map { cues[it].source.replace('\n', ' ').trim() }
            try {
                val translated = MicrosoftFreeTranslator.translateBatch(lines, targetLang)
                applyTranslations(result, chunk, translated)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w(TAG, "微软免密翻译批次异常：${e.message}")
                warnings += "第 ${idx + 1} 批翻译失败，已保留原文（${e.message ?: "请求异常"}）"
            }
        }
        return result to warnings
    }

    private suspend fun translateWithGoogleFree(
        cues: List<SubtitleCue>,
        targetIndices: List<Int>,
        targetLang: String,
        onProgress: (String, Float) -> Unit,
    ): Pair<List<SubtitleCue>, List<String>> {
        val result = cues.toMutableList()
        val warnings = mutableListOf<String>()
        val sem = Semaphore(3)
        onProgress("谷歌免密翻译中", 0.88f)
        coroutineScope {
            targetIndices.map { idx ->
                async {
                    sem.withPermit {
                        val src = cues[idx].source.replace('\n', ' ').trim()
                        runCatching {
                            GoogleFreeTranslator.translateSingle(src, "auto", targetLang)
                        }.onSuccess { trans ->
                            val clean = trans.trim()
                            if (clean.isNotEmpty() && clean != src) {
                                synchronized(result) {
                                    result[idx] = result[idx].copy(translation = clean)
                                }
                            }
                        }.onFailure { e ->
                            if (e is CancellationException) throw e
                            AppLog.w(TAG, "谷歌免密翻译单句异常：${e.message}")
                            synchronized(warnings) {
                                if (warnings.size < 3) warnings += (e.message ?: "谷歌翻译请求异常")
                            }
                        }
                    }
                }
            }.awaitAll()
        }
        return result to warnings
    }

    private suspend fun translateWithLlm(
        cues: List<SubtitleCue>,
        targetIndices: List<Int>,
        cfg: SubtitleModelConfig,
        canonical: String,
        apiKey: String,
        onProgress: (String, Float) -> Unit,
    ): Pair<List<SubtitleCue>, List<String>> {
        val slot = EngineCatalog.resolveTranslationSlot(cfg, canonical)
        val rawEndpoint = resolveTranslationEndpoint(canonical, cfg.translationBaseUrl.ifBlank { slot.baseUrl })
        val endpoint = validateEndpointSafe(rawEndpoint, EngineCatalog.translationDisplayName(canonical))
            ?: return cues to listOf("翻译服务地址校验失败，已保留原文")
        val cleanKey = SubtitleKeyStore.sanitizeApiKey(apiKey)
        val needKey = !EngineCatalog.isKeyOptionalTranslation(canonical) && !EndpointUrlPolicy.isLocalOrPrivateUrl(endpoint)
        if (needKey && cleanKey.isBlank()) {
            val msg = "未填写 ${EngineCatalog.translationDisplayName(canonical)} API Key，保留原文字幕"
            AppLog.w(TAG, msg)
            return cues to listOf(msg)
        }

        val model = resolveTranslationModel(cfg)
        val glossary = mergeGlossaryPrompts(SubtitleGlossary.getEnabledTermsPrompt(), cfg.glossaryPrompt)
        val thinking = slot.thinking || cfg.aiDeepThinking
        val thinkingOffStyle = EngineCatalog.thinkingOffStyleFor(canonical)
        var thinkingRejected = false

        val client = Http.client.newBuilder()
            .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
        val result = cues.toMutableList()
        val warnings = mutableListOf<String>()
        val chunks = targetIndices.chunked(BATCH_SIZE)

        chunks.forEachIndexed { idx, chunk ->
            onProgress("翻译字幕 (${idx + 1}/${chunks.size})", 0.85f + 0.14f * (idx.toFloat() / chunks.size.coerceAtLeast(1)))
            val sourceLines = chunk.map { cues[it].source }
            val messages = buildTranslationMessages(sourceLines, cfg.targetLang, glossary)

            try {
                val reply = withContext(Dispatchers.IO) {
                    executeChatWithThinkingFallback(
                        client = client,
                        endpoint = endpoint,
                        model = model,
                        messages = messages,
                        apiKey = apiKey,
                        enableThinking = thinking,
                        thinkingOffStyle = thinkingOffStyle,
                        alreadyRejected = thinkingRejected,
                        onThinkingRejected = { thinkingRejected = true },
                    )
                }
                if (reply.isNotBlank()) {
                    val translated = parseTranslatedLines(reply, chunk.size)
                    applyTranslations(result, chunk, translated)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w(TAG, "字幕第 ${idx + 1} 批翻译失败，保留原文：${e.message}")
                warnings += "第 ${idx + 1} 批翻译失败，已保留原文（${e.message ?: "请求异常"}）"
            }
        }
        return result to warnings
    }

    private fun executeChatWithThinkingFallback(
        client: okhttp3.OkHttpClient,
        endpoint: String,
        model: String,
        messages: JSONArray,
        apiKey: String,
        enableThinking: Boolean,
        thinkingOffStyle: ThinkingOffStyle,
        alreadyRejected: Boolean,
        onThinkingRejected: () -> Unit,
    ): String {
        var disableThinking = !enableThinking && !alreadyRejected && thinkingOffStyle != ThinkingOffStyle.NONE
        while (true) {
            val bodyJson = JSONObject().apply {
                put("model", model)
                put("temperature", 0.2)
                put("messages", messages)
                if (disableThinking) {
                    when (thinkingOffStyle) {
                        ThinkingOffStyle.THINKING_OBJECT -> put("thinking", JSONObject().put("type", "disabled"))
                        ThinkingOffStyle.REASONING_EFFORT -> put("reasoning_effort", "none")
                        ThinkingOffStyle.NONE -> Unit
                    }
                }
            }.toString()

            val cleanKey = SubtitleKeyStore.sanitizeApiKey(apiKey)
            val request = Request.Builder()
                .url(endpoint)
                .apply {
                    if (cleanKey.isNotBlank()) header("Authorization", "Bearer $cleanKey")
                }
                .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            val (code, raw, ok) = client.newCall(request).execute().use { response ->
                Triple(response.code, response.body?.string().orEmpty(), response.isSuccessful)
            }
            if (ok) {
                return JSONObject(raw)
                    .optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.opt("content")
                    ?.takeIf { it is String }
                    ?.toString()
                    .orEmpty()
            }
            if (disableThinking && code == 400) {
                onThinkingRejected()
                disableThinking = false
                AppLog.w(TAG, "模型 $model 拒绝关闭思考参数，已自动降级重试")
                continue
            }
            throw IOException("HTTP $code: ${raw.take(200)}")
        }
    }

    private fun applyTranslations(
        result: MutableList<SubtitleCue>,
        chunk: List<Int>,
        translated: List<String>,
    ) {
        chunk.forEachIndexed { localIdx, cueIdx ->
            val trans = translated.getOrElse(localIdx) { "" }.trim()
            val original = result[cueIdx].source.trim()
            if (trans.isNotEmpty() && trans != original) {
                result[cueIdx] = result[cueIdx].copy(translation = trans)
            }
        }
    }

    suspend fun testConnection(
        providerId: String,
        model: String,
        baseUrl: String,
        apiKey: String,
        targetLang: String,
    ): Result<String> {
        val canonical = ModelPresets.canonicalTranslationId(providerId)
        val displayName = EngineCatalog.translationDisplayName(canonical)
        return when (canonical) {
            "NONE" -> Result.success("已切换为「仅识别不翻译」，无需网络连接")
            "MICROSOFT" -> MicrosoftFreeTranslator.testConnection(targetLang)
            "GOOGLE_FREE" -> GoogleFreeTranslator.testConnection(targetLang)
            else -> withContext(Dispatchers.IO) {
                runCatching {
                    val rawEndpoint = resolveTranslationEndpoint(canonical, baseUrl)
                    val endpoint = EndpointUrlPolicy.resolve(
                        rawEndpoint.removeSuffix("/chat/completions"),
                        "/chat/completions",
                        displayName,
                    )
                    val isLocal = EndpointUrlPolicy.isLocalOrPrivateUrl(endpoint)
                    val cleanKey = SubtitleKeyStore.sanitizeApiKey(apiKey)
                    if (!EngineCatalog.isKeyOptionalTranslation(canonical) && !isLocal && cleanKey.isBlank()) {
                        throw IOException("请先填写 $displayName API Key")
                    }
                    val chosenModel = model.trim().ifBlank { defaultModelFor(canonical) }
                    val client = Http.client.newBuilder()
                        .connectTimeout(12, TimeUnit.SECONDS)
                        .readTimeout(25, TimeUnit.SECONDS)
                        .build()
                    val body = JSONObject()
                        .put("model", chosenModel)
                        .put("stream", false)
                        .put("max_tokens", 8)
                        .put(
                            "messages",
                            JSONArray().put(JSONObject().put("role", "user").put("content", "ping")),
                        )
                    val req = Request.Builder()
                        .url(endpoint)
                        .apply {
                            if (cleanKey.isNotBlank()) header("Authorization", "Bearer $cleanKey")
                        }
                        .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    val t0 = System.currentTimeMillis()
                    client.newCall(req).execute().use { resp ->
                        val raw = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) {
                            throw IOException("HTTP ${resp.code}: ${raw.take(200)}")
                        }
                        val json = JSONObject(raw)
                        val reply = (json.optJSONArray("choices")
                            ?.optJSONObject(0)
                            ?.optJSONObject("message")
                            ?.opt("content") as? String)
                            ?.trim()
                            .orEmpty()
                        val elapsed = System.currentTimeMillis() - t0
                        buildString {
                            append("$displayName 连接成功（模型 $chosenModel，${elapsed}ms）")
                            if (reply.isNotBlank()) append(" · 回复：${reply.take(40)}")
                        }
                    }
                }
            }
        }
    }

    suspend fun checkModels(
        providerId: String,
        baseUrl: String,
        apiKey: String,
        candidates: List<String>,
    ): ModelCheck = withContext(Dispatchers.IO) {
        val canonical = ModelPresets.canonicalTranslationId(providerId)
        val displayName = EngineCatalog.translationDisplayName(canonical)
        val rawEndpoint = resolveTranslationEndpoint(canonical, baseUrl)
        val chatEndpoint = validateEndpointSafe(rawEndpoint, displayName) ?: return@withContext ModelCheck()
        val modelsEndpoint = resolveModelsEndpoint(canonical, baseUrl)
        val probeClient = Http.client.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()

        val discovered = runCatching {
            if (modelsEndpoint.isBlank()) {
                emptyList()
            } else {
                val cleanKey = SubtitleKeyStore.sanitizeApiKey(apiKey)
                val req = Request.Builder()
                    .url(modelsEndpoint)
                    .apply { if (cleanKey.isNotBlank()) header("Authorization", "Bearer $cleanKey") }
                    .get()
                    .build()
                probeClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        emptyList()
                    } else {
                        val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("data")
                            ?: return@use emptyList()
                        (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.opt("id") as? String }
                    }
                }
            }
        }.getOrDefault(emptyList())

        val gate = Semaphore(PROBE_CONCURRENCY)
        val probes = coroutineScope {
            candidates.distinct().map { modelId ->
                async {
                    gate.withPermit {
                        modelId to probeSingleModel(probeClient, chatEndpoint, apiKey, modelId)
                    }
                }
            }.awaitAll().toMap()
        }
        ModelCheck(probes = probes, discovered = discovered)
    }

    private fun probeSingleModel(
        client: okhttp3.OkHttpClient,
        chatEndpoint: String,
        apiKey: String,
        modelId: String,
    ): ModelProbe {
        return runCatching {
            val body = JSONObject()
                .put("model", modelId)
                .put("stream", false)
                .put("max_tokens", 8)
                .put(
                    "messages",
                    JSONArray().put(JSONObject().put("role", "user").put("content", "ping")),
                )
            val cleanKey = SubtitleKeyStore.sanitizeApiKey(apiKey)
            val req = Request.Builder()
                .url(chatEndpoint)
                .apply { if (cleanKey.isNotBlank()) header("Authorization", "Bearer $cleanKey") }
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val availability = ModelAvailability.fromHttp(resp.code, text)
                ModelProbe(
                    availability = availability,
                    detail = if (availability == ModelAvailability.AVAILABLE) "" else text.take(200),
                )
            }
        }.getOrElse { e ->
            ModelProbe(
                availability = if (e is IOException) ModelAvailability.UNREACHABLE else ModelAvailability.UNKNOWN,
                detail = e.message.orEmpty(),
            )
        }
    }

    private fun validateEndpointSafe(rawEndpoint: String, providerName: String): String? {
        if (rawEndpoint.isBlank()) return null
        return runCatching {
            EndpointUrlPolicy.resolve(
                rawEndpoint.removeSuffix("/chat/completions"),
                "/chat/completions",
                providerName,
            )
        }.getOrElse {
            AppLog.w(TAG, it.message ?: "接口地址校验失败")
            null
        }
    }
}
