package com.liverec.desktop.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.recorder.RecordingSession
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.DesktopStatusBadge
import com.liverec.desktop.ui.components.PlatformBadge
import com.liverec.desktop.ui.components.StreamerAvatar
import com.liverec.desktop.ui.components.appleCardSurface
import com.liverec.desktop.ui.components.desktopSmoothWheelScroll
import com.liverec.desktop.ui.roomLabelsOf
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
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
) {
    val recent = remember(rows) {
        rows.filter { it.roomStatus.lastCheckAtMillis > 0 }.sortedByDescending { it.roomStatus.lastCheckAtMillis }.take(5)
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
                Spacer(Modifier.height(6.dp))
                HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.7f), thickness = 0.6.dp)
            }
        }
        item { PanelSectionLabel("需要关注") }
        if (attention.isEmpty()) item { PanelText("当前没有待处理异常") }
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
                Spacer(Modifier.height(4.dp))
                PanelText("检测开始后显示记录")
            }
        }
        items(recent, key = { "recent:${it.streamer.id}" }) { row ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(row.streamer.label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = AppleColors.LabelPrimary)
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
                DesktopStatusBadge(if (presented.detail == presented.label) presented.copy(detail = null) else presented)
                entry?.anchorName?.takeIf { it.isNotBlank() && it != name }?.let { PanelText("主播：$it") }
                entry?.title?.takeIf { it.isNotBlank() && it != name }?.let { PanelText("直播标题：$it") }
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
            HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.6f), thickness = 0.6.dp)
            PanelSectionLabel("单主播策略")
            val tileShape = RoundedCornerShape(10.dp)
            compactDisplayBadgesOf(streamer).chunked(2).forEach { badgeRow ->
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
                val (primaryLabel, primaryAction) = if (row.activeRecording) {
                    "停止录制" to MonitorRoomAction.Stop
                } else {
                    "立即录制" to MonitorRoomAction.Start
                }
                MonitorButton(
                    label = primaryLabel,
                    onClick = { onAction(primaryAction) },
                    modifier = Modifier.weight(1f),
                    danger = primaryAction == MonitorRoomAction.Stop,
                    tonal = true,
                )
                MonitorButton(
                    label = "立即检测开播",
                    onClick = { onAction(MonitorRoomAction.Check) },
                    modifier = Modifier.weight(1f),
                )
            }

            val groupShape = RoundedCornerShape(10.dp)
            val autoRecordAction = if (streamer.autoRecord) MonitorRoomAction.Pause else MonitorRoomAction.Resume
            val autoRecordLabel = if (streamer.autoRecord) "设为「仅检测提醒」" else "设为「开播自动录制」"
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(groupShape)
                    .background(AppleColors.CardBackground)
                    .border(0.8.dp, AppleColors.HairlineBorder, groupShape),
            ) {
                InspectorActionRow(
                    icon = if (streamer.autoRecord) Icons.Default.Notifications else Icons.Default.PlayCircleOutline,
                    label = autoRecordLabel,
                    onClick = { onAction(autoRecordAction) },
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    color = AppleColors.HairlineBorder.copy(alpha = 0.65f),
                    thickness = 0.6.dp,
                )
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
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val closeFocus = remember { FocusRequester() }
        Surface(
            shape = AppDimens.RadiusCard,
            color = AppleColors.CardBackground,
            shadowElevation = 18.dp,
            modifier = Modifier.padding(20.dp).widthIn(max = 560.dp).fillMaxWidth().heightIn(max = 500.dp)
                .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PanelTitle(title)
                    MonitorButton("关闭", onDismiss, Modifier.focusRequester(closeFocus).testTag("monitor-dialog-close"), tonal = true)
                }
                HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.7f), thickness = 0.6.dp)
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
private fun PanelTitle(text: String) = Text(text, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = AppleColors.LabelPrimary)

@Composable
private fun PanelSectionLabel(text: String) = Text(text, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = AppleColors.LabelSecondary)

@Composable
private fun PanelText(text: String) = Text(text, fontSize = 12.sp, color = AppleColors.LabelSecondary, style = TabularNumberStyle)
