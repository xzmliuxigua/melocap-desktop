package com.liverec.desktop.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.*
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.ui.theme.AppleColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

@Composable
fun AddStreamerDialog(
    onDismissRequest: () -> Unit,
) {
    val coroutineScope = rememberCoroutineScope()
    var selectedPlatform by remember { mutableStateOf(PlatformId.BILIBILI) }
    var roomInput by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var autoRecord by remember { mutableStateOf(true) }
    var segmentMinutes by remember { mutableStateOf(SEGMENT_INHERIT) }
    var recordDanmaku by remember { mutableStateOf(DANMAKU_INHERIT) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isAdding by remember { mutableStateOf(false) }

    val scrollState = rememberScrollState()
    val segmentChoices = remember { listOf(SEGMENT_INHERIT) + MonitorConfig.SEGMENT_MINUTE_CHOICES }
    val danmakuChoices = remember { listOf(DANMAKU_INHERIT, DANMAKU_ON, DANMAKU_OFF) }
    val triggerModes = remember { listOf(true, false) }

    AlertDialog(
        onDismissRequest = { if (!isAdding) onDismissRequest() },
        title = { Text("添加监控主播") },
        text = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(scrollState)
                        .padding(top = 4.dp, bottom = 4.dp, end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // 平台选择
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "直播平台",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = AppleColors.LabelSecondary,
                        )
                        DesktopDropdown(
                            options = PlatformId.entries,
                            selected = selectedPlatform,
                            labelFor = { it.displayName },
                            onSelect = { selectedPlatform = it },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                val roomPlaceholder = when (selectedPlatform) {
                    PlatformId.BILIBILI -> "例如 21452505 或 live.bilibili.com/21452505"
                    PlatformId.DOUYIN -> "例如 738123456 或 live.douyin.com/xxx"
                    PlatformId.KUAISHOU -> "例如 5529681094 或 live.kuaishou.com/u/xxx"
                    PlatformId.HUYA -> "例如 991111 或 huya.com/xxx"
                    PlatformId.DOUYU -> "例如 123456 或 douyu.com/xxx"
                    PlatformId.XIAOHONGSHU -> "例如 xhslink.com 分享短链或直播间网址"
                    PlatformId.CHANNELS -> "粘贴微信视频号嗅探直链或任意 FLV/M3U8 网址"
                }

                // 房间号/链接
                OutlinedTextField(
                    value = roomInput,
                    onValueChange = {
                        roomInput = it
                        errorMessage = null
                    },
                    label = { Text("房间号或直播间分享链接") },
                    placeholder = { Text(roomPlaceholder) },
                    singleLine = true,
                    isError = errorMessage != null,
                    supportingText = errorMessage?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
                    modifier = Modifier.fillMaxWidth(),
                )

                // 备注名称
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    label = { Text("主播备注名称（选填）") },
                    placeholder = { Text("留空自动抓取房间标题") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                // 监控触发模式：自动录制 vs 仅检测开播
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("开播触发动作", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    DesktopSegmentedControl(
                        options = triggerModes,
                        selected = autoRecord,
                        labelFor = { if (it) "自动录制" else "仅检测提醒" },
                        iconFor = { if (it) Icons.Default.Check else Icons.Default.NotificationsActive },
                        onSelect = { autoRecord = it },
                        fillWidth = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = if (autoRecord) "开播后后台自动抓取视频流并分段落盘" else "持续检测开播状态，开播时发出桌面提示，不自动启动录制",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // 分段时长
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "录制分段时长",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = AppleColors.LabelSecondary,
                    )
                    DesktopDropdown(
                        options = segmentChoices,
                        selected = segmentMinutes,
                        labelFor = { mins -> if (mins == SEGMENT_INHERIT) "跟随全局默认" else "${mins} 分钟" },
                        onSelect = { segmentMinutes = it },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                // 弹幕录制
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "弹幕抓取设置",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = AppleColors.LabelSecondary,
                    )
                    DesktopDropdown(
                        options = danmakuChoices,
                        selected = recordDanmaku,
                        labelFor = { mode ->
                            when (mode) {
                                DANMAKU_INHERIT -> "跟随全局默认"
                                DANMAKU_ON -> "录制弹幕"
                                DANMAKU_OFF -> "不录弹幕"
                                else -> "跟随全局默认"
                            }
                        },
                        onSelect = { recordDanmaku = it },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            AppVerticalScrollbar(
                scrollState = scrollState,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
            }
        },
        confirmButton = {
            Button(
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                onClick = {
                    val trimmed = roomInput.trim()
                    if (trimmed.isEmpty()) {
                        errorMessage = "请输入房间号或链接"
                        return@Button
                    }
                    isAdding = true
                    coroutineScope.launch {
                        try {
                            val normalizedId = withContext(Dispatchers.IO) {
                                Platforms.get(selectedPlatform).normalizeRoomId(trimmed)
                            }
                            if (normalizedId == null) {
                                errorMessage = "无法识别该 ${selectedPlatform.displayName} 房间号或链接"
                                return@launch
                            }

                            val streamer = Streamer(
                                id = UUID.randomUUID().toString(),
                                platform = selectedPlatform,
                                roomInput = trimmed,
                                roomId = normalizedId,
                                displayName = displayName.trim(),
                                autoRecord = autoRecord,
                                segmentMinutes = segmentMinutes,
                                recordDanmaku = recordDanmaku,
                            )
                            withContext(Dispatchers.IO) {
                                MonitorHost.addStreamer(streamer)
                            }
                            onDismissRequest()
                        } catch (e: Exception) {
                            errorMessage = "解析失败：${e.message}"
                        } finally {
                            isAdding = false
                        }
                    }
                },
                enabled = !isAdding,
            ) {
                if (isAdding) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = MaterialTheme.colorScheme.onPrimary)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("添加中…")
                } else {
                    Text("添加")
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismissRequest,
                enabled = !isAdding,
            ) {
                Text("取消")
            }
        },
    )
}
