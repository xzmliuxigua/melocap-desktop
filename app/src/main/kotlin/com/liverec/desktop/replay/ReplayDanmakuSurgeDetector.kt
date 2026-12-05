package com.liverec.desktop.replay

import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.isGiftBannerEvent
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.ReplaySurgeSensitivity
import com.liverec.desktop.data.sanitizeReplaySurgeCooldownSeconds
import com.liverec.desktop.platform.PlatformId
import java.util.Locale

/**
 * 纯 Kotlin 弹幕激增检测器：基于媒体输出时间轴与自适应基线，兼顾冷清与热闹房间。
 *
 * 机制要点：
 * 1. 预热保护：开播缓冲初期或弹幕连接刚建立的短时间内不触发，防止历史缓存弹幕或欢迎语误触；
 * 2. 口径过滤：排除礼物横幅/大航海/杂项消息，仅以真实聊天与醒目留言（SC）作为激增信号；
 * 3. 双重门限：短窗口需同时达到「绝对条数/速率门槛」与「相对历史基线倍率」（基线排除当前短窗并采用裁剪均值抗旧峰值污染）；
 * 4. 防连存护栏：受冷却时间、在途导出数（savingCount）及最小有效缓冲时长共同约束。
 */
class ReplayDanmakuSurgeDetector(
    private val sessionPlatform: PlatformId? = null,
    enabled: Boolean = true,
    sensitivity: ReplaySurgeSensitivity = ReplaySurgeSensitivity.DEFAULT,
    cooldownSeconds: Int = MonitorConfig.DEFAULT_REPLAY_SURGE_COOLDOWN_SECONDS,
    private val warmupMillis: Long = DEFAULT_WARMUP_MILLIS,
    private val minBufferedMillis: Long = DEFAULT_MIN_BUFFERED_MILLIS,
    private val shortWindowMillis: Long = DEFAULT_SHORT_WINDOW_MILLIS,
    private val baselineWindowMillis: Long = DEFAULT_BASELINE_WINDOW_MILLIS,
    private val minCollectorWarmupMillis: Long = DEFAULT_COLLECTOR_WARMUP_MILLIS,
    cooldownMillisOverride: Long? = null,
) {
    init {
        require(warmupMillis >= 0L) { "warmupMillis 不能为负数" }
        require(minBufferedMillis >= 0L) { "minBufferedMillis 不能为负数" }
        require(shortWindowMillis > 0L) { "shortWindowMillis 必须为正数" }
        require(baselineWindowMillis >= shortWindowMillis) { "baselineWindowMillis 必须不小于 shortWindowMillis" }
        require(minCollectorWarmupMillis >= 0L) { "minCollectorWarmupMillis 不能为负数" }
    }

    sealed interface Decision {
        data class Triggered(
            val atMediaMillis: Long,
            val burstCount: Int,
            val burstRatePerSec: Double,
            val baselineRatePerSec: Double,
            val ratio: Double,
            val minRequiredBurstCount: Int,
            val summary: String,
        ) : Decision

        data class Ignored(
            val reason: IgnoreReason,
            val atMediaMillis: Long,
            val burstCount: Int = 0,
            val baselineRatePerSec: Double = 0.0,
        ) : Decision
    }

    enum class IgnoreReason {
        DISABLED,
        NON_SURGE_KIND,
        WARMUP,
        BUFFER_NOT_READY,
        INSUFFICIENT_BUFFER,
        SAVE_IN_PROGRESS,
        COOLDOWN,
        BELOW_ABSOLUTE_THRESHOLD,
        BELOW_BASELINE_RATIO,
    }

    internal data class SensitivityThreshold(
        val minBurstCount: Int,
        val minMultiplier: Double,
        val baselineFloorRatePerSec: Double,
    )

    private val lock = Any()
    private val history = ArrayList<Long>()
    private var historyHead = 0

    private var enabled: Boolean = enabled
    private var sensitivity: ReplaySurgeSensitivity = sensitivity
    private var cooldownMillis: Long = cooldownMillisOverride?.coerceAtLeast(0L)
        ?: (sanitizeReplaySurgeCooldownSeconds(cooldownSeconds) * 1_000L)

    private var latestMediaMillis: Long = 0L
    private var collectorStartedMediaMillis: Long? = null
    private var lastSavedMediaMillis: Long? = null

    fun markCollectorStarted(mediaMillis: Long) {
        synchronized(lock) {
            val clean = mediaMillis.coerceAtLeast(0L)
            latestMediaMillis = maxOf(latestMediaMillis, clean)
            collectorStartedMediaMillis = clean
        }
    }

    /** 记录一次成功发起的保存（包含手动/快捷键保存），避免随后迟到弹幕重复连存。 */
    fun markSaved(mediaMillis: Long) {
        synchronized(lock) {
            val clean = mediaMillis.coerceAtLeast(0L)
            latestMediaMillis = maxOf(latestMediaMillis, clean)
            lastSavedMediaMillis = maxOf(lastSavedMediaMillis ?: 0L, clean)
        }
    }

    fun updateConfig(
        enabled: Boolean,
        sensitivity: ReplaySurgeSensitivity,
        cooldownSeconds: Int,
    ) {
        synchronized(lock) {
            this.enabled = enabled
            this.sensitivity = sensitivity
            this.cooldownMillis = sanitizeReplaySurgeCooldownSeconds(cooldownSeconds) * 1_000L
        }
    }

    fun onDanmaku(
        item: DanmakuItem,
        bufferedMillis: Long,
        isBuffering: Boolean = true,
        savingCount: Int = 0,
        targetWindowMillis: Long = MonitorConfig.DEFAULT_REPLAY_DURATION_SECONDS * 1_000L,
    ): Decision = synchronized(lock) {
        val itemMillis = item.atMillis.coerceAtLeast(0L)
        val now = maxOf(latestMediaMillis, itemMillis)
        latestMediaMillis = now
        pruneHistoryLocked(now)

        if (!isSurgeEligible(item)) {
            return@synchronized Decision.Ignored(IgnoreReason.NON_SURGE_KIND, now)
        }

        insertSortedLocked(itemMillis, now)

        if (!enabled) {
            return@synchronized Decision.Ignored(IgnoreReason.DISABLED, now)
        }

        val collectorStart = collectorStartedMediaMillis
        val inSessionWarmup = now < warmupMillis
        val inCollectorWarmup = collectorStart != null && (now - collectorStart) < minCollectorWarmupMillis
        if (inSessionWarmup || inCollectorWarmup) {
            return@synchronized Decision.Ignored(IgnoreReason.WARMUP, now)
        }

        if (!isBuffering) {
            return@synchronized Decision.Ignored(IgnoreReason.BUFFER_NOT_READY, now)
        }

        val requiredBufferMillis = effectiveMinBufferedMillis(targetWindowMillis)
        if (bufferedMillis < requiredBufferMillis) {
            return@synchronized Decision.Ignored(IgnoreReason.INSUFFICIENT_BUFFER, now)
        }

        if (savingCount > 0) {
            return@synchronized Decision.Ignored(IgnoreReason.SAVE_IN_PROGRESS, now)
        }

        val lastSaved = lastSavedMediaMillis
        val requiredCooldown = effectiveCooldownMillis(targetWindowMillis)
        if (lastSaved != null && (now - lastSaved) < requiredCooldown) {
            return@synchronized Decision.Ignored(IgnoreReason.COOLDOWN, now)
        }

        val shortStart = (now - shortWindowMillis).coerceAtLeast(0L)
        val burstCount = countRangeLocked(shortStart, now, inclusiveEnd = true)
        val threshold = thresholdFor(sensitivity)
        if (burstCount < threshold.minBurstCount) {
            return@synchronized Decision.Ignored(
                reason = IgnoreReason.BELOW_ABSOLUTE_THRESHOLD,
                atMediaMillis = now,
                burstCount = burstCount,
            )
        }

        val baselineRatePerSec = computeBaselineRateLocked(
            baselineEnd = shortStart,
            originMillis = collectorStart ?: 0L,
        )
        val effectiveBaselineRate = maxOf(baselineRatePerSec, threshold.baselineFloorRatePerSec)
        val burstRatePerSec = burstCount * 1_000.0 / shortWindowMillis.toDouble()
        val ratio = burstRatePerSec / effectiveBaselineRate
        if (ratio < threshold.minMultiplier) {
            return@synchronized Decision.Ignored(
                reason = IgnoreReason.BELOW_BASELINE_RATIO,
                atMediaMillis = now,
                burstCount = burstCount,
                baselineRatePerSec = baselineRatePerSec,
            )
        }

        lastSavedMediaMillis = now
        val windowSec = (shortWindowMillis / 1_000.0).let {
            if (shortWindowMillis % 1_000L == 0L) "${shortWindowMillis / 1_000L}"
            else String.format(Locale.US, "%.1f", it)
        }
        val summary = "${windowSec} 秒内 $burstCount 条弹幕，基线 ${String.format(Locale.US, "%.1f", ratio)} 倍"
        Decision.Triggered(
            atMediaMillis = now,
            burstCount = burstCount,
            burstRatePerSec = burstRatePerSec,
            baselineRatePerSec = baselineRatePerSec,
            ratio = ratio,
            minRequiredBurstCount = threshold.minBurstCount,
            summary = summary,
        )
    }

    internal fun isSurgeEligible(item: DanmakuItem): Boolean =
        (item.kind == DanmakuKind.CHAT || item.kind == DanmakuKind.SUPER_CHAT) &&
            item.gift == null &&
            !item.isGiftBannerEvent(sessionPlatform)

    private fun effectiveMinBufferedMillis(targetWindowMillis: Long): Long =
        if (targetWindowMillis > 0L) minBufferedMillis.coerceAtMost(targetWindowMillis) else minBufferedMillis

    private fun effectiveCooldownMillis(targetWindowMillis: Long): Long {
        val windowFloor = if (targetWindowMillis > 0L) minOf(shortWindowMillis, targetWindowMillis) else shortWindowMillis
        return maxOf(cooldownMillis, windowFloor)
    }

    private fun insertSortedLocked(ts: Long, now: Long) {
        val retentionStart = (now - (shortWindowMillis + baselineWindowMillis)).coerceAtLeast(0L)
        if (ts < retentionStart) return
        if (historyHead >= history.size || ts >= history.last()) {
            history.add(ts)
        } else {
            val idx = lowerBoundLocked(historyHead, history.size, ts)
            history.add(idx, ts)
        }
        val activeCount = history.size - historyHead
        if (activeCount > MAX_HISTORY_ITEMS) {
            historyHead += activeCount - MAX_HISTORY_ITEMS
        }
        compactIfNeededLocked()
    }

    private fun pruneHistoryLocked(now: Long) {
        val cutoff = (now - (shortWindowMillis + baselineWindowMillis)).coerceAtLeast(0L)
        while (historyHead < history.size && history[historyHead] < cutoff) {
            historyHead++
        }
        compactIfNeededLocked()
    }

    private fun compactIfNeededLocked() {
        if (historyHead >= COMPACT_THRESHOLD && historyHead * 2 >= history.size) {
            history.subList(0, historyHead).clear()
            historyHead = 0
        }
    }

    /**
     * 计算短窗之前 [origin, baselineEnd) 区间内的稳健基线速率（条/秒）。
     * 将历史切分为等长的短窗桶并裁掉最高的 25% 异常峰值桶，防止一次旧爆屏拉高基线导致后续哑火，
     * 同时对持续性热闹直播间保持准确跟踪。
     */
    private fun computeBaselineRateLocked(baselineEnd: Long, originMillis: Long): Double {
        val floor = maxOf(originMillis, baselineEnd - baselineWindowMillis)
        val span = baselineEnd - floor
        if (span < shortWindowMillis) return 0.0

        val bucketCount = (span / shortWindowMillis).toInt()
        if (bucketCount <= 0) return 0.0

        val bucketCounts = IntArray(bucketCount)
        var cursorEnd = baselineEnd
        for (i in 0 until bucketCount) {
            val cursorStart = cursorEnd - shortWindowMillis
            bucketCounts[i] = countRangeLocked(cursorStart, cursorEnd, inclusiveEnd = false)
            cursorEnd = cursorStart
        }
        bucketCounts.sort()
        val dropTop = bucketCount / 4
        val keepCount = (bucketCount - dropTop).coerceAtLeast(1)
        var sum = 0L
        for (i in 0 until keepCount) {
            sum += bucketCounts[i]
        }
        val avgPerBucket = sum.toDouble() / keepCount.toDouble()
        return avgPerBucket * 1_000.0 / shortWindowMillis.toDouble()
    }

    private fun countRangeLocked(startInclusive: Long, endBoundary: Long, inclusiveEnd: Boolean): Int {
        if (historyHead >= history.size) return 0
        if (inclusiveEnd && endBoundary < startInclusive) return 0
        if (!inclusiveEnd && endBoundary <= startInclusive) return 0
        val startIdx = lowerBoundLocked(historyHead, history.size, startInclusive)
        val endTarget = if (inclusiveEnd) endBoundary.coerceAtMost(Long.MAX_VALUE - 1) + 1L else endBoundary
        val endIdx = lowerBoundLocked(startIdx, history.size, endTarget)
        return (endIdx - startIdx).coerceAtLeast(0)
    }

    private fun lowerBoundLocked(fromIndex: Int, toIndex: Int, target: Long): Int {
        var low = fromIndex
        var high = toIndex
        while (low < high) {
            val mid = (low + high) ushr 1
            if (history[mid] < target) low = mid + 1 else high = mid
        }
        return low
    }

    companion object {
        const val DEFAULT_WARMUP_MILLIS = 20_000L
        const val DEFAULT_COLLECTOR_WARMUP_MILLIS = 15_000L
        const val DEFAULT_MIN_BUFFERED_MILLIS = 15_000L
        const val DEFAULT_SHORT_WINDOW_MILLIS = 5_000L
        const val DEFAULT_BASELINE_WINDOW_MILLIS = 60_000L

        private const val MAX_HISTORY_ITEMS = 100_000
        private const val COMPACT_THRESHOLD = 1_024

        internal fun thresholdFor(sensitivity: ReplaySurgeSensitivity): SensitivityThreshold =
            when (sensitivity) {
                ReplaySurgeSensitivity.HIGH -> SensitivityThreshold(
                    minBurstCount = 6,
                    minMultiplier = 2.0,
                    baselineFloorRatePerSec = 0.25,
                )
                ReplaySurgeSensitivity.BALANCED -> SensitivityThreshold(
                    minBurstCount = 8,
                    minMultiplier = 2.5,
                    baselineFloorRatePerSec = 0.30,
                )
                ReplaySurgeSensitivity.LOW -> SensitivityThreshold(
                    minBurstCount = 14,
                    minMultiplier = 3.2,
                    baselineFloorRatePerSec = 0.40,
                )
            }
    }
}
