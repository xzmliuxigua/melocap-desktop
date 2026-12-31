package com.liverec.daemon

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.core.BundledToolPaths
import com.liverec.desktop.core.RoomIdValidator
import com.liverec.desktop.core.SleepGuard
import com.liverec.desktop.core.shouldPreventSleep
import com.liverec.desktop.danmaku.DanmakuClients
import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.danmaku.collapseDuplicateDanmaku
import com.liverec.desktop.danmaku.effectivePriceCoin
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.data.resolveSegmentMillis
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.platform.StreamNotAvailableException
import com.liverec.desktop.recorder.FlvRecorder
import com.liverec.desktop.recorder.LiveFlvRelayHub
import com.liverec.desktop.recorder.RecorderStats
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.recorder.SplitSegmentRequestStatus
import com.liverec.desktop.recorder.buildSegmentSpans
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * 轻后台录制会话托管中心：
 * - 复用 `:core-headless` 的 `FlvRecorder`（严格保留 GOP 切段、dts=0、弹幕解耦、.part 原子 fsync 四大铁律）
 * - 内置 `LiveFlvRelayHub` 本地预览扇出，界面重连后 MultiView 无缝续看
 * - 内置全平台弹幕采集与会话收尾综合 `.ass`（复读折叠 / 样式 / 6档SC / 礼物横幅）+ `.xml` 导出
 * - 断线挂机模式：WS 客户端断开绝不影响 `detached` 会话继续录制
 */
internal class DaemonSessionManager(
    @Volatile var defaultRecordingRoot: File?,
    val recordingRootLocked: Boolean = false,
    @Volatile var defaultFfmpegPath: String = "",
    private val eventSink: (JSONObject) -> Unit,
    private val hasClients: () -> Boolean = { true },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val startLock = Any()
    private val sessions = ConcurrentHashMap<String, ManagedSession>()
    private val activeByRoomKey = ConcurrentHashMap<String, String>()
    private val lockedRootBoundary: File? = defaultRecordingRoot?.takeIf { recordingRootLocked }

    @Volatile
    var preventSleepWhileRecording: Boolean = true

    @Volatile
    var shuttingDown: Boolean = false
        private set

    internal class ManagedSession(
        val sessionId: String,
        val relayKey: String,
        val platform: PlatformId,
        val roomId: String,
        val streamerId: String?,
        val displayName: String?,
        val sessionDir: File,
        val automatic: Boolean,
        val quality: Int,
        val detachOnDisconnect: Boolean,
        val req: StartSessionRequest,
        val startedAtMillis: Long,
    ) {
        val detached = AtomicBoolean(detachOnDisconnect)
        val stopRequested = AtomicBoolean(false)
        val danmakuCount = AtomicLong(0L)
        val lastInfo = AtomicReference<StreamInfo?>(req.initialStream?.toStreamInfo())
        val relayReady = AtomicBoolean(false)
        val relayUrlRef = AtomicReference<String>("")

        @Volatile
        var recorder: FlvRecorder? = null

        @Volatile
        var job: Job? = null

        @Volatile
        var lastStats: RecorderStats = RecorderStats(running = true, startedAtMillis = startedAtMillis)

        fun toSummaryJson(): JSONObject {
            val stats = recorder?.stats?.value ?: lastStats
            val info = lastInfo.get()
            val spans = buildSegmentSpans(recorder?.segmentDurations().orEmpty())
            val relayReadyNow = relayReady.get()
            val relayUrl = relayUrlRef.get().ifBlank {
                if (relayReadyNow) LiveFlvRelayHub.resolveLocalStream(relayKey)?.url.orEmpty() else ""
            }
            return JSONObject()
                .put("sessionId", sessionId)
                .put("sessionDir", sessionDir.absolutePath)
                .put("relayKey", relayKey)
                .put("relayUrl", relayUrl)
                .put("relayReady", relayReadyNow)
                .put("detached", detached.get())
                .put("danmakuCount", danmakuCount.get())
                .put("platform", platform.key)
                .put("roomId", roomId)
                .put("streamerId", streamerId ?: JSONObject.NULL)
                .put("displayName", displayName ?: roomId)
                .put("qualityLabel", info?.qualityLabel ?: req.qualityLabel ?: JSONObject.NULL)
                .put("roomTitle", info?.roomTitle ?: req.roomTitle ?: JSONObject.NULL)
                .put("anchorName", info?.anchorName ?: req.anchorName ?: JSONObject.NULL)
                .put("automatic", automatic)
                .put("running", stats.running)
                .put("startedAtMillis", if (stats.startedAtMillis > 0L) stats.startedAtMillis else startedAtMillis)
                .put("firstTagAtMillis", stats.firstTagAtMillis)
                .put("outputDurationMillis", stats.outputDurationMillis)
                .put("bytesTotal", stats.bytesTotal)
                .put("segmentsOpened", stats.segmentsOpened)
                .put("segmentsFinished", stats.segmentsFinished)
                .put("reconnects", stats.reconnects)
                .put("currentSegmentBytes", stats.currentSegmentBytes)
                .put("kbps", stats.kbps)
                .put("lastError", stats.lastError ?: JSONObject.NULL)
                .put("markerPositionMillis", stats.markerPositionMillis)
                .put("splitPending", recorder?.isSplitPending() ?: stats.splitPending)
                .put("reconnecting", stats.reconnecting)
                .put("reconnectAttempt", stats.reconnectAttempt)
                .put("segments", encodeSegmentSpansJson(spans))
        }
    }

    fun activeCount(): Int = sessions.size

    fun isRoomRecording(platform: PlatformId, roomId: String): Boolean {
        val roomKey = "${platform.key}:$roomId"
        val id = activeByRoomKey[roomKey] ?: return false
        return sessions.containsKey(id)
    }

    fun listSummaries(): JSONArray = JSONArray().apply {
        sessions.values.sortedBy { it.startedAtMillis }.forEach { put(it.toSummaryJson()) }
    }

    fun getSummary(sessionId: String): JSONObject? = sessions[sessionId]?.toSummaryJson()

    /**
     * 校验房间号与落盘目录后启动一条托管录制会话。
     */
    fun startSession(req: StartSessionRequest): Result<JSONObject> {
        if (shuttingDown) {
            return Result.failure(IllegalStateException("后台正在关闭，拒绝新录制任务"))
        }
        val validRoom = RoomIdValidator.validateRoomId(req.roomId)
        if (validRoom is RoomIdValidator.Result.Invalid) {
            return Result.failure(IllegalArgumentException(validRoom.reason))
        }
        val dir = File(req.sessionDir)
        // 安全边界：若后台启动时锁定了根目录，禁止任何请求越界或用客户端 recordingRoot 放大边界
        val allowedRoot = lockedRootBoundary ?: defaultRecordingRoot ?: req.recordingRoot?.takeIf { it.isNotBlank() }?.let(::File)
        if (allowedRoot == null || !RoomIdValidator.isWithinRoot(allowedRoot, dir, allowRoot = false)) {
            return Result.failure(SecurityException("会话目录超出允许的录制根目录边界"))
        }
        val sessionId = req.sessionId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        if (sessionId.length > 128 || sessionId.any { it == '/' || it == '\\' || it < ' ' } || sessionId.contains("..")) {
            return Result.failure(IllegalArgumentException("会话 ID 非法"))
        }

        val managed: ManagedSession
        val job: Job
        synchronized(startLock) {
            if (shuttingDown) {
                return Result.failure(IllegalStateException("后台正在关闭，拒绝新录制任务"))
            }
            if (sessions.containsKey(sessionId)) {
                return Result.failure(IllegalStateException("会话 ID 已存在：$sessionId"))
            }
            val roomKey = "${req.platform.key}:${req.roomId}"
            val existingId = activeByRoomKey[roomKey]
            if (existingId != null && sessions.containsKey(existingId)) {
                return Result.failure(IllegalStateException("房间已在录制中：$roomKey"))
            }

            val now = System.currentTimeMillis()
            managed = ManagedSession(
                sessionId = sessionId,
                relayKey = req.relayKey.ifBlank { sessionId },
                platform = req.platform,
                roomId = req.roomId,
                streamerId = req.streamerId,
                displayName = req.displayName,
                sessionDir = dir,
                automatic = req.automatic,
                quality = req.quality,
                detachOnDisconnect = req.detachOnDisconnect,
                req = req,
                startedAtMillis = now,
            )
            sessions[sessionId] = managed
            activeByRoomKey[roomKey] = sessionId
            job = scope.launch(start = CoroutineStart.LAZY) {
                runManagedSession(managed)
            }
            managed.job = job
        }
        updateSleepGuard()
        job.start()
        broadcast("session_started", managed.toSummaryJson())
        return Result.success(managed.toSummaryJson())
    }

    fun isPathAllowed(candidateRoot: File): Boolean {
        val boundary = lockedRootBoundary ?: return true
        return RoomIdValidator.isWithinRoot(boundary, candidateRoot, allowRoot = true)
    }

    fun stopSession(sessionId: String): Boolean {
        val managed = sessions[sessionId] ?: return false
        managed.stopRequested.set(true)
        managed.recorder?.stop()
        if (managed.recorder == null) {
            managed.job?.cancel()
        }
        return true
    }

    fun stopByRoom(platform: PlatformId, roomId: String): Boolean {
        val id = activeByRoomKey["${platform.key}:$roomId"] ?: return false
        return stopSession(id)
    }

    fun requestSplit(sessionId: String): String? {
        val managed = sessions[sessionId] ?: return null
        val rec = managed.recorder ?: return SplitSegmentRequestStatus.NOT_READY.name
        val submission = rec.requestSegmentSplit()
        return submission.status.name
    }

    fun updateSegmentMinutes(sessionId: String, wireMinutes: Int): Boolean {
        val managed = sessions[sessionId] ?: return false
        val logicalMinutes = DaemonProtocol.parseSegmentMinutesFromWire(wireMinutes)
        managed.recorder?.updateSegmentMillis(resolveSegmentMillis(logicalMinutes))
        return true
    }

    fun detachSession(sessionId: String): Boolean {
        val managed = sessions[sessionId] ?: return false
        managed.detached.set(true)
        broadcast("session_detached", JSONObject().put("sessionId", sessionId))
        return true
    }

    fun detachAll(): Int {
        var count = 0
        sessions.values.forEach { managed ->
            managed.detached.set(true)
            count++
        }
        if (count > 0) {
            broadcast("sessions_detached_all", JSONObject().put("count", count))
        }
        return count
    }

    fun onUiClientDisconnected() {
        // 已标记 detached 的会话绝不停止；非 detached 的会话按需停止（目前默认挂机保活）
        val toStop = sessions.values.filter { !it.detached.get() }
        if (toStop.isNotEmpty()) {
            AppLog.i(TAG, "UI 客户端断开，优雅停止 ${toStop.size} 路未开启挂机保活的会话")
            toStop.forEach { stopSession(it.sessionId) }
        } else if (sessions.isNotEmpty()) {
            AppLog.i(TAG, "UI 客户端断开，${sessions.size} 路挂机会话继续在后台稳定录制")
        }
    }

    suspend fun shutdownAllAndJoin(timeoutMillis: Long = 8_000L) {
        shuttingDown = true
        val active = sessions.values.toList()
        active.forEach { managed ->
            managed.stopRequested.set(true)
            managed.recorder?.stop()
            if (managed.recorder == null) managed.job?.cancel()
        }
        withTimeoutOrNull(timeoutMillis) {
            active.forEach { it.job?.join() }
        }
        LiveFlvRelayHub.shutdown()
        SleepGuard.release()
        scope.cancel()
    }

    fun refreshSleepGuard() = updateSleepGuard()

    private fun updateSleepGuard() {
        SleepGuard.setPreventSleep(shouldPreventSleep(preventSleepWhileRecording, sessions.size))
    }

    private suspend fun runManagedSession(managed: ManagedSession) {
        val dir = managed.sessionDir
        dir.mkdirs()
        val req = managed.req
        val logicalSegMin = DaemonProtocol.parseSegmentMinutesFromWire(req.segmentMinutesWire)
        val initialMeta = SessionMeta(
            platform = managed.platform,
            roomId = managed.roomId,
            startedAtMillis = managed.startedAtMillis,
            roomTitle = req.roomTitle,
            anchorName = req.anchorName,
            displayName = managed.displayName,
            qualityLabel = req.qualityLabel,
            automatic = managed.automatic,
        )
        SessionMetaStore.write(dir, initialMeta)

        val relayChannel = LiveFlvRelayHub.openChannel(managed.relayKey, req.qualityLabel)
        var recorderRef: FlvRecorder? = null
        var mirrorJob: Job? = null
        var danmakuJob: Job? = null
        var cleanEnd = false
        var lastError: String? = null
        val firstStreamUsed = AtomicBoolean(false)

        val resolveStream: suspend () -> StreamInfo = {
            val supplied = req.initialStream?.toStreamInfo()
            val info = if (supplied != null && firstStreamUsed.compareAndSet(false, true)) {
                supplied
            } else if (supplied != null && Platforms.getOrNull(managed.platform) == null) {
                supplied
            } else {
                val live = Platforms.get(managed.platform)
                try {
                    live.resolveStream(managed.roomId, managed.quality.takeIf { it != QUALITY_AUTO })
                } catch (e: CancellationException) {
                    throw e
                } catch (e: StreamNotAvailableException) {
                    // 下播/流不可用绝不能吞掉回退到已过期的 supplied URL
                    throw e
                } catch (e: Exception) {
                    // 仅对无法联网解析的本地回环测试流保留回退
                    if (supplied != null && (supplied.url.startsWith("http://127.0.0.1:") || supplied.url.startsWith("http://localhost:"))) {
                        supplied
                    } else {
                        throw e
                    }
                }
            }
            managed.lastInfo.set(info)
            relayChannel.updateQualityLabel(info.qualityLabel)
            info
        }

        val ffmpegProvider = {
            val configured = req.ffmpegPath?.takeIf { it.isNotBlank() } ?: defaultFfmpegPath
            BundledToolPaths.resolveFfmpegPath(configured)
        }

        try {
            val recorder = FlvRecorder(
                sessionDir = dir,
                resolve = resolveStream,
                segmentMillis = resolveSegmentMillis(logicalSegMin),
                ffmpegBinProvider = ffmpegProvider,
                onStreamFailure = { failed, reason ->
                    runCatching { Platforms.get(managed.platform).reportStreamFailure(managed.roomId, failed.url, reason) }
                },
                onStreamSuccess = { healthy ->
                    runCatching { Platforms.get(managed.platform).reportStreamSuccess(managed.roomId, healthy.url) }
                },
            )
            recorderRef = recorder
            managed.recorder = recorder
            recorder.onRelayTag = { tag, outTs ->
                relayChannel.onTag(tag, outTs)
                if (!managed.relayReady.get() && relayChannel.isReadyForPreview) {
                    val url = LiveFlvRelayHub.resolveLocalStream(managed.relayKey)?.url.orEmpty()
                    if (url.isNotEmpty()) {
                        managed.relayUrlRef.set(url)
                        managed.relayReady.set(true)
                        broadcast("relay_ready", JSONObject().put("sessionId", managed.sessionId).put("relayUrl", url))
                    }
                }
            }
            recorder.onRelayReset = relayChannel::onStreamReset
            recorder.onSegmentClosed = { file, offsetMillis ->
                broadcast(
                    "segment_closed",
                    JSONObject()
                        .put("sessionId", managed.sessionId)
                        .put("sessionDir", dir.absolutePath)
                        .put("fileName", file.name)
                        .put("filePath", file.absolutePath)
                        .put("offsetMillis", offsetMillis),
                )
            }

            if (managed.stopRequested.get()) {
                recorder.stop()
            }

            mirrorJob = scope.launch {
                var lastPushNanos = 0L
                recorder.stats.collect { stats ->
                    val prev = managed.lastStats
                    managed.lastStats = stats
                    val nowNanos = System.nanoTime()
                    val structuralChange = prev.running != stats.running ||
                        prev.splitPending != stats.splitPending ||
                        prev.segmentsFinished != stats.segmentsFinished ||
                        prev.segmentsOpened != stats.segmentsOpened ||
                        prev.reconnecting != stats.reconnecting ||
                        prev.reconnectAttempt != stats.reconnectAttempt ||
                        prev.lastError != stats.lastError
                    if (hasClients() && (structuralChange || nowNanos - lastPushNanos >= 250_000_000L)) {
                        lastPushNanos = nowNanos
                        broadcast("stats", managed.toSummaryJson())
                    }
                }
            }

            if (req.recordDanmaku && req.enableDanmakuClient) {
                danmakuJob = scope.launch {
                    collectDanmaku(managed, recorder, dir, req)
                }
            }

            recorder.run()
            cleanEnd = true
        } catch (e: CancellationException) {
            cleanEnd = managed.stopRequested.get()
        } catch (e: Exception) {
            lastError = e.message ?: e.javaClass.simpleName
            AppLog.e(TAG, "后台录制会话失败 [${managed.platform.key}:${managed.roomId}]：$lastError", e)
        } finally {
            runCatching { recorderRef?.onRelayTag = null }
            runCatching { recorderRef?.onRelayReset = null }
            runCatching { relayChannel.close() }
            withContext(NonCancellable + Dispatchers.IO) {
                mirrorJob?.cancel()
                danmakuJob?.cancel()
                if (danmakuJob != null) {
                    withTimeoutOrNull(3_000L) { danmakuJob.join() }
                }
                val stats = recorderRef?.stats?.value ?: managed.lastStats
                val info = managed.lastInfo.get()
                val segments = RecordingStorage.segments(dir)
                val spans = buildSegmentSpans(recorderRef?.segmentDurations().orEmpty())
                // 数据契约铁律：segments[].name + maxOutputTs 差值时长
                val finalMeta = initialMeta.copy(
                    endedAtMillis = System.currentTimeMillis(),
                    segmentCount = segments.size,
                    totalBytes = segments.sumOf { it.length() },
                    firstTagAtMillis = stats.firstTagAtMillis,
                    videoDurationMillis = stats.outputDurationMillis,
                    roomTitle = info?.roomTitle ?: initialMeta.roomTitle,
                    anchorName = info?.anchorName ?: initialMeta.anchorName,
                    qualityLabel = info?.qualityLabel ?: initialMeta.qualityLabel,
                    cleanEnd = cleanEnd,
                    segments = spans,
                )
                SessionMetaStore.write(dir, finalMeta)
                exportDanmakuArtifacts(dir, finalMeta, req)

                val endedSummary = managed.toSummaryJson()
                    .put("running", false)
                    .put("cleanEnd", cleanEnd)
                    .put("lastError", lastError ?: stats.lastError ?: JSONObject.NULL)
                sessions.remove(managed.sessionId)
                activeByRoomKey.remove("${managed.platform.key}:${managed.roomId}", managed.sessionId)
                updateSleepGuard()
                broadcast("session_ended", endedSummary)
            }
        }
    }

    private suspend fun collectDanmaku(
        managed: ManagedSession,
        recorder: FlvRecorder,
        sessionDir: File,
        req: StartSessionRequest,
    ) {
        recorder.stats.first { it.firstTagAtMillis > 0L }
        val client = DanmakuClients.create(managed.platform) { recorder.currentOutputDurationMillis() } ?: return
        val store = DanmakuStore.open(sessionDir)
        try {
            client.run(managed.roomId) { item ->
                if (item.kind == DanmakuKind.GIFT) {
                    if (!req.recordDanmakuGift) return@run
                    if (req.minGiftPriceRmb > 0 && item.price != DanmakuItem.PRICE_UNKNOWN &&
                        item.effectivePriceCoin() < req.minGiftPriceRmb.toLong() * 1000L
                    ) return@run
                }
                if (item.kind == DanmakuKind.SUPER_CHAT && !req.recordDanmakuSuperChat) return@run
                store.append(item)
                store.syncIfDue()
                managed.danmakuCount.incrementAndGet()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "后台弹幕采集结束 [${managed.platform.key}:${managed.roomId}]：${e.message}")
        } finally {
            store.finish()
        }
    }

    private fun exportDanmakuArtifacts(dir: File, finalMeta: SessionMeta, req: StartSessionRequest) {
        runCatching {
            if (!DanmakuStore.hasDanmaku(dir)) return
            val rawItems = DanmakuStore.read(dir)
            if (rawItems.isEmpty()) return
            val items = if (req.filterDuplicateDanmaku) collapseDuplicateDanmaku(rawItems) else rawItems
            val style: DanmakuStyleConfig = req.danmakuStyle.sanitized()
            val assText = DanmakuExport.toCombinedAss(
                items = items,
                width = 1920,
                height = 1080,
                title = finalMeta.roomTitle ?: finalMeta.label,
                style = style,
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
            AppLog.i(TAG, "后台已导出综合 danmaku.ass 与 danmaku.xml：${dir.name}（${items.size} 条）")
        }.onFailure { e ->
            AppLog.w(TAG, "后台导出弹幕字幕失败：${e.message}", e)
        }
    }

    private fun broadcast(type: String, payload: JSONObject) {
        runCatching {
            eventSink(JSONObject().put("event", type).put("data", payload))
        }
    }

    private fun Platforms.getOrNull(platform: PlatformId) = runCatching { get(platform) }.getOrNull()

    companion object {
        private const val TAG = "DaemonSessionManager"
    }
}
