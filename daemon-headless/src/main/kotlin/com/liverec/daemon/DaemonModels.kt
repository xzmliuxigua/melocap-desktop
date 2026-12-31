package com.liverec.daemon

import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.LiveTriggerMode
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SEGMENT_NEVER
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.data.sanitizePerRoomRecordDanmaku
import com.liverec.desktop.data.sanitizePerRoomSegmentMinutes
import com.liverec.desktop.data.sanitizePerRoomSwitch
import com.liverec.desktop.data.sanitizeSegmentMinutes
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.recorder.SegmentSpan
import org.json.JSONArray
import org.json.JSONObject

/**
 * 轻后台 HTTP / WebSocket 控制面共享协议数据与编解码。
 */
internal object DaemonProtocol {
    const val TOKEN_HEADER = "X-MeloCap-Token"
    const val PROTOCOL_VERSION = 1

    /**
     * 把桌面端分段分钟数归一化为后台协议值：`SEGMENT_NEVER (-2)` 与 `<= 0` 一律传 `0`。
     */
    fun normalizeSegmentMinutesForWire(minutes: Int): Int =
        if (minutes == SEGMENT_NEVER || minutes <= 0) 0 else sanitizeSegmentMinutes(minutes)

    /**
     * 把后台协议值（`0` 或负数 = 不切割）转回桌面端 `MonitorConfig` / `FlvRecorder` 使用的分钟数。
     */
    fun parseSegmentMinutesFromWire(wireMinutes: Int): Int =
        if (wireMinutes <= 0) SEGMENT_NEVER else sanitizeSegmentMinutes(wireMinutes)
}

internal data class DaemonStreamSpec(
    val url: String,
    val format: StreamFormat,
    val headers: Map<String, String>,
    val qualityLabel: String? = null,
    val roomTitle: String? = null,
    val anchorName: String? = null,
) {
    fun toStreamInfo(): StreamInfo = StreamInfo(
        url = url,
        format = format,
        // 纵深防御：显式传入流地址时也不允许携带 Cookie 头
        headers = headers.filterKeys { !it.equals("Cookie", ignoreCase = true) },
        qualityLabel = qualityLabel,
        roomTitle = roomTitle,
        anchorName = anchorName,
    )

    companion object {
        fun fromJson(obj: JSONObject?): DaemonStreamSpec? {
            if (obj == null) return null
            val url = obj.optString("url", "").trim()
            if (url.isEmpty()) return null
            val fmt = when (obj.optString("format", "FLV").uppercase()) {
                "TS", "HLS" -> StreamFormat.TS
                "RTMP" -> StreamFormat.RTMP
                else -> StreamFormat.FLV
            }
            val headers = LinkedHashMap<String, String>()
            obj.optJSONObject("headers")?.let { h ->
                val keys = h.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (!k.equals("Cookie", ignoreCase = true)) {
                        headers[k] = h.optString(k, "")
                    }
                }
            }
            return DaemonStreamSpec(
                url = url,
                format = fmt,
                headers = headers,
                qualityLabel = obj.optString("qualityLabel", "").takeIf { it.isNotBlank() },
                roomTitle = obj.optString("roomTitle", "").takeIf { it.isNotBlank() },
                anchorName = obj.optString("anchorName", "").takeIf { it.isNotBlank() },
            )
        }
    }
}

internal data class StartSessionRequest(
    val sessionId: String?,
    val relayKey: String,
    val platform: PlatformId,
    val roomId: String,
    val streamerId: String?,
    val displayName: String?,
    val sessionDir: String,
    val quality: Int,
    val qualityLabel: String?,
    val roomTitle: String?,
    val anchorName: String?,
    val automatic: Boolean,
    val segmentMinutesWire: Int, // 0 = 不切割
    val recordDanmaku: Boolean,
    val recordDanmakuGift: Boolean,
    val minGiftPriceRmb: Int,
    val recordDanmakuSuperChat: Boolean,
    val filterDuplicateDanmaku: Boolean,
    val danmakuStyle: DanmakuStyleConfig,
    val danmakuFilter: DanmakuFilterConfig,
    val ffmpegPath: String?,
    val detachOnDisconnect: Boolean,
    val initialStream: DaemonStreamSpec?,
    val recordingRoot: String?,
    val enableDanmakuClient: Boolean,
)

internal data class DaemonMonitorConfigState(
    val monitoringEnabled: Boolean = false,
    val pollIntervalSeconds: Int = MonitorConfig.DEFAULT_POLL_SECONDS,
    val maxConcurrentRecordings: Int = MonitorConfig.DEFAULT_MAX_CONCURRENT_RECORDINGS,
    val segmentMinutesWire: Int = MonitorConfig.DEFAULT_SEGMENT_MINUTES,
    val recordDanmaku: Boolean = true,
    val recordDanmakuGift: Boolean = false,
    val minGiftPriceRmb: Int = MonitorConfig.DEFAULT_MIN_GIFT_PRICE_RMB,
    val recordDanmakuSuperChat: Boolean = true,
    val filterDuplicateDanmaku: Boolean = true,
    val preventSleepWhileRecording: Boolean = true,
    val recordingRootPath: String = MonitorConfig.defaultRecordingRoot(),
    val sessionDirNameTemplate: String = com.liverec.desktop.core.FileNamingTemplate.DEFAULT_SESSION_DIR_TEMPLATE,
    val ffmpegPath: String = "",
    val danmakuStyle: DanmakuStyleConfig = DanmakuStyleConfig(),
    val danmakuFilter: DanmakuFilterConfig = DanmakuFilterConfig(),
    val streamers: List<Streamer> = emptyList(),
) {
    fun toJson(maskedCookies: Map<String, String>): JSONObject = JSONObject()
        .put("monitoringEnabled", monitoringEnabled)
        .put("pollIntervalSeconds", pollIntervalSeconds)
        .put("maxConcurrentRecordings", maxConcurrentRecordings)
        .put("segmentMinutes", segmentMinutesWire)
        .put("recordDanmaku", recordDanmaku)
        .put("recordDanmakuGift", recordDanmakuGift)
        .put("minGiftPriceRmb", minGiftPriceRmb)
        .put("recordDanmakuSuperChat", recordDanmakuSuperChat)
        .put("filterDuplicateDanmaku", filterDuplicateDanmaku)
        .put("preventSleepWhileRecording", preventSleepWhileRecording)
        .put("recordingRootPath", recordingRootPath)
        .put("sessionDirNameTemplate", sessionDirNameTemplate)
        .put("ffmpegPath", ffmpegPath)
        .put("danmakuStyle", encodeDanmakuStyle(danmakuStyle))
        .apply { com.liverec.desktop.data.ConfigCodec.encodeDanmakuFilter(this, danmakuFilter) }
        .put("cookies", JSONObject().apply {
            maskedCookies.forEach { (k, v) -> put(k, v) }
        })
        .put("streamers", JSONArray().apply {
            streamers.forEach { s -> put(encodeStreamer(s)) }
        })

    companion object {
        fun encodeDanmakuStyle(style: DanmakuStyleConfig): JSONObject {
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

        fun decodeDanmakuStyle(obj: JSONObject?, fallback: DanmakuStyleConfig): DanmakuStyleConfig {
            if (obj == null) return fallback
            return DanmakuStyleConfig(
                fontScale = obj.optDouble("fontScale", fallback.fontScale.toDouble()).toFloat(),
                opacity = obj.optDouble("opacity", fallback.opacity.toDouble()).toFloat(),
                areaRatio = obj.optDouble("areaRatio", fallback.areaRatio.toDouble()).toFloat(),
                speedFactor = obj.optDouble("speedFactor", fallback.speedFactor.toDouble()).toFloat(),
                showNormal = obj.optBoolean("showNormal", fallback.showNormal),
                showSuperChat = obj.optBoolean("showSuperChat", fallback.showSuperChat),
                offsetMillis = obj.optLong("offsetMillis", fallback.offsetMillis),
                superChatPosX = if (obj.has("superChatPosX") && !obj.isNull("superChatPosX")) obj.optDouble("superChatPosX").toFloat() else fallback.superChatPosX,
                superChatPosY = if (obj.has("superChatPosY") && !obj.isNull("superChatPosY")) obj.optDouble("superChatPosY").toFloat() else fallback.superChatPosY,
                superChatScale = if (obj.has("superChatScale") && !obj.isNull("superChatScale")) obj.optDouble("superChatScale").toFloat() else fallback.superChatScale,
            ).sanitized()
        }

        fun encodeDanmakuFilter(filter: DanmakuFilterConfig): JSONObject =
            JSONObject().also { com.liverec.desktop.data.ConfigCodec.encodeDanmakuFilter(it, filter) }
                .optJSONObject("danmakuFilter") ?: JSONObject()

        fun decodeDanmakuFilter(obj: JSONObject?, fallback: DanmakuFilterConfig): DanmakuFilterConfig =
            if (obj == null) fallback else com.liverec.desktop.data.ConfigCodec.decodeDanmakuFilter(obj.optJSONObject("danmakuFilter") ?: obj)

        fun encodeStreamer(s: Streamer): JSONObject = JSONObject()
            .put("id", s.id)
            .put("platform", s.platform.key)
            .put("roomId", s.roomId)
            .put("displayName", s.displayName)
            .put("enabled", s.enabled)
            .put("quality", s.quality)
            .put("segmentMinutes", DaemonProtocol.normalizeSegmentMinutesForWire(s.segmentMinutes).let {
                if (s.segmentMinutes == com.liverec.desktop.data.SEGMENT_INHERIT) -1 else it
            })
            .put("recordDanmaku", s.recordDanmaku)
            .put("recordDanmakuGift", s.recordDanmakuGift)
            .put("recordDanmakuSuperChat", s.recordDanmakuSuperChat)
            .put("autoRecord", s.autoRecord)
            .put("liveMode", s.liveMode.id)

        fun decodeStreamer(obj: JSONObject): Streamer? {
            val platform = PlatformId.fromKey(obj.optString("platform", "").trim().lowercase()) ?: return null
            val roomId = obj.optString("roomId", "").trim()
            if (roomId.isEmpty()) return null
            val id = obj.optString("id", "").ifBlank { "${platform.key}:$roomId" }
            val rawSeg = obj.optInt("segmentMinutes", com.liverec.desktop.data.SEGMENT_INHERIT)
            val seg = when {
                rawSeg == -1 -> com.liverec.desktop.data.SEGMENT_INHERIT
                rawSeg <= 0 || rawSeg == SEGMENT_NEVER -> SEGMENT_NEVER
                else -> sanitizePerRoomSegmentMinutes(rawSeg)
            }
            return Streamer(
                id = id,
                platform = platform,
                roomInput = obj.optString("roomInput", roomId).ifBlank { roomId },
                roomId = roomId,
                displayName = obj.optString("displayName", "").trim().ifBlank { roomId },
                enabled = obj.optBoolean("enabled", true),
                quality = obj.optInt("quality", QUALITY_AUTO),
                segmentMinutes = seg,
                recordDanmaku = sanitizePerRoomRecordDanmaku(obj.optInt("recordDanmaku", com.liverec.desktop.data.DANMAKU_INHERIT)),
                recordDanmakuGift = sanitizePerRoomSwitch(obj.optInt("recordDanmakuGift", com.liverec.desktop.data.INHERIT_SWITCH)),
                recordDanmakuSuperChat = sanitizePerRoomSwitch(obj.optInt("recordDanmakuSuperChat", com.liverec.desktop.data.INHERIT_SWITCH)),
                autoRecord = obj.optBoolean("autoRecord", true),
                liveMode = LiveTriggerMode.fromId(obj.optString("liveMode", "")) ?: LiveTriggerMode.FULL_RECORD,
            )
        }
    }
}

internal fun encodeSegmentSpansJson(spans: List<SegmentSpan>): JSONArray = JSONArray().apply {
    spans.forEach { span ->
        // 数据契约铁律：字段名必须是 "name"，绝不能是 "file"
        put(
            JSONObject()
                .put("name", span.name)
                .put("startMillis", span.startMillis)
                .put("durationMillis", span.durationMillis),
        )
    }
}
