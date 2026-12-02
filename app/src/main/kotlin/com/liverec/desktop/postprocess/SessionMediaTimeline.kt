package com.liverec.desktop.postprocess

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.SuperChatLogic
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.editing.MaterialPart
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.translate.SubtitleCue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 合并成片（`session.mp4` / `session_sub.mkv` / `session_danmaku.mp4`）中一段的源/媒时间映射。
 *
 * 当原录制中的某一段被删掉或存在空洞时，合并成片内部的解码时间（`media*`）会紧缩，
 * 而 `session.json` / `subtitles.jsonl` / 剪辑草稿里的引用仍然使用原整场时间（`source*`）。
 */
data class MediaTimelineSpan(
    val name: String = "",
    val sourceStartMillis: Long,
    val sourceEndMillis: Long,
    val mediaStartMillis: Long,
    val mediaEndMillis: Long,
) {
    val sourceDurationMillis: Long get() = (sourceEndMillis - sourceStartMillis).coerceAtLeast(0L)
    val mediaDurationMillis: Long get() = (mediaEndMillis - mediaStartMillis).coerceAtLeast(0L)
}

/**
 * 一部整场合并成片的时间线地图。
 */
data class MediaTimelineMap(
    val spans: List<MediaTimelineSpan>,
    val videoSize: Long = -1L,
    val videoModifiedMillis: Long = 0L,
) {
    val sourceEndMillis: Long get() = spans.maxOfOrNull { it.sourceEndMillis } ?: 0L
    val mediaEndMillis: Long get() = spans.maxOfOrNull { it.mediaEndMillis } ?: 0L

    /** 只要任意一段的源/媒起点不同、相邻段之间存在空洞或时长不一致，就需要保留映射。 */
    val hasGaps: Boolean
        get() {
            if (spans.isEmpty()) return false
            if (spans.first().sourceStartMillis > 0L) return true
            for (i in spans.indices) {
                val s = spans[i]
                if (s.mediaStartMillis != s.sourceStartMillis || s.mediaDurationMillis != s.sourceDurationMillis) {
                    return true
                }
                if (i > 0) {
                    val prev = spans[i - 1]
                    if (s.sourceStartMillis != prev.sourceEndMillis || s.mediaStartMillis != prev.mediaEndMillis) {
                        return true
                    }
                }
            }
            return false
        }

    /**
     * 把连续无空洞的相邻 span 合并成最少的 [MaterialPart]：
     * 普通连续成片只产生 1 段（导出不拆片段），有被删片段的成片精确跳过空洞并用 `mediaOffsetMillis` 对齐。
     */
    fun coalescedMaterialParts(file: File): List<MaterialPart> {
        if (spans.isEmpty()) return emptyList()
        val sorted = spans.sortedBy { it.mediaStartMillis }
        val merged = ArrayList<MediaTimelineSpan>(sorted.size)
        for (span in sorted) {
            if (span.sourceDurationMillis <= 0L || span.mediaDurationMillis <= 0L) continue
            val prev = merged.lastOrNull()
            if (
                prev != null &&
                prev.sourceEndMillis == span.sourceStartMillis &&
                prev.mediaEndMillis == span.mediaStartMillis
            ) {
                merged[merged.lastIndex] = prev.copy(
                    sourceEndMillis = span.sourceEndMillis,
                    mediaEndMillis = span.mediaEndMillis,
                )
            } else {
                merged += span
            }
        }
        return merged.map { span ->
            MaterialPart(
                file = file,
                startMillis = span.sourceStartMillis,
                endMillis = span.sourceEndMillis,
                mediaOffsetMillis = span.mediaStartMillis,
            )
        }
    }

    /**
     * 把原录制整场时间轴上的字幕条目映射到合并成片的紧凑媒体时间轴；
     * 落在已删除片段空洞中的字幕会被裁掉。
     */
    fun mapSourceToMedia(cues: List<SubtitleCue>): List<SubtitleCue> {
        if (cues.isEmpty() || spans.isEmpty()) return emptyList()
        val orderedSpans = spans
            .filter { it.sourceDurationMillis > 0L && it.mediaDurationMillis > 0L }
            .sortedBy { it.sourceStartMillis }
        if (orderedSpans.isEmpty()) return emptyList()

        val mapped = ArrayList<SubtitleCue>(cues.size)
        for (cue in cues) {
            for (span in orderedSpans) {
                val start = maxOf(cue.startMillis, span.sourceStartMillis)
                val end = minOf(cue.endMillis, span.sourceEndMillis)
                if (end <= start) continue
                val mediaStart = span.mediaStartMillis + (start - span.sourceStartMillis)
                val mediaEnd = minOf(
                    span.mediaStartMillis + (end - span.sourceStartMillis),
                    span.mediaEndMillis,
                )
                if (mediaEnd <= mediaStart) continue
                val prev = mapped.lastOrNull()
                if (
                    prev != null &&
                    prev.endMillis == mediaStart &&
                    prev.source == cue.source &&
                    prev.translation == cue.translation
                ) {
                    mapped[mapped.lastIndex] = prev.copy(endMillis = mediaEnd)
                } else {
                    mapped += cue.copy(startMillis = mediaStart, endMillis = mediaEnd)
                }
            }
        }
        return mapped.sortedWith(compareBy<SubtitleCue> { it.startMillis }.thenBy { it.endMillis })
    }

    /**
     * 把原录制整场时间轴上的弹幕与 SC 映射到合并成片的紧凑媒体时间轴；
     * 落在已删除片段空洞中的普通弹幕会被裁掉，跨分段边界的 SC 按有效交集裁剪并平移。
     */
    fun mapDanmakuToMedia(items: List<DanmakuItem>): List<DanmakuItem> {
        if (items.isEmpty() || spans.isEmpty()) return emptyList()
        val orderedSpans = spans
            .filter { it.sourceDurationMillis > 0L && it.mediaDurationMillis > 0L }
            .sortedBy { it.sourceStartMillis }
        if (orderedSpans.isEmpty()) return emptyList()

        val mapped = ArrayList<DanmakuItem>(items.size)
        for (item in items) {
            if (item.kind == DanmakuKind.SUPER_CHAT) {
                val scEnd = item.atMillis + SuperChatLogic.effectiveHoldMillis(item)
                for (span in orderedSpans) {
                    val start = maxOf(item.atMillis, span.sourceStartMillis)
                    val end = minOf(scEnd, span.sourceEndMillis)
                    if (end <= start) continue
                    val mediaStart = span.mediaStartMillis + (start - span.sourceStartMillis)
                    val mediaEnd = minOf(
                        span.mediaStartMillis + (end - span.sourceStartMillis),
                        span.mediaEndMillis,
                    )
                    if (mediaEnd <= mediaStart) continue
                    mapped += item.copy(atMillis = mediaStart, holdMillis = mediaEnd - mediaStart)
                }
            } else {
                for (span in orderedSpans) {
                    if (item.atMillis < span.sourceStartMillis || item.atMillis >= span.sourceEndMillis) continue
                    val mediaAt = (span.mediaStartMillis + (item.atMillis - span.sourceStartMillis))
                        .coerceAtMost(span.mediaEndMillis)
                    mapped += item.copy(atMillis = mediaAt)
                    break
                }
            }
        }
        return mapped.sortedBy { it.atMillis }
    }
}

/**
 * 读写并校对合并成片旁的 `.timeline.json` sidecar。
 */
object SessionMediaTimeline {

    private const val TAG = "SessionMediaTimeline"
    private const val VERSION = 1

    fun sidecar(videoFile: File): File = File(videoFile.parentFile, "${videoFile.name}.timeline.json")

    /**
     * 基于 `session.json` 的分段记录和实际参与合成的分段列表构建源/媒时间映射。
     * 当某分段从磁盘删掉后再转封装时，能精确保留剩余片段的原时间戳空洞。
     */
    fun buildForSegments(
        meta: SessionMeta?,
        includedSegments: List<File>,
        durationOf: (File) -> Long,
    ): MediaTimelineMap {
        if (includedSegments.isEmpty()) return MediaTimelineMap(emptyList())
        val metaByName = meta?.segments.orEmpty().associateBy { it.name }
        val spans = ArrayList<MediaTimelineSpan>(includedSegments.size)
        var sourceCursor = 0L
        var mediaCursor = 0L
        for (segment in includedSegments) {
            val metaSpan = metaByName[segment.name]
            val srcStart: Long
            val duration: Long
            if (metaSpan != null && metaSpan.durationMillis > 0L) {
                srcStart = metaSpan.startMillis.coerceAtLeast(0L)
                duration = metaSpan.durationMillis
            } else {
                val probed = durationOf(segment).coerceAtLeast(0L)
                if (probed <= 0L) continue
                srcStart = sourceCursor
                duration = probed
            }
            val srcEnd = srcStart + duration
            val mediaStart = mediaCursor
            val mediaEnd = mediaStart + duration
            spans += MediaTimelineSpan(
                name = segment.name,
                sourceStartMillis = srcStart,
                sourceEndMillis = srcEnd,
                mediaStartMillis = mediaStart,
                mediaEndMillis = mediaEnd,
            )
            sourceCursor = maxOf(sourceCursor, srcEnd)
            mediaCursor = mediaEnd
        }
        return MediaTimelineMap(spans)
    }

    /**
     * 读取与 [videoFile] 匹配的 sidecar；若文件大小或修改时间已发生变化则返回 `null`（自动失效）。
     */
    fun read(videoFile: File): MediaTimelineMap? {
        if (!videoFile.isFile) return null
        val file = sidecar(videoFile)
        if (!file.isFile) return null
        return runCatching {
            val root = JSONObject(file.readText())
            if (root.optInt("version", 0) != VERSION) return null
            val recordedSize = root.optLong("videoSize", -1L)
            val recordedModified = root.optLong("videoModifiedMillis", 0L)
            if (recordedSize >= 0L && videoFile.length() != recordedSize) {
                AppLog.i(TAG, "timeline sidecar 因文件大小变化已失效：${videoFile.name}")
                return null
            }
            if (recordedModified > 0L && videoFile.lastModified() != recordedModified) {
                AppLog.i(TAG, "timeline sidecar 因修改时间变化已失效：${videoFile.name}")
                return null
            }
            val arr = root.optJSONArray("spans") ?: return null
            val spans = ArrayList<MediaTimelineSpan>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val srcStart = obj.optLong("sourceStartMillis", -1L)
                val srcEnd = obj.optLong("sourceEndMillis", -1L)
                val mediaStart = obj.optLong("mediaStartMillis", -1L)
                val mediaEnd = obj.optLong("mediaEndMillis", -1L)
                if (srcStart < 0L || srcEnd <= srcStart || mediaStart < 0L || mediaEnd <= mediaStart) {
                    return null
                }
                spans += MediaTimelineSpan(
                    name = obj.optString("name", ""),
                    sourceStartMillis = srcStart,
                    sourceEndMillis = srcEnd,
                    mediaStartMillis = mediaStart,
                    mediaEndMillis = mediaEnd,
                )
            }
            if (spans.isEmpty()) return null
            MediaTimelineMap(
                spans = spans,
                videoSize = recordedSize,
                videoModifiedMillis = recordedModified,
            )
        }.onFailure {
            AppLog.w(TAG, "读取 ${file.name} 失败：${it.message}")
        }.getOrNull()
    }

    fun write(videoFile: File, map: MediaTimelineMap): Boolean {
        if (map.spans.isEmpty()) return false
        val actualSize = if (videoFile.isFile) videoFile.length() else map.videoSize
        val actualModified = if (videoFile.isFile) videoFile.lastModified() else map.videoModifiedMillis
        val root = JSONObject().apply {
            put("version", VERSION)
            put("videoSize", actualSize)
            put("videoModifiedMillis", actualModified)
            put(
                "spans",
                JSONArray().apply {
                    map.spans.forEach { span ->
                        put(
                            JSONObject().apply {
                                if (span.name.isNotBlank()) put("name", span.name)
                                put("sourceStartMillis", span.sourceStartMillis)
                                put("sourceEndMillis", span.sourceEndMillis)
                                put("mediaStartMillis", span.mediaStartMillis)
                                put("mediaEndMillis", span.mediaEndMillis)
                            },
                        )
                    }
                },
            )
        }
        return runCatching {
            AtomicFiles.writeTextAtomic(sidecar(videoFile), root.toString())
            true
        }.getOrElse {
            AppLog.w(TAG, "写入 ${sidecar(videoFile).name} 失败：${it.message}")
            false
        }
    }

    /**
     * 衍生新成片（如 `session.mp4 -> session_sub.mkv` / `session_danmaku.mp4`）后同步时间线地图。
     */
    fun copyTimeline(fromVideo: File, toVideo: File): Boolean {
        if (fromVideo.absoluteFile == toVideo.absoluteFile) return read(toVideo) != null
        val map = read(fromVideo)
        if (map == null) {
            runCatching { sidecar(toVideo).takeIf { it.exists() }?.delete() }
            return false
        }
        return write(toVideo, map)
    }

    /**
     * 在 `RemuxWorker` / `DanmakuBurnWorker` 产出最终成片之后同步 sidecar。
     * 若没有中间删段空洞，顺手清理历史残留的 sidecar，保持目录整洁。
     */
    fun syncMergedVideo(
        sessionDir: File,
        targetVideo: File,
        sourceVideo: File? = null,
        durationOf: (File) -> Long,
    ) {
        if (sourceVideo != null && sourceVideo.isFile && sourceVideo.absoluteFile != targetVideo.absoluteFile) {
            if (copyTimeline(sourceVideo, targetVideo)) return
        }
        val segments = RecordingStorage.segments(sessionDir)
        if (segments.isEmpty()) {
            runCatching { sidecar(targetVideo).takeIf { it.exists() }?.delete() }
            return
        }
        val meta = SessionMetaStore.read(sessionDir)
        val map = buildForSegments(meta, segments, durationOf)
        if (map.hasGaps && map.spans.isNotEmpty()) {
            write(targetVideo, map)
        } else {
            runCatching { sidecar(targetVideo).takeIf { it.exists() }?.delete() }
        }
    }
}
