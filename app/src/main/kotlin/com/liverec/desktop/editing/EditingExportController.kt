package com.liverec.desktop.editing

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.postprocess.FFmpegEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

/** 一次成片导出的快照。 */
data class ExportJob(
    val id: String,
    val projectId: String,
    val projectName: String,
    val phase: ExportPhase = ExportPhase.RUNNING,
    val progress: Float = 0f,
    val message: String? = null,
    val output: File? = null,
)

enum class ExportPhase {
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED,
}

/**
 * 成片导出的后台控制器。
 *
 * ## 为什么要独立一层
 *
 * 导出是**全片重编码**，几分钟到几十分钟。用户完全可能在导出中途切去看别的页面、
 * 甚至关掉草稿 —— 这些都不应该把正在跑的 FFmpeg 弄死。
 * 所以导出跑在这个单例的独立 scope 里，界面只是订阅者。
 *
 * ## 同一个项目同时只跑一个
 *
 * 连点两次导出会得到两个名字不同的文件，那不是错，但对用户来说就是
 * 「怎么多了一个」。这里直接把重复点击当成一次。
 */
internal fun formatExportDoneMessage(outcome: FilmOutcome.Done): String =
    if (outcome.notes.isEmpty()) "已完成" else "已完成（${outcome.notes.joinToString("；")}）"

object EditingExportController {

    private const val TAG = "EditingExport"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _jobs = MutableStateFlow<List<ExportJob>>(emptyList())
    val jobs: StateFlow<List<ExportJob>> = _jobs.asStateFlow()

    private val running = HashMap<String, Job>()

    /**
     * 已经分配出去、但还没落盘的成片路径。
     *
     * `nextFilmFile` 只看「这个名字此刻在不在」，而两个导出同时开始时
     * 目标文件都还没被创建 —— 它们会拿到同一个路径。
     * 这里在进程内把已分配的路径记下来，避开重复。
     * （跨进程由 `main.kt` 的单实例锁挡住）
     */
    private val reservedOutputs = HashSet<File>()

    /** 取一个没被占的成片路径，并在进程内占住它。 */
    internal fun reserveOutput(dir: File, atMillis: Long, name: String): File = synchronized(reservedOutputs) {
        var candidate = nextFilmFile(dir, atMillis, name).absoluteFile
        var n = 2
        while (candidate in reservedOutputs || candidate.exists()) {
            candidate = File(dir, "${baseNameOf(atMillis, name)}_$n$FILM_SUFFIX").absoluteFile
            n++
        }
        reservedOutputs += candidate
        candidate
    }

    private fun releaseOutput(file: File) {
        synchronized(reservedOutputs) { reservedOutputs -= file.absoluteFile }
    }

    fun isOutputBusy(output: File): Boolean {
        val abs = output.absoluteFile
        if (synchronized(reservedOutputs) { abs in reservedOutputs }) return true
        return _jobs.value.any { it.phase == ExportPhase.RUNNING && it.output?.absoluteFile == abs }
    }

    fun jobFor(projectId: String): ExportJob? =
        _jobs.value.firstOrNull { it.projectId == projectId && it.phase == ExportPhase.RUNNING }

    /**
     * 开始导出。同一个项目已经在导出时直接返回那个任务。
     *
     * @return 新建或已有的任务 id；[plan] 不可导时 `null`
     */
    fun start(
        projectId: String,
        projectName: String,
        plan: ExportPlan,
        filmsDir: File,
    ): String? {
        if (plan !is ExportPlan.Ready) return null
        jobFor(projectId)?.let { return it.id }

        val id = UUID.randomUUID().toString()
        val output = reserveOutput(filmsDir, System.currentTimeMillis(), projectName)
        val job = ExportJob(id = id, projectId = projectId, projectName = projectName, output = output)
        _jobs.update { it + job }

        val handle = scope.launch {
            try {
                val config = runCatching { MonitorHost.store.config.value }.getOrNull()
                val outcome = FilmExporter.export(
                    plan = plan,
                    output = output,
                    ffmpegBin = config?.let { FFmpegEngine.resolveFfmpegPath(it.ffmpegPath) }
                        ?: FFmpegEngine.resolveFfmpegPath(),
                    hardwareAcceleration = config?.hardwareAcceleration ?: "auto",
                    subtitleMode = config?.subtitleExportMode ?: "soft",
                    subtitleStyle = config?.subtitleStyle,
                    onProgress = { p -> mutate(id) { it.copy(progress = p) } },
                )
                when (outcome) {
                    is FilmOutcome.Done -> mutate(id) {
                        it.copy(
                            phase = ExportPhase.COMPLETED,
                            progress = 1f,
                            message = formatExportDoneMessage(outcome),
                            output = outcome.output,
                        )
                    }
                    is FilmOutcome.Failed -> mutate(id) {
                        it.copy(phase = ExportPhase.FAILED, message = outcome.reason)
                    }
                }
            } catch (e: CancellationException) {
                mutate(id) { it.copy(phase = ExportPhase.CANCELLED, message = "已取消") }
                throw e
            } catch (e: Exception) {
                AppLog.e(TAG, "导出异常：${e.message}", e)
                mutate(id) { it.copy(phase = ExportPhase.FAILED, message = e.message ?: "未知异常") }
            }
        }

        synchronized(running) { running[id] = handle }
        handle.invokeOnCompletion {
            // 任务结束（成功/失败/取消）都释放占位，否则同一个路径永远拿不到第二次
            releaseOutput(output)
            synchronized(running) { running.remove(id) }
        }
        return id
    }

    fun cancel(id: String) {
        synchronized(running) { running[id]?.cancel() }
    }

    fun cancelAll() {
        val jobs = synchronized(running) { running.values.toList() }
        jobs.forEach { it.cancel() }
    }

    fun dismiss(id: String) {
        cancel(id)
        _jobs.update { list -> list.filterNot { it.id == id } }
    }

    fun clearFinished() {
        _jobs.update { list -> list.filter { it.phase == ExportPhase.RUNNING } }
    }

    private fun mutate(id: String, transform: (ExportJob) -> ExportJob) {
        _jobs.update { current ->
            val index = current.indexOfFirst { it.id == id }
            if (index < 0) current else current.toMutableList().apply { this[index] = transform(this[index]) }
        }
    }
}
