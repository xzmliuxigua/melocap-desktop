package com.liverec.desktop.translate

import com.liverec.desktop.core.AtomicFiles
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 本地开源语音识别 (ASR) 模型架构分类（对齐 `sherpa-onnx` 与 `whisper.cpp`）。 */
enum class LocalAsrArch {
    SENSE_VOICE,
    PARAFORMER,
    WHISPER,
    MOONSHINE,
    QWEN3_ASR,
    FIRE_RED_ASR,
}

data class LocalAsrModelPreset(
    val id: String,
    val name: String,
    val shortName: String,
    val badgeText: String,
    val brandColorLong: Long,
    val badge: String,
    val description: String,
    val domesticDownloadUrl: String,
    val mirrorUrl: String,
    val sizeMb: Int,
    val supportedLangs: List<String>,
    val architecture: LocalAsrArch,
    val hint: String,
    val isCustom: Boolean = false,
)

data class LocalAsrProbeResult(
    val isReady: Boolean,
    val modelDir: File?,
    val files: Map<String, File>,
)

/** 本地开源 ASR 模型目录、文件探测与自主导入注册表。 */
object LocalAsrModelCatalog {

    const val DEFAULT_MODEL_ID = "sensevoice-small"

    const val BACKUP_QUARK_URL = "https://pan.quark.cn/s/9384054ab880"
    const val BACKUP_BAIDU_URL = "https://pan.baidu.com/s/1-AbTHM6BJnjf8zqVF3flwg?pwd=mich"
    const val BACKUP_BAIDU_PWD = "mich"
    const val RUNTIME_RELEASE_URL = "https://github.com/k2-fsa/sherpa-onnx/releases"

    val PRESETS: List<LocalAsrModelPreset> = listOf(
        LocalAsrModelPreset(
            id = "sensevoice-small",
            name = "SenseVoice INT8 (推荐 · 中/英/日/韩/粤)",
            shortName = "SenseVoice",
            badgeText = "SV",
            brandColorLong = 0xFF10B981,
            badge = "按需离线导入 · 零流量",
            description = "阿里开源轻量多语种语音模型，中英日韩粤混说识别速度快；安装包不预装权重，请按需导入离线模型包后使用。",
            domesticDownloadUrl = "https://www.modelscope.cn/models/iic/SenseVoiceSmall",
            mirrorUrl = "https://hf-mirror.com/FunAudioLLM/SenseVoiceSmall",
            sizeMb = 239,
            supportedLangs = listOf("zh", "en", "ja", "ko", "yue", "auto"),
            architecture = LocalAsrArch.SENSE_VOICE,
            hint = "离线推荐：纯本机运行、隐私安全，搭配 sherpa-onnx-offline.exe 可全速离线识别。",
        ),
        LocalAsrModelPreset(
            id = "paraformer-zh",
            name = "Paraformer 中文 (普通话 · 约220MB)",
            shortName = "Paraformer",
            badgeText = "PF",
            brandColorLong = 0xFF3B82F6,
            badge = "纯中文高精",
            description = "阿里达摩院非自回归中文标杆模型，普通话断句、标点与长句准确率表现突出。",
            domesticDownloadUrl = "https://www.modelscope.cn/models/pengzhendong/sherpa-onnx-paraformer-zh",
            mirrorUrl = "https://hf-mirror.com/k2-fsa/sherpa-onnx-paraformer-zh-2024-03-09",
            sizeMb = 220,
            supportedLangs = listOf("zh"),
            architecture = LocalAsrArch.PARAFORMER,
            hint = "下载或导入后自动以 sherpa-onnx Paraformer 引擎加载。",
        ),
        LocalAsrModelPreset(
            id = "whisper-tiny",
            name = "Whisper Tiny (OpenAI 多语种 · 约75MB)",
            shortName = "Whisper Tiny",
            badgeText = "WT",
            brandColorLong = 0xFF64748B,
            badge = "极速轻量",
            description = "OpenAI Whisper 极简版，支持全球 99 种语言识别，占用 CPU 与内存很少。",
            domesticDownloadUrl = "https://www.modelscope.cn/models/pengzhendong/sherpa-onnx-whisper-tiny",
            mirrorUrl = "https://hf-mirror.com/csukuangfj/sherpa-onnx-whisper-tiny",
            sizeMb = 75,
            supportedLangs = listOf("all"),
            architecture = LocalAsrArch.WHISPER,
            hint = "支持 sherpa-onnx Whisper ONNX 权重，也兼容 whisper-cli.exe (.bin/.gguf)。",
        ),
        LocalAsrModelPreset(
            id = "whisper-small",
            name = "Whisper Small (OpenAI 多语种 · 约460MB)",
            shortName = "Whisper Small",
            badgeText = "WS",
            brandColorLong = 0xFF0D9488,
            badge = "多语均衡",
            description = "OpenAI Whisper 中等规模版本，英文与欧美小语种准确度显著高于 Tiny。",
            domesticDownloadUrl = "https://www.modelscope.cn/models/pengzhendong/sherpa-onnx-whisper-small",
            mirrorUrl = "https://hf-mirror.com/csukuangfj/sherpa-onnx-whisper-small",
            sizeMb = 460,
            supportedLangs = listOf("all"),
            architecture = LocalAsrArch.WHISPER,
            hint = "推荐桌面 CPU/GPU 运行；小语种长视频效果稳健。",
        ),
        LocalAsrModelPreset(
            id = "whisper-large-v3-turbo",
            name = "Whisper Large v3 Turbo (约650MB)",
            shortName = "Whisper v3 Turbo",
            badgeText = "W3",
            brandColorLong = 0xFF9333EA,
            badge = "旗舰精度",
            description = "OpenAI Large-v3 蒸馏加速版，嘈杂背景音与专有名词识别准确度高。",
            domesticDownloadUrl = "https://www.modelscope.cn/models/pengzhendong/sherpa-onnx-whisper-large-v3-turbo",
            mirrorUrl = "https://hf-mirror.com/csukuangfj/sherpa-onnx-whisper-large-v3-turbo",
            sizeMb = 650,
            supportedLangs = listOf("all"),
            architecture = LocalAsrArch.WHISPER,
            hint = "体积较大、算力消耗高，适合录完后由后台队列离线批处理。",
        ),
        LocalAsrModelPreset(
            id = "moonshine-tiny",
            name = "Moonshine Tiny (英文专用 · 约60MB)",
            shortName = "Moonshine",
            badgeText = "MS",
            brandColorLong = 0xFF0284C7,
            badge = "英语极速",
            description = "专为轻量化优化的纯英文语音识别模型，推理延迟比 Whisper Tiny 更低。",
            domesticDownloadUrl = "https://www.modelscope.cn/models/AI-ModelScope/sherpa-onnx-moonshine-tiny-en-int8",
            mirrorUrl = "https://hf-mirror.com/csukuangfj/sherpa-onnx-moonshine-tiny-en-int8",
            sizeMb = 60,
            supportedLangs = listOf("en"),
            architecture = LocalAsrArch.MOONSHINE,
            hint = "纯英文技术会议 / 海外主播录播首选。",
        ),
        LocalAsrModelPreset(
            id = "qwen3-asr-0.6b",
            name = "Qwen3-ASR 0.6B (阿里千问 · 约600MB)",
            shortName = "Qwen3-ASR",
            badgeText = "Q3",
            brandColorLong = 0xFFEA580C,
            badge = "新锐方言",
            description = "阿里千问多语种端侧语音识别模型，增强方言与复杂 BGM 抗干扰能力。",
            domesticDownloadUrl = "https://www.modelscope.cn/models/Qwen/Qwen3-ASR-0.6B",
            mirrorUrl = "https://hf-mirror.com/Qwen/Qwen3-ASR-0.6B",
            sizeMb = 600,
            supportedLangs = listOf("zh", "en", "ja", "ko", "yue", "all"),
            architecture = LocalAsrArch.QWEN3_ASR,
            hint = "支持方言与复杂音频背景，需配套新版 sherpa-onnx-offline.exe。",
        ),
        LocalAsrModelPreset(
            id = "fire-red-asr",
            name = "FireRedASR (小红书 · 中文 · 约1.1GB)",
            shortName = "FireRedASR",
            badgeText = "FR",
            brandColorLong = 0xFFE11D48,
            badge = "小红书开源",
            description = "小红书开源工业级中文语音模型，极快语速、直播与歌词语音场景错字率低。",
            domesticDownloadUrl = "https://www.modelscope.cn/models/FireRedTeam/FireRedASR",
            mirrorUrl = "https://hf-mirror.com/FireRedTeam/FireRedASR",
            sizeMb = 1100,
            supportedLangs = listOf("zh", "en"),
            architecture = LocalAsrArch.FIRE_RED_ASR,
            hint = "模型约 1.1GB，建议预留充足磁盘空间。",
        ),
    )

    private const val CUSTOM_MODELS_REL_PATH = "models/asr/custom_models.json"
    private val customLock = Any()

    fun getCustomPresets(rootDir: File?): List<LocalAsrModelPreset> {
        if (rootDir == null) return emptyList()
        synchronized(customLock) {
            val file = File(rootDir, CUSTOM_MODELS_REL_PATH)
            if (!file.isFile) return emptyList()
            return runCatching {
                val arr = JSONArray(file.readText(Charsets.UTF_8))
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id", "").trim()
                        val name = obj.optString("name", "").trim()
                        val archName = obj.optString("architecture", "")
                        val arch = runCatching { LocalAsrArch.valueOf(archName) }.getOrNull() ?: continue
                        if (id.isEmpty() || name.isEmpty()) continue
                        add(
                            LocalAsrModelPreset(
                                id = id,
                                name = name,
                                shortName = obj.optString("shortName", name.take(12)),
                                badgeText = obj.optString("badgeText", "CUS"),
                                brandColorLong = obj.optLong("brandColorLong", 0xFF6366F1),
                                badge = obj.optString("badge", "自定义导入"),
                                description = obj.optString("description", "自主导入的本地语音识别模型。"),
                                domesticDownloadUrl = obj.optString("domesticDownloadUrl", ""),
                                mirrorUrl = obj.optString("mirrorUrl", ""),
                                sizeMb = obj.optInt("sizeMb", 0),
                                supportedLangs = buildList {
                                    val langs = obj.optJSONArray("supportedLangs")
                                    if (langs != null) {
                                        for (j in 0 until langs.length()) add(langs.getString(j))
                                    } else {
                                        add("all")
                                    }
                                },
                                architecture = arch,
                                hint = obj.optString("hint", "自主导入模型，由本地离线引擎执行识别。"),
                                isCustom = true,
                            ),
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }
    }

    fun getAllPresets(rootDir: File? = BuiltInSubtitleRuntime.root()): List<LocalAsrModelPreset> =
        PRESETS + getCustomPresets(rootDir)

    fun getPresetById(rootDir: File?, modelId: String): LocalAsrModelPreset =
        PRESETS.firstOrNull { it.id == modelId }
            ?: getCustomPresets(rootDir).firstOrNull { it.id == modelId }
            ?: PRESETS.first()

    fun registerCustomModel(rootDir: File, preset: LocalAsrModelPreset) {
        synchronized(customLock) {
            val file = File(rootDir, CUSTOM_MODELS_REL_PATH)
            val updated = getCustomPresets(rootDir).filter { it.id != preset.id } + preset
            writeCustomPresets(file, updated)
        }
    }

    private fun writeCustomPresets(file: File, list: List<LocalAsrModelPreset>) {
        val arr = JSONArray()
        for (p in list) {
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("shortName", p.shortName)
                    put("badgeText", p.badgeText)
                    put("brandColorLong", p.brandColorLong)
                    put("badge", p.badge)
                    put("description", p.description)
                    put("domesticDownloadUrl", p.domesticDownloadUrl)
                    put("mirrorUrl", p.mirrorUrl)
                    put("sizeMb", p.sizeMb)
                    put("supportedLangs", JSONArray(p.supportedLangs))
                    put("architecture", p.architecture.name)
                    put("hint", p.hint)
                    put("isCustom", true)
                },
            )
        }
        AtomicFiles.writeTextAtomic(file, arr.toString(2), Charsets.UTF_8)
    }

    fun deleteModelFiles(rootDir: File, modelId: String): Boolean {
        var deletedAny = false
        val probeRes = probe(rootDir, modelId)
        if (probeRes.isReady && probeRes.modelDir != null && probeRes.modelDir.exists()) {
            val modelsBase = BuiltInSubtitleRuntime.modelsDir(rootDir).canonicalFile
            val dirCanon = probeRes.modelDir.canonicalFile
            if (dirCanon == modelsBase) {
                // 仅删本预设匹配到的单模型权重，绝不误删 models 根目录或其它模型
                probeRes.files.values.forEach { file ->
                    if (file.isFile && !file.name.contains("silero_vad", ignoreCase = true)) {
                        deletedAny = file.delete() || deletedAny
                    }
                }
            } else if (modelId == DEFAULT_MODEL_ID) {
                listOf("models/asr/$modelId", "models/sensevoice", "models/SenseVoiceSmall").forEach { rel ->
                    File(rootDir, rel).takeIf { it.exists() }?.let { dir ->
                        dir.listFiles()?.forEach { child ->
                            if (!child.name.contains("silero_vad", ignoreCase = true)) {
                                deletedAny = child.deleteRecursively() || deletedAny
                            }
                        }
                        if (dir.listFiles()?.isEmpty() == true) {
                            dir.delete()
                        }
                    }
                }
            } else {
                deletedAny = probeRes.modelDir.deleteRecursively() || deletedAny
            }
        }
        listOf("models/asr/$modelId", "models/$modelId").forEach { rel ->
            File(rootDir, rel).takeIf { it.exists() }?.let {
                deletedAny = it.deleteRecursively() || deletedAny
            }
        }
        val preset = getPresetById(rootDir, modelId)
        if (preset.isCustom) {
            synchronized(customLock) {
                val file = File(rootDir, CUSTOM_MODELS_REL_PATH)
                if (file.isFile) {
                    val remaining = getCustomPresets(rootDir).filterNot { it.id == modelId }
                    writeCustomPresets(file, remaining)
                    deletedAny = true
                }
            }
        }
        return deletedAny
    }

    fun probe(
        rootDir: File,
        modelId: String,
        extraRoots: List<File> = emptyList(),
    ): LocalAsrProbeResult {
        val preset = getPresetById(rootDir, modelId)
        val candidates = buildList {
            extraRoots.forEach { r ->
                add(File(r, modelId))
                add(r)
            }
            add(File(rootDir, "models/asr/$modelId"))
            add(File(rootDir, "models/$modelId"))
            if (modelId == DEFAULT_MODEL_ID) {
                add(File(rootDir, "models/sensevoice"))
                add(File(rootDir, "models/SenseVoiceSmall"))
            }
            if (preset.architecture == LocalAsrArch.WHISPER) {
                add(BuiltInSubtitleRuntime.modelsDir(rootDir))
            }
        }
        val onnxResult = probeCandidateDirs(candidates, preset.architecture)
        if (onnxResult.isReady) return onnxResult

        // 桌面端也兼容 whisper-cli.exe 使用的单文件 ggml/gguf 权重（如 ggml-small.bin）
        if (preset.architecture == LocalAsrArch.WHISPER) {
            val single = probeWhisperSingleFiles(candidates, modelId)
            if (single != null) return single
        }
        return onnxResult
    }

    private fun probeWhisperSingleFiles(candidates: List<File>, modelId: String): LocalAsrProbeResult? {
        val keyword = modelId.removePrefix("whisper-").substringBefore('-').lowercase()
        for (dir in candidates) {
            if (!dir.isDirectory) continue
            val hits = dir.listFiles().orEmpty().filter {
                it.isFile && it.length() > 0L && it.extension.lowercase() in setOf("bin", "gguf")
            }
            val matched = hits.firstOrNull { it.name.contains(keyword, ignoreCase = true) }
                ?: hits.firstOrNull { modelId == "whisper-tiny" || dir.name.equals(modelId, ignoreCase = true) }
            if (matched != null) {
                return LocalAsrProbeResult(
                    isReady = true,
                    modelDir = dir,
                    files = mapOf("whisper_ggml" to matched),
                )
            }
        }
        return null
    }

    internal fun probeCandidateDirs(
        candidates: List<File>,
        architecture: LocalAsrArch,
    ): LocalAsrProbeResult {
        for (dir in candidates) {
            if (!dir.isDirectory) continue
            val direct = checkFilesForArch(dir, architecture)
            if (direct != null) {
                return LocalAsrProbeResult(isReady = true, modelDir = dir, files = direct)
            }
            val subdirs = dir.listFiles { f -> f.isDirectory } ?: emptyArray()
            val parentHasFireRed = architecture == LocalAsrArch.FIRE_RED_ASR && isFireRedName(dir.name)
            for (sub in subdirs) {
                val subFiles = checkFilesForArch(sub, architecture, allowFireRedWithoutMarker = parentHasFireRed)
                if (subFiles != null) {
                    return LocalAsrProbeResult(isReady = true, modelDir = sub, files = subFiles)
                }
            }
        }
        return LocalAsrProbeResult(isReady = false, modelDir = null, files = emptyMap())
    }

    private val LEADING_INDEX_REGEX = Regex("""^\d+[_\-\s]+""")

    private fun isFireRedName(raw: String): Boolean =
        raw.contains("firered", ignoreCase = true) ||
            raw.contains("fire-red", ignoreCase = true) ||
            raw.contains("fire_red", ignoreCase = true)

    fun hasTransducerJoiner(dir: File): Boolean {
        if (!dir.isDirectory) return false
        val files = dir.listFiles()?.filter { it.isFile && it.length() > 0L } ?: return false
        return files.any { it.name.contains("joiner", ignoreCase = true) && it.name.endsWith(".onnx", ignoreCase = true) }
    }

    fun findMatchingPreset(archiveOrDirName: String, arch: LocalAsrArch): LocalAsrModelPreset? {
        if (arch == LocalAsrArch.WHISPER) {
            val lower = archiveOrDirName.lowercase()
            return when {
                lower.contains("turbo") || lower.contains("large") -> PRESETS.firstOrNull { it.id == "whisper-large-v3-turbo" }
                lower.contains("small") -> PRESETS.firstOrNull { it.id == "whisper-small" }
                lower.contains("tiny") -> PRESETS.firstOrNull { it.id == "whisper-tiny" }
                else -> PRESETS.firstOrNull { it.architecture == arch }
            }
        }
        return PRESETS.firstOrNull { it.architecture == arch }
    }

    private val ARCHIVE_SUFFIX_REGEX = Regex("""(?i)\.(tar\.bz2|tbz2|tar\.gz|tgz|tar|zip)$""")

    fun cleanCustomDisplayName(rawArchiveName: String): String {
        val base = rawArchiveName.trim().replace(ARCHIVE_SUFFIX_REGEX, "").trim()
        val stripped = base.replace(LEADING_INDEX_REGEX, "").trim()
        return stripped.ifBlank { base }.take(28)
    }

    fun detectArchitecture(
        dir: File,
        nameHints: List<String> = emptyList(),
        preferredArch: LocalAsrArch? = null,
    ): Pair<LocalAsrArch, Map<String, File>>? {
        if (!dir.isDirectory) return null
        val allFiles = dir.listFiles()?.filter { it.isFile && it.length() > 0L } ?: return null
        val hasJoiner = allFiles.any { it.name.contains("joiner", ignoreCase = true) && it.name.endsWith(".onnx", ignoreCase = true) }
        if (hasJoiner) return null

        val combinedHints = buildList {
            add(dir.name)
            addAll(nameHints)
            allFiles.forEach { add(it.name) }
        }.joinToString(" ")

        val hasParaformer = combinedHints.contains("paraformer", ignoreCase = true)
        val hasFireRed = isFireRedName(combinedHints)
        val hasSenseVoice = combinedHints.contains("sensevoice", ignoreCase = true) ||
            combinedHints.contains("sense_voice", ignoreCase = true) ||
            combinedHints.contains("sense-voice", ignoreCase = true)
        val hasWhisper = combinedHints.contains("whisper", ignoreCase = true) ||
            allFiles.any { f ->
                val lower = f.name.lowercase()
                lower.endsWith(".onnx") && (
                    lower.startsWith("tiny-") || lower.startsWith("small-") || lower.startsWith("turbo-") ||
                        lower.startsWith("base-") || lower.startsWith("medium-") || lower.startsWith("large-")
                    )
            }

        val preferFireRed = hasFireRed || (!hasWhisper && preferredArch == LocalAsrArch.FIRE_RED_ASR)
        val preferParaformer = hasParaformer || (!hasSenseVoice && preferredArch == LocalAsrArch.PARAFORMER)

        val order = buildList {
            add(LocalAsrArch.MOONSHINE)
            add(LocalAsrArch.QWEN3_ASR)
            if (preferFireRed) {
                add(LocalAsrArch.FIRE_RED_ASR)
                add(LocalAsrArch.WHISPER)
            } else {
                add(LocalAsrArch.WHISPER)
                add(LocalAsrArch.FIRE_RED_ASR)
            }
            if (preferParaformer) {
                add(LocalAsrArch.PARAFORMER)
                add(LocalAsrArch.SENSE_VOICE)
            } else {
                add(LocalAsrArch.SENSE_VOICE)
                add(LocalAsrArch.PARAFORMER)
            }
        }
        for (arch in order) {
            val matched = checkFilesForArch(
                dir = dir,
                arch = arch,
                allowFireRedWithoutMarker = (arch == LocalAsrArch.FIRE_RED_ASR && preferFireRed),
            )
            if (matched != null) return arch to matched
        }
        val ggml = allFiles.firstOrNull {
            it.isFile && it.length() > 0L && it.extension.lowercase() in setOf("bin", "gguf")
        }
        if (ggml != null) {
            return LocalAsrArch.WHISPER to mapOf("whisper_ggml" to ggml)
        }
        return null
    }

    fun checkFilesForArch(
        dir: File,
        arch: LocalAsrArch,
        allowFireRedWithoutMarker: Boolean = false,
    ): Map<String, File>? {
        if (!dir.isDirectory) return null
        val allFiles = dir.listFiles()?.filter { it.isFile && it.length() > 0L } ?: return null
        val hasJoiner = allFiles.any { it.name.contains("joiner", ignoreCase = true) && it.name.endsWith(".onnx", ignoreCase = true) }

        when (arch) {
            LocalAsrArch.SENSE_VOICE, LocalAsrArch.PARAFORMER -> {
                val hasEncDec = allFiles.any { it.name.contains("encoder", ignoreCase = true) } &&
                    allFiles.any { it.name.contains("decoder", ignoreCase = true) }
                if (hasEncDec || hasJoiner) return null
                val modelFile = allFiles.firstOrNull { it.name == "model.int8.onnx" }
                    ?: allFiles.firstOrNull { it.name == "model.onnx" }
                    ?: allFiles.firstOrNull { it.name.endsWith(".onnx") && !it.name.contains("vad") }
                val tokensFile = allFiles.firstOrNull { it.name == "tokens.txt" }
                    ?: allFiles.firstOrNull { it.name.endsWith(".txt") && it.name.contains("tokens") }
                if (modelFile != null && tokensFile != null) {
                    return mapOf("model_file" to modelFile, "tokens_file" to tokensFile)
                }
            }
            LocalAsrArch.WHISPER -> {
                if (hasJoiner) return null
                val encFiles = allFiles.filter { it.name.contains("encoder", ignoreCase = true) && it.name.endsWith(".onnx") }
                val decFiles = allFiles.filter { it.name.contains("decoder", ignoreCase = true) && it.name.endsWith(".onnx") }
                val tokensFile = allFiles.firstOrNull { it.name.contains("tokens", ignoreCase = true) && it.name.endsWith(".txt") }
                    ?: allFiles.firstOrNull { it.name == "tokens.txt" }
                if (encFiles.isNotEmpty() && decFiles.isNotEmpty() && tokensFile != null) {
                    val enc = encFiles.firstOrNull { it.name.contains("int8", ignoreCase = true) } ?: encFiles.first()
                    val dec = decFiles.firstOrNull { it.name.contains("int8", ignoreCase = true) } ?: decFiles.first()
                    return mapOf("encoder_file" to enc, "decoder_file" to dec, "tokens_file" to tokensFile)
                }
            }
            LocalAsrArch.MOONSHINE -> {
                val prep = allFiles.firstOrNull { it.name.startsWith("preprocess", ignoreCase = true) && it.name.endsWith(".onnx") }
                val enc = allFiles.firstOrNull { it.name.startsWith("encode", ignoreCase = true) && it.name.endsWith(".onnx") }
                val uncached = allFiles.firstOrNull { it.name.contains("uncached_decode", ignoreCase = true) && it.name.endsWith(".onnx") }
                val cached = allFiles.firstOrNull { it.name.contains("cached_decode", ignoreCase = true) && it.name.endsWith(".onnx") }
                val tokens = allFiles.firstOrNull { it.name == "tokens.txt" }
                if (prep != null && enc != null && uncached != null && cached != null && tokens != null) {
                    return mapOf(
                        "prep_file" to prep,
                        "enc_file" to enc,
                        "uncached_file" to uncached,
                        "cached_file" to cached,
                        "tokens_file" to tokens,
                    )
                }
            }
            LocalAsrArch.QWEN3_ASR -> {
                val conv = allFiles.firstOrNull { it.name.contains("conv_frontend", ignoreCase = true) && it.name.endsWith(".onnx") }
                val encFiles = allFiles.filter { it.name.contains("encoder", ignoreCase = true) && it.name.endsWith(".onnx") }
                val decFiles = allFiles.filter { it.name.contains("decoder", ignoreCase = true) && it.name.endsWith(".onnx") }
                val tok = allFiles.firstOrNull { it.name.contains("tokenizer", ignoreCase = true) && it.name.endsWith(".json") }
                    ?: allFiles.firstOrNull { it.name.contains("tokens", ignoreCase = true) && it.name.endsWith(".txt") }
                    ?: allFiles.firstOrNull { it.name.contains("bpe", ignoreCase = true) && it.name.endsWith(".model") }
                    ?: File(dir, "tokenizer").takeIf { it.isDirectory }
                if (conv != null && encFiles.isNotEmpty() && decFiles.isNotEmpty() && tok != null) {
                    val enc = encFiles.firstOrNull { it.name.contains("int8", ignoreCase = true) } ?: encFiles.first()
                    val dec = decFiles.firstOrNull { it.name.contains("int8", ignoreCase = true) } ?: decFiles.first()
                    return mapOf("conv_frontend" to conv, "encoder" to enc, "decoder" to dec, "tokenizer" to tok)
                }
            }
            LocalAsrArch.FIRE_RED_ASR -> {
                if (hasJoiner) return null
                val hasFireRedMarker = allowFireRedWithoutMarker ||
                    allFiles.any { isFireRedName(it.name) } ||
                    isFireRedName(dir.name)
                if (!hasFireRedMarker) return null
                val encFiles = allFiles.filter { it.name.contains("encoder", ignoreCase = true) && it.name.endsWith(".onnx") }
                val decFiles = allFiles.filter { it.name.contains("decoder", ignoreCase = true) && it.name.endsWith(".onnx") }
                val tokensFile = allFiles.firstOrNull { it.name.contains("tokens", ignoreCase = true) && it.name.endsWith(".txt") }
                    ?: allFiles.firstOrNull { it.name == "tokens.txt" }
                if (encFiles.isNotEmpty() && decFiles.isNotEmpty() && tokensFile != null) {
                    val enc = encFiles.firstOrNull { it.name.contains("int8", ignoreCase = true) } ?: encFiles.first()
                    val dec = decFiles.firstOrNull { it.name.contains("int8", ignoreCase = true) } ?: decFiles.first()
                    return mapOf("encoder_file" to enc, "decoder_file" to dec, "tokens_file" to tokensFile)
                }
            }
        }
        return null
    }
}
