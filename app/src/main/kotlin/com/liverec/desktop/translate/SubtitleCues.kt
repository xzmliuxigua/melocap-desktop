package com.liverec.desktop.translate

import com.liverec.desktop.core.AtomicFiles
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** Relative media milliseconds. Multiline source and translation are lossless in JSONL. */
data class SubtitleCue(val startMillis: Long, val endMillis: Long, val source: String, val translation: String = "")
data class SubtitleRange(val startMillis: Long, val endMillis: Long, val atMillis: Long)
private fun SubtitleCue.valid() = startMillis >= 0 && endMillis > startMillis && (source.isNotBlank() || translation.isNotBlank())

fun parseSrt(text: String): List<SubtitleCue> {
    fun time(raw: String): Long? {
        val m = Regex("""^(\d{1,7}):(\d{1,2}):(\d{1,2})[,.](\d{1,3})(?:\s.*)?$""").matchEntire(raw.trim()) ?: return null
        val (h, min, sec, ms) = m.destructured
        if (min.toInt() > 59 || sec.toInt() > 59) return null
        return h.toLong() * 3600000 + min.toLong() * 60000 + sec.toLong() * 1000 + ms.padEnd(3, '0').toLong()
    }
    val normalized = text.removePrefix("﻿").replace("\r\n", "\n").replace('\r', '\n')
    return normalized.split(Regex("""\n\s*\n""")).mapNotNull { block ->
        val lines = block.trim().lines()
        val i = lines.indexOfFirst { "-->" in it }
        if (i < 0) return@mapNotNull null
        val halves = lines[i].split("-->", limit = 2)
        val start = time(halves[0]) ?: return@mapNotNull null
        val end = time(halves[1]) ?: return@mapNotNull null
        SubtitleCue(start, end, lines.drop(i + 1).joinToString("\n").trim()).takeIf { it.valid() }
    }.sortedBy { it.startMillis }
}

fun srtTime(ms: Long): String {
    val n = ms.coerceAtLeast(0)
    return String.format(Locale.ROOT, "%02d:%02d:%02d,%03d", n / 3600000, n / 60000 % 60, n / 1000 % 60, n % 1000)
}

fun formatSrt(cues: List<SubtitleCue>): String = cues.filter { it.valid() }.sortedBy { it.startMillis }.mapIndexed { i, c ->
    "${i + 1}\n${srtTime(c.startMillis)} --> ${srtTime(c.endMillis)}\n${listOf(c.source, c.translation).filter { it.isNotBlank() }.joinToString("\n")}\n\n"
}.joinToString("")

fun readSubtitleJsonl(file: File): List<SubtitleCue> = if (!file.isFile) emptyList() else runCatching {
    file.useLines(Charsets.UTF_8) { lines ->
        lines.mapNotNull { line ->
            runCatching {
                val j = JSONObject(line)
                SubtitleCue(j.getLong("s"), j.getLong("e"), j.optString("x"), j.optString("y")).takeIf { it.valid() }
            }.getOrNull()
        }.toList().sortedBy { it.startMillis }
    }
}.getOrDefault(emptyList())

fun loadCuesFor(video: File?, sessionDir: File? = null): List<SubtitleCue> {
    sessionDir?.let { readSubtitleJsonl(File(it, "subtitles.jsonl")).takeIf { cues -> cues.isNotEmpty() }?.let { return it } }
    val candidates = listOfNotNull(video?.let { File(it.parentFile, it.nameWithoutExtension + ".srt") }, sessionDir?.let { File(it, "session.srt") })
    for (file in candidates.distinct()) {
        val cues = runCatching { parseSrt(file.readText(Charsets.UTF_8)) }.getOrDefault(emptyList())
        if (cues.isNotEmpty()) return cues
    }
    return emptyList()
}

fun remapCues(cues: List<SubtitleCue>, ranges: List<SubtitleRange>): List<SubtitleCue> = ranges.flatMap { range ->
    cues.mapNotNull { cue ->
        val start = maxOf(cue.startMillis, range.startMillis)
        val end = minOf(cue.endMillis, range.endMillis)
        if (end <= start) null else cue.copy(startMillis = range.atMillis + start - range.startMillis, endMillis = range.atMillis + end - range.startMillis)
    }
}.sortedBy { it.startMillis }

fun sliceCues(cues: List<SubtitleCue>, start: Long, end: Long) = remapCues(cues, listOf(SubtitleRange(start, end, 0)))

/** Prefix maximum end supports overlapping imported captions without scanning the whole recording. */
class SubtitleTrack(cues: List<SubtitleCue>) {
    private val sorted = cues.filter { it.valid() }.sortedBy { it.startMillis }
    private val ends = LongArray(sorted.size).also { array ->
        var max = 0L
        sorted.forEachIndexed { i, cue -> max = maxOf(max, cue.endMillis); array[i] = max }
    }
    fun at(ms: Long): SubtitleCue? {
        var lo = 0
        var hi = sorted.size
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (sorted[mid].startMillis <= ms) lo = mid + 1 else hi = mid
        }
        var i = lo - 1
        while (i >= 0 && ends[i] > ms) {
            if (sorted[i].endMillis > ms) return sorted[i]
            i--
        }
        return null
    }
}

/** Atomic snapshots retain earlier segments; SRT is republished after each completed segment. */
object SubtitleStore {
    @Synchronized fun append(dir: File, offset: Long, cues: List<SubtitleCue>) {
        val shifted = cues.filter { it.valid() }.map { it.copy(startMillis = Math.addExact(it.startMillis, offset), endMillis = Math.addExact(it.endMillis, offset)) }
        replace(dir, (readSubtitleJsonl(File(dir, "subtitles.jsonl")) + shifted).distinct())
    }
    @Synchronized fun replace(dir: File, cues: List<SubtitleCue>) {
        val valid = cues.filter { it.valid() }.sortedBy { it.startMillis }
        val json = valid.joinToString("\n", postfix = if (valid.isEmpty()) "" else "\n") { cue ->
            JSONObject().put("s", cue.startMillis).put("e", cue.endMillis).put("x", cue.source).put("y", cue.translation).toString()
        }
        AtomicFiles.writeTextAtomic(File(dir, "subtitles.jsonl"), json, sync = true)
        AtomicFiles.writeTextAtomic(File(dir, "session.srt"), formatSrt(valid), sync = true)
    }
}

/** A project copy must carry its captions under the new media filename. */
fun copySubtitleSidecar(sourceVideo: File, targetVideo: File) {
    val source = File(sourceVideo.parentFile, sourceVideo.nameWithoutExtension + ".srt")
    if (!source.isFile) return
    val target = File(targetVideo.parentFile, targetVideo.nameWithoutExtension + ".srt")
    check(!target.exists()) { "同名字幕已存在：${target.name}" }
    AtomicFiles.writeTextAtomic(target, source.readText(Charsets.UTF_8))
}
