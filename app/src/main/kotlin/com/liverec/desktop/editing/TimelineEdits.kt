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
            val speed = sanitizeSpeed(segment.speed)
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
            if (segment.reversed) {
                when (edge) {
                    // 倒放片段左边缘对应 outMillis，右边缘对应 inMillis。
                    TrimEdge.LEFT -> {
                        val end = (segment.outMillis - sourceDelta)
                            .coerceIn(segment.inMillis + minSourceMillis, maxBound)
                        segment.copy(range = ClipRange(segment.inMillis, end))
                    }
                    TrimEdge.RIGHT -> {
                        val maxStart = (segment.outMillis - minSourceMillis).coerceAtLeast(0L)
                        val start = (segment.inMillis - sourceDelta).coerceIn(0L, maxStart)
                        val end = maxOf(segment.outMillis, start + minSourceMillis)
                        segment.copy(range = ClipRange(start, end))
                    }
                }
            } else {
                when (edge) {
                    TrimEdge.RIGHT -> {
                        val end = (segment.outMillis + sourceDelta)
                            .coerceIn(segment.inMillis + minSourceMillis, maxBound)
                        segment.copy(range = ClipRange(segment.inMillis, end))
                    }
                    TrimEdge.LEFT -> {
                        val maxStart = (segment.outMillis - minSourceMillis).coerceAtLeast(0L)
                        val start = (segment.inMillis + sourceDelta).coerceIn(0L, maxStart)
                        val end = maxOf(segment.outMillis, start + minSourceMillis)
                        segment.copy(range = ClipRange(start, end))
                    }
                }
            }
        }
        is ClipSegment.Still -> {
            val raw = when (edge) {
                TrimEdge.RIGHT -> segment.durationMillis + deltaMillis
                TrimEdge.LEFT -> segment.durationMillis - deltaMillis
            }
            segment.copy(
                durationMillis = raw.coerceIn(ClipProject.MIN_STILL_MILLIS, ClipProject.MAX_STILL_MILLIS),
            )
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
            target.copy(durationMillis = kept)
        }
        is ClipSegment.Video -> {
            val speed = sanitizeSpeed(target.speed)
            val keptTimeline = when (edge) {
                TrimEdge.LEFT -> segDuration - offset
                TrimEdge.RIGHT -> offset
            }
            if (keptTimeline < MIN_VIDEO_MILLIS) return null
            val sourceOffset = if (speed == 1f) {
                offset
            } else {
                kotlin.math.round(offset.toDouble() * speed.toDouble()).toLong()
            }
            if (sourceOffset <= 0L || sourceOffset >= target.sourceDurationMillis) return null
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
            val candidate = target.copy(range = nextRange)
            if (candidate.durationMillis < MIN_VIDEO_MILLIS) return null
            candidate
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
    return splitSegment(target, located.second) != null
}
