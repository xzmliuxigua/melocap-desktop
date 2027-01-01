package com.liverec.daemon

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.RoomIdValidator
import com.liverec.desktop.data.Credentials
import com.liverec.desktop.data.LiveTriggerMode
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.MonitorStore
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.data.effectiveRecordDanmaku
import com.liverec.desktop.data.effectiveSegmentMinutes
import com.liverec.desktop.data.effectiveSwitch
import com.liverec.desktop.monitor.MonitorEngine
import com.liverec.desktop.monitor.RecordingDriver
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.monitor.RoomStatus
import com.liverec.desktop.platform.LivePlatform
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.recorder.RecordingStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files

/**
 * 无界面后台盯开播服务：
 * - 直接复用 `:core-headless` 的 [MonitorEngine] 与全平台取流能力；
 * - 使用独立后台临时 `MonitorStore` 文件（绝不覆写桌面端 `~/.liverec/monitor.json`）；
 * - 通过纯内存 [DaemonCookieVault] 注入登录态，`GET` 脱敏成 `"***"`，`PUT` 收到 `"***"` 保留旧值；
 * - 桌面端重开接管时调用 [disarm] 立即停盯开播并清空内存敏感 Cookie。
 */
internal class DaemonMonitorService(
    private val sessionManager: DaemonSessionManager,
    private val onStatusChanged: (JSONObject) -> Unit,
    private val storeFile: File = Files.createTempFile("melocap-daemon-monitor-", ".json").toFile().apply {
        deleteOnExit()
    },
    private val platformOf: (PlatformId) -> LivePlatform? = Platforms::get,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val daemonStore = MonitorStore(storeFile)

    @Volatile
    private var config = DaemonMonitorConfigState(
        recordingRootPath = sessionManager.defaultRecordingRoot?.absolutePath ?: MonitorConfig.defaultRecordingRoot(),
        ffmpegPath = sessionManager.defaultFfmpegPath,
    )

    private val _statuses = MutableStateFlow<Map<String, RoomStatus>>(emptyMap())
    val statuses: StateFlow<Map<String, RoomStatus>> = _statuses.asStateFlow()

    @Volatile
    private var engine: MonitorEngine? = null

    @Volatile
    private var engineJob: Job? = null

    @Volatile
    private var engineDisarmedFlag: java.util.concurrent.atomic.AtomicBoolean? = null

    @Volatile
    private var statusCollectJob: Job? = null

    init {
        Credentials.inMemoryOverrideProvider = { platform -> DaemonCookieVault.cookieFor(platform) }
    }

    fun isRunning(): Boolean = engine?.running?.value == true

    fun monitoredRoomCount(): Int =
        config.streamers.count { it.enabled && it.liveMode == LiveTriggerMode.FULL_RECORD }

    fun currentConfigJson(): JSONObject = config.toJson(DaemonCookieVault.maskedSnapshot())

    /**
     * 校验并应用盯开播配置与关注名单（含 Cookie 脱敏合并与房间号严格校验）。
     */
    fun applyConfigJson(body: JSONObject): Result<JSONObject> {
        val prev = config
        val clearCookies = body.optBoolean("clearCookies", false)

        val parsedStreamers = if (body.has("streamers")) {
            val arr = body.optJSONArray("streamers") ?: return Result.failure(IllegalArgumentException("streamers 必须是数组"))
            val list = ArrayList<Streamer>(arr.length())
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val streamer = DaemonMonitorConfigState.decodeStreamer(item)
                    ?: return Result.failure(IllegalArgumentException("第 $i 项关注主播字段无效"))
                val check = RoomIdValidator.validateRoomId(streamer.roomId)
                if (check is RoomIdValidator.Result.Invalid) {
                    return Result.failure(IllegalArgumentException("房间号无效（${streamer.roomId}）：${check.reason}"))
                }
                list += streamer
            }
            list
        } else {
            prev.streamers
        }

        val incomingCookies = if (body.has("cookies")) {
            val cObj = body.optJSONObject("cookies")
            if (cObj != null) {
                buildMap<String, String> {
                    val keys = cObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        put(k, cObj.optString(k, ""))
                    }
                }
            } else null
        } else null

        DaemonCookieVault.applyUpdate(incomingCookies, clearCookies)

        val rawSeg = if (body.has("segmentMinutes")) body.optInt("segmentMinutes", prev.segmentMinutesWire) else prev.segmentMinutesWire
        val normalizedSegWire = DaemonProtocol.normalizeSegmentMinutesForWire(rawSeg)
        val rootPath = if (body.has("recordingRootPath")) {
            body.optString("recordingRootPath", prev.recordingRootPath).ifBlank { prev.recordingRootPath }
        } else prev.recordingRootPath
        if (rootPath.isNotBlank() && !sessionManager.isPathAllowed(File(rootPath))) {
            return Result.failure(SecurityException("recordingRootPath 超出轻后台允许的根目录边界"))
        }
        val ffmpegPath = if (body.has("ffmpegPath")) {
            body.optString("ffmpegPath", prev.ffmpegPath)
        } else prev.ffmpegPath
        val preventSleep = if (body.has("preventSleepWhileRecording")) {
            body.optBoolean("preventSleepWhileRecording", prev.preventSleepWhileRecording)
        } else prev.preventSleepWhileRecording

        val updated = prev.copy(
            monitoringEnabled = if (body.has("monitoringEnabled")) body.optBoolean("monitoringEnabled", prev.monitoringEnabled) else prev.monitoringEnabled,
            pollIntervalSeconds = if (body.has("pollIntervalSeconds")) {
                body.optInt("pollIntervalSeconds", prev.pollIntervalSeconds)
                    .coerceIn(MonitorConfig.MIN_POLL_SECONDS, MonitorConfig.MAX_POLL_SECONDS)
            } else prev.pollIntervalSeconds,
            maxConcurrentRecordings = if (body.has("maxConcurrentRecordings")) {
                body.optInt("maxConcurrentRecordings", prev.maxConcurrentRecordings)
                    .coerceIn(0, MonitorConfig.MAX_CONCURRENT_LIMIT)
            } else prev.maxConcurrentRecordings,
            segmentMinutesWire = normalizedSegWire,
            recordDanmaku = if (body.has("recordDanmaku")) body.optBoolean("recordDanmaku", prev.recordDanmaku) else prev.recordDanmaku,
            recordDanmakuGift = if (body.has("recordDanmakuGift")) body.optBoolean("recordDanmakuGift", prev.recordDanmakuGift) else prev.recordDanmakuGift,
            minGiftPriceRmb = if (body.has("minGiftPriceRmb")) body.optInt("minGiftPriceRmb", prev.minGiftPriceRmb).coerceAtLeast(0) else prev.minGiftPriceRmb,
            recordDanmakuSuperChat = if (body.has("recordDanmakuSuperChat")) body.optBoolean("recordDanmakuSuperChat", prev.recordDanmakuSuperChat) else prev.recordDanmakuSuperChat,
            filterDuplicateDanmaku = if (body.has("filterDuplicateDanmaku")) body.optBoolean("filterDuplicateDanmaku", prev.filterDuplicateDanmaku) else prev.filterDuplicateDanmaku,
            preventSleepWhileRecording = preventSleep,
            recordingRootPath = rootPath,
            sessionDirNameTemplate = if (body.has("sessionDirNameTemplate")) {
                body.optString("sessionDirNameTemplate", prev.sessionDirNameTemplate).ifBlank { prev.sessionDirNameTemplate }
            } else prev.sessionDirNameTemplate,
            ffmpegPath = ffmpegPath,
            danmakuStyle = DaemonMonitorConfigState.decodeDanmakuStyle(body.optJSONObject("danmakuStyle"), prev.danmakuStyle),
            danmakuFilter = DaemonMonitorConfigState.decodeDanmakuFilter(body.optJSONObject("danmakuFilter"), prev.danmakuFilter),
            streamers = parsedStreamers,
        )

        synchronized(lock) {
            config = updated
            if (updated.recordingRootPath.isNotBlank()) {
                val rootDir = File(updated.recordingRootPath)
                sessionManager.defaultRecordingRoot = rootDir
                RecordingStorage.setRootDirectory(rootDir)
            }
            sessionManager.defaultFfmpegPath = updated.ffmpegPath
            sessionManager.preventSleepWhileRecording = updated.preventSleepWhileRecording
            sessionManager.refreshSleepGuard()

            val logicalGlobalSeg = DaemonProtocol.parseSegmentMinutesFromWire(updated.segmentMinutesWire)
            daemonStore.updateConfig { cur ->
                cur.copy(
                    monitoringEnabled = updated.monitoringEnabled,
                    pollIntervalSeconds = updated.pollIntervalSeconds,
                    maxConcurrentRecordings = updated.maxConcurrentRecordings,
                    segmentMinutes = logicalGlobalSeg,
                    recordDanmaku = updated.recordDanmaku,
                    recordDanmakuGift = updated.recordDanmakuGift,
                    minGiftPriceRmb = updated.minGiftPriceRmb,
                    recordDanmakuSuperChat = updated.recordDanmakuSuperChat,
                    filterDuplicateDanmaku = updated.filterDuplicateDanmaku,
                    preventSleepWhileRecording = updated.preventSleepWhileRecording,
                    recordingRootPath = updated.recordingRootPath,
                    sessionDirNameTemplate = updated.sessionDirNameTemplate,
                    ffmpegPath = updated.ffmpegPath,
                    danmakuStyle = updated.danmakuStyle,
                    danmakuFilter = updated.danmakuFilter,
                )
            }
            daemonStore.updateStreamers {
                updated.streamers.filter { it.liveMode == LiveTriggerMode.FULL_RECORD }
            }
            reconcileEngineLocked(updated)
        }

        val snapshot = updated.toJson(DaemonCookieVault.maskedSnapshot())
        onStatusChanged(currentStatusJson())
        return Result.success(snapshot)
    }

    /**
     * 桌面端重开接管时调用：立即停止后台盯开播并彻底清除内存中残留的敏感 Cookie。
     */
    fun disarm(): JSONObject {
        synchronized(lock) {
            stopEngineLocked()
            config = config.copy(monitoringEnabled = false)
            daemonStore.updateConfig { it.copy(monitoringEnabled = false) }
            DaemonCookieVault.clearAll()
        }
        AppLog.i(TAG, "已解除后台盯开播并清空内存敏感 Cookie")
        val status = currentStatusJson()
        onStatusChanged(status)
        return status
    }

    fun checkNow(streamerId: String? = null): Boolean {
        val currentEngine = engine ?: return false
        if (streamerId.isNullOrBlank()) {
            config.streamers.filter { it.enabled && it.liveMode == LiveTriggerMode.FULL_RECORD }.forEach {
                currentEngine.checkNow(it.id)
            }
        } else {
            currentEngine.checkNow(streamerId)
        }
        return true
    }

    fun currentStatusJson(): JSONObject {
        val statusArr = JSONArray()
        _statuses.value.values.forEach { st ->
            statusArr.put(
                JSONObject()
                    .put("streamerId", st.streamerId)
                    .put("phase", st.phase.name)
                    .put("note", st.note ?: JSONObject.NULL)
                    .put("lastError", st.lastError ?: JSONObject.NULL)
                    .put("lastCheckAtMillis", st.lastCheckAtMillis)
                    .put("nextCheckAtMillis", st.nextCheckAtMillis)
                    .put("consecutiveFailures", st.consecutiveFailures),
            )
        }
        return JSONObject()
            .put("running", isRunning())
            .put("monitoringEnabled", config.monitoringEnabled)
            .put("streamerCount", config.streamers.count { it.enabled && it.liveMode == LiveTriggerMode.FULL_RECORD })
            .put("hasCookies", DaemonCookieVault.hasAny())
            .put("statuses", statusArr)
    }

    fun shutdown() {
        synchronized(lock) {
            stopEngineLocked()
            DaemonCookieVault.clearAll()
        }
        scope.cancel()
        runCatching { storeFile.delete() }
    }

    private fun reconcileEngineLocked(cfg: DaemonMonitorConfigState) {
        val eligible = cfg.streamers.any { it.enabled && it.liveMode == LiveTriggerMode.FULL_RECORD }
        if (!cfg.monitoringEnabled || !eligible) {
            stopEngineLocked()
            return
        }
        if (engine != null) return

        val disarmedFlag = java.util.concurrent.atomic.AtomicBoolean(false)
        val driver = object : RecordingDriver {
            override val activeCount: Int get() = sessionManager.activeCount()

            override val canRecord: Boolean get() = !sessionManager.shuttingDown && !disarmedFlag.get()

            override fun isRecording(sessionKey: String): Boolean {
                val idx = sessionKey.indexOf(':')
                if (idx <= 0) return false
                val platform = PlatformId.fromKey(sessionKey.substring(0, idx)) ?: return false
                return sessionManager.isRoomRecording(platform, sessionKey.substring(idx + 1))
            }

            override suspend fun record(streamer: Streamer) {
                if (disarmedFlag.get() || sessionManager.shuttingDown) return
                val cfgNow = config
                val platform = platformOf(streamer.platform) ?: Platforms.get(streamer.platform)
                val roomId = platform.normalizeRoomId(streamer.roomId) ?: streamer.roomId
                val rootDir = File(cfgNow.recordingRootPath)
                val dir = RecordingStorage.newSessionDir(
                    platform = streamer.platform,
                    roomId = roomId,
                    streamerName = streamer.displayName,
                    rootDir = rootDir,
                    roomTitle = RoomDirectory.titleOf(streamer.sessionKey),
                    qualityLabel = null,
                    nameTemplate = cfgNow.sessionDirNameTemplate,
                )
                val globalLogicalSeg = DaemonProtocol.parseSegmentMinutesFromWire(cfgNow.segmentMinutesWire)
                val effSeg = effectiveSegmentMinutes(streamer.segmentMinutes, globalLogicalSeg)
                val req = StartSessionRequest(
                    sessionId = null,
                    relayKey = streamer.sessionKey,
                    platform = streamer.platform,
                    roomId = roomId,
                    streamerId = streamer.id,
                    displayName = streamer.displayName,
                    sessionDir = dir.absolutePath,
                    quality = streamer.quality,
                    qualityLabel = null,
                    roomTitle = RoomDirectory.titleOf(streamer.sessionKey),
                    anchorName = RoomDirectory.anchorOf(streamer.sessionKey),
                    automatic = true,
                    segmentMinutesWire = DaemonProtocol.normalizeSegmentMinutesForWire(effSeg),
                    recordDanmaku = effectiveRecordDanmaku(streamer.recordDanmaku, cfgNow.recordDanmaku),
                    recordDanmakuGift = effectiveSwitch(streamer.recordDanmakuGift, cfgNow.recordDanmakuGift),
                    minGiftPriceRmb = cfgNow.minGiftPriceRmb,
                    recordDanmakuSuperChat = effectiveSwitch(streamer.recordDanmakuSuperChat, cfgNow.recordDanmakuSuperChat),
                    filterDuplicateDanmaku = cfgNow.filterDuplicateDanmaku,
                    danmakuStyle = cfgNow.danmakuStyle,
                    danmakuFilter = cfgNow.danmakuFilter,
                    ffmpegPath = cfgNow.ffmpegPath.ifBlank { null },
                    detachOnDisconnect = true,
                    initialStream = null,
                    recordingRoot = rootDir.absolutePath,
                    enableDanmakuClient = true,
                )
                val started = sessionManager.startSession(req)
                if (started.isSuccess) {
                    val sessionId = started.getOrThrow().optString("sessionId")
                    while (sessionManager.getSummary(sessionId) != null) {
                        delay(500L)
                    }
                }
            }

            override fun stop(sessionKey: String) {
                // 桌面端接管 disarm 时仅停调度循环，绝不误杀已在录会话！
                if (disarmedFlag.get()) return
                val idx = sessionKey.indexOf(':')
                if (idx <= 0) return
                val platform = PlatformId.fromKey(sessionKey.substring(0, idx)) ?: return
                sessionManager.stopByRoom(platform, sessionKey.substring(idx + 1))
            }
        }

        val newEngine = MonitorEngine(
            store = daemonStore,
            driver = driver,
            platformOf = platformOf,
        )
        engineDisarmedFlag = disarmedFlag
        engine = newEngine
        statusCollectJob = scope.launch {
            newEngine.statuses.collect { map ->
                _statuses.value = map
                onStatusChanged(currentStatusJson())
            }
        }
        engineJob = scope.launch {
            AppLog.i(TAG, "轻后台盯开播引擎已启动：间隔=${cfg.pollIntervalSeconds}s，并发=${cfg.maxConcurrentRecordings}")
            newEngine.run()
        }
    }

    private fun stopEngineLocked() {
        engineDisarmedFlag?.set(true)
        engineDisarmedFlag = null
        val job = engineJob
        engineJob = null
        engine = null
        statusCollectJob?.cancel()
        statusCollectJob = null
        job?.cancel()
    }

    companion object {
        private const val TAG = "DaemonMonitorService"
    }
}
