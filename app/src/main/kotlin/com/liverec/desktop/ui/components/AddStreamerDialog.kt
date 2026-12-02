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
    initialRoomInput: String = "",
) {
    val coroutineScope = rememberCoroutineScope()
    val initialGlobal = remember { MonitorHost.config.value }
    var selectedPlatform by remember(initialRoomInput) {
        mutableStateOf(
            when {
                initialRoomInput.contains("douyin.com", ignoreCase = true) -> PlatformId.DOUYIN
                initialRoomInput.contains("kuaishou.com", ignoreCase = true) -> PlatformId.KUAISHOU
                initialRoomInput.contains("huya.com", ignoreCase = true) -> PlatformId.HUYA
                initialRoomInput.contains("douyu.com", ignoreCase = true) -> PlatformId.DOUYU
                initialRoomInput.contains("xhs", ignoreCase = true) || initialRoomInput.contains("xiaohongshu", ignoreCase = true) -> PlatformId.XIAOHONGSHU
                initialRoomInput.contains("missevan.com", ignoreCase = true) -> PlatformId.MISSEVAN
                else -> PlatformId.BILIBILI
            },
        )
    }
    var roomInput by remember(initialRoomInput) { mutableStateOf(initialRoomInput) }
    var displayName by remember { mutableStateOf("") }
    var autoRecord by remember { mutableStateOf(true) }
    var segmentMinutes by remember { mutableStateOf(sanitizeSegmentMinutes(initialGlobal.segmentMinutes)) }
    var segmentTouched by remember { mutableStateOf(false) }
    var recordDanmaku by remember { mutableStateOf(initialGlobal.recordDanmaku) }
    var danmakuTouched by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isAdding by remember { mutableStateOf(false) }

    val scrollState = rememberScrollState()
    val segmentChoices = remember(segmentMinutes) {
        (MonitorConfig.SEGMENT_MINUTE_CHOICES + segmentMinutes).distinct()
    }
    val triggerModes = remember { listOf(true, false) }

    DesktopModalDialog(
        onDismissRequest = { if (!isAdding) onDismissRequest() },
        title = "添加监控主播",
        subtitle = "填入房间号或分享链接，开播自动监测与抓取",
        width = 480.dp,
        confirmButton = {
            DesktopPrimaryButton(
                onClick = {
                    val trimmed = roomInput.trim()
                    if (trimmed.isEmpty()) {
                        errorMessage = "请输入房间号或链接"
                        return@DesktopPrimaryButton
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
                                segmentMinutes = if (segmentTouched) segmentMinutes else SEGMENT_INHERIT,
                                recordDanmaku = if (danmakuTouched) {
                                    if (recordDanmaku) DANMAKU_ON else DANMAKU_OFF
                                } else {
                                    DANMAKU_INHERIT
                                },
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
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = LocalContentColor.current,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("添加中…")
                } else {
                    Text("添加")
                }
            }
        },
        dismissButton = {
            DesktopSecondaryButton(
                onClick = onDismissRequest,
                enabled = !isAdding,
            ) {
                Text("取消")
            }
        },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(end = 10.dp),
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
                    PlatformId.MISSEVAN -> "例如 363869647 或 fm.missevan.com/live/363869647"
                }

                // 房间号/链接
                DesktopTextField(
                    value = roomInput,
                    onValueChange = {
                        roomInput = it
                        errorMessage = null
                    },
                    label = "房间号或直播间分享链接",
                    placeholder = roomPlaceholder,
                    singleLine = true,
                    isError = errorMessage != null,
                    supportingText = errorMessage,
                    modifier = Modifier.fillMaxWidth(),
                )

                // 备注名称
                DesktopTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    label = "主播备注名称（选填）",
                    placeholder = "留空自动抓取房间标题",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                // 监控触发模式：自动录制 vs 仅检测开播
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "开播触发动作",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = AppleColors.LabelSecondary,
                    )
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
                        color = AppleColors.LabelSecondary,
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
                        labelFor = { mins -> formatSegmentMinutesLabel(mins) },
                        onSelect = {
                            segmentMinutes = it
                            segmentTouched = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                // 弹幕录制
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("录制直播弹幕", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = AppleColors.LabelPrimary)
                        Text(
                            text = "实时保存弹幕流，分段结束自动生成 ASS / XML",
                            fontSize = 11.sp,
                            color = AppleColors.LabelSecondary,
                        )
                    }
                    DesktopSwitch(
                        checked = recordDanmaku,
                        onCheckedChange = {
                            recordDanmaku = it
                            danmakuTouched = true
                        },
                    )
                }
            }
            AppVerticalScrollbar(
                scrollState = scrollState,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}
