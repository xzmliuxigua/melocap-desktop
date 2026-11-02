package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.recorder.SessionSummary
import com.liverec.desktop.ui.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickClipDialog(
    sessionSummary: SessionSummary,
    onDismissRequest: () -> Unit,
    onClipGenerated: () -> Unit = {},
) {
    val coroutineScope = rememberCoroutineScope()
    var startInput by remember { mutableStateOf("00:00:00") }
    var durationSeconds by remember { mutableLongStateOf(60L) }
    var exporting by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    var burnSubtitles by remember { mutableStateOf(false) }
    var burnDanmaku by remember { mutableStateOf(false) }

    var existingClips by remember {
        mutableStateOf(RecordingStorage.clipsIn(sessionSummary.dir))
    }

    val targetVideo = remember(sessionSummary) {
        RecordingStorage.bestVideoIn(sessionSummary.dir)
            ?: RecordingStorage.segments(sessionSummary.dir).firstOrNull()
    }

    val cues = remember(sessionSummary, targetVideo) {
        com.liverec.desktop.translate.loadCuesFor(targetVideo, sessionSummary.dir)
    }
    val hasDanmaku = remember(sessionSummary) {
        com.liverec.desktop.danmaku.DanmakuStore.hasDanmaku(sessionSummary.dir)
    }

    Dialog(onDismissRequest = onDismissRequest) {
        Surface(
            modifier = Modifier
                .width(580.dp)
                .clip(RoundedCornerShape(16.dp)),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // 顶部标题
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCut,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "无损视频切片提取",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    IconButton(onClick = onDismissRequest) {
                        Icon(imageVector = Icons.Default.Close, contentDescription = "关闭")
                    }
                }

                Text(
                    text = "基于关键帧秒级无损提取精彩片段（免重新编码，0秒极速导出）。\n所属录播：${sessionSummary.meta?.label ?: sessionSummary.title}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (targetVideo == null) {
                    Text(
                        text = "未在该场次目录找到可截取的视频文件（FLV/MP4）",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    // 起始时间输入
                    OutlinedTextField(
                        value = startInput,
                        onValueChange = { startInput = it },
                        label = { Text("截取起始时间点 (时:分:秒 或 分:秒)") },
                        placeholder = { Text("例如 00:05:00 或 05:00") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        leadingIcon = { Icon(Icons.Default.Schedule, contentDescription = null) },
                    )

                    // 截取时长预设选择
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "截取片段时长：${formatDurationSec(durationSeconds)}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                15L to "15 秒",
                                30L to "30 秒",
                                60L to "1 分钟",
                                180L to "3 分钟",
                                300L to "5 分钟",
                            ).forEach { (sec, label) ->
                                FilterChip(
                                    selected = durationSeconds == sec,
                                    onClick = { durationSeconds = sec },
                                    label = { Text(label) },
                                )
                            }
                        }
                    }

                    // 画面压制选项
                    if (cues.isNotEmpty() || hasDanmaku) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "画面压制选项",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            if (cues.isNotEmpty()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.clickable { burnSubtitles = !burnSubtitles },
                                ) {
                                    Checkbox(checked = burnSubtitles, onCheckedChange = { burnSubtitles = it })
                                    Spacer(Modifier.width(6.dp))
                                    Text("将同期字幕硬压制烧录进画面 (${cues.size} 句字幕)", fontSize = 12.sp)
                                }
                            }
                            if (hasDanmaku) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.clickable { burnDanmaku = !burnDanmaku },
                                ) {
                                    Checkbox(checked = burnDanmaku, onCheckedChange = { burnDanmaku = it })
                                    Spacer(Modifier.width(6.dp))
                                    Text("将同期弹幕硬压制烧录进画面", fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    // 导出操作
                    Button(
                        onClick = {
                            val startSec = parseTimeToSeconds(startInput)
                            if (startSec < 0) {
                                resultMessage = "起始时间格式不正确，请输入 时:分:秒 或 分:秒"
                                isError = true
                                return@Button
                            }

                            coroutineScope.launch {
                                exporting = true
                                resultMessage = null
                                isError = false

                                val nextIndex = RecordingStorage.nextClipIndexIn(sessionSummary.dir)
                                val outputClipFile = RecordingStorage.clipIn(sessionSummary.dir, nextIndex)

                                val ok = withContext(Dispatchers.IO) {
                                    val tempSub = if (burnSubtitles && cues.isNotEmpty()) {
                                        val sliced = com.liverec.desktop.translate.sliceCuesForClip(
                                            cues,
                                            startSec * 1000L,
                                            durationSeconds * 1000L,
                                        )
                                        File.createTempFile("liverec-clip-sub-", ".srt").apply {
                                            writeText(com.liverec.desktop.translate.formatSrt(sliced), Charsets.UTF_8)
                                        }
                                    } else null

                                    val tempDanmaku = if (burnDanmaku && hasDanmaku) {
                                        val items = com.liverec.desktop.danmaku.DanmakuStore.read(sessionSummary.dir)
                                        val startMs = startSec * 1000L
                                        val endMs = startMs + durationSeconds * 1000L
                                        val filtered = items.filter { it.atMillis >= startMs && it.atMillis < endMs }
                                            .map { it.copy(atMillis = it.atMillis - startMs) }
                                        File.createTempFile("liverec-clip-danmaku-", ".ass").apply {
                                            writeText(com.liverec.desktop.danmaku.DanmakuExport.toAss(filtered, 1920, 1080), Charsets.UTF_8)
                                        }
                                    } else null

                                    val success = FFmpegEngine.cutClip(
                                        inputFile = targetVideo,
                                        outputFile = outputClipFile,
                                        startSeconds = startSec,
                                        durationSeconds = durationSeconds,
                                        burnSubtitleFile = tempSub,
                                        burnDanmakuFile = tempDanmaku,
                                        subtitleStyle = com.liverec.desktop.monitor.MonitorHost.config.value.subtitleStyle,
                                    )
                                    tempSub?.delete()
                                    tempDanmaku?.delete()
                                    success
                                }

                                exporting = false
                                if (ok && outputClipFile.exists()) {
                                    val archived = withContext(Dispatchers.IO) {
                                        ExportLibrary.archiveClip(
                                            clipFile = outputClipFile,
                                            sessionDir = sessionSummary.dir,
                                            offsetInVideoMillis = startSec * 1000L,
                                            fallbackAnchorName = sessionSummary.meta?.anchorName,
                                        )
                                    }
                                    resultMessage = if (archived != null) {
                                        "切片已归档至「导出作品」：${archived.name} (${Format.formatBytes(archived.length())})"
                                    } else {
                                        "切片导出成功：${outputClipFile.name} (${Format.formatBytes(outputClipFile.length())})"
                                    }
                                    isError = false
                                    existingClips = RecordingStorage.clipsIn(sessionSummary.dir)
                                    onClipGenerated()
                                } else {
                                    resultMessage = "切片导出失败，请检查视频源文件完整性"
                                    isError = true
                                }
                            }
                        },
                        enabled = !exporting,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        if (exporting) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = MaterialTheme.colorScheme.onPrimary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("正在无损截取中…")
                        } else {
                            Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("立即截取并保存切片")
                        }
                    }

                    // 结果提示
                    resultMessage?.let { msg ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }

                    // 已提取切片列表
                    if (existingClips.isNotEmpty()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        Text(
                            text = "本场已生成切片 (${existingClips.size} 个)：",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 140.dp)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            items(existingClips) { clipFile ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(Icons.Default.Movie, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                        Text(clipFile.name, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), fontWeight = FontWeight.Bold)
                                        Text("(${Format.formatBytes(clipFile.length())})", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        TextButton(onClick = { DesktopUtils.openFile(clipFile) }) {
                                            Text("播放", fontSize = 11.sp)
                                        }
                                        TextButton(onClick = { DesktopUtils.openDirectory(clipFile.parentFile) }) {
                                            Text("定位", fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatDurationSec(seconds: Long): String {
    val m = seconds / 60
    val s = seconds % 60
    return if (m > 0) "${m}分${s}秒" else "${s}秒"
}

private fun parseTimeToSeconds(input: String): Long {
    val parts = input.trim().split(":").map { it.trim().toLongOrNull() ?: return -1L }
    return when (parts.size) {
        1 -> parts[0]
        2 -> parts[0] * 60 + parts[1]
        3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
        else -> -1L
    }
}
