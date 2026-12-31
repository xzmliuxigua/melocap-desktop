package com.liverec.desktop.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Warning
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.monitor.RoomStatus
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.components.DesktopStatusModel
import com.liverec.desktop.ui.components.DesktopStatusTone
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.MonitorStrings
import com.liverec.desktop.ui.i18n.monitorStringsFor

enum class MonitorUiStatus(val label: String) {
    Offline("未开播"),
    Unknown("状态未知"),
    Checking("检测中"),
    Recording("录制中"),
    ReplayBuffering("回放缓冲中"),
    Queued("排队待录制"),
    WatchOnly("仅监听"),
    Skipped("已跳过本场"),
    Backoff("连接重试"),
    Dead("暂不可用"),
}

fun MonitorUiStatus.localizedLabel(ms: MonitorStrings): String = when (this) {
    MonitorUiStatus.Offline -> ms.statusOffline
    MonitorUiStatus.Unknown -> ms.statusUnknown
    MonitorUiStatus.Checking -> ms.statusChecking
    MonitorUiStatus.Recording -> ms.statusRecording
    MonitorUiStatus.ReplayBuffering -> ms.statusReplayBuffering
    MonitorUiStatus.Queued -> ms.statusQueued
    MonitorUiStatus.WatchOnly -> ms.statusWatchOnly
    MonitorUiStatus.Skipped -> ms.statusSkipped
    MonitorUiStatus.Backoff -> ms.statusBackoff
    MonitorUiStatus.Dead -> ms.statusDead
}

private val QUEUE_FULL_NOTE_REGEX = Regex("""^已开播，但并发额度已满（(.+?)）$""")
private val CONSECUTIVE_FAIL_NOTE_REGEX = Regex("""^连续失败\s*(\d+)\s*次，退避中$""")

/**
 * Localizes known backend status notes while passing unknown upstream diagnostics through unchanged.
 */
internal fun localizeMonitorNote(rawNote: String?, ms: MonitorStrings): String? {
    val note = rawNote?.takeIf { it.isNotBlank() } ?: return null
    if (ms.language == AppLanguage.ZH_CN) return note
    return when (note) {
        "未开播" -> ms.statusOffline
        "已开播（设了只监控，不会自动录）" -> ms.noteWatchOnlyLive
        "已开播，但当前条件不允许录制" -> ms.noteCannotRecord
        "确认是否已下播…" -> ms.noteCheckingOffline
        "已跳过本场，下次开播自动恢复" -> ms.noteSkippedLive
        "平台报告该房间不可用" -> ms.noteRoomUnavailable
        else -> {
            QUEUE_FULL_NOTE_REGEX.matchEntire(note)?.let { match ->
                return ms.noteQueueFull(match.groupValues[1])
            }
            CONSECUTIVE_FAIL_NOTE_REGEX.matchEntire(note)?.let { match ->
                val count = match.groupValues[1].toIntOrNull()
                if (count != null) return ms.noteConsecutiveFailures(count)
            }
            note
        }
    }
}

/**
 * Localizes known quality labels pushed by streaming platforms (`原画`/`蓝光`/`超清`/`高清`/`自动`).
 */
internal fun localizeQualityLabel(rawQuality: String, ms: MonitorStrings): String = when (rawQuality.trim()) {
    "原画" -> ms.qualityLabelSource
    "蓝光" -> ms.qualityLabelBluRay
    "超清" -> ms.qualityLabelUhd
    "高清" -> ms.qualityLabelHd
    "自动" -> ms.qualityLabelAuto
    else -> rawQuality
}

/**
 * Formats check timestamps into compact localized relative text so narrow inspector rows keep full streamer names.
 */
internal fun formatRelativeCheckTime(
    epochMillis: Long,
    ms: MonitorStrings,
    nowMillis: Long = System.currentTimeMillis(),
): String {
    if (epochMillis <= 0L) return "-"
    val diffSeconds = ((nowMillis - epochMillis) / 1000L).coerceAtLeast(0L)
    return when {
        diffSeconds < 10L -> ms.relativeJustNow
        diffSeconds < 60L -> ms.relativeSecondsAgo(diffSeconds.toInt())
        diffSeconds < 3600L -> ms.relativeMinutesAgo((diffSeconds / 60L).toInt())
        diffSeconds < 86400L -> ms.relativeHoursAgo((diffSeconds / 3600L).toInt())
        else -> Format.formatShortDate(epochMillis)
    }
}

fun monitorUiStatus(
    phase: MonitorPhase,
    activeRecording: Boolean,
    roomStatus: RoomStatus,
    activeReplay: Boolean = false,
): MonitorUiStatus {
    if (activeRecording) return MonitorUiStatus.Recording
    if (activeReplay) return MonitorUiStatus.ReplayBuffering
    return when (phase) {
        MonitorPhase.WAITING -> if (roomStatus.note == "未开播") MonitorUiStatus.Offline else MonitorUiStatus.Unknown
        MonitorPhase.CHECKING -> MonitorUiStatus.Checking
        MonitorPhase.RECORDING -> MonitorUiStatus.Recording
        MonitorPhase.REPLAY_BUFFERING -> MonitorUiStatus.ReplayBuffering
        MonitorPhase.QUEUED -> MonitorUiStatus.Queued
        MonitorPhase.WATCH_ONLY -> MonitorUiStatus.WatchOnly
        MonitorPhase.SKIPPED -> MonitorUiStatus.Skipped
        MonitorPhase.BACKOFF -> MonitorUiStatus.Backoff
        MonitorPhase.DEAD -> MonitorUiStatus.Dead
    }
}

fun monitorStatusModel(
    status: MonitorUiStatus,
    roomStatus: RoomStatus,
    ms: MonitorStrings = monitorStringsFor(AppLanguage.ZH_CN),
): DesktopStatusModel {
    val detail = listOfNotNull(
        roomStatus.lastError?.takeIf { it.isNotBlank() },
        localizeMonitorNote(roomStatus.note, ms),
        ms.statusRateLimited.takeIf { roomStatus.rateLimited },
    ).distinct().joinToString("\n").ifEmpty { null }
    val (tone, icon) = when (status) {
        MonitorUiStatus.Offline -> DesktopStatusTone.Neutral to Icons.Default.RemoveCircleOutline
        MonitorUiStatus.Unknown -> DesktopStatusTone.Neutral to DesktopStatusTone.Info.icon
        MonitorUiStatus.Checking -> DesktopStatusTone.Info to Icons.Default.Refresh
        MonitorUiStatus.Recording -> DesktopStatusTone.Critical to Icons.Default.FiberManualRecord
        MonitorUiStatus.ReplayBuffering -> DesktopStatusTone.Info to Icons.Default.History
        MonitorUiStatus.Queued -> DesktopStatusTone.Warning to Icons.Default.Schedule
        MonitorUiStatus.WatchOnly -> DesktopStatusTone.Info to Icons.Default.NotificationsNone
        MonitorUiStatus.Skipped -> DesktopStatusTone.Neutral to Icons.Default.SkipNext
        MonitorUiStatus.Backoff -> DesktopStatusTone.Warning to Icons.Default.Warning
        MonitorUiStatus.Dead -> DesktopStatusTone.Critical to Icons.Default.Error
    }
    return DesktopStatusModel(status.localizedLabel(ms), tone, icon, detail)
}

data class MonitorRowModel(
    val streamer: Streamer,
    val roomStatus: RoomStatus,
    val uiStatus: MonitorUiStatus,
    val activeRecording: Boolean,
    val searchableText: String,
    val activeReplay: Boolean = false,
)

// The engine reserves a recording or replay slot before the controller publishes a session.
internal fun MonitorRowModel.presentedStatus(
    ms: MonitorStrings = monitorStringsFor(AppLanguage.ZH_CN),
): DesktopStatusModel {
    val model = monitorStatusModel(uiStatus, roomStatus, ms)
    return when {
        uiStatus == MonitorUiStatus.Recording && !activeRecording ->
            model.copy(label = ms.statusPreparingRecord, tone = DesktopStatusTone.Info, icon = Icons.Default.Schedule)
        uiStatus == MonitorUiStatus.ReplayBuffering && !activeReplay ->
            model.copy(label = ms.statusPreparingReplay, tone = DesktopStatusTone.Info, icon = Icons.Default.Schedule)
        activeRecording && roomStatus.phase != MonitorPhase.RECORDING ->
            model.copy(detail = model.detail?.let { ms.lastCheckPrefix(it) })
        activeReplay && roomStatus.phase != MonitorPhase.REPLAY_BUFFERING ->
            model.copy(detail = model.detail?.let { ms.lastCheckPrefix(it) })
        else -> model
    }
}

internal val Streamer.legacyMonitorSessionKey: String get() = "${platform.name}:$roomId"

internal fun monitorDirectoryTextByStreamerId(
    streamers: List<Streamer>,
    directory: Map<String, RoomDirectory.Entry>,
    nowMillis: Long,
): Map<String, String> = streamers.mapNotNull { streamer ->
    val entry = directory[streamer.sessionKey]?.takeUnless { it.isStale(nowMillis) } ?: return@mapNotNull null
    streamer.id to listOfNotNull(entry.title, entry.anchorName).joinToString("\n")
}.toMap()

fun stableMonitorRows(
    streamers: List<Streamer>,
    statuses: Map<String, RoomStatus>,
    activeSessionKeys: Set<String>,
    directoryTextByStreamerId: Map<String, String> = emptyMap(),
    activeReplayKeys: Set<String> = emptySet(),
): List<MonitorRowModel> = streamers.map { streamer ->
    val status = statuses[streamer.id] ?: RoomStatus(streamer.id)
    val active = streamer.sessionKey in activeSessionKeys || streamer.legacyMonitorSessionKey in activeSessionKeys
    val replay = streamer.sessionKey in activeReplayKeys || streamer.legacyMonitorSessionKey in activeReplayKeys
    MonitorRowModel(
        streamer = streamer,
        roomStatus = status,
        uiStatus = monitorUiStatus(status.phase, active, status, replay),
        activeRecording = active,
        searchableText = listOfNotNull(streamer.displayName, streamer.roomId, directoryTextByStreamerId[streamer.id]).joinToString("\n"),
        activeReplay = replay,
    )
}

fun filterMonitorRows(
    rows: List<MonitorRowModel>,
    query: String,
    platform: PlatformId?,
    status: MonitorUiStatus?,
): List<MonitorRowModel> {
    val keyword = query.trim()
    return rows.filter { row ->
        (platform == null || row.streamer.platform == platform) &&
            (status == null || row.uiStatus == status) &&
            (keyword.isEmpty() || row.searchableText.contains(keyword, ignoreCase = true))
    }
}
