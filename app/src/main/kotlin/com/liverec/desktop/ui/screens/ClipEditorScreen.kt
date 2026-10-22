package com.liverec.desktop.ui.screens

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.editing.ClipMaterialResolver
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.EditingExportController
import com.liverec.desktop.editing.EditingStorage
import com.liverec.desktop.editing.ExportPhase
import com.liverec.desktop.editing.ExportPlan
import com.liverec.desktop.editing.UndoStack
import com.liverec.desktop.editing.appendClipSegment
import com.liverec.desktop.editing.clipOffsetOf
import com.liverec.desktop.editing.deleteSegment
import com.liverec.desktop.editing.planExport
import com.liverec.desktop.editing.reorderSegments
import com.liverec.desktop.editing.splitSegment
import com.liverec.desktop.ui.player.PlaybackRequest
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.components.ClipMaterialPickerDialog
import com.liverec.desktop.ui.components.ClipTimeline
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 剪辑工作台。
 *
 * ## 预览为什么只播「当前选中那一段的素材」
 *
 * 时间线上的成片是把多段不同分辨率的素材拼起来的，要按成片样子预览就得**先重编码**
 * —— 那和导出没区别，却每次拖一下时间线都要等几分钟。
 * 所以预览直接开素材文件本身，从这一段的入点起播：用户看到的是「我这段切得对不对」，
 * 这正好是他点中这一段时要判断的事。
 *
 * ## 落盘为什么防抖
 *
 * 拖一下位置、切一刀都算一次改动。每次都写盘的话，一次拖动会在几十毫秒里写几十遍，
 * 而且每一遍都可能撞上上一次还没写完。500ms 是「用户停手了」的合理判定。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClipEditorScreen(
    projectId: String,
    onBack: () -> Unit,
    onRequestPlay: (PlaybackRequest) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val store = remember { EditingStorage.projects() }
    val projectDir = remember(projectId) { EditingStorage.projectDir(projectId) }
    val resolver = remember(projectDir) {
        ClipMaterialResolver(RecordingStorage.root(), projectDir)
    }

    var project by remember(projectId) { mutableStateOf<ClipProject?>(null) }
    var loading by remember(projectId) { mutableStateOf(true) }
    var selectedIndex by remember(projectId) { mutableIntStateOf(0) }
    var playheadMs by remember(projectId) { mutableLongStateOf(0L) }
    var showPicker by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var dirty by remember { mutableStateOf(false) }

    val undo = remember(projectId) { UndoStack<ClipProject>(capacity = 20) }

    val jobs by EditingExportController.jobs.collectAsState()
    val job = jobs.firstOrNull { it.projectId == projectId }

    LaunchedEffect(projectId) {
        val loaded = withContext(Dispatchers.IO) { store.read(projectId) }
        project = loaded
        loading = false
        selectedIndex = 0
    }

    // 改动后 500ms 落盘
    LaunchedEffect(dirty, project) {
        if (!dirty) return@LaunchedEffect
        val snapshot = project ?: return@LaunchedEffect
        delay(500)
        withContext(Dispatchers.IO) {
            store.write(projectId, snapshot.copy(updatedAtMillis = System.currentTimeMillis()))
        }
        dirty = false
    }

    /** 每次改动都先压一份旧快照，再换上新状态。 */
    fun mutate(transform: (ClipProject) -> ClipProject) {
        val current = project ?: return
        undo.push(current)
        val next = transform(current).copy(updatedAtMillis = System.currentTimeMillis())
        project = next
        dirty = true
        selectedIndex = selectedIndex.coerceIn(0, (next.segments.size - 1).coerceAtLeast(0))
        playheadMs = playheadMs.coerceIn(0L, next.durationMillis)
    }

    fun exportNow() {
        val current = project ?: return
        val plan = planExport(current) { source -> resolver.resolve(source) }
        if (plan !is ExportPlan.Ready) {
            val problems = (plan as ExportPlan.Blocked).problems
            message = problems.joinToString("\n")
            return
        }
        val id = EditingExportController.start(
            projectId = projectId,
            projectName = current.name,
            plan = plan,
            filmsDir = EditingStorage.filmsRoot(),
        )
        if (id == null) message = "这份剪辑导不出来，先检查上面的提示"
        else if (plan.notes.isNotEmpty()) message = plan.notes.joinToString("\n")
    }

    val current = project

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // ── 顶部 ──
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TooltipBox(
                positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
                tooltip = { PlainTooltip { Text("返回剪辑列表") } },
                state = rememberTooltipState(),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(AppDimens.RadiusControl)
                        .background(AppleColors.CardBackground)
                        .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusControl)
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.ArrowBack,
                        contentDescription = "返回",
                        tint = AppleColors.LabelSecondary,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = current?.name ?: "剪辑",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppleColors.LabelPrimary,
                )
                Text(
                    text = current?.let {
                        "${it.segments.size} 段 · ${Format.formatDuration(it.durationMillis)}"
                    } ?: "读取中…",
                    fontSize = 11.sp,
                    color = AppleColors.LabelSecondary,
                    style = TabularNumberStyle,
                )
            }

            OutlinedButton(onClick = { showPicker = true }) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("添加素材")
            }

            Button(
                onClick = { exportNow() },
                enabled = current != null && current.segments.isNotEmpty() && job?.phase != ExportPhase.RUNNING,
            ) {
                Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (job?.phase == ExportPhase.RUNNING) "导出中…" else "导出成片")
            }
        }

        // ── 导出进度 ──
        if (job != null) {
            ExportBanner(
                phase = job.phase,
                progress = job.progress,
                message = job.message,
                onCancel = { EditingExportController.cancel(job.id) },
                onDismiss = { EditingExportController.dismiss(job.id) },
            )
        }

        message?.let { text ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(AppDimens.RadiusControl)
                    .background(AppleColors.SystemOrange.copy(alpha = 0.10f))
                    .border(0.8.dp, AppleColors.SystemOrange.copy(alpha = 0.3f), AppDimens.RadiusControl)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = AppleColors.SystemOrange,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = text,
                    fontSize = 11.sp,
                    color = AppleColors.LabelPrimary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { message = null }) {
                    Text("知道了", color = AppleColors.SystemGreen, fontSize = 11.sp)
                }
            }
        }

        // ── 预览区 ──
        PreviewPane(
            segments = current?.segments.orEmpty(),
            selectedIndex = selectedIndex,
            resolver = resolver,
            onPlay = { request -> onRequestPlay(request) },
            modifier = Modifier.weight(1f),
        )

        // ── 时间线 ──
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(AppDimens.RadiusCard)
                .background(AppleColors.CardBackground)
                .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "时间线",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppleColors.LabelPrimary,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "拖动换位，或用每块下面的箭头",
                    fontSize = 10.sp,
                    color = AppleColors.LabelTertiary,
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = "播放头 ${Format.formatClock(playheadMs)}",
                    fontSize = 10.sp,
                    color = AppleColors.LabelSecondary,
                    style = TabularNumberStyle,
                )
            }

            val segments = current?.segments.orEmpty()
            if (segments.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth().height(110.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "还没有素材，点右上角「添加素材」",
                        fontSize = 12.sp,
                        color = AppleColors.LabelTertiary,
                    )
                }
            } else {
                ClipTimeline(
                    segments = segments,
                    selectedIndex = selectedIndex,
                    onSelect = { index ->
                        selectedIndex = index
                        playheadMs = clipOffsetOf(segments, index)
                    },
                    onMove = { from, to ->
                        val reordered = reorderSegments(segments, from, to)
                        mutate { it.copy(segments = reordered) }
                        selectedIndex = to
                        playheadMs = clipOffsetOf(reordered, to)
                    },
                )
            }

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            // ── 底部操作 ──
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        val segmentsNow = project?.segments.orEmpty()
                        val index = selectedIndex.coerceIn(0, (segmentsNow.size - 1).coerceAtLeast(0))
                        val target = segmentsNow.getOrNull(index) ?: return@OutlinedButton
                        // 分割点是播放头在**这一块内部**的偏移
                        val offset = playheadMs - clipOffsetOf(segmentsNow, index)
                        val halves = splitSegment(target, offset)
                        if (halves == null) {
                            message = "播放头不在这一段的中间，拖到要切开的位置再点分割"
                            return@OutlinedButton
                        }
                        val (first, second) = halves
                        mutate {
                            val list = it.segments.toMutableList()
                            list[index] = first
                            list.add(index + 1, second)
                            it.copy(segments = list)
                        }
                        selectedIndex = index
                        playheadMs = clipOffsetOf(project?.segments.orEmpty(), index)
                    },
                    enabled = project?.segments?.isNotEmpty() == true,
                ) {
                    Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("分割")
                }

                OutlinedButton(
                    onClick = {
                        mutate { it.copy(segments = deleteSegment(it.segments, selectedIndex)) }
                    },
                    enabled = project?.segments?.isNotEmpty() == true,
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("删除这一段")
                }

                OutlinedButton(
                    onClick = {
                        val previous = undo.pop() ?: return@OutlinedButton
                        project = previous
                        dirty = true
                        selectedIndex = selectedIndex.coerceIn(0, (previous.segments.size - 1).coerceAtLeast(0))
                        playheadMs = playheadMs.coerceIn(0L, previous.durationMillis)
                    },
                    enabled = undo.canUndo,
                ) {
                    Icon(Icons.Default.Undo, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("撤销")
                }

                Spacer(modifier = Modifier.weight(1f))

                Text(
                    text = "总时长 ${Format.formatDuration(current?.durationMillis ?: 0L)}",
                    fontSize = 11.sp,
                    color = AppleColors.LabelSecondary,
                    style = TabularNumberStyle,
                )
            }
        }
    }

    if (showPicker) {
        ClipMaterialPickerDialog(
            projectDir = projectDir,
            onDismiss = { showPicker = false },
            onPicked = { segment ->
                if (project != null) {
                    mutate { it.copy(segments = appendClipSegment(it.segments, segment)) }
                }
            },
        )
    }
}

@Composable
private fun ExportBanner(
    phase: ExportPhase,
    progress: Float,
    message: String?,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    val (tint, title) = when (phase) {
        ExportPhase.RUNNING -> AppleColors.SystemIndigo to "正在导出成片"
        ExportPhase.COMPLETED -> AppleColors.SystemGreen to "导出完成"
        ExportPhase.FAILED -> AppleColors.SystemRed to "导出失败"
        ExportPhase.CANCELLED -> AppleColors.SystemGray to "已取消"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppDimens.RadiusControl)
            .background(tint.copy(alpha = 0.08f))
            .border(0.8.dp, tint.copy(alpha = 0.28f), AppDimens.RadiusControl)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (phase == ExportPhase.RUNNING) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = tint,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = title,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = tint,
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "${(progress * 100).toInt()}%",
                fontSize = 11.sp,
                color = AppleColors.LabelSecondary,
                style = TabularNumberStyle,
            )
            if (phase == ExportPhase.RUNNING) {
                TextButton(onClick = onCancel) {
                    Text("取消", color = AppleColors.SystemRed, fontSize = 11.sp)
                }
            } else {
                TextButton(onClick = onDismiss) {
                    Text("收起", color = AppleColors.SystemGreen, fontSize = 11.sp)
                }
            }
        }

        if (phase == ExportPhase.RUNNING) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(3.dp),
                color = tint,
                trackColor = tint.copy(alpha = 0.15f),
            )
        }

        message?.let {
            Text(
                text = it,
                fontSize = 10.sp,
                color = AppleColors.LabelSecondary,
            )
        }
    }
}

/**
 * 预览区。只负责「说清楚现在选中的是哪一段」和「把它放出来」。
 *
 * 播放交给窗口级的 PlayerScreen：它要盖住整个窗口、要能真全屏，这些都只有那一层做得到。
 */
@Composable
private fun PreviewPane(
    segments: List<ClipSegment>,
    selectedIndex: Int,
    resolver: ClipMaterialResolver,
    onPlay: (PlaybackRequest) -> Unit,
    modifier: Modifier = Modifier,
) {
    val segment = segments.getOrNull(selectedIndex)
    var materialFile by remember(segment) { mutableStateOf<File?>(null) }
    var resolving by remember(segment) { mutableStateOf(false) }

    LaunchedEffect(segment) {
        materialFile = null
        val target = segment ?: return@LaunchedEffect
        resolving = true
        materialFile = withContext(Dispatchers.IO) {
            resolver.resolve(target.source)?.parts?.firstOrNull()?.file
        }
        resolving = false
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(AppDimens.RadiusCard)
            .background(AppleColors.SurfaceElevated)
            .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
        contentAlignment = Alignment.Center,
    ) {
        when {
            segment == null -> Text(
                text = "加一段素材就能在这里预览",
                fontSize = 12.sp,
                color = AppleColors.LabelTertiary,
            )

            resolving -> CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                strokeWidth = 2.dp,
                color = AppleColors.SystemGreen,
            )

            materialFile == null -> Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(24.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = AppleColors.SystemOrange,
                    modifier = Modifier.size(26.dp),
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "这一段的素材找不到了",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = AppleColors.LabelPrimary,
                )
                Text(
                    text = "录制的场次可能被删了，或者导入的文件被移走。导出时这一段也会被拦下。",
                    fontSize = 10.sp,
                    color = AppleColors.LabelSecondary,
                )
            }

            else -> Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(24.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = AppleColors.SystemGreen,
                    modifier = Modifier.size(30.dp),
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "第 ${selectedIndex + 1} 段 · ${Format.formatDuration(segment.durationMillis)}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = AppleColors.LabelPrimary,
                    style = TabularNumberStyle,
                )
                Text(
                    text = (materialFile as File).name,
                    fontSize = 10.sp,
                    color = AppleColors.LabelTertiary,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = {
                        val file = materialFile ?: return@Button
                        onPlay(
                            PlaybackRequest(
                                files = listOf(file),
                                sessionDir = null,
                                title = "预览第 ${selectedIndex + 1} 段",
                                subtitle = Format.formatDuration(segment.durationMillis),
                                // 图片没有时间轴可跳，从头放
                                startAtMillis = if (segment is ClipSegment.Video) segment.range.startMillis else 0L,
                            ),
                        )
                    },
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("播放这一段")
                }
            }
        }
    }
}
