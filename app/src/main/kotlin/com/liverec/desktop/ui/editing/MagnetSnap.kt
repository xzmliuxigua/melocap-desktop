package com.liverec.desktop.ui.editing

/**
 * 磁吸候选值。
 *
 * 裁剪手柄原本是「每帧累加增量」调 `resizeSegment`，但磁吸要的是
 * 「把边缘放到这个绝对时间点」。两种语义不能混用，
 * 否则吸附后下一帧又会把它推开。所以单独抽一层。
 */
object MagnetSnap {

    /** 默认吸附阈值（像素）。比播放头原来的 6px 宽一倍，手感才出得来。 */
    const val DEFAULT_THRESHOLD_PX = 12f

    /**
     * 把一个正在被拖的边缘吸到最近的候选时间点。
     *
     * @param edgeMillis 边缘当前落在成片时间轴上的绝对位置。
     * @param candidates 可吸附的目标时间点（相邻片段边界、播放头、零点、末尾）。
     * @param pxPerSecond 当前缩放，用于把像素阈值换成毫秒。
     * @return 吸附后的绝对位置；没有足够近的候选时原样返回。
     */
    fun snapEdge(
        edgeMillis: Long,
        candidates: List<Long>,
        pxPerSecond: Float,
        thresholdPx: Float = DEFAULT_THRESHOLD_PX,
    ): Long {
        if (pxPerSecond <= 0f) return edgeMillis
        val thresholdMs = (thresholdPx / pxPerSecond * 1000f).toLong()
        if (thresholdMs <= 0L) return edgeMillis

        var best: Long? = null
        var bestDistance = Long.MAX_VALUE
        for (candidate in candidates) {
            val distance = kotlin.math.abs(candidate - edgeMillis)
            if (distance <= thresholdMs && distance < bestDistance) {
                best = candidate
                bestDistance = distance
            }
        }
        return (best ?: edgeMillis).coerceAtLeast(0L)
    }

    /**
     * 换位时所有可能的插入接缝。
     *
     * 左缘对齐的候选只有这些地方：起点与每个非拖拽片段的右边界（加上间隔的一半）。
     * 自己的两端不进候选集，否则拖不动。
     */
    fun dropSeams(
        homeX: FloatArray,
        widthsPx: List<Float>,
        draggingIndex: Int,
        gapPx: Float,
        insetPx: Float,
    ): List<Float> {
        val result = ArrayList<Float>(widthsPx.size + 1)
        result.add(insetPx)
        widthsPx.forEachIndexed { index, width ->
            if (index != draggingIndex && index < homeX.size) {
                result.add(homeX[index] + width + gapPx / 2f)
            }
        }
        return result
    }

    /**
     * 换位时的落点吸附：把被拖片段的左缘吸到某个接缝上。
     *
     * 与 [TimelineMetrics.calculateDropTarget] 的区别：那个只算「插到第几位」，
     * 这里算「能不能再近一点」。两者叠加使用。
     */
    fun snapDropX(
        draggedLeftPx: Float,
        seams: List<Float>,
        thresholdPx: Float = DEFAULT_THRESHOLD_PX,
    ): Float {
        var best: Float? = null
        var bestDistance = Float.MAX_VALUE
        for (seam in seams) {
            val distance = kotlin.math.abs(seam - draggedLeftPx)
            if (distance <= thresholdPx && distance < bestDistance) {
                best = seam
                bestDistance = distance
            }
        }
        return best ?: draggedLeftPx
    }

    /**
     * 裁剪时可以吸附的候选时间点：除自己之外的所有片段边界，
     * 再加上播放头。自己的两端不能当候选，否则会「吸住自己」导致拖不动。
     */
    fun trimCandidates(
        segments: List<com.liverec.desktop.editing.ClipSegment>,
        selfIndex: Int,
        playheadMs: Long,
    ): List<Long> {
        val result = ArrayList<Long>(segments.size + 1)
        var cursor = 0L
        segments.forEachIndexed { index, segment ->
            if (index != selfIndex) {
                result.add(cursor)
                result.add(cursor + segment.durationMillis)
            }
            cursor += segment.durationMillis
        }
        result.add(playheadMs)
        return result
    }

    /**
     * 裁剪后边缘在成片时间轴上的绝对位置。
     *
     * 左边缘拖动会改变该段的起点，所以左边缘的绝对位置就是它的起点；
     * 右边缘则是起点 + 时长。
     */
    fun edgeMillisOf(
        segments: List<com.liverec.desktop.editing.ClipSegment>,
        index: Int,
        edge: com.liverec.desktop.editing.TrimEdge,
    ): Long {
        if (index !in segments.indices) return 0L
        val start = segments.take(index).sumOf { it.durationMillis }
        return when (edge) {
            com.liverec.desktop.editing.TrimEdge.LEFT -> start
            com.liverec.desktop.editing.TrimEdge.RIGHT -> start + segments[index].durationMillis
        }
    }
}
