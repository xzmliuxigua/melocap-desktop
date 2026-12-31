package com.liverec.desktop.recorder

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * 录制引擎统一抽象：兼容进程内 Kotlin [FlvRecorder] 与独立轻后台进程 `DaemonRecordingBackend`。
 */
interface RecordingBackend {
    val stats: StateFlow<RecorderStats>
    var onSegmentClosed: ((File, Long) -> Unit)?
    var onFinishing: (() -> Unit)?

    /** 若录制引擎托管在轻后台进程中，返回其本地 HTTP FLV 预览中继地址。 */
    val relayUrl: String? get() = null

    /** 是否为可移交后台挂机的会话。 */
    val supportsDetach: Boolean get() = false

    fun currentTimelineMillis(): Long
    fun currentOutputDurationMillis(): Long
    fun isSplitPending(): Boolean
    fun segmentDurations(): List<Pair<String, Long>>
    fun updateSegmentMillis(newSegmentMillis: Long)
    fun requestSegmentSplit(): SplitSegmentSubmission
    fun cancelPendingSplitAsTimedOut(expected: CompletableDeferred<SplitSegmentOutcome>): Boolean

    /** 标记会话为后台挂机移交状态：后续退出 UI 时绝不能发送停录请求。 */
    fun markDetached() {}

    suspend fun run()
    fun stop()
}

/**
 * 进程内原生 [FlvRecorder] 后端实现（默认兼容回退路径）。
 */
class InProcessRecordingBackend(
    val recorder: FlvRecorder,
) : RecordingBackend {
    override val stats: StateFlow<RecorderStats> get() = recorder.stats

    override var onSegmentClosed: ((File, Long) -> Unit)?
        get() = recorder.onSegmentClosed
        set(value) {
            recorder.onSegmentClosed = value
        }

    override var onFinishing: (() -> Unit)?
        get() = recorder.onFinishing
        set(value) {
            recorder.onFinishing = value
        }

    override fun currentTimelineMillis(): Long = recorder.currentTimelineMillis()
    override fun currentOutputDurationMillis(): Long = recorder.currentOutputDurationMillis()
    override fun isSplitPending(): Boolean = recorder.isSplitPending()
    override fun segmentDurations(): List<Pair<String, Long>> = recorder.segmentDurations()
    override fun updateSegmentMillis(newSegmentMillis: Long) = recorder.updateSegmentMillis(newSegmentMillis)
    override fun requestSegmentSplit(): SplitSegmentSubmission = recorder.requestSegmentSplit()
    override fun cancelPendingSplitAsTimedOut(expected: CompletableDeferred<SplitSegmentOutcome>): Boolean =
        recorder.cancelPendingSplitAsTimedOut(expected)

    override suspend fun run() = recorder.run()
    override fun stop() = recorder.stop()
}
