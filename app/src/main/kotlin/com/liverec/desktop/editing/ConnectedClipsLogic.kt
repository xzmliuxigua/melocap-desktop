package com.liverec.desktop.editing

/**
 * Final Cut Pro 风格关联片段（Connected Clips）计算与跟随重映射逻辑。
 *
 * 设计要点：
 * 1. 所有关联对象（音频/文字/画中画/标记）仍保留物化后的 `startAtMillis` / `atMillis`，
 *    确保预览引擎与 `FilmExporter` 零改动、零漂移；
 * 2. 当主轨执行增、删、移、拆、裁时，按「显式锚点优先，否则隐式挂靠当前所在主片段」
 *    重新计算关联对象的时间位置与锚点信息；
 * 3. 删除主片段时，挂靠在其上的关联对象不会静默丢失，而是安全解除锚点并停靠在折叠接缝处。
 */
data class MainSegmentSpan(
    val id: String,
    val startMillis: Long,
    val durationMillis: Long,
    val segment: ClipSegment,
) {
    val endMillis: Long get() = startMillis + durationMillis
}

/** 主轨编辑种类（用于区分裁剪左缘时的内部偏移计算）。 */
enum class MainEditKind {
    INSERT,
    DELETE,
    MOVE,
    SPLIT,
    TRIM_LEFT,
    TRIM_RIGHT,
    SPEED_SCALE,
    GENERIC,
}

/** 主轨变动时，同时给出旧/新锚点定位计算。 */
private data class ResolvedAnchor(
    val segmentId: String,
    val offsetMillis: Long,
    val explicit: Boolean,
)

fun buildSegmentSpans(segments: List<ClipSegment>): List<MainSegmentSpan> {
    var cursor = 0L
    return segments.map { seg ->
        val span = MainSegmentSpan(
            id = seg.id,
            startMillis = cursor,
            durationMillis = seg.durationMillis.coerceAtLeast(0L),
            segment = seg,
        )
        cursor += span.durationMillis
        span
    }
}

/** 根据时间点寻找承载该时刻的主片段及偏移量。 */
fun findHostSpanAt(atMillis: Long, spans: List<MainSegmentSpan>): Pair<MainSegmentSpan, Long>? {
    if (spans.isEmpty()) return null
    val clamped = atMillis.coerceAtLeast(0L)
    val hit = spans.firstOrNull { clamped >= it.startMillis && clamped < it.endMillis }
        ?: spans.lastOrNull { clamped >= it.startMillis }
        ?: spans.first()
    val offset = (clamped - hit.startMillis).coerceAtLeast(0L)
    return hit to offset
}

/** 根据时间点为对象生成显式主片段锚点。 */
fun bindAnchorAt(atMillis: Long, segments: List<ClipSegment>): Pair<String?, Long> {
    val spans = buildSegmentSpans(segments)
    val hit = findHostSpanAt(atMillis, spans) ?: return null to 0L
    return hit.first.id to hit.second
}

private fun resolveEffectiveAnchor(
    atMillis: Long,
    anchorSegmentId: String?,
    anchorOffsetMillis: Long,
    oldSpans: List<MainSegmentSpan>,
    oldById: Map<String, MainSegmentSpan>,
): ResolvedAnchor? {
    if (!anchorSegmentId.isNullOrBlank() && anchorSegmentId in oldById) {
        return ResolvedAnchor(anchorSegmentId, anchorOffsetMillis.coerceAtLeast(0L), explicit = true)
    }
    val hit = findHostSpanAt(atMillis, oldSpans) ?: return null
    return ResolvedAnchor(hit.first.id, hit.second, explicit = false)
}

private fun remapSingleTime(
    oldAtMillis: Long,
    anchorSegmentId: String?,
    anchorOffsetMillis: Long,
    oldSpans: List<MainSegmentSpan>,
    newSpans: List<MainSegmentSpan>,
    editKind: MainEditKind,
    splitRightIdByLeftId: Map<String, Triple<String, String, Long>> = emptyMap(),
): Triple<Long, String?, Long> {
    if (oldSpans.isEmpty()) {
        return Triple(oldAtMillis.coerceAtLeast(0L), anchorSegmentId, anchorOffsetMillis)
    }
    if (newSpans.isEmpty()) {
        return Triple(0L, null, 0L)
    }
    val oldById = oldSpans.associateBy { it.id }
    val newById = newSpans.associateBy { it.id }
    val resolved = resolveEffectiveAnchor(oldAtMillis, anchorSegmentId, anchorOffsetMillis, oldSpans, oldById)
        ?: return Triple(oldAtMillis.coerceAtLeast(0L), null, 0L)
    val oldSpan = oldById[resolved.segmentId] ?: return Triple(oldAtMillis.coerceAtLeast(0L), null, 0L)
    val newSpan = newById[resolved.segmentId]

    // 1. 若原主片段被拆分：左半段映射到 leftId，右半段重挂到 rightId
    val splitInfo = splitRightIdByLeftId[resolved.segmentId]
    if (splitInfo != null) {
        val (leftId, rightId, cutLocalMs) = splitInfo
        if (resolved.offsetMillis >= cutLocalMs) {
            val rightSpan = newById[rightId]
            if (rightSpan != null) {
                val rightOffset = (resolved.offsetMillis - cutLocalMs).coerceAtLeast(0L)
                val newAt = rightSpan.startMillis + rightOffset
                return Triple(
                    newAt,
                    if (resolved.explicit) rightId else null,
                    if (resolved.explicit) rightOffset else 0L,
                )
            }
        } else {
            val leftSpan = newById[leftId]
            if (leftSpan != null) {
                val leftOffset = resolved.offsetMillis.coerceIn(0L, cutLocalMs)
                val newAt = leftSpan.startMillis + leftOffset
                return Triple(
                    newAt,
                    if (resolved.explicit) leftId else null,
                    if (resolved.explicit) leftOffset else 0L,
                )
            }
        }
    }

    // 2. 若原主片段仍存活：根据编辑类型重映射局部偏移与全局起点
    if (newSpan != null) {
        val adjustedOffset = when (editKind) {
            MainEditKind.TRIM_LEFT -> {
                val deltaDuration = newSpan.durationMillis - oldSpan.durationMillis
                // 左缘裁短时 deltaDuration < 0，画面内容向左移，关联片段相对新起点同样前移
                (resolved.offsetMillis + deltaDuration).coerceAtLeast(0L)
            }
            MainEditKind.TRIM_RIGHT -> {
                if (newSpan.durationMillis > 0L) resolved.offsetMillis.coerceAtMost(newSpan.durationMillis) else 0L
            }
            MainEditKind.SPLIT -> {
                if (splitInfo != null) resolved.offsetMillis.coerceAtMost(splitInfo.third) else resolved.offsetMillis
            }
            MainEditKind.SPEED_SCALE -> {
                if (oldSpan.durationMillis > 0L) {
                    ((resolved.offsetMillis.toDouble() / oldSpan.durationMillis.toDouble()) * newSpan.durationMillis.toDouble())
                        .toLong()
                        .coerceIn(0L, newSpan.durationMillis)
                } else 0L
            }
            else -> resolved.offsetMillis
        }
        val newAt = (newSpan.startMillis + adjustedOffset).coerceAtLeast(0L)
        return Triple(
            newAt,
            if (resolved.explicit) newSpan.id else null,
            if (resolved.explicit) adjustedOffset else 0L,
        )
    }

    // 3. 原主片段已被删除：保留关联对象在最近的折叠接缝处，并清空失效锚点
    val oldIndex = oldSpans.indexOfFirst { it.id == oldSpan.id }
    val nextSurvivor = oldSpans.drop(oldIndex + 1).firstOrNull { it.id in newById }?.let { newById[it.id] }
    val prevSurvivor = oldSpans.take(oldIndex).lastOrNull { it.id in newById }?.let { newById[it.id] }
    val seamAt = when {
        nextSurvivor != null -> nextSurvivor.startMillis
        prevSurvivor != null -> prevSurvivor.endMillis
        else -> 0L
    }
    return Triple(seamAt.coerceAtLeast(0L), null, 0L)
}

/**
 * 根据拆分前后列表自动推断 `{原段ID -> (左段ID, 右段ID, 切点局部时长)}`。
 * 兼容两种拆分实现：左段保留原 ID，或 `splitSegment()` 给左右两段都分配新 UUID。
 */
private fun detectSplits(
    oldSpans: List<MainSegmentSpan>,
    newSpans: List<MainSegmentSpan>,
): Map<String, Triple<String, String, Long>> {
    val oldIds = oldSpans.mapTo(HashSet()) { it.id }
    val newById = newSpans.associateBy { it.id }
    val result = HashMap<String, Triple<String, String, Long>>()
    // 情况 A：长度正好 +1（单次拆分：[left, right]）或 +2（段中插入：[left, inserted, right]）
    if (newSpans.size == oldSpans.size + 1 || newSpans.size == oldSpans.size + 2) {
        val delta = newSpans.size - oldSpans.size
        var prefix = 0
        while (prefix < oldSpans.size && oldSpans[prefix].id == newSpans[prefix].id) prefix++
        var suffix = 0
        while (
            suffix < oldSpans.size - prefix &&
            oldSpans[oldSpans.size - 1 - suffix].id == newSpans[newSpans.size - 1 - suffix].id
        ) suffix++
        if (prefix + suffix == oldSpans.size - 1) {
            val oldTarget = oldSpans[prefix]
            val left = newSpans[prefix]
            val right = newSpans[prefix + delta]
            if (left.sourceMatches(oldTarget) && right.sourceMatches(oldTarget)) {
                result[oldTarget.id] = Triple(left.id, right.id, left.durationMillis)
                return result
            }
        }
    }
    // 情况 B：左段沿用原 ID，右段是新 ID
    for (i in 0 until newSpans.size - 1) {
        val left = newSpans[i]
        val right = newSpans[i + 1]
        if (left.id in oldIds && right.id !in oldIds) {
            val oldLeft = oldSpans.firstOrNull { it.id == left.id } ?: continue
            if (left.durationMillis < oldLeft.durationMillis) {
                result[left.id] = Triple(left.id, right.id, left.durationMillis)
            }
        }
    }
    return result.filterValues { newById.containsKey(it.first) && newById.containsKey(it.second) }
}

private fun MainSegmentSpan.sourceMatches(other: MainSegmentSpan): Boolean =
    segment.source == other.segment.source

/**
 * 在主轨发生变化后，把所有关联轨道（独立音频、自由文字、画中画、标记）一起跟着重映射。
 * 当 `project.editorState.connectedClipsFollow == false` 时，仅清理失效锚点，保留原绝对时间。
 */
fun remapConnectedClipsForProject(
    oldProject: ClipProject,
    newSegments: List<ClipSegment>,
    editKind: MainEditKind,
): ClipProject {
    if (!oldProject.editorState.connectedClipsFollow) {
        val survivingIds = newSegments.mapTo(HashSet()) { it.id }
        return oldProject.copy(
            segments = newSegments,
            audioSegments = oldProject.audioSegments.map {
                if (it.anchorSegmentId != null && it.anchorSegmentId !in survivingIds) {
                    it.copy(anchorSegmentId = null, anchorOffsetMillis = 0L)
                } else it
            },
            textOverlays = oldProject.textOverlays.map {
                if (it.anchorSegmentId != null && it.anchorSegmentId !in survivingIds) {
                    it.copy(anchorSegmentId = null, anchorOffsetMillis = 0L)
                } else it
            },
            pipOverlays = oldProject.pipOverlays.map {
                if (it.anchorSegmentId != null && it.anchorSegmentId !in survivingIds) {
                    it.copy(anchorSegmentId = null, anchorOffsetMillis = 0L)
                } else it
            },
            markers = oldProject.markers.map {
                if (it.anchorSegmentId != null && it.anchorSegmentId !in survivingIds) {
                    it.copy(anchorSegmentId = null, anchorOffsetMillis = 0L)
                } else it
            },
        )
    }
    val oldSpans = buildSegmentSpans(oldProject.segments)
    val newSpans = buildSegmentSpans(newSegments)
    val splits = if (editKind == MainEditKind.SPLIT || editKind == MainEditKind.INSERT || editKind == MainEditKind.GENERIC) {
        detectSplits(oldSpans, newSpans)
    } else {
        emptyMap()
    }
    val nextAudio = oldProject.audioSegments.map { a ->
        val (at, aid, off) = remapSingleTime(
            a.startAtMillis, a.anchorSegmentId, a.anchorOffsetMillis, oldSpans, newSpans, editKind, splits,
        )
        a.copy(startAtMillis = at, anchorSegmentId = aid, anchorOffsetMillis = off)
    }
    val nextTexts = oldProject.textOverlays.map { t ->
        val (at, aid, off) = remapSingleTime(
            t.startAtMillis, t.anchorSegmentId, t.anchorOffsetMillis, oldSpans, newSpans, editKind, splits,
        )
        t.copy(startAtMillis = at, anchorSegmentId = aid, anchorOffsetMillis = off)
    }
    val nextPips = oldProject.pipOverlays.map { p ->
        val (at, aid, off) = remapSingleTime(
            p.startAtMillis, p.anchorSegmentId, p.anchorOffsetMillis, oldSpans, newSpans, editKind, splits,
        )
        p.copy(startAtMillis = at, anchorSegmentId = aid, anchorOffsetMillis = off)
    }
    val nextMarkers = oldProject.markers.map { m ->
        val (at, aid, off) = remapSingleTime(
            m.atMillis, m.anchorSegmentId, m.anchorOffsetMillis, oldSpans, newSpans, editKind, splits,
        )
        m.copy(atMillis = at, anchorSegmentId = aid, anchorOffsetMillis = off)
    }.sortedBy { it.atMillis }
    return oldProject.copy(
        segments = newSegments,
        audioSegments = nextAudio,
        textOverlays = nextTexts,
        pipOverlays = nextPips,
        markers = nextMarkers,
    )
}

/** 一键把当前工程内所有未绑定锚点的关联片段绑定到各自所在主片段。 */
fun bindAllConnectedClips(project: ClipProject): ClipProject {
    val segments = project.segments
    if (segments.isEmpty()) return project
    return project.copy(
        audioSegments = project.audioSegments.map { a ->
            val (id, off) = bindAnchorAt(a.startAtMillis, segments)
            a.copy(anchorSegmentId = id, anchorOffsetMillis = off)
        },
        textOverlays = project.textOverlays.map { t ->
            val (id, off) = bindAnchorAt(t.startAtMillis, segments)
            t.copy(anchorSegmentId = id, anchorOffsetMillis = off)
        },
        pipOverlays = project.pipOverlays.map { p ->
            val (id, off) = bindAnchorAt(p.startAtMillis, segments)
            p.copy(anchorSegmentId = id, anchorOffsetMillis = off)
        },
        markers = project.markers.map { m ->
            val (id, off) = bindAnchorAt(m.atMillis, segments)
            m.copy(anchorSegmentId = id, anchorOffsetMillis = off)
        },
    )
}

/** 一键解除所有关联片段的显式主片段锚点（保留当前绝对位置）。 */
fun clearAllConnectedAnchors(project: ClipProject): ClipProject = project.copy(
    audioSegments = project.audioSegments.map { it.copy(anchorSegmentId = null, anchorOffsetMillis = 0L) },
    textOverlays = project.textOverlays.map { it.copy(anchorSegmentId = null, anchorOffsetMillis = 0L) },
    pipOverlays = project.pipOverlays.map { it.copy(anchorSegmentId = null, anchorOffsetMillis = 0L) },
    markers = project.markers.map { it.copy(anchorSegmentId = null, anchorOffsetMillis = 0L) },
)
