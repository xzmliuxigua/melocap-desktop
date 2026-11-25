package com.liverec.desktop.translate

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.data.AsrEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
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
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit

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

/**
 * 云端 ASR 客户端：覆盖硅基流动 / OpenAI Whisper `/audio/transcriptions`、
 * 阿里云百炼 DashScope FunASR WebSocket、火山引擎语音接口。
 */
object CloudAsrClient {

    private const val TAG = "CloudAsrClient"

    private val client: OkHttpClient by lazy {
        Http.client.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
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
                    if (!isLocal && apiKey.isBlank()) {
                        throw IOException("请先填入 ${engine.displayName} API Key")
                    }
                    val chosenModel = model.trim().ifBlank {
                        EngineCatalog.findCloudAsr(engine)?.defaultModel ?: "whisper-1"
                    }
                    val wav = WavEncoder.encodePcm16leToWav(WavEncoder.toPcm16le(silence))
                    val form = MultipartBody.Builder()
                        .setType(MultipartBody.FORM)
                        .addFormDataPart("file", "ping.wav", wav.toRequestBody("audio/wav".toMediaType()))
                        .addFormDataPart("model", chosenModel)
                        .addFormDataPart("response_format", "json")
                        .build()
                    val req = Request.Builder()
                        .url(url)
                        .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer ${apiKey.trim()}") }
                        .post(form)
                        .build()
                    client.newCall(req).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) {
                            throw IOException("HTTP ${resp.code}: ${body.take(200)}")
                        }
                        val elapsed = System.currentTimeMillis() - t0
                        "${engine.displayName} 连接成功（模型 $chosenModel，${elapsed}ms）"
                    }
                }
                AsrEngine.FUNASR_CLOUD -> {
                    if (apiKey.isBlank()) throw IOException("请先填入阿里云百炼 DashScope API Key")
                    val chosenModel = model.trim().ifBlank { "fun-asr-realtime" }
                    val wsUrl = resolveDashScopeWs(endpoint, workspaceId)
                    runDashScopeOneShot(wsUrl, apiKey.trim(), chosenModel, "auto", WavEncoder.toPcm16le(silence))
                    val elapsed = System.currentTimeMillis() - t0
                    "阿里云百炼 FunASR 握手成功（模型 $chosenModel，${elapsed}ms）"
                }
                AsrEngine.VOLCENGINE_ASR -> {
                    if (appId.isBlank() || apiKey.isBlank()) {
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
                        .header("X-Api-Access-Key", apiKey.trim())
                        .header("X-Api-Resource-Id", "volc.bigasr.auc")
                        .header("X-Api-Request-Id", UUID.randomUUID().toString())
                        .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    client.newCall(req).execute().use { resp ->
                        val statusCode = resp.header("X-Api-Status-Code").orEmpty()
                        val statusMsg = resp.header("X-Api-Message").orEmpty()
                        val raw = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful || (statusCode.isNotEmpty() && !statusCode.startsWith("2000"))) {
                            throw IOException("火山接口异常（HTTP ${resp.code}, code=$statusCode）：${statusMsg.ifBlank { raw.take(180) }}")
                        }
                        val elapsed = System.currentTimeMillis() - t0
                        "火山引擎豆包 ASR 凭据验证成功（${elapsed}ms）"
                    }
                }
            }
        }
    }

    fun transcribeAudioFile(
        endpoint: String,
        apiKey: String,
        model: String,
        language: String,
        audioFile: File,
        mimeType: String = "audio/mpeg",
        responseFormat: String = "verbose_json",
    ): String {
        val bodyBuilder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", audioFile.name, audioFile.readBytes().toRequestBody(mimeType.toMediaType()))
            .addFormDataPart("model", model)
            .addFormDataPart("response_format", responseFormat)
        isoLanguageOf(language)?.let { bodyBuilder.addFormDataPart("language", it) }

        val req = Request.Builder()
            .url(endpoint)
            .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer ${apiKey.trim()}") }
            .post(bodyBuilder.build())
            .build()

        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("云端识别请求失败（HTTP ${resp.code}）：${raw.take(200)}")
            }
            return raw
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

        val req = Request.Builder()
            .url(wsUrl)
            .header("Authorization", "Bearer $apiKey")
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
