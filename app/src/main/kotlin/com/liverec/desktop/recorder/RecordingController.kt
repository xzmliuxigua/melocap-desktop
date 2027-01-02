package com.liverec.desktop.recorder

import com.liverec.desktop.translate.subtitleOptions

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.danmaku.DanmakuClient
import com.liverec.desktop.danmaku.DanmakuClients
import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.danmaku.effectivePriceCoin
import com.liverec.desktop.data.DANMAKU_INHERIT
import com.liverec.desktop.data.INHERIT_SWITCH
import com.liverec.desktop.data.MarkerSource
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.PerRoomSurgePolicy
import com.liverec.desktop.data.SEGMENT_INHERIT
import com.liverec.desktop.data.SessionMarker
import com.liverec.desktop.data.SessionMarkerStore
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.data.effectiveRecordDanmaku
import com.liverec.desktop.data.effectiveSegmentMinutes
import com.liverec.desktop.data.effectiveSwitch
import com.liverec.desktop.data.formatSegmentMinutesLabel
import com.liverec.desktop.data.resolveMaxSegmentBytes
import com.liverec.desktop.data.resolveSegmentMillis
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.platform.LivePlatform
import com.liverec.desktop.platform.LiveState
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.RoomInfo
import com.liverec.desktop.platform.StreamInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

enum class Phase { IDLE, PREPARING, RECORDING, STOPPING }

/**
 * 一场录制会话。
 */
data class RecordingSession(
    val key: String,
    val platform: PlatformId,
    val roomInput: String,
    val roomId: String? = null,
    val streamerId: String? = null,
    val displayName: String? = null,
    val automatic: Boolean = false,
    val phase: Phase = Phase.PREPARING,
    val sessionDir: File? = null,
    val title: String? = null,
    val anchorName: String? = null,
    val requestedQuality: Int = QUALITY_AUTO,
    val qualityLabel: String? = null,
    val message: String? = null,
    val startedAtMillis: Long = 0L,
    val stats: RecorderStats = RecorderStats(),
    val markers: List<SessionMarker> = emptyList(),
    val recordingId: String = UUID.randomUUID().toString(),
    val splitPending: Boolean = false,
) {
    val label: String get() = displayName?.takeIf { it.isNotBlank() } ?: roomId ?: roomInput
}

data class LiveMarkerResult(
    val marker: SessionMarker,
    val totalCount: Int,
)

/**
 * 房间级的录制覆盖项。
 *
 * 为什么打成一个包：[start] 已经有八个参数了，再加五个会让所有调用点
 * 都变成一屏字符串。合起来只需一个可选参数，且默认全部继承全局。
 * 所有字段都用 [INHERIT_SWITCH] / 空串表示「跟随全局」。
 */
data class RoomOverrides(
    val autoConvertToMp4: Int = INHERIT_SWITCH,
    val deleteSourceAfterConvert: Int = INHERIT_SWITCH,
    val autoUploadBilibili: Int = INHERIT_SWITCH,
    val recordDanmakuGift: Int = INHERIT_SWITCH,
    val recordDanmakuSuperChat: Int = INHERIT_SWITCH,
    val replaySurgePolicy: PerRoomSurgePolicy = PerRoomSurgePolicy(),
) {
    companion object {
        fun of(streamer: Streamer): RoomOverrides = RoomOverrides(
            autoConvertToMp4 = streamer.autoConvertToMp4,
            deleteSourceAfterConvert = streamer.deleteSourceAfterConvert,
            autoUploadBilibili = streamer.autoUploadBilibili,
            recordDanmakuGift = streamer.recordDanmakuGift,
            recordDanmakuSuperChat = streamer.recordDanmakuSuperChat,
            replaySurgePolicy = streamer.replaySurgePolicy(),
        )
    }
}

/**
 * 桌面端录制控制器：单例对象，调度多路手动或自动录制会话。
 */
object RecordingController {

    private const val TAG = "RecordingController"
    private const val HEAVY_LOSS_MILLIS = 2 * 60_000L
    private const val STOP_FORCE_CANCEL_MILLIS = 3_000L
    private const val STATS_MIRROR_INTERVAL_NANOS = 250_000_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()

    private val _sessions = MutableStateFlow<List<RecordingSession>>(emptyList())
    val sessions: StateFlow<List<RecordingSession>> = _sessions.asStateFlow()

    private data class ActiveSegmentBinding(
        val streamerId: String?,
        val initialPerRoomSegmentMinutes: Int,
    )

    private val jobs = mutableMapOf<String, Job>()
    private val recorders = mutableMapOf<String, RecordingBackend>()
    private val segmentBindings = mutableMapOf<String, ActiveSegmentBinding>()

    private val _detachableRecordingCount = MutableStateFlow(0)
    val detachableRecordingCount: StateFlow<Int> = _detachableRecordingCount.asStateFlow()

    @Volatile
    private var shuttingDown = false

    @Volatile
    private var detachShuttingDown = false

    private var segmentMinutesProvider: () -> Int = { MonitorConfig.DEFAULT_SEGMENT_MINUTES }
    private var latestPerRoomSegmentMinutesProvider: ((streamerId: String?, key: String) -> Int?)? = null
    private var recordDanmakuProvider: () -> Boolean = { true }
    private var recordDanmakuGiftProvider: () -> Boolean = { false }
    private var minGiftPriceRmbProvider: () -> Int = { 1 }
    private var recordDanmakuSuperChatProvider: () -> Boolean = { true }
    private var filterDuplicateDanmakuProvider: () -> Boolean = { true }
    private var recordingBackendModeProvider: () -> String = {
        com.liverec.desktop.monitor.MonitorHost.currentConfigOrNull()?.recordingBackendMode
            ?: MonitorConfig.RECORDING_BACKEND_AUTO
    }
    private var ffmpegPathProvider: () -> String = {
        com.liverec.desktop.postprocess.FFmpegEngine.resolveFfmpegPath()
    }
    private var onLostContent: (Long) -> Unit = {}

    /**
     * 录制完成回调钩子，供转换引擎或桌面通知监听。
     *
     * 第二个参数带上本场的房间级覆盖项：后处理要据此决定转不转、
     * 转完删不删源文件，而这些值只有开始录制时才知道。
     */
    var onSessionFinished: ((File, RoomOverrides) -> Unit)? = null

    private val sessionFinishedListeners =
        java.util.concurrent.CopyOnWriteArrayList<(File, RoomOverrides) -> Unit>()

    fun addSessionFinishedListener(listener: (File, RoomOverrides) -> Unit) {
        sessionFinishedListeners += listener
    }

    init {
        RecordingCleaner.registerActivePathsProvider { activeSessionPaths() }
    }

    fun configure(
        segmentMinutes: () -> Int,
        recordDanmaku: () -> Boolean,
        onLostContent: (Long) -> Unit = {},
        recordDanmakuGift: () -> Boolean = { false },
        minGiftPriceRmb: () -> Int = { 1 },
        recordDanmakuSuperChat: () -> Boolean = { true },
        filterDuplicateDanmaku: () -> Boolean = { true },
        ffmpegPath: () -> String = {
            com.liverec.desktop.postprocess.FFmpegEngine.resolveFfmpegPath()
        },
        latestPerRoomSegmentMinutes: ((streamerId: String?, key: String) -> Int?)? = null,
    ) {
        segmentMinutesProvider = segmentMinutes
        latestPerRoomSegmentMinutesProvider = latestPerRoomSegmentMinutes
        recordDanmakuProvider = recordDanmaku
        this.onLostContent = onLostContent
        recordDanmakuGiftProvider = recordDanmakuGift
        minGiftPriceRmbProvider = minGiftPriceRmb
        recordDanmakuSuperChatProvider = recordDanmakuSuperChat
        filterDuplicateDanmakuProvider = filterDuplicateDanmaku
        ffmpegPathProvider = ffmpegPath
    }

    val activeCount: Int
        get() = _sessions.value.count { it.phase == Phase.PREPARING || it.phase == Phase.RECORDING }

    fun isRecording(key: String): Boolean = _sessions.value.any {
        it.key == key && (it.phase == Phase.PREPARING || it.phase == Phase.RECORDING)
    }

    fun session(key: String): RecordingSession? = _sessions.value.firstOrNull { it.key == key }

    fun activeSessionPaths(): Set<String> =
        _sessions.value.mapNotNull { it.sessionDir?.absolutePath }.toSet()

    /** 获取某路活跃录制的标签时间轴位置（毫秒）。 */
    fun currentTimelineMillis(key: String): Long = synchronized(lock) {
        recorders[key]?.currentTimelineMillis() ?: session(key)?.stats?.markerPositionMillis ?: 0L
    }

    private data class LiveMarkerCapture(
        val session: RecordingSession,
        val dir: File,
        val positionMillis: Long,
        val createdAtMillis: Long,
    )

    /** 在点击回调中立即捕获这一场的身份、目录和播放位置，并与停录封口顺序化。 */
    private fun <T> submitLiveMarker(
        expected: RecordingSession,
        capturedPositionMillis: Long? = null,
        block: (LiveMarkerCapture) -> T,
    ): Deferred<T>? = synchronized(lock) {
        if (shuttingDown) return@synchronized null
        val current = session(expected.key)?.takeIf {
            it.recordingId == expected.recordingId && it.sessionDir == expected.sessionDir && it.phase == Phase.RECORDING
        } ?: return@synchronized null
        val dir = current.sessionDir ?: return@synchronized null
        val position = capturedPositionMillis ?: recorders[current.key]?.currentTimelineMillis()
            ?: current.stats.markerPositionMillis
        val capture = LiveMarkerCapture(current, dir, position.coerceAtLeast(0L), System.currentTimeMillis())
        SessionMarkerStore.submit(dir) { block(capture) }
    }

    fun submitAddLiveMarker(
        session: RecordingSession,
        label: String? = null,
        capturedPositionMillis: Long? = null,
        source: MarkerSource = MarkerSource.LIVE,
    ): Deferred<LiveMarkerResult>? = submitLiveMarker(session, capturedPositionMillis) { captured ->
        val outcome = SessionMarkerStore.add(
            sessionDir = captured.dir,
            positionMillis = captured.positionMillis,
            label = label,
            source = source,
            createdAtMillis = captured.createdAtMillis,
        )
        mutate(captured.session) { it.copy(markers = outcome.markers) }
        AppLog.i(TAG, "直播打点 [${captured.session.label}] ${outcome.marker.label} @ ${outcome.marker.positionMillis}ms（source=${source.key}，共 ${outcome.markers.size} 个）")
        LiveMarkerResult(marker = outcome.marker, totalCount = outcome.markers.size)
    }

    fun submitRenameLiveMarker(
        session: RecordingSession,
        markerId: String,
        newLabel: String,
    ): Deferred<SessionMarker?>? = submitLiveMarker(session) { captured ->
        val result = SessionMarkerStore.rename(captured.dir, markerId, newLabel)
        val updated = result.target ?: return@submitLiveMarker null
        mutate(captured.session) { it.copy(markers = result.markers) }
        AppLog.i(TAG, "更新直播打点 [${captured.session.label}] -> ${updated.label}")
        updated
    }

    fun submitRemoveLiveMarker(
        session: RecordingSession,
        markerId: String,
    ): Deferred<SessionMarker?>? = submitLiveMarker(session) { captured ->
        val result = SessionMarkerStore.remove(captured.dir, markerId)
        val removed = result.target ?: return@submitLiveMarker null
        mutate(captured.session) { it.copy(markers = result.markers) }
        AppLog.i(TAG, "删除直播打点 [${captured.session.label}] ${removed.label}")
        removed
    }

    suspend fun addLiveMarker(key: String, label: String? = null, capturedPositionMillis: Long? = null): LiveMarkerResult? =
        session(key)?.let { submitAddLiveMarker(it, label, capturedPositionMillis) }?.await()

    suspend fun renameLiveMarker(key: String, markerId: String, newLabel: String): SessionMarker? =
        session(key)?.let { submitRenameLiveMarker(it, markerId, newLabel) }?.await()

    suspend fun removeLiveMarker(key: String, markerId: String): SessionMarker? =
        session(key)?.let { submitRemoveLiveMarker(it, markerId) }?.await()

    /**
     * 对正在录制的会话发起不断流手动立即切段：
     * - 立即把会话的 [RecordingSession.splitPending] 置为 true，便于 UI 即刻反馈；
     * - 下一个关键帧落盘成正式 `.flv` 后自动清除 pending 并完成返回的 [SplitSegmentSubmission.completion]；
     * - 超过 [timeoutMillis]（默认 15 秒）仍未收到关键帧时自动取消等待并返回 [SplitSegmentOutcome.TimedOut]，避免按钮永久转圈。
     */
    fun submitSplitSegment(
        session: RecordingSession,
        timeoutMillis: Long = FlvRecorder.DEFAULT_SPLIT_TIMEOUT_MILLIS,
    ): SplitSegmentSubmission {
        val (recorder, current) = synchronized(lock) {
            if (shuttingDown) return SplitSegmentSubmission(SplitSegmentRequestStatus.NOT_RECORDING)
            val live = session(session.key)?.takeIf {
                it.recordingId == session.recordingId && it.phase == Phase.RECORDING
            } ?: return SplitSegmentSubmission(SplitSegmentRequestStatus.NOT_RECORDING)
            val rec = recorders[live.key] ?: return SplitSegmentSubmission(SplitSegmentRequestStatus.NOT_RECORDING)
            rec to live
        }
        val submission = recorder.requestSegmentSplit()
        if (submission.status == SplitSegmentRequestStatus.QUEUED) {
            mutate(current) { it.copy(splitPending = recorder.isSplitPending()) }
            val completion = submission.completion
            val timeoutJob = if (timeoutMillis > 0L && completion is kotlinx.coroutines.CompletableDeferred<SplitSegmentOutcome>) {
                scope.launch {
                    kotlinx.coroutines.delay(timeoutMillis)
                    recorder.cancelPendingSplitAsTimedOut(completion)
                }
            } else {
                null
            }
            completion?.invokeOnCompletion {
                timeoutJob?.cancel()
                mutate(current) { it.copy(splitPending = recorder.isSplitPending()) }
            }
        } else if (submission.status == SplitSegmentRequestStatus.ALREADY_PENDING) {
            mutate(current) { it.copy(splitPending = recorder.isSplitPending()) }
        }
        return submission
    }

    fun submitSplitSegment(
        key: String,
        timeoutMillis: Long = FlvRecorder.DEFAULT_SPLIT_TIMEOUT_MILLIS,
    ): SplitSegmentSubmission =
        session(key)?.let { submitSplitSegment(it, timeoutMillis) }
            ?: SplitSegmentSubmission(SplitSegmentRequestStatus.NOT_RECORDING)

    fun start(
        platform: PlatformId,
        roomInput: String,
        key: String = "${platform.key}:${roomInput.trim()}",
        streamerId: String? = null,
        displayName: String? = null,
        automatic: Boolean = false,
        quality: Int = QUALITY_AUTO,
        perRoomSegmentMinutes: Int = SEGMENT_INHERIT,
        perRoomRecordDanmaku: Int = DANMAKU_INHERIT,
        overrides: RoomOverrides = RoomOverrides(),
    ): Boolean {
        val recordingId = UUID.randomUUID().toString()
        val job = synchronized(lock) {
            if (shuttingDown) {
                AppLog.i(TAG, "应用正在退出，拒绝启动新录制：$key")
                return false
            }
            if (jobs.containsKey(key)) {
                AppLog.w(TAG, "$key 已在录制中，忽略本次请求")
                return false
            }
            _sessions.update { current ->
                current.filterNot { it.key == key } + RecordingSession(
                    key = key,
                    platform = platform,
                    roomInput = roomInput,
                    streamerId = streamerId,
                    displayName = displayName,
                    automatic = automatic,
                    phase = Phase.PREPARING,
                    startedAtMillis = System.currentTimeMillis(),
                    message = "正在解析房间号…",
                    requestedQuality = quality,
                    recordingId = recordingId,
                )
            }
            scope.launch {
                runSession(
                    key, recordingId, platform, roomInput,
                    streamerId, displayName, automatic, quality,
                    perRoomSegmentMinutes, perRoomRecordDanmaku, overrides,
                )
            }.also { jobs[key] = it }
        }

        job.invokeOnCompletion {
            val finishedDir = synchronized(lock) {
                if (jobs[key] !== job) return@invokeOnCompletion
                val backend = recorders.remove(key)
                segmentBindings.remove(key)
                updateDetachableCountLocked()
                val dir = session(key)?.takeIf { it.recordingId == recordingId }?.sessionDir
                jobs.remove(key)
                _sessions.update { current -> current.filterNot { it.recordingId == recordingId } }
                if ((backend as? DaemonRecordingBackend)?.isDetached == true) null else dir
            }
            if (finishedDir != null && !shuttingDown) {
                runCatching { onSessionFinished?.invoke(finishedDir, overrides) }
                sessionFinishedListeners.forEach { listener ->
                    runCatching { listener(finishedDir, overrides) }
                        .onFailure { err -> AppLog.w(TAG, "录制完成监听回调异常：${err.message}", err) }
                }
            }
        }
        return true
    }

    /** 标记应用进入退出阶段，阻止停录收尾时触发新的自动转码与新录制。 */
    fun beginShutdown() {
        synchronized(lock) {
            shuttingDown = true
            detachShuttingDown = false
        }
    }

    /**
     * 托盘「退出界面（后台挂机）」前置步骤（防误杀竞态）：
     * 必须**先**置位 `detachShuttingDown = true`，阻止随后的 `MonitorHost.shutdown()` 给已移交会话发 `stop`！
     */
    fun beginDetachShutdown(): Boolean {
        val (detachable, conn) = synchronized(lock) {
            shuttingDown = true
            detachShuttingDown = true
            recorders.values.filter { it.supportsDetach } to DaemonRuntime.currentConnection()
        }
        if (detachable.isEmpty()) return false
        val detachedAllOk = if (conn != null) {
            runCatching { DaemonRuntime.detachAll(conn) > 0 }.getOrDefault(false)
        } else {
            false
        }
        detachable.forEach { backend ->
            if (detachedAllOk && backend is DaemonRecordingBackend) {
                backend.markDetachedLocalOnly()
            } else {
                backend.markDetached()
            }
        }
        synchronized(lock) { updateDetachableCountLocked() }
        return true
    }

    /** 挂机退出时若仍有未支持挂机的进程内/回退录制，仍须优雅停录落盘，防止强退丢数据。 */
    suspend fun stopNonDetachableAndJoin(timeoutMillis: Long = 4_500L) {
        val nonDetachable = synchronized(lock) {
            jobs.mapNotNull { (key, job) ->
                val backend = recorders[key]
                if (backend == null || !backend.supportsDetach) Triple(key, job, backend) else null
            }
        }
        if (nonDetachable.isEmpty()) return
        for ((key, job, backend) in nonDetachable) {
            AppLog.i(TAG, "挂机退出前优雅收尾非挂机会话：$key")
            synchronized(lock) { session(key)?.let { sealLiveMarkers(it.key, it.recordingId) } }
            if (backend == null) job.cancel() else backend.stop()
        }
        kotlinx.coroutines.withTimeoutOrNull(timeoutMillis) {
            nonDetachable.forEach { (_, job, _) -> job.join() }
        }
    }

    /** 挂机退出时仅等待本地镜像协程收尾，绝不向后台发 stop。 */
    suspend fun joinActiveJobs(timeoutMillis: Long = 4_500L) {
        val activeJobs = synchronized(lock) { jobs.values.toList() }
        if (activeJobs.isEmpty()) return
        kotlinx.coroutines.withTimeoutOrNull(timeoutMillis) {
            activeJobs.forEach { it.join() }
        }
    }

    data class DaemonRestoreResult(
        val restoredCount: Int = 0,
        val queryFailed: Boolean = false,
        val disarmedMonitor: Boolean = false,
    )

    /**
     * 启动时**必须**在 `MonitorHost.init()` 之前调用：
     * 1. 探测 `~/.liverec/daemon.json` 并区分「查到 0 个会话」与「查询失败」；
     * 2. 先恢复运行中的后台会话镜像并加入 `activeSessionPaths()` 保护，避免 `MonitorHost` 重复开录或误回收孤儿文件；
     * 3. 随后解除后台盯开播并清空后台残留敏感 Cookie。
     */
    fun restoreFromDaemonOnStartup(): DaemonRestoreResult {
        val probe = DaemonRuntime.probeExistingDaemon()
        return when (probe) {
            DaemonProbeResult.NotRunning -> DaemonRestoreResult()
            is DaemonProbeResult.QueryFailed -> {
                AppLog.w(TAG, "探测已有轻后台会话失败（跳过孤儿文件恢复以免误删）：${probe.reason}")
                DaemonRestoreResult(restoredCount = 0, queryFailed = true)
            }
            is DaemonProbeResult.Attached -> {
                var restored = 0
                for (summary in probe.sessions) {
                    if (!summary.running) continue
                    val platform = summary.platform?.let(PlatformId::fromKey) ?: continue
                    val roomId = summary.roomId?.takeIf { it.isNotBlank() } ?: continue
                    val key = "${platform.key}:$roomId"
                    val dir = summary.sessionDir.takeIf { it.isNotBlank() }?.let(::File)
                    val recordingId = summary.sessionId.ifBlank { UUID.randomUUID().toString() }
                    val backend = DaemonRecordingBackend.forAttachedSession(probe.connection, summary)
                    val sessionObj = RecordingSession(
                        key = key,
                        platform = platform,
                        roomInput = roomId,
                        roomId = roomId,
                        streamerId = summary.streamerId,
                        displayName = summary.displayName ?: roomId,
                        automatic = summary.automatic,
                        phase = Phase.RECORDING,
                        sessionDir = dir,
                        title = summary.roomTitle,
                        anchorName = summary.anchorName,
                        qualityLabel = summary.qualityLabel,
                        startedAtMillis = summary.startedAtMillis,
                        recordingId = recordingId,
                        splitPending = summary.splitPending,
                    )
                    val job = synchronized(lock) {
                        if (jobs.containsKey(key)) return@synchronized null
                        recorders[key] = backend
                        segmentBindings[key] = ActiveSegmentBinding(summary.streamerId, SEGMENT_INHERIT)
                        _sessions.update { it.filterNot { s -> s.key == key } + sessionObj }
                        updateDetachableCountLocked()
                        scope.launch {
                            attachDaemonMirrorLoop(key, recordingId, backend, dir, RoomOverrides())
                        }.also { jobs[key] = it }
                    }
                    if (job != null) {
                        job.invokeOnCompletion {
                            val finishedDir = synchronized(lock) {
                                if (jobs[key] !== job) return@invokeOnCompletion
                                jobs.remove(key)
                                recorders.remove(key)
                                segmentBindings.remove(key)
                                updateDetachableCountLocked()
                                _sessions.update { it.filterNot { s -> s.recordingId == recordingId } }
                                if (backend.isDetached) null else dir
                            }
                            if (finishedDir != null && !shuttingDown) {
                                RecordingStorage.notifyChanged()
                            }
                        }
                        restored++
                    }
                }
                val disarmed = DaemonRuntime.disarmMonitor(probe.connection)
                if (!disarmed) {
                    AppLog.w(TAG, "重连轻后台成功，但解除后台盯开播/清理敏感 Cookie 未成功（稍后需留意后台状态）")
                } else if (restored > 0) {
                    AppLog.i(TAG, "已自动重新附着 $restored 路后台挂机录制会话，并解除后台盯开播与清理敏感 Cookie")
                } else {
                    AppLog.i(TAG, "已连接空闲轻后台，确认当前 0 路运行中会话，已解除后台盯开播与清理敏感 Cookie")
                }
                DaemonRestoreResult(restoredCount = restored, queryFailed = false, disarmedMonitor = disarmed)
            }
        }
    }

    fun countEligibleHeadlessMonitorRooms(streamers: List<Streamer>, monitoringEnabled: Boolean): Int {
        if (!monitoringEnabled) return 0
        if (recordingBackendModeProvider() == MonitorConfig.RECORDING_BACKEND_IN_PROCESS) return 0
        if (!DaemonRuntime.hasAvailableRuntime()) return 0
        return streamers.count { it.enabled && it.liveMode == com.liverec.desktop.data.LiveTriggerMode.FULL_RECORD }
    }

    /**
     * 托盘挂机退出前同步关注名单、分段/弹幕样式配置与必要平台 Cookie 给轻后台盯开播引擎。
     */
    fun handoffHeadlessMonitorIfEligible(streamers: List<Streamer>, config: MonitorConfig): Boolean {
        if (config.recordingBackendMode == MonitorConfig.RECORDING_BACKEND_IN_PROCESS) return false
        if (!config.monitoringEnabled) return false
        val eligible = streamers.filter { it.enabled && it.liveMode == com.liverec.desktop.data.LiveTriggerMode.FULL_RECORD }
        if (eligible.isEmpty()) return false
        val conn = DaemonRuntime.ensureStarted(
            recordingRoot = RecordingStorage.root(),
            ffmpegPath = ffmpegPathProvider(),
        ) ?: return false

        val platformsNeeded = eligible.mapTo(linkedSetOf()) { it.platform }
        val cookiesJson = org.json.JSONObject()
        for (p in platformsNeeded) {
            val c = com.liverec.desktop.data.Credentials.cookieFor(p)
            if (!c.isNullOrBlank()) cookiesJson.put(p.key, c)
        }
        val wireGlobalSeg = if (config.segmentMinutes == com.liverec.desktop.data.SEGMENT_NEVER || config.segmentMinutes <= 0) {
            0
        } else {
            config.segmentMinutes
        }
        val streamersArr = org.json.JSONArray()
        for (s in eligible) {
            val wireRoomSeg = when {
                s.segmentMinutes == SEGMENT_INHERIT -> -1
                s.segmentMinutes == com.liverec.desktop.data.SEGMENT_NEVER || s.segmentMinutes <= 0 -> 0
                else -> s.segmentMinutes
            }
            streamersArr.put(
                org.json.JSONObject()
                    .put("id", s.id)
                    .put("platform", s.platform.key)
                    .put("roomInput", s.roomInput)
                    .put("roomId", s.roomId)
                    .put("displayName", s.displayName)
                    .put("enabled", s.enabled)
                    .put("quality", s.quality)
                    .put("segmentMinutes", wireRoomSeg)
                    .put("recordDanmaku", s.recordDanmaku)
                    .put("recordDanmakuGift", s.recordDanmakuGift)
                    .put("recordDanmakuSuperChat", s.recordDanmakuSuperChat)
                    .put("autoRecord", s.autoRecord)
                    .put("liveMode", s.liveMode.id),
            )
        }
        val payload = org.json.JSONObject()
            .put("monitoringEnabled", true)
            .put("pollIntervalSeconds", config.pollIntervalSeconds)
            .put("maxConcurrentRecordings", config.maxConcurrentRecordings)
            .put("segmentMinutes", wireGlobalSeg)
            .put("recordDanmaku", config.recordDanmaku)
            .put("recordDanmakuGift", config.recordDanmakuGift)
            .put("minGiftPriceRmb", config.minGiftPriceRmb)
            .put("recordDanmakuSuperChat", config.recordDanmakuSuperChat)
            .put("filterDuplicateDanmaku", config.filterDuplicateDanmaku)
            .put("preventSleepWhileRecording", config.preventSleepWhileRecording)
            .put("recordingRootPath", RecordingStorage.root().absolutePath)
            .put("sessionDirNameTemplate", config.sessionDirNameTemplate)
            .put("ffmpegPath", ffmpegPathProvider())
            .put("danmakuStyle", DaemonRecordingBackend.encodeDanmakuStyle(config.danmakuStyle))
            .put("danmakuFilter", org.json.JSONObject().also { com.liverec.desktop.data.ConfigCodec.encodeDanmakuFilter(it, config.danmakuFilter) }.optJSONObject("danmakuFilter") ?: org.json.JSONObject())
            .put("cookies", cookiesJson)
            .put("streamers", streamersArr)
        val ok = DaemonRuntime.putMonitorConfig(conn, payload)
        if (ok) {
            AppLog.i(TAG, "已同步 ${eligible.size} 位关注主播至轻后台盯开播（退出界面后继续值守）")
        } else {
            AppLog.w(TAG, "同步关注名单至轻后台盯开播失败")
        }
        return ok
    }

    private fun updateDetachableCountLocked() {
        _detachableRecordingCount.value = recorders.values.count { it.supportsDetach }
    }

    internal fun resetShutdownForTest() {
        synchronized(lock) {
            shuttingDown = false
            detachShuttingDown = false
        }
    }

    internal fun setRecordingBackendModeProviderForTest(provider: () -> String) {
        recordingBackendModeProvider = provider
    }

    internal fun upsertSessionForTest(session: RecordingSession) {
        _sessions.update { current -> current.filterNot { it.key == session.key } + session }
    }

    /** 将全局与单主播最新分段时长实时推送到正在运行的录制会话。 */
    fun applySegmentConfigUpdate(
        globalSegmentMinutes: Int,
        perRoomSegmentMinutesByKey: Map<String, Int>,
        perRoomSegmentMinutesById: Map<String, Int> = emptyMap(),
    ) {
        val targets = synchronized(lock) {
            recorders.map { (key, recorder) -> Triple(key, recorder, segmentBindings[key]) }
        }
        for ((key, recorder, binding) in targets) {
            val perRoom = binding?.streamerId?.let { perRoomSegmentMinutesById[it] }
                ?: perRoomSegmentMinutesByKey[key]
                ?: binding?.initialPerRoomSegmentMinutes
                ?: SEGMENT_INHERIT
            val effectiveMin = effectiveSegmentMinutes(perRoom, globalSegmentMinutes)
            recorder.updateSegmentMillis(resolveSegmentMillis(effectiveMin))
        }
    }

    internal fun attachRecorderForTest(key: String, recorder: FlvRecorder) = synchronized(lock) {
        recorders[key] = InProcessRecordingBackend(recorder)
        segmentBindings[key] = ActiveSegmentBinding(streamerId = session(key)?.streamerId, initialPerRoomSegmentMinutes = SEGMENT_INHERIT)
        updateDetachableCountLocked()
    }

    internal fun attachRecorderForTest(
        key: String,
        recorder: FlvRecorder,
        streamerId: String?,
        initialPerRoomSegmentMinutes: Int,
    ) = synchronized(lock) {
        recorders[key] = InProcessRecordingBackend(recorder)
        segmentBindings[key] = ActiveSegmentBinding(streamerId, initialPerRoomSegmentMinutes)
        updateDetachableCountLocked()
    }

    internal fun attachBackendForTest(key: String, backend: RecordingBackend, job: Job? = null) = synchronized(lock) {
        recorders[key] = backend
        if (job != null) jobs[key] = job
        segmentBindings[key] = ActiveSegmentBinding(streamerId = session(key)?.streamerId, initialPerRoomSegmentMinutes = SEGMENT_INHERIT)
        updateDetachableCountLocked()
    }

    internal fun removeSessionForTest(key: String) {
        synchronized(lock) {
            recorders.remove(key)
            segmentBindings.remove(key)
            jobs.remove(key)
            updateDetachableCountLocked()
        }
        _sessions.update { current -> current.filterNot { it.key == key } }
    }

    suspend fun recordUntilDone(
        platform: PlatformId,
        roomInput: String,
        key: String,
        streamerId: String,
        displayName: String?,
        perRoomSegmentMinutes: Int,
        perRoomRecordDanmaku: Int,
        quality: Int = QUALITY_AUTO,
        overrides: RoomOverrides = RoomOverrides(),
    ) {
        if (!start(
                platform, roomInput, key, streamerId, displayName,
                automatic = true, quality = quality,
                perRoomSegmentMinutes = perRoomSegmentMinutes,
                perRoomRecordDanmaku = perRoomRecordDanmaku,
                overrides = overrides,
            )
        ) {
            return
        }
        synchronized(lock) { jobs[key] }?.join()
    }

    fun stop(key: String) {
        val (job, recorder) = synchronized(lock) {
            val currentJob = jobs[key] ?: return
            val backend = recorders[key]
            // 防误杀竞态：挂机退出阶段绝不允许 MonitorHost.shutdown() 给已移交后台的会话发 stop！
            if (detachShuttingDown && backend?.supportsDetach == true) {
                AppLog.i(TAG, "挂机退出阶段忽略对移交会话的停录请求：$key")
                return
            }
            session(key)?.let { sealLiveMarkers(it.key, it.recordingId) }
            currentJob to backend
        }
        AppLog.i(TAG, "收到停止请求：$key")
        if (recorder == null) {
            job.cancel()
        } else {
            // 先通知录制器优雅结束当前分段，超时再强制取消协程
            recorder.stop()
            scope.launch {
                kotlinx.coroutines.delay(STOP_FORCE_CANCEL_MILLIS)
                if (job.isActive) {
                    AppLog.w(TAG, "停止收尾超时，强制取消录制任务：$key")
                    job.cancel()
                }
            }
        }
    }

    fun stopAll() {
        val keys = synchronized(lock) { jobs.keys.toList() }
        keys.forEach(::stop)
    }

    /** 退出前调用：触发全部活跃录制停止并等待段尾与弹幕落盘。 */
    suspend fun stopAllAndJoin(timeoutMillis: Long = 5_000L) {
        val activeJobs = synchronized(lock) { jobs.values.toList() }
        if (activeJobs.isEmpty()) return
        stopAll()
        kotlinx.coroutines.withTimeoutOrNull(timeoutMillis) {
            activeJobs.forEach { it.join() }
        }
    }

    private suspend fun runSession(
        key: String,
        recordingId: String,
        platform: PlatformId,
        roomInput: String,
        streamerId: String?,
        displayName: String?,
        automatic: Boolean,
        quality: Int,
        perRoomSegmentMinutes: Int,
        perRoomRecordDanmaku: Int,
        overrides: RoomOverrides = RoomOverrides(),
    ) {
        var sessionDir: File? = null
        var cleanEnd = false
        var backendRef: RecordingBackend? = null
        var relayChannelRef: LiveFlvRelayHub.RelayChannel? = null
        var mirror: Job? = null
        var danmaku: Job? = null
        var daemonMode = false
        val lastInfo = AtomicReference<StreamInfo?>(null)
        var meta = SessionMeta(
            platform = platform,
            roomId = roomInput,
            startedAtMillis = System.currentTimeMillis(),
            displayName = displayName,
            automatic = automatic,
        )
        var persistKey: String? = null

        try {
            val live: LivePlatform = Platforms.get(platform)
            val roomId = live.normalizeRoomId(roomInput)
                ?: throw IllegalArgumentException("认不出这个房间号：$roomInput")
            meta = meta.copy(roomId = roomId)
            mutate(key, recordingId) { it.copy(roomId = roomId, message = "正在检查开播状态…") }

            val directoryKey = RoomDirectory.keyOf(platform, roomId)
            persistKey = directoryKey

            when (val status = live.checkLive(roomId)) {
                is LiveState.Living -> Unit
                LiveState.Offline -> {
                    AppLog.i(TAG, "房间 $roomId 开录前复查说未开播（${platform.displayName}），本场不录")
                    mutate(key, recordingId) { it.copy(phase = Phase.IDLE, message = "房间 $roomId 当前未开播") }
                    return
                }
                is LiveState.Unavailable -> throw IllegalStateException(status.reason)
                is LiveState.RateLimited -> throw IllegalStateException(
                    "被平台限流了，${status.retryAfterMillis / 60_000} 分钟后再试",
                )
                is LiveState.Failure -> throw IllegalStateException(status.reason, status.cause)
            }

            val anchorName = displayName?.takeIf { it.isNotBlank() && it != roomId && it != roomInput }
                ?: RoomDirectory.anchorOf(directoryKey)?.takeIf { it.isNotBlank() }
                ?: runCatching { live.roomInfo(roomId)?.anchorName }.getOrNull()?.takeIf { it.isNotBlank() }

            if (anchorName != null) {
                RoomDirectory.remember(directoryKey, RoomInfo(anchorName = anchorName))
                meta = meta.copy(
                    displayName = meta.displayName?.takeIf { it.isNotBlank() } ?: anchorName,
                    anchorName = meta.anchorName?.takeIf { it.isNotBlank() } ?: anchorName,
                )
            }

            val currentConfig = com.liverec.desktop.monitor.MonitorHost.currentConfigOrNull()
            val dirTemplate = currentConfig?.sessionDirNameTemplate
                ?: com.liverec.desktop.core.FileNamingTemplate.DEFAULT_SESSION_DIR_TEMPLATE
            var roomTitleForDir = meta.roomTitle?.takeIf { it.isNotBlank() }
            if (roomTitleForDir == null && com.liverec.desktop.core.FileNamingTemplate.usesTitleToken(dirTemplate)) {
                val fetchedInfo = try {
                    live.roomInfo(roomId)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (fetchedInfo != null) {
                    RoomDirectory.remember(directoryKey, fetchedInfo)
                }
                roomTitleForDir = fetchedInfo?.title?.takeIf { it.isNotBlank() }
                    ?: RoomDirectory.titleOf(directoryKey)?.takeIf { it.isNotBlank() }
                if (roomTitleForDir != null) {
                    meta = meta.copy(roomTitle = roomTitleForDir)
                }
            }
            val qualityLabelForDir = if (quality == QUALITY_AUTO) {
                "自动"
            } else {
                live.qualityOptions.firstOrNull { it.code == quality }?.label
            }

            mutate(key, recordingId) { it.copy(message = "正在取流…", anchorName = anchorName ?: it.anchorName) }
            val dir = RecordingStorage.newSessionDir(
                platform = platform,
                roomId = roomId,
                streamerName = anchorName,
                roomTitle = roomTitleForDir,
                qualityLabel = qualityLabelForDir,
                nameTemplate = dirTemplate,
            )
            sessionDir = dir
            AppLog.i(TAG, "会话目录 ${dir.absolutePath}")

            SessionMetaStore.write(dir, meta)

            val globalSegMin = segmentMinutesProvider()
            val effectiveSegMin = effectiveSegmentMinutes(perRoomSegmentMinutes, globalSegMin)
            AppLog.i(
                TAG,
                "分段策略：${formatSegmentMinutesLabel(effectiveSegMin)}" +
                    "（主播=${formatSegmentMinutesLabel(perRoomSegmentMinutes)}，全局=${formatSegmentMinutesLabel(globalSegMin)}）",
            )
            val backendMode = recordingBackendModeProvider()
            val daemonConn = if (backendMode == MonitorConfig.RECORDING_BACKEND_AUTO) {
                DaemonRuntime.ensureStarted(
                    recordingRoot = RecordingStorage.root(),
                    ffmpegPath = ffmpegPathProvider(),
                )
            } else {
                null
            }
            val backend: RecordingBackend = if (daemonConn != null) {
                daemonMode = true
                val resolvedInitial = runCatching {
                    live.resolveStream(roomId, quality.takeIf { it != QUALITY_AUTO })
                }.getOrNull()
                if (resolvedInitial != null) {
                    lastInfo.set(resolvedInitial)
                }
                val dmCfg = com.liverec.desktop.monitor.MonitorHost.currentConfigOrNull()
                DaemonRecordingBackend.forNewSession(
                    connection = daemonConn,
                    sessionId = recordingId,
                    relayKey = key,
                    platform = platform,
                    roomId = roomId,
                    streamerId = streamerId,
                    displayName = meta.displayName,
                    sessionDir = dir,
                    quality = quality,
                    qualityLabel = resolvedInitial?.qualityLabel ?: qualityLabelForDir,
                    roomTitle = resolvedInitial?.roomTitle ?: meta.roomTitle,
                    anchorName = resolvedInitial?.anchorName ?: meta.anchorName,
                    automatic = automatic,
                    segmentMinutes = effectiveSegMin,
                    recordDanmaku = effectiveRecordDanmaku(perRoomRecordDanmaku, recordDanmakuProvider()),
                    recordDanmakuGift = effectiveSwitch(overrides.recordDanmakuGift, recordDanmakuGiftProvider()),
                    minGiftPriceRmb = minGiftPriceRmbProvider(),
                    recordDanmakuSuperChat = effectiveSwitch(overrides.recordDanmakuSuperChat, recordDanmakuSuperChatProvider()),
                    filterDuplicateDanmaku = filterDuplicateDanmakuProvider(),
                    danmakuStyle = dmCfg?.danmakuStyle ?: com.liverec.desktop.data.DanmakuStyleConfig(),
                    danmakuFilter = dmCfg?.danmakuFilter ?: com.liverec.desktop.data.DanmakuFilterConfig(),
                    ffmpegPath = ffmpegPathProvider(),
                    recordingRoot = RecordingStorage.root(),
                    initialStream = resolvedInitial,
                )
            } else {
                val relayChannel = LiveFlvRelayHub.openChannel(key, qualityLabelForDir)
                relayChannelRef = relayChannel
                val inProc = FlvRecorder(
                    sessionDir = dir,
                    resolve = {
                        live.resolveStream(roomId, quality.takeIf { it != QUALITY_AUTO })
                            .also { info ->
                                lastInfo.set(info)
                                relayChannel.updateQualityLabel(info.qualityLabel)
                            }
                    },
                    segmentMillis = resolveSegmentMillis(effectiveSegMin),
                    maxSegmentBytes = resolveMaxSegmentBytes(effectiveSegMin),
                    ffmpegBinProvider = ffmpegPathProvider,
                    onStreamFailure = { failed, reason ->
                        live.reportStreamFailure(roomId, failed.url, reason)
                    },
                    onStreamSuccess = { healthy ->
                        live.reportStreamSuccess(roomId, healthy.url)
                    },
                )
                inProc.onRelayTag = relayChannel::onTag
                inProc.onRelayReset = relayChannel::onStreamReset
                InProcessRecordingBackend(inProc)
            }

            val subtitleConfig = runCatching { com.liverec.desktop.monitor.MonitorHost.store.config.value }.getOrNull()
            val subtitleOptions = if (subtitleConfig?.subtitleModuleEnabled == true && subtitleConfig.autoSubtitle) {
                com.liverec.desktop.translate.SubtitleService.prepareSession(subtitleConfig)
            } else {
                null
            }
            // 无条件挂载：无论是否启用自动字幕，分段落地即通知媒体库与剪辑器静默刷新
            backend.onSegmentClosed = { file, offset ->
                RecordingStorage.notifyChanged()
                if (subtitleOptions != null) {
                    val liveConfig = com.liverec.desktop.monitor.MonitorHost.currentConfigOrNull()
                    if (liveConfig == null || (liveConfig.subtitleModuleEnabled && liveConfig.autoSubtitle)) {
                        com.liverec.desktop.translate.SubtitleService.onSegmentClosed(dir, file, offset, subtitleOptions)
                    }
                }
            }
            backend.onFinishing = { sealLiveMarkers(key, recordingId) }
            backendRef = backend
            val initialSegMillis: Long
            synchronized(lock) {
                if (shuttingDown) {
                    AppLog.i(TAG, "退出阶段跳过 PREPARING → RECORDING 切换：$key")
                    return
                }
                val current = session(key) ?: return
                if (current.recordingId != recordingId || current.phase != Phase.PREPARING) return
                recorders[key] = backend
                segmentBindings[key] = ActiveSegmentBinding(streamerId, perRoomSegmentMinutes)
                updateDetachableCountLocked()
                // 补齐 PREPARING → RECORDING 窗口内发生的全局或单主播分段时长变更，防止 distinctUntilChanged 漏推送
                val latestPerRoom = latestPerRoomSegmentMinutesProvider?.invoke(streamerId, key) ?: perRoomSegmentMinutes
                val latestGlobal = segmentMinutesProvider()
                initialSegMillis = resolveSegmentMillis(effectiveSegmentMinutes(latestPerRoom, latestGlobal))
                mutate(key, recordingId) { it.copy(phase = Phase.RECORDING, sessionDir = dir, message = null) }
            }
            // 在锁外执行可能涉及 HTTP 的分段时长热更新
            backend.updateSegmentMillis(initialSegMillis)

            mirror = scope.launch {
                val mirrorLock = Any()
                var lastPublishedStats: RecorderStats? = null
                var lastPublishedTitle: String? = null
                var lastPublishedAnchor: String? = null
                var lastPublishedQuality: String? = null
                var lastPublishNanos = 0L
                var pendingStats: RecorderStats? = null
                var pendingInfo: StreamInfo? = null
                var trailingJob: Job? = null
                var publishSeq = 0L
                var appliedSeq = 0L

                fun applyMirror(stats: RecorderStats, info: StreamInfo?, seq: Long) {
                    if (info != null) {
                        val title = info.roomTitle?.takeIf { it.isNotBlank() }
                        val anchor = info.anchorName?.takeIf { it.isNotBlank() }
                        if (title != null && RoomDirectory.titleOf(directoryKey) != title ||
                            anchor != null && RoomDirectory.anchorOf(directoryKey) != anchor
                        ) {
                            RoomDirectory.remember(
                                directoryKey,
                                RoomInfo(title = info.roomTitle, anchorName = info.anchorName),
                            )
                        }
                    }
                    synchronized(mirrorLock) {
                        if (seq < appliedSeq) return
                        appliedSeq = seq
                        mutate(key, recordingId) {
                            it.copy(
                                stats = stats,
                                splitPending = backend.isSplitPending(),
                                title = info?.roomTitle ?: it.title,
                                anchorName = info?.anchorName ?: it.anchorName,
                                qualityLabel = info?.qualityLabel ?: it.qualityLabel,
                            )
                        }
                    }
                }

                backend.stats.collect { stats ->
                    val info = lastInfo.get()
                    val nowNanos = System.nanoTime()
                    var immediateSeq = 0L
                    synchronized(mirrorLock) {
                        val prev = lastPublishedStats
                        val structuralChange = prev == null ||
                            prev.running != stats.running ||
                            prev.startedAtMillis != stats.startedAtMillis ||
                            prev.firstTagAtMillis != stats.firstTagAtMillis ||
                            prev.segmentsOpened != stats.segmentsOpened ||
                            prev.segmentsFinished != stats.segmentsFinished ||
                            prev.splitPending != stats.splitPending ||
                            prev.reconnects != stats.reconnects ||
                            prev.reconnecting != stats.reconnecting ||
                            prev.reconnectAttempt != stats.reconnectAttempt ||
                            prev.lastError != stats.lastError ||
                            (info?.roomTitle != null && info.roomTitle != lastPublishedTitle) ||
                            (info?.anchorName != null && info.anchorName != lastPublishedAnchor) ||
                            (info?.qualityLabel != null && info.qualityLabel != lastPublishedQuality)

                        val elapsedNanos = nowNanos - lastPublishNanos
                        if (structuralChange || elapsedNanos >= STATS_MIRROR_INTERVAL_NANOS) {
                            trailingJob?.cancel()
                            trailingJob = null
                            pendingStats = null
                            pendingInfo = null
                            lastPublishedStats = stats
                            lastPublishedTitle = info?.roomTitle ?: lastPublishedTitle
                            lastPublishedAnchor = info?.anchorName ?: lastPublishedAnchor
                            lastPublishedQuality = info?.qualityLabel ?: lastPublishedQuality
                            lastPublishNanos = nowNanos
                            immediateSeq = ++publishSeq
                        } else {
                            pendingStats = stats
                            pendingInfo = info
                            if (trailingJob == null) {
                                val waitMillis = ((STATS_MIRROR_INTERVAL_NANOS - elapsedNanos) / 1_000_000L)
                                    .coerceAtLeast(1L)
                                trailingJob = launch {
                                    val selfJob = kotlinx.coroutines.currentCoroutineContext()[Job]
                                    kotlinx.coroutines.delay(waitMillis)
                                    val snapshot = synchronized(mirrorLock) {
                                        if (trailingJob !== selfJob) return@synchronized null
                                        trailingJob = null
                                        val s = pendingStats ?: return@synchronized null
                                        val i = pendingInfo
                                        pendingStats = null
                                        pendingInfo = null
                                        lastPublishedStats = s
                                        lastPublishedTitle = i?.roomTitle ?: lastPublishedTitle
                                        lastPublishedAnchor = i?.anchorName ?: lastPublishedAnchor
                                        lastPublishedQuality = i?.qualityLabel ?: lastPublishedQuality
                                        lastPublishNanos = System.nanoTime()
                                        Triple(s, i, ++publishSeq)
                                    }
                                    if (snapshot != null) {
                                        applyMirror(snapshot.first, snapshot.second, snapshot.third)
                                    }
                                }
                            }
                        }
                    }
                    if (immediateSeq > 0L) {
                        applyMirror(stats, info, immediateSeq)
                    }
                }
            }

            if (!daemonMode) {
                val recordDanmaku = effectiveRecordDanmaku(perRoomRecordDanmaku, recordDanmakuProvider())
                if (recordDanmaku && backend is InProcessRecordingBackend) {
                    danmaku = scope.launch { collectDanmaku(backend.recorder, dir, platform, roomId, overrides) }
                } else if (!recordDanmaku) {
                    AppLog.i(TAG, "房间 $roomId 关闭了弹幕采集，本场只录视频")
                }
            }

            backend.run()
            cleanEnd = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.e(TAG, "录制失败：${e.message}", e)
            mutate(key, recordingId) { it.copy(message = e.message ?: e.javaClass.simpleName) }
        } finally {
            val detached = (backendRef as? DaemonRecordingBackend)?.isDetached == true
            if (backendRef is InProcessRecordingBackend) {
                runCatching { (backendRef as InProcessRecordingBackend).recorder.onRelayTag = null }
                runCatching { (backendRef as InProcessRecordingBackend).recorder.onRelayReset = null }
            }
            runCatching { relayChannelRef?.close() }
            if (!detached) {
                sealLiveMarkers(key, recordingId)
            }
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                try {
                    mirror?.cancel()
                    danmaku?.cancel()
                    if (danmaku != null) {
                        // 等弹幕采集器 flush 并关闭 `danmaku.jsonl` 后再读出生成 ASS/XML
                        kotlinx.coroutines.withTimeoutOrNull(3_000L) { danmaku.join() }
                    }
                    synchronized(lock) {
                        if (recorders[key] === backendRef) {
                            recorders.remove(key)
                            segmentBindings.remove(key)
                            updateDetachableCountLocked()
                        }
                    }
                    if (!detached) {
                        sessionDir?.let { dir ->
                            if (!daemonMode) {
                                val segments = RecordingStorage.segments(dir)
                                val finalMeta = meta.copy(
                                    endedAtMillis = System.currentTimeMillis(),
                                    segmentCount = segments.size,
                                    totalBytes = segments.sumOf { it.length() },
                                    firstTagAtMillis = backendRef?.stats?.value?.firstTagAtMillis ?: 0L,
                                    videoDurationMillis = backendRef?.stats?.value?.outputDurationMillis ?: 0L,
                                    roomTitle = RoomDirectory.titleToPersist(
                                        sessionKey = persistKey.orEmpty(),
                                        fromStream = lastInfo.get()?.roomTitle,
                                        previous = meta.roomTitle,
                                    ),
                                    anchorName = RoomDirectory.anchorToPersist(
                                        sessionKey = persistKey.orEmpty(),
                                        fromStream = lastInfo.get()?.anchorName,
                                        previous = meta.anchorName,
                                    ),
                                    qualityLabel = lastInfo.get()?.qualityLabel ?: meta.qualityLabel,
                                    cleanEnd = cleanEnd,
                                    segments = buildSegmentSpans(backendRef?.segmentDurations().orEmpty()),
                                )
                                SessionMetaStore.write(dir, finalMeta)
                                exportLocalDanmakuArtifacts(dir, finalMeta)
                                val lost = finalMeta.lostMillis
                                if (lost > HEAVY_LOSS_MILLIS) {
                                    AppLog.w(
                                        TAG,
                                        "本场少录 ${lost / 1000}s：墙钟走了 " +
                                            "${(finalMeta.endedAtMillis - finalMeta.firstTagAtMillis) / 1000}s，" +
                                            "文件里只有 ${finalMeta.videoDurationMillis / 1000}s",
                                    )
                                    runCatching { onLostContent(lost) }
                                }
                            }
                            RecordingStorage.notifyChanged()
                            com.liverec.desktop.translate.SubtitleService.finishSession(dir)
                        }
                    }
                } finally {
                    if (!detached) {
                        sessionDir?.let { SessionMarkerStore.flush(it) }
                    }
                }
            }
        }
    }

    private suspend fun attachDaemonMirrorLoop(
        key: String,
        recordingId: String,
        backend: DaemonRecordingBackend,
        sessionDir: File?,
        @Suppress("UNUSED_PARAMETER") overrides: RoomOverrides,
    ) {
        val mirror = scope.launch {
            backend.stats.collect { stats ->
                mutate(key, recordingId) {
                    it.copy(
                        stats = stats,
                        splitPending = backend.isSplitPending(),
                        title = backend.lastRoomTitle ?: it.title,
                        anchorName = backend.lastAnchorName ?: it.anchorName,
                        qualityLabel = backend.lastQualityLabel ?: it.qualityLabel,
                    )
                }
            }
        }
        backend.onSegmentClosed = { _, _ -> RecordingStorage.notifyChanged() }
        backend.onFinishing = { sealLiveMarkers(key, recordingId) }
        try {
            backend.run()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "附着轻后台会话异常结束：$key | ${e.message}")
        } finally {
            mirror.cancel()
            if (!backend.isDetached) {
                sessionDir?.let { dir ->
                    RecordingStorage.notifyChanged()
                    SessionMarkerStore.flush(dir)
                }
            }
        }
    }

    private suspend fun exportLocalDanmakuArtifacts(dir: File, finalMeta: SessionMeta) {
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching {
                if (DanmakuStore.hasDanmaku(dir)) {
                    val rawItems = DanmakuStore.read(dir)
                    if (rawItems.isNotEmpty()) {
                        val items = if (filterDuplicateDanmakuProvider()) {
                            com.liverec.desktop.danmaku.collapseDuplicateDanmaku(rawItems)
                        } else {
                            rawItems
                        }
                        val assStyle = com.liverec.desktop.monitor.MonitorHost.currentConfigOrNull()?.danmakuStyle
                            ?: com.liverec.desktop.data.DanmakuStyleConfig()
                        val assText = DanmakuExport.toCombinedAss(
                            items = items,
                            width = 1920,
                            height = 1080,
                            title = finalMeta.roomTitle ?: finalMeta.label,
                            style = assStyle,
                            includeNormal = true,
                            includeSuperChat = true,
                            includeGiftBanners = true,
                            sessionPlatform = finalMeta.platform,
                        )
                        AtomicFiles.writeTextAtomic(File(dir, "danmaku.ass"), assText, Charsets.UTF_8)

                        val xmlText = DanmakuExport.toXml(
                            items = items,
                            startedAtMillis = finalMeta.firstTagAtMillis,
                        )
                        AtomicFiles.writeTextAtomic(File(dir, "danmaku.xml"), xmlText, Charsets.UTF_8)
                        AppLog.i(TAG, "已自动输出 ASS 弹幕字幕与 XML 文件")
                    }
                }
            }.onFailure { e ->
                AppLog.w(TAG, "输出弹幕字幕失败：${e.message}", e)
            }
        }
    }

    private suspend fun collectDanmaku(
        recorder: FlvRecorder,
        sessionDir: File,
        platform: PlatformId,
        roomId: String,
        overrides: RoomOverrides = RoomOverrides(),
    ) {
        recorder.stats.first { it.firstTagAtMillis > 0L }

        val position: () -> Long = { recorder.currentOutputDurationMillis() }
        val client = DanmakuClients.create(platform, position) ?: run {
            AppLog.i(TAG, "${platform.displayName} 的弹幕还没实现，本场只录视频")
            return
        }

        collectRecordedDanmaku(
            client, roomId, sessionDir, overrides,
            recordDanmakuGiftProvider(), recordDanmakuSuperChatProvider(), minGiftPriceRmbProvider(),
        )
    }

    internal fun sealLiveMarkers(key: String, recordingId: String) = synchronized(lock) {
        mutate(key, recordingId) {
            if (it.phase == Phase.IDLE || it.phase == Phase.STOPPING) it
            else it.copy(phase = Phase.STOPPING, message = it.message ?: "正在收尾…")
        }
    }

    private fun mutate(session: RecordingSession, transform: (RecordingSession) -> RecordingSession) =
        mutate(session.key, session.recordingId, transform)

    private fun mutate(key: String, recordingId: String, transform: (RecordingSession) -> RecordingSession) {
        _sessions.update { current ->
            val index = current.indexOfFirst { it.key == key && it.recordingId == recordingId }
            if (index < 0) current
            else current.toMutableList().apply { this[index] = transform(this[index]) }
        }
    }
}

/** 实际采集、过滤与收尾入口；传入协议客户端便于离线回放验证。 */
internal suspend fun collectRecordedDanmaku(
    client: DanmakuClient,
    roomId: String,
    sessionDir: File,
    overrides: RoomOverrides,
    globalGift: Boolean,
    globalSc: Boolean,
    minGiftPriceRmb: Int,
) {
    val allowGift = effectiveSwitch(overrides.recordDanmakuGift, globalGift)
    val allowSc = effectiveSwitch(overrides.recordDanmakuSuperChat, globalSc)
    val minPrice = minGiftPriceRmb

    val store = DanmakuStore.open(sessionDir)
    try {
        client.run(roomId) { item ->
            if (item.kind == DanmakuKind.GIFT) {
                if (!allowGift) return@run
                // 零门槛包含免费银瓜子；其他平台未知价保留，已知价按金瓜子精度比较。
                if (minPrice > 0 && item.price != DanmakuItem.PRICE_UNKNOWN &&
                    item.effectivePriceCoin() < minPrice.toLong() * 1000L
                ) return@run
            }
            if (item.kind == DanmakuKind.SUPER_CHAT && !allowSc) return@run
            store.append(item)
            store.syncIfDue()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.w("RecordingController", "弹幕采集结束：${e.message}", e)
    } finally {
        val file = store.finish()
        if (file != null) {
            AppLog.i("RecordingController", "弹幕已保存：${store.count} 条（含表情 ${store.emoteCount} 条、礼物/大航海 ${store.giftCount} 条）")
        }
    }
}
