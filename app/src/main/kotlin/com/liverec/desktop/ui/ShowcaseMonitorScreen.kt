package com.liverec.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.HotkeyStatus
import com.liverec.desktop.data.LiveTriggerMode
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.monitor.RoomStatus
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecorderStats
import com.liverec.desktop.recorder.RecordingSession
import com.liverec.desktop.ui.components.DesktopPrimaryButton
import com.liverec.desktop.ui.components.rememberRecordingPulseAllowed
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.screens.MonitorRoomAction
import com.liverec.desktop.ui.screens.MonitorWorkbench
import com.liverec.desktop.ui.screens.MediaViewMode
import com.liverec.desktop.ui.theme.AppleColors
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.UUID

private data class ShowcaseRoom(
    val id: String,
    val streamer: Streamer,
    val status: MonitorPhase,
    val title: String,
    val avatar: String,
    val live: Boolean = true,
)

private val showcaseRoomSeeds = listOf(
    ShowcaseRoom("showcase-bili", Streamer("showcase-bili", PlatformId.BILIBILI, "21452505", "21452505", "晚安星野", enabled = false, liveMode = LiveTriggerMode.FULL_RECORD), MonitorPhase.RECORDING, "午后高能对局 · 原画录制中", "星"),
    ShowcaseRoom("showcase-douyin", Streamer("showcase-douyin", PlatformId.DOUYIN, "88401293", "88401293", "林间小鹿鹿", enabled = false, liveMode = LiveTriggerMode.INSTANT_REPLAY), MonitorPhase.REPLAY_BUFFERING, "深夜电台 · 即时回放缓冲", "鹿"),
    ShowcaseRoom("showcase-huya", Streamer("showcase-huya", PlatformId.HUYA, "991234", "991234", "南风知意", enabled = false, liveMode = LiveTriggerMode.WATCH_ONLY), MonitorPhase.WATCH_ONLY, "春日歌单 · 只检测不录制", "风"),
    ShowcaseRoom("showcase-kuaishou", Streamer("showcase-kuaishou", PlatformId.KUAISHOU, "ks778899", "ks778899", "北巷听雨", enabled = false, liveMode = LiveTriggerMode.FULL_RECORD), MonitorPhase.BACKOFF, "连接抖动 · 稍后自动重试", "雨", live = false),
)

@Composable
internal fun ShowcaseMonitorScreen(
    onRequestPlay: ((com.liverec.desktop.ui.player.PlaybackRequest) -> Unit)?,
    hotkeyStatusFlow: StateFlow<HotkeyStatus>?,
    viewState: androidx.compose.runtime.MutableState<MediaViewMode>,
) {
    val strings = LocalAppStrings.current.monitor
    var rooms by remember { mutableStateOf(showcaseRoomSeeds) }
    var recordingIds by remember { mutableStateOf(setOf("showcase-bili")) }
    var replayIds by remember { mutableStateOf(setOf("showcase-douyin")) }
    var attentionById by remember { mutableStateOf(mapOf("showcase-kuaishou" to MonitorPhase.BACKOFF)) }
    var scheduling by remember { mutableStateOf(false) }
    var showAddDialog by remember { mutableStateOf(false) }
    var roomToEdit by remember { mutableStateOf<ShowcaseRoom?>(null) }
    var nextSample by remember { mutableIntStateOf(1) }

    val now = remember { System.currentTimeMillis() }
    val demoStreamers = remember(rooms) { rooms.map { it.streamer } }
    val directory = remember(rooms) {
        rooms.associate { room ->
            room.streamer.sessionKey to RoomDirectory.Entry(
                title = room.title,
                anchorName = room.streamer.displayName,
                fetchedAtMillis = now,
                fromNetwork = false,
            )
        }
    }
    val statuses = remember(rooms, attentionById, recordingIds, replayIds) {
        rooms.associate { room ->
            val phase = attentionById[room.id] ?: when {
                room.id in recordingIds -> MonitorPhase.RECORDING
                room.id in replayIds -> MonitorPhase.REPLAY_BUFFERING
                room.live -> MonitorPhase.WATCH_ONLY
                else -> room.status
            }
            val note = when {
                phase == MonitorPhase.RECORDING -> "正在录制"
                phase == MonitorPhase.REPLAY_BUFFERING -> "即时回放缓存已就绪"
                phase == MonitorPhase.WATCH_ONLY -> "直播中 · 仅检测提醒"
                else -> "等待开播"
            }
            val status = if (phase == MonitorPhase.BACKOFF) {
                RoomStatus(
                    streamerId = room.id,
                    phase = phase,
                    consecutiveFailures = 2,
                    lastError = "示例连接抖动，稍后重新检测",
                    lastCheckAtMillis = now - 4_500L,
                    nextCheckAtMillis = now + 24_000L,
                )
            } else {
                RoomStatus(
                    streamerId = room.id,
                    phase = phase,
                    note = note,
                    lastCheckAtMillis = now - 3_000L,
                )
            }
            room.id to status
        }
    }
    val activeSessions = remember(recordingIds, rooms, now) {
        rooms.filter { it.id in recordingIds }.map { room ->
            val sessionDir = ShowcaseWorkspace.portraitSession()
            RecordingSession(
                key = room.streamer.sessionKey,
                platform = room.streamer.platform,
                roomInput = room.streamer.roomInput,
                roomId = room.streamer.roomId,
                streamerId = room.streamer.id,
                displayName = room.streamer.displayName,
                phase = Phase.RECORDING,
                sessionDir = sessionDir,
                title = room.title,
                anchorName = room.streamer.displayName,
                qualityLabel = "原画",
                startedAtMillis = now - 3_620_000L,
                stats = RecorderStats(
                    running = true,
                    startedAtMillis = now - 3_620_000L,
                    firstTagAtMillis = now - 3_610_000L,
                    outputDurationMillis = 3_610_000L,
                    bytesTotal = 2_415_919_872L,
                    segmentsOpened = 3,
                    segmentsFinished = 2,
                    kbps = 6_240,
                ),
            )
        }
    }

    MonitorWorkbench(
        streamers = demoStreamers,
        statuses = statuses,
        activeSessions = activeSessions,
        directory = directory,
        config = MonitorConfig(monitoringEnabled = false),
        isMonitoring = scheduling,
        allowRecordingPulse = rememberRecordingPulseAllowed(),
        onAdd = { showAddDialog = true },
        onBatchCheck = { attentionById = emptyMap() },
        onManualRecord = { recordingIds = recordingIds + "showcase-huya" },
        onSniffer = {},
        onToggleScheduling = { scheduling = !scheduling },
        onRoomAction = { streamer, action ->
            when (action) {
                MonitorRoomAction.Start -> {
                    recordingIds = recordingIds + streamer.id
                    replayIds = replayIds - streamer.id
                    attentionById = attentionById - streamer.id
                }
                MonitorRoomAction.Stop -> recordingIds = recordingIds - streamer.id
                MonitorRoomAction.SkipLive -> {
                    recordingIds = recordingIds - streamer.id
                    replayIds = replayIds - streamer.id
                    attentionById = attentionById - streamer.id
                }
                MonitorRoomAction.CancelSkip -> attentionById = attentionById - streamer.id
                MonitorRoomAction.StartReplay, MonitorRoomAction.SetModeReplay -> {
                    replayIds = replayIds + streamer.id
                    recordingIds = recordingIds - streamer.id
                    attentionById = attentionById - streamer.id
                }
                MonitorRoomAction.StopReplay -> replayIds = replayIds - streamer.id
                MonitorRoomAction.Pause -> replayIds = replayIds - streamer.id
                MonitorRoomAction.Resume -> attentionById = attentionById - streamer.id
                MonitorRoomAction.Check -> attentionById = attentionById - streamer.id
                MonitorRoomAction.Mark, MonitorRoomAction.SplitSegment -> Unit
                MonitorRoomAction.Remove -> rooms = rooms.filterNot { it.id == streamer.id }
                MonitorRoomAction.Edit -> roomToEdit = rooms.firstOrNull { it.id == streamer.id }
                MonitorRoomAction.OpenLibrary -> onNavRequested?.invoke(NavItem.LIBRARY)
                MonitorRoomAction.OpenSavedReplay -> onRequestPlay?.invoke(
                    com.liverec.desktop.ui.player.PlaybackRequest(
                        files = listOf(ShowcaseWorkspace.videoSource("ridge-broll.mp4")),
                        sessionDir = ShowcaseWorkspace.landscapeSession(),
                        title = "山海之间 · 周末旅行手记",
                        subtitle = "示例录像 · 预览播放",
                    ),
                )
                else -> Unit
            }
        },
        onOpenSettings = { onNavRequested?.invoke(NavItem.SETTINGS) },
        onAddMarker = {},
        onRenameMarker = { _, _, _ -> },
        onRemoveMarker = { _, _ -> },
        onSplitSegment = {},
        hotkeyStatus = hotkeyStatusFlow?.value,
        onReplayTargetSelected = {},
        onReorderStreamers = { order ->
            rooms = order.mapNotNull { id -> rooms.firstOrNull { it.id == id } } + rooms.filter { room -> order.none { it == room.id } }
        },
        viewState = viewState,
    )

    ShowcaseRoomEditor(
        title = if (roomToEdit == null) "添加示例主播" else "编辑示例主播",
        initialName = roomToEdit?.streamer?.displayName.orEmpty(),
        onDismiss = { showAddDialog = false; roomToEdit = null },
        onConfirm = { name ->
            if (roomToEdit != null) {
                val room = roomToEdit!!
                rooms = rooms.map { if (it.id == room.id) it.copy(streamer = it.streamer.copy(displayName = name)) else it }
            } else {
                val id = "showcase-custom-${nextSample++}"
                val roomId = "PREVIEW-${nextSample.toString().padStart(2, '0')}"
                val streamer = Streamer(
                    id = id,
                    platform = PlatformId.BILIBILI,
                    roomInput = roomId,
                    roomId = roomId,
                    displayName = name,
                    enabled = false,
                    liveMode = LiveTriggerMode.WATCH_ONLY,
                )
                rooms = rooms + ShowcaseRoom(id, streamer, MonitorPhase.WATCH_ONLY, "新增示例直播间", name.take(1))
            }
            showAddDialog = false
            roomToEdit = null
        },
        visible = showAddDialog || roomToEdit != null,
    )
}

@Composable
private fun ShowcaseRoomEditor(
    title: String,
    initialName: String,
    visible: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    if (!visible) return
    var name by remember(visible, initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("在预览中试试添加和编辑主播。不会访问直播平台。", color = AppleColors.LabelSecondary, fontSize = 13.sp)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("主播名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name.ifBlank { "我的示例主播" }) }, enabled = name.isNotBlank()) {
                Text("保存到预览")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        containerColor = AppleColors.CardBackground,
    )
}
