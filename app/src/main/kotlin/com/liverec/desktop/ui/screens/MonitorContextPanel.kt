package com.liverec.desktop.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.recorder.RecordingSession
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.components.DesktopStatusBadge
import com.liverec.desktop.ui.components.PlatformBadge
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
) {
    val recent = remember(rows) {
        rows.filter { it.roomStatus.lastCheckAtMillis > 0 }.sortedByDescending { it.roomStatus.lastCheckAtMillis }.take(5)
    }
    LazyColumn(
        modifier = modifier.testTag("monitor-context"),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        item { PanelHeading("需要关注") }
        if (attention.isEmpty()) item { PanelText("当前没有待处理异常") }
        items(attention, key = { "attention:${it.streamer.id}" }) { row ->
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                HorizontalDivider(color = AppleColors.HairlineBorder)
                Text(row.streamer.label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = AppleColors.LabelPrimary)
                RoomPlatform(row.streamer)
                DesktopStatusBadge(row.presentedStatus())
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    MonitorButton("重新检测", { onRoomAction(row.streamer, MonitorRoomAction.Check) },
                        Modifier.testTag("monitor-retry:${row.streamer.id}"))
                    if (row.uiStatus == MonitorUiStatus.WatchOnly) {
                        MonitorButton("立即录制", { onRoomAction(row.streamer, MonitorRoomAction.Start) },
                            Modifier.testTag("monitor-start:${row.streamer.id}"))
                    }
                }
            }
        }
        item {
            HorizontalDivider(color = AppleColors.HairlineBorder)
            Spacer(Modifier.height(9.dp))
            PanelHeading("最近检测")
            if (recent.isEmpty()) PanelText("检测开始后显示记录")
        }
        items(recent, key = { "recent:${it.streamer.id}" }) { row ->
            Text(row.streamer.label, fontSize = 12.sp, color = AppleColors.LabelPrimary)
            PanelText(Format.formatTimestamp(row.roomStatus.lastCheckAtMillis))
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                HorizontalDivider(color = AppleColors.HairlineBorder)
                PanelHeading("全局默认")
                PanelText("礼物：${if (config.recordDanmakuGift) "≥ ${config.minGiftPriceRmb} 元" else "关闭"}\n" +
                    "醒目留言：${if (config.recordDanmakuSuperChat) "开启" else "关闭"}\n单主播设置可覆盖全局")
                MonitorButton("录制与弹幕设置", onOpenSettings)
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
    Column(modifier.testTag("monitor-detail")) {
        if (onClose != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PanelHeading("主播详情")
                MonitorButton("关闭详情", onClose)
            }
            HorizontalDivider(color = AppleColors.HairlineBorder)
        }
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = AppleColors.LabelPrimary)
            RoomPlatform(streamer)
            entry?.anchorName?.takeIf { it.isNotBlank() && it != name }?.let { PanelText("主播：$it") }
            entry?.title?.takeIf { it.isNotBlank() && it != name }?.let { PanelText("直播标题：$it") }
            DesktopStatusBadge(row.presentedStatus())
            telemetry.connectionMessage?.let { PanelText(it) }
            val metrics = listOfNotNull(
                telemetry.duration?.let { "已录时长：$it" },
                telemetry.bitrate?.let { "码率：$it" },
                telemetry.size?.let { "本场写入：$it" },
                session?.qualityLabel?.takeIf { it.isNotBlank() }?.let { "画质：$it" },
            )
            if (metrics.isNotEmpty()) {
                PanelHeading("本场录制")
                metrics.forEach { MonitorMetric(it) }
            }
            row.roomStatus.lastCheckAtMillis.takeIf { it > 0 }?.let { PanelText("最近检测：${Format.formatTimestamp(it)}") }
            HorizontalDivider(color = AppleColors.HairlineBorder)
            PanelHeading("单主播策略")
            compactDisplayBadgesOf(streamer).forEach { badge ->
                Text(badge.text, fontSize = 12.sp, style = TabularNumberStyle,
                    fontWeight = if (badge.active) FontWeight.Medium else FontWeight.Normal, color = AppleColors.LabelSecondary)
            }
        }
        HorizontalDivider(color = AppleColors.HairlineBorder)
        Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MonitorButton("检测开播", { onAction(MonitorRoomAction.Check) })
            MonitorMoreActions(row, onAction)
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
            shadowElevation = 16.dp,
            modifier = Modifier.padding(20.dp).widthIn(max = 560.dp).fillMaxWidth().heightIn(max = 490.dp),
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PanelHeading(title)
                    MonitorButton("关闭", onDismiss, Modifier.focusRequester(closeFocus).testTag("monitor-dialog-close"))
                }
                HorizontalDivider(color = AppleColors.HairlineBorder)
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
private fun PanelHeading(text: String) = Text(text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AppleColors.LabelPrimary)

@Composable
private fun PanelText(text: String) = Text(text, fontSize = 12.sp, color = AppleColors.LabelSecondary, style = TabularNumberStyle)
