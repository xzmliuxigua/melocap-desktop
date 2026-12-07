package com.liverec.desktop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.liverec.desktop.data.LiveTriggerMode
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.ReplayBufferStorageMode
import com.liverec.desktop.data.SWITCH_OFF
import com.liverec.desktop.data.SessionMarker
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.data.effectiveReplayDurationSeconds
import com.liverec.desktop.data.formatReplayDurationLabel
import com.liverec.desktop.data.formatReplaySurgeParamsSummary
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecordingSession
import com.liverec.desktop.replay.ReplayPhase
import com.liverec.desktop.replay.ReplaySession
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.DesktopStatusBadge
import com.liverec.desktop.ui.components.DesktopTonalButton
import com.liverec.desktop.ui.components.LocalModalBlurTracker
import com.liverec.desktop.ui.components.PlatformBadge
import com.liverec.desktop.ui.components.ReplayBufferProgress
import com.liverec.desktop.ui.components.ReplaySaveButton
import com.liverec.desktop.ui.components.ReplayStatusBadge
import com.liverec.desktop.ui.components.StatusBadgePill
import com.liverec.desktop.ui.components.StreamerAvatar
import com.liverec.desktop.ui.components.WindowDragHandleArea
import com.liverec.desktop.ui.components.appleCardSurface
import com.liverec.desktop.ui.components.canSaveFromUi
import com.liverec.desktop.ui.components.desktopSmoothWheelScroll
import com.liverec.desktop.ui.components.replayBufferedDurationLabel
import com.liverec.desktop.ui.components.replayStopTooltip
import com.liverec.desktop.ui.roomLabelsOf
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle

internal val monitorAttentionStatuses = setOf(
    MonitorUiStatus.Backoff, MonitorUiStatus.Dead, MonitorUiStatus.Queued, MonitorUiStatus.WatchOnly,
)

@Composable
internal fun MonitorContextPanel(
    rows: List<MonitorRowModel>,
    attention: List<MonitorRowModel>,
    config: MonitorConfig,
    onRoomAction: (Streamer, MonitorRoomAction) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    isMonitoring: Boolean = true,
    onToggleScheduling: (() -> Unit)? = null,
    activeSessions: List<RecordingSession> = emptyList(),
    onAddMarker: (RecordingSession) -> Unit = {},
    onRenameMarker: (RecordingSession, String, String) -> Unit = { _, _, _ -> },
    onRemoveMarker: (RecordingSession, String) -> Unit = { _, _ -> },
) {
    val recent = remember(rows) {
        rows.filter { it.roomStatus.lastCheckAtMillis > 0 }.sortedByDescending { it.roomStatus.lastCheckAtMillis }.take(5)
    }
    val recordingSessions = remember(activeSessions) {
        activeSessions.filter { it.phase == Phase.RECORDING }
    }
    val subCardShape = RoundedCornerShape(10.dp)
    val contextListState = rememberLazyListState()
    LazyColumn(
        state = contextListState,
        modifier = modifier.desktopSmoothWheelScroll(contextListState).testTag("monitor-context"),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (onToggleScheduling != null) {
            item {
                WindowDragHandleArea(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PanelTitle("检视器")
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (isMonitoring) AppleColors.SystemGreen.copy(alpha = 0.14f) else AppleColors.SurfaceElevated)
                                .border(0.6.dp, if (isMonitoring) AppleColors.SystemGreen.copy(alpha = 0.35f) else AppleColors.HairlineBorder, CircleShape)
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (isMonitoring) AppleColors.SystemGreen else AppleColors.LabelTertiary),
                            )
                            Text(
                                text = if (isMonitoring) "自动调度中" else "调度已暂停",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (isMonitoring) AppleColors.SuccessText else AppleColors.LabelSecondary,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.7f), thickness = 0.6.dp)
            }
        }
        if (recordingSessions.isNotEmpty()) {
            item { PanelSectionLabel("正在录制 · 直播打点") }
            items(recordingSessions, key = { "live-marker:${it.recordingId}" }) { recSession ->
                val recentMarkers = remember(recSession.markers) {
                    recSession.markers.sortedByDescending { it.createdAtMillis }.take(4)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .appleCardSurface(subCardShape)
                        .padding(11.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = recSession.label,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppleColors.LabelPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${Format.formatClock(recSession.stats.markerPositionMillis)} · ${recSession.markers.size} 个标签",
                                fontSize = 11.sp,
                                color = AppleColors.LabelSecondary,
                                style = TabularNumberStyle,
                            )
                        }
                        AppTooltip("一键在当前录制进度打点标记") {
                            DesktopTonalButton(
                                onClick = { onAddMarker(recSession) },
                                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                                modifier = Modifier.height(28.dp).testTag("context-mark:${recSession.key}"),
                            ) {
                                Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(14.dp), tint = AppleColors.Accent)
                                Spacer(Modifier.width(4.dp))
                                Text("打点", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = AppleColors.Accent, maxLines = 1)
                            }
                        }
                    }
                    if (recentMarkers.isNotEmpty()) {
                        HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.6f), thickness = 0.6.dp)
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            recentMarkers.forEach { marker ->
                                key(marker.id) {
                                    LiveMarkerListRow(
                                        marker = marker,
                                        onRename = { newLabel -> onRenameMarker(recSession, marker.id, newLabel) },
                                        onRemove = { onRemoveMarker(recSession, marker.id) },
                                    )
                                }
                            }
                            if (recSession.markers.size > recentMarkers.size) {
                                Text(
                                    text = "共 ${recSession.markers.size} 个标签 · 点开主播卡片查看全部",
                                    fontSize = 10.5.sp,
                                    style = TabularNumberStyle,
                                    color = AppleColors.LabelTertiary,
                                )
                            }
                        }
                    }
                }
            }
            item {
                HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.7f), thickness = 0.6.dp)
            }
        }
        item { PanelSectionLabel("需要关注") }
        if (attention.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(subCardShape)
                        .background(AppleColors.SurfaceElevated.copy(alpha = 0.48f))
                        .border(0.6.dp, AppleColors.HairlineBorder, subCardShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    PanelText("当前没有待处理异常")
                }
            }
        }
        items(attention, key = { "attention:${it.streamer.id}" }) { row ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .appleCardSurface(subCardShape)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(row.streamer.label, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = AppleColors.LabelPrimary)
                RoomPlatform(row.streamer)
                DesktopStatusBadge(row.presentedStatus())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MonitorButton("重新检测", { onRoomAction(row.streamer, MonitorRoomAction.Check) },
                        Modifier.testTag("monitor-retry:${row.streamer.id}"), tonal = true)
                    if (row.uiStatus == MonitorUiStatus.WatchOnly) {
                        MonitorButton("立即录制", { onRoomAction(row.streamer, MonitorRoomAction.Start) },
                            Modifier.testTag("monitor-start:${row.streamer.id}"), tonal = true)
                    }
                }
            }
        }
        item {
            HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.7f), thickness = 0.6.dp)
            Spacer(Modifier.height(10.dp))
            PanelSectionLabel("最近检测")
            if (recent.isEmpty()) {
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(subCardShape)
                        .background(AppleColors.SurfaceElevated.copy(alpha = 0.48f))
                        .border(0.6.dp, AppleColors.HairlineBorder, subCardShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    PanelText("检测开始后显示记录")
                }
            }
        }
        items(recent, key = { "recent:${it.streamer.id}" }) { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(subCardShape)
                    .background(AppleColors.SurfaceElevated.copy(alpha = 0.36f))
                    .border(0.5.dp, AppleColors.HairlineBorder.copy(alpha = 0.65f), subCardShape)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = row.streamer.label,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = AppleColors.LabelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                PanelText(Format.formatTimestamp(row.roomStatus.lastCheckAtMillis))
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.7f), thickness = 0.6.dp)
                PanelSectionLabel("全局默认")
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .appleCardSurface(subCardShape)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PanelText("礼物：${if (config.recordDanmakuGift) "≥ ${config.minGiftPriceRmb} 元" else "关闭"}\n" +
                        "醒目留言：${if (config.recordDanmakuSuperChat) "开启" else "关闭"}\n单主播设置可覆盖全局")
                    MonitorButton("录制与弹幕设置", onOpenSettings, tonal = true)
                }
            }
        }
    }
}

@Composable
internal fun MonitorRoomDetail(
    row: MonitorRowModel,
    directory: Map<String, RoomDirectory.Entry>,
    session: RecordingSession?,
    onAction: (MonitorRoomAction) -> Unit,
    onClose: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onAddMarker: ((RecordingSession) -> Unit)? = null,
    onRenameMarker: ((RecordingSession, String, String) -> Unit)? = null,
    onRemoveMarker: ((RecordingSession, String) -> Unit)? = null,
    config: MonitorConfig = MonitorConfig(),
    replaySession: ReplaySession? = null,
    isHotkeyTarget: Boolean = false,
    hotkeyLabel: String? = null,
    isReplayPinned: Boolean = false,
    allowReplayPulse: Boolean = true,
) {
    val streamer = row.streamer
    val name = roomLabelsOf(streamer.platform.key, streamer.roomId, streamer.recordName, directory).main
    val entry = directory[streamer.sessionKey]
    val telemetry = monitorTelemetry(session)
    val detailScrollState = rememberScrollState()
    Column(modifier.testTag("monitor-detail")) {
        if (onClose != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PanelTitle("主播检视")
                MonitorButton("关闭详情", onClose, ghost = true)
            }
            HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.7f), thickness = 0.6.dp)
        }
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(detailScrollState)
                .desktopSmoothWheelScroll(detailScrollState, pass = PointerEventPass.Main)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val avatar = entry?.avatarUrl?.takeIf { it.isNotBlank() && !entry.isStale(System.currentTimeMillis()) }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StreamerAvatar(
                    name = name,
                    size = 44.dp,
                    platformKey = streamer.platform.key,
                    roomId = streamer.roomId,
                    avatarUrl = avatar,
                    shape = RoundedCornerShape(13.dp),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = AppleColors.LabelPrimary)
                    RoomPlatform(streamer)
                }
            }
            val presented = row.presentedStatus()
            val insetShape = RoundedCornerShape(12.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(insetShape)
                    .background(AppleColors.CardBackground)
                    .border(0.8.dp, AppleColors.HairlineBorder, insetShape)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (replaySession == null || session != null) {
                    DesktopStatusBadge(if (presented.detail == presented.label) presented.copy(detail = null) else presented)
                }
                if (replaySession != null) {
                    MonitorReplayControls(
                        replaySession = replaySession,
                        liveMode = streamer.liveMode,
                        hotkeyLabel = hotkeyLabel?.takeIf { isHotkeyTarget && it.isNotBlank() },
                        isReplayPinned = isReplayPinned,
                        allowReplayPulse = allowReplayPulse,
                        onAction = onAction,
                    )
                }
                (entry?.anchorName ?: replaySession?.anchorName)?.takeIf { it.isNotBlank() && it != name }?.let { PanelText("主播：$it") }
                (entry?.title ?: replaySession?.title)?.takeIf { it.isNotBlank() && it != name }?.let { PanelText("直播标题：$it") }
                telemetry.connectionMessage?.let { PanelText(it) }
                val metrics = listOfNotNull(
                    telemetry.duration?.let { "已录时长：$it" },
                    telemetry.bitrate?.let { "码率：$it" },
                    telemetry.size?.let { "本场写入：$it" },
                    session?.qualityLabel?.takeIf { it.isNotBlank() }?.let { "画质：$it" },
                )
                if (metrics.isNotEmpty()) {
                    HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.6f), thickness = 0.6.dp)
                    PanelSectionLabel("本场录制")
                    metrics.forEach { MonitorMetric(it) }
                }
                row.roomStatus.lastCheckAtMillis.takeIf { it > 0 }?.let { PanelText("最近检测：${Format.formatTimestamp(it)}") }
            }
            if (session != null && (session.phase == Phase.RECORDING || session.markers.isNotEmpty())) {
                HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.6f), thickness = 0.6.dp)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PanelSectionLabel("直播打点标签")
                    Text(
                        text = "${session.markers.size} 个",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = TabularNumberStyle,
                        color = if (session.markers.isNotEmpty()) AppleColors.Accent else AppleColors.LabelTertiary,
                    )
                }
                if (session.phase == Phase.RECORDING && onAddMarker != null) {
                    AppTooltip("立即在当前录制进度添加时间点标记") {
                        DesktopTonalButton(
                            onClick = { onAddMarker(session) },
                            modifier = Modifier.fillMaxWidth().testTag("monitor-detail-mark:${streamer.id}"),
                        ) {
                            Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(15.dp), tint = AppleColors.Accent)
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = "打点记标签 · ${Format.formatClock(session.stats.markerPositionMillis)}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = TabularNumberStyle,
                                color = AppleColors.Accent,
                                maxLines = 1,
                            )
                        }
                    }
                }
                if (session.markers.isNotEmpty()) {
                    val editingAllowed = session.phase == Phase.RECORDING
                    val orderedMarkers = remember(session.markers) {
                        session.markers.sortedByDescending { it.createdAtMillis }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(insetShape)
                            .background(AppleColors.CardBackground)
                            .border(0.8.dp, AppleColors.HairlineBorder, insetShape)
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        orderedMarkers.forEach { marker ->
                            key(session.recordingId, marker.id) {
                                LiveMarkerListRow(
                                    marker = marker,
                                    onRename = onRenameMarker?.takeIf { editingAllowed }?.let { rename ->
                                        { newLabel -> rename(session, marker.id, newLabel) }
                                    },
                                    onRemove = onRemoveMarker?.takeIf { editingAllowed }?.let { remove ->
                                        { remove(session, marker.id) }
                                    },
                                )
                            }
                        }
                    }
                } else {
                    PanelText("点击上方「打点记标签」可快速记下精彩时刻，稍后在媒体库直接跳转播放。")
                }
            }
            HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.6f), thickness = 0.6.dp)
            PanelSectionLabel("单主播策略")
            val liveMode = streamer.liveMode
            val strategy = if (liveMode == LiveTriggerMode.INSTANT_REPLAY) {
                val seconds = effectiveReplayDurationSeconds(streamer.replayDurationSeconds, config.replayDurationSeconds)
                "${liveMode.displayName} · 最近 ${formatReplayDurationLabel(seconds)}"
            } else liveMode.displayName
            PanelText("开播策略：$strategy")
            if (liveMode == LiveTriggerMode.INSTANT_REPLAY) {
                val autoEnabled = streamer.effectiveReplayAutoSaveOnSurge(config.replayAutoSaveOnDanmakuSurge)
                val surgeSummary = if (!autoEnabled) {
                    if (streamer.replayAutoSaveOnSurge == SWITCH_OFF) "本房间已关闭自动抓拍" else "自动抓拍已关闭（跟随全局）"
                } else {
                    val effectiveParams = streamer.effectiveReplaySurgeParams(config.effectiveReplaySurgeParams())
                    val prefix = if (streamer.replaySurgeCustomEnabled) "本房独立" else "跟随全局"
                    "$prefix（${formatReplaySurgeParamsSummary(effectiveParams)}）"
                }
                PanelText("触发灵敏度：$surgeSummary")
            }
            val tileShape = RoundedCornerShape(10.dp)
            compactDisplayBadgesOf(streamer, includeLiveMode = false).chunked(2).forEach { badgeRow ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    badgeRow.forEach { badge ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(tileShape)
                                .background(if (badge.active) AppleColors.AccentSoft else AppleColors.CardBackground)
                                .border(
                                    0.6.dp,
                                    if (badge.active) AppleColors.Accent.copy(alpha = 0.30f) else AppleColors.HairlineBorder,
                                    tileShape,
                                )
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = badge.text,
                                fontSize = 11.5.sp,
                                style = TabularNumberStyle,
                                fontWeight = if (badge.active) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (badge.active) AppleColors.Accent else AppleColors.LabelSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (badgeRow.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.6f), thickness = 0.6.dp)
            PanelSectionLabel("快捷操作")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    row.activeRecording -> MonitorButton(
                        "停止录制", { onAction(MonitorRoomAction.Stop) }, Modifier.weight(1f), danger = true, tonal = true,
                    )
                    replaySession == null && row.uiStatus == MonitorUiStatus.ReplayBuffering -> MonitorButton(
                        "停止回放缓冲", { onAction(MonitorRoomAction.StopReplay) }, Modifier.weight(1f),
                    )
                    replaySession == null -> MonitorButton(
                        "立即录制", { onAction(MonitorRoomAction.Start) }, Modifier.weight(1f), tonal = true,
                    )
                }
                MonitorButton(
                    label = "立即检测开播",
                    onClick = { onAction(MonitorRoomAction.Check) },
                    modifier = Modifier.weight(1f),
                )
            }
            if (row.canStartReplay(replaySession)) {
                MonitorButton(MonitorRoomAction.StartReplay.label, { onAction(MonitorRoomAction.StartReplay) }, Modifier.fillMaxWidth())
            }
            if (replaySession == null && isReplayPinned) {
                MonitorButton("取消钉选热键目标", { onAction(MonitorRoomAction.ToggleReplayPin) }, Modifier.fillMaxWidth())
            }

            val groupShape = RoundedCornerShape(10.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(groupShape)
                    .background(AppleColors.CardBackground)
                    .border(0.8.dp, AppleColors.HairlineBorder, groupShape),
            ) {
                monitorLiveModeActions(streamer).forEach { action ->
                    InspectorActionRow(
                        icon = when (action) {
                            MonitorRoomAction.Pause -> Icons.Default.Notifications
                            MonitorRoomAction.SetModeReplay -> Icons.Default.History
                            else -> Icons.Default.PlayCircleOutline
                        },
                        label = if (action == MonitorRoomAction.Pause) "设为「仅检测提醒」" else action.label,
                        onClick = { onAction(action) },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 10.dp),
                        color = AppleColors.HairlineBorder.copy(alpha = 0.65f),
                        thickness = 0.6.dp,
                    )
                }
                InspectorActionRow(
                    icon = Icons.Default.Tune,
                    label = MonitorRoomAction.Edit.label,
                    onClick = { onAction(MonitorRoomAction.Edit) },
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    color = AppleColors.HairlineBorder.copy(alpha = 0.65f),
                    thickness = 0.6.dp,
                )
                InspectorActionRow(
                    icon = Icons.AutoMirrored.Filled.OpenInNew,
                    label = MonitorRoomAction.Open.label,
                    onClick = { onAction(MonitorRoomAction.Open) },
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    color = AppleColors.HairlineBorder.copy(alpha = 0.65f),
                    thickness = 0.6.dp,
                )
                InspectorActionRow(
                    icon = Icons.Default.ContentCopy,
                    label = MonitorRoomAction.Copy.label,
                    onClick = { onAction(MonitorRoomAction.Copy) },
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(groupShape)
                    .background(AppleColors.CardBackground)
                    .border(0.8.dp, AppleColors.HairlineBorder, groupShape),
            ) {
                InspectorActionRow(
                    icon = Icons.Default.DeleteOutline,
                    label = MonitorRoomAction.Remove.label,
                    tint = AppleColors.DangerText,
                    onClick = { onAction(MonitorRoomAction.Remove) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MonitorReplayControls(
    replaySession: ReplaySession,
    liveMode: LiveTriggerMode,
    hotkeyLabel: String?,
    isReplayPinned: Boolean,
    allowReplayPulse: Boolean,
    onAction: (MonitorRoomAction) -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PanelSectionLabel("即时回放")
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ReplayStatusBadge(replaySession, allowReplayPulse)
            if (replaySession.surgeCapturing) {
                val badgeText = if (replaySession.surgeCaptureExtended) {
                    "智能延展中 +${replaySession.surgeCaptureElapsedSeconds}s"
                } else {
                    "高能续录中 +${replaySession.surgeCaptureElapsedSeconds}s"
                }
                val badgeColor = if (replaySession.surgeCaptureExtended) {
                    StatusColors.Recording
                } else {
                    StatusColors.Queued
                }
                StatusBadgePill(
                    text = badgeText,
                    color = badgeColor,
                    isPulsing = allowReplayPulse,
                    modifier = Modifier.testTag("replay-surge-capturing-badge"),
                )
            }
            if (replaySession.manualCapturing) {
                val targetSeconds = replaySession.manualCaptureTargetSeconds
                val badgeText = if (targetSeconds > 0) {
                    "前瞻续录中 +${replaySession.manualCaptureElapsedSeconds}s / ${targetSeconds}s"
                } else {
                    "前瞻续录中 +${replaySession.manualCaptureElapsedSeconds}s"
                }
                StatusBadgePill(
                    text = badgeText,
                    color = StatusColors.Live,
                    isPulsing = allowReplayPulse,
                    modifier = Modifier.testTag("replay-manual-capturing-badge"),
                )
            }
        }
        MonitorMetric("已缓冲 ${replayBufferedDurationLabel(replaySession)}")
        ReplayBufferProgress(replaySession)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                PanelText(if (replaySession.storageMode == ReplayBufferStorageMode.RAM) "内存占用" else "缓存占用")
                MonitorMetric(Format.formatBytes(replaySession.bufferBytes))
            }
            Column(Modifier.weight(1f)) {
                PanelText("实时码率")
                MonitorMetric(Format.formatBitrate(replaySession.kbps * 1_000L))
            }
        }
        if (replaySession.ramSpilledToDisk) {
            Text(
                text = "内存接近本机安全上限，部分画面已自动回落磁盘保护",
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = AppleColors.WarningText,
                modifier = Modifier.fillMaxWidth().testTag("monitor-replay-ram-spilled-notice"),
            )
        }
        PanelText("已缓冲弹幕 ${replaySession.danmakuBufferedCount} 条")
        replaySession.message?.takeIf { it.isNotBlank() }?.let { PanelText(it) }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ReplaySaveButton(
                replaySession = replaySession,
                hotkeyLabel = hotkeyLabel,
                label = monitorActionLabel(MonitorRoomAction.SaveReplay, replaySession, isReplayPinned),
                onClick = { onAction(MonitorRoomAction.SaveReplay) },
                modifier = Modifier.fillMaxWidth(),
            )
            AppTooltip("保留前面铺垫并继续往后录完整反应") {
                DesktopSecondaryButton(
                    onClick = { onAction(MonitorRoomAction.ForwardCaptureReplay) },
                    enabled = canForwardCaptureReplay(replaySession),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier.fillMaxWidth().testTag("monitor-replay-forward-capture"),
                ) {
                    Text(
                        text = "抓拍前瞻",
                        style = TabularNumberStyle,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        hotkeyLabel?.let { PanelText("全局热键：$it") }
        if (replaySession.phase != ReplayPhase.STOPPING) {
            AppTooltip(replayStopTooltip(replaySession, liveMode)) {
                MonitorButton(MonitorRoomAction.StopReplay.label, { onAction(MonitorRoomAction.StopReplay) }, Modifier.fillMaxWidth())
            }
        }
        if (replaySession.phase == ReplayPhase.BUFFERING || isReplayPinned) {
            AppTooltip(if (isReplayPinned) "点击取消钉选" else "多路缓冲时，全局热键优先保存该主播的回放") {
                MonitorButton(
                    label = if (isReplayPinned) "已钉选为热键目标" else "钉选为全局热键目标",
                    onClick = { onAction(MonitorRoomAction.ToggleReplayPin) },
                    modifier = Modifier.fillMaxWidth(),
                    tonal = isReplayPinned,
                )
            }
        }
        if (replaySession.lastSavedFile != null) {
            MonitorButton(
                MonitorRoomAction.OpenSavedReplay.label,
                { onAction(MonitorRoomAction.OpenSavedReplay) },
                Modifier.fillMaxWidth(),
                ghost = true,
            )
            MonitorButton(
                MonitorRoomAction.OpenLibrary.label,
                { onAction(MonitorRoomAction.OpenLibrary) },
                Modifier.fillMaxWidth(),
                ghost = true,
            )
        }
    }
}

@Composable
private fun InspectorActionRow(
    icon: ImageVector,
    label: String,
    tint: Color? = null,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg = com.liverec.desktop.ui.components.animateHoverWash(
        hovered = hovered,
        tint = if (tint != null) AppleColors.SystemRed else null,
    )
    val ink = tint ?: AppleColors.LabelPrimary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(bg)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint ?: AppleColors.LabelSecondary,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (tint == null) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = AppleColors.LabelTertiary,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
internal fun MonitorDetailDialog(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val blurTracker = LocalModalBlurTracker.current
    DisposableEffect(blurTracker) {
        blurTracker.enter()
        onDispose { blurTracker.exit() }
    }
    val isDark = AppleColors.isDark
    val modalShape = RoundedCornerShape(18.dp)
    val frostedBg = if (isDark) Color(0xF21B1E28) else Color(0xFAFFFFFF)
    val rimTop = if (isDark) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.95f)
    val rimBottom = if (isDark) Color.White.copy(alpha = 0.05f) else AppleColors.HairlineBorderLight

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val closeFocus = remember { FocusRequester() }
        Surface(
            shape = modalShape,
            color = frostedBg,
            shadowElevation = 0.dp,
            modifier = Modifier
                .padding(20.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .heightIn(max = 500.dp)
                .shadow(
                    elevation = if (isDark) 26.dp else 20.dp,
                    shape = modalShape,
                    ambientColor = Color.Black.copy(alpha = if (isDark) 0.32f else 0.12f),
                    spotColor = Color.Black.copy(alpha = if (isDark) 0.44f else 0.16f),
                )
                .clip(modalShape)
                .drawWithContent {
                    drawContent()
                    val cornerPx = 18.dp.toPx()
                    drawRoundRect(
                        brush = Brush.verticalGradient(listOf(rimTop, rimBottom)),
                        cornerRadius = CornerRadius(cornerPx, cornerPx),
                        style = Stroke(width = 1.dp.toPx()),
                    )
                },
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PanelTitle(title)
                    DesktopSecondaryButton(
                        onClick = onDismiss,
                        modifier = Modifier.focusRequester(closeFocus).testTag("monitor-dialog-close"),
                    ) {
                        Text("关闭")
                    }
                }
                HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.7f), thickness = 0.7.dp)
                content()
            }
        }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            closeFocus.requestFocus()
        }
    }
}

@Composable
private fun RoomPlatform(streamer: Streamer) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        PlatformBadge(streamer.platform)
        PanelText("房间 ${streamer.roomId}")
    }
}

@Composable
private fun LiveMarkerListRow(
    marker: SessionMarker,
    onRename: ((String) -> Unit)?,
    onRemove: (() -> Unit)?,
) {
    var editing by remember(marker.id) { mutableStateOf(false) }
    var draft by remember(marker.id, marker.label) { mutableStateOf(marker.label) }
    val focusRequester = remember(marker.id) { FocusRequester() }
    LaunchedEffect(editing) {
        if (editing) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    val rowShape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(AppleColors.SurfaceElevated.copy(alpha = 0.45f))
            .border(0.5.dp, AppleColors.HairlineBorder.copy(alpha = 0.7f), rowShape)
            .padding(horizontal = 7.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = Format.formatClock(marker.positionMillis),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            style = TabularNumberStyle,
            color = AppleColors.Accent,
            modifier = Modifier
                .clip(RoundedCornerShape(5.dp))
                .background(AppleColors.AccentSoft)
                .padding(horizontal = 5.dp, vertical = 1.5.dp),
        )
        if (editing && onRename != null) {
            fun commit() {
                val trimmed = draft.trim()
                if (trimmed.isNotEmpty() && trimmed != marker.label) {
                    onRename(trimmed)
                } else {
                    draft = marker.label
                }
                editing = false
            }
            BasicTextField(
                value = draft,
                onValueChange = { draft = it },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { commit() }),
                textStyle = TextStyle(
                    fontFamily = DesktopFontFamily,
                    fontSize = 11.5.sp,
                    color = AppleColors.LabelPrimary,
                ),
                cursorBrush = SolidColor(AppleColors.Accent),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .clip(RoundedCornerShape(5.dp))
                    .background(AppleColors.CardBackground)
                    .border(0.8.dp, AppleColors.Accent.copy(alpha = 0.6f), RoundedCornerShape(5.dp))
                    .padding(horizontal = 6.dp, vertical = 3.dp)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown) {
                            when (event.key) {
                                Key.Enter -> { commit(); true }
                                Key.Escape -> { draft = marker.label; editing = false; true }
                                else -> false
                            }
                        } else false
                    },
            )
            AppTooltip("保存标签名") {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { commit() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Check, contentDescription = "保存", tint = AppleColors.Accent, modifier = Modifier.size(13.dp))
                }
            }
            AppTooltip("取消编辑") {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable {
                            draft = marker.label
                            editing = false
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Close, contentDescription = "取消", tint = AppleColors.LabelTertiary, modifier = Modifier.size(13.dp))
                }
            }
        } else {
            Text(
                text = marker.label,
                fontSize = 11.5.sp,
                color = AppleColors.LabelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).then(
                    if (onRename == null) Modifier else Modifier.pointerHoverIcon(PointerIcon.Hand).clickable {
                        draft = marker.label
                        editing = true
                    },
                ),
            )
            if (onRename != null) {
                AppTooltip("修改标签名称") {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable {
                                draft = marker.label
                                editing = true
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = "重命名", tint = AppleColors.LabelSecondary, modifier = Modifier.size(12.dp))
                    }
                }
            }
            if (onRemove != null) {
                AppTooltip("删除此标签") {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(onClick = onRemove),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "删除", tint = AppleColors.DangerText, modifier = Modifier.size(13.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun PanelTitle(text: String) = Text(text, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = AppleColors.LabelPrimary)

@Composable
private fun PanelSectionLabel(text: String) = Text(text, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = AppleColors.LabelSecondary)

@Composable
private fun PanelText(text: String) = Text(text, fontSize = 12.sp, color = AppleColors.LabelSecondary, style = TabularNumberStyle)
