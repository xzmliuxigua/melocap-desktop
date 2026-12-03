package com.liverec.desktop.editing

import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuFilter
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.danmaku.SuperChatLogic
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.postprocess.SessionMediaTimeline
import com.liverec.desktop.recorder.RecordingStorage
import java.io.File

/**
 * 把多个来源场次的弹幕时间，投影到**剪辑项目的时间轴**上。
 *
 * 两条时间轴不是同一个：
 * - `ClipSegment.Video.range` 的基准是**整场录制起点**（见 `ClipProject.kt` 的 `ClipRange` 注释）；
 * - 项目时间轴是**各段按顺序累加**，并且受片段倍速 (`speed`) 与已删除中间分段空洞 (`materialOf`) 影响。
 *
 * 只处理 `ClipSourceKind.SESSION`：外部导入的视频没有弹幕文件。
 * 超出 `range` 或落在已删除分段空洞里的弹幕被丢弃 —— 用户裁掉或删掉的那一段不应该在密度图上留下痕迹。
 */
fun projectDanmakuTimestamps(
    segments: List<ClipSegment>,
    sessionDirOf: (ClipSource) -> File? = { source ->
        if (source.kind == ClipSourceKind.SESSION) {
            RecordingStorage.resolveRelative(RecordingStorage.root(), source.ref)
        } else {
            null
        }
    },
    reader: (File) -> List<Long> = { dir ->
        if (DanmakuStore.hasDanmaku(dir)) {
            DanmakuStore.read(dir).map { it.atMillis }
        } else {
            emptyList()
        }
    },
    materialOf: ((ClipSource) -> ClipMaterial?)? = null,
): List<Long> {
    if (segments.isEmpty()) return emptyList()

    // 同一个场次可能被切成多段，文件与素材结构只读一次。
    val cache = mutableMapOf<String, List<Long>>()
    val materialCache = mutableMapOf<ClipSource, ClipMaterial?>()
    val out = ArrayList<Long>()
    var offset = 0L

    for (segment in segments) {
        val video = segment as? ClipSegment.Video
        if (video == null) {
            offset += segment.durationMillis
            continue
        }
        val speed = sanitizeSpeed(video.speed)
        if (video.source.kind != ClipSourceKind.SESSION) {
            offset += video.durationMillis
            continue
        }

        val dir = sessionDirOf(video.source)
        val usableParts = if (materialOf != null) {
            materialCache.getOrPut(video.source) { materialOf(video.source) }
                ?.parts
                .orEmpty()
                .filter { it.endMillis > it.startMillis }
        } else {
            emptyList()
        }

        val sourceTimestamps = if (dir != null) {
            cache.getOrPut(dir.absolutePath) { reader(dir) }
        } else {
            emptyList()
        }

        if (usableParts.isNotEmpty()) {
            var partOutOffset = offset
            for (part in usableParts) {
                val start = maxOf(video.range.startMillis, part.startMillis)
                val end = minOf(video.range.endMillis, part.endMillis)
                if (end <= start) continue
                if (sourceTimestamps.isNotEmpty()) {
                    for (t in sourceTimestamps) {
                        if (t < start || t >= end) continue
                        out += partOutOffset + scaledOffsetMillis(t - start, speed)
                    }
                }
                partOutOffset += scaledDurationMillis(end - start, speed)
            }
            offset = partOutOffset
        } else {
            val start = video.range.startMillis
            val end = video.range.endMillis
            if (sourceTimestamps.isNotEmpty()) {
                for (t in sourceTimestamps) {
                    if (t < start || t >= end) continue
                    out += offset + scaledOffsetMillis(t - start, speed)
                }
            }
            offset += video.durationMillis
        }
    }

    return out
}

private fun resolveConfiguredDanmakuFfmpegPath(): String {
    val configured = runCatching {
        com.liverec.desktop.monitor.MonitorHost.store.config.value.ffmpegPath
    }.getOrDefault("")
    return FFmpegEngine.resolveFfmpegPath(configured)
}

internal fun defaultDanmakuSessionDirOf(file: File): File? {
    // 已经硬压制过弹幕的 session.danmaku.mp4 不再二次叠加，避免双层重影弹幕
    if (file.name.equals(RecordingStorage.DANMAKU_MP4_NAME, ignoreCase = true)) return null
    val isWhole = file.name.equals(RecordingStorage.MP4_NAME, ignoreCase = true) ||
        file.name.equals(RecordingStorage.MKV_NAME, ignoreCase = true)
    val isFlv = file.extension.equals("flv", ignoreCase = true)
    if (!isWhole && !isFlv) return null
    val dir = file.parentFile ?: return null
    return if (DanmakuStore.hasDanmaku(dir)) dir else null
}

/**
 * 将最终导出切片列表 [slices] 对应的录播弹幕与 SC 重映射到成片时间轴（精确支持分段偏移、已删段空洞与倍速），
 * 并按可选 [style] / [filter] 执行显示开关与统一过滤。
 */
internal fun projectSliceDanmakuItems(
    slices: List<ExportSlice>,
    sessionDirOf: (File) -> File? = ::defaultDanmakuSessionDirOf,
    reader: (File) -> List<DanmakuItem> = { dir ->
        if (DanmakuStore.hasDanmaku(dir)) DanmakuStore.read(dir) else emptyList()
    },
    durationOf: (File) -> Long = { file ->
        MediaProbe.probe(file, resolveConfiguredDanmakuFfmpegPath()).durationMillis
    },
    includeNormal: Boolean = true,
    includeSuperChat: Boolean = true,
    style: DanmakuStyleConfig? = null,
    filter: DanmakuFilterConfig? = null,
): List<DanmakuItem> {
    val safeStyle = style?.sanitized()
    val effectiveNormal = includeNormal && (safeStyle?.showNormal ?: true)
    val effectiveSuperChat = includeSuperChat && (safeStyle?.showSuperChat ?: true)
    if (slices.isEmpty() || (!effectiveNormal && !effectiveSuperChat)) return emptyList()

    val itemCache = HashMap<String, List<DanmakuItem>>()
    val flvOriginsCache = HashMap<String, Map<String, Long>>()
    val timelineCache = HashMap<String, com.liverec.desktop.postprocess.MediaTimelineMap?>()
    val out = ArrayList<DanmakuItem>()
    // 用场次路径和原始行号区分同文、同时间的独立留言。
    val projectedSuperChats = LinkedHashMap<Pair<String, Int>, MutableList<DanmakuItem>>()

    for (slice in slices) {
        if (slice.isStill || slice.sourceDurationMillis <= 0L) continue
        val dir = sessionDirOf(slice.file) ?: continue
        val sourceKey = dir.absolutePath
        val items = itemCache.getOrPut(sourceKey) { reader(dir) }
        if (items.isEmpty()) continue

        val speed = sanitizeSpeed(slice.speed)
        val intervals = resolveSourceIntervals(slice, dir, flvOriginsCache, timelineCache, durationOf)
        if (intervals.isEmpty()) continue
        val sliceEnd = slice.atMillis + slice.durationMillis

        for ((srcStart, srcEnd, offsetInSlice) in intervals) {
            if (srcEnd <= srcStart) continue
            val outAt = slice.atMillis + scaledOffsetMillis(offsetInSlice, speed)
            for ((index, item) in items.withIndex()) {
                if (item.kind == DanmakuKind.SUPER_CHAT) {
                    if (!effectiveSuperChat) continue
                    val effEnd = item.atMillis + SuperChatLogic.effectiveHoldMillis(item)
                    if (effEnd <= srcStart || item.atMillis >= srcEnd) continue
                    val cs = maxOf(item.atMillis, srcStart)
                    val ce = minOf(effEnd, srcEnd)
                    if (ce <= cs) continue
                    // 从同一个切片起点换算两个端点，避免倍速取整在接缝处漏掉 1ms。
                    val newAt = slice.atMillis + scaledOffsetMillis(offsetInSlice + (cs - srcStart), speed)
                    val newEnd = minOf(sliceEnd, slice.atMillis + scaledOffsetMillis(offsetInSlice + (ce - srcStart), speed))
                    if (newEnd <= newAt) continue
                    projectedSuperChats.getOrPut(sourceKey to index) { ArrayList() } +=
                        item.copy(atMillis = newAt, holdMillis = newEnd - newAt)
                } else {
                    if (!effectiveNormal) continue
                    if (item.atMillis < srcStart || item.atMillis >= srcEnd) continue
                    val newAt = outAt + scaledOffsetMillis(item.atMillis - srcStart, speed)
                    out += item.copy(atMillis = newAt)
                }
            }
        }
    }

    for (projections in projectedSuperChats.values) {
        val ordered = projections.sortedBy { it.atMillis }
        var current = ordered.firstOrNull() ?: continue
        for (index in 1 until ordered.size) {
            val next = ordered[index]
            val currentEnd = current.atMillis + current.holdMillis
            if (next.atMillis <= currentEnd) {
                val mergedEnd = maxOf(currentEnd, next.atMillis + next.holdMillis)
                current = current.copy(holdMillis = mergedEnd - current.atMillis)
            } else {
                out += current
                current = next
            }
        }
        out += current
    }

    val sorted = out.sortedBy { it.atMillis }
    return if (filter != null) DanmakuFilter.apply(sorted, filter) else sorted
}

/** 每项为源场次起止时间和未应用倍速的切片内偏移。 */
private fun resolveSourceIntervals(
    slice: ExportSlice,
    sessionDir: File,
    flvOriginsCache: MutableMap<String, Map<String, Long>>,
    timelineCache: MutableMap<String, com.liverec.desktop.postprocess.MediaTimelineMap?>,
    durationOf: (File) -> Long,
): List<Triple<Long, Long, Long>> {
    if (slice.file.extension.equals("flv", ignoreCase = true)) {
        val origins = flvOriginsCache.getOrPut(sessionDir.absolutePath) {
            buildFlvSegmentOrigins(sessionDir, durationOf)
        }
        val origin = origins[slice.file.name] ?: return emptyList()
        return listOf(Triple(origin + slice.inMillis, origin + slice.outMillis, 0L))
    }

    val timeline = timelineCache.getOrPut(slice.file.absolutePath) {
        SessionMediaTimeline.read(slice.file)
    }
    if (timeline != null && timeline.spans.isNotEmpty()) {
        val result = ArrayList<Triple<Long, Long, Long>>(timeline.spans.size)
        for (span in timeline.spans.sortedBy { it.mediaStartMillis }) {
            if (span.sourceDurationMillis <= 0L || span.mediaDurationMillis <= 0L) continue
            val mStart = maxOf(slice.inMillis, span.mediaStartMillis)
            val mEnd = minOf(slice.outMillis, span.mediaEndMillis)
            if (mEnd <= mStart) continue
            val srcStart = span.sourceStartMillis + (mStart - span.mediaStartMillis)
            val srcEnd = minOf(span.sourceStartMillis + (mEnd - span.mediaStartMillis), span.sourceEndMillis)
            if (srcEnd <= srcStart) continue
            result += Triple(srcStart, srcEnd, mStart - slice.inMillis)
        }
        return result
    }

    return listOf(Triple(slice.inMillis, slice.outMillis, 0L))
}

private fun buildFlvSegmentOrigins(
    sessionDir: File,
    durationOf: (File) -> Long,
): Map<String, Long> {
    val origins = LinkedHashMap<String, Long>()
    val meta = SessionMetaStore.read(sessionDir)
    val spans = meta?.segments.orEmpty()
    if (spans.isNotEmpty()) {
        for (span in spans) {
            origins[span.name] = span.startMillis.coerceAtLeast(0L)
        }
    }
    var cursor = 0L
    for (part in RecordingStorage.segments(sessionDir)) {
        val existing = origins[part.name]
        if (existing != null) {
            val spanDur = spans.firstOrNull { it.name == part.name }?.durationMillis ?: 0L
            cursor = maxOf(cursor, existing + spanDur)
            continue
        }
        val length = durationOf(part)
        if (length <= 0L) break
        origins[part.name] = cursor
        cursor += length
    }
    return origins
}

/**
 * 将导出切片对应的弹幕与 SC 映射并写出为与成片画布、时间轴严格对齐的 ASS 文件。
 * 若全部切片均无可用弹幕则返回 `null`（不创建空文件）。
 */
fun exportSyncedDanmakuAss(
    slices: List<ExportSlice>,
    sessionDirOf: (File) -> File? = ::defaultDanmakuSessionDirOf,
    width: Int,
    height: Int,
    outFile: File,
    title: String = "",
    includeNormal: Boolean = true,
    includeSuperChat: Boolean = true,
    ffmpegBin: String = resolveConfiguredDanmakuFfmpegPath(),
    style: DanmakuStyleConfig = DanmakuStyleConfig(),
    filter: DanmakuFilterConfig? = null,
): File? {
    val safeStyle = style.sanitized()
    val items = projectSliceDanmakuItems(
        slices = slices,
        sessionDirOf = sessionDirOf,
        durationOf = { part -> MediaProbe.probe(part, ffmpegBin).durationMillis },
        includeNormal = includeNormal,
        includeSuperChat = includeSuperChat,
        style = safeStyle,
        filter = filter,
    )
    if (items.isEmpty()) return null

    val assText = DanmakuExport.toCombinedAss(
        items = items,
        width = width,
        height = height,
        title = title,
        includeNormal = includeNormal,
        includeSuperChat = includeSuperChat,
        style = safeStyle,
    )
    outFile.absoluteFile.parentFile?.mkdirs()
    outFile.writeText(assText, Charsets.UTF_8)
    return outFile
}
