package com.liverec.desktop.translate

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.AsrEngine
import com.liverec.desktop.data.SubtitleModelConfig
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.postprocess.FFmpegEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 内置语音识别与双语字幕翻译执行引擎（零外部翻译软件联动，安装包不预装模型权重）。
 *
 * 完整贯通：
 * - 本地离线识别：本地模型多架构（`sherpa-onnx-offline.exe` / `whisper-cli.exe`）；
 * - 云端 ASR：阿里云百炼 FunASR (WebSocket)、硅基流动 SenseVoice、OpenAI/Groq/自建 Whisper；
 * - 字幕翻译：6 大商业 API + 5 大本机/局域网 Ollama 开源模型 + 微软/谷歌免密通道 + 仅识别跳过 + 专业术语库注入。
 */
object BuiltInSubtitleEngine {

    private const val TAG = "BuiltInSubtitleEngine"
    private const val CLOUD_CHUNK_SECONDS = 600
    private const val FUNASR_CHUNK_SECONDS = 45
    private const val TRANSLATE_BATCH_SIZE = 20
    private val TIMESTAMP_LINE_REGEX = Regex("""^\[(\d{2}):(\d{2}):(\d{2})[,.](\d{3})\s*-->\s*(\d{2}):(\d{2}):(\d{2})[,.](\d{3})]\s*(.+)$""")
    private val SIL_TAG_REGEX = Regex("""<sil>""", RegexOption.IGNORE_CASE)
    private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")

    private val activeProcesses = ConcurrentHashMap.newKeySet<Process>()
    private val activeJobs = ConcurrentHashMap.newKeySet<Job>()

    fun releaseMemory() {
        activeJobs.toList().forEach { job ->
            runCatching { job.cancel(CancellationException("内置字幕模块已停止并释放内存")) }
            activeJobs.remove(job)
        }
        val snapshot = activeProcesses.toList()
        snapshot.forEach { proc ->
            runCatching { terminateProcessTree(proc) }
            activeProcesses.remove(proc)
        }
    }

    suspend fun recognize(
        video: File,
        options: SubtitleOptions,
        authorize: () -> Unit = {},
        onProgress: (String, Float) -> Unit = { _, _ -> },
    ): SubtitleResult = withContext(Dispatchers.IO) {
        check(options.moduleEnabled) { "内置字幕模块已卸载关闭，请在设置 -> 语音字幕中重新启用" }
        authorize()
        require(video.isFile) { "视频文件不存在：${video.name}" }

        val runtimeRoot = options.runtimeRoot.takeIf { it.isNotBlank() }?.let(::File)
            ?: BuiltInSubtitleRuntime.root()
        val ffmpegBin = FFmpegEngine.resolveFfmpegPath(options.ffmpegPath)
        val cacheParent = BuiltInSubtitleRuntime.cacheDir(runtimeRoot).apply { mkdirs() }
        val workDir = Files.createTempDirectory(cacheParent.toPath(), "job-").toFile()
        val jobHandle = currentCoroutineContext()[Job]
        if (jobHandle != null) activeJobs += jobHandle

        try {
            val warnings = mutableListOf<String>()
            val modelCfg = options.subtitleModel
            val useCloud = options.engineMode == "cloud" || modelCfg.asrEngine != AsrEngine.SENSEVOICE_LOCAL

            val baseCues = if (useCloud) {
                recognizeCloud(video, options, ffmpegBin, workDir, warnings, authorize, onProgress)
            } else {
                recognizeLocal(video, options, ffmpegBin, runtimeRoot, workDir, onProgress)
            }

            if (baseCues.isEmpty()) {
                return@withContext SubtitleResult(emptyList(), warnings)
            }

            if (options.recognizeOnly || !options.translate) {
                return@withContext SubtitleResult(baseCues, warnings)
            }

            val effectiveCfg = resolveEffectiveTranslationConfig(options)
            val canonicalProvider = ModelPresets.canonicalTranslationId(effectiveCfg.translationProvider)
            if (canonicalProvider == "NONE") {
                return@withContext SubtitleResult(baseCues, warnings)
            }

            if (!options.allowNetwork && !isLocalTranslationEndpoint(effectiveCfg)) {
                warnings += "未开启「允许联网（在线识别与翻译）」，已跳过在线翻译并保留原文"
                return@withContext SubtitleResult(baseCues, warnings)
            }
            authorize()

            val resolvedKey = SubtitleKeyStore.sanitizeApiKey(options.translateApiKey).ifBlank {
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
            if (jobHandle != null) activeJobs.remove(jobHandle)
            withContext(NonCancellable + Dispatchers.IO) {
                workDir.deleteRecursively()
            }
        }
    }

    internal fun isLocalTranslationEndpoint(cfg: SubtitleModelConfig): Boolean {
        val canonical = ModelPresets.canonicalTranslationId(cfg.translationProvider)
        if (EngineCatalog.isKeylessTranslation(canonical)) return false
        val slot = EngineCatalog.resolveTranslationSlot(cfg, canonical)
        val raw = cfg.translationBaseUrl.ifBlank { slot.baseUrl }
        val endpoint = SubtitleTranslator.resolveTranslationEndpoint(canonical, raw)
        return endpoint.isNotBlank() && EndpointUrlPolicy.isLocalOrPrivateUrl(endpoint)
    }

    internal fun resolveEffectiveTranslationConfig(options: SubtitleOptions): SubtitleModelConfig {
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
        val binding = BuiltInSubtitleRuntime.resolveLocalBinding(
            rootDir = runtimeRoot,
            modelConfig = options.subtitleModel,
            legacyAsrModel = options.asrModel,
            usage = storage,
        )
        val modelEntry = binding.modelEntry
            ?: error("未找到本地识别模型，请在「设置 -> 语音字幕 -> 语音识别 (ASR)」导入")
        val runtimeExe = binding.compatibleRuntime
            ?: error(
                if (storage.availableRuntimes.isEmpty()) {
                    "未找到本地识别引擎，请导入 ${binding.requiredRuntimeHint}"
                } else {
                    "当前模型需要 ${binding.requiredRuntimeHint} 离线引擎，引擎目录中暂无兼容程序"
                },
            )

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
        val needsAsciiStage = needsAsciiPathStaging(
            modelEntry = modelEntry,
            wavFile = wavFile,
            archFiles = binding.archFiles,
            extraFiles = listOf(outPrefix),
        )
        val (cmd, procWorkDir, effectiveOutPrefix) = if (needsAsciiStage) {
            val stageDir = File(workDir, "s").apply { mkdirs() }
            val staged = stageFilesForAsciiCli(
                stageDir = stageDir,
                modelEntry = modelEntry,
                wavFile = wavFile,
                architecture = binding.architecture,
                archFiles = binding.archFiles,
            )
            val stagedOutPrefix = File(stageDir, "transcript")
            Triple(
                buildLocalCliCommand(
                    runtimeExe = runtimeExe,
                    modelEntry = staged.modelEntry,
                    wavFile = staged.wavFile,
                    outPrefix = stagedOutPrefix,
                    language = options.language,
                    architecture = binding.architecture,
                    archFiles = staged.archFiles,
                    relativeToDir = stageDir,
                ),
                stageDir,
                stagedOutPrefix,
            )
        } else {
            Triple(
                buildLocalCliCommand(
                    runtimeExe = runtimeExe,
                    modelEntry = modelEntry,
                    wavFile = wavFile,
                    outPrefix = outPrefix,
                    language = options.language,
                    architecture = binding.architecture,
                    archFiles = binding.archFiles,
                ),
                runtimeExe.parentFile ?: workDir,
                outPrefix,
            )
        }
        val asrResult = runControlledProcess(cmd, procWorkDir, timeoutMillis = 6 * 60 * 60 * 1000L)
        val srtFile = File("${effectiveOutPrefix.absolutePath}.srt").takeIf { it.isFile }
        if (asrResult.exitCode != 0 && srtFile == null) {
            error("本地识别进程退出异常（code=${asrResult.exitCode}）：${asrResult.diagnosticLine.ifBlank { runtimeExe.name }}")
        }

        onProgress("整理字幕", 0.85f)
        return parseLocalAsrOutput(srtFile, asrResult.stdout)
    }

    internal data class StagedCliInputs(
        val modelEntry: File,
        val wavFile: File,
        val archFiles: Map<String, File>,
    )

    internal fun hasNonAsciiPath(file: File): Boolean =
        file.absolutePath.any { it.code > 0x7F }

    internal fun needsAsciiPathStaging(
        modelEntry: File,
        wavFile: File,
        archFiles: Map<String, File>,
        extraFiles: List<File> = emptyList(),
    ): Boolean {
        if (hasNonAsciiPath(wavFile) || hasNonAsciiPath(modelEntry)) return true
        if (extraFiles.any { hasNonAsciiPath(it) }) return true
        return archFiles.values.any { hasNonAsciiPath(it) }
    }

    private fun linkOrCopyFile(src: File, dst: File) {
        dst.parentFile?.mkdirs()
        if (dst.exists()) dst.delete()
        val linked = runCatching {
            Files.createLink(dst.toPath(), src.toPath())
        }.isSuccess
        if (!linked) {
            src.copyTo(dst, overwrite = true)
        }
    }

    private fun linkOrCopyTree(src: File, dst: File, maxDepth: Int = 4) {
        if (maxDepth < 0 || Files.isSymbolicLink(src.toPath())) return
        if (src.isDirectory) {
            dst.mkdirs()
            src.listFiles().orEmpty().forEach { child ->
                if (!Files.isSymbolicLink(child.toPath())) {
                    linkOrCopyTree(child, File(dst, child.name), maxDepth - 1)
                }
            }
        } else if (src.isFile) {
            linkOrCopyFile(src, dst)
        }
    }

    internal fun stageFilesForAsciiCli(
        stageDir: File,
        modelEntry: File,
        wavFile: File,
        architecture: LocalAsrArch,
        archFiles: Map<String, File>,
    ): StagedCliInputs {
        stageDir.mkdirs()
        val stagedWav = File(stageDir, "audio.wav")
        linkOrCopyFile(wavFile, stagedWav)

        val modelDir = if (modelEntry.isDirectory) modelEntry else modelEntry.parentFile
        val detected = if (archFiles.isEmpty() && modelDir != null) {
            LocalAsrModelCatalog.detectArchitecture(modelDir, preferredArch = architecture)?.second.orEmpty()
        } else {
            archFiles
        }
        val stagedFiles = LinkedHashMap<String, File>(detected.size + 2)
        detected.forEach { (key, src) ->
            val safeKey = key.replace(Regex("""[^A-Za-z0-9_]"""), "_")
            val ext = src.extension.takeIf { it.isNotBlank() && it.all { c -> c.isLetterOrDigit() } }
            val dst = if (src.isDirectory) {
                File(stageDir, "m_$safeKey")
            } else if (ext != null) {
                File(stageDir, "m_$safeKey.$ext")
            } else {
                File(stageDir, "m_$safeKey")
            }
            linkOrCopyTree(src, dst)
            stagedFiles[key] = dst
        }
        if (stagedFiles.isEmpty() && modelEntry.isFile) {
            val ext = modelEntry.extension.takeIf { it.isNotBlank() && it.all { c -> c.isLetterOrDigit() } }
            val dst = if (ext != null) File(stageDir, "m_model.$ext") else File(stageDir, "m_model")
            linkOrCopyFile(modelEntry, dst)
            if (ext?.lowercase() in setOf("bin", "gguf")) {
                stagedFiles["whisper_ggml"] = dst
            } else {
                stagedFiles["model_file"] = dst
            }
        }
        if ("tokens_file" !in stagedFiles && "whisper_ggml" !in stagedFiles &&
            architecture != LocalAsrArch.QWEN3_ASR && modelDir != null
        ) {
            val fallbackTokens = File(modelDir, "tokens.txt")
            if (fallbackTokens.isFile) {
                val dstTokens = File(stageDir, "m_tokens.txt")
                linkOrCopyFile(fallbackTokens, dstTokens)
                stagedFiles["tokens_file"] = dstTokens
            }
        }
        val stagedEntry = stagedFiles["whisper_ggml"] ?: stagedFiles["model_file"] ?: stageDir
        return StagedCliInputs(
            modelEntry = stagedEntry,
            wavFile = stagedWav,
            archFiles = stagedFiles,
        )
    }

    internal fun buildLocalCliCommand(
        runtimeExe: File,
        modelEntry: File,
        wavFile: File,
        outPrefix: File,
        language: String,
        architecture: LocalAsrArch = LocalAsrArch.SENSE_VOICE,
        archFiles: Map<String, File> = emptyMap(),
        relativeToDir: File? = null,
    ): List<String> {
        val exeLower = runtimeExe.name.lowercase()
        val lang = language.trim().ifBlank { "auto" }
        fun argPath(file: File): String {
            if (relativeToDir != null) {
                val rel = runCatching {
                    file.canonicalFile.relativeTo(relativeToDir.canonicalFile).path.replace('\\', '/')
                }.getOrNull()
                if (!rel.isNullOrBlank() && !rel.startsWith("..")) return rel
            }
            return file.absolutePath
        }
        if (exeLower.contains("sherpa")) {
            val modelDir = if (modelEntry.isDirectory) modelEntry else modelEntry.parentFile
            val detected = if (archFiles.isEmpty() && modelDir != null) {
                LocalAsrModelCatalog.detectArchitecture(modelDir, preferredArch = architecture)
            } else {
                null
            }
            val resolvedArch = if (archFiles.isNotEmpty()) architecture else (detected?.first ?: architecture)
            val files = archFiles.ifEmpty { detected?.second.orEmpty() }
            val tokens = files["tokens_file"] ?: File(modelDir, "tokens.txt")

            return buildList {
                add(runtimeExe.absolutePath)
                if (resolvedArch != LocalAsrArch.QWEN3_ASR && tokens.isFile) {
                    add("--tokens=${argPath(tokens)}")
                }
                when (resolvedArch) {
                    LocalAsrArch.PARAFORMER -> {
                        val mdl = files["model_file"] ?: modelEntry
                        add("--paraformer=${argPath(mdl)}")
                    }
                    LocalAsrArch.WHISPER -> {
                        val enc = files["encoder_file"]
                        val dec = files["decoder_file"]
                        if (enc != null && dec != null) {
                            add("--whisper-encoder=${argPath(enc)}")
                            add("--whisper-decoder=${argPath(dec)}")
                            if (!lang.equals("auto", ignoreCase = true)) add("--whisper-language=$lang")
                        }
                    }
                    LocalAsrArch.NEMO_TRANSDUCER -> {
                        files["encoder_file"]?.let { add("--encoder=${argPath(it)}") }
                        files["decoder_file"]?.let { add("--decoder=${argPath(it)}") }
                        files["joiner_file"]?.let { add("--joiner=${argPath(it)}") }
                        add("--model-type=nemo_transducer")
                        files["bpe_vocab"]?.let {
                            add("--modeling-unit=bpe")
                            add("--bpe-vocab=${argPath(it)}")
                        }
                    }
                    LocalAsrArch.MOONSHINE -> {
                        files["prep_file"]?.let { add("--moonshine-preprocessor=${argPath(it)}") }
                        files["enc_file"]?.let { add("--moonshine-encoder=${argPath(it)}") }
                        files["uncached_file"]?.let { add("--moonshine-uncached-decoder=${argPath(it)}") }
                        files["cached_file"]?.let { add("--moonshine-cached-decoder=${argPath(it)}") }
                    }
                    LocalAsrArch.FIRE_RED_ASR -> {
                        files["encoder_file"]?.let { add("--fire-red-asr-encoder=${argPath(it)}") }
                        files["decoder_file"]?.let { add("--fire-red-asr-decoder=${argPath(it)}") }
                    }
                    LocalAsrArch.QWEN3_ASR -> {
                        files["conv_frontend"]?.let { add("--qwen3-asr-conv-frontend=${argPath(it)}") }
                        files["encoder"]?.let { add("--qwen3-asr-encoder=${argPath(it)}") }
                        files["decoder"]?.let { add("--qwen3-asr-decoder=${argPath(it)}") }
                        files["tokenizer"]?.let { add("--qwen3-asr-tokenizer=${argPath(it)}") }
                    }
                    LocalAsrArch.SENSE_VOICE -> {
                        val senseOnnx = files["model_file"]
                            ?: modelDir.listFiles().orEmpty().firstOrNull { it.isFile && it.extension.equals("onnx", true) && !it.name.contains("vad") }
                            ?: modelEntry
                        add("--sense-voice-model=${argPath(senseOnnx)}")
                        add("--sense-voice-use-itn=1")
                        if (!lang.equals("auto", ignoreCase = true)) add("--sense-voice-language=$lang")
                    }
                }
                add(argPath(wavFile))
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
            addAll(listOf("-m", argPath(resolvedModel)))
            addAll(listOf("-f", argPath(wavFile)))
            addAll(listOf("-l", lang))
            add("-osrt")
            addAll(listOf("-of", argPath(outPrefix)))
        }
    }

    private suspend fun recognizeCloud(
        video: File,
        options: SubtitleOptions,
        ffmpegBin: String,
        workDir: File,
        warnings: MutableList<String>,
        authorize: () -> Unit,
        onProgress: (String, Float) -> Unit,
    ): List<SubtitleCue> {
        val m = options.subtitleModel
        val engine = if (m.asrEngine != AsrEngine.SENSEVOICE_LOCAL) m.asrEngine else AsrEngine.WHISPER_API
        val slot = EngineCatalog.resolveAsrSlot(m, engine)
        val rawEndpoint = options.asrApiUrl.ifBlank { m.asrEndpoint.ifBlank { slot.endpoint } }
        val model = options.asrModel.ifBlank { m.asrModel.ifBlank { slot.model } }
        val apiKey = SubtitleKeyStore.sanitizeApiKey(options.asrApiKey).ifBlank {
            SubtitleKeys.getAsrKeyFor(engine.id, engine.id)
        }
        val workspaceId = slot.workspaceId.ifBlank { m.asrWorkspaceId }

        val allowPrivateLocal = engine in setOf(AsrEngine.WHISPER_API, AsrEngine.SILICONFLOW_ASR) &&
            rawEndpoint.isNotBlank() && EndpointUrlPolicy.isLocalOrPrivateUrl(rawEndpoint)
        if (!allowPrivateLocal) {
            check(options.allowNetwork) { "未开启「允许联网（在线识别与翻译）」，无法使用在线语音识别" }
        }
        authorize()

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
                authorize()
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
        val isResolvedLocal = EndpointUrlPolicy.isLocalOrPrivateUrl(resolvedEndpoint)
        if (!isResolvedLocal) {
            check(options.allowNetwork) { "未开启「允许联网（在线识别与翻译）」，无法使用在线语音识别" }
        }
        if (engine == AsrEngine.SILICONFLOW_ASR && !isResolvedLocal) {
            check(apiKey.isNotBlank()) { "请先在「核心引擎配置 -> 语音识别 (ASR)」配置硅基流动 API Key" }
        }

        if (CloudAsrClient.isSiliconFlowEndpoint(engine, resolvedEndpoint)) {
            return recognizeCloudSegmentedWav(
                video = video,
                options = options,
                ffmpegBin = ffmpegBin,
                workDir = workDir,
                endpoint = resolvedEndpoint,
                apiKey = apiKey,
                model = model,
                progressLabel = "硅基流动识别",
                includeLanguage = false,
                authorize = authorize,
                warnings = warnings,
                onProgress = onProgress,
            )
        }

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
            authorize()
            val baseProg = 0.15f + 0.65f * (idx.toFloat() / chunks.size.coerceAtLeast(1))
            onProgress("云端识别 (${idx + 1}/${chunks.size})", baseProg)

            val chunkDuration = MediaProbe.probe(chunk, ffmpegBin).durationMillis
                .takeIf { it > 0L } ?: (CLOUD_CHUNK_SECONDS * 1000L)

            val responseJson = try {
                CloudAsrClient.transcribeAudioFileSuspend(
                    endpoint = resolvedEndpoint,
                    apiKey = apiKey,
                    model = model,
                    language = options.language,
                    audioFile = chunk,
                    mimeType = "audio/mpeg",
                    responseFormat = "verbose_json",
                    durationMillis = chunkDuration,
                    beforeAttempt = authorize,
                )
            } catch (e: CloudAsrHttpException) {
                if (idx == 0 && e.statusCode in setOf(400, 422) && !isLikelyConfigOrAuthError(e)) {
                    AppLog.w(TAG, "接口拒绝 verbose_json/MP3 参数（HTTP ${e.statusCode}），自动切换短句 WAV 模式重试")
                    return recognizeCloudSegmentedWav(
                        video = video,
                        options = options,
                        ffmpegBin = ffmpegBin,
                        workDir = workDir,
                        endpoint = resolvedEndpoint,
                        apiKey = apiKey,
                        model = model,
                        progressLabel = "云端识别",
                        includeLanguage = CloudAsrClient.isoLanguageOf(options.language) != null,
                        authorize = authorize,
                        warnings = warnings,
                        onProgress = onProgress,
                    )
                }
                throw e
            }
            cues += parseVerboseJsonTranscription(
                jsonText = responseJson,
                offsetMillis = offsetMillis,
                fallbackDurationMillis = chunkDuration,
                clampToDurationMillis = chunkDuration,
            )
            offsetMillis += chunkDuration
        }
        return cues
    }

    private fun isLikelyConfigOrAuthError(e: CloudAsrHttpException): Boolean {
        if (e.statusCode in setOf(401, 403, 404)) return true
        val lower = e.rawBody.lowercase(Locale.ROOT)
        return listOf(
            "invalid_api_key",
            "invalid api key",
            "incorrect api key",
            "unauthorized",
            "model_not_found",
            "model not found",
            "does not exist",
            "insufficient_quota",
            "quota",
        ).any { it in lower }
    }

    private suspend fun recognizeCloudSegmentedWav(
        video: File,
        options: SubtitleOptions,
        ffmpegBin: String,
        workDir: File,
        endpoint: String,
        apiKey: String,
        model: String,
        progressLabel: String,
        includeLanguage: Boolean,
        authorize: () -> Unit,
        warnings: MutableList<String>,
        onProgress: (String, Float) -> Unit,
    ): List<SubtitleCue> {
        val directRange = AudioVadSegmenter.inspectPcm16Mono16kWav(video)
        val wavFile: File
        val dataRange: WavDataRange
        if (directRange != null) {
            wavFile = video
            dataRange = directRange
        } else {
            onProgress("提取音频", 0.05f)
            val extracted = File(workDir, "cloud_audio.wav")
            val extractArgs = listOf(
                ffmpegBin, "-nostdin", "-y",
                "-i", video.absolutePath,
                "-vn", "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le",
                extracted.absolutePath,
            )
            val extractRes = runControlledProcess(extractArgs, workDir, timeoutMillis = 30 * 60 * 1000L)
            val probedRange = AudioVadSegmenter.inspectPcm16Mono16kWav(extracted)
            check(extractRes.exitCode == 0 && probedRange != null) {
                "音频提取失败：${extractRes.diagnosticLine.ifBlank { "文件无可用音轨" }}"
            }
            wavFile = extracted
            dataRange = probedRange
        }

        val scanCtx = currentCoroutineContext()
        scanCtx.ensureActive()
        onProgress("分析语音分段", 0.10f)
        val sanitized = options.subtitleModel.sanitized()
        val spans = AudioVadSegmenter.segmentWavFile(
            wavFile = wavFile,
            dataRange = dataRange,
            enableVad = sanitized.enableVad,
            minSilenceSec = sanitized.vadMinSilenceSec,
            maxSpeechSec = sanitized.vadMaxSpeechSec,
            onCheckActive = {
                scanCtx.ensureActive()
                authorize()
            },
        )
        if (spans.isEmpty()) return emptyList()

        val cues = mutableListOf<SubtitleCue>()
        var consecutiveFailures = 0
        var streakError: Throwable? = null
        var firstAnyError: Throwable? = null
        var sendLanguage = includeLanguage && CloudAsrClient.isoLanguageOf(options.language) != null

        RandomAccessFile(wavFile, "r").use { raf ->
            for ((idx, span) in spans.withIndex()) {
                currentCoroutineContext().ensureActive()
                authorize()
                val prog = 0.12f + 0.70f * (idx.toFloat() / spans.size.coerceAtLeast(1))
                onProgress("$progressLabel (${idx + 1}/${spans.size})", prog)

                val wavBytes = AudioVadSegmenter.readSegmentWav(raf, dataRange, span)
                if (wavBytes.isEmpty()) continue

                var retriedWithoutLanguage = false
                while (true) {
                    authorize()
                    try {
                        val rawResp = CloudAsrClient.transcribeAudioBytes(
                            endpoint = endpoint,
                            apiKey = apiKey,
                            model = model,
                            audioBytes = wavBytes,
                            fileName = String.format(Locale.US, "seg_%04d.wav", idx),
                            mimeType = "audio/wav",
                            language = if (sendLanguage) options.language else null,
                            responseFormat = null,
                            durationMillis = span.durationMillis,
                            beforeAttempt = authorize,
                        )
                        val parsed = parseSegmentedCloudResponse(rawResp, span.startMillis, span.durationMillis)
                        consecutiveFailures = 0
                        streakError = null
                        cues += parsed
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: CloudAsrHttpException) {
                        authorize()
                        if (sendLanguage && !retriedWithoutLanguage && idx == 0 && cues.isEmpty() &&
                            e.statusCode in setOf(400, 422) && !isLikelyConfigOrAuthError(e)
                        ) {
                            AppLog.w(TAG, "接口拒绝 language 参数（HTTP ${e.statusCode}），改为自动识别语言重试")
                            sendLanguage = false
                            retriedWithoutLanguage = true
                            continue
                        }
                        val isFatal = e.statusCode in setOf(401, 403, 404) ||
                            (e.statusCode in setOf(400, 422) && idx == 0 && cues.isEmpty()) ||
                            isLikelyConfigOrAuthError(e)
                        if (isFatal) throw e
                        consecutiveFailures++
                        if (streakError == null) streakError = e
                        if (firstAnyError == null) firstAnyError = e
                        warnings += "第 ${idx + 1}/${spans.size} 句识别失败：${e.message}"
                        if (consecutiveFailures >= 3) {
                            throw streakError
                        }
                        break
                    } catch (e: Exception) {
                        currentCoroutineContext().ensureActive()
                        // 若本次异常源自联网/模块停用等实时授权拒绝，必须立即中止，防止按「部分完成」覆盖已有字幕
                        authorize()
                        consecutiveFailures++
                        if (streakError == null) streakError = e
                        if (firstAnyError == null) firstAnyError = e
                        warnings += "第 ${idx + 1}/${spans.size} 句识别失败：${e.message ?: e::class.java.simpleName}"
                        if (consecutiveFailures >= 3) {
                            throw streakError
                        }
                        break
                    }
                }
            }
        }

        if (cues.isEmpty() && firstAnyError != null) {
            throw firstAnyError
        }
        return cues
    }

    internal fun parseSegmentedCloudResponse(
        rawBody: String,
        offsetMillis: Long,
        spanDurationMillis: Long,
    ): List<SubtitleCue> {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty() || spanDurationMillis <= 0L) return emptyList()
        val safeSpanDur = spanDurationMillis
        if (trimmed.startsWith("{")) {
            val root = runCatching { JSONObject(trimmed) }.getOrElse {
                throw IOException("云端识别返回了残缺 JSON：${trimmed.take(120)}")
            }
            val segments = root.optJSONArray("segments")
            if (segments != null && segments.length() > 0) {
                return parseVerboseJsonTranscription(
                    jsonText = trimmed,
                    offsetMillis = offsetMillis,
                    fallbackDurationMillis = safeSpanDur,
                    clampToDurationMillis = safeSpanDur,
                )
            }
        }
        val text = CloudAsrClient.parseTranscriptionText(trimmed)
        if (text.isBlank()) return emptyList()
        return listOf(SubtitleCue(offsetMillis, offsetMillis + safeSpanDur, text))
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

    internal fun parseVerboseJsonTranscription(
        jsonText: String,
        offsetMillis: Long = 0L,
        fallbackDurationMillis: Long = 5000L,
        clampToDurationMillis: Long? = null,
    ): List<SubtitleCue> {
        val root = JSONObject(jsonText)
        val segments = root.optJSONArray("segments")
        if (segments != null && segments.length() > 0) {
            val list = ArrayList<SubtitleCue>(segments.length())
            for (i in 0 until segments.length()) {
                val seg = segments.optJSONObject(i) ?: continue
                val startSec = seg.optDouble("start", -1.0)
                val endSec = seg.optDouble("end", -1.0)
                val text = CloudAsrClient.cleanTranscriptionText(seg.optString("text", ""))
                if (!startSec.isFinite() || !endSec.isFinite() || startSec < 0.0 || endSec <= startSec || text.isBlank()) continue
                var relStart = (startSec * 1000.0).toLong().coerceAtLeast(0L)
                var relEnd = (endSec * 1000.0).toLong().coerceAtLeast(relStart)
                if (clampToDurationMillis != null) {
                    val clampCap = clampToDurationMillis.coerceAtLeast(0L)
                    relStart = relStart.coerceIn(0L, clampCap)
                    relEnd = relEnd.coerceIn(relStart, clampCap)
                }
                if (relEnd > relStart) {
                    list += SubtitleCue(offsetMillis + relStart, offsetMillis + relEnd, text)
                }
            }
            if (list.isNotEmpty()) return list
        }
        val fullText = CloudAsrClient.cleanTranscriptionText(root.optString("text", ""))
        if (fullText.isBlank()) return emptyList()
        if (clampToDurationMillis != null && clampToDurationMillis <= 0L) return emptyList()
        val rawDur = if (clampToDurationMillis != null) {
            fallbackDurationMillis.coerceIn(1L, clampToDurationMillis)
        } else {
            fallbackDurationMillis.coerceAtLeast(1000L)
        }
        return listOf(SubtitleCue(offsetMillis, offsetMillis + rawDur, fullText))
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

        // 兜底：sherpa-onnx-offline JSON 文本输出（同时过滤 FireRedASR2 的 <sil> 静音占位符与 "null" 字面值）
        val trimmedOut = stdoutText.trim()
        if (trimmedOut.contains("\"text\"")) {
            val extracted = runCatching {
                trimmedOut.lineSequence().mapNotNull { ln ->
                    runCatching {
                        val cleaned = SIL_TAG_REGEX.replace(JSONObject(ln.trim()).optString("text", ""), " ")
                            .let { MULTI_SPACE_REGEX.replace(it, " ") }
                            .trim()
                        cleaned.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                    }.getOrNull()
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
