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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.MovieCreation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipProjectEntry
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSourceKind
import com.liverec.desktop.editing.EditingExportController
import com.liverec.desktop.editing.EditingStorage
import com.liverec.desktop.editing.ExportPhase
import com.liverec.desktop.editing.cleanProjectName
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.DesktopEmptyState
import com.liverec.desktop.ui.components.DesktopGhostButton
import com.liverec.desktop.ui.components.DesktopPrimaryButton
import com.liverec.desktop.ui.components.DesktopTopBar
import com.liverec.desktop.ui.components.ThumbnailCache
import com.liverec.desktop.ui.components.appleCardSurface
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.ui.components.desktopSmoothWheelScroll
import com.liverec.desktop.ui.editing.CoverFrameCache
import com.liverec.desktop.ui.player.PlaybackRequest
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
    onRequestPlay: (PlaybackRequest) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var refreshToken by remember { mutableIntStateOf(0) }
    var projects by remember { mutableStateOf<List<ClipProjectEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    var showNewDialog by remember { mutableStateOf(false) }
    var creatingProject by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<ClipProjectEntry?>(null) }
    var deletingProject by remember { mutableStateOf<ClipProjectEntry?>(null) }

    val jobs by EditingExportController.jobs.collectAsState()

    LaunchedEffect(refreshToken) {
        loading = true
        projects = withContext(Dispatchers.IO) { EditingStorage.projects().list() }
        loading = false
    }

    // 有导出任务跑完就自动刷新一次，用户不用手动点
    val runningCount = jobs.count { it.phase == ExportPhase.RUNNING }
    var lastRunning by remember { mutableStateOf(0) }
    LaunchedEffect(runningCount) {
        if (lastRunning > 0 && runningCount == 0) refreshToken++
        lastRunning = runningCount
    }

    Column(modifier = Modifier.fillMaxSize()) {
        DesktopTopBar(
            title = "剪辑专区",
            subtitle = "${projects.size} 个草稿",
            actions = {
                DesktopGhostButton(onClick = { refreshToken++ }, modifier = Modifier.height(34.dp)) {
                    Icon(Icons.Default.Refresh, null, Modifier.size(15.dp), tint = AppleColors.LabelSecondary)
                    Spacer(Modifier.width(5.dp))
                    Text("刷新", fontSize = 12.sp)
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

        if (loading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = AppleColors.Accent, strokeWidth = 2.dp)
            }
            return@Column
        }

        val gridState = rememberLazyGridState()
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
                            subtitle = "点击右上角新建剪辑，把录好的精彩片段自由拼剪。",
                        )
                    }
                } else {
                    items(projects, key = { it.id }) { entry ->
                        Box(
                            modifier = Modifier.animateItem(
                                fadeInSpec = tween(AppMotion.PageEnterMs),
                                placementSpec = AppMotion.PlacementSpring,
                                fadeOutSpec = tween(AppMotion.QuickDurationMs),
                            ),
                        ) {
                            EditingProjectCard(
                                entry = entry,
                                exporting = jobs.any { it.projectId == entry.id && it.phase == ExportPhase.RUNNING },
                                onOpen = { onOpenEditor(entry.id) },
                                onRename = { renaming = entry },
                                onDelete = { deletingProject = entry },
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
                    withContext(Dispatchers.IO) {
                        val store = EditingStorage.projects()
                        val latest = store.read(entry.id) ?: return@withContext
                        store.write(
                            entry.id,
                            latest.copy(
                                name = cleanProjectName(name),
                                updatedAtMillis = System.currentTimeMillis(),
                            ),
                        )
                    }
                    renaming = null
                    refreshToken++
                }
            },
        )
    }

    deletingProject?.let { entry ->
        ConfirmDialog(
            title = "删除这个草稿？",
            body = "「${entry.project.name}」和它导入的素材副本都会被删掉。已经导出的作品不受影响。",
            confirmText = "删除草稿",
            onDismiss = { deletingProject = null },
            onConfirm = {
                scope.launch {
                    withContext(Dispatchers.IO) { EditingStorage.projects().delete(entry.id) }
                    deletingProject = null
                    refreshToken++
                }
            },
        )
    }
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
) {
    val isDark = AppleColors.isDark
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

    Box(modifier = modifier) {
        ContextMenuArea(
            items = {
                listOf(
                    ContextMenuItem("打开工作台") { onOpen() },
                    ContextMenuItem("重命名") { onRename() },
                    ContextMenuItem("删除草稿") { onDelete() },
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
                    .background(if (isDark) Color(0xFF13151C) else Color(0xFFEDF1F5)),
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

                // 左上角导出中标识
                if (exporting) {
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
                        val onAccentInk = if (isDark) Color(0xFF051C0B) else Color.White
                        CircularProgressIndicator(
                            modifier = Modifier.size(11.dp),
                            strokeWidth = 1.8.dp,
                            color = onAccentInk,
                        )
                        Text(
                            text = "导出中",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = onAccentInk,
                            maxLines = 1,
                        )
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
    var name by remember { mutableStateOf("未命名剪辑") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建剪辑", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(60) },
                    label = { Text("名字") },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "建好之后会直接进工作台，在那儿加素材。",
                    fontSize = 11.sp,
                    color = AppleColors.LabelTertiary,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(name.ifBlank { "未命名剪辑" }) },
                enabled = !busy,
                shape = AppDimens.RadiusControl,
            ) { Text(if (busy) "创建中…" else "建好并进入") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") }
        },
        containerColor = AppleColors.CardBackground,
    )
}

@Composable
private fun RenameProjectDialog(
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember { mutableStateOf(initial) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("改个名字", fontWeight = FontWeight.Bold) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(60) },
                label = { Text("名字") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name.ifBlank { initial }) },
                shape = AppDimens.RadiusControl,
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        containerColor = AppleColors.CardBackground,
    )
}

@Composable
private fun ConfirmDialog(
    title: String,
    body: String,
    confirmText: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = { Text(body, fontSize = 12.sp, color = AppleColors.LabelSecondary) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                shape = AppDimens.RadiusControl,
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = AppleColors.SystemRed,
                ),
            ) { Text(confirmText) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        containerColor = AppleColors.CardBackground,
    )
}
