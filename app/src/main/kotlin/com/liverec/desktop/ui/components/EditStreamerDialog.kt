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
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.labelOf
import kotlinx.coroutines.launch

/**
 * 三态开关：跟随全局 / 开 / 关。
 *
 * 为什么不用普通 Switch：普通 Switch 只有两个状态，无法表达
 * 「这个房间没有自己的主意，跟全局走」。用户改了全局设置后，
 * 那些没单独设过的房间应该跟着变，而不是被锤死在旧值上。
 */
@Composable
private fun InheritSwitchRow(
    label: String,
    hint: String,
    value: Int,
    onChange: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(
                hint,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FilterChip(
            selected = value == INHERIT_SWITCH,
            onClick = { onChange(INHERIT_SWITCH) },
            label = { Text("跟随全局", fontSize = 11.sp) },
        )
        FilterChip(
            selected = value == SWITCH_ON,
            onClick = { onChange(SWITCH_ON) },
            label = { Text("开", fontSize = 11.sp) },
        )
        FilterChip(
            selected = value == SWITCH_OFF,
            onClick = { onChange(SWITCH_OFF) },
            label = { Text("关", fontSize = 11.sp) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditStreamerDialog(
    streamer: Streamer,
    onDismissRequest: () -> Unit,
) {
    var displayName by remember { mutableStateOf(streamer.displayName) }
    var autoRecord by remember { mutableStateOf(streamer.autoRecord) }
    var selectedQuality by remember { mutableStateOf(streamer.quality) }
    var segmentMinutes by remember { mutableStateOf(streamer.segmentMinutes) }
    var recordDanmaku by remember { mutableStateOf(streamer.recordDanmaku) }
    var autoConvertToMp4 by remember { mutableStateOf(streamer.autoConvertToMp4) }
    var deleteSourceAfterConvert by remember { mutableStateOf(streamer.deleteSourceAfterConvert) }
    var autoSubtitle by remember { mutableStateOf(streamer.autoSubtitle) }
    var subtitleTranslate by remember { mutableStateOf(streamer.subtitleTranslate) }
    var subtitleEngine by remember { mutableStateOf(streamer.subtitleEngine) }
    var subtitleLanguage by remember { mutableStateOf(streamer.subtitleLanguage) }
    var recordDanmakuGift by remember { mutableStateOf(streamer.recordDanmakuGift) }
    var recordDanmakuSuperChat by remember { mutableStateOf(streamer.recordDanmakuSuperChat) }
    var keepForever by remember { mutableStateOf(streamer.keepForever) }

    var qualityExpanded by remember { mutableStateOf(false) }
    var segmentExpanded by remember { mutableStateOf(false) }
    var danmakuExpanded by remember { mutableStateOf(false) }
    var engineExpanded by remember { mutableStateOf(false) }
    var languageExpanded by remember { mutableStateOf(false) }

    val platform = Platforms.get(streamer.platform)
    val qualityOptions = platform.qualityOptions

    val scope = rememberCoroutineScope()
    // 探测结果跟着 `selectedQuality` 一起作废：那句结论说的是「你要 X，给到 Y」，
    // 用户换了一档之后它还留着，就是在拿旧问题的答案回答新问题
    var probe by remember(selectedQuality) { mutableStateOf<QualityProbe?>(null) }
    var probing by remember(selectedQuality) { mutableStateOf(false) }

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
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 4.dp),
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
                ExposedDropdownMenuBox(
                    expanded = qualityExpanded,
                    onExpandedChange = { qualityExpanded = !qualityExpanded },
                ) {
                    val currentLabel = qualityOptions.firstOrNull { it.code == selectedQuality }?.label
                        ?: if (selectedQuality == QUALITY_AUTO) "最高画质 (默认)" else "档位 $selectedQuality"

                    OutlinedTextField(
                        value = currentLabel,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("录制画质偏好") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = qualityExpanded) },
                        modifier = Modifier.menuAnchor().fillMaxWidth(),
                    )
                    ExposedDropdownMenu(
                        expanded = qualityExpanded,
                        onDismissRequest = { qualityExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("最高画质 (默认)") },
                            onClick = {
                                selectedQuality = QUALITY_AUTO
                                qualityExpanded = false
                            },
                        )
                        qualityOptions.forEach { opt ->
                            DropdownMenuItem(
                                text = { Text(opt.label) },
                                onClick = {
                                    selectedQuality = opt.code
                                    qualityExpanded = false
                                },
                            )
                        }
                    }
                }

                // 画质探测：直接问平台「这个房间现在到底给到哪一档」
                OutlinedButton(
                    enabled = !probing,
                    onClick = {
                        probing = true
                        probe = null
                        scope.launch {
                            probe = probeQuality(platform, streamer.roomId, selectedQuality)
                            probing = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (probing) "正在问平台…" else "测一下这个房间现在给什么画质")
                }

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

                // 分段时长
                ExposedDropdownMenuBox(
                    expanded = segmentExpanded,
                    onExpandedChange = { segmentExpanded = !segmentExpanded },
                ) {
                    val segLabel = if (segmentMinutes == SEGMENT_INHERIT) "跟随全局默认" else "${segmentMinutes} 分钟"
                    OutlinedTextField(
                        value = segLabel,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("录制分段时长") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = segmentExpanded) },
                        modifier = Modifier.menuAnchor().fillMaxWidth(),
                    )
                    ExposedDropdownMenu(
                        expanded = segmentExpanded,
                        onDismissRequest = { segmentExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("跟随全局默认") },
                            onClick = {
                                segmentMinutes = SEGMENT_INHERIT
                                segmentExpanded = false
                            },
                        )
                        listOf(5, 10, 30, 60, 120).forEach { mins ->
                            DropdownMenuItem(
                                text = { Text("${mins} 分钟") },
                                onClick = {
                                    segmentMinutes = mins
                                    segmentExpanded = false
                                },
                            )
                        }
                    }
                }

                // 弹幕录制
                ExposedDropdownMenuBox(
                    expanded = danmakuExpanded,
                    onExpandedChange = { danmakuExpanded = !danmakuExpanded },
                ) {
                    val danmakuLabel = when (recordDanmaku) {
                        DANMAKU_INHERIT -> "跟随全局默认"
                        DANMAKU_ON -> "录制弹幕"
                        DANMAKU_OFF -> "不录弹幕"
                        else -> "跟随全局默认"
                    }
                    OutlinedTextField(
                        value = danmakuLabel,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("弹幕抓取设置") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = danmakuExpanded) },
                        modifier = Modifier.menuAnchor().fillMaxWidth(),
                    )
                    ExposedDropdownMenu(
                        expanded = danmakuExpanded,
                        onDismissRequest = { danmakuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("跟随全局默认") },
                            onClick = {
                                recordDanmaku = DANMAKU_INHERIT
                                danmakuExpanded = false
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("录制弹幕") },
                            onClick = {
                                recordDanmaku = DANMAKU_ON
                                danmakuExpanded = false
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("不录弹幕") },
                            onClick = {
                                recordDanmaku = DANMAKU_OFF
                                danmakuExpanded = false
                            },
                        )
                    }
                }

                if (recordDanmaku != DANMAKU_OFF) {
                    InheritSwitchRow(
                        label = "录制礼物消息",
                        hint = "是否将送礼消息记录进弹幕文件",
                        value = recordDanmakuGift,
                        onChange = { recordDanmakuGift = it },
                    )
                    InheritSwitchRow(
                        label = "录制醒目留言 (SC)",
                        hint = "是否录制观众醒目留言/打赏留言",
                        value = recordDanmakuSuperChat,
                        onChange = { recordDanmakuSuperChat = it },
                    )
                }

                // 录制完后的自动处理（房间级）
                Text("录制后处理", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                InheritSwitchRow(
                    label = "录完自动转封装 MP4",
                    hint = "FLV 无损转成 MP4，不重新编码",
                    value = autoConvertToMp4,
                    onChange = { autoConvertToMp4 = it },
                )
                InheritSwitchRow(
                    label = "转完删掉 FLV 源文件",
                    hint = "只在转封装成功后才删，节省磁盘",
                    value = deleteSourceAfterConvert,
                    onChange = { deleteSourceAfterConvert = it },
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // 录制期自动字幕（房间级）
                Text("录制期自动字幕", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                InheritSwitchRow(
                    label = "边录边识别字幕",
                    hint = "每个分段封口后自动进行语音识别，占 CPU",
                    value = autoSubtitle,
                    onChange = { autoSubtitle = it },
                )

                // 识别引擎
                ExposedDropdownMenuBox(
                    expanded = engineExpanded,
                    onExpandedChange = { engineExpanded = !engineExpanded },
                ) {
                    val engineLabel = when (subtitleEngine) {
                        "local_sensevoice" -> "本地 SenseVoice"
                        "generic_openai" -> "Whisper / 通用 OpenAI"
                        else -> "跟随全局默认"
                    }
                    OutlinedTextField(
                        value = engineLabel,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("字幕识别引擎") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = engineExpanded) },
                        modifier = Modifier.menuAnchor().fillMaxWidth(),
                    )
                    ExposedDropdownMenu(
                        expanded = engineExpanded,
                        onDismissRequest = { engineExpanded = false },
                    ) {
                        listOf(
                            "" to "跟随全局默认",
                            "local_sensevoice" to "本地 SenseVoice",
                            "generic_openai" to "Whisper / 通用 OpenAI",
                        ).forEach { (value, label) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = {
                                    subtitleEngine = value
                                    engineExpanded = false
                                },
                            )
                        }
                    }
                }

                // 识别语言
                ExposedDropdownMenuBox(
                    expanded = languageExpanded,
                    onExpandedChange = { languageExpanded = !languageExpanded },
                ) {
                    val languageLabel = when (subtitleLanguage) {
                        "auto" -> "自动检测"
                        "zh" -> "中文 (普通话)"
                        "en" -> "英语"
                        "ja" -> "日语"
                        "ko" -> "韩语"
                        "yue" -> "粤语"
                        else -> "跟随全局默认"
                    }
                    OutlinedTextField(
                        value = languageLabel,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("字幕识别语言") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = languageExpanded) },
                        modifier = Modifier.menuAnchor().fillMaxWidth(),
                    )
                    ExposedDropdownMenu(
                        expanded = languageExpanded,
                        onDismissRequest = { languageExpanded = false },
                    ) {
                        listOf(
                            "" to "跟随全局默认",
                            "auto" to "自动检测",
                            "zh" to "中文 (普通话)",
                            "en" to "英语",
                            "ja" to "日语",
                            "ko" to "韩语",
                            "yue" to "粤语",
                        ).forEach { (value, label) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = {
                                    subtitleLanguage = value
                                    languageExpanded = false
                                },
                            )
                        }
                    }
                }

                // 监控触发模式：自动录制 vs 仅检测开播
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("开播触发动作", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = autoRecord,
                            onClick = { autoRecord = true },
                            label = { Text("自动录制") },
                            leadingIcon = if (autoRecord) { { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(14.dp)) } } else null,
                            modifier = Modifier.weight(1f),
                        )
                        FilterChip(
                            selected = !autoRecord,
                            onClick = { autoRecord = false },
                            label = { Text("仅检测提醒") },
                            leadingIcon = if (!autoRecord) { { Icon(Icons.Default.NotificationsActive, contentDescription = null, modifier = Modifier.size(14.dp)) } } else null,
                            modifier = Modifier.weight(1f),
                        )
                    }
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
                        Switch(
                            checked = keepForever,
                            onCheckedChange = { keepForever = it },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    MonitorHost.store.upsert(
                        streamer.copy(
                            displayName = displayName.trim(),
                            quality = selectedQuality,
                            segmentMinutes = segmentMinutes,
                            recordDanmaku = recordDanmaku,
                            autoRecord = autoRecord,
                            autoConvertToMp4 = autoConvertToMp4,
                            deleteSourceAfterConvert = deleteSourceAfterConvert,
                            autoSubtitle = autoSubtitle,
                            subtitleTranslate = subtitleTranslate,
                            subtitleEngine = subtitleEngine,
                            subtitleLanguage = subtitleLanguage,
                            recordDanmakuGift = recordDanmakuGift,
                            recordDanmakuSuperChat = recordDanmakuSuperChat,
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
