package com.liverec.desktop.ui.components
import com.liverec.desktop.platform.localizedName
import com.liverec.desktop.platform.localizedRoomPlaceholder
import com.liverec.desktop.data.localizedCompactTitle
import com.liverec.desktop.data.localizedDescription

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.*
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.theme.AppDimens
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
    val ms = LocalAppStrings.current.monitor
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = ms.addDialogModeLabel,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = AppleColors.LabelSecondary,
        )
        DesktopSegmentedControl(
            options = LiveTriggerMode.entries,
            selected = mode,
            labelFor = { it.localizedCompactTitle(ms) },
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
            text = mode.localizedDescription(ms, replayDurationSeconds),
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
    val ms = LocalAppStrings.current.monitor
    val presets = remember {
        listOf(REPLAY_DURATION_INHERIT) + MonitorConfig.REPLAY_DURATION_CHOICES
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = ms.addDialogReplayDurationLabel,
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
                formatLocalizedReplayDuration(
                    seconds = it,
                    ms = ms,
                    inheritLabel = ms.inheritDefaultWithValue(
                        formatLocalizedReplayDuration(globalDurationSeconds, ms),
                    ),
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
    val ms = LocalAppStrings.current.monitor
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
            text = ms.addDialogSegmentDurationLabel,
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
                formatLocalizedSegmentMinutes(
                    minutes = mins,
                    ms = ms,
                    inheritLabel = ms.inheritDefaultWithValue(
                        formatLocalizedSegmentMinutes(globalSegmentMinutes, ms),
                    ),
                )
            },
            onSelect = onSelect,
            modifier = Modifier.fillMaxWidth().testTag("streamer-segment-duration-picker"),
        )
    }
}

private fun detectPlatformFromRoomInput(input: String): PlatformId? = when {
    input.contains("live.bilibili.com", ignoreCase = true) || input.contains("b23.tv", ignoreCase = true) -> PlatformId.BILIBILI
    input.contains("douyin.com", ignoreCase = true) || input.contains("iesdouyin.com", ignoreCase = true) -> PlatformId.DOUYIN
    input.contains("kuaishou.com", ignoreCase = true) -> PlatformId.KUAISHOU
    input.contains("huya.com", ignoreCase = true) -> PlatformId.HUYA
    input.contains("douyu.com", ignoreCase = true) -> PlatformId.DOUYU
    input.contains("xhslink.com", ignoreCase = true) || input.contains("xiaohongshu.com", ignoreCase = true) -> PlatformId.XIAOHONGSHU
    input.contains("missevan.com", ignoreCase = true) -> PlatformId.MISSEVAN
    input.contains("48.cn", ignoreCase = true) -> PlatformId.POCKET48
    else -> null
}

@Composable
fun AddStreamerDialog(
    onDismissRequest: () -> Unit,
    initialRoomInput: String = "",
) {
    val appStrings = LocalAppStrings.current
    val ms = appStrings.monitor
    val coroutineScope = rememberCoroutineScope()
    val initialGlobal = remember { MonitorHost.currentConfigOrNull() ?: MonitorConfig() }
    var selectedPlatform by remember(initialRoomInput) {
        mutableStateOf(detectPlatformFromRoomInput(initialRoomInput) ?: PlatformId.BILIBILI)
    }
    var roomInput by remember(initialRoomInput) { mutableStateOf(initialRoomInput) }
    var displayName by remember { mutableStateOf("") }
    var liveMode by remember { mutableStateOf(LiveTriggerMode.FULL_RECORD) }
    var segmentMinutes by remember { mutableIntStateOf(SEGMENT_INHERIT) }
    var replayDurationSeconds by remember { mutableIntStateOf(REPLAY_DURATION_INHERIT) }
    val initialGlobalSurge = remember(initialGlobal) { initialGlobal.effectiveReplaySurgeParams() }
    val replayAutoSaveOnSurge = INHERIT_SWITCH
    val replaySurgeCustomEnabled = false
    val replaySurgeParams = initialGlobalSurge
    var recordDanmaku by remember { mutableStateOf(initialGlobal.recordDanmaku) }
    var danmakuTouched by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isAdding by remember { mutableStateOf(false) }

    val scrollState = rememberScrollState()

    DesktopModalDialog(
        onDismissRequest = { if (!isAdding) onDismissRequest() },
        title = ms.addDialogTitle,
        subtitle = ms.addDialogSubtitle,
        width = 500.dp,
        showCloseButton = !isAdding,
        dismissOnClickOutside = !isAdding,
        confirmButton = {
            DesktopPrimaryButton(
                onClick = {
                    val trimmed = roomInput.trim()
                    if (trimmed.isEmpty()) {
                        errorMessage = ms.dialogRoomEmptyError
                        return@DesktopPrimaryButton
                    }
                    isAdding = true
                    coroutineScope.launch {
                        try {
                            val normalizedId = withContext(Dispatchers.IO) {
                                Platforms.get(selectedPlatform).normalizeRoomId(trimmed)
                            }
                            if (normalizedId == null) {
                                errorMessage = ms.dialogRoomInvalidError(selectedPlatform.localizedName(ms))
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
                            errorMessage = ms.addDialogParseFailed(e.message.orEmpty())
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
                    Text(ms.addDialogAdding)
                } else {
                    Text(ms.addDialogConfirm)
                }
            }
        },
        dismissButton = {
            DesktopSecondaryButton(
                onClick = onDismissRequest,
                enabled = !isAdding,
            ) {
                Text(appStrings.actionCancel)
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
                        text = ms.dialogPlatformLabel,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = AppleColors.LabelSecondary,
                    )
                    DesktopDropdown(
                        options = PlatformId.entries,
                        selected = selectedPlatform,
                        labelFor = { it.localizedName(ms) },
                        onSelect = {
                            selectedPlatform = it
                            errorMessage = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                val roomPlaceholder = selectedPlatform.localizedRoomPlaceholder(ms)

                // 房间号/链接
                DesktopTextField(
                    value = roomInput,
                    onValueChange = {
                        roomInput = it
                        detectPlatformFromRoomInput(it)?.let { detected ->
                            selectedPlatform = detected
                        }
                        errorMessage = null
                    },
                    label = ms.dialogRoomInputLabel,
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
                    label = ms.addDialogAliasLabel,
                    placeholder = ms.addDialogAliasPlaceholder,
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
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(AppDimens.RadiusControl)
                                .background(AppleColors.SurfaceElevated.copy(alpha = 0.55f))
                                .border(0.7.dp, AppleColors.HairlineBorder, AppDimens.RadiusControl)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = ms.addDialogReplaySurgeHint,
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                                color = AppleColors.LabelSecondary,
                            )
                        }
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
