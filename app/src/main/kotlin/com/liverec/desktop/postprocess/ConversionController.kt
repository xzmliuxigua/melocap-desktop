package com.liverec.desktop.postprocess

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.ConcurrencyGate
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.data.effectiveSwitch
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.recorder.RoomOverrides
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

enum class ConvertMode(val displayName: String) {
    TRANSMUX("无损转封装 MP4"),
    MKV_SUBTITLE("软字幕 MKV 封装"),
    BURN_DANMAKU("硬件加速弹幕硬压制"),
}

enum class ConvertPhase {
    QUEUED,
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED,
}

data class ConvertTask(
    val id: String,
    val sessionDir: File,
    val mode: ConvertMode,
    val label: String,
    val phase: ConvertPhase = ConvertPhase.QUEUED,
    val progress: Float = 0f,
    val message: String? = null,
    val startedAtMillis: Long = System.currentTimeMillis(),
    val outputFile: File? = null,
    /** 本场录制带来的房间级覆盖项；手动发起的转换用默认（全继承）。 */
    val overrides: RoomOverrides = RoomOverrides(),
)

object ConversionController {

    private const val TAG = "ConversionController"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()

    private val _tasks = MutableStateFlow<List<ConvertTask>>(emptyList())
    val tasks: StateFlow<List<ConvertTask>> = _tasks.asStateFlow()

    private val runningJobs = mutableMapOf<String, Job>()

    // 额度来自用户设置，而用户改这个值时很可能已经有任务在跑 ——
    // 所以闸门每次取号都现读配置，不用定容量的 Semaphore。见 [ConcurrencyGate]。
    private val gate = ConcurrencyGate {
        runCatching { MonitorHost.store.config.value.maxConcurrentConversions }.getOrDefault(2)
    }

    init {
        // 挂载到 RecordingController 的录制结束回调
        RecordingController.onSessionFinished = { finishedDir, overrides ->
            maybeAutoStart(finishedDir, overrides)
        }
    }

    val activeCount: Int
        get() = _tasks.value.count { it.phase == ConvertPhase.RUNNING || it.phase == ConvertPhase.QUEUED }

    fun maybeAutoStart(sessionDir: File, overrides: RoomOverrides = RoomOverrides()) {
        val config = runCatching { MonitorHost.store.config.value }.getOrNull() ?: return
        if (!effectiveSwitch(overrides.autoConvertToMp4, config.autoConvertToMp4)) return

        val targetMp4 = File(sessionDir, RecordingStorage.MP4_NAME)
        if (targetMp4.exists() && targetMp4.length() > 0L) {
            AppLog.i(TAG, "已存在转码产物，跳过自动转码：${sessionDir.name}")
            return
        }

        AppLog.i(TAG, "录制完成，自动触发无损转封装 MP4：${sessionDir.name}")
        enqueue(sessionDir, ConvertMode.TRANSMUX, overrides)
    }

    fun enqueue(sessionDir: File, mode: ConvertMode, overrides: RoomOverrides = RoomOverrides()): String {
        val id = UUID.randomUUID().toString()
        val meta = SessionMetaStore.read(sessionDir)
        val label = meta?.roomTitle ?: meta?.displayName ?: sessionDir.name

        val task = ConvertTask(
            id = id,
            sessionDir = sessionDir,
            mode = mode,
            label = label,
            overrides = overrides,
        )

        _tasks.update { it + task }

        val job = scope.launch {
            gate.withSlot { runTask(task) }
        }

        synchronized(lock) {
            runningJobs[id] = job
        }

        job.invokeOnCompletion {
            synchronized(lock) { runningJobs.remove(id) }
        }

        return id
    }

    fun enqueueRemuxMp4(sessionDir: File): String = enqueue(sessionDir, ConvertMode.TRANSMUX)
    fun enqueueRemuxMkv(sessionDir: File): String = enqueue(sessionDir, ConvertMode.MKV_SUBTITLE)
    fun enqueueBurnDanmaku(sessionDir: File): String = enqueue(sessionDir, ConvertMode.BURN_DANMAKU)

    fun cancel(id: String) {
        synchronized(lock) {
            runningJobs[id]?.cancel()
        }
        mutate(id) { it.copy(phase = ConvertPhase.CANCELLED, message = "已取消") }
    }

    fun cancelAll() {
        val keys = synchronized(lock) { runningJobs.keys.toList() }
        keys.forEach(::cancel)
    }

    fun remove(id: String) {
        cancel(id)
        _tasks.update { it.filterNot { t -> t.id == id } }
    }

    fun clearFinished() {
        _tasks.update { it.filter { t -> t.phase == ConvertPhase.RUNNING || t.phase == ConvertPhase.QUEUED } }
    }

    private suspend fun runTask(task: ConvertTask) {
        mutate(task.id) { it.copy(phase = ConvertPhase.RUNNING, message = "处理中…") }
        AppLog.i(TAG, "开始执行转换任务：${task.mode.displayName} - ${task.label}")

        val config = runCatching { MonitorHost.store.config.value }.getOrNull()
        val ffmpegBin = config?.let { FFmpegEngine.resolveFfmpegPath(it.ffmpegPath) } ?: FFmpegEngine.resolveFfmpegPath()
        val hwAcc = config?.hardwareAcceleration ?: "auto"

        try {
            val resultFile = when (task.mode) {
                ConvertMode.TRANSMUX -> RemuxWorker.remuxToMp4(
                    sessionDir = task.sessionDir,
                    ffmpegBin = ffmpegBin,
                    onProgress = { p -> mutate(task.id) { it.copy(progress = p) } },
                )
                ConvertMode.MKV_SUBTITLE -> RemuxWorker.remuxToMkvWithSubtitles(
                    sessionDir = task.sessionDir,
                    ffmpegBin = ffmpegBin,
                    onProgress = { p -> mutate(task.id) { it.copy(progress = p) } },
                )
                ConvertMode.BURN_DANMAKU -> DanmakuBurnWorker.burnDanmaku(
                    sessionDir = task.sessionDir,
                    ffmpegBin = ffmpegBin,
                    hwPreference = hwAcc,
                    onProgress = { p -> mutate(task.id) { it.copy(progress = p) } },
                )
            }

            if (resultFile != null && resultFile.exists() && resultFile.length() > 0L) {
                mutate(task.id) {
                    it.copy(
                        phase = ConvertPhase.COMPLETED,
                        progress = 1f,
                        message = "已完成",
                        outputFile = resultFile,
                    )
                }
                AppLog.i(TAG, "转换任务完成：${task.label} -> ${resultFile.name}")

                // 若开启了“转封装后删除 FLV 原文件”
                if (
                    task.mode == ConvertMode.TRANSMUX &&
                    effectiveSwitch(task.overrides.deleteSourceAfterConvert, config?.deleteSourceAfterConvert == true)
                ) {
                    val segments = RecordingStorage.segments(task.sessionDir)
                    var deletedBytes = 0L
                    segments.forEach { seg ->
                        val len = seg.length()
                        if (seg.delete()) deletedBytes += len
                    }
                    if (deletedBytes > 0) {
                        AppLog.i(TAG, "已清理 FLV 源分段文件，释放 ${RecordingStorage.formatSize(deletedBytes)}")
                    }
                }
            } else {
                mutate(task.id) { it.copy(phase = ConvertPhase.FAILED, message = "转换未成功生成目标文件") }
            }
        } catch (e: CancellationException) {
            mutate(task.id) { it.copy(phase = ConvertPhase.CANCELLED, message = "已取消") }
            throw e
        } catch (e: Exception) {
            AppLog.e(TAG, "转换任务失败：${e.message}", e)
            mutate(task.id) { it.copy(phase = ConvertPhase.FAILED, message = e.message ?: "未知异常") }
        }
    }

    private fun mutate(id: String, transform: (ConvertTask) -> ConvertTask) {
        _tasks.update { current ->
            val index = current.indexOfFirst { it.id == id }
            if (index < 0) current
            else current.toMutableList().apply { this[index] = transform(this[index]) }
        }
    }
}
