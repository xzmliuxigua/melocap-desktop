package com.liverec.desktop.translate

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.AsrEngine
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.recorder.RecordingStorage
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 内置字幕引擎运行状态（应用内自建，不依赖外部「西瓜翻译」软件）。 */
enum class BuiltInSubtitleStatus {
    DISABLED,
    READY,
    RUNTIME_MISSING,
    MODEL_MISSING,
    CLOUD_CONFIG_MISSING,
    FFMPEG_MISSING,
}

data class SubtitleStorageUsage(
    val rootDir: File,
    val runtimeBytes: Long,
    val modelsBytes: Long,
    val cacheBytes: Long,
    val runtimes: List<File>,
    val models: List<File>,
    val glossaryBytes: Long = 0L,
    val glossaryTermCount: Int = 0,
    val bundledRuntimes: List<File> = emptyList(),
) {
    val totalBytes: Long get() = runtimeBytes + modelsBytes + cacheBytes
    val totalWithGlossaryBytes: Long get() = totalBytes + glossaryBytes
    val availableRuntimes: List<File>
        get() = (runtimes + bundledRuntimes).distinctBy {
            runCatching { it.canonicalPath.lowercase() }.getOrDefault(it.absolutePath.lowercase())
        }

    fun isBundledRuntime(file: File?): Boolean {
        if (file == null) return false
        val target = runCatching { file.canonicalPath.lowercase() }.getOrDefault(file.absolutePath.lowercase())
        return bundledRuntimes.any {
            runCatching { it.canonicalPath.lowercase() }.getOrDefault(it.absolutePath.lowercase()) == target
        } && runtimes.none {
            runCatching { it.canonicalPath.lowercase() }.getOrDefault(it.absolutePath.lowercase()) == target
        }
    }
}

data class BuiltInSubtitleState(
    val status: BuiltInSubtitleStatus,
    val engineMode: String,
    val message: String,
    val storage: SubtitleStorageUsage,
    val selectedRuntime: File? = null,
    val selectedModel: File? = null,
    val runtimeIsBundled: Boolean = false,
) {
    val ready: Boolean get() = status == BuiltInSubtitleStatus.READY
}

data class SubtitleUninstallReport(
    val freedBytes: Long,
    val remainingBytes: Long,
    val failedPaths: List<String>,
) {
    val success: Boolean get() = failedPaths.isEmpty()
}

/**
 * 管理内置语音字幕的本地存储目录（运行引擎 / 模型 / 临时音频缓存）、术语表统计与一键卸载清理。
 *
 * 目录位于录制根目录兄弟路径 `<parent>/LiveRecSubtitle`，绝不打入安装包预装权重，支持 0 常驻内存彻底卸载。
 */
object BuiltInSubtitleRuntime {

    private const val TAG = "BuiltInSubtitleRuntime"
    const val DIR_NAME = "LiveRecSubtitle"

    private val PREFERRED_RUNTIME_NAMES = listOf(
        "sherpa-onnx-offline.exe",
        "whisper-cli.exe",
        "whisper.exe",
        "main.exe",
        "faster-whisper-xxl.exe",
    )

    private val SHERPA_OFFLINE_ASR_EXE_NAMES = setOf(
        "sherpa-onnx-offline.exe",
        "sherpa-onnx.exe",
        "sherpa-onnx-offline-cli.exe",
        "sherpa-onnx-offline-asr.exe",
    )

    private val MODEL_EXTENSIONS = setOf("bin", "gguf", "onnx", "pt", "pth")
    private val RUNTIME_ARCHIVE_SUFFIXES = listOf(".tar.bz2", ".tbz2", ".tar.gz", ".tgz", ".tar", ".zip")
    private val COMPANION_DLL_PREFIXES = listOf(
        "sherpa-onnx",
        "onnxruntime",
        "kaldi",
        "cargs",
        "ggml",
        "whisper",
        "openblas",
        "cublas",
        "cudart",
        "cudnn",
        "directml",
    )

    fun discoverBundledRuntimeDirs(): List<File> {
        val dirs = linkedSetOf<File>()
        val prop = System.getProperty("melocap.subtitleRuntime")?.trim().orEmpty()
        if (prop.isNotEmpty()) {
            val f = File(prop).absoluteFile
            when {
                f.isDirectory -> dirs += f
                f.isFile -> f.parentFile?.takeIf { it.isDirectory }?.let { dirs += it }
            }
        }
        FFmpegEngine.discoverBundledToolDirs().forEach { base ->
            listOf(
                File(base, "bin/sherpa-onnx"),
                File(base, "sherpa-onnx"),
                File(base, "subtitle-runtime"),
                File(base, "bin/subtitle-runtime"),
            ).forEach { cand ->
                if (cand.isDirectory) {
                    dirs += cand.absoluteFile.toPath().normalize().toFile()
                }
            }
        }
        return dirs.toList()
    }

    fun root(recordingsRoot: File = RecordingStorage.root()): File {
        val abs = recordingsRoot.absoluteFile
        return File(abs.parentFile ?: abs, DIR_NAME)
    }

    fun runtimeDir(rootDir: File = root()): File = File(rootDir, "runtime")
    fun modelsDir(rootDir: File = root()): File = File(rootDir, "models")
    fun cacheDir(rootDir: File = root()): File = File(rootDir, "cache")

    fun inspectStorage(
        rootDir: File = root(),
        bundledRuntimeDirs: List<File> = discoverBundledRuntimeDirs(),
    ): SubtitleStorageUsage {
        val rtDir = runtimeDir(rootDir)
        val mdDir = modelsDir(rootDir)
        val chDir = cacheDir(rootDir)
        val terms = SubtitleGlossary.entriesFlow().value
        val bundled = bundledRuntimeDirs
            .flatMap { discoverRuntimes(it) }
            .distinctBy { runCatching { it.canonicalPath.lowercase() }.getOrDefault(it.absolutePath.lowercase()) }
        return SubtitleStorageUsage(
            rootDir = rootDir,
            runtimeBytes = directoryBytes(rtDir),
            modelsBytes = directoryBytes(mdDir),
            cacheBytes = directoryBytes(chDir),
            runtimes = discoverRuntimes(rtDir),
            models = discoverModels(mdDir),
            glossaryBytes = SubtitleGlossary.storageBytes(),
            glossaryTermCount = terms.size,
            bundledRuntimes = bundled,
        )
    }

    fun inspect(
        config: MonitorConfig,
        rootDir: File = root(),
        ffmpegAvailable: (String) -> Boolean = ::defaultFfmpegAvailable,
        asrKeyLookup: (AsrEngine) -> String = { eng ->
            SubtitleKeys.getAsrKeyFor(eng.id, eng.id).ifBlank { SubtitleKeyStore.sanitizeApiKey(config.subtitleAsrApiKey) }
        },
        bundledRuntimeDirs: List<File> = discoverBundledRuntimeDirs(),
    ): BuiltInSubtitleState {
        val usage = inspectStorage(rootDir, bundledRuntimeDirs)
        val modelCfg = config.subtitleModel
        val asrEngine = modelCfg.asrEngine
        val isCloud = config.subtitleEngineMode == "cloud" || asrEngine != AsrEngine.SENSEVOICE_LOCAL
        val mode = if (isCloud) "cloud" else "local"

        if (!config.subtitleModuleEnabled) {
            return BuiltInSubtitleState(
                status = BuiltInSubtitleStatus.DISABLED,
                engineMode = mode,
                message = "内置字幕模块已卸载关闭（0 常驻内存，已生成的 .srt 字幕完整保留）",
                storage = usage,
            )
        }

        if (!ffmpegAvailable(config.ffmpegPath)) {
            return BuiltInSubtitleState(
                status = BuiltInSubtitleStatus.FFMPEG_MISSING,
                engineMode = mode,
                message = "未检测到 FFmpeg，请先在存储与硬件中配置有效的 ffmpeg.exe 路径",
                storage = usage,
            )
        }

        if (isCloud) {
            val resolved = EngineCatalog.resolveEffectiveCloudAsr(config)
            val effectiveEngine = resolved.engine
            val spec = resolved.spec
            val apiUrl = resolved.endpoint
            val modelName = resolved.model
            val apiKey = asrKeyLookup(effectiveEngine).trim()

            if (!config.subtitleAllowNetwork && !isLoopbackOrPrivate(apiUrl)) {
                return BuiltInSubtitleState(
                    status = BuiltInSubtitleStatus.CLOUD_CONFIG_MISSING,
                    engineMode = mode,
                    message = "在线语音识别需先开启「允许联网（在线识别与翻译）」开关",
                    storage = usage,
                )
            }
            if (!isValidEndpointUrl(apiUrl)) {
                return BuiltInSubtitleState(
                    status = BuiltInSubtitleStatus.CLOUD_CONFIG_MISSING,
                    engineMode = mode,
                    message = "请填写有效的在线 ASR 接口地址",
                    storage = usage,
                )
            }
            if (modelName.isBlank()) {
                return BuiltInSubtitleState(
                    status = BuiltInSubtitleStatus.CLOUD_CONFIG_MISSING,
                    engineMode = mode,
                    message = "请填写在线语音识别模型名称",
                    storage = usage,
                )
            }
            if (effectiveEngine == AsrEngine.VOLCENGINE_ASR && resolved.appId.isBlank()) {
                return BuiltInSubtitleState(
                    status = BuiltInSubtitleStatus.CLOUD_CONFIG_MISSING,
                    engineMode = mode,
                    message = "使用火山引擎 ASR 请先填写 AppID 与 Access Token",
                    storage = usage,
                )
            }
            if (!isLoopbackOrPrivate(apiUrl) && apiKey.isBlank()) {
                return BuiltInSubtitleState(
                    status = BuiltInSubtitleStatus.CLOUD_CONFIG_MISSING,
                    engineMode = mode,
                    message = "请先在「核心引擎配置 -> 语音识别 (ASR)」填入 ${spec?.shortName ?: "在线 ASR"} API Key",
                    storage = usage,
                )
            }
            return BuiltInSubtitleState(
                status = BuiltInSubtitleStatus.READY,
                engineMode = mode,
                message = "${spec?.shortName ?: "云端 ASR"} 已就绪（模型：$modelName）",
                storage = usage,
            )
        }

        val binding = resolveLocalBinding(rootDir, modelCfg, config.subtitleAsrModel, usage)
        val allRuntimes = usage.availableRuntimes
        if (allRuntimes.isEmpty()) {
            val needMsg = if (binding.modelEntry != null) {
                "（当前模型需要 ${binding.requiredRuntimeHint}）"
            } else {
                "（支持 sherpa-onnx-offline.exe 或 whisper-cli.exe）"
            }
            return BuiltInSubtitleState(
                status = BuiltInSubtitleStatus.RUNTIME_MISSING,
                engineMode = mode,
                message = "未导入本地识别引擎$needMsg，请先导入离线引擎或切换云端 ASR",
                storage = usage,
                selectedModel = binding.modelEntry,
            )
        }

        val modelEntry = binding.modelEntry
        if (modelEntry == null) {
            val pickedRt = allRuntimes.firstOrNull()
            return BuiltInSubtitleState(
                status = BuiltInSubtitleStatus.MODEL_MISSING,
                engineMode = mode,
                message = "未导入本地识别模型（推荐 ${binding.preset.shortName}，支持 .zip/.tar.gz 或模型文件/目录导入）",
                storage = usage,
                selectedRuntime = pickedRt,
                runtimeIsBundled = usage.isBundledRuntime(pickedRt),
            )
        }
        val modelLabel = if (binding.probed.isReady) binding.preset.shortName else modelEntry.name
        val rt = binding.compatibleRuntime
        if (rt == null) {
            return BuiltInSubtitleState(
                status = BuiltInSubtitleStatus.RUNTIME_MISSING,
                engineMode = mode,
                message = "当前模型（$modelLabel）需要 ${binding.requiredRuntimeHint} 离线引擎，已导入程序（${allRuntimes.joinToString { it.name }}）不兼容",
                storage = usage,
                selectedModel = modelEntry,
            )
        }
        val fromBundled = usage.isBundledRuntime(rt)
        val readyMessage = if (fromBundled) {
            "内置本地语音识别已就绪（随包引擎：${rt.name} · 模型：$modelLabel）"
        } else {
            "内置本地语音识别已就绪（引擎：${rt.name} · 模型：$modelLabel）"
        }
        return BuiltInSubtitleState(
            status = BuiltInSubtitleStatus.READY,
            engineMode = mode,
            message = readyMessage,
            storage = usage,
            selectedRuntime = rt,
            selectedModel = modelEntry,
            runtimeIsBundled = fromBundled,
        )
    }

    internal data class ResolvedLocalBinding(
        val preset: LocalAsrModelPreset,
        val probed: LocalAsrProbeResult,
        val modelEntry: File?,
        val architecture: LocalAsrArch,
        val archFiles: Map<String, File>,
        val compatibleRuntime: File?,
        val requiredRuntimeHint: String,
    )

    internal fun isSherpaRuntime(runtimeExe: File): Boolean =
        runtimeExe.name.lowercase() in SHERPA_OFFLINE_ASR_EXE_NAMES

    internal fun isWhisperRuntime(runtimeExe: File): Boolean =
        runtimeExe.name.lowercase().let { lower ->
            lower.endsWith(".exe") &&
                !lower.contains("sherpa") &&
                !lower.contains("server") &&
                !lower.contains("bench") &&
                !lower.contains("stream") &&
                !lower.contains("quantize") &&
                (lower.contains("whisper-cli") || lower == "whisper.exe" || lower == "main.exe" || lower.startsWith("faster-whisper"))
        }

    internal fun isSupportedRuntimeExe(runtimeExe: File): Boolean =
        isSherpaRuntime(runtimeExe) || isWhisperRuntime(runtimeExe)

    internal fun isRuntimeArchiveFile(file: File): Boolean {
        if (!file.isFile) return false
        val lower = file.name.lowercase()
        return RUNTIME_ARCHIVE_SUFFIXES.any { lower.endsWith(it) }
    }

    internal fun requiredRuntimeHint(
        architecture: LocalAsrArch,
        probedFiles: Map<String, File> = emptyMap(),
        fallbackModelFile: File? = null,
    ): String {
        val isGgml = probedFiles.containsKey("whisper_ggml") ||
            (probedFiles.isEmpty() && fallbackModelFile?.extension?.lowercase() in setOf("bin", "gguf"))
        return if (isGgml) "whisper-cli.exe" else "sherpa-onnx-offline.exe"
    }

    internal fun selectCompatibleRuntime(
        runtimes: List<File>,
        architecture: LocalAsrArch,
        probedFiles: Map<String, File> = emptyMap(),
        fallbackModelFile: File? = null,
    ): File? {
        if (runtimes.isEmpty()) return null
        val isGgml = probedFiles.containsKey("whisper_ggml") ||
            (probedFiles.isEmpty() && fallbackModelFile?.extension?.lowercase() in setOf("bin", "gguf"))
        if (isGgml) {
            return runtimes.firstOrNull { isWhisperRuntime(it) }
        }
        val needsSherpa = probedFiles.isNotEmpty() ||
            fallbackModelFile?.extension?.lowercase() == "onnx" ||
            architecture != LocalAsrArch.WHISPER
        if (needsSherpa) {
            return runtimes.firstOrNull { isSherpaRuntime(it) }
        }
        return runtimes.firstOrNull { isSherpaRuntime(it) || isWhisperRuntime(it) }
    }

    internal fun resolveLocalBinding(
        rootDir: File,
        modelConfig: com.liverec.desktop.data.SubtitleModelConfig,
        legacyAsrModel: String,
        usage: SubtitleStorageUsage = inspectStorage(rootDir),
    ): ResolvedLocalBinding {
        val preset = LocalAsrModelCatalog.getPresetById(rootDir, modelConfig.asrLocalModelId)
        val probed = LocalAsrModelCatalog.probe(rootDir, preset.id)
        val fallback = if (probed.isReady) null else resolveFallbackModel(usage.models, legacyAsrModel)

        val arch: LocalAsrArch
        val archFiles: Map<String, File>
        val modelEntry: File?
        if (probed.isReady) {
            arch = preset.architecture
            archFiles = probed.files
            modelEntry = probed.files["whisper_ggml"]
                ?: probed.files["model_entry"]
                ?: probed.modelDir
                ?: probed.files.values.firstOrNull()
        } else if (fallback != null) {
            val detected = if (fallback.isDirectory) LocalAsrModelCatalog.detectArchitecture(fallback) else null
            arch = detected?.first
                ?: if (fallback.extension.lowercase() in setOf("bin", "gguf")) LocalAsrArch.WHISPER else preset.architecture
            archFiles = detected?.second
                ?: if (fallback.isFile && fallback.length() > 0L && fallback.extension.lowercase() in setOf("bin", "gguf")) {
                    mapOf("whisper_ggml" to fallback)
                } else {
                    emptyMap()
                }
            modelEntry = archFiles["whisper_ggml"]
                ?: fallback.takeIf { detected != null }
        } else {
            arch = preset.architecture
            archFiles = emptyMap()
            modelEntry = null
        }

        return ResolvedLocalBinding(
            preset = preset,
            probed = probed,
            modelEntry = modelEntry,
            architecture = arch,
            archFiles = archFiles,
            compatibleRuntime = selectCompatibleRuntime(usage.availableRuntimes, arch, archFiles, modelEntry),
            requiredRuntimeHint = requiredRuntimeHint(arch, archFiles, modelEntry),
        )
    }

    private fun resolveFallbackModel(models: List<File>, configuredName: String): File? {
        val validCandidates = models.filter { cand ->
            when {
                cand.isDirectory -> LocalAsrModelCatalog.detectArchitecture(cand) != null
                cand.isFile -> cand.length() > 0L && cand.extension.lowercase() in setOf("bin", "gguf")
                else -> false
            }
        }
        return matchModel(validCandidates, configuredName)
    }

    /**
     * 导入离线识别引擎：支持单 `.exe`（若同目录含配套运行库 `.dll` 一并带入）、引擎目录，或 `.zip`/`.tar.gz`/`.tar.bz2` 压缩包自动解压并校验可执行文件。
     */
    fun importRuntime(source: File, rootDir: File = root()): File {
        require(source.exists()) { "所选路径不存在：${source.name}" }
        val rtRoot = runtimeDir(rootDir)

        if (isRuntimeArchiveFile(source)) {
            val staging = File(cacheDir(rootDir).apply { mkdirs() }, ".staging-rt-${java.util.UUID.randomUUID()}")
            try {
                val lower = source.name.lowercase()
                val unpacked = if (lower.endsWith(".tar.bz2") || lower.endsWith(".tbz2")) {
                    LocalAsrArchiveImporter.unpackTarBz2WithSystemTar(source, staging)
                        ?: throw IllegalArgumentException("当前系统无法自动解压 ${source.name}，请先手工解压后导入引擎目录")
                } else {
                    source.inputStream().use { stream ->
                        LocalAsrArchiveImporter.unpackStream(stream, source.name, staging)
                    }
                }
                require(unpacked > 0) { "引擎压缩包为空：${source.name}" }
                val payloadDir = unwrapRuntimePayloadDir(staging)
                val found = discoverRuntimes(payloadDir, maxDepth = 3).filter { isSupportedRuntimeExe(it) }
                require(found.isNotEmpty()) {
                    "压缩包内未检测到受支持的离线引擎（需包含 sherpa-onnx-offline.exe 或 whisper-cli.exe，且目录嵌套不超过 3 层）"
                }
                val folderName = LocalAsrModelCatalog.cleanCustomDisplayName(source.name)
                    .replace(Regex("""[\\/:*?"<>|]"""), "_")
                    .ifBlank { "sherpa-onnx" }
                val copied = copyIntoManagedDir(payloadDir, rtRoot, explicitTargetName = folderName)
                return discoverRuntimes(copied, maxDepth = 3).firstOrNull { isSupportedRuntimeExe(it) } ?: copied
            } finally {
                runCatching { staging.deleteRecursively() }
            }
        }

        if (source.isDirectory) {
            val target = File(rtRoot, source.name.trim())
            val srcCanon = source.canonicalFile
            val dstCanon = target.canonicalFile
            if (srcCanon == dstCanon) {
                val existing = discoverRuntimes(source, maxDepth = 3).firstOrNull { isSupportedRuntimeExe(it) }
                    ?: throw IllegalArgumentException("所选目录中未找到受支持的离线引擎（需包含 sherpa-onnx-offline.exe 或 whisper-cli.exe）")
                return existing
            }
            val srcPath = srcCanon.toPath().normalize()
            val dstPath = dstCanon.toPath().normalize()
            require(!dstPath.startsWith(srcPath) && !srcPath.startsWith(dstPath)) {
                "不能将目录复制到自身、子目录或父目录中：${source.name}"
            }
            val found = discoverRuntimes(source, maxDepth = 3).filter { isSupportedRuntimeExe(it) }
            require(found.isNotEmpty()) {
                "所选目录中未找到受支持的离线引擎（需包含 sherpa-onnx-offline.exe 或 whisper-cli.exe，且嵌套不超过 3 层）"
            }
            val copied = copyIntoManagedDir(source, rtRoot)
            return discoverRuntimes(copied, maxDepth = 3).firstOrNull { isSupportedRuntimeExe(it) } ?: copied
        }

        require(source.isFile && source.length() > 0L) { "所选引擎文件为空或不可读：${source.name}" }
        require(source.extension.equals("exe", ignoreCase = true) && isSupportedRuntimeExe(source)) {
            "所选文件不是受支持的离线识别引擎（支持 sherpa-onnx-offline.exe、whisper-cli.exe 或对应的 .zip/.tar.gz/.tar.bz2 引擎压缩包）"
        }

        // 若所选 .exe 已位于托管 runtime 目录中，直接幂等返回，避免自覆盖或重复拷贝
        val srcPath = source.canonicalFile.toPath().normalize()
        val rtRootPath = rtRoot.canonicalFile.toPath().normalize()
        if (srcPath.startsWith(rtRootPath)) {
            return source
        }

        val companionDlls = findCompanionRuntimeDlls(source)
        if (companionDlls.isNotEmpty()) {
            val stageDir = Files.createTempDirectory(rtRoot.apply { mkdirs() }.toPath(), ".stage-").toFile()
            try {
                Files.copy(source.toPath(), File(stageDir, source.name).toPath(), StandardCopyOption.REPLACE_EXISTING)
                companionDlls.forEach { dll ->
                    Files.copy(dll.toPath(), File(stageDir, dll.name).toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
                val bundleName = source.nameWithoutExtension.ifBlank { "runtime" }
                val copied = copyIntoManagedDir(stageDir, rtRoot, explicitTargetName = bundleName)
                return File(copied, source.name)
            } finally {
                runCatching { stageDir.deleteRecursively() }
            }
        }
        return copyIntoManagedDir(source, rtRoot)
    }

    private fun unwrapRuntimePayloadDir(staging: File): File {
        var current = staging
        repeat(6) {
            val children = current.listFiles()?.filterNot { it.name.startsWith(".") }.orEmpty()
            val singleDir = children.singleOrNull { it.isDirectory }
            if (children.size == 1 && singleDir != null) {
                current = singleDir
                return@repeat
            }
            if (discoverRuntimes(current, maxDepth = 3).any { isSupportedRuntimeExe(it) }) {
                return current
            }
            // 若深层存在引擎，定位其所在的最近容器目录以保证复制进 runtime/<name>/ 后仍位于 maxDepth(4) 内
            val deepExe = discoverRuntimes(current, maxDepth = 8).firstOrNull { isSupportedRuntimeExe(it) }
            if (deepExe != null) {
                return deepExe.parentFile ?: current
            }
            return current
        }
        val deepExe = discoverRuntimes(current, maxDepth = 8).firstOrNull { isSupportedRuntimeExe(it) }
        return if (discoverRuntimes(current, maxDepth = 3).any { isSupportedRuntimeExe(it) }) {
            current
        } else {
            deepExe?.parentFile ?: current
        }
    }

    private fun findCompanionRuntimeDlls(exeFile: File): List<File> {
        val parent = exeFile.parentFile ?: return emptyList()
        if (!parent.isDirectory) return emptyList()
        val parentLower = parent.name.lowercase()
        val userHome = System.getProperty("user.home")?.let { runCatching { File(it).canonicalFile }.getOrNull() }
        val parentCanon = runCatching { parent.canonicalFile }.getOrNull()
        val isSharedBroadDir = parentLower in setOf("windows", "system32", "syswow64", "downloads", "desktop", "documents") ||
            (userHome != null && parentCanon == userHome)
        val allDlls = parent.listFiles().orEmpty().filter { f ->
            f.isFile && f.extension.equals("dll", ignoreCase = true)
        }
        if (allDlls.isEmpty()) return emptyList()
        val hasKnownRuntimeDll = allDlls.any { f ->
            val lower = f.name.lowercase()
            COMPANION_DLL_PREFIXES.any { lower.startsWith(it) }
        }
        return if (!isSharedBroadDir && (hasKnownRuntimeDll || allDlls.size <= 40)) {
            allDlls
        } else {
            allDlls.filter { f ->
                val lower = f.name.lowercase()
                COMPANION_DLL_PREFIXES.any { lower.startsWith(it) }
            }
        }
    }

    fun importPresetModelDir(sourceDir: File, preset: LocalAsrModelPreset, rootDir: File = root()): File {
        require(sourceDir.isDirectory) { "所选路径不是目录：${sourceDir.name}" }
        val cleanId = preset.id.trim()
        require(cleanId.isNotEmpty() && cleanId != "." && cleanId != ".." && !cleanId.contains('/') && !cleanId.contains('\\')) {
            "无效的模型标识：${preset.id}"
        }
        val asrParent = File(modelsDir(rootDir), "asr")
        val target = File(asrParent, cleanId)
        val srcCanon = sourceDir.canonicalFile
        val dstCanon = target.canonicalFile
        if (srcCanon != dstCanon) {
            val srcPath = srcCanon.toPath().normalize()
            val dstPath = dstCanon.toPath().normalize()
            require(!dstPath.startsWith(srcPath) && !srcPath.startsWith(dstPath)) {
                "不能将目录复制到自身、子目录或父目录中：${sourceDir.name}"
            }
        }
        val parentName = sourceDir.parentFile?.name.orEmpty()
        val hasUnsupportedAncestor = LocalAsrModelCatalog.isUnsupportedStreamingTransducerName(parentName)
        val allowNemoFromParent = preset.architecture == LocalAsrArch.NEMO_TRANSDUCER &&
            !hasUnsupportedAncestor &&
            LocalAsrModelCatalog.isNemoTransducerName(parentName)
        val valid = !hasUnsupportedAncestor && (
            LocalAsrModelCatalog.checkFilesForArch(
                dir = sourceDir,
                arch = preset.architecture,
                allowFireRedWithoutMarker = (preset.architecture == LocalAsrArch.FIRE_RED_ASR),
                allowNemoWithoutMarker = allowNemoFromParent,
            ) != null || (preset.architecture == LocalAsrArch.WHISPER &&
                LocalAsrModelCatalog.detectArchitecture(sourceDir, preferredArch = LocalAsrArch.WHISPER)?.first == LocalAsrArch.WHISPER)
            )
        require(valid) { "所选目录未包含完整的 ${preset.shortName} 权重文件，已保留原有模型" }
        if (srcCanon == dstCanon) return target
        return copyIntoManagedDir(sourceDir, asrParent, explicitTargetName = cleanId)
    }

    fun importPresetModelFile(sourceFile: File, preset: LocalAsrModelPreset, rootDir: File = root()): File {
        require(sourceFile.isFile && sourceFile.length() > 0L) {
            "所选模型文件为空或不可读：${sourceFile.name}，已保留原有模型"
        }
        val cleanId = preset.id.trim()
        require(cleanId.isNotEmpty() && cleanId != "." && cleanId != ".." && !cleanId.contains('/') && !cleanId.contains('\\')) {
            "无效的模型标识：${preset.id}"
        }
        val asrDir = File(modelsDir(rootDir), "asr").apply { mkdirs() }
        val targetDir = File(asrDir, cleanId)
        val stageDir = Files.createTempDirectory(asrDir.toPath(), ".stage-").toFile()
        try {
            val stagedFile = File(stageDir, sourceFile.name)
            Files.copy(sourceFile.toPath(), stagedFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            copyIntoManagedDir(stageDir, asrDir, explicitTargetName = cleanId)
            return File(targetDir, sourceFile.name)
        } finally {
            runCatching { stageDir.deleteRecursively() }
        }
    }

    fun importModel(source: File, rootDir: File = root()): File {
        require(source.exists()) { "所选路径不存在：${source.name}" }
        if (source.isDirectory) {
            val arch = LocalAsrModelCatalog.detectArchitecture(source, nameHints = listOf(source.name))
                ?: throw IllegalArgumentException("所选目录未包含完整且非空的识别模型文件：${source.name}，已保留原有模型")
            val matching = LocalAsrModelCatalog.findMatchingPreset(source.name, arch.first)
            val dst = if (matching != null) {
                File(modelsDir(rootDir), "asr/${matching.id}")
            } else {
                File(modelsDir(rootDir), "asr/${source.name}")
            }
            return copyIntoManagedDir(source, dst.parentFile ?: modelsDir(rootDir), explicitTargetName = dst.name)
        }
        require(source.isFile && source.length() > 0L) {
            "所选模型文件为空（0 字节）：${source.name}，已保留原有模型"
        }
        return copyIntoManagedDir(source, modelsDir(rootDir))
    }

    fun clearCache(rootDir: File = root()): Long {
        val dir = cacheDir(rootDir)
        if (!dir.exists()) return 0L
        val before = directoryBytes(dir)
        dir.listFiles()?.forEach { child ->
            runCatching { child.deleteRecursively() }
        }
        val after = directoryBytes(dir)
        return (before - after).coerceAtLeast(0L)
    }

    /**
     * 停止所有活跃字幕任务、释放子进程资源，并从磁盘彻底删除引擎、模型与临时缓存（可选同步清空术语表）。
     * 绝不删除录制目录或导出目录中已生成的 `.srt` / `subtitles.jsonl` 字幕产物。
     */
    suspend fun uninstallAndRelease(
        rootDir: File = root(),
        includeGlossary: Boolean = false,
        glossaryClear: () -> Unit = { SubtitleGlossary.clearAll() },
        stopActiveTasks: suspend () -> Unit = { SubtitleService.shutdown() },
    ): SubtitleUninstallReport {
        runCatching { stopActiveTasks() }
            .onFailure { AppLog.w(TAG, "停止活跃字幕任务时遇到异常：${it.message}", it) }
        BuiltInSubtitleEngine.releaseMemory()

        val before = inspectStorage(rootDir).totalBytes
        val beforeGlossary = if (includeGlossary) SubtitleGlossary.storageBytes() else 0L
        val failed = mutableListOf<String>()
        listOf(runtimeDir(rootDir), modelsDir(rootDir), cacheDir(rootDir)).forEach { dir ->
            if (dir.exists()) {
                val ok = deleteTreeWithRetries(dir)
                if (!ok && dir.exists()) {
                    failed += dir.absolutePath
                }
            }
        }
        if (includeGlossary) {
            runCatching { glossaryClear() }
        }
        if (rootDir.isDirectory && rootDir.listFiles()?.isEmpty() == true) {
            runCatching { rootDir.delete() }
        }
        val after = inspectStorage(rootDir).totalBytes
        return SubtitleUninstallReport(
            freedBytes = ((before + beforeGlossary) - after).coerceAtLeast(0L),
            remainingBytes = after,
            failedPaths = failed,
        )
    }

    internal fun matchModel(models: List<File>, configuredName: String): File? {
        if (models.isEmpty()) return null
        val target = configuredName.trim()
        if (target.isNotEmpty()) {
            models.firstOrNull {
                it.name.equals(target, ignoreCase = true) ||
                    it.nameWithoutExtension.equals(target, ignoreCase = true)
            }?.let { return it }
        }
        return models.first()
    }

    private fun copyIntoManagedDir(
        source: File,
        destDir: File,
        explicitTargetName: String? = null,
    ): File {
        require(source.exists()) { "所选路径不存在：${source.name}" }
        val cleanName = (explicitTargetName ?: source.name).trim()
        require(cleanName.isNotEmpty() && cleanName != "." && cleanName != "..") { "无效的名称：$cleanName" }
        val target = File(destDir, cleanName)
        val srcCanon = source.canonicalFile
        val dstCanon = target.canonicalFile
        if (srcCanon == dstCanon) return target
        if (source.isDirectory) {
            val srcPath = srcCanon.toPath().normalize()
            val dstPath = dstCanon.toPath().normalize()
            require(!dstPath.startsWith(srcPath) && !srcPath.startsWith(dstPath)) {
                "不能将目录复制到自身、子目录或父目录中：${source.name}"
            }
        }
        destDir.mkdirs()
        val staging = File(destDir, ".staging-${java.util.UUID.randomUUID()}")
        val backup = File(destDir, ".backup-${java.util.UUID.randomUUID()}")
        var movedOldToBackup = false
        try {
            if (source.isDirectory) {
                copyDirectoryRecursively(source, staging)
            } else {
                Files.copy(source.toPath(), staging.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            if (target.exists()) {
                Files.move(target.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING)
                movedOldToBackup = true
            }
            Files.move(staging.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            if (movedOldToBackup) {
                runCatching { backup.deleteRecursively() }
            }
            return target
        } catch (e: Throwable) {
            runCatching { staging.deleteRecursively() }
            if (movedOldToBackup && !target.exists() && backup.exists()) {
                runCatching { Files.move(backup.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING) }
            }
            throw e
        }
    }

    private fun copyDirectoryRecursively(src: File, dst: File) {
        dst.mkdirs()
        val children = src.listFiles() ?: return
        for (child in children) {
            val out = File(dst, child.name)
            if (child.isDirectory) {
                copyDirectoryRecursively(child, out)
            } else {
                Files.copy(child.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }

    private fun deleteTreeWithRetries(dir: File): Boolean {
        if (!dir.exists()) return true
        repeat(5) { attempt ->
            if (dir.deleteRecursively() || !dir.exists()) return true
            if (attempt < 4) Thread.sleep(100)
        }
        return !dir.exists()
    }

    private fun isInternalTempName(name: String): Boolean =
        name.startsWith(".staging-") || name.startsWith(".backup-") || name.startsWith(".stage-")

    private fun discoverRuntimes(dir: File, maxDepth: Int = 4): List<File> {
        if (!dir.isDirectory) return emptyList()
        val candidates = dir.walkTopDown()
            .maxDepth(maxDepth)
            .onEnter { !isInternalTempName(it.name) }
            .filter {
                !isInternalTempName(it.name) &&
                    it.isFile &&
                    it.extension.equals("exe", ignoreCase = true) &&
                    !it.name.startsWith("unins", ignoreCase = true)
            }
            .toList()
        return candidates.sortedWith(
            compareBy<File>(
                { f -> PREFERRED_RUNTIME_NAMES.indexOfFirst { it.equals(f.name, ignoreCase = true) }.let { if (it < 0) Int.MAX_VALUE else it } },
                { it.name.lowercase() },
            ),
        )
    }

    private fun discoverModels(dir: File): List<File> {
        if (!dir.isDirectory) return emptyList()
        val result = mutableListOf<File>()
        val children = dir.listFiles().orEmpty()
        for (entry in children) {
            if (isInternalTempName(entry.name)) continue
            if (entry.isFile && entry.length() > 0L && entry.extension.lowercase() in MODEL_EXTENSIONS) {
                result += entry
            } else if (entry.isDirectory) {
                if (entry.name.equals("asr", ignoreCase = true)) {
                    entry.listFiles().orEmpty()
                        .filter { !isInternalTempName(it.name) && it.isDirectory && hasModelFilesInside(it) }
                        .forEach { result += it }
                } else if (hasModelFilesInside(entry)) {
                    result += entry
                }
            }
        }
        return result.sortedBy { it.name.lowercase() }
    }

    private fun hasModelFilesInside(dir: File): Boolean =
        dir.walkTopDown().maxDepth(3).any { it.isFile && it.length() > 0L && it.extension.lowercase() in MODEL_EXTENSIONS }

    internal fun directoryBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        return dir.walkTopDown()
            .filter { it.isFile }
            .sumOf { it.length() }
    }

    internal fun defaultFfmpegAvailable(configuredPath: String): Boolean {
        val resolved = FFmpegEngine.resolveFfmpegPath(configuredPath)
        val asFile = File(resolved)
        if (asFile.isAbsolute || resolved.contains('/') || resolved.contains('\\')) {
            return asFile.isFile
        }
        val pathEnv = System.getenv("PATH").orEmpty()
        if (pathEnv.isBlank()) return false
        val names = if (resolved.endsWith(".exe", ignoreCase = true)) listOf(resolved) else listOf(resolved, "$resolved.exe")
        return pathEnv.split(File.pathSeparatorChar)
            .filter { it.isNotBlank() }
            .any { dir -> names.any { name -> File(dir, name).isFile } }
    }

    private fun isValidEndpointUrl(raw: String): Boolean {
        if (raw.isBlank() || raw.any { it <= ' ' }) return false
        return runCatching {
            val uri = URI(raw.trim())
            val scheme = uri.scheme?.lowercase()
            (scheme == "http" || scheme == "https" || scheme == "ws" || scheme == "wss") &&
                !uri.host.isNullOrBlank()
        }.getOrDefault(false)
    }

    private fun isLoopbackOrPrivate(raw: String): Boolean = runCatching {
        val host = URI(raw.trim()).host ?: ""
        EndpointUrlPolicy.isLocalOrPrivateHost(host)
    }.getOrDefault(false)
}
