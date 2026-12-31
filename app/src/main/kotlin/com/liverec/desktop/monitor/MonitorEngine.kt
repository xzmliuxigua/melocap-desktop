package com.liverec.desktop.monitor

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.LiveTriggerMode
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.MonitorStore
import com.liverec.desktop.data.SkippedLiveSession
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.platform.LivePlatform
import com.liverec.desktop.platform.LiveState
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

/** 一个房间在监控里的运行时状态。纯内存，不落盘。 */
data class RoomStatus(
    val streamerId: String,
    val phase: MonitorPhase = MonitorPhase.WAITING,
    val lastCheckAtMillis: Long = 0L,
    val nextCheckAtMillis: Long = 0L,
    val consecutiveFailures: Int = 0,
    val lastError: String? = null,
    val note: String? = null,
    val rateLimited: Boolean = false,
    val liveSessionId: String? = null,
    val liveStartAtMillis: Long = 0L,
)

enum class MonitorPhase {
    WAITING,
    CHECKING,
    RECORDING,
    REPLAY_BUFFERING,
    QUEUED,
    WATCH_ONLY,
    SKIPPED,
    BACKOFF,
    DEAD,
}

/**
 * 执行录制的那一方。抽成接口是为了让调度逻辑独立于具体的底层录制实现。
 */
interface RecordingDriver {
    val activeCount: Int
    fun isRecording(sessionKey: String): Boolean
    val canRecord: Boolean
    suspend fun record(streamer: Streamer)
    fun stop(sessionKey: String)

    val activeReplayCount: Int get() = 0
    fun isBuffering(sessionKey: String): Boolean = false
    suspend fun bufferReplay(streamer: Streamer) {}
    fun stopReplay(sessionKey: String) {}
}

/**
 * 自动监控调度器。
 */
class MonitorEngine(
    private val store: MonitorStore,
    private val driver: RecordingDriver,
    private val platformOf: (PlatformId) -> LivePlatform? = Platforms::get,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onDirectoryUpdated: (() -> Unit)? = null,
) {

    private val _statuses = MutableStateFlow<Map<String, RoomStatus>>(emptyMap())
    val statuses: StateFlow<Map<String, RoomStatus>> = _statuses.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private data class DispatchedSession(
        val sessionKey: String,
        val mode: LiveTriggerMode,
        @Volatile var stoppedBySkip: Boolean = false,
    ) {
        fun matches(streamer: Streamer?): Boolean =
            streamer != null && streamer.enabled && streamer.sessionKey == sessionKey && streamer.liveMode == mode
    }

    // 按主播 id 登记派发，在驱动公布会话之前也要占用一个并发额度。
    private val dispatchedKeys = ConcurrentHashMap<String, DispatchedSession>()
    private var knownModes: Map<String, LiveTriggerMode> = emptyMap()
    private val directoryFetchActive = java.util.concurrent.atomic.AtomicBoolean(false)

    private var recordScope: CoroutineScope? = null

    fun status(streamerId: String): RoomStatus =
        _statuses.value[streamerId] ?: RoomStatus(streamerId)

    /** 立即触发一次对该主播的开播检测，不等下一轮轮询等待 */
    fun checkNow(streamerId: String) {
        update(streamerId) { it.copy(nextCheckAtMillis = 0L) }
    }

    /** 将房间标记为「已跳过本场」，不更改主播持久化模式，并按正常轮询间隔继续监测下播或新场次。 */
    fun markSkipped(streamerId: String) {
        dispatchedKeys[streamerId]?.stoppedBySkip = true
        update(streamerId) {
            it.copy(
                phase = MonitorPhase.SKIPPED,
                note = NOTE_SKIPPED,
                consecutiveFailures = 0,
                lastError = null,
                nextCheckAtMillis = clock() + jittered(streamerId, store.config.value.pollIntervalSeconds * 1000L),
            )
        }
    }

    /** 取消跳过后立即复查，当前仍在播则立刻恢复录制/回放。 */
    fun clearSkippedAndCheckNow(streamerId: String) {
        update(streamerId) { status ->
            if (status.phase == MonitorPhase.SKIPPED) {
                status.copy(
                    phase = MonitorPhase.WAITING,
                    note = null,
                    nextCheckAtMillis = 0L,
                )
            } else {
                status.copy(nextCheckAtMillis = 0L)
            }
        }
    }

    // ------------------------------------------------------------------ 主循环

    suspend fun run() {
        AppLog.i(TAG, "自动监控启动，共 ${store.streamers.value.size} 个房间")
        val recordings = CoroutineScope(SupervisorJob() + currentCoroutineContext().minusKey(Job))
        recordScope = recordings
        _running.value = true
        try {
            while (currentCoroutineContext().isActive) {
                syncStatuses()
                stopRecordingsForInactiveStreamers()

                val due = pickNextDue()
                if (due == null) {
                    delay(TICK_MILLIS)
                    continue
                }
                checkOne(due)

                if (directoryFetchActive.compareAndSet(false, true)) {
                    recordings.launch {
                        try {
                            val fetched = RoomDirectory.fetchMissing(store.streamers.value, platformOf = platformOf)
                            if (fetched > 0) onDirectoryUpdated?.invoke()
                        } finally {
                            directoryFetchActive.set(false)
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.e(TAG, "监控循环异常退出：${e.message}", e)
        } finally {
            val sessions = ArrayList(dispatchedKeys.values)
            sessions.forEach { (key, mode) -> stopSession(key, mode, key) }
            recordings.cancel()
            recordScope = null
            dispatchedKeys.clear()
            knownModes = emptyMap()
            _running.value = false
            AppLog.i(TAG, "自动监控停止")
        }
    }

    private fun pickNextDue(): Streamer? {
        val now = clock()
        val reservedKeys = dispatchedKeys.values.mapTo(mutableSetOf()) { it.sessionKey }
        return store.streamers.value
            .asSequence()
            .filter { it.enabled }
            .filterNot { dispatchedKeys.containsKey(it.id) || it.sessionKey in reservedKeys }
            .filterNot { driver.isRecording(it.sessionKey) || driver.isBuffering(it.sessionKey) }
            .filter { status(it.id).nextCheckAtMillis <= now }
            .minByOrNull { status(it.id).nextCheckAtMillis }
    }

    private suspend fun checkOne(streamer: Streamer) {
        val platform = platformOf(streamer.platform)
        if (platform == null) {
            update(streamer.id) {
                it.copy(phase = MonitorPhase.DEAD, lastError = "${streamer.platform.displayName} 还没实现")
            }
            schedule(streamer.id, UNAVAILABLE_BACKOFF_MILLIS)
            return
        }

        // 检测中不把已跳过徽标闪烁回「检测中」
        val currentlySkipped = store.isSkippedLive(streamer.id)
        update(streamer.id) {
            it.copy(
                phase = if (currentlySkipped) MonitorPhase.SKIPPED else MonitorPhase.CHECKING,
                lastCheckAtMillis = clock(),
            )
        }
        val state = try {
            platform.checkLive(streamer.roomId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LiveState.Failure(e.message ?: e.javaClass.simpleName, e)
        }

        if (state !is LiveState.RateLimited) {
            update(streamer.id) { it.copy(rateLimited = false) }
        }

        when (state) {
            is LiveState.Living -> {
                val latest = store.find(streamer.id)
                if (latest == null || !latest.enabled) {
                    update(streamer.id) {
                        it.copy(phase = MonitorPhase.WAITING, note = null, consecutiveFailures = 0, lastError = null)
                    }
                    return
                }
                val now = clock()
                val skipped = store.skippedSession(latest.id)
                if (skipped != null) {
                    when {
                        latest.liveMode == LiveTriggerMode.WATCH_ONLY -> {
                            store.clearSkippedLive(latest.id)
                        }
                        isNewLiveSession(skipped, state.liveStartAtMillis, state.liveSessionId, now) -> {
                            store.clearSkippedLive(latest.id)
                            AppLog.i(TAG, "${latest.label} 检测到新场次开播，自动解除「跳过本场」")
                        }
                        else -> {
                            val nextSkippedAt = if (now < skipped.skippedAtMillis) now else skipped.skippedAtMillis
                            val nextStart = if (skipped.liveStartAtMillis <= 0L && state.liveStartAtMillis > 0L) {
                                state.liveStartAtMillis
                            } else {
                                skipped.liveStartAtMillis
                            }
                            val nextSessionId = if (skipped.liveSessionId.isNullOrBlank() && !state.liveSessionId.isNullOrBlank()) {
                                state.liveSessionId
                            } else {
                                skipped.liveSessionId
                            }
                            if (nextSkippedAt != skipped.skippedAtMillis ||
                                nextStart != skipped.liveStartAtMillis ||
                                nextSessionId != skipped.liveSessionId ||
                                skipped.offlineSinceMillis > 0L
                            ) {
                                store.updateSkippedLive(latest.id) {
                                    it.copy(
                                        skippedAtMillis = nextSkippedAt,
                                        liveStartAtMillis = nextStart,
                                        liveSessionId = nextSessionId,
                                        offlineSinceMillis = 0L,
                                    )
                                }
                            }
                            store.markLive(latest.id, now, state.liveStartAtMillis)
                            update(latest.id) {
                                it.copy(
                                    phase = MonitorPhase.SKIPPED,
                                    note = NOTE_SKIPPED,
                                    consecutiveFailures = 0,
                                    lastError = null,
                                    liveSessionId = state.liveSessionId ?: it.liveSessionId,
                                    liveStartAtMillis = if (state.liveStartAtMillis > 0L) state.liveStartAtMillis else it.liveStartAtMillis,
                                )
                            }
                            scheduleInterval(latest.id)
                            return
                        }
                    }
                }
                onLive(latest, state.liveStartAtMillis, state.liveSessionId)
            }
            LiveState.Offline -> {
                val skipped = store.skippedSession(streamer.id)
                if (skipped != null) {
                    val now = clock()
                    val pollMillis = jittered(streamer.id, store.config.value.pollIntervalSeconds * 1000L)
                    if (skipped.offlineSinceMillis <= 0L || now < skipped.offlineSinceMillis) {
                        store.updateSkippedLive(streamer.id) { it.copy(offlineSinceMillis = now) }
                        update(streamer.id) {
                            it.copy(
                                phase = MonitorPhase.SKIPPED,
                                note = NOTE_SKIPPED,
                                consecutiveFailures = 0,
                                lastError = null,
                            )
                        }
                        schedule(streamer.id, minOf(pollMillis, OFFLINE_CONFIRM_CHECK_MILLIS))
                        return
                    } else if (now - skipped.offlineSinceMillis < OFFLINE_CONFIRM_MILLIS) {
                        val remaining = (OFFLINE_CONFIRM_MILLIS - (now - skipped.offlineSinceMillis)).coerceAtLeast(1_000L)
                        val recheckDelay = minOf(pollMillis, maxOf(remaining, minOf(pollMillis, 30_000L)))
                        update(streamer.id) {
                            it.copy(
                                phase = MonitorPhase.SKIPPED,
                                note = NOTE_SKIPPED,
                                consecutiveFailures = 0,
                                lastError = null,
                            )
                        }
                        schedule(streamer.id, recheckDelay)
                        return
                    } else {
                        store.clearSkippedLive(streamer.id)
                        AppLog.i(TAG, "${streamer.label} 已确认下播，自动解除「跳过本场」，下次开播恢复自动处理")
                    }
                }
                onOffline(streamer)
            }
            is LiveState.Unavailable -> onUnavailable(streamer, state.reason)
            is LiveState.RateLimited -> onRateLimited(streamer, state.retryAfterMillis)
            is LiveState.Failure -> onFailure(streamer, state.reason)
        }
    }

    // ------------------------------------------------------------------ 各分支

    private fun onLive(streamer: Streamer, liveStartAtMillis: Long, liveSessionId: String? = null) {
        store.markLive(streamer.id, clock(), liveStartAtMillis)
        update(streamer.id) {
            it.copy(
                liveSessionId = liveSessionId ?: it.liveSessionId,
                liveStartAtMillis = if (liveStartAtMillis > 0L) liveStartAtMillis else it.liveStartAtMillis,
            )
        }

        if (streamer.liveMode == LiveTriggerMode.WATCH_ONLY) {
            update(streamer.id) {
                it.copy(
                    phase = MonitorPhase.WATCH_ONLY,
                    note = "已开播（设了只监控，不会自动录）",
                    consecutiveFailures = 0,
                    lastError = null,
                )
            }
            scheduleInterval(streamer.id)
            return
        }

        val max = store.config.value.maxConcurrentRecordings
        val used = if (max == MonitorConfig.UNLIMITED_CONCURRENCY) 0 else inFlight()
        val queueNote = when {
            max != MonitorConfig.UNLIMITED_CONCURRENCY && used >= max -> "已开播，但并发额度已满（$used/$max）"
            !driver.canRecord -> "已开播，但当前条件不允许录制"
            else -> null
        }
        if (queueNote != null) {
            update(streamer.id) {
                it.copy(
                    phase = MonitorPhase.QUEUED,
                    note = queueNote,
                    consecutiveFailures = 0,
                    lastError = null,
                )
            }
            scheduleInterval(streamer.id)
            return
        }

        when (streamer.liveMode) {
            LiveTriggerMode.FULL_RECORD -> dispatchRecording(streamer)
            LiveTriggerMode.INSTANT_REPLAY -> dispatchReplay(streamer)
            LiveTriggerMode.WATCH_ONLY -> Unit // 已在上面处理
        }
    }

    private fun dispatchRecording(streamer: Streamer) =
        dispatchSession(streamer, MonitorPhase.RECORDING, "录制", driver::record)

    private fun dispatchReplay(streamer: Streamer) =
        dispatchSession(streamer, MonitorPhase.REPLAY_BUFFERING, "回放缓冲", driver::bufferReplay)

    private fun dispatchSession(
        streamer: Streamer,
        phase: MonitorPhase,
        action: String,
        runSession: suspend (Streamer) -> Unit,
    ) {
        val scope = recordScope ?: return
        val session = DispatchedSession(streamer.sessionKey, streamer.liveMode)
        dispatchedKeys[streamer.id] = session
        update(streamer.id) { it.copy(phase = phase, note = null, lastError = null) }
        AppLog.i(TAG, "${streamer.label} 开播，开始$action")

        scope.launch {
            try {
                // 派发后协程可能尚未执行，先确认房间仍需要这一类会话。
                if (store.isSkippedLive(streamer.id)) {
                    markSkipped(streamer.id)
                    return@launch
                }
                if (!session.matches(store.find(streamer.id))) {
                    resetAfterConfigChange(streamer.id)
                    return@launch
                }
                val startedAt = clock()
                try {
                    runSession(streamer)
                } catch (e: CancellationException) {
                    if (!scope.isActive) {
                        // 停止请求可能早于驱动登记：取消时补停仍由驱动持有的同类会话。
                        val stillActive = when (session.mode) {
                            LiveTriggerMode.FULL_RECORD -> driver.isRecording(session.sessionKey)
                            LiveTriggerMode.INSTANT_REPLAY -> driver.isBuffering(session.sessionKey)
                            LiveTriggerMode.WATCH_ONLY -> false
                        }
                        if (stillActive) stopSession(session.sessionKey, session.mode, streamer.label)
                    }
                    throw e
                } catch (e: Exception) {
                    AppLog.w(TAG, "${streamer.label} ${action}异常：${e.message}", e)
                }

                val lasted = clock() - startedAt
                val latest = store.find(streamer.id)
                if (session.mode == LiveTriggerMode.FULL_RECORD && latest?.sessionKey == session.sessionKey) {
                    store.markRecorded(streamer.id, startedAt)
                }
                AppLog.i(TAG, "${streamer.label} ${action}结束，持续 ${lasted / 1000} 秒")

                if (store.isSkippedLive(streamer.id)) {
                    resetFailures(streamer.id)
                    markSkipped(streamer.id)
                } else if (session.stoppedBySkip) {
                    // 用户在收尾完成前点「恢复本场」时，旧会话是被跳过中断的，绝不能计为失败退避
                    resetFailures(streamer.id)
                    resetAfterConfigChange(streamer.id)
                } else if (!session.matches(latest)) {
                    resetAfterConfigChange(streamer.id)
                } else if (lasted < MIN_SESSION_MILLIS) {
                    val failures = bumpFailure(streamer.id, "${action}只持续了 ${lasted / 1000} 秒就结束")
                    schedule(streamer.id, backoffMillis(store.config.value.pollIntervalSeconds * 1000L, failures))
                } else {
                    resetFailures(streamer.id)
                    update(streamer.id) { it.copy(phase = MonitorPhase.WAITING, note = "确认是否已下播…") }
                    schedule(streamer.id, FAST_RECHECK_MILLIS)
                }
            } finally {
                dispatchedKeys.remove(streamer.id, session)
            }
        }
    }

    private fun resetAfterConfigChange(streamerId: String) {
        // 切换模式不是失败；新模式应立即复查，已移除的房间不再创建状态。
        _statuses.update { current ->
            val previous = current[streamerId] ?: return@update current
            current + (streamerId to RoomStatus(streamerId, lastCheckAtMillis = previous.lastCheckAtMillis))
        }
    }

    private fun onOffline(streamer: Streamer) {
        val wasOffline = status(streamer.id).note == NOTE_OFFLINE
        resetFailures(streamer.id)
        update(streamer.id) {
            it.copy(
                phase = MonitorPhase.WAITING,
                note = NOTE_OFFLINE,
                lastError = null,
                liveSessionId = null,
                liveStartAtMillis = 0L,
            )
        }
        if (!wasOffline) AppLog.i(TAG, "${streamer.label} 未开播")
        scheduleInterval(streamer.id)
    }

    private fun onUnavailable(streamer: Streamer, reason: String) {
        update(streamer.id) {
            it.copy(phase = MonitorPhase.DEAD, lastError = reason, note = "平台报告该房间不可用")
        }
        schedule(streamer.id, UNAVAILABLE_BACKOFF_MILLIS)
        AppLog.w(TAG, "${streamer.label} 不可用：$reason")
    }

    private fun onRateLimited(streamer: Streamer, retryAfterMillis: Long) {
        update(streamer.id) {
            it.copy(
                phase = MonitorPhase.BACKOFF,
                consecutiveFailures = it.consecutiveFailures + 1,
                lastError = "被平台限流，${retryAfterMillis / 60_000} 分钟内不再查询",
                rateLimited = true,
            )
        }
        schedule(streamer.id, retryAfterMillis)
        AppLog.w(TAG, "${streamer.label} 被限流，退避 ${retryAfterMillis / 60_000} 分钟")
    }

    private fun onFailure(streamer: Streamer, reason: String) {
        val repeated = status(streamer.id).lastError == reason
        val failures = bumpFailure(streamer.id, reason)
        if (!repeated) AppLog.w(TAG, "${streamer.label} 查询失败（第 $failures 次）：$reason")
        schedule(streamer.id, backoffMillis(store.config.value.pollIntervalSeconds * 1000L, failures))
    }

    // ------------------------------------------------------------------ 状态维护

    private fun inFlight(): Int {
        val uncountedDispatched = dispatchedKeys.values.count { (key) ->
            !driver.isRecording(key) && !driver.isBuffering(key)
        }
        return driver.activeCount + driver.activeReplayCount + uncountedDispatched
    }

    private fun bumpFailure(streamerId: String, reason: String): Int {
        var failures = 0
        update(streamerId) {
            failures = it.consecutiveFailures + 1
            it.copy(
                phase = MonitorPhase.BACKOFF,
                consecutiveFailures = failures,
                lastError = reason,
                note = "连续失败 $failures 次，退避中",
            )
        }
        return failures
    }

    private fun resetFailures(streamerId: String) {
        update(streamerId) { it.copy(consecutiveFailures = 0, lastError = null) }
    }

    private fun scheduleInterval(streamerId: String) {
        schedule(streamerId, jittered(streamerId, store.config.value.pollIntervalSeconds * 1000L))
    }

    private fun schedule(streamerId: String, delayMillis: Long) {
        update(streamerId) { it.copy(nextCheckAtMillis = clock() + delayMillis) }
    }

    private fun syncStatuses() {
        val ids = store.streamers.value.map { it.id }.toSet()
        _statuses.update { current ->
            var changed = current.keys != ids
            val next = ids.associateWith { id ->
                val existing = current[id]
                val skipped = store.isSkippedLive(id)
                when {
                    existing == null && skipped -> {
                        changed = true
                        RoomStatus(id, phase = MonitorPhase.SKIPPED, note = NOTE_SKIPPED)
                    }
                    existing == null -> RoomStatus(id)
                    existing.phase == MonitorPhase.SKIPPED && !skipped -> {
                        changed = true
                        existing.copy(phase = MonitorPhase.WAITING, note = null, nextCheckAtMillis = 0L)
                    }
                    else -> existing
                }
            }
            if (changed) next else current
        }
    }

    private fun stopRecordingsForInactiveStreamers() {
        val current = store.streamers.value
        val streamersById = current.associateBy { it.id }
        val streamersByKey = current.associateBy { it.sessionKey }
        val dispatched = dispatchedKeys.entries.associateBy { it.value.sessionKey }
        for (key in knownModes.keys + streamersByKey.keys + dispatched.keys) {
            val owned = dispatched[key]
            if (owned != null) {
                val streamer = streamersById[owned.key]
                val session = owned.value
                if (!session.matches(streamer) || store.isSkippedLive(owned.key)) {
                    if (store.isSkippedLive(owned.key)) session.stoppedBySkip = true
                    stopSession(key, session.mode, streamer?.label ?: key)
                }
                continue
            }

            // 手动录制可以发生在仅监听房间；未派发的会话只在房间失效或原模式被切走时停止。
            val streamer = streamersByKey[key]
            val inactive = streamer?.enabled != true
            val changedFrom = knownModes[key]?.takeIf { it != streamer?.liveMode }
            val label = streamer?.label ?: key
            if ((inactive || changedFrom == LiveTriggerMode.FULL_RECORD) && driver.isRecording(key)) {
                stopSession(key, LiveTriggerMode.FULL_RECORD, label)
            }
            if ((inactive || changedFrom == LiveTriggerMode.INSTANT_REPLAY) && driver.isBuffering(key)) {
                stopSession(key, LiveTriggerMode.INSTANT_REPLAY, label)
            }
        }
        knownModes = streamersByKey.mapValues { (_, streamer) -> streamer.liveMode }
    }

    private fun stopSession(sessionKey: String, mode: LiveTriggerMode, label: String) {
        try {
            when (mode) {
                LiveTriggerMode.FULL_RECORD -> driver.stop(sessionKey)
                LiveTriggerMode.INSTANT_REPLAY -> driver.stopReplay(sessionKey)
                LiveTriggerMode.WATCH_ONLY -> return
            }
            AppLog.i(TAG, "停止${mode.displayName}：$label")
        } catch (e: Exception) {
            // 单个驱动无法停止时，仍要向其他会话发出停止请求。
            AppLog.w(TAG, "$label 停止${mode.displayName}失败：${e.message}", e)
        }
    }

    private fun update(streamerId: String, transform: (RoomStatus) -> RoomStatus) {
        _statuses.update { current ->
            val existing = current[streamerId] ?: RoomStatus(streamerId)
            current + (streamerId to transform(existing))
        }
    }

    companion object {
        private const val TAG = "MonitorEngine"
        private const val TICK_MILLIS = 1_000L
        private const val FAST_RECHECK_MILLIS = 15_000L
        private const val MIN_SESSION_MILLIS = 20_000L
        const val MAX_BACKOFF_MILLIS = 15 * 60 * 1000L
        const val RATE_LIMIT_BACKOFF_MILLIS = 30 * 60 * 1000L
        private const val UNAVAILABLE_BACKOFF_MILLIS = 30 * 60 * 1000L
        private const val NOTE_OFFLINE = "未开播"
        const val NOTE_SKIPPED = "已跳过本场，下次开播自动恢复"
        const val OFFLINE_CONFIRM_MILLIS = 75_000L
        const val OFFLINE_CONFIRM_CHECK_MILLIS = 40_000L
        const val MAX_UNIDENTIFIED_SKIP_MILLIS = 24L * 60 * 60 * 1000L
        const val LIVE_START_DIFF_MILLIS = 5_000L

        internal fun isNewLiveSession(
            skipped: SkippedLiveSession,
            liveStartAtMillis: Long,
            liveSessionId: String?,
            nowMillis: Long,
        ): Boolean {
            if (!skipped.liveSessionId.isNullOrBlank() && !liveSessionId.isNullOrBlank()) {
                return skipped.liveSessionId != liveSessionId
            }
            if (skipped.liveStartAtMillis > 0L && liveStartAtMillis > 0L) {
                return kotlin.math.abs(liveStartAtMillis - skipped.liveStartAtMillis) >= LIVE_START_DIFF_MILLIS
            }
            if (skipped.liveSessionId.isNullOrBlank() &&
                skipped.liveStartAtMillis <= 0L &&
                nowMillis - skipped.skippedAtMillis >= MAX_UNIDENTIFIED_SKIP_MILLIS
            ) {
                return true
            }
            return false
        }

        fun backoffMillis(intervalMillis: Long, failures: Int): Long {
            val cap = maxOf(intervalMillis, MAX_BACKOFF_MILLIS)
            val exponent = (failures - 1).coerceIn(0, 16)
            val scaled = intervalMillis shl exponent
            return if (scaled <= 0 || scaled < intervalMillis) cap else min(scaled, cap)
        }

        fun jitterFor(id: String, baseMillis: Long): Long {
            val spread = baseMillis / 10
            if (spread <= 0) return 0L
            return (id.hashCode().toLong() and 0x7fffffffL) % spread
        }

        fun jittered(id: String, baseMillis: Long): Long = baseMillis + jitterFor(id, baseMillis)
    }
}
