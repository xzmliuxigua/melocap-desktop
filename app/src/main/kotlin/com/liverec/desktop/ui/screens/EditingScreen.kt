package com.liverec.desktop.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import com.liverec.desktop.ui.theme.DesktopFontFamily
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MovieCreation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipProjectEntry
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSourceKind
import com.liverec.desktop.editing.EditingExportController
import com.liverec.desktop.editing.EditingStorage
import com.liverec.desktop.editing.ExportJob
import com.liverec.desktop.editing.ExportPhase
import com.liverec.desktop.editing.cleanProjectName
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.components.AppFeedbackToastHost
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.DesktopDangerPrimaryButton
import com.liverec.desktop.ui.components.DesktopEmptyState
import com.liverec.desktop.ui.components.DesktopFeedbackTone
import com.liverec.desktop.ui.components.DesktopGhostButton
import com.liverec.desktop.ui.components.DesktopModalDialog
import com.liverec.desktop.ui.components.DesktopPrimaryButton
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.DesktopTextField
import com.liverec.desktop.ui.components.DesktopTopBar
import com.liverec.desktop.ui.components.FeedbackMessage
import com.liverec.desktop.ui.components.ThumbnailCache
import com.liverec.desktop.ui.components.appleCardSurface
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.ui.components.desktopSmoothWheelScroll
import com.liverec.desktop.ui.editing.CoverFrameCache
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 剪辑专区只管理草稿与工作台入口；已导出的作品统一在「导出作品」页查看。
 * 删除草稿仍只影响工程及其导入副本，不触及已导出文件。
 */
@Composable
fun EditingScreen(
    onOpenEditor: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var refreshToken by remember { mutableIntStateOf(0) }
    var projects by remember { mutableStateOf<List<ClipProjectEntry>>(emptyList()) }
    var initialLoaded by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<FeedbackMessage?>(null) }

    var showNewDialog by remember { mutableStateOf(false) }
    var creatingProject by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<ClipProjectEntry?>(null) }
    var deletingProject by remember { mutableStateOf<ClipProjectEntry?>(null) }
    var deletingBusy by remember { mutableStateOf(false) }

    val jobs by EditingExportController.jobs.collectAsState()
    // 提升到 loading 分支之外，刷新/改名/删除后保留用户当前滚动位置不闪白
    val gridState = rememberLazyGridState()

    LaunchedEffect(refreshToken) {
        refreshing = true
        val loaded = withContext(Dispatchers.IO) { EditingStorage.projects().list() }
        projects = loaded
        initialLoaded = true
        refreshing = false
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            DesktopTopBar(
                title = "剪辑专区",
                subtitle = "${projects.size} 个草稿",
                actions = {
                    DesktopGhostButton(
                        onClick = { refreshToken++ },
                        enabled = !refreshing,
                        modifier = Modifier.height(34.dp),
                    ) {
                        Icon(Icons.Default.Refresh, null, Modifier.size(15.dp), tint = AppleColors.LabelSecondary)
                        Spacer(Modifier.width(5.dp))
                        Text(if (refreshing && initialLoaded) "刷新中" else "刷新", fontSize = 12.sp)
                    }
                    DesktopPrimaryButton(
                        onClick = { showNewDialog = true },
                        contentPadding = PaddingValues(horizontal = 14.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Icon(Icons.Default.Add, null, Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("新建剪辑", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                },
            )

            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (!initialLoaded) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = AppleColors.Accent, strokeWidth = 2.dp)
                    }
                } else {
                    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        val columns = if (maxWidth >= 560.dp) 2 else 1
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(columns),
                            state = gridState,
                            modifier = Modifier
                                .fillMaxSize()
                                .desktopSmoothWheelScroll(gridState),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            contentPadding = PaddingValues(end = 10.dp, bottom = 12.dp),
                        ) {
                            item(key = "editing-header", span = { GridItemSpan(maxLineSpan) }) {
                                SectionHeader(
                                    title = "进行中的剪辑",
                                    subtitle = "点击进入工作台",
                                )
                            }

                            if (projects.isEmpty()) {
                                item(key = "editing-empty", span = { GridItemSpan(maxLineSpan) }) {
                                    DesktopEmptyState(
                                        icon = Icons.Default.ContentCut,
                                        title = "还没有剪辑草稿",
                                        subtitle = "把录好的精彩片段自由拼剪，或拖入本地视频与图片。",
                                        action = {
                                            DesktopPrimaryButton(
                                                onClick = { showNewDialog = true },
                                                contentPadding = PaddingValues(horizontal = 16.dp),
                                                modifier = Modifier.height(34.dp),
                                            ) {
                                                Icon(Icons.Default.Add, null, Modifier.size(15.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("新建剪辑", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                            }
                                        },
                                    )
                                }
                            } else {
                                items(projects, key = { it.id }) { entry ->
                                    val projectJob = latestExportJobFor(jobs, entry.id)
                                    val isExporting = projectJob?.phase == ExportPhase.RUNNING
                                    Box(
                                        modifier = Modifier.animateItem(
                                            fadeInSpec = tween(AppMotion.PageEnterMs),
                                            placementSpec = AppMotion.PlacementSpring,
                                            fadeOutSpec = tween(AppMotion.QuickDurationMs),
                                        ),
                                    ) {
                                        EditingProjectCard(
                                            entry = entry,
                                            exporting = isExporting,
                                            exportJob = projectJob,
                                            onOpen = { if (!deletingBusy) onOpenEditor(entry.id) },
                                            onRename = { if (!deletingBusy) renaming = entry },
                                            onDelete = { if (!deletingBusy) deletingProject = entry },
                                        )
                                    }
                                }
                            }
                        }
                        AppVerticalScrollbar(
                            gridState = gridState,
                            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 2.dp),
                        )
                    }
                }
            }
        }

        AppFeedbackToastHost(
            feedback = feedback,
            onDismiss = { feedback = null },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }

    if (showNewDialog) {
        NewProjectDialog(
            busy = creatingProject,
            onDismiss = { if (!creatingProject) showNewDialog = false },
            onCreate = { name ->
                if (creatingProject) return@NewProjectDialog
                creatingProject = true
                scope.launch {
                    val id = try {
                        withContext(Dispatchers.IO) {
                            EditingStorage.projects().create(name, System.currentTimeMillis())
                        }
                    } finally {
                        creatingProject = false
                    }
                    showNewDialog = false
                    if (id == null) {
                        feedback = FeedbackMessage(
                            DesktopFeedbackTone.Error,
                            "创建剪辑草稿失败，请检查磁盘空间或目录写入权限",
                        )
                        refreshToken++
                    } else {
                        onOpenEditor(id)
                    }
                }
            },
        )
    }

    renaming?.let { entry ->
        RenameProjectDialog(
            initial = entry.project.name,
            onDismiss = { renaming = null },
            onConfirm = { name ->
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        val store = EditingStorage.projects()
                        val latest = store.read(entry.id) ?: return@withContext false
                        store.write(
                            entry.id,
                            latest.copy(
                                name = cleanProjectName(name),
                                updatedAtMillis = System.currentTimeMillis(),
                            ),
                        )
                    }
                    renaming = null
                    if (ok) {
                        feedback = FeedbackMessage(DesktopFeedbackTone.Success, "已重命名草稿")
                        refreshToken++
                    } else {
                        feedback = FeedbackMessage(DesktopFeedbackTone.Error, "重命名失败，草稿文件可能已被移动或不可写")
                    }
                }
            },
        )
    }

    deletingProject?.let { entry ->
        val runningJobs = jobs.filter { it.projectId == entry.id && it.phase == ExportPhase.RUNNING }
        val isExporting = runningJobs.isNotEmpty()
        ConfirmDialog(
            title = if (isExporting) "草稿正在导出，确认取消并删除？" else "删除这个草稿？",
            body = if (isExporting) {
                "「${entry.project.name}」正在后台导出成片。删除将立即取消该导出任务，并删除工程及导入的素材副本。已导出的历史成片不受影响。"
            } else {
                "「${entry.project.name}」和它导入的素材副本都会被删掉。已经导出的作品不受影响。"
            },
            confirmText = when {
                deletingBusy && isExporting -> "正在取消并删除…"
                deletingBusy -> "删除中…"
                isExporting -> "取消导出并删除"
                else -> "删除草稿"
            },
            busy = deletingBusy,
            onDismiss = { if (!deletingBusy) deletingProject = null },
            onConfirm = {
                if (deletingBusy) return@ConfirmDialog
                deletingBusy = true
                scope.launch {
                    try {
                        val activeJobIds = EditingExportController.jobs.value
                            .asSequence()
                            .filter { it.projectId == entry.id && it.phase == ExportPhase.RUNNING }
                            .map { it.id }
                            .toList()
                        val hadRunningExport = activeJobIds.isNotEmpty()
                        // 先向该草稿下所有运行中的导出任务发出取消信号，再逐个 await 句柄释放
                        activeJobIds.forEach { EditingExportController.cancel(it) }
                        val outcome = cancelExportsAndDeleteDraft(
                            runningJobIds = activeJobIds,
                            cancelAndJoin = { jobId -> EditingExportController.cancelAndJoin(jobId) },
                            deleteDraft = {
                                withContext(Dispatchers.IO) {
                                    EditingStorage.projects().delete(entry.id)
                                }
                            },
                        )
                        deletingProject = null
                        when (outcome) {
                            DraftDeleteOutcome.DELETED -> {
                                feedback = FeedbackMessage(
                                    DesktopFeedbackTone.Success,
                                    if (hadRunningExport) "已取消导出并删除草稿" else "已删除草稿「${entry.project.name}」",
                                )
                            }
                            DraftDeleteOutcome.CANCEL_TIMEOUT -> {
                                feedback = FeedbackMessage(
                                    DesktopFeedbackTone.Error,
                                    "取消导出超时，后台导出尚未完全退出，暂未删除草稿",
                                )
                            }
                            DraftDeleteOutcome.DELETE_FAILED -> {
                                feedback = FeedbackMessage(
                                    DesktopFeedbackTone.Error,
                                    "删除草稿失败，部分素材文件可能正被占用，请稍后重试",
                                )
                            }
                        }
                        // 无论删除成功还是失败都刷新列表，避免局部已删/幽灵卡片不同步
                        refreshToken++
                    } finally {
                        deletingBusy = false
                    }
                }
            },
        )
    }
}

internal enum class DraftDeleteOutcome {
    DELETED,
    CANCEL_TIMEOUT,
    DELETE_FAILED,
}

/**
 * 串行等待全部导出任务彻底结束并释放文件句柄后再执行草稿删除。
 * 若任一任务取消超时，立即中止删除以防 Windows 文件锁撕裂草稿状态。
 */
internal suspend fun cancelExportsAndDeleteDraft(
    runningJobIds: List<String>,
    cancelAndJoin: suspend (String) -> Boolean,
    deleteDraft: suspend () -> Boolean,
): DraftDeleteOutcome {
    for (jobId in runningJobIds) {
        if (!cancelAndJoin(jobId)) {
            return DraftDeleteOutcome.CANCEL_TIMEOUT
        }
    }
    return if (deleteDraft()) DraftDeleteOutcome.DELETED else DraftDeleteOutcome.DELETE_FAILED
}

/** 同项目优先展示正在运行的导出任务，否则展示最新完成/失败任务。 */
internal fun latestExportJobFor(jobs: List<ExportJob>, projectId: String): ExportJob? {
    val matching = jobs.filter { it.projectId == projectId }
    return matching.firstOrNull { it.phase == ExportPhase.RUNNING } ?: matching.lastOrNull()
}

@Composable
private fun SectionHeader(title: String, subtitle: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = AppleColors.LabelPrimary,
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(text = subtitle, fontSize = 11.sp, color = AppleColors.LabelTertiary)
        Spacer(modifier = Modifier.width(10.dp))
        HorizontalDivider(modifier = Modifier.weight(1f), color = AppleColors.HairlineBorder, thickness = 0.8.dp)
    }
}

/**
 * 双列带 16:9 画面预览的剪辑草稿卡。
 */
@Composable
internal fun EditingProjectCard(
    entry: ClipProjectEntry,
    exporting: Boolean,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    previewBitmap: ImageBitmap? = null,
    allowDiskPreview: Boolean = true,
    exportJob: ExportJob? = null,
) {
    val isDark = AppleColors.isDark
    val onPrimaryInk = MaterialTheme.colorScheme.onPrimary
    val cardInteraction = remember { MutableInteractionSource() }
    val cardHovered by cardInteraction.collectIsHoveredAsState()
    val cardBorder by animateColorAsState(
        targetValue = if (cardHovered) AppleColors.Accent.copy(alpha = 0.55f) else AppleColors.HairlineBorder,
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "project_card_border",
    )

    val loadedPreview by produceState<ImageBitmap?>(
        initialValue = previewBitmap,
        key1 = entry.id,
        key2 = entry.updatedAtMillis,
        key3 = previewBitmap,
    ) {
        value = previewBitmap ?: if (allowDiskPreview && entry.project.segments.isNotEmpty()) {
            resolveProjectPreview(EditingStorage.projects().dirOf(entry.id), entry.project)
        } else null
    }

    val isRunningExport = exporting || exportJob?.phase == ExportPhase.RUNNING
    val exportProgress = (exportJob?.progress ?: 0f).coerceIn(0f, 1f)

    Box(modifier = modifier) {
        ContextMenuArea(
            items = {
                listOf(
                    ContextMenuItem("打开工作台") { onOpen() },
                    ContextMenuItem("重命名") { onRename() },
                    ContextMenuItem(if (isRunningExport) "取消导出并删除草稿" else "删除草稿") { onDelete() },
                )
            },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .desktopPressScale(cardInteraction, targetScale = 0.985f)
                    .appleCardSurface(AppDimens.RadiusCard)
                    .border(0.9.dp, cardBorder, AppDimens.RadiusCard)
                    .hoverable(cardInteraction)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(
                        interactionSource = cardInteraction,
                        indication = null,
                        onClick = onOpen,
                    ),
            ) {
                // 16:9 画面预览区（优先展示首片段实图/封面帧，无素材时展示简约画布占位）
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .background(AppleColors.SidebarBackground),
                ) {
                    val bm = loadedPreview
                    if (bm != null) {
                        Image(
                            bitmap = bm,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .align(Alignment.BottomCenter)
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f)),
                                    ),
                                ),
                        )
                    } else {
                        val glowTint = AppleColors.Accent.copy(alpha = if (isDark) 0.16f else 0.10f)
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            drawRect(
                                brush = Brush.radialGradient(
                                    colors = listOf(glowTint, Color.Transparent),
                                    center = Offset(size.width * 0.5f, size.height * 0.46f),
                                    radius = size.width * 0.55f,
                                ),
                            )
                        }
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(AppleColors.AccentSoft)
                                    .border(0.7.dp, AppleColors.Accent.copy(alpha = 0.30f), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = if (entry.project.segments.isEmpty()) Icons.Default.ContentCut else Icons.Default.MovieCreation,
                                    contentDescription = null,
                                    tint = AppleColors.Accent,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Text(
                                text = if (entry.project.segments.isEmpty()) "待添加素材" else "暂无画面预览",
                                fontSize = 11.sp,
                                color = AppleColors.LabelTertiary,
                            )
                        }
                    }

                    // 左上角导出实时状态标识（导出中百分比 / 最近完成 / 最近失败）
                    when {
                        isRunningExport -> {
                            val pctText = if (exportJob != null && exportProgress > 0f) {
                                "导出中 ${(exportProgress * 100).toInt()}%"
                            } else {
                                "导出中"
                            }
                            Row(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(9.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(AppleColors.Accent)
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(11.dp),
                                    strokeWidth = 1.8.dp,
                                    color = onPrimaryInk,
                                )
                                Text(
                                    text = pctText,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = onPrimaryInk,
                                    style = TabularNumberStyle,
                                    maxLines = 1,
                                )
                            }
                        }
                        exportJob?.phase == ExportPhase.COMPLETED -> {
                            Row(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(9.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(AppleColors.AccentSoft.copy(alpha = 0.94f))
                                    .border(0.7.dp, AppleColors.Accent.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 7.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = AppleColors.Accent,
                                    modifier = Modifier.size(12.dp),
                                )
                                Text(
                                    text = "已导出",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AppleColors.Accent,
                                    maxLines = 1,
                                )
                            }
                        }
                        exportJob?.phase == ExportPhase.FAILED -> {
                            Row(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(9.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(AppleColors.SystemRed.copy(alpha = 0.90f))
                                    .padding(horizontal = 7.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(12.dp),
                                )
                                Text(
                                    text = "导出失败",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    // 底部片段数与总时长角标
                    val badgeBg = if (bm != null) Color.Black.copy(alpha = 0.58f) else AppleColors.CardBackground.copy(alpha = 0.92f)
                    val badgeInk = if (bm != null) Color.White else AppleColors.LabelPrimary
                    val badgeBorder = if (bm == null) Modifier.border(0.6.dp, AppleColors.HairlineBorder, RoundedCornerShape(6.dp)) else Modifier

                    Text(
                        text = "${entry.project.segments.size} 段",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = badgeInk,
                        style = TabularNumberStyle,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(9.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(badgeBg)
                            .then(badgeBorder)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )

                    Text(
                        text = Format.formatDuration(entry.project.durationMillis),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = badgeInk,
                        style = TabularNumberStyle,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(9.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(badgeBg)
                            .then(badgeBorder)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )

                    if (isRunningExport && exportJob != null) {
                        LinearProgressIndicator(
                            progress = { exportProgress },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(3.dp),
                            color = AppleColors.Accent,
                            trackColor = AppleColors.Accent.copy(alpha = 0.18f),
                        )
                    }
                }

                // 底部草稿名称、更新时间与轻量操作
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = entry.project.name,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppleColors.LabelPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = "改于 ${Format.formatShortDate(entry.updatedAtMillis)}",
                            fontSize = 11.5.sp,
                            color = AppleColors.LabelTertiary,
                            style = TabularNumberStyle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        DesktopGhostButton(
                            onClick = onRename,
                            modifier = Modifier.height(30.dp),
                            contentPadding = PaddingValues(horizontal = 9.dp),
                        ) { Text("改名", fontSize = 11.5.sp) }
                        DesktopGhostButton(
                            onClick = onDelete,
                            danger = true,
                            modifier = Modifier.height(30.dp),
                            contentPadding = PaddingValues(horizontal = 9.dp),
                        ) { Text("删除", fontSize = 11.5.sp) }
                    }
                }
            }
        }
    }
}

private suspend fun resolveProjectPreview(projectDir: File, project: ClipProject): ImageBitmap? = withContext(Dispatchers.IO) {
    val first = project.segments.firstOrNull() ?: return@withContext null
    when (first) {
        is ClipSegment.Still -> {
            val file = RecordingStorage.resolveRelative(projectDir, first.source.ref)?.takeIf { it.isFile }
                ?: return@withContext null
            ThumbnailCache.load(file)
        }
        is ClipSegment.Video -> {
            val coverFile = when (first.source.kind) {
                ClipSourceKind.SESSION -> {
                    val sessionDir = RecordingStorage.resolveRelative(RecordingStorage.root(), first.source.ref)
                        ?: return@withContext null
                    val existingCover = RecordingStorage.coverJpgIn(sessionDir).takeIf { it.isFile && it.length() > 0L }
                    existingCover ?: run {
                        val video = RecordingStorage.bestVideoIn(sessionDir)
                            ?: RecordingStorage.segments(sessionDir).firstOrNull()
                            ?: return@withContext null
                        CoverFrameCache(File(projectDir, ".cache/covers")).frameFor(
                            video = video,
                            offsetSeconds = (first.inMillis / 1000L).toInt().coerceAtLeast(1),
                        )
                    }
                }
                ClipSourceKind.FILE -> {
                    val video = RecordingStorage.resolveRelative(projectDir, first.source.ref)
                        ?.takeIf { it.isFile && it.length() > 0L }
                        ?: return@withContext null
                    CoverFrameCache(File(projectDir, ".cache/covers")).frameFor(
                        video = video,
                        offsetSeconds = (first.inMillis / 1000L).toInt().coerceAtLeast(1),
                    )
                }
            }
            coverFile?.takeIf { it.isFile && it.length() > 0L }?.let(ThumbnailCache::load)
        }
    }
}

@Composable
private fun NewProjectDialog(busy: Boolean, onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val submit = {
        if (!busy) onCreate(name.trim().ifBlank { "未命名剪辑" })
    }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    DesktopModalDialog(
        onDismissRequest = onDismiss,
        title = "新建剪辑",
        width = 430.dp,
        showCloseButton = false,
        dismissOnClickOutside = !busy,
        confirmButton = {
            DesktopPrimaryButton(
                onClick = submit,
                enabled = !busy,
            ) { Text(if (busy) "创建中…" else "建好并进入") }
        },
        dismissButton = {
            DesktopSecondaryButton(onClick = onDismiss, enabled = !busy) { Text("取消") }
        },
    ) {
        DesktopTextField(
            value = name,
            onValueChange = { name = it.take(ClipProject.MAX_NAME_LENGTH) },
            label = "名字",
            placeholder = "未命名剪辑",
            singleLine = true,
            enabled = !busy,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            fieldModifier = Modifier
                .focusRequester(focusRequester)
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && (event.key == Key.Enter || event.key == Key.NumPadEnter)) {
                        submit()
                        true
                    } else {
                        false
                    }
                },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = "留空将默认命名为「未命名剪辑」，按回车键即可直接进入工作台。",
            fontSize = 11.sp,
            color = AppleColors.LabelTertiary,
        )
    }
}

@Composable
private fun RenameProjectDialog(
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var fieldValue by remember(initial) {
        mutableStateOf(TextFieldValue(text = initial, selection = TextRange(0, initial.length)))
    }
    var focused by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val submit = {
        onConfirm(fieldValue.text.trim().ifBlank { initial })
    }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    DesktopModalDialog(
        onDismissRequest = onDismiss,
        title = "改个名字",
        width = 420.dp,
        showCloseButton = false,
        confirmButton = {
            DesktopPrimaryButton(onClick = submit) { Text("保存") }
        },
        dismissButton = { DesktopSecondaryButton(onClick = onDismiss) { Text("取消") } },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "名字",
                fontFamily = DesktopFontFamily,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = AppleColors.LabelSecondary,
            )
            val shape = RoundedCornerShape(10.dp)
            BasicTextField(
                value = fieldValue,
                onValueChange = { next ->
                    val clamped = next.text.take(ClipProject.MAX_NAME_LENGTH)
                    fieldValue = if (clamped.length == next.text.length) {
                        next
                    } else {
                        next.copy(
                            text = clamped,
                            selection = TextRange(
                                next.selection.start.coerceAtMost(clamped.length),
                                next.selection.end.coerceAtMost(clamped.length),
                            ),
                        )
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                textStyle = TextStyle(
                    fontFamily = DesktopFontFamily,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = AppleColors.LabelPrimary,
                ),
                cursorBrush = SolidColor(AppleColors.Accent),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .onFocusChanged { focused = it.isFocused }
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && (event.key == Key.Enter || event.key == Key.NumPadEnter)) {
                            submit()
                            true
                        } else {
                            false
                        }
                    },
                decorationBox = { inner ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(36.dp)
                            .clip(shape)
                            .background(if (focused) AppleColors.CardBackground else AppleColors.SurfaceElevated.copy(alpha = 0.55f))
                            .border(
                                width = if (focused) 1.2.dp else 0.85.dp,
                                color = if (focused) AppleColors.Accent else AppleColors.HairlineBorderLight,
                                shape = shape,
                            )
                            .padding(horizontal = 11.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (fieldValue.text.isEmpty()) {
                            Text(initial, fontSize = 13.sp, color = AppleColors.LabelTertiary, maxLines = 1)
                        }
                        inner()
                    }
                },
            )
        }
    }
}

@Composable
private fun ConfirmDialog(
    title: String,
    body: String,
    confirmText: String,
    busy: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    DesktopModalDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = title,
        width = 420.dp,
        showCloseButton = false,
        dismissOnClickOutside = !busy,
        confirmButton = {
            DesktopDangerPrimaryButton(
                onClick = onConfirm,
                enabled = !busy,
            ) {
                Text(confirmText)
            }
        },
        dismissButton = {
            DesktopSecondaryButton(
                onClick = onDismiss,
                enabled = !busy,
            ) {
                Text("取消")
            }
        },
    ) {
        Text(
            text = body,
            fontFamily = DesktopFontFamily,
            fontSize = 13.sp,
            lineHeight = 20.sp,
            color = AppleColors.LabelSecondary,
        )
    }
}
