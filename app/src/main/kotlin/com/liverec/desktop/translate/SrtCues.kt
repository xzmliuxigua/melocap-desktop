package com.liverec.desktop.translate

import java.io.File

/**
 * 读回 SRT 成字幕句。
 *
 * 为什么不用正则一把梭：SRT 的正文可以跨多行，也可以包含 ``-->`` 之外
 * 任意字符（包括数字和空行之间的空白）。按「空行分块」再逐块解析
 * 比逐行匹配稳得多。
 */
fun parseSrt(text: String): List<SubtitleBridge.Cue> {
    val normalized = text.removePrefix("﻿").replace("\r\n", "\n").replace('\r', '\n')
    val out = ArrayList<SubtitleBridge.Cue>()
    for (block in normalized.split(Regex("\n\\s*\n"))) {
        val lines = block.trim().lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) continue
        // 首行可能是序号，也可能直接是时间轴（有些生成器省略序号）
        val timeIndex = lines.indexOfFirst { it.contains("--> ") || it.contains(" -->") }
        if (timeIndex < 0) continue
        val (start, end) = parseSrtTimeRange(lines[timeIndex]) ?: continue
        if (end <= start) continue
        val body = lines.drop(timeIndex + 1).joinToString("\n").trim()
        if (body.isEmpty()) continue
        val parts = body.split('\n')
        out += SubtitleBridge.Cue(
            startMillis = start,
            endMillis = end,
            source = parts.first().trim(),
            translation = parts.drop(1).joinToString("\n").trim(),
        )
    }
    return out.sortedBy { it.startMillis }
}

private fun parseSrtTimeRange(line: String): Pair<Long, Long>? {
    val halves = line.split("-->", limit = 2)
    if (halves.size != 2) return null
    val start = parseSrtTime(halves[0]) ?: return null
    // 结束时间后面可能跟着坐标之类的附加信息，只取第一段
    val end = parseSrtTime(halves[1].trim().substringBefore(' ')) ?: return null
    return start to end
}

private fun parseSrtTime(raw: String): Long? {
    val text = raw.trim()
    val match = Regex("^(\\d+):(\\d{1,2}):(\\d{1,2})[,.](\\d{1,3})$").find(text) ?: return null
    val (h, m, s, ms) = match.destructured
    val millis = ms.padEnd(3, '0').toLong()
    return h.toLong() * 3_600_000 + m.toLong() * 60_000 + s.toLong() * 1_000 + millis
}

/**
 * 给一条正在播放的视频找字幕。
 *
 * 优先用录制会话的 `subtitles.jsonl`（录制期自动字幕的原始产物，
 * 时间轴是整场绝对时间，正好对上播放器的 positionMillis）；
 * 找不到就退回视频旁边的同名 `.srt`（导出片、外部导入的片子都是这种）。
 */
fun loadCuesFor(video: File?, sessionDir: File?): List<SubtitleBridge.Cue> {
    if (sessionDir != null) {
        val jsonl = AutoSubtitleService.readCues(File(sessionDir, AutoSubtitleService.FILE_NAME))
        if (jsonl.isNotEmpty()) return jsonl
    }
    val candidates = buildList {
        video?.let { add(File(it.parentFile, it.nameWithoutExtension + ".srt")) }
        sessionDir?.let { add(File(it, "session.srt")) }
    }
    return candidates.asSequence()
        .firstOrNull { it.isFile && it.length() > 0 }
        ?.let { runCatching { parseSrt(it.readText(Charsets.UTF_8)) }.getOrElse { emptyList() } }
        ?: emptyList()
}

/**
 * 将字幕句列表格式化为标准 SRT 文本格式。
 */
fun formatSrt(cues: List<SubtitleBridge.Cue>): String = buildString {
    cues.forEachIndexed { index, cue ->
        appendLine(index + 1)
        appendLine("${formatSrtTimestamp(cue.startMillis)} --> ${formatSrtTimestamp(cue.endMillis)}")
        if (cue.source.isNotBlank()) appendLine(cue.source)
        if (cue.translation.isNotBlank()) appendLine(cue.translation)
        appendLine()
    }
}

fun formatSrtTimestamp(millis: Long): String {
    val ms = millis % 1000
    val s = (millis / 1000) % 60
    val m = (millis / 60000) % 60
    val h = millis / 3600000
    return String.format("%02d:%02d:%02d,%03d", h, m, s, ms)
}

/**
 * 为切片提取指定时间范围内的字幕，并将时间戳重新平移对齐归零（从 0 开始）。
 */
fun sliceCuesForClip(
    cues: List<SubtitleBridge.Cue>,
    startMillis: Long,
    durationMillis: Long,
): List<SubtitleBridge.Cue> {
    val endMillis = startMillis + durationMillis
    return cues.filter { it.endMillis > startMillis && it.startMillis < endMillis }
        .map { cue ->
            cue.copy(
                startMillis = (cue.startMillis - startMillis).coerceAtLeast(0L),
                endMillis = (cue.endMillis - startMillis).coerceAtMost(durationMillis),
            )
        }
}

