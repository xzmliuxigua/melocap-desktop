package com.liverec.desktop.ui.screens
import com.liverec.desktop.data.localizedTitle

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
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material3.CircularProgressIndicator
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
import com.liverec.desktop.ui.components.cursorRevealGlass
import com.liverec.desktop.data.LiveTriggerMode
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.ReplayBufferStorageMode
import com.liverec.desktop.data.SWITCH_OFF
import com.liverec.desktop.data.SessionMarker
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.data.effectiveReplayDurationSeconds
import com.liverec.desktop.data.formatLocalizedReplayDuration
import com.liverec.desktop.data.formatLocalizedReplaySurgeSummary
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
import com.liverec.desktop.ui.components.desktopSmoothWheelScroll
import com.liverec.desktop.ui.components.replayBufferedDurationLabel
import com.liverec.desktop.ui.components.replayStopTooltip
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.i18n.MonitorStrings
import com.liverec.desktop.ui.roomLabelsOf
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle

internal val monitorAttentionStatuses = setOf(
    MonitorUiStatus.Backoff, MonitorUiStatus.Dead, MonitorUiStatus.Queued, MonitorUiStatus.WatchOnly,
)

@Suppress("UNUSED_PARAMETER")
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
    val ms = LocalAppStrings.current.monitor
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
                    PanelTitle(ms.overviewTitle)
                }
                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.7f), thickness = 0.6.dp)
            }
        }
        if (recordingSessions.isNotEmpty()) {
            item { PanelSectionLabel(ms.overviewSectionLiveMarks) }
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
                                text = ms.overviewLiveMarkStats(
                                    Format.formatClock(recSession.stats.markerPositionMillis),
                                    recSession.markers.size,
                                ),
                                fontSize = 12.sp,
                                color = AppleColors.LabelSecondary,
                                style = TabularNumberStyle,
                            )
                        }
                        AppTooltip(ms.markPillTooltip) {
                            DesktopTonalButton(
                                onClick = { onAddMarker(recSession) },
                                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                                modifier = Modifier.height(28.dp).testTag("context-mark:${recSession.key}"),
                            ) {
                                Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(14.dp), tint = AppleColors.Accent)
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = ms.markPillLabel,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AppleColors.Accent,
                                    maxLines = 1,
                                )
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
                                    text = ms.overviewMoreMarksHint(recSession.markers.size),
                                    fontSize = 12.sp,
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
        item { PanelSectionLabel(ms.overviewSectionAttention) }
        if (attention.isEmpty()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(subCardShape)
                        .background(AppleColors.SurfaceElevated.copy(alpha = 0.48f))
                        .border(0.6.dp, AppleColors.HairlineBorder, subCardShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PanelText(ms.overviewEmptyAttention)
                    Text(
                        text = ms.overviewEmptyHint,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = AppleColors.LabelTertiary,
                    )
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
                Text(
                    text = row.streamer.label,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                RoomPlatform(row.streamer, ms)
                DesktopStatusBadge(row.presentedStatus(ms))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MonitorButton(
                        label = ms.actionCardRetryCheck,
                        onClick = { onRoomAction(row.streamer, MonitorRoomAction.Check) },
                        modifier = Modifier.testTag("monitor-retry:${row.streamer.id}"),
                        tonal = true,
                    )
                    if (row.uiStatus == MonitorUiStatus.WatchOnly) {
                        MonitorButton(
                            label = ms.actionCardStartRecord,
                            onClick = { onRoomAction(row.streamer, MonitorRoomAction.Start) },
                            modifier = Modifier.testTag("monitor-start:${row.streamer.id}"),
                            tonal = true,
                        )
                    }
                }
            }
        }
        item {
            HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.7f), thickness = 0.6.dp)
            Spacer(Modifier.height(10.dp))
            PanelSectionLabel(ms.overviewSectionRecentChecks)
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
                    PanelText(ms.overviewEmptyRecentChecks)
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
                PanelText(formatRelativeCheckTime(row.roomStatus.lastCheckAtMillis, ms))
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
    onSplitSegment: ((RecordingSession) -> Unit)? = null,
    config: MonitorConfig = MonitorConfig(),
    replaySession: ReplaySession? = null,
    isHotkeyTarget: Boolean = false,
    hotkeyLabel: String? = null,
    isReplayPinned: Boolean = false,
    allowReplayPulse: Boolean = true,
) {
    val ms = LocalAppStrings.current.monitor
    val streamer = row.streamer
    val name = roomLabelsOf(streamer.platform.key, streamer.roomId, streamer.recordName, directory).main
    val entry = directory[streamer.sessionKey]
    val telemetry = monitorTelemetry(session, ms)
    val detailScrollState = rememberScrollState()
    Column(modifier.testTag("monitor-detail")) {
        if (onClose != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = ms.inspectorTitle,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).padding(end = 8.dp),
                )
                MonitorButton(ms.detailCloseLabel, onClose, ghost = true)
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
                    RoomPlatform(streamer, ms)
                }
            }
            val isReconnecting = session?.phase == Phase.RECORDING && session.stats?.reconnecting == true
            val presented = row.presentedStatus(ms).let { base ->
                if (isReconnecting) {
                    base.copy(
                        label = ms.statusReconnecting,
                        tone = com.liverec.desktop.ui.components.DesktopStatusTone.Warning,
                        icon = com.liverec.desktop.ui.components.DesktopStatusTone.Warning.icon,
                    )
                } else {
                    base
                }
            }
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
                (entry?.anchorName ?: replaySession?.anchorName)?.takeIf { it.isNotBlank() && it != name }?.let {
                    PanelText(ms.detailAnchorLabel(it))
                }
                (entry?.title ?: replaySession?.title)?.takeIf { it.isNotBlank() && it != name }?.let {
                    PanelText(ms.detailTitleLabel(it))
                }
                telemetry.connectionMessage?.let { PanelText(it) }
                val metrics = listOfNotNull(
                    telemetry.duration?.let { ms.detailDurationLabel(it) },
                    telemetry.bitrate?.let { ms.detailBitrateLabel(it) },
                    telemetry.size?.let { ms.detailSizeLabel(it) },
                    session?.qualityLabel?.takeIf { it.isNotBlank() }?.let { ms.detailQualityLabel(localizeQualityLabel(it, ms)) },
                )
                if (metrics.isNotEmpty()) {
                    HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.6f), thickness = 0.6.dp)
                    PanelSectionLabel(ms.detailRecordingSection)
                    metrics.forEach { MonitorMetric(it) }
                }
                row.roomStatus.lastCheckAtMillis.takeIf { it > 0 }?.let {
                    PanelText(ms.detailLastCheckLabel(formatRelativeCheckTime(it, ms)))
                }
            }
            if (session != null && (session.phase == Phase.RECORDING || session.markers.isNotEmpty())) {
                HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.6f), thickness = 0.6.dp)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PanelSectionLabel(ms.detailMarkersTitle)
                    Text(
                        text = ms.detailMarkersCount(session.markers.size),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = TabularNumberStyle,
                        color = if (session.markers.isNotEmpty()) AppleColors.Accent else AppleColors.LabelTertiary,
                    )
                }
                if (session.phase == Phase.RECORDING && onAddMarker != null) {
                    AppTooltip(ms.detailMarkTooltip) {
                        DesktopTonalButton(
                            onClick = { onAddMarker(session) },
                            modifier = Modifier.fillMaxWidth().testTag("monitor-detail-mark:${streamer.id}"),
                        ) {
                            Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(15.dp), tint = AppleColors.Accent)
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = ms.detailMarkNow(Format.formatClock(session.stats.markerPositionMillis)),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = TabularNumberStyle,
                                color = AppleColors.Accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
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
                    PanelText(ms.detailMarkersEmptyHint)
                }
            }
            HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.6f), thickness = 0.6.dp)
            PanelSectionLabel(ms.detailStrategyTitle)
            val liveMode = streamer.liveMode
            val modeTitle = liveMode.localizedTitle(ms)
            val strategy = if (liveMode == LiveTriggerMode.INSTANT_REPLAY) {
                val seconds = effectiveReplayDurationSeconds(streamer.replayDurationSeconds, config.replayDurationSeconds)
                ms.detailReplayWindowDetail(modeTitle, formatLocalizedReplayDuration(seconds, ms))
            } else {
                modeTitle
            }
            PanelText(ms.detailLiveModePrefix(strategy))
            if (liveMode == LiveTriggerMode.INSTANT_REPLAY) {
                val autoEnabled = streamer.effectiveReplayAutoSaveOnSurge(config.replayAutoSaveOnDanmakuSurge)
                val surgeSummary = if (!autoEnabled) {
                    if (streamer.replayAutoSaveOnSurge == SWITCH_OFF) ms.detailSurgeOffRoom else ms.detailSurgeOffGlobal
                } else {
                    val effectiveParams = streamer.effectiveReplaySurgeParams(config.effectiveReplaySurgeParams())
                    val formatted = formatLocalizedReplaySurgeSummary(effectiveParams, ms)
                    if (streamer.replaySurgeCustomEnabled) ms.detailSurgeCustom(formatted) else ms.detailSurgeGlobal(formatted)
                }
                PanelText(ms.detailSurgeTitle(surgeSummary))
            }
            val tileShape = RoundedCornerShape(10.dp)
            compactDisplayBadgesOf(streamer, includeLiveMode = false, ms = ms).chunked(2).forEach { badgeRow ->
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
                                fontSize = 12.sp,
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
            PanelSectionLabel(ms.detailQuickActions)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    row.activeRecording -> AppTooltip(
                        text = if (streamer.liveMode == LiveTriggerMode.FULL_RECORD) {
                            ms.recordStopAutoTooltip
                        } else {
                            ms.recordStopManualTooltip
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        MonitorButton(
                            ms.actionCardStopRecord,
                            { onAction(MonitorRoomAction.Stop) },
                            Modifier.fillMaxWidth(),
                            danger = true,
                            tonal = true,
                        )
                    }
                    replaySession == null && row.uiStatus == MonitorUiStatus.ReplayBuffering -> AppTooltip(
                        text = if (streamer.liveMode == LiveTriggerMode.INSTANT_REPLAY) {
                            ms.replayStopAutoTooltip
                        } else {
                            ms.replayStopManualTooltip
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        MonitorButton(
                            ms.actionCardStopReplay,
                            { onAction(MonitorRoomAction.StopReplay) },
                            Modifier.fillMaxWidth(),
                        )
                    }
                    row.uiStatus == MonitorUiStatus.Skipped -> AppTooltip(
                        text = ms.noteSkippedLive,
                        modifier = Modifier.weight(1f),
                    ) {
                        MonitorButton(
                            ms.actionCardResumeLive,
                            { onAction(MonitorRoomAction.CancelSkip) },
                            Modifier.fillMaxWidth(),
                            tonal = true,
                        )
                    }
                    replaySession == null -> MonitorButton(
                        ms.actionCardStartRecord, { onAction(MonitorRoomAction.Start) }, Modifier.weight(1f), tonal = true,
                    )
                }
                MonitorButton(
                    label = ms.detailCheckNowButton,
                    onClick = { onAction(MonitorRoomAction.Check) },
                    modifier = Modifier.weight(1f),
                )
            }
            if (streamer.liveMode != LiveTriggerMode.WATCH_ONLY &&
                row.uiStatus != MonitorUiStatus.Skipped &&
                (row.uiStatus == MonitorUiStatus.Queued || (row.uiStatus == MonitorUiStatus.Recording && !row.activeRecording))
            ) {
                MonitorButton(
                    label = ms.roomActionSkipLive,
                    onClick = { onAction(MonitorRoomAction.SkipLive) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (session != null && session.phase == Phase.RECORDING && onSplitSegment != null) {
                val pending = session.splitPending
                AppTooltip(if (pending) ms.splitSegmentPendingLabel else ms.splitSegmentTooltip) {
                    DesktopTonalButton(
                        onClick = { onSplitSegment(session) },
                        enabled = !pending,
                        modifier = Modifier.fillMaxWidth().testTag("monitor-detail-split:${streamer.id}"),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (pending) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 1.6.dp,
                                    color = AppleColors.Accent,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.ContentCut,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                            Text(
                                text = if (pending) ms.splitSegmentPendingLabel else ms.roomActionSplitSegment,
                                style = TabularNumberStyle,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            if (row.canStartReplay(replaySession)) {
                MonitorButton(MonitorRoomAction.StartReplay.localizedLabel(ms), { onAction(MonitorRoomAction.StartReplay) }, Modifier.fillMaxWidth())
            }
            if (replaySession == null && isReplayPinned) {
                MonitorButton(ms.detailUnpinHotkeyButton, { onAction(MonitorRoomAction.ToggleReplayPin) }, Modifier.fillMaxWidth())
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
                        label = if (action == MonitorRoomAction.Pause) ms.detailSetWatchOnlyCompact else action.localizedLabel(ms),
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
                    label = MonitorRoomAction.Edit.localizedLabel(ms),
                    onClick = { onAction(MonitorRoomAction.Edit) },
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    color = AppleColors.HairlineBorder.copy(alpha = 0.65f),
                    thickness = 0.6.dp,
                )
                InspectorActionRow(
                    icon = Icons.Outlined.GridView,
                    label = MonitorRoomAction.OpenInMultiView.localizedLabel(ms),
                    onClick = { onAction(MonitorRoomAction.OpenInMultiView) },
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    color = AppleColors.HairlineBorder.copy(alpha = 0.65f),
                    thickness = 0.6.dp,
                )
                InspectorActionRow(
                    icon = Icons.AutoMirrored.Filled.OpenInNew,
                    label = MonitorRoomAction.Open.localizedLabel(ms),
                    onClick = { onAction(MonitorRoomAction.Open) },
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    color = AppleColors.HairlineBorder.copy(alpha = 0.65f),
                    thickness = 0.6.dp,
                )
                InspectorActionRow(
                    icon = Icons.Default.ContentCopy,
                    label = MonitorRoomAction.Copy.localizedLabel(ms),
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
                    label = MonitorRoomAction.Remove.localizedLabel(ms),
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
    val ms = LocalAppStrings.current.monitor
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PanelSectionLabel(ms.replaySectionTitle)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ReplayStatusBadge(replaySession, allowReplayPulse)
            if (replaySession.surgeCapturing) {
                val badgeText = if (replaySession.surgeCaptureExtended) {
                    ms.replayExtendedBadge(replaySession.surgeCaptureElapsedSeconds)
                } else {
                    ms.replaySurgeBadge(replaySession.surgeCaptureElapsedSeconds)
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
                val badgeText = ms.replayForwardShort(
                    replaySession.manualCaptureElapsedSeconds,
                    replaySession.manualCaptureTargetSeconds,
                )
                StatusBadgePill(
                    text = badgeText,
                    color = StatusColors.Live,
                    isPulsing = allowReplayPulse,
                    modifier = Modifier.testTag("replay-manual-capturing-badge"),
                )
            }
        }
        MonitorMetric(ms.replayBufferedFormat(replayBufferedDurationLabel(replaySession)))
        ReplayBufferProgress(replaySession)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                PanelText(if (replaySession.storageMode == ReplayBufferStorageMode.RAM) ms.replayMemoryLabel else ms.replayDiskCacheLabel)
                MonitorMetric(Format.formatBytes(replaySession.bufferBytes))
            }
            Column(Modifier.weight(1f)) {
                PanelText(ms.replayBitrateLabel)
                MonitorMetric(Format.formatBitrate(replaySession.kbps * 1_000L))
            }
        }
        if (replaySession.ramSpilledToDisk) {
            Text(
                text = ms.replayRamSpilledNotice,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = AppleColors.WarningText,
                modifier = Modifier.fillMaxWidth().testTag("monitor-replay-ram-spilled-notice"),
            )
        }
        PanelText(ms.replayDanmakuBuffered(replaySession.danmakuBufferedCount))
        replaySession.message?.takeIf { it.isNotBlank() }?.let { PanelText(it) }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ReplaySaveButton(
                replaySession = replaySession,
                hotkeyLabel = hotkeyLabel,
                label = monitorActionLabel(MonitorRoomAction.SaveReplay, replaySession, isReplayPinned, ms),
                onClick = { onAction(MonitorRoomAction.SaveReplay) },
                modifier = Modifier.fillMaxWidth(),
            )
            AppTooltip(ms.replayForwardTooltip) {
                DesktopSecondaryButton(
                    onClick = { onAction(MonitorRoomAction.ForwardCaptureReplay) },
                    enabled = canForwardCaptureReplay(replaySession),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier.fillMaxWidth().testTag("monitor-replay-forward-capture"),
                ) {
                    Text(
                        text = ms.replayForwardButton,
                        style = TabularNumberStyle,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        hotkeyLabel?.let { PanelText(ms.replayHotkeyPrefix(it)) }
        if (replaySession.phase != ReplayPhase.STOPPING) {
            AppTooltip(replayStopTooltip(replaySession, liveMode, ms)) {
                MonitorButton(MonitorRoomAction.StopReplay.localizedLabel(ms), { onAction(MonitorRoomAction.StopReplay) }, Modifier.fillMaxWidth())
            }
        }
        if (replaySession.phase == ReplayPhase.BUFFERING || isReplayPinned) {
            AppTooltip(if (isReplayPinned) ms.detailUnpinTooltip else ms.detailPinTooltip) {
                MonitorButton(
                    label = if (isReplayPinned) ms.detailPinnedHotkeyRow else ms.detailPinHotkeyRow,
                    onClick = { onAction(MonitorRoomAction.ToggleReplayPin) },
                    modifier = Modifier.fillMaxWidth(),
                    tonal = isReplayPinned,
                )
            }
        }
        if (replaySession.lastSavedFile != null) {
            MonitorButton(
                MonitorRoomAction.OpenSavedReplay.localizedLabel(ms),
                { onAction(MonitorRoomAction.OpenSavedReplay) },
                Modifier.fillMaxWidth(),
                ghost = true,
            )
            MonitorButton(
                MonitorRoomAction.OpenLibrary.localizedLabel(ms),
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
    val ink = tint ?: AppleColors.LabelPrimary
    val rowShape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .cursorRevealGlass(
                shape = rowShape,
                tintColor = if (tint != null) AppleColors.SystemRed else null,
                fillPeakAlpha = if (AppleColors.isDark) (if (tint != null) 0.14f else 0.10f) else (if (tint != null) 0.09f else 0.055f),
                borderPeakAlpha = if (AppleColors.isDark) 0.46f else 0.34f,
                minRadiusDp = 50.dp,
                maxRadiusDp = 100.dp,
                radiusFactor = 0.44f,
            )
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
                        Text(LocalAppStrings.current.actionClose)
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
private fun RoomPlatform(
    streamer: Streamer,
    ms: MonitorStrings = LocalAppStrings.current.monitor,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        PlatformBadge(streamer.platform)
        PanelText(ms.roomIdLabel(streamer.roomId))
    }
}

@Composable
private fun LiveMarkerListRow(
    marker: SessionMarker,
    onRename: ((String) -> Unit)?,
    onRemove: (() -> Unit)?,
) {
    val ms = LocalAppStrings.current.monitor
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
            fontSize = 12.sp,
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
                    fontSize = 12.sp,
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
            AppTooltip(ms.markerSaveTooltip) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { commit() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Check, contentDescription = ms.markerSaveDesc, tint = AppleColors.Accent, modifier = Modifier.size(13.dp))
                }
            }
            AppTooltip(ms.markerCancelTooltip) {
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
                    Icon(Icons.Default.Close, contentDescription = ms.markerCancelDesc, tint = AppleColors.LabelTertiary, modifier = Modifier.size(13.dp))
                }
            }
        } else {
            Text(
                text = marker.label,
                fontSize = 12.sp,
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
                AppTooltip(ms.markerRenameTooltip) {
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
                        Icon(Icons.Default.Edit, contentDescription = ms.markerRenameDesc, tint = AppleColors.LabelSecondary, modifier = Modifier.size(12.dp))
                    }
                }
            }
            if (onRemove != null) {
                AppTooltip(ms.markerDeleteTooltip) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(onClick = onRemove),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = ms.markerDeleteDesc, tint = AppleColors.DangerText, modifier = Modifier.size(13.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun PanelTitle(text: String) = Text(text, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = AppleColors.LabelPrimary)

@Composable
private fun PanelSectionLabel(text: String) = Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppleColors.LabelSecondary)

@Composable
private fun PanelText(text: String) = Text(text, fontSize = 12.sp, color = AppleColors.LabelSecondary, style = TabularNumberStyle)
