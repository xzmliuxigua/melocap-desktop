package com.liverec.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.labelOf
import com.liverec.desktop.ui.theme.AppleColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 单主播直觉式开关行：默认直接显示当前生效值（含全局设置），用户可随时单独切换。
 */
@Composable
private fun StreamerToggleRow(
    label: String,
    hint: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = AppleColors.LabelPrimary)
            Text(
                hint,
                fontSize = 11.sp,
                color = AppleColors.LabelSecondary,
            )
        }
        DesktopSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
fun EditStreamerDialog(
    streamer: Streamer,
    onDismissRequest: () -> Unit,
) {
    val initialGlobal = remember(streamer.id) { MonitorHost.config.value }
    var displayName by remember(streamer.id) { mutableStateOf(streamer.displayName) }
    var autoRecord by remember(streamer.id) { mutableStateOf(streamer.autoRecord) }
    var selectedQuality by remember(streamer.id) { mutableStateOf(streamer.quality) }
    var segmentMinutes by remember(streamer.id) {
        mutableStateOf(effectiveSegmentMinutes(streamer.segmentMinutes, initialGlobal.segmentMinutes))
    }
    var segmentTouched by remember(streamer.id) { mutableStateOf(false) }
    var recordDanmaku by remember(streamer.id) {
        mutableStateOf(effectiveRecordDanmaku(streamer.recordDanmaku, initialGlobal.recordDanmaku))
    }
    var danmakuTouched by remember(streamer.id) { mutableStateOf(false) }
    var autoConvertToMp4 by remember(streamer.id) {
        mutableStateOf(effectiveSwitch(streamer.autoConvertToMp4, initialGlobal.autoConvertToMp4))
    }
    var mp4Touched by remember(streamer.id) { mutableStateOf(false) }
    var deleteSourceAfterConvert by remember(streamer.id) {
        mutableStateOf(effectiveSwitch(streamer.deleteSourceAfterConvert, initialGlobal.deleteSourceAfterConvert))
    }
    var deleteSourceTouched by remember(streamer.id) { mutableStateOf(false) }
    var recordDanmakuGift by remember(streamer.id) {
        mutableStateOf(effectiveSwitch(streamer.recordDanmakuGift, initialGlobal.recordDanmakuGift))
    }
    var giftTouched by remember(streamer.id) { mutableStateOf(false) }
    var recordDanmakuSuperChat by remember(streamer.id) {
        mutableStateOf(effectiveSwitch(streamer.recordDanmakuSuperChat, initialGlobal.recordDanmakuSuperChat))
    }
    var scTouched by remember(streamer.id) { mutableStateOf(false) }
    var keepForever by remember(streamer.id) { mutableStateOf(streamer.keepForever) }

    val platform = Platforms.get(streamer.platform)
    val qualityOptions = platform.qualityOptions
    val qualityChoices = remember(qualityOptions) { listOf(QUALITY_AUTO) + qualityOptions.map { it.code } }
    val segmentChoices = remember(segmentMinutes) {
        (MonitorConfig.SEGMENT_MINUTE_CHOICES + segmentMinutes).distinct()
    }
    val triggerModes = remember { listOf(true, false) }
    val scrollState = rememberScrollState()

    val scope = rememberCoroutineScope()
    // 探测结果跟着 `selectedQuality` 一起作废：那句结论说的是「你要 X，给到 Y」，
    // 用户换了一档之后它还留着，就是在拿旧问题的答案回答新问题
    var probe by remember(streamer.id, selectedQuality) { mutableStateOf<QualityProbe?>(null) }
    var probing by remember(streamer.id, selectedQuality) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PlatformBadge(streamer.platform)
                Text("配置主播设置")
            }
        },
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
                        .animateContentSize(AppMotion.ExpandSpring)
                        .padding(top = 4.dp, bottom = 4.dp, end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "房间号：${streamer.roomId}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    // 备注名称
                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { displayName = it },
                        label = { Text("主播备注名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    // 画质偏好
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "录制画质偏好",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = AppleColors.LabelSecondary,
                        )
                        DesktopDropdown(
                            options = qualityChoices,
                            selected = selectedQuality,
                            labelFor = { code ->
                                qualityOptions.firstOrNull { it.code == code }?.label
                                    ?: if (code == QUALITY_AUTO) "最高画质 (默认)" else "档位 $code"
                            },
                            onSelect = { selectedQuality = it },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    // 画质探测：直接问平台「这个房间现在到底给到哪一档」
                    DesktopSecondaryButton(
                        enabled = !probing,
                        onClick = {
                            probing = true
                            probe = null
                            scope.launch {
                                try {
                                    probe = withContext(Dispatchers.IO) {
                                        probeQuality(platform, streamer.roomId, selectedQuality)
                                    }
                                } finally {
                                    probing = false
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(34.dp),
                    ) {
                        Text(
                            if (probing) "正在问平台…" else "测一下这个房间现在给什么画质",
                            fontSize = 12.sp,
                            color = AppleColors.LabelPrimary,
                        )
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = probe != null,
                        enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
                        exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
                    ) {
                        probe?.let { result ->
                            Text(
                                text = qualityProbeText(
                                    requested = selectedQuality,
                                    requestedLabel = qualityOptions.labelOf(selectedQuality),
                                    probe = result,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = when (result) {
                                    is QualityProbe.Failed -> MaterialTheme.colorScheme.error
                                    QualityProbe.Offline -> MaterialTheme.colorScheme.outline
                                    is QualityProbe.Ok -> MaterialTheme.colorScheme.onSurface
                                },
                            )
                        }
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
                    StreamerToggleRow(
                        label = "录制直播弹幕",
                        hint = "实时保存弹幕流，分段结束自动生成 ASS / XML",
                        checked = recordDanmaku,
                        onCheckedChange = {
                            recordDanmaku = it
                            danmakuTouched = true
                        },
                    )

                    androidx.compose.animation.AnimatedVisibility(
                        visible = recordDanmaku,
                        enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
                        exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            StreamerToggleRow(
                                label = "录制礼物消息",
                                hint = "是否将送礼消息记录进弹幕文件",
                                checked = recordDanmakuGift,
                                onCheckedChange = {
                                    recordDanmakuGift = it
                                    giftTouched = true
                                },
                            )
                            StreamerToggleRow(
                                label = "录制醒目留言 (SC)",
                                hint = "是否录制观众醒目留言/打赏留言",
                                checked = recordDanmakuSuperChat,
                                onCheckedChange = {
                                    recordDanmakuSuperChat = it
                                    scTouched = true
                                },
                            )
                        }
                    }

                    // 录制完后的自动处理（房间级）
                    Text("录制后处理", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    StreamerToggleRow(
                        label = "录完自动转封装 MP4",
                        hint = "FLV 无损转成 MP4，不重新编码",
                        checked = autoConvertToMp4,
                        onCheckedChange = {
                            autoConvertToMp4 = it
                            mp4Touched = true
                        },
                    )
                    StreamerToggleRow(
                        label = "转完删掉 FLV 源文件",
                        hint = "只在转封装成功后才删，节省磁盘",
                        checked = deleteSourceAfterConvert,
                        onCheckedChange = {
                            deleteSourceAfterConvert = it
                            deleteSourceTouched = true
                        },
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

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

                    // 免清理保护 / 永久保留
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text("免清理保护 / 永久保留", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(
                                    "开启后，磁盘自动清理策略（按容量或按天数）将永久豁免本主播的录像，绝不自动删除",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            DesktopSwitch(
                                checked = keepForever,
                                onCheckedChange = { keepForever = it },
                            )
                        }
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
                    MonitorHost.store.upsert(
                        streamer.copy(
                            displayName = displayName.trim(),
                            quality = selectedQuality,
                            segmentMinutes = if (segmentTouched) segmentMinutes else streamer.segmentMinutes,
                            recordDanmaku = if (danmakuTouched) {
                                if (recordDanmaku) DANMAKU_ON else DANMAKU_OFF
                            } else {
                                streamer.recordDanmaku
                            },
                            autoRecord = autoRecord,
                            autoConvertToMp4 = if (mp4Touched) {
                                if (autoConvertToMp4) SWITCH_ON else SWITCH_OFF
                            } else {
                                streamer.autoConvertToMp4
                            },
                            deleteSourceAfterConvert = if (deleteSourceTouched) {
                                if (deleteSourceAfterConvert) SWITCH_ON else SWITCH_OFF
                            } else {
                                streamer.deleteSourceAfterConvert
                            },
                            recordDanmakuGift = if (giftTouched) {
                                if (recordDanmakuGift) SWITCH_ON else SWITCH_OFF
                            } else {
                                streamer.recordDanmakuGift
                            },
                            recordDanmakuSuperChat = if (scTouched) {
                                if (recordDanmakuSuperChat) SWITCH_ON else SWITCH_OFF
                            } else {
                                streamer.recordDanmakuSuperChat
                            },
                            keepForever = keepForever,
                        ),
                    )
                    onDismissRequest()
                },
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text("取消")
            }
        },
    )
}
