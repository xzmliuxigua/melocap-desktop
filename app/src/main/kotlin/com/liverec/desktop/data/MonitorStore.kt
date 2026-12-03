package com.liverec.desktop.data

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.RecordingStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 监控列表与全局偏好的持久化存储（desktop 版）。
 */
class MonitorStore(val file: File = defaultFile()) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Any()
    private val writeLock = Mutex()

    @Volatile
    private var pendingWrite: Job? = null

    private val _streamers = MutableStateFlow<List<Streamer>>(emptyList())
    val streamers: StateFlow<List<Streamer>> = _streamers.asStateFlow()

    private val _config = MutableStateFlow(MonitorConfig())
    val config: StateFlow<MonitorConfig> = _config.asStateFlow()

    private val _onboardingSeenAtMillis = MutableStateFlow(0L)
    val onboardingSeenAtMillis: StateFlow<Long> = _onboardingSeenAtMillis.asStateFlow()

    /**
     * 上次弹过更新提醒的 `versionCode`。
     *
     * 启动静默检查每次都会跑，不记账的话同一个新版本会在**每次开机时重复弹**。
     * 只有云端发布了比这个更大的版本时才再弹一次。
     */
    private val _lastNotifiedUpdateCode = MutableStateFlow(0)
    val lastNotifiedUpdateCode: StateFlow<Int> = _lastNotifiedUpdateCode.asStateFlow()

    init {
        readFromDisk()
    }

    // ------------------------------------------------------------------ 读

    fun find(id: String): Streamer? = _streamers.value.firstOrNull { it.id == id }

    fun find(platform: PlatformId, roomId: String): Streamer? =
        _streamers.value.firstOrNull { it.platform == platform && it.roomId == roomId }

    fun contains(platform: PlatformId, roomId: String): Boolean = find(platform, roomId) != null

    // ------------------------------------------------------------------ 写

    fun upsert(streamer: Streamer) {
        val clean = streamer.sanitized()
        synchronized(stateLock) {
            _streamers.update { current ->
                val index = current.indexOfFirst { it.id == clean.id }
                if (index < 0) current + clean else current.toMutableList().apply { this[index] = clean }
            }
        }
        persistSoon()
    }

    fun remove(id: String) {
        synchronized(stateLock) {
            _streamers.update { current -> current.filterNot { it.id == id } }
        }
        persistSoon()
    }

    fun setEnabled(id: String, enabled: Boolean) {
        updateStreamer(id) { it.copy(enabled = enabled) }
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
        updateStreamer(id) { it.withLiveMode(mode) }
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
        var changed = false
        synchronized(stateLock) {
            _streamers.update { current ->
                val index = current.indexOfFirst { it.id == id }
                if (index < 0) return@update current
                changed = true
                current.toMutableList().apply { this[index] = transform(this[index]) }
            }
        }
        if (changed) persistSoon()
    }

    fun updateConfig(config: MonitorConfig) {
        val sanitized = config.sanitized()
        synchronized(stateLock) {
            _config.value = sanitized
        }
        RecordingStorage.setRootDirectory(File(sanitized.recordingRootPath))
        persistSoon()
    }

    fun updateConfig(transform: (MonitorConfig) -> MonitorConfig) {
        val sanitized = synchronized(stateLock) {
            val next = transform(_config.value).sanitized()
            _config.value = next
            next
        }
        RecordingStorage.setRootDirectory(File(sanitized.recordingRootPath))
        persistSoon()
    }

    fun markOnboardingSeen(atMillis: Long) {
        synchronized(stateLock) {
            _onboardingSeenAtMillis.value = atMillis
        }
        persistSoon()
    }

    fun markUpdateNotified(versionCode: Int) {
        val updated = synchronized(stateLock) {
            if (versionCode <= _lastNotifiedUpdateCode.value) return@synchronized false
            _lastNotifiedUpdateCode.value = versionCode
            true
        }
        if (updated) persistSoon()
    }

    fun mergeIn(incoming: List<Streamer>): Int {
        val added = synchronized(stateLock) {
            val outcome = ConfigTransfer.merge(_streamers.value, incoming)
            if (outcome.added > 0) {
                _streamers.value = outcome.streamers
            }
            outcome.added
        }
        if (added > 0) persistSoon()
        return added
    }

    fun updateStreamers(transform: (List<Streamer>) -> List<Streamer>) {
        synchronized(stateLock) {
            _streamers.update(transform)
        }
        persistSoon()
    }

    // ------------------------------------------------------------------ 落盘

    private fun persistSoon() {
        pendingWrite = scope.launch {
            writeLock.withLock { writeToDisk() }
        }
    }

    suspend fun flush() {
        withContext(NonCancellable + Dispatchers.IO) {
            pendingWrite?.join()
            writeLock.withLock { writeToDisk() }
        }
    }

    private fun writeToDisk() {
        try {
            val text = synchronized(stateLock) { encode() }.toString(2)
            AtomicFiles.writeTextAtomic(file, text, sync = true)
        } catch (e: Exception) {
            AppLog.e(TAG, "保存监控配置失败：${e.message}", e)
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
            _lastNotifiedUpdateCode.value = root.optInt("lastNotifiedUpdateCode", 0)

            AppLog.i(TAG, "载入 ${_streamers.value.size} 个监控房间")
        } catch (e: Exception) {
            AppLog.e(TAG, "监控配置损坏，已备份为 ${file.name}.bad：${e.message}", e)
            runCatching { file.renameTo(File(file.parentFile, "${file.name}.bad")) }
            _streamers.value = emptyList()
            _config.value = MonitorConfig()
            _onboardingSeenAtMillis.value = 0L
            _lastNotifiedUpdateCode.value = 0
            RecordingStorage.setRootDirectory(File(_config.value.recordingRootPath))
        }
    }

    private fun encode(): JSONObject = JSONObject().apply {
        put("version", SCHEMA_VERSION)
        put("onboardingSeenAtMillis", _onboardingSeenAtMillis.value)
        put("lastNotifiedUpdateCode", _lastNotifiedUpdateCode.value)
        put("config", ConfigCodec.encodeConfig(_config.value))
        put("streamers", ConfigCodec.encodeStreamers(_streamers.value))
    }

    companion object {
        private const val TAG = "MonitorStore"
        private const val SCHEMA_VERSION = 1

        fun defaultFile(): File {
            val userHome = System.getProperty("user.home") ?: "."
            val dir = File(userHome, ".liverec").apply { mkdirs() }
            return File(dir, "monitor.json")
        }
    }
}
