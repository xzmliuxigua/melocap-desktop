package com.liverec.desktop.translate

import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.editing.ExportSlice
import com.liverec.desktop.player.MediaProbe
import java.io.File

fun mapSliceSubtitles(slices: List<ExportSlice>, localCues: (File)->List<SubtitleCue> = ::loadFileCues): List<SubtitleCue> {
    val cache=mutableMapOf<File,List<SubtitleCue>>()
    return slices.filterNot {it.isStill}.flatMap {slice ->
        remapCues(cache.getOrPut(slice.file) {localCues(slice.file)},listOf(SubtitleRange(slice.inMillis,slice.outMillis,slice.atMillis)))
    }.sortedBy {it.startMillis}
}

/** File-local cues: recorded segments carry a whole-session origin in session.json. */
fun loadFileCues(file: File): List<SubtitleCue> = loadFileCues(file) {
    MediaProbe.probe(it, com.liverec.desktop.postprocess.FFmpegEngine.resolveFfmpegPath()).durationMillis
}

fun loadFileCues(file: File, durationOf: (File) -> Long): List<SubtitleCue> {
    // A cut is file-local even when it still lives beside the original session.
    val own = loadCuesFor(file)
    if (own.isNotEmpty()) return own
    val meta = SessionMetaStore.read(file.parentFile) ?: return emptyList()
    val cues = loadCuesFor(null, file.parentFile)
    if (file.extension.lowercase() != "flv") return cues
    val span = meta.segments.firstOrNull { it.name == file.name }
    if (span != null) return sliceCues(cues, span.startMillis, span.endMillis)
    // Older recordings lack a span table. Resolve the preceding files, never reuse whole-session
    // captions as local captions for every segment. Unknown duration must fail rather than shift.
    var start = 0L
    for (part in com.liverec.desktop.recorder.RecordingStorage.segments(file.parentFile)) {
        val length = durationOf(part)
        check(length > 0) { "无法确定旧分段 ${part.name} 的字幕偏移" }
        if (part.name == file.name) return sliceCues(cues, start, start + length)
        start += length
    }
    return emptyList()
}

fun mapPlaylistSubtitles(files: List<Pair<File,Long>>, localCues: (File)->List<SubtitleCue> = ::loadFileCues): List<SubtitleCue> {
    var cursor=0L
    return files.flatMap { (file,duration) ->
        val result=remapCues(localCues(file),listOf(SubtitleRange(0,duration,cursor)))
        cursor+=duration
        result
    }
}

fun loadPlaylistCues(files: List<File>, ffmpeg: String): List<SubtitleCue> = mapPlaylistSubtitles(files.map {file ->
    file to MediaProbe.probe(file,ffmpeg).durationMillis
})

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
