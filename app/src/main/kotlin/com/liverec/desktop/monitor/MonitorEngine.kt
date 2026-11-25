package com.liverec.desktop.monitor

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.MonitorStore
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
)

enum class MonitorPhase {
    WAITING,
    CHECKING,
    RECORDING,
    QUEUED,
    WATCH_ONLY,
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

    private val dispatched: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val dispatchedKeys = ConcurrentHashMap<String, String>()
    private val knownKeys = ConcurrentHashMap<String, String>()
    private val directoryFetchActive = java.util.concurrent.atomic.AtomicBoolean(false)

    private var recordScope: CoroutineScope? = null

    fun status(streamerId: String): RoomStatus =
        _statuses.value[streamerId] ?: RoomStatus(streamerId)

    /** 立即触发一次对该主播的开播检测，不等下一轮轮询等待 */
    fun checkNow(streamerId: String) {
        update(streamerId) { it.copy(nextCheckAtMillis = 0L) }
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
                rememberKeys()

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
            knownKeys.entries.filter { it.value in dispatched }.forEach { (key, id) ->
                stopIfRecording(id, key, key)
            }

            recordings.cancel()
            recordScope = null
            dispatched.clear()
            dispatchedKeys.clear()
            _running.value = false
            AppLog.i(TAG, "自动监控停止")
        }
    }

    private fun pickNextDue(): Streamer? {
        val now = clock()
        return store.streamers.value
            .asSequence()
            .filter { it.enabled }
            .filterNot { it.id in dispatched }
            .filterNot { driver.isRecording(it.sessionKey) }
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

        update(streamer.id) { it.copy(phase = MonitorPhase.CHECKING, lastCheckAtMillis = clock()) }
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
                onLive(latest, state.liveStartAtMillis)
            }
            LiveState.Offline -> onOffline(streamer)
            is LiveState.Unavailable -> onUnavailable(streamer, state.reason)
            is LiveState.RateLimited -> onRateLimited(streamer, state.retryAfterMillis)
            is LiveState.Failure -> onFailure(streamer, state.reason)
        }
    }

    // ------------------------------------------------------------------ 各分支

    private fun onLive(streamer: Streamer, liveStartAtMillis: Long) {
        store.markLive(streamer.id, clock(), liveStartAtMillis)

        if (!streamer.autoRecord) {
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
        if (max != 0 && inFlight() >= max) {
            update(streamer.id) {
                it.copy(
                    phase = MonitorPhase.QUEUED,
                    note = "已开播，但并发额度已满（${inFlight()}/$max）",
                    consecutiveFailures = 0,
                    lastError = null,
                )
            }
            scheduleInterval(streamer.id)
            return
        }

        if (!driver.canRecord) {
            update(streamer.id) {
                it.copy(
                    phase = MonitorPhase.QUEUED,
                    note = "已开播，但当前条件不允许录制",
                    consecutiveFailures = 0,
                    lastError = null,
                )
            }
            scheduleInterval(streamer.id)
            return
        }

        dispatchRecording(streamer)
    }

    private fun dispatchRecording(streamer: Streamer) {
        val scope = recordScope ?: return
        dispatched += streamer.id
        dispatchedKeys[streamer.id] = streamer.sessionKey
        update(streamer.id) { it.copy(phase = MonitorPhase.RECORDING, note = null, lastError = null) }
        AppLog.i(TAG, "${streamer.label} 开播，开始录制")

        scope.launch {
            val startedAt = clock()
            try {
                driver.record(streamer)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w(TAG, "${streamer.label} 录制异常：${e.message}", e)
            } finally {
                dispatchedKeys.remove(streamer.id)
                dispatched -= streamer.id
            }

            val lasted = clock() - startedAt
            store.markRecorded(streamer.id, startedAt)
            AppLog.i(TAG, "${streamer.label} 录制结束，持续 ${lasted / 1000} 秒")

            if (lasted < MIN_SESSION_MILLIS) {
                val failures = bumpFailure(streamer.id, "录制只持续了 ${lasted / 1000} 秒就结束")
                schedule(streamer.id, backoffMillis(store.config.value.pollIntervalSeconds * 1000L, failures))
            } else {
                resetFailures(streamer.id)
                update(streamer.id) { it.copy(phase = MonitorPhase.WAITING, note = "确认是否已下播…") }
                schedule(streamer.id, FAST_RECHECK_MILLIS)
            }
        }
    }

    private fun onOffline(streamer: Streamer) {
        val wasOffline = status(streamer.id).note == NOTE_OFFLINE
        resetFailures(streamer.id)
        update(streamer.id) { it.copy(phase = MonitorPhase.WAITING, note = NOTE_OFFLINE, lastError = null) }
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
        val uncountedDispatched = dispatchedKeys.count { (_, sessionKey) -> !driver.isRecording(sessionKey) }
        return driver.activeCount + uncountedDispatched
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
        val current = _statuses.value
        if (current.keys == ids) return

        _statuses.value = buildMap {
            ids.forEach { id -> put(id, current[id] ?: RoomStatus(id, nextCheckAtMillis = 0L)) }
        }
    }

    private fun rememberKeys() {
        store.streamers.value.forEach { knownKeys[it.sessionKey] = it.id }
    }

    private fun stopRecordingsForInactiveStreamers() {
        store.streamers.value.forEach { streamer ->
            if (!streamer.enabled) stopIfRecording(streamer.id, streamer.sessionKey, streamer.label)
        }
        val presentIds = store.streamers.value.map { it.id }.toSet()
        knownKeys.entries.toList().forEach { (key, streamerId) ->
            if (streamerId !in presentIds) {
                stopIfRecording(streamerId, key, key)
                knownKeys.remove(key)
            }
        }
    }

    private fun stopIfRecording(streamerId: String, sessionKey: String, label: String): Boolean {
        if (!driver.isRecording(sessionKey) && streamerId !in dispatched) return false
        AppLog.i(TAG, "$label 已不在监控中，停止其录制")
        driver.stop(sessionKey)
        return true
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
