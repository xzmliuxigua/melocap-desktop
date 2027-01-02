package com.liverec.desktop.editing

/**
 * 时间线编辑的纯函数：把素材插到某个时刻、把片段某一边拖长拖短。
 *
 * 这两个动作都来自界面手势，但**边界规则不能写在手势里** —— 手势一旦算错，
 * 表现出来是「拖一下素材，时间线上多出个 0.05 秒的碎片」或者「拖动边缘把片段
 * 拉成负数」，不会抛异常，只会静默地写进草稿。
 */

/** 从片段的哪一边拖动。 */
enum class TrimEdge { LEFT, RIGHT }

/** 视频片段最短 100 毫秒 —— 再短就看不见内容，只会让命中区和导出参数都变得荒唐。 */
const val MIN_VIDEO_MILLIS: Long = 100L

/** 插入结果：新的片段列表，以及新片段落在第几位（界面据此选中它）。 */
data class DropResult(val segments: List<ClipSegment>, val insertedIndex: Int)

/**
 * 把 [segment] 插到成片时间轴的 [timeMs] 处。
 *
 * 规则：
 * - [timeMs] <= 0 插到最前；[timeMs] >= 总时长追加到末尾；
 * - 落在两段接缝上就是插在那里；
 * - 落在某段内部时，剪映式做法是**先把那段拆开再插进去**。拆开会产生不足
 *   [MIN_VIDEO_MILLIS] 的残段（视频）或不足 `MIN_STILL_MILLIS` 的一半（图片）时，
 *   退回到最近的段边界插入，而不是留下碎片。
 */
fun insertAtTime(segments: List<ClipSegment>, timeMs: Long, segment: ClipSegment): DropResult {
    val cleanSegment = sanitizeClipSegment(segment) ?: return DropResult(segments, -1)
    val total = totalDurationMs(segments)
    if (segments.isEmpty() || timeMs <= 0L) {
        return DropResult(listOf(cleanSegment) + segments, 0)
    }
    if (timeMs >= total) {
        return DropResult(segments + cleanSegment, segments.size)
    }

    var cursor = 0L
    for ((index, existing) in segments.withIndex()) {
        val next = cursor + existing.durationMillis
        if (timeMs < next) {
            val offset = timeMs - cursor
            val halves = splitSegment(existing, offset)
            return if (halves != null) {
                val (first, second) = halves
                DropResult(
                    segments.toMutableList().apply {
                        set(index, first)
                        add(index + 1, cleanSegment)
                        add(index + 2, second)
                    },
                    index + 1,
                )
            } else {
                val at = if (offset * 2 < existing.durationMillis) index else index + 1
                DropResult(segments.toMutableList().apply { add(at, cleanSegment) }, at)
            }
        }
        cursor = next
    }
    return DropResult(segments + cleanSegment, segments.size)
}

/**
 * 拖动 [segment] 的 [edge] 边 [deltaMillis] 毫秒（右移为正）。
 *
 * 视频改 `inMillis` / `outMillis`，图片改 `durationMillis`。所有结果都夹进合法区间：
 * 视频不越过素材零点、不短于 [MIN_VIDEO_MILLIS]；图片夹进 1 秒..10 分钟。
 * `id` 与 `source` 原样保留，否则选中态与「已添加」判定都会丢。
 */
fun resizeSegment(
    segment: ClipSegment,
    edge: TrimEdge,
    deltaMillis: Long,
    maxOutMillis: Long = Long.MAX_VALUE,
): ClipSegment =
    when (segment) {
        is ClipSegment.Video -> {
            val oldDur = segment.durationMillis
            val speed = segment.speedCurve?.averageSpeed() ?: sanitizeSpeed(segment.speed)
            val minSourceMillis = if (speed == 1f) {
                MIN_VIDEO_MILLIS
            } else {
                kotlin.math.ceil(MIN_VIDEO_MILLIS.toDouble() * speed.toDouble()).toLong().coerceAtLeast(1L)
            }
            val sourceDelta = if (speed == 1f) {
                deltaMillis
            } else {
                kotlin.math.round(deltaMillis.toDouble() * speed.toDouble()).toLong()
            }
            val maxBound = maxOutMillis.coerceAtLeast(segment.inMillis + minSourceMillis)
            val nextRange = if (segment.reversed) {
                when (edge) {
                    TrimEdge.LEFT -> {
                        val end = (segment.outMillis - sourceDelta)
                            .coerceIn(segment.inMillis + minSourceMillis, maxBound)
                        ClipRange(segment.inMillis, end)
                    }
                    TrimEdge.RIGHT -> {
                        val maxStart = (segment.outMillis - minSourceMillis).coerceAtLeast(0L)
                        val start = (segment.inMillis - sourceDelta).coerceIn(0L, maxStart)
                        val end = maxOf(segment.outMillis, start + minSourceMillis)
                        ClipRange(start, end)
                    }
                }
            } else {
                when (edge) {
                    TrimEdge.RIGHT -> {
                        val end = (segment.outMillis + sourceDelta)
                            .coerceIn(segment.inMillis + minSourceMillis, maxBound)
                        ClipRange(segment.inMillis, end)
                    }
                    TrimEdge.LEFT -> {
                        val maxStart = (segment.outMillis - minSourceMillis).coerceAtLeast(0L)
                        val start = (segment.inMillis + sourceDelta).coerceIn(0L, maxStart)
                        val end = maxOf(segment.outMillis, start + minSourceMillis)
                        ClipRange(start, end)
                    }
                }
            }
            val resizedBase = segment.copy(range = nextRange)
            val newDur = resizedBase.durationMillis
            val nextKf = if (segment.keyframes.isEmpty) ClipKeyframes.EMPTY else {
                when (edge) {
                    TrimEdge.LEFT -> {
                        val shift = (oldDur - newDur).coerceAtLeast(0L)
                        if (newDur <= oldDur) segment.keyframes.trimRange(shift, newDur)
                        else segment.keyframes.sanitized(newDur)
                    }
                    TrimEdge.RIGHT -> segment.keyframes.trimRange(0L, newDur)
                }
            }
            resizedBase.copy(keyframes = nextKf)
        }
        is ClipSegment.Still -> {
            val oldDur = segment.durationMillis
            val raw = when (edge) {
                TrimEdge.RIGHT -> oldDur + deltaMillis
                TrimEdge.LEFT -> oldDur - deltaMillis
            }
            val newDur = raw.coerceIn(ClipProject.MIN_STILL_MILLIS, ClipProject.MAX_STILL_MILLIS)
            val nextKf = if (segment.keyframes.isEmpty) ClipKeyframes.EMPTY else {
                when (edge) {
                    TrimEdge.LEFT -> {
                        val shift = (oldDur - newDur).coerceAtLeast(0L)
                        if (newDur <= oldDur) segment.keyframes.trimRange(shift, newDur)
                        else segment.keyframes.sanitized(newDur)
                    }
                    TrimEdge.RIGHT -> segment.keyframes.trimRange(0L, newDur)
                }
            }
            segment.copy(durationMillis = newDur, keyframes = nextKf)
        }
    }

/**
 * 裁剪至播放头（剪映 `Q` 裁左并波纹前移 / `W` 裁右），返回 `(新片段列表, 裁剪后播放头时刻)`；
 * 若播放头落在片段端点或保留侧不足最小时长则安全返回 null。
 */
fun trimSegmentToPlayhead(
    segments: List<ClipSegment>,
    playheadMillis: Long,
    edge: TrimEdge,
): Pair<List<ClipSegment>, Long>? {
    val located = resolvePlayheadSegment(segments, playheadMillis) ?: return null
    val index = located.first
    val offset = located.second
    val target = segments.getOrNull(index) ?: return null
    val segStart = clipOffsetOf(segments, index)
    val segDuration = target.durationMillis
    if (offset <= 0L || offset >= segDuration) return null

    val trimmed: ClipSegment = when (target) {
        is ClipSegment.Still -> {
            val kept = when (edge) {
                TrimEdge.LEFT -> segDuration - offset
                TrimEdge.RIGHT -> offset
            }
            if (kept < ClipProject.MIN_STILL_MILLIS) return null
            val nextKf = if (target.keyframes.isEmpty) ClipKeyframes.EMPTY else {
                when (edge) {
                    TrimEdge.LEFT -> target.keyframes.trimRange(offset, kept)
                    TrimEdge.RIGHT -> target.keyframes.trimRange(0L, kept)
                }
            }
            target.copy(durationMillis = kept, keyframes = nextKf)
        }
        is ClipSegment.Video -> {
            val speed = sanitizeSpeed(target.speed)
            val keptTimeline = when (edge) {
                TrimEdge.LEFT -> segDuration - offset
                TrimEdge.RIGHT -> offset
            }
            if (keptTimeline < MIN_VIDEO_MILLIS) return null
            val sourceDuration = target.sourceDurationMillis
            val curve = target.speedCurve
            val sourceOffset = if (curve != null) {
                curve.timelineToSourceMillis(offset, sourceDuration)
            } else if (speed == 1f) {
                offset
            } else {
                kotlin.math.round(offset.toDouble() * speed.toDouble()).toLong()
            }
            if (sourceOffset <= 0L || sourceOffset >= sourceDuration) return null
            val uCut = (sourceOffset.toDouble() / sourceDuration.coerceAtLeast(1L).toDouble()).toFloat().coerceIn(0f, 1f)
            val nextCurve = when (edge) {
                TrimEdge.LEFT -> curve?.sliceForSubRange(uCut, 1f, reversed = false)
                TrimEdge.RIGHT -> curve?.sliceForSubRange(0f, uCut, reversed = false)
            }
            val nextRange = when (edge) {
                TrimEdge.LEFT -> if (target.reversed) {
                    ClipRange(target.inMillis, target.outMillis - sourceOffset)
                } else {
                    ClipRange(target.inMillis + sourceOffset, target.outMillis)
                }
                TrimEdge.RIGHT -> if (target.reversed) {
                    ClipRange(target.outMillis - sourceOffset, target.outMillis)
                } else {
                    ClipRange(target.inMillis, target.inMillis + sourceOffset)
                }
            }
            val baseCandidate = target.copy(range = nextRange, speedCurve = nextCurve)
            val candidateDur = baseCandidate.durationMillis
            if (candidateDur < MIN_VIDEO_MILLIS) return null
            val nextKf = if (target.keyframes.isEmpty) ClipKeyframes.EMPTY else {
                when (edge) {
                    TrimEdge.LEFT -> target.keyframes.trimRange(offset, candidateDur)
                    TrimEdge.RIGHT -> target.keyframes.trimRange(0L, candidateDur)
                }
            }
            baseCandidate.copy(keyframes = nextKf)
        }
    }
    val nextSegments = segments.toMutableList().apply { set(index, trimmed) }
    val nextPlayhead = when (edge) {
        TrimEdge.LEFT -> segStart
        TrimEdge.RIGHT -> segStart + trimmed.durationMillis
    }
    return nextSegments to nextPlayhead
}

/** 跳转到相邻片段接缝（`[ / ↑` 上一接缝，` ] / ↓` 下一接缝）。 */
fun adjacentSeamMillis(
    segments: List<ClipSegment>,
    playheadMillis: Long,
    forward: Boolean,
): Long {
    if (segments.isEmpty()) return 0L
    val seams = ArrayList<Long>(segments.size + 1)
    var cursor = 0L
    seams += 0L
    for (seg in segments) {
        cursor += seg.durationMillis
        seams += cursor
    }
    return if (forward) {
        seams.firstOrNull { it > playheadMillis } ?: cursor
    } else {
        seams.lastOrNull { it < playheadMillis } ?: 0L
    }
}

/** 切换选中片段的启用/禁用状态（禁用片段导出时跳过）。 */
fun toggleSegmentDisabled(segments: List<ClipSegment>, index: Int): List<ClipSegment> {
    val seg = segments.getOrNull(index) ?: return segments
    val updated = when (seg) {
        is ClipSegment.Video -> seg.copy(disabled = !seg.disabled)
        is ClipSegment.Still -> seg.copy(disabled = !seg.disabled)
    }
    return segments.toMutableList().apply { set(index, updated) }
}

/** 切换选中视频片段的倒放状态（图片片段保持不变）。 */
fun toggleSegmentReversed(segments: List<ClipSegment>, index: Int): List<ClipSegment> {
    val seg = segments.getOrNull(index) as? ClipSegment.Video ?: return segments
    return segments.toMutableList().apply { set(index, seg.copy(reversed = !seg.reversed)) }
}

/** 切换选中视频片段的静音状态（图片片段保持不变）。 */
fun toggleSegmentMuted(segments: List<ClipSegment>, index: Int): List<ClipSegment> {
    val seg = segments.getOrNull(index) as? ClipSegment.Video ?: return segments
    return segments.toMutableList().apply { set(index, seg.copy(muted = !seg.muted)) }
}

/**
 * 播放头所在位置是否真的能切开（会成功产出两段）。
 *
 * 工具条的分割键应该用它做亮态门控 —— 用 `selectedIndex in segments.indices` 会让
 * 选中了但播放头贴在边界时按钮亮着却切不出东西，而 `onSplit` 又只看播放头、
 * 完全不看选中，两边语义对不上。
 */
fun canSplitAt(segments: List<ClipSegment>, playheadMs: Long): Boolean {
    val located = resolvePlayheadSegment(segments, playheadMs) ?: return false
    val target = segments.getOrNull(located.first) ?: return false
    val splitOffsetMs = located.second
    val duration = target.durationMillis
    if (splitOffsetMs <= 0L || splitOffsetMs >= duration) return false
    return when (target) {
        is ClipSegment.Still ->
            splitOffsetMs >= ClipProject.MIN_STILL_MILLIS &&
                duration - splitOffsetMs >= ClipProject.MIN_STILL_MILLIS
        is ClipSegment.Video -> {
            if (splitOffsetMs < MIN_VIDEO_MILLIS || duration - splitOffsetMs < MIN_VIDEO_MILLIS) {
                return false
            }
            val sourceDuration = target.sourceDurationMillis
            val curve = target.speedCurve
            val speed = sanitizeSpeed(target.speed)
            val sourceOffset = if (curve != null) {
                curve.timelineToSourceMillis(splitOffsetMs, sourceDuration)
            } else if (speed == 1f) {
                splitOffsetMs
            } else {
                kotlin.math.round(splitOffsetMs.toDouble() * speed.toDouble()).toLong()
            }
            if (sourceOffset <= 0L || sourceOffset >= sourceDuration) return false
            if (curve != null) {
                val uSplit = (sourceOffset.toDouble() / sourceDuration.coerceAtLeast(1L).toDouble()).toFloat().coerceIn(0f, 1f)
                curve.sliceForSubRange(0f, uSplit).outputDurationMillis(sourceOffset) >= MIN_VIDEO_MILLIS &&
                    curve.sliceForSubRange(uSplit, 1f).outputDurationMillis(sourceDuration - sourceOffset) >= MIN_VIDEO_MILLIS
            } else {
                scaledDurationMillis(sourceOffset, speed) >= MIN_VIDEO_MILLIS &&
                    scaledDurationMillis(sourceDuration - sourceOffset, speed) >= MIN_VIDEO_MILLIS
            }
        }
    }
}

/**
 * 零分配判断播放头处能否向 [edge] 裁剪（与 [trimSegmentToPlayhead] 边界完全一致，
 * 供播放器推进时每帧安全门控而不再克隆整条片段列表）。
 */
fun canTrimSegmentAtPlayhead(
    segments: List<ClipSegment>,
    playheadMillis: Long,
    edge: TrimEdge,
): Boolean {
    val located = resolvePlayheadSegment(segments, playheadMillis) ?: return false
    val target = segments.getOrNull(located.first) ?: return false
    val offset = located.second
    val segDuration = target.durationMillis
    if (offset <= 0L || offset >= segDuration) return false
    return when (target) {
        is ClipSegment.Still -> {
            val kept = if (edge == TrimEdge.LEFT) segDuration - offset else offset
            kept >= ClipProject.MIN_STILL_MILLIS
        }
        is ClipSegment.Video -> {
            val speed = sanitizeSpeed(target.speed)
            val keptTimeline = if (edge == TrimEdge.LEFT) segDuration - offset else offset
            if (keptTimeline < MIN_VIDEO_MILLIS) return false
            val sourceDuration = target.sourceDurationMillis
            val curve = target.speedCurve
            val sourceOffset = if (curve != null) {
                curve.timelineToSourceMillis(offset, sourceDuration)
            } else if (speed == 1f) {
                offset
            } else {
                kotlin.math.round(offset.toDouble() * speed.toDouble()).toLong()
            }
            if (sourceOffset <= 0L || sourceOffset >= sourceDuration) return false
            if (curve != null) {
                val uCut = (sourceOffset.toDouble() / sourceDuration.coerceAtLeast(1L).toDouble()).toFloat().coerceIn(0f, 1f)
                val keptOut = when (edge) {
                    TrimEdge.LEFT -> curve.sliceForSubRange(uCut, 1f).outputDurationMillis(sourceDuration - sourceOffset)
                    TrimEdge.RIGHT -> curve.sliceForSubRange(0f, uCut).outputDurationMillis(sourceOffset)
                }
                keptOut >= MIN_VIDEO_MILLIS
            } else {
                val keptSource = when (edge) {
                    TrimEdge.LEFT -> sourceDuration - sourceOffset
                    TrimEdge.RIGHT -> sourceOffset
                }
                scaledDurationMillis(keptSource, speed) >= MIN_VIDEO_MILLIS
            }
        }
    }
}

/** 按片段 ID 集合批量删除时间线片段。 */
fun deleteSegmentsByIds(
    segments: List<ClipSegment>,
    ids: Set<String>,
): List<ClipSegment> {
    if (ids.isEmpty() || segments.isEmpty()) return segments
    val remaining = segments.filterNot { it.id in ids }
    return if (remaining.size == segments.size) segments else remaining
}

/**
 * 按片段 ID 集合批量切换「已禁用」状态。
 *
 * 规则：若选中片段中有任意一段处于启用状态，则整批设为禁用；若全部已禁用，则整批恢复启用。
 */
fun toggleSegmentsDisabledByIds(
    segments: List<ClipSegment>,
    ids: Set<String>,
): List<ClipSegment> {
    if (ids.isEmpty() || segments.isEmpty()) return segments
    val selected = segments.filter { it.id in ids }
    if (selected.isEmpty()) return segments
    val targetDisabled = selected.any { !it.disabled }
    var changed = false
    val updated = segments.map { seg ->
        if (seg.id !in ids || seg.disabled == targetDisabled) {
            seg
        } else {
            changed = true
            when (seg) {
                is ClipSegment.Video -> seg.copy(disabled = targetDisabled)
                is ClipSegment.Still -> seg.copy(disabled = targetDisabled)
            }
        }
    }
    return if (changed) updated else segments
}

/**
 * 按片段 ID 集合批量切换视频片段「静音」状态（图片片段无音轨，自动跳过）。
 *
 * 规则：若选中视频中有任意一段未静音，则整批静音；若全部已静音，则整批取消静音。
 */
fun toggleSegmentsMutedByIds(
    segments: List<ClipSegment>,
    ids: Set<String>,
): List<ClipSegment> {
    if (ids.isEmpty() || segments.isEmpty()) return segments
    val selectedVideos = segments.filterIsInstance<ClipSegment.Video>().filter { it.id in ids }
    if (selectedVideos.isEmpty()) return segments
    val targetMuted = selectedVideos.any { !it.muted }
    var changed = false
    val updated = segments.map { seg ->
        if (seg is ClipSegment.Video && seg.id in ids && seg.muted != targetMuted) {
            changed = true
            seg.copy(muted = targetMuted)
        } else {
            seg
        }
    }
    return if (changed) updated else segments
}

/**
 * 按片段 ID 集合复制选中片段，并按原时间线顺序紧跟在最后一个被选片段之后插入。
 */
fun duplicateSegmentsByIds(
    segments: List<ClipSegment>,
    ids: Set<String>,
): List<ClipSegment> {
    if (ids.isEmpty() || segments.isEmpty()) return segments
    var lastSelectedIndex = -1
    val copies = mutableListOf<ClipSegment>()
    segments.forEachIndexed { index, seg ->
        if (seg.id in ids) {
            lastSelectedIndex = index
            val newId = java.util.UUID.randomUUID().toString()
            copies += when (seg) {
                is ClipSegment.Video -> seg.copy(id = newId)
                is ClipSegment.Still -> seg.copy(id = newId)
            }
        }
    }
    if (copies.isEmpty() || lastSelectedIndex < 0) return segments
    val result = ArrayList<ClipSegment>(segments.size + copies.size)
    result.addAll(segments.subList(0, lastSelectedIndex + 1))
    result.addAll(copies)
    if (lastSelectedIndex + 1 < segments.size) {
        result.addAll(segments.subList(lastSelectedIndex + 1, segments.size))
    }
    return result
}

/**
 * 将 [ids] 对应的多选片段（保持它们原有相对顺序）作为一个整体移动到目标插入槽位 [targetSlot]
 *（`0..remaining.size`，对应移走选中组后剩余列表中的插入位置）。
 */
fun reorderSegmentsGroup(
    segments: List<ClipSegment>,
    ids: Set<String>,
    targetSlot: Int,
): List<ClipSegment> {
    if (ids.isEmpty() || segments.size <= 1) return segments
    val selected = ArrayList<ClipSegment>(ids.size)
    val remaining = ArrayList<ClipSegment>(segments.size)
    for (seg in segments) {
        if (seg.id in ids) selected += seg else remaining += seg
    }
    if (selected.isEmpty() || remaining.isEmpty()) return segments
    val safeSlot = targetSlot.coerceIn(0, remaining.size)
    val out = ArrayList<ClipSegment>(segments.size)
    out.addAll(remaining.subList(0, safeSlot))
    out.addAll(selected)
    out.addAll(remaining.subList(safeSlot, remaining.size))
    return if (out == segments) segments else out
}

