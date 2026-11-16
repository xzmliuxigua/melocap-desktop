package com.liverec.desktop.monitor

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.platform.LivePlatform
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.platform.RoomInfo
import com.liverec.desktop.recorder.SessionSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * 「这个房间叫什么」的目录。跨平台、应用级、只读给界面。
 */
object RoomDirectory {

    private const val TAG = "RoomDirectory"

    data class Entry(
        val title: String?,
        val anchorName: String?,
        val avatarUrl: String? = null,
        val fetchedAtMillis: Long,
        val fromNetwork: Boolean = true,
    ) {
        val negative: Boolean get() = title.isNullOrBlank() && anchorName.isNullOrBlank()

        fun isStale(nowMillis: Long): Boolean =
            nowMillis - fetchedAtMillis >= if (negative) NEGATIVE_TTL_MILLIS else TTL_MILLIS
    }

    internal const val TTL_MILLIS = 24 * 60 * 60 * 1000L
    internal const val NEGATIVE_TTL_MILLIS = 30 * 60 * 1000L

    private val _entries = MutableStateFlow<Map<String, Entry>>(emptyMap())
    val entries: StateFlow<Map<String, Entry>> = _entries.asStateFlow()

    // ------------------------------------------------------------------ 读

    fun get(sessionKey: String, nowMillis: Long = System.currentTimeMillis()): Entry? =
        _entries.value[sessionKey]?.takeIf { !it.isStale(nowMillis) }

    fun titleOf(sessionKey: String, nowMillis: Long = System.currentTimeMillis()): String? =
        get(sessionKey, nowMillis)?.title?.takeIf { it.isNotBlank() }

    fun anchorOf(sessionKey: String, nowMillis: Long = System.currentTimeMillis()): String? =
        get(sessionKey, nowMillis)?.anchorName?.takeIf { it.isNotBlank() }

    fun avatarUrlOf(sessionKey: String, nowMillis: Long = System.currentTimeMillis()): String? =
        get(sessionKey, nowMillis)?.avatarUrl?.takeIf { it.isNotBlank() }

    // ------------------------------------------------------ 收尾落盘时该写什么

    internal fun anchorToPersist(
        sessionKey: String,
        fromStream: String?,
        previous: String?,
        nowMillis: Long = System.currentTimeMillis(),
    ): String? = fromStream?.takeIf { it.isNotBlank() }
        ?: anchorOf(sessionKey, nowMillis)
        ?: previous?.takeIf { it.isNotBlank() }

    internal fun titleToPersist(
        sessionKey: String,
        fromStream: String?,
        previous: String?,
        nowMillis: Long = System.currentTimeMillis(),
    ): String? = fromStream?.takeIf { it.isNotBlank() }
        ?: titleOf(sessionKey, nowMillis)
        ?: previous?.takeIf { it.isNotBlank() }

    // ------------------------------------------------------------------ 写

    fun keyOf(platform: PlatformId, roomId: String): String = "${platform.key}:$roomId"

    fun remember(sessionKey: String, info: RoomInfo, nowMillis: Long = System.currentTimeMillis()) {
        _entries.update { current ->
            val old = current[sessionKey]
            current + (
                sessionKey to Entry(
                    title = info.title?.takeIf { it.isNotBlank() } ?: old?.title,
                    anchorName = info.anchorName?.takeIf { it.isNotBlank() } ?: old?.anchorName,
                    avatarUrl = info.avatarUrl?.takeIf { it.isNotBlank() } ?: old?.avatarUrl,
                    fetchedAtMillis = nowMillis,
                    fromNetwork = true,
                )
            )
        }
    }

    fun restore(persisted: Map<String, Entry>, nowMillis: Long = System.currentTimeMillis()) {
        if (persisted.isEmpty()) return
        val usable = persisted.filterValues { !it.isStale(nowMillis) }
        if (usable.isEmpty()) return
        _entries.update { state ->
            val merged = usable.mapValues { (key, fromDisk) ->
                val current = state[key] ?: return@mapValues fromDisk
                Entry(
                    title = current.title ?: fromDisk.title,
                    anchorName = current.anchorName ?: fromDisk.anchorName,
                    avatarUrl = current.avatarUrl ?: fromDisk.avatarUrl,
                    fetchedAtMillis = current.fetchedAtMillis,
                    fromNetwork = current.fromNetwork || fromDisk.fromNetwork,
                )
            }
            state + merged
        }
        AppLog.i(TAG, "从盘上恢复了 ${usable.size} 个房间的资料")
    }

    fun seedFrom(sessions: List<SessionSummary>, nowMillis: Long = System.currentTimeMillis()) {
        val titles = mutableMapOf<String, String>()
        val anchors = mutableMapOf<String, String>()
        sessions.sortedByDescending { it.startedAtMillis }.forEach { session ->
            val platform = PlatformId.fromKey(session.platformKey) ?: return@forEach
            val key = keyOf(platform, session.roomId)
            val fresh = get(key, nowMillis)
            session.meta?.roomTitle?.takeIf { it.isNotBlank() }?.let {
                if (key !in titles && fresh?.title == null) titles[key] = it
            }
            session.meta?.anchorName?.takeIf { it.isNotBlank() }?.let {
                if (key !in anchors && fresh?.anchorName == null) anchors[key] = it
            }
        }
        val keys = titles.keys + anchors.keys
        if (keys.isEmpty()) return

        _entries.update { current ->
            val additions = keys.associateWith { key ->
                val old = current[key]?.takeIf { !it.isStale(nowMillis) }
                Entry(
                    title = old?.title ?: titles[key],
                    anchorName = old?.anchorName ?: anchors[key],
                    avatarUrl = old?.avatarUrl,
                    fetchedAtMillis = old?.fetchedAtMillis ?: nowMillis,
                    fromNetwork = old?.fromNetwork ?: false,
                )
            }
            current + additions
        }
        AppLog.i(TAG, "从历史录制回填了 ${keys.size} 个房间的资料")
    }

    // ------------------------------------------------------------------ 联网补齐

    suspend fun fetchMissing(
        streamers: List<Streamer>,
        platformOf: (PlatformId) -> LivePlatform? = Platforms::get,
        nowMillis: Long = System.currentTimeMillis(),
        limit: Int = 1,
    ): Int {
        if (limit <= 0) return 0
        val missing = streamers
            .filter { get(it.sessionKey, nowMillis) == null }
            .sortedBy { if (it.enabled) 0 else 1 }
            .take(limit)

        var fetched = 0
        for (streamer in missing) {
            val platform = platformOf(streamer.platform) ?: continue

            val info = try {
                platform.roomInfo(streamer.roomId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w(TAG, "${streamer.label} 取房间资料失败：${e.message}", e)
                null
            }
            fetched++

            remember(streamer.sessionKey, info ?: RoomInfo(), nowMillis)
        }
        return fetched
    }

    private val resolveLocks = ConcurrentHashMap<String, Mutex>()

    suspend fun resolve(
        platformKey: String,
        roomId: String,
        platformOf: (PlatformId) -> LivePlatform? = Platforms::get,
        nowMillis: Long = System.currentTimeMillis(),
    ): Entry? {
        val platformId = PlatformId.fromKey(platformKey) ?: return null
        val sessionKey = keyOf(platformId, roomId)
        val existing = get(sessionKey, nowMillis)
        if (existing != null && (!existing.avatarUrl.isNullOrBlank() || existing.fromNetwork)) {
            return existing
        }

        val platform = platformOf(platformId) ?: return existing
        val mutex = resolveLocks.computeIfAbsent(sessionKey) { Mutex() }
        return mutex.withLock {
            val fresh = get(sessionKey, nowMillis)
            if (fresh != null && (!fresh.avatarUrl.isNullOrBlank() || fresh.fromNetwork)) {
                return@withLock fresh
            }
            val info = try {
                platform.roomInfo(roomId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w(TAG, "按需解析房间资料失败（$sessionKey）：${e.message}")
                null
            }
            if (info != null || fresh == null) {
                remember(sessionKey, info ?: RoomInfo(), nowMillis)
            } else {
                _entries.update { current ->
                    val latest = current[sessionKey] ?: return@update current
                    current + (sessionKey to latest.copy(fromNetwork = true, fetchedAtMillis = nowMillis))
                }
            }
            get(sessionKey, nowMillis)
        }
    }

    // ------------------------------------------------------------------ 维护

    fun forget(sessionKey: String) {
        _entries.update { it - sessionKey }
        resolveLocks.remove(sessionKey)
    }

    internal fun resetForTest() {
        _entries.value = emptyMap()
        resolveLocks.clear()
    }
}
