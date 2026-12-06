package com.liverec.desktop.replay

import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.effectivePriceYuan
import com.liverec.desktop.danmaku.isGiftBannerEvent
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.ReplaySurgeParams
import com.liverec.desktop.data.ReplaySurgeSensitivity
import com.liverec.desktop.data.sanitizeReplaySurgeCooldownSeconds
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.replay.ReplayDanmakuSignals.IDENTIFIED_RATIO_THRESHOLD
import java.util.Locale
import kotlin.math.ceil

internal object ReplayDanmakuSignals {
    const val DOUYIN_MASKED_UID = 111111L
    const val EMOTION_MULTIPLIER = 1.35
    const val MAX_EMOTION_MULTIPLIER = 1.5
    const val MIN_PAID_GIFT_YUAN = 5.0
    const val IDENTIFIED_RATIO_THRESHOLD = 0.50

    private const val SPAM_CHANT_MIN_CHAT_COUNT = 6
    private const val SPAM_CHANT_RATIO_NUMERATOR = 4
    private const val SPAM_CHANT_RATIO_DENOMINATOR = 5

    private val WHITESPACE_REGEX = Regex("\\s+")
    private val EMOTION_PUNCT_REGEX = Regex("[?？]{2,}|[!！]{2,}")
    private val LATIN_EMOTION_REGEX = Regex("(?:^|[^a-z0-9])(nb|woc|wtf)(?:$|[^a-z0-9])")
    private val STANDALONE_CAO_REGEX = Regex("(?:^|[\\s\\p{P}\\p{S}])草+(?:$|[\\s\\p{P}\\p{S}])")

    private val EMOTION_KEYWORDS = arrayOf(
        "666",
        "卧槽",
        "我操",
        "我草",
        "笑死",
        "离谱",
        "牛逼",
        "太秀",
        "绝了",
        "破防",
        "哈哈哈哈",
        "逆天",
        "好活",
        "精彩",
        "爆了",
        "神了",
    )

    data class SignalMeta(
        val weight: Double,
        val isChat: Boolean,
        val isEmotion: Boolean,
        val isHighValuePaid: Boolean,
        val normalizedText: String,
        val viewerKey: String?,
    )

    /** 只保留单个观众在当前窗口中权重最高的两票及相应元数据。 */
    class ViewerVoteBucket {
        private var top1Weight = 0.0
        private var top1Paid = false
        private var top1Millis = 0L
        private var top2Weight = 0.0
        private var top2Paid = false
        private var top2Millis = 0L

        fun offer(weight: Double, paid: Boolean = false, atMillis: Long = 0L) {
            if (weight > top1Weight) {
                top2Weight = top1Weight
                top2Paid = top1Paid
                top2Millis = top1Millis
                top1Weight = weight
                top1Paid = paid
                top1Millis = atMillis
            } else if (weight > top2Weight) {
                top2Weight = weight
                top2Paid = paid
                top2Millis = atMillis
            }
        }

        val totalWeight: Double get() = top1Weight + top2Weight
        val paidWeight: Double get() = (if (top1Paid) top1Weight else 0.0) + (if (top2Paid) top2Weight else 0.0)
        val weightedTimeSum: Double get() = top1Millis * top1Weight + top2Millis * top2Weight
        val voteCount: Int get() = if (top2Weight > 0.0) 2 else if (top1Weight > 0.0) 1 else 0
    }

    fun isLegacyEligible(item: DanmakuItem, sessionPlatform: PlatformId?): Boolean =
        (item.kind == DanmakuKind.CHAT || item.kind == DanmakuKind.SUPER_CHAT) &&
            item.gift == null &&
            !item.isGiftBannerEvent(sessionPlatform)

    fun isSmartEligible(item: DanmakuItem, sessionPlatform: PlatformId?): Boolean = when (item.kind) {
        DanmakuKind.CHAT, DanmakuKind.SUPER_CHAT -> isLegacyEligible(item, sessionPlatform)
        DanmakuKind.GIFT, DanmakuKind.MEMBER -> isHighValuePaidGiftOrGuard(item)
        DanmakuKind.OTHER -> false
    }

    fun isHighValuePaidGiftOrGuard(item: DanmakuItem): Boolean {
        val meta = item.gift ?: return false
        if (meta.guardLevel > 0) return true
        return meta.isPaidGold && item.effectivePriceYuan() >= MIN_PAID_GIFT_YUAN
    }

    fun normalizeText(raw: String): String =
        raw.trim().replace(WHITESPACE_REGEX, " ").lowercase(Locale.ROOT)

    fun isHighEnergyEmotion(normalized: String): Boolean {
        if (normalized.isEmpty()) return false
        if (EMOTION_PUNCT_REGEX.containsMatchIn(normalized)) return true
        for (keyword in EMOTION_KEYWORDS) {
            if (normalized.contains(keyword)) return true
        }
        if (LATIN_EMOTION_REGEX.containsMatchIn(normalized)) return true
        if (STANDALONE_CAO_REGEX.containsMatchIn(normalized)) return true
        return false
    }

    fun isSpamChant(chatCount: Int, chatTextCounts: Map<String, Int>): Boolean =
        chatCount >= SPAM_CHANT_MIN_CHAT_COUNT && chatTextCounts.any { (text, count) ->
            count.toLong() * SPAM_CHANT_RATIO_DENOMINATOR >= chatCount.toLong() * SPAM_CHANT_RATIO_NUMERATOR &&
                !isHighEnergyEmotion(text) && !text.contains("哈哈哈")
        }

    fun resolveViewerKey(item: DanmakuItem, sessionPlatform: PlatformId?): String? {
        if (item.uid > 0L && !(sessionPlatform == PlatformId.DOUYIN && item.uid == DOUYIN_MASKED_UID)) {
            return "u:${item.uid}"
        }
        val cleanName = item.user.trim()
        if (cleanName.length >= 2 && !cleanName.contains('*')) {
            return "n:${cleanName.lowercase(Locale.ROOT)}"
        }
        return null
    }

    fun scoreSmartSignal(item: DanmakuItem, sessionPlatform: PlatformId?): SignalMeta {
        val viewerKey = resolveViewerKey(item, sessionPlatform)
        return when (item.kind) {
            DanmakuKind.CHAT -> {
                val normalized = normalizeText(item.text)
                val emotion = isHighEnergyEmotion(normalized)
                val weight = if (emotion) EMOTION_MULTIPLIER.coerceAtMost(MAX_EMOTION_MULTIPLIER) else 1.0
                SignalMeta(
                    weight = weight,
                    isChat = true,
                    isEmotion = emotion,
                    isHighValuePaid = false,
                    normalizedText = normalized,
                    viewerKey = viewerKey,
                )
            }
            DanmakuKind.SUPER_CHAT -> {
                val priceYuan = maxOf(item.effectivePriceYuan(), item.price.toDouble().coerceAtLeast(0.0))
                val weight = when {
                    priceYuan >= 100.0 -> 3.0
                    priceYuan >= 50.0 -> 2.2
                    else -> 1.6
                }
                SignalMeta(
                    weight = weight,
                    isChat = false,
                    isEmotion = false,
                    isHighValuePaid = true,
                    normalizedText = "",
                    viewerKey = viewerKey,
                )
            }
            DanmakuKind.GIFT, DanmakuKind.MEMBER -> {
                val guardLevel = item.gift?.guardLevel ?: 0
                val priceYuan = item.effectivePriceYuan()
                val weight = when {
                    guardLevel > 0 || priceYuan >= 50.0 -> 2.8
                    priceYuan >= 10.0 -> 2.0
                    else -> 1.5
                }
                SignalMeta(
                    weight = weight,
                    isChat = false,
                    isEmotion = false,
                    isHighValuePaid = true,
                    normalizedText = "",
                    viewerKey = viewerKey,
                )
            }
            DanmakuKind.OTHER -> SignalMeta(
                weight = 0.0,
                isChat = false,
                isEmotion = false,
                isHighValuePaid = false,
                normalizedText = "",
                viewerKey = viewerKey,
            )
        }
    }
}

/**
 * 纯 Kotlin 弹幕激增检测器：基于媒体输出时间轴与自适应基线，兼顾冷清与热闹房间。
 *
 * 机制要点：
 * 1. 预热保护：开播缓冲初期或弹幕连接刚建立的短时间内不触发，防止历史缓存弹幕或欢迎语误触；
 * 2. 口径过滤：默认仅统计真实聊天与醒目留言（SC）；开启 `smartScoringEnabled` 后支持情绪词加权、高价值付费礼物/舰长信号、按观众身份防刷屏与抽奖口令过滤，并对匿名直播间自动安全回退；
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
    smartScoringEnabled: Boolean = false,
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
            val weightedBurstScore: Double = burstCount.toDouble(),
            val uniqueViewerCount: Int = 0,
            val highlightScore: Double = ratio,
            val smartScoringEnabled: Boolean = false,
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
        SPAM_CHANT,
        INSUFFICIENT_UNIQUE_VIEWERS,
    }

    internal data class SensitivityThreshold(
        val minBurstCount: Int,
        val minMultiplier: Double,
        val baselineFloorRatePerSec: Double,
    )

    private data class HistoryEntry(
        val atMillis: Long,
        val smartWeight: Double,
        val isLegacyEligible: Boolean,
        val isChat: Boolean,
        val isHighValuePaid: Boolean,
        val normalizedText: String,
        val viewerKey: String?,
    )

    private data class SmartWindowSummary(
        val rawBurstCount: Int,
        val rawWeightedScore: Double,
        val cappedWeightedScore: Double,
        val paidWeightSum: Double,
        val uniqueViewerCount: Int,
        val identifiedRatio: Double,
        val isSpamChant: Boolean,
        val latestItemMediaMillis: Long = 0L,
    )

    private val lock = Any()
    private val history = ArrayList<HistoryEntry>()
    private var historyHead = 0

    private var enabled: Boolean = enabled
    private var sensitivity: ReplaySurgeSensitivity = sensitivity
    private var customEnabled: Boolean = customEnabled
    private var customParams: ReplaySurgeParams = initialCustomParams
    private var smartScoringEnabled: Boolean = smartScoringEnabled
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
        updateConfigInternal(
            enabled = enabled,
            sensitivity = sensitivity,
            cooldownSeconds = cooldownSeconds,
            customEnabled = false,
            windowSeconds = preset.windowSeconds,
            minBurstCount = preset.minBurstCount,
            minMultiplier = preset.minMultiplier,
            baselineFloorRatePerSec = preset.baselineFloorRatePerSec,
            smartScoringEnabledOverride = null,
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
        updateConfigInternal(
            enabled = enabled,
            sensitivity = sensitivity,
            cooldownSeconds = cooldownSeconds,
            customEnabled = customEnabled,
            windowSeconds = windowSeconds,
            minBurstCount = minBurstCount,
            minMultiplier = minMultiplier,
            baselineFloorRatePerSec = baselineFloorRatePerSec,
            smartScoringEnabledOverride = null,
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
        smartScoringEnabled: Boolean,
    ) {
        updateConfigInternal(
            enabled = enabled,
            sensitivity = sensitivity,
            cooldownSeconds = cooldownSeconds,
            customEnabled = customEnabled,
            windowSeconds = windowSeconds,
            minBurstCount = minBurstCount,
            minMultiplier = minMultiplier,
            baselineFloorRatePerSec = baselineFloorRatePerSec,
            smartScoringEnabledOverride = smartScoringEnabled,
        )
    }

    private fun updateConfigInternal(
        enabled: Boolean,
        sensitivity: ReplaySurgeSensitivity,
        cooldownSeconds: Int,
        customEnabled: Boolean,
        windowSeconds: Int,
        minBurstCount: Int,
        minMultiplier: Double,
        baselineFloorRatePerSec: Double,
        smartScoringEnabledOverride: Boolean?,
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
            if (smartScoringEnabledOverride != null) {
                this.smartScoringEnabled = smartScoringEnabledOverride
            }
            this.activeShortWindowMillis = effectiveParamsLocked().windowSeconds * 1_000L
            pruneHistoryLocked(latestMediaMillis)
        }
    }

    /**
     * 续录期以触发瞬间的基线和门槛评估热度，避免滚动基线抬高导致提前结束。
     * [useSmartScoring] 可冻结触发时的计分口径，避免设置热切后混用条数与加权分数。
     */
    fun evaluatePostRollHeat(
        nowMediaMillis: Long,
        frozenBaselineRatePerSec: Double,
        triggerRequiredRatePerSec: Double,
        windowMillisOverride: Long? = null,
        minBurstCountOverride: Int? = null,
        baselineFloorOverride: Double? = null,
        useSmartScoring: Boolean? = null,
    ): PostRollHeat = synchronized(lock) {
        val now = nowMediaMillis.coerceAtLeast(0L)
        val params = effectiveParamsLocked()
        val requestedWindow = (windowMillisOverride ?: activeShortWindowMillis).coerceAtLeast(1_000L)
        val evalWindowMillis = minOf(requestedWindow, DEFAULT_SHORT_WINDOW_MILLIS)
        val windowStart = (now - evalWindowMillis).coerceAtLeast(0L)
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

        val effectiveSmart = useSmartScoring ?: this.smartScoringEnabled
        val recentCount: Int
        val effectiveScore: Double
        val latestItemTs: Long
        if (effectiveSmart) {
            val windowSummary = evaluateSmartShortWindowLocked(windowStart, now)
            val hasTooFewViewers = windowSummary.identifiedRatio >= IDENTIFIED_RATIO_THRESHOLD &&
                windowSummary.uniqueViewerCount < RELAXED_MIN_UNIQUE_VIEWERS
            if (windowSummary.isSpamChant || hasTooFewViewers) {
                // 即使调用方独立聚合峰值，过滤掉的窗口也不能抬高条数或速率指标。
                return@synchronized PostRollHeat(
                    recentCount = 0,
                    recentRatePerSec = 0.0,
                    continueMinCount = continueMinCount,
                    continueRateThreshold = continueRateThreshold,
                    isHot = false,
                )
            }
            recentCount = windowSummary.rawBurstCount
            effectiveScore = windowSummary.cappedWeightedScore
            latestItemTs = windowSummary.latestItemMediaMillis
        } else {
            val (count, latest) = legacyRangeCountAndLatestLocked(windowStart, now)
            recentCount = count
            effectiveScore = count.toDouble()
            latestItemTs = latest
        }
        val evalWindowSec = evalWindowMillis / 1_000.0
        val recentRatePerSec = effectiveScore / evalWindowSec
        val meetsMinVolume = effectiveScore >= continueMinCount.toDouble()
        PostRollHeat(
            recentCount = recentCount,
            recentRatePerSec = recentRatePerSec,
            continueMinCount = continueMinCount,
            continueRateThreshold = continueRateThreshold,
            isHot = meetsMinVolume && recentRatePerSec >= continueRateThreshold,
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

        val isLegacyEligible = ReplayDanmakuSignals.isLegacyEligible(item, sessionPlatform)
        if (!isLegacyEligible && !(smartScoringEnabled && ReplayDanmakuSignals.isSmartEligible(item, sessionPlatform))) {
            return@synchronized Decision.Ignored(IgnoreReason.NON_SURGE_KIND, now)
        }

        val signal = ReplayDanmakuSignals.scoreSmartSignal(item, sessionPlatform)
        val entry = HistoryEntry(
            atMillis = itemMillis,
            smartWeight = signal.weight,
            isLegacyEligible = isLegacyEligible,
            isChat = signal.isChat,
            isHighValuePaid = signal.isHighValuePaid,
            normalizedText = signal.normalizedText,
            viewerKey = signal.viewerKey,
        )
        insertSortedLocked(entry, now)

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
        val params = effectiveParamsLocked()

        val burstCount: Int
        val weightedBurstScore: Double
        val uniqueViewerCount: Int
        val paidWeightSum: Double

        if (smartScoringEnabled) {
            val windowSummary = evaluateSmartShortWindowLocked(shortStart, now)
            burstCount = windowSummary.rawBurstCount
            uniqueViewerCount = windowSummary.uniqueViewerCount
            paidWeightSum = windowSummary.paidWeightSum

            if (windowSummary.isSpamChant) {
                return@synchronized Decision.Ignored(
                    reason = IgnoreReason.SPAM_CHANT,
                    atMediaMillis = now,
                    burstCount = burstCount,
                )
            }

            if (windowSummary.rawWeightedScore < params.minBurstCount.toDouble() &&
                burstCount < params.minBurstCount
            ) {
                return@synchronized Decision.Ignored(
                    reason = IgnoreReason.BELOW_ABSOLUTE_THRESHOLD,
                    atMediaMillis = now,
                    burstCount = burstCount,
                )
            }

            val identifiedRatio = windowSummary.identifiedRatio
            if (identifiedRatio >= IDENTIFIED_RATIO_THRESHOLD) {
                val requiredUniqueViewers = if (paidWeightSum >= HIGH_VALUE_PAID_RELAX_WEIGHT) {
                    RELAXED_MIN_UNIQUE_VIEWERS
                } else {
                    maxOf(DEFAULT_MIN_UNIQUE_VIEWERS, ceil(params.minBurstCount * UNIQUE_VIEWER_RATIO).toInt())
                }
                val adjustedMinUnique = if (identifiedRatio < 1.0) {
                    ceil(requiredUniqueViewers * identifiedRatio).toInt().coerceAtLeast(RELAXED_MIN_UNIQUE_VIEWERS)
                } else {
                    requiredUniqueViewers
                }
                if (uniqueViewerCount < adjustedMinUnique) {
                    return@synchronized Decision.Ignored(
                        reason = IgnoreReason.INSUFFICIENT_UNIQUE_VIEWERS,
                        atMediaMillis = now,
                        burstCount = burstCount,
                    )
                }
            }

            weightedBurstScore = windowSummary.cappedWeightedScore
            if (weightedBurstScore < params.minBurstCount.toDouble()) {
                return@synchronized Decision.Ignored(
                    reason = IgnoreReason.BELOW_ABSOLUTE_THRESHOLD,
                    atMediaMillis = now,
                    burstCount = burstCount,
                )
            }
        } else {
            burstCount = countLegacyRangeLocked(shortStart, now, inclusiveEnd = true)
            weightedBurstScore = burstCount.toDouble()
            uniqueViewerCount = countLegacyUniqueViewersLocked(shortStart, now)
            paidWeightSum = 0.0
            if (burstCount < params.minBurstCount) {
                return@synchronized Decision.Ignored(
                    reason = IgnoreReason.BELOW_ABSOLUTE_THRESHOLD,
                    atMediaMillis = now,
                    burstCount = burstCount,
                )
            }
        }

        val baselineRatePerSec = computeBaselineRateLocked(
            baselineEnd = shortStart,
            originMillis = collectorStart ?: 0L,
            shortWindow = shortWindow,
            useSmartWeight = smartScoringEnabled,
        )
        val effectiveBaselineRate = maxOf(baselineRatePerSec, params.baselineFloorRatePerSec)
        val burstRatePerSec = weightedBurstScore * 1_000.0 / shortWindow.toDouble()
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
        val highlightScore = if (smartScoringEnabled) {
            val diversityFactor = if (uniqueViewerCount > 0) {
                1.0 + (uniqueViewerCount.coerceAtMost(30) / 30.0) * 0.25
            } else {
                1.0
            }
            val paidFactor = 1.0 + (paidWeightSum / 10.0).coerceAtMost(0.5)
            ratio * diversityFactor * paidFactor
        } else {
            ratio
        }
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
            weightedBurstScore = weightedBurstScore,
            uniqueViewerCount = uniqueViewerCount,
            highlightScore = highlightScore,
            smartScoringEnabled = this.smartScoringEnabled,
        )
    }

    internal fun isSurgeEligible(item: DanmakuItem): Boolean = synchronized(lock) {
        isSurgeEligibleLocked(item)
    }

    private fun isSurgeEligibleLocked(item: DanmakuItem): Boolean =
        if (smartScoringEnabled) {
            ReplayDanmakuSignals.isSmartEligible(item, sessionPlatform)
        } else {
            ReplayDanmakuSignals.isLegacyEligible(item, sessionPlatform)
        }

    private fun evaluateSmartShortWindowLocked(startInclusive: Long, endInclusive: Long): SmartWindowSummary {
        val (startIdx, endIdx) = rangeIndicesLocked(startInclusive, endInclusive, inclusiveEnd = true)
        val rawBurstCount = (endIdx - startIdx).coerceAtLeast(0)
        if (rawBurstCount <= 0) {
            return SmartWindowSummary(
                rawBurstCount = 0,
                rawWeightedScore = 0.0,
                cappedWeightedScore = 0.0,
                paidWeightSum = 0.0,
                uniqueViewerCount = 0,
                identifiedRatio = 0.0,
                isSpamChant = false,
            )
        }

        var rawWeightedScore = 0.0
        var identifiedCount = 0
        var anonymousScore = 0.0
        var anonymousPaidScore = 0.0
        var chatCount = 0
        val chatTextCounts = HashMap<String, Int>()
        val viewerBuckets = HashMap<String, ReplayDanmakuSignals.ViewerVoteBucket>()

        for (i in startIdx until endIdx) {
            val entry = history[i]
            rawWeightedScore += entry.smartWeight
            if (entry.isChat) {
                chatCount++
                chatTextCounts[entry.normalizedText] = (chatTextCounts[entry.normalizedText] ?: 0) + 1
            }
            val vKey = entry.viewerKey
            if (vKey != null) {
                identifiedCount++
                val bucket = viewerBuckets.getOrPut(vKey) { ReplayDanmakuSignals.ViewerVoteBucket() }
                bucket.offer(entry.smartWeight, entry.isHighValuePaid)
            } else {
                anonymousScore += entry.smartWeight
                if (entry.isHighValuePaid) {
                    anonymousPaidScore += entry.smartWeight
                }
            }
        }

        val isSpamChant = ReplayDanmakuSignals.isSpamChant(chatCount, chatTextCounts)

        val identifiedRatio = identifiedCount.toDouble() / rawBurstCount.toDouble()
        val cappedWeightedScore: Double
        val paidWeightSum: Double
        if (identifiedRatio >= IDENTIFIED_RATIO_THRESHOLD) {
            var viewerWeightedSum = 0.0
            var viewerPaidSum = 0.0
            for (bucket in viewerBuckets.values) {
                viewerWeightedSum += bucket.totalWeight
                viewerPaidSum += bucket.paidWeight
            }
            cappedWeightedScore = viewerWeightedSum + anonymousScore
            paidWeightSum = viewerPaidSum + anonymousPaidScore
        } else {
            // 多数为匿名不可区分观众时，自动跳过按人去重，仅保留文本复读检测与加权打分。
            var allPaidSum = 0.0
            for (i in startIdx until endIdx) {
                val entry = history[i]
                if (entry.isHighValuePaid) {
                    allPaidSum += entry.smartWeight
                }
            }
            cappedWeightedScore = rawWeightedScore
            paidWeightSum = allPaidSum
        }

        return SmartWindowSummary(
            rawBurstCount = rawBurstCount,
            rawWeightedScore = rawWeightedScore,
            cappedWeightedScore = cappedWeightedScore,
            paidWeightSum = paidWeightSum,
            uniqueViewerCount = viewerBuckets.size,
            identifiedRatio = identifiedRatio,
            isSpamChant = isSpamChant,
            latestItemMediaMillis = history[endIdx - 1].atMillis,
        )
    }

    private fun countLegacyUniqueViewersLocked(startInclusive: Long, endInclusive: Long): Int {
        val (startIdx, endIdx) = rangeIndicesLocked(startInclusive, endInclusive, inclusiveEnd = true)
        if (startIdx >= endIdx) return 0
        val keys = HashSet<String>()
        for (i in startIdx until endIdx) {
            val entry = history[i]
            if (entry.isLegacyEligible) entry.viewerKey?.let { keys.add(it) }
        }
        return keys.size
    }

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

    private fun insertSortedLocked(entry: HistoryEntry, now: Long) {
        val retentionStart = (now - retentionSpanLocked()).coerceAtLeast(0L)
        if (entry.atMillis < retentionStart) return
        if (historyHead >= history.size || entry.atMillis >= history.last().atMillis) {
            history.add(entry)
        } else {
            val idx = lowerBoundLocked(historyHead, history.size, entry.atMillis)
            history.add(idx, entry)
        }
        val activeCount = history.size - historyHead
        if (activeCount > MAX_HISTORY_ITEMS) {
            historyHead += activeCount - MAX_HISTORY_ITEMS
        }
        compactIfNeededLocked()
    }

    private fun pruneHistoryLocked(now: Long) {
        val cutoff = (now - retentionSpanLocked()).coerceAtLeast(0L)
        while (historyHead < history.size && history[historyHead].atMillis < cutoff) {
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
     * 计算短窗之前 [origin, baselineEnd) 区间内的稳健基线速率（条/秒或加权分/秒）。
     * 将历史切分为等长的短窗桶并裁掉最高的 25% 异常峰值桶，防止一次旧爆屏拉高基线导致后续哑火，
     * 同时对持续性热闹直播间保持准确跟踪。
     */
    private fun computeBaselineRateLocked(
        baselineEnd: Long,
        originMillis: Long,
        shortWindow: Long,
        useSmartWeight: Boolean,
    ): Double {
        val effectiveBaselineSpan = maxOf(baselineWindowMillis, shortWindow)
        val floor = maxOf(originMillis, baselineEnd - effectiveBaselineSpan)
        val span = baselineEnd - floor
        if (span <= 0L) return 0.0

        val bucketWindow = minOf(shortWindow, DEFAULT_SHORT_WINDOW_MILLIS)
        if (span < bucketWindow) {
            val total = if (useSmartWeight) {
                weightedSumRangeLocked(floor, baselineEnd, inclusiveEnd = false)
            } else {
                countLegacyRangeLocked(floor, baselineEnd, inclusiveEnd = false).toDouble()
            }
            return total * 1_000.0 / span.toDouble()
        }

        val bucketCount = (span / bucketWindow).toInt()
        if (bucketCount <= 0) return 0.0

        val bucketScores = DoubleArray(bucketCount)
        var cursorEnd = baselineEnd
        for (i in 0 until bucketCount) {
            val cursorStart = cursorEnd - bucketWindow
            bucketScores[i] = if (useSmartWeight) {
                weightedSumRangeLocked(cursorStart, cursorEnd, inclusiveEnd = false)
            } else {
                countLegacyRangeLocked(cursorStart, cursorEnd, inclusiveEnd = false).toDouble()
            }
            cursorEnd = cursorStart
        }
        bucketScores.sort()
        val dropTop = bucketCount / 4
        val keepCount = (bucketCount - dropTop).coerceAtLeast(1)
        var sum = 0.0
        for (i in 0 until keepCount) {
            sum += bucketScores[i]
        }
        val avgPerBucket = sum / keepCount.toDouble()
        return avgPerBucket * 1_000.0 / bucketWindow.toDouble()
    }

    private fun rangeIndicesLocked(startInclusive: Long, endBoundary: Long, inclusiveEnd: Boolean): Pair<Int, Int> {
        if (historyHead >= history.size) return historyHead to historyHead
        if (inclusiveEnd && endBoundary < startInclusive) return historyHead to historyHead
        if (!inclusiveEnd && endBoundary <= startInclusive) return historyHead to historyHead
        val startIdx = lowerBoundLocked(historyHead, history.size, startInclusive)
        val endTarget = if (inclusiveEnd) endBoundary.coerceAtMost(Long.MAX_VALUE - 1) + 1L else endBoundary
        val endIdx = lowerBoundLocked(startIdx, history.size, endTarget)
        return startIdx to endIdx
    }

    private fun countLegacyRangeLocked(startInclusive: Long, endBoundary: Long, inclusiveEnd: Boolean): Int {
        val (startIdx, endIdx) = rangeIndicesLocked(startInclusive, endBoundary, inclusiveEnd)
        var count = 0
        for (i in startIdx until endIdx) {
            if (history[i].isLegacyEligible) count++
        }
        return count
    }

    private fun weightedSumRangeLocked(startInclusive: Long, endBoundary: Long, inclusiveEnd: Boolean): Double {
        val (startIdx, endIdx) = rangeIndicesLocked(startInclusive, endBoundary, inclusiveEnd)
        if (startIdx >= endIdx) return 0.0
        var sum = 0.0
        for (i in startIdx until endIdx) {
            sum += history[i].smartWeight
        }
        return sum
    }

    private fun legacyRangeCountAndLatestLocked(startInclusive: Long, endInclusive: Long): Pair<Int, Long> {
        val (startIdx, endIdx) = rangeIndicesLocked(startInclusive, endInclusive, inclusiveEnd = true)
        var count = 0
        var latest = 0L
        for (i in startIdx until endIdx) {
            val entry = history[i]
            if (entry.isLegacyEligible) {
                count++
                latest = entry.atMillis
            }
        }
        return count to latest
    }

    private fun lowerBoundLocked(fromIndex: Int, toIndex: Int, target: Long): Int {
        var low = fromIndex
        var high = toIndex
        while (low < high) {
            val mid = (low + high) ushr 1
            if (history[mid].atMillis < target) low = mid + 1 else high = mid
        }
        return low
    }

    companion object {
        const val DEFAULT_WARMUP_MILLIS = 20_000L
        const val DEFAULT_COLLECTOR_WARMUP_MILLIS = 15_000L
        const val DEFAULT_MIN_BUFFERED_MILLIS = 15_000L
        const val DEFAULT_SHORT_WINDOW_MILLIS = 5_000L
        const val DEFAULT_BASELINE_WINDOW_MILLIS = 60_000L
        const val DOUYIN_MASKED_UID = ReplayDanmakuSignals.DOUYIN_MASKED_UID

        private const val MAX_HISTORY_ITEMS = 100_000
        private const val COMPACT_THRESHOLD = 1_024
        private const val DEFAULT_MIN_UNIQUE_VIEWERS = 3
        private const val RELAXED_MIN_UNIQUE_VIEWERS = 2
        private const val UNIQUE_VIEWER_RATIO = 0.4
        private const val HIGH_VALUE_PAID_RELAX_WEIGHT = 4.0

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
