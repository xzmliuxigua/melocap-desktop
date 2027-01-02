package com.liverec.desktop.ui.editing

import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.TrimEdge
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToLong

/**
 * 磁吸候选值。
 *
 * 裁剪手柄原本是「每帧累加增量」调 `resizeSegment`，但磁吸要的是
 * 「把边缘放到这个绝对时间点」。两种语义不能混用，
 * 否则吸附后下一帧又会把它推开。所以单独抽一层。
 */
/** 磁吸命中的语义目标类别（供导引线显示精确语义胶囊）。 */
enum class SnapTargetKind(val labelZh: String) {
    SEAM("接缝"),
    PLAYHEAD("播放头"),
    MARKER("标记"),
    MARK_IO("入出点"),
    DANMAKU_PEAK("波峰"),
    SUBTITLE("字幕"),
    ORIGIN("原位"),
}

/** 磁吸计算结果：吸附后时间点 + 是否触发了磁吸（供绘制参考竖线）。 */
data class SnapResult(
    val millis: Long,
    val snapped: Boolean,
    val kind: SnapTargetKind? = null,
)

/** 换位磁吸计算结果：吸附后左缘像素 + 是否触发了磁吸。 */
data class DropSnapResult(
    val xPx: Float,
    val snapped: Boolean,
)

/** 带优先级的磁吸目标：接缝/播放头（priority=2）> 归位原点/标记/入出点（priority=1）> 弹幕波峰（priority=0）。 */
data class MagnetTarget(
    val millis: Long,
    val priority: Int = 0,
    val kind: SnapTargetKind? = null,
)

/** 片段拖动换位时的边缘吸附方向。 */
enum class SnapEdgeSide { LEFT, RIGHT }

/** 片段拖动换位的双向边缘磁吸结果。 */
data class SegmentDragSnapResult(
    val leftPx: Float,
    val snapped: Boolean,
    val guideTimeMillis: Long? = null,
    val matchedSide: SnapEdgeSide? = null,
    val kind: SnapTargetKind? = null,
)

/** 裁剪手势单步增量解析结果（含慢放防抖量化）。 */
data class TrimResizeStep(
    val deltaToApply: Long,
    val quantizedDesiredDelta: Long,
)

object MagnetSnap {

    /** 默认吸附阈值（像素）。比播放头原来的 6px 宽一倍，手感才出得来。 */
    const val DEFAULT_THRESHOLD_PX = 12f

    /** 起拖脱离原位的滞回阈值（像素），超过该距离后才允许回吸原位。 */
    const val ORIGIN_HYSTERESIS_PX = 12f

    /** 根据当前开关与 Alt 临时关闭修饰键判断磁吸是否生效。 */
    fun isMagnetActive(magnetEnabled: Boolean, altPressed: Boolean): Boolean =
        magnetEnabled && !altPressed

    /**
     * 把像素阈值转换为封顶后的毫秒窗口，防止低缩放（如 `4 px/s` 适配模式）出现数秒黑洞死区。
     */
    fun snapThresholdMillis(
        pxPerSecond: Float,
        thresholdPx: Float = 10f,
        maxThresholdMillis: Long = 650L,
    ): Long {
        if (!pxPerSecond.isFinite() || pxPerSecond <= 0f) return 0L
        if (!thresholdPx.isFinite() || thresholdPx <= 0f) return 0L
        if (maxThresholdMillis <= 0L) return 0L
        val rawMs = (thresholdPx.toDouble() / pxPerSecond.toDouble() * 1000.0).toLong()
        return rawMs.coerceIn(0L, maxThresholdMillis)
    }

    /**
     * 带时间窗封顶与优先级决胜的精细磁吸：
     * - 先筛选 `abs(t.millis - edgeMillis) <= thresholdMs`；
     * - 若两个候选距离差极小（`<= min(30L, thresholdMs / 4)`），高 [MagnetTarget.priority] 胜出；
     * - [clampNonNegative] 为 `false` 时（如裁剪左缘向左扩展恢复被裁片头），未吸附时保留负数虚拟偏移，不在 `0L` 处锁死。
     */
    fun snapTargetsDetailed(
        edgeMillis: Long,
        targets: List<MagnetTarget>,
        pxPerSecond: Float,
        thresholdPx: Float = 10f,
        maxThresholdMillis: Long = 650L,
        clampNonNegative: Boolean = true,
    ): SnapResult {
        val fallbackEdge = if (clampNonNegative) edgeMillis.coerceAtLeast(0L) else edgeMillis
        val thresholdMs = snapThresholdMillis(pxPerSecond, thresholdPx, maxThresholdMillis)
        if (thresholdMs <= 0L || targets.isEmpty()) {
            return SnapResult(fallbackEdge, snapped = false)
        }

        var minDistance = Long.MAX_VALUE
        for (target in targets) {
            val distance = abs(target.millis - edgeMillis)
            if (distance <= thresholdMs && distance < minDistance) {
                minDistance = distance
            }
        }
        if (minDistance == Long.MAX_VALUE) {
            return SnapResult(fallbackEdge, snapped = false)
        }

        val tieWindow = minOf(30L, thresholdMs / 4L)
        val maxEligibleDistance = minDistance + tieWindow
        var best: MagnetTarget? = null
        var bestDistance = Long.MAX_VALUE
        for (target in targets) {
            val distance = abs(target.millis - edgeMillis)
            if (distance > thresholdMs || distance > maxEligibleDistance) continue
            val currentBest = best
            if (currentBest == null ||
                target.priority > currentBest.priority ||
                (target.priority == currentBest.priority && distance < bestDistance)
            ) {
                best = target
                bestDistance = distance
            }
        }
        return if (best != null) {
            val snappedMs = if (clampNonNegative) best.millis.coerceAtLeast(0L) else best.millis
            SnapResult(snappedMs, snapped = true, kind = best.kind)
        } else {
            SnapResult(fallbackEdge, snapped = false)
        }
    }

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
    ): Long = snapEdgeDetailed(edgeMillis, candidates, pxPerSecond, thresholdPx).millis

    /** 返回吸附后边缘时刻及是否命中磁吸。 */
    fun snapEdgeDetailed(
        edgeMillis: Long,
        candidates: List<Long>,
        pxPerSecond: Float,
        thresholdPx: Float = DEFAULT_THRESHOLD_PX,
    ): SnapResult {
        if (pxPerSecond <= 0f) return SnapResult(edgeMillis, snapped = false)
        val thresholdMs = (thresholdPx / pxPerSecond * 1000f).toLong()
        if (thresholdMs <= 0L) return SnapResult(edgeMillis, snapped = false)

        var best: Long? = null
        var bestDistance = Long.MAX_VALUE
        for (candidate in candidates) {
            val distance = kotlin.math.abs(candidate - edgeMillis)
            if (distance <= thresholdMs && distance < bestDistance) {
                best = candidate
                bestDistance = distance
            }
        }
        return if (best != null) {
            SnapResult(best.coerceAtLeast(0L), snapped = true)
        } else {
            SnapResult(edgeMillis.coerceAtLeast(0L), snapped = false)
        }
    }

    /**
     * 换位时所有可能的插入接缝。
     *
     * 左缘对齐的候选只有这些地方：起点与每个非拖拽片段的右边界（零漂移下 `gapPx = 0f, insetPx = 0f`）。
     * 自己的右边界不进候选集，避免拖不动。
     */
    fun dropSeams(
        homeX: FloatArray,
        widthsPx: List<Float>,
        draggingIndex: Int,
        gapPx: Float = 0f,
        insetPx: Float = 0f,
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
    ): Float = snapDropXDetailed(draggedLeftPx, seams, thresholdPx).xPx

    /** 返回换位吸附结果及是否锁在接缝上。 */
    fun snapDropXDetailed(
        draggedLeftPx: Float,
        seams: List<Float>,
        thresholdPx: Float = DEFAULT_THRESHOLD_PX,
    ): DropSnapResult {
        var best: Float? = null
        var bestDistance = Float.MAX_VALUE
        for (seam in seams) {
            val distance = kotlin.math.abs(seam - draggedLeftPx)
            if (distance <= thresholdPx && distance < bestDistance) {
                best = seam
                bestDistance = distance
            }
        }
        return if (best != null) {
            DropSnapResult(best, snapped = true)
        } else {
            DropSnapResult(draggedLeftPx, snapped = false)
        }
    }

    /**
     * 裁剪时可以吸附的候选时间点：除自己两端之外的其它片段边界，再加上播放头。
     *
     * 关键：相邻片段的接缝正好等于自身的起点或终点；只跳过 `index == selfIndex` 会把
     * 前一段的右界（== selfStart）和后一段的左界（== selfEnd）漏进候选集，导致起步
     * 先被自身吸死 12px 死区。因此必须显式剔除 `selfStart`、`selfEnd` 以及当前拖动边原点
     * [excludeEdgeMillis]。
     */
    fun trimCandidates(
        segments: List<com.liverec.desktop.editing.ClipSegment>,
        selfIndex: Int,
        playheadMs: Long,
        excludeEdgeMillis: Long? = null,
    ): List<Long> {
        val selfStart = if (selfIndex in segments.indices) {
            edgeMillisOf(segments, selfIndex, com.liverec.desktop.editing.TrimEdge.LEFT)
        } else {
            null
        }
        val selfEnd = if (selfIndex in segments.indices) {
            edgeMillisOf(segments, selfIndex, com.liverec.desktop.editing.TrimEdge.RIGHT)
        } else {
            null
        }
        val seen = LinkedHashSet<Long>(segments.size + 1)
        var cursor = 0L
        segments.forEachIndexed { index, segment ->
            val segStart = cursor
            val segEnd = cursor + segment.durationMillis
            if (index != selfIndex) {
                if (segStart != selfStart && segStart != selfEnd && segStart != excludeEdgeMillis) {
                    seen.add(segStart)
                }
                if (segEnd != selfStart && segEnd != selfEnd && segEnd != excludeEdgeMillis) {
                    seen.add(segEnd)
                }
            }
            cursor = segEnd
        }
        if (playheadMs != excludeEdgeMillis) {
            seen.add(playheadMs)
        }
        return seen.toList()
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

    /**
     * 根据拖动起始时长快照与当前真实时长，计算本次裁剪手势**实际已生效**的累计毫秒变化。
     *
     * - 右缘：向右拉（正增量）使时长变长 -> `current - start`；
     * - 左缘：向右拉（正增量）推进入点使时长缩短 -> `start - current`。
     *
     * 用于在边界夹断（`in=0` / `out=maxOut` / 最短时长）后精确追踪真实生效量，
     * 避免鼠标继续外拉后再回拉时在边缘外就立刻误裁。
     */
    fun actualTrimAppliedMillis(
        startDurationMillis: Long,
        currentDurationMillis: Long,
        edge: com.liverec.desktop.editing.TrimEdge,
    ): Long = when (edge) {
        com.liverec.desktop.editing.TrimEdge.RIGHT -> currentDurationMillis - startDurationMillis
        com.liverec.desktop.editing.TrimEdge.LEFT -> startDurationMillis - currentDurationMillis
    }

    /**
     * 从弹幕时间戳中预处理提取少量高能波峰中心时刻（`priority = 0` 次级磁吸目标）。
     *
     * 采用局部邻域极大值 + 相对均值的密度门限过滤零散弹幕与平坦均值流，
     * 并按密度降序做最小间距 [minSeparationMillis] 抑制，避免单段长录播吸附点过密。
     */
    fun extractDanmakuPeakMillis(
        timestamps: List<Long>,
        totalMillis: Long,
        minSeparationMillis: Long = 2_000L,
        maxPeaks: Int = 24,
    ): List<Long> {
        if (timestamps.size < 3 || totalMillis <= 0L || maxPeaks <= 0) return emptyList()
        val bucketMillis = maxOf(
            1_000L,
            minOf(5_000L, totalMillis / 300L),
            (totalMillis + 3_999L) / 4_000L,
        )
        val bucketCount = ((totalMillis + bucketMillis - 1L) / bucketMillis)
            .toInt()
            .coerceAtLeast(1)
        val counts = IntArray(bucketCount)
        val offsetSums = LongArray(bucketCount)
        var validCount = 0
        for (ts in timestamps) {
            if (ts < 0L || ts > totalMillis) continue
            val idx = (ts / bucketMillis).coerceIn(0L, bucketCount - 1L).toInt()
            val bucketStart = idx.toLong() * bucketMillis
            counts[idx]++
            offsetSums[idx] += (ts - bucketStart).coerceAtLeast(0L)
            validCount++
        }
        if (validCount < 3) return emptyList()

        val maxCount = counts.maxOrNull() ?: 0
        if (maxCount < 3) return emptyList()

        val globalAvg = validCount.toDouble() / bucketCount.toDouble()
        val avgFloor = if (bucketCount >= 6) ceil(globalAvg * 2.0).toInt() else 3
        val minPeakCount = maxOf(3, ceil(maxCount * 0.35).toInt(), avgFloor)

        data class PeakCandidate(val centerMs: Long, val count: Int)
        val candidates = ArrayList<PeakCandidate>()
        for (i in 0 until bucketCount) {
            val count = counts[i]
            if (count < minPeakCount) continue
            val left = if (i > 0) counts[i - 1] else 0
            val right = if (i + 1 < bucketCount) counts[i + 1] else 0
            if (count >= left && (count > right || i == bucketCount - 1)) {
                val bucketStart = i.toLong() * bucketMillis
                val center = (bucketStart + offsetSums[i] / count.toLong()).coerceIn(0L, totalMillis)
                candidates += PeakCandidate(center, count)
            }
        }
        if (candidates.isEmpty()) return emptyList()

        candidates.sortWith(compareByDescending<PeakCandidate> { it.count }.thenBy { it.centerMs })
        val picked = ArrayList<Long>(minOf(maxPeaks, candidates.size))
        val sep = minSeparationMillis.coerceAtLeast(0L)
        for (candidate in candidates) {
            if (picked.size >= maxPeaks) break
            if (picked.none { existing -> abs(existing - candidate.centerMs) < sep }) {
                picked += candidate.centerMs
            }
        }
        picked.sort()
        return picked
    }

    /**
     * 构造裁剪手柄磁吸候选列表：
     * - 其它片段边界与播放头为 `priority = 2`；
     * - 起拖未脱离原位（`!hasLeftOrigin`）时屏蔽起始位置 `edgeStartMillis`，消除 12px 起步死区；
     * - 脱离原位后（`hasLeftOrigin`）允许以 `priority = 1` 回吸归位；
     * - 弹幕波峰作为 `priority = 0` 次级候选。
     */
    fun trimTargets(
        segments: List<ClipSegment>,
        selfIndex: Int,
        playheadMs: Long,
        edgeStartMillis: Long,
        hasLeftOrigin: Boolean,
        danmakuPeaksMs: List<Long> = emptyList(),
        extraTargetsMs: List<Long> = emptyList(),
    ): List<MagnetTarget> {
        val primary = trimCandidates(
            segments = segments,
            selfIndex = selfIndex,
            playheadMs = playheadMs,
            excludeEdgeMillis = edgeStartMillis,
        )
        val targets = ArrayList<MagnetTarget>(primary.size + danmakuPeaksMs.size + extraTargetsMs.size + 1)
        for (ms in primary) {
            val kind = if (ms == playheadMs) SnapTargetKind.PLAYHEAD else SnapTargetKind.SEAM
            targets += MagnetTarget(ms, priority = 2, kind = kind)
        }
        if (hasLeftOrigin) {
            val originPriority = if (playheadMs == edgeStartMillis) 2 else 1
            val originKind = if (playheadMs == edgeStartMillis) SnapTargetKind.PLAYHEAD else SnapTargetKind.ORIGIN
            targets += MagnetTarget(edgeStartMillis, priority = originPriority, kind = originKind)
        }
        for (extra in extraTargetsMs) {
            if (!hasLeftOrigin && abs(extra - edgeStartMillis) <= 1L) continue
            targets += MagnetTarget(extra, priority = 1, kind = SnapTargetKind.MARKER)
        }
        for (peak in danmakuPeaksMs) {
            if (!hasLeftOrigin && abs(peak - edgeStartMillis) <= 1L) continue
            targets += MagnetTarget(peak, priority = 0, kind = SnapTargetKind.DANMAKU_PEAK)
        }
        return targets
    }

    /** 构造独立音频轨 / 文字轨 / 画中画轨的通用跨轨磁吸目标。 */
    fun overlaySnapTargets(
        seamsMillis: List<Long>,
        playheadMs: Long,
        markerTimesMs: List<Long> = emptyList(),
        markInMs: Long? = null,
        markOutMs: Long? = null,
        peerEdgesMs: List<Long> = emptyList(),
        danmakuPeaksMs: List<Long> = emptyList(),
    ): List<MagnetTarget> {
        val targets = ArrayList<MagnetTarget>(
            seamsMillis.size + markerTimesMs.size + peerEdgesMs.size + danmakuPeaksMs.size + 4,
        )
        targets += MagnetTarget(playheadMs.coerceAtLeast(0L), priority = 2, kind = SnapTargetKind.PLAYHEAD)
        for (seam in seamsMillis) {
            targets += MagnetTarget(seam.coerceAtLeast(0L), priority = 2, kind = SnapTargetKind.SEAM)
        }
        markInMs?.let { targets += MagnetTarget(it.coerceAtLeast(0L), priority = 2, kind = SnapTargetKind.MARK_IO) }
        markOutMs?.let { targets += MagnetTarget(it.coerceAtLeast(0L), priority = 2, kind = SnapTargetKind.MARK_IO) }
        for (m in markerTimesMs) {
            targets += MagnetTarget(m.coerceAtLeast(0L), priority = 1, kind = SnapTargetKind.MARKER)
        }
        for (edge in peerEdgesMs) {
            targets += MagnetTarget(edge.coerceAtLeast(0L), priority = 1, kind = SnapTargetKind.SEAM)
        }
        for (peak in danmakuPeaksMs) {
            targets += MagnetTarget(peak.coerceAtLeast(0L), priority = 0, kind = SnapTargetKind.DANMAKU_PEAK)
        }
        return targets
    }

    /**
     * 构造字幕块移动/边缘缩放时的跨轨磁吸目标：
     * - 播放头与主轨片段接缝为 `priority = 2`；
     * - 其它字幕块与标记为 `priority = 1`；
     * - 弹幕波峰为 `priority = 0`。
     */
    fun subtitleSnapTargets(
        seamsMillis: List<Long>,
        playheadMs: Long,
        otherSubtitleEdgesMs: List<Long>,
        danmakuPeaksMs: List<Long> = emptyList(),
        extraTargetsMs: List<Long> = emptyList(),
    ): List<MagnetTarget> {
        val targets = ArrayList<MagnetTarget>(
            seamsMillis.size + otherSubtitleEdgesMs.size + danmakuPeaksMs.size + extraTargetsMs.size + 1,
        )
        targets += MagnetTarget(playheadMs.coerceAtLeast(0L), priority = 2, kind = SnapTargetKind.PLAYHEAD)
        for (seam in seamsMillis) {
            targets += MagnetTarget(seam.coerceAtLeast(0L), priority = 2, kind = SnapTargetKind.SEAM)
        }
        for (edge in otherSubtitleEdgesMs) {
            targets += MagnetTarget(edge.coerceAtLeast(0L), priority = 1, kind = SnapTargetKind.SUBTITLE)
        }
        for (extra in extraTargetsMs) {
            targets += MagnetTarget(extra.coerceAtLeast(0L), priority = 1, kind = SnapTargetKind.MARKER)
        }
        for (peak in danmakuPeaksMs) {
            targets += MagnetTarget(peak.coerceAtLeast(0L), priority = 0, kind = SnapTargetKind.DANMAKU_PEAK)
        }
        return targets
    }

    /**
     * 拖动片段换位时的双向边缘（左缘 `rawLeftPx` 与右缘 `rawLeftPx + segmentWidthPx`）磁吸：
     * - 起拖未超过 [ORIGIN_HYSTERESIS_PX]（12px）时屏蔽自身起止位置，避免起点粘死；
     * - 脱离原位后允许 `priority = 1` 回吸原位；
     * - 非相邻静止接缝与当前播放头为 `priority = 2`，标记/入出点 `priority = 1`，弹幕波峰 `priority = 0`。
     */
    fun snapSegmentDrag(
        rawLeftPx: Float,
        segmentWidthPx: Float,
        seamsMillis: List<Long>,
        draggingIndex: Int,
        playheadMs: Long,
        pxPerSecond: Float,
        hasLeftOrigin: Boolean,
        thresholdPx: Float = 10f,
        maxThresholdMillis: Long = 650L,
        extraTargetsMs: List<Long> = emptyList(),
        danmakuPeaksMs: List<Long> = emptyList(),
    ): SegmentDragSnapResult {
        if (!pxPerSecond.isFinite() || pxPerSecond <= 0f || draggingIndex !in 0 until (seamsMillis.size - 1)) {
            return SegmentDragSnapResult(rawLeftPx, snapped = false)
        }
        val thresholdMs = snapThresholdMillis(pxPerSecond, thresholdPx, maxThresholdMillis)
        if (thresholdMs <= 0L) {
            return SegmentDragSnapResult(rawLeftPx, snapped = false)
        }
        val thresholdPxClamped = TimelineMetrics.xForTime(thresholdMs, pxPerSecond)
        if (thresholdPxClamped <= 0f) {
            return SegmentDragSnapResult(rawLeftPx, snapped = false)
        }
        val tieWindowPx = TimelineMetrics.xForTime(minOf(30L, thresholdMs / 4L), pxPerSecond)

        val originStartMs = seamsMillis[draggingIndex]
        val originEndMs = seamsMillis[draggingIndex + 1]
        val originLeftPx = TimelineMetrics.xForTime(originStartMs, pxPerSecond)
        val originRightPx = TimelineMetrics.xForTime(originEndMs, pxPerSecond)
        val rawRightPx = rawLeftPx + segmentWidthPx
        val safePlayheadMs = playheadMs.coerceAtLeast(0L)
        val playheadX = TimelineMetrics.xForTime(safePlayheadMs, pxPerSecond)

        data class EdgeCandidate(
            val side: SnapEdgeSide,
            val millis: Long,
            val xPx: Float,
            val priority: Int,
            val distancePx: Float,
            val kind: SnapTargetKind,
        )

        val candidates = ArrayList<EdgeCandidate>(seamsMillis.size * 2 + extraTargetsMs.size * 2 + danmakuPeaksMs.size * 2 + 4)
        fun tryAdd(side: SnapEdgeSide, millis: Long, xPx: Float, priority: Int, kind: SnapTargetKind) {
            val edgePx = if (side == SnapEdgeSide.LEFT) rawLeftPx else rawRightPx
            val dist = abs(xPx - edgePx)
            if (dist <= thresholdPxClamped) {
                candidates += EdgeCandidate(side, millis, xPx, priority, dist, kind)
            }
        }

        for (seamMs in seamsMillis) {
            if (seamMs == originStartMs || seamMs == originEndMs) continue
            val seamX = TimelineMetrics.xForTime(seamMs, pxPerSecond)
            tryAdd(SnapEdgeSide.LEFT, seamMs, seamX, priority = 2, kind = SnapTargetKind.SEAM)
            tryAdd(SnapEdgeSide.RIGHT, seamMs, seamX, priority = 2, kind = SnapTargetKind.SEAM)
        }
        if (hasLeftOrigin) {
            tryAdd(SnapEdgeSide.LEFT, originStartMs, originLeftPx, priority = 1, kind = SnapTargetKind.ORIGIN)
            tryAdd(SnapEdgeSide.RIGHT, originEndMs, originRightPx, priority = 1, kind = SnapTargetKind.ORIGIN)
        }
        if (hasLeftOrigin || abs(playheadX - originLeftPx) > 1f) {
            tryAdd(SnapEdgeSide.LEFT, safePlayheadMs, playheadX, priority = 2, kind = SnapTargetKind.PLAYHEAD)
        }
        if (hasLeftOrigin || abs(playheadX - originRightPx) > 1f) {
            tryAdd(SnapEdgeSide.RIGHT, safePlayheadMs, playheadX, priority = 2, kind = SnapTargetKind.PLAYHEAD)
        }
        for (extraMs in extraTargetsMs) {
            val extraX = TimelineMetrics.xForTime(extraMs.coerceAtLeast(0L), pxPerSecond)
            if (hasLeftOrigin || abs(extraX - originLeftPx) > 1f) {
                tryAdd(SnapEdgeSide.LEFT, extraMs.coerceAtLeast(0L), extraX, priority = 1, kind = SnapTargetKind.MARKER)
            }
            if (hasLeftOrigin || abs(extraX - originRightPx) > 1f) {
                tryAdd(SnapEdgeSide.RIGHT, extraMs.coerceAtLeast(0L), extraX, priority = 1, kind = SnapTargetKind.MARKER)
            }
        }
        for (peakMs in danmakuPeaksMs) {
            val peakX = TimelineMetrics.xForTime(peakMs.coerceAtLeast(0L), pxPerSecond)
            if (hasLeftOrigin || abs(peakX - originLeftPx) > 1f) {
                tryAdd(SnapEdgeSide.LEFT, peakMs.coerceAtLeast(0L), peakX, priority = 0, kind = SnapTargetKind.DANMAKU_PEAK)
            }
            if (hasLeftOrigin || abs(peakX - originRightPx) > 1f) {
                tryAdd(SnapEdgeSide.RIGHT, peakMs.coerceAtLeast(0L), peakX, priority = 0, kind = SnapTargetKind.DANMAKU_PEAK)
            }
        }

        if (candidates.isEmpty()) {
            return SegmentDragSnapResult(rawLeftPx, snapped = false)
        }

        val minDist = candidates.minOf { it.distancePx }
        val maxEligibleDist = minDist + tieWindowPx
        var winner: EdgeCandidate? = null
        for (candidate in candidates) {
            if (candidate.distancePx > maxEligibleDist) continue
            val cur = winner
            if (cur == null ||
                candidate.priority > cur.priority ||
                (candidate.priority == cur.priority && candidate.distancePx < cur.distancePx)
            ) {
                winner = candidate
            }
        }
        val picked = winner ?: return SegmentDragSnapResult(rawLeftPx, snapped = false)
        val snappedLeftPx = if (picked.side == SnapEdgeSide.LEFT) {
            picked.xPx
        } else {
            picked.xPx - segmentWidthPx
        }
        return SegmentDragSnapResult(
            leftPx = snappedLeftPx,
            snapped = true,
            guideTimeMillis = picked.millis,
            matchedSide = picked.side,
            kind = picked.kind,
        )
    }

    /**
     * 慢放片段（`speed < 1f`）裁剪总偏移量量化：
     * 按 `minStepMs = max(1L, ceil(1.0 / speed).toLong())` 对齐，消除 `0.25x`/`0.5x` 下 ±2~4ms 震荡。
     */
    fun quantizeTrimTotalDelta(desiredTotalDelta: Long, speed: Float): Long {
        val safeSpeed = if (speed.isFinite() && speed > 0f) speed else 1f
        if (safeSpeed >= 1f) return desiredTotalDelta
        val minStepMs = maxOf(1L, ceil(1.0 / safeSpeed.toDouble()).toLong())
        return (desiredTotalDelta.toDouble() / minStepMs.toDouble()).roundToLong() * minStepMs
    }

    /**
     * 解析裁剪单步实际需下发的 `deltaToApply`：
     * 慢放片段（`speed < 1f`）按 `minStepMs = max(1L, ceil(1.0 / speed).toLong())` 做量化防抖，
     * 消除 `0.25x`/`0.5x` 下 1 源毫秒跳变导致的 ±2~4ms 往返震荡。
     */
    fun resolveTrimResizeStep(
        desiredTotalDelta: Long,
        actualApplied: Long,
        inFlightDelta: Long,
        speed: Float,
        lastDispatchedQuantizedDelta: Long,
    ): TrimResizeStep {
        val safeSpeed = if (speed.isFinite() && speed > 0f) speed else 1f
        if (safeSpeed >= 1f) {
            return TrimResizeStep(
                deltaToApply = desiredTotalDelta - (actualApplied + inFlightDelta),
                quantizedDesiredDelta = desiredTotalDelta,
            )
        }
        val quantizedDesired = quantizeTrimTotalDelta(desiredTotalDelta, safeSpeed)
        if (quantizedDesired == 0L) {
            return TrimResizeStep(
                deltaToApply = -(actualApplied + inFlightDelta),
                quantizedDesiredDelta = 0L,
            )
        }
        if (quantizedDesired == lastDispatchedQuantizedDelta) {
            return TrimResizeStep(
                deltaToApply = 0L,
                quantizedDesiredDelta = quantizedDesired,
            )
        }
        return TrimResizeStep(
            deltaToApply = quantizedDesired - (actualApplied + inFlightDelta),
            quantizedDesiredDelta = quantizedDesired,
        )
    }
}
