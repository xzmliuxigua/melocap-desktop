package com.liverec.desktop.replay

import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.platform.PlatformId
import kotlin.math.abs
import kotlin.math.roundToLong

data class ReplayPeakBookmark(
    val positionMillis: Long,
    val label: String,
    val burstCount: Int,
)

/**
 * 纯函数高能峰值书签提取器：扫描回放片段内的加权弹幕热度，挑出若干互不重叠的局部峰值，
 * 自动前置 2 秒补偿观众打字反应并钳制在播放器安全时间范围内。
 */
object ReplayPeakBookmarkExtractor {

    const val DEFAULT_MAX_PEAKS = 3
    const val DEFAULT_MIN_GAP_MILLIS = 15_000L
    const val DEFAULT_WINDOW_MILLIS = 5_000L
    const val REACTION_LEAD_MILLIS = 2_000L
    const val END_GUARD_MILLIS = 1_000L

    private const val STEP_MILLIS = 1_000L
    private const val MIN_PEAK_COUNT = 4
    private const val MIN_PEAK_SCORE = 4.0
    private const val MIN_HIGH_VALUE_PEAK_COUNT = 2
    private const val SECONDARY_PEAK_MEAN_RATIO = 1.35
    private const val SECONDARY_PEAK_PRIMARY_RATIO = 0.35

    private data class ScoredPoint(
        val atMillis: Long,
        val weight: Double,
        val viewerKey: String?,
        val chatText: String?,
    )

    private data class WindowScore(
        val weight: Double,
        val weightedTimeSum: Double,
        val voteCount: Int,
    )

    private data class PeakCandidate(
        val positionMillis: Long,
        val centroidMillis: Long,
        val score: Double,
        val burstCount: Int,
        val voteCount: Int,
    )

    fun extract(
        danmakuItems: List<DanmakuItem>,
        durationMillis: Long,
        fallbackTriggerOffsetMillis: Long? = null,
        sessionPlatform: PlatformId? = null,
        maxPeaks: Int = DEFAULT_MAX_PEAKS,
        minGapMillis: Long = DEFAULT_MIN_GAP_MILLIS,
        windowMillis: Long = DEFAULT_WINDOW_MILLIS,
    ): List<ReplayPeakBookmark> {
        if (durationMillis <= 0L || maxPeaks <= 0) return emptyList()

        val cleanWindowMillis = windowMillis.coerceAtLeast(STEP_MILLIS)
        val cleanMinGapMillis = minGapMillis.coerceAtLeast(STEP_MILLIS)

        val scoredPoints = ArrayList<ScoredPoint>(danmakuItems.size)
        for (item in danmakuItems) {
            if (!ReplayDanmakuSignals.isSmartEligible(item, sessionPlatform)) continue
            if (item.atMillis < 0L || item.atMillis > durationMillis + END_GUARD_MILLIS) continue
            val signal = ReplayDanmakuSignals.scoreSmartSignal(item, sessionPlatform)
            if (signal.weight <= 0.0) continue
            scoredPoints.add(
                ScoredPoint(
                    atMillis = item.atMillis.coerceIn(0L, durationMillis),
                    weight = signal.weight,
                    viewerKey = signal.viewerKey,
                    chatText = signal.normalizedText.takeIf { signal.isChat },
                ),
            )
        }

        if (scoredPoints.isEmpty()) {
            return buildFallback(
                fallbackTriggerOffsetMillis = fallbackTriggerOffsetMillis,
                durationMillis = durationMillis,
                burstCount = 0,
            )
        }

        scoredPoints.sortBy { it.atMillis }

        val windowStarts = buildWindowStarts(durationMillis, cleanWindowMillis)
        val candidates = ArrayList<PeakCandidate>(windowStarts.size)
        var left = 0
        var right = 0
        var totalWindowScore = 0.0

        for (wStart in windowStarts) {
            val wEnd = minOf(wStart + cleanWindowMillis, durationMillis)
            while (right < scoredPoints.size && scoredPoints[right].atMillis <= wEnd) right++
            while (left < right && scoredPoints[left].atMillis < wStart) left++
            if (left == right) continue

            val windowScore = scoreWindow(scoredPoints, left, right) ?: continue
            totalWindowScore += windowScore.weight
            val centroidMillis = (windowScore.weightedTimeSum / windowScore.weight).roundToLong().coerceIn(wStart, wEnd)
            candidates.add(
                PeakCandidate(
                    positionMillis = clampPeakPosition(centroidMillis, durationMillis),
                    centroidMillis = centroidMillis,
                    score = windowScore.weight,
                    burstCount = right - left,
                    voteCount = windowScore.voteCount,
                ),
            )
        }

        val meanScore = if (windowStarts.isNotEmpty()) totalWindowScore / windowStarts.size.toDouble() else 0.0
        val qualified = candidates
            .filter { isQualifiedPeak(it) }
            .sortedWith(
                compareByDescending<PeakCandidate> { it.score }
                    .thenByDescending { it.voteCount }
                    .thenBy { it.positionMillis },
            )

        val selected = ArrayList<PeakCandidate>(maxPeaks)
        var primaryScore = 0.0
        for (candidate in qualified) {
            if (selected.size >= maxPeaks) break
            if (selected.isNotEmpty()) {
                val prominentAboveMean = candidate.score >= meanScore * SECONDARY_PEAK_MEAN_RATIO
                val prominentRelativeToPrimary = candidate.score >= primaryScore * SECONDARY_PEAK_PRIMARY_RATIO
                if (!prominentAboveMean || !prominentRelativeToPrimary) continue
                val tooClose = selected.any { existing ->
                    abs(existing.positionMillis - candidate.positionMillis) < cleanMinGapMillis ||
                        abs(existing.centroidMillis - candidate.centroidMillis) < cleanMinGapMillis
                }
                if (tooClose) continue
            }
            selected.add(candidate)
            if (selected.size == 1) {
                primaryScore = candidate.score
            }
        }

        if (selected.isEmpty()) {
            val fallbackCount = if (fallbackTriggerOffsetMillis != null) {
                val anchor = fallbackTriggerOffsetMillis.coerceIn(0L, durationMillis)
                val winStart = (anchor - cleanWindowMillis).coerceAtLeast(0L)
                scoredPoints.count { it.atMillis in winStart..anchor }
            } else {
                0
            }
            return buildFallback(
                fallbackTriggerOffsetMillis = fallbackTriggerOffsetMillis,
                durationMillis = durationMillis,
                burstCount = fallbackCount,
            )
        }

        selected.sortBy { it.positionMillis }
        return if (selected.size == 1) {
            val only = selected[0]
            listOf(
                ReplayPeakBookmark(
                    positionMillis = only.positionMillis,
                    label = formatLabel(index = null, burstCount = only.burstCount),
                    burstCount = only.burstCount,
                ),
            )
        } else {
            selected.mapIndexed { idx, peak ->
                ReplayPeakBookmark(
                    positionMillis = peak.positionMillis,
                    label = formatLabel(index = idx + 1, burstCount = peak.burstCount),
                    burstCount = peak.burstCount,
                )
            }
        }
    }

    private fun scoreWindow(points: List<ScoredPoint>, left: Int, right: Int): WindowScore? {
        val chatTextCounts = HashMap<String, Int>()
        val viewerBuckets = HashMap<String, ReplayDanmakuSignals.ViewerVoteBucket>()
        var chatCount = 0
        var rawWeight = 0.0
        var rawWeightedTimeSum = 0.0
        var cappedWeight = 0.0
        var cappedWeightedTimeSum = 0.0
        var voteCount = 0
        for (i in left until right) {
            val point = points[i]
            val weightedTime = point.atMillis * point.weight
            rawWeight += point.weight
            rawWeightedTimeSum += weightedTime
            point.chatText?.let { text ->
                chatCount++
                chatTextCounts[text] = (chatTextCounts[text] ?: 0) + 1
            }
            val key = point.viewerKey
            if (key == null) {
                cappedWeight += point.weight
                cappedWeightedTimeSum += weightedTime
                voteCount++
            } else {
                viewerBuckets.getOrPut(key) { ReplayDanmakuSignals.ViewerVoteBucket() }
                    .offer(point.weight, atMillis = point.atMillis)
            }
        }
        if (ReplayDanmakuSignals.isSpamChant(chatCount, chatTextCounts)) return null

        // 多数观众无法识别时跳过按人截顶，但照常过滤口令。
        val count = right - left
        val identifiedRatio = (count - voteCount).toDouble() / count
        if (identifiedRatio < ReplayDanmakuSignals.IDENTIFIED_RATIO_THRESHOLD) {
            return WindowScore(rawWeight, rawWeightedTimeSum, count)
        }
        for (bucket in viewerBuckets.values) {
            cappedWeight += bucket.totalWeight
            cappedWeightedTimeSum += bucket.weightedTimeSum
            voteCount += bucket.voteCount
        }
        return WindowScore(cappedWeight, cappedWeightedTimeSum, voteCount)
    }

    private fun isQualifiedPeak(candidate: PeakCandidate): Boolean =
        candidate.voteCount >= MIN_PEAK_COUNT ||
            (candidate.score >= MIN_PEAK_SCORE && candidate.voteCount >= MIN_HIGH_VALUE_PEAK_COUNT)

    private fun buildWindowStarts(durationMillis: Long, windowMillis: Long): LongArray {
        val lastStartMillis = (durationMillis - windowMillis).coerceAtLeast(0L)
        val stepCount = (lastStartMillis / STEP_MILLIS).toInt() + 1
        val needsTail = lastStartMillis % STEP_MILLIS != 0L
        val total = stepCount + if (needsTail) 1 else 0
        val starts = LongArray(total)
        for (i in 0 until stepCount) {
            starts[i] = i * STEP_MILLIS
        }
        if (needsTail) {
            starts[stepCount] = lastStartMillis
        }
        return starts
    }

    private fun clampPeakPosition(rawMillis: Long, durationMillis: Long): Long {
        val maxPositionMillis = (durationMillis - END_GUARD_MILLIS).coerceAtLeast(0L)
        return (rawMillis - REACTION_LEAD_MILLIS).coerceIn(0L, maxPositionMillis)
    }

    private fun buildFallback(
        fallbackTriggerOffsetMillis: Long?,
        durationMillis: Long,
        burstCount: Int,
    ): List<ReplayPeakBookmark> {
        if (fallbackTriggerOffsetMillis == null) return emptyList()
        return listOf(
            ReplayPeakBookmark(
                positionMillis = clampPeakPosition(fallbackTriggerOffsetMillis, durationMillis),
                label = formatLabel(index = null, burstCount = burstCount),
                burstCount = burstCount,
            ),
        )
    }

    private fun formatLabel(index: Int?, burstCount: Int): String {
        val prefix = if (index == null) "高能峰值" else "高能峰值 #$index"
        return if (burstCount > 0) "$prefix · ${burstCount}条" else prefix
    }
}
