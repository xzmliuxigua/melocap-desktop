package com.liverec.desktop.recorder

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.SEGMENT_NEVER
import com.liverec.desktop.data.sanitizeSegmentMinutes
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * 连向轻后台 `:daemon-headless` 的 [RecordingBackend] 代理实现。
 * 支持「新开录会话」与「重启界面后附着既有会话」两种模式。
 */
class DaemonRecordingBackend private constructor(
    private val connection: DaemonConnection,
    val relayKey: String,
    initialSessionId: String?,
    private val startPayload: JSONObject?,
    initialSummary: RemoteSessionSummary?,
) : RecordingBackend {

    companion object {
        private const val TAG = "DaemonBackend"

        fun forNewSession(
            connection: DaemonConnection,
            sessionId: String,
            relayKey: String,
            platform: PlatformId,
            roomId: String,
            streamerId: String?,
            displayName: String?,
            sessionDir: File,
            quality: Int,
            qualityLabel: String?,
            roomTitle: String?,
            anchorName: String?,
            automatic: Boolean,
            segmentMinutes: Int,
            recordDanmaku: Boolean,
            recordDanmakuGift: Boolean,
            minGiftPriceRmb: Int,
            recordDanmakuSuperChat: Boolean,
            filterDuplicateDanmaku: Boolean,
            danmakuStyle: DanmakuStyleConfig,
            danmakuFilter: DanmakuFilterConfig,
            ffmpegPath: String?,
            recordingRoot: File,
            initialStream: StreamInfo?,
        ): DaemonRecordingBackend {
            // 数据契约铁律：SEGMENT_NEVER (-2) 下发后台前归一化为 0
            val wireSeg = if (segmentMinutes == SEGMENT_NEVER || segmentMinutes <= 0) 0 else sanitizeSegmentMinutes(segmentMinutes)
            val payload = JSONObject()
                .put("sessionId", sessionId)
                .put("relayKey", relayKey)
                .put("platform", platform.key)
                .put("roomId", roomId)
                .put("sessionDir", sessionDir.absolutePath)
                .put("recordingRoot", recordingRoot.absolutePath)
                .put("quality", quality)
                .put("automatic", automatic)
                .put("segmentMinutes", wireSeg)
                .put("recordDanmaku", recordDanmaku)
                .put("recordDanmakuGift", recordDanmakuGift)
                .put("minGiftPriceRmb", minGiftPriceRmb)
                .put("recordDanmakuSuperChat", recordDanmakuSuperChat)
                .put("filterDuplicateDanmaku", filterDuplicateDanmaku)
                .put("detachOnDisconnect", true)
                .put("enableDanmakuClient", true)
                .put("danmakuStyle", encodeDanmakuStyle(danmakuStyle))
                .put("danmakuFilter", JSONObject().also { com.liverec.desktop.data.ConfigCodec.encodeDanmakuFilter(it, danmakuFilter) }.optJSONObject("danmakuFilter") ?: JSONObject())
                .apply {
                    streamerId?.let { put("streamerId", it) }
                    displayName?.let { put("displayName", it) }
                    qualityLabel?.let { put("qualityLabel", it) }
                    roomTitle?.let { put("roomTitle", it) }
                    anchorName?.let { put("anchorName", it) }
                    ffmpegPath?.takeIf { it.isNotBlank() }?.let { put("ffmpegPath", it) }
                    if (initialStream != null) {
                        put(
                            "initialStream",
                            JSONObject()
                                .put("url", initialStream.url)
                                .put("format", initialStream.format.name)
                                .put(
                                    "headers",
                                    JSONObject().apply {
                                        initialStream.headers.forEach { (k, v) ->
                                            if (!k.equals("Cookie", ignoreCase = true)) put(k, v)
                                        }
                                    },
                                )
                                .apply {
                                    initialStream.qualityLabel?.let { put("qualityLabel", it) }
                                    initialStream.roomTitle?.let { put("roomTitle", it) }
                                    initialStream.anchorName?.let { put("anchorName", it) }
                                },
                        )
                    }
                }
            return DaemonRecordingBackend(
                connection = connection,
                relayKey = relayKey,
                initialSessionId = sessionId,
                startPayload = payload,
                initialSummary = null,
            )
        }

        fun forAttachedSession(
            connection: DaemonConnection,
            summary: RemoteSessionSummary,
        ): DaemonRecordingBackend = DaemonRecordingBackend(
            connection = connection,
            relayKey = summary.relayKey.ifBlank { summary.sessionId },
            initialSessionId = summary.sessionId,
            startPayload = null,
            initialSummary = summary,
        )

        internal fun encodeDanmakuStyle(style: DanmakuStyleConfig): JSONObject {
            val s = style.sanitized()
            return JSONObject()
                .put("fontScale", s.fontScale.toDouble())
                .put("opacity", s.opacity.toDouble())
                .put("areaRatio", s.areaRatio.toDouble())
                .put("speedFactor", s.speedFactor.toDouble())
                .put("showNormal", s.showNormal)
                .put("showSuperChat", s.showSuperChat)
                .put("offsetMillis", s.offsetMillis)
                .apply {
                    s.superChatPosX?.let { put("superChatPosX", it.toDouble()) }
                    s.superChatPosY?.let { put("superChatPosY", it.toDouble()) }
                    s.superChatScale?.let { put("superChatScale", it.toDouble()) }
                }
        }
    }

    @Volatile
    var sessionId: String? = initialSessionId
        private set

    override val supportsDetach: Boolean = true

    override val relayUrl: String?
        get() = relayStreamRef.get()?.url

    private val _stats = MutableStateFlow(initialSummary?.toRecorderStats() ?: RecorderStats())
    override val stats: StateFlow<RecorderStats> = _stats.asStateFlow()

    @Volatile
    override var onSegmentClosed: ((File, Long) -> Unit)? = null

    @Volatile
    override var onFinishing: (() -> Unit)? = null

    private val relayStreamRef = AtomicReference<StreamInfo?>(
        initialSummary?.takeIf { it.relayReady && it.relayUrl.isNotBlank() }?.let {
            StreamInfo(it.relayUrl, StreamFormat.FLV, qualityLabel = it.qualityLabel)
        },
    )
    private val relayProvider: () -> StreamInfo? = { relayStreamRef.get() }
    @Volatile
    private var spans: List<Pair<String, Long>> = initialSummary?.segments?.map { it.name to it.durationMillis }.orEmpty()
    private val timelineMs = AtomicLong(initialSummary?.markerPositionMillis ?: 0L)
    private val outputDurMs = AtomicLong(initialSummary?.outputDurationMillis ?: 0L)
    private val splitPendingFlag = AtomicBoolean(initialSummary?.splitPending ?: false)
    private val detachedFlag = AtomicBoolean(false)
    private val stopSentFlag = AtomicBoolean(false)
    private val finishedInvoked = AtomicBoolean(false)
    private val wsRef = AtomicReference<WebSocket?>(null)
    private val reconnectingFlag = AtomicBoolean(false)
    private val wsWorker = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    private val sessionDone = CompletableDeferred<Unit>()
    private val pendingSplitRef = AtomicReference<CompletableDeferred<SplitSegmentOutcome>?>(null)

    @Volatile
    var lastRoomTitle: String? = initialSummary?.roomTitle
        private set

    @Volatile
    var lastAnchorName: String? = initialSummary?.anchorName
        private set

    @Volatile
    var lastQualityLabel: String? = initialSummary?.qualityLabel
        private set

    val isDetached: Boolean get() = detachedFlag.get()

    override fun currentTimelineMillis(): Long = timelineMs.get()
    override fun currentOutputDurationMillis(): Long = outputDurMs.get()
    override fun isSplitPending(): Boolean = splitPendingFlag.get()
    override fun segmentDurations(): List<Pair<String, Long>> = spans

    override fun updateSegmentMillis(newSegmentMillis: Long) {
        val id = sessionId ?: return
        val wireMinutes = if (newSegmentMillis <= 0L || newSegmentMillis == Long.MAX_VALUE) {
            0
        } else {
            (newSegmentMillis / 60_000L).toInt().coerceAtLeast(1)
        }
        DaemonRuntime.updateSessionSegment(connection, id, wireMinutes)
    }

    override fun requestSegmentSplit(): SplitSegmentSubmission {
        val id = sessionId ?: return SplitSegmentSubmission(SplitSegmentRequestStatus.NOT_RECORDING)
        val statusStr = DaemonRuntime.splitSession(connection, id)
            ?: return SplitSegmentSubmission(SplitSegmentRequestStatus.NOT_RECORDING)
        val status = runCatching { SplitSegmentRequestStatus.valueOf(statusStr) }
            .getOrDefault(SplitSegmentRequestStatus.NOT_RECORDING)
        if (status == SplitSegmentRequestStatus.QUEUED) {
            splitPendingFlag.set(true)
            val d = CompletableDeferred<SplitSegmentOutcome>()
            pendingSplitRef.set(d)
            return SplitSegmentSubmission(status, d)
        }
        return SplitSegmentSubmission(status)
    }

    override fun cancelPendingSplitAsTimedOut(expected: CompletableDeferred<SplitSegmentOutcome>): Boolean {
        if (pendingSplitRef.compareAndSet(expected, null)) {
            splitPendingFlag.set(false)
            expected.complete(SplitSegmentOutcome.TimedOut)
            return true
        }
        return false
    }

    override fun markDetached() {
        detachedFlag.set(true)
        sessionId?.let { id -> runCatching { DaemonRuntime.detachSession(connection, id) } }
        sessionDone.complete(Unit)
    }

    /** 已通过 `/v1/detach-all` 批量通知后台后仅置本地挂机标记，避免重复发起 N 次 HTTP 请求。 */
    fun markDetachedLocalOnly() {
        detachedFlag.set(true)
        sessionDone.complete(Unit)
    }

    override suspend fun run() {
        LiveFlvRelayHub.registerExternalRelay(relayKey, relayProvider)
        try {
            if (detachedFlag.get()) return
            val ws = connectWebSocket()
            wsRef.set(ws)

            if (startPayload != null) {
                if (detachedFlag.get()) return
                val started = DaemonRuntime.startSession(connection, startPayload)
                if (started.isFailure) {
                    throw started.exceptionOrNull() ?: IllegalStateException("轻后台开录失败")
                }
                val summary = started.getOrThrow()
                sessionId = summary.sessionId
                applySummary(summary)
            }

            sessionDone.await()
        } finally {
            LiveFlvRelayHub.unregisterExternalRelay(relayKey, relayProvider)
            runCatching { wsRef.getAndSet(null)?.close(1000, "done") }
            wsWorker.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            if (!detachedFlag.get() && finishedInvoked.compareAndSet(false, true)) {
                runCatching { onFinishing?.invoke() }
            }
            pendingSplitRef.getAndSet(null)?.complete(SplitSegmentOutcome.Cancelled)
        }
    }

    override fun stop() {
        if (detachedFlag.get()) {
            AppLog.i(TAG, "会话已移交后台挂机，忽略停录请求：$sessionId")
            return
        }
        if (!stopSentFlag.compareAndSet(false, true)) return
        val id = sessionId ?: return
        DaemonRuntime.stopSession(connection, id)
    }

    private fun connectWebSocket(): WebSocket {
        val req = Request.Builder()
            .url(connection.wsUrl)
            .header(DaemonRuntime.TOKEN_HEADER, connection.token)
            .build()
        return DaemonRuntime.wsClient.newWebSocket(
            req,
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    runCatching { handleWsMessage(JSONObject(text)) }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    handleWsDisconnect("连接中断：${t.message}")
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    handleWsDisconnect("连接关闭：$code $reason")
                }
            },
        )
    }

    private fun handleWsDisconnect(reason: String) {
        if (detachedFlag.get() || sessionDone.isCompleted) return
        if (!reconnectingFlag.compareAndSet(false, true)) return
        kotlinx.coroutines.CoroutineScope(wsWorker.coroutineContext).let { scope ->
            scope.launch {
                try {
                    var backoffMs = 500L
                    while (!detachedFlag.get() && !sessionDone.isCompleted) {
                        AppLog.w(TAG, "轻后台 WS $reason，核查会话并尝试重连…")
                        val id = sessionId
                        if (id != null) {
                            val list = DaemonRuntime.querySessions(connection)
                            if (list != null && list.none { it.sessionId == id }) {
                                sessionDone.complete(Unit)
                                return@launch
                            }
                            if (list != null) {
                                list.firstOrNull { it.sessionId == id }?.let(::applySummary)
                                val nextWs = connectWebSocket()
                                wsRef.getAndSet(nextWs)?.let { old -> runCatching { old.cancel() } }
                                return@launch
                            }
                        }
                        kotlinx.coroutines.delay(backoffMs)
                        backoffMs = (backoffMs * 2L).coerceAtMost(5_000L)
                    }
                } finally {
                    reconnectingFlag.set(false)
                }
            }
        }
    }

    private fun handleWsMessage(obj: JSONObject) {
        val targetId = sessionId
        when (obj.optString("event")) {
            "snapshot" -> {
                val arr = obj.optJSONArray("sessions") ?: return
                if (targetId == null) return
                var found = false
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    if (item.optString("sessionId") == targetId) {
                        applySummary(RemoteSessionSummary.fromJson(item))
                        found = true
                        break
                    }
                }
                if (!found && startPayload == null) {
                    sessionDone.complete(Unit)
                }
            }
            "stats" -> {
                val data = obj.optJSONObject("data") ?: return
                if (data.optString("sessionId") == targetId) {
                    applySummary(RemoteSessionSummary.fromJson(data))
                }
            }
            "relay_ready" -> {
                val data = obj.optJSONObject("data") ?: return
                if (data.optString("sessionId") == targetId) {
                    val url = data.optString("relayUrl", "")
                    if (url.isNotBlank()) {
                        val prev = relayStreamRef.getAndSet(StreamInfo(url, StreamFormat.FLV, qualityLabel = lastQualityLabel))
                        if (prev == null || prev.url != url) {
                            LiveFlvRelayHub.notifyExternalRelayReady(relayKey)
                        }
                    }
                }
            }
            "segment_closed" -> {
                val data = obj.optJSONObject("data") ?: return
                if (data.optString("sessionId") == targetId) {
                    val filePath = data.optString("filePath", "")
                    val offset = data.optLong("offsetMillis", 0L)
                    if (filePath.isNotBlank()) {
                        runCatching { onSegmentClosed?.invoke(File(filePath), offset) }
                    }
                    pendingSplitRef.getAndSet(null)?.complete(
                        SplitSegmentOutcome.Completed(File(filePath), offset),
                    )
                }
            }
            "session_ended" -> {
                val data = obj.optJSONObject("data") ?: return
                if (data.optString("sessionId") == targetId) {
                    applySummary(RemoteSessionSummary.fromJson(data))
                    if (finishedInvoked.compareAndSet(false, true)) {
                        runCatching { onFinishing?.invoke() }
                    }
                    sessionDone.complete(Unit)
                }
            }
        }
    }

    private fun applySummary(summary: RemoteSessionSummary) {
        outputDurMs.set(summary.outputDurationMillis)
        timelineMs.set(summary.markerPositionMillis)
        splitPendingFlag.set(summary.splitPending)
        lastRoomTitle = summary.roomTitle ?: lastRoomTitle
        lastAnchorName = summary.anchorName ?: lastAnchorName
        lastQualityLabel = summary.qualityLabel ?: lastQualityLabel
        if (summary.segments.isNotEmpty()) {
            spans = summary.segments.map { it.name to it.durationMillis }
        }
        if (summary.relayReady && summary.relayUrl.isNotBlank()) {
            val prev = relayStreamRef.getAndSet(StreamInfo(summary.relayUrl, StreamFormat.FLV, qualityLabel = lastQualityLabel))
            if (prev == null || prev.url != summary.relayUrl) {
                LiveFlvRelayHub.notifyExternalRelayReady(relayKey)
            }
        }
        _stats.value = summary.toRecorderStats()
    }

    private fun RemoteSessionSummary.toRecorderStats(): RecorderStats = RecorderStats(
        running = running,
        startedAtMillis = startedAtMillis,
        firstTagAtMillis = firstTagAtMillis,
        outputDurationMillis = outputDurationMillis,
        bytesTotal = bytesTotal,
        segmentsOpened = segmentsOpened,
        segmentsFinished = segmentsFinished,
        reconnects = reconnects,
        currentSegmentBytes = currentSegmentBytes,
        kbps = kbps,
        lastError = lastError,
        markerPositionMillis = markerPositionMillis,
        splitPending = splitPending,
        reconnecting = reconnecting,
        reconnectAttempt = reconnectAttempt,
    )
}
