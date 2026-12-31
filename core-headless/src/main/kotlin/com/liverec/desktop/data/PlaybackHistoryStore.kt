package com.liverec.desktop.data

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * 播放历史进度持久化存储。
 * 在保留 `session:<dirName>` 兼容读取的前提下，桌面端优先按 `<platform>/<room>/<session>` 区分跨主播同秒开播。
 */
object PlaybackHistoryStore {

    private const val TAG = "PlaybackHistoryStore"
    private const val FILE_NAME = "playback_history.json"

    data class PlaybackRecord(
        val key: String,
        val positionMs: Long,
        val durationMs: Long,
        val updatedAtMillis: Long = System.currentTimeMillis(),
    ) {
        val progressRatio: Float
            get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

        val isFinished: Boolean
            get() = durationMs > 0 && (durationMs - positionMs <= 10_000L)

        fun formattedProgress(): String {
            val curSec = (positionMs / 1000).coerceAtLeast(0)
            val durSec = (durationMs / 1000).coerceAtLeast(0)
            return "${formatSec(curSec)} / ${formatSec(durSec)}"
        }

        private fun formatSec(totalSec: Long): String {
            val h = totalSec / 3600
            val m = (totalSec % 3600) / 60
            val s = totalSec % 60
            return if (h > 0) String.format(Locale.ROOT, "%02d:%02d:%02d", h, m, s)
            else String.format(Locale.ROOT, "%02d:%02d", m, s)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Any()
    private val lock = Mutex()

    @Volatile
    private var pendingSaveJob: Job? = null

    private val storageFile: File by lazy {
        val liverecDir = File(System.getProperty("user.home") ?: ".", ".liverec")
        liverecDir.mkdirs()
        File(liverecDir, FILE_NAME)
    }

    private val _records = MutableStateFlow<Map<String, PlaybackRecord>>(emptyMap())
    val records: StateFlow<Map<String, PlaybackRecord>> = _records.asStateFlow()

    init {
        loadFromDisk()
    }

    fun sessionKey(sessionDir: File): String {
        val roomDir = sessionDir.parentFile?.name?.takeIf { it.isNotBlank() }
        val platformDir = sessionDir.parentFile?.parentFile?.name?.takeIf { it.isNotBlank() }
        return if (roomDir != null && platformDir != null) {
            "session:$platformDir/$roomDir/${sessionDir.name}"
        } else {
            legacySessionKey(sessionDir)
        }
    }

    private fun legacySessionKey(sessionDir: File): String = "session:${sessionDir.name}"

    fun get(sessionDir: File): PlaybackRecord? {
        val snapshot = _records.value
        return snapshot[sessionKey(sessionDir)] ?: snapshot[legacySessionKey(sessionDir)]
    }

    fun record(sessionDir: File, positionMs: Long, durationMs: Long) {
        if (positionMs < 5_000L) return // 过滤前 5 秒无意义进入
        val key = sessionKey(sessionDir)
        val rec = PlaybackRecord(
            key = key,
            positionMs = positionMs,
            durationMs = durationMs,
            updatedAtMillis = System.currentTimeMillis(),
        )
        synchronized(stateLock) {
            _records.value = (_records.value - legacySessionKey(sessionDir)) + (key to rec)
        }
        persistSoon()
    }

    fun clear(sessionDir: File) {
        val key = sessionKey(sessionDir)
        val legacyKey = legacySessionKey(sessionDir)
        val changed = synchronized(stateLock) {
            val cur = _records.value
            if (key in cur || legacyKey in cur) {
                _records.value = cur - key - legacyKey
                true
            } else {
                false
            }
        }
        if (changed) persistSoon()
    }

    suspend fun flush() {
        withContext(NonCancellable + Dispatchers.IO) {
            pendingSaveJob?.join()
            lock.withLock { writeToDisk() }
        }
    }

    private fun loadFromDisk() {
        if (!storageFile.exists() || storageFile.length() == 0L) return
        try {
            val content = storageFile.readText(Charsets.UTF_8)
            val jsonArray = JSONArray(content)
            val map = mutableMapOf<String, PlaybackRecord>()
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.optJSONObject(i) ?: continue
                val key = obj.optString("key")
                if (key.isNotBlank()) {
                    map[key] = PlaybackRecord(
                        key = key,
                        positionMs = obj.optLong("positionMs", 0L),
                        durationMs = obj.optLong("durationMs", 0L),
                        updatedAtMillis = obj.optLong("updatedAtMillis", 0L),
                    )
                }
            }
            synchronized(stateLock) {
                _records.value = map
            }
        } catch (e: Exception) {
            AppLog.w(TAG, "加载播放历史记录失败：${e.message}")
        }
    }

    private fun persistSoon() {
        pendingSaveJob = scope.launch {
            lock.withLock { writeToDisk() }
        }
    }

    private fun writeToDisk() {
        try {
            val snapshot = synchronized(stateLock) { _records.value.values.toList() }
            val array = JSONArray()
            snapshot.forEach { rec ->
                array.put(
                    JSONObject().apply {
                        put("key", rec.key)
                        put("positionMs", rec.positionMs)
                        put("durationMs", rec.durationMs)
                        put("updatedAtMillis", rec.updatedAtMillis)
                    },
                )
            }
            AtomicFiles.writeTextAtomic(storageFile, array.toString(2), Charsets.UTF_8)
        } catch (e: Exception) {
            AppLog.w(TAG, "持久化播放历史记录失败：${e.message}")
        }
    }
}
