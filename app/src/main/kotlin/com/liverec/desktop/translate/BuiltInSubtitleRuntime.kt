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
) {
    val totalBytes: Long get() = runtimeBytes + modelsBytes + cacheBytes
    val totalWithGlossaryBytes: Long get() = totalBytes + glossaryBytes
}

data class BuiltInSubtitleState(
    val status: BuiltInSubtitleStatus,
    val engineMode: String,
    val message: String,
    val storage: SubtitleStorageUsage,
    val selectedRuntime: File? = null,
    val selectedModel: File? = null,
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

    private val MODEL_EXTENSIONS = setOf("bin", "gguf", "onnx", "pt", "pth")

    fun root(recordingsRoot: File = RecordingStorage.root()): File {
        val abs = recordingsRoot.absoluteFile
        return File(abs.parentFile ?: abs, DIR_NAME)
    }

    fun runtimeDir(rootDir: File = root()): File = File(rootDir, "runtime")
    fun modelsDir(rootDir: File = root()): File = File(rootDir, "models")
    fun cacheDir(rootDir: File = root()): File = File(rootDir, "cache")

    fun inspectStorage(rootDir: File = root()): SubtitleStorageUsage {
        val rtDir = runtimeDir(rootDir)
        val mdDir = modelsDir(rootDir)
        val chDir = cacheDir(rootDir)
        val terms = SubtitleGlossary.entriesFlow().value
        return SubtitleStorageUsage(
            rootDir = rootDir,
            runtimeBytes = directoryBytes(rtDir),
            modelsBytes = directoryBytes(mdDir),
            cacheBytes = directoryBytes(chDir),
            runtimes = discoverRuntimes(rtDir),
            models = discoverModels(mdDir),
            glossaryBytes = SubtitleGlossary.storageBytes(),
            glossaryTermCount = terms.size,
        )
    }

    fun inspect(
        config: MonitorConfig,
        rootDir: File = root(),
        ffmpegAvailable: (String) -> Boolean = ::defaultFfmpegAvailable,
        asrKeyLookup: (AsrEngine) -> String = { eng ->
            SubtitleKeys.getAsrKeyFor(eng.id, eng.id).ifBlank { config.subtitleAsrApiKey }
        },
    ): BuiltInSubtitleState {
        val usage = inspectStorage(rootDir)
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
            val effectiveEngine = if (asrEngine != AsrEngine.SENSEVOICE_LOCAL) asrEngine else AsrEngine.WHISPER_API
            val slot = EngineCatalog.resolveAsrSlot(modelCfg, effectiveEngine)
            val spec = EngineCatalog.findCloudAsr(effectiveEngine)
            val apiUrl = if (asrEngine != AsrEngine.SENSEVOICE_LOCAL) {
                slot.endpoint.ifBlank { modelCfg.asrEndpoint.ifBlank { spec?.defaultEndpoint.orEmpty() } }
            } else {
                config.subtitleAsrApiUrl.trim().ifBlank { slot.endpoint.ifBlank { spec?.defaultEndpoint.orEmpty() } }
            }
            val modelName = if (asrEngine != AsrEngine.SENSEVOICE_LOCAL) {
                slot.model.ifBlank { modelCfg.asrModel.ifBlank { spec?.defaultModel.orEmpty() } }
            } else {
                config.subtitleAsrModel.trim().ifBlank { slot.model.ifBlank { spec?.defaultModel.orEmpty() } }
            }
            val apiKey = asrKeyLookup(effectiveEngine).trim()

            if (!config.subtitleAllowNetwork) {
                return BuiltInSubtitleState(
                    status = BuiltInSubtitleStatus.CLOUD_CONFIG_MISSING,
                    engineMode = mode,
                    message = "在线语音识别需先开启「允许字幕模块联网」开关",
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
            if (effectiveEngine == AsrEngine.VOLCENGINE_ASR && slot.appId.ifBlank { modelCfg.asrAppId }.isBlank()) {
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

        val rt = usage.runtimes.firstOrNull()
        if (rt == null) {
            return BuiltInSubtitleState(
                status = BuiltInSubtitleStatus.RUNTIME_MISSING,
                engineMode = mode,
                message = "未导入本地识别引擎（支持 sherpa-onnx-offline.exe 或 whisper-cli.exe），请先导入或切换云端 ASR",
                storage = usage,
            )
        }

        val preset = LocalAsrModelCatalog.getPresetById(rootDir, modelCfg.asrLocalModelId)
        val probed = LocalAsrModelCatalog.probe(rootDir, preset.id)
        val fallbackModel = matchModel(usage.models, config.subtitleAsrModel)
        if (!probed.isReady && fallbackModel == null) {
            return BuiltInSubtitleState(
                status = BuiltInSubtitleStatus.MODEL_MISSING,
                engineMode = mode,
                message = "未导入本地识别模型（推荐 ${preset.shortName}，支持 .zip/.tar.gz 或模型文件/目录导入）",
                storage = usage,
                selectedRuntime = rt,
            )
        }
        val activeModelFile = probed.modelDir ?: probed.files.values.firstOrNull() ?: fallbackModel
        val modelLabel = if (probed.isReady) preset.shortName else (fallbackModel?.name ?: preset.shortName)
        return BuiltInSubtitleState(
            status = BuiltInSubtitleStatus.READY,
            engineMode = mode,
            message = "内置本地语音识别已就绪（引擎：${rt.name} · 模型：$modelLabel）",
            storage = usage,
            selectedRuntime = rt,
            selectedModel = activeModelFile,
        )
    }

    fun importRuntime(source: File, rootDir: File = root()): File =
        copyIntoManagedDir(source, runtimeDir(rootDir))

    fun importModel(source: File, rootDir: File = root()): File {
        val arch = if (source.isDirectory) LocalAsrModelCatalog.detectArchitecture(source) else null
        return if (arch != null) {
            val matching = LocalAsrModelCatalog.PRESETS.firstOrNull { it.architecture == arch.first }
            val dst = if (matching != null) {
                File(modelsDir(rootDir), "asr/${matching.id}")
            } else {
                File(modelsDir(rootDir), "asr/${source.name}")
            }
            copyIntoManagedDir(source, dst.parentFile ?: modelsDir(rootDir), explicitTargetName = dst.name)
        } else {
            copyIntoManagedDir(source, modelsDir(rootDir))
        }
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
        destDir.mkdirs()
        val target = File(destDir, cleanName)
        if (source.canonicalFile == target.canonicalFile) return target
        if (target.exists()) {
            target.deleteRecursively()
        }
        if (source.isDirectory) {
            copyDirectoryRecursively(source, target)
        } else {
            Files.copy(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        return target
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

    private fun discoverRuntimes(dir: File): List<File> {
        if (!dir.isDirectory) return emptyList()
        val candidates = mutableListOf<File>()
        val children = dir.listFiles().orEmpty()
        for (entry in children) {
            if (entry.isFile && entry.extension.equals("exe", ignoreCase = true)) {
                candidates += entry
            } else if (entry.isDirectory) {
                entry.listFiles()
                    .orEmpty()
                    .filter { it.isFile && it.extension.equals("exe", ignoreCase = true) }
                    .forEach { candidates += it }
            }
        }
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
            if (entry.isFile && entry.length() > 0L && entry.extension.lowercase() in MODEL_EXTENSIONS) {
                result += entry
            } else if (entry.isDirectory) {
                if (entry.name.equals("asr", ignoreCase = true)) {
                    entry.listFiles().orEmpty().filter { it.isDirectory && hasModelFilesInside(it) }.forEach { result += it }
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
