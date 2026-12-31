package com.liverec.desktop.data

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.RecordingStorage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * 监控列表与全局偏好的持久化存储（desktop 版）。
 */
class MonitorStore(val file: File = defaultFile()) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Any()
    private val persistLock = Any()
    private val writeLock = Mutex()

    private val dirtyGeneration = AtomicLong(0L)
    private var persistedGeneration = 0L
    private var activeFlushes = 0
    private var writerJob: Job? = null
    private var delayWakeup: CompletableDeferred<Unit>? = null
    private var hasWrittenOnce = false
    private var lastWriteStartedNanos = 0L

    internal val diskWriteCount = AtomicInteger(0)

    private val _streamers = MutableStateFlow<List<Streamer>>(emptyList())
    val streamers: StateFlow<List<Streamer>> = _streamers.asStateFlow()

    private val _config = MutableStateFlow(MonitorConfig())
    val config: StateFlow<MonitorConfig> = _config.asStateFlow()

    private val _onboardingSeenAtMillis = MutableStateFlow(0L)
    val onboardingSeenAtMillis: StateFlow<Long> = _onboardingSeenAtMillis.asStateFlow()

    private val _overviewTourSeenAtMillis = MutableStateFlow(0L)
    val overviewTourSeenAtMillis: StateFlow<Long> = _overviewTourSeenAtMillis.asStateFlow()

    private val _completedGuideTourIds = MutableStateFlow<Set<String>>(emptySet())
    val completedGuideTourIds: StateFlow<Set<String>> = _completedGuideTourIds.asStateFlow()

    /**
     * 上次弹过更新提醒的 `versionCode`。
     *
     * 启动静默检查每次都会跑，不记账的话同一个新版本会在**每次开机时重复弹**。
     * 只有云端发布了比这个更大的版本时才再弹一次。
     */
    private val _lastNotifiedUpdateCode = MutableStateFlow(0)
    val lastNotifiedUpdateCode: StateFlow<Int> = _lastNotifiedUpdateCode.asStateFlow()

    /** 本地运行时「跳过本场直播」记账：不放入 Streamer，也不随 ConfigTransfer 导出。 */
    private val _skippedSessions = MutableStateFlow<Map<String, SkippedLiveSession>>(emptyMap())
    val skippedSessions: StateFlow<Map<String, SkippedLiveSession>> = _skippedSessions.asStateFlow()

    init {
        readFromDisk()
    }

    // ------------------------------------------------------------------ 读

    fun find(id: String): Streamer? = _streamers.value.firstOrNull { it.id == id }

    fun find(platform: PlatformId, roomId: String): Streamer? =
        _streamers.value.firstOrNull { it.platform == platform && it.roomId == roomId }

    fun contains(platform: PlatformId, roomId: String): Boolean = find(platform, roomId) != null

    fun skippedSession(streamerId: String): SkippedLiveSession? = _skippedSessions.value[streamerId]

    fun isSkippedLive(streamerId: String): Boolean = _skippedSessions.value.containsKey(streamerId)

    // ------------------------------------------------------------------ 写

    fun upsert(streamer: Streamer) {
        val clean = streamer.sanitized()
        val changed = synchronized(stateLock) {
            val current = _streamers.value
            val index = current.indexOfFirst { it.id == clean.id }
            if (index >= 0 && current[index] == clean) return@synchronized false
            val previous = if (index >= 0) current[index] else null
            _streamers.value = if (index < 0) current + clean else current.toMutableList().apply { this[index] = clean }
            if (previous != null && (
                    previous.liveMode != clean.liveMode ||
                        (previous.enabled && !clean.enabled) ||
                        previous.roomId != clean.roomId ||
                        previous.platform != clean.platform
                    )
            ) {
                val skipped = _skippedSessions.value
                if (skipped.containsKey(clean.id)) {
                    _skippedSessions.value = skipped - clean.id
                }
            }
            dirtyGeneration.incrementAndGet()
            true
        }
        if (changed) persistSoon()
    }

    fun remove(id: String) {
        val changed = synchronized(stateLock) {
            val current = _streamers.value
            val next = current.filterNot { it.id == id }
            val removedSkip = _skippedSessions.value.containsKey(id)
            if (next.size == current.size && !removedSkip) return@synchronized false
            _streamers.value = next
            if (removedSkip) _skippedSessions.value = _skippedSessions.value - id
            dirtyGeneration.incrementAndGet()
            true
        }
        if (changed) persistSoon()
    }

    fun setEnabled(id: String, enabled: Boolean) {
        val changed = synchronized(stateLock) {
            val current = _streamers.value
            val index = current.indexOfFirst { it.id == id }
            if (index < 0) return@synchronized false
            val nextItem = current[index].copy(enabled = enabled)
            val clearSkip = !enabled && _skippedSessions.value.containsKey(id)
            if (nextItem == current[index] && !clearSkip) return@synchronized false
            _streamers.value = current.toMutableList().apply { this[index] = nextItem }
            if (clearSkip) _skippedSessions.value = _skippedSessions.value - id
            dirtyGeneration.incrementAndGet()
            true
        }
        if (changed) persistSoon()
    }

    fun rename(id: String, displayName: String) {
        updateStreamer(id) { it.copy(displayName = displayName.trim()) }
    }

    fun setQuality(id: String, quality: Int) {
        updateStreamer(id) { it.copy(quality = quality).sanitized() }
    }

    fun setSegmentMinutes(id: String, minutes: Int) {
        updateStreamer(id) { it.copy(segmentMinutes = minutes).sanitized() }
    }

    fun setRecordDanmaku(id: String, value: Int) {
        updateStreamer(id) { it.copy(recordDanmaku = value).sanitized() }
    }

    fun setAutoRecord(id: String, autoRecord: Boolean) {
        setLiveMode(id, if (autoRecord) LiveTriggerMode.FULL_RECORD else LiveTriggerMode.WATCH_ONLY)
    }

    fun setLiveMode(id: String, mode: LiveTriggerMode) {
        val changed = synchronized(stateLock) {
            val current = _streamers.value
            val index = current.indexOfFirst { it.id == id }
            if (index < 0) return@synchronized false
            val nextItem = current[index].withLiveMode(mode)
            val clearSkip = _skippedSessions.value.containsKey(id)
            if (nextItem == current[index] && !clearSkip) return@synchronized false
            _streamers.value = current.toMutableList().apply { this[index] = nextItem }
            if (clearSkip) _skippedSessions.value = _skippedSessions.value - id
            dirtyGeneration.incrementAndGet()
            true
        }
        if (changed) persistSoon()
    }

    fun skipCurrentLive(streamerId: String, session: SkippedLiveSession) {
        val changed = synchronized(stateLock) {
            if (_streamers.value.none { it.id == streamerId }) return@synchronized false
            val current = _skippedSessions.value
            if (current[streamerId] == session) return@synchronized false
            _skippedSessions.value = current + (streamerId to session)
            dirtyGeneration.incrementAndGet()
            true
        }
        if (changed) persistSoon()
    }

    fun updateSkippedLive(streamerId: String, transform: (SkippedLiveSession) -> SkippedLiveSession) {
        val changed = synchronized(stateLock) {
            val current = _skippedSessions.value
            val existing = current[streamerId] ?: return@synchronized false
            val next = transform(existing)
            if (next == existing) return@synchronized false
            _skippedSessions.value = current + (streamerId to next)
            dirtyGeneration.incrementAndGet()
            true
        }
        if (changed) persistSoon()
    }

    fun clearSkippedLive(streamerId: String) {
        val changed = synchronized(stateLock) {
            val current = _skippedSessions.value
            if (!current.containsKey(streamerId)) return@synchronized false
            _skippedSessions.value = current - streamerId
            dirtyGeneration.incrementAndGet()
            true
        }
        if (changed) persistSoon()
    }

    fun markLive(id: String, atMillis: Long, startAtMillis: Long = 0L) {
        updateStreamer(id) {
            it.copy(lastLiveAtMillis = atMillis, lastLiveStartAtMillis = startAtMillis)
        }
    }

    fun markRecorded(id: String, atMillis: Long) {
        updateStreamer(id) { it.copy(lastRecordedAtMillis = atMillis) }
    }

    private fun updateStreamer(id: String, transform: (Streamer) -> Streamer) {
        val changed = synchronized(stateLock) {
            val current = _streamers.value
            val index = current.indexOfFirst { it.id == id }
            if (index < 0) return@synchronized false
            val nextItem = transform(current[index])
            if (nextItem == current[index]) return@synchronized false
            _streamers.value = current.toMutableList().apply { this[index] = nextItem }
            dirtyGeneration.incrementAndGet()
            true
        }
        if (changed) persistSoon()
    }

    fun updateConfig(config: MonitorConfig) {
        val sanitized = config.sanitized()
        val changed = synchronized(stateLock) {
            if (_config.value == sanitized) return@synchronized false
            _config.value = sanitized
            dirtyGeneration.incrementAndGet()
            true
        }
        if (!changed) return
        RecordingStorage.setRootDirectory(File(sanitized.recordingRootPath))
        persistSoon()
    }

    fun updateConfig(transform: (MonitorConfig) -> MonitorConfig) {
        val updated = synchronized(stateLock) {
            val current = _config.value
            val next = transform(current).sanitized()
            if (current == next) return@synchronized null
            _config.value = next
            dirtyGeneration.incrementAndGet()
            next
        } ?: return
        RecordingStorage.setRootDirectory(File(updated.recordingRootPath))
        persistSoon()
    }

    fun markOnboardingSeen(atMillis: Long) {
        val changed = synchronized(stateLock) {
            if (_onboardingSeenAtMillis.value == atMillis) return@synchronized false
            _onboardingSeenAtMillis.value = atMillis
            dirtyGeneration.incrementAndGet()
            true
        }
        if (changed) persistSoon()
    }

    fun markOverviewTourSeen(atMillis: Long) {
        val changed = synchronized(stateLock) {
            if (_overviewTourSeenAtMillis.value == atMillis) return@synchronized false
            _overviewTourSeenAtMillis.value = atMillis
            dirtyGeneration.incrementAndGet()
            true
        }
        if (changed) persistSoon()
    }

    fun markGuideTourCompleted(tourId: String) {
        val cleanId = tourId.trim()
        if (cleanId.isEmpty()) return
        val changed = synchronized(stateLock) {
            val current = _completedGuideTourIds.value
            if (cleanId in current) return@synchronized false
            _completedGuideTourIds.value = current + cleanId
            dirtyGeneration.incrementAndGet()
            true
        }
        if (changed) persistSoon()
    }

    fun markUpdateNotified(versionCode: Int) {
        val updated = synchronized(stateLock) {
            if (versionCode <= _lastNotifiedUpdateCode.value) return@synchronized false
            _lastNotifiedUpdateCode.value = versionCode
            dirtyGeneration.incrementAndGet()
            true
        }
        if (updated) persistSoon()
    }

    fun mergeIn(incoming: List<Streamer>): Int {
        val added = synchronized(stateLock) {
            val outcome = ConfigTransfer.merge(_streamers.value, incoming)
            if (outcome.added > 0) {
                _streamers.value = outcome.streamers
                dirtyGeneration.incrementAndGet()
            }
            outcome.added
        }
        if (added > 0) persistSoon()
        return added
    }

    fun updateStreamers(transform: (List<Streamer>) -> List<Streamer>) {
        val changed = synchronized(stateLock) {
            val current = _streamers.value
            val next = transform(current)
            if (next == current) return@synchronized false
            _streamers.value = next
            dirtyGeneration.incrementAndGet()
            true
        }
        if (changed) persistSoon()
    }

    /**
     * 按拖拽后的顺序重排主播列表；未出现在 [orderedIds] 中的项保留在尾部，兼容移动端 JSON 契约。
     */
    fun reorderStreamers(orderedIds: List<String>) {
        if (orderedIds.isEmpty()) return
        updateStreamers { current ->
            if (current.size <= 1) return@updateStreamers current
            val byId = current.associateBy { it.id }
            val seen = HashSet<String>(current.size)
            val reordered = ArrayList<Streamer>(current.size)
            for (id in orderedIds) {
                val found = byId[id] ?: continue
                if (seen.add(id)) reordered += found
            }
            for (item in current) {
                if (seen.add(item.id)) reordered += item
            }
            reordered
        }
    }

    // ------------------------------------------------------------------ 落盘

    /**
     * 领先+尾随合批单写者：
     * - 空闲时首次变更立即落盘，兼顾单次点击和单测零延迟；
     * - 落盘期间或 [COALESCE_WINDOW_MILLIS] 窗口内的连续高频变更折叠为单次尾随原子 fsync。
     */
    private fun persistSoon() {
        synchronized(persistLock) {
            if (writerJob?.isActive == true) return
            writerJob = scope.launch {
                drainPersistLoop()
            }
        }
    }

    private suspend fun drainPersistLoop() {
        val current = currentCoroutineContext()[Job]
        try {
            while (true) {
                val waitPlan: Pair<Long, CompletableDeferred<Unit>>? = synchronized(persistLock) {
                    val dirty = dirtyGeneration.get()
                    if (dirty <= persistedGeneration) {
                        if (writerJob === current) writerJob = null
                        return
                    }
                    if (!hasWrittenOnce || activeFlushes > 0) {
                        null
                    } else {
                        val elapsedNanos = System.nanoTime() - lastWriteStartedNanos
                        if (elapsedNanos >= COALESCE_WINDOW_NANOS) {
                            null
                        } else {
                            val remainingMillis = ((COALESCE_WINDOW_NANOS - elapsedNanos) / 1_000_000L)
                                .coerceAtLeast(1L)
                            val wakeup = CompletableDeferred<Unit>()
                            delayWakeup = wakeup
                            remainingMillis to wakeup
                        }
                    }
                }

                if (waitPlan != null) {
                    try {
                        withTimeoutOrNull(waitPlan.first) { waitPlan.second.await() }
                    } finally {
                        synchronized(persistLock) {
                            if (delayWakeup === waitPlan.second) delayWakeup = null
                        }
                    }
                }

                writeLock.withLock {
                    val writeStartedNanos = System.nanoTime()
                    val writtenGen = writeToDisk()
                    if (writtenGen != null) {
                        synchronized(persistLock) {
                            if (writtenGen > persistedGeneration) persistedGeneration = writtenGen
                            hasWrittenOnce = true
                            lastWriteStartedNanos = writeStartedNanos
                        }
                    } else {
                        // 写盘失败时不推进 persistedGeneration，跳出循环避免忙等，留待下次变更或 flush() 重试
                        return
                    }
                }
            }
        } finally {
            synchronized(persistLock) {
                if (writerJob === current) {
                    delayWakeup = null
                    writerJob = null
                }
            }
        }
    }

    suspend fun flush() {
        withContext(NonCancellable + Dispatchers.IO) {
            val activeJob = synchronized(persistLock) {
                activeFlushes++
                delayWakeup?.complete(Unit)
                writerJob
            }
            try {
                activeJob?.join()
                writeLock.withLock {
                    val needWrite = synchronized(persistLock) {
                        dirtyGeneration.get() > persistedGeneration || !file.isFile
                    }
                    if (needWrite) {
                        val writeStartedNanos = System.nanoTime()
                        val writtenGen = writeToDisk()
                        if (writtenGen != null) {
                            synchronized(persistLock) {
                                if (writtenGen > persistedGeneration) persistedGeneration = writtenGen
                                hasWrittenOnce = true
                                lastWriteStartedNanos = writeStartedNanos
                            }
                        }
                    }
                }
            } finally {
                synchronized(persistLock) {
                    activeFlushes = (activeFlushes - 1).coerceAtLeast(0)
                }
            }
        }
    }

    private fun writeToDisk(): Long? {
        val (snapshotGen, text) = synchronized(stateLock) {
            dirtyGeneration.get() to encode().toString(2)
        }
        return try {
            AtomicFiles.writeTextAtomic(file, text, sync = true)
            diskWriteCount.incrementAndGet()
            snapshotGen
        } catch (e: Exception) {
            AppLog.e(TAG, "保存监控配置失败：${e.message}", e)
            null
        }
    }

    private fun readFromDisk() {
        if (!file.exists()) {
            RecordingStorage.setRootDirectory(File(_config.value.recordingRootPath))
            return
        }
        try {
            val root = JSONObject(file.readText())
            root.optJSONObject("config")?.let {
                val cfg = ConfigCodec.decodeConfig(it)
                _config.value = cfg
                RecordingStorage.setRootDirectory(File(cfg.recordingRootPath))
            }

            val array = root.optJSONArray("streamers") ?: JSONArray()
            _streamers.value = ConfigCodec.decodeStreamers(array)
            _onboardingSeenAtMillis.value = root.optLong("onboardingSeenAtMillis", 0L)
            // 兼容旧版本升级：旧配置已确认过首次须知且缺省新字段时，默认老用户已无需自动弹出总览引导。
            _overviewTourSeenAtMillis.value = when {
                root.has("overviewTourSeenAtMillis") -> root.optLong("overviewTourSeenAtMillis", 0L)
                _onboardingSeenAtMillis.value > 0L -> _onboardingSeenAtMillis.value
                else -> 0L
            }
            val completedIds = LinkedHashSet<String>()
            root.optJSONArray("completedGuideTourIds")?.let { completedArr ->
                for (i in 0 until completedArr.length()) {
                    val id = completedArr.optString(i, "").trim()
                    if (id.isNotEmpty()) completedIds += id
                }
            }
            _completedGuideTourIds.value = completedIds
            _lastNotifiedUpdateCode.value = root.optInt("lastNotifiedUpdateCode", 0)
            val validIds = _streamers.value.mapTo(mutableSetOf()) { it.id }
            val skippedObj = root.optJSONObject("skippedSessions")
            _skippedSessions.value = if (skippedObj == null) {
                emptyMap()
            } else {
                buildMap {
                    val keys = skippedObj.keys()
                    while (keys.hasNext()) {
                        val id = keys.next()
                        if (id !in validIds) continue
                        val item = skippedObj.optJSONObject(id) ?: continue
                        val skippedAt = item.optLong("skippedAtMillis", 0L)
                        if (skippedAt <= 0L) continue
                        put(
                            id,
                            SkippedLiveSession(
                                skippedAtMillis = skippedAt,
                                liveStartAtMillis = item.optLong("liveStartAtMillis", 0L).coerceAtLeast(0L),
                                liveSessionId = item.optString("liveSessionId", "").takeIf { it.isNotBlank() },
                                offlineSinceMillis = item.optLong("offlineSinceMillis", 0L).coerceAtLeast(0L),
                            ),
                        )
                    }
                }
            }

            AppLog.i(TAG, "载入 ${_streamers.value.size} 个监控房间")
        } catch (e: Exception) {
            AppLog.e(TAG, "监控配置损坏，已备份为 ${file.name}.bad：${e.message}", e)
            runCatching { file.renameTo(File(file.parentFile, "${file.name}.bad")) }
            _streamers.value = emptyList()
            _config.value = MonitorConfig()
            _onboardingSeenAtMillis.value = 0L
            _overviewTourSeenAtMillis.value = 0L
            _completedGuideTourIds.value = emptySet()
            _lastNotifiedUpdateCode.value = 0
            _skippedSessions.value = emptyMap()
            RecordingStorage.setRootDirectory(File(_config.value.recordingRootPath))
        }
    }

    private fun encode(): JSONObject = JSONObject().apply {
        put("version", SCHEMA_VERSION)
        put("onboardingSeenAtMillis", _onboardingSeenAtMillis.value)
        put("overviewTourSeenAtMillis", _overviewTourSeenAtMillis.value)
        put("completedGuideTourIds", JSONArray(_completedGuideTourIds.value.toList()))
        put("lastNotifiedUpdateCode", _lastNotifiedUpdateCode.value)
        put("config", ConfigCodec.encodeConfig(_config.value))
        put("streamers", ConfigCodec.encodeStreamers(_streamers.value))
        if (_skippedSessions.value.isNotEmpty()) {
            put(
                "skippedSessions",
                JSONObject().apply {
                    _skippedSessions.value.forEach { (id, session) ->
                        put(
                            id,
                            JSONObject().apply {
                                put("skippedAtMillis", session.skippedAtMillis)
                                if (session.liveStartAtMillis > 0L) put("liveStartAtMillis", session.liveStartAtMillis)
                                session.liveSessionId?.takeIf { it.isNotBlank() }?.let { put("liveSessionId", it) }
                                if (session.offlineSinceMillis > 0L) put("offlineSinceMillis", session.offlineSinceMillis)
                            },
                        )
                    }
                },
            )
        }
    }

    companion object {
        private const val TAG = "MonitorStore"
        private const val SCHEMA_VERSION = 1
        private const val COALESCE_WINDOW_MILLIS = 250L
        private const val COALESCE_WINDOW_NANOS = COALESCE_WINDOW_MILLIS * 1_000_000L

        fun defaultFile(): File {
            val userHome = System.getProperty("user.home") ?: "."
            val dir = File(userHome, ".liverec").apply { mkdirs() }
            return File(dir, "monitor.json")
        }
    }
}
