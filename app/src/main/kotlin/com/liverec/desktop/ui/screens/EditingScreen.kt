package com.liverec.desktop.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.editing.ClipProjectEntry
import com.liverec.desktop.editing.EditingExportController
import com.liverec.desktop.editing.EditingStorage
import com.liverec.desktop.editing.ExportPhase
import com.liverec.desktop.editing.cleanProjectName
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.DesktopEmptyState
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.ui.player.PlaybackRequest
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        com.liverec.desktop.ui.components.DesktopPageHeader(
            title = "剪辑专区", description = null, breadcrumb = null,
            actions = {
                DesktopSecondaryButton(onClick = { refreshToken++ }, modifier = Modifier.height(34.dp)) {
                    Icon(Icons.Default.Refresh, null, Modifier.size(15.dp), tint = AppleColors.LabelSecondary)
                    Spacer(Modifier.width(5.dp))
                    Text("刷新", fontSize = 12.sp, lineHeight = 18.sp, color = AppleColors.LabelPrimary)
                }
                Button(onClick = { showNewDialog = true }, shape = AppDimens.RadiusControl,
                    colors = ButtonDefaults.buttonColors(containerColor = AppleColors.Accent),
                    contentPadding = PaddingValues(horizontal = 14.dp), modifier = Modifier.height(34.dp)) {
                    Icon(Icons.Default.Add, null, Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("新建剪辑", fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
                }
            },
        )
        Text("${projects.size} 个草稿", fontSize = 12.sp, lineHeight = 18.sp,
            color = AppleColors.LabelSecondary, style = TabularNumberStyle)

        if (loading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = AppleColors.SystemGreen, strokeWidth = 2.dp)
            }
            return@Column
        }

        val listState = rememberLazyListState()
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    SectionHeader(
                        title = "进行中的剪辑",
                        subtitle = "点击进入工作台",
                    )
                }

                if (projects.isEmpty()) {
                    item {
                        DesktopEmptyState(
                            icon = Icons.Default.ContentCut,
                            title = "还没有剪辑草稿",
                            subtitle = "新建剪辑，把录好的几场拼成一部成片。",
                        )
                    }
                } else {
                    items(projects, key = { it.id }) { entry ->
                        ProjectCard(
                            modifier = Modifier.animateItem(placementSpec = AppMotion.PlacementSpring),
                            entry = entry,
                            running = jobs.any { it.projectId == entry.id && it.phase == ExportPhase.RUNNING },
                            onOpen = { onOpenEditor(entry.id) },
                            onRename = { renaming = entry },
                            onDelete = { deletingProject = entry },
                        )
                    }
                }
            }
            AppVerticalScrollbar(
                listState = listState,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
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
            body = "「${entry.project.name}」和它导入的素材副本都会被删掉。已经导出的成片不受影响。",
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

@Composable
private fun ProjectCard(
    entry: ClipProjectEntry,
    running: Boolean,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardInteraction = remember { MutableInteractionSource() }
    val cardHovered by cardInteraction.collectIsHoveredAsState()
    val cardBorder by animateColorAsState(
        targetValue = if (cardHovered) AppleColors.Accent.copy(alpha = 0.5f) else AppleColors.HairlineBorder,
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "project_card_border",
    )

    ContextMenuArea(
        items = {
            listOf(
                ContextMenuItem("打开工作台") { onOpen() },
                ContextMenuItem("重命名") { onRename() },
                ContextMenuItem("删除草稿") { onDelete() },
            )
        },
    ) {
        Card(
            modifier = modifier
                .fillMaxWidth()
                .desktopPressScale(cardInteraction, targetScale = 0.99f)
                .hoverable(cardInteraction)
                .pointerHoverIcon(PointerIcon.Hand)
                .border(0.8.dp, cardBorder, AppDimens.RadiusCard)
                .clickable(
                    interactionSource = cardInteraction,
                    indication = null,
                    onClick = onOpen,
                ),
            shape = AppDimens.RadiusCard,
            colors = CardDefaults.cardColors(containerColor = AppleColors.CardBackground),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(AppDimens.RadiusControl)
                        .background(AppleColors.AccentSoft),
                    contentAlignment = Alignment.Center,
                ) {
                    if (running) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = AppleColors.Accent,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.ContentCut,
                            contentDescription = null,
                            tint = AppleColors.Accent,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.project.name,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppleColors.LabelPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = buildString {
                            append("${entry.project.segments.size} 段 · ")
                            append(Format.formatDuration(entry.project.durationMillis))
                            append(" · 改于 ")
                            append(Format.formatShortDate(entry.updatedAtMillis))
                        },
                        fontSize = 11.5.sp,
                        color = AppleColors.LabelSecondary,
                        style = TabularNumberStyle,
                    )
                }

                if (running) {
                    Text(
                        text = "导出中",
                        fontSize = 11.sp,
                        color = AppleColors.Accent,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(AppDimens.RadiusPill)
                            .background(AppleColors.AccentSoft)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    DesktopSecondaryButton(
                        onClick = onRename,
                        modifier = Modifier.height(30.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                    ) { Text("改名", fontSize = 11.5.sp) }
                    DesktopSecondaryButton(
                        onClick = onDelete,
                        danger = true,
                        modifier = Modifier.height(30.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                    ) { Text("删除", fontSize = 11.5.sp) }
                }
            }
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
