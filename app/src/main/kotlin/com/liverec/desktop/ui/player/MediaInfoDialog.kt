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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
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
import com.liverec.desktop.data.SessionMarkerStore
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.player.DanmakuArea
import com.liverec.desktop.player.DanmakuOpacity
import com.liverec.desktop.player.MediaInfo
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.player.PlaybackBoostSpeed
import com.liverec.desktop.player.PlaybackEngineKind
import com.liverec.desktop.player.PlaybackMirrorMode
import com.liverec.desktop.ui.components.DesktopModalDialog
import com.liverec.desktop.ui.components.DesktopSecondaryButton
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
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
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
    val sleepTimerLabel: String? = null,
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
    val playbackEngine: PlaybackEngineKind = PlaybackEngineKind.NONE,
)

internal fun formatResolutionAndRatio(width: Int, height: Int, language: AppLanguage = AppLanguage.ZH_CN): String {
    if (width <= 0 || height <= 0) return I18nCatalog.tr(language, "解析中…")
    val ratio = width.toFloat() / height.toFloat()
    val desc = when {
        abs(ratio - 16f / 9f) < 0.05f -> I18nCatalog.tr(language, "16:9 横屏")
        abs(ratio - 9f / 16f) < 0.05f -> I18nCatalog.tr(language, "9:16 竖屏")
        abs(ratio - 4f / 3f) < 0.05f -> "4:3"
        abs(ratio - 3f / 4f) < 0.05f -> "3:4"
        abs(ratio - 1f) < 0.05f -> I18nCatalog.tr(language, "1:1 正方形")
        abs(ratio - 21f / 9f) < 0.08f -> I18nCatalog.tr(language, "21:9 超宽屏")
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

internal fun formatSegmentStats(currentSegmentIndex: Int, totalSegments: Int, language: AppLanguage = AppLanguage.ZH_CN): String =
    if (totalSegments > 1) {
        I18nCatalog.format(language, "第 {0}/{1} 段", currentSegmentIndex + 1, totalSegments)
    } else {
        I18nCatalog.tr(language, "单文件")
    }

internal fun formatVolumeStats(volume: Float, muted: Boolean = false, language: AppLanguage = AppLanguage.ZH_CN): String =
    if (muted || volume <= 0.001f) I18nCatalog.tr(language, "静音")
    else "${(volume * 100).toInt().coerceIn(0, 100)}%"

internal fun formatDanmakuStats(
    total: Int,
    enabled: Boolean,
    opacity: DanmakuOpacity = DanmakuOpacity.OPACITY_100,
    area: DanmakuArea = DanmakuArea.FULL,
    language: AppLanguage = AppLanguage.ZH_CN,
): String {
    if (total <= 0) return I18nCatalog.tr(language, "无弹幕")
    return if (enabled) {
        I18nCatalog.format(language, "开启 ({0} 条 · {1} · {2})", total, opacity.label, I18nCatalog.tr(language, area.label))
    } else {
        I18nCatalog.format(language, "关闭 ({0} 条)", total)
    }
}

internal fun formatPlaybackEngineStats(
    engine: PlaybackEngineKind,
    language: AppLanguage = AppLanguage.ZH_CN,
): String = when (engine) {
    PlaybackEngineKind.LIBMPV -> I18nCatalog.tr(language, "libmpv（进程内）")
    PlaybackEngineKind.FFMPEG -> I18nCatalog.tr(language, "FFmpeg 管线")
    PlaybackEngineKind.FFMPEG_FALLBACK -> I18nCatalog.tr(language, "FFmpeg（回退）")
    PlaybackEngineKind.NONE -> I18nCatalog.tr(language, "未启动")
}

internal fun formatBitrateStats(bps: Int): String = when {
    bps <= 0 -> ""
    bps >= 1_000_000 -> String.format(Locale.ROOT, "%.1f Mbps", bps / 1_000_000.0)
    bps >= 1_000 -> String.format(Locale.ROOT, "%.0f kbps", bps / 1_000.0)
    else -> "$bps bps"
}

internal fun formatAudioTrackStats(codec: String, sampleRate: Int, channels: Int, language: AppLanguage = AppLanguage.ZH_CN): String {
    if (codec.isBlank() && sampleRate <= 0 && channels <= 0) return I18nCatalog.tr(language, "无音轨 / 未检出")
    val rateText = when {
        sampleRate <= 0 -> null
        sampleRate % 1000 == 0 -> "${sampleRate / 1000} kHz"
        else -> String.format(Locale.ROOT, "%.1f kHz", sampleRate / 1000.0)
    }
    val chText = when (channels) {
        0 -> null
        1 -> I18nCatalog.tr(language, "单声道")
        2 -> I18nCatalog.tr(language, "立体声")
        else -> I18nCatalog.format(language, "{0} 声道", channels)
    }
    return listOfNotNull(codec.takeIf { it.isNotBlank() }?.uppercase(Locale.ROOT), rateText, chText)
        .joinToString(" · ")
        .ifBlank { I18nCatalog.tr(language, "未知") }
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
    val language = LocalAppLanguage.current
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
                        text = tr("视频与播放属性"),
                        fontFamily = DesktopFontFamily,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, contentDescription = tr("关闭"), tint = Color.White.copy(alpha = 0.75f))
                    }
                }
                if (info.title.isNotBlank()) {
                    Text(
                        text = info.title,
                        fontFamily = DesktopFontFamily,
                        fontSize = 12.5.sp,
                        color = Color.White.copy(alpha = 0.84f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
                Spacer(Modifier.height(2.dp))

                InfoRow(tr("分辨率与比例"), formatResolutionAndRatio(info.width, info.height, language))
                if (info.playbackEngine != PlaybackEngineKind.NONE) {
                    InfoRow(tr("播放引擎"), formatPlaybackEngineStats(info.playbackEngine, language))
                }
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
                if (videoTrack.isNotEmpty()) InfoRow(tr("视频编码"), videoTrack)
                InfoRow(tr("音频轨道"), formatAudioTrackStats(info.audioCodec, info.audioSampleRate, info.audioChannels, language))
                val sz = formatFileBytes(info.fileSizeBytes)
                if (sz.isNotEmpty()) InfoRow(tr("当前段体积"), sz)
                InfoRow(tr("时长与进度"), formatProgressStats(info.currentPositionMs, info.durationMs))

                val screenDisplay = buildString {
                    append(tr(info.resizeMode.label))
                    if (info.mirrorMode == PlaybackMirrorMode.MIRRORED) append(" · ").append(tr("水平镜像"))
                    if (info.rotation.isActive) append(" · ").append(tr("旋转 {0}", info.rotation.label))
                    if (info.zoomLevel.isActive) append(" · ").append(tr("缩放 {0}", info.zoomLevel.label))
                }
                InfoRow(tr("倍速与画面"), "${formatSpeedLabel(info.speed)} · $screenDisplay")
                InfoRow(tr("长按加速档"), info.boostSpeed.label)
                InfoRow(tr("循环模式"), tr(info.repeatMode.label))
                val activeSleepLabel = info.sleepTimerLabel?.takeIf { it.isNotBlank() }?.let { I18nCatalog.tr(language, it) }
                    ?: info.sleepTimer.takeIf { it.isActive }?.let { I18nCatalog.tr(language, it.label) }
                if (activeSleepLabel != null) InfoRow(tr("睡眠定时"), activeSleepLabel)
                if (info.nightFilter.isActive) InfoRow(tr("夜间护眼"), tr(info.nightFilter.description))
                if (info.warmFilter.isActive) InfoRow(tr("暖光护眼"), tr(info.warmFilter.description))
                InfoRow(tr("时间显示"), tr(info.timeDisplayMode.label))
                if (info.bookmarkCount > 0) InfoRow(tr("标签与书签"), tr("{0} 个", info.bookmarkCount))
                InfoRow(tr("音量输出"), formatVolumeStats(info.volume, info.muted, language))
                InfoRow(tr("文件分段"), formatSegmentStats(info.currentSegmentIndex, info.totalSegments, language))
                InfoRow(tr("弹幕状态"), formatDanmakuStats(info.danmakuTotal, info.danmakuEnabled, info.danmakuOpacity, info.danmakuArea, language))
                if (info.subtitleTotal > 0) {
                    InfoRow(
                        tr("字幕状态"),
                        if (info.subtitleEnabled) tr("开启 ({0} 句)", info.subtitleTotal) else tr("隐藏 ({0} 句)", info.subtitleTotal),
                    )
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
            fontSize = 12.sp,
            color = Color.White.copy(alpha = 0.84f),
        )
        Text(
            text = value,
            style = TabularNumberStyle,
            fontSize = 12.sp,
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
    val markerCount: Int,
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
    val language = LocalAppLanguage.current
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
            val markerCount = sessionDir?.let { dir ->
                runCatching { SessionMarkerStore.read(dir).size }.getOrDefault(0)
            } ?: 0
            VideoPropertiesSnapshot(
                primaryInfo = primaryInfo,
                totalDurationMs = totalDuration,
                totalSizeBytes = totalBytes,
                segmentCount = existing.size.coerceAtLeast(files.size),
                subtitleCount = subtitleCount,
                danmakuCount = danmakuCount,
                markerCount = markerCount,
                primaryPath = primary?.absolutePath.orEmpty(),
            )
        }
    }

    DesktopModalDialog(
        onDismissRequest = onDismiss,
        title = tr("视频属性"),
        subtitle = title.takeIf { it.isNotBlank() },
        width = 480.dp,
        showCloseButton = false,
        confirmButton = {
            DesktopSecondaryButton(onClick = onDismiss) { Text(tr("关闭")) }
        },
    ) {
        val snap = snapshot
        if (snap == null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(tr("正在读取媒体信息…"), fontSize = 12.sp, color = AppleColors.LabelSecondary)
            }
        } else {
            val info = snap.primaryInfo
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PropertyRow(tr("分辨率与比例"), formatResolutionAndRatio(info.width, info.height, language))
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
                if (videoTrack.isNotEmpty()) PropertyRow(tr("视频编码"), videoTrack)
                PropertyRow(
                    tr("音频轨道"),
                    listOfNotNull(
                        formatAudioTrackStats(info.audioCodec, info.audioSampleRate, info.audioChannels, language),
                        formatBitrateStats(info.audioBitrate).takeIf { it.isNotEmpty() },
                    ).joinToString(" · "),
                )
                PropertyRow(tr("总时长"), if (snap.totalDurationMs > 0L) formatPlayerClock(snap.totalDurationMs) else tr("未知"))
                if (info.frameCount > 0L) PropertyRow(tr("采样总帧数"), tr("{0} 帧", info.frameCount))
                PropertyRow(tr("总体积"), formatFileBytes(snap.totalSizeBytes).ifEmpty { "0 B" })
                PropertyRow(tr("分段数"), if (snap.segmentCount > 1) tr("{0} 段", snap.segmentCount) else tr("单文件"))
                PropertyRow(tr("语音字幕"), if (snap.subtitleCount > 0) tr("{0} 句", snap.subtitleCount) else tr("无字幕"))
                if (sessionDir != null) {
                    PropertyRow(tr("弹幕记录"), if (snap.danmakuCount > 0) tr("{0} 条", snap.danmakuCount) else tr("无弹幕"))
                    PropertyRow(tr("打点标签"), if (snap.markerCount > 0) tr("{0} 个", snap.markerCount) else tr("无标签"))
                }
                if (snap.primaryPath.isNotBlank()) {
                    HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)
                    Text(
                        text = tr("路径：{0}", snap.primaryPath),
                        fontSize = 11.sp,
                        color = AppleColors.LabelTertiary,
                    )
                }
            }
        }
    }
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
