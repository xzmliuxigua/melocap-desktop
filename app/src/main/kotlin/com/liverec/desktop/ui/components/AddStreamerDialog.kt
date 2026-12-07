package com.liverec.desktop.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.*
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

@Composable
internal fun StreamerLiveModeControl(
    mode: LiveTriggerMode,
    replayDurationSeconds: Int,
    onSelect: (LiveTriggerMode) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "开播触发动作",
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = AppleColors.LabelSecondary,
        )
        DesktopSegmentedControl(
            options = LiveTriggerMode.entries,
            selected = mode,
            labelFor = {
                when (it) {
                    LiveTriggerMode.FULL_RECORD -> "自动录制"
                    LiveTriggerMode.INSTANT_REPLAY -> "即时回放"
                    LiveTriggerMode.WATCH_ONLY -> "仅检测提醒"
                }
            },
            iconFor = {
                when (it) {
                    LiveTriggerMode.FULL_RECORD -> Icons.Default.Check
                    LiveTriggerMode.INSTANT_REPLAY -> Icons.Default.Replay
                    LiveTriggerMode.WATCH_ONLY -> Icons.Default.NotificationsActive
                }
            },
            onSelect = onSelect,
            fillWidth = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = when (mode) {
                LiveTriggerMode.FULL_RECORD -> "开播后自动录制整场直播，按分段设置保存"
                LiveTriggerMode.INSTANT_REPLAY -> "后台滚动缓存最近 ${formatReplayDurationLabel(replayDurationSeconds)}，可一键或按热键保存"
                LiveTriggerMode.WATCH_ONLY -> "仅检测开播并提醒，不录制或缓存"
            },
            fontSize = 11.sp,
            style = TabularNumberStyle,
            color = AppleColors.LabelSecondary,
        )
    }
}

@Composable
internal fun StreamerReplayDurationControl(
    selected: Int,
    globalDurationSeconds: Int,
    onSelect: (Int) -> Unit,
) {
    val presets = remember {
        listOf(REPLAY_DURATION_INHERIT) + MonitorConfig.REPLAY_DURATION_CHOICES
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "回放缓冲时长",
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = AppleColors.LabelSecondary,
        )
        DesktopDurationPicker(
            selected = selected,
            presets = presets,
            minValue = MonitorConfig.MIN_REPLAY_DURATION_SECONDS,
            maxValue = MonitorConfig.MAX_REPLAY_DURATION_SECONDS,
            unit = DurationUnit.SECONDS,
            step = 10,
            largeStep = 60,
            customSeedValue = effectiveReplayDurationSeconds(selected, globalDurationSeconds),
            labelFor = {
                formatReplayDurationLabel(
                    it,
                    inheritLabel = "跟随全局默认（${formatReplayDurationLabel(globalDurationSeconds)}）",
                )
            },
            onSelect = onSelect,
            modifier = Modifier.fillMaxWidth().testTag("streamer-replay-duration-picker"),
        )
    }
}

@Composable
internal fun StreamerSegmentDurationControl(
    selected: Int,
    globalSegmentMinutes: Int,
    onSelect: (Int) -> Unit,
) {
    val presets = remember {
        listOf(SEGMENT_INHERIT) + MonitorConfig.SEGMENT_MINUTE_CHOICES
    }
    val seed = remember(selected, globalSegmentMinutes) {
        effectiveSegmentMinutes(selected, globalSegmentMinutes)
            .takeIf { it in MonitorConfig.MIN_SEGMENT_MINUTES..MonitorConfig.MAX_SEGMENT_MINUTES }
            ?: MonitorConfig.DEFAULT_SEGMENT_MINUTES
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "录制分段时长",
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = AppleColors.LabelSecondary,
        )
        DesktopDurationPicker(
            selected = selected,
            presets = presets,
            minValue = MonitorConfig.MIN_SEGMENT_MINUTES,
            maxValue = MonitorConfig.MAX_SEGMENT_MINUTES,
            unit = DurationUnit.MINUTES,
            step = 5,
            largeStep = 30,
            customSeedValue = seed,
            labelFor = { mins ->
                formatSegmentMinutesLabel(
                    mins,
                    inheritLabel = "跟随全局默认（${formatSegmentMinutesLabel(globalSegmentMinutes)}）",
                )
            },
            onSelect = onSelect,
            modifier = Modifier.fillMaxWidth().testTag("streamer-segment-duration-picker"),
        )
    }
}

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
    var liveMode by remember { mutableStateOf(LiveTriggerMode.FULL_RECORD) }
    var segmentMinutes by remember { mutableIntStateOf(SEGMENT_INHERIT) }
    var replayDurationSeconds by remember { mutableIntStateOf(REPLAY_DURATION_INHERIT) }
    val initialGlobalSurge = remember(initialGlobal) { initialGlobal.effectiveReplaySurgeParams() }
    var replayAutoSaveOnSurge by remember { mutableIntStateOf(INHERIT_SWITCH) }
    var replaySurgeCustomEnabled by remember { mutableStateOf(false) }
    var replaySurgeParams by remember { mutableStateOf(initialGlobalSurge) }
    var recordDanmaku by remember { mutableStateOf(initialGlobal.recordDanmaku) }
    var danmakuTouched by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isAdding by remember { mutableStateOf(false) }

    val scrollState = rememberScrollState()

    DesktopModalDialog(
        onDismissRequest = { if (!isAdding) onDismissRequest() },
        title = "添加监控主播",
        subtitle = "填入房间号或分享链接，开播自动监测与抓取",
        width = 500.dp,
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

                            val cleanSurge = replaySurgeParams.sanitized()
                            val streamer = Streamer(
                                id = UUID.randomUUID().toString(),
                                platform = selectedPlatform,
                                roomInput = trimmed,
                                roomId = normalizedId,
                                displayName = displayName.trim(),
                                liveMode = liveMode,
                                autoRecord = liveMode == LiveTriggerMode.FULL_RECORD,
                                replayDurationSeconds = replayDurationSeconds,
                                replayAutoSaveOnSurge = replayAutoSaveOnSurge,
                                replaySurgeCustomEnabled = replaySurgeCustomEnabled,
                                replaySurgeWindowSeconds = cleanSurge.windowSeconds,
                                replaySurgeMinBurstCount = cleanSurge.minBurstCount,
                                replaySurgeMinMultiplier = cleanSurge.minMultiplier,
                                replaySurgeBaselineFloor = cleanSurge.baselineFloorRatePerSec,
                                segmentMinutes = segmentMinutes,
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
                    .desktopSmoothWheelScroll(scrollState, pass = PointerEventPass.Main)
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

                StreamerLiveModeControl(
                    mode = liveMode,
                    replayDurationSeconds = effectiveReplayDurationSeconds(replayDurationSeconds, initialGlobal.replayDurationSeconds),
                    onSelect = { liveMode = it },
                )

                when (liveMode) {
                    LiveTriggerMode.FULL_RECORD -> StreamerSegmentDurationControl(
                        selected = segmentMinutes,
                        globalSegmentMinutes = initialGlobal.segmentMinutes,
                        onSelect = { segmentMinutes = it },
                    )
                    LiveTriggerMode.INSTANT_REPLAY -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        StreamerReplayDurationControl(
                            selected = replayDurationSeconds,
                            globalDurationSeconds = initialGlobal.replayDurationSeconds,
                            onSelect = { replayDurationSeconds = it },
                        )
                        StreamerReplaySurgeSection(
                            autoSave = replayAutoSaveOnSurge,
                            onAutoSaveChange = { replayAutoSaveOnSurge = it },
                            customEnabled = replaySurgeCustomEnabled,
                            onCustomEnabledChange = { replaySurgeCustomEnabled = it },
                            params = replaySurgeParams,
                            onParamsChange = { replaySurgeParams = it },
                            globalAutoSave = initialGlobal.replayAutoSaveOnDanmakuSurge,
                            globalParams = initialGlobalSurge,
                            recordDanmakuEnabled = recordDanmaku,
                        )
                    }
                    LiveTriggerMode.WATCH_ONLY -> Unit
                }

                if (liveMode != LiveTriggerMode.WATCH_ONLY) {
                    StreamerDanmakuToggle(
                        mode = liveMode,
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
