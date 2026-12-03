package com.liverec.desktop.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Warning
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.monitor.RoomStatus
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.ui.components.DesktopStatusModel
import com.liverec.desktop.ui.components.DesktopStatusTone

enum class MonitorUiStatus(val label: String) {
    Offline("未开播"),
    Unknown("状态未知"),
    Checking("检测中"),
    Recording("录制中"),
    ReplayBuffering("回放缓冲中"),
    Queued("排队待录制"),
    WatchOnly("仅监听"),
    Backoff("连接重试"),
    Dead("暂不可用"),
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
        MonitorPhase.BACKOFF -> MonitorUiStatus.Backoff
        MonitorPhase.DEAD -> MonitorUiStatus.Dead
    }
}

fun monitorStatusModel(status: MonitorUiStatus, roomStatus: RoomStatus): DesktopStatusModel {
    val detail = listOfNotNull(
        roomStatus.lastError?.takeIf { it.isNotBlank() },
        roomStatus.note?.takeIf { it.isNotBlank() },
        "平台限流".takeIf { roomStatus.rateLimited },
    ).distinct().joinToString("\n").ifEmpty { null }
    val (tone, icon) = when (status) {
        MonitorUiStatus.Offline -> DesktopStatusTone.Neutral to Icons.Default.RemoveCircleOutline
        MonitorUiStatus.Unknown -> DesktopStatusTone.Neutral to DesktopStatusTone.Info.icon
        MonitorUiStatus.Checking -> DesktopStatusTone.Info to Icons.Default.Refresh
        MonitorUiStatus.Recording -> DesktopStatusTone.Critical to Icons.Default.FiberManualRecord
        MonitorUiStatus.ReplayBuffering -> DesktopStatusTone.Info to Icons.Default.History
        MonitorUiStatus.Queued -> DesktopStatusTone.Warning to Icons.Default.Schedule
        MonitorUiStatus.WatchOnly -> DesktopStatusTone.Info to Icons.Default.NotificationsNone
        MonitorUiStatus.Backoff -> DesktopStatusTone.Warning to Icons.Default.Warning
        MonitorUiStatus.Dead -> DesktopStatusTone.Critical to Icons.Default.Error
    }
    return DesktopStatusModel(status.label, tone, icon, detail)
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
internal fun MonitorRowModel.presentedStatus(): DesktopStatusModel {
    val model = monitorStatusModel(uiStatus, roomStatus)
    return when {
        uiStatus == MonitorUiStatus.Recording && !activeRecording ->
            model.copy(label = "准备录制", tone = DesktopStatusTone.Info, icon = Icons.Default.Schedule)
        uiStatus == MonitorUiStatus.ReplayBuffering && !activeReplay ->
            model.copy(label = "准备回放", tone = DesktopStatusTone.Info, icon = Icons.Default.Schedule)
        activeRecording && roomStatus.phase != MonitorPhase.RECORDING ->
            model.copy(detail = model.detail?.let { "上次检测：$it" })
        activeReplay && roomStatus.phase != MonitorPhase.REPLAY_BUFFERING ->
            model.copy(detail = model.detail?.let { "上次检测：$it" })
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
