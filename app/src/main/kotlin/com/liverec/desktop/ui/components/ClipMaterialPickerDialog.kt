package com.liverec.desktop.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.editing.importExternalMedia
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.recorder.SessionSummary
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

private enum class PickerTab(val label: String) {
    SESSION("录制视频"),
    EXTERNAL("外部视频"),
    IMAGE("图片"),
}

/**
 * 挑一段素材加进时间线。
 *
 * ## 为什么一次只加一段
 *
 * 调用方拿到 [onPicked] 就立刻落进项目并落盘。做成「多选然后确定」的话，
 * 用户在弹窗里挑了一半关掉，那一半素材就消失了 —— 而这里每次点击都看得见结果。
 *
 * ## 为什么时长要现场量
 *
 * 一场录制的总长**不能从目录名或分段数推**：分段是按关键帧切的，每段长度都不一样。
 * 量不出来时（文件坏了、ffprobe 起不来）宁可当场说「这一场量不出时长」，
 * 也不要塞一个 0 秒的段进去 —— 那一段在时间线上会显示成一个看不见的细条。
 */
@Composable
fun ClipMaterialPickerDialog(
    projectDir: File,
    onDismiss: () -> Unit,
    onPicked: (ClipSegment) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(PickerTab.SESSION) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }

    var sessions by remember { mutableStateOf<List<SessionSummary>>(emptyList()) }
    var loadingSessions by remember { mutableStateOf(true) }

    var stillSeconds by remember { mutableStateOf("3") }

    LaunchedEffect(Unit) {
        sessions = withContext(Dispatchers.IO) {
            runCatching { RecordingStorage.sessions() }.getOrDefault(emptyList())
        }
        loadingSessions = false
    }

    /** 量出一场录制的总时长。量不出来返回 0。 */
    suspend fun sessionMillis(dir: File): Long = withContext(Dispatchers.IO) {
        val bin = FFmpegEngine.resolveFfmpegPath()
        RecordingStorage.bestVideoIn(dir)?.let { whole ->
            val d = MediaProbe.probe(whole, bin).durationMillis
            if (d > 0L) return@withContext d
        }
        var sum = 0L
        for (file in RecordingStorage.segments(dir)) {
            val d = MediaProbe.probe(file, bin).durationMillis
            if (d > 0L) sum += d
        }
        sum
    }

    fun addSession(summary: SessionSummary) {
        if (busy) return
        val ref = RecordingStorage.relativePathOf(RecordingStorage.root(), summary.dir)
        if (ref == null) {
            status = "这一场的路径不在录制目录里，没法引用"
            return
        }
        busy = true
        status = null
        scope.launch {
            val total = sessionMillis(summary.dir)
            busy = false
            if (total <= 0L) {
                status = "这一场量不出时长，可能文件还没写完或已损坏"
                return@launch
            }
            onPicked(
                ClipSegment.Video(
                    source = ClipSource.session(ref),
                    range = ClipRange(0L, total),
                ),
            )
        }
    }

    fun addImported(file: File, asStill: Boolean) {
        if (busy) return
        busy = true
        status = null
        scope.launch {
            val landed = importExternalMedia(
                projectDir = projectDir,
                originalName = file.name,
                atMillis = System.currentTimeMillis(),
                open = { runCatching { file.inputStream() }.getOrNull() },
            )
            if (landed == null) {
                busy = false
                status = "导入失败：读不到这份文件，或者它本身是空的"
                return@launch
            }
            val ref = RecordingStorage.relativePathOf(projectDir, landed)
            if (ref == null) {
                busy = false
                status = "导入的素材没能放进项目目录"
                return@launch
            }
            val source = ClipSource.file(ref)

            if (asStill) {
                val seconds = stillSeconds.trim().toIntOrNull() ?: 3
                val millis = (seconds.coerceAtLeast(1) * 1000L)
                    .coerceAtMost(ClipProject.MAX_STILL_MILLIS)
                busy = false
                onPicked(ClipSegment.Still(source = source, durationMillis = millis))
                return@launch
            }

            val info = withContext(Dispatchers.IO) {
                MediaProbe.probe(landed, FFmpegEngine.resolveFfmpegPath())
            }
            busy = false
            if (info.durationMillis <= 0L) {
                status = "这份视频量不出时长，可能不是能解码的格式"
                return@launch
            }
            // 纯音频（mp3/m4a）能量出时长，但没有画面。导出时才拦的话，
            // 用户要等到 FFmpeg 跑完才知道失败。在这里就拦下
            if (!info.hasVideo) {
                status = "这是纯音频文件，剪辑需要带画面的素材"
                return@launch
            }
            onPicked(ClipSegment.Video(source = source, range = ClipRange(0L, info.durationMillis)))
        }
    }

    fun chooseFile(title: String, filter: FileNameExtensionFilter, asStill: Boolean) {
        val chooser = JFileChooser().apply {
            dialogTitle = title
            fileSelectionMode = JFileChooser.FILES_ONLY
            fileFilter = filter
            isAcceptAllFileFilterUsed = false
        }
        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
            chooser.selectedFile?.let { addImported(it, asStill) }
        }
    }

    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.width(820.dp).heightIn(max = 620.dp),
            shape = AppDimens.RadiusCard,
            color = AppleColors.CardBackground,
            border = androidx.compose.foundation.BorderStroke(0.8.dp, AppleColors.HairlineBorder),
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "添加素材",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppleColors.LabelPrimary,
                        )
                        Text(
                            text = "选中的素材会直接追加到时间线末尾",
                            fontSize = 11.sp,
                            color = AppleColors.LabelSecondary,
                        )
                    }
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = AppleColors.SystemGreen,
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PickerTab.entries.forEach { entry ->
                        val selected = entry == tab
                        Box(
                            modifier = Modifier
                                .clip(AppDimens.RadiusPill)
                                .background(
                                    if (selected) AppleColors.SystemGreen.copy(alpha = 0.12f)
                                    else AppleColors.SurfaceElevated,
                                )
                                .border(
                                    0.8.dp,
                                    if (selected) AppleColors.SystemGreen.copy(alpha = 0.35f)
                                    else AppleColors.HairlineBorder,
                                    AppDimens.RadiusPill,
                                )
                                .clickable { tab = entry }
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = entry.label,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                color = if (selected) AppleColors.SystemGreen else AppleColors.LabelSecondary,
                            )
                        }
                    }
                }

                status?.let { message ->
                    Text(
                        text = message,
                        fontSize = 11.sp,
                        color = AppleColors.SystemOrange,
                    )
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (tab) {
                        PickerTab.SESSION -> SessionGrid(
                            sessions = sessions,
                            loading = loadingSessions,
                            enabled = !busy,
                            onPick = { addSession(it) },
                        )

                        PickerTab.EXTERNAL -> ExternalPane(
                            icon = Icons.Default.Movie,
                            title = "从电脑里选一个视频",
                            hint = "支持 MP4 / MKV / FLV / MOV / TS / WEBM。选中后会拷一份进项目，原文件挪走也不影响导出。",
                            buttonText = "选择视频文件",
                            enabled = !busy,
                            onChoose = {
                                chooseFile(
                                    "选择视频文件",
                                    FileNameExtensionFilter(
                                        "视频文件",
                                        "mp4", "mkv", "flv", "mov", "ts", "webm", "avi", "m4v",
                                    ),
                                    asStill = false,
                                )
                            },
                        )

                        PickerTab.IMAGE -> ImagePane(
                            seconds = stillSeconds,
                            onSecondsChange = { stillSeconds = it.filter { ch -> ch.isDigit() }.take(4) },
                            enabled = !busy,
                            onChoose = {
                                chooseFile(
                                    "选择图片",
                                    FileNameExtensionFilter(
                                        "图片文件",
                                        "png", "jpg", "jpeg", "bmp", "webp", "gif",
                                    ),
                                    asStill = true,
                                )
                            },
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss, enabled = !busy) {
                        Text("完成", color = AppleColors.SystemGreen)
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionGrid(
    sessions: List<SessionSummary>,
    loading: Boolean,
    enabled: Boolean,
    onPick: (SessionSummary) -> Unit,
) {
    when {
        loading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = AppleColors.SystemGreen, strokeWidth = 2.dp)
        }

        sessions.isEmpty() -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Default.VideoLibrary,
                    contentDescription = null,
                    tint = AppleColors.LabelQuaternary,
                    modifier = Modifier.size(36.dp),
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text("还没有录过任何一场", fontSize = 12.sp, color = AppleColors.LabelSecondary)
            }
        }

        else -> LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 190.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(sessions, key = { it.dir.absolutePath }) { summary ->
                SessionTile(summary = summary, enabled = enabled, onClick = { onPick(summary) })
            }
        }
    }
}

@Composable
private fun SessionTile(summary: SessionSummary, enabled: Boolean, onClick: () -> Unit) {
    var cover by remember(summary.dir) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(summary.dir) {
        withContext(Dispatchers.IO) {
            val coverFile = RecordingStorage.coverJpgIn(summary.dir)
            val usable = if (coverFile.exists() && coverFile.length() > 0L) {
                coverFile
            } else {
                val video = RecordingStorage.bestVideoIn(summary.dir)
                    ?: RecordingStorage.segments(summary.dir).firstOrNull()
                if (video != null && FFmpegEngine.extractCover(video, coverFile)) coverFile else null
            }
            if (usable != null) {
                runCatching {
                    cover = SkiaImage.makeFromEncoded(usable.readBytes()).toComposeImageBitmap()
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .clip(AppDimens.RadiusControl)
            .background(AppleColors.SurfaceElevated)
            .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusControl)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(96.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(AppleColors.SurfaceHover),
            contentAlignment = Alignment.Center,
        ) {
            val bitmap = cover
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Icon(
                    imageVector = Icons.Default.Movie,
                    contentDescription = null,
                    tint = AppleColors.LabelQuaternary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        Text(
            text = summary.title,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = AppleColors.LabelPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = RecordingStorage.formatRange(summary),
                fontSize = 10.sp,
                color = AppleColors.LabelSecondary,
                style = TabularNumberStyle,
            )
            Text(
                text = Format.formatBytes(summary.occupiedBytes),
                fontSize = 10.sp,
                color = AppleColors.LabelTertiary,
                style = TabularNumberStyle,
            )
        }
    }
}

@Composable
private fun ExternalPane(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    hint: String,
    buttonText: String,
    enabled: Boolean,
    onChoose: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = AppleColors.LabelQuaternary,
            modifier = Modifier.size(40.dp),
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = AppleColors.LabelPrimary)
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = hint,
            fontSize = 11.sp,
            color = AppleColors.LabelSecondary,
            modifier = Modifier.padding(horizontal = 40.dp),
        )
        Spacer(modifier = Modifier.height(14.dp))
        Button(onClick = onChoose, enabled = enabled) {
            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(buttonText)
        }
    }
}

@Composable
private fun ImagePane(
    seconds: String,
    onSecondsChange: (String) -> Unit,
    enabled: Boolean,
    onChoose: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = Icons.Default.Image,
            contentDescription = null,
            tint = AppleColors.LabelQuaternary,
            modifier = Modifier.size(40.dp),
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text("加一张图片当片头/片尾", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = AppleColors.LabelPrimary)
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "图片会铺满画面并保持这个时长，最长 10 分钟。",
            fontSize = 11.sp,
            color = AppleColors.LabelSecondary,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = seconds,
                onValueChange = onSecondsChange,
                label = { Text("显示秒数", fontSize = 11.sp) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.width(120.dp),
            )
            Button(onClick = onChoose, enabled = enabled) {
                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("选择图片")
            }
        }
    }
}
