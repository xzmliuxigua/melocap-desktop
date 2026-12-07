package com.liverec.desktop.replay

import com.liverec.desktop.recorder.FlvTag

/**
 * 零解码视频码率波动监测器，用于估算直播画面高能起手与观众弹幕爆发之间的反应滞后。
 *
 * 原理：
 * 1. 仅累加视频媒体 tag（排除音频与序列头）在 1 秒桶内的字节数，内存固定 ~1.3 KB；
 * 2. 使用 3 秒滑动均值平滑 GOP 关键帧周期抖动，并用历史窗的双向截尾均值和 P90 约束突增阈值；
 * 3. 在弹幕触发前的回溯区间内寻找首个显著高于基线的动作起手窗，返回建议前置补偿毫秒数。
 */
class ReplayBitrateMonitor {

    private val lock = Any()
    private val bucketSec = LongArray(BUCKET_CAPACITY) { UNUSED_SEC }
    private val bucketBytes = LongArray(BUCKET_CAPACITY)
    private var latestSec: Long = UNUSED_SEC

    fun onTag(tag: FlvTag, outTs: Long) {
        if (!tag.isVideo || tag.isVideoConfig) return
        val size = tag.data.size
        if (size <= 0 || outTs < 0L) return

        val sec = outTs / 1_000L
        synchronized(lock) {
            if (latestSec != UNUSED_SEC) {
                if (sec < latestSec - MAX_REORDER_SEC || sec - latestSec >= BUCKET_CAPACITY) {
                    resetLocked()
                }
            }
            val slot = (sec % BUCKET_CAPACITY).toInt()
            if (bucketSec[slot] == sec) {
                bucketBytes[slot] += size.toLong()
            } else {
                bucketSec[slot] = sec
                bucketBytes[slot] = size.toLong()
            }
            if (latestSec == UNUSED_SEC || sec > latestSec) {
                latestSec = sec
            }
        }
    }

    fun onStreamReset() {
        synchronized(lock) {
            resetLocked()
        }
    }

    fun suggestLagCompensationMillis(
        triggerMediaMillis: Long,
        lookbackStartSec: Int = DEFAULT_LOOKBACK_START_SEC,
        lookbackEndSec: Int? = null,
        maxExtraMillis: Long = DEFAULT_MAX_EXTRA_MILLIS,
    ): Long {
        if (triggerMediaMillis <= 0L || maxExtraMillis <= 0L) return 0L
        val cleanStartSec = lookbackStartSec.coerceAtLeast(0)
        val triggerSec = triggerMediaMillis / 1_000L
        val cleanEndSec = if (lookbackEndSec != null) {
            lookbackEndSec.coerceAtLeast(cleanStartSec)
        } else {
            val maxExtraSec = (maxExtraMillis / 1_000L) + if (maxExtraMillis % 1_000L > 0L) 1L else 0L
            val desiredEndSec = maxOf(
                DEFAULT_LOOKBACK_END_SEC.toLong(),
                maxExtraSec.coerceAtMost(MAX_AUTO_LOOKBACK_END_SEC.toLong()) + AUTO_LOOKBACK_BUFFER_SEC.toLong(),
            ).coerceAtMost(MAX_AUTO_LOOKBACK_END_SEC.toLong()).toInt()
            val availableForLookback = (triggerSec - MIN_BASELINE_SECONDS).coerceAtLeast(0L).toInt()
            desiredEndSec.coerceAtMost(maxOf(DEFAULT_LOOKBACK_END_SEC, availableForLookback))
                .coerceAtLeast(cleanStartSec)
        }
        val scanEndSec = triggerSec - cleanStartSec.toLong()
        if (scanEndSec < 0L) return 0L
        val scanStartSec = (triggerSec - cleanEndSec.toLong()).coerceAtLeast(0L)
        if (scanStartSec > scanEndSec) return 0L

        synchronized(lock) {
            if (latestSec == UNUSED_SEC) return 0L

            val baselineEndSec = scanStartSec - 1L
            if (baselineEndSec < 0L) return 0L
            val baselineStartSec = (baselineEndSec - MAX_BASELINE_SECONDS + 1L).coerceAtLeast(0L)

            val baselineSingleSecBytes = ArrayList<Long>(MAX_BASELINE_SECONDS)
            for (sec in baselineStartSec..baselineEndSec) {
                val b = bytesAtLocked(sec)
                if (b > 0L) {
                    baselineSingleSecBytes.add(b)
                }
            }
            if (baselineSingleSecBytes.size < MIN_BASELINE_SECONDS) return 0L
            baselineSingleSecBytes.sort()
            val baselineP90SingleSec = baselineSingleSecBytes[((baselineSingleSecBytes.size - 1) * 9) / 10].toDouble()

            val baselineWindowRates = ArrayList<Double>(MAX_BASELINE_SECONDS)
            val lastBaselineWinStart = baselineEndSec - SMOOTH_WINDOW_SECONDS + 1L
            for (winStart in baselineStartSec..lastBaselineWinStart) {
                val rate = smoothedWindowRateLocked(winStart, winStart + SMOOTH_WINDOW_SECONDS - 1L)
                if (rate != null) {
                    baselineWindowRates.add(rate)
                }
            }
            if (baselineWindowRates.isEmpty()) return 0L

            val baselineBytesPerSec = trimmedMean(baselineWindowRates)
            if (baselineBytesPerSec <= 0.0) return 0L

            // trimmedMean 已就地排序；历史高位码率用于区分真实突增与 GOP 波动、低谷后的恢复。
            val n = baselineWindowRates.size
            val baselineWindowP90 = baselineWindowRates[((n - 1) * 9) / 10]
            val minSpikeRate = maxOf(
                baselineBytesPerSec * SPIKE_RATIO_THRESHOLD,
                baselineWindowP90 * SPIKE_P90_GUARD_RATIO,
                baselineBytesPerSec + MIN_ABSOLUTE_DELTA_BYTES_PER_SEC,
            )

            val lastScanWinStart = (scanEndSec - SMOOTH_WINDOW_SECONDS + 1L).coerceAtLeast(scanStartSec)
            for (winStart in scanStartSec..lastScanWinStart) {
                val winEnd = minOf(winStart + SMOOTH_WINDOW_SECONDS - 1L, scanEndSec)
                val rate = smoothedWindowRateLocked(winStart, winEnd) ?: continue
                if (rate >= minSpikeRate) {
                    val onsetSec = refineSpikeOnsetSecLocked(winStart, winEnd, minSpikeRate, baselineP90SingleSec)
                    val advanceMillis = triggerMediaMillis - onsetSec * 1_000L
                    return advanceMillis.coerceIn(0L, maxExtraMillis)
                }
            }
            return 0L
        }
    }

    private fun resetLocked() {
        bucketSec.fill(UNUSED_SEC)
        bucketBytes.fill(0L)
        latestSec = UNUSED_SEC
    }

    private fun bytesAtLocked(sec: Long): Long {
        if (sec < 0L) return -1L
        val slot = (sec % BUCKET_CAPACITY).toInt()
        return if (bucketSec[slot] == sec) bucketBytes[slot] else -1L
    }

    private fun smoothedWindowRateLocked(startSec: Long, endSec: Long): Double? {
        if (endSec < startSec) return null
        val spanSeconds = (endSec - startSec + 1L).toInt()
        var sumBytes = 0L
        var present = 0
        for (sec in startSec..endSec) {
            val bytes = bytesAtLocked(sec)
            if (bytes > 0L) {
                sumBytes += bytes
                present++
            }
        }
        val minRequiredPresent = minOf(MIN_WINDOW_PRESENT_SECONDS, spanSeconds)
        if (present < minRequiredPresent) return null
        return sumBytes.toDouble() / spanSeconds.toDouble()
    }

    private fun refineSpikeOnsetSecLocked(
        startSec: Long,
        endSec: Long,
        minSpikeRate: Double,
        baselineP90SingleSec: Double,
    ): Long {
        val strictThreshold = maxOf(minSpikeRate, baselineP90SingleSec * ONSET_P90_GUARD_RATIO)
        for (sec in startSec..endSec) {
            val bytes = bytesAtLocked(sec)
            if (bytes > 0L && bytes.toDouble() >= strictThreshold) {
                return sec
            }
        }
        for (sec in startSec..endSec) {
            val bytes = bytesAtLocked(sec)
            if (bytes > 0L && bytes.toDouble() >= minSpikeRate) {
                return sec
            }
        }
        return startSec
    }

    private fun trimmedMean(values: MutableList<Double>): Double {
        values.sort()
        val n = values.size
        val trimEachSide = (n / 5).coerceAtMost((n - 1) / 2)
        var sum = 0.0
        val count = n - trimEachSide * 2
        for (i in trimEachSide until (n - trimEachSide)) {
            sum += values[i]
        }
        return sum / count.coerceAtLeast(1).toDouble()
    }

    companion object {
        const val DEFAULT_LOOKBACK_START_SEC = 2
        const val DEFAULT_LOOKBACK_END_SEC = 10
        const val DEFAULT_MAX_EXTRA_MILLIS = 8_000L

        private const val AUTO_LOOKBACK_BUFFER_SEC = 2
        private const val MAX_AUTO_LOOKBACK_END_SEC = 24
        private const val BUCKET_CAPACITY = 96
        private const val UNUSED_SEC = Long.MIN_VALUE
        private const val MAX_REORDER_SEC = 5L
        private const val MAX_BASELINE_SECONDS = 60
        private const val MIN_BASELINE_SECONDS = 15
        private const val SMOOTH_WINDOW_SECONDS = 3
        private const val MIN_WINDOW_PRESENT_SECONDS = 2

        private const val SPIKE_RATIO_THRESHOLD = 1.35
        private const val SPIKE_P90_GUARD_RATIO = 1.08
        private const val ONSET_P90_GUARD_RATIO = 1.05
        private const val MIN_ABSOLUTE_DELTA_BYTES_PER_SEC = 40.0 * 1024.0
    }
}
