package com.liverec.desktop.editing

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.postprocess.SessionMediaTimeline
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.translate.BuiltInSubtitleEngine
import com.liverec.desktop.translate.BuiltInSubtitleRuntime
import com.liverec.desktop.translate.SubtitleCue
import com.liverec.desktop.translate.SubtitleOptions
import com.liverec.desktop.translate.SubtitleRange
import com.liverec.desktop.translate.SubtitleService
import com.liverec.desktop.translate.loadFileCues
import com.liverec.desktop.translate.readSubtitleJsonl
import com.liverec.desktop.translate.remapCues
import com.liverec.desktop.translate.sliceCues
import com.liverec.desktop.translate.subtitleOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.util.Locale
import kotlin.math.roundToLong

private const val TAG = "EditorSubtitleRunner"

/** 项目目录下持久化剪辑工作台字幕的固定文件名（兼容 `subtitles.jsonl` 的 `s/e/x/y` JSONL 契约）。 */
const val EDITOR_SUBTITLES_FILE_NAME = "editor_subtitles.jsonl"

private val WHOLE_SESSION_VIDEO_NAMES = setOf(
    RecordingStorage.MP4_NAME,
    RecordingStorage.DANMAKU_MP4_NAME,
    RecordingStorage.MKV_NAME,
)

/** 剪辑工作台发起字幕识别的作用范围。 */
sealed interface EditorSubtitleScope {
    /** 识别整条时间线的所有视频段。 */
    data object All : EditorSubtitleScope

    /** 仅识别当前选中的单个视频段（其余区间已有字幕完整保留）。 */
    data class Segment(val segmentId: String) : EditorSubtitleScope

    /** 仅识别时间线上 `[startMillis, endMillis)` 指定区间（其余区间已有字幕完整保留）。 */
    data class Range(val startMillis: Long, val endMillis: Long) : EditorSubtitleScope
}

/** 剪辑工作台字幕识别进度快照。 */
data class EditorSubtitleProgress(
    val stage: String,
    val completedSlices: Int,
    val totalSlices: Int,
    val fraction: Float,
    val message: String,
)

/** 剪辑工作台字幕识别执行结果。 */
data class EditorSubtitleResult(
    val cues: List<SubtitleCue>,
    val newlyRecognizedCount: Int,
    val reusedSessionCount: Int,
    val warnings: List<String> = emptyList(),
    /** 只有成功识别或确有场次字幕覆盖的切片才可替换旧字幕。 */
    val replacedRanges: List<ClipRange> = emptyList(),
    val allSlicesSucceeded: Boolean = false,
)

// ───────────────────── 项目级字幕原子持久化 ─────────────────────

fun projectSubtitlesFile(projectDir: File): File = File(projectDir, EDITOR_SUBTITLES_FILE_NAME)

private fun SubtitleCue.isValidCue(): Boolean =
    startMillis >= 0L && endMillis > startMillis && (source.isNotBlank() || translation.isNotBlank())

/**
 * 原子保存剪辑项目字幕到 `projectDir/editor_subtitles.jsonl`（与 `SubtitleStore` 共用 `s/e/x/y` JSONL 格式）。
 */
fun saveProjectSubtitles(projectDir: File, cues: List<SubtitleCue>) {
    val valid = cues.asSequence()
        .filter { it.isValidCue() }
        .sortedWith(compareBy<SubtitleCue> { it.startMillis }.thenBy { it.endMillis })
        .toList()
    val jsonl = valid.joinToString("\n", postfix = if (valid.isEmpty()) "" else "\n") { cue ->
        JSONObject()
            .put("s", cue.startMillis)
            .put("e", cue.endMillis)
            .put("x", cue.source)
            .put("y", cue.translation)
            .toString()
    }
    AtomicFiles.writeTextAtomic(projectSubtitlesFile(projectDir), jsonl, charset = Charsets.UTF_8, sync = true)
}

/**
 * 读取剪辑项目目录中的 `editor_subtitles.jsonl`；自动跳过空行、损坏行与非法时间戳，文件不存在返回空列表。
 */
fun loadProjectSubtitles(projectDir: File): List<SubtitleCue> {
    val file = projectSubtitlesFile(projectDir)
    if (!file.isFile) return emptyList()
    return runCatching {
        file.useLines(Charsets.UTF_8) { lines ->
            lines.mapIndexedNotNull { idx, rawLine ->
                val cleaned = (if (idx == 0) rawLine.removePrefix("\uFEFF") else rawLine).trim()
                if (cleaned.isEmpty()) return@mapIndexedNotNull null
                runCatching {
                    val obj = JSONObject(cleaned)
                    if (!obj.has("s") || !obj.has("e")) return@runCatching null
                    val sRaw = obj.get("s")
                    val eRaw = obj.get("e")
                    if (sRaw !is Number || eRaw !is Number) return@runCatching null
                    val s = sRaw.toLong()
                    val e = eRaw.toLong()
                    val x = obj.optString("x", "")
                    val y = obj.optString("y", "")
                    SubtitleCue(s, e, x, y).takeIf { it.isValidCue() }
                }.getOrNull()
            }.toList().sortedWith(compareBy<SubtitleCue> { it.startMillis }.thenBy { it.endMillis })
        }
    }.getOrDefault(emptyList())
}

/**
 * 清理项目目录下的 `editor_subtitles.jsonl`；文件已不存在或删除成功返回 `true`。
 */
fun clearProjectSubtitles(projectDir: File): Boolean {
    val file = projectSubtitlesFile(projectDir)
    if (!file.exists()) return true
    return file.delete() || !file.exists()
}

// ───────────────────── 局部范围字幕合并与投影 ─────────────────────

/**
 * 局部替换字幕：仅用 [newCues] 替换 [replacedRange] 内的旧字幕，完整保留区间外的所有已有字幕。
 *
 * - 完全位于 [replacedRange] 之外的旧字幕原样保留；
 * - 跨越 [replacedRange] 边界的旧字幕截断区间内部分，保留区间外部分；
 * - [newCues] 夹紧到 [replacedRange] 内，避免因 ASR 边界抖动污染区间外字幕。
 */
fun mergeScopedSubtitles(
    existingCues: List<SubtitleCue>,
    newCues: List<SubtitleCue>,
    replacedRange: ClipRange,
): List<SubtitleCue> {
    val rStart = replacedRange.startMillis.coerceAtLeast(0L)
    val rEnd = replacedRange.endMillis
    if (rEnd <= rStart) {
        return existingCues.filter { it.isValidCue() }
            .sortedWith(compareBy<SubtitleCue> { it.startMillis }.thenBy { it.endMillis })
    }

    val kept = ArrayList<SubtitleCue>(existingCues.size + newCues.size)
    for (cue in existingCues) {
        if (!cue.isValidCue()) continue
        when {
            cue.endMillis <= rStart || cue.startMillis >= rEnd -> {
                kept += cue
            }
            cue.startMillis >= rStart && cue.endMillis <= rEnd -> {
                // 完全落在被替换区间内：丢弃旧字幕
            }
            else -> {
                if (cue.startMillis < rStart) {
                    kept += cue.copy(endMillis = rStart)
                }
                if (cue.endMillis > rEnd) {
                    kept += cue.copy(startMillis = rEnd)
                }
            }
        }
    }

    for (cue in newCues) {
        if (!cue.isValidCue()) continue
        val start = maxOf(cue.startMillis, rStart)
        val end = minOf(cue.endMillis, rEnd)
        if (end > start) {
            kept += cue.copy(startMillis = start, endMillis = end)
        }
    }

    val sorted = kept.sortedWith(compareBy<SubtitleCue> { it.startMillis }.thenBy { it.endMillis })
    return coalesceIdenticalAdjacentCues(sorted)
}

/** 计算指定片段 ID 在时间线上的名义起止区间（找不到返回 `null`）。 */
fun segmentTimelineRangeOf(segments: List<ClipSegment>, segmentId: String): ClipRange? {
    var cursor = 0L
    for (seg in segments) {
        val dur = seg.durationMillis
        if (seg.id == segmentId) {
            return ClipRange(cursor, cursor + dur)
        }
        cursor += dur
    }
    return null
}

/**
 * 复用 `BuiltInSubtitleRuntime` 校验字幕模块配置是否就绪；就绪时返回带明确 `runtimeRoot` 的 [SubtitleOptions]。
 */
fun validateEditorSubtitleConfig(
    config: MonitorConfig,
    recordingsRoot: File = RecordingStorage.root(),
): SubtitleOptions {
    check(config.subtitleModuleEnabled) { "内置字幕模块已卸载关闭，请在设置 → 语音字幕中重新启用" }
    val runtimeRoot = BuiltInSubtitleRuntime.root(recordingsRoot)
    val state = BuiltInSubtitleRuntime.inspect(config, rootDir = runtimeRoot)
    check(state.ready) { state.message }
    return config.subtitleOptions().copy(runtimeRoot = runtimeRoot.absolutePath)
}

internal fun clipSliceToTimelineRange(
    slice: ExportSlice,
    rangeStartMillis: Long,
    rangeEndMillis: Long,
): ExportSlice? {
    val sliceDur = slice.durationMillis
    if (sliceDur <= 0L) return null
    val sliceStart = slice.atMillis
    val sliceEnd = sliceStart + sliceDur
    val ovStart = maxOf(sliceStart, rangeStartMillis)
    val ovEnd = minOf(sliceEnd, rangeEndMillis)
    if (ovEnd <= ovStart) return null
    if (ovStart == sliceStart && ovEnd == sliceEnd) return slice
    if (slice.isStill) {
        return slice.copy(inMillis = 0L, outMillis = ovEnd - ovStart, atMillis = ovStart)
    }

    val localStart = ovStart - sliceStart
    val localEnd = ovEnd - sliceStart
    val speed = sanitizeSpeed(slice.speed)
    val (newIn, newOut) = if (slice.reversed) {
        val revOut = if (localStart == 0L) {
            slice.outMillis
        } else {
            val delta = if (speed == 1f) localStart else (localStart.toDouble() * speed.toDouble()).roundToLong()
            (slice.outMillis - delta).coerceIn(slice.inMillis, slice.outMillis)
        }
        val revIn = if (localEnd == sliceDur) {
            slice.inMillis
        } else {
            val delta = if (speed == 1f) localEnd else (localEnd.toDouble() * speed.toDouble()).roundToLong()
            (slice.outMillis - delta).coerceIn(slice.inMillis, revOut)
        }
        revIn to revOut
    } else {
        val fwdIn = if (localStart == 0L) {
            slice.inMillis
        } else {
            val delta = if (speed == 1f) localStart else (localStart.toDouble() * speed.toDouble()).roundToLong()
            (slice.inMillis + delta).coerceIn(slice.inMillis, slice.outMillis)
        }
        val fwdOut = if (localEnd == sliceDur) {
            slice.outMillis
        } else {
            val delta = if (speed == 1f) localEnd else (localEnd.toDouble() * speed.toDouble()).roundToLong()
            (slice.inMillis + delta).coerceIn(fwdIn, slice.outMillis)
        }
        fwdIn to fwdOut
    }
    if (newOut <= newIn) return null
    return slice.copy(inMillis = newIn, outMillis = newOut, atMillis = ovStart)
}

/**
 * 将单个切片 WAV 音频识别出的本地字幕（坐标系 `[0, slice.sourceDurationMillis]`）按 `slice.speed` 与 `slice.atMillis`
 * 投影回项目时间轴。
 */
internal fun projectSliceRecognizedCues(
    localCues: List<SubtitleCue>,
    slice: ExportSlice,
): List<SubtitleCue> {
    if (localCues.isEmpty()) return emptyList()
    val sourceDur = slice.sourceDurationMillis
    val outDur = slice.durationMillis
    if (sourceDur <= 0L || outDur <= 0L) return emptyList()
    val speed = sanitizeSpeed(slice.speed)

    return localCues.mapNotNull { cue ->
        if (cue.source.isBlank() && cue.translation.isBlank()) return@mapNotNull null
        val clampedStart = cue.startMillis.coerceIn(0L, sourceDur)
        val clampedEnd = cue.endMillis.coerceIn(clampedStart, sourceDur)
        if (clampedEnd <= clampedStart) return@mapNotNull null
        val (relOutStart, relOutEnd) = if (slice.reversed) {
            // 语音识别读取的是正向原声，倒放片段需把源区间内的起止时间戳翻转到时间轴播放顺序
            val revSrcStart = (sourceDur - clampedEnd).coerceIn(0L, sourceDur)
            val revSrcEnd = (sourceDur - clampedStart).coerceIn(revSrcStart, sourceDur)
            val outS = scaledOffsetMillis(revSrcStart, speed).coerceIn(0L, outDur)
            val outE = scaledOffsetMillis(revSrcEnd, speed).coerceIn(outS, outDur)
            outS to outE
        } else {
            val outS = scaledOffsetMillis(clampedStart, speed).coerceIn(0L, outDur)
            val outE = scaledOffsetMillis(clampedEnd, speed).coerceIn(outS, outDur)
            outS to outE
        }
        if (relOutEnd <= relOutStart) return@mapNotNull null
        cue.copy(
            startMillis = slice.atMillis + relOutStart,
            endMillis = slice.atMillis + relOutEnd,
        )
    }.sortedWith(compareBy<SubtitleCue> { it.startMillis }.thenBy { it.endMillis })
}

private fun remapFileCuesThroughSlice(
    fileCues: List<SubtitleCue>,
    slice: ExportSlice,
): List<SubtitleCue> {
    if (fileCues.isEmpty()) return emptyList()
    val speed = sanitizeSpeed(slice.speed)
    if (!slice.reversed && speed == 1f) {
        return remapCues(fileCues, listOf(SubtitleRange(slice.inMillis, slice.outMillis, slice.atMillis)))
    }
    val outDur = slice.durationMillis
    val srcLen = slice.sourceDurationMillis
    return fileCues.mapNotNull { cue ->
        val start = maxOf(cue.startMillis, slice.inMillis)
        val end = minOf(cue.endMillis, slice.outMillis)
        if (end <= start) return@mapNotNull null
        val (outStart, outEnd) = if (slice.reversed) {
            val revStart = (slice.outMillis - end).coerceIn(0L, srcLen)
            val revEnd = (slice.outMillis - start).coerceIn(revStart, srcLen)
            (slice.atMillis + scaledOffsetMillis(revStart, speed).coerceIn(0L, outDur)) to
                (slice.atMillis + scaledOffsetMillis(revEnd, speed).coerceIn(0L, outDur))
        } else {
            (slice.atMillis + scaledOffsetMillis(start - slice.inMillis, speed).coerceIn(0L, outDur)) to
                (slice.atMillis + scaledOffsetMillis(end - slice.inMillis, speed).coerceIn(0L, outDur))
        }
        if (outEnd <= outStart) null else cue.copy(startMillis = outStart, endMillis = outEnd)
    }.sortedWith(compareBy<SubtitleCue> { it.startMillis }.thenBy { it.endMillis })
}

private fun coalesceIdenticalAdjacentCues(cues: List<SubtitleCue>): List<SubtitleCue> {
    if (cues.size < 2) return cues
    val merged = ArrayList<SubtitleCue>(cues.size)
    for (cue in cues) {
        val prev = merged.lastOrNull()
        if (prev != null &&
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

private data class PlannedSegmentSlice(
    val segment: ClipSegment,
    val slice: ExportSlice,
)

private data class ScopePlan(
    val slices: List<PlannedSegmentSlice>,
    val notes: List<String>,
    val hadPlanningFailures: Boolean = false,
)

private data class SuccessfulSubtitleSlice(
    val range: ClipRange,
    val cues: List<SubtitleCue>,
)

private const val EXPORT_ONLY_SLOW_NOTE = "有几段素材是还没转过 MP4 的分段，导出会慢很多"

private fun buildScopePlan(
    project: ClipProject,
    scope: EditorSubtitleScope,
    resolver: (ClipSource) -> ClipMaterial?,
): ScopePlan {
    require(project.segments.isNotEmpty()) { "当前剪辑项目还没有素材，无法识别字幕" }

    val notes = ArrayList<String>()
    when (scope) {
        EditorSubtitleScope.All -> {
            val allSlices = ArrayList<PlannedSegmentSlice>()
            val problems = ArrayList<String>()
            var cursor = 0L

            for ((index, segment) in project.segments.withIndex()) {
                if (segment is ClipSegment.Still) {
                    cursor += segment.durationMillis
                    continue
                }
                val singlePlan = planExport(ClipProject(project.name, listOf(segment)), resolver, includeDisabled = true)
                when (singlePlan) {
                    is ExportPlan.Blocked -> {
                        val prefix = "第 ${index + 1} 段"
                        problems += singlePlan.problems.map { it.replaceFirst("第 1 段", prefix) }
                        // 缺失素材仍占原时间线的位置，不能把后续字幕提前到失败段上。
                        cursor += segment.durationMillis
                    }
                    is ExportPlan.Ready -> {
                        notes += singlePlan.notes
                            .filterNot { it == EXPORT_ONLY_SLOW_NOTE }
                            .map { it.replaceFirst("第 1 段", "第 ${index + 1} 段") }
                        for (s in singlePlan.slices) {
                            if (!s.isStill && s.sourceDurationMillis > 0L && s.durationMillis > 0L) {
                                allSlices += PlannedSegmentSlice(segment, s.copy(atMillis = s.atMillis + cursor))
                            }
                        }
                        cursor += singlePlan.filmMillis
                    }
                }
            }
            notes += problems.map { "$it；已跳过并保留原有字幕" }
            return ScopePlan(allSlices, notes = notes.distinct(), hadPlanningFailures = problems.isNotEmpty())
        }

        is EditorSubtitleScope.Segment -> {
            val targetIdx = project.segments.indexOfFirst { it.id == scope.segmentId }
            require(targetIdx >= 0) { "未找到指定的时间线片段：${scope.segmentId}" }
            val targetSeg = project.segments[targetIdx]

            // 计算目标片段在时间线上的真实起始偏移
            var targetStart = 0L
            for (i in 0 until targetIdx) {
                val prev = project.segments[i]
                if (prev is ClipSegment.Still) {
                    targetStart += prev.durationMillis
                    continue
                }
                val prevPlan = planExport(ClipProject(project.name, listOf(prev)), resolver, includeDisabled = true)
                targetStart += when (prevPlan) {
                    is ExportPlan.Ready -> prevPlan.filmMillis
                    is ExportPlan.Blocked -> prev.durationMillis
                }
            }

            if (targetSeg is ClipSegment.Still) {
                return ScopePlan(
                    slices = emptyList(),
                    notes = listOf("选中片段为静态图片，无语音可识别，已保留原有字幕"),
                )
            }

            val targetPlan = planExport(ClipProject(project.name, listOf(targetSeg)), resolver, includeDisabled = true)
            when (targetPlan) {
                is ExportPlan.Blocked -> {
                    return ScopePlan(
                        slices = emptyList(),
                        notes = targetPlan.problems.map {
                            "${it.replaceFirst("第 1 段", "第 ${targetIdx + 1} 段")}；已跳过并保留原有字幕"
                        },
                        hadPlanningFailures = true,
                    )
                }
                is ExportPlan.Ready -> {
                    notes += targetPlan.notes
                        .filterNot { it == EXPORT_ONLY_SLOW_NOTE }
                        .map { it.replaceFirst("第 1 段", "第 ${targetIdx + 1} 段") }
                    val shifted = targetPlan.slices
                        .filter { !it.isStill && it.sourceDurationMillis > 0L && it.durationMillis > 0L }
                        .map { PlannedSegmentSlice(targetSeg, it.copy(atMillis = it.atMillis + targetStart)) }
                    return ScopePlan(
                        slices = shifted,
                        notes = notes.distinct(),
                    )
                }
            }
        }

        is EditorSubtitleScope.Range -> {
            require(scope.startMillis >= 0L && scope.endMillis > scope.startMillis) {
                "识别时间区间无效：${scope.startMillis}..${scope.endMillis}"
            }
            val scopedSlices = ArrayList<PlannedSegmentSlice>()
            val problems = ArrayList<String>()
            var cursor = 0L

            for ((index, segment) in project.segments.withIndex()) {
                if (segment is ClipSegment.Still) {
                    cursor += segment.durationMillis
                    continue
                }
                val singlePlan = planExport(ClipProject(project.name, listOf(segment)), resolver, includeDisabled = true)
                val segDur = when (singlePlan) {
                    is ExportPlan.Ready -> singlePlan.filmMillis
                    is ExportPlan.Blocked -> segment.durationMillis
                }
                val segStart = cursor
                val segEnd = cursor + segDur
                cursor = segEnd

                val overlapsScope = segEnd > scope.startMillis && segStart < scope.endMillis
                if (!overlapsScope) continue

                when (singlePlan) {
                    is ExportPlan.Blocked -> {
                        problems += singlePlan.problems.map { it.replaceFirst("第 1 段", "第 ${index + 1} 段") }
                    }
                    is ExportPlan.Ready -> {
                        notes += singlePlan.notes
                            .filterNot { it == EXPORT_ONLY_SLOW_NOTE }
                            .map { it.replaceFirst("第 1 段", "第 ${index + 1} 段") }
                        for (s in singlePlan.slices) {
                            if (s.isStill) continue
                            val shifted = s.copy(atMillis = s.atMillis + segStart)
                            val clipped = clipSliceToTimelineRange(shifted, scope.startMillis, scope.endMillis)
                            if (clipped != null && clipped.sourceDurationMillis > 0L && clipped.durationMillis > 0L) {
                                scopedSlices += PlannedSegmentSlice(segment, clipped)
                            }
                        }
                    }
                }
            }

            notes += problems.map { "$it；已跳过并保留原有字幕" }
            return ScopePlan(
                slices = scopedSlices,
                notes = notes.distinct(),
                hadPlanningFailures = problems.isNotEmpty(),
            )
        }
    }
}

private fun tryReuseSessionSubtitles(
    item: PlannedSegmentSlice,
    recordingsRoot: File,
    ffmpegBin: String,
    sessionCueCache: MutableMap<String, List<SubtitleCue>>,
): List<SubtitleCue>? {
    if (item.segment.source.kind != ClipSourceKind.SESSION) return null
    val sessionDir = RecordingStorage.resolveRelative(recordingsRoot, item.segment.source.ref)
        ?: item.slice.file.parentFile
        ?: return null
    val jsonlFile = File(sessionDir, "subtitles.jsonl")
    if (!jsonlFile.isFile) return null

    val cacheKey = runCatching { jsonlFile.canonicalPath }.getOrElse { jsonlFile.absolutePath }
    val rawSessionCues = sessionCueCache.getOrPut(cacheKey) { readSubtitleJsonl(jsonlFile) }
    if (rawSessionCues.isEmpty()) return null

    val sliceFile = item.slice.file
    val fileLocalCues = when {
        sliceFile.name.lowercase(Locale.ROOT) in WHOLE_SESSION_VIDEO_NAMES -> {
            val timeline = SessionMediaTimeline.read(sliceFile)
            if (timeline != null) timeline.mapSourceToMedia(rawSessionCues) else rawSessionCues
        }
        sliceFile.extension.equals("flv", ignoreCase = true) -> {
            val span = SessionMetaStore.read(sessionDir)?.segments?.firstOrNull { it.name == sliceFile.name }
            if (span != null) {
                sliceCues(rawSessionCues, span.startMillis, span.endMillis)
            } else {
                runCatching { loadFileCues(sliceFile, ffmpegBin) }.getOrDefault(emptyList())
            }
        }
        else -> rawSessionCues
    }

    val projected = remapFileCuesThroughSlice(fileLocalCues, item.slice)
    return projected.takeIf { it.isNotEmpty() }
}

// ───────────────────── 剪辑工作台直连内置引擎识别管线 ─────────────────────

/**
 * 剪辑工作台直连内置字幕引擎识别时间线字幕（支持全部 / 选中某一段 / 指定时间区间）。
 *
 * - 利用现有 [planExport] / [ExportSlice] 规划切片；
 * - 若切片来自录播场次且该场次已有覆盖此区间的 `subtitles.jsonl` 且 `forceReRecognize == false`，
 *   直接按倍速与时间线坐标投影复用，节省识别耗时；
 * - 其余切片使用 FFmpeg 精确提取 16kHz 单声道 WAV 临时音频并交给 [BuiltInSubtitleEngine]（或注入的 [transcribeAudio]），
 *   按切片 `speed` 与 `atMillis` 投影回项目时间轴；
 * - 以 [baseCues]（未传时读取项目字幕）为基底，仅替换成功切片，保留失败、无音轨与未触及区间的字幕；
 * - [persistToDisk] 为 `true` 时原子落盘；编辑器可先校验项目/时间线版本，再自行串行保存；
 * - 协程取消立即终止并清理全部临时音频文件。
 */
suspend fun recognizeTimelineSubtitles(
    project: ClipProject,
    projectDir: File,
    recordingsRoot: File,
    config: MonitorConfig,
    scope: EditorSubtitleScope = EditorSubtitleScope.All,
    forceReRecognize: Boolean = false,
    materialOf: ((ClipSource) -> ClipMaterial?)? = null,
    onProgress: (EditorSubtitleProgress) -> Unit = {},
    transcribeAudio: (suspend (audioFile: File, config: MonitorConfig) -> List<SubtitleCue>)? = null,
    extractSliceAudio: (suspend (slice: ExportSlice, outputWav: File, ffmpegBin: String) -> FFmpegEngine.AudioExtractStatus)? = null,
    persistToDisk: Boolean = true,
    baseCues: List<SubtitleCue>? = null,
): EditorSubtitleResult = withContext(Dispatchers.IO) {
    currentCoroutineContext().ensureActive()

    val ffmpegBin = FFmpegEngine.resolveFfmpegPath(config.ffmpegPath)
    val resolver = materialOf ?: ClipMaterialResolver(recordingsRoot, projectDir) { ffmpegBin }::resolve

    onProgress(EditorSubtitleProgress("规划时间线", 0, 0, 0f, "正在分析时间线视频切片…"))
    val plan = buildScopePlan(project, scope, resolver)
    val warnings = plan.notes.toMutableList()
    val existingCues = (baseCues ?: loadProjectSubtitles(projectDir))
        .filter { it.isValidCue() }
        .sortedWith(compareBy<SubtitleCue> { it.startMillis }.thenBy { it.endMillis })

    if (plan.slices.isEmpty()) {
        // 没有实际处理的切片不构成成功识别，不能用空结果覆盖已有字幕。
        currentCoroutineContext().ensureActive()
        if (persistToDisk) saveProjectSubtitles(projectDir, existingCues)
        if (warnings.isEmpty()) {
            warnings += "目标区间内没有包含音轨的视频片段，已保留原有字幕"
        }
        onProgress(EditorSubtitleProgress("完成", 0, 0, 1f, warnings.first()))
        return@withContext EditorSubtitleResult(
            cues = existingCues,
            newlyRecognizedCount = 0,
            reusedSessionCount = 0,
            warnings = warnings.distinct(),
        )
    }

    // 预检哪些切片可直接复用录播场次已有的 subtitles.jsonl
    val reusedByIndex = HashMap<Int, List<SubtitleCue>>()
    if (!forceReRecognize) {
        val sessionCache = HashMap<String, List<SubtitleCue>>()
        plan.slices.forEachIndexed { idx, item ->
            currentCoroutineContext().ensureActive()
            val reused = tryReuseSessionSubtitles(item, recordingsRoot, ffmpegBin, sessionCache)
            if (reused != null) {
                reusedByIndex[idx] = reused
            }
        }
    }

    val needsAsr = reusedByIndex.size < plan.slices.size
    val subtitleOptions: SubtitleOptions? = if (needsAsr) {
        if (transcribeAudio == null) {
            validateEditorSubtitleConfig(config, recordingsRoot)
        } else {
            check(config.subtitleModuleEnabled) { "内置字幕模块已卸载关闭，请在设置 → 语音字幕中重新启用" }
            null
        }
    } else {
        null
    }

    val effectiveExtractor: suspend (ExportSlice, File, String) -> FFmpegEngine.AudioExtractStatus =
        extractSliceAudio ?: { slice, outputWav, bin ->
            // 按原始正向未变速时长提取 WAV，确保倍速与倒放片段均以正向原速识别，随后再按 speed/reversed 投影回时间线
            FFmpegEngine.extractSlicesAudioWavStatus(listOf(slice.copy(speed = 1f, reversed = false)), outputWav, bin)
        }

    val totalSlices = plan.slices.size
    val successfulSlices = ArrayList<SuccessfulSubtitleSlice>()
    var newlyRecognizedCount = 0
    var reusedSessionCount = 0

    var workDir: File? = null
    if (needsAsr) {
        val runtimeRoot = BuiltInSubtitleRuntime.root(recordingsRoot)
        val cacheParent = BuiltInSubtitleRuntime.cacheDir(runtimeRoot).apply { mkdirs() }
        workDir = Files.createTempDirectory(cacheParent.toPath(), "editor-sub-").toFile()
    }

    try {
        for ((idx, item) in plan.slices.withIndex()) {
            currentCoroutineContext().ensureActive()

            val slice = item.slice
            val sliceRange = ClipRange(slice.atMillis, slice.atMillis + slice.durationMillis)
            val reused = reusedByIndex[idx]
            if (reused != null) {
                successfulSlices += SuccessfulSubtitleSlice(sliceRange, reused)
                reusedSessionCount += reused.size
                onProgress(
                    EditorSubtitleProgress(
                        stage = "复用场次字幕",
                        completedSlices = idx + 1,
                        totalSlices = totalSlices,
                        fraction = ((idx + 1f) / totalSlices).coerceIn(0f, 1f),
                        message = "第 ${idx + 1}/$totalSlices 段已复用录播字幕（${reused.size} 条）",
                    ),
                )
                continue
            }

            val tempDir = checkNotNull(workDir)
            val wavFile = File(tempDir, "slice_${idx}.wav")

            onProgress(
                EditorSubtitleProgress(
                    stage = "提取音频",
                    completedSlices = idx,
                    totalSlices = totalSlices,
                    fraction = ((idx + 0.1f) / totalSlices).coerceIn(0f, 1f),
                    message = "正在提取第 ${idx + 1}/$totalSlices 段音频…",
                ),
            )

            try {
                val extractStatus = effectiveExtractor(slice, wavFile, ffmpegBin)
                currentCoroutineContext().ensureActive()

                when (extractStatus) {
                    FFmpegEngine.AudioExtractStatus.NO_AUDIO -> {
                        warnings += "第 ${idx + 1}/$totalSlices 段无音轨，已跳过并保留原有字幕"
                        onProgress(
                            EditorSubtitleProgress(
                                stage = "跳过无音轨",
                                completedSlices = idx + 1,
                                totalSlices = totalSlices,
                                fraction = ((idx + 1f) / totalSlices).coerceIn(0f, 1f),
                                message = "第 ${idx + 1}/$totalSlices 段无音轨，已跳过",
                            ),
                        )
                        continue
                    }
                    FFmpegEngine.AudioExtractStatus.FAILED -> {
                        warnings += "第 ${idx + 1}/$totalSlices 段音频提取失败，已跳过并保留原有字幕"
                        onProgress(
                            EditorSubtitleProgress(
                                stage = "提取失败",
                                completedSlices = idx + 1,
                                totalSlices = totalSlices,
                                fraction = ((idx + 1f) / totalSlices).coerceIn(0f, 1f),
                                message = "第 ${idx + 1}/$totalSlices 段音频提取失败",
                            ),
                        )
                        continue
                    }
                    FFmpegEngine.AudioExtractStatus.OK -> Unit
                }

                onProgress(
                    EditorSubtitleProgress(
                        stage = "语音识别",
                        completedSlices = idx,
                        totalSlices = totalSlices,
                        fraction = ((idx + 0.35f) / totalSlices).coerceIn(0f, 1f),
                        message = "正在识别第 ${idx + 1}/$totalSlices 段语音…",
                    ),
                )

                val localCues = if (transcribeAudio != null) {
                    transcribeAudio(wavFile, config)
                } else {
                    val opts = checkNotNull(subtitleOptions)
                    val asrResult = BuiltInSubtitleEngine.recognize(
                        video = wavFile,
                        options = opts,
                        authorize = { SubtitleService.checkLiveAuthorization(opts) },
                        onProgress = { stage, p ->
                            val sliceFrac = 0.35f + 0.60f * p.coerceIn(0f, 1f)
                            onProgress(
                                EditorSubtitleProgress(
                                    stage = stage,
                                    completedSlices = idx,
                                    totalSlices = totalSlices,
                                    fraction = ((idx + sliceFrac) / totalSlices).coerceIn(0f, 1f),
                                    message = "第 ${idx + 1}/$totalSlices 段：$stage",
                                ),
                            )
                        },
                    )
                    warnings += asrResult.warnings
                    asrResult.cues
                }

                currentCoroutineContext().ensureActive()

                val projected = projectSliceRecognizedCues(localCues, slice)
                // 成功识别为空也可代表确无语音；只有抛错/提取失败才保留该切片的旧字幕。
                successfulSlices += SuccessfulSubtitleSlice(sliceRange, projected)
                newlyRecognizedCount += projected.size

                onProgress(
                    EditorSubtitleProgress(
                        stage = "语音识别",
                        completedSlices = idx + 1,
                        totalSlices = totalSlices,
                        fraction = ((idx + 1f) / totalSlices).coerceIn(0f, 1f),
                        message = "已完成第 ${idx + 1}/$totalSlices 段（识别 ${projected.size} 条）",
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                val message = "第 ${idx + 1}/$totalSlices 段字幕识别失败：${e.message ?: "未知错误"}；已保留原有字幕"
                warnings += message
                AppLog.w(TAG, message, e)
                onProgress(
                    EditorSubtitleProgress(
                        stage = "识别失败",
                        completedSlices = idx + 1,
                        totalSlices = totalSlices,
                        fraction = ((idx + 1f) / totalSlices).coerceIn(0f, 1f),
                        message = message,
                    ),
                )
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    deleteFileQuietly(wavFile)
                }
            }
        }

        currentCoroutineContext().ensureActive()

        val finalCues = successfulSlices.fold(existingCues) { existing, successful ->
            mergeScopedSubtitles(existing, successful.cues, successful.range)
        }

        currentCoroutineContext().ensureActive()
        if (persistToDisk) saveProjectSubtitles(projectDir, finalCues)

        onProgress(
            EditorSubtitleProgress(
                stage = "完成",
                completedSlices = totalSlices,
                totalSlices = totalSlices,
                fraction = 1f,
                message = "字幕识别完成，共 ${finalCues.size} 条",
            ),
        )

        EditorSubtitleResult(
            cues = finalCues,
            newlyRecognizedCount = newlyRecognizedCount,
            reusedSessionCount = reusedSessionCount,
            warnings = warnings.distinct(),
            replacedRanges = mergeCutRanges(successfulSlices.map { it.range }),
            allSlicesSucceeded = !plan.hadPlanningFailures && successfulSlices.size == totalSlices,
        )
    } catch (e: CancellationException) {
        throw e
    } finally {
        val dirToClean = workDir
        if (dirToClean != null) {
            withContext(NonCancellable + Dispatchers.IO) {
                deleteDirWithRetry(dirToClean)
            }
        }
    }
}

private fun deleteFileQuietly(file: File) {
    if (!file.exists()) return
    runCatching { file.delete() }
}

private suspend fun deleteDirWithRetry(dir: File) {
    if (!dir.exists()) return
    var removed = runCatching { dir.deleteRecursively() }.getOrDefault(false)
    repeat(10) {
        if (!removed && dir.exists()) {
            delay(30)
            removed = runCatching { dir.deleteRecursively() }.getOrDefault(false)
        }
    }
    if (!removed && dir.exists()) {
        AppLog.w(TAG, "剪辑字幕临时目录未能立即清理：${dir.absolutePath}")
    }
}
