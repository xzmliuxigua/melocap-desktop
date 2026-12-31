package com.liverec.desktop.data

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.platform.PlatformId
import org.json.JSONObject
import java.io.File

/**
 * 一场录制的元信息，跟着文件走 —— 存在 `session.json`，就在分段文件旁边。
 *
 * 写入时机有两次：
 * 1. 录制开始时写一次（`cleanEnd = false`）
 * 2. 录制正常结束时覆写一次，补上时长和 `cleanEnd = true`。
 */
data class SessionMeta(
    val platform: PlatformId,
    val roomId: String,
    val startedAtMillis: Long,
    val firstTagAtMillis: Long = 0L,
    val roomTitle: String? = null,
    val anchorName: String? = null,
    val displayName: String? = null,
    val qualityLabel: String? = null,
    val automatic: Boolean = false,
    val endedAtMillis: Long = 0L,
    val segmentCount: Int = 0,
    val totalBytes: Long = 0L,
    val cleanEnd: Boolean = false,
    val videoDurationMillis: Long = 0L,
    /** 各分段在整场视频时间轴上的位置。老会话为空。 */
    val segments: List<com.liverec.desktop.recorder.SegmentSpan> = emptyList(),
    val instantReplay: Boolean = false,
    val replayTrigger: String? = null,
    val replayPeakRatio: Double? = null,
    val replayPeakBurstCount: Int? = null,
    val replayHighlightScore: Double? = null,
) {
    val durationMillis: Long
        get() = videoDurationMillis.takeIf { it > 0L }
            ?: if (endedAtMillis > startedAtMillis) endedAtMillis - startedAtMillis else 0L

    val label: String
        get() = displayName?.takeIf { it.isNotBlank() }
            ?: roomTitle?.takeIf { it.isNotBlank() }
            ?: roomId

    val lostMillis: Long
        get() {
            if (videoDurationMillis <= 0L) return 0L
            if (firstTagAtMillis <= 0L || endedAtMillis <= firstTagAtMillis) return 0L
            return (endedAtMillis - firstTagAtMillis - videoDurationMillis).coerceAtLeast(0L)
        }

    companion object {
        const val REPLAY_TRIGGER_SURGE = "surge"
        const val REPLAY_TRIGGER_MANUAL = "manual"
        const val REPLAY_TRIGGER_HOTKEY = "hotkey"
        const val REPLAY_TRIGGER_MANUAL_FORWARD = "manual_forward"
    }
}

object SessionMetaStore {

    const val FILE_NAME = "session.json"

    fun fileIn(sessionDir: File): File = File(sessionDir, FILE_NAME)

    fun read(sessionDir: File): SessionMeta? {
        val file = fileIn(sessionDir)
        if (!file.exists()) return null
        return try {
            val json = JSONObject(file.readText())
            val platform = PlatformId.fromKey(json.optString("platform")) ?: return null
            val roomId = json.optString("roomId")
            SessionMeta(
                platform = platform,
                roomId = roomId,
                startedAtMillis = json.optLong("startedAtMillis"),
                firstTagAtMillis = json.optLong("firstTagAtMillis"),
                roomTitle = json.optString("roomTitle").takeIf { it.isNotBlank() },
                anchorName = json.optString("anchorName").takeIf { it.isNotBlank() },
                displayName = json.optString("displayName")
                    .takeIf { it.isNotBlank() && it.trim() != roomId },
                qualityLabel = json.optString("qualityLabel").takeIf { it.isNotBlank() },
                automatic = json.optBoolean("automatic", false),
                endedAtMillis = json.optLong("endedAtMillis"),
                segmentCount = json.optInt("segmentCount"),
                totalBytes = json.optLong("totalBytes"),
                cleanEnd = json.optBoolean("cleanEnd", false),
                videoDurationMillis = json.optLong("videoDurationMillis", 0L),
                instantReplay = json.optBoolean("instantReplay", false),
                replayTrigger = optNullableNonBlankString(json, "replayTrigger"),
                replayPeakRatio = optNullableFiniteDouble(json, "replayPeakRatio"),
                replayPeakBurstCount = optNullableInt(json, "replayPeakBurstCount"),
                replayHighlightScore = optNullableFiniteDouble(json, "replayHighlightScore"),
                segments = com.liverec.desktop.recorder.decodeSegmentSpans(
                    json.optJSONArray("segments"),
                ),
            )
        } catch (e: Exception) {
            AppLog.w(TAG, "${sessionDir.name} 的 session.json 读不出来：${e.message}")
            null
        }
    }

    fun write(sessionDir: File, meta: SessionMeta) {
        try {
            writeOrThrow(sessionDir, meta)
        } catch (e: Exception) {
            AppLog.w(TAG, "写 session.json 失败：${e.message}")
        }
    }

    fun writeOrThrow(sessionDir: File, meta: SessionMeta) {
        val target = fileIn(sessionDir)
        com.liverec.desktop.core.AtomicFiles.writeTextAtomic(target, buildJson(meta).toString(2))
        check(target.isFile && target.length() > 0L) { "session.json 写入后缺失或为空：${target.absolutePath}" }
    }

    private fun buildJson(meta: SessionMeta): JSONObject = JSONObject().apply {
        put("platform", meta.platform.key)
        put("roomId", meta.roomId)
        put("startedAtMillis", meta.startedAtMillis)
        put("firstTagAtMillis", meta.firstTagAtMillis)
        meta.roomTitle?.let { put("roomTitle", it) }
        meta.anchorName?.let { put("anchorName", it) }
        meta.displayName?.let { put("displayName", it) }
        meta.qualityLabel?.let { put("qualityLabel", it) }
        put("automatic", meta.automatic)
        put("endedAtMillis", meta.endedAtMillis)
        put("segmentCount", meta.segmentCount)
        put("totalBytes", meta.totalBytes)
        put("cleanEnd", meta.cleanEnd)
        if (meta.videoDurationMillis > 0L) put("videoDurationMillis", meta.videoDurationMillis)
        if (meta.instantReplay) put("instantReplay", true)
        meta.replayTrigger?.trim()?.takeIf { it.isNotEmpty() }?.let { put("replayTrigger", it) }
        meta.replayPeakRatio?.takeIf { it.isFinite() }?.let { put("replayPeakRatio", it) }
        meta.replayPeakBurstCount?.let { put("replayPeakBurstCount", it) }
        meta.replayHighlightScore?.takeIf { it.isFinite() }?.let { put("replayHighlightScore", it) }
        if (meta.segments.isNotEmpty()) {
            put("segments", com.liverec.desktop.recorder.encodeSegmentSpans(meta.segments))
        }
    }

    private fun optNullableNonBlankString(json: JSONObject, key: String): String? {
        if (!json.has(key) || json.isNull(key)) return null
        return json.optString(key).trim().takeIf { it.isNotEmpty() }
    }

    private fun optNullableFiniteDouble(json: JSONObject, key: String): Double? {
        if (!json.has(key) || json.isNull(key)) return null
        return json.optDouble(key, Double.NaN).takeIf { it.isFinite() }
    }

    private fun optNullableInt(json: JSONObject, key: String): Int? {
        if (!json.has(key) || json.isNull(key)) return null
        return when (val raw = json.opt(key)) {
            is Number -> raw.toInt()
            is String -> raw.trim().toIntOrNull()
            else -> null
        }
    }

    private const val TAG = "SessionMetaStore"
}
