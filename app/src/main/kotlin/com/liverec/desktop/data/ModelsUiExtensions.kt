package com.liverec.desktop.data

import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.MonitorStrings
import java.util.Locale

fun LiveTriggerMode.localizedTitle(ms: MonitorStrings): String = when (this) {
    LiveTriggerMode.FULL_RECORD -> ms.modeTitleFull
    LiveTriggerMode.INSTANT_REPLAY -> ms.modeTitleReplay
    LiveTriggerMode.WATCH_ONLY -> ms.modeTitleWatch
}

fun LiveTriggerMode.localizedCompactTitle(ms: MonitorStrings): String = when (this) {
    LiveTriggerMode.FULL_RECORD -> ms.modeCompactFull
    LiveTriggerMode.INSTANT_REPLAY -> ms.modeCompactReplay
    LiveTriggerMode.WATCH_ONLY -> ms.modeCompactWatch
}

fun LiveTriggerMode.localizedDescription(
    ms: MonitorStrings,
    replayDurationSeconds: Int,
): String = when (this) {
    LiveTriggerMode.FULL_RECORD -> ms.modeDescFull
    LiveTriggerMode.INSTANT_REPLAY -> ms.modeDescReplay(formatLocalizedReplayDuration(replayDurationSeconds, ms))
    LiveTriggerMode.WATCH_ONLY -> ms.modeDescWatch
}

fun formatDanmakuOffsetLabel(offsetMillis: Long): String =
    formatDanmakuOffsetLabel(offsetMillis, AppLanguage.ZH_CN)

fun formatDanmakuOffsetLabel(offsetMillis: Long, language: AppLanguage): String {
    val clamped = offsetMillis.coerceIn(
        DanmakuStyleConfig.MIN_OFFSET_MILLIS,
        DanmakuStyleConfig.MAX_OFFSET_MILLIS,
    )
    if (clamped == 0L) return I18nCatalog.tr(language, "不偏移")
    val absSec = kotlin.math.abs(clamped) / 1000.0
    val secText = String.format(Locale.ROOT, "%.1fs", absSec)
    return if (clamped < 0L) {
        I18nCatalog.format(language, "提前 {0}", secText)
    } else {
        I18nCatalog.format(language, "延后 {0}", secText)
    }
}

fun formatLocalizedCompactSeconds(
    seconds: Int,
    ms: MonitorStrings,
): String {
    val clean = seconds.coerceAtLeast(0)
    return when {
        clean < 60 -> ms.unitSeconds(clean)
        clean % 60 == 0 -> ms.unitMinutes(clean / 60)
        else -> ms.unitMinSec(clean / 60, clean % 60)
    }
}

fun formatLocalizedReplayDuration(
    seconds: Int,
    ms: MonitorStrings,
    inheritLabel: String = ms.inheritDefaultSimple,
): String {
    if (seconds == REPLAY_DURATION_INHERIT) return inheritLabel
    return formatLocalizedCompactSeconds(sanitizeReplayDurationSeconds(seconds), ms)
}

fun formatLocalizedReplaySurgeSummary(
    params: ReplaySurgeParams,
    ms: MonitorStrings,
): String {
    val clean = params.sanitized()
    val mult = String.format(Locale.ROOT, "%.1f", clean.minMultiplier)
    return ms.surgeParamsSummary(clean.windowSeconds, clean.minBurstCount, mult)
}

fun formatLocalizedSegmentMinutes(
    minutes: Int,
    ms: MonitorStrings,
    inheritLabel: String = ms.inheritDefaultSimple,
): String = when (minutes) {
    SEGMENT_INHERIT -> inheritLabel
    SEGMENT_NEVER -> ms.badgeSegNever
    else -> ms.unitMinutes(sanitizeSegmentMinutes(minutes))
}
