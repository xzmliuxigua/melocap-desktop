package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.recorder.RecordingController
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
    val coroutineScope = rememberCoroutineScope()
    var selectedPlatform by remember { mutableStateOf(PlatformId.BILIBILI) }
    var roomInput by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isStarting by remember { mutableStateOf(false) }

    DesktopModalDialog(
        onDismissRequest = { if (!isStarting) onDismissRequest() },
        title = "手动录制",
        subtitle = "输入房间号或直播链接即可开录，不需要先添加到监控列表",
        width = 450.dp,
        showCloseButton = !isStarting,
        dismissOnClickOutside = !isStarting,
        confirmButton = {
            DesktopPrimaryButton(
                onClick = {
                    val trimmed = roomInput.trim()
                    if (trimmed.isEmpty()) {
                        errorMessage = "请输入房间号或链接"
                        return@DesktopPrimaryButton
                    }
                    isStarting = true
                    coroutineScope.launch {
                        try {
                            val normalizedId = withContext(Dispatchers.IO) {
                                Platforms.get(selectedPlatform).normalizeRoomId(trimmed)
                            }
                            if (normalizedId == null) {
                                errorMessage = "无法识别该 ${selectedPlatform.displayName} 房间号或链接"
                                isStarting = false
                                return@launch
                            }

                            val started = RecordingController.start(
                                platform = selectedPlatform,
                                roomInput = normalizedId,
                                key = "${selectedPlatform.key}:$normalizedId",
                                streamerId = null,
                                displayName = null,
                                automatic = false,
                                quality = QUALITY_AUTO,
                            )
                            if (started) {
                                onStarted("${selectedPlatform.displayName} 房间 $normalizedId 已开始录制")
                                onDismissRequest()
                            } else {
                                errorMessage = "该房间已在录制中"
                                isStarting = false
                            }
                        } catch (e: Exception) {
                            errorMessage = "启动失败：${e.message}"
                            isStarting = false
                        }
                    }
                },
                enabled = !isStarting,
            ) {
                Text(if (isStarting) "启动中…" else "开始录制")
            }
        },
        dismissButton = {
            DesktopSecondaryButton(onClick = onDismissRequest, enabled = !isStarting) {
                Text("取消")
            }
        },
    ) {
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
                onSelect = {
                    selectedPlatform = it
                    errorMessage = null
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        val roomPlaceholder = when (selectedPlatform) {
            PlatformId.BILIBILI -> "例如 21452505 或 https://live.bilibili.com/21452505"
            PlatformId.DOUYIN -> "例如 738123456 或 https://live.douyin.com/xxx"
            PlatformId.KUAISHOU -> "例如 5529681094 或 https://live.kuaishou.com/u/xxx"
            PlatformId.HUYA -> "例如 991111 或 https://www.huya.com/xxx"
            PlatformId.DOUYU -> "例如 123456 或 https://www.douyu.com/xxx"
            PlatformId.XIAOHONGSHU -> "例如 xhslink.com 分享短链或直播间网址"
            PlatformId.CHANNELS -> "粘贴微信视频号嗅探直链或任意 FLV/M3U8 网址"
            PlatformId.MISSEVAN -> "例如 363869647 或 https://fm.missevan.com/live/363869647"
        }

        DesktopTextField(
            value = roomInput,
            onValueChange = {
                roomInput = it
                errorMessage = null
            },
            label = "房间号 / 链接",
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
                    text = "不知道怎么拿视频号 FLV 直链？打开内置监听，在电脑微信进直播间即可自动抓流",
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
                    Text("一键监听", fontSize = 11.sp)
                }
            }
        }
    }
}
