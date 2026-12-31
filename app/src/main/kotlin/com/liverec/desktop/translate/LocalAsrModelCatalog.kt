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
    NEMO_TRANSDUCER,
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

    const val BACKUP_QUARK_URL = "https://pan.quark.cn/s/5b819d7ff521"
    const val BACKUP_BAIDU_URL = ""
    const val BACKUP_BAIDU_PWD = ""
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
            domesticDownloadUrl = "https://www.modelscope.cn/models/pengzhendong/sherpa-onnx-sense-voice-zh-en-ja-ko-yue",
            mirrorUrl = "https://hf-mirror.com/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09",
            sizeMb = 226,
            supportedLangs = listOf("zh", "en", "ja", "ko", "yue", "auto"),
            architecture = LocalAsrArch.SENSE_VOICE,
            hint = "离线推荐：纯本机运行、隐私安全，搭配 sherpa-onnx-offline.exe 可全速离线识别。",
        ),
        LocalAsrModelPreset(
            id = "paraformer-zh",
            name = "Paraformer 中文 (普通话 · 约200MB)",
            shortName = "Paraformer",
            badgeText = "PF",
            brandColorLong = 0xFF3B82F6,
            badge = "纯中文高精",
            description = "阿里达摩院非自回归中文标杆模型，普通话断句、标点与长句准确率表现突出。",
            domesticDownloadUrl = "https://www.modelscope.cn/models/pengzhendong/sherpa-onnx-paraformer-zh",
            mirrorUrl = "https://hf-mirror.com/csukuangfj/sherpa-onnx-paraformer-zh-2024-03-09",
            sizeMb = 200,
            supportedLangs = listOf("zh"),
            architecture = LocalAsrArch.PARAFORMER,
            hint = "下载或导入后自动以 sherpa-onnx Paraformer 引擎加载。",
        ),
        LocalAsrModelPreset(
            id = "whisper-small",
            name = "Whisper Small (99 语种兜底 · 约358MB)",
            shortName = "Whisper Small",
            badgeText = "WS",
            brandColorLong = 0xFF0D9488,
            badge = "99语种兜底",
            description = "OpenAI Whisper 中等规模版本，覆盖全球 99 种语言，小语种长视频效果稳健。",
            domesticDownloadUrl = "https://www.modelscope.cn/models/pengzhendong/sherpa-onnx-whisper-small",
            mirrorUrl = "https://hf-mirror.com/csukuangfj/sherpa-onnx-whisper-small",
            sizeMb = 358,
            supportedLangs = listOf("all"),
            architecture = LocalAsrArch.WHISPER,
            hint = "支持 sherpa-onnx Whisper ONNX 权重，也兼容 whisper-cli.exe (.bin/.gguf)。",
        ),
        LocalAsrModelPreset(
            id = "parakeet-tdt-v3",
            name = "Parakeet-TDT v3 (NVIDIA · 欧美25语种 · 约641MB)",
            shortName = "Parakeet v3",
            badgeText = "PK",
            brandColorLong = 0xFF76B900,
            badge = "欧美极速标点",
            description = "NVIDIA 开源新一代 FastConformer-TDT 模型，支持英德法西俄等 25 种欧洲语言，自带大小写与标点且推理速度远快于 Whisper。",
            domesticDownloadUrl = "https://www.modelscope.cn/models/fenghs/parakeet-tdt-0.6b-v3-sherpa-onnx-nemo-transducer",
            mirrorUrl = "https://hf-mirror.com/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8",
            sizeMb = 641,
            supportedLangs = listOf("en", "de", "fr", "es", "ru", "all"),
            architecture = LocalAsrArch.NEMO_TRANSDUCER,
            hint = "英语及欧美 25 语种直播录播首选；需配套 sherpa-onnx-offline.exe。",
        ),
        LocalAsrModelPreset(
            id = "qwen3-asr-0.6b",
            name = "Qwen3-ASR 0.6B (阿里千问 · 方言 · 约814MB)",
            shortName = "Qwen3-ASR",
            badgeText = "Q3",
            brandColorLong = 0xFFEA580C,
            badge = "新锐方言",
            description = "阿里千问多语种端侧语音识别模型，增强方言与复杂 BGM 抗干扰能力。",
            domesticDownloadUrl = "https://www.modelscope.cn/models/jkman2023/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25",
            mirrorUrl = "https://hf-mirror.com/csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25",
            sizeMb = 814,
            supportedLangs = listOf("zh", "en", "ja", "ko", "yue", "all"),
            architecture = LocalAsrArch.QWEN3_ASR,
            hint = "支持方言与复杂音频背景，需配套新版 sherpa-onnx-offline.exe。",
        ),
        LocalAsrModelPreset(
            id = "fire-red-asr",
            name = "FireRedASR2 (小红书二代 · 中文 · 约1.18GB)",
            shortName = "FireRedASR2",
            badgeText = "FR",
            brandColorLong = 0xFFE11D48,
            badge = "中文精度旗舰",
            description = "小红书开源工业级二代中文语音模型，极快语速、直播带货与歌词语音场景错字率更低。",
            domesticDownloadUrl = "https://www.modelscope.cn/models/adaada88/sherpa-onnx-fire-red-asr2-aed-zh-en-int8",
            mirrorUrl = "https://hf-mirror.com/csukuangfj2/sherpa-onnx-fire-red-asr2-zh_en-int8-2026-02-26",
            sizeMb = 1178,
            supportedLangs = listOf("zh", "en"),
            architecture = LocalAsrArch.FIRE_RED_ASR,
            hint = "模型约 1.18GB，建议预留充足磁盘空间。",
        ),
    )

    /** 已从主推荐列表精简但仍兼容探测/运行/删除的老预设（仅当磁盘已有权重时在列表中展示）。 */
    val LEGACY_PRESETS: List<LocalAsrModelPreset> = listOf(
        LocalAsrModelPreset(
            id = "whisper-tiny",
            name = "Whisper Tiny (旧版已装)",
            shortName = "Whisper Tiny",
            badgeText = "WT",
            brandColorLong = 0xFF64748B,
            badge = "已装旧版",
            description = "已安装的旧版 Whisper Tiny 离线模型，可继续用于识别或一键删除释放空间。",
            domesticDownloadUrl = "",
            mirrorUrl = "",
            sizeMb = 75,
            supportedLangs = listOf("all"),
            architecture = LocalAsrArch.WHISPER,
            hint = "兼容已导入的旧版权重，可直接继续使用或删除释放磁盘空间。",
        ),
        LocalAsrModelPreset(
            id = "whisper-large-v3-turbo",
            name = "Whisper v3 Turbo (旧版已装)",
            shortName = "Whisper v3 Turbo",
            badgeText = "W3",
            brandColorLong = 0xFF9333EA,
            badge = "已装旧版",
            description = "已安装的旧版 Whisper Large v3 Turbo 离线模型，可继续用于识别或一键删除释放空间。",
            domesticDownloadUrl = "",
            mirrorUrl = "",
            sizeMb = 650,
            supportedLangs = listOf("all"),
            architecture = LocalAsrArch.WHISPER,
            hint = "兼容已导入的旧版权重，可直接继续使用或删除释放磁盘空间。",
        ),
        LocalAsrModelPreset(
            id = "moonshine-tiny",
            name = "Moonshine Tiny (旧版已装)",
            shortName = "Moonshine",
            badgeText = "MS",
            brandColorLong = 0xFF0284C7,
            badge = "已装旧版",
            description = "已安装的旧版 Moonshine Tiny 离线模型，可继续用于识别或一键删除释放空间。",
            domesticDownloadUrl = "",
            mirrorUrl = "",
            sizeMb = 60,
            supportedLangs = listOf("en"),
            architecture = LocalAsrArch.MOONSHINE,
            hint = "兼容已导入的旧版权重，可直接继续使用或删除释放磁盘空间。",
        ),
    )

    private const val CUSTOM_MODELS_REL_PATH = "models/asr/custom_models.json"
    private val customLock = Any()

    fun getInstalledLegacyPresets(rootDir: File?): List<LocalAsrModelPreset> {
        if (rootDir == null) return emptyList()
        return LEGACY_PRESETS.filter { preset ->
            probe(rootDir, preset.id).isReady
        }
    }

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
        PRESETS + getInstalledLegacyPresets(rootDir) + getCustomPresets(rootDir)

    fun getPresetById(rootDir: File?, modelId: String): LocalAsrModelPreset =
        PRESETS.firstOrNull { it.id == modelId }
            ?: getCustomPresets(rootDir).firstOrNull { it.id == modelId }
            ?: LEGACY_PRESETS.firstOrNull { it.id == modelId }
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
                ?: hits.firstOrNull { modelId == "whisper-small" || dir.name.equals(modelId, ignoreCase = true) }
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
            val parentHasNemo = architecture == LocalAsrArch.NEMO_TRANSDUCER && isNemoTransducerName(dir.name)
            for (sub in subdirs) {
                val subFiles = checkFilesForArch(
                    dir = sub,
                    arch = architecture,
                    allowFireRedWithoutMarker = parentHasFireRed,
                    allowNemoWithoutMarker = parentHasNemo,
                )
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

    internal fun isNemoTransducerName(raw: String): Boolean =
        raw.contains("parakeet", ignoreCase = true) ||
            raw.contains("nemo", ignoreCase = true) ||
            raw.contains("tdt", ignoreCase = true)

    internal fun isUnsupportedStreamingTransducerName(raw: String): Boolean =
        raw.contains("zipformer", ignoreCase = true) ||
            raw.contains("streaming", ignoreCase = true) ||
            raw.contains("x_asr", ignoreCase = true) ||
            raw.contains("x-asr", ignoreCase = true) ||
            raw.contains("xasr", ignoreCase = true) ||
            raw.contains("icefall", ignoreCase = true) ||
            raw.contains("stateless", ignoreCase = true) ||
            raw.contains("-epoch-", ignoreCase = true) ||
            raw.contains("_epoch_", ignoreCase = true) ||
            raw.contains("-chunk-", ignoreCase = true) ||
            raw.contains("_chunk_", ignoreCase = true)

    fun hasTransducerJoiner(dir: File): Boolean {
        if (!dir.isDirectory) return false
        val files = dir.listFiles()?.filter { it.isFile && it.length() > 0L } ?: return false
        return files.any { it.name.contains("joiner", ignoreCase = true) && it.name.endsWith(".onnx", ignoreCase = true) }
    }

    fun isNonSmallWhisperVariant(archiveOrDirName: String, detectedDir: File? = null): Boolean {
        val hint = buildString {
            append(archiveOrDirName)
            if (detectedDir != null) {
                append(' ')
                append(detectedDir.name)
                detectedDir.listFiles()?.forEach {
                    append(' ')
                    append(it.name)
                }
            }
        }.lowercase()
        if (hint.contains("small")) return false
        return hint.contains("turbo") ||
            hint.contains("large") ||
            hint.contains("tiny") ||
            hint.contains("medium") ||
            hint.contains("base")
    }

    fun findMatchingPreset(
        archiveOrDirName: String,
        arch: LocalAsrArch,
        detectedDir: File? = null,
    ): LocalAsrModelPreset? {
        if (arch == LocalAsrArch.WHISPER) {
            if (isNonSmallWhisperVariant(archiveOrDirName, detectedDir)) return null
            return PRESETS.firstOrNull { it.id == "whisper-small" }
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

        val combinedHints = buildList {
            add(dir.name)
            addAll(nameHints)
            allFiles.forEach { add(it.name) }
        }.joinToString(" ")

        if (hasJoiner) {
            if (isUnsupportedStreamingTransducerName(combinedHints)) return null
            val hasBpeVocab = allFiles.any { it.name.equals("bpe.vocab", ignoreCase = true) }
            val allowNemo = isNemoTransducerName(combinedHints) || hasBpeVocab
            if (!allowNemo) return null
            val nemo = checkFilesForArch(dir, LocalAsrArch.NEMO_TRANSDUCER, allowNemoWithoutMarker = true)
            return nemo?.let { LocalAsrArch.NEMO_TRANSDUCER to it }
        }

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
        allowNemoWithoutMarker: Boolean = false,
    ): Map<String, File>? {
        if (!dir.isDirectory) return null
        val allFiles = dir.listFiles()?.filter { it.isFile && it.length() > 0L } ?: return null
        val hasJoiner = allFiles.any { it.name.contains("joiner", ignoreCase = true) && it.name.endsWith(".onnx", ignoreCase = true) }

        when (arch) {
            LocalAsrArch.SENSE_VOICE, LocalAsrArch.PARAFORMER -> {
                val hasEncDec = allFiles.any { it.name.contains("encoder", ignoreCase = true) } &&
                    allFiles.any { it.name.contains("decoder", ignoreCase = true) }
                if (hasEncDec || hasJoiner) return null
                val modelFile = allFiles.firstOrNull { it.name.equals("model.int8.onnx", ignoreCase = true) }
                    ?: allFiles.firstOrNull { it.name.equals("model.onnx", ignoreCase = true) }
                    ?: allFiles.firstOrNull { it.name.endsWith(".onnx", ignoreCase = true) && !it.name.contains("vad", ignoreCase = true) }
                val tokensFile = allFiles.firstOrNull { it.name.equals("tokens.txt", ignoreCase = true) }
                    ?: allFiles.firstOrNull { it.name.endsWith(".txt", ignoreCase = true) && it.name.contains("tokens", ignoreCase = true) }
                if (modelFile != null && tokensFile != null) {
                    return mapOf("model_file" to modelFile, "tokens_file" to tokensFile)
                }
            }
            LocalAsrArch.WHISPER -> {
                if (hasJoiner) return null
                val encFiles = allFiles.filter { it.name.contains("encoder", ignoreCase = true) && it.name.endsWith(".onnx", ignoreCase = true) }
                val decFiles = allFiles.filter { it.name.contains("decoder", ignoreCase = true) && it.name.endsWith(".onnx", ignoreCase = true) }
                val tokensFile = allFiles.firstOrNull { it.name.contains("tokens", ignoreCase = true) && it.name.endsWith(".txt", ignoreCase = true) }
                    ?: allFiles.firstOrNull { it.name.equals("tokens.txt", ignoreCase = true) }
                if (encFiles.isNotEmpty() && decFiles.isNotEmpty() && tokensFile != null) {
                    val enc = encFiles.firstOrNull { it.name.contains("int8", ignoreCase = true) } ?: encFiles.first()
                    val dec = decFiles.firstOrNull { it.name.contains("int8", ignoreCase = true) } ?: decFiles.first()
                    return mapOf("encoder_file" to enc, "decoder_file" to dec, "tokens_file" to tokensFile)
                }
            }
            LocalAsrArch.NEMO_TRANSDUCER -> {
                if (!hasJoiner) return null
                if (isUnsupportedStreamingTransducerName(dir.name) ||
                    allFiles.any { isUnsupportedStreamingTransducerName(it.name) }
                ) {
                    return null
                }
                val hasBpeVocab = allFiles.any { it.name.equals("bpe.vocab", ignoreCase = true) }
                val hasNemoMarker = allowNemoWithoutMarker ||
                    hasBpeVocab ||
                    isNemoTransducerName(dir.name) ||
                    allFiles.any { isNemoTransducerName(it.name) }
                if (!hasNemoMarker) return null
                val encFiles = allFiles.filter { it.name.contains("encoder", ignoreCase = true) && it.name.endsWith(".onnx", ignoreCase = true) }
                val decFiles = allFiles.filter { it.name.contains("decoder", ignoreCase = true) && it.name.endsWith(".onnx", ignoreCase = true) }
                val joinerFiles = allFiles.filter { it.name.contains("joiner", ignoreCase = true) && it.name.endsWith(".onnx", ignoreCase = true) }
                val tokensFile = allFiles.firstOrNull { it.name == "tokens.txt" }
                    ?: allFiles.firstOrNull { it.name.contains("tokens", ignoreCase = true) && it.name.endsWith(".txt", ignoreCase = true) }
                if (encFiles.isNotEmpty() && decFiles.isNotEmpty() && joinerFiles.isNotEmpty() && tokensFile != null) {
                    val enc = encFiles.firstOrNull { it.name.contains("int8", ignoreCase = true) } ?: encFiles.first()
                    val dec = decFiles.firstOrNull { it.name.contains("int8", ignoreCase = true) } ?: decFiles.first()
                    val joiner = joinerFiles.firstOrNull { it.name.contains("int8", ignoreCase = true) } ?: joinerFiles.first()
                    val bpeVocab = allFiles.firstOrNull { it.name.equals("bpe.vocab", ignoreCase = true) }
                    return buildMap {
                        put("encoder_file", enc)
                        put("decoder_file", dec)
                        put("joiner_file", joiner)
                        put("tokens_file", tokensFile)
                        if (bpeVocab != null) put("bpe_vocab", bpeVocab)
                    }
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
