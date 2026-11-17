package com.liverec.desktop.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RoomStatus
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.NavItem
import com.liverec.desktop.ui.onNavRequested
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle

@Composable
internal fun MonitorContextPanel(streamers: List<Streamer>, statuses: Map<String, RoomStatus>, modifier: Modifier = Modifier) {
    val config by MonitorHost.config.collectAsState()
    val attention = streamers.mapNotNull { s -> statuses[s.id]?.let { s to it } }
        .filter { (_, status) -> status.phase in setOf(MonitorPhase.BACKOFF, MonitorPhase.DEAD, MonitorPhase.QUEUED, MonitorPhase.WATCH_ONLY) }
    val recent = streamers.mapNotNull { s -> statuses[s.id]?.takeIf { it.lastCheckAtMillis > 0 }?.let { s to it } }
        .sortedByDescending { it.second.lastCheckAtMillis }.take(5)
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("需要关注", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AppleColors.LabelPrimary)
        if (attention.isEmpty()) Text("当前没有待处理异常", fontSize = 12.sp, color = AppleColors.LabelSecondary)
        attention.take(4).forEach { (streamer, status) ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(streamer.label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = AppleColors.LabelPrimary)
                Text(status.lastError ?: status.note ?: "等待下一次检测", fontSize = 11.sp, color = AppleColors.LabelSecondary)
                TextButton(onClick = { MonitorHost.checkNow(streamer.id) }, contentPadding = PaddingValues(0.dp)) {
                    Text("重新检测", fontSize = 11.sp, color = AppleColors.Accent)
                }
            }
            HorizontalDivider(color = AppleColors.HairlineBorder)
        }
        Text("最近检测", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AppleColors.LabelPrimary)
        if (recent.isEmpty()) Text("检测开始后显示记录", fontSize = 12.sp, color = AppleColors.LabelSecondary)
        recent.forEach { (streamer, status) ->
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(streamer.label, fontSize = 12.sp, color = AppleColors.LabelPrimary)
                Text(Format.formatTimestamp(status.lastCheckAtMillis), fontSize = 10.sp,
                    color = AppleColors.LabelTertiary, style = TabularNumberStyle)
            }
        }
        HorizontalDivider(color = AppleColors.HairlineBorder)
        Text("全局默认", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AppleColors.LabelPrimary)
        Text("礼物：${if (config.recordDanmakuGift) "≥ ${config.minGiftPriceRmb} 元" else "关闭"}\n醒目留言：${if (config.recordDanmakuSuperChat) "开启" else "关闭"}\n单主播设置可覆盖全局", fontSize = 12.sp, color = AppleColors.LabelSecondary)
        TextButton(onClick = { onNavRequested?.invoke(NavItem.SETTINGS) }, contentPadding = PaddingValues(0.dp)) {
            Text("录制与弹幕设置 →", fontSize = 12.sp, color = AppleColors.Accent)
        }
    }
}
