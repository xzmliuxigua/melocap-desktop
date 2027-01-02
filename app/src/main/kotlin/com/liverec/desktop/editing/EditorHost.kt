package com.liverec.desktop.editing

import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.recorder.RecordingStorage
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/**
 * 剪辑内核对宿主环境的最小抽象接口。
 *
 * 作用：把「直播录制桌面端（MeloCap）」和「独立剪辑器 / CLI / MCP 无界面模式」彻底解耦——
 * 剪辑核心只认根目录、草稿库、成片目录、FFmpeg 路径与可选回调，不再直接绑定 `MonitorHost`。
 */
interface EditorHost {
    /** 是否处于独立模式（独立模式下不联动直播监控与主应用导出库）。 */
    val isStandalone: Boolean

    /** 录播会话根目录（独立模式允许指向空目录或任意自定义素材根目录）。 */
    fun recordingsRoot(): File

    /** 剪辑工作区根目录（含 `projects/` 与 `films/`）。 */
    fun editingRoot(): File

    /** 草稿存储仓库（与 [EditingStorage.projectsOf] 共享进程级 WriteGate）。 */
    fun projectsStore(): ClipProjectStore = EditingStorage.projectsOf(editingRoot())

    /** 成片输出目录。 */
    fun filmsRoot(): File = EditingStorage.filmsRootOf(editingRoot())

    /** 单个草稿目录。 */
    fun projectDir(projectId: String): File = EditingStorage.projectDirOf(editingRoot(), projectId)

    /** 解析可用 FFmpeg 可执行文件路径（失败返回空串或原配置值）。 */
    fun resolveFfmpegPath(): String

    /** 宿主当前配置快照（独立/无界面模式返回 `null`）。 */
    fun currentConfig(): MonitorConfig? = null

    /** 当前是否存在活跃录制（无界面/独立模式返回 `false`）。 */
    fun isRecordingActive(): Boolean = false

    /** 成片导出完成后的可选通知钩子（主应用用于刷新导出库，独立模式空实现）。 */
    fun onFilmExported(file: File) {}
}

/**
 * 依附西瓜录制（MeloCap）主应用的默认宿主实现。
 * 所有全局对象均在方法体内按需惰性读取，确保在未初始化 `MonitorHost` 的 CLI/MCP 进程中加载类不会崩溃。
 */
object LiveRecEditorHost : EditorHost {
    override val isStandalone: Boolean = false

    override fun recordingsRoot(): File = RecordingStorage.root()

    override fun editingRoot(): File = EditingStorage.root(recordingsRoot())

    override fun resolveFfmpegPath(): String {
        val configured = runCatching { MonitorHost.currentConfigOrNull()?.ffmpegPath.orEmpty() }.getOrDefault("")
        return runCatching { FFmpegEngine.resolveFfmpegPath(configured) }.getOrDefault(configured.ifBlank { "ffmpeg" })
    }

    override fun currentConfig(): MonitorConfig? = runCatching { MonitorHost.currentConfigOrNull() }.getOrNull()

    override fun isRecordingActive(): Boolean = false

    override fun onFilmExported(file: File) {
        runCatching {
            val exportRoot = ExportLibrary.root().canonicalFile
            if (file.canonicalFile.parentFile == exportRoot) {
                ExportLibrary.notifyChanged()
            }
        }
    }
}

/**
 * 独立剪辑器 / CLI / MCP 无界面模式使用的纯净宿主实现（零 `MonitorHost` / `ExportLibrary` 依赖）。
 */
class StandaloneEditorHost(
    private val workspaceDir: File,
    private val customRecordingsRoot: File? = null,
    private val ffmpegPathOverride: String? = null,
) : EditorHost {
    override val isStandalone: Boolean = true

    override fun recordingsRoot(): File =
        customRecordingsRoot?.absoluteFile ?: File(workspaceDir.absoluteFile, "recordings")

    override fun editingRoot(): File = workspaceDir.absoluteFile

    override fun resolveFfmpegPath(): String {
        val explicit = ffmpegPathOverride?.trim().orEmpty()
        if (explicit.isNotEmpty()) {
            return runCatching { FFmpegEngine.resolveFfmpegPath(explicit) }.getOrDefault(explicit)
        }
        return runCatching { FFmpegEngine.resolveFfmpegPath("") }.getOrDefault("ffmpeg")
    }

    override fun currentConfig(): MonitorConfig? = null

    override fun isRecordingActive(): Boolean = false

    override fun onFilmExported(file: File) {
        // 独立模式只写入工作区 films/，不联动西瓜录制导出库
    }
}

/**
 * 进程级默认剪辑宿主注册表。
 * 主应用保持默认 [LiveRecEditorHost]；独立启动、CLI、MCP 或单测可安全切换为 [StandaloneEditorHost]。
 */
object EditorHostRegistry {
    private val holder = AtomicReference<EditorHost>(LiveRecEditorHost)

    fun current(): EditorHost = holder.get()

    fun install(host: EditorHost) {
        holder.set(host)
    }

    fun reset() {
        holder.set(LiveRecEditorHost)
    }

    fun <T> withHost(host: EditorHost, block: () -> T): T {
        val prev = holder.getAndSet(host)
        return try {
            block()
        } finally {
            holder.set(prev)
        }
    }
}
