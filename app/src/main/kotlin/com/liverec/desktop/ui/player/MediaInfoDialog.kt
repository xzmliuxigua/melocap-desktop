package com.liverec.desktop.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.player.DanmakuArea
import com.liverec.desktop.player.DanmakuOpacity
import com.liverec.desktop.player.MediaInfo
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.player.PlaybackBoostSpeed
import com.liverec.desktop.player.PlaybackMirrorMode
import com.liverec.desktop.player.PlaybackNightFilter
import com.liverec.desktop.player.PlaybackRepeatMode
import com.liverec.desktop.player.PlaybackResizeMode
import com.liverec.desktop.player.PlaybackRotation
import com.liverec.desktop.player.PlaybackSleepTimer
import com.liverec.desktop.player.PlaybackTimeDisplayMode
import com.liverec.desktop.player.PlaybackWarmFilter
import com.liverec.desktop.player.PlaybackZoomLevel
import com.liverec.desktop.player.formatPlayerClock
import com.liverec.desktop.player.formatSpeedLabel
import com.liverec.desktop.translate.loadCuesFor
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs

/** 播放器当前视频与播放参数诊断快照（对齐移动端 `PlaybackMediaInfo`）。 */
internal data class PlaybackMediaInfo(
    val title: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val fps: Double = 0.0,
    val videoCodec: String = "",
    val videoBitrate: Int = 0,
    val audioCodec: String = "",
    val audioSampleRate: Int = 0,
    val audioChannels: Int = 0,
    val fileSizeBytes: Long = 0L,
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val speed: Float = 1.0f,
    val repeatMode: PlaybackRepeatMode = PlaybackRepeatMode.OFF,
    val resizeMode: PlaybackResizeMode = PlaybackResizeMode.FIT,
    val mirrorMode: PlaybackMirrorMode = PlaybackMirrorMode.NORMAL,
    val rotation: PlaybackRotation = PlaybackRotation.ROTATION_0,
    val sleepTimer: PlaybackSleepTimer = PlaybackSleepTimer.OFF,
    val nightFilter: PlaybackNightFilter = PlaybackNightFilter.OFF,
    val warmFilter: PlaybackWarmFilter = PlaybackWarmFilter.OFF,
    val boostSpeed: PlaybackBoostSpeed = PlaybackBoostSpeed.BOOST_2X,
    val zoomLevel: PlaybackZoomLevel = PlaybackZoomLevel.ZOOM_100,
    val timeDisplayMode: PlaybackTimeDisplayMode = PlaybackTimeDisplayMode.TOTAL,
    val bookmarkCount: Int = 0,
    val volume: Float = 1.0f,
    val muted: Boolean = false,
    val currentSegmentIndex: Int = 0,
    val totalSegments: Int = 1,
    val danmakuTotal: Int = 0,
    val danmakuEnabled: Boolean = false,
    val danmakuOpacity: DanmakuOpacity = DanmakuOpacity.OPACITY_100,
    val danmakuArea: DanmakuArea = DanmakuArea.FULL,
    val subtitleTotal: Int = 0,
    val subtitleEnabled: Boolean = false,
)

internal fun formatResolutionAndRatio(width: Int, height: Int): String {
    if (width <= 0 || height <= 0) return "解析中…"
    val ratio = width.toFloat() / height.toFloat()
    val desc = when {
        abs(ratio - 16f / 9f) < 0.05f -> "16:9 横屏"
        abs(ratio - 9f / 16f) < 0.05f -> "9:16 竖屏"
        abs(ratio - 4f / 3f) < 0.05f -> "4:3"
        abs(ratio - 3f / 4f) < 0.05f -> "3:4"
        abs(ratio - 1f) < 0.05f -> "1:1 正方形"
        abs(ratio - 21f / 9f) < 0.08f -> "21:9 超宽屏"
        else -> String.format(Locale.ROOT, "%.2f:1", ratio)
    }
    return "$width × $height ($desc)"
}

internal fun formatProgressStats(currentMs: Long, totalMs: Long): String {
    val safeTotal = totalMs.coerceAtLeast(0L)
    val safeCurrent = if (safeTotal > 0L) currentMs.coerceIn(0L, safeTotal) else currentMs.coerceAtLeast(0L)
    val percent = if (safeTotal > 0L) ((safeCurrent.toDouble() / safeTotal.toDouble()) * 100).toInt().coerceIn(0, 100) else 0
    return "${formatPlayerClock(safeCurrent)} / ${formatPlayerClock(safeTotal)} ($percent%)"
}

internal fun formatSegmentStats(currentSegmentIndex: Int, totalSegments: Int): String =
    if (totalSegments > 1) "第 ${currentSegmentIndex + 1}/$totalSegments 段" else "单文件"

internal fun formatVolumeStats(volume: Float, muted: Boolean = false): String =
    if (muted || volume <= 0.001f) "静音"
    else "${(volume * 100).toInt().coerceIn(0, 100)}%"

internal fun formatDanmakuStats(
    total: Int,
    enabled: Boolean,
    opacity: DanmakuOpacity = DanmakuOpacity.OPACITY_100,
    area: DanmakuArea = DanmakuArea.FULL,
): String {
    if (total <= 0) return "无弹幕"
    return if (enabled) "开启 ($total 条 · ${opacity.label} · ${area.label})"
    else "关闭 ($total 条)"
}

internal fun formatBitrateStats(bps: Int): String = when {
    bps <= 0 -> ""
    bps >= 1_000_000 -> String.format(Locale.ROOT, "%.1f Mbps", bps / 1_000_000.0)
    bps >= 1_000 -> String.format(Locale.ROOT, "%.0f kbps", bps / 1_000.0)
    else -> "$bps bps"
}

internal fun formatAudioTrackStats(codec: String, sampleRate: Int, channels: Int): String {
    if (codec.isBlank() && sampleRate <= 0 && channels <= 0) return "无音轨 / 未检出"
    val rateText = when {
        sampleRate <= 0 -> null
        sampleRate % 1000 == 0 -> "${sampleRate / 1000} kHz"
        else -> String.format(Locale.ROOT, "%.1f kHz", sampleRate / 1000.0)
    }
    val chText = when (channels) {
        0 -> null
        1 -> "单声道"
        2 -> "立体声"
        else -> "$channels 声道"
    }
    return listOfNotNull(codec.takeIf { it.isNotBlank() }?.uppercase(Locale.ROOT), rateText, chText)
        .joinToString(" · ")
        .ifBlank { "未知" }
}

private fun formatFileBytes(bytes: Long): String = when {
    bytes <= 0L -> ""
    bytes >= 1024L * 1024 * 1024 -> String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024 * 1024))
    bytes >= 1024L * 1024 -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024))
    bytes >= 1024L -> String.format(Locale.ROOT, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

/** 视频与实时播放参数诊断弹窗（非 AlertDialog，关闭后不夺走播放器键盘焦点）。 */
@Composable
internal fun MediaInfoDialog(
    info: PlaybackMediaInfo,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFA181B22), contentColor = Color.White),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
            modifier = Modifier
                .width(380.dp)
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                ) {},
        ) {
            Column(
                modifier = Modifier
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "视频与播放属性",
                        fontFamily = DesktopFontFamily,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "关闭", tint = Color.White.copy(alpha = 0.75f))
                    }
                }
                if (info.title.isNotBlank()) {
                    Text(
                        text = info.title,
                        fontFamily = DesktopFontFamily,
                        fontSize = 12.sp,
                        color = Color.White.copy(alpha = 0.65f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
                Spacer(Modifier.height(2.dp))

                InfoRow("分辨率与比例", formatResolutionAndRatio(info.width, info.height))
                val videoTrack = buildString {
                    if (info.videoCodec.isNotBlank()) append(info.videoCodec.uppercase(Locale.ROOT))
                    if (info.fps > 0.0) {
                        if (isNotEmpty()) append(" · ")
                        append(
                            if (info.fps == info.fps.toInt().toDouble()) "${info.fps.toInt()} fps"
                            else String.format(Locale.ROOT, "%.2f fps", info.fps),
                        )
                    }
                    val br = formatBitrateStats(info.videoBitrate)
                    if (br.isNotEmpty()) {
                        if (isNotEmpty()) append(" · ")
                        append(br)
                    }
                }
                if (videoTrack.isNotEmpty()) InfoRow("视频编码", videoTrack)
                InfoRow("音频轨道", formatAudioTrackStats(info.audioCodec, info.audioSampleRate, info.audioChannels))
                val sz = formatFileBytes(info.fileSizeBytes)
                if (sz.isNotEmpty()) InfoRow("当前段体积", sz)
                InfoRow("时长与进度", formatProgressStats(info.currentPositionMs, info.durationMs))

                val screenDisplay = buildString {
                    append(info.resizeMode.label)
                    if (info.mirrorMode == PlaybackMirrorMode.MIRRORED) append(" · 水平镜像")
                    if (info.rotation.isActive) append(" · 旋转 ${info.rotation.label}")
                    if (info.zoomLevel.isActive) append(" · 缩放 ${info.zoomLevel.label}")
                }
                InfoRow("倍速与画面", "${formatSpeedLabel(info.speed)} · $screenDisplay")
                InfoRow("长按加速档", info.boostSpeed.label)
                InfoRow("循环模式", info.repeatMode.label)
                if (info.sleepTimer.isActive) InfoRow("睡眠定时", info.sleepTimer.label)
                if (info.nightFilter.isActive) InfoRow("夜间护眼", info.nightFilter.description)
                if (info.warmFilter.isActive) InfoRow("暖光护眼", info.warmFilter.description)
                InfoRow("时间显示", info.timeDisplayMode.label)
                if (info.bookmarkCount > 0) InfoRow("书签标记", "${info.bookmarkCount} 个")
                InfoRow("音量输出", formatVolumeStats(info.volume, info.muted))
                InfoRow("文件分段", formatSegmentStats(info.currentSegmentIndex, info.totalSegments))
                InfoRow("弹幕状态", formatDanmakuStats(info.danmakuTotal, info.danmakuEnabled, info.danmakuOpacity, info.danmakuArea))
                if (info.subtitleTotal > 0) {
                    InfoRow("字幕状态", if (info.subtitleEnabled) "开启 (${info.subtitleTotal} 句)" else "隐藏 (${info.subtitleTotal} 句)")
                }
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontFamily = DesktopFontFamily,
            fontSize = 11.sp,
            color = Color.White.copy(alpha = 0.6f),
        )
        Text(
            text = value,
            style = TabularNumberStyle,
            fontSize = 11.sp,
            color = EditorColors.TextPrimary,
        )
    }
}

private data class VideoPropertiesSnapshot(
    val primaryInfo: MediaInfo,
    val totalDurationMs: Long,
    val totalSizeBytes: Long,
    val segmentCount: Int,
    val subtitleCount: Int,
    val danmakuCount: Int,
    val primaryPath: String,
)

/** 可复用的媒体库 / 导出作品视频属性弹窗（异步探测编码、分辨率、帧率、音轨、字幕与弹幕统计）。 */
@Composable
internal fun VideoPropertiesDialog(
    title: String,
    files: List<File>,
    sessionDir: File?,
    ffmpegPath: String,
    onDismiss: () -> Unit,
) {
    val snapshot by produceState<VideoPropertiesSnapshot?>(
        initialValue = null,
        key1 = files.map { it.absolutePath },
        key2 = sessionDir?.absolutePath,
        key3 = ffmpegPath,
    ) {
        value = withContext(Dispatchers.IO) {
            val existing = files.filter { it.isFile }
            val primary = existing.firstOrNull() ?: files.firstOrNull()
            val primaryInfo = if (primary != null && primary.isFile) {
                MediaProbe.probe(primary, ffmpegPath)
            } else {
                MediaInfo(0, 0, 0.0, 0L, hasVideo = false, hasAudio = false, videoCodec = "", audioCodec = "")
            }
            val metaDuration = sessionDir?.let { SessionMetaStore.read(it)?.durationMillis } ?: 0L
            val totalDuration = when {
                existing.size <= 1 && primaryInfo.durationMillis > 0L -> primaryInfo.durationMillis
                metaDuration > 0L -> metaDuration
                else -> existing.sumOf { f -> MediaProbe.probe(f, ffmpegPath).durationMillis.coerceAtLeast(0L) }
            }
            val totalBytes = existing.sumOf { it.length() }
            val subtitleCount = runCatching { loadCuesFor(primary, sessionDir).size }.getOrDefault(0)
            val danmakuCount = sessionDir?.let { dir ->
                val raw = File(dir, "danmaku.jsonl")
                if (raw.isFile) {
                    runCatching { raw.bufferedReader().useLines { lines -> lines.count { it.isNotBlank() } } }.getOrDefault(0)
                } else 0
            } ?: 0
            VideoPropertiesSnapshot(
                primaryInfo = primaryInfo,
                totalDurationMs = totalDuration,
                totalSizeBytes = totalBytes,
                segmentCount = existing.size.coerceAtLeast(files.size),
                subtitleCount = subtitleCount,
                danmakuCount = danmakuCount,
                primaryPath = primary?.absolutePath.orEmpty(),
            )
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("视频属性", color = AppleColors.LabelPrimary, fontWeight = FontWeight.Bold)
                if (title.isNotBlank()) {
                    Text(
                        text = title,
                        fontSize = 12.sp,
                        color = AppleColors.LabelSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        text = {
            val snap = snapshot
            if (snap == null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("正在读取媒体信息…", fontSize = 12.sp, color = AppleColors.LabelSecondary)
                }
            } else {
                val info = snap.primaryInfo
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PropertyRow("分辨率与比例", formatResolutionAndRatio(info.width, info.height))
                    val videoTrack = buildString {
                        if (info.videoCodec.isNotBlank()) append(info.videoCodec.uppercase(Locale.ROOT))
                        if (info.fps > 0.0) {
                            if (isNotEmpty()) append(" · ")
                            append(
                                if (info.fps == info.fps.toInt().toDouble()) "${info.fps.toInt()} fps"
                                else String.format(Locale.ROOT, "%.2f fps", info.fps),
                            )
                        }
                        val br = formatBitrateStats(info.videoBitrate)
                        if (br.isNotEmpty()) {
                            if (isNotEmpty()) append(" · ")
                            append(br)
                        }
                    }
                    if (videoTrack.isNotEmpty()) PropertyRow("视频编码", videoTrack)
                    PropertyRow(
                        "音频轨道",
                        listOfNotNull(
                            formatAudioTrackStats(info.audioCodec, info.audioSampleRate, info.audioChannels),
                            formatBitrateStats(info.audioBitrate).takeIf { it.isNotEmpty() },
                        ).joinToString(" · "),
                    )
                    PropertyRow("总时长", if (snap.totalDurationMs > 0L) formatPlayerClock(snap.totalDurationMs) else "未知")
                    if (info.frameCount > 0L) PropertyRow("采样总帧数", "${info.frameCount} 帧")
                    PropertyRow("总体积", formatFileBytes(snap.totalSizeBytes).ifEmpty { "0 B" })
                    PropertyRow("分段数", if (snap.segmentCount > 1) "${snap.segmentCount} 段" else "单文件")
                    PropertyRow("语音字幕", if (snap.subtitleCount > 0) "${snap.subtitleCount} 句" else "无字幕")
                    if (sessionDir != null) {
                        PropertyRow("弹幕记录", if (snap.danmakuCount > 0) "${snap.danmakuCount} 条" else "无弹幕")
                    }
                    if (snap.primaryPath.isNotBlank()) {
                        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)
                        Text(
                            text = "路径：${snap.primaryPath}",
                            fontSize = 11.sp,
                            color = AppleColors.LabelTertiary,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
        containerColor = AppleColors.CardBackground,
    )
}

@Composable
private fun PropertyRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = AppleColors.LabelSecondary,
        )
        Text(
            text = value,
            style = TabularNumberStyle,
            fontSize = 12.sp,
            color = AppleColors.LabelPrimary,
        )
    }
}
