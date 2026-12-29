package com.liverec.desktop.translate

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.data.AsrEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 纯 Kotlin WAV (RIFF/PCM16LE) 编码与读取工具。 */
object WavEncoder {
    const val SAMPLE_RATE = 16_000

    fun toPcm16le(samples: FloatArray): ByteArray {
        val out = ByteArrayOutputStream(samples.size * 2)
        for (sample in samples) {
            val clamped = sample.coerceIn(-1f, 1f)
            val value = (clamped * Short.MAX_VALUE).toInt().toShort()
            out.write(value.toInt() and 0xFF)
            out.write((value.toInt() shr 8) and 0xFF)
        }
        return out.toByteArray()
    }

    fun encodePcm16leToWav(
        pcmData: ByteArray,
        sampleRate: Int = SAMPLE_RATE,
        channels: Short = 1,
        bitsPerSample: Short = 16,
    ): ByteArray {
        val byteRate = sampleRate * channels * (bitsPerSample / 8)
        val blockAlign = (channels * (bitsPerSample / 8)).toShort()
        val totalDataLen = pcmData.size
        val totalAudioLen = totalDataLen + 36
        val buffer = ByteBuffer.allocate(44 + totalDataLen).order(ByteOrder.LITTLE_ENDIAN)

        buffer.put('R'.code.toByte()); buffer.put('I'.code.toByte())
        buffer.put('F'.code.toByte()); buffer.put('F'.code.toByte())
        buffer.putInt(totalAudioLen)
        buffer.put('W'.code.toByte()); buffer.put('A'.code.toByte())
        buffer.put('V'.code.toByte()); buffer.put('E'.code.toByte())

        buffer.put('f'.code.toByte()); buffer.put('m'.code.toByte())
        buffer.put('t'.code.toByte()); buffer.put(' '.code.toByte())
        buffer.putInt(16)
        buffer.putShort(1)
        buffer.putShort(channels)
        buffer.putInt(sampleRate)
        buffer.putInt(byteRate)
        buffer.putShort(blockAlign)
        buffer.putShort(bitsPerSample)

        buffer.put('d'.code.toByte()); buffer.put('a'.code.toByte())
        buffer.put('t'.code.toByte()); buffer.put('a'.code.toByte())
        buffer.putInt(totalDataLen)
        buffer.put(pcmData)
        return buffer.array()
    }

    /** 从 16kHz 单声道 PCM16 WAV 文件剥离头块，返回纯 PCM16LE 字节流。 */
    fun stripWavHeaderToPcm16le(wavFile: File): ByteArray {
        val bytes = wavFile.readBytes()
        if (bytes.size <= 44) return ByteArray(0)
        var offset = 12
        while (offset + 8 <= bytes.size) {
            val chunkId = String(bytes, offset, 4, Charsets.US_ASCII)
            val chunkSize = ByteBuffer.wrap(bytes, offset + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            val dataStart = offset + 8
            if (chunkId == "data" && chunkSize > 0 && dataStart + chunkSize <= bytes.size) {
                return bytes.copyOfRange(dataStart, dataStart + chunkSize)
            }
            if (chunkSize < 0) break
            offset = dataStart + chunkSize + (chunkSize and 1)
        }
        return bytes.copyOfRange(44, bytes.size)
    }
}

/** 云端 ASR HTTP 非 2xx 异常（保留状态码与原文，供引擎层区分鉴权/参数错误与瞬时错误）。 */
class CloudAsrHttpException(
    val statusCode: Int,
    val rawBody: String,
    message: String,
) : IOException(message)

/**
 * 云端 ASR 客户端：覆盖硅基流动 / OpenAI Whisper `/audio/transcriptions`、
 * 阿里云百炼 DashScope FunASR WebSocket、火山引擎语音接口。
 */
object CloudAsrClient {

    private const val TAG = "CloudAsrClient"
    private const val MAX_RESPONSE_BODY_BYTES = 2 * 1024 * 1024
    private val RETRYABLE_HTTP_CODES = setOf(408, 429, 500, 502, 503, 504)
    private val CONTROL_TOKEN_REGEX = Regex("""<\|[^|]{1,32}\|>""")
    private val MULTI_SPACE_REGEX = Regex("""[ \t\r\n]+""")

    private val client: OkHttpClient by lazy {
        Http.client.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .callTimeout(120, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    private data class HttpPayload(
        val code: Int,
        val isSuccessful: Boolean,
        val isRedirect: Boolean,
        val message: String,
        val body: String,
        val traceId: String,
        val retryAfter: String?,
        val contentType: String,
        val location: String?,
        val volcStatusCode: String,
        val volcStatusMsg: String,
    )

    fun isSiliconFlowEndpoint(engine: AsrEngine, endpoint: String): Boolean {
        if (engine == AsrEngine.SILICONFLOW_ASR) return true
        val host = endpoint.toHttpUrlOrNull()?.host?.lowercase(Locale.ROOT) ?: return false
        return host == "siliconflow.cn" || host.endsWith(".siliconflow.cn") ||
            host == "siliconflow.com" || host.endsWith(".siliconflow.com")
    }

    fun cleanTranscriptionText(rawText: String): String =
        rawText
            .replace(CONTROL_TOKEN_REGEX, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()

    fun parseTranscriptionText(rawBody: String): String {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return ""
        val extracted = if (trimmed.startsWith("{")) {
            JSONObject(trimmed).optString("text", "")
        } else {
            trimmed
        }
        return cleanTranscriptionText(extracted)
    }

    internal fun validateAsrSuccessPayload(rawBody: String, contentType: String = "") {
        val trimmed = rawBody.trim()
        val lower = trimmed.take(32).lowercase(Locale.ROOT)
        if (contentType.contains("html", ignoreCase = true) ||
            lower.startsWith("<!doctype") ||
            lower.startsWith("<html") ||
            lower.startsWith("<?xml")
        ) {
            throw IOException("服务端返回了网页内容而非识别结果（请检查接口地址或代理配置）")
        }
        if (trimmed.startsWith("{") || trimmed.startsWith("[") || contentType.contains("json", ignoreCase = true)) {
            val obj = runCatching { JSONObject(trimmed) }.getOrElse {
                throw IOException("云端识别返回了残缺或非对象 JSON：${trimmed.take(120)}")
            }
            val errField = obj.opt("error")
            if (errField != null && errField != JSONObject.NULL) {
                val hasErr = (errField is JSONObject && errField.length() > 0) ||
                    (errField is String && errField.isNotBlank())
                if (hasErr) {
                    throw IOException("接口在响应体中返回异常：${extractErrorDetail(trimmed)}")
                }
            }
            if (!obj.has("text") && !obj.has("segments")) {
                val detail = extractErrorDetail(trimmed).ifBlank { trimmed.take(160) }
                throw IOException("云端识别响应缺少 text/segments 字段：$detail")
            }
        }
    }

    internal fun parseRetryAfterMillis(
        headerValue: String?,
        maxMs: Long = 30_000L,
        nowMillis: () -> Long = System::currentTimeMillis,
    ): Long? {
        val raw = headerValue?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val seconds = raw.toDoubleOrNull()
        if (seconds != null) {
            if (seconds.isNaN() || seconds.isInfinite() || seconds < 0.0) return null
            return (seconds * 1000.0).toLong().coerceIn(0L, maxMs)
        }
        val instantMs = runCatching {
            ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        }.getOrNull() ?: return null
        return (instantMs - nowMillis()).coerceIn(0L, maxMs)
    }

    internal fun extractErrorDetail(rawBody: String): String {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("{")) {
            val fromJson = runCatching {
                val obj = JSONObject(trimmed)
                val nestedErr = obj.optJSONObject("error")
                listOf(
                    nestedErr?.optString("message", "").orEmpty(),
                    obj.optString("message", ""),
                    obj.optString("detail", ""),
                    obj.optString("error", "").takeIf { nestedErr == null }.orEmpty(),
                ).firstOrNull { it.isNotBlank() }.orEmpty()
            }.getOrDefault("")
            if (fromJson.isNotBlank()) return fromJson.trim().take(240)
        }
        return trimmed.take(240)
    }

    internal fun formatHttpError(
        statusCode: Int,
        httpMessage: String,
        rawBody: String,
        model: String,
        audioBytes: Int,
        durationMillis: Long,
        traceId: String = "",
    ): String {
        val detail = extractErrorDetail(rawBody)
        val metaParts = buildList {
            if (model.isNotBlank()) add("模型 $model")
            if (durationMillis > 0L) {
                add(String.format(Locale.US, "分片 %.1fs", durationMillis / 1000.0))
            }
            if (audioBytes > 0) {
                val kb = (audioBytes + 512) / 1024
                add(if (kb >= 1024) String.format(Locale.US, "%.1fMB", audioBytes / (1024.0 * 1024.0)) else "${kb.coerceAtLeast(1)}KB")
            }
            if (traceId.isNotBlank()) add("trace=$traceId")
        }
        val metaText = if (metaParts.isNotEmpty()) "，${metaParts.joinToString("，")}" else ""
        val reason = detail.ifBlank {
            val statusPhrase = httpMessage.trim().ifBlank { "无响应体" }
            "服务端未返回详情（$statusPhrase）"
        }
        val authHint = if (statusCode == 401 || statusCode == 403) {
            "；请检查 API Key 是否失效/停用，或是否混用了国内站(.cn)与国际站(.com)密钥，前往「设置 → 语音字幕」更新并测试连接"
        } else {
            ""
        }
        return "云端识别请求失败（HTTP $statusCode$metaText）：$reason$authHint"
    }

    private fun buildHttpException(
        endpoint: String,
        model: String,
        audioBytes: Int,
        durationMillis: Long,
        payload: HttpPayload,
    ): CloudAsrHttpException {
        val rawForMsg = if (payload.isRedirect) {
            "接口返回重定向 (${payload.location.orEmpty()})，已拒绝自动转发音频与密钥"
        } else {
            payload.body
        }
        val msg = formatHttpError(
            statusCode = payload.code,
            httpMessage = payload.message,
            rawBody = rawForMsg,
            model = model,
            audioBytes = audioBytes,
            durationMillis = durationMillis,
            traceId = payload.traceId,
        )
        val safeTarget = endpoint.toHttpUrlOrNull()?.let { "${it.host}${it.encodedPath}" } ?: endpoint
        AppLog.w(TAG, "$msg [endpoint=$safeTarget]")
        return CloudAsrHttpException(payload.code, payload.body, msg)
    }

    private fun readBoundedUtf8(body: ResponseBody?, maxBytes: Int): String {
        if (body == null) return ""
        val source = body.source()
        val baos = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = source.read(buf, 0, buf.size)
            if (n < 0) break
            total += n
            if (total > maxBytes) {
                throw IOException("云端识别响应体积超过上限（>${maxBytes / (1024 * 1024)}MB）")
            }
            baos.write(buf, 0, n)
        }
        return String(baos.toByteArray(), Charsets.UTF_8)
    }

    private suspend fun executeAndReadPayload(
        req: Request,
        httpClient: OkHttpClient = client,
        maxBodyBytes: Int = MAX_RESPONSE_BODY_BYTES,
    ): HttpPayload = suspendCancellableCoroutine { cont ->
        val call = httpClient.newCall(req)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) {
                    cont.resumeWithException(e)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use { resp ->
                        val traceId = listOf(
                            resp.header("x-siliconcloud-trace-id"),
                            resp.header("x-request-id"),
                            resp.header("x-trace-id"),
                            resp.header("cf-ray"),
                        ).firstOrNull { !it.isNullOrBlank() }.orEmpty().trim()
                        val body = readBoundedUtf8(resp.body, maxBodyBytes)
                        val payload = HttpPayload(
                            code = resp.code,
                            isSuccessful = resp.isSuccessful,
                            isRedirect = resp.isRedirect,
                            message = resp.message,
                            body = body,
                            traceId = traceId,
                            retryAfter = resp.header("Retry-After"),
                            contentType = resp.header("Content-Type").orEmpty(),
                            location = resp.header("Location"),
                            volcStatusCode = resp.header("X-Api-Status-Code").orEmpty(),
                            volcStatusMsg = resp.header("X-Api-Message").orEmpty(),
                        )
                        if (cont.isActive) {
                            cont.resume(payload)
                        }
                    }
                } catch (e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                } catch (e: Exception) {
                    if (cont.isActive) cont.resumeWithException(IOException(e.message ?: "读取云端响应失败", e))
                }
            }
        })
    }

    fun resolveAudioEndpoint(rawBaseUrl: String, engine: AsrEngine): String {
        val spec = EngineCatalog.findCloudAsr(engine)
        val candidate = rawBaseUrl.trim().ifBlank { spec?.defaultEndpoint.orEmpty() }
        if (engine == AsrEngine.SILICONFLOW_ASR || engine == AsrEngine.WHISPER_API) {
            return EndpointUrlPolicy.resolve(candidate, "/audio/transcriptions", spec?.name ?: engine.displayName)
        }
        return candidate
    }

    fun resolveDashScopeWs(rawBaseUrl: String, workspaceId: String): String {
        val custom = rawBaseUrl.trim()
        if (custom.startsWith("wss://", ignoreCase = true) || custom.startsWith("ws://", ignoreCase = true)) {
            return custom
        }
        val ws = workspaceId.trim()
        return if (ws.isBlank()) "wss://dashscope.aliyuncs.com/api-ws/v1/inference/"
        else "wss://$ws.cn-beijing.maas.aliyuncs.com/api-ws/v1/inference"
    }

    fun isoLanguageOf(code: String): String? {
        val raw = code.trim()
        if (raw.isEmpty() || raw.equals("auto", ignoreCase = true)) return null
        return raw.substringBefore('-').lowercase()
    }

    /** 设置页「保存并测试识别」真实握手校验（发送 0.5 秒 16kHz 静音采样）。 */
    suspend fun testConnection(
        engine: AsrEngine,
        endpoint: String,
        apiKey: String,
        model: String,
        appId: String,
        workspaceId: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val t0 = System.currentTimeMillis()
            val silence = FloatArray(WavEncoder.SAMPLE_RATE / 2)
            when (engine) {
                AsrEngine.SENSEVOICE_LOCAL -> return@runCatching "本地离线模型已就绪，无需测试网络连接"
                AsrEngine.SILICONFLOW_ASR, AsrEngine.WHISPER_API -> {
                    val url = resolveAudioEndpoint(endpoint, engine)
                    val isLocal = EndpointUrlPolicy.isLocalOrPrivateUrl(url)
                    val cleanKey = SubtitleKeyStore.sanitizeApiKey(apiKey)
                    if (!isLocal && cleanKey.isBlank()) {
                        throw IOException("请先填入 ${engine.displayName} API Key")
                    }
                    val chosenModel = model.trim().ifBlank {
                        EngineCatalog.findCloudAsr(engine)?.defaultModel ?: "whisper-1"
                    }
                    val wav = WavEncoder.encodePcm16leToWav(WavEncoder.toPcm16le(silence))
                    val formBuilder = MultipartBody.Builder()
                        .setType(MultipartBody.FORM)
                        .addFormDataPart("file", "ping.wav", wav.toRequestBody("audio/wav".toMediaType()))
                        .addFormDataPart("model", chosenModel)
                    if (!isSiliconFlowEndpoint(engine, url)) {
                        formBuilder.addFormDataPart("response_format", "json")
                    }
                    val req = Request.Builder()
                        .url(url)
                        .apply { if (cleanKey.isNotBlank()) header("Authorization", "Bearer $cleanKey") }
                        .post(formBuilder.build())
                        .build()
                    val resp = executeAndReadPayload(req)
                    if (!resp.isSuccessful) {
                        throw buildHttpException(
                            endpoint = url,
                            model = chosenModel,
                            audioBytes = wav.size,
                            durationMillis = 500L,
                            payload = resp,
                        )
                    }
                    validateAsrSuccessPayload(resp.body, resp.contentType)
                    val elapsed = System.currentTimeMillis() - t0
                    "${engine.displayName} 连接成功（模型 $chosenModel，${elapsed}ms）"
                }
                AsrEngine.FUNASR_CLOUD -> {
                    val cleanKey = SubtitleKeyStore.sanitizeApiKey(apiKey)
                    if (cleanKey.isBlank()) throw IOException("请先填入阿里云百炼 DashScope API Key")
                    val chosenModel = model.trim().ifBlank { "fun-asr-realtime" }
                    val wsUrl = resolveDashScopeWs(endpoint, workspaceId)
                    runDashScopeOneShot(wsUrl, cleanKey, chosenModel, "auto", WavEncoder.toPcm16le(silence))
                    val elapsed = System.currentTimeMillis() - t0
                    "阿里云百炼 FunASR 握手成功（模型 $chosenModel，${elapsed}ms）"
                }
                AsrEngine.VOLCENGINE_ASR -> {
                    val cleanKey = SubtitleKeyStore.sanitizeApiKey(apiKey)
                    if (appId.isBlank() || cleanKey.isBlank()) {
                        throw IOException("请同时填入火山引擎 AppID 与 Access Token")
                    }
                    val url = endpoint.trim().ifBlank {
                        "https://openspeech.bytedance.com/api/v3/auc/bigmodel/submit"
                    }
                    val audioB64 = Base64.getEncoder().encodeToString(
                        WavEncoder.encodePcm16leToWav(WavEncoder.toPcm16le(silence)),
                    )
                    val payload = JSONObject().apply {
                        put("audio", JSONObject().apply {
                            put("format", "wav")
                            put("data", audioB64)
                        })
                        put("request", JSONObject().apply {
                            put("model_name", model.trim().ifBlank { "bigmodel" })
                        })
                    }.toString()
                    val req = Request.Builder()
                        .url(url)
                        .header("X-Api-App-Key", appId.trim())
                        .header("X-Api-Access-Key", cleanKey)
                        .header("X-Api-Resource-Id", "volc.bigasr.auc")
                        .header("X-Api-Request-Id", UUID.randomUUID().toString())
                        .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    val resp = executeAndReadPayload(req)
                    if (!resp.isSuccessful || (resp.volcStatusCode.isNotEmpty() && !resp.volcStatusCode.startsWith("2000"))) {
                        throw IOException("火山接口异常（HTTP ${resp.code}, code=${resp.volcStatusCode}）：${resp.volcStatusMsg.ifBlank { resp.body.take(180) }}")
                    }
                    val elapsed = System.currentTimeMillis() - t0
                    "火山引擎豆包 ASR 凭据验证成功（${elapsed}ms）"
                }
            }
        }.onFailure { e ->
            if (e is CancellationException) throw e
        }
    }

    private fun buildMultipartRequest(
        endpoint: String,
        apiKey: String,
        model: String,
        audioBytes: ByteArray,
        fileName: String,
        mimeType: String,
        language: String?,
        responseFormat: String?,
    ): Request {
        val bodyBuilder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", fileName, audioBytes.toRequestBody(mimeType.toMediaType()))
            .addFormDataPart("model", model)
        if (!responseFormat.isNullOrBlank()) {
            bodyBuilder.addFormDataPart("response_format", responseFormat)
        }
        language?.let { isoLanguageOf(it) }?.let { bodyBuilder.addFormDataPart("language", it) }

        val multipart = bodyBuilder.build()
        val oneShotBody = object : okhttp3.RequestBody() {
            override fun contentType() = multipart.contentType()
            override fun contentLength(): Long = multipart.contentLength()
            override fun isOneShot(): Boolean = true
            override fun writeTo(sink: okio.BufferedSink) {
                multipart.writeTo(sink)
            }
        }

        val cleanKey = SubtitleKeyStore.sanitizeApiKey(apiKey)
        return Request.Builder()
            .url(endpoint)
            .apply { if (cleanKey.isNotBlank()) header("Authorization", "Bearer $cleanKey") }
            .post(oneShotBody)
            .build()
    }

    /**
     * 可取消、支持 429/5xx 指数退避重试的音频转写上传接口。
     *
     * - 硅基流动调用方传 `language = null, responseFormat = null`（仅传 `file` + `model`）；
     * - OpenAI Whisper / Groq / 自建服务可传 `responseFormat = "verbose_json"` 与 `language`。
     */
    suspend fun transcribeAudioBytes(
        endpoint: String,
        apiKey: String,
        model: String,
        audioBytes: ByteArray,
        fileName: String = "segment.wav",
        mimeType: String = "audio/wav",
        language: String? = null,
        responseFormat: String? = null,
        durationMillis: Long = 0L,
        maxRetries: Int = 4,
        baseRetryDelayMs: Long = 1_500L,
        httpClient: OkHttpClient = client,
        beforeAttempt: () -> Unit = {},
    ): String = withContext(Dispatchers.IO) {
        val maxAttempts = maxRetries.coerceAtLeast(0) + 1
        val maxNetworkRetries = minOf(2, maxRetries.coerceAtLeast(0))
        var networkFailures = 0
        val callClient = if (httpClient.retryOnConnectionFailure) {
            httpClient.newBuilder().retryOnConnectionFailure(false).build()
        } else {
            httpClient
        }

        for (attempt in 0 until maxAttempts) {
            currentCoroutineContext().ensureActive()
            beforeAttempt()
            val req = buildMultipartRequest(
                endpoint = endpoint,
                apiKey = apiKey,
                model = model,
                audioBytes = audioBytes,
                fileName = fileName,
                mimeType = mimeType,
                language = language,
                responseFormat = responseFormat,
            )
            try {
                val resp = executeAndReadPayload(req, callClient)
                if (resp.isSuccessful) {
                    validateAsrSuccessPayload(resp.body, resp.contentType)
                    return@withContext resp.body
                }
                val canRetryHttp = resp.code in RETRYABLE_HTTP_CODES && attempt < maxAttempts - 1
                if (canRetryHttp) {
                    val backoffMs = minOf(baseRetryDelayMs * (1L shl attempt), 20_000L)
                    val waitMs = parseRetryAfterMillis(resp.retryAfter) ?: backoffMs
                    AppLog.w(
                        TAG,
                        "云端识别收到 HTTP ${resp.code}（第 ${attempt + 1}/$maxAttempts 次），${waitMs}ms 后重试 [model=$model]",
                    )
                    delay(waitMs)
                } else {
                    throw buildHttpException(
                        endpoint = endpoint,
                        model = model,
                        audioBytes = audioBytes.size,
                        durationMillis = durationMillis,
                        payload = resp,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudAsrHttpException) {
                throw e
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                if (networkFailures < maxNetworkRetries && attempt < maxAttempts - 1) {
                    val waitMs = minOf(baseRetryDelayMs * (1L shl networkFailures), 10_000L)
                    networkFailures++
                    AppLog.w(TAG, "云端识别网络波动（${e.message}），${waitMs}ms 后重试 [model=$model]")
                    delay(waitMs)
                } else {
                    throw IOException("云端识别网络异常（模型 $model）：${e.message ?: e::class.java.simpleName}", e)
                }
            }
        }
        throw IOException("云端识别重试次数已耗尽（模型 $model）")
    }

    suspend fun transcribeAudioFileSuspend(
        endpoint: String,
        apiKey: String,
        model: String,
        language: String?,
        audioFile: File,
        mimeType: String = "audio/mpeg",
        responseFormat: String? = "verbose_json",
        durationMillis: Long = 0L,
        maxRetries: Int = 4,
        baseRetryDelayMs: Long = 1_500L,
        httpClient: OkHttpClient = client,
        beforeAttempt: () -> Unit = {},
    ): String = withContext(Dispatchers.IO) {
        val bytes = audioFile.readBytes()
        transcribeAudioBytes(
            endpoint = endpoint,
            apiKey = apiKey,
            model = model,
            audioBytes = bytes,
            fileName = audioFile.name,
            mimeType = mimeType,
            language = language,
            responseFormat = responseFormat,
            durationMillis = durationMillis,
            maxRetries = maxRetries,
            baseRetryDelayMs = baseRetryDelayMs,
            httpClient = httpClient,
            beforeAttempt = beforeAttempt,
        )
    }

    fun transcribeAudioFile(
        endpoint: String,
        apiKey: String,
        model: String,
        language: String,
        audioFile: File,
        mimeType: String = "audio/mpeg",
        responseFormat: String? = "verbose_json",
    ): String {
        val bytes = audioFile.readBytes()
        val req = buildMultipartRequest(
            endpoint = endpoint,
            apiKey = apiKey,
            model = model,
            audioBytes = bytes,
            fileName = audioFile.name,
            mimeType = mimeType,
            language = language,
            responseFormat = responseFormat,
        )

        client.newCall(req).execute().use { resp ->
            val raw = readBoundedUtf8(resp.body, MAX_RESPONSE_BODY_BYTES)
            val traceId = listOf(
                resp.header("x-siliconcloud-trace-id"),
                resp.header("x-request-id"),
                resp.header("x-trace-id"),
                resp.header("cf-ray"),
            ).firstOrNull { !it.isNullOrBlank() }.orEmpty().trim()
            val payload = HttpPayload(
                code = resp.code,
                isSuccessful = resp.isSuccessful,
                isRedirect = resp.isRedirect,
                message = resp.message,
                body = raw,
                traceId = traceId,
                retryAfter = resp.header("Retry-After"),
                contentType = resp.header("Content-Type").orEmpty(),
                location = resp.header("Location"),
                volcStatusCode = "",
                volcStatusMsg = "",
            )
            if (!payload.isSuccessful) {
                throw buildHttpException(
                    endpoint = endpoint,
                    model = model,
                    audioBytes = bytes.size,
                    durationMillis = 0L,
                    payload = payload,
                )
            }
            validateAsrSuccessPayload(payload.body, payload.contentType)
            return payload.body
        }
    }

    internal suspend fun runDashScopeOneShot(
        wsUrl: String,
        apiKey: String,
        model: String,
        language: String,
        pcm16: ByteArray,
    ): String? {
        val taskId = UUID.randomUUID().toString().replace("-", "")
        val done = CompletableDeferred<Result<String?>>()
        val sentences = StringBuilder()

        val cleanKey = SubtitleKeyStore.sanitizeApiKey(apiKey)
        val req = Request.Builder()
            .url(wsUrl)
            .header("Authorization", "Bearer $cleanKey")
            .header("X-DashScope-DataInspection", "enable")
            .build()

        val ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val params = JSONObject().apply {
                    put("format", "pcm")
                    put("sample_rate", WavEncoder.SAMPLE_RATE)
                    isoLanguageOf(language)?.let { put("language_hints", JSONArray().put(it)) }
                }
                val runTask = JSONObject().apply {
                    put("header", JSONObject().apply {
                        put("action", "run-task")
                        put("task_id", taskId)
                        put("streaming", "duplex")
                    })
                    put("payload", JSONObject().apply {
                        put("task_group", "audio")
                        put("task", "asr")
                        put("function", "recognition")
                        put("model", model.ifBlank { "fun-asr-realtime" })
                        put("parameters", params)
                        put("input", JSONObject())
                    })
                }
                webSocket.send(runTask.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val obj = JSONObject(text)
                    val header = obj.optJSONObject("header")
                    val event = header?.optString("event", "").orEmpty()
                    when (event) {
                        "task-started" -> {
                            val chunkSize = 3200
                            var off = 0
                            while (off < pcm16.size) {
                                val end = minOf(off + chunkSize, pcm16.size)
                                webSocket.send(pcm16.copyOfRange(off, end).toByteString())
                                off = end
                            }
                            val finish = JSONObject().apply {
                                put("header", JSONObject().apply {
                                    put("action", "finish-task")
                                    put("task_id", taskId)
                                    put("streaming", "duplex")
                                })
                                put("payload", JSONObject().put("input", JSONObject()))
                            }
                            webSocket.send(finish.toString())
                        }
                        "result-generated" -> {
                            val sentence = obj.optJSONObject("payload")
                                ?.optJSONObject("output")
                                ?.optJSONObject("sentence")
                            val sentenceEnd = sentence?.optBoolean("sentence_end", false) == true
                            val chunkText = sentence?.optString("text", "").orEmpty().trim()
                            if (sentenceEnd && chunkText.isNotBlank()) {
                                if (sentences.isNotEmpty()) sentences.append(' ')
                                sentences.append(chunkText)
                            }
                        }
                        "task-finished" -> {
                            done.complete(Result.success(sentences.toString().trim().takeIf { it.isNotBlank() }))
                            webSocket.close(1000, "done")
                        }
                        "task-failed" -> {
                            val msg = header?.optString("error_message", "FunASR 任务失败").orEmpty()
                            done.complete(Result.failure(IOException(msg)))
                            webSocket.close(1011, "failed")
                        }
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!done.isCompleted) {
                    val msg = t.message ?: "HTTP ${response?.code}"
                    done.complete(Result.failure(IOException(msg)))
                }
            }
        })

        return try {
            withTimeout(18_000L) {
                done.await().getOrThrow()
            }
        } finally {
            runCatching { ws.cancel() }
        }
    }
}
