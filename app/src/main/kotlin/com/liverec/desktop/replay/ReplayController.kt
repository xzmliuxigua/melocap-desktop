package com.liverec.desktop.replay

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.danmaku.DanmakuClients
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.effectivePriceCoin
import com.liverec.desktop.data.DANMAKU_INHERIT
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.PerRoomSurgePolicy
import com.liverec.desktop.data.REPLAY_DURATION_INHERIT
import com.liverec.desktop.data.ReplayBufferStorageMode
import com.liverec.desktop.data.ReplayHotkeyAction
import com.liverec.desktop.data.ReplaySurgeParams
import com.liverec.desktop.data.ReplaySurgeSensitivity
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.effectiveRecordDanmaku
import com.liverec.desktop.data.effectiveReplayDurationSeconds
import com.liverec.desktop.data.effectiveSwitch
import com.liverec.desktop.data.sanitizeReplayManualForwardPostSeconds
import com.liverec.desktop.data.sanitizeReplayManualForwardPreSeconds
import com.liverec.desktop.data.sanitizeReplayManualIncrementalOverlapSeconds
import com.liverec.desktop.data.sanitizeReplaySurgeBaselineFloor
import com.liverec.desktop.data.sanitizeReplaySurgeBitrateLagMaxSeconds
import com.liverec.desktop.data.sanitizeReplaySurgeCooldownSeconds
import com.liverec.desktop.data.sanitizeReplaySurgeMaxPostSeconds
import com.liverec.desktop.data.sanitizeReplaySurgeMinBurstCount
import com.liverec.desktop.data.sanitizeReplaySurgeMinMultiplier
import com.liverec.desktop.data.sanitizeReplaySurgePostSeconds
import com.liverec.desktop.data.sanitizeReplaySurgePreSeconds
import com.liverec.desktop.data.sanitizeReplaySurgeQuietTailSeconds
import com.liverec.desktop.data.sanitizeReplaySurgeWindowSeconds
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.platform.LiveState
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.RoomInfo
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.recorder.FlvRecorder
import com.liverec.desktop.recorder.FlvTag
import com.liverec.desktop.recorder.FlvTagSink
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.recorder.RoomOverrides
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

enum class ReplayPhase { PREPARING, BUFFERING, STOPPING }

internal const val STREAM_STALL_THRESHOLD_MILLIS = 4_000L
internal const val SURGE_POST_ROLL_POLL_MILLIS = 500L
internal const val SURGE_QUIET_TAIL_MILLIS = 8_000L
internal const val SURGE_WALL_FALLBACK_EXTRA_MILLIS = 15_000L
internal const val HOTKEY_DEBOUNCE_MILLIS = 2_500L
internal const val MANUAL_INCREMENTAL_OVERLAP_MILLIS =
    MonitorConfig.DEFAULT_REPLAY_MANUAL_INCREMENTAL_OVERLAP_SECONDS * 1_000L
internal const val MANUAL_INCREMENTAL_MIN_WINDOW_MILLIS = 10_000L
internal const val MANUAL_FORWARD_WALL_FALLBACK_EXTRA_MILLIS = SURGE_WALL_FALLBACK_EXTRA_MILLIS

internal enum class SurgeSealReason {
    CAPTURE_SEALED,
    STREAM_STALLED,
    BASE_POST_REACHED,
    QUIET_TAIL_REACHED,
    MAX_POST_REACHED,
    WALL_CLOCK_TIMEOUT,
    SESSION_ENDED,
}

internal enum class ManualForwardSealReason {
    CAPTURE_SEALED,
    STREAM_STALLED,
    TARGET_POST_REACHED,
    WALL_CLOCK_TIMEOUT,
    SESSION_ENDED,
}

internal data class SurgePostRollPolicy(
    val preSeconds: Int = MonitorConfig.DEFAULT_REPLAY_SURGE_PRE_SECONDS,
    val postSeconds: Int = MonitorConfig.DEFAULT_REPLAY_SURGE_POST_SECONDS,
    val smartExtend: Boolean = true,
    val maxPostSeconds: Int = MonitorConfig.DEFAULT_REPLAY_SURGE_MAX_POST_SECONDS,
    val quietTailMillis: Long = SURGE_QUIET_TAIL_MILLIS,
) {
    val cleanPostSeconds: Int get() = sanitizeReplaySurgePostSeconds(postSeconds)
    val postMillis: Long get() = cleanPostSeconds * 1_000L
    val maxPostMillis: Long get() = sanitizeReplaySurgeMaxPostSeconds(maxPostSeconds, cleanPostSeconds) * 1_000L

    fun resolvePreRollMillis(targetWindowMillis: Long): Long {
        val safeTarget = targetWindowMillis.coerceAtLeast(0L)
        val cleanPre = sanitizeReplaySurgePreSeconds(preSeconds)
        return if (cleanPre == MonitorConfig.REPLAY_SURGE_PRE_FOLLOW_WINDOW) safeTarget
        else minOf(cleanPre * 1_000L, safeTarget)
    }
}

internal fun resolveEffectiveSurgePreRollMillis(
    policy: SurgePostRollPolicy,
    targetWindowMillis: Long,
    triggerMediaMillis: Long,
    bitrateMonitor: ReplayBitrateMonitor?,
    bitrateLagCompensationEnabled: Boolean,
    maxLagCompensationMillis: Long = ReplayBitrateMonitor.DEFAULT_MAX_EXTRA_MILLIS,
): Pair<Long, Long> {
    val safeTarget = targetWindowMillis.coerceAtLeast(0L)
    val basePreRollMillis = policy.resolvePreRollMillis(safeTarget)
    val extraPre = if (bitrateLagCompensationEnabled && bitrateMonitor != null) {
        bitrateMonitor.suggestLagCompensationMillis(
            triggerMediaMillis = triggerMediaMillis,
            maxExtraMillis = maxLagCompensationMillis.coerceAtLeast(0L),
        ).coerceAtLeast(0L)
    } else {
        0L
    }
    val effectivePreRollMillis = (basePreRollMillis + extraPre).coerceAtMost(safeTarget)
    val appliedExtra = (effectivePreRollMillis - basePreRollMillis).coerceAtLeast(0L)
    return effectivePreRollMillis to appliedExtra
}

internal fun resolveManualForwardPreMillis(
    rawPreSeconds: Int,
    targetWindowMillis: Long,
): Long {
    val safeTarget = targetWindowMillis.coerceAtLeast(0L)
    val cleanPre = sanitizeReplayManualForwardPreSeconds(rawPreSeconds)
    return if (cleanPre == MonitorConfig.REPLAY_SURGE_PRE_FOLLOW_WINDOW) safeTarget
    else minOf(cleanPre * 1_000L, safeTarget)
}

internal fun resolveManualForwardPostMillis(rawPostSeconds: Int): Long =
    sanitizeReplayManualForwardPostSeconds(rawPostSeconds) * 1_000L

internal data class ManualSaveWindowPlan(
    val windowMillis: Long,
    val incremental: Boolean,
)

internal fun resolveManualSaveWindowPlan(
    targetWindowMillis: Long,
    lastManualSaveEndOutTs: Long?,
    newestEndOutTs: Long,
    incrementalEnabled: Boolean,
    overlapMillis: Long = MANUAL_INCREMENTAL_OVERLAP_MILLIS,
): ManualSaveWindowPlan {
    val safeTarget = targetWindowMillis.coerceAtLeast(0L)
    if (!incrementalEnabled || lastManualSaveEndOutTs == null) {
        return ManualSaveWindowPlan(windowMillis = safeTarget, incremental = false)
    }
    val safeOverlap = overlapMillis.coerceIn(
        MonitorConfig.MIN_REPLAY_MANUAL_INCREMENTAL_OVERLAP_SECONDS * 1_000L,
        MonitorConfig.MAX_REPLAY_MANUAL_INCREMENTAL_OVERLAP_SECONDS * 1_000L,
    )
    val delta = newestEndOutTs - lastManualSaveEndOutTs
    if (delta in 0L until safeTarget) {
        val overlapStart = (lastManualSaveEndOutTs - safeOverlap).coerceAtLeast(0L)
        val rawWindow = newestEndOutTs - overlapStart
        val minWindow = minOf(MANUAL_INCREMENTAL_MIN_WINDOW_MILLIS, safeTarget)
        val effectiveWindow = rawWindow.coerceIn(minWindow, safeTarget)
        return ManualSaveWindowPlan(windowMillis = effectiveWindow, incremental = true)
    }
    return ManualSaveWindowPlan(windowMillis = safeTarget, incremental = false)
}

internal fun shouldRecordReplayDanmakuItem(
    item: DanmakuItem,
    allowGift: Boolean,
    minGiftPriceRmb: Int,
    allowSuperChat: Boolean,
): Boolean = when (item.kind) {
    DanmakuKind.GIFT -> {
        if (!allowGift) false
        else if (minGiftPriceRmb > 0 &&
            item.price != DanmakuItem.PRICE_UNKNOWN &&
            item.effectivePriceCoin() < minGiftPriceRmb.toLong() * 1000L
        ) {
            false
        } else {
            true
        }
    }
    DanmakuKind.SUPER_CHAT -> allowSuperChat
    else -> true
}

internal data class SurgePostRollTickResult(
    val elapsedPostSeconds: Int,
    val extended: Boolean,
    val sealReason: SurgeSealReason?,
)

internal class SurgePostRollSession(
    val videoCapture: ReplayChunkBuffer.PinnedCapture,
    val danmakuCapture: ReplayDanmakuBuffer.PinnedDanmakuCapture?,
    val trigger: ReplayDanmakuSurgeDetector.Decision.Triggered,
    val preRollMillis: Long,
    val postMillis: Long,
    val smartExtend: Boolean,
    val maxPostMillis: Long,
    val startedWallMillis: Long,
    val quietTailMillis: Long = SURGE_QUIET_TAIL_MILLIS,
) {
    val triggerMediaMillis: Long = trigger.atMediaMillis
    private val effectiveQuietTailMillis: Long = quietTailMillis.coerceAtLeast(0L)

    @Volatile
    var lastHotMediaMillis: Long = triggerMediaMillis
        private set

    @Volatile
    var extended: Boolean = false
        private set

    @Volatile
    var maxObservedMediaMillis: Long = triggerMediaMillis
        private set

    @Volatile
    var peakRatio: Double = trigger.ratio.takeIf { it.isFinite() } ?: 0.0
        private set

    @Volatile
    var peakBurstCount: Int = trigger.burstCount.coerceAtLeast(0)
        private set

    @Volatile
    var peakHighlightScore: Double = trigger.highlightScore.takeIf { it.isFinite() } ?: peakRatio
        private set

    @Volatile
    var job: Job? = null

    val sealedOnce = AtomicBoolean(false)

    fun evaluateTick(
        nowMediaMillis: Long,
        nowWallMillis: Long,
        streamActive: Boolean,
        surgeDetector: ReplayDanmakuSurgeDetector,
    ): SurgePostRollTickResult {
        val safeMedia = maxOf(nowMediaMillis, maxObservedMediaMillis)
        val hasAdvanced = safeMedia > triggerMediaMillis
        maxObservedMediaMillis = safeMedia

        val elapsedPost = (safeMedia - triggerMediaMillis).coerceAtLeast(0L)
        val wallElapsed = (nowWallMillis - startedWallMillis).coerceAtLeast(0L)
        val effectiveCapMillis = if (smartExtend) maxOf(maxPostMillis, postMillis) else postMillis

        val heat = surgeDetector.evaluatePostRollHeat(
            nowMediaMillis = safeMedia,
            frozenBaselineRatePerSec = trigger.baselineRatePerSec,
            triggerRequiredRatePerSec = trigger.requiredRatePerSec,
            windowMillisOverride = trigger.windowSeconds * 1_000L,
            minBurstCountOverride = trigger.minBurstCount,
            baselineFloorOverride = trigger.baselineFloorRatePerSec,
            useSmartScoring = trigger.smartScoringEnabled,
        )
        if (heat.isHot) {
            lastHotMediaMillis = maxOf(lastHotMediaMillis, heat.latestItemMediaMillis)
        }
        if (heat.recentCount > peakBurstCount) {
            peakBurstCount = heat.recentCount
        }
        val effectiveBaseline = maxOf(trigger.baselineRatePerSec, trigger.baselineFloorRatePerSec)
        if (effectiveBaseline.isFinite() && effectiveBaseline > 0.0 && heat.recentRatePerSec.isFinite()) {
            val currentRatio = heat.recentRatePerSec / effectiveBaseline
            if (currentRatio.isFinite() && currentRatio > peakRatio) {
                peakRatio = currentRatio
                val boostedHighlight = if (trigger.ratio.isFinite() && trigger.ratio > 0.0 && trigger.highlightScore.isFinite()) {
                    trigger.highlightScore * (currentRatio / trigger.ratio)
                } else {
                    currentRatio
                }
                if (boostedHighlight.isFinite() && boostedHighlight > peakHighlightScore) {
                    peakHighlightScore = boostedHighlight
                }
            }
        }

        val sealReason = when {
            videoCapture.isSealed -> SurgeSealReason.CAPTURE_SEALED
            !streamActive && (hasAdvanced || wallElapsed >= STREAM_STALL_THRESHOLD_MILLIS) -> SurgeSealReason.STREAM_STALLED
            !smartExtend && elapsedPost >= postMillis -> SurgeSealReason.BASE_POST_REACHED
            smartExtend && elapsedPost >= effectiveCapMillis -> SurgeSealReason.MAX_POST_REACHED
            smartExtend && elapsedPost >= postMillis &&
                (safeMedia - lastHotMediaMillis) >= effectiveQuietTailMillis -> SurgeSealReason.QUIET_TAIL_REACHED
            wallElapsed > effectiveCapMillis + SURGE_WALL_FALLBACK_EXTRA_MILLIS -> SurgeSealReason.WALL_CLOCK_TIMEOUT
            else -> null
        }

        if (sealReason == null && smartExtend && elapsedPost >= postMillis) {
            extended = true
        }

        return SurgePostRollTickResult(
            elapsedPostSeconds = (elapsedPost / 1_000L).toInt(),
            extended = extended,
            sealReason = sealReason,
        )
    }
}

internal data class SealedSurgeCapture(
    val snapshot: ReplaySnapshot,
    val danmaku: List<DanmakuItem>,
    val triggerReason: String,
    val sealReason: SurgeSealReason,
    val extended: Boolean,
    val peakRatio: Double = 0.0,
    val peakBurstCount: Int = 0,
    val highlightScore: Double = 0.0,
    val triggerMediaMillis: Long = 0L,
)

internal data class ManualForwardTickResult(
    val elapsedPostSeconds: Int,
    val targetPostSeconds: Int,
    val sealReason: ManualForwardSealReason?,
)

internal class ActiveManualCapture(
    val videoCapture: ReplayChunkBuffer.PinnedCapture,
    val danmakuCapture: ReplayDanmakuBuffer.PinnedDanmakuCapture?,
    val startMediaMillis: Long,
    val preRollMillis: Long,
    val postMillis: Long,
    val startedWallMillis: Long,
    val viaHotkey: Boolean,
) {
    val targetPostSeconds: Int = ((postMillis + 999L) / 1_000L).toInt().coerceAtLeast(1)

    @Volatile
    var maxObservedMediaMillis: Long = startMediaMillis
        private set

    @Volatile
    var job: Job? = null

    val sealedOnce = AtomicBoolean(false)

    fun evaluateTick(
        nowMediaMillis: Long,
        nowWallMillis: Long,
        streamActive: Boolean,
    ): ManualForwardTickResult {
        val safeMedia = maxOf(nowMediaMillis, maxObservedMediaMillis)
        val hasAdvanced = safeMedia > startMediaMillis
        maxObservedMediaMillis = safeMedia

        val elapsedPost = (safeMedia - startMediaMillis).coerceAtLeast(0L)
        val wallElapsed = (nowWallMillis - startedWallMillis).coerceAtLeast(0L)

        val sealReason = when {
            videoCapture.isSealed -> ManualForwardSealReason.CAPTURE_SEALED
            !streamActive && (hasAdvanced || wallElapsed >= STREAM_STALL_THRESHOLD_MILLIS) ->
                ManualForwardSealReason.STREAM_STALLED
            elapsedPost >= postMillis -> ManualForwardSealReason.TARGET_POST_REACHED
            wallElapsed > postMillis + MANUAL_FORWARD_WALL_FALLBACK_EXTRA_MILLIS ->
                ManualForwardSealReason.WALL_CLOCK_TIMEOUT
            else -> null
        }

        return ManualForwardTickResult(
            elapsedPostSeconds = (elapsedPost / 1_000L).toInt().coerceAtMost(targetPostSeconds),
            targetPostSeconds = targetPostSeconds,
            sealReason = sealReason,
        )
    }
}

internal data class SealedManualCapture(
    val snapshot: ReplaySnapshot,
    val danmaku: List<DanmakuItem>,
    val triggerReason: String,
    val sealReason: ManualForwardSealReason,
)

internal fun formatManualForwardReason(
    startMediaMillis: Long,
    sliceStartOutTs: Long,
    sliceEndOutTs: Long,
): String {
    val preSec = ((startMediaMillis - sliceStartOutTs).coerceAtLeast(0L) / 1_000L).toInt()
    val postSec = ((sliceEndOutTs - startMediaMillis).coerceAtLeast(0L) / 1_000L).toInt()
    return "前瞻抓拍 · 前${preSec}秒+后${postSec}秒"
}

internal fun sealManualCaptureBuffers(
    buffer: ReplayChunkBuffer,
    danmakuBuffer: ReplayDanmakuBuffer?,
    surgeDetector: ReplayDanmakuSurgeDetector?,
    capture: ActiveManualCapture,
    sealReason: ManualForwardSealReason,
): SealedManualCapture? {
    val snapshot = try {
        buffer.finishPinnedCapture(capture.videoCapture)
    } catch (error: Exception) {
        AppLog.w("ReplayController", "手动前瞻抓拍封口失败：${error.message}", error)
        runCatching { buffer.cancelPinnedCapture(capture.videoCapture) }
        capture.danmakuCapture?.let { runCatching { danmakuBuffer?.cancelPinnedCapture(it) } }
        return null
    }
    if (snapshot == null) {
        capture.danmakuCapture?.let { runCatching { danmakuBuffer?.cancelPinnedCapture(it) } }
        return null
    }
    val frozenDanmaku = try {
        val dmCapture = capture.danmakuCapture
        if (dmCapture != null && danmakuBuffer != null) {
            danmakuBuffer.finishPinnedCapture(dmCapture, snapshot.sliceStartOutTs, snapshot.sliceEndOutTs)
        } else {
            danmakuBuffer?.snapshotSlice(snapshot.sliceStartOutTs, snapshot.sliceEndOutTs).orEmpty()
        }
    } catch (error: Exception) {
        AppLog.w("ReplayController", "收集手动前瞻抓拍弹幕失败，继续保存媒体：${error.message}", error)
        emptyList()
    }
    surgeDetector?.markSaved(snapshot.sliceEndOutTs)
    val reasonText = formatManualForwardReason(
        startMediaMillis = capture.startMediaMillis,
        sliceStartOutTs = snapshot.sliceStartOutTs,
        sliceEndOutTs = snapshot.sliceEndOutTs,
    )
    return SealedManualCapture(
        snapshot = snapshot,
        danmaku = frozenDanmaku,
        triggerReason = reasonText,
        sealReason = sealReason,
    )
}

internal fun formatSurgeTriggerReason(
    trigger: ReplayDanmakuSurgeDetector.Decision.Triggered,
    sliceStartOutTs: Long,
    sliceEndOutTs: Long,
    extended: Boolean,
    hasPostRoll: Boolean,
): String {
    val compactMetric = "${trigger.windowSeconds}秒${trigger.burstCount}条(${String.format(Locale.US, "%.1f", trigger.ratio)}x)"
    if (!hasPostRoll) {
        val preSec = ((sliceEndOutTs - sliceStartOutTs).coerceAtLeast(0L) / 1_000L).toInt()
        return if (preSec > 0) "前${preSec}秒 · $compactMetric" else trigger.summary
    }
    val preSec = ((trigger.atMediaMillis - sliceStartOutTs).coerceAtLeast(0L) / 1_000L).toInt()
    val postSec = ((sliceEndOutTs - trigger.atMediaMillis).coerceAtLeast(0L) / 1_000L).toInt()
    val extendTag = if (extended) "·智能延展" else ""
    return "前${preSec}秒+后${postSec}秒$extendTag · $compactMetric"
}

internal fun sealSurgeCaptureBuffers(
    buffer: ReplayChunkBuffer,
    danmakuBuffer: ReplayDanmakuBuffer?,
    surgeDetector: ReplayDanmakuSurgeDetector?,
    capture: SurgePostRollSession,
    sealReason: SurgeSealReason,
): SealedSurgeCapture? {
    val snapshot = try {
        buffer.finishPinnedCapture(capture.videoCapture)
    } catch (error: Exception) {
        AppLog.w("ReplayController", "弹幕激增续录封口失败：${error.message}", error)
        runCatching { buffer.cancelPinnedCapture(capture.videoCapture) }
        capture.danmakuCapture?.let { runCatching { danmakuBuffer?.cancelPinnedCapture(it) } }
        return null
    }
    if (snapshot == null) {
        capture.danmakuCapture?.let { runCatching { danmakuBuffer?.cancelPinnedCapture(it) } }
        return null
    }
    val frozenDanmaku = try {
        val dmCapture = capture.danmakuCapture
        if (dmCapture != null && danmakuBuffer != null) {
            danmakuBuffer.finishPinnedCapture(dmCapture, snapshot.sliceStartOutTs, snapshot.sliceEndOutTs)
        } else {
            danmakuBuffer?.snapshotSlice(snapshot.sliceStartOutTs, snapshot.sliceEndOutTs).orEmpty()
        }
    } catch (error: Exception) {
        AppLog.w("ReplayController", "收集激增续录弹幕失败，继续保存媒体：${error.message}", error)
        emptyList()
    }
    // 防连存冷却时间起点严格锚定到封口时刻（sliceEndOutTs）。
    surgeDetector?.markSaved(snapshot.sliceEndOutTs)
    val reasonText = formatSurgeTriggerReason(
        trigger = capture.trigger,
        sliceStartOutTs = snapshot.sliceStartOutTs,
        sliceEndOutTs = snapshot.sliceEndOutTs,
        extended = capture.extended,
        hasPostRoll = capture.postMillis > 0L,
    )
    return SealedSurgeCapture(
        snapshot = snapshot,
        danmaku = frozenDanmaku,
        triggerReason = reasonText,
        sealReason = sealReason,
        extended = capture.extended,
        peakRatio = capture.peakRatio,
        peakBurstCount = capture.peakBurstCount,
        highlightScore = capture.peakHighlightScore,
        triggerMediaMillis = capture.triggerMediaMillis,
    )
}

internal fun isReplayStreamActive(
    running: Boolean,
    lastTagAtMillis: Long,
    nowMillis: Long,
): Boolean {
    if (!running || lastTagAtMillis <= 0L || nowMillis < lastTagAtMillis) return false
    return nowMillis - lastTagAtMillis <= STREAM_STALL_THRESHOLD_MILLIS
}

/** Tracks stream activity transitions across the recorder monitor and danmaku callback threads. */
internal class ReplayStreamStallTracker {
    private var streamWasStalled = false

    /** Runs [onResumed] once on recovery, before any observer can treat the stream as active. */
    @Synchronized
    fun observe(streamIsActive: Boolean, onResumed: () -> Unit = {}): Boolean {
        if (!streamIsActive) {
            streamWasStalled = true
            return false
        }
        if (streamWasStalled) {
            onResumed()
            streamWasStalled = false
        }
        return true
    }
}

data class ReplaySession(
    val key: String,
    val platform: PlatformId,
    val roomInput: String,
    val roomId: String? = null,
    val streamerId: String? = null,
    val displayName: String? = null,
    val automatic: Boolean = false,
    val phase: ReplayPhase = ReplayPhase.PREPARING,
    val title: String? = null,
    val anchorName: String? = null,
    val requestedQuality: Int = QUALITY_AUTO,
    val qualityLabel: String? = null,
    val targetWindowSeconds: Int = MonitorConfig.DEFAULT_REPLAY_DURATION_SECONDS,
    val bufferedMillis: Long = 0L,
    val bufferBytes: Long = 0L,
    val kbps: Int = 0,
    val danmakuBufferedCount: Int = 0,
    val savingCount: Int = 0,
    val lastSavedFile: File? = null,
    val lastSavedSessionDir: File? = null,
    val lastSavedAtMillis: Long = 0L,
    val message: String? = null,
    val startedAtMillis: Long = 0L,
    val surgeCapturing: Boolean = false,
    val surgeCaptureElapsedSeconds: Int = 0,
    val surgeCaptureExtended: Boolean = false,
    val manualCapturing: Boolean = false,
    val manualCaptureElapsedSeconds: Int = 0,
    val manualCaptureTargetSeconds: Int = 0,
    val storageMode: ReplayBufferStorageMode = ReplayBufferStorageMode.DEFAULT,
    val ramSpilledToDisk: Boolean = false,
) {
    val label: String
        get() = displayName?.takeIf { it.isNotBlank() }
            ?: anchorName?.takeIf { it.isNotBlank() }
            ?: roomId
            ?: roomInput

    val isSaving: Boolean get() = savingCount > 0
}

sealed interface ReplaySaveEvent {
    data class Saved(
        val sessionKey: String,
        val platform: PlatformId,
        val roomId: String,
        val streamerId: String?,
        val label: String,
        val sessionDir: File,
        val file: File,
        val assFile: File?,
        val durationMillis: Long,
        val sizeBytes: Long,
        val viaHotkey: Boolean,
        val autoTriggered: Boolean = false,
        val triggerReason: String? = null,
    ) : ReplaySaveEvent

    data class Failed(
        val sessionKey: String?,
        val label: String?,
        val reason: String,
        val viaHotkey: Boolean,
        val autoTriggered: Boolean = false,
    ) : ReplaySaveEvent
}

/** 多路即时回放控制器；录制流、弹幕采集与回放导出彼此独立。 */
object ReplayController {
    private const val TAG = "ReplayController"
    private const val STATS_REFRESH_MILLIS = 500L
    private const val DANMAKU_JOIN_TIMEOUT_MILLIS = 3_000L

    private class Handle(
        val key: String,
        val materializedBufferDir: AtomicReference<File?>,
        val buffer: ReplayChunkBuffer,
        val danmakuBuffer: ReplayDanmakuBuffer?,
        val surgeDetector: ReplayDanmakuSurgeDetector?,
        val recorder: FlvRecorder,
        val directoryKey: String,
        val initialSurgePolicy: PerRoomSurgePolicy = PerRoomSurgePolicy(),
        val bitrateMonitor: ReplayBitrateMonitor = ReplayBitrateMonitor(),
        val lastTagAtMillis: AtomicLong = AtomicLong(0L),
        val latestOutTs: AtomicLong = AtomicLong(0L),
    ) {
        val inFlightExports = AtomicInteger(0)
        var stopped: Boolean = false // guarded by lock
        var bufferClosed: Boolean = false // guarded by lock
        var lastManualSaveEndOutTs: Long? = null // guarded by lock
        var activeSurgeCapture: SurgePostRollSession? = null // guarded by lock
        var activeManualCapture: ActiveManualCapture? = null // guarded by lock
        val cleanupStarted = AtomicBoolean(false)

        fun resolveNewestEndOutTs(): Long =
            maxOf(latestOutTs.get(), recorder.stats.value.outputDurationMillis)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private val globalInFlightExports = AtomicInteger(0)
    private var lastHotkeyAcceptedWallMillis = Long.MIN_VALUE // guarded by lock
    private var lastHotkeyFailureToastWallMillis = Long.MIN_VALUE // guarded by lock
    private val jobs = mutableMapOf<String, Job>()
    private val handles = mutableMapOf<String, Handle>()
    private val drainingHandles = mutableListOf<Handle>()

    @Volatile
    internal var hotkeyClockMillis: () -> Long = System::currentTimeMillis

    private val _sessions = MutableStateFlow<List<ReplaySession>>(emptyList())
    val sessions: StateFlow<List<ReplaySession>> = _sessions.asStateFlow()

    private val _saveEvents = MutableSharedFlow<ReplaySaveEvent>(extraBufferCapacity = 32)
    val saveEvents: SharedFlow<ReplaySaveEvent> = _saveEvents.asSharedFlow()

    private val _pinnedTargetKey = MutableStateFlow<String?>(null)
    val pinnedTargetKey: StateFlow<String?> = _pinnedTargetKey.asStateFlow()

    private val _selectedTargetKey = MutableStateFlow<String?>(null)
    val selectedTargetKey: StateFlow<String?> = _selectedTargetKey.asStateFlow()

    @Volatile
    private var shuttingDown = false

    @Volatile
    private var replayDurationSecondsProvider: () -> Int = { MonitorConfig.DEFAULT_REPLAY_DURATION_SECONDS }

    @Volatile
    private var replayMaxBufferBytesProvider: () -> Long = { MonitorConfig.DEFAULT_REPLAY_MAX_BUFFER_BYTES }

    @Volatile
    private var replayBufferStorageModeProvider: () -> ReplayBufferStorageMode = { ReplayBufferStorageMode.DEFAULT }

    @Volatile
    private var recordDanmakuProvider: () -> Boolean = { true }

    @Volatile
    private var recordDanmakuGiftProvider: () -> Boolean = { false }

    @Volatile
    private var minGiftPriceRmbProvider: () -> Int = { 1 }

    @Volatile
    private var recordDanmakuSuperChatProvider: () -> Boolean = { true }

    @Volatile
    private var filterDuplicateDanmakuProvider: () -> Boolean = { true }

    @Volatile
    private var replayAutoSaveOnDanmakuSurgeProvider: () -> Boolean = { true }

    @Volatile
    private var replaySurgeSensitivityProvider: () -> ReplaySurgeSensitivity = { ReplaySurgeSensitivity.DEFAULT }

    @Volatile
    private var replaySurgeCooldownSecondsProvider: () -> Int = { MonitorConfig.DEFAULT_REPLAY_SURGE_COOLDOWN_SECONDS }

    @Volatile
    private var replaySurgeCustomEnabledProvider: () -> Boolean = { false }

    @Volatile
    private var replaySurgeWindowSecondsProvider: () -> Int = { MonitorConfig.DEFAULT_REPLAY_SURGE_WINDOW_SECONDS }

    @Volatile
    private var replaySurgeMinBurstCountProvider: () -> Int = { MonitorConfig.DEFAULT_REPLAY_SURGE_MIN_BURST_COUNT }

    @Volatile
    private var replaySurgeMinMultiplierProvider: () -> Double = { MonitorConfig.DEFAULT_REPLAY_SURGE_MIN_MULTIPLIER }

    @Volatile
    private var replaySurgeBaselineFloorProvider: () -> Double = { MonitorConfig.DEFAULT_REPLAY_SURGE_BASELINE_FLOOR }

    @Volatile
    private var replaySurgePreSecondsProvider: () -> Int = { MonitorConfig.DEFAULT_REPLAY_SURGE_PRE_SECONDS }

    @Volatile
    private var replaySurgePostSecondsProvider: () -> Int = { MonitorConfig.DEFAULT_REPLAY_SURGE_POST_SECONDS }

    @Volatile
    private var replaySurgeSmartExtendProvider: () -> Boolean = { true }

    @Volatile
    private var replaySurgeMaxPostSecondsProvider: () -> Int = { MonitorConfig.DEFAULT_REPLAY_SURGE_MAX_POST_SECONDS }

    @Volatile
    private var replaySurgeSmartScoringProvider: () -> Boolean = { true }

    @Volatile
    private var replaySurgeBitrateLagCompensationProvider: () -> Boolean = { true }

    @Volatile
    private var replaySurgeQuietTailSecondsProvider: () -> Int = { MonitorConfig.DEFAULT_REPLAY_SURGE_QUIET_TAIL_SECONDS }

    @Volatile
    private var replaySurgeAutoBookmarksProvider: () -> Boolean = { true }

    @Volatile
    private var replayManualIncrementalSaveProvider: () -> Boolean = { true }

    @Volatile
    private var replayHotkeyActionProvider: () -> ReplayHotkeyAction = { ReplayHotkeyAction.DEFAULT }

    @Volatile
    private var replayManualForwardPreSecondsProvider: () -> Int = { MonitorConfig.DEFAULT_REPLAY_MANUAL_FORWARD_PRE_SECONDS }

    @Volatile
    private var replayManualForwardPostSecondsProvider: () -> Int = { MonitorConfig.DEFAULT_REPLAY_MANUAL_FORWARD_POST_SECONDS }

    @Volatile
    private var replayManualIncrementalOverlapSecondsProvider: () -> Int = { MonitorConfig.DEFAULT_REPLAY_MANUAL_INCREMENTAL_OVERLAP_SECONDS }

    @Volatile
    private var replaySurgeBitrateLagMaxSecondsProvider: () -> Int = { MonitorConfig.DEFAULT_REPLAY_SURGE_BITRATE_LAG_MAX_SECONDS }

    @Volatile
    private var perRoomSurgePolicyByKeyProvider: () -> Map<String, PerRoomSurgePolicy> = { emptyMap() }

    @Volatile
    private var onReplayExportedCallback: ((File) -> Unit)? = null

    @Volatile
    private var ffmpegPathProvider: () -> String = {
        com.liverec.desktop.postprocess.FFmpegEngine.resolveFfmpegPath()
    }

    val activeCount: Int
        get() = _sessions.value.count { it.phase == ReplayPhase.PREPARING || it.phase == ReplayPhase.BUFFERING }

    val activeExportCount: Int
        get() = globalInFlightExports.get()

    val hasActiveExports: Boolean
        get() = globalInFlightExports.get() > 0

    fun isBuffering(key: String): Boolean = _sessions.value.any {
        it.key == key && (it.phase == ReplayPhase.PREPARING || it.phase == ReplayPhase.BUFFERING)
    }

    fun session(key: String): ReplaySession? = _sessions.value.firstOrNull { it.key == key }

    /** 包含正在缓冲的已落盘目录以及仍被导出快照引用的已停止目录。 */
    fun activeBufferDirs(): Set<File> = synchronized(lock) {
        (handles.values + drainingHandles).mapNotNullTo(linkedSetOf()) { it.materializedBufferDir.get() }
    }

    fun setSelectedTarget(key: String?) {
        _selectedTargetKey.value = key
    }

    fun setPinnedTarget(key: String?) {
        _pinnedTargetKey.value = key
    }

    fun togglePinnedTarget(key: String) {
        _pinnedTargetKey.value = if (_pinnedTargetKey.value == key) null else key
    }

    fun resolveHotkeyTarget(): ReplaySession? = selectHotkeyTarget(
        sessions = _sessions.value,
        pinnedKey = _pinnedTargetKey.value,
        selectedKey = _selectedTargetKey.value,
    )

    fun configure(
        replayDurationSeconds: () -> Int = { MonitorConfig.DEFAULT_REPLAY_DURATION_SECONDS },
        replayMaxBufferBytes: () -> Long = { MonitorConfig.DEFAULT_REPLAY_MAX_BUFFER_BYTES },
        replayBufferStorageMode: () -> ReplayBufferStorageMode = { ReplayBufferStorageMode.DEFAULT },
        recordDanmaku: () -> Boolean = { true },
        recordDanmakuGift: () -> Boolean = { false },
        minGiftPriceRmb: () -> Int = { 1 },
        recordDanmakuSuperChat: () -> Boolean = { true },
        filterDuplicateDanmaku: () -> Boolean = { true },
        ffmpegPath: () -> String = {
            com.liverec.desktop.postprocess.FFmpegEngine.resolveFfmpegPath()
        },
        replayAutoSaveOnDanmakuSurge: () -> Boolean = { true },
        replaySurgeSensitivity: () -> ReplaySurgeSensitivity = { ReplaySurgeSensitivity.DEFAULT },
        replaySurgeCooldownSeconds: () -> Int = { MonitorConfig.DEFAULT_REPLAY_SURGE_COOLDOWN_SECONDS },
        replaySurgeCustomEnabled: () -> Boolean = { false },
        replaySurgeWindowSeconds: () -> Int = { MonitorConfig.DEFAULT_REPLAY_SURGE_WINDOW_SECONDS },
        replaySurgeMinBurstCount: () -> Int = { MonitorConfig.DEFAULT_REPLAY_SURGE_MIN_BURST_COUNT },
        replaySurgeMinMultiplier: () -> Double = { MonitorConfig.DEFAULT_REPLAY_SURGE_MIN_MULTIPLIER },
        replaySurgeBaselineFloor: () -> Double = { MonitorConfig.DEFAULT_REPLAY_SURGE_BASELINE_FLOOR },
        replaySurgePreSeconds: () -> Int = { MonitorConfig.DEFAULT_REPLAY_SURGE_PRE_SECONDS },
        replaySurgePostSeconds: () -> Int = { MonitorConfig.DEFAULT_REPLAY_SURGE_POST_SECONDS },
        replaySurgeSmartExtend: () -> Boolean = { true },
        replaySurgeMaxPostSeconds: () -> Int = { MonitorConfig.DEFAULT_REPLAY_SURGE_MAX_POST_SECONDS },
        replaySurgeSmartScoring: () -> Boolean = { true },
        replaySurgeBitrateLagCompensation: () -> Boolean = { true },
        replaySurgeQuietTailSeconds: () -> Int = { MonitorConfig.DEFAULT_REPLAY_SURGE_QUIET_TAIL_SECONDS },
        replaySurgeAutoBookmarks: () -> Boolean = { true },
        replayManualIncrementalSave: () -> Boolean = { true },
        replayHotkeyAction: () -> ReplayHotkeyAction = { ReplayHotkeyAction.DEFAULT },
        replayManualForwardPreSeconds: () -> Int = { MonitorConfig.DEFAULT_REPLAY_MANUAL_FORWARD_PRE_SECONDS },
        replayManualForwardPostSeconds: () -> Int = { MonitorConfig.DEFAULT_REPLAY_MANUAL_FORWARD_POST_SECONDS },
        replayManualIncrementalOverlapSeconds: () -> Int = { MonitorConfig.DEFAULT_REPLAY_MANUAL_INCREMENTAL_OVERLAP_SECONDS },
        replaySurgeBitrateLagMaxSeconds: () -> Int = { MonitorConfig.DEFAULT_REPLAY_SURGE_BITRATE_LAG_MAX_SECONDS },
        perRoomSurgePolicyByKey: () -> Map<String, PerRoomSurgePolicy> = { emptyMap() },
        onReplayExported: ((File) -> Unit)? = null,
    ) {
        replayDurationSecondsProvider = replayDurationSeconds
        replayMaxBufferBytesProvider = replayMaxBufferBytes
        replayBufferStorageModeProvider = replayBufferStorageMode
        recordDanmakuProvider = recordDanmaku
        recordDanmakuGiftProvider = recordDanmakuGift
        minGiftPriceRmbProvider = minGiftPriceRmb
        recordDanmakuSuperChatProvider = recordDanmakuSuperChat
        filterDuplicateDanmakuProvider = filterDuplicateDanmaku
        ffmpegPathProvider = ffmpegPath
        replayAutoSaveOnDanmakuSurgeProvider = replayAutoSaveOnDanmakuSurge
        replaySurgeSensitivityProvider = replaySurgeSensitivity
        replaySurgeCooldownSecondsProvider = replaySurgeCooldownSeconds
        replaySurgeCustomEnabledProvider = replaySurgeCustomEnabled
        replaySurgeWindowSecondsProvider = replaySurgeWindowSeconds
        replaySurgeMinBurstCountProvider = replaySurgeMinBurstCount
        replaySurgeMinMultiplierProvider = replaySurgeMinMultiplier
        replaySurgeBaselineFloorProvider = replaySurgeBaselineFloor
        replaySurgePreSecondsProvider = replaySurgePreSeconds
        replaySurgePostSecondsProvider = replaySurgePostSeconds
        replaySurgeSmartExtendProvider = replaySurgeSmartExtend
        replaySurgeMaxPostSecondsProvider = replaySurgeMaxPostSeconds
        replaySurgeSmartScoringProvider = replaySurgeSmartScoring
        replaySurgeBitrateLagCompensationProvider = replaySurgeBitrateLagCompensation
        replaySurgeQuietTailSecondsProvider = replaySurgeQuietTailSeconds
        replaySurgeAutoBookmarksProvider = replaySurgeAutoBookmarks
        replayManualIncrementalSaveProvider = replayManualIncrementalSave
        replayHotkeyActionProvider = replayHotkeyAction
        replayManualForwardPreSecondsProvider = replayManualForwardPreSeconds
        replayManualForwardPostSecondsProvider = replayManualForwardPostSeconds
        replayManualIncrementalOverlapSecondsProvider = replayManualIncrementalOverlapSeconds
        replaySurgeBitrateLagMaxSecondsProvider = replaySurgeBitrateLagMaxSeconds
        perRoomSurgePolicyByKeyProvider = perRoomSurgePolicyByKey
        onReplayExportedCallback = onReplayExported
    }

    private fun resolveGlobalSurgeParams(
        sensitivity: ReplaySurgeSensitivity,
        customEnabled: Boolean,
        windowSeconds: Int,
        minBurstCount: Int,
        minMultiplier: Double,
        baselineFloor: Double,
    ): ReplaySurgeParams =
        if (customEnabled || sensitivity == ReplaySurgeSensitivity.DEFAULT) {
            ReplaySurgeParams(
                windowSeconds = windowSeconds,
                minBurstCount = minBurstCount,
                minMultiplier = minMultiplier,
                baselineFloorRatePerSec = baselineFloor,
            ).sanitized()
        } else {
            sensitivity.defaultParams
        }

    /** 全局设置修改后立即调整现有缓冲区与激增检测策略，不必重启正在进行的回放。 */
    fun applyConfigUpdate(
        globalDurationSeconds: Int,
        maxBufferBytes: Long,
        perRoomDurationByKey: Map<String, Int> = emptyMap(),
        autoSaveOnDanmakuSurge: Boolean = replayAutoSaveOnDanmakuSurgeProvider(),
        surgeSensitivity: ReplaySurgeSensitivity = replaySurgeSensitivityProvider(),
        surgeCooldownSeconds: Int = replaySurgeCooldownSecondsProvider(),
        surgeCustomEnabled: Boolean = replaySurgeCustomEnabledProvider(),
        surgeWindowSeconds: Int = replaySurgeWindowSecondsProvider(),
        surgeMinBurstCount: Int = replaySurgeMinBurstCountProvider(),
        surgeMinMultiplier: Double = replaySurgeMinMultiplierProvider(),
        surgeBaselineFloor: Double = replaySurgeBaselineFloorProvider(),
        surgePreSeconds: Int = replaySurgePreSecondsProvider(),
        surgePostSeconds: Int = replaySurgePostSecondsProvider(),
        surgeSmartExtend: Boolean = replaySurgeSmartExtendProvider(),
        surgeMaxPostSeconds: Int = replaySurgeMaxPostSecondsProvider(),
        surgeSmartScoring: Boolean = replaySurgeSmartScoringProvider(),
        surgeBitrateLagCompensation: Boolean = replaySurgeBitrateLagCompensationProvider(),
        surgeQuietTailSeconds: Int = replaySurgeQuietTailSecondsProvider(),
        surgeAutoBookmarks: Boolean = replaySurgeAutoBookmarksProvider(),
        manualIncrementalSave: Boolean = replayManualIncrementalSaveProvider(),
        hotkeyAction: ReplayHotkeyAction = replayHotkeyActionProvider(),
        manualForwardPreSeconds: Int = replayManualForwardPreSecondsProvider(),
        manualForwardPostSeconds: Int = replayManualForwardPostSecondsProvider(),
        manualIncrementalOverlapSeconds: Int = replayManualIncrementalOverlapSecondsProvider(),
        surgeBitrateLagMaxSeconds: Int = replaySurgeBitrateLagMaxSecondsProvider(),
        storageMode: ReplayBufferStorageMode = replayBufferStorageModeProvider(),
        perRoomSurgeByKey: Map<String, PerRoomSurgePolicy>? = null,
    ) {
        val cleanCooldown = sanitizeReplaySurgeCooldownSeconds(surgeCooldownSeconds)
        val cleanWindowSeconds = sanitizeReplaySurgeWindowSeconds(surgeWindowSeconds)
        val cleanMinBurst = sanitizeReplaySurgeMinBurstCount(surgeMinBurstCount)
        val cleanMultiplier = sanitizeReplaySurgeMinMultiplier(surgeMinMultiplier)
        val cleanBaselineFloor = sanitizeReplaySurgeBaselineFloor(surgeBaselineFloor)
        val globalSurgeParams = resolveGlobalSurgeParams(
            sensitivity = surgeSensitivity,
            customEnabled = surgeCustomEnabled,
            windowSeconds = cleanWindowSeconds,
            minBurstCount = cleanMinBurst,
            minMultiplier = cleanMultiplier,
            baselineFloor = cleanBaselineFloor,
        )
        val cleanPreSeconds = sanitizeReplaySurgePreSeconds(surgePreSeconds)
        val cleanPostSeconds = sanitizeReplaySurgePostSeconds(surgePostSeconds)
        val cleanMaxPostSeconds = sanitizeReplaySurgeMaxPostSeconds(surgeMaxPostSeconds, cleanPostSeconds)
        val cleanQuietTailSeconds = sanitizeReplaySurgeQuietTailSeconds(surgeQuietTailSeconds)
        val cleanManualForwardPreSeconds = sanitizeReplayManualForwardPreSeconds(manualForwardPreSeconds)
        val cleanManualForwardPostSeconds = sanitizeReplayManualForwardPostSeconds(manualForwardPostSeconds)
        val cleanManualIncrementalOverlapSeconds = sanitizeReplayManualIncrementalOverlapSeconds(manualIncrementalOverlapSeconds)
        val cleanSurgeBitrateLagMaxSeconds = sanitizeReplaySurgeBitrateLagMaxSeconds(surgeBitrateLagMaxSeconds)
        val cancelledJobs = mutableListOf<Job>()
        synchronized(lock) {
            val resolvedPerRoomSurge = perRoomSurgeByKey ?: runCatching(perRoomSurgePolicyByKeyProvider)
                .getOrDefault(emptyMap())
            val cancelledKeys = hashSetOf<String>()
            for ((key, handle) in handles) {
                if (handle.stopped) continue
                val roomPolicy = (resolvedPerRoomSurge[key] ?: handle.initialSurgePolicy).sanitized()
                val roomAutoSave = roomPolicy.effectiveAutoSave(autoSaveOnDanmakuSurge)
                val roomSurgeParams = roomPolicy.effectiveParams(globalSurgeParams)
                if (!roomAutoSave) {
                    val active = handle.activeSurgeCapture
                    if (active != null && active.sealedOnce.compareAndSet(false, true)) {
                        handle.activeSurgeCapture = null
                        cancelledKeys += key
                        active.job?.let { cancelledJobs += it }
                        runCatching { handle.buffer.cancelPinnedCapture(active.videoCapture) }
                            .onFailure { AppLog.w(TAG, "$key 取消激增视频锁定失败：${it.message}", it) }
                        active.danmakuCapture?.let { dmCap ->
                            runCatching { handle.danmakuBuffer?.cancelPinnedCapture(dmCap) }
                                .onFailure { AppLog.w(TAG, "$key 取消激增弹幕锁定失败：${it.message}", it) }
                        }
                        AppLog.i(TAG, "$key 已关闭弹幕激增自动保存，立即中止在途续录并释放缓冲锁定")
                    }
                }
                val seconds = effectiveReplayDurationSeconds(
                    perRoomDurationByKey[key] ?: REPLAY_DURATION_INHERIT,
                    globalDurationSeconds,
                )
                handle.buffer.updateLimits(
                    windowMillis = seconds * 1_000L,
                    maxBufferBytes = maxBufferBytes.coerceAtLeast(0L),
                    storageMode = storageMode,
                )
                handle.danmakuBuffer?.updateWindow(seconds * 1_000L)
                handle.surgeDetector?.updateConfig(
                    enabled = roomAutoSave,
                    sensitivity = surgeSensitivity,
                    cooldownSeconds = cleanCooldown,
                    customEnabled = true,
                    windowSeconds = roomSurgeParams.windowSeconds,
                    minBurstCount = roomSurgeParams.minBurstCount,
                    minMultiplier = roomSurgeParams.minMultiplier,
                    baselineFloorRatePerSec = roomSurgeParams.baselineFloorRatePerSec,
                    smartScoringEnabled = surgeSmartScoring,
                )
            }
            _sessions.update { current ->
                current.map { session ->
                    val cancelled = session.key in cancelledKeys
                    if (session.phase == ReplayPhase.STOPPING) {
                        if (cancelled) {
                            session.copy(
                                surgeCapturing = false,
                                surgeCaptureElapsedSeconds = 0,
                                surgeCaptureExtended = false,
                            )
                        } else {
                            session
                        }
                    } else {
                        val perRoom = perRoomDurationByKey[session.key] ?: REPLAY_DURATION_INHERIT
                        val seconds = effectiveReplayDurationSeconds(perRoom, globalDurationSeconds)
                        val spilled = if (storageMode == ReplayBufferStorageMode.RAM) session.ramSpilledToDisk else false
                        if (cancelled) {
                            session.copy(
                                targetWindowSeconds = seconds,
                                storageMode = storageMode,
                                ramSpilledToDisk = spilled,
                                surgeCapturing = false,
                                surgeCaptureElapsedSeconds = 0,
                                surgeCaptureExtended = false,
                            )
                        } else {
                            session.copy(
                                targetWindowSeconds = seconds,
                                storageMode = storageMode,
                                ramSpilledToDisk = spilled,
                            )
                        }
                    }
                }
            }
            // 新句柄在同一把锁内读取这些 provider 后发布；配置快照也必须在锁内一并替换。
            replayDurationSecondsProvider = { globalDurationSeconds }
            replayMaxBufferBytesProvider = { maxBufferBytes.coerceAtLeast(0L) }
            replayBufferStorageModeProvider = { storageMode }
            replayAutoSaveOnDanmakuSurgeProvider = { autoSaveOnDanmakuSurge }
            replaySurgeSensitivityProvider = { surgeSensitivity }
            replaySurgeCooldownSecondsProvider = { cleanCooldown }
            replaySurgeCustomEnabledProvider = { surgeCustomEnabled }
            replaySurgeWindowSecondsProvider = { cleanWindowSeconds }
            replaySurgeMinBurstCountProvider = { cleanMinBurst }
            replaySurgeMinMultiplierProvider = { cleanMultiplier }
            replaySurgeBaselineFloorProvider = { cleanBaselineFloor }
            replaySurgePreSecondsProvider = { cleanPreSeconds }
            replaySurgePostSecondsProvider = { cleanPostSeconds }
            replaySurgeSmartExtendProvider = { surgeSmartExtend }
            replaySurgeMaxPostSecondsProvider = { cleanMaxPostSeconds }
            replaySurgeSmartScoringProvider = { surgeSmartScoring }
            replaySurgeBitrateLagCompensationProvider = { surgeBitrateLagCompensation }
            replaySurgeQuietTailSecondsProvider = { cleanQuietTailSeconds }
            replaySurgeAutoBookmarksProvider = { surgeAutoBookmarks }
            replayManualIncrementalSaveProvider = { manualIncrementalSave }
            replayHotkeyActionProvider = { hotkeyAction }
            replayManualForwardPreSecondsProvider = { cleanManualForwardPreSeconds }
            replayManualForwardPostSecondsProvider = { cleanManualForwardPostSeconds }
            replayManualIncrementalOverlapSecondsProvider = { cleanManualIncrementalOverlapSeconds }
            replaySurgeBitrateLagMaxSecondsProvider = { cleanSurgeBitrateLagMaxSeconds }
            if (perRoomSurgeByKey != null) {
                perRoomSurgePolicyByKeyProvider = { perRoomSurgeByKey }
            }
        }
        cancelledJobs.forEach { it.cancel() }
    }

    fun start(
        platform: PlatformId,
        roomInput: String,
        key: String = "${platform.key}:${roomInput.trim()}",
        streamerId: String? = null,
        displayName: String? = null,
        automatic: Boolean = false,
        quality: Int = QUALITY_AUTO,
        perRoomReplayDurationSeconds: Int = REPLAY_DURATION_INHERIT,
        perRoomRecordDanmaku: Int = DANMAKU_INHERIT,
        overrides: RoomOverrides = RoomOverrides(),
    ): Boolean {
        val targetSeconds = runCatching {
            effectiveReplayDurationSeconds(perRoomReplayDurationSeconds, replayDurationSecondsProvider())
        }.getOrElse { error ->
            AppLog.w(TAG, "读取回放时长配置失败，使用默认值：${error.message}", error)
            MonitorConfig.DEFAULT_REPLAY_DURATION_SECONDS
        }
        val maxBytes = runCatching { replayMaxBufferBytesProvider().coerceAtLeast(0L) }
            .getOrElse { error ->
                AppLog.w(TAG, "读取回放容量配置失败，使用默认值：${error.message}", error)
                MonitorConfig.DEFAULT_REPLAY_MAX_BUFFER_BYTES
            }
        val storageMode = runCatching { replayBufferStorageModeProvider() }
            .getOrElse { error ->
                AppLog.w(TAG, "读取回放存储方式配置失败，使用默认值：${error.message}", error)
                ReplayBufferStorageMode.DEFAULT
            }
        val initial = ReplaySession(
            key = key,
            platform = platform,
            roomInput = roomInput,
            streamerId = streamerId,
            displayName = displayName,
            automatic = automatic,
            requestedQuality = quality,
            targetWindowSeconds = targetSeconds,
            storageMode = storageMode,
            startedAtMillis = System.currentTimeMillis(),
            message = "正在解析房间号…",
        )
        val job = synchronized(lock) {
            if (shuttingDown) {
                AppLog.i(TAG, "应用正在退出，拒绝启动即时回放：$key")
                return false
            }
            if (jobs.containsKey(key)) {
                AppLog.w(TAG, "$key 已在即时回放缓冲中，忽略本次请求")
                return false
            }
            if (RecordingController.isRecording(key)) {
                AppLog.w(TAG, "$key 正在完整录制，拒绝同时启动即时回放")
                return false
            }
            _sessions.update { current -> current.filterNot { it.key == key } + initial }
            scope.launch {
                runSession(
                    key = key,
                    platform = platform,
                    roomInput = roomInput,
                    streamerId = streamerId,
                    displayName = displayName,
                    automatic = automatic,
                    quality = quality,
                    perRoomReplayDurationSeconds = perRoomReplayDurationSeconds,
                    perRoomRecordDanmaku = perRoomRecordDanmaku,
                    overrides = overrides,
                    maxBufferBytes = maxBytes,
                    initialStorageMode = storageMode,
                )
            }.also { jobs[key] = it }
        }
        job.invokeOnCompletion {
            synchronized(lock) {
                if (jobs[key] === job) jobs.remove(key)
            }
            removeSessionIfFinished(key)
        }
        return true
    }

    suspend fun bufferUntilDone(
        platform: PlatformId,
        roomInput: String,
        key: String,
        streamerId: String,
        displayName: String?,
        perRoomReplayDurationSeconds: Int,
        perRoomRecordDanmaku: Int,
        quality: Int = QUALITY_AUTO,
        overrides: RoomOverrides = RoomOverrides(),
    ) {
        if (!start(
                platform = platform,
                roomInput = roomInput,
                key = key,
                streamerId = streamerId,
                displayName = displayName,
                automatic = true,
                quality = quality,
                perRoomReplayDurationSeconds = perRoomReplayDurationSeconds,
                perRoomRecordDanmaku = perRoomRecordDanmaku,
                overrides = overrides,
            )
        ) return
        val job = synchronized(lock) { jobs[key] }
        job?.join()
    }

    fun saveReplay(
        key: String,
        viaHotkey: Boolean = false,
        autoTriggered: Boolean = false,
        triggerReason: String? = null,
    ): Boolean = saveReplayInternal(
        key = key,
        viaHotkey = viaHotkey,
        autoTriggered = autoTriggered,
        triggerReason = triggerReason,
        requestedWindowMillis = null,
        surgeTrigger = null,
    )

    private fun saveReplayInternal(
        key: String,
        viaHotkey: Boolean,
        autoTriggered: Boolean,
        triggerReason: String?,
        requestedWindowMillis: Long?,
        surgeTrigger: ReplayDanmakuSurgeDetector.Decision.Triggered?,
    ): Boolean {
        val captured: Triple<Handle, ReplaySnapshot, ReplaySession>
        val frozenDanmaku: List<DanmakuItem>
        val resolvedReason: String?
        synchronized(lock) {
            val handle = handles[key]
            val sessionSnapshot = _sessions.value.firstOrNull { it.key == key }
            if (handle == null || sessionSnapshot == null || handle.stopped ||
                sessionSnapshot.phase != ReplayPhase.BUFFERING
            ) {
                if (autoTriggered) {
                    AppLog.i(TAG, "$key 弹幕激增自动保存跳过：缓冲区未就绪")
                } else {
                    emitSaveRequestFailure(key, sessionSnapshot?.label, "该主播目前没有可保存的即时回放缓冲", viaHotkey)
                }
                return false
            }
            if (autoTriggered && !resolveEffectiveRoomAutoSave(key, handle)) {
                AppLog.i(TAG, "$key 弹幕激增自动保存跳过：当前直播间自动保存已关闭")
                return false
            }
            if (autoTriggered && sessionSnapshot.savingCount > 0) {
                AppLog.i(TAG, "$key 弹幕激增自动保存跳过：已有 ${sessionSnapshot.savingCount} 个回放正在保存")
                return false
            }
            val targetWindowMillis = sessionSnapshot.targetWindowSeconds * 1_000L
            val manualWindowPlan = if (requestedWindowMillis == null && !autoTriggered) {
                val incrementalEnabled = runCatching(replayManualIncrementalSaveProvider).getOrDefault(true)
                val overlapSeconds = sanitizeReplayManualIncrementalOverlapSeconds(
                    runCatching(replayManualIncrementalOverlapSecondsProvider)
                        .getOrDefault(MonitorConfig.DEFAULT_REPLAY_MANUAL_INCREMENTAL_OVERLAP_SECONDS),
                )
                resolveManualSaveWindowPlan(
                    targetWindowMillis = targetWindowMillis,
                    lastManualSaveEndOutTs = handle.lastManualSaveEndOutTs,
                    newestEndOutTs = handle.resolveNewestEndOutTs(),
                    incrementalEnabled = incrementalEnabled,
                    overlapMillis = overlapSeconds * 1_000L,
                )
            } else {
                ManualSaveWindowPlan(
                    windowMillis = requestedWindowMillis ?: targetWindowMillis,
                    incremental = false,
                )
            }
            val windowMillis = manualWindowPlan.windowMillis
            val snapshot = try {
                handle.buffer.captureSnapshot(windowMillis)
            } catch (error: Exception) {
                AppLog.w(TAG, "建立回放快照失败：${error.message}", error)
                if (!autoTriggered) {
                    emitSaveRequestFailure(key, sessionSnapshot.label, error.message ?: "建立回放快照失败", viaHotkey)
                }
                return false
            }
            if (snapshot == null) {
                if (autoTriggered) {
                    AppLog.i(TAG, "$key 弹幕激增自动保存跳过：当前回放缓冲暂无可保存画面")
                } else {
                    emitSaveRequestFailure(key, sessionSnapshot.label, "当前回放缓冲暂无可保存画面", viaHotkey)
                }
                return false
            }
            if (autoTriggered) {
                handle.surgeDetector?.markSaved(snapshot.sliceEndOutTs)
                resolvedReason = surgeTrigger?.let {
                    formatSurgeTriggerReason(
                        trigger = it,
                        sliceStartOutTs = snapshot.sliceStartOutTs,
                        sliceEndOutTs = snapshot.sliceEndOutTs,
                        extended = false,
                        hasPostRoll = false,
                    )
                } ?: triggerReason
            } else {
                // 手动保存同步记录冷却基点，避免紧接着抵达的迟到弹幕再次自动连存同一片段。
                handle.surgeDetector?.markSaved(
                    maxOf(snapshot.sliceEndOutTs, handle.recorder.stats.value.outputDurationMillis),
                )
                resolvedReason = triggerReason ?: if (manualWindowPlan.incremental) "增量接续" else null
            }
            frozenDanmaku = try {
                handle.danmakuBuffer?.snapshotSlice(snapshot.sliceStartOutTs, snapshot.sliceEndOutTs).orEmpty()
            } catch (error: Exception) {
                AppLog.w(TAG, "复制回放弹幕快照失败，继续保存媒体：${error.message}", error)
                emptyList()
            }
            handle.inFlightExports.incrementAndGet()
            globalInFlightExports.incrementAndGet()
            captured = Triple(handle, snapshot, sessionSnapshot)
            mutate(key) { it.copy(savingCount = it.savingCount + 1, message = null) }
        }

        val (handle, snapshot, sessionSnapshot) = captured
        val replayTrigger = when {
            autoTriggered -> SessionMeta.REPLAY_TRIGGER_SURGE
            viaHotkey -> SessionMeta.REPLAY_TRIGGER_HOTKEY
            else -> SessionMeta.REPLAY_TRIGGER_MANUAL
        }
        val fallbackPeakOffsetMillis = surgeTrigger?.let {
            (it.atMediaMillis - snapshot.sliceStartOutTs).coerceIn(0L, snapshot.durationMillis)
        }
        launchExport(
            handle = handle,
            snapshot = snapshot,
            frozenDanmaku = frozenDanmaku,
            sessionSnapshot = sessionSnapshot,
            viaHotkey = viaHotkey,
            autoTriggered = autoTriggered,
            triggerReason = resolvedReason,
            replayTrigger = replayTrigger,
            replayPeakRatio = surgeTrigger?.ratio?.takeIf { it.isFinite() },
            replayPeakBurstCount = surgeTrigger?.burstCount,
            replayHighlightScore = surgeTrigger?.highlightScore?.takeIf { it.isFinite() },
            fallbackPeakOffsetMillis = fallbackPeakOffsetMillis,
        )
        return true
    }

    private fun launchExport(
        handle: Handle,
        snapshot: ReplaySnapshot,
        frozenDanmaku: List<DanmakuItem>,
        sessionSnapshot: ReplaySession,
        viaHotkey: Boolean,
        autoTriggered: Boolean,
        triggerReason: String?,
        replayTrigger: String = when {
            autoTriggered -> SessionMeta.REPLAY_TRIGGER_SURGE
            viaHotkey -> SessionMeta.REPLAY_TRIGGER_HOTKEY
            else -> SessionMeta.REPLAY_TRIGGER_MANUAL
        },
        replayPeakRatio: Double? = null,
        replayPeakBurstCount: Int? = null,
        replayHighlightScore: Double? = null,
        fallbackPeakOffsetMillis: Long? = null,
    ) {
        val key = handle.key
        try {
            scope.launch(Dispatchers.IO) {
                try {
                    val label = sessionSnapshot.label
                    val anchorName = sessionSnapshot.anchorName?.takeIf { it.isNotBlank() }
                        ?: sessionSnapshot.displayName?.takeIf { it.isNotBlank() }
                        ?: label
                    val streamerId = sessionSnapshot.streamerId
                    val autoPeakBookmarks = autoTriggered &&
                        runCatching(replaySurgeAutoBookmarksProvider).getOrDefault(true)
                    val metadata = ReplayExportMetadata(
                        platform = sessionSnapshot.platform,
                        roomId = sessionSnapshot.roomId?.takeIf { it.isNotBlank() } ?: sessionSnapshot.roomInput,
                        anchorName = anchorName,
                        displayName = sessionSnapshot.displayName,
                        roomTitle = sessionSnapshot.title,
                        qualityLabel = sessionSnapshot.qualityLabel,
                        automatic = sessionSnapshot.automatic,
                        filterDuplicateDanmaku = runCatching(filterDuplicateDanmakuProvider).getOrDefault(true),
                        replayTrigger = replayTrigger,
                        replayPeakRatio = replayPeakRatio?.takeIf { it.isFinite() },
                        replayPeakBurstCount = replayPeakBurstCount,
                        replayHighlightScore = replayHighlightScore?.takeIf { it.isFinite() },
                        autoPeakBookmarks = autoPeakBookmarks,
                        fallbackPeakOffsetMillis = fallbackPeakOffsetMillis,
                    )
                    val exportResult = try {
                        ReplayExporter.exportSnapshot(
                            snapshot = snapshot,
                            danmakuItems = frozenDanmaku,
                            metadata = metadata,
                            ffmpegPath = runCatching { ffmpegPathProvider() }
                                .getOrElse { com.liverec.desktop.postprocess.FFmpegEngine.resolveFfmpegPath() },
                            recordingsRoot = RecordingStorage.root(),
                        )
                    } catch (error: Throwable) {
                        // exporter 自身应封装异常；此兜底保证意外异常仍释放快照引用。
                        snapshot.release()
                        Result.failure(error)
                    }

                    val outcome = exportResult.getOrNull()
                    synchronized(lock) {
                        if (outcome != null) {
                            if (autoTriggered) {
                                AppLog.i(
                                    TAG,
                                    "$key 弹幕激增自动保存完成：${outcome.file.name}（${outcome.durationMillis / 1000}s，${triggerReason ?: "弹幕激增"}）",
                                )
                            } else {
                                handle.lastManualSaveEndOutTs = maxOf(handle.lastManualSaveEndOutTs ?: 0L, snapshot.sliceEndOutTs)
                            }
                            mutate(key) {
                                it.copy(
                                    savingCount = (it.savingCount - 1).coerceAtLeast(0),
                                    lastSavedFile = outcome.file,
                                    lastSavedSessionDir = outcome.sessionDir,
                                    lastSavedAtMillis = System.currentTimeMillis(),
                                    message = null,
                                )
                            }
                            _saveEvents.tryEmit(
                                ReplaySaveEvent.Saved(
                                    sessionKey = key,
                                    platform = sessionSnapshot.platform,
                                    roomId = sessionSnapshot.roomId?.takeIf { it.isNotBlank() }
                                        ?: sessionSnapshot.roomInput,
                                    streamerId = streamerId,
                                    label = label,
                                    sessionDir = outcome.sessionDir,
                                    file = outcome.file,
                                    assFile = outcome.assFile,
                                    durationMillis = outcome.durationMillis,
                                    sizeBytes = outcome.sizeBytes,
                                    viaHotkey = viaHotkey,
                                    autoTriggered = autoTriggered,
                                    triggerReason = triggerReason,
                                ),
                            )
                        } else {
                            val reason = exportResult.exceptionOrNull()?.message ?: "即时回放导出失败"
                            if (autoTriggered) {
                                AppLog.w(TAG, "$key 弹幕激增自动保存失败：$reason")
                            }
                            mutate(key) { it.copy(savingCount = (it.savingCount - 1).coerceAtLeast(0), message = reason) }
                            emitFailure(key, label, reason, viaHotkey, autoTriggered)
                        }
                    }
                    if (outcome != null) {
                        val callback = onReplayExportedCallback
                        if (callback != null) {
                            runCatching { callback.invoke(outcome.sessionDir) }
                                .onFailure { error ->
                                    AppLog.w(TAG, "$key 回放导出后回调失败：${error.message}", error)
                                }
                        }
                    }
                } finally {
                    val cleanup = synchronized(lock) {
                        val count = handle.inFlightExports.decrementAndGet()
                        val globalCount = globalInFlightExports.decrementAndGet()
                        check(count >= 0) { "回放导出引用计数下溢：${handle.key}" }
                        check(globalCount >= 0) { "全局回放导出引用计数下溢：${handle.key}" }
                        takeCleanupLocked(handle)
                    }
                    cleanup?.let(::cleanupHandle)
                    removeSessionIfFinished(key)
                }
            }
        } catch (error: Throwable) {
            runCatching { snapshot.release() }
            val cleanup = synchronized(lock) {
                mutate(key) { it.copy(savingCount = (it.savingCount - 1).coerceAtLeast(0)) }
                val count = handle.inFlightExports.decrementAndGet()
                val globalCount = globalInFlightExports.decrementAndGet()
                check(count >= 0) { "回放导出引用计数下溢：${handle.key}" }
                check(globalCount >= 0) { "全局回放导出引用计数下溢：${handle.key}" }
                takeCleanupLocked(handle)
            }
            cleanup?.let(::cleanupHandle)
            removeSessionIfFinished(key)
            throw error
        }
    }

    private fun currentSurgePostRollPolicy(): SurgePostRollPolicy {
        val quietTailSeconds = sanitizeReplaySurgeQuietTailSeconds(
            runCatching(replaySurgeQuietTailSecondsProvider)
                .getOrDefault(MonitorConfig.DEFAULT_REPLAY_SURGE_QUIET_TAIL_SECONDS),
        )
        return SurgePostRollPolicy(
            preSeconds = runCatching(replaySurgePreSecondsProvider)
                .getOrDefault(MonitorConfig.DEFAULT_REPLAY_SURGE_PRE_SECONDS),
            postSeconds = runCatching(replaySurgePostSecondsProvider)
                .getOrDefault(MonitorConfig.DEFAULT_REPLAY_SURGE_POST_SECONDS),
            smartExtend = runCatching(replaySurgeSmartExtendProvider).getOrDefault(true),
            maxPostSeconds = runCatching(replaySurgeMaxPostSecondsProvider)
                .getOrDefault(MonitorConfig.DEFAULT_REPLAY_SURGE_MAX_POST_SECONDS),
            quietTailMillis = quietTailSeconds * 1_000L,
        )
    }

    private fun resolveEffectiveRoomAutoSave(key: String, handle: Handle): Boolean {
        val roomPolicy = (
            runCatching(perRoomSurgePolicyByKeyProvider).getOrDefault(emptyMap())[key]
                ?: handle.initialSurgePolicy
            ).sanitized()
        return roomPolicy.effectiveAutoSave(
            runCatching(replayAutoSaveOnDanmakuSurgeProvider).getOrDefault(true),
        )
    }

    private fun startSurgePostRollCapture(
        key: String,
        trigger: ReplayDanmakuSurgeDetector.Decision.Triggered,
        preRollMillis: Long,
        policy: SurgePostRollPolicy,
        lastTagAtMillis: AtomicLong,
    ): Boolean {
        val startedPair: Pair<Handle, SurgePostRollSession> = synchronized(lock) {
            val handle = handles[key]
            val sessionSnapshot = _sessions.value.firstOrNull { it.key == key }
            if (handle == null || sessionSnapshot == null || handle.stopped ||
                sessionSnapshot.phase != ReplayPhase.BUFFERING
            ) {
                AppLog.i(TAG, "$key 弹幕激增续录跳过：缓冲区未就绪")
                return false
            }
            if (!resolveEffectiveRoomAutoSave(key, handle)) {
                AppLog.i(TAG, "$key 弹幕激增续录跳过：当前直播间自动保存已关闭")
                return false
            }
            if (handle.activeSurgeCapture != null) {
                return false
            }
            if (sessionSnapshot.savingCount > 0) {
                AppLog.i(TAG, "$key 弹幕激增续录跳过：已有 ${sessionSnapshot.savingCount} 个回放正在保存")
                return false
            }
            val videoCapture = try {
                handle.buffer.beginPinnedCapture(preRollMillis)
            } catch (error: Exception) {
                AppLog.w(TAG, "$key 开启激增视频锁定失败：${error.message}", error)
                null
            } ?: run {
                AppLog.i(TAG, "$key 弹幕激增续录跳过：当前缓冲暂无可锁定画面")
                return false
            }
            val dmCapture = try {
                handle.danmakuBuffer?.beginPinnedCapture(videoCapture.startOutTs)
            } catch (error: Exception) {
                AppLog.w(TAG, "$key 开启激增弹幕锁定失败，继续锁定视频：${error.message}", error)
                null
            }
            val capture = SurgePostRollSession(
                videoCapture = videoCapture,
                danmakuCapture = dmCapture,
                trigger = trigger,
                preRollMillis = preRollMillis,
                postMillis = policy.postMillis,
                smartExtend = policy.smartExtend,
                maxPostMillis = policy.maxPostMillis,
                startedWallMillis = System.currentTimeMillis(),
                quietTailMillis = policy.quietTailMillis,
            )
            handle.activeSurgeCapture = capture
            mutate(key) {
                it.copy(
                    surgeCapturing = true,
                    surgeCaptureElapsedSeconds = 0,
                    surgeCaptureExtended = false,
                )
            }
            handle to capture
        }

        val (handle, capture) = startedPair
        if (!capture.sealedOnce.get()) {
            val monitorJob = scope.launch {
                runSurgePostRollMonitor(handle, capture, lastTagAtMillis)
            }
            capture.job = monitorJob
            if (capture.sealedOnce.get()) {
                monitorJob.cancel()
            }
        }
        return true
    }

    private suspend fun runSurgePostRollMonitor(
        handle: Handle,
        capture: SurgePostRollSession,
        lastTagAtMillis: AtomicLong,
    ) {
        val detector = handle.surgeDetector ?: return
        try {
            while (currentCoroutineContext().isActive && !capture.sealedOnce.get()) {
                delay(SURGE_POST_ROLL_POLL_MILLIS)
                if (capture.sealedOnce.get()) break
                val stats = handle.recorder.stats.value
                val nowMedia = maxOf(handle.latestOutTs.get(), stats.outputDurationMillis)
                val nowWall = System.currentTimeMillis()
                val streamActive = isReplayStreamActive(
                    running = stats.running,
                    lastTagAtMillis = lastTagAtMillis.get(),
                    nowMillis = nowWall,
                )
                val tick = capture.evaluateTick(
                    nowMediaMillis = nowMedia,
                    nowWallMillis = nowWall,
                    streamActive = streamActive,
                    surgeDetector = detector,
                )
                if (tick.sealReason != null) {
                    sealAndExportSurgeCapture(handle, capture, tick.sealReason)
                    return
                }
                synchronized(lock) {
                    if (handle.activeSurgeCapture === capture && !capture.sealedOnce.get()) {
                        mutate(handle.key) {
                            it.copy(
                                surgeCapturing = true,
                                surgeCaptureElapsedSeconds = tick.elapsedPostSeconds,
                                surgeCaptureExtended = tick.extended,
                            )
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            AppLog.w(TAG, "${handle.key} 弹幕激增续录监测异常，尝试封口保存：${error.message}", error)
            sealAndExportSurgeCapture(handle, capture, SurgeSealReason.CAPTURE_SEALED)
        }
    }

    private fun sealAndExportSurgeCapture(
        handle: Handle,
        capture: SurgePostRollSession,
        sealReason: SurgeSealReason,
    ): Boolean {
        val exportPlan = synchronized(lock) {
            if (!capture.sealedOnce.compareAndSet(false, true)) return false
            if (handle.activeSurgeCapture === capture) {
                handle.activeSurgeCapture = null
            }
            val sessionSnapshot = _sessions.value.firstOrNull { it.key == handle.key }
            if (sessionSnapshot == null) {
                runCatching { handle.buffer.cancelPinnedCapture(capture.videoCapture) }
                capture.danmakuCapture?.let { runCatching { handle.danmakuBuffer?.cancelPinnedCapture(it) } }
                return@synchronized null
            }
            val sealed = sealSurgeCaptureBuffers(
                buffer = handle.buffer,
                danmakuBuffer = handle.danmakuBuffer,
                surgeDetector = handle.surgeDetector,
                capture = capture,
                sealReason = sealReason,
            ) ?: run {
                mutate(handle.key) {
                    it.copy(
                        surgeCapturing = false,
                        surgeCaptureElapsedSeconds = 0,
                        surgeCaptureExtended = false,
                    )
                }
                AppLog.i(TAG, "${handle.key} 弹幕激增续录封口跳过（$sealReason）：暂无可保存画面")
                return@synchronized null
            }
            handle.inFlightExports.incrementAndGet()
            globalInFlightExports.incrementAndGet()
            mutate(handle.key) {
                it.copy(
                    surgeCapturing = false,
                    surgeCaptureElapsedSeconds = 0,
                    surgeCaptureExtended = false,
                    savingCount = it.savingCount + 1,
                    message = null,
                )
            }
            sealed to sessionSnapshot
        } ?: run {
            cleanupStoppedHandle(handle)
            return false
        }

        val (sealed, sessionSnapshot) = exportPlan
        AppLog.i(
            TAG,
            "${handle.key} 弹幕激增续录封口（${sealed.sealReason}），开始保存：${sealed.triggerReason}（总时长 ${sealed.snapshot.durationMillis / 1_000L}s）",
        )
        val fallbackPeakOffsetMillis = (sealed.triggerMediaMillis - sealed.snapshot.sliceStartOutTs)
            .coerceIn(0L, sealed.snapshot.durationMillis)
        launchExport(
            handle = handle,
            snapshot = sealed.snapshot,
            frozenDanmaku = sealed.danmaku,
            sessionSnapshot = sessionSnapshot,
            viaHotkey = false,
            autoTriggered = true,
            triggerReason = sealed.triggerReason,
            replayTrigger = SessionMeta.REPLAY_TRIGGER_SURGE,
            replayPeakRatio = sealed.peakRatio.takeIf { it.isFinite() && it > 0.0 },
            replayPeakBurstCount = sealed.peakBurstCount.takeIf { it > 0 },
            replayHighlightScore = sealed.highlightScore.takeIf { it.isFinite() && it > 0.0 },
            fallbackPeakOffsetMillis = fallbackPeakOffsetMillis,
        )
        return true
    }

    private suspend fun rescueActiveSurgeCaptureOnSessionEnd(handle: Handle) {
        val active = synchronized(lock) { handle.activeSurgeCapture } ?: return
        val monitorJob = active.job
        monitorJob?.cancel()
        sealAndExportSurgeCapture(handle, active, SurgeSealReason.SESSION_ENDED)
        monitorJob?.let { withTimeoutOrNull(1_000L) { it.join() } }
    }

    fun startManualForwardCapture(key: String, viaHotkey: Boolean = false): Boolean {
        val startedPair: Pair<Handle, ActiveManualCapture> = synchronized(lock) {
            val handle = handles[key]
            val sessionSnapshot = _sessions.value.firstOrNull { it.key == key }
            if (handle == null || sessionSnapshot == null || handle.stopped ||
                sessionSnapshot.phase != ReplayPhase.BUFFERING
            ) {
                emitSaveRequestFailure(key, sessionSnapshot?.label, "该主播目前没有可保存的即时回放缓冲", viaHotkey)
                return false
            }
            if (handle.activeManualCapture != null) {
                AppLog.i(TAG, "$key 已有手动前瞻抓拍正在进行，忽略重复触发")
                return false
            }
            val targetWindowMillis = sessionSnapshot.targetWindowSeconds * 1_000L
            // 前瞻抓拍直接完整保留该房间当前回溯缓存时长，再向后继续录完整反应。
            val preRollMillis = targetWindowMillis.coerceAtLeast(0L)
            val rawPostSeconds = runCatching(replayManualForwardPostSecondsProvider)
                .getOrDefault(MonitorConfig.DEFAULT_REPLAY_MANUAL_FORWARD_POST_SECONDS)
            val postMillis = resolveManualForwardPostMillis(rawPostSeconds)
            val videoCapture = try {
                handle.buffer.beginPinnedCapture(preRollMillis)
            } catch (error: Exception) {
                AppLog.w(TAG, "$key 开启手动前瞻视频锁定失败：${error.message}", error)
                null
            } ?: run {
                emitSaveRequestFailure(key, sessionSnapshot.label, "当前回放缓冲暂无可保存画面", viaHotkey)
                return false
            }
            val dmCapture = try {
                handle.danmakuBuffer?.beginPinnedCapture(videoCapture.startOutTs)
            } catch (error: Exception) {
                AppLog.w(TAG, "$key 开启手动前瞻弹幕锁定失败，继续锁定视频：${error.message}", error)
                null
            }
            val startMediaMillis = maxOf(handle.resolveNewestEndOutTs(), videoCapture.startOutTs)
            val capture = ActiveManualCapture(
                videoCapture = videoCapture,
                danmakuCapture = dmCapture,
                startMediaMillis = startMediaMillis,
                preRollMillis = preRollMillis,
                postMillis = postMillis,
                startedWallMillis = System.currentTimeMillis(),
                viaHotkey = viaHotkey,
            )
            handle.activeManualCapture = capture
            mutate(key) {
                it.copy(
                    manualCapturing = true,
                    manualCaptureElapsedSeconds = 0,
                    manualCaptureTargetSeconds = capture.targetPostSeconds,
                    message = null,
                )
            }
            handle to capture
        }

        val (handle, capture) = startedPair
        AppLog.i(
            TAG,
            "$key 开始手动前瞻抓拍（前 ${capture.preRollMillis / 1_000L}s + 后 ${capture.targetPostSeconds}s）",
        )
        if (!capture.sealedOnce.get()) {
            val monitorJob = scope.launch {
                runManualForwardCaptureMonitor(handle, capture)
            }
            capture.job = monitorJob
            if (capture.sealedOnce.get()) {
                monitorJob.cancel()
            }
        }
        return true
    }

    private suspend fun runManualForwardCaptureMonitor(
        handle: Handle,
        capture: ActiveManualCapture,
    ) {
        try {
            while (currentCoroutineContext().isActive && !capture.sealedOnce.get()) {
                delay(SURGE_POST_ROLL_POLL_MILLIS)
                if (capture.sealedOnce.get()) break
                val stats = handle.recorder.stats.value
                val nowMedia = maxOf(handle.latestOutTs.get(), stats.outputDurationMillis)
                val nowWall = System.currentTimeMillis()
                val streamActive = isReplayStreamActive(
                    running = stats.running,
                    lastTagAtMillis = handle.lastTagAtMillis.get(),
                    nowMillis = nowWall,
                )
                val tick = capture.evaluateTick(
                    nowMediaMillis = nowMedia,
                    nowWallMillis = nowWall,
                    streamActive = streamActive,
                )
                if (tick.sealReason != null) {
                    sealAndExportManualCapture(handle, capture, tick.sealReason)
                    return
                }
                synchronized(lock) {
                    if (handle.activeManualCapture === capture && !capture.sealedOnce.get()) {
                        mutate(handle.key) {
                            it.copy(
                                manualCapturing = true,
                                manualCaptureElapsedSeconds = tick.elapsedPostSeconds,
                                manualCaptureTargetSeconds = tick.targetPostSeconds,
                            )
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            AppLog.w(TAG, "${handle.key} 手动前瞻抓拍监测异常，尝试封口保存：${error.message}", error)
            sealAndExportManualCapture(handle, capture, ManualForwardSealReason.CAPTURE_SEALED)
        }
    }

    private fun sealAndExportManualCapture(
        handle: Handle,
        capture: ActiveManualCapture,
        sealReason: ManualForwardSealReason,
    ): Boolean {
        val exportPlan = synchronized(lock) {
            if (!capture.sealedOnce.compareAndSet(false, true)) return false
            if (handle.activeManualCapture === capture) {
                handle.activeManualCapture = null
            }
            val sessionSnapshot = _sessions.value.firstOrNull { it.key == handle.key }
            if (sessionSnapshot == null) {
                runCatching { handle.buffer.cancelPinnedCapture(capture.videoCapture) }
                capture.danmakuCapture?.let { runCatching { handle.danmakuBuffer?.cancelPinnedCapture(it) } }
                return@synchronized null
            }
            val sealed = sealManualCaptureBuffers(
                buffer = handle.buffer,
                danmakuBuffer = handle.danmakuBuffer,
                surgeDetector = handle.surgeDetector,
                capture = capture,
                sealReason = sealReason,
            ) ?: run {
                mutate(handle.key) {
                    it.copy(
                        manualCapturing = false,
                        manualCaptureElapsedSeconds = 0,
                        manualCaptureTargetSeconds = 0,
                    )
                }
                AppLog.i(TAG, "${handle.key} 手动前瞻抓拍封口跳过（$sealReason）：暂无可保存画面")
                return@synchronized null
            }
            handle.inFlightExports.incrementAndGet()
            globalInFlightExports.incrementAndGet()
            mutate(handle.key) {
                it.copy(
                    manualCapturing = false,
                    manualCaptureElapsedSeconds = 0,
                    manualCaptureTargetSeconds = 0,
                    savingCount = it.savingCount + 1,
                    message = null,
                )
            }
            sealed to sessionSnapshot
        } ?: run {
            cleanupStoppedHandle(handle)
            return false
        }

        val (sealed, sessionSnapshot) = exportPlan
        AppLog.i(
            TAG,
            "${handle.key} 手动前瞻抓拍封口（${sealed.sealReason}），开始保存：${sealed.triggerReason}（总时长 ${sealed.snapshot.durationMillis / 1_000L}s）",
        )
        launchExport(
            handle = handle,
            snapshot = sealed.snapshot,
            frozenDanmaku = sealed.danmaku,
            sessionSnapshot = sessionSnapshot,
            viaHotkey = capture.viaHotkey,
            autoTriggered = false,
            triggerReason = sealed.triggerReason,
            replayTrigger = SessionMeta.REPLAY_TRIGGER_MANUAL_FORWARD,
        )
        return true
    }

    private suspend fun rescueActiveManualCaptureOnSessionEnd(handle: Handle) {
        val active = synchronized(lock) { handle.activeManualCapture } ?: return
        val monitorJob = active.job
        monitorJob?.cancel()
        sealAndExportManualCapture(handle, active, ManualForwardSealReason.SESSION_ENDED)
        monitorJob?.let { withTimeoutOrNull(1_000L) { it.join() } }
    }

    private fun withinHotkeyDebounce(now: Long, previous: Long): Boolean =
        previous != Long.MIN_VALUE && now >= previous && now - previous < HOTKEY_DEBOUNCE_MILLIS

    fun saveActiveTargetReplay(viaHotkey: Boolean = true): Boolean = synchronized(lock) {
        val target = resolveHotkeyTarget()
        val action = runCatching(replayHotkeyActionProvider).getOrDefault(ReplayHotkeyAction.DEFAULT)
        if (viaHotkey && action == ReplayHotkeyAction.FORWARD_CAPTURE && target?.manualCapturing == true) {
            AppLog.i(TAG, "${target.key} 前瞻抓拍中，已忽略重复热键")
            return false
        }
        val now = if (viaHotkey) hotkeyClockMillis() else 0L
        if (viaHotkey && withinHotkeyDebounce(now, lastHotkeyAcceptedWallMillis)) {
            AppLog.i(TAG, "全局热键防抖：${HOTKEY_DEBOUNCE_MILLIS}ms 内重复触发已忽略")
            return false
        }
        if (target == null) {
            emitSaveRequestFailure(null, null, "当前没有正在进行即时回放缓冲的主播", viaHotkey)
            return false
        }
        val accepted = when (action) {
            ReplayHotkeyAction.FORWARD_CAPTURE -> startManualForwardCapture(target.key, viaHotkey = viaHotkey)
            ReplayHotkeyAction.INSTANT_BACKTRACK -> saveReplay(target.key, viaHotkey = viaHotkey)
        }
        if (viaHotkey && accepted) lastHotkeyAcceptedWallMillis = now
        accepted
    }

    fun saveAllReplays(viaHotkey: Boolean = false): Int {
        val keys = _sessions.value.filter { it.phase == ReplayPhase.BUFFERING }.map { it.key }
        return keys.count { saveReplay(it, viaHotkey) }
    }

    fun stop(key: String) {
        val job = synchronized(lock) { jobs[key] } ?: return
        _sessions.update { current ->
            current.map { if (it.key == key) it.copy(phase = ReplayPhase.STOPPING, message = "正在结束回放缓冲…") else it }
        }
        AppLog.i(TAG, "收到停止即时回放请求：$key")
        val recorder = synchronized(lock) { handles[key]?.recorder }
        if (recorder != null) {
            recorder.stop()
            scope.launch {
                delay(5_000L)
                if (job.isActive) {
                    AppLog.w(TAG, "即时回放收尾超时，强制取消任务：$key")
                    job.cancel()
                }
            }
        } else {
            job.cancel()
        }
    }

    fun stopAll() {
        val keys = synchronized(lock) { jobs.keys.toList() }
        keys.forEach(::stop)
    }

    suspend fun stopAllAndJoin(timeoutMillis: Long = 5_000L) {
        val activeJobs = synchronized(lock) { jobs.values.toList() }
        if (activeJobs.isEmpty()) return
        stopAll()
        withTimeoutOrNull(timeoutMillis.coerceAtLeast(0L)) { activeJobs.joinAll() }
    }

    fun beginShutdown() {
        shuttingDown = true
    }

    internal fun resetShutdownForTest() {
        shuttingDown = false
    }

    internal fun resetHotkeyDebounceForTest(clock: () -> Long = System::currentTimeMillis) {
        synchronized(lock) {
            lastHotkeyAcceptedWallMillis = Long.MIN_VALUE
            lastHotkeyFailureToastWallMillis = Long.MIN_VALUE
            hotkeyClockMillis = clock
        }
    }

    internal fun installBufferingHandleForTest(
        key: String,
        bufferDir: File,
        buffer: ReplayChunkBuffer,
        danmakuBuffer: ReplayDanmakuBuffer? = null,
        surgeDetector: ReplayDanmakuSurgeDetector? = null,
        targetWindowSeconds: Int = MonitorConfig.DEFAULT_REPLAY_DURATION_SECONDS,
        latestOutTs: Long = 0L,
        activeSurgeCapture: SurgePostRollSession? = null,
        initialSurgePolicy: PerRoomSurgePolicy = PerRoomSurgePolicy(),
    ) {
        val recorder = FlvRecorder(
            sessionDir = bufferDir,
            resolve = { error("测试占位") },
            tagSink = buffer,
        )
        val handle = Handle(
            key = key,
            materializedBufferDir = AtomicReference(bufferDir),
            buffer = buffer,
            danmakuBuffer = danmakuBuffer,
            surgeDetector = surgeDetector,
            recorder = recorder,
            directoryKey = key,
            initialSurgePolicy = initialSurgePolicy.sanitized(),
            latestOutTs = AtomicLong(latestOutTs),
        ).apply {
            this.activeSurgeCapture = activeSurgeCapture
        }
        val bufferStats = buffer.snapshotStats()
        val session = ReplaySession(
            key = key,
            platform = PlatformId.BILIBILI,
            roomInput = key.substringAfter(':'),
            phase = ReplayPhase.BUFFERING,
            targetWindowSeconds = targetWindowSeconds,
            surgeCapturing = activeSurgeCapture != null,
            surgeCaptureElapsedSeconds = if (activeSurgeCapture != null) 6 else 0,
            surgeCaptureExtended = activeSurgeCapture?.extended == true,
            storageMode = bufferStats.storageMode,
            ramSpilledToDisk = bufferStats.ramSpilledToDisk,
        )
        synchronized(lock) {
            handles[key] = handle
            _sessions.update { current -> current.filterNot { it.key == key } + session }
        }
    }

    internal fun setTestHandleLatestOutTs(key: String, outTs: Long) {
        synchronized(lock) {
            handles[key]?.latestOutTs?.set(outTs)
        }
    }

    internal fun lastManualSaveEndOutTsForTest(key: String): Long? = synchronized(lock) {
        handles[key]?.lastManualSaveEndOutTs
    }

    internal fun activeManualCaptureForTest(key: String): ActiveManualCapture? = synchronized(lock) {
        handles[key]?.activeManualCapture
    }

    internal suspend fun rescueActiveManualCaptureForTest(key: String) {
        val handle = synchronized(lock) { handles[key] } ?: return
        rescueActiveManualCaptureOnSessionEnd(handle)
    }

    internal fun installActiveSurgeCaptureForTest(
        key: String,
        bufferDir: File,
        buffer: ReplayChunkBuffer,
        danmakuBuffer: ReplayDanmakuBuffer?,
        surgeDetector: ReplayDanmakuSurgeDetector?,
        capture: SurgePostRollSession,
    ) {
        val recorder = FlvRecorder(
            sessionDir = bufferDir,
            resolve = { error("测试占位") },
            tagSink = buffer,
        )
        val handle = Handle(
            key = key,
            materializedBufferDir = AtomicReference(bufferDir),
            buffer = buffer,
            danmakuBuffer = danmakuBuffer,
            surgeDetector = surgeDetector,
            recorder = recorder,
            directoryKey = key,
        ).apply {
            activeSurgeCapture = capture
        }
        val bufferStats = buffer.snapshotStats()
        val session = ReplaySession(
            key = key,
            platform = PlatformId.BILIBILI,
            roomInput = key.substringAfter(':'),
            phase = ReplayPhase.BUFFERING,
            surgeCapturing = true,
            surgeCaptureElapsedSeconds = 6,
            surgeCaptureExtended = true,
            storageMode = bufferStats.storageMode,
            ramSpilledToDisk = bufferStats.ramSpilledToDisk,
        )
        synchronized(lock) {
            handles[key] = handle
            _sessions.update { current -> current.filterNot { it.key == key } + session }
        }
    }

    internal fun startSurgePostRollCaptureForTest(
        key: String,
        trigger: ReplayDanmakuSurgeDetector.Decision.Triggered,
        preRollMillis: Long,
        policy: SurgePostRollPolicy,
        lastTagAtMillis: AtomicLong = AtomicLong(System.currentTimeMillis()),
    ): Boolean = startSurgePostRollCapture(
        key = key,
        trigger = trigger,
        preRollMillis = preRollMillis,
        policy = policy,
        lastTagAtMillis = lastTagAtMillis,
    )

    internal fun activeSurgeCaptureForTest(key: String): SurgePostRollSession? = synchronized(lock) {
        handles[key]?.activeSurgeCapture
    }

    internal fun removeTestHandle(key: String) {
        val jobsToCancel = mutableListOf<Job>()
        synchronized(lock) {
            val removed = handles.remove(key)
            if (removed != null) {
                removed.activeSurgeCapture?.let { cap ->
                    if (cap.sealedOnce.compareAndSet(false, true)) {
                        runCatching { removed.buffer.cancelPinnedCapture(cap.videoCapture) }
                        cap.danmakuCapture?.let { runCatching { removed.danmakuBuffer?.cancelPinnedCapture(it) } }
                    }
                    cap.job?.let { jobsToCancel += it }
                }
                removed.activeManualCapture?.let { cap ->
                    if (cap.sealedOnce.compareAndSet(false, true)) {
                        runCatching { removed.buffer.cancelPinnedCapture(cap.videoCapture) }
                        cap.danmakuCapture?.let { runCatching { removed.danmakuBuffer?.cancelPinnedCapture(it) } }
                    }
                    cap.job?.let { jobsToCancel += it }
                }
            }
            drainingHandles.removeAll { it.key == key }
            _sessions.update { current -> current.filterNot { it.key == key } }
        }
        jobsToCancel.forEach { it.cancel() }
    }

    private suspend fun runSession(
        key: String,
        platform: PlatformId,
        roomInput: String,
        streamerId: String?,
        displayName: String?,
        automatic: Boolean,
        quality: Int,
        perRoomReplayDurationSeconds: Int,
        perRoomRecordDanmaku: Int,
        overrides: RoomOverrides,
        maxBufferBytes: Long,
        initialStorageMode: ReplayBufferStorageMode,
    ) {
        val materializedBufferDir = AtomicReference<File?>(null)
        val bufferDirInitLock = Any()
        val bufferDirProvider: () -> File = {
            materializedBufferDir.get() ?: synchronized(bufferDirInitLock) {
                materializedBufferDir.get() ?: ReplayStorage.newBufferDir(key).also { created ->
                    materializedBufferDir.set(created)
                }
            }
        }
        var buffer: ReplayChunkBuffer? = null
        var danmakuBuffer: ReplayDanmakuBuffer? = null
        var handle: Handle? = null
        var danmakuJob: Job? = null
        var statsJob: Job? = null
        var cleanEnd = false
        var finalOutTs = 0L
        val lastInfo = AtomicReference<StreamInfo?>(null)
        try {
            val live = Platforms.get(platform)
            val roomId = live.normalizeRoomId(roomInput)
                ?: throw IllegalArgumentException("认不出这个房间号：$roomInput")
            mutate(key) { it.copy(roomId = roomId, message = "正在检查开播状态…") }

            val directoryKey = RoomDirectory.keyOf(platform, roomId)
            when (val status = live.checkLive(roomId)) {
                is LiveState.Living -> Unit
                LiveState.Offline -> {
                    mutate(key) { it.copy(message = "房间 $roomId 当前未开播") }
                    return
                }
                is LiveState.Unavailable -> throw IllegalStateException(status.reason)
                is LiveState.RateLimited -> throw IllegalStateException(
                    "被平台限流了，${status.retryAfterMillis / 60_000} 分钟后再试",
                )
                is LiveState.Failure -> throw IllegalStateException(status.reason, status.cause)
            }

            val anchorName = displayName?.takeIf { it.isNotBlank() && it != roomId && it != roomInput }
                ?: RoomDirectory.anchorOf(directoryKey)?.takeIf { it.isNotBlank() }
                ?: runCatching { live.roomInfo(roomId)?.anchorName }.getOrNull()?.takeIf { it.isNotBlank() }
            if (anchorName != null) {
                RoomDirectory.remember(directoryKey, RoomInfo(anchorName = anchorName))
            }
            val title = RoomDirectory.titleOf(directoryKey)
            val targetSeconds = effectiveReplayDurationSeconds(perRoomReplayDurationSeconds, replayDurationSecondsProvider())
            mutate(key) {
                it.copy(
                    message = "正在创建回放缓冲…",
                    anchorName = anchorName ?: it.anchorName,
                    title = title ?: it.title,
                    targetWindowSeconds = targetSeconds,
                )
            }

            val activeStorageMode = runCatching(replayBufferStorageModeProvider).getOrDefault(initialStorageMode)
            if (activeStorageMode == ReplayBufferStorageMode.DISK) {
                bufferDirProvider()
            }
            val chunkBuffer = ReplayChunkBuffer(
                bufferDirProvider = bufferDirProvider,
                windowMillis = targetSeconds * 1_000L,
                maxBufferBytes = maxBufferBytes,
                storageMode = activeStorageMode,
                ramPool = ReplayRamPool.SHARED,
                ramOwnerId = key,
            )
            buffer = chunkBuffer
            val enableDanmaku = effectiveRecordDanmaku(perRoomRecordDanmaku, recordDanmakuProvider())
            val replayDanmaku = if (enableDanmaku) {
                ReplayDanmakuBuffer(targetSeconds * 1_000L, sessionPlatform = platform)
            } else null
            danmakuBuffer = replayDanmaku
            val surgeDetector = if (enableDanmaku) {
                val sensitivity = runCatching(replaySurgeSensitivityProvider).getOrDefault(ReplaySurgeSensitivity.DEFAULT)
                val customEnabled = runCatching(replaySurgeCustomEnabledProvider).getOrDefault(false)
                val globalParams = resolveGlobalSurgeParams(
                    sensitivity = sensitivity,
                    customEnabled = customEnabled,
                    windowSeconds = runCatching(replaySurgeWindowSecondsProvider)
                        .getOrDefault(MonitorConfig.DEFAULT_REPLAY_SURGE_WINDOW_SECONDS),
                    minBurstCount = runCatching(replaySurgeMinBurstCountProvider)
                        .getOrDefault(MonitorConfig.DEFAULT_REPLAY_SURGE_MIN_BURST_COUNT),
                    minMultiplier = runCatching(replaySurgeMinMultiplierProvider)
                        .getOrDefault(MonitorConfig.DEFAULT_REPLAY_SURGE_MIN_MULTIPLIER),
                    baselineFloor = runCatching(replaySurgeBaselineFloorProvider)
                        .getOrDefault(MonitorConfig.DEFAULT_REPLAY_SURGE_BASELINE_FLOOR),
                )
                val roomPolicy = (runCatching(perRoomSurgePolicyByKeyProvider).getOrDefault(emptyMap())[key]
                    ?: overrides.replaySurgePolicy).sanitized()
                val roomEnabled = roomPolicy.effectiveAutoSave(
                    runCatching(replayAutoSaveOnDanmakuSurgeProvider).getOrDefault(true),
                )
                val roomParams = roomPolicy.effectiveParams(globalParams)
                ReplayDanmakuSurgeDetector(
                    sessionPlatform = platform,
                    enabled = roomEnabled,
                    sensitivity = sensitivity,
                    cooldownSeconds = runCatching(replaySurgeCooldownSecondsProvider)
                        .getOrDefault(MonitorConfig.DEFAULT_REPLAY_SURGE_COOLDOWN_SECONDS),
                    customEnabled = true,
                    customParams = roomParams,
                    smartScoringEnabled = runCatching(replaySurgeSmartScoringProvider).getOrDefault(true),
                )
            } else null

            val bitrateMonitor = ReplayBitrateMonitor()
            val lastTagAtMillis = AtomicLong(0L)
            val latestOutTs = AtomicLong(0L)
            val replayTagSink = object : FlvTagSink {
                override fun onTag(tag: FlvTag, outTs: Long, wallClockMillis: Long): Long {
                    lastTagAtMillis.set(wallClockMillis)
                    if (outTs >= 0L) {
                        latestOutTs.accumulateAndGet(outTs, ::maxOf)
                    }
                    bitrateMonitor.onTag(tag, outTs)
                    return chunkBuffer.onTag(tag, outTs, wallClockMillis)
                }

                override fun onStreamReset(reason: String) {
                    bitrateMonitor.onStreamReset()
                    chunkBuffer.onStreamReset(reason)
                }

                override fun close(finalOutTs: Long) = chunkBuffer.close(finalOutTs)
            }
            // tagSink != null 时 FlvRecorder 绝不读写 sessionDir；纯内存模式不预先创建目录。
            val recorderSessionDir = materializedBufferDir.get() ?: File(ReplayStorage.root(), ".ram-placeholder")
            val recorder = FlvRecorder(
                sessionDir = recorderSessionDir,
                resolve = {
                    live.resolveStream(roomId, quality.takeIf { it != QUALITY_AUTO })
                        .also(lastInfo::set)
                },
                ffmpegBinProvider = { ffmpegPathProvider() },
                tagSink = replayTagSink,
            )
            val replayHandle = Handle(
                key = key,
                materializedBufferDir = materializedBufferDir,
                buffer = chunkBuffer,
                danmakuBuffer = replayDanmaku,
                surgeDetector = surgeDetector,
                recorder = recorder,
                directoryKey = directoryKey,
                initialSurgePolicy = overrides.replaySurgePolicy.sanitized(),
                bitrateMonitor = bitrateMonitor,
                lastTagAtMillis = lastTagAtMillis,
                latestOutTs = latestOutTs,
            )
            handle = replayHandle
            synchronized(lock) {
                // 配置可能在 PREPARING 阶段变更；发布句柄前再用最新窗口/容量/存储方式/单房间激增检测策略对齐一次。
                val latestWindowSeconds = session(key)?.targetWindowSeconds ?: targetSeconds
                val latestMaxBytes = runCatching { replayMaxBufferBytesProvider().coerceAtLeast(0L) }
                    .getOrDefault(maxBufferBytes)
                val latestStorageMode = runCatching(replayBufferStorageModeProvider).getOrDefault(activeStorageMode)
                val latestSensitivity = runCatching(replaySurgeSensitivityProvider).getOrDefault(ReplaySurgeSensitivity.DEFAULT)
                val latestGlobalParams = resolveGlobalSurgeParams(
                    sensitivity = latestSensitivity,
                    customEnabled = runCatching(replaySurgeCustomEnabledProvider).getOrDefault(false),
                    windowSeconds = runCatching(replaySurgeWindowSecondsProvider)
                        .getOrDefault(MonitorConfig.DEFAULT_REPLAY_SURGE_WINDOW_SECONDS),
                    minBurstCount = runCatching(replaySurgeMinBurstCountProvider)
                        .getOrDefault(MonitorConfig.DEFAULT_REPLAY_SURGE_MIN_BURST_COUNT),
                    minMultiplier = runCatching(replaySurgeMinMultiplierProvider)
                        .getOrDefault(MonitorConfig.DEFAULT_REPLAY_SURGE_MIN_MULTIPLIER),
                    baselineFloor = runCatching(replaySurgeBaselineFloorProvider)
                        .getOrDefault(MonitorConfig.DEFAULT_REPLAY_SURGE_BASELINE_FLOOR),
                )
                val latestRoomPolicy = (runCatching(perRoomSurgePolicyByKeyProvider).getOrDefault(emptyMap())[key]
                    ?: replayHandle.initialSurgePolicy).sanitized()
                val latestRoomAutoSave = latestRoomPolicy.effectiveAutoSave(
                    runCatching(replayAutoSaveOnDanmakuSurgeProvider).getOrDefault(true),
                )
                val latestRoomParams = latestRoomPolicy.effectiveParams(latestGlobalParams)
                chunkBuffer.updateLimits(
                    windowMillis = latestWindowSeconds * 1_000L,
                    maxBufferBytes = latestMaxBytes,
                    storageMode = latestStorageMode,
                )
                replayDanmaku?.updateWindow(latestWindowSeconds * 1_000L)
                surgeDetector?.updateConfig(
                    enabled = latestRoomAutoSave,
                    sensitivity = latestSensitivity,
                    cooldownSeconds = runCatching(replaySurgeCooldownSecondsProvider)
                        .getOrDefault(MonitorConfig.DEFAULT_REPLAY_SURGE_COOLDOWN_SECONDS),
                    customEnabled = true,
                    windowSeconds = latestRoomParams.windowSeconds,
                    minBurstCount = latestRoomParams.minBurstCount,
                    minMultiplier = latestRoomParams.minMultiplier,
                    baselineFloorRatePerSec = latestRoomParams.baselineFloorRatePerSec,
                    smartScoringEnabled = runCatching(replaySurgeSmartScoringProvider).getOrDefault(true),
                )
                handles[key] = replayHandle
            }

            statsJob = scope.launch {
                while (isActive) {
                    val stats = recorder.stats.value
                    val stream = lastInfo.get()
                    stream?.let { info ->
                        val infoTitle = info.roomTitle?.takeIf { it.isNotBlank() }
                        val infoAnchor = info.anchorName?.takeIf { it.isNotBlank() }
                        if (infoTitle != null || infoAnchor != null) {
                            RoomDirectory.remember(directoryKey, RoomInfo(title = infoTitle, anchorName = infoAnchor))
                        }
                    }
                    val snapshotStats = chunkBuffer.snapshotStats()
                    mutate(key) {
                        it.copy(
                            bufferedMillis = snapshotStats.bufferedMillis,
                            bufferBytes = snapshotStats.bufferBytes,
                            storageMode = snapshotStats.storageMode,
                            ramSpilledToDisk = snapshotStats.ramSpilledToDisk,
                            kbps = stats.kbps,
                            danmakuBufferedCount = replayDanmaku?.bufferedCount() ?: 0,
                            title = stream?.roomTitle?.takeIf { value -> value.isNotBlank() } ?: it.title,
                            anchorName = stream?.anchorName?.takeIf { value -> value.isNotBlank() } ?: it.anchorName,
                            qualityLabel = stream?.qualityLabel ?: it.qualityLabel,
                        )
                    }
                    delay(STATS_REFRESH_MILLIS)
                }
            }

            if (replayDanmaku != null) {
                danmakuJob = scope.launch {
                    collectReplayDanmaku(
                        sessionKey = key,
                        recorder = recorder,
                        lastTagAtMillis = lastTagAtMillis,
                        roomId = roomId,
                        platform = platform,
                        target = replayDanmaku,
                        surgeDetector = surgeDetector,
                        bitrateMonitor = bitrateMonitor,
                        buffer = chunkBuffer,
                        overrides = overrides,
                    )
                }
            } else {
                AppLog.i(TAG, "$key 关闭了弹幕采集，仅缓冲媒体")
            }

            mutate(key) { it.copy(phase = ReplayPhase.BUFFERING, message = null) }
            recorder.run()
            finalOutTs = recorder.stats.value.outputDurationMillis
            cleanEnd = true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            AppLog.e(TAG, "即时回放缓冲失败：${error.message}", error)
            mutate(key) { it.copy(message = error.message ?: error.javaClass.simpleName) }
        } finally {
            withContext(NonCancellable) {
                synchronized(lock) {
                    handle?.stopped = true
                    mutate(key) {
                        it.copy(phase = ReplayPhase.STOPPING, message = it.message ?: "回放缓冲已结束")
                    }
                }
                statsJob?.cancelAndJoin()
                danmakuJob?.cancel()
                danmakuJob?.let { withTimeoutOrNull(DANMAKU_JOIN_TIMEOUT_MILLIS) { it.join() } }
                finalOutTs = maxOf(finalOutTs, handle?.recorder?.stats?.value?.outputDurationMillis ?: 0L)
                // 下播或停止监控时，先抢救封口仍在进行中的激增续录与手动前瞻抓拍，再关闭缓冲区。
                handle?.let {
                    rescueActiveSurgeCaptureOnSessionEnd(it)
                    rescueActiveManualCaptureOnSessionEnd(it)
                }
                buffer?.close(finalOutTs)
                val stoppedHandle = handle
                if (stoppedHandle != null) {
                    synchronized(lock) { stoppedHandle.bufferClosed = true }
                    cleanupStoppedHandle(stoppedHandle)
                } else {
                    materializedBufferDir.getAndSet(null)?.let(ReplayStorage::deleteQuietly)
                }
                if (handle == null && cleanEnd) AppLog.i(TAG, "即时回放缓冲结束：$key")
            }
        }
    }

    private suspend fun collectReplayDanmaku(
        sessionKey: String,
        recorder: FlvRecorder,
        lastTagAtMillis: AtomicLong,
        roomId: String,
        platform: PlatformId,
        target: ReplayDanmakuBuffer,
        surgeDetector: ReplayDanmakuSurgeDetector?,
        bitrateMonitor: ReplayBitrateMonitor,
        buffer: ReplayChunkBuffer,
        overrides: RoomOverrides,
    ) {
        recorder.stats.first { it.firstTagAtMillis > 0L }
        val position: () -> Long = { recorder.currentOutputDurationMillis() }
        val client = DanmakuClients.create(platform, position) ?: run {
            AppLog.i(TAG, "${platform.displayName} 的弹幕还没实现，本场回放只缓存媒体")
            return
        }
        surgeDetector?.markCollectorStarted(position())
        val streamStallTracker = ReplayStreamStallTracker()
        fun observeStreamActivity(): Boolean {
            val active = isReplayStreamActive(
                running = recorder.stats.value.running,
                lastTagAtMillis = lastTagAtMillis.get(),
                nowMillis = System.currentTimeMillis(),
            )
            return streamStallTracker.observe(active) {
                surgeDetector?.markCollectorStarted(position())
            }
        }
        val allowGift = effectiveSwitch(overrides.recordDanmakuGift, runCatching(recordDanmakuGiftProvider).getOrDefault(false))
        val allowSuperChat = effectiveSwitch(
            overrides.recordDanmakuSuperChat,
            runCatching(recordDanmakuSuperChatProvider).getOrDefault(true),
        )
        val minPrice = runCatching(minGiftPriceRmbProvider).getOrDefault(1).coerceAtLeast(0)
        val streamMonitor = scope.launch {
            while (isActive) {
                observeStreamActivity()
                delay(STATS_REFRESH_MILLIS)
            }
        }
        try {
            client.run(roomId) { item: DanmakuItem ->
                val videoStreamActive = observeStreamActivity()
                val shouldRecordDanmaku = shouldRecordReplayDanmakuItem(
                    item = item,
                    allowGift = allowGift,
                    minGiftPriceRmb = minPrice,
                    allowSuperChat = allowSuperChat,
                )
                if (shouldRecordDanmaku) {
                    target.append(item)
                }

                if (surgeDetector != null && videoStreamActive) {
                    val sessionState = session(sessionKey)
                    val bufferStats = buffer.snapshotStats()
                    val isBuffering = sessionState?.phase == ReplayPhase.BUFFERING && bufferStats.hasContent
                    val targetWindowMillis = (sessionState?.targetWindowSeconds ?: MonitorConfig.DEFAULT_REPLAY_DURATION_SECONDS) * 1_000L
                    val effectiveInFlight = (sessionState?.savingCount ?: 0) + if (sessionState?.surgeCapturing == true) 1 else 0
                    val decision = surgeDetector.onDanmaku(
                        item = item,
                        bufferedMillis = bufferStats.bufferedMillis,
                        isBuffering = isBuffering,
                        savingCount = effectiveInFlight,
                        targetWindowMillis = targetWindowMillis,
                    )
                    if (decision is ReplayDanmakuSurgeDetector.Decision.Triggered) {
                        val policy = currentSurgePostRollPolicy()
                        val lagCompEnabled = runCatching(replaySurgeBitrateLagCompensationProvider).getOrDefault(true)
                        val lagMaxSeconds = sanitizeReplaySurgeBitrateLagMaxSeconds(
                            runCatching(replaySurgeBitrateLagMaxSecondsProvider)
                                .getOrDefault(MonitorConfig.DEFAULT_REPLAY_SURGE_BITRATE_LAG_MAX_SECONDS),
                        )
                        val (preRollMillis, extraPreMillis) = resolveEffectiveSurgePreRollMillis(
                            policy = policy,
                            targetWindowMillis = targetWindowMillis,
                            triggerMediaMillis = decision.atMediaMillis,
                            bitrateMonitor = bitrateMonitor,
                            bitrateLagCompensationEnabled = lagCompEnabled,
                            maxLagCompensationMillis = lagMaxSeconds * 1_000L,
                        )
                        val lagNote = if (extraPreMillis > 0L) "（含画面滞后补偿 +${extraPreMillis / 1_000L}s）" else ""
                        if (policy.cleanPostSeconds <= 0) {
                            AppLog.i(
                                TAG,
                                "$sessionKey 检测到弹幕激增（${decision.summary}），立即保存激增前 ${preRollMillis / 1_000L}s$lagNote 即时回放",
                            )
                            saveReplayInternal(
                                key = sessionKey,
                                viaHotkey = false,
                                autoTriggered = true,
                                triggerReason = decision.summary,
                                requestedWindowMillis = preRollMillis,
                                surgeTrigger = decision,
                            )
                        } else {
                            val started = startSurgePostRollCapture(
                                key = sessionKey,
                                trigger = decision,
                                preRollMillis = preRollMillis,
                                policy = policy,
                                lastTagAtMillis = lastTagAtMillis,
                            )
                            if (started) {
                                AppLog.i(
                                    TAG,
                                    "$sessionKey 检测到弹幕激增（${decision.summary}），开始激增前后续录（前 ${preRollMillis / 1_000L}s$lagNote + 后 ${policy.cleanPostSeconds}s" +
                                        (if (policy.smartExtend) "，智能延展上限 ${policy.maxPostMillis / 1_000L}s" else "") + "）",
                                )
                            }
                        }
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            AppLog.w(TAG, "回放弹幕采集结束：${error.message}", error)
        } finally {
            withContext(NonCancellable) { streamMonitor.cancelAndJoin() }
        }
    }

    private fun takeCleanupLocked(handle: Handle): Handle? {
        if (!handle.stopped || !handle.bufferClosed) return null
        if (handle.inFlightExports.get() > 0 || handle.activeSurgeCapture != null || handle.activeManualCapture != null) {
            if (handles[handle.key] === handle) handles.remove(handle.key)
            if (handle !in drainingHandles) drainingHandles += handle
            return null
        }
        if (!handle.cleanupStarted.compareAndSet(false, true)) return null
        if (handles[handle.key] === handle) handles.remove(handle.key)
        drainingHandles.remove(handle)
        return handle
    }

    private fun cleanupStoppedHandle(handle: Handle) {
        val cleanup = synchronized(lock) { takeCleanupLocked(handle) } ?: return
        cleanupHandle(cleanup)
        removeSessionIfFinished(handle.key)
    }

    private fun cleanupHandle(handle: Handle) {
        handle.danmakuBuffer?.clear()
        handle.materializedBufferDir.getAndSet(null)?.let(ReplayStorage::deleteQuietly)
    }

    private fun removeSessionIfFinished(key: String) {
        val remove = synchronized(lock) {
            handles[key] == null && jobs[key] == null
        }
        if (remove) _sessions.update { current -> current.filterNot { it.key == key } }
    }

    private fun emitSaveRequestFailure(key: String?, label: String?, reason: String, viaHotkey: Boolean) {
        if (viaHotkey) {
            synchronized(lock) {
                val now = hotkeyClockMillis()
                if (withinHotkeyDebounce(now, lastHotkeyFailureToastWallMillis)) return
                lastHotkeyFailureToastWallMillis = now
            }
        }
        emitFailure(key, label, reason, viaHotkey)
    }

    private fun emitFailure(
        key: String?,
        label: String?,
        reason: String,
        viaHotkey: Boolean,
        autoTriggered: Boolean = false,
    ) {
        _saveEvents.tryEmit(ReplaySaveEvent.Failed(key, label, reason, viaHotkey, autoTriggered))
    }

    private fun mutate(key: String, transform: (ReplaySession) -> ReplaySession) {
        _sessions.update { current ->
            val index = current.indexOfFirst { it.key == key }
            if (index < 0) current
            else current.toMutableList().apply { this[index] = transform(this[index]) }
        }
    }
}

/** 可直接单测的热键选路规则。 */
internal fun selectHotkeyTarget(
    sessions: List<ReplaySession>,
    pinnedKey: String?,
    selectedKey: String?,
): ReplaySession? {
    val buffering = sessions.filter { it.phase == ReplayPhase.BUFFERING }
    if (buffering.size == 1) return buffering.single()
    if (buffering.isEmpty()) return null
    return buffering.firstOrNull { it.key == pinnedKey }
        ?: buffering.firstOrNull { it.key == selectedKey }
        ?: buffering.maxByOrNull { it.startedAtMillis }
}
