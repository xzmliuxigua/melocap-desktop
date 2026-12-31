package com.liverec.desktop.ui.components
import com.liverec.desktop.platform.localizedName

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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.*
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.QualityOption
import com.liverec.desktop.platform.labelOf
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.screens.localizeQualityLabel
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
internal fun StreamerDanmakuToggle(
    mode: LiveTriggerMode,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val ms = com.liverec.desktop.ui.i18n.LocalAppStrings.current.monitor
    StreamerToggleRow(
        label = ms.danmakuToggleLabel,
        hint = if (mode == LiveTriggerMode.INSTANT_REPLAY) {
            ms.danmakuToggleHintReplay
        } else {
            ms.danmakuToggleHintRecord
        },
        checked = checked,
        onCheckedChange = onCheckedChange,
    )
}

internal fun buildQualityChoices(qualityOptions: List<QualityOption>): List<Int> =
    (listOf(QUALITY_AUTO) + qualityOptions.map { it.code }).distinct()

@Composable
fun EditStreamerDialog(
    streamer: Streamer,
    onDismissRequest: () -> Unit,
    globalConfig: MonitorConfig? = null,
    onSave: ((Streamer) -> Unit)? = null,
) {
    val language = LocalAppLanguage.current
    val ms = LocalAppStrings.current.monitor
    val initialGlobal = remember(streamer.id, globalConfig) { globalConfig ?: MonitorHost.config.value }
    var displayName by remember(streamer.id) { mutableStateOf(streamer.displayName) }
    var liveMode by remember(streamer.id) { mutableStateOf(streamer.liveMode) }
    var selectedQuality by remember(streamer.id) { mutableStateOf(streamer.quality) }
    var segmentMinutes by remember(streamer.id) { mutableIntStateOf(streamer.segmentMinutes) }
    var replayDurationSeconds by remember(streamer.id) { mutableIntStateOf(streamer.replayDurationSeconds) }
    val initialGlobalSurge = remember(streamer.id, initialGlobal) { initialGlobal.effectiveReplaySurgeParams() }
    var replayAutoSaveOnSurge by remember(streamer.id) { mutableIntStateOf(streamer.replayAutoSaveOnSurge) }
    var replaySurgeCustomEnabled by remember(streamer.id) { mutableStateOf(streamer.replaySurgeCustomEnabled) }
    var replaySurgeParams by remember(streamer.id) {
        mutableStateOf(
            if (streamer.replaySurgeCustomEnabled) streamer.replaySurgePolicy().params else initialGlobalSurge,
        )
    }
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
    var autoUploadBilibili by remember(streamer.id) {
        mutableStateOf(effectiveSwitch(streamer.autoUploadBilibili, initialGlobal.bilibiliUpload.autoUploadEnabled))
    }
    var uploadTouched by remember(streamer.id) { mutableStateOf(false) }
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
    val qualityChoices = remember(qualityOptions) { buildQualityChoices(qualityOptions) }
    val scrollState = rememberScrollState()

    val scope = rememberCoroutineScope()
    // 探测结果跟着 `selectedQuality` 一起作废：那句结论说的是「你要 X，给到 Y」，
    // 用户换了一档之后它还留着，就是在拿旧问题的答案回答新问题
    var probe by remember(streamer.id, selectedQuality) { mutableStateOf<QualityProbe?>(null) }
    var probing by remember(streamer.id, selectedQuality) { mutableStateOf(false) }

    DesktopModalDialog(
        onDismissRequest = onDismissRequest,
        title = tr("配置主播设置"),
        subtitle = tr("{0} · 房间 {1}", streamer.platform.localizedName(ms), streamer.roomId),
        width = 520.dp,
        confirmButton = {
            DesktopPrimaryButton(
                onClick = {
                    val cleanSurge = replaySurgeParams.sanitized()
                    val updated = streamer.withLiveMode(liveMode).copy(
                        displayName = displayName.trim(),
                        quality = selectedQuality,
                        segmentMinutes = segmentMinutes,
                        replayDurationSeconds = replayDurationSeconds,
                        replayAutoSaveOnSurge = replayAutoSaveOnSurge,
                        replaySurgeCustomEnabled = replaySurgeCustomEnabled,
                        replaySurgeWindowSeconds = cleanSurge.windowSeconds,
                        replaySurgeMinBurstCount = cleanSurge.minBurstCount,
                        replaySurgeMinMultiplier = cleanSurge.minMultiplier,
                        recordDanmaku = if (danmakuTouched) {
                            if (recordDanmaku) DANMAKU_ON else DANMAKU_OFF
                        } else {
                            streamer.recordDanmaku
                        },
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
                        autoUploadBilibili = if (uploadTouched) {
                            if (autoUploadBilibili) SWITCH_ON else SWITCH_OFF
                        } else {
                            streamer.autoUploadBilibili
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
                    )
                    if (onSave != null) {
                        onSave(updated)
                    } else {
                        MonitorHost.store.upsert(updated)
                    }
                    onDismissRequest()
                },
            ) {
                Text(tr("保存"))
            }
        },
        dismissButton = {
            DesktopSecondaryButton(onClick = onDismissRequest) {
                Text(tr("取消"))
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
                    .animateContentSize(AppMotion.ExpandSpring)
                    .padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PlatformBadge(streamer.platform)
                    Text(
                        text = tr("房间 {0}", streamer.roomId),
                        fontSize = 12.sp,
                        color = AppleColors.LabelSecondary,
                    )
                }

                // 备注名称
                DesktopTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    label = tr("主播备注名称"),
                    placeholder = tr("输入自定义昵称，留空显示房间原名"),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                // 画质偏好
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = tr("录制画质偏好"),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = AppleColors.LabelSecondary,
                    )
                    DesktopDropdown(
                        options = qualityChoices,
                        selected = selectedQuality,
                        labelFor = { code ->
                            qualityOptions.firstOrNull { it.code == code }?.label?.let { localizeQualityLabel(it, ms) }
                                ?: if (code == QUALITY_AUTO) I18nCatalog.tr(language, "最高画质 (默认)") else I18nCatalog.format(language, "档位 {0}", code)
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
                        if (probing) tr("正在问平台…") else tr("测一下这个房间现在给什么画质"),
                        fontSize = 12.sp,
                        color = AppleColors.LabelPrimary,
                    )
                }

                AnimatedVisibility(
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
                                language = language,
                                platform = streamer.platform,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = when (result) {
                                is QualityProbe.Failed -> AppleColors.DangerText
                                QualityProbe.Offline -> AppleColors.LabelSecondary
                                is QualityProbe.Ok -> MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                }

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

                    AnimatedVisibility(
                        visible = recordDanmaku,
                        enter = fadeIn(tween(180)) + expandVertically(AppMotion.ExpandSpring),
                        exit = fadeOut(tween(120)) + shrinkVertically(AppMotion.ExpandSpring),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            StreamerToggleRow(
                                label = tr("录制礼物消息"),
                                hint = tr("是否将送礼消息记录进弹幕文件"),
                                checked = recordDanmakuGift,
                                onCheckedChange = {
                                    recordDanmakuGift = it
                                    giftTouched = true
                                },
                            )
                            StreamerToggleRow(
                                label = tr("录制醒目留言 (SC)"),
                                hint = tr("是否录制观众醒目留言/打赏留言"),
                                checked = recordDanmakuSuperChat,
                                onCheckedChange = {
                                    recordDanmakuSuperChat = it
                                    scTouched = true
                                },
                            )
                        }
                    }
                }

                if (liveMode == LiveTriggerMode.FULL_RECORD) {
                    HorizontalDivider(color = AppleColors.HairlineBorder)
                    Text(tr("录制后处理"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    StreamerToggleRow(
                        label = tr("录完自动转封装 MP4"),
                        hint = tr("FLV 无损转成 MP4，不重新编码"),
                        checked = autoConvertToMp4,
                        onCheckedChange = {
                            autoConvertToMp4 = it
                            mp4Touched = true
                        },
                    )
                    StreamerToggleRow(
                        label = tr("转完删掉 FLV 源文件"),
                        hint = tr("只在转封装成功后才删，节省磁盘"),
                        checked = deleteSourceAfterConvert,
                        onCheckedChange = {
                            deleteSourceAfterConvert = it
                            deleteSourceTouched = true
                        },
                    )
                    StreamerToggleRow(
                        label = tr("录完自动投稿到 B 站"),
                        hint = tr("按「设置 → 平台账号」中的 B 站投稿模板自动上传本主播录播"),
                        checked = autoUploadBilibili,
                        onCheckedChange = {
                            autoUploadBilibili = it
                            uploadTouched = true
                        },
                    )
                }
                StreamerToggleRow(
                    label = tr("免清理保护 / 永久保留"),
                    hint = tr("开启后，磁盘自动清理策略（按容量或按天数）将永久豁免本主播的录像，绝不自动删除"),
                    checked = keepForever,
                    onCheckedChange = { keepForever = it },
                )
            }
            AppVerticalScrollbar(
                scrollState = scrollState,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}
