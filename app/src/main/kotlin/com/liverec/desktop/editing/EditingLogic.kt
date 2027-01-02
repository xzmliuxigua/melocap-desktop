package com.liverec.desktop.editing

import java.util.UUID

/**
 * 剪映风格剪辑核心纯函数逻辑层。
 *
 * 不依赖任何 Compose 运行态，专注处理时间线上的切片分割、重排、删除、
 * 总时长换算与播放指针段落映射，所有算术与边界行为均可独立在 JVM 上验证。
 */

/**
 * 在 [splitOffsetMs] 处（相对于该切片自身起点的毫秒偏移）将 [segment] 分割为前后两段。
 *
 * 边界规则：
 * - 当偏移 <= 0 或 >= 片段时长时返回 null，避免产生 0 毫秒的无效空残片；
 * - 图片的任一半短于 [ClipProject.MIN_STILL_MILLIS] 时同样返回 null —— 那种草稿
 *   一读盘就会被 `sanitizeClipSegment` 抬高，内存与磁盘会不一致；
 * - 分割后的两个子切片均自动分配独立的全局唯一 UUID，防止时间线重组时 Key 冲突；
 * - 原素材来源 ([ClipSegment.source]) 保持不变。
 */
fun splitSegment(segment: ClipSegment, splitOffsetMs: Long): Pair<ClipSegment, ClipSegment>? {
    val duration = segment.durationMillis
    if (splitOffsetMs <= 0L || splitOffsetMs >= duration) return null
    return when (segment) {
        is ClipSegment.Video -> {
            if (splitOffsetMs < MIN_VIDEO_MILLIS || duration - splitOffsetMs < MIN_VIDEO_MILLIS) {
                return null
            }
            val speed = sanitizeSpeed(segment.speed)
            val sourceDuration = segment.sourceDurationMillis
            val curve = segment.speedCurve
            val sourceOffset = if (curve != null) {
                curve.timelineToSourceMillis(splitOffsetMs, sourceDuration)
            } else if (speed == 1f) {
                splitOffsetMs
            } else {
                kotlin.math.round(splitOffsetMs.toDouble() * speed.toDouble()).toLong()
            }
            if (sourceOffset <= 0L || sourceOffset >= sourceDuration) return null
            val (firstRange, secondRange) = if (segment.reversed) {
                val splitPoint = segment.range.endMillis - sourceOffset
                ClipRange(splitPoint, segment.range.endMillis) to ClipRange(segment.range.startMillis, splitPoint)
            } else {
                val splitPoint = segment.range.startMillis + sourceOffset
                ClipRange(segment.range.startMillis, splitPoint) to ClipRange(splitPoint, segment.range.endMillis)
            }
            val uSplit = (sourceOffset.toDouble() / sourceDuration.coerceAtLeast(1L).toDouble()).toFloat().coerceIn(0f, 1f)
            val firstCurve = curve?.sliceForSubRange(0f, uSplit, reversed = false)
            val secondCurve = curve?.sliceForSubRange(uSplit, 1f, reversed = false)
            val firstSrcDur = firstRange.endMillis - firstRange.startMillis
            val secondSrcDur = secondRange.endMillis - secondRange.startMillis
            val firstOutDur = firstCurve?.outputDurationMillis(firstSrcDur) ?: scaledDurationMillis(firstSrcDur, speed)
            val secondOutDur = secondCurve?.outputDurationMillis(secondSrcDur) ?: scaledDurationMillis(secondSrcDur, speed)
            val (firstVFIn, firstVFOut) = sanitizeFadePair(segment.fadeInMillis, 0L, firstOutDur)
            val (firstAFIn, firstAFOut) = sanitizeFadePair(segment.audioFadeInMillis, 0L, firstOutDur)
            val (secondVFIn, secondVFOut) = sanitizeFadePair(0L, segment.fadeOutMillis, secondOutDur)
            val (secondAFIn, secondAFOut) = sanitizeFadePair(0L, segment.audioFadeOutMillis, secondOutDur)
            val (firstKf, secondKf) = segment.keyframes.splitAt(splitOffsetMs, duration)
            val first = ClipSegment.Video(
                id = UUID.randomUUID().toString(),
                source = segment.source,
                range = firstRange,
                volume = segment.volume,
                muted = segment.muted,
                speed = segment.speed,
                reversed = segment.reversed,
                disabled = segment.disabled,
                fadeInMillis = firstVFIn,
                fadeOutMillis = firstVFOut,
                audioFadeInMillis = firstAFIn,
                audioFadeOutMillis = firstAFOut,
                transform = segment.transform,
                colorAdjust = segment.colorAdjust,
                transitionOut = null,
                audioEnhance = segment.audioEnhance,
                keyframes = firstKf,
                speedCurve = firstCurve,
            )
            val second = ClipSegment.Video(
                id = UUID.randomUUID().toString(),
                source = segment.source,
                range = secondRange,
                volume = segment.volume,
                muted = segment.muted,
                speed = segment.speed,
                reversed = segment.reversed,
                disabled = segment.disabled,
                fadeInMillis = secondVFIn,
                fadeOutMillis = secondVFOut,
                audioFadeInMillis = secondAFIn,
                audioFadeOutMillis = secondAFOut,
                transform = segment.transform,
                colorAdjust = segment.colorAdjust,
                transitionOut = segment.transitionOut,
                audioEnhance = segment.audioEnhance,
                keyframes = secondKf,
                speedCurve = secondCurve,
            )
            if (first.durationMillis < MIN_VIDEO_MILLIS || second.durationMillis < MIN_VIDEO_MILLIS) {
                return null
            }
            Pair(first, second)
        }
        is ClipSegment.Still -> {
            // 图片的每半段都要够 MIN_STILL_MILLIS。低于它的话，这份草稿下次读盘时
            // sanitizeClipSegment 会把两半各自抬到 1 秒 —— 内存里 400/600，盘上变 1000/1000，
            // 总长凭空多出一截。与其让磁盘改写内存，不如当场拒绝。
            if (splitOffsetMs < ClipProject.MIN_STILL_MILLIS ||
                duration - splitOffsetMs < ClipProject.MIN_STILL_MILLIS
            ) {
                return null
            }
            val (firstKf, secondKf) = segment.keyframes.splitAt(splitOffsetMs, duration)
            val first = ClipSegment.Still(
                id = UUID.randomUUID().toString(),
                source = segment.source,
                durationMillis = splitOffsetMs,
                disabled = segment.disabled,
                transform = segment.transform,
                colorAdjust = segment.colorAdjust,
                transitionOut = null,
                keyframes = firstKf,
            )
            val second = ClipSegment.Still(
                id = UUID.randomUUID().toString(),
                source = segment.source,
                durationMillis = duration - splitOffsetMs,
                disabled = segment.disabled,
                transform = segment.transform,
                colorAdjust = segment.colorAdjust,
                transitionOut = segment.transitionOut,
                keyframes = secondKf,
            )
            Pair(first, second)
        }
    }
}

/**
 * 将第 [fromIndex] 个切片移动到第 [toIndex] 位。
 *
 * 行为与剪映手机版手势直接拖拽中线调换一致：先抽离原项，再插入新位置，其余元素保持相对顺序。
 * 若任一下标越界或 [fromIndex] == [toIndex]，原样返回列表。
 */
fun reorderSegments(segments: List<ClipSegment>, fromIndex: Int, toIndex: Int): List<ClipSegment> {
    if (fromIndex !in segments.indices || toIndex !in segments.indices) return segments
    if (fromIndex == toIndex) return segments
    val list = segments.toMutableList()
    val moved = list.removeAt(fromIndex)
    list.add(toIndex, moved)
    return list
}

/**
 * 删除目标索引 [targetIndex] 处的切片，后续切片自动向左合拢。
 * 若下标越界原样返回列表。
 */
fun deleteSegment(segments: List<ClipSegment>, targetIndex: Int): List<ClipSegment> {
    if (targetIndex !in segments.indices) return segments
    return segments.filterIndexed { index, _ -> index != targetIndex }
}

/**
 * 累加计算当前切片序列的总时长（毫秒）。空切片返回 0L。
 */
fun totalDurationMs(segments: List<ClipSegment>): Long = segments.sumOf { it.durationMillis }

/**
 * 根据当前成片时间轴的指针刻度 [playheadMs]，精确映射出：
 * 1. 落在第几个切片（`first`）；
 * 2. 在该切片内部的相对播放偏移（`second`）。
 *
 * 边界规则：
 * - 若列表为空或 [playheadMs] < 0 或超过总时长，返回 null；
 * - 若恰好落在两片段接缝处，优先归入后一段首帧（偏移 0）；
 * - 若指针位于总时长末尾，归入最后一切片的尾帧。
 */
fun resolvePlayheadSegment(segments: List<ClipSegment>, playheadMs: Long): Pair<Int, Long>? {
    if (segments.isEmpty() || playheadMs < 0L) return null
    val total = totalDurationMs(segments)
    if (playheadMs > total || total == 0L) return null
    if (playheadMs == total) {
        val lastIdx = segments.lastIndex
        return Pair(lastIdx, segments[lastIdx].durationMillis)
    }

    var cursor = 0L
    for ((index, segment) in segments.withIndex()) {
        val segDuration = segment.durationMillis
        val nextCursor = cursor + segDuration
        if (playheadMs in cursor until nextCursor) {
            return Pair(index, playheadMs - cursor)
        }
        cursor = nextCursor
    }
    return null
}

/**
 * 有限容量的撤销栈。
 *
 * 存的是 `List<ClipSegment>` 快照而不是操作：操作要能撤销就得反向操作，
 * 而分割的反向是「合并相邻两段」—— 那一步又要判断它们是否真的连续。快照没这个问题。
 */
class UndoStack<T>(private val capacity: Int = 20) {
    init {
        require(capacity > 0) { "UndoStack capacity must be positive: $capacity" }
    }

    private val items = ArrayDeque<T>()
    private val redoItems = ArrayDeque<T>()

    val canUndo: Boolean get() = items.isNotEmpty()
    val canRedo: Boolean get() = redoItems.isNotEmpty()

    fun push(value: T) {
        items.addLast(value)
        while (items.size > capacity) items.removeFirst()
        redoItems.clear()
    }

    /** 返回到上一个快照；当前状态 [current] 进 redo 栈。没有可撤销的返回 null。 */
    fun undo(current: T): T? {
        val previous = items.removeLastOrNull() ?: return null
        redoItems.addLast(current)
        while (redoItems.size > capacity) redoItems.removeFirst()
        return previous
    }

    /** 重做到下一个快照；当前状态 [current] 进 undo 栈。没有可重做的返回 null。 */
    fun redo(current: T): T? {
        val next = redoItems.removeLastOrNull() ?: return null
        items.addLast(current)
        while (items.size > capacity) items.removeFirst()
        return next
    }

    fun reset() {
        items.clear()
        redoItems.clear()
    }

    fun exportState(): Pair<List<T>, List<T>> = items.toList() to redoItems.toList()

    fun restoreState(undoItems: List<T>, redoItems: List<T>) {
        items.clear()
        this.redoItems.clear()
        undoItems.takeLast(capacity).forEach { items.addLast(it) }
        redoItems.takeLast(capacity).forEach { this.redoItems.addLast(it) }
    }
}
