package com.liverec.desktop.ui.components
import com.liverec.desktop.platform.localizedName
import com.liverec.desktop.platform.localizedRoomPlaceholder

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.DANMAKU_INHERIT
import com.liverec.desktop.data.SEGMENT_INHERIT
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.recorder.RoomOverrides
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 手动录制：输房间号，点开始。
 *
 * 和自动监控是同一套录制内核（都走 [RecordingController] /
 * 不得在这里另写一份录制逻辑。它们的区别只在「谁来发起」：
 * 自动监控由 MonitorEngine 调度，手动录制由用户直接点。
 */
@Composable
fun ManualRecordDialog(
    onDismissRequest: () -> Unit,
    onStarted: (String) -> Unit,
    onOpenChannelsSniffer: (() -> Unit)? = null,
) {
    val appStrings = LocalAppStrings.current
    val ms = appStrings.monitor
    val coroutineScope = rememberCoroutineScope()
    var selectedPlatform by remember { mutableStateOf(PlatformId.BILIBILI) }
    var roomInput by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isStarting by remember { mutableStateOf(false) }

    DesktopModalDialog(
        onDismissRequest = { if (!isStarting) onDismissRequest() },
        title = ms.manualDialogTitle,
        subtitle = ms.manualDialogSubtitle,
        width = 450.dp,
        showCloseButton = !isStarting,
        dismissOnClickOutside = !isStarting,
        confirmButton = {
            DesktopPrimaryButton(
                onClick = {
                    val trimmed = roomInput.trim()
                    if (trimmed.isEmpty()) {
                        errorMessage = ms.dialogRoomEmptyError
                        return@DesktopPrimaryButton
                    }
                    isStarting = true
                    coroutineScope.launch {
                        try {
                            val normalizedId = withContext(Dispatchers.IO) {
                                Platforms.get(selectedPlatform).normalizeRoomId(trimmed)
                            }
                            if (normalizedId == null) {
                                errorMessage = ms.dialogRoomInvalidError(selectedPlatform.localizedName(ms))
                                isStarting = false
                                return@launch
                            }

                            val saved = runCatching { MonitorHost.store.find(selectedPlatform, normalizedId) }.getOrNull()
                            val started = RecordingController.start(
                                platform = selectedPlatform,
                                roomInput = normalizedId,
                                key = "${selectedPlatform.key}:$normalizedId",
                                streamerId = saved?.id,
                                displayName = saved?.label,
                                automatic = false,
                                quality = saved?.quality ?: QUALITY_AUTO,
                                perRoomSegmentMinutes = saved?.segmentMinutes ?: SEGMENT_INHERIT,
                                perRoomRecordDanmaku = saved?.recordDanmaku ?: DANMAKU_INHERIT,
                                overrides = saved?.let { RoomOverrides.of(it) } ?: RoomOverrides(),
                            )
                            if (started) {
                                if (saved != null) {
                                    runCatching { MonitorHost.cancelSkipCurrentLive(saved.id, triggerCheck = false) }
                                }
                                onStarted(ms.manualDialogStartedToast(selectedPlatform.localizedName(ms), normalizedId))
                                onDismissRequest()
                            } else {
                                errorMessage = ms.manualDialogAlreadyRecording
                                isStarting = false
                            }
                        } catch (e: Exception) {
                            errorMessage = ms.manualDialogStartFailed(e.message.orEmpty())
                            isStarting = false
                        }
                    }
                },
                enabled = !isStarting,
            ) {
                Text(if (isStarting) ms.manualDialogStarting else ms.manualDialogConfirm)
            }
        },
        dismissButton = {
            DesktopSecondaryButton(onClick = onDismissRequest, enabled = !isStarting) {
                Text(appStrings.actionCancel)
            }
        },
    ) {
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

        DesktopTextField(
            value = roomInput,
            onValueChange = {
                roomInput = it
                errorMessage = null
            },
            label = ms.dialogRoomPlaceholderShortLabel,
            placeholder = roomPlaceholder,
            singleLine = true,
            isError = errorMessage != null,
            supportingText = errorMessage,
            modifier = Modifier.fillMaxWidth(),
        )

        if (selectedPlatform == PlatformId.CHANNELS && onOpenChannelsSniffer != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(AppDimens.RadiusControl)
                    .background(AppleColors.AccentSoft)
                    .border(0.8.dp, AppleColors.Accent.copy(alpha = 0.32f), AppDimens.RadiusControl)
                    .padding(horizontal = 11.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = ms.manualDialogChannelsHint,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = AppleColors.LabelPrimary,
                    modifier = Modifier.weight(1f),
                )
                DesktopSecondaryButton(
                    onClick = onOpenChannelsSniffer,
                    enabled = !isStarting,
                    modifier = Modifier.height(28.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Text(
                        text = ms.manualDialogChannelsButton,
                        fontSize = 11.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
