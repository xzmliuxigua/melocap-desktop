package com.liverec.desktop.translate

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.AsrEngine
import com.liverec.desktop.data.SubtitleModelConfig
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.postprocess.FFmpegEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 内置语音识别与双语字幕翻译执行引擎（零外部翻译软件联动，安装包不预装模型权重）。
 *
 * 完整贯通：
 * - 本地离线识别：6 种本地模型架构（`sherpa-onnx-offline.exe` / `whisper-cli.exe`）；
 * - 云端 ASR：阿里云百炼 FunASR (WebSocket)、硅基流动 SenseVoice、OpenAI/Groq/自建 Whisper；
 * - 字幕翻译：6 大商业 API + 4 大开源/局域网模型 + 微软/谷歌免密通道 + 仅识别跳过 + 专业术语库注入。
 */
object BuiltInSubtitleEngine {

    private const val TAG = "BuiltInSubtitleEngine"
    private const val CLOUD_CHUNK_SECONDS = 600
    private const val FUNASR_CHUNK_SECONDS = 45
    private const val TRANSLATE_BATCH_SIZE = 20
    private val TIMESTAMP_LINE_REGEX = Regex("""^\[(\d{2}):(\d{2}):(\d{2})[,.](\d{3})\s*-->\s*(\d{2}):(\d{2}):(\d{2})[,.](\d{3})]\s*(.+)$""")

    private val activeProcesses = ConcurrentHashMap.newKeySet<Process>()

    fun releaseMemory() {
        val snapshot = activeProcesses.toList()
        snapshot.forEach { proc ->
            runCatching { terminateProcessTree(proc) }
            activeProcesses.remove(proc)
        }
    }

    suspend fun recognize(
        video: File,
        options: SubtitleOptions,
        onProgress: (String, Float) -> Unit = { _, _ -> },
    ): SubtitleResult = withContext(Dispatchers.IO) {
        check(options.moduleEnabled) { "内置字幕模块已卸载关闭，请在设置 -> 语音字幕中重新启用" }
        require(video.isFile) { "视频文件不存在：${video.name}" }

        val runtimeRoot = options.runtimeRoot.takeIf { it.isNotBlank() }?.let(::File)
            ?: BuiltInSubtitleRuntime.root()
        val ffmpegBin = FFmpegEngine.resolveFfmpegPath(options.ffmpegPath)
        val cacheParent = BuiltInSubtitleRuntime.cacheDir(runtimeRoot).apply { mkdirs() }
        val workDir = Files.createTempDirectory(cacheParent.toPath(), "job-").toFile()

        try {
            val warnings = mutableListOf<String>()
            val modelCfg = options.subtitleModel
            val useCloud = options.engineMode == "cloud" || modelCfg.asrEngine != AsrEngine.SENSEVOICE_LOCAL

            val baseCues = if (useCloud) {
                recognizeCloud(video, options, ffmpegBin, workDir, warnings, onProgress)
            } else {
                recognizeLocal(video, options, ffmpegBin, runtimeRoot, workDir, onProgress)
            }

            if (baseCues.isEmpty()) {
                return@withContext SubtitleResult(emptyList(), warnings)
            }

            if (options.recognizeOnly || !options.translate) {
                return@withContext SubtitleResult(baseCues, warnings)
            }

            val canonicalProvider = ModelPresets.canonicalTranslationId(modelCfg.translationProvider)
            if (canonicalProvider == "NONE") {
                return@withContext SubtitleResult(baseCues, warnings)
            }

            if (!options.allowNetwork && !isLocalTranslationEndpoint(modelCfg, options)) {
                warnings += "未开启「允许联网」，已跳过在线翻译并保留原文"
                return@withContext SubtitleResult(baseCues, warnings)
            }

            val effectiveCfg = resolveEffectiveTranslationConfig(options)
            val resolvedKey = options.translateApiKey.trim().ifBlank {
                SubtitleKeys.getTranslationKeyFor(canonicalProvider, canonicalProvider)
            }

            val (translated, transWarnings) = SubtitleTranslator.translateCuesWithWarnings(
                cues = baseCues,
                cfg = effectiveCfg,
                apiKey = resolvedKey,
                onProgress = onProgress,
            )
            warnings += transWarnings
            SubtitleResult(translated, warnings)
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                workDir.deleteRecursively()
            }
        }
    }

    private fun isLocalTranslationEndpoint(cfg: SubtitleModelConfig, options: SubtitleOptions): Boolean {
        val canonical = ModelPresets.canonicalTranslationId(cfg.translationProvider)
        if (EngineCatalog.isKeylessTranslation(canonical)) return false
        val slot = EngineCatalog.resolveTranslationSlot(cfg, canonical)
        val raw = options.translateApiUrl.ifBlank { cfg.translationBaseUrl.ifBlank { slot.baseUrl } }
        val endpoint = SubtitleTranslator.resolveTranslationEndpoint(canonical, raw)
        return endpoint.isNotBlank() && EndpointUrlPolicy.isLocalOrPrivateUrl(endpoint)
    }

    private fun resolveEffectiveTranslationConfig(options: SubtitleOptions): SubtitleModelConfig {
        val m = options.subtitleModel
        val legacyUrl = options.translateApiUrl.trim()
        val legacyModel = options.translateModel.trim()
        val targetLang = options.targetLanguage.ifBlank { m.targetLang.ifBlank { "zh-Hans" } }
        val useLegacyOverride = legacyUrl.isNotEmpty() && m.translationBaseUrl.isBlank()
        return if (useLegacyOverride) {
            m.copy(
                enableTranslation = true,
                translationProvider = "OPENAI_CUSTOM",
                translationBaseUrl = legacyUrl,
                translationModel = legacyModel.ifBlank { m.translationModel },
                targetLang = targetLang,
            )
        } else {
            m.copy(
                enableTranslation = true,
                targetLang = targetLang,
            )
        }
    }

    private suspend fun recognizeLocal(
        video: File,
        options: SubtitleOptions,
        ffmpegBin: String,
        runtimeRoot: File,
        workDir: File,
        onProgress: (String, Float) -> Unit,
    ): List<SubtitleCue> {
        val storage = BuiltInSubtitleRuntime.inspectStorage(runtimeRoot)
        val runtimeExe = storage.runtimes.firstOrNull()
            ?: error("未找到本地识别引擎，请在「设置 -> 语音字幕」导入 sherpa-onnx-offline.exe 或 whisper-cli.exe")

        val preset = LocalAsrModelCatalog.getPresetById(rootDir = runtimeRoot, modelId = options.subtitleModel.asrLocalModelId)
        val probed = LocalAsrModelCatalog.probe(runtimeRoot, preset.id)
        val fallbackEntry = BuiltInSubtitleRuntime.matchModel(storage.models, options.asrModel)
        val effectiveProbe = when {
            probed.isReady -> probed
            fallbackEntry != null -> LocalAsrProbeResult(
                isReady = true,
                modelDir = if (fallbackEntry.isDirectory) fallbackEntry else fallbackEntry.parentFile,
                files = if (fallbackEntry.isFile) mapOf("model_entry" to fallbackEntry) else emptyMap(),
            )
            else -> error("未找到本地识别模型，请在「设置 -> 语音字幕 -> 语音识别 (ASR)」导入")
        }

        onProgress("提取音频", 0.1f)
        val wavFile = File(workDir, "audio.wav")
        val extractArgs = listOf(
            ffmpegBin, "-nostdin", "-y",
            "-i", video.absolutePath,
            "-vn", "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le",
            wavFile.absolutePath,
        )
        val extractResult = runControlledProcess(extractArgs, workDir, timeoutMillis = 30 * 60 * 1000L)
        check(extractResult.exitCode == 0 && wavFile.isFile && wavFile.length() > 44L) {
            "音频提取失败：${extractResult.diagnosticLine.ifBlank { "文件无音轨或已损坏" }}"
        }

        onProgress("本地识别", 0.35f)
        val outPrefix = File(workDir, "transcript")
        val modelArg = effectiveProbe.files["whisper_ggml"]
            ?: effectiveProbe.files["model_entry"]
            ?: effectiveProbe.modelDir
            ?: fallbackEntry
            ?: error("本地模型文件不可用")
        val cmd = buildLocalCliCommand(
            runtimeExe = runtimeExe,
            modelEntry = modelArg,
            wavFile = wavFile,
            outPrefix = outPrefix,
            language = options.language,
            architecture = preset.architecture,
            archFiles = effectiveProbe.files,
        )
        val asrResult = runControlledProcess(cmd, runtimeExe.parentFile ?: workDir, timeoutMillis = 6 * 60 * 60 * 1000L)
        val srtFile = File("${outPrefix.absolutePath}.srt").takeIf { it.isFile }
        if (asrResult.exitCode != 0 && srtFile == null) {
            error("本地识别进程退出异常（code=${asrResult.exitCode}）：${asrResult.diagnosticLine.ifBlank { runtimeExe.name }}")
        }

        onProgress("整理字幕", 0.85f)
        return parseLocalAsrOutput(srtFile, asrResult.stdout)
    }

    internal fun buildLocalCliCommand(
        runtimeExe: File,
        modelEntry: File,
        wavFile: File,
        outPrefix: File,
        language: String,
        architecture: LocalAsrArch = LocalAsrArch.SENSE_VOICE,
        archFiles: Map<String, File> = emptyMap(),
    ): List<String> {
        val exeLower = runtimeExe.name.lowercase()
        val lang = language.trim().ifBlank { "auto" }
        if (exeLower.contains("sherpa")) {
            val modelDir = if (modelEntry.isDirectory) modelEntry else modelEntry.parentFile
            val detected = LocalAsrModelCatalog.detectArchitecture(modelDir)
            val resolvedArch = detected?.first ?: architecture
            val files = archFiles.ifEmpty { detected?.second.orEmpty() }
            val tokens = files["tokens_file"] ?: File(modelDir, "tokens.txt")

            return buildList {
                add(runtimeExe.absolutePath)
                if (tokens.isFile) add("--tokens=${tokens.absolutePath}")
                when (resolvedArch) {
                    LocalAsrArch.PARAFORMER -> {
                        val mdl = files["model_file"] ?: modelEntry
                        add("--paraformer=${mdl.absolutePath}")
                    }
                    LocalAsrArch.WHISPER -> {
                        val enc = files["encoder_file"]
                        val dec = files["decoder_file"]
                        if (enc != null && dec != null) {
                            add("--whisper-encoder=${enc.absolutePath}")
                            add("--whisper-decoder=${dec.absolutePath}")
                            if (!lang.equals("auto", ignoreCase = true)) add("--whisper-language=$lang")
                        }
                    }
                    LocalAsrArch.MOONSHINE -> {
                        files["prep_file"]?.let { add("--moonshine-preprocessor=${it.absolutePath}") }
                        files["enc_file"]?.let { add("--moonshine-encoder=${it.absolutePath}") }
                        files["uncached_file"]?.let { add("--moonshine-uncached-decoder=${it.absolutePath}") }
                        files["cached_file"]?.let { add("--moonshine-cached-decoder=${it.absolutePath}") }
                    }
                    LocalAsrArch.FIRE_RED_ASR -> {
                        files["encoder_file"]?.let { add("--fire-red-asr-encoder=${it.absolutePath}") }
                        files["decoder_file"]?.let { add("--fire-red-asr-decoder=${it.absolutePath}") }
                    }
                    LocalAsrArch.QWEN3_ASR, LocalAsrArch.SENSE_VOICE -> {
                        val senseOnnx = files["model_file"]
                            ?: modelDir.listFiles().orEmpty().firstOrNull { it.isFile && it.extension.equals("onnx", true) && !it.name.contains("vad") }
                            ?: modelEntry
                        add("--sense-voice-model=${senseOnnx.absolutePath}")
                        add("--sense-voice-use-itn=1")
                        if (!lang.equals("auto", ignoreCase = true)) add("--sense-voice-language=$lang")
                    }
                }
                add(wavFile.absolutePath)
            }
        }

        val resolvedModel = archFiles["whisper_ggml"] ?: if (modelEntry.isDirectory) {
            modelEntry.walkTopDown().firstOrNull {
                it.isFile && it.extension.lowercase() in setOf("bin", "gguf")
            } ?: error("模型目录中缺少 .bin 或 .gguf 模型文件：${modelEntry.name}")
        } else {
            modelEntry
        }

        return buildList {
            add(runtimeExe.absolutePath)
            addAll(listOf("-m", resolvedModel.absolutePath))
            addAll(listOf("-f", wavFile.absolutePath))
            addAll(listOf("-l", lang))
            add("-osrt")
            addAll(listOf("-of", outPrefix.absolutePath))
        }
    }

    private suspend fun recognizeCloud(
        video: File,
        options: SubtitleOptions,
        ffmpegBin: String,
        workDir: File,
        warnings: MutableList<String>,
        onProgress: (String, Float) -> Unit,
    ): List<SubtitleCue> {
        val m = options.subtitleModel
        val engine = if (m.asrEngine != AsrEngine.SENSEVOICE_LOCAL) m.asrEngine else AsrEngine.WHISPER_API
        val slot = EngineCatalog.resolveAsrSlot(m, engine)
        val rawEndpoint = options.asrApiUrl.ifBlank { m.asrEndpoint.ifBlank { slot.endpoint } }
        val model = options.asrModel.ifBlank { m.asrModel.ifBlank { slot.model } }
        val apiKey = options.asrApiKey.trim().ifBlank {
            SubtitleKeys.getAsrKeyFor(engine.id, engine.id)
        }
        val workspaceId = slot.workspaceId.ifBlank { m.asrWorkspaceId }

        val allowPrivateLocal = engine in setOf(AsrEngine.WHISPER_API, AsrEngine.SILICONFLOW_ASR) &&
            rawEndpoint.isNotBlank() && EndpointUrlPolicy.isLocalOrPrivateUrl(rawEndpoint)
        if (!allowPrivateLocal) {
            check(options.allowNetwork) { "未开启「允许联网」，无法使用在线语音识别" }
        }

        if (engine == AsrEngine.VOLCENGINE_ASR) {
            warnings += "火山引擎当前提供凭据配置与连通性测试；批处理识别建议使用阿里云百炼 FunASR、硅基流动或 Whisper API"
            return emptyList()
        }

        if (engine == AsrEngine.FUNASR_CLOUD) {
            check(apiKey.isNotBlank()) { "请先在「核心引擎配置 -> 语音识别 (ASR)」配置阿里云百炼 API Key" }
            val wsUrl = CloudAsrClient.resolveDashScopeWs(rawEndpoint, workspaceId)
            onProgress("切分音频", 0.08f)
            val chunkPattern = File(workDir, "funasr_%03d.wav")
            val splitArgs = listOf(
                ffmpegBin, "-nostdin", "-y",
                "-i", video.absolutePath,
                "-vn", "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le",
                "-f", "segment", "-segment_time", FUNASR_CHUNK_SECONDS.toString(),
                chunkPattern.absolutePath,
            )
            val splitRes = runControlledProcess(splitArgs, workDir, timeoutMillis = 30 * 60 * 1000L)
            val chunks = workDir.listFiles { f -> f.isFile && f.name.startsWith("funasr_") && f.name.endsWith(".wav") }
                ?.sortedBy { it.name }
                .orEmpty()
            check(splitRes.exitCode == 0 && chunks.isNotEmpty()) {
                "音频提取失败：${splitRes.diagnosticLine.ifBlank { "文件无可用音轨" }}"
            }
            val cues = mutableListOf<SubtitleCue>()
            var offsetMillis = 0L
            chunks.forEachIndexed { idx, chunk ->
                currentCoroutineContext().ensureActive()
                val prog = 0.15f + 0.65f * (idx.toFloat() / chunks.size.coerceAtLeast(1))
                onProgress("阿里 FunASR 识别 (${idx + 1}/${chunks.size})", prog)
                val durMs = MediaProbe.probe(chunk, ffmpegBin).durationMillis.takeIf { it > 0L }
                    ?: (FUNASR_CHUNK_SECONDS * 1000L)
                val pcm = WavEncoder.stripWavHeaderToPcm16le(chunk)
                if (pcm.isNotEmpty()) {
                    val text = runCatching {
                        CloudAsrClient.runDashScopeOneShot(wsUrl, apiKey, model, options.language, pcm)
                    }.onFailure { e ->
                        if (e is CancellationException) throw e
                        warnings += "第 ${idx + 1} 段云端识别失败：${e.message}"
                    }.getOrNull()
                    if (!text.isNullOrBlank()) {
                        cues += SubtitleCue(offsetMillis, offsetMillis + durMs, text.trim())
                    }
                }
                offsetMillis += durMs
            }
            return cues
        }

        val resolvedEndpoint = CloudAsrClient.resolveAudioEndpoint(rawEndpoint, engine)
        check(resolvedEndpoint.isNotBlank() && model.isNotBlank()) { "请先在设置中配置在线识别接口与模型名称" }
        val baseUrl = normalizeApiBaseUrl(resolvedEndpoint)

        onProgress("切分音频", 0.08f)
        val chunkPattern = File(workDir, "chunk_%03d.mp3")
        val splitArgs = listOf(
            ffmpegBin, "-nostdin", "-y",
            "-i", video.absolutePath,
            "-vn", "-ac", "1", "-ar", "16000",
            "-c:a", "libmp3lame", "-b:a", "64k",
            "-f", "segment", "-segment_time", CLOUD_CHUNK_SECONDS.toString(),
            chunkPattern.absolutePath,
        )
        val splitRes = runControlledProcess(splitArgs, workDir, timeoutMillis = 30 * 60 * 1000L)
        val chunks = workDir.listFiles { f -> f.isFile && f.name.startsWith("chunk_") && f.name.endsWith(".mp3") }
            ?.sortedBy { it.name }
            .orEmpty()
        check(splitRes.exitCode == 0 && chunks.isNotEmpty()) {
            "音频分段提取失败：${splitRes.diagnosticLine.ifBlank { "文件无可用音轨" }}"
        }

        val cues = mutableListOf<SubtitleCue>()
        var offsetMillis = 0L
        chunks.forEachIndexed { idx, chunk ->
            currentCoroutineContext().ensureActive()
            val baseProg = 0.15f + 0.65f * (idx.toFloat() / chunks.size.coerceAtLeast(1))
            onProgress("云端识别 (${idx + 1}/${chunks.size})", baseProg)

            val responseJson = CloudAsrClient.transcribeAudioFile(
                endpoint = "$baseUrl/audio/transcriptions",
                apiKey = apiKey,
                model = model,
                language = options.language,
                audioFile = chunk,
            )
            cues += parseVerboseJsonTranscription(responseJson, offsetMillis)

            val chunkDuration = MediaProbe.probe(chunk, ffmpegBin).durationMillis
                .takeIf { it > 0L } ?: (CLOUD_CHUNK_SECONDS * 1000L)
            offsetMillis += chunkDuration
        }
        return cues
    }

    internal fun normalizeApiBaseUrl(raw: String): String {
        var trimmed = raw.trim().trimEnd('/')
        val suffixes = listOf("/audio/transcriptions", "/chat/completions")
        suffixes.forEach { sfx ->
            if (trimmed.endsWith(sfx, ignoreCase = true)) {
                trimmed = trimmed.substring(0, trimmed.length - sfx.length).trimEnd('/')
            }
        }
        return trimmed
    }

    internal fun parseVerboseJsonTranscription(jsonText: String, offsetMillis: Long = 0L): List<SubtitleCue> {
        val root = JSONObject(jsonText)
        val segments = root.optJSONArray("segments")
        if (segments != null && segments.length() > 0) {
            val list = ArrayList<SubtitleCue>(segments.length())
            for (i in 0 until segments.length()) {
                val seg = segments.optJSONObject(i) ?: continue
                val startSec = seg.optDouble("start", -1.0)
                val endSec = seg.optDouble("end", -1.0)
                val text = seg.optString("text", "").trim()
                if (startSec < 0.0 || endSec <= startSec || text.isBlank()) continue
                val sMs = offsetMillis + (startSec * 1000.0).toLong()
                val eMs = offsetMillis + (endSec * 1000.0).toLong()
                if (eMs > sMs) list += SubtitleCue(sMs, eMs, text)
            }
            if (list.isNotEmpty()) return list
        }
        val fullText = root.optString("text", "").trim()
        return if (fullText.isNotBlank()) listOf(SubtitleCue(offsetMillis, offsetMillis + 5000L, fullText)) else emptyList()
    }

    internal fun parseLocalAsrOutput(srtFile: File?, stdoutText: String): List<SubtitleCue> {
        if (srtFile != null && srtFile.isFile) {
            val fromSrt = parseSrt(srtFile.readText(Charsets.UTF_8))
            if (fromSrt.isNotEmpty()) return fromSrt
        }
        val asSrt = parseSrt(stdoutText)
        if (asSrt.isNotEmpty()) return asSrt

        val cues = mutableListOf<SubtitleCue>()
        stdoutText.lineSequence().forEach { raw ->
            val match = TIMESTAMP_LINE_REGEX.matchEntire(raw.trim()) ?: return@forEach
            val g = match.groupValues
            val start = (g[1].toLong() * 3600 + g[2].toLong() * 60 + g[3].toLong()) * 1000L + g[4].toLong()
            val end = (g[5].toLong() * 3600 + g[6].toLong() * 60 + g[7].toLong()) * 1000L + g[8].toLong()
            val txt = g[9].trim()
            if (end > start && txt.isNotBlank()) {
                cues += SubtitleCue(start, end, txt)
            }
        }
        if (cues.isNotEmpty()) return cues

        // 兜底：sherpa-onnx-offline JSON 文本输出
        val trimmedOut = stdoutText.trim()
        if (trimmedOut.contains("\"text\"")) {
            val extracted = runCatching {
                trimmedOut.lineSequence().mapNotNull { ln ->
                    runCatching { JSONObject(ln.trim()).optString("text", "").trim().takeIf { it.isNotBlank() } }.getOrNull()
                }.joinToString(" ")
            }.getOrNull()
            if (!extracted.isNullOrBlank()) {
                return listOf(SubtitleCue(0L, 5000L, extracted))
            }
        }
        return emptyList()
    }

    internal fun buildTranslationPromptMessages(batch: List<SubtitleCue>, targetLanguage: String): JSONArray {
        val targetLabel = when (targetLanguage.trim()) {
            "zh-Hans", "" -> "Simplified Chinese"
            "zh-Hant" -> "Traditional Chinese"
            else -> targetLanguage.trim()
        }
        val items = JSONArray()
        batch.forEachIndexed { idx, cue ->
            items.put(JSONObject().put("i", idx).put("text", cue.source))
        }
        return JSONArray()
            .put(
                JSONObject()
                    .put("role", "system")
                    .put(
                        "content",
                        "You are a concise subtitle translator. Translate each item's `text` into $targetLabel. " +
                            "Return ONLY a JSON array of {\"i\": index, \"translation\": \"...\"} objects preserving exact indices.",
                    ),
            )
            .put(JSONObject().put("role", "user").put("content", items.toString()))
    }

    internal fun applyBatchTranslations(batch: List<SubtitleCue>, responseBodyJson: String): List<SubtitleCue> {
        val root = JSONObject(responseBodyJson)
        val content = root.getJSONArray("choices")
            .getJSONObject(0)
            .getJSONObject("message")
            .getString("content")
            .trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        val translatedByIndex = HashMap<Int, String>(batch.size)
        val startIdx = content.indexOf('[')
        val endIdx = content.lastIndexOf(']')
        if (startIdx >= 0 && endIdx > startIdx) {
            val arr = JSONArray(content.substring(startIdx, endIdx + 1))
            for (k in 0 until arr.length()) {
                val obj = arr.optJSONObject(k)
                if (obj != null && obj.has("i")) {
                    translatedByIndex[obj.getInt("i")] = obj.optString("translation", "").trim()
                } else if (k < batch.size) {
                    val text = arr.optString(k, "").trim()
                    if (text.isNotBlank()) translatedByIndex[k] = text
                }
            }
        }
        return batch.mapIndexed { idx, cue ->
            val t = translatedByIndex[idx].orEmpty()
            if (t.isNotBlank()) cue.copy(translation = t) else cue
        }
    }

    private data class ProcessResult(val exitCode: Int, val stdout: String, val diagnosticLine: String)

    private suspend fun runControlledProcess(
        command: List<String>,
        workDir: File,
        timeoutMillis: Long,
    ): ProcessResult {
        var process: Process? = null
        val outBuf = StringBuilder()
        var lastLine = ""
        return try {
            val proc = ProcessBuilder(command)
                .directory(workDir)
                .redirectErrorStream(true)
                .start()
            process = proc
            activeProcesses += proc

            val readerThread = Thread {
                runCatching {
                    proc.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                        lines.forEach { line ->
                            if (line.isNotBlank()) lastLine = line.trim()
                            if (outBuf.length < 512 * 1024) {
                                outBuf.append(line).append('\n')
                            }
                        }
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }

            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
            while (proc.isAlive) {
                currentCoroutineContext().ensureActive()
                if (System.nanoTime() > deadline) {
                    terminateProcessTree(proc)
                    error("内置字幕子进程执行超时")
                }
                delay(50)
            }
            readerThread.join(1000)
            ProcessResult(proc.exitValue(), outBuf.toString(), lastLine)
        } finally {
            process?.let { proc ->
                activeProcesses.remove(proc)
                if (proc.isAlive) {
                    terminateProcessTree(proc)
                }
            }
        }
    }

    private fun terminateProcessTree(proc: Process) {
        runCatching {
            proc.toHandle().descendants().use { stream ->
                stream.toList().asReversed().forEach { it.destroyForcibly() }
            }
        }
        runCatching { proc.destroyForcibly() }
        runCatching { proc.waitFor(2, TimeUnit.SECONDS) }
    }
}
