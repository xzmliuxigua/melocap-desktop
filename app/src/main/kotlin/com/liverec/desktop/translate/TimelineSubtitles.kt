package com.liverec.desktop.translate

import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.editing.ExportSlice
import com.liverec.desktop.editing.sanitizeSpeed
import com.liverec.desktop.editing.scaledOffsetMillis
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.recorder.RecordingStorage
import java.io.File
import java.util.Locale

private val WHOLE_SESSION_OUTPUT_NAMES = setOf(
    RecordingStorage.MP4_NAME,
    RecordingStorage.DANMAKU_MP4_NAME,
    RecordingStorage.MKV_NAME,
)

internal fun isWholeSessionVideo(file: File): Boolean =
    file.name.lowercase(Locale.ROOT) in WHOLE_SESSION_OUTPUT_NAMES

private fun resolveConfiguredFfmpegPath(): String {
    val configured = runCatching {
        com.liverec.desktop.monitor.MonitorHost.store.config.value.ffmpegPath
    }.getOrDefault("")
    return FFmpegEngine.resolveFfmpegPath(configured)
}

fun mapSliceSubtitles(
    slices: List<ExportSlice>,
    localCues: (File) -> List<SubtitleCue> = ::loadFileCues,
): List<SubtitleCue> {
    val cache = mutableMapOf<File, List<SubtitleCue>>()
    val mapped = slices.filterNot { it.isStill }.flatMap { slice ->
        val cues = cache.getOrPut(slice.file) { localCues(slice.file) }
        remapSliceCues(cues, slice)
    }.sortedWith(compareBy<SubtitleCue> { it.startMillis }.thenBy { it.endMillis })
    return coalesceAdjacentCues(mapped)
}

fun mapSliceSubtitles(slices: List<ExportSlice>, ffmpegBin: String): List<SubtitleCue> =
    mapSliceSubtitles(slices) { file -> loadFileCues(file, ffmpegBin) }

private fun remapSliceCues(cues: List<SubtitleCue>, slice: ExportSlice): List<SubtitleCue> {
    if (cues.isEmpty()) return emptyList()
    val speed = sanitizeSpeed(slice.speed)
    val curve = slice.speedCurve
    if (!slice.reversed && curve == null && speed == 1f) {
        return remapCues(cues, listOf(SubtitleRange(slice.inMillis, slice.outMillis, slice.atMillis)))
    }
    val outDur = slice.durationMillis
    val srcLen = slice.sourceDurationMillis
    fun mapSrcOffset(off: Long): Long = if (curve != null) {
        curve.sourceToTimelineMillis(off.coerceIn(0L, srcLen), srcLen).coerceIn(0L, outDur)
    } else {
        scaledOffsetMillis(off.coerceIn(0L, srcLen), speed).coerceIn(0L, outDur)
    }
    return cues.mapNotNull { cue ->
        val start = maxOf(cue.startMillis, slice.inMillis)
        val end = minOf(cue.endMillis, slice.outMillis)
        if (end <= start) return@mapNotNull null
        val (outStart, outEnd) = if (slice.reversed) {
            val revStart = (slice.outMillis - end).coerceIn(0L, srcLen)
            val revEnd = (slice.outMillis - start).coerceIn(revStart, srcLen)
            (slice.atMillis + mapSrcOffset(revStart)) to (slice.atMillis + mapSrcOffset(revEnd))
        } else {
            (slice.atMillis + mapSrcOffset(start - slice.inMillis)) to (slice.atMillis + mapSrcOffset(end - slice.inMillis))
        }
        if (outEnd <= outStart) null else cue.copy(startMillis = outStart, endMillis = outEnd)
    }.sortedWith(compareBy<SubtitleCue> { it.startMillis }.thenBy { it.endMillis })
}

internal fun coalesceAdjacentCues(cues: List<SubtitleCue>): List<SubtitleCue> {
    if (cues.size < 2) return cues
    val merged = ArrayList<SubtitleCue>(cues.size)
    for (cue in cues) {
        val prev = merged.lastOrNull()
        if (
            prev != null &&
            prev.endMillis == cue.startMillis &&
            prev.source == cue.source &&
            prev.translation == cue.translation
        ) {
            merged[merged.lastIndex] = prev.copy(endMillis = cue.endMillis)
        } else {
            merged += cue
        }
    }
    return merged
}

/** File-local cues: recorded segments carry a whole-session origin in session.json. */
fun loadFileCues(file: File): List<SubtitleCue> = loadFileCues(file, resolveConfiguredFfmpegPath())

fun loadFileCues(file: File, ffmpegBin: String): List<SubtitleCue> = loadFileCues(file) {
    MediaProbe.probe(it, ffmpegBin).durationMillis
}

fun loadFileCues(file: File, durationOf: (File) -> Long): List<SubtitleCue> {
    if (isWholeSessionVideo(file)) {
        // 整场成片优先读取无损双语 subtitles.jsonl，再回退同名 .srt / session.srt
        val rawCues = loadCuesFor(file, file.parentFile)
        val timeline = com.liverec.desktop.postprocess.SessionMediaTimeline.read(file)
        return if (timeline != null) timeline.mapSourceToMedia(rawCues) else rawCues
    }
    // 切片 clip_NNN.mp4 等文件优先认同名 .srt，绝不回退误挂整场字幕
    val own = loadCuesFor(file)
    if (own.isNotEmpty()) return own
    if (file.extension.lowercase(Locale.ROOT) != "flv") return emptyList()
    val meta = SessionMetaStore.read(file.parentFile) ?: return emptyList()
    val cues = loadCuesFor(null, file.parentFile)
    // 无字幕时立即早退：避免对缺少 span 表的旧 FLV 场次做无意义的逐段 ffprobe 甚至报错中断导出
    if (cues.isEmpty()) return emptyList()
    val span = meta.segments.firstOrNull { it.name == file.name }
    if (span != null) return sliceCues(cues, span.startMillis, span.endMillis)
    // Older recordings lack a span table. Resolve the preceding files, never reuse whole-session
    // captions as local captions for every segment. Unknown duration must fail rather than shift.
    var start = 0L
    for (part in RecordingStorage.segments(file.parentFile)) {
        val length = durationOf(part)
        check(length > 0) { "无法确定旧分段 ${part.name} 的字幕偏移" }
        if (part.name == file.name) return sliceCues(cues, start, start + length)
        start += length
    }
    return emptyList()
}

fun mapPlaylistSubtitles(
    files: List<Pair<File, Long>>,
    localCues: (File) -> List<SubtitleCue> = ::loadFileCues,
): List<SubtitleCue> {
    var cursor = 0L
    val mapped = files.flatMap { (file, duration) ->
        val result = remapCues(localCues(file), listOf(SubtitleRange(0, duration, cursor)))
        cursor += duration
        result
    }.sortedWith(compareBy<SubtitleCue> { it.startMillis }.thenBy { it.endMillis })
    return coalesceAdjacentCues(mapped)
}

fun loadPlaylistCues(files: List<File>, ffmpeg: String): List<SubtitleCue> {
    val durationByFile = LinkedHashMap<File, Long>(files.size)
    val pairs = files.map { file ->
        val dur = MediaProbe.probe(file, ffmpeg).durationMillis
        durationByFile[file] = dur
        file to dur
    }
    return mapPlaylistSubtitles(pairs) { file ->
        loadFileCues(file) { part ->
            durationByFile[part] ?: MediaProbe.probe(part, ffmpeg).durationMillis
        }
    }
}

/**
 * 独立视频源（无录播会话目录）仅加载各自同目录同名 `.srt`，
 * 绝不因为文件恰巧叫 `session.mp4` 或 `.flv` 而误读父目录的 `subtitles.jsonl`、`session.srt` 或 `session.json`。
 */
fun loadStandalonePlaylistCues(files: List<File>, ffmpeg: String): List<SubtitleCue> {
    if (files.isEmpty()) return emptyList()
    if (files.size == 1) return loadCuesFor(files[0], sessionDir = null)
    val pairs = files.map { file ->
        file to MediaProbe.probe(file, ffmpeg).durationMillis
    }
    return mapPlaylistSubtitles(pairs) { file ->
        loadCuesFor(file, sessionDir = null)
    }
}

/** The marked range is in the player's continuous playlist coordinates. */
fun quickClipSlices(files: List<Pair<File, Long>>, start: Long, end: Long): List<ExportSlice> {
    require(start >= 0 && end > start)
    var cursor = 0L
    var output = 0L
    return files.mapNotNull { (file, duration) ->
        require(duration > 0) { "无法确定 ${file.name} 的时长" }
        val from = maxOf(start, cursor)
        val to = minOf(end, cursor + duration)
        val slice = if (to > from) ExportSlice(file, from - cursor, to - cursor, output) else null
        cursor += duration
        if (slice != null) output += slice.durationMillis
        slice
    }
}
