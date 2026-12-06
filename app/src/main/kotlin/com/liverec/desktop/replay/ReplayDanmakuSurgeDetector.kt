package com.liverec.desktop.replay

import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.isGiftBannerEvent
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.ReplaySurgeParams
import com.liverec.desktop.data.ReplaySurgeSensitivity
import com.liverec.desktop.data.sanitizeReplaySurgeCooldownSeconds
import com.liverec.desktop.platform.PlatformId
import java.util.Locale
import kotlin.math.ceil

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
    shortWindowMillis: Long? = null,
    private val baselineWindowMillis: Long = DEFAULT_BASELINE_WINDOW_MILLIS,
    private val minCollectorWarmupMillis: Long = DEFAULT_COLLECTOR_WARMUP_MILLIS,
    cooldownMillisOverride: Long? = null,
    customEnabled: Boolean = false,
    customParams: ReplaySurgeParams = sensitivity.defaultParams,
) {
    private val initialCustomParams: ReplaySurgeParams = customParams.sanitized()
    private var activeShortWindowMillis: Long = shortWindowMillis
        ?: (if (customEnabled) initialCustomParams.windowSeconds else sensitivity.defaultParams.windowSeconds) * 1_000L

    init {
        require(warmupMillis >= 0L) { "warmupMillis 不能为负数" }
        require(minBufferedMillis >= 0L) { "minBufferedMillis 不能为负数" }
        require(activeShortWindowMillis > 0L) { "shortWindowMillis 必须为正数" }
        require(baselineWindowMillis >= activeShortWindowMillis) { "baselineWindowMillis 必须不小于 shortWindowMillis" }
        require(minCollectorWarmupMillis >= 0L) { "minCollectorWarmupMillis 不能为负数" }
    }

    data class PostRollHeat(
        val recentCount: Int,
        val recentRatePerSec: Double,
        val continueMinCount: Int,
        val continueRateThreshold: Double,
        val isHot: Boolean,
        val latestItemMediaMillis: Long = 0L,
    )

    sealed interface Decision {
        data class Triggered(
            val atMediaMillis: Long,
            val burstCount: Int,
            val burstRatePerSec: Double,
            val baselineRatePerSec: Double,
            val ratio: Double,
            val minRequiredBurstCount: Int,
            val summary: String,
            val requiredRatePerSec: Double = 0.0,
            val windowSeconds: Int = ReplaySurgeParams.DEFAULT_WINDOW_SECONDS,
            val minBurstCount: Int = minRequiredBurstCount,
            val baselineFloorRatePerSec: Double = ReplaySurgeParams.DEFAULT_BASELINE_FLOOR_RATE_PER_SEC,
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
    private var customEnabled: Boolean = customEnabled
    private var customParams: ReplaySurgeParams = initialCustomParams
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
        val preset = sensitivity.defaultParams
        updateConfig(
            enabled = enabled,
            sensitivity = sensitivity,
            cooldownSeconds = cooldownSeconds,
            customEnabled = false,
            windowSeconds = preset.windowSeconds,
            minBurstCount = preset.minBurstCount,
            minMultiplier = preset.minMultiplier,
            baselineFloorRatePerSec = preset.baselineFloorRatePerSec,
        )
    }

    fun updateConfig(
        enabled: Boolean,
        sensitivity: ReplaySurgeSensitivity,
        cooldownSeconds: Int,
        customEnabled: Boolean,
        windowSeconds: Int,
        minBurstCount: Int,
        minMultiplier: Double,
        baselineFloorRatePerSec: Double,
    ) {
        synchronized(lock) {
            this.enabled = enabled
            this.sensitivity = sensitivity
            this.cooldownMillis = sanitizeReplaySurgeCooldownSeconds(cooldownSeconds) * 1_000L
            this.customEnabled = customEnabled
            this.customParams = ReplaySurgeParams(
                windowSeconds = windowSeconds,
                minBurstCount = minBurstCount,
                minMultiplier = minMultiplier,
                baselineFloorRatePerSec = baselineFloorRatePerSec,
            ).sanitized()
            this.activeShortWindowMillis = effectiveParamsLocked().windowSeconds * 1_000L
            pruneHistoryLocked(latestMediaMillis)
        }
    }

    /**
     * 续录期热度查询：基于触发瞬间冻结的基线与触发门槛，判定弹幕是否仍处于高能刷屏态，
     * 防止持续高能把滚动基线自抬高导致智能延展过早结束。
     */
    fun evaluatePostRollHeat(
        nowMediaMillis: Long,
        frozenBaselineRatePerSec: Double,
        triggerRequiredRatePerSec: Double,
        windowMillisOverride: Long? = null,
        minBurstCountOverride: Int? = null,
        baselineFloorOverride: Double? = null,
    ): PostRollHeat = synchronized(lock) {
        val now = nowMediaMillis.coerceAtLeast(0L)
        val params = effectiveParamsLocked()
        val requestedWindow = (windowMillisOverride ?: activeShortWindowMillis).coerceAtLeast(1_000L)
        val evalWindowMillis = minOf(requestedWindow, DEFAULT_SHORT_WINDOW_MILLIS)
        val windowStart = (now - evalWindowMillis).coerceAtLeast(0L)
        val (recentCount, latestItemTs) = countRangeAndLatestLocked(windowStart, now, inclusiveEnd = true)
        val recentRatePerSec = recentCount * 1_000.0 / evalWindowMillis.toDouble()
        val effectiveMinBurst = (minBurstCountOverride ?: params.minBurstCount).coerceAtLeast(1)
        val effectiveFloor = (baselineFloorOverride ?: params.baselineFloorRatePerSec)
            .takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: params.baselineFloorRatePerSec
        val safeFrozenBaseline = frozenBaselineRatePerSec.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
        val safeTriggerRequired = triggerRequiredRatePerSec.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
        val continueMinCount = if (evalWindowMillis == requestedWindow) {
            maxOf(3, (effectiveMinBurst + 1) / 2)
        } else {
            ceil((effectiveMinBurst * evalWindowMillis / requestedWindow.toDouble()) / 2.0)
                .toInt()
                .coerceAtLeast(3)
        }
        val rawContinueRateThreshold = maxOf(
            safeFrozenBaseline * 1.5,
            effectiveFloor * 1.5,
            safeTriggerRequired * 0.55,
        )
        val continueRateThreshold = if (safeTriggerRequired > 0.0) {
            minOf(rawContinueRateThreshold, safeTriggerRequired * 0.9)
        } else {
            rawContinueRateThreshold
        }
        val isHot = recentCount >= continueMinCount && recentRatePerSec >= continueRateThreshold
        PostRollHeat(
            recentCount = recentCount,
            recentRatePerSec = recentRatePerSec,
            continueMinCount = continueMinCount,
            continueRateThreshold = continueRateThreshold,
            isHot = isHot,
            latestItemMediaMillis = latestItemTs,
        )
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

        val shortWindow = activeShortWindowMillis
        val collectorStart = collectorStartedMediaMillis
        val inSessionWarmup = now < effectiveSessionWarmupMillis(shortWindow)
        val inCollectorWarmup = collectorStart != null &&
            (now - collectorStart) < effectiveCollectorWarmupMillis(shortWindow)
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

        val shortStart = (now - shortWindow).coerceAtLeast(0L)
        val burstCount = countRangeLocked(shortStart, now, inclusiveEnd = true)
        val params = effectiveParamsLocked()
        if (burstCount < params.minBurstCount) {
            return@synchronized Decision.Ignored(
                reason = IgnoreReason.BELOW_ABSOLUTE_THRESHOLD,
                atMediaMillis = now,
                burstCount = burstCount,
            )
        }

        val baselineRatePerSec = computeBaselineRateLocked(
            baselineEnd = shortStart,
            originMillis = collectorStart ?: 0L,
            shortWindow = shortWindow,
        )
        val effectiveBaselineRate = maxOf(baselineRatePerSec, params.baselineFloorRatePerSec)
        val burstRatePerSec = burstCount * 1_000.0 / shortWindow.toDouble()
        val ratio = burstRatePerSec / effectiveBaselineRate
        if (ratio < params.minMultiplier) {
            return@synchronized Decision.Ignored(
                reason = IgnoreReason.BELOW_BASELINE_RATIO,
                atMediaMillis = now,
                burstCount = burstCount,
                baselineRatePerSec = baselineRatePerSec,
            )
        }

        lastSavedMediaMillis = now
        val requiredRatePerSec = maxOf(
            effectiveBaselineRate * params.minMultiplier,
            params.minBurstCount * 1_000.0 / shortWindow.toDouble(),
        )
        val windowSecText = (shortWindow / 1_000.0).let {
            if (shortWindow % 1_000L == 0L) "${shortWindow / 1_000L}"
            else String.format(Locale.US, "%.1f", it)
        }
        val summary = "${windowSecText} 秒内 $burstCount 条弹幕，基线 ${String.format(Locale.US, "%.1f", ratio)} 倍"
        Decision.Triggered(
            atMediaMillis = now,
            burstCount = burstCount,
            burstRatePerSec = burstRatePerSec,
            baselineRatePerSec = baselineRatePerSec,
            ratio = ratio,
            minRequiredBurstCount = params.minBurstCount,
            summary = summary,
            requiredRatePerSec = requiredRatePerSec,
            windowSeconds = (shortWindow / 1_000L).toInt().coerceAtLeast(1),
            minBurstCount = params.minBurstCount,
            baselineFloorRatePerSec = params.baselineFloorRatePerSec,
        )
    }

    internal fun isSurgeEligible(item: DanmakuItem): Boolean =
        (item.kind == DanmakuKind.CHAT || item.kind == DanmakuKind.SUPER_CHAT) &&
            item.gift == null &&
            !item.isGiftBannerEvent(sessionPlatform)

    private fun effectiveParamsLocked(): ReplaySurgeParams =
        if (customEnabled) customParams else sensitivity.defaultParams

    private fun effectiveSessionWarmupMillis(shortWindow: Long): Long =
        if (warmupMillis > 0L) maxOf(warmupMillis, shortWindow + DEFAULT_SHORT_WINDOW_MILLIS) else 0L

    private fun effectiveCollectorWarmupMillis(shortWindow: Long): Long =
        if (minCollectorWarmupMillis > 0L) maxOf(minCollectorWarmupMillis, shortWindow + DEFAULT_SHORT_WINDOW_MILLIS) else 0L

    private fun effectiveMinBufferedMillis(targetWindowMillis: Long): Long =
        if (targetWindowMillis > 0L) minBufferedMillis.coerceAtMost(targetWindowMillis) else minBufferedMillis

    private fun effectiveCooldownMillis(targetWindowMillis: Long): Long {
        val windowFloor = if (targetWindowMillis > 0L) minOf(activeShortWindowMillis, targetWindowMillis) else activeShortWindowMillis
        return maxOf(cooldownMillis, windowFloor)
    }

    private fun retentionSpanLocked(): Long =
        activeShortWindowMillis + maxOf(baselineWindowMillis, activeShortWindowMillis)

    private fun insertSortedLocked(ts: Long, now: Long) {
        val retentionStart = (now - retentionSpanLocked()).coerceAtLeast(0L)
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
        val cutoff = (now - retentionSpanLocked()).coerceAtLeast(0L)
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
    private fun computeBaselineRateLocked(baselineEnd: Long, originMillis: Long, shortWindow: Long): Double {
        val effectiveBaselineSpan = maxOf(baselineWindowMillis, shortWindow)
        val floor = maxOf(originMillis, baselineEnd - effectiveBaselineSpan)
        val span = baselineEnd - floor
        if (span <= 0L) return 0.0

        val bucketWindow = minOf(shortWindow, DEFAULT_SHORT_WINDOW_MILLIS)
        if (span < bucketWindow) {
            return countRangeLocked(floor, baselineEnd, inclusiveEnd = false) * 1_000.0 / span.toDouble()
        }

        val bucketCount = (span / bucketWindow).toInt()
        if (bucketCount <= 0) return 0.0

        val bucketCounts = IntArray(bucketCount)
        var cursorEnd = baselineEnd
        for (i in 0 until bucketCount) {
            val cursorStart = cursorEnd - bucketWindow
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
        return avgPerBucket * 1_000.0 / bucketWindow.toDouble()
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

    private fun countRangeAndLatestLocked(
        startInclusive: Long,
        endBoundary: Long,
        inclusiveEnd: Boolean,
    ): Pair<Int, Long> {
        if (historyHead >= history.size) return 0 to 0L
        if (inclusiveEnd && endBoundary < startInclusive) return 0 to 0L
        if (!inclusiveEnd && endBoundary <= startInclusive) return 0 to 0L
        val startIdx = lowerBoundLocked(historyHead, history.size, startInclusive)
        val endTarget = if (inclusiveEnd) endBoundary.coerceAtMost(Long.MAX_VALUE - 1) + 1L else endBoundary
        val endIdx = lowerBoundLocked(startIdx, history.size, endTarget)
        val count = (endIdx - startIdx).coerceAtLeast(0)
        val latest = if (count > 0) history[endIdx - 1] else 0L
        return count to latest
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
            sensitivity.defaultParams.let {
                SensitivityThreshold(
                    minBurstCount = it.minBurstCount,
                    minMultiplier = it.minMultiplier,
                    baselineFloorRatePerSec = it.baselineFloorRatePerSec,
                )
            }
    }
}
